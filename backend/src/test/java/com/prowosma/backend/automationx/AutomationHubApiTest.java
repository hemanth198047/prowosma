package com.prowosma.backend.automationx;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** AUT-010: ready-made rules start switched off, copies start switched off, hourly limits are validated, monitoring counts failures, and rules never cross workspaces. */
class AutomationHubApiTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;
    static final String H = "/api/automation-hub";

    @BeforeEach void clean() { mongoTemplate.remove(new Query(), "automations"); }
    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(raw(r)); }
    int st(MvcResult r) { return r.getResponse().getStatus(); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        assertThat(st(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }

    @Test void templatesCreateSwitchedOffRulesAndCopiesAreIndependent() throws Exception {
        JsonNode list = owner(get(H + "/templates"), null, 200);
        assertThat(list).hasSize(4);
        assertThat(call(post(H + "/templates/nope/create"), ownerToken(), workspaceId, null).getResponse().getStatus()).isEqualTo(404);
        JsonNode a = owner(post(H + "/templates/high-priority-alert/create"), null, 201);
        assertThat(a.get("enabled").asBoolean()).as("a person looks it over before turning it on").isFalse();
        assertThat(a.get("triggerType").asText()).isEqualTo("TASK_CREATED");
        assertThat(a.get("conditions")).hasSize(1);
        JsonNode copy = owner(post(H + "/" + a.get("id").asText() + "/duplicate"), null, 201);
        assertThat(copy.get("name").asText()).startsWith("Copy of ");
        assertThat(copy.get("id").asText()).isNotEqualTo(a.get("id").asText());
        assertThat(copy.get("enabled").asBoolean()).isFalse();
        assertThat(copy.get("actions").get(0).get("type").asText()).isEqualTo("SEND_NOTIFICATION");
        JsonNode sched = owner(post(H + "/templates/weekly-reminder/create"), null, 201);
        assertThat(sched.get("triggerConfig").get("cronExpr").asText()).isEqualTo("0 9 * * MON");
    }

    @Test void limitsAreValidatedAndMonitoringListsEveryRuleWithItsFailures() throws Exception {
        String id = owner(post(H + "/templates/done-comment/create"), null, 201).get("id").asText();
        assertThat(st(call(put(H + "/" + id + "/limit"), ownerToken(), workspaceId, "{\"maxRunsPerHour\":0}"))).isEqualTo(400);
        assertThat(st(call(put(H + "/" + id + "/limit"), ownerToken(), workspaceId, "{\"maxRunsPerHour\":10001}"))).isEqualTo(400);
        assertThat(owner(put(H + "/" + id + "/limit"), "{\"maxRunsPerHour\":25}", 200).get("maxRunsPerHour").asInt()).isEqualTo(25);
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id)), new org.springframework.data.mongodb.core.query.Update().set("runCount", 3).set("failCount", 1), "automations");
        JsonNode an = owner(get(H + "/analytics"), null, 200);
        assertThat(an.get("totalRuns").asInt()).isEqualTo(3);
        assertThat(an.get("totalFailures").asInt()).isEqualTo(1);
        assertThat(an.get("rules").get(0).get("failurePercent").decimalValue()).isEqualByComparingTo("25.0");
    }

    @Test void anotherWorkspaceCannotCopyOrLimitOrSeeARule() throws Exception {
        String id = owner(post(H + "/templates/done-comment/create"), null, 201).get("id").asText();
        assertThat(st(call(post(H + "/" + id + "/duplicate"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(st(call(put(H + "/" + id + "/limit"), otherOwnerToken(), otherWorkspaceId, "{\"maxRunsPerHour\":5}"))).isEqualTo(404);
        assertThat(call(get(H + "/analytics"), otherOwnerToken(), otherWorkspaceId, null).getResponse().getContentAsString()).doesNotContain(id);
    }
}
