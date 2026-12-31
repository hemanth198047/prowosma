package com.prowosma.backend.hr.recruit;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.app.HrService;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Recruitment and applicant tracking. HR administrators run it; interviewers on a panel can read their candidate and submit one scorecard each.
 * Nothing here decides anyone: stage moves, rejections and offers are all taken by a person, and a scorecard is a recommendation. No field records a protected personal characteristic.
 * Offer amounts are visible to HR administrators only. Nothing is emailed to a candidate: "sent" records that HR sent it.
 */
@Service
public class HrRecruitment {
    static final List<String> STAGES = List.of("APPLIED", "SCREEN", "INTERVIEW", "OFFER", "HIRED", "REJECTED", "WITHDRAWN");
    static final Set<String> SOURCES = Set.of("DIRECT", "REFERRAL", "AGENCY", "OTHER");
    static final Set<String> RECS = Set.of("STRONG_YES", "YES", "NO", "STRONG_NO");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final MongoTemplate mongo;
    private final HrService hr;

    private RecCareers careers;
    @org.springframework.beans.factory.annotation.Autowired(required = false) void setCareers(RecCareers c) { this.careers = c; }

    private final RecChecks checks;
    public HrRecruitment(MongoTemplate mongo, HrService hr, RecChecks checks) { this.mongo = mongo; this.hr = hr; this.checks = checks; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    private static String text(Object v, String code, int max, boolean required) {
        String s = str(v);
        if (s.isEmpty()) { if (required) throw HrException.invalid(code, "This is required."); return null; }
        if (s.length() > max) throw HrException.invalid(code, "Use at most " + max + " characters.");
        return s;
    }


    // ───────────── requisitions ─────────────
    private Map<String, Object> reqView(RecRequisition r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId()); m.put("title", r.getTitle()); m.put("departmentId", r.getDepartmentId()); m.put("designationId", r.getDesignationId()); m.put("headcount", r.getHeadcount()); m.put("filled", r.getFilled());
        m.put("justification", r.getJustification()); m.put("status", r.getStatus()); m.put("requestedBy", r.getRequestedBy()); m.put("decidedBy", r.getDecidedBy()); m.put("decisionNote", r.getDecisionNote());
        return m;
    }

