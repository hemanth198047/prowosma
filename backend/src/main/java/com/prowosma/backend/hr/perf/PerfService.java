package com.prowosma.backend.hr.perf;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrEmployeeSkill;
import com.prowosma.backend.hr.perf.PerfModels.*;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Performance reviews, feedback, one-on-ones, development and improvement plans, competency gaps and succession.
 * Every rating and decision here is typed in by a person. Nothing in this module scores, ranks or recommends action on a person, and it never
 * changes pay, promotion or employment status.
 */
@Service
public class PerfService {
    private static final Set<String> READINESS = Set.of("READY_NOW", "ONE_TO_TWO_YEARS", "THREE_PLUS");
    private final MongoTemplate mongo;
    public PerfService(MongoTemplate mongo) { this.mongo = mongo; }

    private static String s(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    private static String id8() { return UUID.randomUUID().toString().substring(0, 8); }
    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static LocalDate date(Object v, String what) { try { return LocalDate.parse(s(v)); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", what + " must be a date (year-month-day)."); } }

    private HrEmployee emp(String org, String id) { return id == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(id)), HrEmployee.class); }
    private HrEmployee needEmp(String org, String id) { HrEmployee e = emp(org, id); if (e == null) throw HrException.notFound("employee"); return e; }
    private static String name(HrEmployee e) { return e == null ? "" : (s(e.getFirstName()) + " " + s(e.getLastName())).trim(); }
    private boolean isManagerOf(HrContext.Ctx c, HrEmployee e) { return c.employeeId() != null && c.employeeId().equals(e.getManagerId()); }
    private void requireSelf(HrContext.Ctx c) { if (c.employeeId() == null) throw HrException.conflict("NO_EMPLOYEE_RECORD", "You don't have an employee record yet. Ask HR to link your work email."); }

    // ── cycles ───────────────────────────────────────────────────────────────
    public List<Cycle> cycles(HrContext.Ctx c) { return mongo.find(Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(100), Cycle.class); }

    @SuppressWarnings("unchecked")
    public Cycle saveCycle(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        Cycle cy;
        if (id == null) { cy = new Cycle(); cy.setOrganizationId(c.org()); cy.setCreatedBy(c.email()); cy.setCreatedAt(Instant.now()); }
        else { cy = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), Cycle.class); if (cy == null) throw HrException.notFound("review cycle"); if (!"DRAFT".equals(cy.getStatus())) throw HrException.conflict("LOCKED", "A cycle can only be edited while it is a draft. The criteria must not change once people are being rated."); }
        String n = s(b.get("name")); if (n.isEmpty() || n.length() > 100) throw HrException.invalid("INVALID_NAME", "Give the cycle a name of up to 100 characters.");
        LocalDate a = date(b.get("startDate"), "The start date"), z = date(b.get("endDate"), "The end date"); if (z.isBefore(a)) throw HrException.invalid("INVALID_DATES", "The end can't be before the start.");
        List<Criterion> cr = new ArrayList<>(); int total = 0;
        if (b.get("criteria") instanceof List<?> l) for (Object o : l) { if (!(o instanceof Map<?, ?> m)) continue; Criterion k = new Criterion(); k.setId(s(m.get("id")).isEmpty() ? id8() : s(m.get("id"))); k.setName(s(m.get("name"))); k.setDescription(s(m.get("description")));
            try { k.setWeight(Integer.parseInt(s(m.get("weight")))); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_WEIGHT", "Each criterion's weight is a whole number."); }
            if (k.getName().isEmpty() || k.getName().length() > 80 || k.getWeight() < 1 || k.getWeight() > 100) throw HrException.invalid("INVALID_CRITERION", "Each criterion needs a name and a weight from 1 to 100."); total += k.getWeight(); cr.add(k); }
        if (cr.isEmpty() || cr.size() > 15) throw HrException.invalid("INVALID_CRITERIA", "Add 1 to 15 criteria.");
        if (total != 100) throw HrException.invalid("WEIGHTS", "The weights add up to " + total + ". They must add up to 100.");
        cy.setName(n); cy.setStartDate(a.toString()); cy.setEndDate(z.toString()); cy.setCriteria(cr);
        return mongo.save(cy);
    }

