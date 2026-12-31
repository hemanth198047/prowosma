package com.prowosma.backend.lowcode;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.*;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Low-code applications built by your own team. An app is a set of custom objects (tables) with typed fields, formulas, validation rules, business rules,
 * views, dashboards and an optional approval step. Everything is data plus a small safe expression language ({@link LcExpr}); tenant-authored apps cannot run code,
 * send queries to the database, or read anything outside their own records. Views and dashboards are computed here over the app's own records only.
 * Edit the draft and try it with sandbox records; publishing needs a second manager to approve, and each publish is a numbered version that can be rolled back.
 * Formulas may read linked records and totals of related records (see {@link LcRelations}); forms can be laid out in sections (the drag-and-drop designer is in the browser).
 * Roles are simple: members or managers of this module. Custom roles and outgoing e-mail are not built.
 */
@Service
public class LowCodeService {
    static final String APPS = "lc_apps", VERS = "lc_versions", RECS = "lc_records", UNIQ = "lc_uniq", NOTES = "lc_notifications";
    static final Set<String> TYPES = Set.of("TEXT", "NUMBER", "DATE", "BOOL", "SELECT", "LOOKUP", "FORMULA");
    private static final int MAX_OBJECTS = 30, MAX_FIELDS = 60, MAX_RECORDS = 10000;
    private final OpsStore store;
    public LowCodeService(OpsStore store) { this.store = store; }

