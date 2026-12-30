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
class HrSuccessionPlanningApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_skills", "hr_employee_skills", "hr_role_requirements", "hr_successors", "hr_talent_pools", "hr_headcount_plans", "pay_assignments", "pay_settings", "pay_admins", "workspace_configs"};
    @Autowired ObjectMapper om;
    String me;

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

    String lead, java_, sql, dep;

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        lead = owner(post(BASE + "/designations"), "{\"title\":\"Lead\"}", 201).get("id").asText();
        dep = owner(post(BASE + "/departments"), "{\"name\":\"Eng\"}", 201).get("id").asText();
        java_ = owner(post(BASE + "/skills"), "{\"name\":\"Java\",\"kind\":\"SKILL\"}", 201).get("id").asText();
        sql = owner(post(BASE + "/skills"), "{\"name\":\"SQL\",\"kind\":\"SKILL\"}", 201).get("id").asText();
        me = hire("Me", memberEmail, "\"departmentId\":\"" + dep + "\"");
    }
    void need(String skill, int level) throws Exception { owner(put(BASE + "/competency/requirements"), "{\"designationId\":\"" + lead + "\",\"skillId\":\"" + skill + "\",\"requiredLevel\":" + level + "}", 200); }
    void has(String emp, String skill, int level) throws Exception { owner(post(BASE + "/employees/" + emp + "/skills"), "{\"skillId\":\"" + skill + "\",\"level\":" + level + "}", 200); }

    @Test void suggestionsRankPeopleByHowManyRequirementsTheyMeet() throws Exception {
        need(java_, 4); need(sql, 3);
        String a = hire("Ann", "ann@corp.test", null), b = hire("Bob", "bob@corp.test", null), c = hire("Cy", "cy@corp.test", null), holder = hire("Hal", "hal@corp.test", "\"designationId\":\"" + lead + "\"");
        has(a, java_, 5); has(a, sql, 3); has(b, java_, 4); has(b, sql, 2); has(holder, java_, 5); has(holder, sql, 5);
        JsonNode r = owner(get(BASE + "/succession/suggestions?designationId=" + lead), null, 200);
        assertThat(r.get("required").asInt()).isEqualTo(2);
        JsonNode s = r.get("suggestions");
        assertThat(s).as("Cy meets nothing and Hal already holds the role").hasSize(2);
        assertThat(s.get(0).get("name").asText()).startsWith("Ann");
        assertThat(s.get(0).get("coveragePercent").decimalValue()).isEqualByComparingTo("100");
        assertThat(s.get(1).get("name").asText()).startsWith("Bob");
        assertThat(s.get(1).get("stillNeeds").get(0).asText()).contains("SQL");
        assertThat(s.get(1).get("alreadyNamed").asBoolean()).isFalse();
        owner(post(BASE + "/succession"), "{\"designationId\":\"" + lead + "\",\"employeeId\":\"" + b + "\",\"readiness\":\"LATER\"}", 201);
        assertThat(owner(get(BASE + "/succession/suggestions?designationId=" + lead), null, 200).get("suggestions").get(1).get("alreadyNamed").asBoolean()).isTrue();
        owner(post(BASE + "/employees/" + a + "/terminate"), "{\"exitDate\":\"2026-02-01\",\"reason\":\"x\"}", 200);
        JsonNode after = owner(get(BASE + "/succession/suggestions?designationId=" + lead), null, 200).get("suggestions");
        assertThat(after).as("a leaver is no longer suggested").hasSize(1);
        assertThat(after.get(0).get("name").asText()).startsWith("Bob");
    }

    @Test void aRoleWithoutRequirementsSaysSoAndAccessIsHrOnly() throws Exception {
        JsonNode r = owner(get(BASE + "/succession/suggestions?designationId=" + lead), null, 200);
        assertThat(r.get("suggestions")).isEmpty();
        assertThat(r.get("message").asText()).contains("no skill requirements");
        assertThat(status(asMember(get(BASE + "/succession/suggestions?designationId=" + lead), null))).isEqualTo(403);
        assertThat(status(call(get(BASE + "/succession/suggestions?designationId=" + lead), otherOwnerToken(), otherWorkspaceId, null))).isGreaterThanOrEqualTo(400);
        assertThat(status(call(get(BASE + "/succession/suggestions?designationId=nope"), ownerToken(), workspaceId, null))).isEqualTo(404);
    }

    @Test void talentPoolsCreateAddNoteRemoveAndStayConfidential() throws Exception {
        String a = hire("Ann", "ann@corp.test", null), b = hire("Bob", "bob@corp.test", null);
        JsonNode p = owner(post(BASE + "/talent-pools"), "{\"name\":\"High potential\",\"description\":\"Watch list\"}", 201);
        String id = p.get("id").asText();
        assertThat(status(call(post(BASE + "/talent-pools"), ownerToken(), workspaceId, "{\"name\":\"High potential\"}"))).as("name taken").isEqualTo(409);
        assertThat(status(call(post(BASE + "/talent-pools"), ownerToken(), workspaceId, "{\"name\":\"\"}"))).isEqualTo(400);
        owner(put(BASE + "/talent-pools/" + id + "/members"), "{\"employeeId\":\"" + a + "\",\"note\":\"strong\"}", 200);
        owner(put(BASE + "/talent-pools/" + id + "/members"), "{\"employeeId\":\"" + b + "\"}", 200);
        JsonNode again = owner(put(BASE + "/talent-pools/" + id + "/members"), "{\"employeeId\":\"" + a + "\",\"note\":\"stronger\"}", 200);
        assertThat(again.get("members")).as("no duplicate").hasSize(2);
        assertThat(again.get("members").get(0).get("note").asText()).isEqualTo("stronger");
        assertThat(status(call(put(BASE + "/talent-pools/" + id + "/members"), ownerToken(), workspaceId, "{\"employeeId\":\"nope\"}"))).isEqualTo(404);
        assertThat(status(asMember(get(BASE + "/talent-pools"), null))).isEqualTo(403);
        assertThat(status(asMember(put(BASE + "/talent-pools/" + id + "/members"), "{\"employeeId\":\"" + me + "\"}"))).isEqualTo(403);
        assertThat(raw(call(get(BASE + "/talent-pools"), otherOwnerToken(), otherWorkspaceId, null))).doesNotContain("High potential");
        assertThat(status(call(put(BASE + "/talent-pools/" + id + "/members"), otherOwnerToken(), otherWorkspaceId, "{\"employeeId\":\"" + a + "\"}"))).isGreaterThanOrEqualTo(400);
        // a leaver drops out of the view, and cannot be added
        owner(post(BASE + "/employees/" + b + "/terminate"), "{\"exitDate\":\"2026-02-01\",\"reason\":\"x\"}", 200);
        assertThat(owner(get(BASE + "/talent-pools"), null, 200).get(0).get("members")).hasSize(1);
        assertThat(status(call(put(BASE + "/talent-pools/" + id + "/members"), ownerToken(), workspaceId, "{\"employeeId\":\"" + b + "\"}"))).isEqualTo(400);
        JsonNode left = owner(delete(BASE + "/talent-pools/" + id + "/members/" + a), null, 200);
        assertThat(left.get("members")).isEmpty();
        owner(delete(BASE + "/talent-pools/" + id), null, 204);
        assertThat(owner(get(BASE + "/talent-pools"), null, 200)).isEmpty();
    }

    @Test void aPoolHoldsAtMostOneHundredPeopleEvenUnderTheConditionalUpdate() throws Exception {
        String id = owner(post(BASE + "/talent-pools"), "{\"name\":\"Big\"}", 201).get("id").asText();
        java.util.List<org.bson.Document> members = new java.util.ArrayList<>();
        for (int i = 0; i < 100; i++) members.add(new org.bson.Document("employeeId", "ghost" + i));
        mongoTemplate.getCollection("hr_talent_pools").updateOne(new org.bson.Document("_id", id), new org.bson.Document("$set", new org.bson.Document("members", members)));
        MvcResult r = call(put(BASE + "/talent-pools/" + id + "/members"), ownerToken(), workspaceId, "{\"employeeId\":\"" + me + "\"}");
        assertThat(status(r)).isEqualTo(409);
        assertThat(raw(r)).contains("POOL_FULL");
    }

    @Test void headcountBudgetIsCheckedAndOnlyPayrollAdministratorsSeeTheBasicRunRate() throws Exception {
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"INR\",\"requireExceptionApproval\":false}", 200);
        owner(post(BASE + "/payroll/employees/" + me + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"30000.00\",\"items\":[]}", 201);
        hire("NoPay", "np@corp.test", "\"departmentId\":\"" + dep + "\"");
        int y = java.time.LocalDate.now().getYear();
        for (String bad : new String[]{"\"annualBudget\":\"-1\",\"budgetCurrency\":\"INR\"", "\"annualBudget\":\"abc\",\"budgetCurrency\":\"INR\"", "\"annualBudget\":\"100.123\",\"budgetCurrency\":\"INR\"", "\"annualBudget\":\"100\""})
            assertThat(status(call(put(BASE + "/headcount-plans"), ownerToken(), workspaceId, "{\"departmentId\":\"" + dep + "\",\"year\":" + y + ",\"plannedHeads\":3," + bad + "}"))).as(bad).isEqualTo(400);
        JsonNode p = owner(put(BASE + "/headcount-plans"), "{\"departmentId\":\"" + dep + "\",\"year\":" + y + ",\"plannedHeads\":3,\"annualBudget\":\"1000000.00\",\"budgetCurrency\":\"inr\"}", 200);
        assertThat(p.get("annualBudget").decimalValue()).isEqualByComparingTo("1000000");
        assertThat(p.get("budgetCurrency").asText()).isEqualTo("INR");
        assertThat(p.get("basicRunRate").decimalValue()).as("one priced person, 30,000 x 12").isEqualByComparingTo("360000");
        assertThat(p.get("unpricedPeople").asInt()).isEqualTo(1);
        assertThat(p.get("budgetLeftAfterBasic").decimalValue()).isEqualByComparingTo("640000");
        // changing the heads alone keeps the budget
        JsonNode kept = owner(put(BASE + "/headcount-plans"), "{\"departmentId\":\"" + dep + "\",\"year\":" + y + ",\"plannedHeads\":4}", 200);
        assertThat(kept.get("annualBudget").decimalValue()).isEqualByComparingTo("1000000");
        // an HR administrator who is not a payroll administrator sees the budget but no pay
        mongoTemplate.getCollection("hr_member_roles").insertOne(new org.bson.Document("_id", "r1").append("organizationId", workspaceId).append("email", memberEmail.toLowerCase()).append("role", "HR_ADMIN"));
        MvcResult hrOnly = asMember(get(BASE + "/headcount-plans?year=" + y), null);
        assertThat(status(hrOnly)).isEqualTo(200);
        assertThat(raw(hrOnly)).contains("1000000").doesNotContain("basicRunRate").doesNotContain("360000").doesNotContain("budgetLeftAfterBasic");
        JsonNode cleared = owner(put(BASE + "/headcount-plans"), "{\"departmentId\":\"" + dep + "\",\"year\":" + y + ",\"plannedHeads\":4,\"annualBudget\":null}", 200);
        assertThat(cleared.get("annualBudget").isNull()).isTrue();
    }

    @Test void headcountPlansStillLoadWhenPayrollHasNoCurrencyYetAndANoteSurvivesABudgetSave() throws Exception {
        int y = java.time.LocalDate.now().getYear();
        owner(put(BASE + "/headcount-plans"), "{\"departmentId\":\"" + dep + "\",\"year\":" + y + ",\"plannedHeads\":3,\"note\":\"hiring freeze in Q3\"}", 200);
        JsonNode plans = owner(get(BASE + "/headcount-plans?year=" + y), null, 200);
        assertThat(plans.get(0).has("basicRunRate")).isFalse();
        JsonNode saved = owner(put(BASE + "/headcount-plans"), "{\"departmentId\":\"" + dep + "\",\"year\":" + y + ",\"plannedHeads\":3,\"annualBudget\":\"500\",\"budgetCurrency\":\"USD\"}", 200);
        assertThat(saved.get("note").asText()).isEqualTo("hiring freeze in Q3");
    }

    @Test void peopleWhoLeftDoNotCountTowardsTheSizeOfAPool() throws Exception {
        String a = hire("Ann", "ann@corp.test", null), b = hire("Bob", "bob@corp.test", null);
        String id = owner(post(BASE + "/talent-pools"), "{\"name\":\"P\"}", 201).get("id").asText();
        owner(put(BASE + "/talent-pools/" + id + "/members"), "{\"employeeId\":\"" + b + "\"}", 200);
        owner(post(BASE + "/employees/" + b + "/terminate"), "{\"exitDate\":\"2026-02-01\",\"reason\":\"x\"}", 200);
        owner(put(BASE + "/talent-pools/" + id + "/members"), "{\"employeeId\":\"" + a + "\"}", 200);
        org.bson.Document raw = mongoTemplate.getCollection("hr_talent_pools").find(new org.bson.Document("_id", id)).first();
        assertThat(raw.getList("members", org.bson.Document.class)).hasSize(1);
    }
}
