package com.prowosma.backend.hr;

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

/** Succession planning through the API: HR-only, one entry per person per role, gaps flagged, nothing leaks across workspaces. */
class HrSuccessionApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    @Autowired ObjectMapper om;
    int seq;

    @BeforeEach void reset() { seq = 0; for (String c : new String[]{"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_successors", "workspace_configs"}) mongoTemplate.remove(new Query(), c); }

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(r.getResponse().getContentAsString()); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(expect);
        return r.getResponse().getContentAsString().isBlank() ? null : json(r);
    }
    String hire(String designationId) throws Exception {
        seq++;
        return owner(post(BASE + "/employees"), "{\"firstName\":\"P" + seq + "\",\"lastName\":\"Test\",\"workEmail\":\"p" + seq + "@corp.test\",\"joinDate\":\"2026-01-05\"" + (designationId == null ? "" : ",\"designationId\":\"" + designationId + "\"") + "}", 201).get("id").asText();
    }
    String role(String title) throws Exception { return owner(post(BASE + "/designations"), "{\"title\":\"" + title + "\"}", 201).get("id").asText(); }
    String body(String role, String emp, String readiness) { return "{\"designationId\":\"" + role + "\",\"employeeId\":\"" + emp + "\",\"readiness\":\"" + readiness + "\"}"; }

    @Test void successorsAreListedSoonestFirst_andARoleWithOneHolderAndNobodyNamedIsAGap() throws Exception {
        String cfo = role("CFO"), cto = role("CTO");
        hire(cfo); hire(cto);
        String a = hire(null), b = hire(null);
        owner(post(BASE + "/succession"), body(cfo, a, "WITHIN_2_YEARS"), 201);
        owner(post(BASE + "/succession"), body(cfo, b, "READY_NOW"), 201);
        JsonNode plan = owner(get(BASE + "/succession"), null, 200);
        assertThat(plan.get("roles")).hasSize(1);
        JsonNode s = plan.get("roles").get(0).get("successors");
        assertThat(s.get(0).get("readiness").asText()).isEqualTo("READY_NOW");
        assertThat(s.get(1).get("readiness").asText()).isEqualTo("WITHIN_2_YEARS");
        assertThat(plan.get("gaps")).hasSize(1);
        assertThat(plan.get("gaps").get(0).get("title").asText()).isEqualTo("CTO");
    }

    @Test void namingTheSamePersonAgainUpdatesTheEntry() throws Exception {
        String cfo = role("CFO"); String a = hire(null);
        owner(post(BASE + "/succession"), body(cfo, a, "LATER"), 201);
        owner(post(BASE + "/succession"), body(cfo, a, "READY_NOW"), 201);
        JsonNode s = owner(get(BASE + "/succession"), null, 200).get("roles").get(0).get("successors");
        assertThat(s).hasSize(1);
        assertThat(s.get(0).get("readiness").asText()).isEqualTo("READY_NOW");
    }

    @Test void aSuccessorWhoHasLeftNoLongerCountsAndTheRoleBecomesAGapAgain() throws Exception {
        String cfo = role("CFO"); hire(cfo); String a = hire(null);
        owner(post(BASE + "/succession"), body(cfo, a, "READY_NOW"), 201);
        assertThat(owner(get(BASE + "/succession"), null, 200).get("gaps")).isEmpty();
        mongoTemplate.updateFirst(Query.query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(a)), new org.springframework.data.mongodb.core.query.Update().set("status", "TERMINATED"), "hr_employees");
        JsonNode plan = owner(get(BASE + "/succession"), null, 200);
        assertThat(plan.get("roles")).isEmpty();
        assertThat(plan.get("gaps")).hasSize(1);
    }

    @Test void checksAreEnforced() throws Exception {
        String cfo = role("CFO"); String holder = hire(cfo); String a = hire(null);
        owner(post(BASE + "/succession"), body(cfo, holder, "READY_NOW"), 400);          // already in the role
        owner(post(BASE + "/succession"), body(cfo, a, "SOMEDAY"), 400);                  // unknown readiness
        owner(post(BASE + "/succession"), body(cfo, "missing", "READY_NOW"), 404);
        owner(post(BASE + "/succession"), body("missing", a, "READY_NOW"), 404);
        owner(post(BASE + "/succession"), "{\"designationId\":\"" + cfo + "\",\"employeeId\":\"" + a + "\",\"readiness\":\"LATER\",\"notes\":\"" + "x".repeat(501) + "\"}", 400);
    }

    @Test void onlyHrAdministratorsCanSeeOrChangeIt() throws Exception {
        String cfo = role("CFO"); String a = hire(null);
        assertThat(call(get(BASE + "/succession"), memberToken(), workspaceId, null).getResponse().getStatus()).isEqualTo(403);
        assertThat(call(post(BASE + "/succession"), memberToken(), workspaceId, body(cfo, a, "READY_NOW")).getResponse().getStatus()).isEqualTo(403);
    }

    @Test void removingAnEntryWorks_andAnotherWorkspaceSeesNothing() throws Exception {
        String cfo = role("CFO"); String a = hire(null);
        String id = owner(post(BASE + "/succession"), body(cfo, a, "READY_NOW"), 201).get("id").asText();
        MvcResult other = call(get(BASE + "/succession"), ownerToken(), otherWorkspaceId, null);
        assertThat(other.getResponse().getContentAsString()).doesNotContain("CFO");
        owner(delete(BASE + "/succession/" + id), null, 204);
        assertThat(owner(get(BASE + "/succession"), null, 200).get("roles")).isEmpty();
        owner(delete(BASE + "/succession/" + id), null, 404);
    }
}