    @SuppressWarnings("unchecked") private static List<Document> docs(Object v) { return v == null ? List.of() : (List<Document>) v; }
    private static String sha(String s) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); } catch (Exception e) { throw new IllegalStateException(e); } }

    // ───────────── apps and definitions ─────────────
    public Map<String, Object> createApp(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        Document def = b.get("template") != null ? template(str(b.get("template"))) : new Document("objects", new ArrayList<Document>()).append("dashboards", new ArrayList<Document>());
        Document a = new Document("name", text(b, "name", 80, true)).append("description", text(b, "description", 300, false)).append("draft", def).append("liveVersion", null).append("rev", 0);
        store.insert(c, APPS, a); return appView(a);
    }
    public Map<String, Object> importApp(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        Object def = b.get("definition"); if (!(def instanceof Map<?, ?> m)) throw OpsException.invalid("INVALID_APP", "The file has no definition.");
        Document d = toDoc(def); validate(d);
        Document a = new Document("name", text(b, "name", 80, true)).append("description", text(b, "description", 300, false)).append("draft", d).append("liveVersion", null).append("rev", 0);
        store.insert(c, APPS, a); return appView(a);
    }
    private static Document toDoc(Object o) { try { return Document.parse(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(o)); } catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw OpsException.invalid("INVALID_APP", "That isn't a valid definition."); } }
    private Map<String, Object> appView(Document a) { Map<String, Object> v = OpsStore.view(a); return v; }

    public List<Map<String, Object>> apps(OpsContext.Ctx c) { List<Map<String, Object>> out = new ArrayList<>(); for (Document a : store.list(c, APPS, null, Sort.by("name"), 200)) { Map<String, Object> v = OpsStore.view(a); v.remove("draft"); out.add(v); } return out; }
    public Map<String, Object> getApp(OpsContext.Ctx c, String id) { return OpsStore.view(store.get(c, APPS, id, "app")); }

    private Document app(OpsContext.Ctx c, String id) { return store.get(c, APPS, id, "app"); }
    private void saveApp(OpsContext.Ctx c, Document a) {
        int rev = a.getInteger("rev", 0); a.put("rev", rev + 1); a.put("updatedAt", new Date());
        if (store.mongo().replace(Query.query(Criteria.where("_id").is(a.getString("_id")).and("organizationId").is(c.org()).and("rev").is(rev)), a, APPS).getModifiedCount() != 1) throw OpsException.conflict("ALREADY_CHANGED", "Someone else changed this app. Reload and try again.");
    }

    /** Replaces the draft definition after checking every part of it. */
    public Map<String, Object> saveDraft(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager(); Document a = app(c, id); Object def = b.get("definition"); if (!(def instanceof Map)) throw OpsException.invalid("INVALID_APP", "No definition.");
        Document d = toDoc(def); validate(d);
        a.put("draft", d); a.remove("publishRequest"); saveApp(c, a); store.audit(c, "lowcode", "app", id, "DRAFT_SAVED", null); return OpsStore.view(a);
    }

    static void validate(Document def) {
        List<Document> objs = docs(def.get("objects")); if (objs.size() > MAX_OBJECTS) throw OpsException.invalid("TOO_MANY_OBJECTS", "At most " + MAX_OBJECTS + " objects.");
        Set<String> okeys = new HashSet<>(); for (Document o : objs) { String k = str(o.get("key")); if (!k.matches("[a-z][a-z0-9_]{1,29}") || !okeys.add(k)) throw OpsException.invalid("INVALID_OBJECT", "Object keys are unique lower-case words like 'visit_log'."); }
        for (Document o : objs) {
            String ok = o.getString("key"); if (str(o.get("label")).isBlank()) throw OpsException.invalid("INVALID_OBJECT", ok + " needs a label.");
            List<Document> fs = docs(o.get("fields")); if (fs.isEmpty() || fs.size() > MAX_FIELDS) throw OpsException.invalid("INVALID_FIELDS", ok + " needs between 1 and " + MAX_FIELDS + " fields.");
            Set<String> seen = new LinkedHashSet<>();
            for (Document f : fs) {
                String k = str(f.get("key")), t = str(f.get("type")); if (!k.matches("[A-Za-z][A-Za-z0-9_]{0,39}") || seen.contains(k)) throw OpsException.invalid("INVALID_FIELD", ok + ": field keys are unique words like 'amount'. Check '" + k + "'."); if (!TYPES.contains(t)) throw OpsException.invalid("INVALID_FIELD", ok + "." + k + ": unknown type " + t + ".");
                if (t.equals("SELECT") && !(f.get("options") instanceof List<?> ol && !ol.isEmpty())) throw OpsException.invalid("INVALID_FIELD", ok + "." + k + " needs options.");
                if (t.equals("LOOKUP") && !okeys.contains(str(f.get("lookup")))) throw OpsException.invalid("INVALID_FIELD", ok + "." + k + " looks up an object that doesn't exist.");
                if (t.equals("FORMULA")) { exprOk(str(f.get("formula")), ok + "." + k); for (String r : refs(str(f.get("formula")))) if (!seen.contains(r)) throw OpsException.invalid("INVALID_FORMULA", ok + "." + k + " uses {" + r + "}, which must be listed above it."); }
                if (f.get("showIf") != null) exprOk(str(f.get("showIf")), ok + "." + k + " showIf");
                seen.add(k);
            }
            for (Document r : docs(o.get("rules"))) { exprOk(str(r.get("expr")), ok + " rule"); if (str(r.get("message")).isBlank()) throw OpsException.invalid("INVALID_RULE", ok + ": every rule needs a message."); }
            for (Document r : docs(o.get("businessRules"))) { exprOk(str(r.get("when")), ok + " business rule"); if (r.get("set") instanceof Document sd) for (String k : sd.keySet()) { if (!seen.contains(k)) throw OpsException.invalid("INVALID_RULE", ok + ": rule sets unknown field " + k + "."); exprOk(str(sd.get(k)), ok + " rule " + k); } }
            for (Document n : docs(o.get("notifications"))) { exprOk(str(n.get("when")), ok + " notification"); if (str(n.get("to")).isBlank() || str(n.get("message")).isBlank()) throw OpsException.invalid("INVALID_RULE", ok + ": a notification needs a recipient and a message."); }
            for (Document v : docs(o.get("views"))) if (str(v.get("name")).isBlank()) throw OpsException.invalid("INVALID_VIEW", ok + ": a view needs a name.");
            validateLayout(o, seen);
        }
        LcRelations.validate(def);
    }

    /** A layout arranges an object's fields into titled sections with 1 to 3 columns. Fields left out are shown after the sections, so adding a field never hides it. */
    private static void validateLayout(Document o, Set<String> fieldKeys) {
        Object lo = o.get("layout"); if (lo == null) return; String ok = o.getString("key");
        if (!(lo instanceof Document ld)) throw OpsException.invalid("INVALID_LAYOUT", ok + ": the layout isn't valid.");
        List<Document> secs = docs(ld.get("sections")); if (secs.size() > 12) throw OpsException.invalid("INVALID_LAYOUT", ok + ": at most 12 sections.");
        Set<String> placed = new HashSet<>();
        for (Document sec : secs) {
            if (str(sec.get("title")).length() > 80) throw OpsException.invalid("INVALID_LAYOUT", ok + ": a section title is at most 80 characters.");
            Object cols = sec.get("columns"); if (cols != null && !(cols instanceof Number n && n.intValue() >= 1 && n.intValue() <= 3)) throw OpsException.invalid("INVALID_LAYOUT", ok + ": a section has 1, 2 or 3 columns.");
            Object fl = sec.get("fields"); if (fl != null && !(fl instanceof List<?>)) throw OpsException.invalid("INVALID_LAYOUT", ok + ": a section's fields must be a list.");
            for (Object f : fl == null ? List.of() : (List<?>) fl) { String k = str(f); if (!fieldKeys.contains(k)) throw OpsException.invalid("INVALID_LAYOUT", ok + ": the layout uses a field '" + k + "' that doesn't exist."); if (!placed.add(k)) throw OpsException.invalid("INVALID_LAYOUT", ok + ": field '" + k + "' is placed twice."); }
        }
    }
    private static void exprOk(String e, String where) { try { LcExpr.check(LcRelations.rewrite(e)); } catch (LcExpr.ExprException x) { throw OpsException.invalid("INVALID_EXPRESSION", where + ": " + x.getMessage()); } }
    private static Set<String> refs(String e) { Set<String> r = new HashSet<>(); int i = 0; while ((i = e.indexOf('{', i)) >= 0) { int j = e.indexOf('}', i); if (j < 0) break; String k = e.substring(i + 1, j).trim(); if (!k.contains(".") && !k.startsWith("$")) r.add(k); i = j; } return r; }

    // ───────────── versions and publishing (maker and checker) ─────────────
    public Map<String, Object> requestPublish(OpsContext.Ctx c, String id) {
        c.requireManager(); Document a = app(c, id); validate((Document) a.get("draft"));
        a.put("publishRequest", new Document("by", c.email()).append("at", new Date())); saveApp(c, a); return OpsStore.view(a);
    }
    public Map<String, Object> approvePublish(OpsContext.Ctx c, String id) {
        c.requireManager(); Document a = app(c, id); Document pr = a.get("publishRequest", Document.class); if (pr == null) throw OpsException.conflict("NO_REQUEST", "Nobody has asked to publish.");
        if (c.email().equalsIgnoreCase(pr.getString("by"))) throw OpsException.conflict("OWN_REQUEST", "Someone else must approve a publish you requested.");
        int version = (int) store.mongo().count(Query.query(Criteria.where("organizationId").is(c.org()).and("appId").is(id)), VERS) + 1;
        store.insert(c, VERS, new Document("appId", id).append("version", version).append("definition", a.get("draft")).append("requestedBy", pr.getString("by")).append("approvedBy", c.email()));
        a.put("liveVersion", version); a.remove("publishRequest"); saveApp(c, a); store.audit(c, "lowcode", "app", id, "PUBLISHED", "v" + version); return OpsStore.view(a);
    }
    public Map<String, Object> rejectPublish(OpsContext.Ctx c, String id) { c.requireManager(); Document a = app(c, id); a.remove("publishRequest"); saveApp(c, a); return OpsStore.view(a); }
    public List<Map<String, Object>> versions(OpsContext.Ctx c, String id) { List<Map<String, Object>> o = new ArrayList<>(); for (Document v : store.list(c, VERS, Criteria.where("appId").is(id), Sort.by(Sort.Direction.DESC, "version"), 100)) { Map<String, Object> m = OpsStore.view(v); m.remove("definition"); o.add(m); } return o; }
    /** Points the live app back at an earlier published version. Recorded in the audit log. */
    public Map<String, Object> rollback(OpsContext.Ctx c, String id, int version) {
        c.requireManager(); Document a = app(c, id); if (store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("appId").is(id).and("version").is(version)), Document.class, VERS) == null) throw OpsException.notFound("version");
        a.put("liveVersion", version); saveApp(c, a); store.audit(c, "lowcode", "app", id, "ROLLED_BACK", "v" + version); return OpsStore.view(a);
    }
    /** Copies a published version back into the draft so it can be edited. */
    public Map<String, Object> restoreDraft(OpsContext.Ctx c, String id, int version) {
        c.requireManager(); Document a = app(c, id); Document v = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("appId").is(id).and("version").is(version)), Document.class, VERS); if (v == null) throw OpsException.notFound("version");
        a.put("draft", v.get("definition")); a.remove("publishRequest"); saveApp(c, a); return OpsStore.view(a);
    }
    public Map<String, Object> export(OpsContext.Ctx c, String id, String which) {
        Document a = app(c, id); Object def = "live".equals(which) ? liveDef(c, a) : a.get("draft"); return Map.of("name", a.getString("name"), "definition", def, "note", "Definition only. Records are not included.");
    }

    private Document liveDef(OpsContext.Ctx c, Document a) {
        Integer v = a.getInteger("liveVersion"); if (v == null) throw OpsException.conflict("NOT_PUBLISHED", "This app hasn't been published yet.");
        return (Document) store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("appId").is(a.getString("_id")).and("version").is(v)), Document.class, VERS).get("definition");
    }
    private Document defFor(OpsContext.Ctx c, Document a, String env) { return "SANDBOX".equals(env) ? (Document) a.get("draft") : liveDef(c, a); }
    private static Document object(Document def, String key) { return docs(def.get("objects")).stream().filter(o -> key.equals(o.getString("key"))).findFirst().orElseThrow(() -> OpsException.notFound("object")); }

    /** What a signed-in person gets to build and use: the definition for the chosen environment, with manager-only fields removed for members. */
    public Map<String, Object> definition(OpsContext.Ctx c, String id, String env) {
        Document a = app(c, id); String e = env(env); Document def = defFor(c, a, e); if ("SANDBOX".equals(e) && !c.manager()) throw OpsException.forbidden("Only managers use the sandbox.");
        return Map.of("env", e, "definition", def, "liveVersion", Optional.ofNullable(a.get("liveVersion")).orElse("none"));
    }
    private static String env(String e) { return "SANDBOX".equalsIgnoreCase(e) ? "SANDBOX" : "LIVE"; }

    // ───────────── records ─────────────
    private boolean canWrite(OpsContext.Ctx c, Document obj) { return c.manager() || !"MANAGER".equals(obj.getString("writeRoles")); }
    private boolean canRead(OpsContext.Ctx c, Document obj) { return c.manager() || !"MANAGER".equals(obj.getString("readRoles")); }

    private Object coerce(Document f, Object raw, OpsContext.Ctx c, Document a, String env) {
        if (raw == null || (raw instanceof String s && s.isBlank())) return null; String k = f.getString("key"), label = f.getString("label") == null ? k : f.getString("label");
        switch (f.getString("type")) {
            case "TEXT" -> { String s = str(raw).trim(); int max = f.get("maxLength") == null ? 2000 : ((Number) f.get("maxLength")).intValue(); if (s.length() > Math.min(max, 5000)) throw OpsException.invalid("TOO_LONG", label + " is too long."); return s; }
            case "NUMBER" -> { BigDecimal n; try { n = new BigDecimal(str(raw).trim()); } catch (NumberFormatException e) { throw OpsException.invalid("NOT_A_NUMBER", label + " must be a number."); } if (f.get("min") != null && n.compareTo(new BigDecimal(str(f.get("min")))) < 0) throw OpsException.invalid("TOO_SMALL", label + " must be at least " + f.get("min") + "."); if (f.get("max") != null && n.compareTo(new BigDecimal(str(f.get("max")))) > 0) throw OpsException.invalid("TOO_BIG", label + " must be at most " + f.get("max") + "."); return dec(n.setScale(4, java.math.RoundingMode.HALF_UP)); }
            case "DATE" -> { try { return LocalDate.parse(str(raw)).toString(); } catch (RuntimeException e) { throw OpsException.invalid("NOT_A_DATE", label + " must be a date like 2026-12-31."); } }
            case "BOOL" -> { return Boolean.parseBoolean(str(raw)) || Boolean.TRUE.equals(raw); }
            case "SELECT" -> { String s = str(raw); boolean ok = false; if (f.get("options") instanceof List<?> l) for (Object o : l) if (str(o).equals(s)) ok = true; if (!ok) throw OpsException.invalid("NOT_AN_OPTION", label + " isn't one of the choices."); return s; }
            case "LOOKUP" -> { String id = str(raw); if (!store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("appId").is(a.getString("_id")).and("env").is(env).and("objectKey").is(f.getString("lookup")).and("_id").is(id)), RECS)) throw OpsException.invalid("UNKNOWN_RECORD", label + " points to a record that doesn't exist."); return id; }
            default -> { return raw; }
        }
    }
    private static Map<String, Object> vars(Document data) { return new HashMap<>(data); }
    private static Object fromExpr(Object v0, Document f) { Object v = LcRelations.typed(f, v0); if (v == null) return null; if (v instanceof BigDecimal b) return "NUMBER".equals(f.getString("type")) || "FORMULA".equals(f.getString("type")) ? dec(b.setScale(4, java.math.RoundingMode.HALF_UP)) : b.stripTrailingZeros().toPlainString(); return v; }

    private Document build(OpsContext.Ctx c, Document a, String env, Document def, Document obj, Map<String, Object> in, Document existing) {
        Document data = new Document(); boolean mgr = c.manager(); Map<String, Document> uniques = new LinkedHashMap<>();
        LcRelations.Run rel = new LcRelations.Run(store, c.org(), a.getString("_id"), env, def); String recId = existing == null ? null : existing.getString("_id");
        for (Document f : docs(obj.get("fields"))) {
            String k = f.getString("key"), t = f.getString("type"); Object val;
            if (t.equals("FORMULA")) { try { val = fromExpr(rel.eval(obj, data, recId, f.getString("formula"), 0), f); } catch (LcExpr.ExprException e) { val = null; } }
            else if (Boolean.TRUE.equals(f.getBoolean("managerOnly")) && !mgr) val = existing == null ? null : ((Document) existing.get("data")).get(k);
            else if (in.containsKey(k)) val = coerce(f, in.get(k), c, a, env); else val = existing == null ? null : ((Document) existing.get("data")).get(k);
            boolean visible = f.get("showIf") == null || LcExpr.truthy(safe(f.getString("showIf"), data));
            if (!visible) val = null;
            if (visible && val == null && Boolean.TRUE.equals(f.getBoolean("required")) && !t.equals("FORMULA")) throw OpsException.invalid("REQUIRED", (f.getString("label") == null ? k : f.getString("label")) + " is required.");
            if (val != null) data.put(k, val);
            if (val != null && Boolean.TRUE.equals(f.getBoolean("unique"))) uniques.put(k, f);
        }
        for (Document r : docs(obj.get("businessRules"))) if (LcExpr.truthy(rel.eval(obj, data, recId, r.getString("when"), 0)) && r.get("set") instanceof Document sd) for (String k : sd.keySet()) { Document f = docs(obj.get("fields")).stream().filter(x -> x.getString("key").equals(k)).findFirst().get(); Object v = fromExpr(rel.eval(obj, data, recId, sd.getString(k), 0), f); if (v == null) data.remove(k); else data.put(k, "NUMBER".equals(f.getString("type")) || "FORMULA".equals(f.getString("type")) ? (v instanceof Decimal128 ? v : coerce(f, v, c, a, env)) : v); }
        for (Document f : docs(obj.get("fields"))) if ("FORMULA".equals(f.getString("type"))) { Object v = fromExpr(rel.eval(obj, data, recId, f.getString("formula"), 0), f); if (v == null) data.remove(f.getString("key")); else data.put(f.getString("key"), v); }
        for (Document r : docs(obj.get("rules"))) if (!LcExpr.truthy(rel.eval(obj, data, recId, r.getString("expr"), 0))) throw OpsException.invalid("RULE_FAILED", r.getString("message"));
        Document rec = existing != null ? existing : new Document("appId", a.getString("_id")).append("env", env).append("objectKey", obj.getString("key")).append("approvalStatus", "NONE").append("rev", 0);
        rec.put("data", data); rec.put("_uniques", uniques.keySet().stream().toList()); return rec;
    }
    private static Object safe(String e, Document data) { try { return LcExpr.eval(e, vars(data)); } catch (LcExpr.ExprException x) { return null; } }
    private String uniqKey(OpsContext.Ctx c, Document rec, String field, Object value) { return sha(c.org() + "|" + rec.getString("appId") + "|" + rec.getString("env") + "|" + rec.getString("objectKey") + "|" + field + "|" + String.valueOf(value instanceof Decimal128 d ? d.bigDecimalValue().stripTrailingZeros().toPlainString() : value).toLowerCase(Locale.ROOT)); }

    private void claimUniques(OpsContext.Ctx c, Document rec, Document old) {
        List<String> taken = new ArrayList<>(); Document data = (Document) rec.get("data"), od = old == null ? new Document() : (Document) old.get("data");
        try { for (Object fo : (List<?>) rec.get("_uniques")) { String f = str(fo); Object nv = data.get(f), ov = od.get(f); if (nv == null || (ov != null && uniqKey(c, rec, f, ov).equals(uniqKey(c, rec, f, nv)))) continue; String key = uniqKey(c, rec, f, nv); store.mongo().insert(new Document("_id", key).append("organizationId", c.org()).append("recordId", rec.getString("_id")), UNIQ); taken.add(key); } }
        catch (DuplicateKeyException e) { for (String k : taken) store.mongo().remove(Query.query(Criteria.where("_id").is(k)), UNIQ); throw OpsException.conflict("DUPLICATE_VALUE", "Another record already has that value in a field that must be unique."); }
        for (Object fo : (List<?>) rec.get("_uniques")) { String f = str(fo); Object nv = data.get(f), ov = od.get(f); if (ov != null && (nv == null || !uniqKey(c, rec, f, ov).equals(uniqKey(c, rec, f, nv)))) store.mongo().remove(Query.query(Criteria.where("_id").is(uniqKey(c, rec, f, ov))), UNIQ); }
    }

    public Map<String, Object> create(OpsContext.Ctx c, String appId, String envIn, String objKey, Map<String, Object> in) {
        Document a = app(c, appId); String env = env(envIn); if ("SANDBOX".equals(env) && !c.manager()) throw OpsException.forbidden("Only managers use the sandbox.");
        Document def = defFor(c, a, env), obj = object(def, objKey); if (!canWrite(c, obj)) throw OpsException.forbidden("You can't add records here.");
        if (store.mongo().count(Query.query(Criteria.where("organizationId").is(c.org()).and("appId").is(appId).and("env").is(env)), RECS) >= MAX_RECORDS) throw OpsException.conflict("LIMIT", "This app has reached " + MAX_RECORDS + " records.");
        Document rec = build(c, a, env, def, obj, in, null); rec.put("_id", UUID.randomUUID().toString()); rec.put("organizationId", c.org()); rec.put("createdAt", new Date()); rec.put("createdBy", c.email());
        claimUniques(c, rec, null); try { store.mongo().insert(rec, RECS); } catch (RuntimeException e) { releaseUniques(c, rec); throw e; }
        notifications(c, a, obj, rec); return recView(c, obj, rec, hid(c, def, obj));
    }
    private void releaseUniques(OpsContext.Ctx c, Document rec) { Document d = (Document) rec.get("data"); for (Object fo : (List<?>) rec.get("_uniques")) if (d.get(str(fo)) != null) store.mongo().remove(Query.query(Criteria.where("_id").is(uniqKey(c, rec, str(fo), d.get(str(fo))))), UNIQ); }

    public Map<String, Object> update(OpsContext.Ctx c, String appId, String envIn, String recId, Map<String, Object> in) {
        Document a = app(c, appId); String env = env(envIn); Document def = defFor(c, a, env);
        Document rec = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("appId").is(appId).and("env").is(env).and("_id").is(recId)), Document.class, RECS); if (rec == null) throw OpsException.notFound("record");
        Document obj = object(def, rec.getString("objectKey")); if (!canWrite(c, obj)) throw OpsException.forbidden("You can't change records here.");
        if (!c.manager() && Boolean.TRUE.equals(obj.getBoolean("ownOnly")) && !c.email().equalsIgnoreCase(rec.getString("createdBy"))) throw OpsException.forbidden("You can only change your own records.");
        if ("APPROVED".equals(rec.getString("approvalStatus")) || "PENDING".equals(rec.getString("approvalStatus"))) throw OpsException.conflict("LOCKED", "This record is waiting for or has had a decision, so it can't be edited.");
        Document old = Document.parse(rec.toJson()); int rev = rec.getInteger("rev", 0);
        Document nr = build(c, a, env, def, obj, in, rec); claimUniques(c, nr, old);
        nr.put("rev", rev + 1); nr.put("updatedAt", new Date());
        if (store.mongo().replace(Query.query(Criteria.where("_id").is(recId).and("rev").is(rev)), nr, RECS).getModifiedCount() != 1) { releaseUniquesNew(c, nr, old); throw OpsException.conflict("ALREADY_CHANGED", "Someone else changed this record. Reload and try again."); }
        notifications(c, a, obj, nr); return recView(c, obj, nr, hid(c, def, obj));
    }
    private void releaseUniquesNew(OpsContext.Ctx c, Document nr, Document old) { Document nd = (Document) nr.get("data"), od = (Document) old.get("data"); for (Object fo : (List<?>) nr.get("_uniques")) { String f = str(fo); if (nd.get(f) != null && (od.get(f) == null || !uniqKey(c, nr, f, od.get(f)).equals(uniqKey(c, nr, f, nd.get(f))))) store.mongo().remove(Query.query(Criteria.where("_id").is(uniqKey(c, nr, f, nd.get(f)))), UNIQ); } }

    public Map<String, Object> delete(OpsContext.Ctx c, String appId, String envIn, String recId) {
        c.requireManager(); String env = env(envIn); Document rec = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("appId").is(appId).and("env").is(env).and("_id").is(recId)), Document.class, RECS); if (rec == null) throw OpsException.notFound("record");
        if ("LIVE".equals(env) && !"NONE".equals(rec.getString("approvalStatus"))) throw OpsException.conflict("HAS_APPROVAL", "A record that went through approval can't be deleted.");
        if (store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("appId").is(appId).and("env").is(env).and("data").exists(true).andOperator(Criteria.where("objectKey").ne(rec.getString("objectKey")))), RECS)) { for (Document o : store.list(c, RECS, Criteria.where("appId").is(appId).and("env").is(env), null, 5000)) for (Object v : ((Document) o.get("data")).values()) if (recId.equals(v)) throw OpsException.conflict("IN_USE", "Another record points to this one."); }
        releaseUniques(c, rec); store.mongo().remove(Query.query(Criteria.where("_id").is(recId)), RECS); store.audit(c, "lowcode", "record", recId, "DELETED", env); return Map.of("deleted", true);
    }

    private void notifications(OpsContext.Ctx c, Document a, Document obj, Document rec) {
        for (Document n : docs(obj.get("notifications"))) if (LcExpr.truthy(safe(n.getString("when"), (Document) rec.get("data")))) {
            String to = n.getString("to"); Object v = to.contains("@") ? to : ((Document) rec.get("data")).get(to); if (v == null || !str(v).contains("@")) continue; String msg = n.getString("message"); for (Map.Entry<String, Object> e : ((Document) rec.get("data")).entrySet()) msg = msg.replace("{" + e.getKey() + "}", String.valueOf(e.getValue() instanceof Decimal128 d ? d.bigDecimalValue().stripTrailingZeros().toPlainString() : e.getValue()));
            store.mongo().insert(new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("appId", a.getString("_id")).append("env", rec.getString("env")).append("recordId", rec.getString("_id")).append("to", str(v).toLowerCase(Locale.ROOT)).append("message", msg.length() > 500 ? msg.substring(0, 500) : msg).append("at", new Date()), NOTES);
        }
    }
    public List<Map<String, Object>> myNotifications(OpsContext.Ctx c) { return OpsStore.views(store.mongo().find(Query.query(Criteria.where("organizationId").is(c.org()).and("to").is(c.email())).with(Sort.by(Sort.Direction.DESC, "at")).limit(100), Document.class, NOTES)); }

    /** Approval for objects that have it switched on: submit, then a manager other than the creator decides. */
    public Map<String, Object> approval(OpsContext.Ctx c, String appId, String envIn, String recId, String action, String note) {
        Document a = app(c, appId); String env = env(envIn); Document def = defFor(c, a, env);
        Document rec = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("appId").is(appId).and("env").is(env).and("_id").is(recId)), Document.class, RECS); if (rec == null) throw OpsException.notFound("record");
        Document obj = object(def, rec.getString("objectKey")); if (!Boolean.TRUE.equals(obj.getBoolean("approval"))) throw OpsException.conflict("NO_APPROVAL", "This object doesn't use approval.");
        Update u; List<String> from;
        switch (action) {
            case "submit" -> { if (!c.manager() && !c.email().equalsIgnoreCase(rec.getString("createdBy"))) throw OpsException.forbidden("Only the creator or a manager can submit."); from = List.of("NONE", "REJECTED"); u = new Update().set("approvalStatus", "PENDING").set("submittedBy", c.email()); }
            case "approve", "reject" -> { c.requireManager(); if (c.email().equalsIgnoreCase(rec.getString("createdBy")) || c.email().equalsIgnoreCase(rec.getString("submittedBy"))) throw OpsException.conflict("OWN_RECORD", "Someone else must decide this."); if (action.equals("reject") && (note == null || note.trim().length() < 3)) throw OpsException.invalid("REASON_REQUIRED", "Give a reason."); from = List.of("PENDING"); u = new Update().set("approvalStatus", action.equals("approve") ? "APPROVED" : "REJECTED").set("decidedBy", c.email()).set("decisionNote", note); }
            default -> throw OpsException.invalid("UNKNOWN_ACTION", "Unknown action.");
        }
        if (store.mongo().updateFirst(Query.query(Criteria.where("_id").is(recId).and("approvalStatus").in(from)), u, RECS).getModifiedCount() != 1) throw OpsException.conflict("WRONG_STATE", "That isn't possible from the current state.");
        Document fresh = store.mongo().findOne(Query.query(Criteria.where("_id").is(recId)), Document.class, RECS); refresh(c, appId, env, def, obj, List.of(fresh));
        return recView(c, obj, fresh, hid(c, def, obj));
    }

    private Set<String> hid(OpsContext.Ctx c, Document def, Document obj) { return c.manager() ? Set.of() : LcRelations.hiddenFromMembers(def, obj); }

    /** Makes the values that depend on other objects current (they are worked out when shown, never trusted from storage). */
    private void refresh(OpsContext.Ctx c, String appId, String env, Document def, Document obj, List<Document> recs) {
        List<Document> cross = docs(obj.get("fields")).stream().filter(f -> LcRelations.isDerived(obj, f)).toList(); if (cross.isEmpty() || recs.isEmpty()) return;
        LcRelations.Run rel = new LcRelations.Run(store, c.org(), appId, env, def); rel.prefetch(obj, recs);
        for (Document r : recs) { Document d = (Document) r.get("data"); for (Document f : cross) { Object v = fromExpr(rel.valueOf(obj, r, f.getString("key"), 0), f); if (v == null) d.remove(f.getString("key")); else d.put(f.getString("key"), v); } }
    }

    private Map<String, Object> recView(OpsContext.Ctx c, Document obj, Document rec, Set<String> hidden) {
        Map<String, Object> out = new LinkedHashMap<>(); out.put("id", rec.getString("_id")); out.put("objectKey", rec.getString("objectKey")); out.put("approvalStatus", rec.getString("approvalStatus")); out.put("createdBy", rec.getString("createdBy")); out.put("createdAt", rec.get("createdAt") instanceof Date d ? d.toInstant().toString() : null);
        Map<String, Object> data = new LinkedHashMap<>(); Document d = (Document) rec.get("data");
        for (Document f : docs(obj.get("fields"))) { if ((Boolean.TRUE.equals(f.getBoolean("managerOnly")) && !c.manager()) || hidden.contains(f.getString("key"))) continue; Object v = d.get(f.getString("key")); if (v instanceof Decimal128 dd) v = dd.bigDecimalValue().stripTrailingZeros().toPlainString(); if (v != null) data.put(f.getString("key"), v); }
        out.put("data", data); return out;
    }

    // ───────────── listing, views, dashboards ─────────────
    private boolean match(Document f, Object have, Object want) {
        String op = str(f.get("op")); String h = have == null ? "" : String.valueOf(have instanceof Decimal128 dd ? dd.bigDecimalValue().stripTrailingZeros().toPlainString() : have), w = str(want);
        try { return switch (op) { case "EQ" -> h.equalsIgnoreCase(w); case "NE" -> !h.equalsIgnoreCase(w); case "CONTAINS" -> h.toLowerCase(Locale.ROOT).contains(w.toLowerCase(Locale.ROOT)); case "EMPTY" -> h.isEmpty(); case "NOT_EMPTY" -> !h.isEmpty(); case "GT" -> new BigDecimal(h).compareTo(new BigDecimal(w)) > 0; case "LT" -> new BigDecimal(h).compareTo(new BigDecimal(w)) < 0; case "BEFORE" -> h.compareTo(w) < 0; case "AFTER" -> h.compareTo(w) > 0; default -> true; }; } catch (NumberFormatException e) { return false; }
    }
    public List<Map<String, Object>> list(OpsContext.Ctx c, String appId, String envIn, String objKey, String viewName, String q) {
        Document a = app(c, appId); String env = env(envIn); if ("SANDBOX".equals(env) && !c.manager()) throw OpsException.forbidden("Only managers use the sandbox.");
        Document def = defFor(c, a, env), obj = object(def, objKey); if (!canRead(c, obj)) throw OpsException.forbidden("You can't see these records.");
        Criteria cr = Criteria.where("organizationId").is(c.org()).and("appId").is(appId).and("env").is(env).and("objectKey").is(objKey); if (!c.manager() && Boolean.TRUE.equals(obj.getBoolean("ownOnly"))) cr = cr.and("createdBy").is(c.email());
        List<Document> recs = store.mongo().find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(5000), Document.class, RECS);
        refresh(c, appId, env, def, obj, recs); Set<String> hidden = hid(c, def, obj);
        Document view = viewName == null || viewName.isBlank() ? null : docs(obj.get("views")).stream().filter(v -> viewName.equals(v.getString("name"))).findFirst().orElseThrow(() -> OpsException.notFound("view"));
        if (view != null) { List<Document> kept = new ArrayList<>(); outer: for (Document r : recs) { for (Document f : docs(view.get("filters"))) if (!match(f, ((Document) r.get("data")).get(f.getString("field")), f.get("value"))) continue outer; kept.add(r); } recs = kept; if (view.get("sortField") != null) { String sf = view.getString("sortField"); boolean desc = "DESC".equals(view.getString("sortDir")); recs.sort((x, y) -> { Object xv = ((Document) x.get("data")).get(sf), yv = ((Document) y.get("data")).get(sf); int cmpv = cmpv(xv, yv); return desc ? -cmpv : cmpv; }); } }
        if (q != null && !q.isBlank()) { String lq = q.toLowerCase(Locale.ROOT); recs = recs.stream().filter(r -> ((Map<?, ?>) recView(c, obj, r, hidden).get("data")).values().stream().anyMatch(v -> String.valueOf(v).toLowerCase(Locale.ROOT).contains(lq))).toList(); } // only what this person can see is searched
        List<Map<String, Object>> out = new ArrayList<>(); for (Document r : recs.stream().limit(2000).toList()) out.add(recView(c, obj, r, hidden)); return out;
    }
    private static int cmpv(Object a, Object b) { if (a == null || b == null) return a == b ? 0 : a == null ? 1 : -1; if (a instanceof Decimal128 x && b instanceof Decimal128 y) return x.bigDecimalValue().compareTo(y.bigDecimalValue()); return String.valueOf(a).compareTo(String.valueOf(b)); }

    public List<Map<String, Object>> dashboard(OpsContext.Ctx c, String appId, String envIn, String name) {
        Document a = app(c, appId); String env = env(envIn); Document def = defFor(c, a, env);
        Document dash = docs(def.get("dashboards")).stream().filter(d -> name.equals(d.getString("name"))).findFirst().orElseThrow(() -> OpsException.notFound("dashboard")); List<Map<String, Object>> out = new ArrayList<>();
        for (Document w : docs(dash.get("widgets"))) {
            List<Map<String, Object>> rows = list(c, appId, env, w.getString("object"), w.getString("view"), null); String type = w.getString("type"), field = w.getString("field"); Map<String, Object> m = new LinkedHashMap<>(); m.put("title", w.getString("title")); m.put("type", type);
            if ("COUNT".equals(type)) m.put("value", rows.size());
            else if ("SUM".equals(type) || "AVG".equals(type)) { BigDecimal s = BigDecimal.ZERO; int n = 0; for (Map<String, Object> r : rows) { Object v = ((Map<?, ?>) r.get("data")).get(field); if (v != null) { try { s = s.add(new BigDecimal(String.valueOf(v))); n++; } catch (NumberFormatException ignored) { } } } m.put("value", "SUM".equals(type) ? s : n == 0 ? null : s.divide(BigDecimal.valueOf(n), 2, java.math.RoundingMode.HALF_UP)); }
            else { Map<String, Integer> g = new TreeMap<>(); for (Map<String, Object> r : rows) g.merge(String.valueOf(Optional.ofNullable(((Map<?, ?>) r.get("data")).get(field)).orElse("(empty)")), 1, Integer::sum); m.put("groups", g); }
            out.add(m);
        }
        return out;
    }

    /** Runs an expression against sample values so a builder can test it before saving. Nothing is stored. */
    public Map<String, Object> tryExpression(Map<String, Object> b) {
        try { Object v = LcExpr.eval(str(b.get("expr")), b.get("values") instanceof Map<?, ?> m ? new HashMap<String, Object>((Map<String, Object>) m) : new HashMap<>()); return Map.of("ok", true, "result", v == null ? "(empty)" : String.valueOf(v)); }
        catch (LcExpr.ExprException e) { return Map.of("ok", false, "error", e.getMessage()); }
    }

    /** Works out a formula for the draft, against an existing sandbox record (or an empty one), reading other objects for real. Nothing is stored. */
    public Map<String, Object> previewFormula(OpsContext.Ctx c, String appId, Map<String, Object> b) {
        c.requireManager(); Document a = app(c, appId); Document def = (Document) a.get("draft");
        Document obj = object(def, str(b.get("object"))); String expr = str(b.get("expr"));
        if (expr.length() > 400) throw OpsException.invalid("INVALID_EXPRESSION", "The expression is longer than 400 characters.");
        LcRelations.checkExpr(def, obj, expr, "preview"); // refuses anything that doesn't exist, with a plain reason
        Document rec = null; String rid = str(b.get("recordId"));
        if (!rid.isEmpty()) { rec = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("appId").is(appId).and("env").is("SANDBOX").and("objectKey").is(obj.getString("key")).and("_id").is(rid)), Document.class, RECS); if (rec == null) throw OpsException.notFound("sandbox record"); }
        LcRelations.Run rel = new LcRelations.Run(store, c.org(), appId, "SANDBOX", def);
        Object v = rel.eval(obj, rec == null ? new Document() : (Document) rec.get("data"), rec == null ? null : rec.getString("_id"), expr, 0);
        return Map.of("ok", true, "result", v == null ? "(empty)" : v instanceof BigDecimal n ? n.stripTrailingZeros().toPlainString() : String.valueOf(v), "reads", rel.queries());
    }

    // ───────────── templates ─────────────
    static Document template(String name) {
        return switch (name) {
            case "visitor_log" -> Document.parse("{objects:[{key:'visit',label:'Visit',fields:[{key:'visitor',label:'Visitor',type:'TEXT',required:true},{key:'company',label:'Company',type:'TEXT'},{key:'host',label:'Host email',type:'TEXT',required:true},{key:'arrived',label:'Arrived on',type:'DATE',required:true},{key:'purpose',label:'Purpose',type:'SELECT',options:['Meeting','Delivery','Interview','Other']},{key:'left',label:'Left on',type:'DATE'},{key:'days',label:'Days on site',type:'FORMULA',formula:'daysBetween({arrived},{left})'}],rules:[{expr:'isEmpty({left}) || {left} >= {arrived}',message:'Leaving can not be before arriving.'}],notifications:[{when:'true',to:'host',message:'{visitor} has arrived to see you.'}],views:[{name:'Still here',filters:[{field:'left',op:'EMPTY'}]}]}],dashboards:[{name:'Overview',widgets:[{title:'Visits',type:'COUNT',object:'visit'},{title:'By purpose',type:'BY_FIELD',object:'visit',field:'purpose'}]}]}");
            case "request_tracker" -> Document.parse("{objects:[{key:'request',label:'Request',approval:true,ownOnly:true,fields:[{key:'title',label:'What you need',type:'TEXT',required:true},{key:'cost',label:'Estimated cost',type:'NUMBER',min:0},{key:'urgent',label:'Urgent',type:'BOOL'},{key:'reason',label:'Why urgent',type:'TEXT',showIf:'{urgent} == true',required:true},{key:'tier',label:'Level',type:'FORMULA',formula:'if({cost} > 50000, \\'Senior\\', \\'Standard\\')'}],rules:[{expr:'isEmpty({cost}) || {cost} >= 0',message:'Cost cannot be negative.'}],views:[{name:'Big ones',filters:[{field:'cost',op:'GT',value:'50000'}],sortField:'cost',sortDir:'DESC'}]}],dashboards:[{name:'Overview',widgets:[{title:'Requests',type:'COUNT',object:'request'},{title:'Total cost',type:'SUM',object:'request',field:'cost'}]}]}");
            default -> throw OpsException.invalid("UNKNOWN_TEMPLATE", "Unknown template. Choose visitor_log or request_tracker.");
        };
    }
}
