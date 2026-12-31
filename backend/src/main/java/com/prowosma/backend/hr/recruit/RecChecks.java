package com.prowosma.backend.hr.recruit;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Background checks, as a record of who agreed, who asked, what came back and who reviewed it. Nothing here contacts a provider and nothing here costs money:
 * HR places the order with the provider by the provider's own channel, and types the outcome in. The rules:
 *  - only an approved provider can be used, and a provider can be used only after a different administrator has recorded that spending on it is approved (no paid commitments unapproved);
 *  - the candidate's written consent, with where it is kept, must be recorded first, for the kinds of check asked for, and is good for 90 days or until withdrawn;
 *  - only HR administrators see any of it, and it never appears in candidate or application lists;
 *  - the person who records the result cannot be the one who reviews it, and a "not cleared" review needs a reason and a confirmation that the candidate was given a chance to respond;
 *  - an offer can't be turned into an employee while a requested check is unfinished or was not cleared.
 */
@Service
public class RecChecks {
    static final Set<String> SCOPES = Set.of("IDENTITY", "CRIMINAL", "EMPLOYMENT", "EDUCATION", "REFERENCES");
    static final Set<String> OUTCOMES = Set.of("CLEAR", "DISCREPANCY", "INCONCLUSIVE"), DECISIONS = Set.of("CLEARED", "NOT_CLEARED", "NEEDS_FOLLOW_UP");
    private static final Set<String> NO_CHECK_STAGES = Set.of("APPLIED", "REJECTED", "WITHDRAWN");
    private final MongoTemplate mongo;
    public RecChecks(MongoTemplate mongo) { this.mongo = mongo; }

    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private void audit(HrContext.Ctx c, String action, String ref, String note) { RecResumes.auditTo(mongo, c.org(), c.email(), action, ref, note); }
    private static String text(Map<String, Object> b, String k, int min, int max, String code, String msg) { String v = str(b.get(k)); if (v.length() < min || v.length() > max) throw HrException.invalid(code, msg); return v; }

