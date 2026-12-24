package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** DEV-010: projects and issue keys, defect lifecycle with a different verifier, sprints, release readiness and override, test runs and traceability, secret refusal, incidents. */
class DevQaApiTest extends OpsApiTestBase {
    static final String Q = "/api/devqa";

    @BeforeEach void clean() {
        for (var n : mongoTemplate.getDb().listCollectionNames()) if (n.startsWith("dq_") || n.startsWith("devqa")) mongoTemplate.remove(new Query(), n);
    }
    String project() throws Exception { return owner(post(Q + "/projects"), "{\"key\":\"dq\",\"name\":\"Demo\"}", 201).get("id").asText(); }
    JsonNode issue(String pid, String type, String title, String extra) throws Exception {
        return owner(post(Q + "/issues"), "{\"projectId\":\"" + pid + "\",\"type\":\"" + type + "\",\"title\":\"" + title + "\"" + extra + "}", 201);
    }
    void move(String id, String... path) throws Exception { for (String to : path) owner(post(Q + "/issues/" + id + "/transition"), "{\"to\":\"" + to + "\",\"note\":\"done properly\"}", 200); }

    @Test void projectKeysAreValidatedIssuesAreNumberedAndSecretsAreRefused() throws Exception {
        owner(post(Q + "/projects"), "{\"key\":\"1x\",\"name\":\"Bad\"}", 400);
        member(post(Q + "/projects"), "{\"key\":\"mm\",\"name\":\"Bad\"}", 403);
        String pid = project();
        assertThat(owner(post(Q + "/projects"), "{\"key\":\"DQ\",\"name\":\"Again\"}", 409).get("code").asText()).isEqualTo("KEY_EXISTS");
        owner(post(Q + "/projects"), "{\"key\":\"HT\",\"name\":\"x\",\"repoUrl\":\"http://insecure.example\"}", 400);
        assertThat(issue(pid, "STORY", "First", "").get("key").asText()).isEqualTo("DQ-1");
        assertThat(issue(pid, "TASK", "Second", "").get("key").asText()).isEqualTo("DQ-2");
        owner(post(Q + "/issues"), "{\"projectId\":\"" + pid + "\",\"type\":\"BUG\",\"title\":\"No steps\"}", 400);
        assertThat(owner(post(Q + "/test-data"), "{\"name\":\"Users\",\"content\":\"user=a password: hunter2\"}", 400).get("code").asText()).isEqualTo("SECRET_IN_TEXT");
        owner(post(Q + "/test-data"), "{\"name\":\"Users\",\"content\":\"user=a name=Asha\"}", 201);
        assertThat(owner(post(Q + "/environments"), "{\"name\":\"Staging\",\"kind\":\"STAGING\",\"baseUrl\":\"https://staging.example\",\"notes\":\"api_key = abc\"}", 400).get("code").asText()).isEqualTo("SECRET_IN_TEXT");
        owner(post(Q + "/environments"), "{\"name\":\"Staging\",\"kind\":\"STAGING\",\"baseUrl\":\"https://staging.example\"}", 201);
        assertThat(as(otherOwnerToken(), otherWorkspaceId, get(Q + "/issues?projectId=" + pid), null, 200)).as("another workspace sees none of it").isEmpty();
    }

    @Test void aBugFollowsTheDefectLifecycleAndOnlySomeoneElseCanVerifyTheFix() throws Exception {
        String pid = project();
        String bug = issue(pid, "BUG", "Crash on save", ",\"steps\":\"Open, edit, save\",\"severity\":\"CRITICAL\"").get("id").asText();
        assertThat(owner(get(Q + "/issues/" + bug), null, 200).get("status").asText()).isEqualTo("NEW");
        assertThat(owner(post(Q + "/issues/" + bug + "/transition"), "{\"to\":\"FIXED\",\"note\":\"skipping steps\"}", 409).get("code").asText()).isEqualTo("WRONG_STEP");
        move(bug, "CONFIRMED", "IN_PROGRESS");
        assertThat(owner(post(Q + "/issues/" + bug + "/transition"), "{\"to\":\"FIXED\",\"note\":\"x\"}", 400).get("code").asText()).as("a fix needs a note").isEqualTo("NOTE_REQUIRED");
        move(bug, "FIXED");
        assertThat(owner(post(Q + "/issues/" + bug + "/transition"), "{\"to\":\"VERIFIED\",\"note\":\"looks fine\"}", 409).get("code").asText()).isEqualTo("OWN_FIX");
        assertThat(admin(post(Q + "/issues/" + bug + "/transition"), "{\"to\":\"VERIFIED\",\"note\":\"retested\"}", 200).get("status").asText()).isEqualTo("VERIFIED");
        assertThat(owner(get(Q + "/issues/" + bug), null, 200).get("history")).hasSize(4);
        owner(put(Q + "/issues/" + bug), "{\"commitUrl\":\"ftp://x\"}", 400);
        assertThat(owner(put(Q + "/issues/" + bug), "{\"commitUrl\":\"https://git.example/commit/1\"}", 200).get("commitUrls")).hasSize(1);
        assertThat(owner(get(Q + "/metrics?projectId=" + pid), null, 200).get("bugs").asInt()).isEqualTo(1);
    }

