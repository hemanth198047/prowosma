package com.prowosma.backend.forms;

import com.prowosma.backend.crm.app.CrmContext;
import com.prowosma.backend.crm.app.CrmLeads;
import com.prowosma.backend.crm.app.CrmServiceDesk;
import com.prowosma.backend.model.Task;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import com.prowosma.backend.service.TaskService;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Forms and surveys. The server decides everything that matters: which fields were visible, which pages were visited, what is required, what a calculated field comes to, and the quiz score.
 * Quiz answers and routing rules are never sent to someone filling the form in. A public form is reached only by its random key. An anonymous form stores no respondent.
 * Response limits are claimed atomically. File upload fields are limited to forms for workspace members (they point at the file library); a public form cannot have one.
 * Converting a response to a task, lead or ticket is done by a manager and goes through that module's own rules. Nothing is sent by email.
 */
@Service
public class FormService {
    static final String FORMS = "frm_forms", RESP = "frm_responses", DRAFTS = "frm_drafts";
    private static final Set<String> TYPES = Set.of("TEXT", "LONGTEXT", "NUMBER", "EMAIL", "DATE", "SELECT", "MULTI", "RATING", "YESNO", "FILE", "SIGNATURE", "CALC");
    private static final Map<String, Pattern> PRESETS = Map.of("PHONE", Pattern.compile("^[+0-9][0-9 ()-]{6,19}$"), "ALPHANUM", Pattern.compile("^[A-Za-z0-9]+$"), "POSTCODE", Pattern.compile("^[A-Za-z0-9 -]{3,10}$"));
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final SecureRandom RNG = new SecureRandom();

    private final OpsStore store;
    @Autowired(required = false) @Lazy private TaskService tasks;
    @Autowired(required = false) @Lazy private CrmContext crmContext;
    @Autowired(required = false) @Lazy private CrmLeads crmLeads;
    @Autowired(required = false) @Lazy private CrmServiceDesk crmDesk;

    public FormService(OpsStore store) { this.store = store; }

