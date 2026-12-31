package com.prowosma.backend.hr.recruit;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

/**
 * The public careers page (open jobs, and a form to apply) and the money spent on hiring.
 * The page is off until an administrator turns it on; its private key is the only way to reach it. A person applying becomes a candidate with source DIRECT
 * and an application at stage APPLIED; nobody is screened, ranked or rejected by this code. An applicant may attach a resume (scanned, then only read for suggestions HR must verify) and gets one acknowledgement e-mail with a reference.
 */
@Service
public class RecCareers {
    static final Set<String> COST_CATEGORIES = Set.of("ADVERTISING", "AGENCY", "REFERRAL", "TOOLS", "TRAVEL", "OTHER");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    static final String DEFAULT_NOTICE = "We keep the details you send only to consider your application and to contact you about it. We do not use them for marketing, and we do not share them outside the hiring team and the providers who help us hire.";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final MongoTemplate mongo; private final RecResumes resumes; private final org.springframework.beans.factory.ObjectProvider<com.prowosma.backend.service.EmailService> mail;
    public RecCareers(MongoTemplate mongo, RecResumes resumes, org.springframework.beans.factory.ObjectProvider<com.prowosma.backend.service.EmailService> mail) { this.mongo = mongo; this.resumes = resumes; this.mail = mail; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }

