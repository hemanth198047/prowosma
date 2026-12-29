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
 * and an application at stage APPLIED; nobody is screened, ranked or rejected by this code. No resume file is stored or parsed. Nothing is e-mailed to the applicant.
 */
@Service
public class RecCareers {
    static final Set<String> COST_CATEGORIES = Set.of("ADVERTISING", "AGENCY", "REFERRAL", "TOOLS", "TRAVEL", "OTHER");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final MongoTemplate mongo;
    public RecCareers(MongoTemplate mongo) { this.mongo = mongo; }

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
        if (b.containsKey("intro")) { String v = str(b.get("intro")); if (v.length() > 2000) throw HrException.invalid("INVALID_INTRO", "Use at most 2,000 characters."); s.setIntro(v.isEmpty() ? null : v); }
        s.setUpdatedAt(Instant.now());
        mongo.save(s);
        return siteView(s);
    }

    private static Map<String, Object> siteView(RecCareerSite s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", s != null && s.isEnabled()); m.put("key", s == null ? null : s.getKey());
        m.put("companyName", s == null ? null : s.getCompanyName()); m.put("intro", s == null ? null : s.getIntro());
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
        for (RecJob j : mongo.find(Query.query(org(s.getId()).and("status").is("OPEN")).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), RecJob.class)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", j.getId()); m.put("title", j.getTitle()); m.put("description", j.getDescription()); m.put("location", j.getLocation()); m.put("employmentType", j.getEmploymentType());
            jobs.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("companyName", s.getCompanyName()); out.put("intro", s.getIntro()); out.put("jobs", jobs);
        return out;
    }

    public Map<String, Object> publicApply(String key, String jobId, Map<String, Object> b) {
        RecCareerSite s = open(key);
        if (!str(b.get("website")).isEmpty()) return Map.of("received", true);          // hidden field only bots fill in
        if (!mongo.exists(Query.query(org(s.getId()).and("_id").is(jobId).and("status").is("OPEN")), RecJob.class)) throw HrException.conflict("JOB_CLOSED", "This job is no longer open.");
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
        try { mongo.insert(a); } catch (DuplicateKeyException d) { throw HrException.conflict("ALREADY_APPLIED", "You have already applied for this job."); }
        return Map.of("received", true);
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