    @SuppressWarnings("unchecked")
    private static List<String> scopes(Object o) {
        if (!(o instanceof List<?> l) || l.isEmpty()) throw HrException.invalid("SCOPES_REQUIRED", "Choose what is to be checked: " + new TreeSet<>(SCOPES) + ".");
        TreeSet<String> out = new TreeSet<>(); for (Object x : l) { String s = str(x).toUpperCase(Locale.ROOT); if (!SCOPES.contains(s)) throw HrException.invalid("SCOPE", "Unknown kind of check: " + s + "."); out.add(s); }
        return new ArrayList<>(out);
    }
    private RecApplication app(HrContext.Ctx c, String id) {
        RecApplication a = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), RecApplication.class);
        if (a == null) throw HrException.notFound("application"); return a;
    }
    private static Map<String, Object> view(Document d) { Map<String, Object> m = new LinkedHashMap<>(); for (var e : d.entrySet()) if (!e.getKey().equals("organizationId")) m.put(e.getKey().equals("_id") ? "id" : e.getKey(), e.getValue() instanceof Date dt ? dt.toInstant().toString() : e.getValue()); return m; }

    // ── providers ──────────────────────────────────────────────────────────
    public Map<String, Object> addProvider(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        String name = text(b, "name", 2, 120, "INVALID_NAME", "Enter the provider's name (2 to 120 characters).");
        String vetting = text(b, "vettingNote", 10, 500, "VETTING_REQUIRED", "Say how this provider was vetted, for example that a data-processing agreement is signed (10 to 500 characters).");
        if (mongo.exists(Query.query(org(c.org()).and("name").regex("^" + java.util.regex.Pattern.quote(name) + "$", "i")), "rec_check_providers")) throw HrException.conflict("PROVIDER_EXISTS", "That provider is already listed.");
        Document d = new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("name", name).append("vettingNote", vetting).append("active", true).append("commitmentApproved", false).append("addedBy", c.email()).append("createdAt", new Date());
        mongo.insert(d, "rec_check_providers"); audit(c, "CHECK_PROVIDER_ADDED", d.getString("_id"), name);
        return view(d);
    }

    /** A different administrator records that spending on this provider is approved, with the approval's reference. */
    public Map<String, Object> approveCommitment(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        Document d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), Document.class, "rec_check_providers");
        if (d == null) throw HrException.notFound("provider");
        String ref = text(b, "approvalReference", 3, 120, "APPROVAL_REFERENCE", "Enter the reference of the approval for this spending (purchase order or sign-off).");
        if (c.email().equalsIgnoreCase(d.getString("addedBy"))) throw HrException.conflict("SECOND_PERSON", "A different administrator must approve spending on a provider you added.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("commitmentApproved", true).set("approvalReference", ref).set("approvedBy", c.email()).set("approvedAt", new Date()), "rec_check_providers");
        audit(c, "CHECK_PROVIDER_COMMITMENT_APPROVED", id, ref);
        return view(mongo.findOne(Query.query(Criteria.where("_id").is(id)), Document.class, "rec_check_providers"));
    }

    public Map<String, Object> deactivateProvider(HrContext.Ctx c, String id) {
        c.requireAdmin();
        if (mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id)), new Update().set("active", false), "rec_check_providers").getModifiedCount() == 0) throw HrException.notFound("provider");
        audit(c, "CHECK_PROVIDER_DEACTIVATED", id, null); return Map.of("active", false);
    }

    public List<Map<String, Object>> providers(HrContext.Ctx c) {
        c.requireAdmin(); List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : mongo.find(Query.query(org(c.org())).limit(100), Document.class, "rec_check_providers")) out.add(view(d)); return out;
    }

    // ── consent ────────────────────────────────────────────────────────────
    public Map<String, Object> recordConsent(HrContext.Ctx c, String applicationId, Map<String, Object> b) {
        c.requireAdmin(); RecApplication a = app(c, applicationId);
        List<String> scopes = scopes(b.get("scopes"));
        String evidence = text(b, "evidenceRef", 3, 200, "EVIDENCE_REQUIRED", "Say where the candidate's signed consent is kept (3 to 200 characters).");
        String method = str(b.get("method")).toUpperCase(Locale.ROOT); if (!Set.of("SIGNED_FORM", "E_SIGNATURE", "E_MAIL_REPLY").contains(method)) throw HrException.invalid("METHOD", "Choose how consent was given: SIGNED_FORM, E_SIGNATURE or E_MAIL_REPLY.");
        Date now = new Date();
        Document d = new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("applicationId", a.getId()).append("candidateId", a.getCandidateId()).append("scopes", scopes).append("method", method).append("evidenceRef", evidence)
                .append("recordedBy", c.email()).append("recordedAt", now).append("validUntil", Date.from(now.toInstant().plus(90, ChronoUnit.DAYS))).append("withdrawn", false);
        mongo.insert(d, "rec_check_consents"); audit(c, "CHECK_CONSENT_RECORDED", d.getString("_id"), scopes + " via " + method);
        return view(d);
    }

    public Map<String, Object> withdrawConsent(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin(); String reason = text(b, "reason", 3, 300, "REASON_REQUIRED", "Say why consent is withdrawn.");
        if (mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id).and("withdrawn").is(false)), new Update().set("withdrawn", true).set("withdrawnBy", c.email()).set("withdrawnAt", new Date()).set("withdrawReason", reason), "rec_check_consents").getModifiedCount() == 0) throw HrException.notFound("consent");
        mongo.updateMulti(Query.query(org(c.org()).and("consentId").is(id).and("status").in("REQUESTED")), new Update().set("status", "CANCELLED").set("cancelReason", "Consent was withdrawn."), "rec_checks");
        audit(c, "CHECK_CONSENT_WITHDRAWN", id, reason); return Map.of("withdrawn", true);
    }

    // ── requests, results, review ──────────────────────────────────────────
    public Map<String, Object> request(HrContext.Ctx c, String applicationId, Map<String, Object> b) {
        c.requireAdmin(); RecApplication a = app(c, applicationId);
        if (NO_CHECK_STAGES.contains(a.getStage())) throw HrException.conflict("STAGE", "A check can be requested only for an application that is in progress.");
        List<String> scopes = scopes(b.get("scopes"));
        Document consent = mongo.findOne(Query.query(org(c.org()).and("_id").is(str(b.get("consentId"))).and("applicationId").is(applicationId)), Document.class, "rec_check_consents");
        if (consent == null) throw HrException.conflict("CONSENT_REQUIRED", "Record the candidate's consent for this application first.");
        if (consent.getBoolean("withdrawn", false)) throw HrException.conflict("CONSENT_WITHDRAWN", "The candidate withdrew consent.");
        if (consent.getDate("validUntil").before(new Date())) throw HrException.conflict("CONSENT_EXPIRED", "The candidate's consent is older than 90 days. Record it again.");
        if (!consent.getList("scopes", String.class).containsAll(scopes)) throw HrException.conflict("OUTSIDE_CONSENT", "The consent doesn't cover everything asked for.");
        Document p = mongo.findOne(Query.query(org(c.org()).and("_id").is(str(b.get("providerId")))), Document.class, "rec_check_providers");
        if (p == null || !p.getBoolean("active", false)) throw HrException.conflict("PROVIDER_NOT_APPROVED", "Choose an approved, active provider.");
        if (!p.getBoolean("commitmentApproved", false)) throw HrException.conflict("PROVIDER_NOT_APPROVED", "Spending on this provider has not been approved yet.");
        Document d = new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("applicationId", applicationId).append("candidateId", a.getCandidateId()).append("providerId", p.getString("_id")).append("providerName", p.getString("name"))
                .append("consentId", consent.getString("_id")).append("scopes", scopes).append("status", "REQUESTED").append("requestedBy", c.email()).append("requestedAt", new Date());
        mongo.insert(d, "rec_checks"); audit(c, "CHECK_REQUESTED", d.getString("_id"), p.getString("name") + " " + scopes);
        return view(d);
    }

    public Map<String, Object> recordResult(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        Document d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), Document.class, "rec_checks");
        if (d == null) throw HrException.notFound("check");
        if (!"REQUESTED".equals(d.getString("status"))) throw HrException.conflict("STATE", "A result can be recorded only for a check that is waiting for one.");
        String outcome = str(b.get("outcome")).toUpperCase(Locale.ROOT); if (!OUTCOMES.contains(outcome)) throw HrException.invalid("OUTCOME", "Choose CLEAR, DISCREPANCY or INCONCLUSIVE.");
        String ref = text(b, "providerReference", 2, 120, "REFERENCE_REQUIRED", "Enter the provider's reference for this report."), summary = text(b, "summary", 3, 500, "SUMMARY_REQUIRED", "Summarise the result (3 to 500 characters). Do not paste the full report.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "RESULT_RECORDED").set("outcome", outcome).set("providerReference", ref).set("summary", summary).set("resultBy", c.email()).set("resultAt", new Date()), "rec_checks");
        audit(c, "CHECK_RESULT_RECORDED", id, outcome);
        return view(mongo.findOne(Query.query(Criteria.where("_id").is(id)), Document.class, "rec_checks"));
    }

    public Map<String, Object> review(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        Document d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), Document.class, "rec_checks");
        if (d == null) throw HrException.notFound("check");
        if (!"RESULT_RECORDED".equals(d.getString("status"))) throw HrException.conflict("STATE", "Only a check with a recorded result can be reviewed.");
        if (c.email().equalsIgnoreCase(d.getString("resultBy"))) throw HrException.conflict("SECOND_PERSON", "A different administrator must review a result you recorded.");
        String decision = str(b.get("decision")).toUpperCase(Locale.ROOT); if (!DECISIONS.contains(decision)) throw HrException.invalid("DECISION", "Choose CLEARED, NOT_CLEARED or NEEDS_FOLLOW_UP.");
        String note = str(b.get("note")); if (note.length() > 500) throw HrException.invalid("NOTE", "Use at most 500 characters.");
        if (!decision.equals("CLEARED") && note.length() < 10) throw HrException.invalid("NOTE_REQUIRED", "Say why (at least 10 characters).");
        if (decision.equals("NOT_CLEARED") && !Boolean.TRUE.equals(b.get("candidateGivenChanceToRespond"))) throw HrException.conflict("RESPONSE_CHANCE", "Before a candidate is not cleared, they must be told what was found and given a chance to respond. Confirm that happened.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "REVIEWED").set("decision", decision).set("reviewNote", note.isEmpty() ? null : note).set("reviewedBy", c.email()).set("reviewedAt", new Date()).set("candidateGivenChanceToRespond", Boolean.TRUE.equals(b.get("candidateGivenChanceToRespond"))), "rec_checks");
        audit(c, "CHECK_REVIEWED", id, decision);
        return view(mongo.findOne(Query.query(Criteria.where("_id").is(id)), Document.class, "rec_checks"));
    }

    public Map<String, Object> forApplication(HrContext.Ctx c, String applicationId) {
        c.requireAdmin(); app(c, applicationId); Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> consents = new ArrayList<>(), checks = new ArrayList<>();
        for (Document d : mongo.find(Query.query(org(c.org()).and("applicationId").is(applicationId)).with(Sort.by(Sort.Direction.DESC, "recordedAt")), Document.class, "rec_check_consents")) consents.add(view(d));
        for (Document d : mongo.find(Query.query(org(c.org()).and("applicationId").is(applicationId)).with(Sort.by(Sort.Direction.DESC, "requestedAt")), Document.class, "rec_checks")) checks.add(view(d));
        out.put("consents", consents); out.put("checks", checks); return out;
    }

    /** Called before an offer becomes an employee. */
    public void requireClearedToHire(String org, String applicationId) {
        for (Document d : mongo.find(Query.query(org(org).and("applicationId").is(applicationId).and("status").ne("CANCELLED")), Document.class, "rec_checks")) {
            if (!"REVIEWED".equals(d.getString("status"))) throw HrException.conflict("BACKGROUND_CHECK_PENDING", "A background check for this application is not finished and reviewed yet.");
            if (!"CLEARED".equals(d.getString("decision"))) throw HrException.conflict("BACKGROUND_CHECK_NOT_CLEARED", "A background check for this application was not cleared, or needs follow-up.");
        }
    }
}