    @Test void oneSprintIsActiveAtATimeAndClosingReturnsUnfinishedWorkToTheBacklog() throws Exception {
        String pid = project();
        owner(post(Q + "/sprints"), "{\"projectId\":\"" + pid + "\",\"name\":\"S1\",\"startsOn\":\"2026-02-10\",\"endsOn\":\"2026-02-01\"}", 400);
        member(post(Q + "/sprints"), "{\"projectId\":\"" + pid + "\",\"name\":\"S1\",\"startsOn\":\"2026-02-01\",\"endsOn\":\"2026-02-14\"}", 403);
        String s1 = owner(post(Q + "/sprints"), "{\"projectId\":\"" + pid + "\",\"name\":\"S1\",\"startsOn\":\"2026-02-01\",\"endsOn\":\"2026-02-14\"}", 201).get("id").asText();
        String s2 = owner(post(Q + "/sprints"), "{\"projectId\":\"" + pid + "\",\"name\":\"S2\",\"startsOn\":\"2026-02-15\",\"endsOn\":\"2026-02-28\"}", 201).get("id").asText();
        owner(post(Q + "/sprints/" + s1 + "/close"), null, 409);
        owner(post(Q + "/sprints/" + s1 + "/start"), null, 200);
        assertThat(owner(post(Q + "/sprints/" + s2 + "/start"), null, 409).get("code").asText()).isEqualTo("SPRINT_ACTIVE");
        String done = issue(pid, "TASK", "Finished", ",\"points\":3").get("id").asText(), open = issue(pid, "TASK", "Unfinished", ",\"points\":5").get("id").asText();
        for (String i : new String[]{done, open}) owner(put(Q + "/issues/" + i), "{\"sprintId\":\"" + s1 + "\"}", 200);
        move(done, "TODO", "IN_PROGRESS", "IN_REVIEW", "DONE");
        JsonNode listed = owner(get(Q + "/sprints?projectId=" + pid), null, 200);
        for (JsonNode s : listed) if (s.get("id").asText().equals(s1)) { assertThat(s.get("points").asInt()).isEqualTo(8); assertThat(s.get("pointsDone").asInt()).isEqualTo(3); }
        owner(post(Q + "/sprints/" + s1 + "/close"), null, 200);
        assertThat(owner(get(Q + "/issues/" + open), null, 200).get("status").asText()).isEqualTo("BACKLOG");
        assertThat(owner(get(Q + "/issues/" + open), null, 200).get("sprintId").isNull()).isTrue();
        assertThat(owner(get(Q + "/issues/" + done), null, 200).get("status").asText()).isEqualTo("DONE");
        owner(put(Q + "/issues/" + open), "{\"sprintId\":\"" + s1 + "\"}", 400);
    }