    private static String token() { byte[] b = new byte[18]; RNG.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    private static String sha(String s) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); } catch (Exception e) { throw new IllegalStateException(e); } }

    // ───────────── building ─────────────
    /** Builds and checks a form definition from a request body. Returns the pieces to store. */
    private Document buildDefinition(Map<String, Object> b, Document into) {
        into.put("title", text(b, "title", 150, true));
        if (b.containsKey("description")) into.put("description", text(b, "description", 1000, false));
        String vis = oneOf(b, "visibility", Set.of("PUBLIC", "PRIVATE"), into.getString("visibility") == null ? "PRIVATE" : into.getString("visibility"));
        into.put("visibility", vis);
        into.put("anonymous", Boolean.TRUE.equals(b.get("anonymous")) || "true".equals(str(b.get("anonymous"))) || (!b.containsKey("anonymous") && Boolean.TRUE.equals(into.getBoolean("anonymous"))));
        into.put("quiz", Boolean.TRUE.equals(b.get("quiz")) || "true".equals(str(b.get("quiz"))) || (!b.containsKey("quiz") && Boolean.TRUE.equals(into.getBoolean("quiz"))));
        into.put("showScore", !Boolean.FALSE.equals(b.get("showScore")));
        into.put("onePerPerson", Boolean.TRUE.equals(b.get("onePerPerson")) && vis.equals("PRIVATE") && !Boolean.TRUE.equals(into.getBoolean("anonymous")));
        into.put("needsApproval", Boolean.TRUE.equals(b.get("needsApproval")));
        if (b.containsKey("responseLimit")) { BigDecimal v = num(b.get("responseLimit"), "Response limit", 0, false, false); into.put("responseLimit", v == null ? null : v.intValue()); }
        if (b.containsKey("closesAt")) { var d = date(b.get("closesAt"), "Closing date", false); into.put("closesAt", d == null ? null : d.toString()); }
        if (b.containsKey("confirmation")) into.put("confirmation", text(b, "confirmation", 500, false));
        if (b.containsKey("pages")) {
            List<Document> pages = new ArrayList<>(); Set<String> ids = new HashSet<>(); int fieldCount = 0;
            List<Map<String, Object>> rawPages = maps(b.get("pages"));
            if (rawPages.isEmpty() || rawPages.size() > 30) throw FormLogic.bad("INVALID_PAGES", "A form has between 1 and 30 pages.");
            for (int pi = 0; pi < rawPages.size(); pi++) {
                Map<String, Object> rp = rawPages.get(pi);
                Document page = new Document("title", text(rp, "title", 100, false)); List<Document> fields = new ArrayList<>();
                for (Map<String, Object> rf : maps(rp.get("fields"))) {
                    String id = text(rf, "id", 40, true);
                    if (!id.matches("^[A-Za-z][A-Za-z0-9_]{0,39}$")) throw FormLogic.bad("INVALID_FIELD_ID", "A field id starts with a letter and uses letters, digits and _ (" + id + ").");
                    if (!ids.add(id)) throw FormLogic.bad("DUPLICATE_FIELD", "The field id " + id + " is used twice.");
                    if (++fieldCount > 200) throw FormLogic.bad("TOO_MANY_FIELDS", "At most 200 fields.");
                    String type = oneOf(rf, "type", TYPES, null);
                    if (type.equals("FILE") && vis.equals("PUBLIC")) throw FormLogic.bad("FILE_NOT_PUBLIC", "File upload is only for forms that members of the workspace fill in.");
                    Document f = new Document("id", id).append("type", type).append("label", text(rf, "label", 200, true)).append("required", Boolean.TRUE.equals(rf.get("required")) && !type.equals("CALC")).append("help", text(rf, "help", 300, false));
                    if (type.equals("SELECT") || type.equals("MULTI")) {
                        List<String> opts = new ArrayList<>(); for (Object o : (rf.get("options") instanceof List<?> l ? l : List.of())) { String s = str(o); if (!s.isEmpty() && s.length() <= 100) opts.add(s); }
                        if (opts.size() < 2 || opts.size() > 50 || new HashSet<>(opts).size() != opts.size()) throw FormLogic.bad("INVALID_OPTIONS", "Give 2 to 50 different options for " + id + ".");
                        f.append("options", opts);
                    }
                    Document v = new Document();
                    if (rf.get("min") != null && !str(rf.get("min")).isEmpty()) v.append("min", str(num(rf.get("min"), "Minimum", 4, true, true)));
                    if (rf.get("max") != null && !str(rf.get("max")).isEmpty()) v.append("max", str(num(rf.get("max"), "Maximum", 4, true, true)));
                    if (!str(rf.get("preset")).isEmpty()) { String pr = str(rf.get("preset")).toUpperCase(Locale.ROOT); if (!PRESETS.containsKey(pr)) throw FormLogic.bad("INVALID_PRESET", "Format must be PHONE, ALPHANUM or POSTCODE."); v.append("preset", pr); }
                    if (!str(rf.get("pattern")).isEmpty()) {
                        if (!type.equals("TEXT")) throw FormLogic.bad("INVALID_PATTERN", "A pattern can only be set on a short text field.");
                        if (v.containsKey("preset")) throw FormLogic.bad("INVALID_PATTERN", "Choose either a format or a pattern, not both.");
                        String pat = str(rf.get("pattern")); FormLogic.customPattern(pat); v.append("pattern", pat);
                        String hint = str(rf.get("patternHint")); if (hint.length() > 120) throw FormLogic.bad("INVALID_PATTERN", "The hint can be at most 120 characters."); if (!hint.isEmpty()) v.append("patternHint", hint);
                    }
                    if (!v.isEmpty()) f.append("validate", v);
                    if (type.equals("CALC")) { String ex = text(rf, "formula", 200, true); if (FormLogic.calc(ex.replaceAll("\\{[A-Za-z][A-Za-z0-9_]*}", "1"), Map.of()) == null && !ex.contains("/")) throw FormLogic.bad("INVALID_FORMULA", "That formula can't be read."); f.append("formula", ex); }
                    if (rf.get("visibleIf") instanceof Map<?, ?> vm) f.append("visibleIf", cond(vm, ids));
                    if (rf.get("mapTo") != null) f.append("mapTo", oneOf(rf, "mapTo", Set.of("NAME", "EMAIL", "PHONE", "COMPANY", "SUBJECT", "DESCRIPTION", "TITLE"), null));
                    if (rf.get("score") instanceof Map<?, ?> sm) {
                        List<String> correct = new ArrayList<>(); for (Object o : (sm.get("correct") instanceof List<?> l ? l : List.of())) correct.add(str(o));
                        if (correct.isEmpty()) throw FormLogic.bad("INVALID_SCORE", "Give the correct answer for " + id + ".");
                        f.append("score", new Document("correct", correct).append("points", num(sm.get("points") == null ? "1" : sm.get("points"), "Points", 2, false, true).toPlainString()));
                    }
                    fields.add(f);
                }
                page.append("fields", fields);
                List<Document> branches = new ArrayList<>();
                for (Map<String, Object> br : maps(rp.get("branches"))) {
                    Document c = cond(br, ids);
                    int go = num(br.get("goto"), "Go to page", 0, true, true).intValue();
                    if (go <= pi || go > rawPages.size()) throw FormLogic.bad("INVALID_BRANCH", "A branch on page " + (pi + 1) + " can only jump forward (to a later page, or past the last page to finish).");
                    branches.add(c.append("goto", go));
                }
                page.append("branches", branches);
                pages.add(page);
            }
            into.put("pages", pages);
        }
        if (b.containsKey("routing")) {
            List<Document> rules = new ArrayList<>();
            for (Map<String, Object> r : maps(b.get("routing"))) {
                String to = text(r, "assignTo", 254, true).toLowerCase(Locale.ROOT);
                if (!EMAIL.matcher(to).matches()) throw FormLogic.bad("INVALID_EMAIL", "Route to an email address.");
                rules.add(new Document("field", text(r, "field", 40, true)).append("op", "EQ").append("value", text(r, "value", 100, true)).append("assignTo", to));
            }
            if (rules.size() > 50) throw FormLogic.bad("TOO_MANY_RULES", "At most 50 routing rules.");
            into.put("routing", rules);
        }
        return into;
    }

    private Document cond(Map<?, ?> m, Set<String> knownIds) {
        String field = str(m.get("field"));
        if (!knownIds.contains(field)) throw FormLogic.bad("UNKNOWN_FIELD", "A condition points at " + (field.isEmpty() ? "no field" : field) + ", which isn't an earlier field.");
        String op = str(m.get("op")).isEmpty() ? "EQ" : str(m.get("op")).toUpperCase(Locale.ROOT);
        if (!Set.of("EQ", "NE", "GT", "LT", "GTE", "LTE", "CONTAINS", "EMPTY", "NOT_EMPTY").contains(op)) throw FormLogic.bad("INVALID_OP", "Unknown condition " + op + ".");
        return new Document("field", field).append("op", op).append("value", str(m.get("value")));
    }

    public Map<String, Object> save(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d;
        if (id == null) {
            d = new Document("status", "DRAFT").append("responses", 0).append("_h_key", null).append("version", 1);
            d.put("pages", new ArrayList<Document>(List.of(new Document("title", "Page 1").append("fields", new ArrayList<Document>()).append("branches", new ArrayList<Document>()))));
        } else {
            d = store.get(c, FORMS, id, "form");
            if (!"DRAFT".equals(d.getString("status")) && b.containsKey("pages")) throw OpsException.conflict("LOCKED", "Questions can only be changed while the form is a draft. Make a copy to change a published form.");
        }
        buildDefinition(b, d);
        if (id == null) store.insert(c, FORMS, d); else store.save(FORMS, d);
        return adminView(d);
    }

    public Map<String, Object> publish(OpsContext.Ctx c, String id, boolean publish) {
        c.requireManager();
        Document d = store.get(c, FORMS, id, "form");
        if (publish) {
            int n = 0; for (Document p : FormLogic.list(d.get("pages"))) n += FormLogic.list(p.get("fields")).size();
            if (n == 0) throw OpsException.invalid("EMPTY_FORM", "Add at least one question first.");
            Update u = new Update().set("status", "PUBLISHED").set("publishedAt", now());
            if (d.getString("key") == null) u.set("key", token());
            if (!store.claim(c, FORMS, id, List.of("DRAFT", "CLOSED"), u)) throw OpsException.conflict("ALREADY_PUBLISHED", "That form is already published.");
        } else if (!store.claim(c, FORMS, id, List.of("PUBLISHED"), new Update().set("status", "CLOSED"))) throw OpsException.conflict("NOT_PUBLISHED", "That form isn't published.");
        store.audit(c, "forms", "form", id, publish ? "PUBLISHED" : "CLOSED", null);
        return adminView(store.get(c, FORMS, id, "form"));
    }

    public Map<String, Object> copy(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document d = store.get(c, FORMS, id, "form");
        Document n = new Document("title", d.getString("title") + " (copy)").append("description", d.get("description")).append("visibility", d.get("visibility")).append("anonymous", d.get("anonymous")).append("quiz", d.get("quiz")).append("showScore", d.get("showScore"))
                .append("onePerPerson", d.get("onePerPerson")).append("needsApproval", d.get("needsApproval")).append("pages", d.get("pages")).append("routing", d.get("routing")).append("status", "DRAFT").append("responses", 0).append("version", d.getInteger("version", 1) + 1);
        store.insert(c, FORMS, n);
        return adminView(n);
    }

    public List<Map<String, Object>> list(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : store.list(c, FORMS, c.manager() ? null : Criteria.where("status").is("PUBLISHED").and("visibility").is("PRIVATE"), Sort.by(Sort.Direction.DESC, "createdAt"), 500)) out.add(c.manager() ? adminView(d) : fillView(d));
        return out;
    }

    private Map<String, Object> adminView(Document d) { Map<String, Object> v = OpsStore.view(d); if (d.getString("key") != null) v.put("publicPath", "/f/" + d.getString("key")); return v; }

    /** What a person filling the form in may see: the questions, but never correct answers, routing or conversion settings. */
    private Map<String, Object> fillView(Document d) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", d.getString("_id")); v.put("title", d.getString("title")); v.put("description", d.get("description")); v.put("anonymous", Boolean.TRUE.equals(d.getBoolean("anonymous"))); v.put("quiz", Boolean.TRUE.equals(d.getBoolean("quiz"))); v.put("confirmation", d.get("confirmation"));
        List<Map<String, Object>> pages = new ArrayList<>();
        for (Document p : FormLogic.list(d.get("pages"))) {
            Map<String, Object> pm = new LinkedHashMap<>(); pm.put("title", p.get("title")); List<Map<String, Object>> fs = new ArrayList<>();
            for (Document f : FormLogic.list(p.get("fields"))) { Document c2 = new Document(f); c2.remove("score"); c2.remove("mapTo"); fs.add(OpsStore.view(c2)); }
            pm.put("fields", fs); pm.put("branches", OpsStore.views(FormLogic.list(p.get("branches")))); pages.add(pm);
        }
        v.put("pages", pages);
        return v;
    }

    // ───────────── templates ─────────────
    public List<Map<String, Object>> templates() {
        return List.of(
            Map.of("id", "feedback", "title", "Customer feedback", "description", "Rating and comments", "visibility", "PUBLIC", "pages", List.of(Map.of("title", "Feedback", "fields", List.of(
                Map.of("id", "rating", "type", "RATING", "label", "How was your experience (1 to 5)?", "required", true, "min", "1", "max", "5"),
                Map.of("id", "comment", "type", "LONGTEXT", "label", "Anything we should know?"),
                Map.of("id", "email", "type", "EMAIL", "label", "Your email (only if you want a reply)", "mapTo", "EMAIL"))))),
            Map.of("id", "event", "title", "Event registration", "description", "Name, email, and how many are coming", "visibility", "PUBLIC", "responseLimit", 100, "pages", List.of(Map.of("title", "Register", "fields", List.of(
                Map.of("id", "name", "type", "TEXT", "label", "Name", "required", true, "mapTo", "NAME"),
                Map.of("id", "email", "type", "EMAIL", "label", "Email", "required", true, "mapTo", "EMAIL"),
                Map.of("id", "guests", "type", "NUMBER", "label", "Guests", "min", "0", "max", "10"))))),
            Map.of("id", "itrequest", "title", "IT request", "description", "For people in the workspace", "visibility", "PRIVATE", "needsApproval", true, "pages", List.of(Map.of("title", "Request", "fields", List.of(
                Map.of("id", "subject", "type", "TEXT", "label", "What do you need?", "required", true, "mapTo", "SUBJECT"),
                Map.of("id", "kind", "type", "SELECT", "label", "Kind", "options", List.of("Laptop", "Software", "Access", "Other"), "required", true),
                Map.of("id", "why", "type", "LONGTEXT", "label", "Why?", "mapTo", "DESCRIPTION"))))));
    }

    // ───────────── filling in ─────────────
    public Map<String, Object> publicForm(String key) {
        Document d = byKey(key);
        return fillView(d);
    }

    public String publicFormId(String key) { return byKey(key).getString("_id"); }

    private Document byKey(String key) {
        if (key == null || key.length() < 16 || key.length() > 60) throw OpsException.notFound("form");
        Document d = store.mongo().findOne(Query.query(Criteria.where("key").is(key).and("visibility").is("PUBLIC").and("status").is("PUBLISHED")), Document.class, FORMS);
        if (d == null) throw OpsException.notFound("form");
        com.prowosma.backend.config.TenantGate.require(d.getString("organizationId"));
        return d;
    }

    public Map<String, Object> fillForm(OpsContext.Ctx c, String id) {
        Document d = store.get(c, FORMS, id, "form");
        if (!"PUBLISHED".equals(d.getString("status")) || !"PRIVATE".equals(d.getString("visibility"))) throw OpsException.notFound("form");
        return fillView(d);
    }

    public Map<String, Object> submitPublic(String key, Map<String, Object> body) {
        Document d = byKey(key);
        if (!str(body.get("website")).isEmpty()) return Map.of("ok", true); // hidden field only a program fills in
        return submitInto(d, d.getString("organizationId"), null, body);
    }

    public Map<String, Object> submitPrivate(OpsContext.Ctx c, String id, Map<String, Object> body) {
        Document d = store.get(c, FORMS, id, "form");
        if (!"PUBLISHED".equals(d.getString("status")) || !"PRIVATE".equals(d.getString("visibility"))) throw OpsException.notFound("form");
        return submitInto(d, c.org(), c, body);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> submitInto(Document form, String org, OpsContext.Ctx c, Map<String, Object> body) {
        if (form.getString("closesAt") != null && java.time.LocalDate.parse(form.getString("closesAt")).isBefore(java.time.LocalDate.now())) throw OpsException.conflict("FORM_CLOSED", "This form has closed.");
        Map<String, Object> raw = body.get("answers") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        List<Document> pages = FormLogic.list(form.get("pages"));
        Map<String, Object> answers = new LinkedHashMap<>();
        // answers are read page by page so a field hidden by an earlier answer is ignored
        for (Document f : allFields(pages)) { if (raw.containsKey(f.getString("id"))) answers.put(f.getString("id"), raw.get(f.getString("id"))); }
        List<Document> asked = new ArrayList<>();
        for (int pi : FormLogic.path(pages, answers)) for (Document f : FormLogic.list(pages.get(pi).get("fields"))) if (FormLogic.visible(f, answers)) asked.add(f);
        Map<String, Object> clean = new LinkedHashMap<>();
        for (Document f : asked) {
            String id = f.getString("id"), type = f.getString("type");
            if (type.equals("CALC")) { BigDecimal v = FormLogic.calc(f.getString("formula"), answers); if (v != null) clean.put(id, v.toPlainString()); answers.put(id, v == null ? null : v.toPlainString()); continue; }
            Object v = normalize(f, answers.get(id), c);
            if (v == null) { if (Boolean.TRUE.equals(f.getBoolean("required"))) throw OpsException.invalid("REQUIRED", f.getString("label") + " is required.").with("field", id); continue; }
            clean.put(id, v); answers.put(id, v);
        }
        Document r = new Document("formId", form.getString("_id")).append("answers", clean).append("status", Boolean.TRUE.equals(form.getBoolean("needsApproval")) ? "PENDING" : "NEW").append("organizationId", org).append("createdAt", new Date());
        if (Boolean.TRUE.equals(form.getBoolean("quiz"))) { BigDecimal[] s = FormLogic.score(allFields(pages), answers); r.append("score", s[0].toPlainString()).append("maxScore", s[1].toPlainString()); }
        if (c != null && !Boolean.TRUE.equals(form.getBoolean("anonymous"))) r.append("respondent", c.email());
        for (Document rule : FormLogic.list(form.get("routing"))) if (FormLogic.test(rule, answers)) { r.append("assignedTo", rule.getString("assignTo")); break; }
        r.put("_id", Boolean.TRUE.equals(form.getBoolean("onePerPerson")) && c != null ? form.getString("_id") + ":" + sha(c.email()) : UUID.randomUUID().toString());
        // claim a place before saving, so the limit holds when many people submit together
        Integer limit = form.getInteger("responseLimit");
        Query q = Query.query(Criteria.where("_id").is(form.getString("_id")).and("status").is("PUBLISHED"));
        if (limit != null) q.addCriteria(Criteria.where("responses").lt(limit));
        if (store.mongo().updateFirst(q, new Update().inc("responses", 1), FORMS).getModifiedCount() != 1) throw OpsException.conflict("FORM_FULL", "This form isn't taking more responses.");
        try { store.mongo().insert(r, RESP); }
        catch (org.springframework.dao.DuplicateKeyException e) { store.mongo().updateFirst(Query.query(Criteria.where("_id").is(form.getString("_id"))), new Update().inc("responses", -1), FORMS); throw OpsException.conflict("ALREADY_ANSWERED", "You've already answered this form."); }
        Map<String, Object> out = new LinkedHashMap<>(); out.put("ok", true); out.put("message", form.getString("confirmation"));
        if (r.get("score") != null && !Boolean.FALSE.equals(form.getBoolean("showScore"))) { out.put("score", new BigDecimal(r.getString("score"))); out.put("maxScore", new BigDecimal(r.getString("maxScore"))); }
        return out;
    }

    private static List<Document> allFields(List<Document> pages) { List<Document> out = new ArrayList<>(); for (Document p : pages) out.addAll(FormLogic.list(p.get("fields"))); return out; }

    /** Checks one answer against its question. Returns null for "no answer". */
    private Object normalize(Document f, Object a, OpsContext.Ctx c) {
        String type = f.getString("type");
        if (a == null || (a instanceof String s && s.trim().isEmpty()) || (a instanceof Collection<?> col && col.isEmpty())) return null;
        Document v = f.get("validate", Document.class);
        String id = f.getString("id");
        switch (type) {
            case "TEXT", "LONGTEXT" -> {
                String s = str(a); int max = type.equals("TEXT") ? 300 : 5000; if (s.length() > max) throw OpsException.invalid("TOO_LONG", f.getString("label") + " is too long.").with("field", id);
                if (v != null && v.getString("preset") != null && !PRESETS.get(v.getString("preset")).matcher(s).matches()) throw OpsException.invalid("BAD_FORMAT", f.getString("label") + " isn't in the expected format.").with("field", id);
                if (v != null && v.getString("pattern") != null) {
                    boolean ok; try { ok = FormLogic.fullMatch(java.util.regex.Pattern.compile(v.getString("pattern")), s); } catch (IllegalStateException e) { ok = false; }
                    if (!ok) throw OpsException.invalid("BAD_FORMAT", f.getString("label") + (v.getString("patternHint") != null ? ": " + v.getString("patternHint") : " isn't in the expected format.")).with("field", id);
                }
                return s;
            }
            case "EMAIL" -> { String s = str(a).toLowerCase(Locale.ROOT); if (!EMAIL.matcher(s).matches() || s.length() > 254) throw OpsException.invalid("BAD_EMAIL", "Enter a valid email for " + f.getString("label") + ".").with("field", id); return s; }
            case "DATE" -> { try { return java.time.LocalDate.parse(str(a)).toString(); } catch (RuntimeException e) { throw OpsException.invalid("BAD_DATE", "Enter a date like 2026-12-31 for " + f.getString("label") + ".").with("field", id); } }
            case "NUMBER", "RATING" -> {
                BigDecimal n; try { n = new BigDecimal(str(a)); } catch (NumberFormatException e) { throw OpsException.invalid("BAD_NUMBER", f.getString("label") + " must be a number.").with("field", id); }
                if (type.equals("RATING") && (n.compareTo(BigDecimal.ONE) < 0 || n.compareTo(new BigDecimal(v != null && v.getString("max") != null ? v.getString("max") : "5")) > 0 || n.stripTrailingZeros().scale() > 0)) throw OpsException.invalid("BAD_RATING", "Pick a whole-number rating.").with("field", id);
                if (v != null && v.getString("min") != null && n.compareTo(new BigDecimal(v.getString("min"))) < 0) throw OpsException.invalid("TOO_LOW", f.getString("label") + " must be at least " + v.getString("min") + ".").with("field", id);
                if (v != null && v.getString("max") != null && n.compareTo(new BigDecimal(v.getString("max"))) > 0) throw OpsException.invalid("TOO_HIGH", f.getString("label") + " must be at most " + v.getString("max") + ".").with("field", id);
                return n.stripTrailingZeros().toPlainString();
            }
            case "YESNO" -> { String s = str(a).toUpperCase(Locale.ROOT); if (!s.equals("YES") && !s.equals("NO")) throw OpsException.invalid("BAD_CHOICE", "Answer yes or no.").with("field", id); return s; }
            case "SELECT" -> { String s = str(a); if (!((List<?>) f.get("options")).contains(s)) throw OpsException.invalid("BAD_CHOICE", "Pick one of the listed options for " + f.getString("label") + ".").with("field", id); return s; }
            case "MULTI" -> {
                if (!(a instanceof Collection<?> col)) throw OpsException.invalid("BAD_CHOICE", "Pick from the listed options.").with("field", id);
                List<String> out = new ArrayList<>(); for (Object o : col) { String s = str(o); if (!((List<?>) f.get("options")).contains(s)) throw OpsException.invalid("BAD_CHOICE", "Pick only from the listed options.").with("field", id); if (!out.contains(s)) out.add(s); }
                return out;
            }
            case "SIGNATURE" -> {
                if (!(a instanceof Map<?, ?> m) || str(m.get("name")).length() < 2 || str(m.get("name")).length() > 100 || !(Boolean.TRUE.equals(m.get("consent")) || "true".equals(str(m.get("consent"))))) throw OpsException.invalid("BAD_SIGNATURE", "Type your full name and tick the box to sign.").with("field", id);
                return new Document("typedName", str(m.get("name"))).append("signedAt", Instant.now().toString()).append("method", "TYPED_NAME");
            }
            case "FILE" -> {
                if (c == null) throw OpsException.invalid("FILE_NOT_PUBLIC", "File upload isn't available here.");
                String fid = str(a);
                if (!store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(fid)), "file_items")) throw OpsException.invalid("FILE_NOT_FOUND", "That file isn't in the file library.").with("field", id);
                return fid;
            }
            default -> { return null; }
        }
    }

    // ───────────── save and resume ─────────────
    /** Saves a half-filled form and returns a one-time resume code. Only a hash of the code is kept; it works for 14 days. */
    public Map<String, Object> saveDraftPublic(String key, Map<String, Object> body) {
        Document form = byKey(key);
        return saveDraft(form, form.getString("organizationId"), body);
    }

    public Map<String, Object> saveDraftPrivate(OpsContext.Ctx c, String id, Map<String, Object> body) {
        Document form = store.get(c, FORMS, id, "form");
        if (!"PUBLISHED".equals(form.getString("status"))) throw OpsException.notFound("form");
        return saveDraft(form, c.org(), body);
    }

    private Map<String, Object> saveDraft(Document form, String org, Map<String, Object> body) {
        Object a = body.get("answers");
        if (!(a instanceof Map<?, ?> m) || m.size() > 200 || m.toString().length() > 60000) throw OpsException.invalid("BAD_DRAFT", "Nothing to save, or too much to save.");
        String code = token();
        Document d = new Document("_id", UUID.randomUUID().toString()).append("organizationId", org).append("formId", form.getString("_id")).append("_h_code", sha(code)).append("answers", new Document((Map<String, Object>) m)).append("createdAt", new Date()).append("expiresAt", Date.from(Instant.now().plus(14, ChronoUnit.DAYS)));
        store.mongo().insert(d, DRAFTS);
        return Map.of("resumeCode", code, "expiresInDays", 14);
    }

    public Map<String, Object> resume(String formId, String code) {
        Document d = store.mongo().findOne(Query.query(Criteria.where("formId").is(formId).and("_h_code").is(sha(str(code))).and("expiresAt").gt(new Date())), Document.class, DRAFTS);
        if (d == null) throw OpsException.notFound("saved answers");
        return Map.of("answers", OpsStore.view(d.get("answers", Document.class)));
    }

    // ───────────── responses ─────────────
    public List<Map<String, Object>> responses(OpsContext.Ctx c, String formId, String status) {
        c.requireManager();
        store.get(c, FORMS, formId, "form");
        Criteria cr = Criteria.where("formId").is(formId); if (status != null && !status.isBlank()) cr = cr.and("status").is(status.toUpperCase(Locale.ROOT));
        return OpsStore.views(store.list(c, RESP, cr, Sort.by(Sort.Direction.DESC, "createdAt"), 2000));
    }

    public Map<String, Object> decide(OpsContext.Ctx c, String rid, boolean approve, String note) {
        c.requireManager();
        Document r = store.get(c, RESP, rid, "response");
        if (c.email().equals(r.getString("respondent"))) throw OpsException.forbidden("You can't decide on your own response.");
        if (!approve && (note == null || note.trim().length() < 5)) throw OpsException.invalid("REASON_REQUIRED", "Give a short reason.");
        if (!store.claim(c, RESP, rid, List.of("PENDING"), new Update().set("status", approve ? "APPROVED" : "REJECTED").set("decidedBy", c.email()).set("decisionNote", note))) throw OpsException.conflict("NOT_PENDING", "That response isn't waiting for a decision.");
        store.audit(c, "forms", "response", rid, approve ? "APPROVED" : "REJECTED", note);
        return OpsStore.view(store.get(c, RESP, rid, "response"));
    }

    /** Turns a response into a task, a CRM lead or a CRM ticket, using the form's field mappings. Each conversion happens once per response and goes through that module's own checks. */
    public Map<String, Object> convert(OpsContext.Ctx c, String rid, String target) {
        c.requireManager();
        Document r = store.get(c, RESP, rid, "response");
        Document form = store.get(c, FORMS, r.getString("formId"), "form");
        if (Set.of("PENDING", "REJECTED").contains(r.getString("status"))) throw OpsException.conflict("NOT_APPROVED", "Approve the response before converting it.");
        for (Document done : FormLogic.list(r.get("converted"))) if (done.getString("type").equals(target)) throw OpsException.conflict("ALREADY_CONVERTED", "This response was already turned into a " + target.toLowerCase(Locale.ROOT) + ".");
        Map<String, String> m = new HashMap<>(); StringBuilder all = new StringBuilder();
        Document ans = r.get("answers", Document.class);
        for (Document f : allFields(FormLogic.list(form.get("pages")))) {
            Object v = ans.get(f.getString("id")); if (v == null || v instanceof Document) continue;
            String s = v instanceof Collection<?> col ? String.join(", ", col.stream().map(String::valueOf).toList()) : String.valueOf(v);
            if (f.getString("mapTo") != null) m.putIfAbsent(f.getString("mapTo"), s);
            all.append(f.getString("label")).append(": ").append(s).append('\n');
        }
        String detail = m.getOrDefault("DESCRIPTION", all.toString());
        String createdId;
        switch (target) {
            case "TASK" -> {
                if (tasks == null) throw OpsException.invalid("UNAVAILABLE", "Tasks aren't available.");
                Task t = new Task(); t.setTitle((m.getOrDefault("TITLE", m.getOrDefault("SUBJECT", form.getString("title") + " response"))).substring(0, Math.min(200, m.getOrDefault("TITLE", m.getOrDefault("SUBJECT", form.getString("title") + " response")).length()))); t.setDescription(detail.length() > 4000 ? detail.substring(0, 4000) : detail);
                createdId = tasks.create(t).getId();
            }
            case "LEAD" -> {
                if (crmLeads == null || crmContext == null) throw OpsException.invalid("UNAVAILABLE", "CRM isn't available.");
                if (m.get("NAME") == null && m.get("EMAIL") == null) throw OpsException.invalid("NO_CONTACT", "Map a name or an email question on the form first.");
                Map<String, Object> body = new LinkedHashMap<>(); body.put("displayName", m.getOrDefault("NAME", m.get("EMAIL"))); if (m.get("EMAIL") != null) body.put("email", m.get("EMAIL")); if (m.get("PHONE") != null) body.put("phone", m.get("PHONE")); if (m.get("COMPANY") != null) body.put("companyName", m.get("COMPANY")); body.put("source", "FORM");
                createdId = crmLeads.create(crmContext.of(c.email()), body, false).getId();
            }
            case "TICKET" -> {
                if (crmDesk == null || crmContext == null) throw OpsException.invalid("UNAVAILABLE", "The service desk isn't available.");
                Map<String, Object> body = new LinkedHashMap<>(); body.put("subject", m.getOrDefault("SUBJECT", form.getString("title") + " response")); body.put("description", detail); body.put("priority", "MEDIUM");
                createdId = crmDesk.create(crmContext.of(c.email()), body).getId();
            }
            default -> throw OpsException.invalid("UNKNOWN_TARGET", "Convert to TASK, LEAD or TICKET.");
        }
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(rid)), new Update().push("converted", new Document("type", target).append("id", createdId).append("by", c.email()).append("at", new Date())), RESP);
        store.audit(c, "forms", "response", rid, "CONVERTED_" + target, createdId);
        return Map.of("type", target, "id", createdId);
    }

    // ───────────── analytics and export ─────────────
    public Map<String, Object> analytics(OpsContext.Ctx c, String formId) {
        c.requireManager();
        Document form = store.get(c, FORMS, formId, "form");
        List<Document> rs = store.list(c, RESP, Criteria.where("formId").is(formId), null, 5000);
        Map<String, Object> out = new LinkedHashMap<>(); out.put("responses", rs.size());
        BigDecimal scoreSum = BigDecimal.ZERO; int scored = 0, pending = 0;
        for (Document r : rs) { if (r.get("score") != null) { scoreSum = scoreSum.add(new BigDecimal(r.getString("score"))); scored++; } if ("PENDING".equals(r.getString("status"))) pending++; }
        if (scored > 0) out.put("averageScore", scoreSum.divide(BigDecimal.valueOf(scored), 2, java.math.RoundingMode.HALF_UP));
        out.put("pendingApproval", pending);
        List<Map<String, Object>> qs = new ArrayList<>();
        for (Document f : allFields(FormLogic.list(form.get("pages")))) {
            Map<String, Object> q = new LinkedHashMap<>(); q.put("id", f.getString("id")); q.put("label", f.getString("label")); q.put("type", f.getString("type"));
            int answered = 0; Map<String, Integer> counts = new TreeMap<>(); BigDecimal sum = BigDecimal.ZERO; int nums = 0;
            for (Document r : rs) {
                Object v = r.get("answers", Document.class).get(f.getString("id")); if (v == null) continue; answered++;
                if (v instanceof Collection<?> col) for (Object o : col) counts.merge(String.valueOf(o), 1, Integer::sum);
                else if (Set.of("SELECT", "YESNO", "RATING").contains(f.getString("type"))) counts.merge(String.valueOf(v), 1, Integer::sum);
                if (Set.of("NUMBER", "RATING", "CALC").contains(f.getString("type"))) { try { sum = sum.add(new BigDecimal(String.valueOf(v))); nums++; } catch (NumberFormatException ignored) {} }
            }
            q.put("answered", answered); if (!counts.isEmpty()) q.put("counts", counts); if (nums > 0) q.put("average", sum.divide(BigDecimal.valueOf(nums), 2, java.math.RoundingMode.HALF_UP));
            qs.add(q);
        }
        out.put("questions", qs);
        return out;
    }

    public String exportCsv(OpsContext.Ctx c, String formId) {
        StringBuilder sb = new StringBuilder();
        try { exportCsv(c, formId, sb); } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        return sb.toString();
    }

    /** Writes the responses 1,000 at a time, so any number of responses is exported without being held in memory whole. */
    public void exportCsv(OpsContext.Ctx c, String formId, Appendable out) throws java.io.IOException {
        c.requireManager();
        Document form = store.get(c, FORMS, formId, "form");
        List<Document> fields = allFields(FormLogic.list(form.get("pages")));
        StringBuilder head = new StringBuilder("submitted_at,respondent,status,assigned_to,score");
        for (Document f : fields) head.append(',').append(csv(f.getString("label")));
        out.append(head).append('\n');
        final int page = 1000;
        for (int skip = 0; ; skip += page) {
            List<Document> rows = store.mongo().find(Query.query(new Criteria().andOperator(OpsStore.org(c), Criteria.where("formId").is(formId)))
                    .with(Sort.by("createdAt", "_id")).skip(skip).limit(page), Document.class, RESP);
            for (Document r : rows) {
                StringBuilder sb = new StringBuilder();
                sb.append(((Date) r.get("createdAt")).toInstant()).append(',').append(csv(r.getString("respondent"))).append(',').append(r.getString("status")).append(',').append(csv(r.getString("assignedTo"))).append(',').append(r.get("score") == null ? "" : r.getString("score"));
                Document a = r.get("answers", Document.class);
                for (Document f : fields) { Object v = a.get(f.getString("id")); String s = v == null ? "" : v instanceof Collection<?> col ? String.join("; ", col.stream().map(String::valueOf).toList()) : v instanceof Document d ? d.getString("typedName") : String.valueOf(v); sb.append(',').append(csv(s)); }
                out.append(sb).append('\n');
            }
            if (rows.size() < page) break;
        }
    }
}