    private static String newKey() {
        byte[] b = new byte[18]; RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    // ── administrator: switch the page on or off ──────────────────────────
    public Map<String, Object> site(HrContext.Ctx c) {
        c.requireAdmin();
        return siteView(mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), RecCareerSite.class));
    }

    public Map<String, Object> saveSite(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        RecCareerSite s = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), RecCareerSite.class);
        if (s == null) { s = new RecCareerSite(); s.setId(c.org()); }
        if (b.get("enabled") instanceof Boolean on) { s.setEnabled(on); if (on && s.getKey() == null) s.setKey(newKey()); }
        if (Boolean.TRUE.equals(b.get("rotateKey"))) s.setKey(newKey());       // the old link stops working at once
        if (b.containsKey("companyName")) { String v = str(b.get("companyName")); if (v.length() > 120) throw HrException.invalid("INVALID_NAME", "Use at most 120 characters."); s.setCompanyName(v.isEmpty() ? null : v); }
        if (b.get("acknowledge") instanceof Boolean ack) s.setAcknowledge(ack);
        if (b.containsKey("privacyNotice")) { String v = str(b.get("privacyNotice")); if (v.length() > 2000) throw HrException.invalid("INVALID_NOTICE", "Use at most 2,000 characters."); s.setPrivacyNotice(v.isEmpty() ? null : v); }
        if (b.containsKey("intro")) { String v = str(b.get("intro")); if (v.length() > 2000) throw HrException.invalid("INVALID_INTRO", "Use at most 2,000 characters."); s.setIntro(v.isEmpty() ? null : v); }
        s.setUpdatedAt(Instant.now());
        mongo.save(s);
        return siteView(s);
    }

    private static Map<String, Object> siteView(RecCareerSite s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", s != null && s.isEnabled()); m.put("key", s == null ? null : s.getKey());
        m.put("companyName", s == null ? null : s.getCompanyName()); m.put("intro", s == null ? null : s.getIntro());
        m.put("acknowledge", s == null || s.isAcknowledge()); m.put("privacyNotice", s == null ? null : s.getPrivacyNotice());
        return m;
    }

    // ── the public page ───────────────────────────────────────────────────
    private RecCareerSite open(String key) {
        RecCareerSite s = key == null || key.length() < 16 ? null : mongo.findOne(Query.query(Criteria.where("key").is(key).and("enabled").is(true)), RecCareerSite.class);
        if (s == null) throw HrException.notFound("careers page");
        com.prowosma.backend.config.TenantGate.require(s.getId());
        return s;
    }

    /** Open jobs only, and only what a visitor should see: no ids of requisitions, headcount or application counts. */
    public Map<String, Object> publicJobs(String key) {
        RecCareerSite s = open(key);
        List<Map<String, Object>> jobs = new ArrayList<>();
        for (RecJob j : mongo.find(Query.query(org(s.getId()).and("status").is("OPEN").and("internal").ne(true)).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), RecJob.class)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", j.getId()); m.put("title", j.getTitle()); m.put("description", j.getDescription()); m.put("location", j.getLocation()); m.put("employmentType", j.getEmploymentType());
            jobs.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("companyName", s.getCompanyName()); out.put("intro", s.getIntro()); out.put("privacyNotice", s.getPrivacyNotice() == null ? DEFAULT_NOTICE : s.getPrivacyNotice()); out.put("jobs", jobs);
        return out;
    }

    public Map<String, Object> publicApply(String key, String jobId, Map<String, Object> b) {
        RecCareerSite s = open(key);
        if (!str(b.get("website")).isEmpty()) return Map.of("received", true);          // hidden field only bots fill in
        if (!mongo.exists(Query.query(org(s.getId()).and("_id").is(jobId).and("status").is("OPEN").and("internal").ne(true)), RecJob.class)) throw HrException.conflict("JOB_CLOSED", "This job is no longer open.");
        String first = str(b.get("firstName")), last = str(b.get("lastName")), email = str(b.get("email")).toLowerCase(Locale.ROOT), phone = str(b.get("phone")), note = str(b.get("note"));
        if (first.isEmpty() || first.length() > 80 || last.isEmpty() || last.length() > 80) throw HrException.invalid("INVALID_NAME", "Enter your first and last name.");
        if (!EMAIL.matcher(email).matches() || email.length() > 254) throw HrException.invalid("INVALID_EMAIL", "Enter a valid email address.");
        if (phone.length() > 30) throw HrException.invalid("INVALID_PHONE", "That phone number is too long.");
        if (note.length() > 2000) throw HrException.invalid("INVALID_NOTE", "Use at most 2,000 characters.");
        if (!"true".equals(str(b.get("consent")))) throw HrException.invalid("CONSENT_REQUIRED", "Please agree that we may keep your details to consider your application.");
        if (mongo.count(Query.query(org(s.getId()).and("createdAt").gte(Instant.now().minus(Duration.ofHours(1)))), RecApplication.class) >= 200)
            throw HrException.conflict("BUSY", "We're receiving a lot of applications right now. Please try again later.");
        RecCandidate k = mongo.findOne(Query.query(org(s.getId()).and("email").is(email)), RecCandidate.class);
        if (k == null) {
            k = new RecCandidate(); k.setId(UUID.randomUUID().toString()); k.setOrganizationId(s.getId()); k.setFirstName(first); k.setLastName(last); k.setEmail(email);
            k.setPhone(phone.isEmpty() ? null : phone); k.setSource("DIRECT"); k.setNotes(note.isEmpty() ? null : "Applied through the careers page: " + note); k.setCreatedAt(Instant.now());
            try { mongo.insert(k); } catch (DuplicateKeyException d) { k = mongo.findOne(Query.query(org(s.getId()).and("email").is(email)), RecCandidate.class); }
        }
        RecApplication a = new RecApplication();
        a.setId(s.getId() + ":" + k.getId() + ":" + jobId); a.setOrganizationId(s.getId()); a.setCandidateId(k.getId()); a.setJobId(jobId); a.setCreatedAt(Instant.now());
        a.setTrackingRef(trackingRef());
        try { mongo.insert(a); } catch (DuplicateKeyException d) { throw HrException.conflict("ALREADY_APPLIED", "You have already applied for this job."); }
        String resumeId = str(b.get("resumeId"));
        if (!resumeId.isEmpty()) { try { resumes.claim(s.getId(), resumeId, k.getId()); } catch (HrException e) { /* the application stands; the applicant is told the file didn't attach */ return Map.of("received", true, "reference", a.getTrackingRef(), "resumeAttached", false); } }
        acknowledge(s, k, a, jobId);
        return Map.of("received", true, "reference", a.getTrackingRef(), "resumeAttached", !resumeId.isEmpty());
    }

    private static String trackingRef() {
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; StringBuilder sb = new StringBuilder("APP-");
        for (int i = 0; i < 8; i++) sb.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        return sb.toString();
    }

    /** The public resume upload: a file goes in quarantine until applied with; one that is never used goes after a day. */
    public Map<String, Object> publicResume(String key, String filename, byte[] data) {
        RecCareerSite s = open(key);
        if (mongo.count(Query.query(org(s.getId()).and("candidateId").is(null).and("createdAt").gte(java.util.Date.from(Instant.now().minus(Duration.ofHours(1))))), org.bson.Document.class, RecResumes.COLL) >= 100)
            throw HrException.conflict("BUSY", "We're receiving a lot of uploads right now. Please try again later.");
        Map<String, Object> r = resumes.accept(s.getId(), null, "applicant", filename, data);
        return Map.of("resumeId", r.get("resumeId"), "name", r.get("name"));
    }

    /**
     * One transactional acknowledgement per application: the reference, the job, what we do with their details, and nothing promotional. Never more than 3 a day to one address.
     * It is recorded as SENT, FAILED or SKIPPED in rec_emails and never blocks or undoes the application.
     */
    private void acknowledge(RecCareerSite s, RecCandidate k, RecApplication a, String jobId) {
        String status, note = null;
        try {
            com.prowosma.backend.service.EmailService mailer = mail.getIfAvailable();
            if (!s.isAcknowledge()) { status = "SKIPPED"; note = "Acknowledgements are off."; }
            else if (mailer == null) { status = "SKIPPED"; note = "No e-mail service."; }
            else if (mongo.count(Query.query(org(s.getId()).and("to").is(k.getEmail()).and("status").is("SENT").and("at").gte(java.util.Date.from(Instant.now().minus(Duration.ofDays(1))))), org.bson.Document.class, "rec_emails") >= 3) { status = "SKIPPED"; note = "Daily limit for this address."; }
            else {
                RecJob j = mongo.findOne(Query.query(org(s.getId()).and("_id").is(jobId)), RecJob.class);
                String company = s.getCompanyName() == null ? "our team" : s.getCompanyName(), notice = s.getPrivacyNotice() == null ? DEFAULT_NOTICE : s.getPrivacyNotice();
                String html = "<p>Hello " + esc(k.getFirstName()) + ",</p><p>Thank you for applying for <strong>" + esc(j == null ? "the role" : j.getTitle()) + "</strong> at " + esc(company) + ". We have received your application.</p>"
                        + "<p>Your reference is <strong>" + a.getTrackingRef() + "</strong>. Please quote it if you contact us.</p><p>" + esc(notice) + "</p>"
                        + "<p>This is a single confirmation of your application. You will not receive marketing from us because of it.</p>";
                status = mailer.sendHtmlEmailForWorkspace(s.getId(), k.getEmail(), k.getFirstName(), "We received your application (" + a.getTrackingRef() + ")", html) ? "SENT" : "FAILED";
            }
        } catch (RuntimeException e) { status = "FAILED"; note = "The e-mail service raised an error."; }
        mongo.insert(new org.bson.Document("_id", a.getId()).append("organizationId", s.getId()).append("applicationId", a.getId()).append("to", k.getEmail()).append("kind", "APPLICATION_ACKNOWLEDGEMENT").append("status", status).append("note", note).append("at", new java.util.Date()), "rec_emails");
    }

    private static String esc(String v) { return org.springframework.web.util.HtmlUtils.htmlEscape(v == null ? "" : v); }

    public List<Map<String, Object>> acknowledgements(HrContext.Ctx c) {
        c.requireAdmin(); List<Map<String, Object>> out = new ArrayList<>();
        for (org.bson.Document d : mongo.find(Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "at")).limit(200), org.bson.Document.class, "rec_emails")) {
            Map<String, Object> m = new LinkedHashMap<>(); m.put("applicationId", d.getString("applicationId")); m.put("to", d.getString("to")); m.put("status", d.getString("status")); m.put("note", d.getString("note")); m.put("at", String.valueOf(d.get("at"))); out.add(m);
        }
        return out;
    }

    // ── cost of hiring ────────────────────────────────────────────────────
    public Map<String, Object> addCost(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        BigDecimal amount;
        try { amount = new BigDecimal(str(b.get("amount"))); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_AMOUNT", "Enter the amount as a number."); }
        if (amount.signum() <= 0 || amount.scale() > 2 || amount.compareTo(new BigDecimal("1000000000")) > 0) throw HrException.invalid("INVALID_AMOUNT", "The amount must be more than 0, with at most 2 decimals.");
        String cat = str(b.get("category")).toUpperCase(Locale.ROOT);
        if (!COST_CATEGORIES.contains(cat)) throw HrException.invalid("INVALID_CATEGORY", "Choose one of " + new TreeSet<>(COST_CATEGORIES) + ".");
        String cur = str(b.get("currency")).toUpperCase(Locale.ROOT);
        if (!cur.matches("[A-Z]{3}")) throw HrException.invalid("INVALID_CURRENCY", "Use a three-letter currency code, such as INR.");
        String jobId = str(b.get("jobId"));
        if (!jobId.isEmpty() && !mongo.exists(Query.query(org(c.org()).and("_id").is(jobId)), RecJob.class)) throw HrException.invalid("INVALID_JOB", "Choose one of your jobs, or leave it empty for costs shared by all hiring.");
        LocalDate on;
        try { on = str(b.get("incurredOn")).isEmpty() ? LocalDate.now() : LocalDate.parse(str(b.get("incurredOn"))); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", "Use the date format yyyy-mm-dd."); }
        String note = str(b.get("note")); if (note.length() > 300) throw HrException.invalid("INVALID_NOTE", "Use at most 300 characters.");
        RecCost k = new RecCost(); k.setId(UUID.randomUUID().toString()); k.setOrganizationId(c.org()); k.setJobId(jobId.isEmpty() ? null : jobId); k.setCategory(cat); k.setAmount(amount); k.setCurrency(cur);
        k.setIncurredOn(on); k.setNote(note.isEmpty() ? null : note); k.setRecordedBy(c.email()); k.setCreatedAt(Instant.now());
        mongo.insert(k);
        return costView(k);
    }

    public List<Map<String, Object>> costs(HrContext.Ctx c) {
        c.requireAdmin();
        List<Map<String, Object>> out = new ArrayList<>();
        for (RecCost k : mongo.find(Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "incurredOn")).limit(500), RecCost.class)) out.add(costView(k));
        return out;
    }

    public Map<String, Object> deleteCost(HrContext.Ctx c, String id) {
        c.requireAdmin();
        if (mongo.remove(Query.query(org(c.org()).and("_id").is(id)), RecCost.class).getDeletedCount() == 0) throw HrException.notFound("cost");
        return Map.of("deleted", true);
    }

    private static Map<String, Object> costView(RecCost k) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", k.getId()); m.put("jobId", k.getJobId()); m.put("category", k.getCategory()); m.put("amount", k.getAmount().toPlainString()); m.put("currency", k.getCurrency());
        m.put("incurredOn", k.getIncurredOn().toString()); m.put("note", k.getNote()); m.put("recordedBy", k.getRecordedBy());
        return m;
    }

    /**
     * Cost per hire, per currency: all recorded costs divided by the number of people hired (an application at HIRED). Currencies are never mixed.
     * It says nothing when nobody has been hired yet. Costs are only what HR typed in.
     */
    public Map<String, Object> costPerHire(String org, long hires) {
        Map<String, BigDecimal> total = new TreeMap<>();
        for (RecCost k : mongo.find(Query.query(org(org)), RecCost.class)) total.merge(k.getCurrency(), k.getAmount(), BigDecimal::add);
        Map<String, Object> out = new LinkedHashMap<>();
        for (var e : total.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("totalCost", e.getValue().toPlainString());
            m.put("costPerHire", hires == 0 ? null : e.getValue().divide(BigDecimal.valueOf(hires), 2, RoundingMode.HALF_UP).toPlainString());
            out.put(e.getKey(), m);
        }
        return out;
    }
}