    @Test void aReleaseIsReadyOnlyWhenWorkIsDoneAndTestedAndShippingAnywayNeedsAReason() throws Exception {
        String pid = project();
        String rel = owner(post(Q + "/releases"), "{\"projectId\":\"" + pid + "\",\"version\":\"1.0\"}", 201).get("id").asText();
        owner(post(Q + "/releases"), "{\"projectId\":\"" + pid + "\",\"version\":\"1.0\"}", 409);
        JsonNode story = issue(pid, "STORY", "Login", "");
        String sid = story.get("id").asText(), skey = story.get("key").asText();
        owner(put(Q + "/issues/" + sid), "{\"releaseId\":\"" + rel + "\"}", 200);
        JsonNode r0 = owner(get(Q + "/releases/" + rel + "/readiness"), null, 200);
        assertThat(r0.get("ready").asBoolean()).isFalse();
        assertThat(r0.toString()).contains("not finished");
        move(sid, "TODO", "IN_PROGRESS", "IN_REVIEW", "DONE");
        assertThat(owner(get(Q + "/releases/" + rel + "/readiness"), null, 200).toString()).as("done but untested").contains("no test case");
        String tc = owner(post(Q + "/cases"), "{\"projectId\":\"" + pid + "\",\"title\":\"Log in\",\"regression\":true,\"requirementKeys\":[\"" + skey + "\"],\"steps\":[{\"action\":\"Sign in\",\"expected\":\"Home\"}]}", 201).get("id").asText();
        owner(post(Q + "/cases"), "{\"projectId\":\"" + pid + "\",\"title\":\"Ghost\",\"requirementKeys\":[\"DQ-99\"],\"steps\":[{\"action\":\"x\"}]}", 400);
        assertThat(owner(get(Q + "/releases/" + rel + "/readiness"), null, 200).toString()).as("linked test never run").contains("never been run");
        assertThat(owner(post(Q + "/releases/" + rel + "/ship"), "{}", 409).get("code").asText()).isEqualTo("NOT_READY");
        String run = owner(post(Q + "/runs"), "{\"projectId\":\"" + pid + "\",\"name\":\"Regression\",\"regression\":true}", 201).get("id").asText();
        assertThat(owner(post(Q + "/runs/" + run + "/finish"), null, 409).get("code").asText()).isEqualTo("CASES_OPEN");
        assertThat(owner(post(Q + "/runs/" + run + "/results/" + tc), "{\"result\":\"FAIL\"}", 400).get("code").asText()).isEqualTo("NOTE_REQUIRED");
        owner(post(Q + "/runs/" + run + "/results/" + tc), "{\"result\":\"FAIL\",\"note\":\"Button missing\"}", 200);
        owner(post(Q + "/runs/" + run + "/finish"), null, 200);
        assertThat(owner(get(Q + "/traceability?projectId=" + pid), null, 200).get(0).get("coverage").asText()).isEqualTo("FAILING");
        assertThat(owner(get(Q + "/releases/" + rel + "/readiness"), null, 200).toString()).contains("last failed");
        owner(post(Q + "/runs/" + run + "/results/" + tc), "{\"result\":\"PASS\"}", 409);
        String run2 = owner(post(Q + "/runs"), "{\"projectId\":\"" + pid + "\",\"name\":\"Retest\",\"caseIds\":[\"" + tc + "\"]}", 201).get("id").asText();
        owner(post(Q + "/runs/" + run2 + "/results/" + tc), "{\"result\":\"PASS\"}", 200); owner(post(Q + "/runs/" + run2 + "/finish"), null, 200);
        assertThat(owner(get(Q + "/traceability?projectId=" + pid), null, 200).get(0).get("coverage").asText()).isEqualTo("PASSING");
        assertThat(owner(get(Q + "/releases/" + rel + "/readiness"), null, 200).get("ready").asBoolean()).isTrue();
        member(post(Q + "/releases/" + rel + "/ship"), "{}", 403);
        assertThat(owner(post(Q + "/releases/" + rel + "/ship"), "{}", 200).get("status").asText()).isEqualTo("RELEASED");
        owner(post(Q + "/releases/" + rel + "/ship"), "{}", 409);
        String rel2 = owner(post(Q + "/releases"), "{\"projectId\":\"" + pid + "\",\"version\":\"2.0\"}", 201).get("id").asText();
        String bug = issue(pid, "BUG", "Blocker", ",\"steps\":\"Do it\",\"severity\":\"BLOCKER\"").get("id").asText();
        owner(put(Q + "/issues/" + bug), "{\"releaseId\":\"" + rel2 + "\"}", 200);
        assertThat(owner(post(Q + "/releases/" + rel2 + "/ship"), "{\"override\":true,\"reason\":\"short\"}", 409).get("code").asText()).isEqualTo("NOT_READY");
        assertThat(owner(post(Q + "/releases/" + rel2 + "/ship"), "{\"override\":true,\"reason\":\"Customer-agreed hotfix window\"}", 200).get("status").asText()).isEqualTo("RELEASED");
    }

    @Test void anIncidentNeedsAResolutionAndRootCauseBeforeItCanBeClosedByAManager() throws Exception {
        String id = owner(post(Q + "/incidents"), "{\"title\":\"Checkout down\",\"severity\":\"SEV1\"}", 201).get("id").asText();
        assertThat(owner(get(Q + "/incidents"), null, 200).get(0).get("number").asText()).isEqualTo("INC-0001");
        owner(post(Q + "/incidents/" + id + "/postmortem"), "{\"actions\":[]}", 409);
        owner(post(Q + "/incidents/" + id + "/note"), "{\"text\":\"Paged the on-call\"}", 200);
        owner(post(Q + "/incidents/" + id + "/mitigate"), "{\"text\":\"Rolled back\"}", 200);
        owner(post(Q + "/incidents/" + id + "/mitigate"), "{\"text\":\"again\"}", 409);
        owner(post(Q + "/incidents/" + id + "/resolve"), "{\"text\":\"Fixed config\"}", 200);
        assertThat(member(post(Q + "/incidents/" + id + "/close"), "{}", 403)).isNotNull();
        assertThat(owner(post(Q + "/incidents/" + id + "/close"), "{}", 409).get("code").asText()).isEqualTo("RCA_REQUIRED");
        owner(post(Q + "/incidents/" + id + "/rca"), "{\"rootCause\":\"A bad config value shipped without review\"}", 200);
        assertThat(owner(post(Q + "/incidents/" + id + "/close"), "{}", 409).get("code").asText()).as("SEV1 needs a postmortem").isEqualTo("POSTMORTEM_REQUIRED");
        owner(post(Q + "/incidents/" + id + "/postmortem"), "{\"whatHappened\":\"Bad config\",\"actions\":[{\"action\":\"Add a config review\",\"owner\":\"ops@test.com\"}]}", 200);
        assertThat(owner(post(Q + "/incidents/" + id + "/close"), "{}", 200).get("status").asText()).isEqualTo("CLOSED");
        owner(post(Q + "/incidents/" + id + "/note"), "{\"text\":\"late\"}", 409);
        assertThat(owner(get(Q + "/incidents"), null, 200).get(0).get("timeline").size()).isGreaterThanOrEqualTo(4);
    }
}
