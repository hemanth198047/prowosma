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

/** HR-019: benefit plans, eligibility, enrolment with dependants, insurer roster and cost, renewals and claim tracking. */
class HrBenefitsApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_benefit_plans", "hr_benefit_enrolments", "hr_benefit_claims", "hr_benefit_active", "hr_leave_types", "hr_leave_requests", "hr_leave_balances", "hr_helpdesk", "hr_checklists", "hr_checklist_tasks", "workspace_configs"};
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

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        me = hire("Me", memberEmail, "\"employmentType\":\"FULL_TIME\"");
    }

    String plan(String extra) throws Exception {
        return owner(post(BASE + "/benefits/plans"), "{\"name\":\"Family health\",\"type\":\"HEALTH_INSURANCE\",\"provider\":\"Acme Insure\",\"policyNumber\":\"POL-77\",\"coverageAmount\":\"500000\",\"employeeMonthlyCost\":\"250.50\",\"employerMonthlyCost\":\"1234.50\",\"allowDependants\":true,\"maxDependants\":2" + (extra == null ? "" : "," + extra) + "}", 201).get("id").asText();
    }
    String enrolMe(String planId, String body) throws Exception { return member(post(BASE + "/benefits/plans/" + planId + "/enrol"), body, 201).get("id").asText(); }

    @Test void onlyHrManagesPlansAndEmployeesDoNotSeeCostsOrPolicyNumbers() throws Exception {
        assertThat(status(asMember(post(BASE + "/benefits/plans"), "{\"name\":\"x\",\"type\":\"MEAL\"}"))).isEqualTo(403);
        plan(null);
        JsonNode seen = member(get(BASE + "/benefits/plans"), null, 200);
        assertThat(seen).hasSize(1);
        assertThat(seen.toString()).doesNotContain("POL-77").doesNotContain("employerMonthlyCost").doesNotContain("1234.50");
        assertThat(seen.get(0).get("eligible").asBoolean()).isTrue();
        JsonNode hr = owner(get(BASE + "/benefits/plans"), null, 200);
        assertThat(hr.get(0).get("policyNumber").asText()).isEqualTo("POL-77");
        assertThat(hr.get(0).get("employerMonthlyCost").asText()).isEqualTo("1234.50");
        assertThat(hr.get(0).get("enrolled").asInt()).isZero();
    }

    @Test void planInputIsValidated() throws Exception {
        for (String bad : new String[]{"{\"name\":\"\",\"type\":\"MEAL\"}", "{\"name\":\"a\",\"type\":\"CAR\"}", "{\"name\":\"a\",\"type\":\"MEAL\",\"employeeMonthlyCost\":\"-1\"}",
                "{\"name\":\"a\",\"type\":\"MEAL\",\"employeeMonthlyCost\":\"1.234\"}", "{\"name\":\"a\",\"type\":\"MEAL\",\"enrolFrom\":\"2026-05-02\",\"enrolTo\":\"2026-05-01\"}",
                "{\"name\":\"a\",\"type\":\"MEAL\",\"policyStart\":\"2026-05-02\",\"renewalDate\":\"2026-05-02\"}", "{\"name\":\"a\",\"type\":\"MEAL\",\"currency\":\"rupee\"}"})
            assertThat(status(call(post(BASE + "/benefits/plans"), ownerToken(), workspaceId, bad))).as(bad).isEqualTo(400);
    }

    @Test void eligibilityByTypeServiceAndEnrolmentWindow() throws Exception {
        String contractOnly = plan("\"eligibleEmploymentTypes\":[\"CONTRACT\"]");
        assertThat(status(asMember(post(BASE + "/benefits/plans/" + contractOnly + "/enrol"), "{}"))).isEqualTo(409);
        assertThat(member(get(BASE + "/benefits/plans"), null, 200).get(0).get("eligible").asBoolean()).isFalse();
    }

    @Test void serviceLengthAndWindowStopEmployeesButNotHr() throws Exception {
        String longService = plan("\"minServiceMonths\":120");
        assertThat(status(asMember(post(BASE + "/benefits/plans/" + longService + "/enrol"), "{}"))).isEqualTo(409);
        assertThat(status(call(post(BASE + "/benefits/plans/" + longService + "/enrol"), ownerToken(), workspaceId, "{\"employeeId\":\"" + me + "\"}"))).as("eligibility applies to HR too").isEqualTo(409);

        String closed = plan("\"enrolFrom\":\"" + java.time.LocalDate.now().plusDays(10) + "\",\"enrolTo\":\"" + java.time.LocalDate.now().plusDays(20) + "\"");
        assertThat(status(asMember(post(BASE + "/benefits/plans/" + closed + "/enrol"), "{}"))).isEqualTo(409);
        JsonNode byHr = owner(post(BASE + "/benefits/plans/" + closed + "/enrol"), "{\"employeeId\":\"" + me + "\"}", 201);
        assertThat(byHr.get("status").asText()).isEqualTo("ACTIVE");
    }

    @Test void enrolmentWithDependantsIsLimitedAndOnePerPlan() throws Exception {
        String p = plan(null);
        assertThat(status(asMember(post(BASE + "/benefits/plans/" + p + "/enrol"), "{\"dependants\":[{\"name\":\"A\",\"relationship\":\"child\"},{\"name\":\"B\",\"relationship\":\"child\"},{\"name\":\"C\",\"relationship\":\"child\"}]}"))).as("above the maximum").isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/benefits/plans/" + p + "/enrol"), "{\"dependants\":[{\"name\":\"A\",\"relationship\":\"child\"},{\"name\":\"a\",\"relationship\":\"Child\"}]}"))).as("same person twice").isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/benefits/plans/" + p + "/enrol"), "{\"dependants\":[{\"name\":\"A\"}]}"))).as("no relationship").isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/benefits/plans/" + p + "/enrol"), "{\"startDate\":\"2026-01-01\"}"))).as("back-dating is HR's call").isEqualTo(400);
        String en = enrolMe(p, "{\"dependants\":[{\"name\":\"Kid\",\"relationship\":\"child\",\"dateOfBirth\":\"2018-03-04\"}]}");
        assertThat(status(asMember(post(BASE + "/benefits/plans/" + p + "/enrol"), "{}"))).isEqualTo(409);
        assertThat(member(get(BASE + "/benefits/plans"), null, 200).get(0).get("enrolmentId").asText()).isEqualTo(en);
        // ending frees the slot for a fresh enrolment
        assertThat(member(post(BASE + "/benefits/enrolments/" + en + "/end"), "{}", 200).get("status").asText()).isEqualTo("ENDED");
        assertThat(status(asMember(post(BASE + "/benefits/enrolments/" + en + "/end"), "{}"))).isEqualTo(409);
        enrolMe(p, "{}");
        // a plan that covers the employee only
        String solo = owner(post(BASE + "/benefits/plans"), "{\"name\":\"Meal card\",\"type\":\"MEAL\"}", 201).get("id").asText();
        assertThat(status(asMember(post(BASE + "/benefits/plans/" + solo + "/enrol"), "{\"dependants\":[{\"name\":\"A\",\"relationship\":\"child\"}]}"))).isEqualTo(400);
    }

    @Test void rosterAndCostUseExactAmountsAndShowDependantsToHrOnly() throws Exception {
        String p = plan(null);
        enrolMe(p, "{\"dependants\":[{\"name\":\"Kid\",\"relationship\":\"child\"}]}");
        String other = hire("Other", "other@corp.test", null);
        owner(post(BASE + "/benefits/plans/" + p + "/enrol"), "{\"employeeId\":\"" + other + "\"}", 201);
        JsonNode r = owner(get(BASE + "/benefits/plans/" + p + "/roster"), null, 200);
        assertThat(r.get("enrolled").asInt()).isEqualTo(2);
        assertThat(r.get("coveredLives").asInt()).isEqualTo(3);
        assertThat(r.get("monthlyEmployerCost").asText()).isEqualTo("2469.00");
        assertThat(r.get("monthlyEmployeeContribution").asText()).isEqualTo("501.00");
        assertThat(r.get("rows").toString()).contains("Kid (child");
        assertThat(status(asMember(get(BASE + "/benefits/plans/" + p + "/roster"), null))).isEqualTo(403);
        assertThat(status(asMember(get(BASE + "/benefits/enrolments?scope=all"), null))).isEqualTo(403);
        // each person sees only their own enrolment
        assertThat(member(get(BASE + "/benefits/enrolments"), null, 200)).hasSize(1);
        assertThat(owner(get(BASE + "/benefits/enrolments?scope=all&planId=" + p), null, 200)).hasSize(2);
        // an ended cover drops off the roster and the cost
        String en = member(get(BASE + "/benefits/enrolments"), null, 200).get(0).get("id").asText();
        member(post(BASE + "/benefits/enrolments/" + en + "/end"), "{}", 200);
        assertThat(owner(get(BASE + "/benefits/plans/" + p + "/roster"), null, 200).get("monthlyEmployerCost").asText()).isEqualTo("1234.50");
    }

    @Test void renewalsListsPlansDueSoonestFirstAndOnlyForHr() throws Exception {
        String t = java.time.LocalDate.now().toString();
        plan("\"policyStart\":\"" + java.time.LocalDate.now().minusMonths(11) + "\",\"renewalDate\":\"" + java.time.LocalDate.now().plusDays(20) + "\"");
        owner(post(BASE + "/benefits/plans"), "{\"name\":\"Life\",\"type\":\"LIFE_INSURANCE\",\"renewalDate\":\"" + java.time.LocalDate.now().plusDays(5) + "\"}", 201);
        owner(post(BASE + "/benefits/plans"), "{\"name\":\"Far\",\"type\":\"MEAL\",\"renewalDate\":\"" + java.time.LocalDate.now().plusDays(300) + "\"}", 201);
        JsonNode r = owner(get(BASE + "/benefits/renewals?days=60"), null, 200);
        assertThat(r).hasSize(2);
        assertThat(r.get(0).get("name").asText()).isEqualTo("Life");
        assertThat(r.get(0).get("daysLeft").asInt()).isEqualTo(5);
        assertThat(status(asMember(get(BASE + "/benefits/renewals"), null))).isEqualTo(403);
        assertThat(t).isNotBlank();
    }

    @Test void claimsAreCheckedAgainstTheCoverAndMoveForwardOnlyThroughHr() throws Exception {
        String p = plan(null);
        String en = enrolMe(p, "{\"dependants\":[{\"name\":\"Kid\",\"relationship\":\"child\"}]}");
        String today = java.time.LocalDate.now().toString();
        String base = "{\"enrolmentId\":\"" + en + "\",\"incidentDate\":\"" + today + "\",\"description\":\"Hospital stay\",";
        assertThat(status(asMember(post(BASE + "/benefits/claims"), base + "\"amount\":\"500001\"}"))).as("above cover").isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/benefits/claims"), base + "\"amount\":\"0\"}"))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/benefits/claims"), base + "\"amount\":\"10.555\"}"))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/benefits/claims"), base.replace(today, java.time.LocalDate.now().minusYears(1).toString()) + "\"amount\":\"100\"}"))).as("before cover started").isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/benefits/claims"), base.replace(today, java.time.LocalDate.now().plusDays(1).toString()) + "\"amount\":\"100\"}"))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/benefits/claims"), base + "\"amount\":\"100\",\"claimant\":\"Stranger\"}"))).as("not on the cover").isEqualTo(400);
        String id = member(post(BASE + "/benefits/claims"), base + "\"amount\":\"1500.75\",\"claimant\":\"Kid\"}", 201).get("id").asText();

        assertThat(member(get(BASE + "/benefits/claims"), null, 200)).hasSize(1);
        assertThat(status(asMember(post(BASE + "/benefits/claims/" + id + "/status"), "{\"status\":\"APPROVED\",\"approvedAmount\":\"1\"}"))).as("employees can't decide").isEqualTo(403);
        assertThat(status(call(post(BASE + "/benefits/claims/" + id + "/status"), ownerToken(), workspaceId, "{\"status\":\"SETTLED\"}"))).as("can't skip approval").isEqualTo(409);
        assertThat(status(call(post(BASE + "/benefits/claims/" + id + "/status"), ownerToken(), workspaceId, "{\"status\":\"APPROVED\"}"))).as("needs an amount").isEqualTo(400);
        assertThat(status(call(post(BASE + "/benefits/claims/" + id + "/status"), ownerToken(), workspaceId, "{\"status\":\"APPROVED\",\"approvedAmount\":\"1500.76\"}"))).as("more than claimed").isEqualTo(400);
        owner(post(BASE + "/benefits/claims/" + id + "/status"), "{\"status\":\"WITH_INSURER\"}", 200);
        JsonNode ok = owner(post(BASE + "/benefits/claims/" + id + "/status"), "{\"status\":\"APPROVED\",\"approvedAmount\":\"1200.50\",\"note\":\"Room limit\"}", 200);
        assertThat(ok.get("approvedAmount").asText()).isEqualTo("1200.50");
        assertThat(owner(post(BASE + "/benefits/claims/" + id + "/status"), "{\"status\":\"SETTLED\"}", 200).get("status").asText()).isEqualTo("SETTLED");
        assertThat(status(call(post(BASE + "/benefits/claims/" + id + "/status"), ownerToken(), workspaceId, "{\"status\":\"REJECTED\",\"note\":\"x\"}"))).as("settled is final").isEqualTo(409);
        assertThat(owner(get(BASE + "/benefits/claims?scope=all&status=SETTLED"), null, 200)).hasSize(1);
    }

    @Test void rejectionNeedsAReasonAndClaimsNeedAnInsurancePlan() throws Exception {
        String p = plan(null);
        String en = enrolMe(p, "{}");
        String id = member(post(BASE + "/benefits/claims"), "{\"enrolmentId\":\"" + en + "\",\"incidentDate\":\"" + java.time.LocalDate.now() + "\",\"description\":\"x\",\"amount\":\"10\"}", 201).get("id").asText();
        assertThat(status(call(post(BASE + "/benefits/claims/" + id + "/status"), ownerToken(), workspaceId, "{\"status\":\"REJECTED\"}"))).isEqualTo(400);
        assertThat(owner(post(BASE + "/benefits/claims/" + id + "/status"), "{\"status\":\"REJECTED\",\"note\":\"Not covered\"}", 200).get("status").asText()).isEqualTo("REJECTED");
        String meal = owner(post(BASE + "/benefits/plans"), "{\"name\":\"Meal\",\"type\":\"MEAL\"}", 201).get("id").asText();
        String mealEn = enrolMe(meal, "{}");
        assertThat(status(asMember(post(BASE + "/benefits/claims"), "{\"enrolmentId\":\"" + mealEn + "\",\"incidentDate\":\"" + java.time.LocalDate.now() + "\",\"description\":\"x\",\"amount\":\"10\"}"))).isEqualTo(400);
    }

    @Test void nobodyDecidesTheirOwnClaimAndOtherWorkspacesSeeNothing() throws Exception {
        String p = plan(null);
        owner(post(BASE + "/employees"), "{\"firstName\":\"Olive\",\"lastName\":\"O\",\"workEmail\":\"" + ownerEmail + "\",\"joinDate\":\"2026-01-05\"}", 201);
        String en = call(post(BASE + "/benefits/plans/" + p + "/enrol"), ownerToken(), workspaceId, "{}").getResponse().getContentAsString();
        String enId = om.readTree(en).get("id").asText();
        String claim = om.readTree(call(post(BASE + "/benefits/claims"), ownerToken(), workspaceId, "{\"enrolmentId\":\"" + enId + "\",\"incidentDate\":\"" + java.time.LocalDate.now() + "\",\"description\":\"x\",\"amount\":\"10\"}").getResponse().getContentAsString()).get("id").asText();
        assertThat(status(call(post(BASE + "/benefits/claims/" + claim + "/status"), ownerToken(), workspaceId, "{\"status\":\"WITH_INSURER\"}"))).isEqualTo(403);
        // another workspace can't touch this plan, enrolment or claim
        assertThat(status(call(post(BASE + "/benefits/plans/" + p + "/enrol"), otherOwnerToken(), otherWorkspaceId, "{}"))).isGreaterThanOrEqualTo(400);
        assertThat(status(call(post(BASE + "/benefits/enrolments/" + enId + "/end"), otherOwnerToken(), otherWorkspaceId, "{}"))).isGreaterThanOrEqualTo(400);
        assertThat(status(call(post(BASE + "/benefits/claims/" + claim + "/status"), otherOwnerToken(), otherWorkspaceId, "{\"status\":\"WITH_INSURER\"}"))).isGreaterThanOrEqualTo(400);
        assertThat(json(call(get(BASE + "/benefits/plans"), otherOwnerToken(), otherWorkspaceId, null)).toString()).doesNotContain("Family health");
        // and one employee cannot end another's cover
        assertThat(status(asMember(post(BASE + "/benefits/enrolments/" + enId + "/end"), "{}"))).isEqualTo(404);
    }
}
