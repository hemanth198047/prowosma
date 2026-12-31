package com.prowosma.backend.lowcode;

import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Formulas that read other objects (LCD-010).
 *
 * <ul>
 *   <li><b>Paths</b>: {@code {customer.creditLimit}} reads a field of the record that the LOOKUP field {@code customer} points to (one hop).
 *       {@code {order.customer.region}} goes further (at most {@value #MAX_HOPS} hops).</li>
 *   <li><b>Aggregates</b> over the records that point back at this one: {@code sumOf('line','order','amount')}, {@code avgOf}, {@code minOf}, {@code maxOf}
 *       (child object, the LOOKUP field in it that points here, the field to total) and {@code countOf('line','order')}.</li>
 * </ul>
 * The expression language itself ({@link LcExpr}) stays closed: this class looks up the values first and hands them over as plain variables.
 * Everything it reads is limited to the same workspace, app and environment, to the object the definition says the lookup points to, and to
 * {@value #MAX_QUERIES} reads per calculation and {@value #MAX_CHILDREN} related records per total.
 * <p>
 * Values that depend on other objects are worked out when a record is shown (and when it is saved, for rules), never kept as the truth, so a change in the
 * other record shows at once and there is nothing stale to invalidate. A formula that would end up depending on itself, or that chains through more than
 * {@value #MAX_CHAIN} formulas, is refused when the definition is saved.
 */
final class LcRelations {
    static final int MAX_HOPS = 3, MAX_CHAIN = 4, MAX_QUERIES = 5000, MAX_CHILDREN = 5000, MAX_AGGS = 5;
    static final Pattern PATH = Pattern.compile("\\{\\s*([A-Za-z][A-Za-z0-9_]{0,39}(?:\\.[A-Za-z][A-Za-z0-9_]{0,39}){1,3})\\s*\\}");
    static final Pattern AGG = Pattern.compile("\\b(sumOf|countOf|avgOf|minOf|maxOf)\\(\\s*'([a-z][a-z0-9_]{1,29})'\\s*,\\s*'([A-Za-z][A-Za-z0-9_]{0,39})'\\s*(?:,\\s*'([A-Za-z][A-Za-z0-9_]{0,39})'\\s*)?\\)", Pattern.CASE_INSENSITIVE);

    record Agg(String fn, String child, String lookup, String field) {}

    private LcRelations() {}

    @SuppressWarnings("unchecked") static List<Document> docs(Object v) { return v == null ? List.of() : (List<Document>) v; }
    static Document object(Document def, String key) { return docs(def.get("objects")).stream().filter(o -> key.equals(o.getString("key"))).findFirst().orElse(null); }
    static Document field(Document obj, String key) { return obj == null ? null : docs(obj.get("fields")).stream().filter(f -> key.equals(f.getString("key"))).findFirst().orElse(null); }

    // ───────────── reading an expression ─────────────
    static List<String> paths(String expr) { List<String> out = new ArrayList<>(); if (expr == null) return out; Matcher m = PATH.matcher(expr); while (m.find()) if (!out.contains(m.group(1))) out.add(m.group(1)); return out; }
    static List<Agg> aggs(String expr) {
        List<Agg> out = new ArrayList<>(); if (expr == null) return out;
        Matcher m = AGG.matcher(expr);
        while (m.find()) out.add(new Agg(m.group(1).toLowerCase(Locale.ROOT), m.group(2), m.group(3), m.group(4)));
        return out;
    }
    static boolean usesCross(String expr) { return !paths(expr).isEmpty() || !aggs(expr).isEmpty(); }
    /** The expression with each aggregate call replaced by a variable {$aggN}, which is what LcExpr understands. */
    static String rewrite(String expr) {
        if (expr == null) return null;
        Matcher m = AGG.matcher(expr); StringBuilder sb = new StringBuilder(); int n = 0;
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement("{$agg" + (n++) + "}"));
        m.appendTail(sb); return sb.toString();
    }
    /** A formula that reads other objects directly. */
    static boolean isCrossFormula(Document f) { return f != null && "FORMULA".equals(f.getString("type")) && usesCross(f.getString("formula")); }
    private static final Pattern OWN = Pattern.compile("\\{\\s*([A-Za-z][A-Za-z0-9_]{0,39})\\s*\\}");
    static Set<String> ownRefs(String expr) { Set<String> out = new LinkedHashSet<>(); if (expr == null) return out; Matcher m = OWN.matcher(expr); while (m.find()) out.add(m.group(1)); return out; }
    /** A formula whose value depends on other objects, directly or through another formula of the same record that does. Such values are worked out when shown. */
    static boolean isDerived(Document obj, Document f) { return isDerived(obj, f, 0); }
    private static boolean isDerived(Document obj, Document f, int depth) {
        if (f == null || !"FORMULA".equals(f.getString("type")) || depth > 20) return false;
        if (usesCross(f.getString("formula"))) return true;
        for (String k : ownRefs(f.getString("formula"))) { Document g = field(obj, k); if (g != null && g != f && isDerived(obj, g, depth + 1)) return true; }
        return false;
    }
    /** What a formula field's declared result type does to a worked-out value: a number, text, true/false or a date; anything else becomes empty. */
    static Object typed(Document f, Object v) {
        if (v == null) return null; String t = f == null ? null : f.getString("resultType"); if (t == null) return v;
        return switch (t) {
            case "NUMBER" -> v instanceof BigDecimal ? v : v instanceof Decimal128 d ? d.bigDecimalValue() : v instanceof Number n ? new BigDecimal(n.toString()) : numOrNull(v);
            case "BOOL" -> v instanceof Boolean ? v : null;
            case "DATE" -> { try { yield java.time.LocalDate.parse(String.valueOf(v)).toString(); } catch (RuntimeException e) { yield null; } }
            default -> v instanceof BigDecimal b ? b.stripTrailingZeros().toPlainString() : String.valueOf(v);
        };
    }
    private static BigDecimal numOrNull(Object v) { try { return new BigDecimal(String.valueOf(v).trim()); } catch (NumberFormatException e) { return null; } }

    // ───────────── checking a definition ─────────────
    /** Every cross-object reference in the definition must point at something that exists, in the places where it is allowed; chains must not loop or run deep. */
    static void validate(Document def) {
        for (Document o : docs(def.get("objects"))) {
            String ok = o.getString("key");
            for (Document f : docs(o.get("fields"))) {
                String where = ok + "." + f.getString("key");
                if (f.get("showIf") != null) refuse(f.getString("showIf"), where + " showIf");
                if (f.get("resultType") != null && (!"FORMULA".equals(f.getString("type")) || !Set.of("NUMBER", "TEXT", "BOOL", "DATE").contains(f.getString("resultType")))) throw OpsException.invalid("INVALID_FIELD", where + ": resultType is NUMBER, TEXT, BOOL or DATE and is only for formula fields.");
                if ("FORMULA".equals(f.getString("type"))) checkExpr(def, o, f.getString("formula"), where);
            }
            for (Document r : docs(o.get("rules"))) checkExpr(def, o, r.getString("expr"), ok + " rule");
            for (Document r : docs(o.get("businessRules"))) {
                checkExpr(def, o, r.getString("when"), ok + " business rule");
                if (r.get("set") instanceof Document sd) for (String k : sd.keySet()) checkExpr(def, o, sd.getString(k), ok + " rule " + k);
            }
            for (Document n : docs(o.get("notifications"))) {
                refuse(n.getString("when"), ok + " notification");
                Set<String> hidden = hiddenFromMembers(def, o);
                for (String k : ownRefs(n.getString("message"))) if (hidden.contains(k)) throw OpsException.invalid("INVALID_RULE", ok + ": a notification can't include '" + k + "', which reads objects that not everyone may see.");
            }
            for (Document r : docs(o.get("businessRules"))) if (r.get("set") instanceof Document sd) for (String k : sd.keySet()) {
                Document target = field(o, k);
                if (target != null && !Boolean.TRUE.equals(target.getBoolean("managerOnly")) && restricted(def, o, sd.getString(k), 0)) throw OpsException.invalid("INVALID_RULE", ok + ": a rule can't copy a value that not everyone may see into '" + k + "'. Make that field manager-only.");
            }
        }
        // chains: a formula that reads another formula that reads other objects, and so on
        Map<String, Set<String>> edges = new LinkedHashMap<>();
        for (Document o : docs(def.get("objects"))) for (Document f : docs(o.get("fields"))) if (isDerived(o, f)) edges.put(o.getString("key") + "." + f.getString("key"), targets(def, o, f.getString("formula")));
        Map<String, Integer> depth = new HashMap<>(); Set<String> onPath = new HashSet<>();
        for (String n : edges.keySet()) chain(n, edges, depth, onPath);
    }

    private static int chain(String node, Map<String, Set<String>> edges, Map<String, Integer> depth, Set<String> onPath) {
        if (!edges.containsKey(node)) return 0;                 // a stored field or a formula over its own record: nothing further to read
        if (depth.containsKey(node)) return depth.get(node);
        if (!onPath.add(node)) throw OpsException.invalid("INVALID_FORMULA", node + " ends up depending on itself through other objects. A formula can't be circular.");
        int d = 1;
        for (String t : edges.get(node)) d = Math.max(d, 1 + chain(t, edges, depth, onPath));
        onPath.remove(node);
        if (d > MAX_CHAIN) throw OpsException.invalid("INVALID_FORMULA", node + " chains through more than " + MAX_CHAIN + " formulas that read other objects. Simplify it.");
        depth.put(node, d); return d;
    }

    /** The "object.field" nodes a formula reads where those are themselves formulas (the only ones that can form a chain). */
    private static Set<String> targets(Document def, Document obj, String expr) {
        Set<String> out = new LinkedHashSet<>();
        for (String p : paths(expr)) { String[] seg = p.split("\\."); Document cur = obj; for (int i = 0; i < seg.length - 1 && cur != null; i++) { Document lf = field(cur, seg[i]); cur = lf == null ? null : object(def, lf.getString("lookup")); } if (cur != null && field(cur, seg[seg.length - 1]) != null) out.add(cur.getString("key") + "." + seg[seg.length - 1]); }
        for (Agg a : aggs(expr)) { Document ch = object(def, a.child()); if (ch != null && a.field() != null) out.add(a.child() + "." + a.field()); }
        for (String k : ownRefs(expr)) { Document g = field(obj, k); if (g != null && isDerived(obj, g)) out.add(obj.getString("key") + "." + k); }
        return out;
    }

    private static void refuse(String expr, String where) {
        if (usesCross(expr)) throw OpsException.invalid("INVALID_EXPRESSION", where + ": reading other objects is only allowed in formula fields, validation rules and business rules.");
    }

    /** Checks one expression (syntax, and that every cross-object reference is real). Used when saving a definition and by the preview. */
    static void checkExpr(Document def, Document obj, String expr, String where) {
        if (expr == null) return;
        List<Agg> as = aggs(expr);
        if (as.size() > MAX_AGGS) throw OpsException.invalid("INVALID_EXPRESSION", where + ": at most " + MAX_AGGS + " totals in one formula.");
        for (String p : paths(expr)) {
            String[] seg = p.split("\\.");
            if (seg.length - 1 > MAX_HOPS) throw OpsException.invalid("INVALID_EXPRESSION", where + ": {" + p + "} goes through more than " + MAX_HOPS + " links.");
            Document cur = obj;
            for (int i = 0; i < seg.length; i++) {
                Document f = field(cur, seg[i]);
                if (f == null) throw OpsException.invalid("INVALID_EXPRESSION", where + ": {" + p + "}: " + cur.getString("key") + " has no field '" + seg[i] + "'.");
                if (i < seg.length - 1) {
                    if (!"LOOKUP".equals(f.getString("type"))) throw OpsException.invalid("INVALID_EXPRESSION", where + ": {" + p + "}: '" + seg[i] + "' is not a link to another object (a LOOKUP field).");
                    cur = object(def, f.getString("lookup"));
                    if (cur == null) throw OpsException.invalid("INVALID_EXPRESSION", where + ": {" + p + "}: '" + seg[i] + "' links to an object that doesn't exist.");
                }
            }
        }
        for (Agg a : as) {
            Document child = object(def, a.child());
            if (child == null) throw OpsException.invalid("INVALID_EXPRESSION", where + ": " + a.fn() + " uses an object '" + a.child() + "' that doesn't exist.");
            Document lf = field(child, a.lookup());
            if (lf == null || !"LOOKUP".equals(lf.getString("type")) || !obj.getString("key").equals(lf.getString("lookup"))) throw OpsException.invalid("INVALID_EXPRESSION", where + ": '" + a.lookup() + "' in " + a.child() + " must be a LOOKUP field that points to " + obj.getString("key") + ".");
            if (a.fn().equals("countof")) { if (a.field() != null) throw OpsException.invalid("INVALID_EXPRESSION", where + ": countOf takes only the object and the link field."); }
            else {
                Document vf = a.field() == null ? null : field(child, a.field());
                if (vf == null) throw OpsException.invalid("INVALID_EXPRESSION", where + ": " + a.fn() + " needs a field of " + a.child() + " to add up.");
                boolean numeric = "NUMBER".equals(vf.getString("type")) || ("FORMULA".equals(vf.getString("type")) && "NUMBER".equals(vf.getString("resultType")));
                if (!numeric) throw OpsException.invalid("INVALID_EXPRESSION", where + ": " + a.fn() + " needs a number: '" + a.field() + "' in " + a.child() + " is not a number field (for a formula, set resultType to NUMBER).");
            }
        }
        try { LcExpr.check(rewrite(expr)); } catch (LcExpr.ExprException x) { throw OpsException.invalid("INVALID_EXPRESSION", where + ": " + x.getMessage()); }
    }

    // ───────────── who may see the result ─────────────
    /** Formulas that read objects or fields a plain member could not read are hidden from plain members (they are still worked out and kept for managers). */
    static Set<String> hiddenFromMembers(Document def, Document obj) {
        Set<String> out = new HashSet<>();
        for (Document f : docs(obj.get("fields"))) if (isDerived(obj, f) && restricted(def, obj, f.getString("formula"), 0)) out.add(f.getString("key"));
        return out;
    }
    private static boolean closed(Document o) { return o != null && ("MANAGER".equals(o.getString("readRoles")) || Boolean.TRUE.equals(o.getBoolean("ownOnly"))); }
    static boolean restricted(Document def, Document obj, String expr, int depth) {
        if (depth > MAX_CHAIN + 4) return true;
        for (String k : ownRefs(expr)) { Document g = field(obj, k); if (g != null && Boolean.TRUE.equals(g.getBoolean("managerOnly"))) return true; if (g != null && isDerived(obj, g) && restricted(def, obj, g.getString("formula"), depth + 1)) return true; }
        for (String p : paths(expr)) {
            String[] seg = p.split("\\."); Document cur = obj;
            for (int i = 0; i < seg.length && cur != null; i++) {
                Document f = field(cur, seg[i]); if (f == null) return true;
                if (Boolean.TRUE.equals(f.getBoolean("managerOnly"))) return true;
                if (i < seg.length - 1) { cur = object(def, f.getString("lookup")); if (closed(cur)) return true; }
                else if (isDerived(cur, f) && restricted(def, cur, f.getString("formula"), depth + 1)) return true;
            }
        }
        for (Agg a : aggs(expr)) {
            Document child = object(def, a.child()); if (child == null || closed(child)) return true;
            Document vf = a.field() == null ? null : field(child, a.field());
            if (vf != null && (Boolean.TRUE.equals(vf.getBoolean("managerOnly")) || (isDerived(child, vf) && restricted(def, child, vf.getString("formula"), depth + 1)))) return true;
        }
        return false;
    }

    // ───────────── working values out ─────────────
    /** One calculation session: reads are remembered and counted, and are limited to one workspace, app and environment. */
    static final class Run {
        private final OpsStore store; private final String org, appId, env; private final Document def;
        private final Map<String, Document> recs = new HashMap<>();
        private final Map<String, List<Document>> kids = new HashMap<>();
        private final Map<String, Object> fieldCache = new HashMap<>();
        private int queries;

        Run(OpsStore store, String org, String appId, String env, Document def) { this.store = store; this.org = org; this.appId = appId; this.env = env; this.def = def; }
        int queries() { return queries; }

        private void spend() { if (++queries > MAX_QUERIES) throw OpsException.conflict("TOO_MUCH_TO_CALCULATE", "This is too big to calculate in one go. Use a view to narrow it down."); }

        private Document record(String objectKey, String id) {
            if (id == null || id.isBlank() || id.length() > 100) return null;
            String ck = objectKey + "|" + id;
            if (recs.containsKey(ck)) return recs.get(ck);
            spend();
            Document r = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(org).and("appId").is(appId).and("env").is(env).and("objectKey").is(objectKey).and("_id").is(id)), Document.class, LowCodeService.RECS);
            recs.put(ck, r); return r;
        }

        private List<Document> children(String childObj, String lookupField, String parentId) {
            if (parentId == null) return List.of();
            String ck = childObj + "|" + lookupField + "|" + parentId;
            List<Document> hit = kids.get(ck); if (hit != null) return hit;
            spend();
            List<Document> list = store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("appId").is(appId).and("env").is(env).and("objectKey").is(childObj).and("data." + lookupField).is(parentId)).limit(MAX_CHILDREN + 1), Document.class, LowCodeService.RECS);
            if (list.size() > MAX_CHILDREN) throw OpsException.conflict("TOO_MUCH_TO_CALCULATE", "More than " + MAX_CHILDREN + " records point to one record, which is too many to add up.");
            kids.put(ck, list); return list;
        }

        /** Reads the related records for all of these parents in one go, so a long list does not cost one read per row. */
        void prefetch(Document obj, List<Document> parents) {
            Map<String, Set<String>> wanted = new LinkedHashMap<>();
            for (Document f : docs(obj.get("fields"))) if (isCrossFormula(f)) collect(obj, f.getString("formula"), wanted, 0);
            List<String> ids = parents.stream().map(p -> p.getString("_id")).toList();
            prefetchLinks(obj, parents);
            for (String spec : wanted.keySet()) {
                String[] s = spec.split("\\|"); if (ids.isEmpty()) continue;
                spend();
                List<Document> all = store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("appId").is(appId).and("env").is(env).and("objectKey").is(s[0]).and("data." + s[1]).in(ids)).limit(MAX_CHILDREN * 4 + 1), Document.class, LowCodeService.RECS);
                if (all.size() > MAX_CHILDREN * 4) throw OpsException.conflict("TOO_MUCH_TO_CALCULATE", "Too many related records to add up for this list. Use a view to narrow it down.");
                Map<String, List<Document>> by = new HashMap<>(); for (String id : ids) by.put(id, new ArrayList<>());
                for (Document c : all) { Object p = ((Document) c.get("data")).get(s[1]); if (p != null && by.containsKey(String.valueOf(p))) by.get(String.valueOf(p)).add(c); }
                for (Map.Entry<String, List<Document>> e : by.entrySet()) if (e.getValue().size() > MAX_CHILDREN) throw OpsException.conflict("TOO_MUCH_TO_CALCULATE", "More than " + MAX_CHILDREN + " records point to one record, which is too many to add up.");
                for (Map.Entry<String, List<Document>> e : by.entrySet()) kids.put(s[0] + "|" + s[1] + "|" + e.getKey(), e.getValue());
            }
        }
        /** Reads the first link of every path for all these records in one go (the next links are read per distinct record). */
        private void prefetchLinks(Document obj, List<Document> parents) {
            Map<String, Set<String>> byTarget = new LinkedHashMap<>();
            for (Document f : docs(obj.get("fields"))) {
                if (!isCrossFormula(f)) continue;
                for (String p : paths(f.getString("formula"))) {
                    String first = p.split("\\.")[0]; Document lf = field(obj, first); if (lf == null || !"LOOKUP".equals(lf.getString("type"))) continue;
                    Set<String> ids = byTarget.computeIfAbsent(lf.getString("lookup"), k -> new LinkedHashSet<>());
                    for (Document r : parents) { Object v = ((Document) r.get("data")).get(first); if (v != null && !recs.containsKey(lf.getString("lookup") + "|" + v)) ids.add(String.valueOf(v)); }
                }
            }
            for (Map.Entry<String, Set<String>> e : byTarget.entrySet()) {
                if (e.getValue().isEmpty()) continue; spend();
                List<Document> found = store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("appId").is(appId).and("env").is(env).and("objectKey").is(e.getKey()).and("_id").in(e.getValue())), Document.class, LowCodeService.RECS);
                Set<String> got = new HashSet<>();
                for (Document d : found) { recs.put(e.getKey() + "|" + d.getString("_id"), d); got.add(d.getString("_id")); }
                for (String id : e.getValue()) if (!got.contains(id)) recs.put(e.getKey() + "|" + id, null);
            }
        }
        private void collect(Document obj, String expr, Map<String, Set<String>> wanted, int depth) {
            if (depth > MAX_CHAIN) return;
            for (Agg a : aggs(expr)) wanted.computeIfAbsent(a.child() + "|" + a.lookup(), k -> new HashSet<>());
        }

        /** The value of one field of a record: stored, or worked out if it is a formula that reads other objects. */
        Object valueOf(Document obj, Document rec, String key, int depth) {
            Document f = field(obj, key); if (f == null) return null;
            if (!isDerived(obj, f)) return ((Document) rec.get("data")).get(key);
            if (depth > MAX_CHAIN + 4) throw OpsException.conflict("TOO_DEEP", "A formula reads through too many other formulas.");
            String id = rec.getString("_id"), ck = obj.getString("key") + "|" + id + "|" + key;
            if (id != null && fieldCache.containsKey(ck)) return fieldCache.get(ck);
            Object v = typed(f, eval(obj, (Document) rec.get("data"), id, f.getString("formula"), depth));
            if (id != null) fieldCache.put(ck, v);
            return v;
        }

        /** Works out an expression for a record (its own values in {@code data}, its id for totals) including anything it reads from other objects. */
        Object eval(Document obj, Document data, String recId, String expr, int depth) {
            Map<String, Object> vars = new HashMap<>(data);
            // a value of this record that is itself worked out from other objects must be current, not the stored copy
            Document self = new Document("_id", recId).append("data", data);
            for (String k : ownRefs(expr)) { Document g = field(obj, k); if (g != null && isDerived(obj, g)) vars.put(k, valueOf(obj, self, k, depth + 1)); }
            if (!usesCross(expr)) { try { return LcExpr.eval(expr, vars); } catch (LcExpr.ExprException e) { return null; } }
            for (String p : paths(expr)) vars.put(p, follow(obj, data, p.split("\\."), depth));
            List<Agg> as = aggs(expr);
            for (int i = 0; i < as.size(); i++) vars.put("$agg" + i, total(as.get(i), recId, depth));
            try { return LcExpr.eval(rewrite(expr), vars); } catch (LcExpr.ExprException e) { return null; }
        }

        private Object follow(Document obj, Document data, String[] seg, int depth) {
            Document curObj = obj; Document curData = data;
            for (int i = 0; i < seg.length - 1; i++) {
                Document f = field(curObj, seg[i]); if (f == null) return null;
                Object id = curData.get(seg[i]); if (id == null) return null;
                Document next = object(def, f.getString("lookup")); if (next == null) return null;
                Document r = record(next.getString("key"), String.valueOf(id)); if (r == null) return null;
                curObj = next; curData = (Document) r.get("data");
                if (i == seg.length - 2) return valueOf(curObj, r, seg[seg.length - 1], depth + 1);
            }
            return null;
        }

        private Object total(Agg a, String parentId, int depth) {
            List<Document> rows = children(a.child(), a.lookup(), parentId);
            if (a.fn().equals("countof")) return BigDecimal.valueOf(rows.size());
            Document child = object(def, a.child()); BigDecimal sum = BigDecimal.ZERO, lo = null, hi = null; int n = 0;
            for (Document r : rows) {
                Object v = valueOf(child, r, a.field(), depth + 1); BigDecimal x = num(v); if (x == null) continue;
                sum = sum.add(x); n++; lo = lo == null || x.compareTo(lo) < 0 ? x : lo; hi = hi == null || x.compareTo(hi) > 0 ? x : hi;
            }
            return switch (a.fn()) { case "sumof" -> sum; case "avgof" -> n == 0 ? null : sum.divide(BigDecimal.valueOf(n), 4, RoundingMode.HALF_UP); case "minof" -> lo; default -> hi; };
        }
        private static BigDecimal num(Object v) {
            if (v == null) return null; if (v instanceof BigDecimal b) return b; if (v instanceof Decimal128 d) return d.bigDecimalValue();
            if (v instanceof Number n) return new BigDecimal(n.toString());
            try { return new BigDecimal(String.valueOf(v).trim()); } catch (NumberFormatException e) { return null; }
        }
    }
}
