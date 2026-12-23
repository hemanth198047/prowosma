package com.prowosma.backend.hr.learn;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.learn.LearnModels.*;
import com.prowosma.backend.hr.model.HrEmployee;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Courses with text and linked-video lessons, a quiz graded on the server, assignment and mandatory training, learning paths, pass certificates
 * with expiry, and learner, instructor and compliance views.
 * Not built: SCORM or xAPI packages, file uploads and assignments, question banks, instructor-led sessions. Video lessons link to an external https address.
 */
@Service
public class LearnService {
    private final MongoTemplate mongo;
    private static final SecureRandom RANDOM = new SecureRandom();
    public LearnService(MongoTemplate mongo) { this.mongo = mongo; }

    private static String s(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    private static String id8() { return UUID.randomUUID().toString().substring(0, 8); }
    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private void requireSelf(HrContext.Ctx c) { if (c.employeeId() == null) throw HrException.conflict("NO_EMPLOYEE_RECORD", "You don't have an employee record yet. Ask HR to link your work email."); }
    private static String name(HrEmployee e) { return e == null ? "" : (s(e.getFirstName()) + " " + s(e.getLastName())).trim(); }

    // ── courses ──────────────────────────────────────────────────────────────
    private Course course(HrContext.Ctx c, String id) { Course x = id == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), Course.class); if (x == null) throw HrException.notFound("course"); return x; }
    private boolean instructor(HrContext.Ctx c, Course x) { return c.admin() || c.email().equalsIgnoreCase(x.getOwnerEmail()); }

    @SuppressWarnings("unchecked")
    public Course saveCourse(HrContext.Ctx c, String id, Map<String, Object> b) {
        Course x;
        if (id == null) { x = new Course(); x.setOrganizationId(c.org()); x.setOwnerEmail(c.email()); x.setCreatedAt(Instant.now()); }
        else { x = course(c, id); if (!instructor(c, x)) throw HrException.forbidden("Only the course owner or HR can change this course."); }
        if (id == null && !c.admin()) { /* anyone with an employee record may author a course; only HR can assign it */ requireSelf(c); }
        String title = s(b.get("title")); if (title.isEmpty() || title.length() > 150) throw HrException.invalid("INVALID_TITLE", "Give the course a title of up to 150 characters.");
        x.setTitle(title); x.setCategory(s(b.get("category")).isEmpty() ? null : s(b.get("category"))); x.setDescription(s(b.get("description")).length() > 3000 ? s(b.get("description")).substring(0, 3000) : s(b.get("description")));
        boolean content = false;
        if (b.get("lessons") instanceof List<?> l) {
            List<Lesson> out = new ArrayList<>(); if (l.size() > 100) throw HrException.invalid("TOO_MANY", "At most 100 lessons.");
            for (Object o : l) { if (!(o instanceof Map<?, ?> m)) continue; Lesson le = new Lesson(); le.setId(s(m.get("id")).isEmpty() ? id8() : s(m.get("id"))); le.setTitle(s(m.get("title"))); le.setKind(s(m.get("kind")).isEmpty() ? "TEXT" : s(m.get("kind")).toUpperCase(Locale.ROOT));
                if (le.getTitle().isEmpty() || le.getTitle().length() > 150) throw HrException.invalid("INVALID_LESSON", "Each lesson needs a title of up to 150 characters.");
                if ("VIDEO_LINK".equals(le.getKind())) { String u = s(m.get("url")); if (!u.startsWith("https://") || u.length() > 500 || u.contains(" ")) throw HrException.invalid("INVALID_URL", "A video lesson needs a link starting with https://."); le.setUrl(u); }
                else if ("TEXT".equals(le.getKind())) { String t = s(m.get("content")); if (t.isEmpty() || t.length() > 50_000) throw HrException.invalid("INVALID_LESSON", "A text lesson needs 1 to 50,000 characters."); le.setContent(t); }
                else throw HrException.invalid("INVALID_LESSON", "A lesson is TEXT or VIDEO_LINK.");
                out.add(le); }
            x.setLessons(out); content = true;
        }
        if (b.get("questions") instanceof List<?> l) {
            List<Question> out = new ArrayList<>(); if (l.size() > 100) throw HrException.invalid("TOO_MANY", "At most 100 questions.");
            for (Object o : l) { if (!(o instanceof Map<?, ?> m)) continue; Question q = new Question(); q.setId(s(m.get("id")).isEmpty() ? id8() : s(m.get("id"))); q.setPrompt(s(m.get("prompt"))); q.setExplanation(s(m.get("explanation")).isEmpty() ? null : s(m.get("explanation")));
                if (m.get("options") instanceof List<?> ol) for (Object op : ol) { String t = s(op); if (!t.isEmpty()) q.getOptions().add(t); }
                if (q.getPrompt().isEmpty() || q.getPrompt().length() > 1000 || q.getOptions().size() < 2 || q.getOptions().size() > 8) throw HrException.invalid("INVALID_QUESTION", "Each question needs a prompt and 2 to 8 options.");
                try { q.setCorrectIndex(Integer.parseInt(s(m.get("correctIndex")))); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_QUESTION", "Mark which option is correct."); }
                if (q.getCorrectIndex() < 0 || q.getCorrectIndex() >= q.getOptions().size()) throw HrException.invalid("INVALID_QUESTION", "The correct answer must be one of the options."); out.add(q); }
            x.setQuestions(out); content = true;
        }
        if (b.containsKey("passMark")) { int v; try { v = Integer.parseInt(s(b.get("passMark"))); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_PASS_MARK", "The pass mark is a whole percentage."); } if (v < 1 || v > 100) throw HrException.invalid("INVALID_PASS_MARK", "The pass mark is 1 to 100."); x.setPassMark(v); }
        if (b.containsKey("validityMonths")) { int v; try { v = Integer.parseInt(s(b.get("validityMonths"))); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_VALIDITY", "Validity is a whole number of months."); } if (v < 0 || v > 120) throw HrException.invalid("INVALID_VALIDITY", "Validity is 0 to 120 months."); x.setValidityMonths(v); }
        if (b.containsKey("estimatedMinutes")) { try { x.setEstimatedMinutes(Math.max(0, Math.min(10000, Integer.parseInt(s(b.get("estimatedMinutes")))))); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_MINUTES", "Minutes is a whole number."); } }
        if (c.admin()) { if (b.get("mandatory") instanceof Boolean m) x.setMandatory(m); if (b.get("compliance") instanceof Boolean m) x.setCompliance(m); }
        if (content && id != null && "PUBLISHED".equals(x.getStatus())) x.setVersion(x.getVersion() + 1); // learners who passed an earlier version keep their pass; new enrolments get this one
        x.setUpdatedAt(Instant.now()); return mongo.save(x);
    }

    public Course setStatus(HrContext.Ctx c, String id, String status) {
        Course x = course(c, id); if (!instructor(c, x)) throw HrException.forbidden("Only the course owner or HR can do that.");
        if (!Set.of("PUBLISHED", "ARCHIVED", "DRAFT").contains(status)) throw HrException.invalid("INVALID_STATUS", "Status is DRAFT, PUBLISHED or ARCHIVED.");
        if ("PUBLISHED".equals(status) && x.getLessons().isEmpty() && x.getQuestions().isEmpty()) throw HrException.conflict("EMPTY", "Add at least one lesson or quiz question before publishing.");
        x.setStatus(status); x.setUpdatedAt(Instant.now()); return mongo.save(x);
    }

    /** Learners never receive the answer key. */
    private Map<String, Object> learnerView(Course x, boolean withKey) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("id", x.getId()); m.put("title", x.getTitle()); m.put("category", x.getCategory()); m.put("description", x.getDescription()); m.put("status", x.getStatus()); m.put("mandatory", x.isMandatory()); m.put("compliance", x.isCompliance()); m.put("passMark", x.getPassMark()); m.put("validityMonths", x.getValidityMonths()); m.put("estimatedMinutes", x.getEstimatedMinutes()); m.put("version", x.getVersion()); m.put("maxAttempts", x.getMaxAttempts());
        m.put("lessons", x.getLessons());
        m.put("questions", x.getQuestions().stream().map(q -> { Map<String, Object> o = new LinkedHashMap<>(); o.put("id", q.getId()); o.put("prompt", q.getPrompt()); o.put("options", q.getOptions()); if (withKey) { o.put("correctIndex", q.getCorrectIndex()); o.put("explanation", q.getExplanation()); } return o; }).toList());
        return m;
    }

    public List<Map<String, Object>> catalog(HrContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        Criteria q = org(c.org()); if (!c.admin()) q = q.orOperator(Criteria.where("status").is("PUBLISHED"), Criteria.where("ownerEmail").is(c.email()));
        for (Course x : mongo.find(Query.query(q).with(Sort.by("title")).limit(500), Course.class)) { Map<String, Object> m = learnerView(x, false); m.remove("lessons"); m.remove("questions"); m.put("lessonCount", x.getLessons().size()); m.put("questionCount", x.getQuestions().size()); m.put("canManage", instructor(c, x)); out.add(m); }
        return out;
    }

    public Map<String, Object> courseDetail(HrContext.Ctx c, String id) {
        Course x = course(c, id); boolean ins = instructor(c, x);
        if (!ins && !"PUBLISHED".equals(x.getStatus())) throw HrException.notFound("course");
        Map<String, Object> m = learnerView(x, ins); m.put("canManage", ins);
        if (c.employeeId() != null) { Enrollment e = mongo.findOne(Query.query(Criteria.where("_id").is(id + ":" + c.employeeId())), Enrollment.class); m.put("enrollment", e == null ? null : enrollmentView(e)); }
        return m;
    }

    // ── enrolment and progress ───────────────────────────────────────────────
    private Map<String, Object> enrollmentView(Enrollment e) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("courseId", e.getCourseId()); m.put("courseTitle", e.getCourseTitle()); m.put("status", e.getStatus()); m.put("dueDate", e.getDueDate()); m.put("doneLessons", e.getDoneLessons()); m.put("attempts", e.getAttempts().size()); m.put("bestScore", e.getBestScore()); m.put("passedAt", e.getPassedAt()); m.put("certificateNo", e.getCertificateNo()); m.put("expiresOn", e.getExpiresOn());
        return m;
    }

    private Enrollment ensure(String org, Course x, String employeeId, String by, String due) {
        String id = x.getId() + ":" + employeeId; Enrollment e = mongo.findOne(Query.query(Criteria.where("_id").is(id)), Enrollment.class);
        if (e != null) return e;
        e = new Enrollment(); e.setId(id); e.setOrganizationId(org); e.setCourseId(x.getId()); e.setEmployeeId(employeeId); e.setCourseTitle(x.getTitle()); e.setCourseVersion(x.getVersion()); e.setAssignedBy(by); e.setDueDate(due); e.setEnrolledAt(Instant.now());
        try { return mongo.insert(e); } catch (org.springframework.dao.DuplicateKeyException d) { return mongo.findOne(Query.query(Criteria.where("_id").is(id)), Enrollment.class); }
    }

    public Map<String, Object> enrollSelf(HrContext.Ctx c, String courseId) {
        requireSelf(c); Course x = course(c, courseId); if (!"PUBLISHED".equals(x.getStatus())) throw HrException.conflict("NOT_PUBLISHED", "This course isn't open for enrolment.");
        return enrollmentView(ensure(c.org(), x, c.employeeId(), c.email(), null));
    }

    /** HR assigns a published course to named people, a department, or everyone active, optionally with a due date. Already-assigned people are left as they are. */
    public Map<String, Object> assign(HrContext.Ctx c, String courseId, Map<String, Object> b) {
        c.requireAdmin(); Course x = course(c, courseId); if (!"PUBLISHED".equals(x.getStatus())) throw HrException.conflict("NOT_PUBLISHED", "Publish the course before assigning it.");
        String due = null; if (!s(b.get("dueDate")).isEmpty()) { try { due = LocalDate.parse(s(b.get("dueDate"))).toString(); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", "The due date must be year-month-day."); } }
        Criteria q = org(c.org()).and("status").is("ACTIVE");
        if (b.get("employeeIds") instanceof List<?> l && !l.isEmpty()) q = q.and("_id").in(l.stream().map(String::valueOf).toList());
        else if (!s(b.get("departmentId")).isEmpty()) q = q.and("departmentId").is(s(b.get("departmentId")));
        else if (!Boolean.TRUE.equals(b.get("everyone"))) throw HrException.invalid("NO_TARGET", "Choose people, a department, or everyone.");
        int added = 0, kept = 0;
        for (HrEmployee e : mongo.find(Query.query(q).limit(10000), HrEmployee.class)) { boolean existed = mongo.exists(Query.query(Criteria.where("_id").is(x.getId() + ":" + e.getId())), Enrollment.class); ensure(c.org(), x, e.getId(), c.email(), due); if (existed) kept++; else added++; }
        return Map.of("assigned", added, "alreadyAssigned", kept);
    }

    private Enrollment mine(HrContext.Ctx c, String courseId) { requireSelf(c); Enrollment e = mongo.findOne(Query.query(Criteria.where("_id").is(courseId + ":" + c.employeeId()).and("organizationId").is(c.org())), Enrollment.class); if (e == null) throw HrException.notFound("enrolment"); return e; }

    public Map<String, Object> completeLesson(HrContext.Ctx c, String courseId, String lessonId) {
        Enrollment e = mine(c, courseId); Course x = course(c, courseId);
        if (x.getLessons().stream().noneMatch(l -> l.getId().equals(lessonId))) throw HrException.notFound("lesson");
        if ("EXPIRED".equals(e.getStatus())) throw HrException.conflict("EXPIRED", "Your pass expired. Start the course again first.");
        if (!e.getDoneLessons().contains(lessonId)) e.getDoneLessons().add(lessonId);
        if ("ENROLLED".equals(e.getStatus())) e.setStatus("IN_PROGRESS");
        mongo.save(e); return enrollmentView(e);
    }

    /** Grades on the server. Needs every lesson done first. Returns the per-question result with explanations, not before the attempt. */
    public Map<String, Object> submitQuiz(HrContext.Ctx c, String courseId, Map<String, Object> answers) {
        Enrollment e = mine(c, courseId); Course x = course(c, courseId);
        if (x.getQuestions().isEmpty()) throw HrException.conflict("NO_QUIZ", "This course has no quiz. Finish the lessons to complete it.");
        if ("PASSED".equals(e.getStatus())) throw HrException.conflict("ALREADY_PASSED", "You have already passed this course.");
        if ("EXPIRED".equals(e.getStatus())) throw HrException.conflict("EXPIRED", "Your pass expired. Start the course again first.");
        if (!e.getDoneLessons().containsAll(x.getLessons().stream().map(Lesson::getId).toList())) throw HrException.conflict("LESSONS_FIRST", "Finish all the lessons before the quiz.");
        if (e.getAttempts().size() >= x.getMaxAttempts()) throw HrException.conflict("NO_ATTEMPTS", "You've used all " + x.getMaxAttempts() + " attempts. Ask HR to reset it.");
        Map<?, ?> given = answers.get("answers") instanceof Map<?, ?> m ? m : Map.of();
        int right = 0; List<Map<String, Object>> review = new ArrayList<>();
        for (Question q : x.getQuestions()) {
            int pick = -1; try { pick = Integer.parseInt(s(given.get(q.getId()))); } catch (NumberFormatException ignored) { }
            boolean ok = pick == q.getCorrectIndex(); if (ok) right++;
            review.add(Map.of("questionId", q.getId(), "correct", ok, "correctIndex", q.getCorrectIndex(), "explanation", s(q.getExplanation())));
        }
        int score = (int) Math.round(right * 100.0 / x.getQuestions().size()); boolean passed = score >= x.getPassMark();
        Attempt a = new Attempt(); a.setAt(Instant.now()); a.setScore(score); a.setPassed(passed); e.getAttempts().add(a);
        if (e.getBestScore() == null || score > e.getBestScore()) e.setBestScore(score);
        if (passed) pass(e, x); else e.setStatus("IN_PROGRESS");
        mongo.save(e);
        Map<String, Object> out = new LinkedHashMap<>(); out.put("score", score); out.put("passed", passed); out.put("passMark", x.getPassMark()); out.put("attemptsLeft", Math.max(0, x.getMaxAttempts() - e.getAttempts().size())); out.put("review", review); out.put("enrollment", enrollmentView(e));
        return out;
    }

    /** A course with no quiz is complete when every lesson is done. */
    public Map<String, Object> finish(HrContext.Ctx c, String courseId) {
        Enrollment e = mine(c, courseId); Course x = course(c, courseId);
        if (!x.getQuestions().isEmpty()) throw HrException.conflict("HAS_QUIZ", "This course ends with a quiz.");
        if (x.getLessons().isEmpty() || !e.getDoneLessons().containsAll(x.getLessons().stream().map(Lesson::getId).toList())) throw HrException.conflict("LESSONS_FIRST", "Finish all the lessons first.");
        if ("PASSED".equals(e.getStatus())) return enrollmentView(e);
        pass(e, x); mongo.save(e); return enrollmentView(e);
    }

    private void pass(Enrollment e, Course x) {
        e.setStatus("PASSED"); e.setPassedAt(Instant.now()); e.setCourseVersion(x.getVersion());
        byte[] r = new byte[5]; RANDOM.nextBytes(r); StringBuilder sb = new StringBuilder("CERT-"); for (byte v : r) sb.append(String.format("%02X", v));
        e.setCertificateNo(sb.toString());
        e.setExpiresOn(x.getValidityMonths() > 0 ? LocalDate.now(ZoneOffset.UTC).plusMonths(x.getValidityMonths()).toString() : null);
    }

    /** After a pass has expired, the learner starts again: lessons and quiz reset, the old certificate number stays valid only as history. */
    public Map<String, Object> restart(HrContext.Ctx c, String courseId) {
        Enrollment e = mine(c, courseId);
        if (!"EXPIRED".equals(e.getStatus())) throw HrException.conflict("NOT_EXPIRED", "Only an expired pass can be restarted.");
        e.setStatus("ENROLLED"); e.setDoneLessons(new ArrayList<>()); e.setAttempts(new ArrayList<>()); e.setBestScore(null); e.setPassedAt(null); e.setCertificateNo(null); e.setExpiresOn(null);
        Course x = course(c, courseId); e.setCourseVersion(x.getVersion()); e.setDueDate(null);
        mongo.save(e); return enrollmentView(e);
    }

    /** HR can give a learner a fresh set of attempts after a failed run. */
    public Map<String, Object> resetAttempts(HrContext.Ctx c, String courseId, String employeeId) {
        c.requireAdmin(); Enrollment e = mongo.findOne(Query.query(org(c.org()).and("_id").is(courseId + ":" + employeeId)), Enrollment.class); if (e == null) throw HrException.notFound("enrolment");
        if ("PASSED".equals(e.getStatus())) throw HrException.conflict("ALREADY_PASSED", "That person has passed.");
        e.setAttempts(new ArrayList<>()); mongo.save(e); return enrollmentView(e);
    }

    @Scheduled(cron = "0 40 2 * * *")
    public void expirePasses() {
        try { for (Enrollment e : mongo.find(Query.query(Criteria.where("status").is("PASSED").and("expiresOn").lt(LocalDate.now(ZoneOffset.UTC).toString())).limit(5000), Enrollment.class)) { e.setStatus("EXPIRED"); try { mongo.save(e); } catch (RuntimeException ignored) { } } } catch (RuntimeException ignored) { }
    }

    // ── learner, instructor and compliance views ─────────────────────────────
    public List<Map<String, Object>> myLearning(HrContext.Ctx c) {
        requireSelf(c); List<Map<String, Object>> out = new ArrayList<>(); String today = LocalDate.now(ZoneOffset.UTC).toString(), soon = LocalDate.now(ZoneOffset.UTC).plusDays(30).toString();
        for (Enrollment e : mongo.find(Query.query(org(c.org()).and("employeeId").is(c.employeeId())).limit(500), Enrollment.class)) {
            Map<String, Object> m = enrollmentView(e); Course x = mongo.findById(e.getCourseId(), Course.class); m.put("mandatory", x != null && x.isMandatory()); m.put("overdue", e.getDueDate() != null && e.getDueDate().compareTo(today) < 0 && !"PASSED".equals(e.getStatus())); m.put("expiringSoon", "PASSED".equals(e.getStatus()) && e.getExpiresOn() != null && e.getExpiresOn().compareTo(soon) <= 0); out.add(m);
        }
        return out;
    }

    public Map<String, Object> certificate(HrContext.Ctx c, String courseId, String employeeId) {
        Enrollment e = mongo.findOne(Query.query(org(c.org()).and("_id").is(courseId + ":" + employeeId)), Enrollment.class);
        if (e == null || e.getCertificateNo() == null || !(c.admin() || employeeId.equals(c.employeeId()))) throw HrException.notFound("certificate");
        HrEmployee emp = mongo.findOne(Query.query(org(c.org()).and("_id").is(employeeId)), HrEmployee.class);
        return Map.of("certificateNo", e.getCertificateNo(), "employee", name(emp), "course", e.getCourseTitle(), "courseVersion", e.getCourseVersion(), "passedOn", e.getPassedAt().toString().substring(0, 10), "score", e.getBestScore() == null ? "" : e.getBestScore(), "validUntil", e.getExpiresOn() == null ? "" : e.getExpiresOn(), "valid", "PASSED".equals(e.getStatus()), "note", "Issued by this workspace to record completion. It is not an accredited qualification.");
    }

    /** Course owner or HR: who is enrolled, who passed, scores, and which questions people get wrong. */
    public Map<String, Object> instructorDashboard(HrContext.Ctx c, String courseId) {
        Course x = course(c, courseId); if (!instructor(c, x)) throw HrException.forbidden("Only the course owner or HR can see this.");
        Map<String, Integer> by = new TreeMap<>(); long attempts = 0, scoreSum = 0, scored = 0; List<Enrollment> es = mongo.find(Query.query(org(c.org()).and("courseId").is(courseId)).limit(10000), Enrollment.class);
        for (Enrollment e : es) { by.merge(e.getStatus(), 1, Integer::sum); attempts += e.getAttempts().size(); if (e.getBestScore() != null) { scoreSum += e.getBestScore(); scored++; } }
        return Map.of("enrolled", es.size(), "byStatus", by, "attempts", attempts, "avgBestScore", scored == 0 ? "" : Math.round(scoreSum * 10.0 / scored) / 10.0, "learners", es.stream().map(e -> Map.of("employee", name(mongo.findOne(Query.query(org(c.org()).and("_id").is(e.getEmployeeId())), HrEmployee.class)), "status", e.getStatus(), "bestScore", e.getBestScore() == null ? "" : e.getBestScore(), "attempts", e.getAttempts().size(), "dueDate", s(e.getDueDate()))).toList());
    }

    /** HR: for each mandatory course, how many assigned people have a valid pass, who is overdue and whose pass has lapsed. */
    public List<Map<String, Object>> compliance(HrContext.Ctx c) {
        c.requireAdmin(); List<Map<String, Object>> out = new ArrayList<>(); String today = LocalDate.now(ZoneOffset.UTC).toString();
        for (Course x : mongo.find(Query.query(org(c.org()).and("mandatory").is(true).and("status").is("PUBLISHED")).limit(200), Course.class)) {
            List<Enrollment> es = mongo.find(Query.query(org(c.org()).and("courseId").is(x.getId())).limit(10000), Enrollment.class);
            long passed = es.stream().filter(e -> "PASSED".equals(e.getStatus())).count(), expired = es.stream().filter(e -> "EXPIRED".equals(e.getStatus())).count();
            List<String> overdue = es.stream().filter(e -> !"PASSED".equals(e.getStatus()) && e.getDueDate() != null && e.getDueDate().compareTo(today) < 0).map(e -> name(mongo.findOne(Query.query(org(c.org()).and("_id").is(e.getEmployeeId())), HrEmployee.class))).toList();
            out.add(Map.of("courseId", x.getId(), "title", x.getTitle(), "compliance", x.isCompliance(), "assigned", es.size(), "passed", passed, "expired", expired, "overdue", overdue));
        }
        return out;
    }

    /** A calendar of due dates and pass expiries for the signed-in person, or everyone for HR. */
    public List<Map<String, Object>> calendar(HrContext.Ctx c, boolean all) {
        Criteria q = org(c.org()); if (all) c.requireAdmin(); else { requireSelf(c); q = q.and("employeeId").is(c.employeeId()); }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Enrollment e : mongo.find(Query.query(q).limit(5000), Enrollment.class)) {
            String who = all ? name(mongo.findOne(Query.query(org(c.org()).and("_id").is(e.getEmployeeId())), HrEmployee.class)) : "";
            if (!"PASSED".equals(e.getStatus()) && e.getDueDate() != null) out.add(Map.of("date", e.getDueDate(), "kind", "DUE", "course", e.getCourseTitle(), "who", who));
            if ("PASSED".equals(e.getStatus()) && e.getExpiresOn() != null) out.add(Map.of("date", e.getExpiresOn(), "kind", "EXPIRES", "course", e.getCourseTitle(), "who", who));
        }
        out.sort(Comparator.comparing(m -> String.valueOf(m.get("date")))); return out;
    }

    // ── paths ────────────────────────────────────────────────────────────────
    public List<Path> paths(HrContext.Ctx c) { return mongo.find(Query.query(org(c.org())).with(Sort.by("title")).limit(200), Path.class); }

    public Path savePath(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin(); String t = s(b.get("title")); if (t.isEmpty() || t.length() > 120) throw HrException.invalid("INVALID_TITLE", "Give the path a title of up to 120 characters.");
        List<String> ids = new ArrayList<>(); if (b.get("courseIds") instanceof List<?> l) for (Object o : l) { String id = s(o); course(c, id); if (!ids.contains(id)) ids.add(id); }
        if (ids.isEmpty() || ids.size() > 30) throw HrException.invalid("INVALID_COURSES", "A path has 1 to 30 courses.");
        Path p = new Path(); p.setOrganizationId(c.org()); p.setTitle(t); p.setDescription(s(b.get("description"))); p.setCourseIds(ids); p.setCreatedBy(c.email()); p.setCreatedAt(Instant.now()); return mongo.insert(p);
    }

    public Map<String, Object> enrollPath(HrContext.Ctx c, String pathId) {
        requireSelf(c); Path p = mongo.findOne(Query.query(org(c.org()).and("_id").is(pathId)), Path.class); if (p == null) throw HrException.notFound("learning path");
        int n = 0; for (String id : p.getCourseIds()) { Course x = course(c, id); if ("PUBLISHED".equals(x.getStatus())) { ensure(c.org(), x, c.employeeId(), c.email(), null); n++; } }
        return Map.of("enrolledIn", n, "skipped", p.getCourseIds().size() - n);
    }
}