    public Map<String, Object> saveRequisition(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        RecRequisition r = new RecRequisition();
        r.setId(UUID.randomUUID().toString()); r.setOrganizationId(c.org()); r.setTitle(text(b.get("title"), "INVALID_TITLE", 120, true));
        int n; try { n = Integer.parseInt(str(b.get("headcount")).isEmpty() ? "1" : str(b.get("headcount"))); if (n < 1 || n > 500) throw new NumberFormatException(); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_HEADCOUNT", "Headcount is 1 to 500."); }
        r.setHeadcount(n); r.setJustification(text(b.get("justification"), "INVALID_JUSTIFICATION", 1000, true));
        r.setDepartmentId(text(b.get("departmentId"), "INVALID_DEPARTMENT", 64, false)); r.setDesignationId(text(b.get("designationId"), "INVALID_DESIGNATION", 64, false));
        r.setRequestedBy(c.email()); r.setCreatedAt(Instant.now());
        mongo.insert(r);
        return reqView(r);
    }

    public List<Map<String, Object>> requisitions(HrContext.Ctx c) {
        c.requireAdmin();
        List<Map<String, Object>> out = new ArrayList<>();
        for (RecRequisition r : mongo.find(Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(300), RecRequisition.class)) out.add(reqView(r));
        return out;
    }

    private Map<String, Object> moveReq(HrContext.Ctx c, String id, String from, String to, Update extra) {
        c.requireAdmin();
        RecRequisition r = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").is(from)), extra.set("status", to), FindAndModifyOptions.options().returnNew(true), RecRequisition.class);
        if (r == null) throw HrException.conflict("WRONG_STATE", "This requisition isn't " + from.toLowerCase() + ".");
        return reqView(r);
    }

    public Map<String, Object> submitRequisition(HrContext.Ctx c, String id) { return moveReq(c, id, "DRAFT", "PENDING", new Update()); }

    /** A different administrator from the requester decides. */
    public Map<String, Object> decideRequisition(HrContext.Ctx c, String id, boolean approve, String note) {
        c.requireAdmin();
        RecRequisition r = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), RecRequisition.class);
        if (r == null) throw HrException.notFound("requisition");
        if (c.email().equalsIgnoreCase(r.getRequestedBy())) throw HrException.forbidden("You can't approve your own requisition.");
        String n = str(note);
        if (!approve && n.isEmpty()) throw HrException.invalid("INVALID_NOTE", "Say why it is rejected.");
        if (n.length() > 300) throw HrException.invalid("INVALID_NOTE", "The note can be at most 300 characters.");
        return moveReq(c, id, "PENDING", approve ? "APPROVED" : "REJECTED", new Update().set("decidedBy", c.email()).set("decisionNote", n.isEmpty() ? null : n));
    }

    // ───────────── jobs ─────────────
    private Map<String, Object> jobView(RecJob j) {
        long apps = mongo.count(Query.query(org(j.getOrganizationId()).and("jobId").is(j.getId())), RecApplication.class);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", j.getId()); m.put("requisitionId", j.getRequisitionId()); m.put("title", j.getTitle()); m.put("description", j.getDescription()); m.put("location", j.getLocation()); m.put("employmentType", j.getEmploymentType()); m.put("status", j.getStatus()); m.put("internal", j.isInternal()); m.put("applications", apps);
        return m;
    }

    public Map<String, Object> openJob(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        RecRequisition r = mongo.findOne(Query.query(org(c.org()).and("_id").is(str(b.get("requisitionId"))).and("status").is("APPROVED")), RecRequisition.class);
        if (r == null) throw HrException.conflict("REQUISITION_NOT_APPROVED", "A job can only be opened from an approved requisition.");
        if (r.getFilled() >= r.getHeadcount()) throw HrException.conflict("FILLED", "Every position on this requisition is filled.");
        RecJob j = new RecJob(); j.setId(UUID.randomUUID().toString()); j.setOrganizationId(c.org()); j.setRequisitionId(r.getId());
        j.setTitle(text(b.get("title") == null ? r.getTitle() : b.get("title"), "INVALID_TITLE", 120, true)); j.setDescription(text(b.get("description"), "INVALID_DESCRIPTION", 10000, true)); j.setLocation(text(b.get("location"), "INVALID_LOCATION", 120, false));
        String t = b.get("employmentType") == null ? "FULL_TIME" : str(b.get("employmentType"));
        if (!Set.of("FULL_TIME", "PART_TIME", "CONTRACT", "INTERN").contains(t)) throw HrException.invalid("INVALID_EMPLOYMENTTYPE", "Choose a valid employment type.");
        j.setEmploymentType(t); j.setInternal(Boolean.TRUE.equals(b.get("internal"))); j.setCreatedAt(Instant.now());
        mongo.insert(j);
        return jobView(j);
    }

    public List<Map<String, Object>> jobs(HrContext.Ctx c) {
        c.requireAdmin();
        List<Map<String, Object>> out = new ArrayList<>();
        for (RecJob j : mongo.find(Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(300), RecJob.class)) out.add(jobView(j));
        return out;
    }

    public Map<String, Object> closeJob(HrContext.Ctx c, String id) {
        c.requireAdmin();
        RecJob j = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id)), new Update().set("status", "CLOSED"), FindAndModifyOptions.options().returnNew(true), RecJob.class);
        if (j == null) throw HrException.notFound("job");
        return jobView(j);
    }

    // ───────────── candidates ─────────────
    private Map<String, Object> candView(RecCandidate k) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", k.getId()); m.put("firstName", k.getFirstName()); m.put("lastName", k.getLastName()); m.put("email", k.getEmail()); m.put("phone", k.getPhone()); m.put("source", k.getSource()); m.put("referrerId", k.getReferrerId()); m.put("agency", k.getAgency());
        m.put("tags", k.getTags()); m.put("notes", k.getNotes()); m.put("talentPool", k.isTalentPool());
        return m;
    }

    public Map<String, Object> addCandidate(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        RecCandidate k = new RecCandidate();
        k.setId(UUID.randomUUID().toString()); k.setOrganizationId(c.org());
        k.setFirstName(text(b.get("firstName"), "INVALID_NAME", 80, true)); k.setLastName(text(b.get("lastName"), "INVALID_NAME", 80, true));
        String email = str(b.get("email")).toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(email).matches() || email.length() > 254) throw HrException.invalid("INVALID_EMAIL", "Enter a valid email.");
        k.setEmail(email); k.setPhone(text(b.get("phone"), "INVALID_PHONE", 30, false));
        String src = b.get("source") == null ? "DIRECT" : str(b.get("source"));
        if (!SOURCES.contains(src)) throw HrException.invalid("INVALID_SOURCE", "Source is one of " + new TreeSet<>(SOURCES) + ".");
        k.setSource(src);
        if ("REFERRAL".equals(src)) { String ref = str(b.get("referrerId")); if (!mongo.exists(Query.query(org(c.org()).and("_id").is(ref).and("status").ne("TERMINATED")), HrEmployee.class)) throw HrException.invalid("INVALID_REFERRER", "Choose the employee who referred them."); k.setReferrerId(ref); }
        if ("AGENCY".equals(src)) k.setAgency(text(b.get("agency"), "INVALID_AGENCY", 120, true));
        k.setNotes(text(b.get("notes"), "INVALID_NOTES", 2000, false)); k.setTags(tags(b.get("tags"))); k.setCreatedAt(Instant.now());
        try { mongo.insert(k); } catch (DuplicateKeyException d) { throw HrException.conflict("CANDIDATE_EXISTS", "A candidate with that email is already on file."); }
        return candView(k);
    }

    @SuppressWarnings("unchecked")
    private static List<String> tags(Object v) {
        List<String> out = new ArrayList<>();
        if (v instanceof List<?> l) for (Object o : l) { String t = str(o).toLowerCase(Locale.ROOT); if (t.isEmpty()) continue; if (t.length() > 30) throw HrException.invalid("INVALID_TAG", "A tag is at most 30 characters."); if (!out.contains(t)) out.add(t); }
        if (out.size() > 20) throw HrException.invalid("INVALID_TAG", "At most 20 tags.");
        return out;
    }

    public Map<String, Object> editCandidate(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        Update u = new Update();
        if (b.containsKey("tags")) u.set("tags", tags(b.get("tags")));
        if (b.containsKey("notes")) u.set("notes", text(b.get("notes"), "INVALID_NOTES", 2000, false));
        if (b.containsKey("talentPool")) u.set("talentPool", Boolean.parseBoolean(str(b.get("talentPool"))));
        if (b.containsKey("phone")) u.set("phone", text(b.get("phone"), "INVALID_PHONE", 30, false));
        if (u.getUpdateObject().isEmpty()) throw HrException.invalid("NO_CHANGE", "Nothing to change.");
        RecCandidate k = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id)), u, FindAndModifyOptions.options().returnNew(true), RecCandidate.class);
        if (k == null) throw HrException.notFound("candidate");
        return candView(k);
    }

    /** Search by name, email or tag. Matching is on what is typed, with no ranking or scoring of people. */
    public List<Map<String, Object>> candidates(HrContext.Ctx c, String q, boolean talentPoolOnly) {
        c.requireAdmin();
        Query query = Query.query(org(c.org()));
        String s = str(q);
        if (!s.isEmpty()) { String rx = Pattern.quote(s); query.addCriteria(new Criteria().orOperator(Criteria.where("firstName").regex(rx, "i"), Criteria.where("lastName").regex(rx, "i"), Criteria.where("email").regex(rx, "i"), Criteria.where("tags").is(s.toLowerCase(Locale.ROOT)))); }
        if (talentPoolOnly) query.addCriteria(Criteria.where("talentPool").is(true));
        List<Map<String, Object>> out = new ArrayList<>();
        for (RecCandidate k : mongo.find(query.with(Sort.by("lastName")).limit(200), RecCandidate.class)) out.add(candView(k));
        return out;
    }

    // ───────────── applications ─────────────
    private Map<String, Object> appView(RecApplication a) {
        RecCandidate k = mongo.findOne(Query.query(org(a.getOrganizationId()).and("_id").is(a.getCandidateId())), RecCandidate.class);
        RecJob j = mongo.findOne(Query.query(org(a.getOrganizationId()).and("_id").is(a.getJobId())), RecJob.class);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId()); m.put("candidateId", a.getCandidateId()); m.put("candidate", k == null ? null : (k.getFirstName() + " " + k.getLastName()).trim()); m.put("jobId", a.getJobId()); m.put("job", j == null ? null : j.getTitle());
        m.put("stage", a.getStage()); m.put("decisionReason", a.getDecisionReason());
        List<Map<String, Object>> h = new ArrayList<>();
        for (RecApplication.Move mv : a.getHistory()) h.add(Map.of("from", String.valueOf(mv.getFrom()), "to", mv.getTo(), "by", mv.getBy(), "at", mv.getAt().toString()));
        m.put("history", h);
        return m;
    }

    public Map<String, Object> apply(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        String cid = str(b.get("candidateId")), jid = str(b.get("jobId"));
        if (!mongo.exists(Query.query(org(c.org()).and("_id").is(cid)), RecCandidate.class)) throw HrException.invalid("INVALID_CANDIDATE", "Choose a candidate.");
        if (!mongo.exists(Query.query(org(c.org()).and("_id").is(jid).and("status").is("OPEN")), RecJob.class)) throw HrException.conflict("JOB_CLOSED", "Choose an open job.");
        RecApplication a = new RecApplication();
        a.setId(c.org() + ":" + cid + ":" + jid); a.setOrganizationId(c.org()); a.setCandidateId(cid); a.setJobId(jid); a.setCreatedAt(Instant.now());
        try { mongo.insert(a); } catch (DuplicateKeyException d) { throw HrException.conflict("ALREADY_APPLIED", "This candidate already has an application for that job."); }
        return appView(a);
    }

    public List<Map<String, Object>> applications(HrContext.Ctx c, String jobId, String stage) {
        c.requireAdmin();
        Query q = Query.query(org(c.org()));
        if (jobId != null && !jobId.isBlank()) q.addCriteria(Criteria.where("jobId").is(jobId));
        if (stage != null && !stage.isBlank()) q.addCriteria(Criteria.where("stage").is(stage));
        List<Map<String, Object>> out = new ArrayList<>();
        for (RecApplication a : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(500), RecApplication.class)) out.add(appView(a));
        return out;
    }

    /** Moves an application along the pipeline. HIRED is reached only by converting an accepted offer. A rejection needs a written reason from the person deciding. */
    public Map<String, Object> moveStage(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        String to = str(b.get("stage")), note = str(b.get("note"));
        if (!STAGES.contains(to) || "HIRED".equals(to)) throw HrException.invalid("INVALID_STAGE", "Choose APPLIED, SCREEN, INTERVIEW, OFFER, REJECTED or WITHDRAWN. Hiring happens when an accepted offer is converted.");
        if (("REJECTED".equals(to) || "WITHDRAWN".equals(to)) && note.isEmpty()) throw HrException.invalid("REASON_REQUIRED", "Write the reason. A person decides this, not the system.");
        if (note.length() > 500) throw HrException.invalid("INVALID_NOTE", "The note can be at most 500 characters.");
        RecApplication cur = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), RecApplication.class);
        if (cur == null) throw HrException.notFound("application");
        if (Set.of("HIRED", "REJECTED", "WITHDRAWN").contains(cur.getStage())) throw HrException.conflict("FINAL", "This application is already " + cur.getStage().toLowerCase() + ".");
        if ("OFFER".equals(to) && !Set.of("INTERVIEW", "SCREEN", "OFFER").contains(cur.getStage())) throw HrException.conflict("TOO_EARLY", "Move it through screening first.");
        RecApplication.Move mv = new RecApplication.Move(); mv.setFrom(cur.getStage()); mv.setTo(to); mv.setBy(c.email()); mv.setNote(note.isEmpty() ? null : note); mv.setAt(Instant.now());
        Update u = new Update().set("stage", to).push("history", mv);
        if ("REJECTED".equals(to) || "WITHDRAWN".equals(to)) u.set("decisionReason", note);
        RecApplication done = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("stage").is(cur.getStage())), u, FindAndModifyOptions.options().returnNew(true), RecApplication.class);
        if (done == null) throw HrException.conflict("STALE", "Someone else just moved this application. Reload and try again.");
        return appView(done);
    }

    // ───────────── interviews and scorecards ─────────────
    private Map<String, Object> intView(RecInterview i) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", i.getId()); m.put("applicationId", i.getApplicationId()); m.put("round", i.getRound()); m.put("scheduledAt", i.getScheduledAt().toString()); m.put("durationMinutes", i.getDurationMinutes()); m.put("modeOrLink", i.getModeOrLink()); m.put("panel", i.getPanel()); m.put("status", i.getStatus());
        return m;
    }

    public Map<String, Object> schedule(HrContext.Ctx c, String applicationId, Map<String, Object> b) {
        c.requireAdmin();
        RecApplication a = mongo.findOne(Query.query(org(c.org()).and("_id").is(applicationId)), RecApplication.class);
        if (a == null) throw HrException.notFound("application");
        if (Set.of("HIRED", "REJECTED", "WITHDRAWN").contains(a.getStage())) throw HrException.conflict("FINAL", "This application is closed.");
        Instant at; try { at = Instant.parse(str(b.get("scheduledAt"))); } catch (RuntimeException e) { throw HrException.invalid("INVALID_TIME", "Give the time as an ISO instant such as 2026-03-02T09:30:00Z."); }
        if (at.isBefore(Instant.now().minus(Duration.ofHours(1)))) throw HrException.invalid("PAST_TIME", "That time has passed.");
        int dur; try { dur = b.get("durationMinutes") == null ? 60 : Integer.parseInt(str(b.get("durationMinutes"))); if (dur < 10 || dur > 480) throw new NumberFormatException(); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_DURATION", "Duration is 10 to 480 minutes."); }
        List<String> panel = new ArrayList<>();
        if (!(b.get("panel") instanceof List<?> l) || l.isEmpty() || l.size() > 10) throw HrException.invalid("INVALID_PANEL", "Choose 1 to 10 interviewers.");
        for (Object o : l) { String e = str(o); if (!mongo.exists(Query.query(org(c.org()).and("_id").is(e).and("status").ne("TERMINATED")), HrEmployee.class)) throw HrException.invalid("INVALID_PANEL", "Every interviewer must be a current employee."); if (!panel.contains(e)) panel.add(e); }
        RecInterview i = new RecInterview(); i.setId(UUID.randomUUID().toString()); i.setOrganizationId(c.org()); i.setApplicationId(applicationId); i.setRound(text(b.get("round"), "INVALID_ROUND", 60, true)); i.setScheduledAt(at); i.setDurationMinutes(dur); i.setModeOrLink(text(b.get("modeOrLink"), "INVALID_MODE", 300, false)); i.setPanel(panel); i.setScheduledBy(c.email());
        mongo.insert(i);
        mongo.updateFirst(Query.query(org(c.org()).and("_id").is(applicationId).and("stage").in("APPLIED", "SCREEN")), new Update().set("stage", "INTERVIEW").push("history", move(a.getStage(), "INTERVIEW", c.email())), RecApplication.class);
        return intView(i);
    }

    private static RecApplication.Move move(String from, String to, String by) { RecApplication.Move m = new RecApplication.Move(); m.setFrom(from); m.setTo(to); m.setBy(by); m.setAt(Instant.now()); return m; }

    public List<Map<String, Object>> interviews(HrContext.Ctx c, String applicationId) {
        Query q = Query.query(org(c.org()));
        if (applicationId != null && !applicationId.isBlank()) q.addCriteria(Criteria.where("applicationId").is(applicationId));
        if (!c.admin()) { if (c.employeeId() == null) return List.of(); q.addCriteria(Criteria.where("panel").is(c.employeeId())); }
        List<Map<String, Object>> out = new ArrayList<>();
        for (RecInterview i : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "scheduledAt")).limit(300), RecInterview.class)) out.add(intView(i));
        return out;
    }

    /** One scorecard per panel member and interview. Panel members only; a rating and a recommendation, not a decision. */
    public Map<String, Object> submitScorecard(HrContext.Ctx c, String interviewId, Map<String, Object> b) {
        RecInterview i = mongo.findOne(Query.query(org(c.org()).and("_id").is(interviewId)), RecInterview.class);
        if (i == null || c.employeeId() == null || !i.getPanel().contains(c.employeeId())) throw HrException.notFound("interview");
        if ("CANCELLED".equals(i.getStatus())) throw HrException.conflict("CANCELLED", "This interview was cancelled.");
        if (i.getScheduledAt().isAfter(Instant.now().plus(Duration.ofHours(1)))) throw HrException.conflict("NOT_YET", "The interview hasn't happened yet.");
        int rating; try { rating = Integer.parseInt(str(b.get("rating"))); if (rating < 1 || rating > 5) throw new NumberFormatException(); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_RATING", "Rate 1 to 5."); }
        String rec = str(b.get("recommendation"));
        if (!RECS.contains(rec)) throw HrException.invalid("INVALID_RECOMMENDATION", "Recommendation is one of " + new TreeSet<>(RECS) + ".");
        RecScorecard s = new RecScorecard(); s.setId(interviewId + ":" + c.employeeId()); s.setOrganizationId(c.org()); s.setInterviewId(interviewId); s.setApplicationId(i.getApplicationId()); s.setInterviewerId(c.employeeId()); s.setRating(rating); s.setRecommendation(rec);
        s.setComments(text(b.get("comments"), "INVALID_COMMENTS", 3000, true)); s.setAt(Instant.now());
        try { mongo.insert(s); } catch (DuplicateKeyException d) { throw HrException.conflict("ALREADY_SUBMITTED", "You have already submitted your scorecard."); }
        return scoreView(s);
    }

    private Map<String, Object> scoreView(RecScorecard s) { return Map.of("id", s.getId(), "interviewerId", s.getInterviewerId(), "rating", s.getRating(), "recommendation", s.getRecommendation(), "comments", s.getComments(), "interviewId", s.getInterviewId()); }

    /** HR sees every scorecard. A panel member sees others' only after submitting their own, so nobody's view is swayed by another's. */
    public List<Map<String, Object>> scorecards(HrContext.Ctx c, String interviewId) {
        RecInterview i = mongo.findOne(Query.query(org(c.org()).and("_id").is(interviewId)), RecInterview.class);
        if (i == null || (!c.admin() && (c.employeeId() == null || !i.getPanel().contains(c.employeeId())))) throw HrException.notFound("interview");
        boolean mineDone = c.employeeId() != null && mongo.exists(Query.query(Criteria.where("_id").is(interviewId + ":" + c.employeeId())), RecScorecard.class);
        List<Map<String, Object>> out = new ArrayList<>();
        for (RecScorecard s : mongo.find(Query.query(org(c.org()).and("interviewId").is(interviewId)), RecScorecard.class)) if (c.admin() || mineDone || s.getInterviewerId().equals(c.employeeId())) out.add(scoreView(s));
        return out;
    }

    public Map<String, Object> cancelInterview(HrContext.Ctx c, String id) {
        c.requireAdmin();
        RecInterview i = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").is("SCHEDULED")), new Update().set("status", "CANCELLED"), FindAndModifyOptions.options().returnNew(true), RecInterview.class);
        if (i == null) throw HrException.conflict("NOT_SCHEDULED", "Only a scheduled interview can be cancelled.");
        return intView(i);
    }

    // ───────────── offers ─────────────
    private Map<String, Object> offerView(RecOffer o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.getId()); m.put("applicationId", o.getApplicationId()); m.put("designationId", o.getDesignationId()); m.put("startDate", o.getStartDate()); m.put("monthlyAmount", o.getMonthlyAmount()); m.put("currency", o.getCurrency());
        m.put("status", o.getStatus()); m.put("preparedBy", o.getPreparedBy()); m.put("approvedBy", o.getApprovedBy()); m.put("negotiationNotes", o.getNegotiationNotes()); m.put("employeeId", o.getEmployeeId());
        return m;
    }

    public Map<String, Object> prepareOffer(HrContext.Ctx c, String applicationId, Map<String, Object> b) {
        c.requireAdmin();
        RecApplication a = mongo.findOne(Query.query(org(c.org()).and("_id").is(applicationId).and("stage").is("OFFER")), RecApplication.class);
        if (a == null) throw HrException.conflict("NOT_AT_OFFER", "Move the application to the offer stage first.");
        if (mongo.exists(Query.query(org(c.org()).and("applicationId").is(applicationId).and("status").in("DRAFT", "PENDING_APPROVAL", "APPROVED", "SENT", "ACCEPTED")), RecOffer.class)) throw HrException.conflict("OFFER_OPEN", "There is already an offer in progress for this application.");
        RecOffer o = new RecOffer(); o.setId(UUID.randomUUID().toString()); o.setOrganizationId(c.org()); o.setApplicationId(applicationId);
        o.setDesignationId(text(b.get("designationId"), "INVALID_DESIGNATION", 64, false));
        try { LocalDate d = LocalDate.parse(str(b.get("startDate"))); if (d.isBefore(LocalDate.now())) throw new RuntimeException(); o.setStartDate(d.toString()); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", "Give a start date that isn't in the past."); }
        String cur = str(b.get("currency")).toUpperCase(Locale.ROOT);
        if (!cur.matches("[A-Z]{3}")) throw HrException.invalid("INVALID_CURRENCY", "Use a 3-letter currency code.");
        BigDecimal amt; try { amt = new BigDecimal(str(b.get("monthlyAmount"))); if (amt.signum() <= 0 || amt.scale() > 2 || amt.compareTo(new BigDecimal("1000000000")) > 0) throw new NumberFormatException(); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_AMOUNT", "Enter a positive monthly amount with at most 2 decimals."); }
        o.setCurrency(cur); o.setMonthlyAmount(amt); o.setPreparedBy(c.email()); o.setCreatedAt(Instant.now());
        mongo.insert(o);
        return offerView(o);
    }

    public List<Map<String, Object>> offers(HrContext.Ctx c, String applicationId) {
        c.requireAdmin();
        Query q = Query.query(org(c.org()));
        if (applicationId != null && !applicationId.isBlank()) q.addCriteria(Criteria.where("applicationId").is(applicationId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (RecOffer o : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), RecOffer.class)) out.add(offerView(o));
        return out;
    }

    private RecOffer step(HrContext.Ctx c, String id, String from, String to, Update extra) {
        c.requireAdmin();
        RecOffer o = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").is(from)), extra.set("status", to), FindAndModifyOptions.options().returnNew(true), RecOffer.class);
        if (o == null) throw HrException.conflict("WRONG_STATE", "This offer isn't " + from.toLowerCase().replace('_', ' ') + ".");
        return o;
    }

    public Map<String, Object> submitOffer(HrContext.Ctx c, String id) { return offerView(step(c, id, "DRAFT", "PENDING_APPROVAL", new Update())); }

    public Map<String, Object> approveOffer(HrContext.Ctx c, String id) {
        c.requireAdmin();
        RecOffer o = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), RecOffer.class);
        if (o == null) throw HrException.notFound("offer");
        if (c.email().equalsIgnoreCase(o.getPreparedBy())) throw HrException.forbidden("You can't approve an offer you prepared.");
        return offerView(step(c, id, "PENDING_APPROVAL", "APPROVED", new Update().set("approvedBy", c.email())));
    }

    /** Records that HR sent the approved offer to the candidate. Nothing is emailed from here. */
    public Map<String, Object> markOfferSent(HrContext.Ctx c, String id) { return offerView(step(c, id, "APPROVED", "SENT", new Update())); }

    /** Records the candidate's answer and any negotiation notes, as told to HR. */
    public Map<String, Object> recordOfferAnswer(HrContext.Ctx c, String id, boolean accepted, String notes) {
        String n = str(notes);
        if (n.length() > 1000) throw HrException.invalid("INVALID_NOTES", "Notes can be at most 1,000 characters.");
        Update u = new Update(); if (!n.isEmpty()) u.set("negotiationNotes", n);
        return offerView(step(c, id, "SENT", accepted ? "ACCEPTED" : "DECLINED", u));
    }

    public Map<String, Object> withdrawOffer(HrContext.Ctx c, String id) {
        c.requireAdmin();
        RecOffer o = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").in("DRAFT", "PENDING_APPROVAL", "APPROVED", "SENT")), new Update().set("status", "WITHDRAWN"), FindAndModifyOptions.options().returnNew(true), RecOffer.class);
        if (o == null) throw HrException.conflict("WRONG_STATE", "This offer can't be withdrawn now.");
        return offerView(o);
    }

    /**
     * Turns an accepted offer into an employee record. The offer is claimed first (ACCEPTED to CONVERTED), so a double click can't create two people; if creating the employee fails, the claim is undone.
     * The offered amount is not copied into payroll: pay is set up there, by payroll administrators.
     */
    public Map<String, Object> convertToEmployee(HrContext.Ctx c, String offerId, Map<String, Object> b) {
        c.requireAdmin();
        RecOffer pending = mongo.findOne(Query.query(org(c.org()).and("_id").is(offerId)), RecOffer.class);
        if (pending != null) checks.requireClearedToHire(c.org(), pending.getApplicationId());     // a background check that was asked for must be finished and cleared
        RecOffer o = step(c, offerId, "ACCEPTED", "CONVERTED", new Update());
        try {
            RecApplication a = mongo.findOne(Query.query(org(c.org()).and("_id").is(o.getApplicationId())), RecApplication.class);
            RecCandidate k = mongo.findOne(Query.query(org(c.org()).and("_id").is(a.getCandidateId())), RecCandidate.class);
            RecJob j = mongo.findOne(Query.query(org(c.org()).and("_id").is(a.getJobId())), RecJob.class);
            RecRequisition r = mongo.findOne(Query.query(org(c.org()).and("_id").is(j.getRequisitionId())), RecRequisition.class);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("firstName", k.getFirstName()); body.put("lastName", k.getLastName()); body.put("workEmail", b.get("workEmail") == null ? k.getEmail() : b.get("workEmail")); body.put("joinDate", o.getStartDate());
            body.put("employmentType", j.getEmploymentType()); body.put("location", j.getLocation()); body.put("departmentId", r == null ? null : r.getDepartmentId());
            body.put("designationId", o.getDesignationId() != null ? o.getDesignationId() : (r == null ? null : r.getDesignationId())); body.put("managerId", b.get("managerId"));
            Map<String, Object> emp = hr.create(c, body);
            mongo.updateFirst(Query.query(Criteria.where("_id").is(offerId)), new Update().set("employeeId", String.valueOf(emp.get("id"))), RecOffer.class);
            Update ua = new Update().set("stage", "HIRED").set("hiredAt", Instant.now()).push("history", move(a.getStage(), "HIRED", c.email()));
            mongo.updateFirst(Query.query(Criteria.where("_id").is(a.getId())), ua, RecApplication.class);
            if (r != null) {
                RecRequisition after = mongo.findAndModify(Query.query(Criteria.where("_id").is(r.getId())), new Update().inc("filled", 1), FindAndModifyOptions.options().returnNew(true), RecRequisition.class);
                if (after != null && after.getFilled() >= after.getHeadcount()) { mongo.updateFirst(Query.query(Criteria.where("_id").is(j.getId())), new Update().set("status", "CLOSED"), RecJob.class); mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("status", "CLOSED"), RecRequisition.class); }
            }
            return Map.of("offerId", offerId, "employee", emp);
        } catch (RuntimeException e) {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(offerId).and("employeeId").is(null)), new Update().set("status", "ACCEPTED"), RecOffer.class);
            throw e;
        }
    }

    // ───────────── analytics ─────────────
    /** Pipeline counts, sources, and time to hire (application to hire, in days). Cost per hire (per currency) divides the costs HR typed in by the number hired. */
    public Map<String, Object> analytics(HrContext.Ctx c) {
        c.requireAdmin();
        Map<String, Long> byStage = new LinkedHashMap<>(); for (String s : STAGES) byStage.put(s, 0L);
        List<RecApplication> apps = mongo.find(Query.query(org(c.org())), RecApplication.class);
        Map<String, String> source = new HashMap<>();
        for (RecCandidate k : mongo.find(Query.query(org(c.org())), RecCandidate.class)) source.put(k.getId(), k.getSource());
        Map<String, Long> hiresBySource = new TreeMap<>();
        double total = 0; long hired = 0;
        for (RecApplication a : apps) {
            byStage.merge(a.getStage(), 1L, Long::sum);
            if ("HIRED".equals(a.getStage()) && a.getHiredAt() != null) { hired++; total += Duration.between(a.getCreatedAt(), a.getHiredAt()).toHours() / 24.0; hiresBySource.merge(source.getOrDefault(a.getCandidateId(), "OTHER"), 1L, Long::sum); }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("openJobs", mongo.count(Query.query(org(c.org()).and("status").is("OPEN")), RecJob.class)); out.put("applicationsByStage", byStage); out.put("hires", hired);
        out.put("averageDaysToHire", hired == 0 ? null : Math.round(total / hired * 10) / 10.0); out.put("hiresBySource", hiresBySource);
        if (careers != null) out.put("costPerHire", careers.costPerHire(c.org(), hired));
        return out;
    }
}
