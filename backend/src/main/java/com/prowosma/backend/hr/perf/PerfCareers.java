package com.prowosma.backend.hr.perf;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.*;
import com.prowosma.backend.hr.perf.PerfModels.*;
import com.prowosma.backend.hr.recruit.*;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Career paths: job families, role levels with the competencies each level expects, a person's own view of where they could go and what they would need to build,
 * growth plans made from the gaps, internal openings, and career conversations (a kind of one-on-one).
 *
 * Everything here is guidance. Nothing recommends or decides a promotion, pay or a move, nothing ranks or scores people, and nothing here changes a designation or a salary.
 * HR administrators own the families, levels and competency matrix. A person's aspirations are theirs: visible to them, and to their manager or to HR only if they choose to share.
 * A manager sees a report's current level, the paths from it and the gaps (the same skills the manager can already see), but not their stated aspirations or internal applications.
 */
@Service
public class PerfCareers {
    static final String FAM = "hr_job_families", LVL = "hr_role_levels", PRO = "hr_career_profiles";
    private final MongoTemplate mongo;
    public PerfCareers(MongoTemplate mongo) { this.mongo = mongo; }

    private static String s(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private HrEmployee emp(String org, String id) { return id == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(id)), HrEmployee.class); }
    private static String name(HrEmployee e) { return e == null ? "" : (s(e.getFirstName()) + " " + s(e.getLastName())).trim(); }
    private void requireSelf(HrContext.Ctx c) { if (c.employeeId() == null) throw HrException.conflict("NO_EMPLOYEE_RECORD", "You don't have an employee record yet. Ask HR to link your work email."); }
    private boolean isManagerOf(HrContext.Ctx c, HrEmployee e) { return c.employeeId() != null && c.employeeId().equals(e.getManagerId()); }
    private static Map<String, Object> view(Document d) { Map<String, Object> m = new LinkedHashMap<>(); for (var e : d.entrySet()) if (!e.getKey().equals("organizationId")) m.put(e.getKey().equals("_id") ? "id" : e.getKey(), e.getValue() instanceof Date dt ? dt.toInstant().toString() : e.getValue()); return m; }

    // ── families and levels (HR owns them; everyone in HR can read them) ───────
    public List<Map<String, Object>> families(HrContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : mongo.find(Query.query(org(c.org())).with(Sort.by("name")).limit(200), Document.class, FAM)) out.add(view(d)); return out;
    }

    public Map<String, Object> saveFamily(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        String n = s(b.get("name")), desc = s(b.get("description"));
        if (n.length() < 2 || n.length() > 80) throw HrException.invalid("INVALID_NAME", "Name the family (2 to 80 characters).");
        if (desc.length() > 500) throw HrException.invalid("INVALID_DESCRIPTION", "Use at most 500 characters.");
        if (mongo.exists(Query.query(org(c.org()).and("name").regex("^" + java.util.regex.Pattern.quote(n) + "$", "i").and("_id").ne(id)), FAM)) throw HrException.conflict("FAMILY_EXISTS", "A family with that name already exists.");
        Document d = id == null ? new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("createdAt", new Date()) : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), Document.class, FAM);
        if (d == null) throw HrException.notFound("job family");
        d.append("name", n).append("description", desc.isEmpty() ? null : desc).append("updatedBy", c.email()).append("updatedAt", new Date());
        mongo.save(d, FAM); return view(d);
    }

    public List<Map<String, Object>> levels(HrContext.Ctx c, String familyId) {
        Criteria q = org(c.org()); if (familyId != null && !familyId.isBlank()) q = q.and("familyId").is(familyId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : mongo.find(Query.query(q).with(Sort.by("familyId", "track", "level")).limit(500), Document.class, LVL)) out.add(levelView(c.org(), d)); return out;
    }

    private Map<String, Object> levelView(String org, Document d) {
        Map<String, Object> m = view(d); List<Map<String, Object>> rows = new ArrayList<>();
        Document req = d.get("competencies", Document.class);
        if (req != null) for (var e : req.entrySet()) { HrSkill sk = mongo.findOne(Query.query(org(org).and("_id").is(e.getKey())), HrSkill.class); rows.add(Map.of("skillId", e.getKey(), "skill", sk == null ? "(removed)" : sk.getName(), "level", e.getValue())); }
        m.put("competencies", rows); return m;
    }

    public Map<String, Object> saveLevel(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        Document d = id == null ? new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("createdAt", new Date()) : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), Document.class, LVL);
        if (d == null) throw HrException.notFound("role level");
        String familyId = id == null ? s(b.get("familyId")) : d.getString("familyId");
        if (!mongo.exists(Query.query(org(c.org()).and("_id").is(familyId)), FAM)) throw HrException.invalid("INVALID_FAMILY", "Choose a job family.");
        String track = s(b.get("track")).isEmpty() ? "IC" : s(b.get("track")).toUpperCase(Locale.ROOT); if (!Set.of("IC", "MANAGER").contains(track)) throw HrException.invalid("INVALID_TRACK", "A track is IC (individual contributor) or MANAGER.");
        int lv; try { lv = Integer.parseInt(s(b.get("level"))); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_LEVEL", "The level is a number from 1 to 10."); }
        if (lv < 1 || lv > 10) throw HrException.invalid("INVALID_LEVEL", "The level is a number from 1 to 10.");
        String title = s(b.get("title")), summary = s(b.get("summary"));
        if (title.length() < 2 || title.length() > 100) throw HrException.invalid("INVALID_TITLE", "Give the level a title (2 to 100 characters).");
        if (summary.length() > 1000) throw HrException.invalid("INVALID_SUMMARY", "Use at most 1,000 characters.");
        if (mongo.exists(Query.query(org(c.org()).and("familyId").is(familyId).and("track").is(track).and("level").is(lv).and("_id").ne(d.getString("_id"))), LVL)) throw HrException.conflict("LEVEL_EXISTS", "That family and track already has a level " + lv + ".");
        String des = s(b.get("designationId"));
        if (!des.isEmpty()) {
            if (!mongo.exists(Query.query(org(c.org()).and("_id").is(des)), HrDesignation.class)) throw HrException.invalid("INVALID_DESIGNATION", "That designation doesn't exist.");
            if (mongo.exists(Query.query(org(c.org()).and("designationId").is(des).and("_id").ne(d.getString("_id"))), LVL)) throw HrException.conflict("DESIGNATION_LINKED", "That designation is already linked to another level.");
        }
        Document comp = new Document();
        if (b.get("competencies") instanceof Map<?, ?> m) {
            if (m.size() > 30) throw HrException.invalid("TOO_MANY", "At most 30 competencies per level.");
            for (var e : m.entrySet()) { int v; try { v = Integer.parseInt(s(e.getValue())); } catch (NumberFormatException x) { throw HrException.invalid("INVALID_LEVEL", "Competency levels are 1 to 5."); } if (v < 1 || v > 5) throw HrException.invalid("INVALID_LEVEL", "Competency levels are 1 to 5.");
                if (!mongo.exists(Query.query(org(c.org()).and("_id").is(s(e.getKey()))), HrSkill.class)) throw HrException.invalid("INVALID_SKILL", "A competency isn't in your skills list."); comp.append(s(e.getKey()), v); }
        }
        d.append("familyId", familyId).append("track", track).append("level", lv).append("title", title).append("summary", summary.isEmpty() ? null : summary).append("designationId", des.isEmpty() ? null : des).append("competencies", comp).append("updatedBy", c.email()).append("updatedAt", new Date());
        try { mongo.save(d, LVL); } catch (DuplicateKeyException e) { throw HrException.conflict("LEVEL_EXISTS", "That family and track already has that level."); }
        return levelView(c.org(), d);
    }

    public Map<String, Object> deleteLevel(HrContext.Ctx c, String id) {
        c.requireAdmin();
        if (!mongo.exists(Query.query(org(c.org()).and("_id").is(id)), LVL)) throw HrException.notFound("role level");
        if (mongo.exists(Query.query(org(c.org()).orOperator(Criteria.where("currentLevelId").is(id), Criteria.where("targetLevelIds").is(id))), PRO) || mongo.exists(Query.query(org(c.org()).and("targetLevelId").is(id)), Plan.class))
            throw HrException.conflict("IN_USE", "People's profiles or plans refer to this level. Change them first.");
        mongo.remove(Query.query(org(c.org()).and("_id").is(id)), LVL); return Map.of("deleted", true);
    }

    /** Levels as rows, competencies as columns: the matrix HR maintains. */
    public Map<String, Object> matrix(HrContext.Ctx c, String familyId) {
        List<Map<String, Object>> lv = levels(c, familyId); LinkedHashMap<String, String> skills = new LinkedHashMap<>();
        for (Map<String, Object> l : lv) for (Object o : (List<?>) l.get("competencies")) { Map<?, ?> r = (Map<?, ?>) o; skills.putIfAbsent((String) r.get("skillId"), (String) r.get("skill")); }
        List<Map<String, Object>> cols = new ArrayList<>(); skills.forEach((k, v) -> cols.add(Map.of("skillId", k, "skill", v)));
        return Map.of("levels", lv, "skills", cols);
    }

    // ── a person's own view ─────────────────────────────────────────────────
    private Document profile(String org, String employeeId) { Document d = mongo.findOne(Query.query(org(org).and("_id").is(employeeId)), Document.class, PRO); return d == null ? new Document("_id", employeeId).append("organizationId", org) : d; }

    private Document currentLevel(String org, HrEmployee e, Document pro) {
        if (e.getDesignationId() != null) { Document d = mongo.findOne(Query.query(org(org).and("designationId").is(e.getDesignationId())), Document.class, LVL); if (d != null) return d; }
        String lid = pro.getString("currentLevelId"); return lid == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(lid)), Document.class, LVL);
    }

    private List<Map<String, Object>> gapRows(String org, String employeeId, Document level) {
        Map<String, Integer> have = new HashMap<>(); for (HrEmployeeSkill k : mongo.find(Query.query(org(org).and("employeeId").is(employeeId)), HrEmployeeSkill.class)) have.put(k.getSkillId(), k.getLevel());
        List<Map<String, Object>> rows = new ArrayList<>(); Document req = level.get("competencies", Document.class);
        if (req != null) for (var e : req.entrySet()) {
            HrSkill sk = mongo.findOne(Query.query(org(org).and("_id").is(e.getKey())), HrSkill.class); int need = ((Number) e.getValue()).intValue(), h = have.getOrDefault(e.getKey(), 0);
            rows.add(Map.of("skillId", e.getKey(), "skill", sk == null ? "(removed)" : sk.getName(), "needed", need, "recorded", h, "gap", Math.max(0, need - h)));
        }
        return rows;
    }

    private Map<String, Object> pathView(String org, String employeeId, Document level, String why) {
        List<Map<String, Object>> rows = gapRows(org, employeeId, level); long met = rows.stream().filter(r -> (int) r.get("gap") == 0).count();
        Map<String, Object> m = new LinkedHashMap<>(); m.put("levelId", level.getString("_id")); m.put("title", level.getString("title")); m.put("familyId", level.getString("familyId")); m.put("track", level.getString("track")); m.put("level", level.get("level")); m.put("why", why);
        m.put("summary", level.getString("summary")); m.put("competencies", rows); m.put("metCount", met); m.put("totalCount", rows.size()); return m;
    }

    /** The paths from the person's current level: the next step on the same track, a move across tracks in the family, and any levels the person chose. */
    private List<Map<String, Object>> paths(String org, String employeeId, Document cur, List<String> chosen) {
        List<Map<String, Object>> out = new ArrayList<>(); Set<String> seen = new HashSet<>();
        if (cur != null) {
            int lv = ((Number) cur.get("level")).intValue();
            for (Document d : mongo.find(Query.query(org(org).and("familyId").is(cur.getString("familyId"))).with(Sort.by("track", "level")), Document.class, LVL)) {
                int dl = ((Number) d.get("level")).intValue(); boolean same = d.getString("track").equals(cur.getString("track"));
                if (same && dl == lv + 1) { out.add(pathView(org, employeeId, d, "The next step in your track")); seen.add(d.getString("_id")); }
                else if (!same && (dl == lv || dl == lv + 1)) { out.add(pathView(org, employeeId, d, "A move to the " + d.getString("track").toLowerCase(Locale.ROOT) + " track")); seen.add(d.getString("_id")); }
            }
        }
        for (String id : chosen) if (seen.add(id)) { Document d = mongo.findOne(Query.query(org(org).and("_id").is(id)), Document.class, LVL); if (d != null) out.add(pathView(org, employeeId, d, "A level you chose")); }
        return out;
    }

    private static final String NOTE = "These are pointers for a conversation, not a promotion decision. Nothing here changes your role or pay, and nobody is ranked.";

    public Map<String, Object> me(HrContext.Ctx c) { requireSelf(c); return employeeView(c, c.employeeId()); }

    public Map<String, Object> employeeView(HrContext.Ctx c, String employeeId) {
        HrEmployee e = emp(c.org(), employeeId); if (e == null) throw HrException.notFound("employee");
        boolean self = employeeId.equals(c.employeeId()), mgr = isManagerOf(c, e);
        if (!(self || mgr || c.admin())) throw HrException.notFound("employee");
        Document pro = profile(c.org(), employeeId);
        boolean sees = self || (mgr && pro.getBoolean("shareWithManager", false)) || (c.admin() && pro.getBoolean("shareWithHr", false));
        List<String> chosen = sees ? pro.getList("targetLevelIds", String.class, List.of()) : List.of();
        Document cur = currentLevel(c.org(), e, pro);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("employeeId", employeeId); m.put("name", name(e));
        m.put("currentLevel", cur == null ? null : levelView(c.org(), cur)); m.put("levelSource", cur == null ? null : (e.getDesignationId() != null && e.getDesignationId().equals(cur.getString("designationId")) ? "DESIGNATION" : "SET_BY_HR"));
        m.put("paths", paths(c.org(), employeeId, cur, chosen)); m.put("aspirationsVisible", sees);
        m.put("aspirations", sees ? Map.of("targetLevelIds", chosen, "interests", s(pro.getString("interests"))) : null);
        if (self) { m.put("shareWithManager", pro.getBoolean("shareWithManager", false)); m.put("shareWithHr", pro.getBoolean("shareWithHr", false)); }
        m.put("note", NOTE); return m;
    }

    public Map<String, Object> saveMyProfile(HrContext.Ctx c, Map<String, Object> b) {
        requireSelf(c); Document d = profile(c.org(), c.employeeId());
        if (b.get("targetLevelIds") instanceof List<?> l) {
            if (l.size() > 5) throw HrException.invalid("TOO_MANY", "Choose at most 5 levels.");
            List<String> ids = new ArrayList<>(); for (Object o : l) { String id = s(o); if (!mongo.exists(Query.query(org(c.org()).and("_id").is(id)), LVL)) throw HrException.invalid("INVALID_LEVEL", "One of those levels doesn't exist."); if (!ids.contains(id)) ids.add(id); }
            d.append("targetLevelIds", ids);
        }
        if (b.containsKey("interests")) { String t = s(b.get("interests")); if (t.length() > 1000) throw HrException.invalid("TOO_LONG", "Use at most 1,000 characters."); d.append("interests", t.isEmpty() ? null : t); }
        if (b.get("shareWithManager") instanceof Boolean x) d.append("shareWithManager", x);
        if (b.get("shareWithHr") instanceof Boolean x) d.append("shareWithHr", x);
        d.append("updatedAt", new Date()); mongo.save(d, PRO); return me(c);
    }

    /** HR sets a person's level when their designation isn't linked to one. Needs a reason; recorded in the person's history. */
    public Map<String, Object> setLevel(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        c.requireAdmin(); HrEmployee e = emp(c.org(), employeeId); if (e == null) throw HrException.notFound("employee");
        if (e.getDesignationId() != null && mongo.exists(Query.query(org(c.org()).and("designationId").is(e.getDesignationId())), LVL)) throw HrException.conflict("DERIVED_FROM_DESIGNATION", "This person's level comes from their designation. Change the designation instead.");
        String lid = s(b.get("levelId")), reason = s(b.get("reason")); if (reason.length() < 5 || reason.length() > 300) throw HrException.invalid("REASON_REQUIRED", "Say why (5 to 300 characters).");
        if (!lid.isEmpty() && !mongo.exists(Query.query(org(c.org()).and("_id").is(lid)), LVL)) throw HrException.invalid("INVALID_LEVEL", "That level doesn't exist.");
        Document d = profile(c.org(), employeeId); String before = d.getString("currentLevelId");
        d.append("currentLevelId", lid.isEmpty() ? null : lid).append("levelSetBy", c.email()).append("levelSetAt", new Date()).append("levelReason", reason); mongo.save(d, PRO);
        HrEvent v = new HrEvent(); v.setOrganizationId(c.org()); v.setEmployeeId(employeeId); v.setType("CAREER_LEVEL_SET"); v.setFromValue(before); v.setToValue(lid.isEmpty() ? null : lid); v.setNote(reason); v.setBy(c.email()); v.setAt(Instant.now()); v.setEffectiveDate(java.time.LocalDate.now().toString()); mongo.insert(v);
        return employeeView(c, employeeId);
    }

    /** A development plan with a step for each gap towards a level. Started by the person, their manager or HR; the steps are there to edit. It is never a promotion decision. */
    public Plan growthPlan(HrContext.Ctx c, Map<String, Object> b) {
        String empId = s(b.get("employeeId")); HrEmployee e = emp(c.org(), empId); if (e == null) throw HrException.notFound("employee");
        if (!(empId.equals(c.employeeId()) || isManagerOf(c, e) || c.admin())) throw HrException.forbidden("You can start a growth plan for yourself or your reports.");
        Document lv = mongo.findOne(Query.query(org(c.org()).and("_id").is(s(b.get("targetLevelId")))), Document.class, LVL); if (lv == null) throw HrException.invalid("INVALID_LEVEL", "Choose a level to work towards.");
        if (mongo.exists(Query.query(org(c.org()).and("employeeId").is(empId).and("targetLevelId").is(lv.getString("_id")).and("status").is("ACTIVE")), Plan.class)) throw HrException.conflict("PLAN_EXISTS", "There is already an active plan towards that level.");
        Plan p = new Plan(); p.setOrganizationId(c.org()); p.setEmployeeId(empId); p.setKind("DEVELOPMENT"); p.setTitle("Growth towards " + lv.getString("title")); p.setTargetLevelId(lv.getString("_id"));
        p.setReason("Started from the career path. It lists the competencies this level expects where the recorded level is lower. It is a plan to learn from, not a promotion decision."); p.setCreatedBy(c.email()); p.setCreatedAt(Instant.now());
        for (Map<String, Object> r : gapRows(c.org(), empId, lv)) if ((int) r.get("gap") > 0 && p.getSteps().size() < 30) { Step st = new Step(); st.setId(UUID.randomUUID().toString().substring(0, 8)); st.setText("Build " + r.get("skill") + " from level " + r.get("recorded") + " to level " + r.get("needed")); p.getSteps().add(st); }
        if (p.getSteps().isEmpty()) { Step st = new Step(); st.setId(UUID.randomUUID().toString().substring(0, 8)); st.setText("Talk with your manager about the experience this level expects"); p.getSteps().add(st); }
        return mongo.insert(p);
    }

    // ── internal openings ──────────────────────────────────────────────────
    private Map<String, Object> opening(HrContext.Ctx c, RecJob j, HrEmployee me) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("id", j.getId()); m.put("title", j.getTitle()); m.put("description", j.getDescription()); m.put("location", j.getLocation()); m.put("employmentType", j.getEmploymentType()); m.put("internalOnly", j.isInternal());
        RecRequisition r = mongo.findOne(Query.query(org(c.org()).and("_id").is(j.getRequisitionId())), RecRequisition.class);
        Document lv = r == null || r.getDesignationId() == null ? null : mongo.findOne(Query.query(org(c.org()).and("designationId").is(r.getDesignationId())), Document.class, LVL);
        m.put("level", lv == null ? null : lv.getString("title"));
        if (lv != null && me != null) { Map<String, Object> pv = pathView(c.org(), me.getId(), lv, "This opening"); m.put("competencies", pv.get("competencies")); m.put("metCount", pv.get("metCount")); m.put("totalCount", pv.get("totalCount")); }
        else m.put("competencies", List.of());
        m.put("applied", me != null && mongo.exists(Query.query(org(c.org()).and("jobId").is(j.getId()).and("candidateId").in(mongo.find(Query.query(org(c.org()).and("email").is(s(me.getWorkEmail()).toLowerCase(Locale.ROOT))), RecCandidate.class).stream().map(RecCandidate::getId).toList())), RecApplication.class));
        return m;
    }

    public List<Map<String, Object>> openings(HrContext.Ctx c) {
        HrEmployee me = emp(c.org(), c.employeeId()); List<Map<String, Object>> out = new ArrayList<>();
        for (RecJob j : mongo.find(Query.query(org(c.org()).and("status").is("OPEN")).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), RecJob.class)) out.add(opening(c, j, me));
        return out;
    }

    /** An employee applies to an opening. HR sees it in recruitment; the person's manager is not told. */
    public Map<String, Object> applyInternal(HrContext.Ctx c, String jobId, Map<String, Object> b) {
        requireSelf(c); HrEmployee me = emp(c.org(), c.employeeId());
        if (me == null || !"ACTIVE".equals(me.getStatus())) throw HrException.conflict("NOT_ACTIVE", "Only current employees can apply internally.");
        RecJob j = mongo.findOne(Query.query(org(c.org()).and("_id").is(jobId).and("status").is("OPEN")), RecJob.class); if (j == null) throw HrException.conflict("JOB_CLOSED", "This opening is no longer open.");
        String note = s(b == null ? null : b.get("note")); if (note.length() > 2000) throw HrException.invalid("INVALID_NOTE", "Use at most 2,000 characters.");
        String email = s(me.getWorkEmail()).toLowerCase(Locale.ROOT);
        RecCandidate k = mongo.findOne(Query.query(org(c.org()).and("email").is(email)), RecCandidate.class);
        if (k == null) { k = new RecCandidate(); k.setId(UUID.randomUUID().toString()); k.setOrganizationId(c.org()); k.setFirstName(me.getFirstName()); k.setLastName(me.getLastName()); k.setEmail(email); k.setSource("OTHER"); k.setNotes("Internal applicant: a current employee" + (note.isEmpty() ? "" : ". " + note)); k.setCreatedAt(Instant.now());
            try { mongo.insert(k); } catch (DuplicateKeyException d) { k = mongo.findOne(Query.query(org(c.org()).and("email").is(email)), RecCandidate.class); } }
        RecApplication a = new RecApplication(); a.setId(c.org() + ":" + k.getId() + ":" + jobId); a.setOrganizationId(c.org()); a.setCandidateId(k.getId()); a.setJobId(jobId); a.setCreatedAt(Instant.now());
        try { mongo.insert(a); } catch (DuplicateKeyException d) { throw HrException.conflict("ALREADY_APPLIED", "You have already applied for this opening."); }
        return Map.of("applied", true, "applicationId", a.getId());
    }

    public Map<String, Object> withdrawInternal(HrContext.Ctx c, String jobId) {
        requireSelf(c); HrEmployee me = emp(c.org(), c.employeeId()); RecCandidate k = mongo.findOne(Query.query(org(c.org()).and("email").is(s(me.getWorkEmail()).toLowerCase(Locale.ROOT))), RecCandidate.class);
        RecApplication a = k == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(c.org() + ":" + k.getId() + ":" + jobId)), RecApplication.class); if (a == null) throw HrException.notFound("application");
        if (Set.of("HIRED", "REJECTED", "WITHDRAWN").contains(a.getStage())) throw HrException.conflict("FINAL", "This application is already " + a.getStage().toLowerCase(Locale.ROOT) + ".");
        RecApplication.Move mv = new RecApplication.Move(); mv.setFrom(a.getStage()); mv.setTo("WITHDRAWN"); mv.setBy(c.email()); mv.setNote("Withdrawn by the employee"); mv.setAt(Instant.now());
        a.getHistory().add(mv); a.setStage("WITHDRAWN"); a.setDecisionReason("Withdrawn by the employee"); mongo.save(a); return Map.of("withdrawn", true);
    }

    /** Only the employee's own internal applications. */
    public List<Map<String, Object>> myApplications(HrContext.Ctx c) {
        requireSelf(c); HrEmployee me = emp(c.org(), c.employeeId()); List<Map<String, Object>> out = new ArrayList<>();
        RecCandidate k = mongo.findOne(Query.query(org(c.org()).and("email").is(s(me.getWorkEmail()).toLowerCase(Locale.ROOT))), RecCandidate.class); if (k == null) return out;
        for (RecApplication a : mongo.find(Query.query(org(c.org()).and("candidateId").is(k.getId())), RecApplication.class)) { RecJob j = mongo.findOne(Query.query(org(c.org()).and("_id").is(a.getJobId())), RecJob.class); out.add(Map.of("jobId", a.getJobId(), "title", j == null ? "" : j.getTitle(), "stage", a.getStage())); }
        return out;
    }
}
