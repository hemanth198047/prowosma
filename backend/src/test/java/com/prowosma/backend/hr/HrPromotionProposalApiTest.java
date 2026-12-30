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

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** HR-012: proposed role changes approved by HR, applied on their date, with an optional pay revision for payroll administrators. */
class HrPromotionProposalApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"pay_grades", "pay_structures", "pay_changes", "hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_leave_types", "hr_leave_balances", "hr_leave_requests", "hr_holidays", "pay_components", "pay_assignments", "pay_settings", "pay_admins", "pay_runs", "pay_slips", "pay_adjustments", "pay_loans", "pay_loan_instalments", "pay_settlements", "pay_claims", "hr_promotions", "hr_promotion_proposals", "hr_promotion_open", "workspace_configs"};
    @Autowired ObjectMapper om;
    String me, boss, dep, des, des2;
    static final String M = "2025-03";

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
    String hire(String first, String email, String joinDate) throws Exception { return hire(first, email, joinDate, ""); }
    String hire(String first, String email, String joinDate, String extra) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"" + joinDate + "\"" + extra + "}", 201).get("id").asText();
    }
    MvcResult asBoss(MockHttpServletRequestBuilder b, String body) throws Exception { return asMember(b, body); }
    String propose(String emp, String json) throws Exception { MvcResult r = asBoss(post(BASE + "/employees/" + emp + "/promotion-proposals"), json); assertThat(status(r)).as(raw(r)).isEqualTo(201); return json(r).get("id").asText(); }
    String today() { return java.time.LocalDate.now().toString(); }
    JsonNode emp(String id) throws Exception { return owner(get(BASE + "/employees/" + id), null, 200); }

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        dep = owner(post(BASE + "/departments"), "{\"name\":\"Eng\"}", 201).get("id").asText();
        des = owner(post(BASE + "/designations"), "{\"title\":\"Engineer\"}", 201).get("id").asText();
        des2 = owner(post(BASE + "/designations"), "{\"title\":\"Senior Engineer\"}", 201).get("id").asText();
        boss = hire("Boss", memberEmail, "2020-01-05");
        me = hire("Me", "me@corp.test", "2020-01-05", ",\"managerId\":\"" + boss + "\",\"designationId\":\"" + des + "\"");
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"INR\",\"requireExceptionApproval\":false}", 200);
    }

    @Test void aManagerProposesAndNothingChangesUntilHrApproves() throws Exception {
        String id = propose(me, "{\"kind\":\"PROMOTION\",\"designationId\":\"" + des2 + "\",\"reason\":\"Strong year\"}");
        assertThat(emp(me).get("designationId").asText()).isEqualTo(des);
        assertThat(json(asBoss(get(BASE + "/promotion-proposals"), null))).hasSize(1);
        assertThat(owner(get(BASE + "/promotion-proposals?status=PROPOSED"), null, 200)).hasSize(1);
        assertThat(status(asBoss(post(BASE + "/promotion-proposals/" + id + "/approve"), "{}"))).as("a manager can't approve").isEqualTo(403);
        JsonNode done = owner(post(BASE + "/promotion-proposals/" + id + "/approve"), "{\"note\":\"Agreed\"}", 200);
        assertThat(done.get("status").asText()).as("dated today: applied at once").isEqualTo("APPLIED");
        assertThat(emp(me).get("designationId").asText()).isEqualTo(des2);
        assertThat(owner(get(BASE + "/employees/" + me + "/promotions"), null, 200)).hasSize(1);
        owner(post(BASE + "/promotion-proposals/" + id + "/approve"), "{}", 409);
    }

    @Test void onlyPeopleAboveMayProposeAndNotForThemselves() throws Exception {
        String peer = hire("Peer", "peer@corp.test", "2020-01-05");
        assertThat(status(asBoss(post(BASE + "/employees/" + peer + "/promotion-proposals"), "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\"}"))).as("not their report").isEqualTo(404);
        assertThat(status(asBoss(post(BASE + "/employees/" + boss + "/promotion-proposals"), "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\"}"))).as("a manager is not above themselves").isEqualTo(404);
        String ownerEmp = hire("Owner", ownerEmail, "2020-01-05");
        assertThat(status(call(post(BASE + "/employees/" + ownerEmp + "/promotion-proposals"), ownerToken(), workspaceId, "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\"}"))).as("HR can't propose for themselves").isEqualTo(403);
        String top = hire("Top", "top@corp.test", "2020-01-05");
        owner(put(BASE + "/employees/" + boss), "{\"managerId\":\"" + top + "\"}", 200);
        assertThat(status(asBoss(post(BASE + "/employees/" + top + "/promotion-proposals"), "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\"}"))).as("a report can't propose for the boss above").isEqualTo(404);
    }

    @Test void theProposalIsValidated() throws Exception {
        String[] bad = { "{\"reason\":\"x\"}", "{\"designationId\":\"" + des + "\",\"reason\":\"x\"}", "{\"designationId\":\"nope\",\"reason\":\"x\"}", "{\"departmentId\":\"nope\",\"reason\":\"x\"}",
            "{\"managerId\":\"" + me + "\",\"reason\":\"x\"}", "{\"managerId\":\"nope\",\"reason\":\"x\"}", "{\"designationId\":\"" + des2 + "\"}", "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\",\"kind\":\"DEMOTION\"}",
            "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\",\"effectiveDate\":\"2000-01-01\"}", "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\",\"effectiveDate\":\"2999-01-01\"}" };
        for (String b : bad) assertThat(status(asBoss(post(BASE + "/employees/" + me + "/promotion-proposals"), b))).as(b).isEqualTo(400);
    }

    @Test void oneOpenProposalPerPersonUntilItIsDecidedOrWithdrawn() throws Exception {
        String id = propose(me, "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\"}");
        assertThat(raw(asBoss(post(BASE + "/employees/" + me + "/promotion-proposals"), "{\"departmentId\":\"" + dep + "\",\"reason\":\"y\"}"))).contains("ALREADY_PROPOSED");
        assertThat(json(asBoss(post(BASE + "/promotion-proposals/" + id + "/withdraw"), null)).get("status").asText()).isEqualTo("WITHDRAWN");
        propose(me, "{\"departmentId\":\"" + dep + "\",\"reason\":\"y\"}");
    }

    @Test void decliningNeedsAReasonAndFreesThePerson() throws Exception {
        String id = propose(me, "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\"}");
        owner(post(BASE + "/promotion-proposals/" + id + "/reject"), "{}", 400);
        assertThat(owner(post(BASE + "/promotion-proposals/" + id + "/reject"), "{\"note\":\"Not yet\"}", 200).get("status").asText()).isEqualTo("REJECTED");
        assertThat(emp(me).get("designationId").asText()).isEqualTo(des);
        owner(post(BASE + "/promotion-proposals/" + id + "/approve"), "{}", 409);
        propose(me, "{\"designationId\":\"" + des2 + "\",\"reason\":\"again\"}");
    }

    @Test void theProposerAndTheSubjectCannotDecide() throws Exception {
        String ownerEmp = hire("Owner", ownerEmail, "2020-01-05", ",\"managerId\":\"" + boss + "\"");
        String mine = json(call(post(BASE + "/employees/" + me + "/promotion-proposals"), ownerToken(), workspaceId, "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\"}")).get("id").asText();
        assertThat(raw(call(post(BASE + "/promotion-proposals/" + mine + "/approve"), ownerToken(), workspaceId, "{}"))).as("proposer").contains("you proposed");
        String about = propose(ownerEmp, "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\"}");
        assertThat(raw(call(post(BASE + "/promotion-proposals/" + about + "/approve"), ownerToken(), workspaceId, "{}"))).as("subject").contains("about yourself");
        assertThat(emp(ownerEmp).get("designationId").isNull()).isTrue();
    }

    @Test void aFutureDatedChangeWaitsAndIsAppliedOnceByTheRun() throws Exception {
        String later = java.time.LocalDate.now().plusDays(10).toString();
        String id = propose(me, "{\"designationId\":\"" + des2 + "\",\"reason\":\"Next quarter\",\"effectiveDate\":\"" + later + "\"}");
        assertThat(owner(post(BASE + "/promotion-proposals/" + id + "/approve"), "{}", 200).get("status").asText()).isEqualTo("APPROVED");
        assertThat(emp(me).get("designationId").asText()).isEqualTo(des);
        assertThat(owner(post(BASE + "/promotion-proposals/apply-due"), null, 200).get("applied").asInt()).as("not due").isEqualTo(0);
        // the date comes: move it back, as the clock cannot be moved here
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id)), new org.springframework.data.mongodb.core.query.Update().set("effectiveDate", today()), "hr_promotion_proposals");
        assertThat(status(asMember(post(BASE + "/promotion-proposals/apply-due"), null))).isEqualTo(403);
        assertThat(owner(post(BASE + "/promotion-proposals/apply-due"), null, 200).get("applied").asInt()).isEqualTo(1);
        assertThat(emp(me).get("designationId").asText()).isEqualTo(des2);
        assertThat(owner(post(BASE + "/promotion-proposals/apply-due"), null, 200).get("applied").asInt()).as("only once").isEqualTo(0);
        assertThat(owner(get(BASE + "/employees/" + me + "/promotions"), null, 200)).hasSize(1);
    }

    @Test void aChangeThatCannotBeAppliedIsMarkedFailedWithTheReason() throws Exception {
        String later = java.time.LocalDate.now().plusDays(10).toString();
        String id = propose(me, "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\",\"effectiveDate\":\"" + later + "\"}");
        owner(post(BASE + "/promotion-proposals/" + id + "/approve"), "{}", 200);
        owner(post(BASE + "/employees/" + me + "/terminate"), "{\"exitDate\":\"" + today() + "\",\"reason\":\"left\"}", 200);
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id)), new org.springframework.data.mongodb.core.query.Update().set("effectiveDate", today()), "hr_promotion_proposals");
        assertThat(owner(post(BASE + "/promotion-proposals/apply-due"), null, 200).get("failed").asInt()).isEqualTo(1);
        JsonNode p = owner(get(BASE + "/promotion-proposals?status=FAILED"), null, 200).get(0);
        assertThat(p.get("failure").asText()).contains("left");
    }

    @Test void approvalCanCarryANewBasicThatOnlyPayrollAdministratorsSeeAndItBecomesANewPayVersion() throws Exception {
        owner(post(BASE + "/payroll/employees/" + me + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"30000.00\",\"items\":[]}", 201);
        String id = propose(me, "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\"}");
        assertThat(raw(call(post(BASE + "/promotion-proposals/" + id + "/approve"), ownerToken(), workspaceId, "{\"newMonthlyBasic\":\"36000.00\"}"))).contains("INVALID_MONTH");
        assertThat(status(call(post(BASE + "/promotion-proposals/" + id + "/approve"), ownerToken(), workspaceId, "{\"newMonthlyBasic\":\"-5\",\"payEffectiveMonth\":\"2025-04\"}"))).isEqualTo(400);
        assertThat(owner(get(BASE + "/promotion-proposals?status=PROPOSED"), null, 200)).hasSize(1);
        assertThat(emp(me).get("designationId").asText()).isEqualTo(des);
        JsonNode r = owner(post(BASE + "/promotion-proposals/" + id + "/approve"), "{\"newMonthlyBasic\":\"36000.00\",\"payEffectiveMonth\":\"2025-04\"}", 200);
        assertThat(r.get("status").asText()).isEqualTo("APPLIED");
        assertThat(r.get("payNote").asText()).contains("2025-04");
        JsonNode versions = owner(get(BASE + "/payroll/employees/" + me + "/assignments"), null, 200);
        assertThat(versions).hasSize(2);
        assertThat(versions.get(0).get("monthlyBasic").decimalValue()).isEqualByComparingTo("36000.00");
        assertThat(versions.get(1).get("monthlyBasic").decimalValue()).as("history is untouched").isEqualByComparingTo("30000.00");
        // the proposer never sees the amount
        JsonNode seen = json(asBoss(get(BASE + "/promotion-proposals"), null)).get(0);
        assertThat(seen.get("hasPayRevision").asBoolean()).isTrue();
        assertThat(seen.has("newMonthlyBasic")).isFalse();
        assertThat(raw(asBoss(get(BASE + "/promotion-proposals"), null))).doesNotContain("36000");
    }

    @Test void anHrAdministratorWhoIsNotAPayrollAdministratorCannotApplyAChangeThatCarriesPay() throws Exception {
        owner(post(BASE + "/payroll/employees/" + me + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"30000.00\",\"items\":[]}", 201);
        String later = java.time.LocalDate.now().plusDays(10).toString();
        String id = propose(me, "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\",\"effectiveDate\":\"" + later + "\"}");
        owner(post(BASE + "/promotion-proposals/" + id + "/approve"), "{\"newMonthlyBasic\":\"36000.00\",\"payEffectiveMonth\":\"2025-04\"}", 200);
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id)), new org.springframework.data.mongodb.core.query.Update().set("effectiveDate", today()), "hr_promotion_proposals");
        org.bson.Document role = new org.bson.Document("_id", "r1").append("organizationId", workspaceId).append("email", memberEmail.toLowerCase()).append("role", "HR_ADMIN");
        mongoTemplate.getCollection("hr_member_roles").insertOne(role);
        JsonNode hrOnly = json(asMember(post(BASE + "/promotion-proposals/apply-due"), null));
        assertThat(hrOnly.get("applied").asInt()).isEqualTo(0);
        assertThat(hrOnly.get("skippedNeedingPayrollAdmin").asInt()).isEqualTo(1);
        assertThat(emp(me).get("designationId").asText()).as("the role change waits with the pay").isEqualTo(des);
        assertThat(owner(get(BASE + "/promotion-proposals?status=APPROVED"), null, 200)).hasSize(1);
        assertThat(owner(post(BASE + "/promotion-proposals/apply-due"), null, 200).get("applied").asInt()).isEqualTo(1);
        assertThat(owner(get(BASE + "/payroll/employees/" + me + "/assignments"), null, 200)).hasSize(2);
    }

    @Test void aLockedPayMonthRefusesTheApprovalBeforeAnythingChanges() throws Exception {
        owner(post(BASE + "/payroll/employees/" + me + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"30000.00\",\"items\":[]}", 201);
        owner(post(BASE + "/payroll/runs/2025-03/calculate"), null, 200);
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        owner(post(BASE + "/payroll/runs/2025-03/approve"), null, 200);
        String id = propose(me, "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\"}");
        assertThat(raw(call(post(BASE + "/promotion-proposals/" + id + "/approve"), ownerToken(), workspaceId, "{\"newMonthlyBasic\":\"36000.00\",\"payEffectiveMonth\":\"2025-03\"}"))).contains("PAYROLL_LOCKED");
        assertThat(emp(me).get("designationId").asText()).isEqualTo(des);
        assertThat(owner(get(BASE + "/promotion-proposals?status=PROPOSED"), null, 200)).hasSize(1);
    }

    @Test void otherWorkspacesSeeAndDecideNothing() throws Exception {
        String id = propose(me, "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\"}");
        assertThat(raw(call(get(BASE + "/promotion-proposals"), otherOwnerToken(), otherWorkspaceId, null))).doesNotContain(id);
        assertThat(status(call(post(BASE + "/promotion-proposals/" + id + "/approve"), otherOwnerToken(), otherWorkspaceId, "{}"))).isGreaterThanOrEqualTo(400);
        assertThat(owner(get(BASE + "/promotion-proposals?status=PROPOSED"), null, 200)).hasSize(1);
    }

    @Test void aPromotionPayRevisionWaitsForPayrollApprovalWhenThatIsOn() throws Exception {
        owner(post(BASE + "/payroll/employees/" + me + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"30000.00\",\"items\":[]}", 201);
        owner(put(BASE + "/payroll/settings"), "{\"requirePayChangeApproval\":true}", 200);
        String id = propose(me, "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\"}");
        JsonNode r = owner(post(BASE + "/promotion-proposals/" + id + "/approve"), "{\"newMonthlyBasic\":\"36000.00\",\"payEffectiveMonth\":\"2025-04\"}", 200);
        assertThat(r.get("status").asText()).isEqualTo("APPLIED");
        assertThat(r.get("payNote").asText()).contains("waiting");
        assertThat(owner(get(BASE + "/payroll/employees/" + me + "/assignments"), null, 200)).as("pay is not changed yet").hasSize(1);
        JsonNode list = owner(get(BASE + "/payroll/pay-changes?status=PENDING"), null, 200).get("changes");
        assertThat(list).hasSize(1); assertThat(list.get(0).get("source").asText()).isEqualTo("PROMOTION");
    }

    @Test void aPromotionPayRevisionIsCheckedAgainstTheSalaryGradeBeforeAnythingChanges() throws Exception {
        String g = owner(post(BASE + "/payroll/grades"), "{\"name\":\"G1\",\"minBasic\":\"20000\",\"maxBasic\":\"40000\"}", 201).get("id").asText();
        owner(post(BASE + "/payroll/employees/" + me + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"30000.00\",\"gradeId\":\"" + g + "\",\"items\":[]}", 201);
        String id = propose(me, "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\"}");
        MvcResult refused = call(post(BASE + "/promotion-proposals/" + id + "/approve"), ownerToken(), workspaceId, "{\"newMonthlyBasic\":\"60000.00\",\"payEffectiveMonth\":\"2025-04\"}");
        assertThat(raw(refused)).contains("OUTSIDE_GRADE");
        assertThat(owner(get(BASE + "/promotion-proposals?status=PROPOSED"), null, 200)).as("nothing was decided").hasSize(1);
        JsonNode r = owner(post(BASE + "/promotion-proposals/" + id + "/approve"), "{\"newMonthlyBasic\":\"60000.00\",\"payEffectiveMonth\":\"2025-04\",\"gradeException\":\"Promoted two levels\"}", 200);
        assertThat(r.get("status").asText()).isEqualTo("APPLIED");
        JsonNode v = owner(get(BASE + "/payroll/employees/" + me + "/assignments"), null, 200).get(0);
        assertThat(v.get("gradeException").asText()).isEqualTo("Promoted two levels"); assertThat(v.get("gradeId").asText()).isEqualTo(g);
    }

    @Test void whoeverDecidedAPromotionCannotApproveItsPayChangeEvenWhenAnotherAdministratorAppliedIt() throws Exception {
        owner(post(BASE + "/payroll/employees/" + me + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"30000.00\",\"items\":[]}", 201);
        owner(put(BASE + "/payroll/settings"), "{\"requirePayChangeApproval\":true}", 200);
        owner(put(BASE + "/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        String later = java.time.LocalDate.now().plusDays(10).toString();
        String id = propose(me, "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\",\"effectiveDate\":\"" + later + "\"}");
        owner(post(BASE + "/promotion-proposals/" + id + "/approve"), "{\"newMonthlyBasic\":\"36000.00\",\"payEffectiveMonth\":\"2025-04\"}", 200);
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id)), new org.springframework.data.mongodb.core.query.Update().set("effectiveDate", today()), "hr_promotion_proposals");
        assertThat(asMember(post(BASE + "/promotion-proposals/apply-due"), null).getResponse().getStatus()).isEqualTo(200);
        JsonNode waiting = owner(get(BASE + "/payroll/pay-changes?status=PENDING"), null, 200).get("changes");
        assertThat(waiting).hasSize(1); assertThat(waiting.get(0).get("proposedBy").asText()).isEqualTo(ownerEmail);
        String cid = waiting.get(0).get("id").asText();
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/" + cid + "/approve"), ownerToken(), workspaceId, null))).contains("SAME_APPROVER");
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + cid + "/approve"), memberToken(), workspaceId, null))).isEqualTo(200);
    }

    @Test void aPromotionIsRefusedBeforeTheRoleChangesWhenAPayChangeIsAlreadyWaitingForThatMonth() throws Exception {
        owner(post(BASE + "/payroll/employees/" + me + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"30000.00\",\"items\":[]}", 201);
        owner(put(BASE + "/payroll/settings"), "{\"requirePayChangeApproval\":true}", 200);
        owner(post(BASE + "/payroll/employees/" + me + "/assignments"), "{\"effectiveMonth\":\"2025-04\",\"monthlyBasic\":\"33000.00\",\"items\":[]}", 201);
        String id = propose(me, "{\"designationId\":\"" + des2 + "\",\"reason\":\"x\"}");
        assertThat(raw(call(post(BASE + "/promotion-proposals/" + id + "/approve"), ownerToken(), workspaceId, "{\"newMonthlyBasic\":\"36000.00\",\"payEffectiveMonth\":\"2025-04\"}"))).contains("CHANGE_PENDING");
        assertThat(emp(me).get("designationId").asText()).isEqualTo(des);
        assertThat(owner(get(BASE + "/promotion-proposals?status=PROPOSED"), null, 200)).hasSize(1);
    }
}
