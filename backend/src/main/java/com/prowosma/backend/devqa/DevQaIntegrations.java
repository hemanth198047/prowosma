package com.prowosma.backend.devqa;

import com.prowosma.backend.automationx.vault.OutboundHttp;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * DEV-010: the two connections the module was missing, both read-only and both going through existing safeguards.
 * (1) GitHub Actions: a project is linked to one repository and to a destination an administrator already approved under Automation connections
 * (host, path prefix, GET, and a vault secret for the token); "Sync builds" reads the latest workflow runs and records them as builds. Nothing is written to
 * GitHub, nothing is triggered, nothing is deployed, and the token never passes through this code except inside the destination call.
 * (2) Playwright: a person (or a pipeline step) pastes the JSON report of a run and the results are applied to the matching test cases of an open run.
 * Prowosma does not start a browser or a runner.
 */
@Service
public class DevQaIntegrations {
    static final String LINKS = "dq_ci_links";
    static final Pattern REPO = Pattern.compile("[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}");
    static final Pattern SHA = Pattern.compile("[0-9a-fA-F]{7,64}");
    static final int MAX_RUNS = 30, MAX_SPECS = 5000;
    private final OpsStore store;
    private final ObjectMapper json = new ObjectMapper();
    @Autowired(required = false) private OutboundHttp http;

    public DevQaIntegrations(OpsStore store) { this.store = store; }

    // ───────────── link a project to a repository ─────────────
    public Map<String, Object> link(OpsContext.Ctx c, String projectId) {
        store.get(c, DevQaService.PROJ, projectId, "project");
        List<Document> l = store.list(c, LINKS, Criteria.where("projectId").is(projectId), null, 1);
        Map<String, Object> m = new LinkedHashMap<>();
        if (l.isEmpty()) { m.put("linked", false); m.put("note", "No CI connection yet. An administrator first approves api.github.com (GET, path /repos) with a token under Automation connections; then link the repository here."); return m; }
        m.putAll(OpsStore.view(l.get(0))); m.put("linked", true); return m;
    }

    public Map<String, Object> saveLink(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        Document p = store.get(c, DevQaService.PROJ, text(b, "projectId", 80, true), "project");
        String provider = oneOf(b, "provider", Set.of("GITHUB"), "GITHUB");
        String repo = text(b, "repo", 201, true);
        if (!REPO.matcher(repo).matches() || repo.contains("..")) throw OpsException.invalid("INVALID_REPO", "The repository is written owner/name, for example acme/shop.");
        String dest = text(b, "destinationId", 80, true);
        try { http().checkAction(c.org(), Map.of("destinationId", dest, "method", "GET", "path", runsPath(repo))); }
        catch (IllegalArgumentException e) { throw OpsException.invalid("DESTINATION_NOT_APPROVED", e.getMessage()); }
        store.mongo().remove(Query.query(Criteria.where("organizationId").is(c.org()).and("projectId").is(p.getString("_id"))), LINKS);
        Document d = new Document("projectId", p.getString("_id")).append("provider", provider).append("repo", repo).append("destinationId", dest).append("mode", "READ_ONLY").append("linkedBy", c.email());
        store.insert(c, LINKS, d);
        return OpsStore.view(d);
    }

    public void unlink(OpsContext.Ctx c, String projectId) {
        c.requireManager();
        store.get(c, DevQaService.PROJ, projectId, "project");
        store.mongo().remove(Query.query(Criteria.where("organizationId").is(c.org()).and("projectId").is(projectId)), LINKS);
    }

    static String runsPath(String repo) { return "/repos/" + repo + "/actions/runs"; }
    private OutboundHttp http() { if (http == null) throw OpsException.conflict("CI_UNAVAILABLE", "Outbound connections are not available on this server."); return http; }

