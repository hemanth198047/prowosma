package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrSurvey;
import com.prowosma.backend.hr.model.HrSurveyResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Employee surveys (HR-020). HR drafts, publishes and closes; employees answer once. In an anonymous survey the answer is stored without the person, and
 * results stay hidden until at least {@link #MIN_ANONYMOUS} people have answered, so a small group can't be picked apart. Question types: rating 1-5, eNPS 0-10, yes/no, choice, text.
 */
@Service
public class HrSurveys {
    static final int MIN_ANONYMOUS = 5, MAX_QUESTIONS = 30;
    static final Set<String> TYPES = Set.of("RATING", "NPS", "YESNO", "CHOICE", "TEXT");
    private final MongoTemplate mongo;

    public HrSurveys(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private static String text(Object o, int max, String code, String msg, boolean required) {
        String s = o == null ? "" : String.valueOf(o).trim();
        if (required && s.isEmpty() || s.length() > max) throw HrException.invalid(code, msg);
        return s.isEmpty() ? null : s;
    }
    private static String date(Object o, String f) {
        if (o == null || String.valueOf(o).isBlank()) return null;
        try { return LocalDate.parse(String.valueOf(o).trim()).toString(); } catch (RuntimeException e) { throw HrException.invalid("INVALID_" + f.toUpperCase(Locale.ROOT), f + " must be a date as YYYY-MM-DD."); }
    }

    private HrSurvey load(String org, String id) {
        HrSurvey s = id == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(id)), HrSurvey.class);
        if (s == null) throw HrException.notFound("survey");
        return s;
    }

    /** OPEN surveys whose closing date has passed read as CLOSED. */
    private static String effective(HrSurvey s) {
        if ("OPEN".equals(s.getStatus()) && s.getClosesOn() != null && s.getClosesOn().compareTo(LocalDate.now().toString()) < 0) return "CLOSED";
        return s.getStatus();
    }
    private static boolean acceptingAnswers(HrSurvey s) {
        String t = LocalDate.now().toString();
        return "OPEN".equals(effective(s)) && (s.getOpensOn() == null || s.getOpensOn().compareTo(t) <= 0);
    }

    private boolean inAudience(HrSurvey s, HrEmployee e) {
        if ("TERMINATED".equals(e.getStatus())) return false;
        return "ALL".equals(s.getAudience()) || (s.getDepartmentId() != null && s.getDepartmentId().equals(e.getDepartmentId()));
    }
    private long audienceSize(String org, HrSurvey s) {
        Criteria cr = org(org).and("status").ne("TERMINATED");
        if ("DEPARTMENT".equals(s.getAudience())) cr = cr.and("departmentId").is(s.getDepartmentId());
        return mongo.count(Query.query(cr), HrEmployee.class);
    }

    // ------------------------------------------------------------------ authoring

    private List<HrSurvey.Question> questions(Object raw) {
        if (!(raw instanceof List<?> l) || l.isEmpty()) throw HrException.invalid("NO_QUESTIONS", "Add at least one question.");
        if (l.size() > MAX_QUESTIONS) throw HrException.invalid("TOO_MANY_QUESTIONS", "A survey can have up to " + MAX_QUESTIONS + " questions.");
        List<HrSurvey.Question> out = new ArrayList<>();
        int n = 0;
        for (Object o : l) {
            if (!(o instanceof Map<?, ?> m)) throw HrException.invalid("INVALID_QUESTION", "Each question needs text and a type.");
            HrSurvey.Question q = new HrSurvey.Question();
            q.setId("q" + (++n));
            q.setText(text(m.get("text"), 300, "INVALID_QUESTION", "Each question needs text of up to 300 characters.", true));
            String t = String.valueOf(m.get("type"));
            if (!TYPES.contains(t)) throw HrException.invalid("INVALID_QUESTION_TYPE", "A question type is one of " + new TreeSet<>(TYPES) + ".");
            q.setType(t);
            q.setRequired(m.get("required") == null || Boolean.parseBoolean(String.valueOf(m.get("required"))));
            if ("CHOICE".equals(t)) {
                List<String> opts = new ArrayList<>();
                if (m.get("options") instanceof List<?> ol) for (Object x : ol) { String v = String.valueOf(x).trim(); if (!v.isEmpty()) opts.add(v); }
                if (opts.size() < 2 || opts.size() > 12 || new HashSet<>(opts).size() != opts.size() || opts.stream().anyMatch(v -> v.length() > 100))
                    throw HrException.invalid("INVALID_OPTIONS", "A choice question needs 2 to 12 different options, each up to 100 characters.");
                q.setOptions(opts);
            }
            out.add(q);
        }
        return out;
    }

    public Map<String, Object> save(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        HrSurvey s = id == null ? new HrSurvey() : load(c.org(), id);
        if (id != null && !"DRAFT".equals(s.getStatus())) throw HrException.conflict("NOT_DRAFT", "A published survey can't be edited, so everyone answers the same questions.");
        if (id == null) { s.setOrganizationId(c.org()); s.setCreatedBy(c.email()); s.setCreatedAt(Instant.now()); }
        if (b.containsKey("title") || id == null) s.setTitle(text(b.get("title"), 150, "INVALID_TITLE", "Give the survey a title (up to 150 characters).", true));
        if (b.containsKey("description")) s.setDescription(text(b.get("description"), 1000, "INVALID_DESCRIPTION", "Description is too long.", false));
        if (b.containsKey("anonymous")) s.setAnonymous(Boolean.parseBoolean(String.valueOf(b.get("anonymous"))));
        if (b.containsKey("audience")) {
            String a = String.valueOf(b.get("audience"));
            if (!"ALL".equals(a) && !"DEPARTMENT".equals(a)) throw HrException.invalid("INVALID_AUDIENCE", "The audience is everyone or one department.");
            s.setAudience(a);
        }
        if (b.containsKey("departmentId")) s.setDepartmentId(b.get("departmentId") == null || String.valueOf(b.get("departmentId")).isBlank() ? null : String.valueOf(b.get("departmentId")));
        if ("DEPARTMENT".equals(s.getAudience())) {
            if (s.getDepartmentId() == null || !mongo.exists(Query.query(org(c.org()).and("_id").is(s.getDepartmentId())), com.prowosma.backend.hr.model.HrDepartment.class))
                throw HrException.invalid("INVALID_DEPARTMENT", "Choose a department in this company.");
        } else s.setDepartmentId(null);
        if (b.containsKey("opensOn")) s.setOpensOn(date(b.get("opensOn"), "opensOn"));
        if (b.containsKey("closesOn")) s.setClosesOn(date(b.get("closesOn"), "closesOn"));
        if (s.getOpensOn() != null && s.getClosesOn() != null && s.getClosesOn().compareTo(s.getOpensOn()) < 0) throw HrException.invalid("INVALID_WINDOW", "The survey can't close before it opens.");
        if (b.containsKey("questions") || id == null) s.setQuestions(questions(b.get("questions")));
        mongo.save(s);
        return adminView(c, s);
    }

    public Map<String, Object> publish(HrContext.Ctx c, String id) {
        c.requireAdmin();
        HrSurvey s = load(c.org(), id);
        if (!"DRAFT".equals(s.getStatus())) throw HrException.conflict("NOT_DRAFT", "Only a draft can be published.");
        if (s.getQuestions().isEmpty()) throw HrException.invalid("NO_QUESTIONS", "Add at least one question.");
        if (s.getClosesOn() != null && s.getClosesOn().compareTo(LocalDate.now().toString()) < 0) throw HrException.invalid("INVALID_WINDOW", "The closing date has already passed.");
        if (mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id).and("status").is("DRAFT")), new Update().set("status", "OPEN"), HrSurvey.class).getModifiedCount() == 0)
            throw HrException.conflict("NOT_DRAFT", "Only a draft can be published.");
        return adminView(c, load(c.org(), id));
    }

    public Map<String, Object> close(HrContext.Ctx c, String id) {
        c.requireAdmin();
        HrSurvey s = load(c.org(), id);
        if (!"OPEN".equals(s.getStatus())) throw HrException.conflict("NOT_OPEN", "Only an open survey can be closed.");
        mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id).and("status").is("OPEN")), new Update().set("status", "CLOSED").set("closedAt", Instant.now()), HrSurvey.class);
        return adminView(c, load(c.org(), id));
    }

    // ------------------------------------------------------------------ views

    private List<Map<String, Object>> qView(HrSurvey s) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrSurvey.Question q : s.getQuestions()) out.add(new LinkedHashMap<>(Map.of("id", q.getId(), "text", q.getText(), "type", q.getType(), "required", q.isRequired(), "options", q.getOptions())));
        return out;
    }

    private Map<String, Object> adminView(HrContext.Ctx c, HrSurvey s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId()); m.put("title", s.getTitle()); m.put("description", s.getDescription()); m.put("anonymous", s.isAnonymous()); m.put("audience", s.getAudience()); m.put("departmentId", s.getDepartmentId());
        m.put("opensOn", s.getOpensOn()); m.put("closesOn", s.getClosesOn()); m.put("status", effective(s)); m.put("questions", qView(s));
        long responses = mongo.count(Query.query(org(c.org()).and("surveyId").is(s.getId())), HrSurveyResponse.class);
        m.put("responses", responses);
        return m;
    }

    /** HR: every survey. Employees: surveys they may answer now, and whether they already have. */
    public List<Map<String, Object>> list(HrContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (c.admin()) {
            for (HrSurvey s : mongo.find(Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), HrSurvey.class)) out.add(adminView(c, s));
            return out;
        }
        if (c.employeeId() == null) return out;
        HrEmployee me = mongo.findOne(Query.query(org(c.org()).and("_id").is(c.employeeId())), HrEmployee.class);
        if (me == null) return out;
        for (HrSurvey s : mongo.find(Query.query(org(c.org()).and("status").is("OPEN")).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), HrSurvey.class)) {
            if (!acceptingAnswers(s) || !inAudience(s, me)) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", s.getId()); m.put("title", s.getTitle()); m.put("description", s.getDescription()); m.put("anonymous", s.isAnonymous()); m.put("closesOn", s.getClosesOn());
            m.put("questions", qView(s));
            m.put("answered", mongo.exists(Query.query(Criteria.where("_id").is(s.getId() + ":" + me.getId())), "hr_survey_done"));
            out.add(m);
        }
        return out;
    }

    // ------------------------------------------------------------------ answering

    private Object check(HrSurvey.Question q, Object v) {
        boolean blank = v == null || String.valueOf(v).isBlank();
        if (blank) { if (q.isRequired()) throw HrException.invalid("ANSWER_REQUIRED", "Answer \"" + q.getText() + "\"."); return null; }
        String s = String.valueOf(v).trim();
        try {
            switch (q.getType()) {
                case "RATING": { int n = Integer.parseInt(s); if (n < 1 || n > 5) throw new NumberFormatException(); return n; }
                case "NPS": { int n = Integer.parseInt(s); if (n < 0 || n > 10) throw new NumberFormatException(); return n; }
                case "YESNO": { if (!s.equals("YES") && !s.equals("NO")) throw new NumberFormatException(); return s; }
                case "CHOICE": { if (!q.getOptions().contains(s)) throw new NumberFormatException(); return s; }
                default: { if (s.length() > 1000) throw new NumberFormatException(); return s; }
            }
        } catch (NumberFormatException e) { throw HrException.invalid("INVALID_ANSWER", "That isn't a valid answer to \"" + q.getText() + "\"."); }
    }

    public Map<String, Object> respond(HrContext.Ctx c, String id, Map<String, Object> b) {
        if (c.employeeId() == null) throw HrException.notFound("employee record");
        HrSurvey s = load(c.org(), id);
        HrEmployee me = mongo.findOne(Query.query(org(c.org()).and("_id").is(c.employeeId())), HrEmployee.class);
        if (me == null || !inAudience(s, me)) throw HrException.notFound("survey");
        if (!acceptingAnswers(s)) throw HrException.conflict("NOT_OPEN", "This survey isn't open.");
        if (!(b.get("answers") instanceof Map<?, ?> given)) throw HrException.invalid("NO_ANSWERS", "Send your answers.");
        Set<String> known = new HashSet<>(); for (HrSurvey.Question q : s.getQuestions()) known.add(q.getId());
        for (Object k : given.keySet()) if (!known.contains(String.valueOf(k))) throw HrException.invalid("UNKNOWN_QUESTION", "That survey has no question " + k + ".");
        Map<String, Object> answers = new LinkedHashMap<>();
        for (HrSurvey.Question q : s.getQuestions()) { Object v = check(q, given.get(q.getId())); if (v != null) answers.put(q.getId(), v); }
        if (answers.isEmpty()) throw HrException.invalid("NO_ANSWERS", "Answer at least one question.");
        // one answer per person, even when two requests arrive at once; the guard says who answered, the response itself carries no name when anonymous
        try { mongo.insert(new org.bson.Document("_id", id + ":" + me.getId()).append("organizationId", c.org()).append("surveyId", id), "hr_survey_done"); }
        catch (DuplicateKeyException d) { throw HrException.conflict("ALREADY_ANSWERED", "You have already answered this survey."); }
        HrSurveyResponse r = new HrSurveyResponse();
        r.setOrganizationId(c.org()); r.setSurveyId(id); r.setEmployeeId(s.isAnonymous() ? null : me.getId()); r.setSubmittedOn(LocalDate.now().toString()); r.setAnswers(answers);
        try { mongo.save(r); }
        catch (RuntimeException x) { mongo.remove(Query.query(Criteria.where("_id").is(id + ":" + me.getId())), "hr_survey_done"); throw x; }
        return Map.of("saved", true);
    }

    // ------------------------------------------------------------------ results

    public Map<String, Object> results(HrContext.Ctx c, String id) {
        c.requireAdmin();
        HrSurvey s = load(c.org(), id);
        List<HrSurveyResponse> rs = mongo.find(Query.query(org(c.org()).and("surveyId").is(id)), HrSurveyResponse.class);
        long eligible = audienceSize(c.org(), s);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", s.getId()); out.put("title", s.getTitle()); out.put("anonymous", s.isAnonymous()); out.put("status", effective(s));
        out.put("responses", rs.size()); out.put("eligible", eligible);
        out.put("responseRatePercent", eligible == 0 ? null : Math.round(rs.size() * 10000.0 / eligible) / 100.0);
        if (s.isAnonymous() && rs.size() < MIN_ANONYMOUS) {
            out.put("hidden", true);
            out.put("message", "Results are hidden until at least " + MIN_ANONYMOUS + " people have answered, so nobody can be identified.");
            return out;
        }
        out.put("hidden", false);
        List<Map<String, Object>> qs = new ArrayList<>();
        for (HrSurvey.Question q : s.getQuestions()) {
            List<Object> vals = new ArrayList<>();
            for (HrSurveyResponse r : rs) { Object v = r.getAnswers().get(q.getId()); if (v != null) vals.add(v); }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", q.getId()); m.put("text", q.getText()); m.put("type", q.getType()); m.put("answered", vals.size());
            switch (q.getType()) {
                case "RATING": {
                    Map<String, Long> dist = new LinkedHashMap<>(); for (int i = 1; i <= 5; i++) dist.put(String.valueOf(i), 0L);
                    double sum = 0; for (Object v : vals) { int n = ((Number) v).intValue(); dist.merge(String.valueOf(n), 1L, Long::sum); sum += n; }
                    m.put("distribution", dist); m.put("average", vals.isEmpty() ? null : Math.round(sum * 100.0 / vals.size()) / 100.0); break;
                }
                case "NPS": {
                    long pro = vals.stream().filter(v -> ((Number) v).intValue() >= 9).count(), det = vals.stream().filter(v -> ((Number) v).intValue() <= 6).count();
                    m.put("promoters", pro); m.put("passives", vals.size() - pro - det); m.put("detractors", det);
                    m.put("score", vals.isEmpty() ? null : Math.round((pro - det) * 10000.0 / vals.size()) / 100.0); break;
                }
                case "YESNO": case "CHOICE": {
                    Map<String, Long> counts = new LinkedHashMap<>();
                    if ("YESNO".equals(q.getType())) { counts.put("YES", 0L); counts.put("NO", 0L); } else for (String o : q.getOptions()) counts.put(o, 0L);
                    for (Object v : vals) counts.merge(String.valueOf(v), 1L, Long::sum);
                    m.put("counts", counts); break;
                }
                default: {
                    List<String> texts = new ArrayList<>(); for (Object v : vals) texts.add(String.valueOf(v));
                    Collections.sort(texts);   // alphabetical: the order of arrival would hint at who wrote what
                    m.put("comments", texts);
                }
            }
            qs.add(m);
        }
        out.put("questions", qs);
        return out;
    }
}
