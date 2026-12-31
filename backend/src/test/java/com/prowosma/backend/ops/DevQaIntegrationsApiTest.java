package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.prowosma.backend.automationx.vault.OutboundHttp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.InetAddress;
import java.io.ByteArrayInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** DEV-010: read-only GitHub Actions sync through an approved destination, and Playwright report import. DNS and the network are fakes; nothing leaves the machine. */
@TestPropertySource(properties = "security.field-encryption-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
class DevQaIntegrationsApiTest extends OpsApiTestBase {
    static final String Q = "/api/devqa", V = "/api/automation-vault", TOKEN = "ghp_fake_token_for_tests_123456";
    @MockitoBean OutboundHttp.Dns dns;
    @MockitoBean OutboundHttp.Transport transport;

    @BeforeEach void clean() throws Exception {
        for (var n : mongoTemplate.getDb().listCollectionNames()) if (n.startsWith("dq_") || n.startsWith("devqa") || n.startsWith("automation_")) mongoTemplate.remove(new Query(), n);
        reset(dns, transport);
        when(dns.resolve("api.github.com")).thenReturn(new InetAddress[]{InetAddress.getByAddress("api.github.com", new byte[]{(byte) 140, (byte) 82, 112, 5})});
    }

    String project() throws Exception { return owner(post(Q + "/projects"), "{\"key\":\"SH\",\"name\":\"Shop\"}", 201).get("id").asText(); }
    String destination(boolean withGet) throws Exception {
        String d = owner(post(V + "/destinations"), "{\"name\":\"GitHub API\",\"url\":\"https://api.github.com/repos\",\"methods\":[\"" + (withGet ? "GET" : "POST") + "\"]}", 201).get("id").asText();
        String s = owner(post(V + "/secrets"), "{\"name\":\"GitHub read token\",\"value\":\"" + TOKEN + "\",\"allowedDestinationIds\":[\"" + d + "\"]}", 201).get("id").asText();
        owner(put(V + "/destinations/" + d), "{\"secretId\":\"" + s + "\",\"authType\":\"BEARER\"}", 200);
        return d;
    }
    static String runs(String... items) { return "{\"total_count\":" + items.length + ",\"workflow_runs\":[" + String.join(",", items) + "]}"; }
    static String run(long id, String status, String conclusion, String sha) {
        return "{\"id\":" + id + ",\"name\":\"CI\",\"head_branch\":\"main\",\"head_sha\":\"" + sha + "\",\"status\":\"" + status + "\",\"conclusion\":" + (conclusion == null ? "null" : "\"" + conclusion + "\"") + ",\"html_url\":\"https://github.com/acme/shop/actions/runs/" + id + "\"}";
    }

    @Test void aProjectIsLinkedToARepositoryOnlyThroughAnApprovedDestination() throws Exception {
        String pid = project();
        assertThat(owner(get(Q + "/projects/" + pid + "/ci"), null, 200).get("linked").asBoolean()).isFalse();
        assertThat(code(owner(put(Q + "/ci"), "{\"projectId\":\"" + pid + "\",\"repo\":\"acme/shop\",\"destinationId\":\"nope\"}", 400))).isEqualTo("DESTINATION_NOT_APPROVED");
        String noGet = destination(false);
        assertThat(code(owner(put(Q + "/ci"), "{\"projectId\":\"" + pid + "\",\"repo\":\"acme/shop\",\"destinationId\":\"" + noGet + "\"}", 400))).as("the destination must allow GET").isEqualTo("DESTINATION_NOT_APPROVED");
        mongoTemplate.remove(new Query(), "automation_destinations"); mongoTemplate.remove(new Query(), "automation_secrets");
        String d = destination(true);
        for (String bad : new String[]{"acme", "acme/shop/x", "../etc/passwd", "acme/sh op", "a%2Fb/c", "acme/.."})
            assertThat(code(owner(put(Q + "/ci"), "{\"projectId\":\"" + pid + "\",\"repo\":\"" + bad + "\",\"destinationId\":\"" + d + "\"}", 400))).as(bad).isEqualTo("INVALID_REPO");
        member(put(Q + "/ci"), "{\"projectId\":\"" + pid + "\",\"repo\":\"acme/shop\",\"destinationId\":\"" + d + "\"}", 403);
        JsonNode l = owner(put(Q + "/ci"), "{\"projectId\":\"" + pid + "\",\"repo\":\"acme/shop\",\"destinationId\":\"" + d + "\"}", 200);
        assertThat(l.get("mode").asText()).isEqualTo("READ_ONLY");
        assertThat(owner(get(Q + "/projects/" + pid + "/ci"), null, 200).get("repo").asText()).isEqualTo("acme/shop");
        owner(put(Q + "/ci"), "{\"projectId\":\"" + pid + "\",\"repo\":\"acme/other\",\"destinationId\":\"" + d + "\"}", 200);
        assertThat(mongoTemplate.getCollection("dq_ci_links").countDocuments()).as("one link per project").isEqualTo(1);
        owner(delete(Q + "/projects/" + pid + "/ci"), null, 204);
        assertThat(owner(get(Q + "/projects/" + pid + "/ci"), null, 200).get("linked").asBoolean()).isFalse();
    }

    @Test void syncRecordsRunsAsBuildsOnceAndUpdatesThemLaterWithoutWritingAnythingToGitHub() throws Exception {
        String pid = project(), d = destination(true);
        owner(post(Q + "/projects/" + pid + "/ci/sync"), null, 409);
        owner(put(Q + "/ci"), "{\"projectId\":\"" + pid + "\",\"repo\":\"acme/shop\",\"destinationId\":\"" + d + "\"}", 200);
        when(transport.get(any())).thenReturn(new OutboundHttp.Reply(200, runs(run(101, "completed", "success", "abcdef1234567890"), run(102, "in_progress", null, "1234567abcdef"), run(103, "completed", "failure", "deadbeefcafe"), run(104, "completed", "cancelled", "aaaaaaaaaaaa"), run(105, "completed", "skipped", "bbbbbbbbbbbb"))));
        member(post(Q + "/projects/" + pid + "/ci/sync"), null, 403);
        JsonNode r = owner(post(Q + "/projects/" + pid + "/ci/sync"), null, 200);
        assertThat(r.get("created").asInt()).isEqualTo(3); assertThat(r.get("skipped").asInt()).as("cancelled and skipped are not recorded as pass or fail").isEqualTo(2);
        JsonNode builds = owner(get(Q + "/builds?projectId=" + pid), null, 200);
        assertThat(builds).hasSize(3);
        java.util.Map<String, String> st = new java.util.HashMap<>(); builds.forEach(b -> st.put(b.get("url").asText().replaceAll(".*/", ""), b.get("status").asText()));
        assertThat(st).containsEntry("101", "PASSED").containsEntry("102", "RUNNING").containsEntry("103", "FAILED");
        assertThat(builds.get(0).get("source").asText()).isEqualTo("GITHUB_ACTIONS");
        // the call was a GET to the fixed path, with the token only as a bearer header
        var cap = org.mockito.ArgumentCaptor.forClass(OutboundHttp.Request.class); verify(transport).get(cap.capture());
        assertThat(cap.getValue().method()).isEqualTo("GET"); assertThat(cap.getValue().path()).isEqualTo("/repos/acme/shop/actions/runs"); assertThat(cap.getValue().headers().get("Authorization")).isEqualTo("Bearer " + TOKEN);
        verify(transport, never()).send(any());
        // the running one finishes: the same record is updated, nothing is duplicated
        when(transport.get(any())).thenReturn(new OutboundHttp.Reply(200, runs(run(102, "completed", "success", "1234567abcdef"), run(101, "completed", "success", "abcdef1234567890"))));
        JsonNode r2 = owner(post(Q + "/projects/" + pid + "/ci/sync"), null, 200);
        assertThat(r2.get("created").asInt()).isZero(); assertThat(r2.get("updated").asInt()).isEqualTo(2);
        assertThat(owner(get(Q + "/builds?projectId=" + pid), null, 200)).hasSize(3);
        assertThat(mongoTemplate.getCollection("dq_builds").countDocuments(new org.bson.Document("status", "RUNNING"))).isZero();
        assertThat(owner(get(Q + "/projects/" + pid + "/ci"), null, 200).has("lastSyncAt")).isTrue();
        assertThat(owner(get(Q + "/projects/" + pid + "/ci"), null, 200).toString()).doesNotContain(TOKEN);
    }

    @Test void aFailingOrOddAnswerFromTheHostIsReportedWithoutLeakingTheToken() throws Exception {
        String pid = project(), d = destination(true);
        owner(put(Q + "/ci"), "{\"projectId\":\"" + pid + "\",\"repo\":\"acme/shop\",\"destinationId\":\"" + d + "\"}", 200);
        when(transport.get(any())).thenReturn(new OutboundHttp.Reply(401, "{\"message\":\"Bad credentials\"}"));
        JsonNode a = owner(post(Q + "/projects/" + pid + "/ci/sync"), null, 409);
        assertThat(code(a)).isEqualTo("CI_UNAVAILABLE"); assertThat(a.toString()).doesNotContain(TOKEN).contains("401");
        when(transport.get(any())).thenReturn(new OutboundHttp.Reply(302, ""));
        assertThat(owner(post(Q + "/projects/" + pid + "/ci/sync"), null, 409).get("message").asText()).contains("redirect");
        when(transport.get(any())).thenReturn(new OutboundHttp.Reply(200, "<html>nope</html>"));
        assertThat(code(owner(post(Q + "/projects/" + pid + "/ci/sync"), null, 409))).isEqualTo("CI_BAD_ANSWER");
        when(transport.get(any())).thenReturn(new OutboundHttp.Reply(200, "{\"workflow_runs\":\"x\"}"));
        assertThat(code(owner(post(Q + "/projects/" + pid + "/ci/sync"), null, 409))).isEqualTo("CI_BAD_ANSWER");
        when(transport.get(any())).thenThrow(new java.io.IOException("secret detail " + TOKEN));
        JsonNode io = owner(post(Q + "/projects/" + pid + "/ci/sync"), null, 409);
        assertThat(io.toString()).doesNotContain(TOKEN).contains("could not connect");
        // a host that resolves to an internal address is blocked
        when(dns.resolve("api.github.com")).thenReturn(new InetAddress[]{InetAddress.getByAddress("api.github.com", new byte[]{10, 0, 0, 5})});
        assertThat(owner(post(Q + "/projects/" + pid + "/ci/sync"), null, 409).get("message").asText()).contains("private or internal");
        // switching the destination off stops syncing
        when(dns.resolve("api.github.com")).thenReturn(new InetAddress[]{InetAddress.getByAddress("api.github.com", new byte[]{(byte) 140, (byte) 82, 112, 5})});
        owner(put(V + "/destinations/" + d), "{\"enabled\":false}", 200);
        assertThat(owner(post(Q + "/projects/" + pid + "/ci/sync"), null, 409).get("message").asText()).contains("switched off");
    }

    @Test void anotherWorkspacesProjectCannotBeLinkedOrSynced() throws Exception {
        String pid = project(), d = destination(true);
        as(otherOwnerToken(), otherWorkspaceId, put(Q + "/ci"), "{\"projectId\":\"" + pid + "\",\"repo\":\"acme/shop\",\"destinationId\":\"" + d + "\"}", 404);
        as(otherOwnerToken(), otherWorkspaceId, post(Q + "/projects/" + pid + "/ci/sync"), null, 404);
    }

    // ───────── Playwright ─────────
    String report(String specs) { return "{\"config\":{},\"suites\":[{\"title\":\"checkout.spec.ts\",\"specs\":[" + specs + "],\"suites\":[{\"title\":\"cart\",\"specs\":[" + spec("adds an item", "passed", "") + "]}]}]}"; }
    static String spec(String title, String status, String err) {
        return "{\"title\":\"" + title + "\",\"ok\":" + status.equals("passed") + ",\"tests\":[{\"status\":\"" + (status.equals("passed") ? "expected" : status.equals("skipped") ? "skipped" : "unexpected") + "\",\"results\":[{\"status\":\"" + status + "\"" + (err.isEmpty() ? "" : ",\"error\":{\"message\":\"" + err + "\"}") + "}]}]}";
    }
    String testCase(String pid, String title, String ref) throws Exception {
        return owner(post(Q + "/cases"), "{\"projectId\":\"" + pid + "\",\"title\":\"" + title + "\",\"automated\":true" + (ref == null ? "" : ",\"automationRef\":\"" + ref + "\"") + ",\"steps\":[{\"action\":\"do it\"}]}", 201).get("id").asText();
    }

    @Test void aPlaywrightReportIsAppliedToMatchingCasesOfAnOpenRunOnly() throws Exception {
        String pid = project();
        String c1 = testCase(pid, "User can pay by card", null), c2 = testCase(pid, "Other title", "checkout.spec.ts > rejects an expired card"), c3 = testCase(pid, "Cart works", "cart > adds an item"), c4 = testCase(pid, "Not in run", null), c5 = testCase(pid, "Skipped one", null);
        String run = owner(post(Q + "/runs"), "{\"projectId\":\"" + pid + "\",\"name\":\"Nightly\",\"caseIds\":[\"" + c1 + "\",\"" + c2 + "\",\"" + c3 + "\",\"" + c5 + "\"]}", 201).get("id").asText();
        String specs = spec("User can pay by card", "passed", "") + "," + spec("rejects an expired card", "failed", "Expected 402 but got 200") + "," + spec("brand new test", "passed", "") + "," + spec("Not in run", "passed", "") + "," + spec("Skipped one", "skipped", "");
        member(post(Q + "/runs/" + run + "/import/playwright"), "{\"report\":" + report(specs) + "}", 200);   // any module user may import results into a run
        JsonNode r = owner(post(Q + "/runs/" + run + "/import/playwright"), "{\"report\":" + report(specs) + "}", 200);
        assertThat(r.get("pass").asInt()).as("the card payment and the nested cart test, matched by the end of its path").isEqualTo(2);
        JsonNode runs = owner(get(Q + "/runs?projectId=" + pid), null, 200);
        assertThat(runs.get(0).toString()).contains("PASS", "FAIL", "SKIPPED");
        assertThat(r.get("unmatched").toString()).contains("brand new test");
        assertThat(r.get("notInThisRun").toString()).contains("TC-4");
        assertThat(r.get("note").asText()).contains("did not run any browser");
        // the failure note carries the error text; the run can then be finished
        var res = mongoTemplate.findOne(Query.query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(run)), org.bson.Document.class, "dq_runs").getList("results", org.bson.Document.class);
        assertThat(res).anySatisfy(x -> { assertThat(x.getString("result")).isEqualTo("FAIL"); assertThat(x.getString("note")).contains("Expected 402 but got 200"); assertThat(x.getString("by")).contains("Playwright import"); });
        assertThat(res).noneMatch(x -> "NOT_RUN".equals(x.getString("result")));
        // bad input, closed runs and other workspaces
        assertThat(code(owner(post(Q + "/runs/" + run + "/import/playwright"), "{\"report\":\"not json\"}", 400))).isEqualTo("BAD_REPORT");
        assertThat(code(owner(post(Q + "/runs/" + run + "/import/playwright"), "{\"report\":{\"foo\":1}}", 400))).isEqualTo("BAD_REPORT");
        as(otherOwnerToken(), otherWorkspaceId, post(Q + "/runs/" + run + "/import/playwright"), "{\"report\":" + report(specs) + "}", 404);
        owner(post(Q + "/runs/" + run + "/finish"), null, 200);
        assertThat(code(owner(post(Q + "/runs/" + run + "/import/playwright"), "{\"report\":" + report(specs) + "}", 409))).isEqualTo("NOT_OPEN");
    }

    @Test void aReportCanBeMatchedByCaseKeyInTheTestTitle() throws Exception {
        String pid = project(); String c = testCase(pid, "Whatever", null);
        String run = owner(post(Q + "/runs"), "{\"projectId\":\"" + pid + "\",\"name\":\"R\",\"caseIds\":[\"" + c + "\"]}", 201).get("id").asText();
        JsonNode r = owner(post(Q + "/runs/" + run + "/import/playwright"), "{\"report\":\"" + report(spec("TC-1 pays", "failed", "boom")).replace("\"", "\\\"") + "\"}", 200);
        assertThat(r.get("fail").asInt()).isEqualTo(1);
    }
}
