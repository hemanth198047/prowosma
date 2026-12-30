package com.prowosma.backend.hr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** PAY-010: per-day overtime requests, policy, statutory rule data, approval and settlement (in-memory database). */
class HrOvertimeRequestApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr", OT = "/api/hr/overtime";
    @Autowired ObjectMapper om;
    String mgr, sam, pat, shift;
    // Mon 28 Sep 2026 .. Sun 4 Oct 2026: a week that crosses a month end
    static final String MON = "2026-09-28", WED = "2026-09-30", THU = "2026-10-01", SUN = "2026-10-04", TUE_OCT = "2026-10-06";

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode as(String token, MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, token, workspaceId, body);
        assertThat(r.getResponse().getStatus()).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : om.readTree(raw(r));
    }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception { return as(ownerToken(), b, body, expect); }
    String refused(String token, MockHttpServletRequestBuilder b, String body) throws Exception { MvcResult r = call(b, token, workspaceId, body); assertThat(r.getResponse().getStatus()).isGreaterThanOrEqualTo(400); return raw(r); }
    String hire(String first, String email, String extra) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2020-01-05\"" + extra + "}", 201).get("id").asText();
    }
    void worked(String emp, String date, long minutes) {
        var r = new com.prowosma.backend.hr.model.HrAttendance();
        r.setId(workspaceId + ":" + emp + ":" + date); r.setOrganizationId(workspaceId); r.setEmployeeId(emp); r.setDate(date);
        r.setCheckIn(java.time.Instant.parse(date + "T09:00:00Z")); r.setCheckOut(java.time.Instant.parse(date + "T09:00:00Z").plusSeconds(minutes * 60)); r.setWorkedMinutes(minutes);
        mongoTemplate.insert(r);
    }
    void openOnly(String emp, String date) {
        var r = new com.prowosma.backend.hr.model.HrAttendance();
        r.setId(workspaceId + ":" + emp + ":" + date); r.setOrganizationId(workspaceId); r.setEmployeeId(emp); r.setDate(date); r.setCheckIn(java.time.Instant.parse(date + "T09:00:00Z"));
        mongoTemplate.insert(r);
    }
    String req(String emp, String date, String extra) { return "{\"employeeId\":\"" + emp + "\",\"date\":\"" + date + "\"" + extra + "}"; }
    JsonNode ask(String emp, String date, String extra) throws Exception { return owner(post(OT + "/requests"), req(emp, date, extra), 201); }
    void decide(String token, JsonNode request) throws Exception { as(token, post("/api/approvals/" + request.get("approvalId").asText() + "/decision"), "{\"decision\":\"APPROVE\"}", 200); }
    JsonNode fresh(String id) throws Exception { return owner(get(OT + "/requests/" + id), null, 200); }
    void rule(String extra) throws Exception {
        owner(post(OT + "/rules"), "{\"jurisdiction\":\"XX-TEST\",\"workerCategory\":\"ANY\",\"effectiveFrom\":\"2020-01-01\",\"sourceUrl\":\"https://example.test/overtime-act\",\"verifiedOn\":\"" + LocalDate.now() + "\"" + extra + "}", 201);
    }
    JsonNode adjustments(String month) throws Exception { return owner(get(BASE + "/payroll/adjustments?month=" + month), null, 200); }
    int overtimeLines(String month) throws Exception { int n = 0; for (JsonNode a : adjustments(month)) if (a.get("name").asText().startsWith("Overtime") && !a.get("voided").asBoolean()) n++; return n; }

    @BeforeEach
    void setUp() throws Exception {
        for (String c : new String[]{"hr_employees", "hr_attendance", "hr_shifts", "hr_shift_assignments", "pay_overtime_requests", "pay_overtime_rules", "hr_overtime_policy", "hr_overtime_profiles", "hr_overtime_comp_bank", "hr_overtime_approvals", "pay_adjustments", "pay_settings", "pay_assignments", "ap_cases", "pay_runs", "hr_leave_types", "hr_leave_balances", "hr_events"})
            mongoTemplate.remove(new Query(), c);
        mgr = hire("Mgr", memberEmail, "");
        sam = hire("Sam", "sam.o@corp.test", ",\"managerId\":\"" + mgr + "\"");
        pat = hire("Pat", "pat.o@corp.test", ",\"managerId\":\"" + mgr + "\"");
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"INR\",\"standardMonthlyHours\":\"160\",\"requireExceptionApproval\":false}", 200);
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + adminEmail + "\",\"admin\":true}", 200);
        for (String e : new String[]{sam, pat}) owner(post(BASE + "/payroll/employees/" + e + "/assignments"), "{\"effectiveMonth\":\"2026-01\",\"monthlyBasic\":\"32000.00\",\"items\":[]}", 201);
        shift = owner(post(BASE + "/shifts"), "{\"name\":\"Office\",\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"workdays\":[1,2,3,4,5],\"timezone\":\"UTC\"}", 201).get("id").asText();
        owner(post(BASE + "/employees/" + sam + "/shift"), "{\"shiftId\":\"" + shift + "\",\"effectiveFrom\":\"2020-01-06\"}", 201);     // Pat has no shift
        owner(put(BASE + "/payroll/overtime-policy"), "{\"workdayMultiplier\":\"1.5\",\"restDayMultiplier\":\"2\",\"minDailyMinutes\":\"0\"}", 200);
        owner(put(OT + "/policy"), "{\"jurisdiction\":\"XX-TEST\"}", 200);
    }

    @Test void aRequestNeedsAttendanceWithACheckOutAndCannotBeForTheFuture() throws Exception {
        assertThat(refused(ownerToken(), post(OT + "/requests"), req(sam, WED, ""))).contains("NO_ATTENDANCE");
        openOnly(sam, WED);
        assertThat(refused(ownerToken(), post(OT + "/requests"), req(sam, WED, ""))).contains("NO_CHECKOUT");
        assertThat(refused(ownerToken(), post(OT + "/requests"), req(sam, LocalDate.now().plusDays(3).toString(), ""))).contains("FUTURE_DATE");
        worked(sam, MON, 480);
        assertThat(refused(ownerToken(), post(OT + "/requests"), req(sam, MON, ""))).as("exactly the shift: nothing to ask for").contains("NO_OVERTIME");
    }

    @Test void breaksRoundingAndTheDailyMinimumShapeWhatCanBeAskedFor() throws Exception {
        owner(put(OT + "/policy"), "{\"jurisdiction\":\"XX-TEST\",\"unpaidBreakMinutes\":30,\"roundingUnit\":15,\"roundingMode\":\"DOWN\"}", 200);
        worked(sam, SUN, 330);       // a day off: 330 worked, 30 unpaid break => 300
        JsonNode rest = owner(post(OT + "/requests/preview"), req(sam, SUN, ""), 200);
        assertThat(rest.get("kind").asText()).isEqualTo("REST_DAY"); assertThat(rest.get("eligibleMinutes").asInt()).isEqualTo(300); assertThat(rest.get("breakMinutes").asInt()).isEqualTo(30);
        worked(sam, WED, 560);       // a workday: 80 over the 480-minute shift (the break cancels out); DOWN to 15 => 75
        JsonNode day = owner(post(OT + "/requests/preview"), req(sam, WED, ""), 200);
        assertThat(day.get("eligibleMinutes").asInt()).isEqualTo(80); assertThat(day.get("requestedMinutes").asInt()).isEqualTo(75);
        owner(put(OT + "/policy"), "{\"jurisdiction\":\"XX-TEST\",\"roundingUnit\":15,\"roundingMode\":\"UP\"}", 200);
        assertThat(owner(post(OT + "/requests/preview"), req(sam, WED, ""), 200).get("requestedMinutes").asInt()).isEqualTo(90);
        owner(put(OT + "/policy"), "{\"jurisdiction\":\"XX-TEST\",\"roundingUnit\":15,\"roundingMode\":\"NEAREST\"}", 200);
        assertThat(owner(post(OT + "/requests/preview"), req(sam, WED, ""), 200).get("requestedMinutes").asInt()).isEqualTo(75);
        owner(put(BASE + "/payroll/overtime-policy"), "{\"workdayMultiplier\":\"1.5\",\"restDayMultiplier\":\"2\",\"minDailyMinutes\":\"90\"}", 200);
        assertThat(refused(ownerToken(), post(OT + "/requests"), req(sam, WED, ""))).as("below the daily minimum").contains("NO_OVERTIME");
    }

    @Test void approvedOvertimeIsPaidAtTheHigherOfCompanyAndStatutoryRateOnceStatutoryRuleExists() throws Exception {
        worked(sam, WED, 600);       // 120 over
        JsonNode r = ask(sam, WED, "");
        assertThat(r.get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(refused(ownerToken(), post("/api/approvals/" + r.get("approvalId").asText() + "/decision"), "{\"decision\":\"APPROVE\"}")).as("the requester can't approve").isNotBlank();
        assertThat(overtimeLines("2026-09")).isZero();
        decide(memberToken(), r);
        JsonNode stuck = fresh(r.get("id").asText());
        assertThat(stuck.get("status").asText()).isEqualTo("APPROVED");
        assertThat(stuck.get("settlementError").asText()).as("no verified statutory rule yet").contains("RULE_MISSING");
        assertThat(overtimeLines("2026-09")).as("nothing is paid on unverified rates").isZero();
        rule(",\"minWorkdayMultiplier\":\"1.8\"");
        JsonNode done = owner(post(OT + "/requests/" + r.get("id").asText() + "/retry"), null, 200);
        assertThat(done.get("status").asText()).isEqualTo("SETTLED");
        assertThat(new BigDecimal(done.get("multiplier").asText())).as("the law's minimum beats the company's 1.5").isEqualByComparingTo("1.8");
        int lines = 0; for (JsonNode a : adjustments("2026-09")) if (a.get("name").asText().startsWith("Overtime")) { lines++; assertThat(new BigDecimal(a.get("amount").asText())).isEqualByComparingTo("720.00"); }   // 32000/160 = 200/h x 2 h x 1.8
        assertThat(lines).isEqualTo(1);
        owner(post(OT + "/requests/" + r.get("id").asText() + "/retry"), null, 409);
        assertThat(overtimeLines("2026-09")).as("retrying never pays twice").isEqualTo(1);
    }

    @Test void theCompanyRateStandsWhenItIsAboveTheStatutoryMinimum() throws Exception {
        rule(",\"minWorkdayMultiplier\":\"1.25\"");
        worked(sam, WED, 600);
        JsonNode r = ask(sam, WED, ""); decide(memberToken(), r);
        JsonNode s = fresh(r.get("id").asText());
        assertThat(s.get("status").asText()).isEqualTo("SETTLED"); assertThat(new BigDecimal(s.get("multiplier").asText())).isEqualByComparingTo("1.5");
    }

    @Test void ruleDataNeedsAnOfficialSourceAndDatesAndNeverOverlaps() throws Exception {
        assertThat(refused(ownerToken(), post(OT + "/rules"), "{\"jurisdiction\":\"XX-TEST\",\"effectiveFrom\":\"2020-01-01\",\"minWorkdayMultiplier\":\"1.5\",\"verifiedOn\":\"2026-01-01\"}")).contains("SOURCE_REQUIRED");
        assertThat(refused(ownerToken(), post(OT + "/rules"), "{\"jurisdiction\":\"XX-TEST\",\"effectiveFrom\":\"2020-01-01\",\"minWorkdayMultiplier\":\"1.5\",\"sourceUrl\":\"http://insecure.test\",\"verifiedOn\":\"2026-01-01\"}")).contains("SOURCE_REQUIRED");
        assertThat(refused(ownerToken(), post(OT + "/rules"), "{\"jurisdiction\":\"XX-TEST\",\"effectiveFrom\":\"2020-01-01\",\"sourceUrl\":\"https://example.test/x\",\"verifiedOn\":\"2026-01-01\"}")).contains("EMPTY_RULE");
        assertThat(refused(ownerToken(), post(OT + "/rules"), "{\"jurisdiction\":\"XX-TEST\",\"effectiveFrom\":\"2020-01-01\",\"minWorkdayMultiplier\":\"1.5\",\"sourceUrl\":\"https://example.test/x\",\"verifiedOn\":\"2999-01-01\"}")).contains("INVALID_DATE");
        rule(",\"minWorkdayMultiplier\":\"1.5\"");
        assertThat(refused(ownerToken(), post(OT + "/rules"), "{\"jurisdiction\":\"XX-TEST\",\"workerCategory\":\"ANY\",\"effectiveFrom\":\"2025-01-01\",\"minWorkdayMultiplier\":\"2\",\"sourceUrl\":\"https://example.test/x\",\"verifiedOn\":\"2026-01-01\"}")).contains("RULE_OVERLAP");
        assertThat(call(post(OT + "/rules"), memberToken(), workspaceId, "{}").getResponse().getStatus()).isEqualTo(403);
        String id = owner(get(OT + "/rules"), null, 200).get(0).get("id").asText();
        owner(post(OT + "/rules/" + id + "/end"), "{\"effectiveTo\":\"2026-06-30\"}", 200);
        assertThat(refused(ownerToken(), post(OT + "/rules/" + id + "/end"), "{\"effectiveTo\":\"2027-01-31\"}")).contains("not extended");
        worked(sam, WED, 600); JsonNode r = ask(sam, WED, ""); decide(memberToken(), r);
        assertThat(fresh(r.get("id").asText()).get("settlementError").asText()).as("the rule ended before that day").contains("RULE_MISSING");
    }

    @Test void aPersonsJurisdictionAndCategoryAreStatedNotGuessed() throws Exception {
        rule(",\"minWorkdayMultiplier\":\"1.25\"");
        owner(put(OT + "/profiles/" + sam), "{\"jurisdiction\":\"YY-OTHER\",\"workerCategory\":\"standard\"}", 200);
        assertThat(owner(get(OT + "/profiles/" + sam), null, 200).get("jurisdiction").asText()).isEqualTo("YY-OTHER");
        worked(sam, WED, 600); JsonNode r = ask(sam, WED, ""); decide(memberToken(), r);
        assertThat(fresh(r.get("id").asText()).get("settlementError").asText()).as("no rule for that jurisdiction").contains("RULE_MISSING");
    }

    @Test void weeklyCapsCountTheWholeWeekAcrossAMonthEndAndShowTheTimeOverTheCap() throws Exception {
        owner(put(OT + "/policy"), "{\"jurisdiction\":\"XX-TEST\",\"weeklyCapMinutes\":180}", 200);
        assertThat(owner(get(OT + "/policy"), null, 200).get("weeklyCapMinutes").asInt()).isEqualTo(180);
        worked(sam, WED, 600); worked(sam, THU, 600);          // 30 Sep and 1 Oct: 120 over each, in different months
        JsonNode first = ask(sam, WED, "");
        assertThat(first.get("requestedMinutes").asInt()).isEqualTo(120);
        JsonNode second = ask(sam, THU, "");
        assertThat(second.get("requestedMinutes").asInt()).as("only 60 left in that week").isEqualTo(60);
        assertThat(second.get("overCapMinutes").asInt()).isEqualTo(60);
        assertThat(second.get("overCapNote").asText()).contains("not part of this request");
        worked(sam, SUN, 100);
        assertThat(refused(ownerToken(), post(OT + "/requests"), req(sam, SUN, ""))).as("week is full").contains("CAP_REACHED");
        worked(sam, TUE_OCT, 600);
        assertThat(ask(sam, TUE_OCT, "").get("requestedMinutes").asInt()).as("the next week starts fresh").isEqualTo(120);
        owner(post(OT + "/requests/" + first.get("id").asText() + "/cancel"), null, 200);
        owner(post(OT + "/requests/" + second.get("id").asText() + "/cancel"), null, 200);
        assertThat(owner(post(OT + "/requests/preview"), req(sam, THU, ""), 200).get("requestedMinutes").asInt()).as("cancelling frees the week's allowance").isEqualTo(120);
    }

    @Test void statutoryCapsAreAFloorThatTheCompanyCannotExceedButItsOwnCapCanBeExceededWithAReasonAndAnAdminStage() throws Exception {
        rule(",\"minWorkdayMultiplier\":\"1.25\",\"dailyCapMinutes\":150");
        owner(put(OT + "/policy"), "{\"jurisdiction\":\"XX-TEST\",\"dailyCapMinutes\":120}", 200);
        worked(sam, WED, 660);       // 180 over
        JsonNode r = owner(post(OT + "/requests/preview"), req(sam, WED, ""), 200);
        assertThat(r.get("requestedMinutes").asInt()).isEqualTo(120); assertThat(r.get("overCapMinutes").asInt()).isEqualTo(60);
        assertThat(refused(ownerToken(), post(OT + "/requests"), req(sam, WED, ",\"exceedCompanyCap\":true"))).contains("CAP_REASON");
        JsonNode x = ask(sam, WED, ",\"exceedCompanyCap\":true,\"capExceptionReason\":\"Month-end shipment\"");
        assertThat(x.get("requestedMinutes").asInt()).as("up to the statutory 150, never beyond").isEqualTo(150);
        assertThat(x.get("overCapMinutes").asInt()).isEqualTo(30);
        decide(memberToken(), x);
        assertThat(fresh(x.get("id").asText()).get("status").asText()).as("still waiting for the administrator's stage").isEqualTo("PENDING_APPROVAL");
        decide(adminToken(), x);
        assertThat(fresh(x.get("id").asText()).get("status").asText()).isEqualTo("SETTLED");
    }

    @Test void someoneWithNoShiftNeedsAStatedStandardAReasonAndPayrollReview() throws Exception {
        rule(",\"minWorkdayMultiplier\":\"1.25\"");
        worked(pat, WED, 600);
        assertThat(refused(ownerToken(), post(OT + "/requests"), req(pat, WED, ",\"exceptionReason\":\"Client launch\""))).contains("NO_SHIFT_STANDARD_MISSING");
        owner(put(OT + "/policy"), "{\"jurisdiction\":\"XX-TEST\",\"noShiftStandardDailyMinutes\":480}", 200);
        assertThat(refused(ownerToken(), post(OT + "/requests"), req(pat, WED, ""))).contains("EXCEPTION_REASON");
        JsonNode r = ask(pat, WED, ",\"exceptionReason\":\"Client launch\"");
        assertThat(r.get("basis").asText()).isEqualTo("NO_SHIFT_EXCEPTION"); assertThat(r.get("requestedMinutes").asInt()).isEqualTo(120);
        decide(memberToken(), r);
        assertThat(fresh(r.get("id").asText()).get("status").asText()).isEqualTo("PENDING_APPROVAL");
        decide(adminToken(), r);
        assertThat(fresh(r.get("id").asText()).get("status").asText()).isEqualTo("SETTLED");
    }

    @Test void overtimeCanBeTakenAsCompensatoryLeaveInWholeHalfDaysAndIsNeverAlsoPaid() throws Exception {
        rule(",\"minWorkdayMultiplier\":\"1.25\"");
        String type = owner(post(BASE + "/leave-types"), "{\"name\":\"Comp off\",\"daysPerYear\":0,\"paid\":true}", 201).get("id").asText();
        assertThat(refused(ownerToken(), post(OT + "/requests"), req(sam, WED, ",\"settleAs\":\"COMP_LEAVE\""))).contains("NO_ATTENDANCE");     // attendance is checked first
        worked(sam, WED, 610); worked(sam, THU, 610);
        assertThat(refused(ownerToken(), post(OT + "/requests"), req(sam, WED, ",\"settleAs\":\"COMP_LEAVE\""))).contains("COMP_NOT_SET_UP");
        owner(put(OT + "/policy"), "{\"jurisdiction\":\"XX-TEST\",\"compLeaveTypeId\":\"" + type + "\",\"compMinutesPerHalfDay\":240}", 200);
        JsonNode a = ask(sam, WED, ",\"settleAs\":\"COMP_LEAVE\""); decide(memberToken(), a);       // 130 minutes: not yet half a day
        JsonNode sa = fresh(a.get("id").asText());
        assertThat(sa.get("status").asText()).isEqualTo("SETTLED"); assertThat(sa.get("compHalves").asInt()).isZero();
        assertThat(owner(get(OT + "/bank/" + sam), null, 200).get("minutes").asInt()).isEqualTo(130);
        JsonNode b = ask(sam, THU, ",\"settleAs\":\"COMP_LEAVE\""); decide(memberToken(), b);       // 260 banked: one half day, 20 left
        assertThat(fresh(b.get("id").asText()).get("compHalves").asInt()).isEqualTo(1);
        assertThat(owner(get(OT + "/bank/" + sam), null, 200).get("minutes").asInt()).isEqualTo(20);
        JsonNode bal = owner(get(BASE + "/leave/balances?employeeId=" + sam + "&year=2026"), null, 200);
        String avail = null; for (JsonNode t : bal) if (t.get("typeId").asText().equals(type)) avail = t.get("available").asText();
        assertThat(new BigDecimal(avail)).isEqualByComparingTo("0.5");
        assertThat(overtimeLines("2026-09") + overtimeLines("2026-10")).as("leave, not pay").isZero();
        // used leave cannot be taken back
        mongoTemplate.updateMulti(new Query(Criteria.where("employeeId").is(sam).and("typeId").is(type)), new Update().set("availableHalves", 0), com.prowosma.backend.hr.model.HrLeaveBalance.class);
        assertThat(refused(ownerToken(), post(OT + "/requests/" + b.get("id").asText() + "/reverse"), "{\"reason\":\"Entered by mistake\"}")).contains("REVERSAL_BLOCKED");
        assertThat(fresh(b.get("id").asText()).get("status").asText()).isEqualTo("SETTLED");
    }

    @Test void theSameTimeCanNeverBePaidTwiceWhicheverWayItWasEnteredFirst() throws Exception {
        rule(",\"minWorkdayMultiplier\":\"1.25\"");
        worked(sam, WED, 600);
        JsonNode r = ask(sam, WED, "");
        MvcResult dup = call(post(OT + "/requests"), ownerToken(), workspaceId, req(sam, WED, ""));
        assertThat(raw(dup)).as("one live request per person and day").contains("ALREADY_REQUESTED");
        MvcResult manual = call(post(BASE + "/payroll/employees/" + sam + "/overtime"), ownerToken(), workspaceId, "{\"month\":\"2026-09\",\"hours\":\"2\",\"multiplier\":\"1.5\"}");
        assertThat(raw(manual)).as("manual after request").contains("OVERTIME_REQUESTS_EXIST");
        MvcResult monthly = call(post(BASE + "/payroll/overtime-proposals/approve"), ownerToken(), workspaceId, "{\"employeeId\":\"" + sam + "\",\"month\":\"2026-09\",\"workdayHours\":\"1\"}");
        assertThat(raw(monthly)).as("monthly after request").contains("OVERTIME_REQUESTS_EXIST");
        owner(post(OT + "/requests/" + r.get("id").asText() + "/cancel"), null, 200);
        owner(post(BASE + "/payroll/employees/" + sam + "/overtime"), "{\"month\":\"2026-09\",\"hours\":\"2\",\"multiplier\":\"1.5\"}", 201);
        assertThat(refused(ownerToken(), post(OT + "/requests"), req(sam, WED, ""))).contains("MANUAL_OVERTIME_EXISTS");
    }

    @Test void aMonthApprovedFromAttendanceBlocksPerDayRequestsForThatMonth() throws Exception {
        worked(sam, WED, 600);
        owner(post(BASE + "/payroll/overtime-proposals/approve"), "{\"employeeId\":\"" + sam + "\",\"month\":\"2026-09\",\"workdayHours\":\"1\"}", 201);
        assertThat(refused(ownerToken(), post(OT + "/requests"), req(sam, WED, ""))).contains("MONTH_APPROVED_FROM_ATTENDANCE");
    }

    @Test void attendanceChangingAfterTheRequestStopsTheApproval() throws Exception {
        rule(",\"minWorkdayMultiplier\":\"1.25\"");
        worked(sam, WED, 600);
        JsonNode r = ask(sam, WED, "");
        mongoTemplate.updateFirst(new Query(Criteria.where("employeeId").is(sam).and("date").is(WED)), new Update().set("workedMinutes", 700), com.prowosma.backend.hr.model.HrAttendance.class);
        refused(memberToken(), post("/api/approvals/" + r.get("approvalId").asText() + "/decision"), "{\"decision\":\"APPROVE\"}");
        assertThat(fresh(r.get("id").asText()).get("status").asText()).isEqualTo("STALE");
        assertThat(overtimeLines("2026-09")).isZero();
    }

    @Test void rejectedAndUnapprovedOvertimeIsShownButNeverCostsAnyonePay() throws Exception {
        rule(",\"minWorkdayMultiplier\":\"1.25\"");
        worked(sam, WED, 600); worked(sam, THU, 600);
        JsonNode r = ask(sam, WED, "");
        as(memberToken(), post("/api/approvals/" + r.get("approvalId").asText() + "/decision"), "{\"decision\":\"REJECT\",\"comment\":\"Not authorised\"}", 200);
        assertThat(fresh(r.get("id").asText()).get("status").asText()).isEqualTo("REJECTED");
        JsonNode un = owner(get(OT + "/unapproved?month=2026-10"), null, 200);
        boolean thu = false; for (JsonNode row : un.get("rows")) if (row.get("date").asText().equals(THU)) thu = true;
        assertThat(thu).as("Thursday's overtime is shown as not approved").isTrue(); assertThat(un.get("note").asText()).contains("Nothing is deducted");
        for (String m : new String[]{"2026-09", "2026-10"}) for (JsonNode a : adjustments(m)) assertThat(a.get("kind").asText()).as("no deduction exists for unapproved overtime").isNotEqualTo("DEDUCTION");
        assertThat(overtimeLines("2026-09") + overtimeLines("2026-10")).isZero();
        assertThat(ask(sam, WED, "").get("status").asText()).as("a rejected day can be asked for again").isEqualTo("PENDING_APPROVAL");
    }

    @Test void settledOvertimeIsReversedByVoidingItsPayWhileTheMonthIsOpen() throws Exception {
        rule(",\"minWorkdayMultiplier\":\"1.25\"");
        worked(sam, WED, 600);
        JsonNode r = ask(sam, WED, ""); decide(memberToken(), r);
        assertThat(overtimeLines("2026-09")).isEqualTo(1);
        assertThat(refused(ownerToken(), post(OT + "/requests/" + r.get("id").asText() + "/reverse"), "{\"reason\":\"x\"}")).contains("INVALID_REASON");
        JsonNode back = owner(post(OT + "/requests/" + r.get("id").asText() + "/reverse"), "{\"reason\":\"Entered for the wrong day\"}", 200);
        assertThat(back.get("status").asText()).isEqualTo("REVERSED"); assertThat(overtimeLines("2026-09")).isZero();
        assertThat(ask(sam, WED, "").get("status").asText()).as("the day is free again").isEqualTo("PENDING_APPROVAL");
    }

    @Test void attendanceChangingAfterSettlementBlocksApprovingThePayrollMonthUntilItIsLookedAt() throws Exception {
        rule(",\"minWorkdayMultiplier\":\"1.25\"");
        worked(sam, WED, 600);
        JsonNode r = ask(sam, WED, ""); decide(memberToken(), r);
        assertThat(fresh(r.get("id").asText()).get("status").asText()).isEqualTo("SETTLED");
        owner(post(BASE + "/payroll/runs/2026-09/calculate"), null, 200);
        mongoTemplate.remove(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(workspaceId + ":" + sam + ":" + WED)), com.prowosma.backend.hr.model.HrAttendance.class);
        worked(sam, WED, 540);       // attendance is corrected after the overtime was settled and the month calculated
        assertThat(raw(call(post(BASE + "/payroll/runs/2026-09/approve"), adminToken(), workspaceId, null))).contains("OVERTIME_CHANGED");
    }

    @Test void peopleSeeAndRequestOnlyTheirOwnAndOtherWorkspacesSeeNothing() throws Exception {
        worked(sam, WED, 600); worked(pat, WED, 600);
        String mgrSelf = mgr;
        owner(post(BASE + "/employees/" + mgr + "/shift"), "{\"shiftId\":\"" + shift + "\",\"effectiveFrom\":\"2020-01-06\"}", 201);
        assertThat(call(post(OT + "/requests"), memberToken(), workspaceId, req(sam, WED, "")).getResponse().getStatus()).as("asking for someone else is for payroll administrators").isEqualTo(403);
        worked(mgrSelf, WED, 600);
        JsonNode mine = as(memberToken(), post(OT + "/requests/preview"), req(mgrSelf, WED, ""), 200);
        assertThat(mine.get("employeeId").asText()).isEqualTo(mgrSelf);
        ask(sam, WED, "");
        assertThat(om.readTree(raw(call(get(OT + "/requests"), memberToken(), workspaceId, null))).size()).as("the supervisor isn't given other people's requests here").isZero();
        assertThat(raw(call(get(OT + "/requests"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo("[]");
        String id = owner(get(OT + "/requests"), null, 200).get(0).get("id").asText();
        assertThat(call(get(OT + "/requests/" + id), otherOwnerToken(), otherWorkspaceId, null).getResponse().getStatus()).isEqualTo(404);
        assertThat(call(get(OT + "/policy"), memberToken(), workspaceId, null).getResponse().getStatus()).isEqualTo(403);
    }
}