    private Cycle cycle(String org, String id) { Cycle cy = id == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(id)), Cycle.class); if (cy == null) throw HrException.notFound("review cycle"); return cy; }

    /** DRAFT to OPEN creates a review for every active employee. OPEN to CALIBRATION to CLOSED moves forward only. */
    public Cycle advance(HrContext.Ctx c, String id) {
        c.requireAdmin();
        Cycle cy = cycle(c.org(), id);
        String next = switch (cy.getStatus()) { case "DRAFT" -> "OPEN"; case "OPEN" -> "CALIBRATION"; case "CALIBRATION" -> "CLOSED"; default -> throw HrException.conflict("CLOSED", "This cycle is already closed."); };
        if ("OPEN".equals(next)) {
            for (HrEmployee e : mongo.find(Query.query(org(c.org()).and("status").is("ACTIVE")).limit(10000), HrEmployee.class)) {
                String rid = cy.getId() + ":" + e.getId();
                if (mongo.exists(Query.query(Criteria.where("_id").is(rid)), Review.class)) continue;
                Review r = new Review(); r.setId(rid); r.setOrganizationId(c.org()); r.setCycleId(cy.getId()); r.setEmployeeId(e.getId()); r.setManagerId(e.getManagerId()); r.setUpdatedAt(Instant.now());
                mongo.insert(r);
            }
        }
        cy.setStatus(next); return mongo.save(cy);
    }

    // ── reviews ──────────────────────────────────────────────────────────────
    private Review review(HrContext.Ctx c, String id) {
        Review r = id == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), Review.class);
        if (r == null) throw HrException.notFound("review");
        HrEmployee e = needEmp(c.org(), r.getEmployeeId());
        if (!(c.admin() || c.employeeId() != null && (c.employeeId().equals(r.getEmployeeId()) || isManagerOf(c, e) || r.getPeerIds().contains(c.employeeId())))) throw HrException.notFound("review");
        return r;
    }

    /** What the caller may see: the employee sees their manager's appraisal and rating only after it is shared; a peer sees only that they were asked. */
    private Map<String, Object> view(HrContext.Ctx c, Review r, Cycle cy) {
        boolean self = c.employeeId() != null && c.employeeId().equals(r.getEmployeeId());
        boolean peer = !self && !c.admin() && r.getPeerIds().contains(c.employeeId()) && !isManagerOf(c, needEmp(c.org(), r.getEmployeeId()));
        boolean shared = Set.of("SHARED", "ACKNOWLEDGED").contains(r.getStatus());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId()); m.put("cycleId", r.getCycleId()); m.put("cycleName", cy.getName()); m.put("cycleStatus", cy.getStatus()); m.put("criteria", cy.getCriteria());
        HrEmployee e = emp(c.org(), r.getEmployeeId()); m.put("employeeId", r.getEmployeeId()); m.put("employeeName", name(e)); m.put("managerName", name(emp(c.org(), r.getManagerId()))); m.put("status", r.getStatus());
        m.put("self", peer ? null : r.getSelf());
        boolean seeManager = !self && !peer || shared;
        m.put("manager", seeManager ? r.getManager() : (self && r.getManager() != null ? Map.of("hidden", true) : null));
        m.put("finalRating", seeManager || shared ? (shared || !self ? r.getFinalRating() : null) : null);
        m.put("calibrationNote", !self && !peer ? r.getCalibrationNote() : null);
        m.put("employeeComment", r.getEmployeeComment()); m.put("peerCount", r.getPeerIds().size());
        if (!self && !peer) m.put("peerIds", r.getPeerIds());
        m.put("goals", peer ? List.of() : linkedGoals(c.org(), r.getGoalIds()));
        m.put("canManage", c.admin() || isManagerOf(c, needEmp(c.org(), r.getEmployeeId()))); m.put("isSelf", self); m.put("isPeer", peer);
        return m;
    }

    /** The caller's own review in each cycle, the reviews of their direct reports, and (for HR) everyone's. */
    public List<Map<String, Object>> reviews(HrContext.Ctx c, String cycleId, String scope) {
        Cycle cy = cycle(c.org(), cycleId);
        List<Review> rs;
        if ("ALL".equals(scope)) { c.requireAdmin(); rs = mongo.find(Query.query(org(c.org()).and("cycleId").is(cycleId)).limit(10000), Review.class); }
        else if ("TEAM".equals(scope)) { requireSelf(c); rs = mongo.find(Query.query(org(c.org()).and("cycleId").is(cycleId).and("managerId").is(c.employeeId())).limit(500), Review.class); }
        else if ("PEER".equals(scope)) { requireSelf(c); rs = mongo.find(Query.query(org(c.org()).and("cycleId").is(cycleId).and("peerIds").is(c.employeeId())).limit(100), Review.class); }
        else { requireSelf(c); rs = mongo.find(Query.query(Criteria.where("_id").is(cycleId + ":" + c.employeeId())), Review.class); }
        List<Map<String, Object>> out = new ArrayList<>(); for (Review r : rs) out.add(view(c, r, cy));
        return out;
    }

    public Map<String, Object> getReview(HrContext.Ctx c, String id) { Review r = review(c, id); return view(c, r, cycle(c.org(), r.getCycleId())); }

    private Appraisal appraisal(Cycle cy, Map<String, Object> b, String by) {
        Appraisal a = new Appraisal(); a.setBy(by); a.setSubmittedAt(Instant.now()); a.setSummary(s(b.get("summary")).length() > 3000 ? s(b.get("summary")).substring(0, 3000) : s(b.get("summary")));
        Map<?, ?> rm = b.get("ratings") instanceof Map<?, ?> m ? m : Map.of(), cm = b.get("comments") instanceof Map<?, ?> m ? m : Map.of();
        BigDecimal sum = BigDecimal.ZERO;
        for (Criterion k : cy.getCriteria()) {
            int v; try { v = Integer.parseInt(s(rm.get(k.getId()))); } catch (NumberFormatException e) { throw HrException.invalid("MISSING_RATING", "Rate '" + k.getName() + "' from 1 to 5."); }
            if (v < 1 || v > 5) throw HrException.invalid("INVALID_RATING", "Ratings are 1 to 5.");
            a.getRatings().put(k.getId(), v); String cmt = s(cm.get(k.getId())); if (cmt.length() > 1500) throw HrException.invalid("TOO_LONG", "Keep each comment under 1,500 characters."); if (!cmt.isEmpty()) a.getComments().put(k.getId(), cmt);
            sum = sum.add(BigDecimal.valueOf(v).multiply(BigDecimal.valueOf(k.getWeight())));
        }
        a.setWeighted(sum.divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP).doubleValue());
        return a;
    }

    public Map<String, Object> submitSelf(HrContext.Ctx c, String id, Map<String, Object> b) {
        requireSelf(c); Review r = review(c, id); Cycle cy = cycle(c.org(), r.getCycleId());
        if (!c.employeeId().equals(r.getEmployeeId())) throw HrException.forbidden("Only the person being reviewed writes the self-appraisal.");
        if (!"OPEN".equals(cy.getStatus())) throw HrException.conflict("NOT_OPEN", "This cycle isn't open for appraisals.");
        if (!"PENDING".equals(r.getStatus())) throw HrException.conflict("ALREADY_SUBMITTED", "Your self-appraisal is already in.");
        r.setSelf(appraisal(cy, b, c.email())); r.setStatus("SELF_DONE"); r.setUpdatedAt(Instant.now()); mongo.save(r); return view(c, r, cy);
    }

    public Map<String, Object> submitManager(HrContext.Ctx c, String id, Map<String, Object> b) {
        Review r = review(c, id); Cycle cy = cycle(c.org(), r.getCycleId()); HrEmployee e = needEmp(c.org(), r.getEmployeeId());
        if (!isManagerOf(c, e) && !c.admin()) throw HrException.forbidden("Only the person's manager (or HR) writes the manager appraisal.");
        if (c.employeeId() != null && c.employeeId().equals(r.getEmployeeId())) throw HrException.forbidden("You can't write your own manager appraisal.");
        if (!"OPEN".equals(cy.getStatus())) throw HrException.conflict("NOT_OPEN", "This cycle isn't open for appraisals.");
        if (!Set.of("PENDING", "SELF_DONE").contains(r.getStatus())) throw HrException.conflict("ALREADY_SUBMITTED", "The manager appraisal is already in.");
        r.setManager(appraisal(cy, b, c.email())); r.setStatus("MANAGER_DONE"); r.setUpdatedAt(Instant.now()); mongo.save(r); return view(c, r, cy);
    }

    /** The manager (or HR) names who to ask for 360 feedback. The person being reviewed doesn't see who was asked. */
    public Map<String, Object> setPeers(HrContext.Ctx c, String id, List<String> peerIds) {
        Review r = review(c, id); Cycle cy = cycle(c.org(), r.getCycleId()); HrEmployee e = needEmp(c.org(), r.getEmployeeId());
        if (!isManagerOf(c, e) && !c.admin()) throw HrException.forbidden("Only the person's manager (or HR) chooses who to ask.");
        if (peerIds == null || peerIds.size() > 12) throw HrException.invalid("INVALID_PEERS", "Choose up to 12 people.");
        Set<String> ids = new LinkedHashSet<>(); for (String p : peerIds) { if (p.equals(r.getEmployeeId())) throw HrException.invalid("INVALID_PEERS", "A person can't review themselves as a peer."); needEmp(c.org(), p); ids.add(p); }
        r.setPeerIds(new ArrayList<>(ids)); mongo.save(r); return view(c, r, cy);
    }

    public void peerFeedback(HrContext.Ctx c, String reviewId, Map<String, Object> b) {
        requireSelf(c); Review r = mongo.findOne(Query.query(org(c.org()).and("_id").is(reviewId)), Review.class);
        if (r == null || !r.getPeerIds().contains(c.employeeId())) throw HrException.notFound("review");
        Cycle cy = cycle(c.org(), r.getCycleId()); if (!"OPEN".equals(cy.getStatus())) throw HrException.conflict("NOT_OPEN", "This cycle isn't open.");
        if (mongo.exists(Query.query(org(c.org()).and("cycleId").is(cy.getId()).and("kind").is("PEER_360").and("fromId").is(c.employeeId()).and("toId").is(r.getEmployeeId())), Feedback.class)) throw HrException.conflict("ALREADY_SUBMITTED", "You already gave feedback for this person.");
        Appraisal a = appraisal(cy, b, c.email());
        Feedback f = new Feedback(); f.setOrganizationId(c.org()); f.setFromId(c.employeeId()); f.setToId(r.getEmployeeId()); f.setKind("PEER_360"); f.setCycleId(cy.getId()); f.setRatings(a.getRatings()); f.setText(s(b.get("summary")).length() > 3000 ? s(b.get("summary")).substring(0, 3000) : s(b.get("summary"))); f.setVisibleToRecipient(false); f.setAt(Instant.now());
        mongo.insert(f);
    }

    /** 360 results: average per criterion, shown only once at least three people answered, so no one can be picked out. Never shows who said what. */
    public Map<String, Object> peerSummary(HrContext.Ctx c, String reviewId) {
        Review r = review(c, reviewId); Cycle cy = cycle(c.org(), r.getCycleId()); HrEmployee e = needEmp(c.org(), r.getEmployeeId());
        boolean self = c.employeeId() != null && c.employeeId().equals(r.getEmployeeId());
        if (self && !Set.of("SHARED", "ACKNOWLEDGED").contains(r.getStatus())) throw HrException.forbidden("This is shared with you once your review is shared.");
        if (!self && !isManagerOf(c, e) && !c.admin()) throw HrException.forbidden("Only the person, their manager or HR can see this.");
        List<Feedback> fs = mongo.find(Query.query(org(c.org()).and("cycleId").is(cy.getId()).and("kind").is("PEER_360").and("toId").is(r.getEmployeeId())), Feedback.class);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("answered", fs.size()); m.put("asked", r.getPeerIds().size());
        if (fs.size() < 3) { m.put("hidden", true); m.put("note", "Results appear once at least 3 people have answered."); return m; }
        Map<String, Double> avg = new LinkedHashMap<>();
        for (Criterion k : cy.getCriteria()) avg.put(k.getName(), Math.round(fs.stream().mapToInt(f -> f.getRatings().getOrDefault(k.getId(), 0)).average().orElse(0) * 10) / 10.0);
        m.put("averages", avg);
        List<String> comments = fs.stream().map(Feedback::getText).filter(t -> t != null && !t.isBlank()).sorted().toList(); m.put("comments", comments);
        return m;
    }

    /** HR records the rating a person decided on after discussing it. If it is far from the manager's own weighted score, a written reason is required. */
    /** What a linked goal shows: its title, progress and status, as the Goals module has them now. Goals that were deleted, or belong to another company, are left out. */
    private List<Map<String, Object>> linkedGoals(String org, List<String> ids) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (ids == null || ids.isEmpty()) return out;
        Map<String, com.prowosma.backend.model.Goal> byId = new HashMap<>();
        for (com.prowosma.backend.model.Goal g : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("_id").in(ids)), com.prowosma.backend.model.Goal.class)) byId.put(g.getId(), g);
        for (String id : ids) {
            com.prowosma.backend.model.Goal g = byId.get(id); if (g == null) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", g.getId()); m.put("title", g.getTitle()); m.put("progress", g.getProgress()); m.put("status", g.getStatus()); m.put("quarter", g.getQuarter()); m.put("level", g.getLevel());
            out.add(m);
        }
        return out;
    }

    /** The manager or HR links the goals this review looked at, up to 10, until the review is shared. It replaces the earlier list. */
    public Map<String, Object> linkGoals(HrContext.Ctx c, String id, Map<String, Object> b) {
        Review r = review(c, id); Cycle cy = cycle(c.org(), r.getCycleId());
        if (!(c.admin() || isManagerOf(c, needEmp(c.org(), r.getEmployeeId())))) throw HrException.forbidden("Only the person's manager or HR can link goals to a review.");
        if (Set.of("SHARED", "ACKNOWLEDGED").contains(r.getStatus())) throw HrException.conflict("SHARED", "This review was already shared.");
        if (!(b.get("goalIds") instanceof List<?> raw)) throw HrException.invalid("INVALID_GOALS", "Send the goals as a list.");
        LinkedHashSet<String> ids = new LinkedHashSet<>(); for (Object o : raw) { String g = s(o); if (!g.isEmpty()) ids.add(g); }
        if (ids.size() > 10) throw HrException.invalid("TOO_MANY_GOALS", "Link at most 10 goals.");
        long found = ids.isEmpty() ? 0 : mongo.count(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").in(ids)), com.prowosma.backend.model.Goal.class);
        if (found != ids.size()) throw HrException.invalid("INVALID_GOAL", "One of those goals doesn't exist in your company.");
        r.setGoalIds(new ArrayList<>(ids)); r.setUpdatedAt(Instant.now());
        mongo.save(r); return view(c, r, cy);
    }

    public Map<String, Object> calibrate(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin(); Review r = review(c, id); Cycle cy = cycle(c.org(), r.getCycleId());
        if (!"CALIBRATION".equals(cy.getStatus())) throw HrException.conflict("NOT_CALIBRATION", "Calibration happens while the cycle is in the calibration stage.");
        if (r.getManager() == null) throw HrException.conflict("NO_MANAGER_APPRAISAL", "The manager appraisal isn't in yet.");
        if (Set.of("SHARED", "ACKNOWLEDGED").contains(r.getStatus())) throw HrException.conflict("SHARED", "This review was already shared.");
        double v; try { v = Double.parseDouble(s(b.get("finalRating"))); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_RATING", "The final rating is a number from 1 to 5."); }
        if (v < 1 || v > 5) throw HrException.invalid("INVALID_RATING", "The final rating is a number from 1 to 5.");
        v = Math.round(v * 10) / 10.0; String note = s(b.get("note"));
        if (Math.abs(v - r.getManager().getWeighted()) > 0.5 && note.length() < 10) throw HrException.invalid("REASON_REQUIRED", "The final rating differs from the manager's score (" + r.getManager().getWeighted() + ") by more than 0.5. Write the reason.");
        r.setFinalRating(v); r.setCalibrationNote(note.isEmpty() ? null : note.length() > 1500 ? note.substring(0, 1500) : note); r.setCalibratedBy(c.email()); r.setCalibratedAt(Instant.now()); r.setStatus("CALIBRATED"); r.setUpdatedAt(Instant.now());
        mongo.save(r); return view(c, r, cy);
    }

    public Map<String, Object> share(HrContext.Ctx c, String id) {
        c.requireAdmin(); Review r = review(c, id); Cycle cy = cycle(c.org(), r.getCycleId());
        if (!"CALIBRATED".equals(r.getStatus())) throw HrException.conflict("NOT_CALIBRATED", "Record the final rating before sharing.");
        r.setStatus("SHARED"); r.setSharedAt(Instant.now()); mongo.save(r); return view(c, r, cy);
    }

    /** The employee confirms they have seen the outcome and may add their own view. This is not agreement. */
    public Map<String, Object> acknowledge(HrContext.Ctx c, String id, String comment) {
        requireSelf(c); Review r = review(c, id); Cycle cy = cycle(c.org(), r.getCycleId());
        if (!c.employeeId().equals(r.getEmployeeId())) throw HrException.forbidden("Only the person reviewed can acknowledge it.");
        if (!"SHARED".equals(r.getStatus())) throw HrException.conflict("NOT_SHARED", "Your review hasn't been shared yet.");
        if (s(comment).length() > 2000) throw HrException.invalid("TOO_LONG", "Keep your comment under 2,000 characters.");
        r.setEmployeeComment(s(comment).isEmpty() ? null : s(comment)); r.setAcknowledgedAt(Instant.now()); r.setStatus("ACKNOWLEDGED"); mongo.save(r); return view(c, r, cy);
    }

    /** Completion and spread of final ratings. HR only. Groups smaller than 3 are not broken out by department. */
    public Map<String, Object> analytics(HrContext.Ctx c, String cycleId) {
        c.requireAdmin(); cycle(c.org(), cycleId);
        Map<String, Integer> byStatus = new TreeMap<>(); Map<Integer, Integer> dist = new TreeMap<>(); Map<String, List<Double>> dept = new TreeMap<>();
        for (Review r : mongo.find(Query.query(org(c.org()).and("cycleId").is(cycleId)).limit(10000), Review.class)) {
            byStatus.merge(r.getStatus(), 1, Integer::sum);
            if (r.getFinalRating() != null) { dist.merge((int) Math.round(r.getFinalRating()), 1, Integer::sum); HrEmployee e = emp(c.org(), r.getEmployeeId()); if (e != null && e.getDepartmentId() != null) dept.computeIfAbsent(e.getDepartmentId(), k -> new ArrayList<>()).add(r.getFinalRating()); }
        }
        List<Map<String, Object>> deps = new ArrayList<>();
        dept.forEach((k, v) -> { if (v.size() >= 3) deps.add(Map.of("departmentId", k, "people", v.size(), "average", Math.round(v.stream().mapToDouble(x -> x).average().orElse(0) * 10) / 10.0)); });
        return Map.of("byStatus", byStatus, "finalRatingDistribution", dist, "departments", deps, "note", "Descriptive only. These numbers don't decide anything about anyone.");
    }

    // ── continuous feedback ──────────────────────────────────────────────────
    public Feedback give(HrContext.Ctx c, Map<String, Object> b) {
        requireSelf(c);
        String to = s(b.get("toId")), kind = s(b.get("kind")).toUpperCase(Locale.ROOT), text = s(b.get("text"));
        if (to.equals(c.employeeId())) throw HrException.invalid("INVALID_RECIPIENT", "Feedback is for someone else.");
        needEmp(c.org(), to);
        if (!Set.of("PRAISE", "CONSTRUCTIVE").contains(kind)) throw HrException.invalid("INVALID_KIND", "Feedback is PRAISE or CONSTRUCTIVE.");
        if (text.length() < 3 || text.length() > 2000) throw HrException.invalid("INVALID_TEXT", "Write 3 to 2,000 characters.");
        if (mongo.count(Query.query(org(c.org()).and("fromId").is(c.employeeId()).and("at").gte(Instant.now().minusSeconds(86400))), Feedback.class) >= 30) throw HrException.conflict("TOO_MANY", "That's a lot of feedback for one day. Try again tomorrow.");
        Feedback f = new Feedback(); f.setOrganizationId(c.org()); f.setFromId(c.employeeId()); f.setToId(to); f.setKind(kind); f.setText(text); f.setVisibleToRecipient(!Boolean.FALSE.equals(b.get("visibleToRecipient"))); f.setAt(Instant.now());
        return mongo.insert(f);
    }

    public List<Map<String, Object>> feedback(HrContext.Ctx c, String direction) {
        requireSelf(c);
        boolean given = "GIVEN".equals(direction);
        Criteria q = org(c.org()).and(given ? "fromId" : "toId").is(c.employeeId()).and("kind").in("PRAISE", "CONSTRUCTIVE");
        if (!given) q = q.and("visibleToRecipient").is(true);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Feedback f : mongo.find(Query.query(q).with(Sort.by(Sort.Direction.DESC, "at")).limit(200), Feedback.class)) out.add(Map.of("id", f.getId(), "kind", f.getKind(), "text", f.getText(), "at", f.getAt().toString(), "who", name(emp(c.org(), given ? f.getToId() : f.getFromId())), "visibleToRecipient", f.isVisibleToRecipient()));
        return out;
    }

    // ── one-on-ones ──────────────────────────────────────────────────────────
    private OneOnOne meeting(HrContext.Ctx c, String id) {
        OneOnOne m = id == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), OneOnOne.class);
        if (m == null || !(c.admin() || c.employeeId() != null && (c.employeeId().equals(m.getEmployeeId()) || c.employeeId().equals(m.getManagerId())))) throw HrException.notFound("one-on-one");
        return m;
    }

    private Map<String, Object> view(HrContext.Ctx c, OneOnOne m) {
        Map<String, Object> o = new LinkedHashMap<>(); o.put("id", m.getId()); o.put("employeeId", m.getEmployeeId()); o.put("employeeName", name(emp(c.org(), m.getEmployeeId()))); o.put("managerId", m.getManagerId()); o.put("managerName", name(emp(c.org(), m.getManagerId())));
        o.put("scheduledFor", m.getScheduledFor()); o.put("kind", m.getKind() == null ? "REGULAR" : m.getKind()); o.put("status", m.getStatus()); o.put("agenda", m.getAgenda()); o.put("actions", m.getActions()); o.put("sharedNotes", m.getSharedNotes());
        o.put("privateNotes", c.employeeId() != null && c.employeeId().equals(m.getManagerId()) ? m.getManagerPrivateNotes() : null); // only the manager who wrote them
        return o;
    }

    public Map<String, Object> scheduleMeeting(HrContext.Ctx c, Map<String, Object> b) {
        requireSelf(c);
        String empId = s(b.get("employeeId")); HrEmployee e = needEmp(c.org(), empId);
        if (!c.employeeId().equals(empId) && !isManagerOf(c, e)) throw HrException.forbidden("A one-on-one is between a person and their manager.");
        if (e.getManagerId() == null) throw HrException.conflict("NO_MANAGER", "This person has no manager recorded.");
        LocalDate d = date(b.get("scheduledFor"), "The date");
        OneOnOne m = new OneOnOne(); m.setOrganizationId(c.org()); m.setEmployeeId(empId); m.setManagerId(e.getManagerId()); m.setScheduledFor(d.toString()); m.setUpdatedAt(Instant.now());
        if ("CAREER".equalsIgnoreCase(s(b.get("kind")))) { m.setKind("CAREER"); for (String q : List.of("Where would you like to be in two to three years?", "Which of your strengths would you like to use more?", "What would you need to learn or experience to get there?", "Which roles or teams are you curious about?")) { Item i = new Item(); i.setId(id8()); i.setText(q); i.setById(c.employeeId()); m.getAgenda().add(i); } }
        mongo.insert(m); return view(c, m);
    }

    public List<Map<String, Object>> meetings(HrContext.Ctx c) {
        requireSelf(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (OneOnOne m : mongo.find(Query.query(org(c.org()).orOperator(Criteria.where("employeeId").is(c.employeeId()), Criteria.where("managerId").is(c.employeeId()))).with(Sort.by(Sort.Direction.DESC, "scheduledFor")).limit(200), OneOnOne.class)) out.add(view(c, m));
        return out;
    }

    public Map<String, Object> updateMeeting(HrContext.Ctx c, String id, Map<String, Object> b) {
        OneOnOne m = meeting(c, id); boolean mgr = c.employeeId() != null && c.employeeId().equals(m.getManagerId());
        if (m.getStatus().equals("CANCELLED")) throw HrException.conflict("CANCELLED", "This meeting was cancelled.");
        for (String key : List.of("agenda", "action")) {
            String t = s(b.get(key + "Text")); if (t.isEmpty()) continue;
            if (t.length() > 500) throw HrException.invalid("TOO_LONG", "Keep each item under 500 characters.");
            Item i = new Item(); i.setId(id8()); i.setText(t); i.setById(c.employeeId());
            if (key.equals("action")) { i.setOwnerId(s(b.get("actionOwnerId")).isEmpty() ? c.employeeId() : s(b.get("actionOwnerId"))); if (!i.getOwnerId().equals(m.getEmployeeId()) && !i.getOwnerId().equals(m.getManagerId())) throw HrException.invalid("INVALID_OWNER", "An action belongs to one of the two people."); if (!s(b.get("actionDue")).isEmpty()) i.setDue(date(b.get("actionDue"), "The due date").toString()); if (m.getActions().size() >= 50) throw HrException.invalid("TOO_MANY", "At most 50 actions."); m.getActions().add(i); }
            else { if (m.getAgenda().size() >= 50) throw HrException.invalid("TOO_MANY", "At most 50 agenda items."); m.getAgenda().add(i); }
        }
        if (b.get("toggleItemId") != null) { String tid = s(b.get("toggleItemId")); for (Item i : m.getAgenda()) if (i.getId().equals(tid)) i.setDone(!i.isDone()); for (Item i : m.getActions()) if (i.getId().equals(tid)) i.setDone(!i.isDone()); }
        if (b.containsKey("sharedNotes")) { String n = s(b.get("sharedNotes")); if (n.length() > 10000) throw HrException.invalid("TOO_LONG", "Notes can be up to 10,000 characters."); m.setSharedNotes(n.isEmpty() ? null : n); }
        if (b.containsKey("privateNotes")) { if (!mgr) throw HrException.forbidden("Only the manager keeps private notes."); String n = s(b.get("privateNotes")); if (n.length() > 10000) throw HrException.invalid("TOO_LONG", "Notes can be up to 10,000 characters."); m.setManagerPrivateNotes(n.isEmpty() ? null : n); }
        if (b.get("status") != null) { String st = s(b.get("status")).toUpperCase(Locale.ROOT); if (!Set.of("SCHEDULED", "DONE", "CANCELLED").contains(st)) throw HrException.invalid("INVALID_STATUS", "Status is SCHEDULED, DONE or CANCELLED."); m.setStatus(st); }
        m.setUpdatedAt(Instant.now()); mongo.save(m); return view(c, m);
    }

    // ── development and improvement plans ────────────────────────────────────
    private Plan plan(HrContext.Ctx c, String id) {
        Plan p = id == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), Plan.class);
        if (p == null) throw HrException.notFound("plan");
        HrEmployee e = needEmp(c.org(), p.getEmployeeId());
        if (!(c.admin() || c.employeeId() != null && (c.employeeId().equals(p.getEmployeeId()) || isManagerOf(c, e)))) throw HrException.notFound("plan");
        return p;
    }

    public Plan createPlan(HrContext.Ctx c, Map<String, Object> b) {
        String empId = s(b.get("employeeId")), kind = s(b.get("kind")).toUpperCase(Locale.ROOT); HrEmployee e = needEmp(c.org(), empId);
        if (!Set.of("DEVELOPMENT", "IMPROVEMENT").contains(kind)) throw HrException.invalid("INVALID_KIND", "A plan is DEVELOPMENT or IMPROVEMENT.");
        boolean mgr = isManagerOf(c, e) || c.admin();
        if ("IMPROVEMENT".equals(kind) && !mgr) throw HrException.forbidden("Only a manager or HR can start an improvement plan.");
        if ("DEVELOPMENT".equals(kind) && !mgr && !empId.equals(c.employeeId())) throw HrException.forbidden("You can start a development plan for yourself or your reports.");
        if (empId.equals(c.employeeId()) && "IMPROVEMENT".equals(kind)) throw HrException.forbidden("You can't set an improvement plan for yourself.");
        String title = s(b.get("title")), reason = s(b.get("reason"));
        if (title.isEmpty() || title.length() > 150) throw HrException.invalid("INVALID_TITLE", "Give the plan a title of up to 150 characters.");
        if ("IMPROVEMENT".equals(kind) && reason.length() < 20) throw HrException.invalid("REASON_REQUIRED", "An improvement plan needs a clear written reason (at least 20 characters), so the person knows what is expected.");
        if (reason.length() > 3000) throw HrException.invalid("TOO_LONG", "Keep the reason under 3,000 characters.");
        Plan p = new Plan(); p.setOrganizationId(c.org()); p.setEmployeeId(empId); p.setKind(kind); p.setTitle(title); p.setReason(reason.isEmpty() ? null : reason); p.setCreatedBy(c.email()); p.setCreatedAt(Instant.now());
        if (!s(b.get("reviewOn")).isEmpty()) p.setReviewOn(date(b.get("reviewOn"), "The review date").toString());
        return mongo.insert(p);
    }

    public List<Plan> plans(HrContext.Ctx c, String employeeId) {
        HrEmployee e = needEmp(c.org(), employeeId);
        if (!(c.admin() || c.employeeId() != null && (c.employeeId().equals(employeeId) || isManagerOf(c, e)))) throw HrException.notFound("employee");
        return mongo.find(Query.query(org(c.org()).and("employeeId").is(employeeId)).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(100), Plan.class);
    }

    public Plan updatePlan(HrContext.Ctx c, String id, Map<String, Object> b) {
        Plan p = plan(c, id); boolean self = c.employeeId() != null && c.employeeId().equals(p.getEmployeeId()); boolean mgr = !self && (c.admin() || isManagerOf(c, needEmp(c.org(), p.getEmployeeId())));
        if (!"ACTIVE".equals(p.getStatus())) throw HrException.conflict("CLOSED", "This plan is " + p.getStatus().toLowerCase(Locale.ROOT) + ".");
        if (!s(b.get("stepText")).isEmpty()) { if (!mgr && !(self && "DEVELOPMENT".equals(p.getKind()))) throw HrException.forbidden("Only the manager adds steps to this plan."); String t = s(b.get("stepText")); if (t.length() > 500 || p.getSteps().size() >= 30) throw HrException.invalid("INVALID_STEP", "A step is up to 500 characters, and a plan has up to 30."); Step st = new Step(); st.setId(id8()); st.setText(t); if (!s(b.get("stepDue")).isEmpty()) st.setDue(date(b.get("stepDue"), "The due date").toString()); p.getSteps().add(st); }
        if (b.get("toggleStepId") != null) for (Step st : p.getSteps()) if (st.getId().equals(s(b.get("toggleStepId")))) st.setDone(!st.isDone());
        if (b.get("acknowledge") != null && self) { p.setAcknowledgedAt(Instant.now()); }
        if (b.get("status") != null) { if (!mgr && !self) throw HrException.forbidden("Not allowed."); String stt = s(b.get("status")).toUpperCase(Locale.ROOT); if (!Set.of("COMPLETED", "CANCELLED").contains(stt)) throw HrException.invalid("INVALID_STATUS", "Status is COMPLETED or CANCELLED."); if ("IMPROVEMENT".equals(p.getKind()) && !mgr) throw HrException.forbidden("Only the manager or HR closes an improvement plan."); p.setStatus(stt); p.setOutcomeNote(s(b.get("outcomeNote")).isEmpty() ? null : s(b.get("outcomeNote"))); }
        return mongo.save(p);
    }

    // ── competencies and gaps ────────────────────────────────────────────────
    public RoleCompetencies saveRole(HrContext.Ctx c, String designationId, Map<String, Object> required) {
        c.requireAdmin();
        Map<String, Integer> req = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : required.entrySet()) { int v; try { v = Integer.parseInt(s(e.getValue())); } catch (NumberFormatException x) { throw HrException.invalid("INVALID_LEVEL", "Levels are 1 to 5."); } if (v < 1 || v > 5) throw HrException.invalid("INVALID_LEVEL", "Levels are 1 to 5."); if (!mongo.exists(Query.query(org(c.org()).and("_id").is(e.getKey())), com.prowosma.backend.hr.model.HrSkill.class)) throw HrException.invalid("UNKNOWN_SKILL", "One of the skills doesn't exist."); req.put(e.getKey(), v); }
        RoleCompetencies r = new RoleCompetencies(); r.setId(designationId); r.setOrganizationId(c.org()); r.setRequired(req); r.setUpdatedBy(c.email()); r.setUpdatedAt(Instant.now());
        if (!mongo.exists(Query.query(org(c.org()).and("_id").is(designationId)), com.prowosma.backend.hr.model.HrDesignation.class)) throw HrException.notFound("designation");
        return mongo.save(r);
    }

    public RoleCompetencies role(HrContext.Ctx c, String designationId) { RoleCompetencies r = mongo.findOne(Query.query(org(c.org()).and("_id").is(designationId)), RoleCompetencies.class); if (r == null) { r = new RoleCompetencies(); r.setId(designationId); r.setOrganizationId(c.org()); } return r; }

    /** Required level for the person's designation against the level recorded for them. A gap is a pointer to a development conversation, not a verdict. */
    public Map<String, Object> gaps(HrContext.Ctx c, String employeeId) {
        HrEmployee e = needEmp(c.org(), employeeId);
        if (!(c.admin() || c.employeeId() != null && (c.employeeId().equals(employeeId) || isManagerOf(c, e)))) throw HrException.notFound("employee");
        RoleCompetencies r = e.getDesignationId() == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(e.getDesignationId())), RoleCompetencies.class);
        Map<String, Integer> have = new HashMap<>(); for (HrEmployeeSkill k : mongo.find(Query.query(org(c.org()).and("employeeId").is(employeeId)), HrEmployeeSkill.class)) have.put(k.getSkillId(), k.getLevel());
        List<Map<String, Object>> rows = new ArrayList<>();
        if (r != null) r.getRequired().forEach((sid, need) -> { com.prowosma.backend.hr.model.HrSkill sk = mongo.findOne(Query.query(org(c.org()).and("_id").is(sid)), com.prowosma.backend.hr.model.HrSkill.class); int h = have.getOrDefault(sid, 0); rows.add(Map.of("skill", sk == null ? sid : sk.getName(), "required", need, "recorded", h, "gap", Math.max(0, need - h))); });
        return Map.of("employee", name(e), "rows", rows, "hasRequirements", r != null && !r.getRequired().isEmpty(), "note", "Levels are what has been recorded for the person. A gap is a prompt for a development conversation.");
    }

    // ── succession (HR only) ─────────────────────────────────────────────────
    public List<Map<String, Object>> succession(HrContext.Ctx c) {
        c.requireAdmin();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Succession s : mongo.find(Query.query(org(c.org())).limit(500), Succession.class)) {
            Map<String, Object> m = new LinkedHashMap<>(); m.put("id", s.getId()); m.put("roleTitle", s.getRoleTitle()); m.put("incumbent", name(emp(c.org(), s.getIncumbentId()))); m.put("incumbentId", s.getIncumbentId());
            m.put("successors", s.getSuccessors().stream().map(x -> Map.of("employeeId", x.getEmployeeId(), "name", name(emp(c.org(), x.getEmployeeId())), "readiness", x.getReadiness(), "note", s(x.getNote()))).toList()); out.add(m);
        }
        return out;
    }

    public Succession saveSuccession(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        Succession s;
        if (id == null) { s = new Succession(); s.setOrganizationId(c.org()); } else { s = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), Succession.class); if (s == null) throw HrException.notFound("succession plan"); }
        String t = s(b.get("roleTitle")); if (t.isEmpty() || t.length() > 120) throw HrException.invalid("INVALID_TITLE", "Name the role (up to 120 characters).");
        s.setRoleTitle(t);
        if (!s(b.get("incumbentId")).isEmpty()) { needEmp(c.org(), s(b.get("incumbentId"))); s.setIncumbentId(s(b.get("incumbentId"))); }
        if (b.get("successors") instanceof List<?> l) { List<Successor> out = new ArrayList<>(); for (Object o : l) { if (!(o instanceof Map<?, ?> m)) continue; Successor x = new Successor(); x.setEmployeeId(s(m.get("employeeId"))); needEmp(c.org(), x.getEmployeeId()); x.setReadiness(s(m.get("readiness")).toUpperCase(Locale.ROOT)); if (!READINESS.contains(x.getReadiness())) throw HrException.invalid("INVALID_READINESS", "Readiness is READY_NOW, ONE_TO_TWO_YEARS or THREE_PLUS."); x.setNote(s(m.get("note")).length() > 500 ? s(m.get("note")).substring(0, 500) : s(m.get("note"))); out.add(x); } if (out.size() > 10) throw HrException.invalid("TOO_MANY", "At most 10 successors."); s.setSuccessors(out); }
        s.setUpdatedBy(c.email()); s.setUpdatedAt(Instant.now()); return mongo.save(s);
    }
}
