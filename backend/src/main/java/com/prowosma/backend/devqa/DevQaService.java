package com.prowosma.backend.devqa;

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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.regex.Pattern;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Software development and quality: projects, epics/stories/tasks/bugs with a defect lifecycle, sprints, releases, test cases, runs and traceability,
 * environments, test data, build and deployment records, and incidents with root cause and postmortem.
 * Links to commits, pull requests and builds are recorded as https addresses you give; nothing is fetched from GitHub, GitLab, Bitbucket or Jenkins.
 * Build and deployment records are entered by people or by an authenticated call; no provider connection exists yet. Test data may not hold secrets.
 */
@Service
public class DevQaService {
    static final String PROJ = "dq_projects", ISS = "dq_issues", SPR = "dq_sprints", REL = "dq_releases", CASES = "dq_cases", RUNS = "dq_runs", ENV = "dq_envs", DATA = "dq_data", BUILDS = "dq_builds", DEPLOYS = "dq_deploys", INC = "dq_incidents";
    private final OpsStore store;
    public DevQaService(OpsStore store) { this.store = store; }

    @SuppressWarnings("unchecked") private static List<Document> docs(Object v) { return v == null ? List.of() : (List<Document>) v; }
    private static final Pattern SECRET = Pattern.compile("(?i)(password|passwd|secret|token|api[_-]?key|private[_-]?key)\\s*[:=]");
    private static final Map<String, Set<String>> BUG_FLOW = Map.of("NEW", Set.of("CONFIRMED", "WONTFIX", "DUPLICATE"), "CONFIRMED", Set.of("IN_PROGRESS", "WONTFIX", "DUPLICATE"), "IN_PROGRESS", Set.of("FIXED", "CONFIRMED"), "FIXED", Set.of("VERIFIED", "REOPENED"), "VERIFIED", Set.of("CLOSED", "REOPENED"), "REOPENED", Set.of("IN_PROGRESS", "WONTFIX"), "CLOSED", Set.of("REOPENED"), "WONTFIX", Set.of("REOPENED"), "DUPLICATE", Set.of("REOPENED"));
    private static final Map<String, Set<String>> WORK_FLOW = Map.of("BACKLOG", Set.of("TODO"), "TODO", Set.of("IN_PROGRESS", "BACKLOG"), "IN_PROGRESS", Set.of("IN_REVIEW", "TODO"), "IN_REVIEW", Set.of("DONE", "IN_PROGRESS"), "DONE", Set.of("IN_PROGRESS"));

    private static String url(Object o, String label) {
        String s = str(o).trim(); if (s.isEmpty()) return null;
        if (s.length() > 300 || !s.startsWith("https://") || s.contains(" ")) throw OpsException.invalid("INVALID_LINK", label + " must be an https address.");
        return s;
    }

    // ───────────── projects ─────────────
    public Map<String, Object> createProject(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        String key = text(b, "key", 6, true).toUpperCase(Locale.ROOT); if (!key.matches("[A-Z][A-Z0-9]{1,5}")) throw OpsException.invalid("INVALID_KEY", "A key is 2 to 6 letters or digits starting with a letter.");
        Document d = new Document("key", key).append("name", text(b, "name", 100, true)).append("repoUrl", url(b.get("repoUrl"), "Repository link")).append("description", text(b, "description", 1000, false));
        try { store.insert(c, PROJ, d); } catch (DuplicateKeyException e) { throw OpsException.conflict("KEY_EXISTS", "That key is taken."); }
        return OpsStore.view(d);
    }
    public List<Map<String, Object>> projects(OpsContext.Ctx c) { return OpsStore.views(store.list(c, PROJ, null, Sort.by("key"), 100)); }
    private Document project(OpsContext.Ctx c, String id) { return store.get(c, PROJ, id, "project"); }

