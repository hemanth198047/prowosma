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

/** HR-017: pay-out of unused leave while employed, lapse of carried days and the team leave calendar. */
class HrLeaveEncashmentApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_leave_types", "hr_leave_balances", "hr_leave_requests", "hr_holidays", "pay_components", "pay_assignments", "pay_settings", "pay_admins", "pay_runs", "pay_slips", "pay_adjustments", "pay_loans", "pay_loan_instalments", "pay_settlements", "pay_claims", "pay_leave_encashments", "workspace_configs"};
    @Autowired ObjectMapper om;
    String me, annual, other;
    static final String M = "2025-03";
    final int year = java.time.LocalDate.now().getYear();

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
    String hire(String first, String email, String joinDate) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"" + joinDate + "\"}", 201).get("id").asText();
    }
    String enc(String typeId, String days) throws Exception {
        MvcResult r = asMember(post(BASE + "/payroll/leave-encashments"), "{\"typeId\":\"" + typeId + "\",\"days\":\"" + days + "\"}");
        assertThat(status(r)).as(raw(r)).isEqualTo(201);
        return json(r).get("id").asText();
    }
    String encRaw(String typeId, String days) throws Exception { return raw(asMember(post(BASE + "/payroll/leave-encashments"), "{\"typeId\":\"" + typeId + "\",\"days\":\"" + days + "\"}")); }
    JsonNode bal(String emp) throws Exception { for (JsonNode b : owner(get(BASE + "/leave/balances?employeeId=" + emp + "&year=" + year), null, 200)) if (b.get("typeId").asText().equals(annual)) return b; throw new AssertionError("no balance"); }
    JsonNode approve(String id, String month, int expect) throws Exception { return owner(post(BASE + "/payroll/leave-encashments/" + id + "/approve"), "{\"month\":\"" + month + "\"}", expect); }

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        me = hire("Me", memberEmail, "2020-01-05");
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"INR\",\"requireExceptionApproval\":false}", 200);
        annual = owner(post(BASE + "/leave-types"), "{\"name\":\"Annual\",\"daysPerYear\":20,\"paid\":true,\"encashMax\":10,\"encashKeep\":2}", 201).get("id").asText();
        other = owner(post(BASE + "/leave-types"), "{\"name\":\"Sick\",\"daysPerYear\":8,\"paid\":true}", 201).get("id").asText();
        owner(post(BASE + "/payroll/employees/" + me + "/assignments"), "{\"effectiveMonth\":\"" + M + "\",\"monthlyBasic\":\"31000.00\",\"items\":[]}", 201);
    }

    @Test void onlyPaidTypesCanBePaidOutAndTheLimitsAreChecked() throws Exception {
        assertThat(raw(call(post(BASE + "/leave-types"), ownerToken(), workspaceId, "{\"name\":\"Unpaid\",\"daysPerYear\":5,\"paid\":false,\"encashMax\":2}"))).contains("UNPAID_TYPE");
        assertThat(status(call(put(BASE + "/leave-types/" + annual), ownerToken(), workspaceId, "{\"encashMax\":-1}"))).isEqualTo(400);
        assertThat(status(call(put(BASE + "/leave-types/" + annual), ownerToken(), workspaceId, "{\"carryExpiryMonth\":13}"))).isEqualTo(400);
        JsonNode t = owner(put(BASE + "/leave-types/" + annual), "{\"encashMax\":6,\"carryExpiryMonth\":3}", 200);
        assertThat(t.get("encashMax").decimalValue()).isEqualByComparingTo("6");
        assertThat(t.get("carryExpiryMonth").asInt()).isEqualTo(3);
    }

    @Test void aRequestIsCheckedAgainstTheTypeTheLimitAndTheDaysToKeep() throws Exception {
        assertThat(encRaw(other, "1")).contains("TYPE_NOT_ENCASHABLE");
        for (String bad : new String[]{"0", "-1", "abc", "1.3", "400"}) assertThat(encRaw(annual, bad)).as(bad).contains("INVALID_DAYS");
        assertThat(encRaw(annual, "11")).contains("OVER_LIMIT");
        enc(annual, "6");
        assertThat(encRaw(annual, "5")).as("limit counts what is already requested").contains("OVER_LIMIT");
        owner(put(BASE + "/leave-types/" + annual), "{\"encashKeep\":18}", 200);
        assertThat(encRaw(annual, "3")).contains("BELOW_MINIMUM");
        assertThat(status(call(post(BASE + "/payroll/leave-encashments"), ownerToken(), workspaceId, "{\"typeId\":\"" + annual + "\",\"days\":\"1\"}"))).as("owner has no employee record").isEqualTo(403);
    }

    @Test void approvalTakesTheDaysOffAndAddsTheEarningToThatMonth() throws Exception {
        String id = enc(annual, "4.5");
        assertThat(bal(me).get("available").decimalValue()).as("nothing moves until HR approves").isEqualByComparingTo("20");
        assertThat(status(asMember(post(BASE + "/payroll/leave-encashments/" + id + "/approve"), "{\"month\":\"" + M + "\"}"))).isEqualTo(403);
        JsonNode a = approve(id, M, 200);
        assertThat(a.get("status").asText()).isEqualTo("APPROVED");
        assertThat(a.get("amount").decimalValue()).as("31,000 / 31 days x 4.5").isEqualByComparingTo("4500.00");
        assertThat(bal(me).get("available").decimalValue()).isEqualByComparingTo("15.5");
        assertThat(bal(me).get("used").decimalValue()).isEqualByComparingTo("4.5");
        JsonNode adj = owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200);
        assertThat(adj).hasSize(1);
        assertThat(adj.get(0).get("amount").decimalValue()).isEqualByComparingTo("4500.00");
        assertThat(adj.get(0).get("name").asText()).contains("Leave pay-out");
        approve(id, M, 409);
        assertThat(bal(me).get("available").decimalValue()).as("a second approval takes nothing more").isEqualByComparingTo("15.5");
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)).hasSize(1);
        // the pay shows in the month's payslip after a calculation
        owner(post(BASE + "/payroll/runs/" + M + "/calculate"), null, 200);
        boolean found = false;
        for (JsonNode s : owner(get(BASE + "/payroll/runs/" + M + "/payslips"), null, 200)) for (JsonNode l : s.get("lines")) if (l.get("name").asText().startsWith("Leave pay-out")) found = true;
        assertThat(found).isTrue();
    }

    @Test void aLockedOrUnpaidMonthLeavesTheRequestAndBalanceAsTheyWere() throws Exception {
        String id = enc(annual, "2");
        assertThat(raw(call(post(BASE + "/payroll/leave-encashments/" + id + "/approve"), ownerToken(), workspaceId, "{\"month\":\"2999-01\"}"))).contains("FUTURE_MONTH");
        assertThat(raw(call(post(BASE + "/payroll/leave-encashments/" + id + "/approve"), ownerToken(), workspaceId, "{\"month\":\"2024-01\"}"))).as("no pay set up that month").contains("NO_PAY_ASSIGNMENT");
        owner(post(BASE + "/payroll/runs/" + M + "/calculate"), null, 200);
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        assertThat(raw(call(post(BASE + "/payroll/leave-encashments/" + id + "/approve"), ownerToken(), workspaceId, "{\"month\":\"" + M + "\"}"))).contains("PAYROLL_LOCKED");
        assertThat(json(asMember(get(BASE + "/payroll/leave-encashments"), null)).get(0).get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(bal(me).get("available").decimalValue()).isEqualByComparingTo("20");
    }

    @Test void ifTheBalanceFellInTheMeantimeApprovalFailsCleanly() throws Exception {
        String id = enc(annual, "10");
        owner(post(BASE + "/leave/adjust"), "{\"employeeId\":\"" + me + "\",\"typeId\":\"" + annual + "\",\"year\":" + year + ",\"days\":-15,\"note\":\"correction\"}", 200);
        assertThat(raw(call(post(BASE + "/payroll/leave-encashments/" + id + "/approve"), ownerToken(), workspaceId, "{\"month\":\"" + M + "\"}"))).containsAnyOf("BELOW_MINIMUM", "NOT_ENOUGH_BALANCE");
        assertThat(json(asMember(get(BASE + "/payroll/leave-encashments"), null)).get(0).get("status").asText()).as("back to waiting").isEqualTo("SUBMITTED");
        assertThat(bal(me).get("available").decimalValue()).isEqualByComparingTo("5");
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)).isEmpty();
    }

    @Test void rejectCancelAndReverse() throws Exception {
        String a = enc(annual, "2"), b = enc(annual, "3"), c = enc(annual, "1");
        assertThat(raw(call(post(BASE + "/payroll/leave-encashments/" + a + "/reject"), ownerToken(), workspaceId, "{}"))).contains("INVALID_NOTE");
        owner(post(BASE + "/payroll/leave-encashments/" + a + "/reject"), "{\"reason\":\"Not this quarter\"}", 200);
        assertThat(status(asMember(post(BASE + "/payroll/leave-encashments/" + b + "/reject"), "{\"reason\":\"x\"}"))).isEqualTo(403);
        assertThat(json(asMember(post(BASE + "/payroll/leave-encashments/" + b + "/cancel"), null)).get("status").asText()).isEqualTo("CANCELLED");
        approve(a, M, 409);
        assertThat(status(call(post(BASE + "/payroll/leave-encashments/" + b + "/cancel"), ownerToken(), workspaceId, null))).as("not owner's").isGreaterThanOrEqualTo(400);
        approve(c, M, 200);
        asMember(post(BASE + "/payroll/leave-encashments/" + c + "/cancel"), null);
        assertThat(bal(me).get("available").decimalValue()).as("an approved one can't be withdrawn by the person").isEqualByComparingTo("19");
        assertThat(status(asMember(post(BASE + "/payroll/leave-encashments/" + c + "/reverse"), null))).isEqualTo(403);
        assertThat(owner(post(BASE + "/payroll/leave-encashments/" + c + "/reverse"), null, 200).get("status").asText()).isEqualTo("REVERSED");
        assertThat(bal(me).get("available").decimalValue()).isEqualByComparingTo("20");
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200).get(0).get("voided").asBoolean()).isTrue();
        owner(post(BASE + "/payroll/leave-encashments/" + c + "/reverse"), null, 409);
        assertThat(bal(me).get("available").decimalValue()).isEqualByComparingTo("20");
    }

    @Test void nobodyDecidesTheirOwnPayOutAndListsAreScoped() throws Exception {
        String ownerEmp = hire("Boss", ownerEmail, "2020-01-05");
        owner(post(BASE + "/payroll/employees/" + ownerEmp + "/assignments"), "{\"effectiveMonth\":\"" + M + "\",\"monthlyBasic\":\"31000.00\",\"items\":[]}", 201);
        String mine = json(call(post(BASE + "/payroll/leave-encashments"), ownerToken(), workspaceId, "{\"typeId\":\"" + annual + "\",\"days\":\"1\"}")).get("id").asText();
        assertThat(raw(call(post(BASE + "/payroll/leave-encashments/" + mine + "/approve"), ownerToken(), workspaceId, "{\"month\":\"" + M + "\"}"))).contains("own pay-out");
        enc(annual, "1");
        assertThat(owner(get(BASE + "/payroll/leave-encashments?scope=all"), null, 200)).hasSize(2);
        assertThat(owner(get(BASE + "/payroll/leave-encashments"), null, 200)).hasSize(1);
        assertThat(status(asMember(get(BASE + "/payroll/leave-encashments?scope=all"), null))).isEqualTo(403);
    }

    @Test void anotherWorkspaceSeesAndChangesNothing() throws Exception {
        String id = enc(annual, "1");
        assertThat(raw(call(get(BASE + "/payroll/leave-encashments?scope=all"), otherOwnerToken(), otherWorkspaceId, null))).doesNotContain(id);
        assertThat(status(call(post(BASE + "/payroll/leave-encashments/" + id + "/reject"), otherOwnerToken(), otherWorkspaceId, "{\"reason\":\"x\"}"))).isGreaterThanOrEqualTo(400);
        assertThat(json(asMember(get(BASE + "/payroll/leave-encashments"), null)).get(0).get("status").asText()).isEqualTo("SUBMITTED");
    }

    @Test void carriedDaysLapseAfterTheExpiryMonthAndOnlyOnce() throws Exception {
        // last year's carry-in with expiry in January: due now whatever today's date is
        int y = year - 1;
        owner(put(BASE + "/leave-types/" + annual), "{\"carryOverMax\":5,\"carryExpiryMonth\":1}", 200);
        owner(post(BASE + "/leave/carry-over"), "{\"year\":" + y + "}", 200);
        assertThat(balOf(me, y).get("available").decimalValue()).isEqualByComparingTo("25");
        // one day used that year (carried days are used first), so 4 lapse
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(workspaceId + ":" + me + ":" + annual + ":" + y)), new org.springframework.data.mongodb.core.query.Update().inc("availableHalves", -2).inc("usedHalves", 2), "hr_leave_balances");
        JsonNode r = owner(post(BASE + "/leave/expire-carried"), "{\"year\":" + y + "}", 200);
        assertThat(r.get("daysLapsed").decimalValue()).isEqualByComparingTo("4");
        assertThat(balOf(me, y).get("available").decimalValue()).isEqualByComparingTo("20");
        assertThat(owner(post(BASE + "/leave/expire-carried"), "{\"year\":" + y + "}", 200).get("daysLapsed").decimalValue()).isEqualByComparingTo("0");
        assertThat(balOf(me, y).get("available").decimalValue()).isEqualByComparingTo("20");
        assertThat(status(asMember(post(BASE + "/leave/expire-carried"), "{\"year\":" + y + "}"))).isEqualTo(403);
    }

    JsonNode balOf(String emp, int y) throws Exception { for (JsonNode b : owner(get(BASE + "/leave/balances?employeeId=" + emp + "&year=" + y), null, 200)) if (b.get("typeId").asText().equals(annual)) return b; throw new AssertionError("no balance"); }
    void markCarried(int y) { mongoTemplate.upsert(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(workspaceId + ":" + me + ":" + annual + ":" + y)), new org.springframework.data.mongodb.core.query.Update().set("carryDone", true), "hr_leave_balances"); }

    @Test void daysAlreadyCarriedIntoTheNextYearCannotBePaidOutOrPutBack() throws Exception {
        String id = enc(annual, "3");
        markCarried(year + 1);
        MvcResult r = call(post(BASE + "/payroll/leave-encashments/" + id + "/approve"), ownerToken(), workspaceId, "{\"month\":\"" + M + "\"}");
        assertThat(status(r)).isEqualTo(409);
        assertThat(raw(r)).contains("ALREADY_CARRIED_FORWARD");
        assertThat(bal(me).get("available").decimalValue()).isEqualByComparingTo("20");
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)).isEmpty();
        // an approved one cannot be reversed once the next year has taken its balance
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(workspaceId + ":" + me + ":" + annual + ":" + (year + 1))), new org.springframework.data.mongodb.core.query.Update().set("carryDone", false), "hr_leave_balances");
        approve(id, M, 200);
        markCarried(year + 1);
        MvcResult rev = call(post(BASE + "/payroll/leave-encashments/" + id + "/reverse"), ownerToken(), workspaceId, null);
        assertThat(status(rev)).isEqualTo(409);
        assertThat(raw(rev)).contains("ALREADY_CARRIED_FORWARD");
        assertThat(bal(me).get("available").decimalValue()).isEqualByComparingTo("17");
    }

    @Test void theYearlyLimitIsCheckedAgainAtApprovalAndThePayEarningCannotBeVoidedOnItsOwn() throws Exception {
        String id = enc(annual, "8");
        owner(put(BASE + "/leave-types/" + annual), "{\"encashMax\":5}", 200);
        MvcResult r = call(post(BASE + "/payroll/leave-encashments/" + id + "/approve"), ownerToken(), workspaceId, "{\"month\":\"" + M + "\"}");
        assertThat(status(r)).isEqualTo(409);
        assertThat(raw(r)).contains("OVER_LIMIT");
        assertThat(bal(me).get("available").decimalValue()).isEqualByComparingTo("20");
        owner(put(BASE + "/leave-types/" + annual), "{\"encashMax\":10}", 200);
        approve(id, M, 200);
        String adjId = owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200).get(0).get("id").asText();
        MvcResult v = call(post(BASE + "/payroll/adjustments/" + adjId + "/void"), ownerToken(), workspaceId, null);
        assertThat(status(v)).isEqualTo(409);
        assertThat(raw(v)).contains("USE_REVERSE");
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)).hasSize(1);
    }

    @Test void daysAreNotTakenBeforeTheExpiryMonthHasEnded() throws Exception {
        owner(put(BASE + "/leave-types/" + annual), "{\"carryOverMax\":5,\"carryExpiryMonth\":12}", 200);
        owner(post(BASE + "/leave/carry-over"), "{\"year\":" + year + "}", 200);
        JsonNode r = owner(post(BASE + "/leave/expire-carried"), "{\"year\":" + year + "}", 200);
        assertThat(r.get("typesNotYetDue").asInt()).isEqualTo(1);
        assertThat(bal(me).get("available").decimalValue()).isEqualByComparingTo("25");
    }

    @Test void theTeamCalendarShowsOnlyWhoYouMayKnowAbout() throws Exception {
        owner(put(BASE + "/leave/settings"), "{\"weekendDays\":[]}", 200);
        String day = java.time.LocalDate.now().plusDays(3).toString();
        String rid = json(asMember(post(BASE + "/leave/requests"), "{\"typeId\":\"" + annual + "\",\"fromDate\":\"" + day + "\"}")).get("id").asText();
        String from = java.time.LocalDate.now().toString(), to = java.time.LocalDate.now().plusDays(10).toString();
        JsonNode hr = owner(get(BASE + "/leave/calendar?from=" + from + "&to=" + to), null, 200);
        assertThat(hr.get("away")).hasSize(1);
        assertThat(hr.get("away").get(0).get("status").asText()).isEqualTo("PENDING");
        assertThat(json(asMember(get(BASE + "/leave/calendar?from=" + from + "&to=" + to), null)).get("away")).as("my own leave").hasSize(1);
        String peer = hire("Peer", "peer@corp.test", "2020-01-05");
        assertThat(peer).isNotBlank();
        assertThat(json(call(get(BASE + "/leave/calendar?from=" + from + "&to=" + to), otherOwnerToken(), otherWorkspaceId, null)).get("away")).as("other workspace").isEmpty();
        assertThat(status(call(get(BASE + "/leave/calendar?from=" + from + "&to=2999-01-01"), ownerToken(), workspaceId, null))).isEqualTo(400);
        owner(post(BASE + "/leave/requests/" + rid + "/cancel"), null, 200);
        assertThat(owner(get(BASE + "/leave/calendar?from=" + from + "&to=" + to), null, 200).get("away")).isEmpty();
    }
}
