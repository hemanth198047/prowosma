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

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** HR-014: role requirements, per-person gap analysis and the company-wide shortfall summary. */
class HrCompetencyApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_skills", "hr_employee_skills", "hr_role_requirements", "hr_leave_types", "hr_leave_requests", "hr_leave_balances", "hr_helpdesk", "hr_checklists", "hr_checklist_tasks", "workspace_configs"};
    @Autowired ObjectMapper om;
    String me, report;

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(raw(r)); }
    int status(MvcResult r) { return r.getResponse().getStatus(); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    MvcResult asMember(MockHttpServletRequestBuilder b, String body) throws Exception { return call(b, memberToken(), workspaceId, body); }
    JsonNode member(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = asMember(b, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    MvcResult asReport(MockHttpServletRequestBuilder b, String body) throws Exception { return call(b, tokenFor("report@corp.test"), workspaceId, body); }
    String tokenFor(String email) { return jwtUtil.generateToken(email); }
    String hire(String first, String email, String extra) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2026-01-05\"" + (extra == null ? "" : "," + extra) + "}", 201).get("id").asText();
    }

    String role, java_, sql, cert;

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        role = owner(post(BASE + "/designations"), "{\"title\":\"Engineer\"}", 201).get("id").asText();
        java_ = owner(post(BASE + "/skills"), "{\"name\":\"Java\",\"kind\":\"SKILL\"}", 201).get("id").asText();
        sql = owner(post(BASE + "/skills"), "{\"name\":\"SQL\",\"kind\":\"SKILL\"}", 201).get("id").asText();
        cert = owner(post(BASE + "/skills"), "{\"name\":\"First aid\",\"kind\":\"CERTIFICATION\"}", 201).get("id").asText();
        me = hire("Me", memberEmail, "\"designationId\":\"" + role + "\"");
    }

    void need(String skill, int level) throws Exception { owner(put(BASE + "/competency/requirements"), "{\"designationId\":\"" + role + "\",\"skillId\":\"" + skill + "\",\"requiredLevel\":" + level + "}", 200); }
    void has(String emp, String skill, int level, String expires) throws Exception {
        owner(post(BASE + "/employees/" + emp + "/skills"), "{\"skillId\":\"" + skill + "\",\"level\":" + level + (expires == null ? "" : ",\"issuedOn\":\"2018-01-01\",\"expiresOn\":\"" + expires + "\"") + "}", 200);
    }
    JsonNode row(JsonNode gaps, String skill) { for (JsonNode r : gaps.get("rows")) if (r.get("skill").asText().equals(skill)) return r; return null; }

    @Test void onlyHrSetsRequirementsAndInputIsChecked() throws Exception {
        assertThat(status(asMember(put(BASE + "/competency/requirements"), "{\"designationId\":\"" + role + "\",\"skillId\":\"" + java_ + "\",\"requiredLevel\":3}"))).isEqualTo(403);
        for (String bad : new String[]{"{\"designationId\":\"" + role + "\",\"skillId\":\"" + java_ + "\",\"requiredLevel\":0}", "{\"designationId\":\"" + role + "\",\"skillId\":\"" + java_ + "\",\"requiredLevel\":6}",
                "{\"designationId\":\"" + role + "\",\"skillId\":\"nope\",\"requiredLevel\":3}", "{\"designationId\":\"nope\",\"skillId\":\"" + java_ + "\",\"requiredLevel\":3}", "{\"skillId\":\"" + java_ + "\",\"requiredLevel\":3}"})
            assertThat(status(call(put(BASE + "/competency/requirements"), ownerToken(), workspaceId, bad))).as(bad).isGreaterThanOrEqualTo(400);
        owner(put(BASE + "/skills/" + sql), "{\"name\":\"SQL\",\"active\":false}", 200);
        assertThat(status(call(put(BASE + "/competency/requirements"), ownerToken(), workspaceId, "{\"designationId\":\"" + role + "\",\"skillId\":\"" + sql + "\",\"requiredLevel\":2}"))).as("retired skill").isEqualTo(400);
    }

    @Test void oneRowPerRoleAndSkillAndItCanBeRemoved() throws Exception {
        need(java_, 2); need(java_, 4);
        JsonNode r = member(get(BASE + "/competency/requirements?designationId=" + role), null, 200);
        assertThat(r).hasSize(1);
        assertThat(r.get(0).get("requiredLevel").asInt()).isEqualTo(4);
        assertThat(status(asMember(delete(BASE + "/competency/requirements/" + r.get(0).get("id").asText()), null))).isEqualTo(403);
        owner(delete(BASE + "/competency/requirements/" + r.get(0).get("id").asText()), null, 204);
        assertThat(member(get(BASE + "/competency/requirements"), null, 200)).isEmpty();
        assertThat(status(call(delete(BASE + "/competency/requirements/nope"), ownerToken(), workspaceId, null))).isEqualTo(404);
    }

    @Test void gapsShowMetBelowMissingAndLapsedCertifications() throws Exception {
        need(java_, 4); need(sql, 3); need(cert, 1);
        String skillMissing = owner(post(BASE + "/skills"), "{\"name\":\"Go\",\"kind\":\"SKILL\"}", 201).get("id").asText();
        need(skillMissing, 2);
        has(me, java_, 4, null);          // met
        has(me, sql, 1, null);            // below by 2
        has(me, cert, 5, "2020-01-01");   // lapsed
        JsonNode g = member(get(BASE + "/employees/" + me + "/competency-gaps"), null, 200);
        assertThat(g.get("role").asText()).isEqualTo("Engineer");
        assertThat(row(g, "Java").get("status").asText()).isEqualTo("MET");
        assertThat(row(g, "SQL").get("status").asText()).isEqualTo("BELOW");
        assertThat(row(g, "SQL").get("gap").asInt()).isEqualTo(2);
        assertThat(row(g, "First aid").get("status").asText()).as("a lapsed certificate doesn't count however high the level").isEqualTo("EXPIRED");
        assertThat(row(g, "Go").get("status").asText()).isEqualTo("MISSING");
        assertThat(row(g, "Go").get("gap").asInt()).isEqualTo(2);
        assertThat(g.get("met").asInt()).isEqualTo(1);
        assertThat(g.get("coveragePercent").asDouble()).isEqualTo(25.0);
        // raising the level closes the gap
        has(me, sql, 3, null);
        assertThat(row(member(get(BASE + "/employees/" + me + "/competency-gaps"), null, 200), "SQL").get("status").asText()).isEqualTo("MET");
    }

    @Test void whoMayReadAPersonsGaps() throws Exception {
        need(java_, 3);
        String report = hire("Report", "report@corp.test", "\"designationId\":\"" + role + "\",\"managerId\":\"" + me + "\"");
        String stranger = hire("Stranger", "stranger@corp.test", "\"designationId\":\"" + role + "\"");
        assertThat(status(asMember(get(BASE + "/employees/" + report + "/competency-gaps"), null))).as("my report").isEqualTo(200);
        assertThat(status(asMember(get(BASE + "/employees/" + stranger + "/competency-gaps"), null))).as("not mine").isEqualTo(404);
        assertThat(status(call(get(BASE + "/employees/" + stranger + "/competency-gaps"), ownerToken(), workspaceId, null))).as("HR").isEqualTo(200);
        assertThat(status(call(get(BASE + "/employees/" + stranger + "/competency-gaps"), otherOwnerToken(), otherWorkspaceId, null))).isGreaterThanOrEqualTo(400);
    }

    @Test void aPersonWithoutARoleHasNothingToCompareAgainst() throws Exception {
        String none = hire("NoRole", "norole@corp.test", null);
        JsonNode g = owner(get(BASE + "/employees/" + none + "/competency-gaps"), null, 200);
        assertThat(g.get("rows")).isEmpty();
        assertThat(g.get("message").asText()).contains("no role");
    }

    @Test void theCompanySummaryCountsEachOutcomeAndRanksTheBiggestShortfalls() throws Exception {
        need(java_, 4); need(sql, 3);
        String two = hire("Two", "two@corp.test", "\"designationId\":\"" + role + "\"");
        String three = hire("Three", "three@corp.test", "\"designationId\":\"" + role + "\"");
        has(me, java_, 5, null); has(two, java_, 2, null); has(me, sql, 3, null); has(two, sql, 4, null);
        JsonNode s = owner(get(BASE + "/competency/summary"), null, 200);
        JsonNode jv = null; for (JsonNode r : s.get("rows")) if (r.get("skill").asText().equals("Java")) jv = r;
        assertThat(jv.get("people").asInt()).isEqualTo(3);
        assertThat(jv.get("met").asInt()).isEqualTo(1);
        assertThat(jv.get("below").asInt()).isEqualTo(1);
        assertThat(jv.get("missing").asInt()).isEqualTo(1);
        assertThat(s.get("biggestGaps").get(0).get("skill").asText()).isEqualTo("Java");   // two people short (one below, one missing); SQL has one
        assertThat(s.get("biggestGaps").get(0).get("peopleShort").asInt()).isEqualTo(2);
        assertThat(s.get("biggestGaps").get(1).get("skill").asText()).isEqualTo("SQL");
        assertThat(s.get("biggestGaps").get(1).get("peopleShort").asInt()).isEqualTo(1);
        assertThat(status(asMember(get(BASE + "/competency/summary"), null))).isEqualTo(403);
        assertThat(three).isNotBlank();
        // someone who has left is not counted
        owner(post(BASE + "/employees/" + three + "/terminate"), "{\"exitDate\":\"" + java.time.LocalDate.now() + "\",\"reason\":\"x\"}", 200);
        JsonNode after = owner(get(BASE + "/competency/summary"), null, 200);
        for (JsonNode r : after.get("rows")) if (r.get("skill").asText().equals("Java")) assertThat(r.get("people").asInt()).isEqualTo(2);
    }

    @Test void otherWorkspacesSeeNoRequirementsAndCannotChangeThem() throws Exception {
        need(java_, 3);
        assertThat(call(get(BASE + "/competency/requirements"), otherOwnerToken(), otherWorkspaceId, null).getResponse().getContentAsString()).doesNotContain("Engineer");
        assertThat(status(call(put(BASE + "/competency/requirements"), otherOwnerToken(), otherWorkspaceId, "{\"designationId\":\"" + role + "\",\"skillId\":\"" + java_ + "\",\"requiredLevel\":1}"))).isGreaterThanOrEqualTo(400);
        String id = member(get(BASE + "/competency/requirements"), null, 200).get(0).get("id").asText();
        assertThat(status(call(delete(BASE + "/competency/requirements/" + id), otherOwnerToken(), otherWorkspaceId, null))).isGreaterThanOrEqualTo(400);
        assertThat(member(get(BASE + "/competency/requirements"), null, 200)).hasSize(1);
    }
}
