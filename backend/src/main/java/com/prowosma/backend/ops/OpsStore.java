package com.prowosma.backend.ops;

import org.bson.Document;
import org.bson.types.Decimal128;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Small shared toolkit for the document-style modules (expenses, assets, forms, shop and so on).
 * Every read and write is scoped to the workspace taken from the signed-in session. Money is BigDecimal stored as Decimal128.
 * Fields whose name starts with "_h_" hold hashes or secrets and are never returned by {@link #view}.
 */
@Component
public class OpsStore {
    private final MongoTemplate mongo;

    public OpsStore(MongoTemplate mongo) { this.mongo = mongo; }

    public MongoTemplate mongo() { return mongo; }
    public static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    // ───────────── reading input ─────────────
    public static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }

    public static String text(Map<String, Object> b, String key, int max, boolean required) {
        String v = str(b.get(key));
        if (v.isEmpty()) { if (required) throw OpsException.invalid("MISSING_" + key.toUpperCase(Locale.ROOT), "Enter " + key + "."); return null; }
        if (v.length() > max) throw OpsException.invalid("TOO_LONG_" + key.toUpperCase(Locale.ROOT), key + " can be at most " + max + " characters.");
        return v;
    }

    public static String oneOf(Map<String, Object> b, String key, Set<String> allowed, String dflt) {
        String v = str(b.get(key)).toUpperCase(Locale.ROOT);
        if (v.isEmpty()) { if (dflt != null) return dflt; throw OpsException.invalid("MISSING_" + key.toUpperCase(Locale.ROOT), "Choose " + key + "."); }
        if (!allowed.contains(v)) throw OpsException.invalid("INVALID_" + key.toUpperCase(Locale.ROOT), key + " must be one of " + allowed + ".");
        return v;
    }

    /** Money or quantity: a plain decimal, scale at most {@code scale}, not above 999,999,999,999. */
    public static BigDecimal num(Object v, String label, int scale, boolean allowZero, boolean required) {
        String s = str(v);
        if (s.isEmpty()) { if (required) throw OpsException.invalid("MISSING_NUMBER", "Enter " + label + "."); return null; }
        BigDecimal d;
        try { d = new BigDecimal(s); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_NUMBER", label + " must be a number."); }
        if (d.signum() < 0 || (!allowZero && d.signum() == 0)) throw OpsException.invalid("INVALID_NUMBER", label + (allowZero ? " can't be negative." : " must be more than zero."));
        if (d.compareTo(new BigDecimal("999999999999")) > 0) throw OpsException.invalid("INVALID_NUMBER", label + " is too large.");
        return d.setScale(scale, RoundingMode.HALF_UP);
    }

    public static LocalDate date(Object v, String label, boolean required) {
        String s = str(v);
        if (s.isEmpty()) { if (required) throw OpsException.invalid("MISSING_DATE", "Enter " + label + "."); return null; }
        try { return LocalDate.parse(s); } catch (DateTimeParseException e) { throw OpsException.invalid("INVALID_DATE", label + " must be a date like 2026-12-31."); }
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> maps(Object v) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (v instanceof List<?> l) for (Object o : l) if (o instanceof Map<?, ?> m) out.add((Map<String, Object>) m);
        return out;
    }

    // ───────────── numbers read back from the database ─────────────
    public static BigDecimal bd(Object v) {
        if (v == null) return BigDecimal.ZERO;
        if (v instanceof Decimal128 d) return d.bigDecimalValue();
        if (v instanceof BigDecimal b) return b;
        if (v instanceof Number n) return new BigDecimal(n.toString());
        try { return new BigDecimal(String.valueOf(v)); } catch (NumberFormatException e) { return BigDecimal.ZERO; }
    }
    public static Decimal128 dec(BigDecimal v) { return new Decimal128(v); }

    // ───────────── documents ─────────────
    public Document insert(OpsContext.Ctx c, String coll, Document d) {
        if (d.get("_id") == null) d.put("_id", UUID.randomUUID().toString());
        d.put("organizationId", c.org());
        d.put("createdAt", new Date());
        d.put("createdBy", c.email());
        mongo.insert(d, coll);
        return d;
    }

    public Document find(OpsContext.Ctx c, String coll, String id) {
        if (id == null || id.length() > 200) return null;
        return mongo.findOne(Query.query(org(c).and("_id").is(id)), Document.class, coll);
    }

    public Document get(OpsContext.Ctx c, String coll, String id, String what) {
        Document d = find(c, coll, id);
        if (d == null) throw OpsException.notFound(what);
        return d;
    }

    public List<Document> list(OpsContext.Ctx c, String coll, Criteria extra, Sort sort, int limit) {
        Criteria cr = org(c);
        Query q = Query.query(extra == null ? cr : new Criteria().andOperator(cr, extra));
        if (sort != null) q.with(sort);
        return mongo.find(q.limit(Math.max(1, Math.min(limit, 5000))), Document.class, coll);
    }

    /** Every matching record, read 1,000 at a time in a stable order and handed on one by one: for exports that must not stop at the 5,000 a list returns. */
    public void each(OpsContext.Ctx c, String coll, Criteria extra, Sort sort, java.util.function.Consumer<Document> out) {
        Criteria cr = org(c);
        final int page = 1000;
        Sort stable = (sort == null ? Sort.unsorted() : sort).and(Sort.by("_id"));
        for (int skip = 0; ; skip += page) {
            Query q = Query.query(extra == null ? cr : new Criteria().andOperator(cr, extra)).with(stable).skip(skip).limit(page);
            List<Document> rows = mongo.find(q, Document.class, coll);
            rows.forEach(out);
            if (rows.size() < page) break;
        }
    }

    public void save(String coll, Document d) { d.put("updatedAt", new Date()); mongo.save(d, coll); }

    /** Changes a document only if it is still in one of the given statuses; false means someone else got there first. */
    public boolean claim(OpsContext.Ctx c, String coll, String id, Collection<String> fromStatuses, Update change) {
        change.set("updatedAt", new Date());
        return mongo.updateFirst(Query.query(org(c).and("_id").is(id).and("status").in(fromStatuses)), change, coll).getModifiedCount() == 1;
    }

    public void delete(OpsContext.Ctx c, String coll, String id) { mongo.remove(Query.query(org(c).and("_id").is(id)), coll); }

    public long next(OpsContext.Ctx c, String key) {
        Document d = mongo.findAndModify(Query.query(Criteria.where("_id").is(c.org() + ":" + key)), new Update().inc("value", 1).setOnInsert("organizationId", c.org()),
                FindAndModifyOptions.options().upsert(true).returnNew(true), Document.class, "ops_counters");
        return ((Number) d.get("value")).longValue();
    }

    public void audit(OpsContext.Ctx c, String module, String type, String id, String action, String note) {
        Document a = new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("module", module).append("type", type).append("refId", id)
                .append("action", action).append("by", c.email()).append("at", new Date());
        if (note != null && !note.isBlank()) a.append("note", note.length() > 500 ? note.substring(0, 500) : note);
        mongo.insert(a, "ops_audit");
    }

    public List<Map<String, Object>> history(OpsContext.Ctx c, String type, String id) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : mongo.find(Query.query(org(c).and("type").is(type).and("refId").is(id)).with(Sort.by("at")).limit(300), Document.class, "ops_audit")) out.add(view(d));
        return out;
    }

    // ───────────── output ─────────────
    public static Map<String, Object> view(Document d) { return d == null ? null : viewMap(d); }

    private static Map<String, Object> viewMap(Map<?, ?> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : m.entrySet()) {
            String k = String.valueOf(e.getKey());
            if (k.startsWith("_h_") || k.equals("organizationId")) continue;
            out.put(k.equals("_id") ? "id" : k, viewVal(e.getValue()));
        }
        return out;
    }

    private static Object viewVal(Object v) {
        if (v instanceof Decimal128 d) return d.bigDecimalValue();
        if (v instanceof Date d) return d.toInstant().toString();
        if (v instanceof Document d) return viewMap(d);
        if (v instanceof Map<?, ?> m) return viewMap(m);
        if (v instanceof List<?> l) { List<Object> o = new ArrayList<>(); for (Object x : l) o.add(viewVal(x)); return o; }
        return v;
    }

    public static List<Map<String, Object>> views(Collection<Document> ds) { List<Map<String, Object>> o = new ArrayList<>(); for (Document d : ds) o.add(view(d)); return o; }

    public static Date now() { return Date.from(Instant.now()); }

    public static String csv(String v) {
        String s = v == null ? "" : v;
        if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) s = "'" + s;
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }
}
