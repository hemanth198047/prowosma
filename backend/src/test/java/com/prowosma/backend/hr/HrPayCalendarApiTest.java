package com.prowosma.backend.hr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Pay calendars: weekly, fortnightly and per-group monthly runs beside the default monthly one, through the HTTP API with an embedded database. */
class HrPayCalendarApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr", ACC = "/api/accounting";
    static final String[] COLLECTIONS = {"hr_benefit_plans", "hr_benefit_enrolments", "hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_leave_types", "hr_leave_balances", "hr_leave_requests", "hr_holidays", "pay_components", "pay_assignments", "pay_settings", "pay_admins", "pay_runs", "pay_slips", "pay_bank_accounts", "pay_loans", "pay_loan_instalments", "pay_adjustments", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "workspace_configs", "pay_calendars", "pay_calendar_members", "pay_claims", "pay_settlements"};
    @Autowired ObjectMapper om;
    static final String M = "2025-03";
    String weekly, weeklyCode, w, d;

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        String raw = r.getResponse().getContentAsString();
        assertThat(r.getResponse().getStatus()).as(raw).isEqualTo(expect);
        return raw.isBlank() ? null : om.readTree(raw);
    }
    String code(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        String raw = r.getResponse().getContentAsString();
        assertThat(r.getResponse().getStatus()).as(raw).isEqualTo(expect);
        return raw;
    }
    String hire(String first, String email, String joinDate) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"" + joinDate + "\"}", 201).get("id").asText();
    }
    void pay(String emp, String basic) throws Exception {
        owner(post(BASE + "/payroll/employees/" + emp + "/assignments"), "{\"effectiveMonth\":\"2025-01\",\"monthlyBasic\":\"" + basic + "\",\"items\":[]}", 201);
    }
    JsonNode calendar(String name, String frequency, String anchor, int payDay) throws Exception {
        return owner(post(BASE + "/payroll/calendars"), "{\"name\":\"" + name + "\",\"frequency\":\"" + frequency + "\"" + (anchor == null ? "" : ",\"anchorDate\":\"" + anchor + "\"") + ",\"payDay\":" + payDay + "}", 201);
    }
    void move(String emp, String calendarId, String from) throws Exception {
        owner(put(BASE + "/payroll/employees/" + emp + "/calendar"), "{\"calendarId\":" + (calendarId == null ? "null" : "\"" + calendarId + "\"") + ",\"effectiveFrom\":\"" + from + "\"}", 200);
    }
    String key(String start) { return weeklyCode + "~" + start; }
    JsonNode calc(String key) throws Exception { return owner(post(BASE + "/payroll/runs/" + key + "/calculate"), null, 200); }
    JsonNode approve(String key) throws Exception { return owner(post(BASE + "/payroll/runs/" + key + "/approve"), null, 200); }
    JsonNode slipsOf(String key) throws Exception { return owner(get(BASE + "/payroll/runs/" + key + "/payslips"), null, 200); }
    JsonNode slipOf(String key, String emp) throws Exception { for (JsonNode s : slipsOf(key)) if (emp.equals(s.get("employeeId").asText())) return s; return null; }
    BigDecimal lineSum(JsonNode slip, String name) { BigDecimal t = BigDecimal.ZERO; for (JsonNode l : slip.get("lines")) if (name.equals(l.get("name").asText())) t = t.add(l.get("amount").decimalValue()); return t; }
    void accounts() throws Exception {
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2025\",\"startDate\":\"2025-01-01\",\"endDate\":\"2025-12-31\"}", 201);
        Map<String, String> ids = new HashMap<>();
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        owner(put(BASE + "/payroll/settings"), "{\"expenseAccountId\":\"" + ids.get("5200") + "\",\"netPayableAccountId\":\"" + ids.get("2300") + "\",\"deductionsPayableAccountId\":\"" + ids.get("2200") + "\",\"loanRecoveryAccountId\":\"" + ids.get("1200") + "\"}", 200);
    }

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        hire("Me", memberEmail, "2020-01-05");
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"INR\",\"requireExceptionApproval\":false,\"requireSeparateApprover\":false}", 200);
        // weeks run Saturday to Friday: 1 March 2025 is both a week start and the first of a month, so people can move onto it from the monthly calendar
        JsonNode cal = calendar("Weekly crew", "WEEKLY", "2025-03-01", 3);
        weekly = cal.get("id").asText(); weeklyCode = cal.get("code").asText();
        w = hire("Wk", "w@corp.test", "2020-01-05"); d = hire("Mo", "d@corp.test", "2020-01-05");
        pay(w, "52000.00"); pay(d, "20000.00");        // a week is 52,000 x 12 / 52 = 12,000
        move(w, weekly, "2025-03-01");
    }

    @Test void weeklyPeriodsPayAWeekAndTakeTheMonthsInputsOnlyInTheClosingRun() throws Exception {
        owner(post(BASE + "/payroll/employees/" + w + "/adjustments"), "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\"Bonus\",\"amount\":\"700.00\"}", 201);
        owner(post(BASE + "/payroll/employees/" + w + "/loans"), "{\"kind\":\"LOAN\",\"principal\":\"3000.00\",\"instalments\":3,\"firstMonth\":\"2025-03\"}", 201);
        String[] starts = {"2025-03-01", "2025-03-08", "2025-03-15", "2025-03-22"};
        BigDecimal bonus = BigDecimal.ZERO;
        for (int i = 0; i < 4; i++) {
            JsonNode run = calc(key(starts[i]));
            assertThat(run.get("month").asText()).isEqualTo(M);
            assertThat(run.get("periodStart").asText()).isEqualTo(starts[i]);
            assertThat(run.get("closing").asBoolean()).isEqualTo(i == 3);
            assertThat(run.get("employeeCount").asInt()).isEqualTo(1);
            JsonNode s = slipOf(key(starts[i]), w);
            assertThat(lineSum(s, "Basic")).isEqualByComparingTo("12000.00");
            bonus = bonus.add(lineSum(s, "Bonus"));
            if (i < 3) { assertThat(s.get("net").decimalValue()).isEqualByComparingTo("12000.00"); assertThat(s.get("lines")).hasSize(1); }
            else { assertThat(s.get("net").decimalValue()).isEqualByComparingTo("11700.00"); assertThat(lineSum(s, "Loan recovery")).isEqualByComparingTo("1000.00"); }
            approve(key(starts[i]));
        }
        assertThat(bonus).isEqualByComparingTo("700.00");
        assertThat(mongoTemplate.count(new Query(Criteria.where("status").is("DEDUCTED")), "pay_loan_instalments")).isEqualTo(1);
        assertThat(mongoTemplate.count(new Query(Criteria.where("status").is("PENDING")), "pay_loan_instalments")).isEqualTo(2);
        assertThat(owner(get(BASE + "/payroll/runs/" + key("2025-03-01")), null, 200).get("paymentDate").asText()).isEqualTo("2025-03-10");
        JsonNode first = slipOf(key("2025-03-01"), w);
        assertThat(first.get("periodStart").asText()).isEqualTo("2025-03-01"); assertThat(first.get("periodEnd").asText()).isEqualTo("2025-03-07"); assertThat(first.get("calendarName").asText()).isEqualTo("Weekly crew");
        MvcResult pdf = call(get(BASE + "/payroll/payslips/" + first.get("id").asText() + "/pdf"), ownerToken(), workspaceId, null);
        assertThat(pdf.getResponse().getStatus()).isEqualTo(200);
        try (org.apache.pdfbox.pdmodel.PDDocument doc = org.apache.pdfbox.Loader.loadPDF(pdf.getResponse().getContentAsByteArray())) {
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(doc)).contains("Pay period 2025-03-01 to 2025-03-07").contains("Weekly crew");
        }
        // the week that ends in April belongs to April and is not the month's closing run for March
        JsonNode april = calc(key("2025-03-29"));
        assertThat(april.get("month").asText()).isEqualTo("2025-04"); assertThat(april.get("closing").asBoolean()).isFalse();
        // a period that does not start where a week starts is refused
        assertThat(code(post(BASE + "/payroll/runs/" + key("2025-03-03") + "/calculate"), null, 400)).contains("INVALID_PERIOD");
    }

    @Test void approvingAWeeklyRunLeavesMonthlyPeopleAndTheirInputsAlone() throws Exception {
        owner(post(BASE + "/payroll/employees/" + d + "/loans"), "{\"kind\":\"LOAN\",\"principal\":\"3000.00\",\"instalments\":3,\"firstMonth\":\"2025-03\"}", 201);
        for (String s : List.of("2025-03-01", "2025-03-08", "2025-03-15", "2025-03-22")) { calc(key(s)); approve(key(s)); }
        // all of March is approved for the weekly crew, but the monthly person's March is still open
        assertThat(mongoTemplate.count(new Query(Criteria.where("status").is("PENDING").and("employeeId").is(d)), "pay_loan_instalments")).isEqualTo(3);
        owner(post(BASE + "/payroll/employees/" + d + "/adjustments"), "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\"Late bonus\",\"amount\":\"100.00\"}", 201);
        assertThat(code(post(BASE + "/payroll/employees/" + w + "/adjustments"), "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\"Too late\",\"amount\":\"1.00\"}", 409)).contains("PAYROLL_LOCKED");
        JsonNode run = calc(M);
        assertThat(run.get("employeeCount").asInt()).isEqualTo(1);                       // only the monthly person; the weekly one is paid by the weekly runs
        assertThat(slipOf(M, w)).isNull();
        approve(M);
        assertThat(mongoTemplate.count(new Query(Criteria.where("status").is("DEDUCTED").and("employeeId").is(d)), "pay_loan_instalments")).isEqualTo(1);
        assertThat(code(post(BASE + "/payroll/employees/" + d + "/adjustments"), "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\"Too late\",\"amount\":\"1.00\"}", 409)).contains("PAYROLL_LOCKED");
    }

    @Test void midMonthOneOffsStayOpenUntilTheClosingWeekIsApproved() throws Exception {
        calc(key("2025-03-01")); approve(key("2025-03-01"));
        owner(post(BASE + "/payroll/employees/" + w + "/adjustments"), "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\"Spot award\",\"amount\":\"50.00\"}", 201);
        // a pay change from March would rewrite the week already approved
        assertThat(code(post(BASE + "/payroll/employees/" + w + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"60000.00\",\"items\":[]}", 409)).contains("PAYROLL_LOCKED");
    }

    @Test void twoMonthlyGroupsRunInTheSameMonthWithTheirOwnPayDays() throws Exception {
        accounts();
        JsonNode north = calendar("North group", "MONTHLY", null, 25);
        String n = hire("North", "n@corp.test", "2020-01-05"); pay(n, "30000.00");
        move(n, north.get("id").asText(), "2025-03-01");
        String nk = north.get("code").asText() + "~2025-03-01";
        JsonNode nrun = calc(nk), drun = calc(M);
        assertThat(nrun.get("employeeCount").asInt()).isEqualTo(1); assertThat(drun.get("employeeCount").asInt()).isEqualTo(1);
        assertThat(slipOf(nk, n).get("net").decimalValue()).isEqualByComparingTo("30000.00");
        assertThat(slipOf(M, n)).isNull(); assertThat(slipOf(nk, d)).isNull();
        assertThat(nrun.get("paymentDate").asText()).isEqualTo("2025-03-25"); assertThat(drun.get("paymentDate").asText()).isEqualTo("2025-03-31");
        approve(nk); approve(M);
        JsonNode pn = owner(post(BASE + "/payroll/runs/" + nk + "/post"), null, 200), pd = owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        assertThat(pn.get("entryId").asText()).isNotEqualTo(pd.get("entryId").asText());
        assertThat(pn.get("postedDate").asText()).isEqualTo("2025-03-31");
        assertThat(owner(post(BASE + "/payroll/runs/" + nk + "/post"), null, 200).get("entryId").asText()).isEqualTo(pn.get("entryId").asText());     // asking again returns the same entry
        // the north group has its own run id, so the default month's slips are untouched
        assertThat(mongoTemplate.count(new Query(Criteria.where("runId").is(pd.get("id").asText())), "pay_slips")).isEqualTo(1);
    }

    @Test void weeklyRunsPostOnePerWeekDatedByTheWeekEnd() throws Exception {
        accounts();
        calc(key("2025-03-01")); calc(key("2025-03-08")); approve(key("2025-03-01")); approve(key("2025-03-08"));
        JsonNode p1 = owner(post(BASE + "/payroll/runs/" + key("2025-03-01") + "/post"), null, 200), p2 = owner(post(BASE + "/payroll/runs/" + key("2025-03-08") + "/post"), null, 200);
        assertThat(p1.get("postedDate").asText()).isEqualTo("2025-03-07"); assertThat(p2.get("postedDate").asText()).isEqualTo("2025-03-14");
        assertThat(p1.get("entryId").asText()).isNotEqualTo(p2.get("entryId").asText());
        for (JsonNode p : List.of(p1, p2)) {
            JsonNode entry = owner(get(ACC + "/journals/" + p.get("entryId").asText()), null, 200).get("entry");
            BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO;
            for (JsonNode l : entry.get("lines")) { dr = dr.add(l.has("debit") ? l.get("debit").decimalValue() : BigDecimal.ZERO); cr = cr.add(l.has("credit") ? l.get("credit").decimalValue() : BigDecimal.ZERO); }
            assertThat(dr).isEqualByComparingTo("12000.00"); assertThat(cr).isEqualByComparingTo(dr);
        }
    }

    @Test void fortnightlyCalendarPaysTwelveOverTwentySixAndAJoinerIsProrated() throws Exception {
        JsonNode fn = calendar("Fortnight", "FORTNIGHTLY", "2025-03-01", 0);
        String f = hire("Fort", "f@corp.test", "2025-03-05"); pay(f, "26000.00");
        move(f, fn.get("id").asText(), "2025-03-01");     // joined after the date: nothing earlier to cover
        String fk = fn.get("code").asText() + "~2025-03-01";
        calc(fk);
        // 26,000 x 12 / 26 = 12,000 a fortnight; joined on day 5 of 14, so 10 days: 12,000 x 10 / 14 = 8,571.43
        assertThat(lineSum(slipOf(fk, f), "Basic")).isEqualByComparingTo("8571.43");
        assertThat(slipOf(fk, f).get("employedDays").asInt()).isEqualTo(10);
        assertThat(owner(get(BASE + "/payroll/runs/" + fk), null, 200).get("paymentDate").asText()).isEqualTo("2025-03-14");
    }

    @Test void statutoryDeductionsOnRefuseAWeeklyRunButNotTheMonthlyOne() throws Exception {
        owner(put(BASE + "/payroll/settings"), "{\"epfOn\":true}", 200);
        assertThat(code(post(BASE + "/payroll/runs/" + key("2025-03-01") + "/calculate"), null, 409)).contains("NONMONTHLY_STATUTORY");
        assertThat(mongoTemplate.count(new Query(Criteria.where("calendarId").is(weekly)), "pay_runs")).isZero();
    }

    @Test void aPersonCanMoveOnAnyDayButNotUnderAnApprovedRun() throws Exception {
        String x = hire("Ex", "x@corp.test", "2020-01-05");
        calc(M); approve(M);
        assertThat(code(put(BASE + "/payroll/employees/" + x + "/calendar"), "{\"calendarId\":\"" + weekly + "\",\"effectiveFrom\":\"2025-03-12\"}", 409)).contains("PAYROLL_LOCKED");     // March is approved on the default calendar
        move(x, weekly, "2025-04-09");                                                                                                                                   // any day, not only the first of a period
        assertThat(code(put(BASE + "/payroll/employees/" + x + "/calendar"), "{\"calendarId\":null,\"effectiveFrom\":\"2025-04-09\"}", 409)).contains("LATER_ASSIGNMENT");
        assertThat(code(put(BASE + "/payroll/employees/" + w + "/calendar"), "{\"calendarId\":\"" + weekly + "\",\"effectiveFrom\":\"2025-05-01\"}", 409)).contains("NO_CHANGE");
        boolean found = false;
        for (JsonNode m : owner(get(BASE + "/payroll/calendar-members"), null, 200)) if (w.equals(m.get("employeeId").asText())) { found = true; assertThat(m.get("calendarName").asText()).isEqualTo("Weekly crew"); assertThat(m.get("since").asText()).isEqualTo("2025-03-01"); }
        assertThat(found).isTrue();
    }

    @Test void movingAfterCalculatingMakesTheMonthlyRunStaleSoNobodyIsPaidTwice() throws Exception {
        String x = hire("Ex", "x@corp.test", "2020-01-05"); pay(x, "30000.00");
        assertThat(calc(M).get("employeeCount").asInt()).isEqualTo(2);
        move(x, weekly, "2025-03-01");
        assertThat(code(post(BASE + "/payroll/runs/" + M + "/approve"), null, 409)).contains("STALE_RUN");
        assertThat(calc(M).get("employeeCount").asInt()).isEqualTo(1);       // recalculated: the weekly crew pays Ex now
        approve(M);
    }

    @Test void weeklyApprovalDoesNotLockOtherPeoplesUnpaidDaysOrLoansAndTheClosingWeekLocksTheWeeklyPerson() throws Exception {
        calc(key("2025-03-01")); approve(key("2025-03-01"));
        // week 1 is approved, but the month's inputs are taken in the closing week: a loan can still start in March, and the monthly person is untouched
        owner(post(BASE + "/payroll/employees/" + w + "/loans"), "{\"kind\":\"LOAN\",\"principal\":\"1200.00\",\"instalments\":2,\"firstMonth\":\"2025-03\"}", 201);
        owner(put(BASE + "/attendance/unpaid-days"), "{\"month\":\"2025-03\",\"employeeId\":\"" + d + "\",\"days\":2,\"reason\":\"absent\"}", 200);
        for (String st : List.of("2025-03-08", "2025-03-15", "2025-03-22")) { calc(key(st)); approve(key(st)); }
        assertThat(code(post(BASE + "/payroll/employees/" + w + "/loans"), "{\"kind\":\"LOAN\",\"principal\":\"1200.00\",\"instalments\":2,\"firstMonth\":\"2025-03\"}", 409)).contains("PAYROLL_LOCKED");
        owner(put(BASE + "/attendance/unpaid-days"), "{\"month\":\"2025-03\",\"employeeId\":\"" + d + "\",\"days\":3,\"reason\":\"absent\"}", 200);     // still open for the monthly person
    }

    @Test void unpaidDaysFromAttendanceAreRefusedForWeeklyPeopleNotSilentlyCappedAtAWeek() throws Exception {
        assertThat(code(put(BASE + "/attendance/unpaid-days"), "{\"month\":\"2025-03\",\"employeeId\":\"" + w + "\",\"days\":10,\"reason\":\"absent\"}", 409)).contains("UNPAID_DAYS_PERIOD");
        var lop = new com.prowosma.backend.hr.model.HrAttendanceLop();      // a confirmation that got there some other way must stop the run that would take it
        lop.setId(workspaceId + ":" + w + ":2025-03"); lop.setOrganizationId(workspaceId); lop.setEmployeeId(w); lop.setMonth("2025-03"); lop.setDays(new BigDecimal("10"));
        mongoTemplate.insert(lop);
        calc(key("2025-03-01"));                                                                                           // the first week does not take the month's inputs
        assertThat(code(post(BASE + "/payroll/runs/" + key("2025-03-22") + "/calculate"), null, 409)).contains("UNPAID_DAYS_PERIOD");
    }

    @Test void aJoinerInAWeekThatCrossesTheMonthEndIsPaidForTheDaysInAprilFromAprilPay() throws Exception {
        String j = hire("Apr", "apr@corp.test", "2025-04-02");
        owner(post(BASE + "/payroll/employees/" + j + "/assignments"), "{\"effectiveMonth\":\"2025-04\",\"monthlyBasic\":\"52000.00\",\"items\":[]}", 201);
        move(j, weekly, "2025-04-02");
        JsonNode run = calc(key("2025-03-29"));                      // 29 March to 4 April: the pay that starts in April is the pay in force when they joined
        assertThat(run.get("skipped")).isEmpty();
        JsonNode s = slipOf(key("2025-03-29"), j);
        assertThat(s.get("employedDays").asInt()).isEqualTo(3);
        assertThat(lineSum(s, "Basic")).isEqualByComparingTo("5142.86");      // 12,000 x 3 / 7
    }

    @Test void frequencyAndFirstDayAreFixedAsSoonAsAnyoneIsPlacedOnACalendar() throws Exception {
        JsonNode spare = calendar("Spare", "WEEKLY", "2025-03-01", 0);
        String x = hire("Ex", "x@corp.test", "2025-03-01");
        owner(put(BASE + "/payroll/calendars/" + spare.get("id").asText()), "{\"anchorDate\":\"2025-03-02\"}", 200);      // nobody on it yet: free to change
        move(x, spare.get("id").asText(), "2025-03-02");
        assertThat(code(put(BASE + "/payroll/calendars/" + spare.get("id").asText()), "{\"anchorDate\":\"2025-03-03\"}", 409)).contains("CALENDAR_IN_USE");
        assertThat(code(put(BASE + "/payroll/calendars/" + spare.get("id").asText()), "{\"active\":false}", 409)).contains("CALENDAR_HAS_PEOPLE");
    }

    @Test void movingMidMonthPaysEachDayOnceAndTakesTheMonthsInputsOnce() throws Exception {
        String x = hire("Mover", "m@corp.test", "2020-01-05"); pay(x, "31000.00");
        owner(post(BASE + "/payroll/employees/" + x + "/adjustments"), "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\"Bonus\",\"amount\":\"300.00\"}", 201);
        owner(post(BASE + "/payroll/employees/" + x + "/loans"), "{\"kind\":\"LOAN\",\"principal\":\"2000.00\",\"instalments\":2,\"firstMonth\":\"2025-03\"}", 201);
        move(x, weekly, "2025-03-12");                                // Wednesday: the monthly run pays 1 to 11 March, the weekly runs pay 12 March on
        BigDecimal bonus = BigDecimal.ZERO, loan = BigDecimal.ZERO, basic = BigDecimal.ZERO; int days = 0;
        JsonNode m = slipOfAfterCalc(M, x);
        assertThat(lineSum(m, "Basic")).isEqualByComparingTo("11000.00");       // 31,000 x 11 / 31
        assertThat(m.get("employedDays").asInt()).isEqualTo(11);
        bonus = bonus.add(lineSum(m, "Bonus")); loan = loan.add(lineSum(m, "Loan recovery")); basic = basic.add(lineSum(m, "Basic")); days += m.get("employedDays").asInt();
        for (String st : List.of("2025-03-08", "2025-03-15", "2025-03-22")) {
            JsonNode sl = slipOfAfterCalc(key(st), x);
            bonus = bonus.add(lineSum(sl, "Bonus")); loan = loan.add(lineSum(sl, "Loan recovery")); basic = basic.add(lineSum(sl, "Basic")); days += sl.get("employedDays").asInt();
        }
        assertThat(days).isEqualTo(11 + 3 + 7 + 7);                                    // 1-11 March, then 12-14, 15-21 and 22-28: the last three days of the month are in the week that ends in April
        assertThat(bonus).isEqualByComparingTo("300.00"); assertThat(loan).isEqualByComparingTo("1000.00");
        JsonNode apr = slipOfAfterCalc(key("2025-03-29"), x);
        assertThat(apr.get("employedDays").asInt()).isEqualTo(7);
        assertThat(lineSum(apr, "Bonus")).isEqualByComparingTo("0");
        assertThat(basic).isEqualByComparingTo(new BigDecimal("11000.00").add(new BigDecimal("31000.00").multiply(BigDecimal.valueOf(12)).divide(BigDecimal.valueOf(52), 10, java.math.RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(17)).divide(BigDecimal.valueOf(7), 2, java.math.RoundingMode.HALF_UP)).setScale(2, java.math.RoundingMode.HALF_UP));
        approve(M);
        assertThat(mongoTemplate.count(new Query(Criteria.where("status").is("DEDUCTED").and("employeeId").is(x)), "pay_loan_instalments")).isEqualTo(1);
    }
    JsonNode slipOfAfterCalc(String k, String emp) throws Exception { calc(k); return slipOf(k, emp); }

    @Test void aMidMonthJoinerOnAWeeklyCalendarTakesTheMonthsInputsInTheWeeklyRunNotInTheDefaultOne() throws Exception {
        String j = hire("Apr", "apr@corp.test", "2025-04-02");
        owner(post(BASE + "/payroll/employees/" + j + "/assignments"), "{\"effectiveMonth\":\"2025-04\",\"monthlyBasic\":\"52000.00\",\"items\":[]}", 201);
        move(j, weekly, "2025-04-02");
        owner(post(BASE + "/payroll/employees/" + j + "/adjustments"), "{\"month\":\"2025-04\",\"kind\":\"EARNING\",\"name\":\"Bonus\",\"amount\":\"100.00\"}", 201);
        owner(post(BASE + "/payroll/employees/" + j + "/loans"), "{\"kind\":\"LOAN\",\"principal\":\"2000.00\",\"instalments\":2,\"firstMonth\":\"2025-04\"}", 201);
        calc("2025-04");
        assertThat(slipOf("2025-04", j)).isNull();                                   // the default April run does not hold them
        BigDecimal bonus = BigDecimal.ZERO, loan = BigDecimal.ZERO;
        for (String st : List.of("2025-03-29", "2025-04-05", "2025-04-12", "2025-04-19")) {
            calc(key(st));
            JsonNode sl = slipOf(key(st), j);
            bonus = bonus.add(lineSum(sl, "Bonus")); loan = loan.add(lineSum(sl, "Loan recovery"));
            if (!st.equals("2025-04-19")) assertThat(lineSum(sl, "Bonus")).isEqualByComparingTo("0");
        }
        assertThat(bonus).isEqualByComparingTo("100.00"); assertThat(loan).isEqualByComparingTo("1000.00");
        approve(key("2025-04-19"));
        assertThat(code(post(BASE + "/payroll/employees/" + j + "/adjustments"), "{\"month\":\"2025-04\",\"kind\":\"EARNING\",\"name\":\"Late\",\"amount\":\"5.00\"}", 409)).contains("PAYROLL_LOCKED");
    }

    @Test void movingBackOrForwardIsRefusedWhenItWouldChangeWhichApprovedRunTakesTheMonthsInputs() throws Exception {
        owner(post(BASE + "/payroll/employees/" + w + "/adjustments"), "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\"Bonus\",\"amount\":\"700.00\"}", 201);
        for (String st : List.of("2025-03-01", "2025-03-08", "2025-03-15", "2025-03-22")) { calc(key(st)); approve(key(st)); }
        // the closing week (22-28 March) took the bonus; going back to the default calendar from 29 March would make default March the input run and take it twice
        assertThat(code(put(BASE + "/payroll/employees/" + w + "/calendar"), "{\"calendarId\":null,\"effectiveFrom\":\"2025-03-29\"}", 409)).contains("PAYROLL_LOCKED");
        // the destination's week 8-14 March is approved, so moving a monthly person onto it from 12 March would leave 12-14 March unpaid
        assertThat(code(put(BASE + "/payroll/employees/" + d + "/calendar"), "{\"calendarId\":\"" + weekly + "\",\"effectiveFrom\":\"2025-03-12\"}", 409)).contains("PAYROLL_LOCKED");
    }

    @Test void betweenTwoMonthlyCalendarsAPersonMovesOnTheFirstOfAMonthOnly() throws Exception {
        JsonNode b = calendar("Group B", "MONTHLY", null, 28);
        assertThat(code(put(BASE + "/payroll/employees/" + d + "/calendar"), "{\"calendarId\":\"" + b.get("id").asText() + "\",\"effectiveFrom\":\"2025-03-12\"}", 409)).contains("MONTHLY_MOVE_FIRST");
        move(d, b.get("id").asText(), "2025-04-01");
    }

    @Test void unpaidDaysConfirmedBeforeAMoveToWeeklyStopTheRunInsteadOfBeingCapped() throws Exception {
        owner(put(BASE + "/attendance/unpaid-days"), "{\"month\":\"2025-03\",\"employeeId\":\"" + d + "\",\"days\":15,\"reason\":\"absent\"}", 200);
        move(d, weekly, "2025-03-12");
        assertThat(code(post(BASE + "/payroll/runs/" + M + "/calculate"), null, 409)).contains("UNPAID_DAYS_PERIOD");
    }

    @Test void aWeeklyLeaverStillOwesTheMonthsLoanInstalmentAndTheRunSaysSoInsteadOfSkippingThem() throws Exception {
        owner(post(BASE + "/payroll/employees/" + w + "/loans"), "{\"kind\":\"LOAN\",\"principal\":\"2000.00\",\"instalments\":2,\"firstMonth\":\"2025-03\"}", 201);
        owner(post(BASE + "/employees/" + w + "/terminate"), "{\"exitDate\":\"2025-03-10\"}", 200);
        assertThat(code(post(BASE + "/payroll/runs/" + key("2025-03-22") + "/calculate"), null, 409)).contains("NEGATIVE_NET").contains("Wk");
    }

    @Test void someoneWhoLeftBeforeTheMonthGetsNoSlipJustBecauseAnInstalmentOrEnrolmentIsStillOpen() throws Exception {
        String x = hire("Gone", "gone@corp.test", "2020-01-05"); pay(x, "30000.00");
        owner(post(BASE + "/payroll/employees/" + x + "/loans"), "{\"kind\":\"LOAN\",\"principal\":\"2000.00\",\"instalments\":2,\"firstMonth\":\"2025-03\"}", 201);
        owner(post(BASE + "/employees/" + x + "/terminate"), "{\"exitDate\":\"2025-02-20\"}", 200);
        JsonNode run = calc(M);                                                      // no NEGATIVE_NET for the leaver: the month's run still calculates for everyone else
        assertThat(slipOf(M, x)).isNull();
        assertThat(run.get("employeeCount").asInt()).isEqualTo(1);      // only the monthly person
    }

    @Test void leaveInAGapOnAnotherCalendarIsNotDeductedTwice() throws Exception {
        String x = hire("Gap", "gap@corp.test", "2020-01-05"); pay(x, "31000.00");
        move(x, weekly, "2025-03-08"); move(x, null, "2025-03-15");                      // weekly for 8-14 March only
        String unpaid = owner(post(BASE + "/leave-types"), "{\"name\":\"Unpaid\",\"daysPerYear\":0,\"paid\":false}", 201).get("id").asText();
        var lr = new com.prowosma.backend.hr.model.HrLeaveRequest();      // Mon 10 to Wed 12 March 2025
        lr.setOrganizationId(workspaceId); lr.setEmployeeId(x); lr.setTypeId(unpaid); lr.setFromDate("2025-03-10"); lr.setToDate("2025-03-12"); lr.setHalves(6); lr.setStatus("APPROVED");
        mongoTemplate.insert(lr);
        calc(M); calc(key("2025-03-08"));
        assertThat(slipOf(M, x).get("lopDays").decimalValue()).isEqualByComparingTo("0");                // the default March slip pays 1-7 and 15-31 only
        assertThat(slipOf(M, x).get("employedDays").asInt()).isEqualTo(24);
        assertThat(slipOf(key("2025-03-08"), x).get("lopDays").decimalValue()).isEqualByComparingTo("3");
    }

    @Test void calendarSettingsAreChecked() throws Exception {
        assertThat(code(post(BASE + "/payroll/calendars"), "{\"name\":\"Bad\",\"frequency\":\"DAILY\"}", 400)).contains("INVALID_FREQUENCY");
        assertThat(code(post(BASE + "/payroll/calendars"), "{\"name\":\"Bad\",\"frequency\":\"WEEKLY\"}", 400)).contains("INVALID_ANCHOR");
        assertThat(code(post(BASE + "/payroll/calendars"), "{\"name\":\"Bad\",\"frequency\":\"WEEKLY\",\"anchorDate\":\"2025-03-01\",\"payDay\":20}", 400)).contains("INVALID_PAY_DAY");
        assertThat(code(post(BASE + "/payroll/calendars"), "{\"name\":\"weekly crew\",\"frequency\":\"WEEKLY\",\"anchorDate\":\"2025-03-01\"}", 409)).contains("NAME_EXISTS");
        calc(key("2025-03-01"));
        assertThat(code(put(BASE + "/payroll/calendars/" + weekly), "{\"frequency\":\"FORTNIGHTLY\"}", 409)).contains("CALENDAR_IN_USE");
        assertThat(code(put(BASE + "/payroll/calendars/" + weekly), "{\"anchorDate\":\"2025-03-02\"}", 409)).contains("CALENDAR_IN_USE");
        owner(put(BASE + "/payroll/calendars/" + weekly), "{\"payDay\":5}", 200);       // the pay day can still change
        JsonNode spare = calendar("Spare", "WEEKLY", "2025-03-01", 0);
        owner(put(BASE + "/payroll/calendars/" + spare.get("id").asText()), "{\"active\":false}", 200);
        assertThat(code(post(BASE + "/payroll/runs/" + spare.get("code").asText() + "~2025-03-08/calculate"), null, 409)).contains("CALENDAR_INACTIVE");
        assertThat(code(put(BASE + "/payroll/calendars/" + weekly), "{\"active\":false}", 409)).contains("CALENDAR_HAS_PEOPLE");
    }

    @Test void arrearsAreRefusedForSomeoneOnAnotherCalendarRatherThanSkippedSilently() throws Exception {
        assertThat(code(post(BASE + "/payroll/employees/" + w + "/arrears/preview"), "{\"effectiveFrom\":\"2025-03\",\"targetMonth\":\"2025-05\",\"monthlyBasic\":\"60000.00\",\"items\":[]}", 409)).contains("ARREARS_CALENDAR");
    }

    @Test void inputCutOffFollowsThePersonsOwnCalendar() throws Exception {
        owner(put(BASE + "/payroll/calendars/" + weekly), "{\"inputCutoffDay\":5}", 200);
        // March 2025 closed on the 5th for the weekly crew; the owner is a workspace administrator so can still change it, the monthly default has no cut-off at all
        owner(post(BASE + "/payroll/employees/" + w + "/adjustments"), "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\"Admin late\",\"amount\":\"1.00\"}", 201);
        MvcResult asPayrollAdmin = call(put(BASE + "/payroll/admins"), ownerToken(), workspaceId, "{\"email\":\"" + memberEmail + "\",\"admin\":true}");
        assertThat(asPayrollAdmin.getResponse().getStatus()).isEqualTo(200);
        MvcResult late = call(post(BASE + "/payroll/employees/" + w + "/adjustments"), memberToken(), workspaceId, "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\"Late\",\"amount\":\"1.00\"}");
        assertThat(late.getResponse().getContentAsString()).contains("INPUT_CUTOFF");
        MvcResult ok = call(post(BASE + "/payroll/employees/" + d + "/adjustments"), memberToken(), workspaceId, "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\"Fine\",\"amount\":\"1.00\"}");
        assertThat(ok.getResponse().getStatus()).isEqualTo(201);
    }

    @Test void anotherWorkspacesCalendarCannotBeUsedOrChanged() throws Exception {
        MvcResult theirs = call(post(BASE + "/payroll/calendars"), otherOwnerToken(), otherWorkspaceId, "{\"name\":\"Theirs\",\"frequency\":\"WEEKLY\",\"anchorDate\":\"2025-03-01\"}");
        assertThat(theirs.getResponse().getStatus()).isEqualTo(201);
        String theirId = om.readTree(theirs.getResponse().getContentAsString()).get("id").asText();
        String x = hire("Ex", "x@corp.test", "2020-01-05");
        assertThat(code(put(BASE + "/payroll/employees/" + x + "/calendar"), "{\"calendarId\":\"" + theirId + "\",\"effectiveFrom\":\"2025-03-01\"}", 404)).contains("NOT_FOUND");
        MvcResult edit = call(put(BASE + "/payroll/calendars/" + weekly), otherOwnerToken(), otherWorkspaceId, "{\"payDay\":9}");
        assertThat(edit.getResponse().getStatus()).isEqualTo(404);
        for (JsonNode c : owner(get(BASE + "/payroll/calendars"), null, 200)) assertThat(c.get("id").asText()).isNotEqualTo(theirId);
    }

    @Test void payrollAdministratorsOnlyAndNotForYourself() throws Exception {
        MvcResult m = call(get(BASE + "/payroll/calendars"), memberToken(), workspaceId, null);
        assertThat(m.getResponse().getStatus()).isGreaterThanOrEqualTo(403);
        MvcResult n = call(post(BASE + "/payroll/calendars"), memberToken(), workspaceId, "{\"name\":\"Mine\",\"frequency\":\"MONTHLY\"}");
        assertThat(n.getResponse().getStatus()).isGreaterThanOrEqualTo(403);
    }

    @Test void aMonthWithFiveWeeklyPeriodsTakesTheOneOffAndTheInstalmentExactlyOnce() throws Exception {
        owner(post(BASE + "/payroll/employees/" + w + "/adjustments"), "{\"month\":\"2025-05\",\"kind\":\"EARNING\",\"name\":\"Bonus\",\"amount\":\"500.00\"}", 201);
        owner(post(BASE + "/payroll/employees/" + w + "/loans"), "{\"kind\":\"LOAN\",\"principal\":\"2000.00\",\"instalments\":2,\"firstMonth\":\"2025-05\"}", 201);
        // weeks ending Friday 2, 9, 16, 23 and 30 May: five periods end in May, the last one closes it
        String[] starts = {"2025-04-26", "2025-05-03", "2025-05-10", "2025-05-17", "2025-05-24"};
        BigDecimal bonus = BigDecimal.ZERO, loan = BigDecimal.ZERO; int closing = 0;
        for (String st : starts) {
            JsonNode run = calc(key(st));
            assertThat(run.get("month").asText()).isEqualTo("2025-05");
            if (run.get("closing").asBoolean()) closing++;
            JsonNode slip = slipOf(key(st), w);
            bonus = bonus.add(lineSum(slip, "Bonus")); loan = loan.add(lineSum(slip, "Loan recovery"));
            approve(key(st));
        }
        assertThat(closing).isEqualTo(1);
        assertThat(bonus).isEqualByComparingTo("500.00"); assertThat(loan).isEqualByComparingTo("1000.00");
        assertThat(mongoTemplate.count(new Query(Criteria.where("status").is("DEDUCTED")), "pay_loan_instalments")).isEqualTo(1);
    }

    @Test void movingFromMonthlyToWeeklyPaysEveryDayOnceAndNeverTwice() throws Exception {
        String x = hire("Mover", "m@corp.test", "2020-01-05"); pay(x, "52000.00");
        move(x, weekly, "2025-03-01");
        assertThat(calc("2025-02").get("employeeCount").asInt()).isEqualTo(3);        // February is still the monthly runs for all three: the weekly calendar starts on 1 March
        assertThat(slipOf("2025-02", x)).isNotNull();
        assertThat(slipOf(key("2025-03-01"), x)).isNull(); calc(key("2025-03-01")); assertThat(slipOf(key("2025-03-01"), x)).isNotNull();
        calc(M);
        assertThat(slipOf(M, x)).isNull();                                                // March is paid by the weekly runs, not by the monthly one
        assertThat(slipOf(M, d)).isNotNull();
    }
}