    // ───────────── issues ─────────────
    public Map<String, Object> createIssue(OpsContext.Ctx c, Map<String, Object> b) {
        Document p = project(c, text(b, "projectId", 80, true));
        String type = oneOf(b, "type", Set.of("EPIC", "STORY", "TASK", "BUG", "REQUIREMENT"), null);
        Document d = new Document("projectId", p.getString("_id")).append("key", p.getString("key") + "-" + store.next(c, "dq:" + p.getString("key"))).append("type", type).append("title", text(b, "title", 200, true)).append("description", text(b, "description", 5000, false))
                .append("status", type.equals("BUG") ? "NEW" : "BACKLOG").append("priority", oneOf(b, "priority", Set.of("LOW", "MEDIUM", "HIGH", "CRITICAL"), "MEDIUM")).append("assignee", text(b, "assignee", 160, false)).append("reporter", c.email()).append("rev", 0)
                .append("points", b.get("points") == null ? null : num(b.get("points"), "Points", 0, true, false).intValue()).append("commitUrls", new ArrayList<String>()).append("prUrls", new ArrayList<String>());
        if (type.equals("BUG")) {
            d.append("severity", oneOf(b, "severity", Set.of("MINOR", "MAJOR", "CRITICAL", "BLOCKER"), "MAJOR")).append("steps", text(b, "steps", 3000, true)).append("expected", text(b, "expected", 1000, false)).append("actual", text(b, "actual", 1000, false)).append("environmentId", text(b, "environmentId", 80, false)).append("foundInVersion", text(b, "foundInVersion", 40, false));
            List<String> files = new ArrayList<>(); for (Object f : (b.get("screenshots") instanceof List<?> l ? l : List.of())) { String fid = str(f); if (!store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(fid)), "file_items")) throw OpsException.invalid("UNKNOWN_FILE", "A screenshot isn't in Files."); files.add(fid); } d.append("screenshots", files);
        }
        if (b.get("epicId") != null) { Document e = store.get(c, ISS, str(b.get("epicId")), "epic"); if (!"EPIC".equals(e.getString("type")) || !e.getString("projectId").equals(p.getString("_id"))) throw OpsException.invalid("NOT_AN_EPIC", "Choose an epic from the same project."); d.put("epicId", e.getString("_id")); }
        store.insert(c, ISS, d); return OpsStore.view(d);
    }
    private Document issue(OpsContext.Ctx c, String id) { return store.get(c, ISS, id, "issue"); }
    private void saveIssue(OpsContext.Ctx c, Document d) {
        int rev = d.getInteger("rev", 0); d.put("rev", rev + 1); d.put("updatedAt", new Date());
        if (store.mongo().replace(Query.query(Criteria.where("_id").is(d.getString("_id")).and("organizationId").is(c.org()).and("rev").is(rev)), d, ISS).getModifiedCount() != 1) throw OpsException.conflict("ALREADY_CHANGED", "Someone else changed this. Reload and try again.");
    }

    public List<Map<String, Object>> issues(OpsContext.Ctx c, String projectId, String type, String status, String sprintId, String q) {
        Criteria cr = Criteria.where("projectId").is(projectId);
        if (type != null && !type.isBlank()) cr = cr.and("type").is(type.toUpperCase(Locale.ROOT)); if (status != null && !status.isBlank()) cr = cr.and("status").is(status.toUpperCase(Locale.ROOT)); if (sprintId != null && !sprintId.isBlank()) cr = cr.and("sprintId").is("none".equals(sprintId) ? null : sprintId);
        if (q != null && !q.isBlank()) cr = cr.and("title").regex(Pattern.quote(q.trim()), "i");
        return OpsStore.views(store.list(c, ISS, cr, Sort.by(Sort.Direction.DESC, "createdAt"), 1000));
    }
    public Map<String, Object> getIssue(OpsContext.Ctx c, String id) { return OpsStore.view(issue(c, id)); }

    public Map<String, Object> editIssue(OpsContext.Ctx c, String id, Map<String, Object> b) {
        Document d = issue(c, id);
        if (b.containsKey("title")) d.put("title", text(b, "title", 200, true)); if (b.containsKey("description")) d.put("description", text(b, "description", 5000, false));
        if (b.containsKey("priority")) d.put("priority", oneOf(b, "priority", Set.of("LOW", "MEDIUM", "HIGH", "CRITICAL"), "MEDIUM")); if (b.containsKey("assignee")) d.put("assignee", text(b, "assignee", 160, false));
        if (b.containsKey("points")) d.put("points", b.get("points") == null ? null : num(b.get("points"), "Points", 0, true, false).intValue());
        if (b.containsKey("severity") && "BUG".equals(d.getString("type"))) d.put("severity", oneOf(b, "severity", Set.of("MINOR", "MAJOR", "CRITICAL", "BLOCKER"), "MAJOR"));
        if (b.containsKey("commitUrl")) { String u = url(b.get("commitUrl"), "Commit link"); if (u != null) { List<String> l = new ArrayList<>(strList(d.get("commitUrls"))); if (!l.contains(u)) l.add(u); d.put("commitUrls", l); } }
        if (b.containsKey("prUrl")) { String u = url(b.get("prUrl"), "Pull request link"); if (u != null) { List<String> l = new ArrayList<>(strList(d.get("prUrls"))); if (!l.contains(u)) l.add(u); d.put("prUrls", l); } }
        if (b.containsKey("sprintId")) {
            String sid = b.get("sprintId") == null || str(b.get("sprintId")).isEmpty() ? null : str(b.get("sprintId"));
            if (sid != null) { Document s = store.get(c, SPR, sid, "sprint"); if ("CLOSED".equals(s.getString("status")) || !s.getString("projectId").equals(d.getString("projectId"))) throw OpsException.invalid("INVALID_SPRINT", "Use an open sprint of the same project."); if (d.getString("type").equals("EPIC")) throw OpsException.invalid("EPIC_NO_SPRINT", "Epics aren't put in sprints."); }
            d.put("sprintId", sid);
        }
        if (b.containsKey("releaseId")) { String rid = b.get("releaseId") == null || str(b.get("releaseId")).isEmpty() ? null : str(b.get("releaseId")); if (rid != null) { Document r = store.get(c, REL, rid, "release"); if ("RELEASED".equals(r.getString("status"))) throw OpsException.conflict("RELEASED", "That release has shipped."); } d.put("releaseId", rid); }
        saveIssue(c, d); return OpsStore.view(d);
    }
    private static List<String> strList(Object o) { List<String> r = new ArrayList<>(); if (o instanceof List<?> l) for (Object x : l) r.add(str(x)); return r; }

    /** Moves an issue along its workflow. Bugs follow the defect lifecycle; fixing needs a note, and only someone other than the fixer can verify. */
    public Map<String, Object> transition(OpsContext.Ctx c, String id, String to, String note) {
        Document d = issue(c, id); String from = d.getString("status"); to = to.toUpperCase(Locale.ROOT); boolean bug = "BUG".equals(d.getString("type"));
        Map<String, Set<String>> flow = bug ? BUG_FLOW : WORK_FLOW;
        if (!flow.getOrDefault(from, Set.of()).contains(to)) throw OpsException.conflict("WRONG_STEP", "From " + from + " you can go to: " + String.join(", ", flow.getOrDefault(from, Set.of())) + ".");
        if (bug && Set.of("FIXED", "WONTFIX", "DUPLICATE", "REOPENED").contains(to) && (note == null || note.trim().length() < 5)) throw OpsException.invalid("NOTE_REQUIRED", "Add a note of at least 5 characters.");
        if (bug && to.equals("VERIFIED") && c.email().equalsIgnoreCase(d.getString("fixedBy"))) throw OpsException.conflict("OWN_FIX", "Someone other than the fixer must verify.");
        if (to.equals("IN_PROGRESS") && d.getString("sprintId") != null && "BACKLOG".equals(from)) throw OpsException.conflict("WRONG_STEP", "Move it to TODO first.");
        if (to.equals("FIXED")) d.put("fixedBy", c.email());
        d.put("status", to); List<Document> h = new ArrayList<>(docs(d.get("history"))); h.add(new Document("from", from).append("to", to).append("by", c.email()).append("note", note).append("at", new Date())); d.put("history", h);
        saveIssue(c, d); return OpsStore.view(d);
    }

    // ───────────── sprints, releases ─────────────
    public Map<String, Object> createSprint(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); Document p = project(c, text(b, "projectId", 80, true));
        java.time.LocalDate s = date(b.get("startsOn"), "Start", true), e = date(b.get("endsOn"), "End", true); if (e.isBefore(s)) throw OpsException.invalid("INVALID_RANGE", "The end can't be before the start.");
        Document d = new Document("projectId", p.getString("_id")).append("name", text(b, "name", 80, true)).append("goal", text(b, "goal", 300, false)).append("startsOn", s.toString()).append("endsOn", e.toString()).append("status", "PLANNED");
        store.insert(c, SPR, d); return OpsStore.view(d);
    }
    public List<Map<String, Object>> sprints(OpsContext.Ctx c, String projectId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document s : store.list(c, SPR, Criteria.where("projectId").is(projectId), Sort.by(Sort.Direction.DESC, "startsOn"), 100)) {
            Map<String, Object> v = OpsStore.view(s); int pts = 0, done = 0, n = 0;
            for (Document i : store.list(c, ISS, Criteria.where("sprintId").is(s.getString("_id")), null, 2000)) { n++; int p = i.getInteger("points", 0); pts += p; if ("DONE".equals(i.getString("status")) || Set.of("CLOSED", "VERIFIED").contains(i.getString("status"))) done += p; }
            v.put("issueCount", n); v.put("points", pts); v.put("pointsDone", done); out.add(v);
        }
        return out;
    }
    public Map<String, Object> startSprint(OpsContext.Ctx c, String id) {
        c.requireManager(); Document s = store.get(c, SPR, id, "sprint");
        if (store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("projectId").is(s.getString("projectId")).and("status").is("ACTIVE")), SPR)) throw OpsException.conflict("SPRINT_ACTIVE", "Another sprint is already active in this project.");
        if (!store.claim(c, SPR, id, List.of("PLANNED"), new Update().set("status", "ACTIVE"))) throw OpsException.conflict("NOT_PLANNED", "Only a planned sprint can start."); return OpsStore.view(store.get(c, SPR, id, "sprint"));
    }
    /** Closing a sprint sends unfinished work back to the backlog. */
    public Map<String, Object> closeSprint(OpsContext.Ctx c, String id) {
        c.requireManager();
        if (!store.claim(c, SPR, id, List.of("ACTIVE"), new Update().set("status", "CLOSED").set("closedAt", new Date()))) throw OpsException.conflict("NOT_ACTIVE", "Only an active sprint can be closed.");
        store.mongo().updateMulti(Query.query(Criteria.where("organizationId").is(c.org()).and("sprintId").is(id).and("status").nin("DONE", "CLOSED", "VERIFIED", "WONTFIX", "DUPLICATE")), new Update().set("sprintId", null).set("status", "BACKLOG"), ISS);
        return OpsStore.view(store.get(c, SPR, id, "sprint"));
    }

    public Map<String, Object> createRelease(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); Document p = project(c, text(b, "projectId", 80, true));
        Document d = new Document("projectId", p.getString("_id")).append("version", text(b, "version", 40, true)).append("notes", text(b, "notes", 2000, false)).append("targetOn", b.get("targetOn") == null ? null : date(b.get("targetOn"), "Target date", false).toString()).append("status", "PLANNED");
        try { store.insert(c, REL, d); } catch (DuplicateKeyException e) { throw OpsException.conflict("VERSION_EXISTS", "That version exists."); } return OpsStore.view(d);
    }
    public List<Map<String, Object>> releases(OpsContext.Ctx c, String projectId) { return OpsStore.views(store.list(c, REL, Criteria.where("projectId").is(projectId), Sort.by(Sort.Direction.DESC, "createdAt"), 100)); }

    /** What stands between this release and shipping: open bugs by severity, unfinished work, failed or missing tests, requirements not covered. */
    public Map<String, Object> readiness(OpsContext.Ctx c, String releaseId) {
        Document r = store.get(c, REL, releaseId, "release"); List<String> blockers = new ArrayList<>(); Map<String, Integer> openBugs = new TreeMap<>(); int open = 0, total = 0, uncovered = 0, failing = 0, notRun = 0;
        for (Document i : store.list(c, ISS, Criteria.where("releaseId").is(releaseId), null, 3000)) {
            total++; boolean closed = Set.of("DONE", "CLOSED", "VERIFIED", "WONTFIX", "DUPLICATE").contains(i.getString("status"));
            if (!closed) { open++; if ("BUG".equals(i.getString("type"))) openBugs.merge(str(i.get("severity")), 1, Integer::sum); }
            if (Set.of("STORY", "REQUIREMENT").contains(i.getString("type")) && closed) { List<Document> cs = store.list(c, CASES, Criteria.where("requirementKeys").is(i.getString("key")), null, 50); if (cs.isEmpty()) uncovered++; else for (Document cs1 : cs) { String res = lastResult(c, cs1.getString("_id")); if ("FAIL".equals(res)) failing++; else if (res == null) notRun++; } }
        }
        if (openBugs.getOrDefault("BLOCKER", 0) > 0 || openBugs.getOrDefault("CRITICAL", 0) > 0) blockers.add("Open blocker or critical bugs.");
        if (open > 0) blockers.add(open + " issue(s) not finished.");
        if (uncovered > 0) blockers.add(uncovered + " finished requirement(s) have no test case.");
        if (failing > 0) blockers.add(failing + " linked test case(s) last failed."); if (notRun > 0) blockers.add(notRun + " linked test case(s) have never been run.");
        Map<String, Object> out = new LinkedHashMap<>(); out.put("version", r.getString("version")); out.put("issues", total); out.put("unfinished", open); out.put("openBugsBySeverity", openBugs); out.put("requirementsWithoutTests", uncovered); out.put("failingTests", failing); out.put("testsNeverRun", notRun); out.put("blockers", blockers); out.put("ready", blockers.isEmpty() && total > 0);
        return out;
    }
    public Map<String, Object> ship(OpsContext.Ctx c, String id, boolean override, String reason) {
        c.requireManager(); Map<String, Object> rd = readiness(c, id);
        if (!Boolean.TRUE.equals(rd.get("ready"))) { if (!override || reason == null || reason.trim().length() < 10) throw OpsException.conflict("NOT_READY", "Not ready: " + rd.get("blockers") + " To ship anyway, give a reason of at least 10 characters.").with("readiness", rd); }
        if (!store.claim(c, REL, id, List.of("PLANNED"), new Update().set("status", "RELEASED").set("releasedAt", new Date()).set("releasedBy", c.email()).set("overrideReason", override ? reason : null))) throw OpsException.conflict("NOT_PLANNED", "That release has already shipped.");
        store.audit(c, "devqa", "release", id, "RELEASED", override ? "override: " + reason : "ready"); return OpsStore.view(store.get(c, REL, id, "release"));
    }

    // ───────────── environments, test data, cases, runs ─────────────
    public Map<String, Object> saveEnv(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); Document d = new Document("name", text(b, "name", 60, true)).append("kind", oneOf(b, "kind", Set.of("DEV", "TEST", "STAGING", "PRODUCTION_LIKE"), "TEST")).append("baseUrl", url(b.get("baseUrl"), "Address")).append("notes", text(b, "notes", 500, false));
        if (str(b.get("notes")).matches("(?is).*" + SECRET.pattern() + ".*")) throw OpsException.invalid("SECRET_IN_TEXT", "Don't put passwords, tokens or keys here.");
        store.insert(c, ENV, d); return OpsStore.view(d);
    }
    public List<Map<String, Object>> envs(OpsContext.Ctx c) { return OpsStore.views(store.list(c, ENV, null, Sort.by("name"), 100)); }

    public Map<String, Object> saveData(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); String content = text(b, "content", 8000, true);
        if (SECRET.matcher(content).find()) throw OpsException.invalid("SECRET_IN_TEXT", "Test data can't hold passwords, tokens or keys. Use fake values and keep real secrets in your secrets store.");
        Document d = new Document("name", text(b, "name", 80, true)).append("content", content).append("environmentId", text(b, "environmentId", 80, false));
        store.insert(c, DATA, d); return OpsStore.view(d);
    }
    public List<Map<String, Object>> data(OpsContext.Ctx c) { return OpsStore.views(store.list(c, DATA, null, Sort.by("name"), 200)); }

    public Map<String, Object> saveCase(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager(); Document p = project(c, text(b, "projectId", 80, true));
        Document d = id == null ? new Document("projectId", p.getString("_id")).append("key", "TC-" + store.next(c, "dqtc:" + p.getString("key"))) : store.get(c, CASES, id, "test case");
        d.put("title", text(b, "title", 200, true)); d.put("suite", text(b, "suite", 80, false)); d.put("regression", Boolean.TRUE.equals(b.get("regression"))); d.put("automated", Boolean.TRUE.equals(b.get("automated"))); d.put("automationRef", text(b, "automationRef", 200, false));
        List<Document> steps = new ArrayList<>(); for (Map<String, Object> s : maps(b.get("steps"))) steps.add(new Document("action", text(s, "action", 500, true)).append("expected", text(s, "expected", 500, false))); if (steps.isEmpty()) throw OpsException.invalid("STEPS_REQUIRED", "Add at least one step."); d.put("steps", steps);
        List<String> reqs = new ArrayList<>(); for (Object o : (b.get("requirementKeys") instanceof List<?> l ? l : List.of())) { String k = str(o).trim().toUpperCase(Locale.ROOT); if (!store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("key").is(k)), ISS)) throw OpsException.invalid("UNKNOWN_REQUIREMENT", k + " isn't an issue."); reqs.add(k); } d.put("requirementKeys", reqs);
        if (id == null) store.insert(c, CASES, d); else store.save(CASES, d); return OpsStore.view(d);
    }
    private String lastResult(OpsContext.Ctx c, String caseId) {
        List<Document> rs = store.list(c, RUNS, Criteria.where("results.caseId").is(caseId).and("status").is("COMPLETED"), Sort.by(Sort.Direction.DESC, "completedAt"), 1);
        if (rs.isEmpty()) return null; for (Document r : docs(rs.get(0).get("results"))) if (caseId.equals(r.getString("caseId"))) return r.getString("result"); return null;
    }
    public List<Map<String, Object>> cases(OpsContext.Ctx c, String projectId) {
        List<Map<String, Object>> out = new ArrayList<>(); for (Document d : store.list(c, CASES, Criteria.where("projectId").is(projectId), Sort.by("key"), 2000)) { Map<String, Object> v = OpsStore.view(d); v.put("lastResult", lastResult(c, d.getString("_id"))); out.add(v); } return out;
    }

    /** Starts a run over chosen cases, or every regression case when asked. */
    public Map<String, Object> startRun(OpsContext.Ctx c, Map<String, Object> b) {
        Document p = project(c, text(b, "projectId", 80, true)); List<Document> cs;
        if (Boolean.TRUE.equals(b.get("regression"))) cs = store.list(c, CASES, Criteria.where("projectId").is(p.getString("_id")).and("regression").is(true), Sort.by("key"), 2000);
        else { cs = new ArrayList<>(); for (Object o : (b.get("caseIds") instanceof List<?> l ? l : List.of())) cs.add(store.get(c, CASES, str(o), "test case")); }
        if (cs.isEmpty() || cs.size() > 1000) throw OpsException.invalid("NO_CASES", "Choose between 1 and 1000 test cases.");
        if (b.get("environmentId") != null) store.get(c, ENV, str(b.get("environmentId")), "environment");
        List<Document> res = new ArrayList<>(); for (Document k : cs) res.add(new Document("caseId", k.getString("_id")).append("key", k.getString("key")).append("title", k.getString("title")).append("result", "NOT_RUN"));
        Document d = new Document("projectId", p.getString("_id")).append("name", text(b, "name", 100, true)).append("environmentId", text(b, "environmentId", 80, false)).append("buildRef", text(b, "buildRef", 100, false)).append("status", "RUNNING").append("results", res).append("startedBy", c.email());
        store.insert(c, RUNS, d); return OpsStore.view(d);
    }
    public Map<String, Object> recordResult(OpsContext.Ctx c, String runId, String caseId, Map<String, Object> b) {
        String result = oneOf(b, "result", Set.of("PASS", "FAIL", "BLOCKED", "SKIPPED"), null); String note = text(b, "note", 1000, false);
        if (result.equals("FAIL") && (note == null || note.length() < 5)) throw OpsException.invalid("NOTE_REQUIRED", "Say what failed.");
        boolean ok = store.mongo().updateFirst(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(runId).and("status").is("RUNNING").and("results.caseId").is(caseId)), new Update().set("results.$.result", result).set("results.$.note", note).set("results.$.by", c.email()).set("results.$.at", new Date()).set("results.$.bugKey", text(b, "bugKey", 40, false)), RUNS).getModifiedCount() == 1;
        if (!ok) throw OpsException.conflict("NOT_OPEN", "The run is closed or doesn't include that case.");
        return OpsStore.view(store.get(c, RUNS, runId, "run"));
    }
    public Map<String, Object> finishRun(OpsContext.Ctx c, String runId) {
        Document r = store.get(c, RUNS, runId, "run"); for (Document x : docs(r.get("results"))) if ("NOT_RUN".equals(x.getString("result"))) throw OpsException.conflict("CASES_OPEN", "Case " + x.getString("key") + " hasn't been run. Mark it skipped if it won't be.");
        if (!store.claim(c, RUNS, runId, List.of("RUNNING"), new Update().set("status", "COMPLETED").set("completedAt", new Date()))) throw OpsException.conflict("NOT_OPEN", "Already finished."); return OpsStore.view(store.get(c, RUNS, runId, "run"));
    }
    public List<Map<String, Object>> runs(OpsContext.Ctx c, String projectId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document r : store.list(c, RUNS, Criteria.where("projectId").is(projectId), Sort.by(Sort.Direction.DESC, "createdAt"), 100)) { Map<String, Object> v = OpsStore.view(r); Map<String, Integer> n = new TreeMap<>(); for (Document x : docs(r.get("results"))) n.merge(x.getString("result"), 1, Integer::sum); v.put("counts", n); out.add(v); }
        return out;
    }

    /** Requirement → test cases → last result. */
    public List<Map<String, Object>> traceability(OpsContext.Ctx c, String projectId) {
        List<Map<String, Object>> out = new ArrayList<>(); List<Document> cases = store.list(c, CASES, Criteria.where("projectId").is(projectId), null, 3000);
        for (Document i : store.list(c, ISS, Criteria.where("projectId").is(projectId).and("type").in("STORY", "REQUIREMENT"), Sort.by("key"), 3000)) {
            List<Map<String, Object>> cs = new ArrayList<>(); for (Document k : cases) if (strList(k.get("requirementKeys")).contains(i.getString("key"))) cs.add(Map.of("key", k.getString("key"), "title", k.getString("title"), "lastResult", Optional.ofNullable(lastResult(c, k.getString("_id"))).orElse("NOT_RUN")));
            String st = cs.isEmpty() ? "NO_TESTS" : cs.stream().anyMatch(x -> "FAIL".equals(x.get("lastResult"))) ? "FAILING" : cs.stream().allMatch(x -> "PASS".equals(x.get("lastResult"))) ? "PASSING" : "INCOMPLETE";
            out.add(Map.of("key", i.getString("key"), "title", i.getString("title"), "status", i.getString("status"), "cases", cs, "coverage", st));
        }
        return out;
    }

    // ───────────── builds, deployments ─────────────
    public Map<String, Object> recordBuild(OpsContext.Ctx c, Map<String, Object> b) {
        Document p = project(c, text(b, "projectId", 80, true));
        Document d = new Document("projectId", p.getString("_id")).append("name", text(b, "name", 100, true)).append("branch", text(b, "branch", 100, false)).append("commit", text(b, "commit", 64, false)).append("status", oneOf(b, "status", Set.of("PASSED", "FAILED", "RUNNING"), null)).append("url", url(b.get("url"), "Build link")).append("source", text(b, "source", 30, false)).append("recordedBy", c.email());
        store.insert(c, BUILDS, d); return OpsStore.view(d);
    }
    public List<Map<String, Object>> builds(OpsContext.Ctx c, String projectId) { return OpsStore.views(store.list(c, BUILDS, Criteria.where("projectId").is(projectId), Sort.by(Sort.Direction.DESC, "createdAt"), 200)); }
    public Map<String, Object> recordDeploy(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager(); Document p = project(c, text(b, "projectId", 80, true));
        Document d = new Document("projectId", p.getString("_id")).append("version", text(b, "version", 40, true)).append("environmentId", text(b, "environmentId", 80, true)).append("status", oneOf(b, "status", Set.of("SUCCEEDED", "FAILED", "ROLLED_BACK"), null)).append("notes", text(b, "notes", 500, false)).append("by", c.email());
        store.get(c, ENV, d.getString("environmentId"), "environment"); store.insert(c, DEPLOYS, d); return OpsStore.view(d);
    }
    public List<Map<String, Object>> deploys(OpsContext.Ctx c, String projectId) { return OpsStore.views(store.list(c, DEPLOYS, Criteria.where("projectId").is(projectId), Sort.by(Sort.Direction.DESC, "createdAt"), 200)); }

    // ───────────── incidents ─────────────
    public Map<String, Object> openIncident(OpsContext.Ctx c, Map<String, Object> b) {
        Document d = new Document("number", "INC-" + String.format("%04d", store.next(c, "dqinc"))).append("title", text(b, "title", 200, true)).append("severity", oneOf(b, "severity", Set.of("SEV1", "SEV2", "SEV3", "SEV4"), "SEV3")).append("summary", text(b, "summary", 2000, false)).append("status", "OPEN").append("lead", c.email())
                .append("timeline", new ArrayList<>(List.of(new Document("at", new Date()).append("by", c.email()).append("text", "Opened")))).append("rev", 0).append("releaseVersion", text(b, "releaseVersion", 40, false));
        store.insert(c, INC, d); return OpsStore.view(d);
    }
    public List<Map<String, Object>> incidents(OpsContext.Ctx c) { return OpsStore.views(store.list(c, INC, null, Sort.by(Sort.Direction.DESC, "createdAt"), 300)); }
    public Map<String, Object> incidentUpdate(OpsContext.Ctx c, String id, String action, Map<String, Object> b) {
        Document d = store.get(c, INC, id, "incident"); String st = d.getString("status"); List<Document> tl = new ArrayList<>(docs(d.get("timeline")));
        switch (action) {
            case "note" -> { if ("CLOSED".equals(st)) throw OpsException.conflict("CLOSED", "The incident is closed."); tl.add(new Document("at", new Date()).append("by", c.email()).append("text", text(b, "text", 1000, true))); }
            case "mitigate" -> { if (!"OPEN".equals(st)) throw OpsException.conflict("WRONG_STATE", "Only an open incident can be mitigated."); d.put("status", "MITIGATED"); tl.add(new Document("at", new Date()).append("by", c.email()).append("text", "Mitigated: " + text(b, "text", 500, true))); }
            case "resolve" -> { if (!Set.of("OPEN", "MITIGATED").contains(st)) throw OpsException.conflict("WRONG_STATE", "Can't resolve from " + st + "."); d.put("status", "RESOLVED"); d.put("resolvedAt", new Date()); tl.add(new Document("at", new Date()).append("by", c.email()).append("text", "Resolved")); }
            case "rca" -> { if ("CLOSED".equals(st)) throw OpsException.conflict("CLOSED", "The incident is closed."); d.put("rootCause", text(b, "rootCause", 3000, true)); d.put("whys", text(b, "whys", 3000, false)); d.put("trigger", text(b, "trigger", 500, false)); }
            case "postmortem" -> { if (!"RESOLVED".equals(st)) throw OpsException.conflict("NOT_RESOLVED", "Resolve it first."); List<Document> acts = new ArrayList<>(); for (Map<String, Object> a : maps(b.get("actions"))) acts.add(new Document("action", text(a, "action", 300, true)).append("owner", text(a, "owner", 160, true)).append("done", false)); d.put("postmortem", new Document("whatHappened", text(b, "whatHappened", 3000, true)).append("whatWentWell", text(b, "whatWentWell", 2000, false)).append("whatWentWrong", text(b, "whatWentWrong", 2000, false)).append("actions", acts).append("by", c.email())); }
            case "close" -> { c.requireManager(); if (!"RESOLVED".equals(st)) throw OpsException.conflict("NOT_RESOLVED", "Resolve it first."); if (d.getString("rootCause") == null) throw OpsException.conflict("RCA_REQUIRED", "Record the root cause before closing."); if (!(d.get("postmortem") instanceof Document) && Set.of("SEV1", "SEV2").contains(d.getString("severity"))) throw OpsException.conflict("POSTMORTEM_REQUIRED", "A SEV1 or SEV2 incident needs a postmortem before closing."); d.put("status", "CLOSED"); d.put("closedAt", new Date()); tl.add(new Document("at", new Date()).append("by", c.email()).append("text", "Closed")); }
            default -> throw OpsException.invalid("UNKNOWN_ACTION", "Unknown action.");
        }
        d.put("timeline", tl); int rev = d.getInteger("rev", 0); d.put("rev", rev + 1);
        if (store.mongo().replace(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org()).and("rev").is(rev)), d, INC).getModifiedCount() != 1) throw OpsException.conflict("ALREADY_CHANGED", "Someone else changed this. Reload and try again.");
        return OpsStore.view(d);
    }

    // ───────────── metrics ─────────────
    public Map<String, Object> metrics(OpsContext.Ctx c, String projectId) {
        Map<String, Integer> bugsBySev = new TreeMap<>(), openBySev = new TreeMap<>(); int bugs = 0, reopened = 0;
        for (Document i : store.list(c, ISS, Criteria.where("projectId").is(projectId).and("type").is("BUG"), null, 5000)) { bugs++; bugsBySev.merge(str(i.get("severity")), 1, Integer::sum); if (!Set.of("CLOSED", "VERIFIED", "WONTFIX", "DUPLICATE").contains(i.getString("status"))) openBySev.merge(str(i.get("severity")), 1, Integer::sum); if (docs(i.get("history")).stream().anyMatch(h -> "REOPENED".equals(h.getString("to")))) reopened++; }
        int pass = 0, fail = 0, other = 0; for (Document r : store.list(c, RUNS, Criteria.where("projectId").is(projectId).and("status").is("COMPLETED"), Sort.by(Sort.Direction.DESC, "completedAt"), 10)) for (Document x : docs(r.get("results"))) switch (x.getString("result")) { case "PASS" -> pass++; case "FAIL" -> fail++; default -> other++; }
        int velocity = 0, sprints = 0; for (Document s : store.list(c, SPR, Criteria.where("projectId").is(projectId).and("status").is("CLOSED"), Sort.by(Sort.Direction.DESC, "closedAt"), 5)) { sprints++; for (Document i : store.list(c, ISS, Criteria.where("sprintId").is(s.getString("_id")).and("status").is("DONE"), null, 2000)) velocity += i.getInteger("points", 0); }
        Map<String, Object> m = new LinkedHashMap<>(); m.put("bugs", bugs); m.put("bugsBySeverity", bugsBySev); m.put("openBugsBySeverity", openBySev); m.put("reopenedBugs", reopened);
        m.put("recentRunPassPercent", pass + fail + other == 0 ? null : BigDecimal.valueOf(pass * 100L).divide(BigDecimal.valueOf(pass + fail + other), 1, RoundingMode.HALF_UP)); m.put("averageVelocityLast5Sprints", sprints == 0 ? null : BigDecimal.valueOf(velocity).divide(BigDecimal.valueOf(sprints), 1, RoundingMode.HALF_UP));
        return m;
    }
}
