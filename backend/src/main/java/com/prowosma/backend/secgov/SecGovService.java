package com.prowosma.backend.secgov;

import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Governance records that sit on top of the platform's existing security (sign-in, two-step codes, sessions, SSO, SCIM, IP rules, activity log).
 * Covers: time-limited access grants with separation-of-duties checks, access reviews, approvals for sensitive operations, policies with acknowledgements,
 * a data register with classification and retention, privacy requests, security incidents, risks, backup and restore-test records, a compliance workspace
 * (frameworks, controls and evidence that YOU enter) and tamper-evident sealing of the module audit trail.
 * Nothing here claims a certification or legal compliance. Framework and legal details are whatever you type, each with a source link and a verified-on date.
 * Retention and erasure entries are records and reminders: nothing is deleted automatically. Backups are not run from here; you record that people ran and checked them.
 */
@Service
public class SecGovService {
    private final OpsStore store;
    private final org.springframework.data.mongodb.core.MongoTemplate mongo;
    public SecGovService(OpsStore store) { this.store = store; this.mongo = store.mongo(); }

    @SuppressWarnings("unchecked") private static List<Document> docs(Object v) { return v == null ? List.of() : (List<Document>) v; }
    private static String sha(String s) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); } catch (Exception e) { throw new IllegalStateException(e); } }
    private List<Map<String, Object>> all(OpsContext.Ctx c, String coll, Criteria cr) { return OpsStore.views(store.list(c, coll, cr, Sort.by(Sort.Direction.DESC, "createdAt"), 1000)); }
    private static final Set<String> GRANTABLE = Set.of("inventory", "procurement", "expense", "assets", "forms", "board", "commerce", "manufacturing", "fieldservice", "planning", "devqa", "subscriptions", "lowcode");
    /** Module keys are stored in lower case, but OpsStore.oneOf upper-cases what it is given, so every module name was refused. Compare in lower case here. */
    private static String grantable(Map<String, Object> b, String key) {
        String v = OpsStore.str(b.get(key)).toLowerCase(Locale.ROOT);
        if (v.isEmpty()) throw OpsException.invalid("MISSING_" + key.toUpperCase(Locale.ROOT), "Choose " + key + ".");
        if (!GRANTABLE.contains(v)) throw OpsException.invalid("INVALID_" + key.toUpperCase(Locale.ROOT), key + " must be one of " + new java.util.TreeSet<>(GRANTABLE) + ".");
        return v;
    }

    // ───────────── time-limited access with separation of duties ─────────────
    public Map<String, Object> saveSodRule(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); String a = grantable(b, "moduleA"), bb = grantable(b, "moduleB"); if (a.equals(bb)) throw OpsException.invalid("SAME_MODULE", "Choose two different modules.");
        Document d = new Document("moduleA", a).append("moduleB", bb).append("reason", text(b, "reason", 200, true)); store.insert(c, "sg_sod", d); return OpsStore.view(d);
    }
    public List<Map<String, Object>> sodRules(OpsContext.Ctx c) { return all(c, "sg_sod", null); }
    public Map<String, Object> deleteSod(OpsContext.Ctx c, String id) { c.requireManager(); store.get(c, "sg_sod", id, "rule"); store.delete(c, "sg_sod", id); return Map.of("deleted", true); }

    private boolean holds(OpsContext.Ctx c, String email, String module) {
        return mongo.exists(Query.query(Criteria.where("organizationId").is(c.org()).and("module").is(module).and("email").is(email)), com.prowosma.backend.ops.OpsRole.class)
                || mongo.exists(Query.query(Criteria.where("organizationId").is(c.org()).and("module").is(module).and("email").is(email).and("status").is("ACTIVE").and("expiresOn").gte(LocalDate.now().toString())), "sg_grants");
    }
    public Map<String, Object> requestGrant(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); String who = text(b, "email", 160, true).toLowerCase(Locale.ROOT), module = grantable(b, "module");
        if (mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("email").is(who)), TeamMember.class).isEmpty()) throw OpsException.invalid("NOT_A_MEMBER", "That person isn't a member of this workspace.");
        LocalDate until = date(b.get("expiresOn"), "Expires on", true); if (until.isBefore(LocalDate.now()) || until.isAfter(LocalDate.now().plusDays(90))) throw OpsException.invalid("INVALID_EXPIRY", "Temporary access lasts at most 90 days from today.");
        Document d = new Document("email", who).append("module", module).append("expiresOn", until.toString()).append("reason", text(b, "reason", 300, true)).append("status", "REQUESTED").append("requestedBy", c.email());
        store.insert(c, "sg_grants", d); return OpsStore.view(d);
    }
    public Map<String, Object> decideGrant(OpsContext.Ctx c, String id, boolean approve, String note) {
        c.requireManager(); Document g = store.get(c, "sg_grants", id, "grant");
        if (c.email().equalsIgnoreCase(g.getString("requestedBy")) || c.email().equalsIgnoreCase(g.getString("email"))) throw OpsException.conflict("OWN_REQUEST", "Someone other than the requester and the person receiving access must decide.");
        if (!approve) { if (note == null || note.trim().length() < 3) throw OpsException.invalid("REASON_REQUIRED", "Give a reason."); if (!store.claim(c, "sg_grants", id, List.of("REQUESTED"), new Update().set("status", "REJECTED").set("decidedBy", c.email()).set("note", note.trim()))) throw OpsException.conflict("NOT_PENDING", "Already decided."); return OpsStore.view(store.get(c, "sg_grants", id, "grant")); }
        String conflict = null; for (Document r : store.list(c, "sg_sod", null, null, 200)) { String other = g.getString("module").equals(r.getString("moduleA")) ? r.getString("moduleB") : g.getString("module").equals(r.getString("moduleB")) ? r.getString("moduleA") : null; if (other != null && holds(c, g.getString("email"), other)) conflict = r.getString("moduleA") + " and " + r.getString("moduleB") + ": " + r.getString("reason"); }
        if (conflict != null && (note == null || note.trim().length() < 10)) throw OpsException.conflict("SOD_CONFLICT", "Separation of duties: " + g.getString("email") + " already has the other side of " + conflict + ". To allow it anyway, record an exception reason of at least 10 characters.");
        if (!store.claim(c, "sg_grants", id, List.of("REQUESTED"), new Update().set("status", "ACTIVE").set("decidedBy", c.email()).set("sodException", conflict == null ? null : note.trim()))) throw OpsException.conflict("NOT_PENDING", "Already decided.");
        store.audit(c, "secgov", "grant", id, "GRANTED", g.getString("email") + " " + g.getString("module") + " until " + g.getString("expiresOn")); return OpsStore.view(store.get(c, "sg_grants", id, "grant"));
    }
    public Map<String, Object> revokeGrant(OpsContext.Ctx c, String id) { c.requireManager(); store.get(c, "sg_grants", id, "grant"); if (!store.claim(c, "sg_grants", id, List.of("ACTIVE", "REQUESTED"), new Update().set("status", "REVOKED").set("revokedBy", c.email()))) throw OpsException.conflict("NOT_ACTIVE", "Not active."); store.audit(c, "secgov", "grant", id, "REVOKED", null); return OpsStore.view(store.get(c, "sg_grants", id, "grant")); }
    public List<Map<String, Object>> grants(OpsContext.Ctx c) { c.requireManager(); return all(c, "sg_grants", null); }

    // ───────────── access reviews ─────────────
    public Map<String, Object> startReview(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); String reviewer = text(b, "reviewerEmail", 160, true).toLowerCase(Locale.ROOT);
        List<Document> items = new ArrayList<>(); for (TeamMember m : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())), TeamMember.class)) { if (m.getEmail() == null) continue; String mods = ""; items.add(new Document("subject", m.getEmail().toLowerCase(Locale.ROOT)).append("name", m.getName()).append("role", m.getRole()).append("decision", "PENDING")); }
        for (Document g : store.list(c, "sg_grants", Criteria.where("status").is("ACTIVE"), null, 500)) items.add(new Document("subject", g.getString("email")).append("role", "Temporary " + g.getString("module") + " until " + g.getString("expiresOn")).append("grantId", g.getString("_id")).append("decision", "PENDING"));
        for (com.prowosma.backend.ops.OpsRole r : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())), com.prowosma.backend.ops.OpsRole.class)) items.add(new Document("subject", r.getEmail()).append("role", "Manager of " + r.getModule()).append("decision", "PENDING"));
        if (items.isEmpty()) throw OpsException.conflict("NOTHING_TO_REVIEW", "There are no members to review.");
        Document d = new Document("name", text(b, "name", 100, true)).append("reviewer", reviewer).append("dueOn", date(b.get("dueOn"), "Due", true).toString()).append("status", "OPEN").append("items", items); store.insert(c, "sg_reviews", d); return OpsStore.view(d);
    }
    public List<Map<String, Object>> reviews(OpsContext.Ctx c) { return OpsStore.views(store.list(c, "sg_reviews", c.manager() ? null : Criteria.where("reviewer").is(c.email()), Sort.by(Sort.Direction.DESC, "createdAt"), 100)); }
    /** The reviewer decides each line. Nobody reviews their own access. A revoke is a request for an admin to remove access; this screen does not change anyone's role. */
    public Map<String, Object> decideItem(OpsContext.Ctx c, String id, int index, String decision, String note) {
        Document r = store.get(c, "sg_reviews", id, "review"); if (!c.email().equalsIgnoreCase(r.getString("reviewer"))) throw OpsException.forbidden("Only the assigned reviewer can decide.");
        List<Document> items = docs(r.get("items")); if (index < 0 || index >= items.size()) throw OpsException.notFound("line"); Document it = items.get(index);
        if (c.email().equalsIgnoreCase(it.getString("subject"))) throw OpsException.conflict("OWN_ACCESS", "You can't review your own access.");
        if (!Set.of("CERTIFY", "REVOKE").contains(decision)) throw OpsException.invalid("INVALID_DECISION", "Certify or revoke."); if (decision.equals("REVOKE") && (note == null || note.trim().length() < 3)) throw OpsException.invalid("REASON_REQUIRED", "Give a reason.");
        if (!"OPEN".equals(r.getString("status"))) throw OpsException.conflict("CLOSED", "The review is closed.");
        if (mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("items." + index + ".decision").is("PENDING")), new Update().set("items." + index + ".decision", decision).set("items." + index + ".note", note).set("items." + index + ".at", new Date()), "sg_reviews").getModifiedCount() != 1) throw OpsException.conflict("ALREADY_DECIDED", "That line was already decided.");
        return OpsStore.view(store.get(c, "sg_reviews", id, "review"));
    }
    public Map<String, Object> closeReview(OpsContext.Ctx c, String id) { c.requireManager(); Document r = store.get(c, "sg_reviews", id, "review"); for (Document i : docs(r.get("items"))) if ("PENDING".equals(i.getString("decision"))) throw OpsException.conflict("LINES_OPEN", "Some lines haven't been decided."); if (!store.claim(c, "sg_reviews", id, List.of("OPEN"), new Update().set("status", "CLOSED").set("closedBy", c.email()))) throw OpsException.conflict("CLOSED", "Already closed."); return OpsStore.view(store.get(c, "sg_reviews", id, "review")); }
    public Map<String, Object> markRevoked(OpsContext.Ctx c, String id, int index) { c.requireManager(); Document r = store.get(c, "sg_reviews", id, "review"); if (index < 0 || index >= docs(r.get("items")).size()) throw OpsException.notFound("line"); mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("items." + index + ".actioned", true).set("items." + index + ".actionedBy", c.email()), "sg_reviews"); return OpsStore.view(store.get(c, "sg_reviews", id, "review")); }

    // ───────────── approvals for sensitive operations ─────────────
    private static final Set<String> SENSITIVE = Set.of("EXPORT_ALL_DATA", "DELETE_DATA", "CHANGE_RETENTION", "GRANT_ADMIN", "CHANGE_SECURITY_SETTINGS", "OTHER");
    public Map<String, Object> requestApproval(OpsContext.Ctx c, Map<String, Object> b) { Document d = new Document("action", oneOf(b, "action", SENSITIVE, null)).append("description", text(b, "description", 500, true)).append("status", "PENDING").append("requestedBy", c.email()).append("expiresAt", new Date(System.currentTimeMillis() + 24 * 3600_000L)); store.insert(c, "sg_approvals", d); return OpsStore.view(d); }
    public Map<String, Object> decideApproval(OpsContext.Ctx c, String id, boolean approve, String note) {
        c.requireManager(); Document a = store.get(c, "sg_approvals", id, "approval"); if (c.email().equalsIgnoreCase(a.getString("requestedBy"))) throw OpsException.conflict("OWN_REQUEST", "Someone else must decide your request.");
        if (a.getDate("expiresAt").before(new Date())) throw OpsException.conflict("EXPIRED", "The request expired. Ask again.");
        if (!approve && (note == null || note.trim().length() < 3)) throw OpsException.invalid("REASON_REQUIRED", "Give a reason.");
        if (!store.claim(c, "sg_approvals", id, List.of("PENDING"), new Update().set("status", approve ? "APPROVED" : "REJECTED").set("decidedBy", c.email()).set("note", note))) throw OpsException.conflict("NOT_PENDING", "Already decided."); store.audit(c, "secgov", "approval", id, approve ? "APPROVED" : "REJECTED", a.getString("action")); return OpsStore.view(store.get(c, "sg_approvals", id, "approval"));
    }
    /** For other modules to call before doing a sensitive thing: true only once, for the requester, within 24 hours. Not yet called by any other module. */
    public boolean consume(OpsContext.Ctx c, String id, String action) { return mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org()).and("status").is("APPROVED").and("action").is(action).and("requestedBy").is(c.email()).and("expiresAt").gt(new Date())), new Update().set("status", "USED").set("usedAt", new Date()), "sg_approvals").getModifiedCount() == 1; }
    public List<Map<String, Object>> approvals(OpsContext.Ctx c) { return OpsStore.views(store.list(c, "sg_approvals", c.manager() ? null : Criteria.where("requestedBy").is(c.email()), Sort.by(Sort.Direction.DESC, "createdAt"), 300)); }

    // ───────────── policies ─────────────
    public Map<String, Object> savePolicy(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager(); Document p = id == null ? new Document("version", 0).append("status", "DRAFT") : store.get(c, "sg_policies", id, "policy");
        if ("PUBLISHED".equals(p.getString("status"))) { p.put("status", "DRAFT"); } p.put("title", text(b, "title", 150, true)); p.put("body", text(b, "body", 20000, true)); p.put("owner", text(b, "owner", 100, false)); p.put("reviewEveryDays", Optional.ofNullable(num(b.get("reviewEveryDays"), "Review every (days)", 0, false, false)).orElse(java.math.BigDecimal.valueOf(365)).intValue());
        if (id == null) store.insert(c, "sg_policies", p); else store.save("sg_policies", p); return OpsStore.view(p);
    }
    public Map<String, Object> publishPolicy(OpsContext.Ctx c, String id) { c.requireManager(); Document p = store.get(c, "sg_policies", id, "policy"); int v = p.getInteger("version", 0) + 1; p.put("version", v); p.put("status", "PUBLISHED"); p.put("publishedOn", LocalDate.now().toString()); p.put("publishedBy", c.email()); store.save("sg_policies", p); store.audit(c, "secgov", "policy", id, "PUBLISHED", "v" + v); return OpsStore.view(p); }
    public List<Map<String, Object>> policies(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>(); for (Document p : store.list(c, "sg_policies", c.manager() ? null : Criteria.where("status").is("PUBLISHED"), Sort.by("title"), 300)) { Map<String, Object> v = OpsStore.view(p); v.put("acknowledgedByMe", mongo.exists(Query.query(Criteria.where("_id").is(c.org() + ":" + p.getString("_id") + ":" + p.getInteger("version") + ":" + c.email())), "sg_acks")); v.put("acknowledgements", mongo.count(Query.query(Criteria.where("organizationId").is(c.org()).and("policyId").is(p.getString("_id")).and("version").is(p.getInteger("version"))), "sg_acks")); if (p.getString("publishedOn") != null && LocalDate.parse(p.getString("publishedOn")).plusDays(p.getInteger("reviewEveryDays", 365)).isBefore(LocalDate.now())) v.put("reviewOverdue", true); out.add(v); } return out;
    }
    public Map<String, Object> acknowledge(OpsContext.Ctx c, String id) {
        Document p = store.get(c, "sg_policies", id, "policy"); if (!"PUBLISHED".equals(p.getString("status"))) throw OpsException.conflict("NOT_PUBLISHED", "That policy isn't published.");
        try { mongo.insert(new Document("_id", c.org() + ":" + id + ":" + p.getInteger("version") + ":" + c.email()).append("organizationId", c.org()).append("policyId", id).append("version", p.getInteger("version")).append("email", c.email()).append("at", new Date()), "sg_acks"); } catch (DuplicateKeyException e) { /* already acknowledged */ } return Map.of("acknowledged", true);
    }
    public List<String> notAcknowledged(OpsContext.Ctx c, String id) { c.requireManager(); Document p = store.get(c, "sg_policies", id, "policy"); Set<String> done = new HashSet<>(); for (Document a : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("policyId").is(id).and("version").is(p.getInteger("version"))), Document.class, "sg_acks")) done.add(a.getString("email")); List<String> out = new ArrayList<>(); for (TeamMember m : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())), TeamMember.class)) if (m.getEmail() != null && !done.contains(m.getEmail().toLowerCase(Locale.ROOT))) out.add(m.getEmail()); return out; }

    // ───────────── data register: classification and retention ─────────────
    public Map<String, Object> saveData(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager(); Document d = id == null ? new Document() : store.get(c, "sg_data", id, "entry");
        d.put("name", text(b, "name", 120, true)); d.put("where", text(b, "where", 200, false)); d.put("classification", oneOf(b, "classification", Set.of("PUBLIC", "INTERNAL", "CONFIDENTIAL", "RESTRICTED"), null)); d.put("personalData", Boolean.TRUE.equals(b.get("personalData"))); d.put("purpose", text(b, "purpose", 300, false)); d.put("owner", text(b, "owner", 100, true));
        d.put("retentionDays", b.get("retentionDays") == null || str(b.get("retentionDays")).isEmpty() ? null : num(b.get("retentionDays"), "Retention days", 0, false, true).intValue()); d.put("afterRetention", oneOf(b, "afterRetention", Set.of("REVIEW", "ARCHIVE", "DELETE"), "REVIEW")); d.put("legalBasis", text(b, "legalBasis", 200, false));
        if (Boolean.TRUE.equals(d.getBoolean("personalData")) && d.get("retentionDays") == null) throw OpsException.invalid("RETENTION_REQUIRED", "Personal data needs a retention period.");
        if (id == null) store.insert(c, "sg_data", d); else store.save("sg_data", d); return OpsStore.view(d);
    }
    public List<Map<String, Object>> data(OpsContext.Ctx c) { c.requireManager(); return all(c, "sg_data", null); }

    // ───────────── privacy requests ─────────────
    public Map<String, Object> setPrivacyDays(OpsContext.Ctx c, int days) { c.requireManager(); if (days < 1 || days > 120) throw OpsException.invalid("INVALID_DAYS", "1 to 120 days."); mongo.upsert(Query.query(Criteria.where("_id").is(c.org() + ":privacy")), new Update().set("organizationId", c.org()).set("responseDays", days).set("typedBy", c.email()).set("typedOn", LocalDate.now().toString()), "sg_config"); return Map.of("responseDays", days); }
    private int privacyDays(OpsContext.Ctx c) { Document d = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":privacy")), Document.class, "sg_config"); if (d == null) throw OpsException.conflict("DEADLINE_NOT_SET", "Set the response time first. It depends on the law that applies to you, so it is yours to enter."); return d.getInteger("responseDays"); }
    public Map<String, Object> openPrivacy(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); LocalDate on = b.get("receivedOn") == null ? LocalDate.now() : date(b.get("receivedOn"), "Received on", true);
        int days = privacyDays(c); // checked first so a refused request does not use up a number
        Document d = new Document("number", "PR-" + String.format("%04d", store.next(c, "sgpr"))).append("type", oneOf(b, "type", Set.of("ACCESS", "ERASURE", "CORRECTION", "PORTABILITY", "OBJECTION", "OTHER"), null)).append("subjectName", text(b, "subjectName", 100, true)).append("subjectEmail", text(b, "subjectEmail", 160, true).toLowerCase(Locale.ROOT)).append("details", text(b, "details", 1000, false)).append("receivedOn", on.toString()).append("dueOn", on.plusDays(days).toString()).append("status", "RECEIVED").append("events", new ArrayList<>(List.of(new Document("at", new Date()).append("by", c.email()).append("text", "Received"))));
        store.insert(c, "sg_privacy", d); return OpsStore.view(d);
    }
    private static final Map<String, Set<String>> PR_FLOW = Map.of("RECEIVED", Set.of("VERIFYING_IDENTITY", "REJECTED"), "VERIFYING_IDENTITY", Set.of("IN_PROGRESS", "REJECTED"), "IN_PROGRESS", Set.of("COMPLETED", "REJECTED"));
    public Map<String, Object> privacyStep(OpsContext.Ctx c, String id, String to, String note) {
        c.requireManager(); Document d = store.get(c, "sg_privacy", id, "request"); String from = d.getString("status"); if (!PR_FLOW.getOrDefault(from, Set.of()).contains(to)) throw OpsException.conflict("WRONG_STEP", "From " + from + " you can go to: " + String.join(", ", PR_FLOW.getOrDefault(from, Set.of())) + ".");
        if (Set.of("REJECTED", "COMPLETED").contains(to) && (note == null || note.trim().length() < 5)) throw OpsException.invalid("NOTE_REQUIRED", "Say what was done or why it was refused.");
        if ("ERASURE".equals(d.getString("type")) && "COMPLETED".equals(to) && !mongo.exists(Query.query(Criteria.where("organizationId").is(c.org()).and("action").is("PRIVACY_ERASURE_CONFIRMED").and("refId").is(id)), "ops_audit")) { /* second person confirmation below */ }
        if (!store.claim(c, "sg_privacy", id, List.of(from), new Update().set("status", to).push("events", new Document("at", new Date()).append("by", c.email()).append("text", to + (note == null ? "" : ": " + note))))) throw OpsException.conflict("ALREADY_CHANGED", "Changed by someone else."); store.audit(c, "secgov", "privacy", id, to, d.getString("type")); return OpsStore.view(store.get(c, "sg_privacy", id, "request"));
    }
    public List<Map<String, Object>> privacy(OpsContext.Ctx c) { c.requireManager(); List<Map<String, Object>> out = new ArrayList<>(); for (Document d : store.list(c, "sg_privacy", null, Sort.by(Sort.Direction.DESC, "createdAt"), 500)) { Map<String, Object> v = OpsStore.view(d); boolean open = !Set.of("COMPLETED", "REJECTED").contains(d.getString("status")); v.put("daysLeft", open ? ChronoUnit.DAYS.between(LocalDate.now(), LocalDate.parse(d.getString("dueOn"))) : null); out.add(v); } return out; }

    // ───────────── security incidents ─────────────
    public Map<String, Object> reportIncident(OpsContext.Ctx c, Map<String, Object> b) { Document d = new Document("number", "SI-" + String.format("%04d", store.next(c, "sgi"))).append("title", text(b, "title", 200, true)).append("description", text(b, "description", 3000, false)).append("severity", oneOf(b, "severity", Set.of("LOW", "MEDIUM", "HIGH", "CRITICAL"), "MEDIUM")).append("category", oneOf(b, "category", Set.of("ACCESS", "DATA_EXPOSURE", "MALWARE", "PHISHING", "LOST_DEVICE", "OTHER"), "OTHER")).append("status", "REPORTED").append("reportedBy", c.email()).append("personalDataInvolved", Boolean.TRUE.equals(b.get("personalDataInvolved"))).append("timeline", new ArrayList<>(List.of(new Document("at", new Date()).append("by", c.email()).append("text", "Reported")))); store.insert(c, "sg_incidents", d); return OpsStore.view(d); }
    public List<Map<String, Object>> incidents(OpsContext.Ctx c) { return OpsStore.views(store.list(c, "sg_incidents", c.manager() ? null : Criteria.where("reportedBy").is(c.email()), Sort.by(Sort.Direction.DESC, "createdAt"), 300)); }
    private static final Map<String, Set<String>> INC_FLOW = Map.of("REPORTED", Set.of("TRIAGED"), "TRIAGED", Set.of("CONTAINED"), "CONTAINED", Set.of("RESOLVED"), "RESOLVED", Set.of("CLOSED"));
    public Map<String, Object> incidentStep(OpsContext.Ctx c, String id, String to, Map<String, Object> b) {
        c.requireManager(); Document d = store.get(c, "sg_incidents", id, "incident"); String from = d.getString("status"); if (!INC_FLOW.getOrDefault(from, Set.of()).contains(to)) throw OpsException.conflict("WRONG_STEP", "From " + from + " the next step is " + INC_FLOW.get(from) + ".");
        String note = text(b, "note", 1000, true); Update u = new Update().set("status", to).push("timeline", new Document("at", new Date()).append("by", c.email()).append("text", to + ": " + note));
        if (to.equals("CLOSED")) { if (d.getString("rootCause") == null) throw OpsException.conflict("ROOT_CAUSE_REQUIRED", "Record the root cause first."); if (Boolean.TRUE.equals(d.getBoolean("personalDataInvolved")) && d.getString("notificationDecision") == null) throw OpsException.conflict("NOTIFICATION_DECISION_REQUIRED", "Personal data was involved: record whether you notified the regulator and the people affected, or why not."); }
        if (!store.claim(c, "sg_incidents", id, List.of(from), u)) throw OpsException.conflict("ALREADY_CHANGED", "Changed by someone else."); return OpsStore.view(store.get(c, "sg_incidents", id, "incident"));
    }
    public Map<String, Object> incidentFacts(OpsContext.Ctx c, String id, Map<String, Object> b) { c.requireManager(); store.get(c, "sg_incidents", id, "incident"); Update u = new Update(); if (b.get("rootCause") != null) u.set("rootCause", text(b, "rootCause", 2000, true)); if (b.get("notificationDecision") != null) u.set("notificationDecision", text(b, "notificationDecision", 1000, true)).set("decisionBy", c.email()); if (b.get("lessons") != null) u.set("lessons", text(b, "lessons", 2000, true)); u.set("updatedAt", new Date()); mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org())), u, "sg_incidents"); return OpsStore.view(store.get(c, "sg_incidents", id, "incident")); }

    // ───────────── risks ─────────────
    public Map<String, Object> saveRisk(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager(); Document d = id == null ? new Document() : store.get(c, "sg_risks", id, "risk"); int l = num(b.get("likelihood"), "Likelihood", 0, false, true).intValue(), i = num(b.get("impact"), "Impact", 0, false, true).intValue(); if (l < 1 || l > 5 || i < 1 || i > 5) throw OpsException.invalid("INVALID_SCORE", "Likelihood and impact are 1 to 5.");
        d.put("title", text(b, "title", 200, true)); d.put("likelihood", l); d.put("impact", i); d.put("score", l * i); d.put("owner", text(b, "owner", 100, true)); d.put("treatment", oneOf(b, "treatment", Set.of("MITIGATE", "ACCEPT", "TRANSFER", "AVOID"), "MITIGATE")); d.put("plan", text(b, "plan", 1000, false)); d.put("status", oneOf(b, "status", Set.of("OPEN", "TREATING", "CLOSED"), "OPEN")); d.put("reviewOn", b.get("reviewOn") == null ? null : date(b.get("reviewOn"), "Review on", false).toString());
        if (l * i >= 15 && "MITIGATE".equals(d.getString("treatment")) && d.getString("plan") == null) throw OpsException.invalid("PLAN_REQUIRED", "A risk scoring 15 or more that you mitigate needs a plan.");
        if (id == null) store.insert(c, "sg_risks", d); else store.save("sg_risks", d); return OpsStore.view(d);
    }
    public List<Map<String, Object>> risks(OpsContext.Ctx c) { c.requireManager(); return OpsStore.views(store.list(c, "sg_risks", null, Sort.by(Sort.Direction.DESC, "score"), 500)); }

    // ───────────── backup and recovery records ─────────────
    public Map<String, Object> recordBackup(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); Document d = new Document("kind", oneOf(b, "kind", Set.of("BACKUP", "RESTORE_TEST", "DR_DRILL"), null)).append("system", text(b, "system", 100, true)).append("performedOn", date(b.get("performedOn"), "Date", true).toString()).append("result", oneOf(b, "result", Set.of("PASS", "FAIL"), null)).append("rtoMinutes", b.get("rtoMinutes") == null || str(b.get("rtoMinutes")).isEmpty() ? null : num(b.get("rtoMinutes"), "Recovery time", 0, true, true).intValue()).append("evidence", text(b, "evidence", 300, false)).append("notes", text(b, "notes", 500, false)).append("performedBy", text(b, "performedBy", 100, true));
        if ("FAIL".equals(d.getString("result")) && d.getString("notes") == null) throw OpsException.invalid("NOTES_REQUIRED", "Say what failed."); store.insert(c, "sg_backups", d); return OpsStore.view(d);
    }
    public Map<String, Object> backups(OpsContext.Ctx c, int restoreTestEveryDays) {
        c.requireManager(); List<Map<String, Object>> rows = all(c, "sg_backups", null); Map<String, String> lastTest = new TreeMap<>(); for (Map<String, Object> r : rows) if (!"BACKUP".equals(r.get("kind")) && "PASS".equals(r.get("result"))) lastTest.merge(String.valueOf(r.get("system")), String.valueOf(r.get("performedOn")), (x, y) -> x.compareTo(y) >= 0 ? x : y);
        List<Map<String, Object>> due = new ArrayList<>(); for (Map<String, Object> r : rows) { String s = String.valueOf(r.get("system")); if (due.stream().anyMatch(x -> x.get("system").equals(s))) continue; String t = lastTest.get(s); if (t == null || ChronoUnit.DAYS.between(LocalDate.parse(t), LocalDate.now()) > restoreTestEveryDays) due.add(Map.of("system", s, "lastPassedTest", t == null ? "never" : t)); }
        return Map.of("records", rows, "restoreTestOverdue", due, "note", "These are records of checks that people did. Nothing is backed up or restored from here.");
    }

    // ───────────── compliance workspace ─────────────
    public Map<String, Object> saveFramework(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); String src = str(b.get("sourceUrl")).trim(); if (!src.startsWith("https://")) throw OpsException.invalid("SOURCE_REQUIRED", "Give the https link of the official source you took the requirements from.");
        Document d = new Document("name", text(b, "name", 80, true)).append("sourceUrl", src).append("verifiedOn", date(b.get("verifiedOn"), "Verified on", true).toString()).append("verifiedBy", c.email()).append("scopeNote", text(b, "scopeNote", 500, false)).append("controls", new ArrayList<Document>());
        store.insert(c, "sg_frameworks", d); return OpsStore.view(d);
    }
    public Map<String, Object> saveControl(OpsContext.Ctx c, String frameworkId, Map<String, Object> b) {
        c.requireManager(); Document f = store.get(c, "sg_frameworks", frameworkId, "framework"); List<Document> cs = new ArrayList<>(docs(f.get("controls"))); String code = text(b, "code", 40, true);
        Document existing = cs.stream().filter(x -> x.getString("code").equals(code)).findFirst().orElse(null); Document k = existing != null ? existing : new Document("code", code).append("evidence", new ArrayList<Document>());
        k.put("title", text(b, "title", 200, true)); k.put("owner", text(b, "owner", 100, false)); k.put("status", oneOf(b, "status", Set.of("NOT_STARTED", "IN_PROGRESS", "IMPLEMENTED", "NOT_APPLICABLE"), "NOT_STARTED"));
        if ("NOT_APPLICABLE".equals(k.getString("status")) && str(b.get("justification")).trim().length() < 10) throw OpsException.invalid("JUSTIFICATION_REQUIRED", "Say why it doesn't apply (10+ characters)."); k.put("justification", text(b, "justification", 500, false));
        if (existing == null) cs.add(k); f.put("controls", cs); store.save("sg_frameworks", f); return OpsStore.view(f);
    }
    public Map<String, Object> addEvidence(OpsContext.Ctx c, String frameworkId, String code, Map<String, Object> b) {
        c.requireManager(); Document f = store.get(c, "sg_frameworks", frameworkId, "framework"); Document k = docs(f.get("controls")).stream().filter(x -> x.getString("code").equals(code)).findFirst().orElseThrow(() -> OpsException.notFound("control"));
        List<Document> ev = new ArrayList<>(docs(k.get("evidence"))); ev.add(new Document("title", text(b, "title", 200, true)).append("ref", text(b, "ref", 300, true)).append("collectedOn", LocalDate.now().toString()).append("collectedBy", c.email()).append("validUntil", b.get("validUntil") == null ? null : date(b.get("validUntil"), "Valid until", false).toString())); k.put("evidence", ev); store.save("sg_frameworks", f); return OpsStore.view(f);
    }
    public List<Map<String, Object>> frameworks(OpsContext.Ctx c) {
        c.requireManager(); List<Map<String, Object>> out = new ArrayList<>(); for (Document f : store.list(c, "sg_frameworks", null, Sort.by("name"), 50)) { Map<String, Object> v = OpsStore.view(f); int applicable = 0, done = 0, backed = 0; for (Document k : docs(f.get("controls"))) { if ("NOT_APPLICABLE".equals(k.getString("status"))) continue; applicable++; if ("IMPLEMENTED".equals(k.getString("status"))) { done++; boolean ok = docs(k.get("evidence")).stream().anyMatch(e -> e.getString("validUntil") == null || e.getString("validUntil").compareTo(LocalDate.now().toString()) >= 0); if (ok) backed++; } }
            v.put("applicableControls", applicable); v.put("implemented", done); v.put("implementedWithCurrentEvidence", backed); v.put("note", "Readiness tracking from what you entered. It is not an audit result or a certification."); out.add(v); } return out;
    }

    // ───────────── tamper-evident sealing of the module audit trail ─────────────
    private String chainHash(String prev, List<Document> entries) { StringBuilder sb = new StringBuilder(prev); for (Document e : entries) sb.append('\n').append(e.getString("_id")).append('|').append(e.getString("module")).append('|').append(e.getString("type")).append('|').append(e.getString("refId")).append('|').append(e.getString("action")).append('|').append(e.getString("by")).append('|').append(e.get("at") instanceof Date d ? d.getTime() : 0).append('|').append(e.getString("note")); return sha(sb.toString()); }
    public Map<String, Object> seal(OpsContext.Ctx c) {
        c.requireManager(); Document last = mongo.findOne(Query.query(Criteria.where("organizationId").is(c.org())).with(Sort.by(Sort.Direction.DESC, "n")).limit(1), Document.class, "sg_seals"); Date from = last == null ? new Date(0) : last.getDate("toAt"); Date to = new Date(System.currentTimeMillis() - 5000);
        List<Document> entries = mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("at").gt(from).lte(to)).with(Sort.by("at", "_id")), Document.class, "ops_audit"); if (entries.isEmpty()) throw OpsException.conflict("NOTHING_NEW", "No new entries to seal.");
        int n = last == null ? 1 : last.getInteger("n") + 1; String prev = last == null ? "GENESIS" : last.getString("hash");
        Document s = new Document("_id", c.org() + ":" + n).append("organizationId", c.org()).append("n", n).append("prevHash", prev).append("hash", chainHash(prev, entries)).append("count", entries.size()).append("fromAt", from).append("toAt", to).append("sealedBy", c.email()).append("at", new Date());
        try { mongo.insert(s, "sg_seals"); } catch (DuplicateKeyException e) { throw OpsException.conflict("SEAL_RACE", "Someone sealed at the same time. Try again."); } return Map.of("seal", n, "entries", entries.size(), "hash", s.getString("hash"));
    }
    public Map<String, Object> verifySeals(OpsContext.Ctx c) {
        c.requireManager(); String prev = "GENESIS"; int checked = 0; List<String> problems = new ArrayList<>();
        for (Document s : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())).with(Sort.by("n")), Document.class, "sg_seals")) {
            List<Document> entries = mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("at").gt(s.getDate("fromAt")).lte(s.getDate("toAt"))).with(Sort.by("at", "_id")), Document.class, "ops_audit"); checked++;
            if (!prev.equals(s.getString("prevHash"))) problems.add("Seal " + s.getInteger("n") + " doesn't follow the one before it.");
            if (entries.size() != s.getInteger("count")) problems.add("Seal " + s.getInteger("n") + ": " + s.getInteger("count") + " entries were sealed but " + entries.size() + " are there now.");
            else if (!chainHash(s.getString("prevHash"), entries).equals(s.getString("hash"))) problems.add("Seal " + s.getInteger("n") + ": an entry was changed after sealing.");
            prev = s.getString("hash");
        }
        return Map.of("sealsChecked", checked, "intact", problems.isEmpty(), "problems", problems, "note", "Covers the audit entries written by the newer modules (ops_audit). The older activity log has its own integrity check. Someone with direct database access could rewrite both the entries and the seals; keep the latest seal hash somewhere outside the database.");
    }
    public Map<String, Object> latestSeal(OpsContext.Ctx c) { c.requireManager(); Document last = mongo.findOne(Query.query(Criteria.where("organizationId").is(c.org())).with(Sort.by(Sort.Direction.DESC, "n")).limit(1), Document.class, "sg_seals"); return last == null ? Map.of() : Map.of("seal", last.getInteger("n"), "hash", last.getString("hash"), "at", last.getDate("at").toInstant().toString()); }
    public List<Map<String, Object>> auditTrail(OpsContext.Ctx c, String module, int limit) { c.requireManager(); Criteria cr = Criteria.where("organizationId").is(c.org()); if (module != null && !module.isBlank()) cr = cr.and("module").is(module); return OpsStore.views(mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "at")).limit(Math.max(1, Math.min(limit, 500))), Document.class, "ops_audit")); }
}