    // ───────────── sync builds ─────────────
    public Map<String, Object> syncBuilds(OpsContext.Ctx c, String projectId) {
        c.requireManager();
        store.get(c, DevQaService.PROJ, projectId, "project");
        List<Document> l = store.list(c, LINKS, Criteria.where("projectId").is(projectId), null, 1);
        if (l.isEmpty()) throw OpsException.conflict("NO_CI_LINK", "Link the project to a repository first.");
        Document link = l.get(0);
        OutboundHttp.Reply reply;
        try { reply = http().fetch(c.org(), link.getString("destinationId"), runsPath(link.getString("repo"))); }
        catch (IllegalArgumentException | IllegalStateException e) { throw OpsException.conflict("CI_UNAVAILABLE", e.getMessage()); }
        JsonNode root;
        try { root = json.readTree(reply.body()); } catch (Exception e) { throw OpsException.conflict("CI_BAD_ANSWER", "The answer from the repository host was not understood."); }
        JsonNode runs = root.path("workflow_runs");
        if (!runs.isArray()) throw OpsException.conflict("CI_BAD_ANSWER", "The answer from the repository host had no workflow runs.");
        int created = 0, updated = 0, skipped = 0, seen = 0;
        for (JsonNode r : runs) {
            if (seen++ >= MAX_RUNS) break;
            long id = r.path("id").asLong(0);
            String status = mapStatus(r.path("status").asText(""), r.path("conclusion").asText(""));
            if (id <= 0 || status == null) { skipped++; continue; }
            String ext = "github:" + link.getString("repo") + ":" + id;
            String sha = r.path("head_sha").asText(""), shortSha = SHA.matcher(sha).matches() ? sha.substring(0, Math.min(12, sha.length())) : null;
            String url = r.path("html_url").asText(""); if (!url.startsWith("https://github.com/") || url.length() > 300 || url.contains(" ")) url = null;
            String name = clip(r.path("name").asText("Workflow run"), 100), branch = clip(r.path("head_branch").asText(""), 100);
            Query q = Query.query(Criteria.where("organizationId").is(c.org()).and("projectId").is(projectId).and("externalId").is(ext));
            if (store.mongo().exists(q, DevQaService.BUILDS)) {
                store.mongo().updateFirst(q, new Update().set("status", status).set("syncedAt", new Date()), DevQaService.BUILDS); updated++;
            } else {
                Document d = new Document("projectId", projectId).append("name", name.isBlank() ? "Workflow run" : name).append("branch", branch.isBlank() ? null : branch).append("commit", shortSha).append("status", status).append("url", url).append("source", "GITHUB_ACTIONS").append("externalId", ext).append("recordedBy", c.email()).append("syncedAt", new Date());
                store.insert(c, DevQaService.BUILDS, d); created++;
            }
        }
        store.mongo().updateFirst(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(link.getString("_id"))), new Update().set("lastSyncAt", new Date()).set("lastSyncBy", c.email()), LINKS);
        Map<String, Object> out = new LinkedHashMap<>(); out.put("created", created); out.put("updated", updated); out.put("skipped", skipped); out.put("note", "Read-only: nothing was changed at the repository host."); return out;
    }

    /** queued/in_progress → RUNNING; completed → PASSED or FAILED; inconclusive endings (cancelled, skipped, neutral, stale, action required) are not recorded as either. */
    static String mapStatus(String status, String conclusion) {
        switch (status) {
            case "queued", "in_progress", "waiting", "requested", "pending": return "RUNNING";
            case "completed": return switch (conclusion) { case "success" -> "PASSED"; case "failure", "timed_out", "startup_failure" -> "FAILED"; default -> null; };
            default: return null;
        }
    }
    private static String clip(String s, int n) { s = s == null ? "" : s.trim(); return s.length() > n ? s.substring(0, n) : s; }

    // ───────────── Playwright report import ─────────────
    public Map<String, Object> importPlaywright(OpsContext.Ctx c, String runId, Map<String, Object> b) {
        Document run = store.get(c, DevQaService.RUNS, runId, "run");
        if (!"RUNNING".equals(run.getString("status"))) throw OpsException.conflict("NOT_OPEN", "The run is closed.");
        Object rep = b.get("report");
        JsonNode root;
        try { root = rep instanceof String s ? json.readTree(s) : json.valueToTree(rep); } catch (Exception e) { throw OpsException.invalid("BAD_REPORT", "That is not a JSON report."); }
        if (root == null || !root.path("suites").isArray()) throw OpsException.invalid("BAD_REPORT", "This does not look like a Playwright JSON report (it has no suites).");
        List<Document> cases = store.list(c, DevQaService.CASES, Criteria.where("projectId").is(run.getString("projectId")), null, 3000);
        Map<String, Document> byKey = new HashMap<>(), byTitle = new HashMap<>(), byRef = new HashMap<>();
        for (Document k : cases) { byKey.put(k.getString("key").toUpperCase(Locale.ROOT), k); byTitle.put(k.getString("title").trim().toLowerCase(Locale.ROOT), k); if (k.getString("automationRef") != null && !k.getString("automationRef").isBlank()) byRef.put(k.getString("automationRef").trim().toLowerCase(Locale.ROOT), k); }
        Set<String> inRun = new HashSet<>(); for (Object o : run.getList("results", Document.class)) inRun.add(((Document) o).getString("caseId"));
        List<Spec> specs = new ArrayList<>(); collect(root.path("suites"), "", specs);
        if (specs.size() > MAX_SPECS) throw OpsException.invalid("TOO_MANY_SPECS", "The report has more than " + MAX_SPECS + " tests.");
        Map<String, Object> out = new LinkedHashMap<>(); List<String> unmatched = new ArrayList<>(), notInRun = new ArrayList<>(); int pass = 0, fail = 0, skip = 0;
        for (Spec s : specs) {
            Document k = byRef.get((s.path + " > " + s.title).toLowerCase(Locale.ROOT));
            if (k == null) k = byRef.get(s.title.toLowerCase(Locale.ROOT));
            if (k == null) { String full = (s.path + " > " + s.title).toLowerCase(Locale.ROOT); for (Map.Entry<String, Document> e : byRef.entrySet()) if (full.endsWith(" > " + e.getKey())) { k = e.getValue(); break; } }
            if (k == null) { java.util.regex.Matcher m = Pattern.compile("\\bTC-\\d+\\b", Pattern.CASE_INSENSITIVE).matcher(s.title); if (m.find()) k = byKey.get(m.group().toUpperCase(Locale.ROOT)); }
            if (k == null) k = byTitle.get(s.title.trim().toLowerCase(Locale.ROOT));
            if (k == null) { unmatched.add(clip(s.title, 120)); continue; }
            if (!inRun.contains(k.getString("_id"))) { notInRun.add(k.getString("key")); continue; }
            String result = s.skipped ? "SKIPPED" : s.ok ? "PASS" : "FAIL";
            String note = result.equals("FAIL") ? clip("Playwright: " + (s.error.isBlank() ? "the test failed" : s.error), 900) : "Imported from a Playwright report";
            if (result.equals("FAIL") && note.length() < 5) note = "Playwright failure";
            store.mongo().updateFirst(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(runId).and("status").is("RUNNING").and("results.caseId").is(k.getString("_id"))), new Update().set("results.$.result", result).set("results.$.note", note).set("results.$.by", c.email() + " (Playwright import)").set("results.$.at", new Date()), DevQaService.RUNS);
            switch (result) { case "PASS" -> pass++; case "FAIL" -> fail++; default -> skip++; }
        }
        out.put("pass", pass); out.put("fail", fail); out.put("skipped", skip); out.put("unmatched", unmatched.subList(0, Math.min(50, unmatched.size()))); out.put("notInThisRun", notInRun.subList(0, Math.min(50, notInRun.size())));
        out.put("note", "Results were applied to matching cases only. Prowosma did not run any browser test.");
        return out;
    }

    record Spec(String path, String title, boolean ok, boolean skipped, String error) {}

    private void collect(JsonNode suites, String prefix, List<Spec> out) {
        for (JsonNode s : suites) {
            String here = s.path("title").asText(""); String path = prefix.isEmpty() ? here : here.isEmpty() ? prefix : prefix + " > " + here;
            for (JsonNode sp : s.path("specs")) {
                if (out.size() > MAX_SPECS) return;
                boolean any = false, allSkipped = true, failed = false; String err = "";
                for (JsonNode t : sp.path("tests")) for (JsonNode r : t.path("results")) {
                    any = true; String st = r.path("status").asText("");
                    if (!"skipped".equals(st)) allSkipped = false;
                    if (!st.equals("passed") && !st.equals("skipped")) { failed = true; if (err.isEmpty()) err = r.path("error").path("message").asText(r.path("error").asText("")); }
                }
                if (!any) { allSkipped = true; for (JsonNode t : sp.path("tests")) if ("skipped".equals(t.path("status").asText(""))) any = true; }
                boolean ok = sp.has("ok") ? sp.path("ok").asBoolean(!failed) && !failed : !failed;
                out.add(new Spec(path, sp.path("title").asText(""), ok, allSkipped && any && !failed, err.replaceAll("\\u001B\\[[;\\d]*m", "").replaceAll("\\s+", " ").trim()));
            }
            collect(s.path("suites"), path, out);
        }
    }
}
