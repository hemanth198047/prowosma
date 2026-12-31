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
import com.prowosma.backend.hr.payroll.HrPayroll;
import com.prowosma.backend.hr.payroll.PaySettings;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Payroll: components, pay assignments, runs, approvals and payslips through the HTTP API with an embedded database (no real MongoDB). */
class HrPayrollApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"pay_claim_categories", "pay_grades", "pay_structures", "pay_placement_rules", "pay_changes", "hr_attendance", "hr_overtime_approvals", "hr_overtime_policy", "hr_shifts", "hr_shift_assignments", "hr_attendance_lop", "hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_leave_types", "hr_leave_balances", "hr_leave_requests", "hr_holidays", "pay_components", "pay_assignments", "pay_settings", "pay_admins", "pay_runs", "pay_slips", "pay_adjustments", "pay_loans", "pay_loan_instalments", "pay_settlements", "pay_claims", "workspace_configs"};
    @Autowired ObjectMapper om;
    String me;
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
    String hire(String first, String email, String joinDate) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"" + joinDate + "\"}", 201).get("id").asText();
    }
    String comp(String name, String kind, String calc, String percent) throws Exception {
        return owner(post(BASE + "/payroll/components"), "{\"name\":\"" + name + "\",\"kind\":\"" + kind + "\",\"calc\":\"" + calc + "\"" + (percent == null ? "" : ",\"percent\":" + percent) + "}", 201).get("id").asText();
    }
    String hra, transport, pf, ins, welfare;
    String standardItems() { return "[{\"componentId\":\"" + hra + "\"},{\"componentId\":\"" + transport + "\",\"amount\":\"1550.00\"},{\"componentId\":\"" + pf + "\"},{\"componentId\":\"" + ins + "\",\"amount\":\"500.00\"},{\"componentId\":\"" + welfare + "\"}]"; }
    JsonNode assign(String emp, String month, String basic, String items) throws Exception {
        return owner(post(BASE + "/payroll/employees/" + emp + "/assignments"), "{\"effectiveMonth\":\"" + month + "\",\"monthlyBasic\":\"" + basic + "\",\"items\":" + items + "}", 201);
    }
    Map<String, JsonNode> slips(String month) throws Exception {
        Map<String, JsonNode> out = new HashMap<>();
        for (JsonNode s : owner(get(BASE + "/payroll/runs/" + month + "/payslips"), null, 200)) out.put(s.get("employeeId").asText(), s);
        return out;
    }
    void eq(JsonNode n, String field, String expected) { assertThat(n.get(field).decimalValue()).as(field).isEqualByComparingTo(expected); }
    JsonNode line(JsonNode slip, String name) { for (JsonNode l : slip.get("lines")) if (name.equals(l.get("name").asText())) return l; throw new AssertionError("no line " + name); }
    JsonNode calc(String month) throws Exception { return owner(post(BASE + "/payroll/runs/" + month + "/calculate"), null, 200); }

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        me = hire("Me", memberEmail, "2020-01-05");
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"INR\",\"requireExceptionApproval\":false}", 200);
        hra = comp("HRA", "EARNING", "PERCENT_OF_BASIC", "40");
        transport = comp("Transport", "EARNING", "FIXED", null);
        pf = comp("Retirement fund", "DEDUCTION", "PERCENT_OF_BASIC", "12");
        ins = comp("Insurance", "DEDUCTION", "FIXED", null);
        welfare = comp("Welfare", "DEDUCTION", "PERCENT_OF_GROSS", "1");
    }

    @Test void handWorkedAmountsForFullMonthLossOfPayJoinerLeaverAndRounding() throws Exception {
        String unpaid = owner(post(BASE + "/leave-types"), "{\"name\":\"Unpaid\",\"daysPerYear\":0,\"paid\":false}", 201).get("id").asText();
        String a = hire("Full", "a@corp.test", "2020-01-05"), b = hire("Lop", "b@corp.test", "2020-01-05"), cc = hire("Joiner", "c@corp.test", "2025-03-16");
        String d = hire("Odd", "d@corp.test", "2025-03-20"), e = hire("Leaver", "e@corp.test", "2020-01-05"), gone = hire("Gone", "gone@corp.test", "2020-01-05");
        for (String x : List.of(a, b, cc, e)) assign(x, M, "31000.00", standardItems());
        assign(d, M, "10000.00", standardItems());
        assign(gone, "2025-01", "9000.00", "[]");
        owner(post(BASE + "/employees/" + e + "/terminate"), "{\"exitDate\":\"2025-03-10\"}", 200);
        owner(post(BASE + "/employees/" + gone + "/terminate"), "{\"exitDate\":\"2025-02-20\"}", 200);
        var lr = new com.prowosma.backend.hr.model.HrLeaveRequest();      // Mon 10 to Wed 12 March 2025: 3 working days of unpaid leave
        lr.setOrganizationId(workspaceId); lr.setEmployeeId(b); lr.setTypeId(unpaid); lr.setFromDate("2025-03-10"); lr.setToDate("2025-03-12"); lr.setHalves(6); lr.setStatus("APPROVED");
        mongoTemplate.insert(lr);
        var pending = new com.prowosma.backend.hr.model.HrLeaveRequest();  // a pending request must not cost anything
        pending.setOrganizationId(workspaceId); pending.setEmployeeId(a); pending.setTypeId(unpaid); pending.setFromDate("2025-03-17"); pending.setToDate("2025-03-18"); pending.setHalves(4); pending.setStatus("PENDING");
        mongoTemplate.insert(pending);

        JsonNode run = calc(M);
        assertThat(run.get("status").asText()).isEqualTo("CALCULATED"); assertThat(run.get("employeeCount").asInt()).isEqualTo(5);
        Map<String, JsonNode> s = slips(M);
        // full month: 31,000 + 40% HRA 12,400 + transport 1,550 = 44,950; retirement 12% of basic 3,720 + insurance 500 + welfare 1% of gross 449.50 = 4,669.50
        eq(s.get(a), "gross", "44950.00"); eq(s.get(a), "totalDeductions", "4669.50"); eq(s.get(a), "net", "40280.50");
        eq(line(s.get(a), "Basic"), "amount", "31000.00"); eq(line(s.get(a), "Welfare"), "amount", "449.50");
        // 3 unpaid days: payable 28/31 -> basic 28,000, HRA 11,200, transport 1,400, gross 40,600; retirement 3,360 + 500 + welfare 406 = 4,266
        eq(s.get(b), "lopDays", "3"); eq(s.get(b), "payableDays", "28"); eq(s.get(b), "gross", "40600.00"); eq(s.get(b), "totalDeductions", "4266.00"); eq(s.get(b), "net", "36334.00");
        // joined 16 March: 16 of 31 days -> basic 16,000, HRA 6,400, transport 800; the fixed insurance is not prorated
        eq(s.get(cc), "gross", "23200.00"); eq(line(s.get(cc), "Insurance"), "amount", "500.00"); eq(s.get(cc), "employedDays", "16");
        // joined 20 March: 12 of 31 days; 10,000 * 12/31 = 3,870.967... -> 3,870.97; HRA 40% of that = 1,548.388 -> 1,548.39
        eq(line(s.get(d), "Basic"), "amount", "3870.97"); eq(line(s.get(d), "HRA"), "amount", "1548.39");
        // left 10 March: 10 of 31 days
        eq(line(s.get(e), "Basic"), "amount", "10000.00");
        assertThat(s).doesNotContainKey(gone);
        // totals reconcile with the payslips
        BigDecimal net = BigDecimal.ZERO, gross = BigDecimal.ZERO;
        for (JsonNode x : s.values()) { net = net.add(x.get("net").decimalValue()); gross = gross.add(x.get("gross").decimalValue()); }
        eq(run, "totalNet", net.toPlainString()); eq(run, "totalGross", gross.toPlainString());
        // every line says how it was worked out
        assertThat(line(s.get(a), "HRA").get("basis").asText()).contains("40% of basic 31000.00");
        // calculating again gives the same figures, and doesn't duplicate payslips
        calc(M);
        assertThat(slips(M)).hasSize(5);
        eq(slips(M).get(b), "net", "36334.00");
    }

    @Test void approvalIsRefusedWhenUnpaidDaysWereConfirmedAfterTheRunWasCalculated() throws Exception {
        String x = hire("Att", "att2@corp.test", "2020-01-05");
        assign(x, M, "31000.00", standardItems());
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        calc(M);
        owner(put(BASE + "/attendance/unpaid-days"), "{\"employeeId\":\"" + x + "\",\"month\":\"" + M + "\",\"days\":\"2\",\"reason\":\"Absent\"}", 200);
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/approve"), ownerToken(), workspaceId, null))).contains("STALE_RUN");
        calc(M);
        eq(slips(M).get(x), "lopDays", "2");
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
    }

    @Test void confirmedUnpaidDaysAddToUnpaidLeaveButApprovalStopsWhenLeaveLaterCoversAConfirmedDay() throws Exception {
        mongoTemplate.remove(new Query(), "hr_leave_requests");
        String x = hire("Att", "att3@corp.test", "2020-01-05");
        assign(x, M, "31000.00", standardItems());
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        String shift = owner(post(BASE + "/shifts"), "{\"name\":\"Mon\",\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"workdays\":[1],\"timezone\":\"UTC\"}", 201).get("id").asText();
        owner(post(BASE + "/employees/" + x + "/shift"), "{\"shiftId\":\"" + shift + "\",\"effectiveFrom\":\"2020-01-06\"}", 201);
        String unpaid = owner(post(BASE + "/leave-types"), "{\"name\":\"Unpaid\",\"daysPerYear\":0,\"paid\":false}", 201).get("id").asText();
        unpaidLeave(x, unpaid, "2025-03-03");
        // Mondays 10, 17, 24 and 31 March 2025 are absent: attendance suggests 4, the 3rd is the unpaid leave
        JsonNode row = owner(get(BASE + "/attendance/unpaid-days?month=" + M), null, 200).get("rows").get(0);
        assertThat(new BigDecimal(row.get("suggestedDays").asText())).isEqualByComparingTo("4");
        owner(put(BASE + "/attendance/unpaid-days"), "{\"employeeId\":\"" + x + "\",\"month\":\"" + M + "\",\"days\":\"4\",\"reason\":\"Absent four Mondays\"}", 200);
        calc(M);
        eq(slips(M).get(x), "lopDays", "5");                       // 1 unpaid leave day + 4 confirmed days: different days, so they add up
        // more unpaid leave is approved for one of the days HR already confirmed
        unpaidLeave(x, unpaid, "2025-03-10");
        calc(M);
        eq(slips(M).get(x), "lopDays", "6");                       // counted twice
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/approve"), ownerToken(), workspaceId, null))).contains("UNPAID_DAYS_CHANGED");
        owner(put(BASE + "/attendance/unpaid-days"), "{\"employeeId\":\"" + x + "\",\"month\":\"" + M + "\",\"days\":\"3\",\"reason\":\"Leave now covers the 10th\"}", 200);
        calc(M);
        eq(slips(M).get(x), "lopDays", "5");
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
    }
    void unpaidLeave(String emp, String type, String date) {
        var lr = new com.prowosma.backend.hr.model.HrLeaveRequest();
        lr.setOrganizationId(workspaceId); lr.setEmployeeId(emp); lr.setTypeId(type); lr.setFromDate(date); lr.setToDate(date); lr.setHalves(2); lr.setStatus("APPROVED");
        mongoTemplate.save(lr);
    }

    @Test void unpaidDaysHrConfirmedFromAttendanceReduceThePayableDaysAndOnlyThoseDays() throws Exception {
        String x = hire("Att", "att@corp.test", "2020-01-05"), y = hire("Plain", "plain@corp.test", "2020-01-05");
        assign(x, M, "31000.00", standardItems()); assign(y, M, "31000.00", standardItems());
        assertThat(raw(call(put(BASE + "/attendance/unpaid-days"), ownerToken(), workspaceId, "{\"employeeId\":\"" + x + "\",\"month\":\"" + M + "\",\"days\":\"3.5\"}"))).as("a reason is needed").contains("INVALID_REASON");
        assertThat(raw(call(put(BASE + "/attendance/unpaid-days"), ownerToken(), workspaceId, "{\"employeeId\":\"" + x + "\",\"month\":\"" + M + "\",\"days\":\"3.3\",\"reason\":\"r\"}"))).contains("INVALID_DAYS");
        assertThat(call(put(BASE + "/attendance/unpaid-days"), memberToken(), workspaceId, "{}").getResponse().getStatus()).isEqualTo(403);
        owner(put(BASE + "/attendance/unpaid-days"), "{\"employeeId\":\"" + x + "\",\"month\":\"" + M + "\",\"days\":\"3.5\",\"reason\":\"Absent without leave, checked with the manager\"}", 200);
        calc(M);
        Map<String, JsonNode> s = slips(M);
        eq(s.get(x), "lopDays", "3.5"); eq(s.get(x), "payableDays", "27.5");
        eq(s.get(y), "lopDays", "0"); eq(s.get(y), "payableDays", "31");
        // basic 31,000 * 27.5 / 31 = 27,500
        eq(line(s.get(x), "Basic"), "amount", "27500.00");
        // withdrawing the confirmation (zero days) restores the full month on the next calculation
        owner(put(BASE + "/attendance/unpaid-days"), "{\"employeeId\":\"" + x + "\",\"month\":\"" + M + "\",\"days\":\"0\"}", 200);
        calc(M);
        eq(slips(M).get(x), "lopDays", "0");
        // once payroll for that month or a later one is approved, the days are frozen
        var run = new com.prowosma.backend.hr.payroll.PayrollRun(); run.setId(workspaceId + ":2025-05"); run.setOrganizationId(workspaceId); run.setMonth("2025-05"); run.setStatus("APPROVED");
        mongoTemplate.insert(run);
        assertThat(raw(call(put(BASE + "/attendance/unpaid-days"), ownerToken(), workspaceId, "{\"employeeId\":\"" + x + "\",\"month\":\"" + M + "\",\"days\":\"1\",\"reason\":\"late\"}"))).contains("PAYROLL_APPROVED");
    }

    @Test void peopleWithoutPayAreSkippedOutLoudAndNegativePayRefusesTheWholeRun() throws Exception {
        String a = hire("Paid", "a@corp.test", "2020-01-05"), nopay = hire("Nopay", "np@corp.test", "2020-01-05");
        assign(a, M, "20000.00", "[]");
        JsonNode run = calc(M);
        assertThat(run.get("skipped").toString()).contains(nopay).contains("NO_PAY_ASSIGNMENT");
        assertThat(run.get("skipped").toString()).as("the member's own record has no pay either").contains(me);
        String neg = hire("Neg", "neg@corp.test", "2020-01-05");
        assign(neg, M, "1000.00", "[{\"componentId\":\"" + ins + "\",\"amount\":\"5000.00\"}]");
        MvcResult r = call(post(BASE + "/payroll/runs/" + M + "/calculate"), ownerToken(), workspaceId, null);
        assertThat(status(r)).isEqualTo(409); assertThat(raw(r)).contains("NEGATIVE_NET");
        assertThat(slips(M)).as("the earlier good calculation is untouched").hasSize(1);
        assertThat(owner(get(BASE + "/payroll/runs/" + M), null, 200).get("status").asText()).isEqualTo("CALCULATED");
    }

    @Test void approvalNeedsADifferentPersonUnlessTheWorkspaceSaysOtherwise() throws Exception {
        assign(hire("Paid", "a@corp.test", "2020-01-05"), M, "20000.00", "[]");
        calc(M);
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/approve"), ownerToken(), workspaceId, null))).contains("can't also approve");
        assertThat(status(asMember(post(BASE + "/payroll/runs/" + M + "/approve"), null))).as("not a payroll administrator").isEqualTo(403);
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        JsonNode done = json(asMember(post(BASE + "/payroll/runs/" + M + "/approve"), null));
        assertThat(done.get("status").asText()).isEqualTo("APPROVED"); assertThat(done.get("approvedBy").asText()).isEqualTo(memberEmail);
        // a single-admin workspace can turn the control off
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        assign(hire("Two", "t@corp.test", "2020-01-05"), "2025-04", "10000.00", "[]");
        calc("2025-04");
        owner(post(BASE + "/payroll/runs/2025-04/approve"), null, 200);
    }

    @Test void anApprovedRunCannotBeRecalculatedOrQuietlyRevised() throws Exception {
        String a = hire("Paid", "a@corp.test", "2020-01-05");
        assign(a, M, "20000.00", "[]");
        calc(M);
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/calculate"), ownerToken(), workspaceId, null))).contains("RUN_APPROVED");
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 409);
        assertThat(raw(call(post(BASE + "/payroll/employees/" + a + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-02\",\"monthlyBasic\":\"99999.00\"}"))).contains("PAYROLL_LOCKED");
        assertThat(raw(call(post(BASE + "/payroll/employees/" + a + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"" + M + "\",\"monthlyBasic\":\"99999.00\"}"))).contains("PAYROLL_LOCKED");
        assign(a, "2025-04", "25000.00", "[]");                         // a raise is a new version from a later month
        assertThat(raw(call(post(BASE + "/payroll/employees/" + a + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-04\",\"monthlyBasic\":\"26000.00\"}"))).contains("REVISION_EXISTS");
        assertThat(owner(get(BASE + "/payroll/employees/" + a + "/assignments"), null, 200).size()).isEqualTo(2);
        eq(slips(M).get(a), "net", "20000.00");                         // the approved payslip is as it was
        calc("2025-04");
        eq(slips("2025-04").get(a), "net", "25000.00");                  // the raise applies from April
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"USD\"}", 409);
    }

    @Test void aPayslipPdfPrintsTheStoredFiguresAndFollowsTheSameAccessAsTheScreen() throws Exception {
        String boss = me;
        String rep = hire("Report", "report@corp.test", "2020-01-05");
        owner(put(BASE + "/employees/" + rep), "{\"managerId\":\"" + boss + "\"}", 200);
        assign(boss, M, "50000.00", "[]"); assign(rep, M, "30000.00", "[]");
        calc(M);
        String bossSlip = slips(M).get(boss).get("id").asText(), repSlip = slips(M).get(rep).get("id").asText();
        assertThat(status(asMember(get(BASE + "/payroll/payslips/" + bossSlip + "/pdf"), null))).as("not approved yet").isEqualTo(404);
        byte[] draft = call(get(BASE + "/payroll/payslips/" + repSlip + "/pdf"), ownerToken(), workspaceId, null).getResponse().getContentAsByteArray();   // payroll admins can see a draft, and the PDF says so
        try (org.apache.pdfbox.pdmodel.PDDocument d = org.apache.pdfbox.Loader.loadPDF(draft)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(d);
            assertThat(text).contains("DRAFT - NOT APPROVED").contains("has not been approved").doesNotContain("from the approved payroll run");
        }
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        MvcResult mine = asMember(get(BASE + "/payroll/payslips/" + bossSlip + "/pdf"), null);
        assertThat(status(mine)).isEqualTo(200);
        assertThat(mine.getResponse().getContentType()).isEqualTo("application/pdf");
        assertThat(mine.getResponse().getHeader("Content-Disposition")).contains("Payslip-" + M);
        byte[] bytes = mine.getResponse().getContentAsByteArray();
        try (org.apache.pdfbox.pdmodel.PDDocument d = org.apache.pdfbox.Loader.loadPDF(bytes)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(d);
            assertThat(text).contains("Payslip for " + M).contains("Basic").contains("50000.00").contains("Net pay").doesNotContain("30000").doesNotContain("DRAFT").contains("from the approved payroll run");
        }
        assertThat(status(asMember(get(BASE + "/payroll/payslips/" + repSlip + "/pdf"), null))).as("a manager doesn't get a report's pay").isEqualTo(404);
        assertThat(status(call(get(BASE + "/payroll/payslips/" + repSlip + "/pdf"), ownerToken(), workspaceId, null))).isEqualTo(200);
    }

    @Test void salaryIsVisibleOnlyToPayrollAdminsAndToEmployeesForTheirOwnApprovedPayslips() throws Exception {
        String boss = me;
        String rep = hire("Report", "report@corp.test", "2020-01-05");
        owner(put(BASE + "/employees/" + rep), "{\"managerId\":\"" + boss + "\"}", 200);
        assign(boss, M, "50000.00", "[]"); assign(rep, M, "30000.00", "[]");
        calc(M);
        String bossSlip = slips(M).get(boss).get("id").asText(), repSlip = slips(M).get(rep).get("id").asText();
        // before approval an employee sees nothing
        assertThat(status(asMember(get(BASE + "/payroll/payslips/" + bossSlip), null))).isEqualTo(404);
        assertThat(asMember(get(BASE + "/payroll/my-payslips"), null).getResponse().getContentAsString()).isEqualTo("[]");
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        assertThat(raw(asMember(get(BASE + "/payroll/my-payslips"), null))).contains("50000.00").doesNotContain("30000");
        assertThat(status(asMember(get(BASE + "/payroll/payslips/" + bossSlip), null))).isEqualTo(200);
        assertThat(status(asMember(get(BASE + "/payroll/payslips/" + repSlip), null))).as("a manager doesn't see their report's pay").isEqualTo(404);
        assertThat(status(asMember(get(BASE + "/payroll/employees/" + rep + "/assignments"), null))).isEqualTo(404);
        assertThat(status(asMember(get(BASE + "/payroll/employees/" + boss + "/assignments"), null))).as("own pay history").isEqualTo(200);
        for (String path : List.of("/payroll/runs", "/payroll/runs/" + M, "/payroll/runs/" + M + "/payslips", "/payroll/components", "/payroll/settings", "/payroll/admins"))
            assertThat(status(asMember(get(BASE + path), null))).as(path).isIn(403, 404);
        assertThat(status(asMember(post(BASE + "/payroll/runs/" + M + "/calculate"), null))).isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/payroll/components"), "{\"name\":\"x\",\"kind\":\"EARNING\",\"calc\":\"FIXED\"}"))).isEqualTo(403);
        // an HR administrator is not a payroll administrator
        owner(put(BASE + "/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        assertThat(status(asMember(get(BASE + "/payroll/runs"), null))).isEqualTo(403);
        assertThat(status(asMember(get(BASE + "/payroll/runs/" + M + "/payslips"), null))).isEqualTo(403);
        // salary never shows up in the HR record, the directory, the org chart or the history
        for (String path : List.of("/employees/" + rep, "/employees", "/org-chart", "/employees/" + rep + "/history", "/employees/" + boss + "/history"))
            assertThat(raw(call(get(BASE + path), ownerToken(), workspaceId, null))).as(path).doesNotContain("30000").doesNotContain("50000").doesNotContain("monthlyBasic").doesNotContain("\"net\"");
        // only a workspace admin hands out payroll access
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        assertThat(status(asMember(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":false}"))).isEqualTo(403);
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"nobody@nowhere.test\",\"admin\":true}", 400);
    }

    @Test void simultaneousCalculationsLeaveOneConsistentRunAndOnlyOneApprovalWins() throws Exception {
        for (int i = 0; i < 5; i++) assign(hire("P" + i, "p" + i + "@corp.test", "2020-01-05"), M, "10000.00", "[]");
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<Integer>> fs = new ArrayList<>();
        for (int i = 0; i < 4; i++) fs.add(pool.submit(() -> status(call(post(BASE + "/payroll/runs/" + M + "/calculate"), ownerToken(), workspaceId, null))));
        int ok = 0; for (Future<Integer> f : fs) { int st = f.get(90, TimeUnit.SECONDS); assertThat(st).isIn(200, 409); if (st == 200) ok++; }
        assertThat(ok).isGreaterThanOrEqualTo(1);
        assertThat(slips(M)).hasSize(5);
        assertThat(owner(get(BASE + "/payroll/runs/" + M), null, 200).get("status").asText()).isEqualTo("CALCULATED");
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        List<Future<Integer>> as = new ArrayList<>();
        for (int i = 0; i < 4; i++) as.add(pool.submit(() -> status(call(post(BASE + "/payroll/runs/" + M + "/approve"), ownerToken(), workspaceId, null))));
        int approved = 0; for (Future<Integer> f : as) if (f.get(90, TimeUnit.SECONDS) == 200) approved++;
        pool.shutdown();
        assertThat(approved).isEqualTo(1);
    }

    @Test void inputsAreValidated() throws Exception {
        String a = hire("Paid", "a@corp.test", "2020-01-05");
        owner(post(BASE + "/payroll/components"), "{\"name\":\"Bad\",\"kind\":\"EARNING\",\"calc\":\"PERCENT_OF_GROSS\",\"percent\":5}", 400);
        owner(post(BASE + "/payroll/components"), "{\"name\":\"Bad\",\"kind\":\"EARNING\",\"calc\":\"PERCENT_OF_BASIC\",\"percent\":150}", 400);
        owner(post(BASE + "/payroll/components"), "{\"name\":\"Bad\",\"kind\":\"EARNING\",\"calc\":\"PERCENT_OF_BASIC\"}", 400);
        owner(post(BASE + "/payroll/components"), "{\"name\":\"Bad\",\"kind\":\"EARNING\",\"calc\":\"FIXED\",\"percent\":5}", 400);
        owner(post(BASE + "/payroll/components"), "{\"name\":\"HRA\",\"kind\":\"EARNING\",\"calc\":\"FIXED\"}", 409);
        owner(put(BASE + "/payroll/components/" + hra), "{\"percent\":50}", 409);
        owner(put(BASE + "/payroll/components/" + hra), "{\"taxable\":false}", 200);
        owner(post(BASE + "/payroll/employees/" + a + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"100.123\"}", 400);
        owner(post(BASE + "/payroll/employees/" + a + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"-5\"}", 400);
        owner(post(BASE + "/payroll/employees/" + a + "/assignments"), "{\"effectiveMonth\":\"March\",\"monthlyBasic\":\"100\"}", 400);
        owner(post(BASE + "/payroll/employees/" + a + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"100\",\"items\":[{\"componentId\":\"" + transport + "\"}]}", 400);       // fixed needs an amount
        owner(post(BASE + "/payroll/employees/" + a + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"100\",\"items\":[{\"componentId\":\"" + hra + "\"},{\"componentId\":\"" + hra + "\"}]}", 400);
        owner(post(BASE + "/payroll/employees/nobody/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"100\"}", 404);
        owner(post(BASE + "/payroll/runs/" + YearMonth.now().plusMonths(1) + "/calculate"), null, 400);
        owner(post(BASE + "/payroll/runs/2025-13/calculate"), null, 400);
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"XYZZY\"}", 400);
    }

    @Test void aMissingCurrencyIsRefusedNotDefaulted() throws Exception {
        mongoTemplate.remove(new Query(), "pay_settings");
        String a = hire("Paid", "a@corp.test", "2020-01-05");
        assertThat(raw(call(post(BASE + "/payroll/employees/" + a + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"100\"}"))).contains("CURRENCY_MISSING");
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/calculate"), ownerToken(), workspaceId, null))).contains("CURRENCY_MISSING");
    }

    @Test void workspacesAreIsolatedAndPayrollHasItsOwnSwitch() throws Exception {
        String a = hire("Paid", "a@corp.test", "2020-01-05");
        assign(a, M, "20000.00", "[]"); calc(M);
        String slip = slips(M).get(a).get("id").asText();
        assertThat(status(call(get(BASE + "/payroll/payslips/" + slip), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(status(call(get(BASE + "/payroll/runs/" + M), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(status(call(get(BASE + "/payroll/employees/" + a + "/assignments"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(json(call(get(BASE + "/payroll/components"), otherOwnerToken(), otherWorkspaceId, null)).size()).isZero();
        owner(post("/api/admin/features"), "{\"key\":\"payroll\",\"enabled\":false}", 200);
        MvcResult off = call(get(BASE + "/payroll/runs"), ownerToken(), workspaceId, null);
        assertThat(status(off)).isEqualTo(404); assertThat(raw(off)).contains("FEATURE_DISABLED");
        assertThat(status(call(get(BASE + "/employees"), ownerToken(), workspaceId, null))).as("HR itself stays on").isEqualTo(200);
        assertThat(owner(get(BASE + "/status"), null, 200).get("payroll").get("enabled").asBoolean()).isFalse();
    }

    String adj(String emp, String kind, String name, String amount) throws Exception {
        return owner(post(BASE + "/payroll/employees/" + emp + "/adjustments"), "{\"month\":\"" + M + "\",\"kind\":\"" + kind + "\",\"name\":\"" + name + "\",\"amount\":\"" + amount + "\"}", 201).get("id").asText();
    }

    @Test void oneOffEarningsAndDeductionsFlowIntoGrossAndNetWithHandWorkedAmounts() throws Exception {
        String a = hire("Full", "a@corp.test", "2020-01-05");
        assign(a, M, "31000.00", standardItems());
        String bonus = adj(a, "EARNING", "Spot bonus", "5000.00");
        adj(a, "DEDUCTION", "Equipment recovery", "1000.00");
        calc(M);
        JsonNode s = slips(M).get(a);
        // gross 44,950 + 5,000 one-off = 49,950; welfare 1% of gross = 499.50; deductions 3,720 + 500 + 499.50 + 1,000 = 5,719.50; net 44,230.50
        eq(s, "gross", "49950.00"); eq(s, "totalDeductions", "5719.50"); eq(s, "net", "44230.50");
        eq(line(s, "Spot bonus"), "amount", "5000.00"); assertThat(line(s, "Spot bonus").get("basis").asText()).contains("one-off");
        // voiding it takes it out again, but only after recalculating, and approval is refused until then
        owner(post(BASE + "/payroll/adjustments/" + bonus + "/void"), null, 200);
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/approve"), ownerToken(), workspaceId, null))).contains("STALE_RUN");
        calc(M);
        eq(slips(M).get(a), "gross", "44950.00"); eq(slips(M).get(a), "net", "39280.50");
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        // once approved nothing can be added or voided for that month
        assertThat(raw(call(post(BASE + "/payroll/employees/" + a + "/adjustments"), ownerToken(), workspaceId, "{\"month\":\"" + M + "\",\"kind\":\"EARNING\",\"name\":\"Late\",\"amount\":\"1.00\"}"))).contains("PAYROLL_LOCKED");
        assertThat(raw(call(post(BASE + "/payroll/adjustments/" + bonus + "/void"), ownerToken(), workspaceId, null))).contains("PAYROLL_LOCKED");
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200).size()).isEqualTo(2);
    }

    @Test void oneOffsCanBeImportedFromCsvAllOrNothing() throws Exception {
        String a = hire("Full", "a@corp.test", "2020-01-05");
        String num = owner(get(BASE + "/employees/" + a), null, 200).path("employeeNumber").asText();
        assertThat(num).isNotBlank();
        String imp = BASE + "/payroll/adjustments/import";
        String good = "employeeNumber,month,kind,name,amount,note\n" + num + "," + M + ",EARNING,Spot bonus,5000.00,well done\n" + num + "," + M + ",DEDUCTION,Equipment,1000.00\n";
        // one bad row stops the whole file and the message names the row
        String bad = good + "NOPE-1," + M + ",EARNING,X,1.00\n" + num + "," + M + ",EARNING,Spot bonus,2.00\n";
        String msg = raw(call(post(imp), ownerToken(), workspaceId, om.writeValueAsString(java.util.Map.of("csv", bad))));
        assertThat(msg).contains("IMPORT_REJECTED").contains("row 4").contains("NOPE-1").contains("row 5").contains("twice");
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)).isEmpty();
        // a clean file saves every row, and the one-offs reach the payslip like hand-entered ones
        assertThat(owner(post(imp), om.writeValueAsString(java.util.Map.of("csv", good)), 200).get("imported").asInt()).isEqualTo(2);
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)).hasSize(2);
        assertThat(raw(call(post(imp), ownerToken(), workspaceId, om.writeValueAsString(java.util.Map.of("csv", " ")))).contains("EMPTY_FILE")).isTrue();
        // not for members, and an approved month is refused
        assertThat(status(asMember(post(imp), om.writeValueAsString(java.util.Map.of("csv", good))))).isIn(403, 404);
    }

    @Test void oneOffsAreValidatedAndOnlyForPayrollAdministratorsInTheirOwnWorkspace() throws Exception {
        String a = hire("Full", "a@corp.test", "2025-03-16");
        String path = BASE + "/payroll/employees/" + a + "/adjustments";
        owner(post(path), "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\"X\",\"amount\":\"0\"}", 400);
        owner(post(path), "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\"X\",\"amount\":\"1.234\"}", 400);
        owner(post(path), "{\"month\":\"2025-03\",\"kind\":\"BONUS\",\"name\":\"X\",\"amount\":\"1\"}", 400);
        owner(post(path), "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\" \",\"amount\":\"1\"}", 400);
        owner(post(path), "{\"month\":\"2025-02\",\"kind\":\"EARNING\",\"name\":\"X\",\"amount\":\"1\"}", 400);                       // before joining
        owner(post(path), "{\"month\":\"" + YearMonth.now().plusMonths(1) + "\",\"kind\":\"EARNING\",\"name\":\"X\",\"amount\":\"1\"}", 400);
        owner(post(BASE + "/payroll/employees/nobody/adjustments"), "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\"X\",\"amount\":\"1\"}", 404);
        String id = adj(a, "EARNING", "Fine", "10.00");
        assertThat(status(asMember(post(path), "{\"month\":\"2025-03\",\"kind\":\"EARNING\",\"name\":\"X\",\"amount\":\"1\"}"))).isEqualTo(403);
        assertThat(status(asMember(get(BASE + "/payroll/adjustments?month=" + M), null))).isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/payroll/adjustments/" + id + "/void"), null))).isEqualTo(403);
        assertThat(status(call(post(BASE + "/payroll/adjustments/" + id + "/void"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(json(call(get(BASE + "/payroll/adjustments?month=" + M), otherOwnerToken(), otherWorkspaceId, null)).size()).isZero();
        // a one-off that makes net negative refuses the whole run like any other
        assign(a, M, "1000.00", "[]");
        adj(a, "DEDUCTION", "Too much", "5000.00");
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/calculate"), ownerToken(), workspaceId, null))).contains("NEGATIVE_NET");
    }

    @Test void arrearsAreTheNetDifferenceForEachPaidMonthAndLandInTheTargetMonthOnce() throws Exception {
        String a = hire("Full", "a@corp.test", "2020-01-05");
        String items = "[{\"componentId\":\"" + hra + "\"},{\"componentId\":\"" + pf + "\"}]";
        assign(a, "2025-01", "10000.00", items);
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        for (String m : List.of("2025-01", "2025-02")) { calc(m); owner(post(BASE + "/payroll/runs/" + m + "/approve"), null, 200); }
        eq(slips("2025-01").get(a), "net", "12800.00");                        // 10,000 + 40% HRA 4,000 - 12% retirement 1,200
        String body = "{\"effectiveFrom\":\"2024-12\",\"targetMonth\":\"" + M + "\",\"monthlyBasic\":\"12000.00\",\"items\":" + items + "}";
        JsonNode prev = owner(post(BASE + "/payroll/employees/" + a + "/arrears/preview"), body, 200);
        assertThat(prev.get("months").get(0).get("skipped").asText()).as("December was never paid").isEqualTo("NOT_PAID_THIS_MONTH");
        // revised: 12,000 + 4,800 - 1,440 = 15,360, i.e. 2,560 more for each of January and February
        eq(prev.get("months").get(1), "difference", "2560.00"); eq(prev, "totalNet", "5120.00"); assertThat(prev.get("applied").asBoolean()).isFalse();
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200).size()).as("a preview writes nothing").isZero();
        owner(post(BASE + "/payroll/employees/" + a + "/arrears"), body, 200);
        assertThat(raw(call(post(BASE + "/payroll/employees/" + a + "/arrears"), ownerToken(), workspaceId, body))).contains("ARREARS_EXIST");
        assign(a, M, "12000.00", items);                                          // the revised pay from March itself is a normal pay version
        calc(M);
        eq(slips(M).get(a), "net", "20480.00");                                   // 15,360 + 2,560 + 2,560
        assertThat(line(slips(M).get(a), "Arrears for 2025-01").get("kind").asText()).isEqualTo("EARNING");
        eq(slips("2025-01").get(a), "net", "12800.00");                           // approved months are untouched
        // a revision downward is recovered as a deduction
        String down = "{\"effectiveFrom\":\"2025-01\",\"targetMonth\":\"" + M + "\",\"monthlyBasic\":\"9000.00\",\"items\":" + items + "}";
        JsonNode d = owner(post(BASE + "/payroll/employees/" + a + "/arrears/preview"), down, 200);
        eq(d, "totalNet", "-7680.00");                                            // 11,520 is 1,280 less than the 12,800 first paid, but the earlier arrears already paid 2,560 more for each month: 3,840 comes back for each
        owner(post(BASE + "/payroll/employees/" + a + "/arrears/preview"), "{\"effectiveFrom\":\"2025-03\",\"targetMonth\":\"2025-03\",\"monthlyBasic\":\"1.00\"}", 400);
        assertThat(status(asMember(post(BASE + "/payroll/employees/" + a + "/arrears/preview"), down))).isEqualTo(403);
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        assertThat(raw(call(post(BASE + "/payroll/employees/" + a + "/arrears"), ownerToken(), workspaceId, down))).contains("PAYROLL_LOCKED");
    }

    @Test void settlementCanIncludeGratuityFromTheRuleOnFileAndRefusesWithoutOneOrBelowFiveYears() throws Exception {
        String a = hire("Leaver", "g@corp.test", "2020-01-05"), young = hire("Young", "y@corp.test", "2024-06-01");
        assign(a, "2025-01", "31000.00", "[]"); assign(young, "2025-01", "31000.00", "[]");
        for (String id : List.of(a, young)) owner(post(BASE + "/employees/" + id + "/terminate"), "{\"exitDate\":\"2025-02-15\"}", 200);
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        for (String m : List.of("2025-01", "2025-02")) { calc(m); owner(post(BASE + "/payroll/runs/" + m + "/approve"), null, 200); }
        String body = "{\"targetMonth\":\"" + M + "\",\"gratuity\":{\"reason\":\"RESIGNATION\"}}";
        assertThat(owner(post(BASE + "/payroll/employees/" + a + "/settlement"), body, 409).path("code").asText()).isEqualTo("RULE_MISSING");
        owner(post(BASE + "/payroll/statutory-rules"), "{\"kind\":\"GRATUITY\",\"jurisdiction\":\"IN\",\"effectiveFrom\":\"2025-01\",\"sourceTitle\":\"test rule\",\"sourceUrl\":\"https://example.gov.in/g\",\"verifiedOn\":\"2025-01-01\",\"parameters\":{\"daysPerYear\":\"15\",\"wageDivisor\":\"26\",\"maxAmount\":\"2000000\",\"minYears\":\"5\",\"fixedTermMinYears\":\"1\"}}", 201);
        assertThat(owner(post(BASE + "/payroll/employees/" + young + "/settlement"), body, 409).path("code").asText()).as("under five years").isEqualTo("GRATUITY_NOT_DUE");
        assertThat(owner(post(BASE + "/payroll/employees/" + a + "/settlement"), body.replace("RESIGNATION", "BORED"), 400).path("code").asText()).isEqualTo("INVALID_REASON");
        assertThat(mongoTemplate.getCollection("pay_settlements").countDocuments()).as("a refused settlement leaves nothing behind").isZero();
        JsonNode done = owner(post(BASE + "/payroll/employees/" + a + "/settlement"), body, 200);
        eq(done, "gratuity", "89423.08");                                          // 31,000 / 26 x 15 days x 5 years
        JsonNode adj = owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200);
        boolean found = false; for (JsonNode x : adj) if ("Gratuity".equals(x.path("name").asText()) && a.equals(x.path("employeeId").asText())) { found = true; eq(x, "amount", "89423.08"); }
        assertThat(found).isTrue();
        owner(post(BASE + "/payroll/employees/" + a + "/settlement/undo"), null, 200);
        for (JsonNode x : owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)) if ("Gratuity".equals(x.path("name").asText())) assertThat(x.path("voided").asBoolean()).isTrue();
    }

    @Test void fullAndFinalSettlementPaysLeaveOutRecoversLoansOnceAndReachesALeaverAfterTheyLeft() throws Exception {
        String annual = owner(post(BASE + "/leave-types"), "{\"name\":\"Annual\",\"daysPerYear\":12,\"paid\":true}", 201).get("id").asText();
        String a = hire("Leaver", "a@corp.test", "2020-01-05");
        assign(a, "2025-01", "31000.00", "[]");
        owner(post(BASE + "/payroll/employees/" + a + "/loans"), "{\"kind\":\"LOAN\",\"principal\":\"6000.00\",\"instalments\":3,\"firstMonth\":\"2025-01\"}", 201);
        owner(post(BASE + "/payroll/employees/" + a + "/settlement"), "{\"targetMonth\":\"" + M + "\"}", 409);                     // still employed
        owner(post(BASE + "/employees/" + a + "/terminate"), "{\"exitDate\":\"2025-02-15\"}", 200);
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        for (String m : List.of("2025-01", "2025-02")) { calc(m); owner(post(BASE + "/payroll/runs/" + m + "/approve"), null, 200); }
        // 15 of 28 days in February: 31,000 * 15 / 28 = 16,607.14, less the 2,000 instalment
        eq(slips("2025-02").get(a), "gross", "16607.14"); eq(slips("2025-02").get(a), "net", "14607.14");
        JsonNode pre = owner(get(BASE + "/payroll/employees/" + a + "/settlement"), null, 200);
        eq(pre, "loanOutstanding", "2000.00"); assertThat(pre.get("settled").asBoolean()).isFalse();
        assertThat(pre.get("rateBasis").asText()).contains("31000.00").contains("28 days");
        assertThat(pre.get("paidLeave").get(0).get("available").asDouble()).isEqualTo(12.0);
        owner(post(BASE + "/payroll/employees/" + a + "/settlement"), "{\"targetMonth\":\"2025-01\"}", 400);                       // before they left
        owner(post(BASE + "/payroll/employees/" + a + "/settlement"), "{\"targetMonth\":\"" + M + "\",\"encashments\":[{\"typeId\":\"" + annual + "\",\"days\":20}]}", 409);   // more than the balance
        assertThat(mongoTemplate.getCollection("pay_settlements").countDocuments()).as("a failed settlement leaves nothing behind").isZero();
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200).size()).isZero();
        assertThat(status(asMember(post(BASE + "/payroll/employees/" + a + "/settlement"), "{\"targetMonth\":\"" + M + "\"}"))).isEqualTo(403);
        JsonNode done = owner(post(BASE + "/payroll/employees/" + a + "/settlement"), "{\"targetMonth\":\"" + M + "\",\"encashments\":[{\"typeId\":\"" + annual + "\",\"days\":4.5}]}", 200);
        // 31,000 / 28 = 1,107.142857 a day; 4.5 days = 4,982.14
        eq(done, "encashmentAmount", "4982.14"); eq(done, "loanRecovered", "2000.00"); assertThat(done.get("settled").asBoolean()).isTrue();
        assertThat(owner(get(BASE + "/payroll/employees/" + a + "/settlement"), null, 200).get("paidLeave").get(0).get("available").asDouble()).isEqualTo(7.5);
        assertThat(raw(call(post(BASE + "/payroll/employees/" + a + "/settlement"), ownerToken(), workspaceId, "{\"targetMonth\":\"" + M + "\",\"encashments\":[{\"typeId\":\"" + annual + "\",\"days\":1}]}"))).contains("ALREADY_SETTLED");
        // the leaver, long gone, appears in March only for the settlement: gross 4,982.14, deduction 2,000, net 2,982.14, and no basic pay
        calc(M);
        JsonNode s = slips(M).get(a);
        eq(s, "gross", "4982.14"); eq(s, "totalDeductions", "2000.00"); eq(s, "net", "2982.14"); eq(line(s, "Basic"), "amount", "0.00");
        assertThat(line(s, "Leave pay-out: Annual").get("basis").asText()).contains("one-off");
        // the loan is closed and its remaining instalment cancelled, so a later month recovers nothing twice
        for (JsonNode l : owner(get(BASE + "/payroll/loans"), null, 200)) assertThat(l.get("status").asText()).isEqualTo("CLOSED");
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        calc("2025-04");
        assertThat(slips("2025-04")).as("nothing left to pay a leaver in April").doesNotContainKey(a);
        // the HR history shows days only, never an amount
        assertThat(raw(call(get(BASE + "/employees/" + a + "/history"), ownerToken(), workspaceId, null))).contains("days paid out").doesNotContain("4982");
    }

    @Test void analyticsCountOnlyApprovedRunsAndAddUpByMonthDepartmentAndComponent() throws Exception {
        String eng = owner(post(BASE + "/departments"), "{\"name\":\"Eng\"}", 201).get("id").asText();
        String a = hire("Ann", "ann@corp.test", "2020-01-05"), b = hire("Bob", "bob@corp.test", "2020-01-05");
        owner(put(BASE + "/employees/" + a), "{\"departmentId\":\"" + eng + "\"}", 200);
        assign(a, "2025-01", "31000.00", standardItems());      // gross 44,950.00, deductions 4,669.50, net 40,280.50
        assign(b, "2025-01", "20000.00", "[]");                  // 20,000.00 in every month
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        for (String m : List.of("2025-01", "2025-02")) { calc(m); owner(post(BASE + "/payroll/runs/" + m + "/approve"), null, 200); }
        calc("2025-03");                                            // calculated but never approved: must not count
        JsonNode r = owner(get(BASE + "/payroll/analytics?from=2025-01&to=2025-03"), null, 200);
        assertThat(r.get("months")).hasSize(2);
        eq(r, "totalGross", "129900.00"); eq(r, "totalDeductions", "9339.00"); eq(r, "totalNet", "120561.00");   // 2 x (64,950.00 / 4,669.50 / 60,280.50)
        JsonNode eng2 = null, none = null;
        for (JsonNode d : r.get("departments")) { if (d.get("department").asText().equals("Eng")) eng2 = d; else if (d.get("department").asText().equals("No department")) none = d; }
        eq(eng2, "gross", "89900.00"); assertThat(eng2.get("people").asInt()).isEqualTo(1); eq(none, "gross", "40000.00");
        for (JsonNode cp : r.get("components")) if (cp.get("name").asText().equals("HRA")) eq(cp, "total", "24800.00");     // 12,400 x 2
        owner(get(BASE + "/payroll/analytics?from=2025-05&to=2025-01"), null, 400);
        owner(get(BASE + "/payroll/analytics?from=2020-01&to=2025-01"), null, 400);
        assertThat(status(asMember(get(BASE + "/payroll/analytics"), null))).isEqualTo(403);
        assertThat(json(call(get(BASE + "/payroll/analytics?from=2025-01&to=2025-03"), otherOwnerToken(), otherWorkspaceId, null)).get("months")).isEmpty();
    }

    String claimBody(String amount, String date) { return "{\"category\":\"Travel\",\"description\":\"Client visit\",\"expenseDate\":\"" + date + "\",\"amount\":\"" + amount + "\"}"; }

    @Test void anApprovedClaimIsPaidInFullOutsideGrossAndNobodyApprovesTheirOwn() throws Exception {
        assign(me, M, "10000.00", "[{\"componentId\":\"" + welfare + "\"}]");              // welfare is 1% of gross
        String date = java.time.LocalDate.now().minusDays(3).toString();
        String id = json(asMember(post(BASE + "/payroll/claims"), claimBody("1200.00", date))).get("id").asText();
        assertThat(json(asMember(get(BASE + "/payroll/my-claims"), null)).get(0).get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(status(asMember(get(BASE + "/payroll/claims"), null))).as("the list of everyone's claims is for payroll administrators").isEqualTo(403);
        // a payroll administrator can't approve their own claim
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        assertThat(status(asMember(post(BASE + "/payroll/claims/" + id + "/approve"), "{\"targetMonth\":\"" + M + "\"}"))).isEqualTo(403);
        owner(post(BASE + "/payroll/claims/" + id + "/reject"), "{}", 400);
        owner(post(BASE + "/payroll/claims/" + id + "/approve"), "{\"targetMonth\":\"" + YearMonth.now().plusMonths(1) + "\"}", 400);
        JsonNode ok = owner(post(BASE + "/payroll/claims/" + id + "/approve"), "{\"targetMonth\":\"" + M + "\"}", 200);
        assertThat(ok.get("status").asText()).isEqualTo("APPROVED");
        owner(post(BASE + "/payroll/claims/" + id + "/approve"), "{\"targetMonth\":\"" + M + "\"}", 409);                     // decided once
        calc(M);
        JsonNode s = slips(M).get(me);
        // gross 10,000 + 1,200 reimbursement = 11,200; welfare 1% of the 10,000 salary only = 100.00; net 11,100.00
        eq(s, "gross", "11200.00"); eq(line(s, "Welfare"), "amount", "100.00"); eq(s, "net", "11100.00");
        assertThat(line(s, "Reimbursement: Travel").get("basis").asText()).contains("paid in full");
        // taking it back changes the month, so approval needs a recalculation
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        owner(post(BASE + "/payroll/claims/" + id + "/reopen"), null, 200);
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/approve"), ownerToken(), workspaceId, null))).contains("STALE_RUN");
        owner(post(BASE + "/payroll/claims/" + id + "/approve"), "{\"targetMonth\":\"" + M + "\"}", 200);
        calc(M);
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        assertThat(json(asMember(get(BASE + "/payroll/my-claims"), null)).get(0).get("status").asText()).isEqualTo("PAID");
        owner(post(BASE + "/payroll/claims/" + id + "/reopen"), null, 409);
    }

    @Test void claimsAreValidatedCancelledOnlyByTheirOwnerAndKeptInTheirWorkspace() throws Exception {
        String ok = java.time.LocalDate.now().minusDays(1).toString();
        assertThat(status(asMember(post(BASE + "/payroll/claims"), claimBody("0", ok)))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/payroll/claims"), claimBody("10.123", ok)))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/payroll/claims"), claimBody("10.00", java.time.LocalDate.now().plusDays(1).toString())))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/payroll/claims"), claimBody("10.00", "2020-01-01")))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/payroll/claims"), "{\"category\":\"\",\"description\":\"x\",\"expenseDate\":\"" + ok + "\",\"amount\":\"1\"}"))).isEqualTo(400);
        String id = json(asMember(post(BASE + "/payroll/claims"), claimBody("10.00", ok))).get("id").asText();
        assertThat(status(call(post(BASE + "/payroll/claims/" + id + "/cancel"), ownerToken(), workspaceId, null))).as("the owner of the workspace has no claim of this id").isEqualTo(404);
        assertThat(status(call(post(BASE + "/payroll/claims/" + id + "/approve"), otherOwnerToken(), otherWorkspaceId, "{\"targetMonth\":\"" + M + "\"}"))).isEqualTo(404);
        assertThat(json(call(get(BASE + "/payroll/claims"), otherOwnerToken(), otherWorkspaceId, null))).isEmpty();
        owner(post(BASE + "/payroll/claims/" + id + "/reject"), "{\"reason\":\"No receipt\"}", 200);
        assertThat(status(asMember(post(BASE + "/payroll/claims/" + id + "/cancel"), null))).as("already decided").isEqualTo(409);
        String id2 = json(asMember(post(BASE + "/payroll/claims"), claimBody("20.00", ok))).get("id").asText();
        assertThat(status(asMember(post(BASE + "/payroll/claims/" + id2 + "/cancel"), null))).isEqualTo(200);
        assertThat(json(asMember(get(BASE + "/payroll/my-claims"), null))).hasSize(2);
    }

    void worked(String emp, String date, long minutes) {
        var r = new com.prowosma.backend.hr.model.HrAttendance();
        r.setId(workspaceId + ":" + emp + ":" + date); r.setOrganizationId(workspaceId); r.setEmployeeId(emp); r.setDate(date);
        r.setCheckIn(java.time.Instant.parse(date + "T09:00:00Z")); r.setCheckOut(java.time.Instant.parse(date + "T09:00:00Z").plusSeconds(minutes * 60)); r.setWorkedMinutes(minutes);
        mongoTemplate.insert(r);
    }

    @Test void overtimeFromAttendanceIsProposedAndOnlyApprovedUpToWhatAttendanceShows() throws Exception {
        String a = hire("Full", "a@corp.test", "2020-01-05");
        String boss = hire("Boss", ownerEmail, "2020-01-05");
        assign(a, M, "32000.00", "[]");
        owner(put(BASE + "/payroll/settings"), "{\"standardMonthlyHours\":\"160\"}", 200);
        String shift = owner(post(BASE + "/shifts"), "{\"name\":\"Mon\",\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"workdays\":[1],\"timezone\":\"UTC\"}", 201).get("id").asText();
        owner(post(BASE + "/employees/" + a + "/shift"), "{\"shiftId\":\"" + shift + "\",\"effectiveFrom\":\"2020-01-06\"}", 201);
        owner(post(BASE + "/employees/" + boss + "/shift"), "{\"shiftId\":\"" + shift + "\",\"effectiveFrom\":\"2020-01-06\"}", 201);
        worked(a, "2025-03-03", 600);      // Monday, 8 h shift: 120 min over
        worked(a, "2025-03-10", 480);      // exactly the shift: nothing
        worked(a, "2025-03-09", 120);      // a Sunday: rest-day time
        worked(boss, "2025-03-03", 700);   // overtime for the administrator themselves: never proposed to them
        assertThat(raw(call(post(BASE + "/payroll/overtime-proposals/approve"), ownerToken(), workspaceId, "{\"employeeId\":\"" + a + "\",\"month\":\"" + M + "\",\"workdayHours\":\"1\"}"))).as("no policy yet").contains("POLICY_MISSING");
        assertThat(raw(call(put(BASE + "/payroll/overtime-policy"), ownerToken(), workspaceId, "{\"workdayMultiplier\":\"0.5\",\"restDayMultiplier\":\"2\"}"))).contains("INVALID_MULTIPLIER");
        assertThat(status(asMember(put(BASE + "/payroll/overtime-policy"), "{}"))).isEqualTo(403);
        owner(put(BASE + "/payroll/overtime-policy"), "{\"workdayMultiplier\":\"1.5\",\"restDayMultiplier\":\"2\",\"minDailyMinutes\":\"30\"}", 200);
        worked(a, "2025-03-17", 495);      // Monday, 15 min over: under the 30 minute daily minimum, so it doesn't count
        JsonNode p = owner(get(BASE + "/payroll/overtime-proposals?month=" + M), null, 200);
        assertThat(p.get("rows")).hasSize(1);
        JsonNode r = p.get("rows").get(0);
        assertThat(r.get("workdayMinutes").asLong()).isEqualTo(120);
        assertThat(r.get("restDayMinutes").asLong()).isEqualTo(120);
        assertThat(r.get("workdayHours").asText()).isEqualTo("2");
        assertThat(r.get("restDayHours").asText()).isEqualTo("2");
        assertThat(status(asMember(get(BASE + "/payroll/overtime-proposals?month=" + M), null))).isEqualTo(403);
        String body = "{\"employeeId\":\"" + a + "\",\"month\":\"" + M + "\",";
        assertThat(raw(call(post(BASE + "/payroll/overtime-proposals/approve"), ownerToken(), workspaceId, body + "\"workdayHours\":\"3\"}"))).contains("EXCEEDS_ATTENDANCE");
        assertThat(raw(call(post(BASE + "/payroll/overtime-proposals/approve"), ownerToken(), workspaceId, body + "\"restDayHours\":\"2.25\"}"))).contains("EXCEEDS_ATTENDANCE");
        assertThat(raw(call(post(BASE + "/payroll/overtime-proposals/approve"), ownerToken(), workspaceId, "{\"employeeId\":\"" + boss + "\",\"month\":\"" + M + "\",\"workdayHours\":\"1\"}"))).as("not for yourself").contains("yourself");
        assertThat(status(asMember(post(BASE + "/payroll/overtime-proposals/approve"), body + "\"workdayHours\":\"1\"}"))).isEqualTo(403);
        JsonNode made = owner(post(BASE + "/payroll/overtime-proposals/approve"), body + "\"workdayHours\":\"1.5\",\"restDayHours\":\"2\"}", 201).get("adjustments");
        assertThat(made).hasSize(2);
        assertThat(made.get(0).get("amount").decimalValue()).as("200 an hour, 1.5 h at 1.5x").isEqualByComparingTo("450.00");
        assertThat(made.get(1).get("amount").decimalValue()).as("2 h at 2x").isEqualByComparingTo("800.00");
        assertThat(raw(call(post(BASE + "/payroll/overtime-proposals/approve"), ownerToken(), workspaceId, body + "\"workdayHours\":\"1\"}"))).contains("ALREADY_APPROVED");
        JsonNode after = owner(get(BASE + "/payroll/overtime-proposals?month=" + M), null, 200).get("rows").get(0);
        assertThat(after.get("approvedWorkdayHours").asText()).isEqualTo("1.5");
        assertThat(after.get("approvalVoided").asBoolean()).isFalse();
        owner(post(BASE + "/payroll/adjustments/" + made.get(1).get("id").asText() + "/void"), null, 200);
        assertThat(owner(get(BASE + "/payroll/overtime-proposals?month=" + M), null, 200).get("rows").get(0).get("approvalVoided").asBoolean()).as("one still counts").isFalse();
        owner(post(BASE + "/payroll/adjustments/" + made.get(0).get("id").asText() + "/void"), null, 200);
        assertThat(owner(get(BASE + "/payroll/overtime-proposals?month=" + M), null, 200).get("rows").get(0).get("approvalVoided").asBoolean()).isTrue();
        owner(post(BASE + "/payroll/overtime-proposals/approve"), body + "\"workdayHours\":\"2\"}", 201);     // after voiding it can be approved again
        calc(M);
        eq(slips(M).get(a), "gross", "32600.00");                              // 32,000 + 2 h at 1.5x of 200
        assertThat(raw(call(post(BASE + "/payroll/overtime-proposals/approve"), ownerToken(), workspaceId, "{\"employeeId\":\"" + a + "\",\"month\":\"2025-02\",\"workdayHours\":\"1\"}"))).contains("NO_OVERTIME_IN_ATTENDANCE");
    }

    @Test void overtimeApprovalsStaySafeWhenOneOffsAreVoidedAttendanceFallsOrOvertimeWasEnteredByHand() throws Exception {
        String a = hire("Full", "a@corp.test", "2020-01-05"), boss = hire("Boss", ownerEmail, "2020-01-05");
        assign(a, M, "32000.00", "[]");
        owner(put(BASE + "/payroll/settings"), "{\"standardMonthlyHours\":\"160\",\"requireSeparateApprover\":false}", 200);
        owner(put(BASE + "/payroll/overtime-policy"), "{\"workdayMultiplier\":\"1.5\",\"restDayMultiplier\":\"2\",\"minDailyMinutes\":\"0\"}", 200);
        String shift = owner(post(BASE + "/shifts"), "{\"name\":\"Mon\",\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"workdays\":[1],\"timezone\":\"UTC\"}", 201).get("id").asText();
        owner(post(BASE + "/employees/" + a + "/shift"), "{\"shiftId\":\"" + shift + "\",\"effectiveFrom\":\"2025-03-10\"}", 201);   // assigned part-way through the month
        worked(a, "2025-03-03", 900);      // before the first assignment: no shift, so not overtime of any kind
        worked(a, "2025-03-10", 600);      // Monday, 120 min over
        worked(a, "2025-03-09", 120);      // Sunday before the assignment: still no shift
        worked(a, "2025-03-16", 120);      // Sunday after: rest-day time
        JsonNode r = owner(get(BASE + "/payroll/overtime-proposals?month=" + M), null, 200).get("rows").get(0);
        assertThat(r.get("workdayMinutes").asLong()).isEqualTo(120);
        assertThat(r.get("restDayMinutes").asLong()).isEqualTo(120);
        String body = "{\"employeeId\":\"" + a + "\",\"month\":\"" + M + "\",";
        // overtime already entered by hand blocks an approval from attendance
        JsonNode manual = owner(post(BASE + "/payroll/employees/" + a + "/overtime"), "{\"month\":\"" + M + "\",\"hours\":\"1\",\"multiplier\":\"1.5\"}", 201);
        assertThat(owner(get(BASE + "/payroll/overtime-proposals?month=" + M), null, 200).get("rows").get(0).get("manualOvertimeEntries").asLong()).isEqualTo(1);
        assertThat(raw(call(post(BASE + "/payroll/overtime-proposals/approve"), ownerToken(), workspaceId, body + "\"workdayHours\":\"2\"}"))).contains("MANUAL_OVERTIME_EXISTS");
        owner(post(BASE + "/payroll/adjustments/" + manual.get("id").asText() + "/void"), null, 200);
        JsonNode made = owner(post(BASE + "/payroll/overtime-proposals/approve"), body + "\"workdayHours\":\"2\",\"restDayHours\":\"2\"}", 201).get("adjustments");
        // voiding only one of the two does not allow a second approval while the other still counts
        owner(post(BASE + "/payroll/adjustments/" + made.get(1).get("id").asText() + "/void"), null, 200);
        assertThat(raw(call(post(BASE + "/payroll/overtime-proposals/approve"), ownerToken(), workspaceId, body + "\"workdayHours\":\"2\",\"restDayHours\":\"2\"}"))).contains("ALREADY_APPROVED");
        assertThat(owner(get(BASE + "/payroll/overtime-proposals?month=" + M), null, 200).get("rows").get(0).get("approvalVoided").asBoolean()).isFalse();
        // attendance later shows less (the Monday is corrected down): payroll approval is refused until the approval is redone
        mongoTemplate.remove(new Query(org.springframework.data.mongodb.core.query.Criteria.where("date").is("2025-03-10")), "hr_attendance");
        worked(a, "2025-03-10", 540);      // only 60 min over now
        assertThat(owner(get(BASE + "/payroll/overtime-proposals?month=" + M), null, 200).get("rows").get(0).get("attendanceNowShowsLess").asBoolean()).isTrue();
        calc(M);
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/approve"), ownerToken(), workspaceId, null))).contains("OVERTIME_CHANGED");
        owner(post(BASE + "/payroll/adjustments/" + made.get(0).get("id").asText() + "/void"), null, 200);
        owner(post(BASE + "/payroll/overtime-proposals/approve"), body + "\"workdayHours\":\"1\"}", 201);
        calc(M);
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
    }

    @Test void overtimeIsHoursTimesMultiplierTimesTheHourlyRateAndIsValidated() throws Exception {
        String a = hire("Full", "a@corp.test", "2020-01-05");
        assign(a, M, "32000.00", "[]");
        String ot = "{\"month\":\"" + M + "\",\"hours\":\"10\",\"multiplier\":\"1.5\"}";
        assertThat(raw(call(post(BASE + "/payroll/employees/" + a + "/overtime"), ownerToken(), workspaceId, ot))).contains("OVERTIME_NOT_SET_UP");
        owner(put(BASE + "/payroll/settings"), "{\"standardMonthlyHours\":\"160\"}", 200);
        JsonNode r = owner(post(BASE + "/payroll/employees/" + a + "/overtime"), ot, 201);
        assertThat(r.get("amount").decimalValue()).as("32,000 / 160 = 200 an hour; 10 h at 1.5x").isEqualByComparingTo("3000.00");
        for (String bad : new String[]{"\"hours\":\"0\",\"multiplier\":\"1.5\"", "\"hours\":\"201\",\"multiplier\":\"1.5\"", "\"hours\":\"1.1\",\"multiplier\":\"1.5\"", "\"hours\":\"2\",\"multiplier\":\"0.5\"", "\"hours\":\"2\",\"multiplier\":\"6\""})
            assertThat(status(call(post(BASE + "/payroll/employees/" + a + "/overtime"), ownerToken(), workspaceId, "{\"month\":\"" + M + "\"," + bad + "}"))).as(bad).isEqualTo(400);
        assertThat(raw(call(post(BASE + "/payroll/employees/" + a + "/overtime"), ownerToken(), workspaceId, "{\"month\":\"2999-01\",\"hours\":\"1\",\"multiplier\":\"1.5\"}"))).contains("FUTURE_MONTH");
        assertThat(status(asMember(post(BASE + "/payroll/employees/" + a + "/overtime"), ot))).isEqualTo(403);
        calc(M);
        eq(slips(M).get(a), "gross", "35000.00");                           // 32,000 + 3,000 overtime
    }

    @Test void thePayDateFollowsThePayDaySettingAndTheNextMonthSwitch() throws Exception {
        String a = hire("Full", "a@corp.test", "2020-01-05");
        assign(a, M, "10000.00", "[]");
        calc(M);
        owner(put(BASE + "/payroll/settings"), "{\"payDay\":0,\"paidInNextMonth\":true}", 200);
        assertThat(owner(get(BASE + "/payroll/runs/" + M), null, 200).get("paymentDate").asText()).isEqualTo("2025-04-30");
        owner(put(BASE + "/payroll/settings"), "{\"payDay\":15,\"paidInNextMonth\":false}", 200);
        assertThat(owner(get(BASE + "/payroll/runs/" + M), null, 200).get("paymentDate").asText()).isEqualTo("2025-03-15");
        owner(put(BASE + "/payroll/settings"), "{\"payDay\":28,\"paidInNextMonth\":true}", 200);
        assertThat(raw(call(put(BASE + "/payroll/settings"), ownerToken(), workspaceId, "{\"payDay\":31}"))).contains("INVALID_PAY_DAY");
    }

    @Test void taxDeclarationsAreCapturedVerifiedByAnotherAdministratorAndNeverRead() throws Exception {
        String body = "{\"yearLabel\":\"2026-27\",\"category\":\"Home loan interest\",\"declaredAmount\":\"150000.00\",\"note\":\"Self-occupied\"}";
        assertThat(raw(asMember(post(BASE + "/payroll/declarations"), "{\"yearLabel\":\"26\",\"category\":\"x\",\"declaredAmount\":\"1\"}"))).contains("INVALID_YEAR");
        assertThat(raw(asMember(post(BASE + "/payroll/declarations"), "{\"yearLabel\":\"2026\",\"category\":\" \",\"declaredAmount\":\"1\"}"))).contains("INVALID_CATEGORY");
        assertThat(status(asMember(post(BASE + "/payroll/declarations"), "{\"yearLabel\":\"2026\",\"category\":\"x\",\"declaredAmount\":\"-5\"}"))).isEqualTo(400);
        String id = json(asMember(post(BASE + "/payroll/declarations"), body)).get("id").asText();
        assertThat(json(asMember(get(BASE + "/payroll/my-declarations"), null))).hasSize(1);
        assertThat(status(asMember(get(BASE + "/payroll/declarations"), null))).as("administrators only").isEqualTo(403);
        assertThat(owner(get(BASE + "/payroll/declarations?status=SUBMITTED"), null, 200)).hasSize(1);
        assertThat(raw(call(post(BASE + "/payroll/declarations/" + id + "/reject"), ownerToken(), workspaceId, "{}"))).contains("INVALID_NOTE");
        assertThat(status(asMember(post(BASE + "/payroll/declarations/" + id + "/verify"), "{}"))).isEqualTo(403);
        JsonNode v = owner(post(BASE + "/payroll/declarations/" + id + "/verify"), "{\"verifiedAmount\":\"120000.00\",\"note\":\"Certificate shows 120,000\"}", 200);
        assertThat(v.get("status").asText()).isEqualTo("VERIFIED");
        assertThat(v.get("verifiedAmount").decimalValue()).isEqualByComparingTo("120000.00");
        assertThat(raw(call(post(BASE + "/payroll/declarations/" + id + "/verify"), ownerToken(), workspaceId, "{}"))).contains("NOT_SUBMITTED");
        assertThat(raw(asMember(post(BASE + "/payroll/declarations/" + id + "/cancel"), null))).contains("NOT_SUBMITTED");
        // nobody decides their own
        assertThat(json(call(get(BASE + "/payroll/declarations"), otherOwnerToken(), otherWorkspaceId, null))).isEmpty();
    }

    @Test void declarationYearsCanBeLockedProofCanBeRequiredAndRemindersListWhatIsWaiting() throws Exception {
        String body = "{\"yearLabel\":\"2031-32\",\"category\":\"Rent\",\"declaredAmount\":\"90000.00\"}";
        owner(put(BASE + "/payroll/settings"), "{\"declarationProofRequired\":true}", 200);
        String id = json(asMember(post(BASE + "/payroll/declarations"), body)).get("id").asText();
        assertThat(json(asMember(get(BASE + "/payroll/my-declaration-reminders"), null)).get(0).get("kind").asText()).isEqualTo("PROOF_MISSING");
        assertThat(owner(get(BASE + "/payroll/declaration-reminders"), null, 200).get(0).get("kind").asText()).isEqualTo("PROOF_MISSING");
        assertThat(status(asMember(get(BASE + "/payroll/declaration-reminders"), null))).as("administrators only").isEqualTo(403);
        assertThat(raw(call(post(BASE + "/payroll/declarations/" + id + "/verify"), ownerToken(), workspaceId, "{}"))).contains("PROOF_REQUIRED");
        owner(put(BASE + "/payroll/settings"), "{\"declarationLockedYears\":[\"bad\"]}", 400);
        owner(put(BASE + "/payroll/settings"), "{\"declarationLockedYears\":[\"2031-32\"]}", 200);
        assertThat(raw(asMember(post(BASE + "/payroll/declarations"), body))).contains("YEAR_LOCKED");
        assertThat(raw(asMember(post(BASE + "/payroll/declarations/" + id + "/cancel"), null))).contains("YEAR_LOCKED");
        owner(put(BASE + "/payroll/settings"), "{\"declarationLockedYears\":[],\"declarationProofRequired\":false}", 200);
        assertThat(owner(post(BASE + "/payroll/declarations/" + id + "/verify"), "{}", 200).get("status").asText()).isEqualTo("VERIFIED");
        assertThat(owner(get(BASE + "/payroll/declaration-reminders"), null, 200)).isEmpty();
    }

    String numOf(String id) {
        return mongoTemplate.findOne(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id)), org.bson.Document.class, "hr_employees").getString("employeeNumber");
    }
    String q(String csvText) { return om.valueToTree(Map.of("csv", csvText)).toString(); }
    int versions(String emp) throws Exception { return owner(get(BASE + "/payroll/employees/" + emp + "/assignments"), null, 200).size(); }
    JsonNode pending() throws Exception { return owner(get(BASE + "/payroll/pay-changes?status=PENDING"), null, 200).get("changes"); }

    @Test void bulkImportIsAllOrNothingCarriesOrStatesComponentsAndAllowsFirstTimePay() throws Exception {
        String x = hire("Ann", "ann.pc@corp.test", "2020-01-05"), y = hire("Bob", "bob.pc@corp.test", "2020-01-05"), z = hire("Zed", "zed.pc@corp.test", "2020-01-05");
        assign(x, "2025-01", "30000.00", standardItems()); assign(y, "2025-01", "40000.00", "[]");
        String nx = numOf(x), ny = numOf(y), nz = numOf(z);
        // carry-over without a header: x keeps its components
        assertThat(owner(post(BASE + "/payroll/pay-changes/import"), q(nx + ",2025-06,32000\n" + ny + ",2025-06,42000"), 200).get("imported").asInt()).isEqualTo(2);
        JsonNode vx = owner(get(BASE + "/payroll/employees/" + x + "/assignments"), null, 200).get(0);
        assertThat(vx.get("items")).hasSize(5);
        // component columns: a first-time person (z) gets exactly what is stated; HRA yes, Transport an amount
        String file = "employeeNumber,effectiveMonth,monthlyBasic,note,HRA,Transport\n" + nz + ",2025-06,20000,\"Joined, first pay\",yes,1200\n" + ny + ",2025-07,43000,,,\n";
        assertThat(owner(post(BASE + "/payroll/pay-changes/import"), q(file), 200).get("imported").asInt()).isEqualTo(2);
        JsonNode vz = owner(get(BASE + "/payroll/employees/" + z + "/assignments"), null, 200).get(0);
        assertThat(vz.get("items")).hasSize(2); assertThat(vz.get("note").asText()).isEqualTo("Joined, first pay");
        assertThat(owner(get(BASE + "/payroll/employees/" + y + "/assignments"), null, 200).get(0).get("items")).as("blank cells state no components").isEmpty();
        // everything wrong in one pass leaves nothing behind
        int vxBefore = versions(x), vyBefore = versions(y);
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(hra)), new org.springframework.data.mongodb.core.query.Update().set("active", false), "pay_components");
        String bad = raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, q(ny + ",2025-08,44000\n" + nx + ",2025-08,33000\nNOPE,2025-08,1")));
        assertThat(bad).contains("IMPORT_REJECTED").contains("row 2").contains("row 3");   // x carries the switched-off HRA; NOPE is unknown
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, q(ny + ",2025-08,44000," + "n".repeat(301))))).contains("IMPORT_REJECTED");
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, q(ny + ",2025-06,44000")))).contains("already has a version effective from 2025-06");
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, q("employeeNumber,effectiveMonth,monthlyBasic,Nothing\n" + ny + ",2025-08,1,1")))).contains("not a payroll component");
        assertThat(versions(x)).isEqualTo(vxBefore); assertThat(versions(y)).isEqualTo(vyBefore);
        assertThat(mongoTemplate.getCollection("pay_assignments").countDocuments(new org.bson.Document("employeeId", y).append("effectiveFrom", "2025-08-01"))).isZero();
    }

    @Test void payChangesNeedASecondAdministratorAndTheApproverSeesWhatChanges() throws Exception {
        String x = hire("Ann", "ann.pc@corp.test", "2020-01-05");
        assign(x, "2025-01", "30000.00", "[]");
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        // a payroll administrator who is not the workspace admin can't switch approval
        assertThat(status(asMember(put(BASE + "/payroll/settings"), "{\"requirePayChangeApproval\":true}"))).isEqualTo(403);
        owner(put(BASE + "/payroll/settings"), "{\"requirePayChangeApproval\":true,\"requireSeparateApprover\":false}", 200);
        JsonNode prop = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-08\",\"monthlyBasic\":\"30000\",\"items\":[{\"componentId\":\"" + transport + "\",\"amount\":\"90000\"}]}", 201);
        assertThat(prop.get("status").asText()).isEqualTo("PENDING");
        assertThat(prop.get("items").get(0).get("name").asText()).isEqualTo("Transport");
        assertThat(prop.get("items").get(0).get("amount").asText()).isEqualTo("90000.00");
        assertThat(prop.get("current").get("monthlyBasic").asText()).isEqualTo("30000.00");
        assertThat(versions(x)).as("nothing applied yet").isEqualTo(1);
        String id = prop.get("id").asText();
        assertThat(raw(call(post(BASE + "/payroll/employees/" + x + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-08\",\"monthlyBasic\":\"36000\",\"items\":[]}"))).contains("CHANGE_PENDING");
        // proposer can't approve even with run separation off
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/" + id + "/approve"), ownerToken(), workspaceId, null))).contains("SAME_APPROVER");
        // the other workspace can't decide it, and it stays waiting
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + id + "/approve"), otherOwnerToken(), otherWorkspaceId, null))).isGreaterThanOrEqualTo(400);
        assertThat(pending()).hasSize(1);
        assertThat(versions(x)).isEqualTo(1);
        // the member approves, the pay version records who proposed and who approved
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + id + "/approve"), memberToken(), workspaceId, null))).isEqualTo(200);
        JsonNode applied = owner(get(BASE + "/payroll/employees/" + x + "/assignments"), null, 200).get(0);
        assertThat(applied.get("proposedBy").asText()).isEqualTo(ownerEmail); assertThat(applied.get("createdBy").asText()).isEqualTo(memberEmail); assertThat(applied.get("changeId").asText()).isEqualTo(id);
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/" + id + "/approve"), memberToken(), workspaceId, null))).contains("WRONG_STATE");
        // withdraw only by the proposer, reject needs a reason
        JsonNode p2 = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-09\",\"monthlyBasic\":\"45000\",\"items\":[]}", 201);
        String id2 = p2.get("id").asText();
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/" + id2 + "/reject"), memberToken(), workspaceId, "{}"))).contains("REASON_REQUIRED");
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + id2 + "/withdraw"), memberToken(), workspaceId, null))).isEqualTo(403);
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + id2 + "/reject"), memberToken(), workspaceId, "{\"reason\":\"Too high\"}"))).isEqualTo(200);
        // stale base: a version added after proposing makes the older proposal unsafe
        JsonNode p3 = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-11\",\"monthlyBasic\":\"50000\",\"items\":[]}", 201);
        JsonNode p4 = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-10\",\"monthlyBasic\":\"48000\",\"items\":[]}", 201);
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + p4.get("id").asText() + "/approve"), memberToken(), workspaceId, null))).isEqualTo(200);
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/" + p3.get("id").asText() + "/approve"), memberToken(), workspaceId, null))).contains("PAY_CHANGED");
        assertThat(pending()).hasSize(1);
        assertThat(pending().get(0).get("currentChanged").asBoolean()).isTrue();
    }

    @Test void importedChangesAreApprovedOrRejectedAsAFileAndTheListSaysWhenItIsCut() throws Exception {
        String x = hire("Ann", "ann.pc@corp.test", "2020-01-05"), y = hire("Bob", "bob.pc@corp.test", "2020-01-05");
        assign(x, "2025-01", "30000.00", "[]"); assign(y, "2025-01", "40000.00", "[]");
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        owner(put(BASE + "/payroll/settings"), "{\"requirePayChangeApproval\":true}", 200);
        JsonNode imp = owner(post(BASE + "/payroll/pay-changes/import"), q(numOf(x) + ",2025-06,31000\n" + numOf(y) + ",2025-06,41000"), 200);
        assertThat(imp.get("proposed").asInt()).isEqualTo(2);
        String batch = imp.get("batchId").asText();
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, q(numOf(x) + ",2025-06,1")))).contains("already waiting for approval");
        assertThat(versions(x)).isEqualTo(1);
        JsonNode list = owner(get(BASE + "/payroll/pay-changes?status=PENDING"), null, 200);
        assertThat(list.get("total").asInt()).isEqualTo(2); assertThat(list.get("truncated").asBoolean()).isFalse();
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/batches/" + batch + "/approve"), ownerToken(), workspaceId, null))).contains("\"applied\":0").contains("\"failed\":2");
        JsonNode done = json(call(post(BASE + "/payroll/pay-changes/batches/" + batch + "/approve"), memberToken(), workspaceId, null));
        assertThat(done.get("applied").asInt()).isEqualTo(2); assertThat(versions(x)).isEqualTo(2); assertThat(versions(y)).isEqualTo(2);
        JsonNode imp2 = owner(post(BASE + "/payroll/pay-changes/import"), q(numOf(x) + ",2025-07,32000"), 200);
        assertThat(status(call(post(BASE + "/payroll/pay-changes/batches/" + imp2.get("batchId").asText() + "/reject"), memberToken(), workspaceId, "{\"reason\":\"No\"}"))).isEqualTo(200);
        assertThat(pending()).isEmpty();
        // 301 waiting changes: the list says it is cut
        for (int i = 0; i < 301; i++) mongoTemplate.insert(new org.bson.Document("_id", "bulk" + i).append("organizationId", workspaceId).append("employeeId", x).append("effectiveMonth", "2030-01").append("status", "PENDING").append("proposedBy", "z@z.test").append("proposedAt", new Date()).append("items", List.of()), "pay_changes");
        JsonNode cut = owner(get(BASE + "/payroll/pay-changes?status=PENDING"), null, 200);
        assertThat(cut.get("changes")).hasSize(300); assertThat(cut.get("truncated").asBoolean()).isTrue(); assertThat(cut.get("total").asInt()).isEqualTo(301);
    }

    @Test void anApplyThatStoppedHalfWayResumesWithoutDoublingAndAPayChangeAfterCalculationStopsApproval() throws Exception {
        String x = hire("Ann", "ann.pc@corp.test", "2020-01-05");
        assign(x, M, "31000.00", standardItems());
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false,\"requirePayChangeApproval\":true}", 200);
        // crashed after the pay version was written but before the change was marked: approving again finishes it
        String id = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-06\",\"monthlyBasic\":\"33000\",\"items\":[]}", 201).get("id").asText();
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + id + "/approve"), memberToken(), workspaceId, null))).isEqualTo(200);
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id)), new org.springframework.data.mongodb.core.query.Update().set("status", "APPLYING").set("decidedAt", new Date(0)), "pay_changes");
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + id + "/approve"), memberToken(), workspaceId, null))).isEqualTo(200);
        assertThat(versions(x)).isEqualTo(2);
        assertThat(mongoTemplate.findOne(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id)), org.bson.Document.class, "pay_changes").getString("status")).isEqualTo("APPLIED");
        // crashed before the pay version was written: approving again writes it once
        String id2 = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-07\",\"monthlyBasic\":\"34000\",\"items\":[]}", 201).get("id").asText();
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id2)), new org.springframework.data.mongodb.core.query.Update().set("status", "APPLYING").set("decidedAt", new Date()), "pay_changes");
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/" + id2 + "/approve"), memberToken(), workspaceId, null))).as("another approver is mid-way").contains("WRONG_STATE");
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id2)), new org.springframework.data.mongodb.core.query.Update().set("decidedAt", new Date(0)), "pay_changes");
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + id2 + "/approve"), memberToken(), workspaceId, null))).isEqualTo(200);
        assertThat(versions(x)).isEqualTo(3);
        // a pay version applied after the run was calculated makes the run stale
        calc("2025-07");
        String id4 = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-05\",\"monthlyBasic\":\"29000\",\"items\":[]}", 201).get("id").asText();
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + id4 + "/approve"), memberToken(), workspaceId, null))).isEqualTo(200);
        assertThat(raw(call(post(BASE + "/payroll/runs/2025-07/approve"), ownerToken(), workspaceId, null))).contains("STALE_RUN");
    }

    String grade(String name, String min, String max) throws Exception {
        return owner(post(BASE + "/payroll/grades"), "{\"name\":\"" + name + "\",\"minBasic\":\"" + min + "\",\"maxBasic\":\"" + max + "\"}", 201).get("id").asText();
    }

    @Test void gradesAreValidatedAdminOnlyAndABasicOutsideTheBandNeedsARecordedReason() throws Exception {
        String x = hire("Ann", "ann.g@corp.test", "2020-01-05");
        String g1 = grade("G1", "20000", "40000");
        owner(post(BASE + "/payroll/grades"), "{\"name\":\"Bad\",\"minBasic\":\"50\",\"maxBasic\":\"10\"}", 400);
        owner(post(BASE + "/payroll/grades"), "{\"name\":\"G1\",\"minBasic\":\"1\",\"maxBasic\":\"2\"}", 409);
        assertThat(status(asMember(get(BASE + "/payroll/grades"), null))).isGreaterThanOrEqualTo(400);
        assertThat(status(asMember(post(BASE + "/payroll/grades"), "{\"name\":\"Z\",\"minBasic\":\"1\",\"maxBasic\":\"2\"}"))).isGreaterThanOrEqualTo(400);
        assertThat(status(call(get(BASE + "/payroll/grades"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(200);
        assertThat(raw(call(get(BASE + "/payroll/grades"), otherOwnerToken(), otherWorkspaceId, null))).doesNotContain("G1");
        // inside the band: saved with the grade; a stray reason is not kept
        JsonNode in = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-01\",\"monthlyBasic\":\"30000\",\"gradeId\":\"" + g1 + "\",\"gradeException\":\"not needed\",\"items\":[]}", 201);
        assertThat(in.get("gradeId").asText()).isEqualTo(g1); assertThat(in.get("gradeException").isNull()).isTrue();
        // outside: refused without a reason, saved with one
        assertThat(raw(call(post(BASE + "/payroll/employees/" + x + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-04\",\"monthlyBasic\":\"45000\",\"gradeId\":\"" + g1 + "\",\"items\":[]}"))).contains("OUTSIDE_GRADE");
        assertThat(raw(call(post(BASE + "/payroll/employees/" + x + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-04\",\"monthlyBasic\":\"45000\",\"gradeId\":\"" + g1 + "\",\"gradeException\":\"x\",\"items\":[]}"))).contains("OUTSIDE_GRADE");
        JsonNode out = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-04\",\"monthlyBasic\":\"45000\",\"gradeId\":\"" + g1 + "\",\"gradeException\":\"Scarce skill\",\"items\":[]}", 201);
        assertThat(out.get("gradeException").asText()).isEqualTo("Scarce skill");
        // the same rule through the bulk file (whole file refused), carried grade on a revision, and the approval view
        String num = numOf(x);
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, q("employeeNumber,effectiveMonth,monthlyBasic,grade\n" + num + ",2025-06,60000,G1")))).contains("IMPORT_REJECTED").contains("outside grade");
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, q("employeeNumber,effectiveMonth,monthlyBasic,grade\n" + num + ",2025-06,35000,Nope")))).contains("No grade is named");
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, q("employeeNumber,effectiveMonth,monthlyBasic,grade,gradeException\n" + num + ",2025-06,60000,G1,Retention offer")))).contains("imported");
        // carried revision keeps the grade and is checked against it
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, q(num + ",2025-07,90000")))).contains("outside grade");
        JsonNode keep = owner(post(BASE + "/payroll/pay-changes/import"), q(num + ",2025-07,30000"), 200);
        assertThat(keep.get("imported").asInt()).isEqualTo(1);
        assertThat(owner(get(BASE + "/payroll/employees/" + x + "/assignments"), null, 200).get(0).get("gradeId").asText()).isEqualTo(g1);
        // a switched-off grade is refused; editing the band never touches history
        owner(put(BASE + "/payroll/grades/" + g1), "{\"maxBasic\":\"100000\"}", 200);
        assertThat(owner(get(BASE + "/payroll/employees/" + x + "/assignments"), null, 200).get(2).get("gradeException").asText()).isEqualTo("Scarce skill");
        owner(put(BASE + "/payroll/grades/" + g1), "{\"active\":false}", 200);
        String fresh = hire("Dee", "dee.g@corp.test", "2020-01-05");
        assertThat(raw(call(post(BASE + "/payroll/employees/" + fresh + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-09\",\"monthlyBasic\":\"30000\",\"gradeId\":\"" + g1 + "\",\"items\":[]}"))).contains("GRADE_INACTIVE");
        // a proposal shows the grade and the reason to the approver
        owner(put(BASE + "/payroll/grades/" + g1), "{\"active\":true,\"maxBasic\":\"40000\"}", 200);
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        owner(put(BASE + "/payroll/settings"), "{\"requirePayChangeApproval\":true}", 200);
        JsonNode prop = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-10\",\"monthlyBasic\":\"42000\",\"gradeId\":\"" + g1 + "\",\"gradeException\":\"Market\",\"items\":[]}", 201);
        assertThat(prop.get("gradeName").asText()).isEqualTo("G1"); assertThat(prop.get("gradeRange").asText()).isEqualTo("20000.00 to 40000.00"); assertThat(prop.get("gradeException").asText()).isEqualTo("Market");
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + prop.get("id").asText() + "/approve"), memberToken(), workspaceId, null))).isEqualTo(200);
        assertThat(owner(get(BASE + "/payroll/employees/" + x + "/assignments"), null, 200).get(0).get("gradeException").asText()).isEqualTo("Market");
    }

    @Test void aStructureIsCopiedIntoPayVersionsSoLaterEditsNeverChangeHistoryAndSetsTheGrade() throws Exception {
        String x = hire("Ann", "ann.s@corp.test", "2020-01-05"), y = hire("Bob", "bob.s@corp.test", "2020-01-05");
        String g = grade("Band A", "10000", "50000");
        JsonNode st = owner(post(BASE + "/payroll/structures"), "{\"name\":\"Engineer\",\"gradeId\":\"" + g + "\",\"items\":[{\"componentId\":\"" + hra + "\"},{\"componentId\":\"" + transport + "\",\"amount\":\"1000\"}]}", 201);
        String sid = st.get("id").asText();
        owner(post(BASE + "/payroll/structures"), "{\"name\":\"Engineer\",\"items\":[]}", 409);
        owner(post(BASE + "/payroll/structures"), "{\"name\":\"Bad\",\"items\":[{\"componentId\":\"" + transport + "\"}]}", 400);       // a fixed component needs its amount
        assertThat(status(asMember(get(BASE + "/payroll/structures"), null))).isGreaterThanOrEqualTo(400);
        JsonNode v = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-01\",\"monthlyBasic\":\"30000\",\"structureId\":\"" + sid + "\"}", 201);
        assertThat(v.get("items")).hasSize(2); assertThat(v.get("structureId").asText()).isEqualTo(sid); assertThat(v.get("gradeId").asText()).as("the template's grade is the default").isEqualTo(g);
        assertThat(raw(call(post(BASE + "/payroll/employees/" + y + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-01\",\"monthlyBasic\":\"30000\",\"structureId\":\"" + sid + "\",\"items\":[{\"componentId\":\"" + hra + "\"}]}"))).contains("STRUCTURE_AND_ITEMS");
        assertThat(raw(call(post(BASE + "/payroll/employees/" + y + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-01\",\"monthlyBasic\":\"30000\",\"structureId\":\"nope\"}"))).contains("STRUCTURE_NOT_FOUND");
        // edit the template: the earlier version is unchanged; a new version gets the new components
        owner(put(BASE + "/payroll/structures/" + sid), "{\"items\":[{\"componentId\":\"" + hra + "\"}]}", 200);
        assertThat(owner(get(BASE + "/payroll/employees/" + x + "/assignments"), null, 200).get(0).get("items")).hasSize(2);
        JsonNode v2 = owner(post(BASE + "/payroll/employees/" + y + "/assignments"), "{\"effectiveMonth\":\"2025-01\",\"monthlyBasic\":\"30000\",\"structureId\":\"" + sid + "\"}", 201);
        assertThat(v2.get("items")).hasSize(1);
        assertThat(owner(get(BASE + "/payroll/structures"), null, 200).get(0).get("timesUsed").asInt()).isEqualTo(2);
        // a bulk file can name the structure; a carried revision keeps the grade
        String num = numOf(x);
        JsonNode imp = owner(post(BASE + "/payroll/pay-changes/import"), q("employeeNumber,effectiveMonth,monthlyBasic,structure\n" + num + ",2025-06,31000,Engineer"), 200);
        assertThat(imp.get("imported").asInt()).isEqualTo(1);
        JsonNode v3 = owner(get(BASE + "/payroll/employees/" + x + "/assignments"), null, 200).get(0);
        assertThat(v3.get("items")).as("copied from the template as it is now").hasSize(1); assertThat(v3.get("gradeId").asText()).isEqualTo(g);
        // a switched-off structure can't be applied, and a salary from a structure is calculated like any other
        owner(put(BASE + "/payroll/structures/" + sid), "{\"active\":false}", 200);
        assertThat(raw(call(post(BASE + "/payroll/employees/" + y + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-08\",\"monthlyBasic\":\"30000\",\"structureId\":\"" + sid + "\"}"))).contains("STRUCTURE_INACTIVE");
        calc("2025-03");
        eq(line(slips("2025-03").get(y), "HRA"), "amount", "12000.00");
    }

    @Test void leavingTheGradeBlankKeepsTheGradeInForceAndTakingSomeoneOutOfItNeedsAReason() throws Exception {
        String x = hire("Ann", "ann.k@corp.test", "2020-01-05");
        String g1 = grade("G1", "20000", "40000");
        owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-01\",\"monthlyBasic\":\"30000\",\"gradeId\":\"" + g1 + "\",\"items\":[]}", 201);
        String num = numOf(x);
        // no grade in the request: the one in force still applies, on the pay form path and in every file shape
        assertThat(raw(call(post(BASE + "/payroll/employees/" + x + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-04\",\"monthlyBasic\":\"90000\",\"items\":[]}"))).contains("OUTSIDE_GRADE");
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, q("employeeNumber,effectiveMonth,monthlyBasic,HRA\n" + num + ",2025-04,90000,yes")))).contains("outside grade");
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, q("employeeNumber,effectiveMonth,monthlyBasic,grade\n" + num + ",2025-04,90000,")))).contains("outside grade");
        assertThat(versions(x)).isEqualTo(1);
        // taking them out of the grade is explicit and needs a reason
        assertThat(raw(call(post(BASE + "/payroll/employees/" + x + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-04\",\"monthlyBasic\":\"90000\",\"gradeId\":\"NONE\",\"items\":[]}"))).contains("GRADE_REMOVAL_REASON");
        JsonNode gone = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-04\",\"monthlyBasic\":\"90000\",\"gradeId\":\"NONE\",\"gradeException\":\"Moved to management scale\",\"items\":[]}", 201);
        assertThat(gone.get("gradeRemoved").asBoolean()).isTrue(); assertThat(gone.get("gradeId").isNull()).isTrue();
        owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-06\",\"monthlyBasic\":\"95000\",\"items\":[]}", 201);   // no grade any more, so nothing to check
        // the approver sees the grade in force beside the proposal
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        String y = hire("Bob", "bob.k@corp.test", "2020-01-05");
        owner(post(BASE + "/payroll/employees/" + y + "/assignments"), "{\"effectiveMonth\":\"2025-01\",\"monthlyBasic\":\"30000\",\"gradeId\":\"" + g1 + "\",\"items\":[]}", 201);
        owner(put(BASE + "/payroll/settings"), "{\"requirePayChangeApproval\":true}", 200);
        JsonNode prop = owner(post(BASE + "/payroll/employees/" + y + "/assignments"), "{\"effectiveMonth\":\"2025-05\",\"monthlyBasic\":\"35000\",\"items\":[]}", 201);
        assertThat(prop.get("gradeName").asText()).as("the grade in force is carried").isEqualTo("G1");
        assertThat(pending().get(0).get("current").get("gradeName").asText()).isEqualTo("G1");
    }

    @Test void importRulesCoverRowsThatShiftColumnsDuplicatePeopleAndAFileBiggerThanTheListCanShow() throws Exception {
        String x = hire("Ann", "ann.f@corp.test", "2020-01-05"), y = hire("Bob", "bob.f@corp.test", "2020-01-05");
        assign(x, "2025-01", "30000.00", "[]"); assign(y, "2025-01", "40000.00", "[]");
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        // an unquoted comma in a note would shift cells: refused, not misread
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, q("employeeNumber,effectiveMonth,monthlyBasic,note,Transport\n" + numOf(x) + ",2025-06,31000,joined, fast,1000")))).contains("more cells than the header");
        // a client can't dress a version up as copied from a structure
        owner(put(BASE + "/payroll/settings"), "{\"requirePayChangeApproval\":true}", 200);
        String sid = owner(post(BASE + "/payroll/structures"), "{\"name\":\"Engineer\",\"items\":[]}", 201).get("id").asText();
        JsonNode p = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-06\",\"monthlyBasic\":\"31000\",\"structureRef\":\"" + sid + "\",\"items\":[]}", 201);
        assertThat(p.get("structureName").isNull()).isTrue();
        owner(post(BASE + "/payroll/pay-changes/" + p.get("id").asText() + "/withdraw"), null, 200);
        // one change per person per file when approval is on
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, q(numOf(x) + ",2025-06,31000\n" + numOf(x) + ",2025-07,32000")))).contains("one change per person");
        assertThat(pending()).isEmpty();
        // a file of 305: the list reports the real count and the file view returns every row
        for (int i = 0; i < 305; i++) mongoTemplate.insert(new org.bson.Document("_id", "f" + i).append("organizationId", workspaceId).append("employeeId", x).append("effectiveMonth", "2031-01").append("status", "PENDING").append("batchId", "big").append("proposedBy", "z@z.test").append("proposedAt", new Date()).append("items", List.of()), "pay_changes");
        JsonNode all = owner(get(BASE + "/payroll/pay-changes?status=PENDING"), null, 200);
        assertThat(all.get("changes")).hasSize(300);
        JsonNode file = all.get("files").get(0); assertThat(file.get("batchId").asText()).isEqualTo("big"); assertThat(file.get("count").asInt()).isEqualTo(305);
        assertThat(owner(get(BASE + "/payroll/pay-changes?status=PENDING&batchId=big"), null, 200).get("changes")).hasSize(305);
    }

    @Test void anInterruptedApplyShowsAsWaitingAndAFileApprovalNamesPeopleNotIds() throws Exception {
        String x = hire("Ann", "ann.w@corp.test", "2020-01-05"), y = hire("Bob", "bob.w@corp.test", "2020-01-05");
        assign(x, "2025-01", "30000.00", "[]"); assign(y, "2025-01", "40000.00", "[]");
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        owner(put(BASE + "/payroll/settings"), "{\"requirePayChangeApproval\":true}", 200);
        JsonNode imp = owner(post(BASE + "/payroll/pay-changes/import"), q(numOf(x) + ",2025-06,31000\n" + numOf(y) + ",2025-06,41000"), 200);
        String batch = imp.get("batchId").asText();
        JsonNode rows = pending();
        String stuck = rows.get(0).get("id").asText();
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(stuck)), new org.springframework.data.mongodb.core.query.Update().set("status", "APPLYING").set("decidedBy", memberEmail).set("decidedAt", new Date(0)), "pay_changes");
        assertThat(pending()).as("an interrupted apply still shows").hasSize(2);
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, q(numOf(x) + ",2025-06,1")))).as("and still blocks a duplicate").contains("already waiting");
        JsonNode done = json(call(post(BASE + "/payroll/pay-changes/batches/" + batch + "/approve"), memberToken(), workspaceId, null));
        assertThat(done.get("applied").asInt()).isEqualTo(2);
        // the proposer's own file approval fails per person, by name
        JsonNode imp2 = owner(post(BASE + "/payroll/pay-changes/import"), q(numOf(x) + ",2025-07,32000"), 200);
        String msg = raw(call(post(BASE + "/payroll/pay-changes/batches/" + imp2.get("batchId").asText() + "/approve"), ownerToken(), workspaceId, null));
        assertThat(msg).contains("Ann T").contains("proposed this change").doesNotContain(x);
    }

    @Test void aPersonInASwitchedOffGradeCanStillHaveTheirPayChangedAndApprovalOfItSucceeds() throws Exception {
        String x = hire("Ann", "ann.o@corp.test", "2020-01-05");
        String g1 = grade("G1", "20000", "40000");
        owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-01\",\"monthlyBasic\":\"30000\",\"gradeId\":\"" + g1 + "\",\"items\":[]}", 201);
        owner(put(BASE + "/payroll/grades/" + g1), "{\"active\":false}", 200);
        owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"31000\",\"items\":[]}", 201);   // carried, so allowed
        String other = hire("Cy", "cy.o@corp.test", "2020-01-05");
        assertThat(raw(call(post(BASE + "/payroll/employees/" + other + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-04\",\"monthlyBasic\":\"31000\",\"gradeId\":\"" + g1 + "\",\"items\":[]}"))).as("choosing a switched-off grade for someone not in it is still refused").contains("GRADE_INACTIVE");
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        owner(put(BASE + "/payroll/settings"), "{\"requirePayChangeApproval\":true}", 200);
        JsonNode prop = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-05\",\"monthlyBasic\":\"32000\",\"items\":[]}", 201);
        assertThat(prop.get("gradeId").asText()).isEqualTo(g1);
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + prop.get("id").asText() + "/approve"), memberToken(), workspaceId, null))).isEqualTo(200);
        assertThat(owner(get(BASE + "/payroll/employees/" + x + "/assignments"), null, 200).get(0).get("gradeId").asText()).isEqualTo(g1);
    }

    @Test void anInterruptedApplyShowsCurrentPayCanBeRejectedWhenNothingWasWrittenAndNotWhenItWas() throws Exception {
        String x = hire("Ann", "ann.i@corp.test", "2020-01-05"), y = hire("Bob", "bob.i@corp.test", "2020-01-05");
        assign(x, "2025-01", "30000.00", "[]"); assign(y, "2025-01", "40000.00", "[]");
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        owner(put(BASE + "/payroll/settings"), "{\"requirePayChangeApproval\":true}", 200);
        String a = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-06\",\"monthlyBasic\":\"31000\",\"items\":[]}", 201).get("id").asText();
        String b = owner(post(BASE + "/payroll/employees/" + y + "/assignments"), "{\"effectiveMonth\":\"2025-06\",\"monthlyBasic\":\"41000\",\"items\":[]}", 201).get("id").asText();
        org.springframework.data.mongodb.core.query.Update stuck = new org.springframework.data.mongodb.core.query.Update().set("status", "APPLYING").set("decidedBy", memberEmail).set("decidedAt", new Date(0));
        for (String id : List.of(a, b)) mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id)), stuck, "pay_changes");
        // it still shows the pay in force, not "no pay yet"
        for (JsonNode r : pending()) { assertThat(r.get("current").isNull()).isFalse(); assertThat(r.get("currentChanged").asBoolean()).isFalse(); }
        // x: someone else changed the pay meanwhile, so approving would be refused; rejecting clears it and frees the slot
        owner(put(BASE + "/payroll/settings"), "{\"requirePayChangeApproval\":false}", 200);
        assign(x, "2025-03", "35000.00", "[]");
        owner(put(BASE + "/payroll/settings"), "{\"requirePayChangeApproval\":true}", 200);
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/" + a + "/approve"), memberToken(), workspaceId, null))).contains("PAY_CHANGED");
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + a + "/reject"), memberToken(), workspaceId, "{\"reason\":\"Superseded\"}"))).isEqualTo(200);
        owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-06\",\"monthlyBasic\":\"36000\",\"items\":[]}", 201);
        // y: the pay version was in fact written before the crash, so it can't be rejected, it is settled as applied
        mongoTemplate.insert(new org.bson.Document("_id", workspaceId + ":" + y + ":2025-06").append("organizationId", workspaceId).append("employeeId", y).append("effectiveFrom", "2025-06-01").append("monthlyBasic", new org.bson.types.Decimal128(new BigDecimal("41000.00"))).append("items", List.of()).append("createdBy", memberEmail).append("createdAt", new Date()).append("changeId", b), "pay_assignments");
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/" + b + "/reject"), memberToken(), workspaceId, "{\"reason\":\"No\"}"))).contains("ALREADY_APPLIED");
        assertThat(mongoTemplate.findOne(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(b)), org.bson.Document.class, "pay_changes").getString("status")).isEqualTo("APPLIED");
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/" + b + "/withdraw"), ownerToken(), workspaceId, null))).contains("WRONG_STATE");
    }

    @Test void oneOffsCanWaitForAnotherAdministratorBeforeTheyReachPay() throws Exception {
        String a = hire("Full", "a@corp.test", "2020-01-05");
        assign(a, "2025-01", "30000.00", "[]");
        String url = BASE + "/payroll/employees/" + a + "/adjustments", mine = BASE + "/payroll/employees/" + me + "/adjustments";
        String body = "{\"month\":\"" + M + "\",\"kind\":\"EARNING\",\"name\":\"Spot bonus\",\"amount\":\"5000.00\",\"category\":\"BONUS\"}";
        owner(put(BASE + "/payroll/settings"), "{\"requireOneOffApproval\":true}", 200);
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        // only a workspace administrator may switch it
        assertThat(status(asMember(put(BASE + "/payroll/settings"), "{\"requireOneOffApproval\":false}"))).isEqualTo(403);
        JsonNode one = owner(post(url), body, 201);
        assertThat(one.get("status").asText()).isEqualTo("PENDING");
        String id = one.get("id").asText();
        calc(M);
        for (JsonNode l : slips(M).get(a).get("lines")) assertThat(l.get("name").asText()).isNotEqualTo("Spot bonus");   // a pending one-off pays nothing
        // the adder cannot approve their own; a reject needs a reason
        assertThat(raw(call(post(BASE + "/payroll/adjustments/" + id + "/approve"), ownerToken(), workspaceId, null))).contains("SAME_APPROVER");
        assertThat(status(asMember(post(BASE + "/payroll/adjustments/" + id + "/reject"), "{}"))).isEqualTo(400);
        // a person's own pay cannot take a one-off from them or be approved by them
        assertThat(status(asMember(post(mine), body))).isEqualTo(403);
        JsonNode forMe = owner(post(mine), body, 201);
        assertThat(status(asMember(post(BASE + "/payroll/adjustments/" + forMe.get("id").asText() + "/approve"), null))).isEqualTo(403);
        // a run cannot be approved while one waits
        owner(post(BASE + "/payroll/adjustments/" + forMe.get("id").asText() + "/void"), null, 200);
        JsonNode ok = json(asMember(post(BASE + "/payroll/adjustments/" + id + "/approve"), null));
        assertThat(ok.get("status").asText()).isEqualTo("APPROVED"); assertThat(ok.get("decidedBy").asText()).isEqualToIgnoringCase(memberEmail);
        assertThat(raw(asMember(post(BASE + "/payroll/adjustments/" + id + "/approve"), null))).contains("WRONG_STATE");
        // a second one waits and then is rejected
        JsonNode two = owner(post(url), body.replace("Spot bonus", "Extra"), 201);
        JsonNode rej = json(asMember(post(BASE + "/payroll/adjustments/" + two.get("id").asText() + "/reject"), "{\"reason\":\"Not agreed\"}"));
        assertThat(rej.get("status").asText()).isEqualTo("REJECTED"); assertThat(rej.get("decisionNote").asText()).isEqualTo("Not agreed");
        calc(M);
        JsonNode s = slips(M).get(a);
        eq(s, "gross", "35000.00"); assertThat(line(s, "Spot bonus").get("amount").decimalValue()).isEqualByComparingTo("5000.00");
        for (JsonNode l : s.get("lines")) assertThat(l.get("name").asText()).isNotEqualTo("Extra");
        // approving a decided one-off after a calculation makes the run stale; a waiting one blocks approval
        JsonNode three = owner(post(url), body.replace("Spot bonus", "Late"), 201);
        assertThat(raw(asMember(post(BASE + "/payroll/runs/" + M + "/approve"), null))).contains("ONEOFFS_PENDING");
        asMember(post(BASE + "/payroll/adjustments/" + three.get("id").asText() + "/approve"), null);
        assertThat(raw(asMember(post(BASE + "/payroll/runs/" + M + "/approve"), null))).contains("STALE_RUN");
        // another workspace cannot touch it, whatever the action
        JsonNode four = owner(post(url), body.replace("Spot bonus", "Other ws"), 201);
        for (String act : new String[]{"/void", "/approve"}) assertThat(status(call(post(BASE + "/payroll/adjustments/" + four.get("id").asText() + act), otherOwnerToken(), otherWorkspaceId, null))).as(act).isIn(403, 404);
        assertThat(status(call(post(BASE + "/payroll/adjustments/" + four.get("id").asText() + "/reject"), otherOwnerToken(), otherWorkspaceId, "{\"reason\":\"x\"}"))).isIn(403, 404);
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200).toString()).contains("Other ws");
    }

    @Test void manualOvertimeAndImportedRowsAlsoWaitAndOneAdministratorCannotVoidOrApproveTheirOwn() throws Exception {
        String a = hire("Full", "a@corp.test", "2020-01-05");
        assign(a, "2025-01", "30000.00", "[]");
        assign(me, "2025-01", "30000.00", "[]");
        owner(put(BASE + "/payroll/settings"), "{\"requireOneOffApproval\":true,\"standardMonthlyHours\":\"160\",\"requireSeparateApprover\":false}", 200);
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        // hand-typed overtime waits like any other one-off, and cannot be put on your own pay
        JsonNode ot = owner(post(BASE + "/payroll/employees/" + a + "/overtime"), "{\"month\":\"" + M + "\",\"hours\":\"4\",\"multiplier\":\"1.5\"}", 201);
        assertThat(ot.get("status").asText()).isEqualTo("PENDING");
        assertThat(status(asMember(post(BASE + "/payroll/employees/" + me + "/overtime"), "{\"month\":\"" + M + "\",\"hours\":\"4\",\"multiplier\":\"1.5\"}"))).isEqualTo(403);
        // CSV rows land as waiting, and a row for the administrator's own pay stops the whole file
        String num = owner(get(BASE + "/employees/" + a), null, 200).path("employeeNumber").asText();
        String myNum = owner(get(BASE + "/employees/" + me), null, 200).path("employeeNumber").asText();
        String imp = BASE + "/payroll/adjustments/import";
        String good = "employeeNumber,month,kind,name,amount,category\n" + num + "," + M + ",EARNING,Diwali,1000.00,BONUS\n" + num + "," + M + ",DEDUCTION,Recovery,200.00,\n";
        assertThat(status(asMember(post(imp), om.writeValueAsString(Map.of("csv", good.replace(num, myNum)))))).isEqualTo(400);
        JsonNode done = json(asMember(post(imp), om.writeValueAsString(Map.of("csv", good))));
        assertThat(done.get("imported").asInt()).isEqualTo(2); assertThat(done.get("pendingApproval").asBoolean()).isTrue();
        List<String> ids = new ArrayList<>();
        for (JsonNode x : owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)) { assertThat(x.get("status").asText()).isEqualTo("PENDING"); ids.add(x.get("id").asText()); }
        assertThat(ids).hasSize(3);
        calc(M);
        for (JsonNode l : slips(M).get(a).get("lines")) assertThat(l.get("name").asText()).doesNotContain("Overtime").isNotEqualTo("Diwali");
        // approve exactly these; the adder's own are skipped with a reason and the rest go through
        JsonNode mine = json(call(post(BASE + "/payroll/adjustments/approve"), ownerToken(), workspaceId, om.writeValueAsString(Map.of("ids", ids))));
        assertThat(mine.get("approved").asInt()).isEqualTo(2);                                  // the member added the two CSV rows; the owner's own overtime is skipped
        assertThat(mine.get("skipped")).hasSize(1);
        assertThat(mine.get("skipped").get(0).get("reason").asText()).contains("another payroll administrator");
        JsonNode rest = json(asMember(post(BASE + "/payroll/adjustments/approve"), om.writeValueAsString(Map.of("ids", ids))));
        assertThat(rest.get("approved").asInt()).isEqualTo(1); assertThat(rest.get("skipped")).hasSize(2);
        assertThat(status(asMember(post(BASE + "/payroll/adjustments/approve"), "{\"ids\":[]}"))).isEqualTo(400);
        // an approved item on your own pay cannot be voided by you; someone else can still void it
        String ownId = owner(post(BASE + "/payroll/employees/" + me + "/adjustments"), "{\"month\":\"" + M + "\",\"kind\":\"DEDUCTION\",\"name\":\"Advance\",\"amount\":\"500.00\"}", 201).get("id").asText();
        assertThat(status(asMember(post(BASE + "/payroll/adjustments/" + ownId + "/approve"), null))).isEqualTo(403);
        owner(put(BASE + "/payroll/settings"), "{\"requireOneOffApproval\":false}", 200);
        String free = owner(post(BASE + "/payroll/employees/" + me + "/adjustments"), "{\"month\":\"" + M + "\",\"kind\":\"DEDUCTION\",\"name\":\"Free\",\"amount\":\"5.00\"}", 201).get("id").asText();
        owner(put(BASE + "/payroll/settings"), "{\"requireOneOffApproval\":true}", 200);
        assertThat(status(asMember(post(BASE + "/payroll/adjustments/" + free + "/void"), null))).isEqualTo(403);
        owner(post(BASE + "/payroll/adjustments/" + free + "/void"), null, 200);
    }

    @Test void aMisspeltOrIncompleteCsvHeaderRejectsTheFileInsteadOfChangingTaxTreatment() throws Exception {
        String a = hire("Full", "a@corp.test", "2020-01-05");
        String num = owner(get(BASE + "/employees/" + a), null, 200).path("employeeNumber").asText();
        String imp = BASE + "/payroll/adjustments/import";
        String row = num + "," + M + ",EARNING,Gift,100.00,BONUS,false\n";
        for (String head : new String[]{"employeeNumber,month,kind,name,amount,category,taxible", "employeeNumber,month,kind,amount,name,category,taxable", "employeeNumber,month,kind,name,amount,category,category", "employeeNumber,month,kind,name"}) {
            String msg = raw(call(post(imp), ownerToken(), workspaceId, om.writeValueAsString(Map.of("csv", head + "\n" + row))));
            assertThat(msg).as(head).contains("INVALID_HEADER");
        }
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)).isEmpty();
        assertThat(owner(post(imp), om.writeValueAsString(Map.of("csv", "employeeNumber,month,kind,name,amount,category,taxable\n" + row)), 200).get("imported").asInt()).isEqualTo(1);
    }

    @Test void oneOffsAreAddedStraightAwayWhenApprovalIsOff() throws Exception {
        String a = hire("Full", "a@corp.test", "2020-01-05");
        JsonNode one = owner(post(BASE + "/payroll/employees/" + a + "/adjustments"), "{\"month\":\"" + M + "\",\"kind\":\"EARNING\",\"name\":\"Bonus\",\"amount\":\"100.00\"}", 201);
        assertThat(one.get("status").asText()).isEqualTo("APPROVED"); assertThat(one.get("category").asText()).isEqualTo("OTHER");
    }

    @Test void overtimeApprovedFromAttendanceIsNotHeldAgainByOneOffApproval() throws Exception {
        String a = hire("Full", "a@corp.test", "2020-01-05");
        assign(a, M, "32000.00", "[]");
        owner(put(BASE + "/payroll/settings"), "{\"standardMonthlyHours\":\"160\",\"requireOneOffApproval\":true}", 200);
        String shift = owner(post(BASE + "/shifts"), "{\"name\":\"Mon\",\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"workdays\":[1],\"timezone\":\"UTC\"}", 201).get("id").asText();
        owner(post(BASE + "/employees/" + a + "/shift"), "{\"shiftId\":\"" + shift + "\",\"effectiveFrom\":\"2020-01-06\"}", 201);
        worked(a, "2025-03-03", 600);
        owner(put(BASE + "/payroll/overtime-policy"), "{\"workdayMultiplier\":\"1.5\",\"restDayMultiplier\":\"2\",\"minDailyMinutes\":\"30\"}", 200);
        JsonNode made = owner(post(BASE + "/payroll/overtime-proposals/approve"), "{\"employeeId\":\"" + a + "\",\"month\":\"" + M + "\",\"workdayHours\":\"2\"}", 201).get("adjustments");
        assertThat(made).hasSize(1);
        for (JsonNode x : owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)) assertThat(x.get("status").asText()).isEqualTo("APPROVED");
        calc(M);
        assertThat(slips(M).get(a).get("lines").toString()).contains("Overtime 2 h at 1.5x");
    }

    @Test void anAdministratorCannotRejectAWaitingOneOffOnTheirOwnPay() throws Exception {
        owner(put(BASE + "/payroll/settings"), "{\"requireOneOffApproval\":true}", 200);
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        String id = owner(post(BASE + "/payroll/employees/" + me + "/adjustments"), "{\"month\":\"" + M + "\",\"kind\":\"DEDUCTION\",\"name\":\"Advance\",\"amount\":\"500.00\"}", 201).get("id").asText();
        assertThat(status(asMember(post(BASE + "/payroll/adjustments/" + id + "/reject"), "{\"reason\":\"No\"}"))).isEqualTo(403);
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200).get(0).get("status").asText()).isEqualTo("PENDING");
    }

    @Test void afterTheInputCutOffOnlyAWorkspaceAdministratorCanStillChangeAMonthsInputs() throws Exception {
        String a = hire("Full", "a@corp.test", "2020-01-05");
        assign(a, "2025-01", "30000.00", "[]");
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        owner(put(BASE + "/payroll/settings"), "{\"standardMonthlyHours\":\"160\"}", 200);
        String url = BASE + "/payroll/employees/" + a + "/adjustments";
        String body = "{\"month\":\"" + M + "\",\"kind\":\"EARNING\",\"name\":\"Late\",\"amount\":\"10.00\"}";
        assertThat(status(asMember(post(url), body))).as("no cut-off set").isEqualTo(201);
        // setting it: range checked, workspace administrators only
        assertThat(raw(call(put(BASE + "/payroll/settings"), ownerToken(), workspaceId, "{\"inputCutoffDay\":29}"))).contains("INVALID_CUTOFF");
        assertThat(status(asMember(put(BASE + "/payroll/settings"), "{\"inputCutoffDay\":5}"))).isEqualTo(403);
        assertThat(owner(put(BASE + "/payroll/settings"), "{\"inputCutoffDay\":5}", 200).get("inputCutoffDay").asInt()).isEqualTo(5);
        // March 2025 closed long ago: the payroll administrator is stopped on every input path, the workspace administrator is not
        String id = owner(post(url), body.replace("Late", "Owner late"), 201).get("id").asText();
        assertThat(raw(asMember(post(url), body))).contains("INPUT_CUTOFF");
        assertThat(raw(asMember(post(BASE + "/payroll/employees/" + a + "/overtime"), "{\"month\":\"" + M + "\",\"hours\":\"2\",\"multiplier\":\"1.5\"}"))).contains("INPUT_CUTOFF");
        assertThat(raw(asMember(post(BASE + "/payroll/adjustments/" + id + "/void"), null))).contains("INPUT_CUTOFF");
        String num = owner(get(BASE + "/employees/" + a), null, 200).path("employeeNumber").asText();
        assertThat(raw(asMember(post(BASE + "/payroll/adjustments/import"), om.writeValueAsString(Map.of("csv", num + "," + M + ",EARNING,Z,1.00"))))).contains("IMPORT_REJECTED").contains("closed on");
        owner(post(BASE + "/payroll/adjustments/" + id + "/void"), null, 200);
        // approvals count as inputs too
        owner(put(BASE + "/payroll/settings"), "{\"inputCutoffDay\":0,\"requireOneOffApproval\":true}", 200);
        String waiting = owner(post(url), body.replace("Late", "Waiting"), 201).get("id").asText();
        owner(put(BASE + "/payroll/settings"), "{\"inputCutoffDay\":1}", 200);
        assertThat(raw(asMember(post(BASE + "/payroll/adjustments/" + waiting + "/approve"), null))).contains("INPUT_CUTOFF");
    }

    @Test void theCutOffDateFallsInThePayMonthOrTheMonthAfterWhenPayIsInTheNextMonth() {
        PaySettings s = new PaySettings(); s.setInputCutoffDay(10);
        assertThat(HrPayroll.cutoffDate(s, java.time.YearMonth.of(2025, 3))).hasToString("2025-03-10");
        s.setPaidInNextMonth(true);
        assertThat(HrPayroll.cutoffDate(s, java.time.YearMonth.of(2025, 12))).hasToString("2026-01-10");
        s.setInputCutoffDay(0);
        assertThat(HrPayroll.cutoffDate(s, java.time.YearMonth.of(2025, 3))).isNull();
    }

    @Test void whileOneOffApprovalIsOnNobodyCanAddCancelOrDeferALoanOnTheirOwnPay() throws Exception {
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        String body = "{\"kind\":\"LOAN\",\"principal\":\"1000.00\",\"instalments\":2,\"firstMonth\":\"" + M + "\"}";
        assertThat(status(asMember(post(BASE + "/payroll/employees/" + me + "/loans"), body))).as("setting off").isEqualTo(201);
        owner(put(BASE + "/payroll/settings"), "{\"requireOneOffApproval\":true}", 200);
        assertThat(status(asMember(post(BASE + "/payroll/employees/" + me + "/loans"), body))).isEqualTo(403);
        JsonNode loan = owner(post(BASE + "/payroll/employees/" + me + "/loans"), body, 201);
        assertThat(status(asMember(post(BASE + "/payroll/loans/" + loan.get("id").asText() + "/cancel"), null))).isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/payroll/loan-instalments/" + loan.get("instalments").get(0).get("id").asText() + "/defer"), null))).isEqualTo(403);
    }

    @Test void undoingASettlementIsSafeToRepeatAfterAFailureAndReturnsLeaveDaysOnlyOnce() throws Exception {
        String annual = owner(post(BASE + "/leave-types"), "{\"name\":\"Annual\",\"daysPerYear\":12,\"paid\":true}", 201).get("id").asText();
        String a = hire("Leaver", "a@corp.test", "2020-01-05");
        assign(a, "2025-01", "31000.00", "[]");
        owner(post(BASE + "/payroll/employees/" + a + "/loans"), "{\"kind\":\"LOAN\",\"principal\":\"6000.00\",\"instalments\":3,\"firstMonth\":\"" + M + "\"}", 201);
        owner(post(BASE + "/employees/" + a + "/terminate"), "{\"exitDate\":\"2025-02-15\"}", 200);
        String settle = BASE + "/payroll/employees/" + a + "/settlement";
        owner(post(settle), "{\"targetMonth\":\"" + M + "\",\"encashments\":[{\"typeId\":\"" + annual + "\",\"days\":4}]}", 200);
        assertThat(owner(get(settle), null, 200).get("paidLeave").get(0).get("available").asDouble()).isEqualTo(8.0);
        // a crash part-way leaves the settlement UNDOING; undo carries on from there
        mongoTemplate.getCollection("pay_settlements").updateMany(new org.bson.Document(), new org.bson.Document("$set", new org.bson.Document("status", "UNDOING")));
        owner(post(settle + "/undo"), null, 200);
        assertThat(owner(get(settle), null, 200).get("paidLeave").get(0).get("available").asDouble()).isEqualTo(12.0);
        assertThat(raw(call(post(settle + "/undo"), ownerToken(), workspaceId, null))).contains("NOT_SETTLED");
        assertThat(owner(get(settle), null, 200).get("paidLeave").get(0).get("available").asDouble()).as("not returned twice").isEqualTo(12.0);
        for (JsonNode l : owner(get(BASE + "/payroll/loans"), null, 200)) assertThat(l.get("status").asText()).isEqualTo("ACTIVE");
    }

    @Test void aSettlementCanPayOrRecoverNoticeAndAddABonusAndPrintsAStatement() throws Exception {
        String a = hire("Leaver", "a@corp.test", "2020-01-05");
        assign(a, "2025-01", "31000.00", "[]");
        owner(post(BASE + "/employees/" + a + "/terminate"), "{\"exitDate\":\"2025-02-15\"}", 200);
        String settle = BASE + "/payroll/employees/" + a + "/settlement";
        assertThat(raw(call(get(settle + "/statement"), ownerToken(), workspaceId, null))).contains("NOT_SETTLED");
        assertThat(raw(call(post(settle), ownerToken(), workspaceId, "{\"targetMonth\":\"" + M + "\"}"))).contains("NOTHING_TO_SETTLE");
        assertThat(raw(call(post(settle), ownerToken(), workspaceId, "{\"targetMonth\":\"" + M + "\",\"noticePayDays\":5,\"noticeRecoveryDays\":2}"))).contains("INVALID_NOTICE");
        for (String bad : new String[]{"\"noticePayDays\":-1", "\"noticePayDays\":2.3", "\"noticePayDays\":400", "\"noticeRecoveryDays\":\"x\"", "\"bonus\":\"-5\"", "\"bonus\":\"abc\"", "\"bonus\":\"10\",\"bonusTaxable\":\"maybe\""})
            assertThat(status(call(post(settle), ownerToken(), workspaceId, "{\"targetMonth\":\"" + M + "\"," + bad + "}"))).as(bad).isEqualTo(400);
        assertThat(mongoTemplate.getCollection("pay_settlements").countDocuments()).isZero();
        // notice paid in lieu (31,000 / 28 = 1,107.142857 a day) and a bonus
        JsonNode done = owner(post(settle), "{\"targetMonth\":\"" + M + "\",\"noticePayDays\":5,\"bonus\":\"1000.00\",\"bonusTaxable\":false}", 200);
        eq(done, "noticeAmount", "5535.71"); eq(done, "bonus", "1000.00");
        calc(M);
        JsonNode sl = slips(M).get(a);
        eq(sl, "gross", "6535.71"); eq(line(sl, "Notice pay in lieu"), "amount", "5535.71"); eq(line(sl, "Bonus at exit"), "amount", "1000.00");
        // the statement is a PDF for payroll administrators only
        MvcResult pdf = call(get(settle + "/statement"), ownerToken(), workspaceId, null);
        assertThat(status(pdf)).isEqualTo(200); assertThat(pdf.getResponse().getContentType()).isEqualTo("application/pdf");
        assertThat(new String(pdf.getResponse().getContentAsByteArray(), 0, 4)).isEqualTo("%PDF");
        assertThat(status(asMember(get(settle + "/statement"), null))).isEqualTo(403);
        // undo, then recover notice that wasn't served instead
        owner(post(settle + "/undo"), null, 200);
        JsonNode rec = owner(post(settle), "{\"targetMonth\":\"" + M + "\",\"noticeRecoveryDays\":3,\"bonus\":\"500.00\"}", 200);
        eq(rec, "noticeAmount", "3321.43");
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/calculate"), ownerToken(), workspaceId, null))).as("a recovery bigger than what is paid blocks the run").contains("NEGATIVE_NET");
        owner(post(settle + "/undo"), null, 200);
        owner(post(settle), "{\"targetMonth\":\"" + M + "\",\"noticeRecoveryDays\":3,\"bonus\":\"5000.00\"}", 200);
        calc(M);
        sl = slips(M).get(a);
        eq(sl, "gross", "5000.00"); eq(sl, "net", "1678.57"); eq(line(sl, "Notice period recovery"), "amount", "3321.43"); assertThat(line(sl, "Notice period recovery").get("kind").asText()).isEqualTo("DEDUCTION");
        owner(post(BASE + "/payroll/adjustments/" + owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200).get(0).get("id").asText() + "/void"), null, 409);
    }

    @Test void noticeAndBonusInASettlementWaitForASecondAdministratorWhenApprovalIsOn() throws Exception {
        String a = hire("Leaver", "a@corp.test", "2020-01-05");
        assign(a, "2025-01", "31000.00", "[]");
        owner(post(BASE + "/employees/" + a + "/terminate"), "{\"exitDate\":\"2025-02-15\"}", 200);
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        owner(put(BASE + "/payroll/settings"), "{\"requireOneOffApproval\":true}", 200);
        String settle = BASE + "/payroll/employees/" + a + "/settlement";
        owner(post(settle), "{\"targetMonth\":\"" + M + "\",\"noticePayDays\":2,\"bonus\":\"900.00\"}", 200);
        calc(M);
        JsonNode before = slips(M).get(a);
        if (before != null) eq(before, "gross", "0.00");         // nothing reaches pay until approved
        assertThat(raw(call(get(settle + "/statement"), ownerToken(), workspaceId, null))).isNotEmpty();
        List<String> ids = new ArrayList<>(); for (JsonNode x : owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)) { assertThat(x.get("status").asText()).isEqualTo("PENDING"); ids.add(x.get("id").asText()); }
        assertThat(ids).hasSize(2);
        assertThat(raw(call(post(BASE + "/payroll/adjustments/" + ids.get(0) + "/approve"), ownerToken(), workspaceId, null))).contains("SAME_APPROVER");
        for (String id : ids) owner2(id);
        calc(M);
        eq(slips(M).get(a), "gross", "3114.29");               // 2 days 2,214.29 + 900.00
    }
    void owner2(String adjId) throws Exception { assertThat(status(asMember(post(BASE + "/payroll/adjustments/" + adjId + "/approve"), null))).isEqualTo(200); }

    MvcResult receiptUp(String claim, String name, byte[] bytes, boolean asOwner) throws Exception {
        var b = multipart(BASE + "/payroll/claims/" + claim + "/receipts").file(new org.springframework.mock.web.MockMultipartFile("file", name, "application/pdf", bytes));
        b.header("Authorization", authHeader(asOwner ? ownerToken() : memberToken())).header("X-Workspace-Id", workspaceId);
        return mvc.perform(b).andReturn();
    }

    @Test void claimCategoriesEnforceLimitsReceiptsAndTheTaxableFlag() throws Exception {
        assign(me, M, "10000.00", "[]");
        String date = java.time.LocalDate.now().minusDays(2).toString();
        String month = date.substring(0, 7);
        assertThat(status(asMember(post(BASE + "/payroll/claim-categories"), "{\"name\":\"Travel\"}"))).as("only payroll administrators set the policy").isEqualTo(403);
        owner(post(BASE + "/payroll/claim-categories"), "{\"name\":\"Travel\"}", 201);
        JsonNode travel = json(asMember(get(BASE + "/payroll/claim-categories"), null)).get(0);
        String tid = travel.get("id").asText();
        owner(put(BASE + "/payroll/claim-categories/" + tid), "{\"perClaimLimit\":\"1000.00\",\"monthlyLimit\":\"1500.00\",\"receiptRequired\":true,\"taxable\":true}", 200);
        owner(post(BASE + "/payroll/claim-categories"), "{\"name\":\"travel\"}", 409);                                       // names are unique, ignoring case
        owner(put(BASE + "/payroll/claim-categories/" + tid), "{\"perClaimLimit\":\"2000.00\"}", 400);                        // per claim above monthly
        // with a policy in place the category must be one of the listed ones, and the per-claim limit is enforced
        assertThat(raw(asMember(post(BASE + "/payroll/claims"), "{\"category\":\"Gifts\",\"description\":\"x\",\"expenseDate\":\"" + date + "\",\"amount\":\"10.00\"}"))).contains("INVALID_CATEGORY");
        assertThat(raw(asMember(post(BASE + "/payroll/claims"), claimBody("1200.00", date)))).contains("OVER_LIMIT");
        String c1 = json(asMember(post(BASE + "/payroll/claims"), claimBody("900.00", date).replace("Travel", "TRAVEL"))).get("id").asText();
        assertThat(raw(asMember(post(BASE + "/payroll/claims"), claimBody("700.00", date)))).as("900 already claimed this month, so 700 breaks the 1,500 monthly limit").contains("OVER_LIMIT");
        // approval needs a receipt
        assertThat(raw(call(post(BASE + "/payroll/claims/" + c1 + "/approve"), ownerToken(), workspaceId, "{\"targetMonth\":\"" + M + "\"}"))).contains("RECEIPT_REQUIRED");
        byte[] pdf = "%PDF-1.4 receipt".getBytes();
        assertThat(status(receiptUp(c1, "bill.pdf", pdf, false))).isEqualTo(200);
        assertThat(status(receiptUp(c1, "evil.exe", pdf, false))).isEqualTo(400);
        assertThat(status(receiptUp(c1, "other.pdf", pdf, true))).as("only the claimant adds receipts").isEqualTo(404);
        String rid = json(asMember(get(BASE + "/payroll/my-claims"), null)).get(0).get("receipts").get(0).get("id").asText();
        assertThat(raw(call(get(BASE + "/payroll/claims/" + c1 + "/receipts/" + rid), ownerToken(), workspaceId, null))).startsWith("%PDF");
        // another workspace can't open it (a payroll administrator and the claimant can; the test users have no third role)
        assertThat(status(call(get(BASE + "/payroll/claims/" + c1 + "/receipts/" + rid), otherOwnerToken(), otherWorkspaceId, null))).isGreaterThanOrEqualTo(400);
        // two submissions that raced past the monthly limit are caught when the second is approved
        com.prowosma.backend.hr.payroll.PayClaim race = new com.prowosma.backend.hr.payroll.PayClaim();
        race.setOrganizationId(workspaceId); race.setEmployeeId(me); race.setCategory("Travel"); race.setCategoryId(tid); race.setDescription("Raced"); race.setExpenseDate(date); race.setAmount(new java.math.BigDecimal("900.00")); race.setStatus("SUBMITTED"); com.prowosma.backend.hr.payroll.PayClaim.Receipt rr = new com.prowosma.backend.hr.payroll.PayClaim.Receipt(); rr.setId("r1"); rr.setName("x.pdf"); race.getReceipts().add(rr); race.setCreatedAt(java.time.Instant.now());
        mongoTemplate.insert(race);
        owner(post(BASE + "/payroll/claims/" + c1 + "/approve"), "{\"targetMonth\":\"" + M + "\"}", 200);
        assertThat(raw(call(post(BASE + "/payroll/claims/" + race.getId() + "/approve"), ownerToken(), workspaceId, "{\"targetMonth\":\"" + M + "\"}"))).contains("OVER_LIMIT");
        mongoTemplate.remove(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(race.getId())), com.prowosma.backend.hr.payroll.PayClaim.class);
        assertThat(status(receiptUp(c1, "late.pdf", pdf, false))).as("no receipts after the decision").isEqualTo(409);
        calc(M);
        JsonNode l = line(slips(M).get(me), "Reimbursement: Travel");
        eq(l, "amount", "900.00");
        assertThat(l.get("taxable").asBoolean()).as("the taxable flag of the category reaches the payslip line").isTrue();
        // a category switched off stops new claims but old ones stay
        owner(put(BASE + "/payroll/claim-categories/" + tid), "{\"active\":false}", 200);
        assertThat(json(asMember(get(BASE + "/payroll/claim-categories"), null)).size()).as("an inactive category is hidden from the claim form").isEqualTo(0);
        assertThat(json(call(get(BASE + "/payroll/claim-categories"), ownerToken(), workspaceId, null)).size()).isEqualTo(1);
        assertThat(month).isNotEmpty();
    }

    @Test void arrearsAreSplitIntoTaxableNonTaxableAndDeductionLinesAndAreNotTakenTwice() throws Exception {
        String phone = comp("Phone", "EARNING", "FIXED", null);
        owner(put(BASE + "/payroll/components/" + phone), "{\"taxable\":false}", 200);
        String a = hire("Split", "s@corp.test", "2020-01-05");
        String items = "[{\"componentId\":\"" + hra + "\"},{\"componentId\":\"" + phone + "\",\"amount\":\"500.00\"},{\"componentId\":\"" + welfare + "\"}]";
        String revisedItems = "[{\"componentId\":\"" + hra + "\"},{\"componentId\":\"" + phone + "\",\"amount\":\"800.00\"},{\"componentId\":\"" + welfare + "\"}]";
        assign(a, "2025-01", "10000.00", items);
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        for (String m : List.of("2025-01", "2025-02")) { calc(m); owner(post(BASE + "/payroll/runs/" + m + "/approve"), null, 200); }
        eq(slips("2025-01").get(a), "net", "14355.00");                    // 10,000 + 4,000 + 500 - 1% of 14,500
        String body = "{\"effectiveFrom\":\"2025-01\",\"targetMonth\":\"" + M + "\",\"monthlyBasic\":\"12000.00\",\"items\":" + revisedItems + "}";
        JsonNode prev = owner(post(BASE + "/payroll/employees/" + a + "/arrears/preview"), body, 200);
        JsonNode jan = prev.get("months").get(0);                           // revised: 12,000 + 4,800 + 800 = 17,600 gross, welfare 176
        eq(jan, "taxableEarnings", "2800.00"); eq(jan, "nonTaxableEarnings", "300.00"); eq(jan, "deductions", "31.00"); eq(jan, "difference", "3069.00");
        owner(post(BASE + "/payroll/employees/" + a + "/arrears"), body, 200);
        assign(a, M, "10000.00", items);                                    // March itself stays on the old pay so the arrears stand out
        calc(M);
        JsonNode s = slips(M).get(a);
        eq(line(s, "Arrears for 2025-01"), "amount", "2800.00"); assertThat(line(s, "Arrears for 2025-01").get("taxable").asBoolean()).isTrue();
        eq(line(s, "Arrears for 2025-01 (not taxable)"), "amount", "300.00"); assertThat(line(s, "Arrears for 2025-01 (not taxable)").get("taxable").asBoolean()).isFalse();
        eq(line(s, "Arrears deductions for 2025-01"), "amount", "31.00");
        // the 1% welfare deduction is worked on March's own pay only: the arrears already carry their own difference, so it is not taken twice
        eq(line(s, "Welfare"), "amount", "145.00");
        eq(s, "gross", "20700.00"); eq(s, "net", "20493.00");                // 14,500 + 2 x 3,100 - (145 + 2 x 31)
        // a second revision starts from what was already paid
        JsonNode again = owner(post(BASE + "/payroll/employees/" + a + "/arrears/preview"), "{\"effectiveFrom\":\"2025-02\",\"targetMonth\":\"" + M + "\",\"monthlyBasic\":\"12000.00\",\"items\":" + revisedItems + "}", 200);
        eq(again.get("months").get(0), "difference", "0.00");
        assertThat(raw(call(post(BASE + "/payroll/employees/" + a + "/arrears"), ownerToken(), workspaceId, "{\"effectiveFrom\":\"2025-02\",\"targetMonth\":\"" + M + "\",\"monthlyBasic\":\"12000.00\",\"items\":" + revisedItems + "}"))).contains("NO_DIFFERENCE");
        // voiding one line takes back the whole set, and the arrears can then be worked out and added again
        JsonNode adj = owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200);
        String firstId = null; for (JsonNode n : adj) if (n.get("arrears").asBoolean()) { firstId = n.get("id").asText(); break; }
        owner(post(BASE + "/payroll/adjustments/" + firstId + "/void"), null, 200);
        for (JsonNode n : owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)) assertThat(n.get("voided").asBoolean()).as(n.get("name").asText()).isTrue();
        owner(post(BASE + "/payroll/employees/" + a + "/arrears"), body, 200);
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200).size()).isEqualTo(12);      // 6 voided, 6 new
    }

    @Test void arrearsWaitForApprovalWhenItIsOnAndNobodyAddsThemToTheirOwnPay() throws Exception {
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        String a = hire("Appr", "ap@corp.test", "2020-01-05");
        assign(a, "2025-01", "10000.00", "[]"); assign(me, "2025-01", "10000.00", "[]");
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        calc("2025-01"); owner(post(BASE + "/payroll/runs/2025-01/approve"), null, 200);
        owner(put(BASE + "/payroll/settings"), "{\"requireOneOffApproval\":true}", 200);
        String body = "{\"effectiveFrom\":\"2025-01\",\"targetMonth\":\"2025-02\",\"monthlyBasic\":\"11000.00\",\"items\":[]}";
        assertThat(status(asMember(post(BASE + "/payroll/employees/" + me + "/arrears"), body))).as("not on your own pay").isEqualTo(403);
        owner(post(BASE + "/payroll/employees/" + a + "/arrears"), body, 200);
        JsonNode adj = owner(get(BASE + "/payroll/adjustments?month=2025-02"), null, 200);
        assertThat(adj.get(0).get("status").asText()).isEqualTo("PENDING");
        assertThat(raw(call(post(BASE + "/payroll/runs/2025-02/calculate"), ownerToken(), workspaceId, null))).isNotEmpty();
        assertThat(raw(call(post(BASE + "/payroll/runs/2025-02/approve"), ownerToken(), workspaceId, null))).contains("ONEOFFS_PENDING");
        assertThat(status(asMember(post(BASE + "/payroll/adjustments/" + adj.get(0).get("id").asText() + "/approve"), null))).isEqualTo(200);
        for (JsonNode n : owner(get(BASE + "/payroll/adjustments?month=2025-02"), null, 200)) assertThat(n.get("status").asText()).isEqualTo("APPROVED");
    }

    @Test void arrearsAppliedAtTheSameTimeAreOnlyPaidOnce() throws Exception {
        String a = hire("Race", "r@corp.test", "2020-01-05");
        assign(a, "2025-01", "10000.00", "[]");
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        calc("2025-01"); owner(post(BASE + "/payroll/runs/2025-01/approve"), null, 200);
        String body = "{\"effectiveFrom\":\"2025-01\",\"targetMonth\":\"2025-02\",\"monthlyBasic\":\"11000.00\",\"items\":[]}";
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(6);
        List<java.util.concurrent.Future<MvcResult>> fs = new ArrayList<>();
        for (int i = 0; i < 6; i++) fs.add(pool.submit(() -> call(post(BASE + "/payroll/employees/" + a + "/arrears"), ownerToken(), workspaceId, body)));
        int ok = 0;
        for (java.util.concurrent.Future<MvcResult> f : fs) { MvcResult r = f.get(60, java.util.concurrent.TimeUnit.SECONDS); if (status(r) == 200) ok++; else assertThat(status(r)).as(raw(r)).isEqualTo(409); }
        pool.shutdown();
        assertThat(ok).as("exactly one of the simultaneous requests is accepted").isEqualTo(1);
        long live = owner(get(BASE + "/payroll/adjustments?month=2025-02"), null, 200).size();
        assertThat(live).isEqualTo(1);                  // one line: only taxable earnings changed
    }

    @Test void analyticsShowDepartmentAtPayTimeAttritionVarianceAndExportToCsv() throws Exception {
        String eng = owner(post(BASE + "/departments"), "{\"name\":\"Eng\"}", 201).get("id").asText(), ops = owner(post(BASE + "/departments"), "{\"name\":\"Ops\"}", 201).get("id").asText();
        String a = hire("Ann", "ann@corp.test", "2020-01-05"), b = hire("Bob", "bob@corp.test", "2020-01-05");
        owner(put(BASE + "/employees/" + a), "{\"departmentId\":\"" + eng + "\"}", 200);
        assign(a, "2025-01", "20000.00", "[]"); assign(b, "2025-01", "20000.00", "[]");
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        calc("2025-01"); owner(post(BASE + "/payroll/runs/2025-01/approve"), null, 200);
        assign(b, "2025-02", "25000.00", "[]");
        owner(post(BASE + "/employees/" + b + "/terminate"), "{\"exitDate\":\"2025-02-27\"}", 200);
        calc("2025-02"); owner(post(BASE + "/payroll/runs/2025-02/approve"), null, 200);
        owner(put(BASE + "/employees/" + a), "{\"departmentId\":\"" + ops + "\"}", 200);       // moved after being paid
        JsonNode r = owner(get(BASE + "/payroll/analytics?from=2025-01&to=2025-02"), null, 200);
        boolean eng2 = false; for (JsonNode d : r.get("departments")) if (d.get("department").asText().equals("Eng")) { eng2 = true; eq(d, "gross", "40000.00"); }
        assertThat(eng2).as("Ann stays in Eng for the months she was paid there").isTrue();
        JsonNode feb = r.get("months").get(1);
        assertThat(feb.get("leavers").asInt()).isEqualTo(1); eq(feb, "attritionPercent", "50.00");
        assertThat(feb.get("headcountChange").asInt()).isZero();
        JsonNode v = r.get("variance");
        assertThat(v).isNotEmpty(); assertThat(v.get(0).get("employee").asText()).contains("Bob"); eq(v.get(0), "previousNet", "20000.00");
        MvcResult csv = call(get(BASE + "/payroll/analytics.csv?from=2025-01&to=2025-02"), ownerToken(), workspaceId, null);
        assertThat(status(csv)).isEqualTo(200);
        assertThat(raw(csv)).startsWith("month,status,headcount,gross,deductions,net,").contains("2025-02,APPROVED,2,");
        assertThat(status(asMember(get(BASE + "/payroll/analytics.csv"), null))).isEqualTo(403);
    }

    @Test void aTaxDeclarationCanCarryProofFilesOnlyWhileUndecidedAndOnlyItsOwnerAndAdministratorsOpenThem() throws Exception {
        String id = json(asMember(post(BASE + "/payroll/declarations"), "{\"yearLabel\":\"2026-27\",\"category\":\"Rent\",\"declaredAmount\":\"1000.00\"}")).get("id").asText();
        var up = multipart(BASE + "/payroll/declarations/" + id + "/proofs").file(new org.springframework.mock.web.MockMultipartFile("file", "rent.pdf", "application/pdf", "%PDF-1.4 x".getBytes()));
        up.header("Authorization", authHeader(memberToken())).header("X-Workspace-Id", workspaceId);
        MvcResult r = mvc.perform(up).andReturn();
        assertThat(status(r)).as(raw(r)).isEqualTo(200);
        String fid = json(r).get("proofs").get(0).get("id").asText();
        assertThat(raw(call(get(BASE + "/payroll/declarations/" + id + "/proofs/" + fid), ownerToken(), workspaceId, null))).startsWith("%PDF");
        assertThat(status(call(get(BASE + "/payroll/declarations/" + id + "/proofs/" + fid), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        var bad = multipart(BASE + "/payroll/declarations/" + id + "/proofs").file(new org.springframework.mock.web.MockMultipartFile("file", "x.exe", "application/octet-stream", "x".getBytes()));
        bad.header("Authorization", authHeader(memberToken())).header("X-Workspace-Id", workspaceId);
        assertThat(status(mvc.perform(bad).andReturn())).isEqualTo(400);
        owner(post(BASE + "/payroll/declarations/" + id + "/verify"), "{\"verifiedAmount\":\"1000.00\"}", 200);
        var late = multipart(BASE + "/payroll/declarations/" + id + "/proofs").file(new org.springframework.mock.web.MockMultipartFile("file", "again.pdf", "application/pdf", "%PDF-1.4 y".getBytes()));
        late.header("Authorization", authHeader(memberToken())).header("X-Workspace-Id", workspaceId);
        assertThat(status(mvc.perform(late).andReturn())).isEqualTo(409);
    }

    @Test void theFilingRegisterRecordsDueDatesChallansAndProofsForAdministratorsOnly() throws Exception {
        String body = "{\"returnType\":\"EPF ECR\",\"period\":\"2025-03\",\"dueDate\":\"2025-04-15\",\"amount\":\"21600.00\"}";
        assertThat(status(asMember(post(BASE + "/payroll/filings"), body))).isEqualTo(403);
        assertThat(raw(call(post(BASE + "/payroll/filings"), ownerToken(), workspaceId, body.replace("2025-04-15", "15/04/2025")))).contains("INVALID_DUEDATE");
        assertThat(raw(call(post(BASE + "/payroll/filings"), ownerToken(), workspaceId, body.replace("2025-03", "March")))).contains("INVALID_PERIOD");
        JsonNode f = owner(post(BASE + "/payroll/filings"), body, 201);
        assertThat(f.get("overdue").asBoolean()).isTrue(); assertThat(f.get("status").asText()).isEqualTo("PENDING");
        String id = f.get("id").asText();
        assertThat(owner(get(BASE + "/payroll/filings?status=PENDING"), null, 200)).hasSize(1);
        assertThat(raw(call(post(BASE + "/payroll/filings/" + id + "/filed"), ownerToken(), workspaceId, "{\"challanNumber\":\"C1\",\"paidDate\":\"2999-01-01\"}"))).contains("INVALID_PAIDDATE");
        var up = multipart(BASE + "/payroll/filings/" + id + "/proofs").file(new org.springframework.mock.web.MockMultipartFile("file", "challan.pdf", "application/pdf", "%PDF-1.4 c".getBytes()));
        up.header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId);
        MvcResult r = mvc.perform(up).andReturn();
        assertThat(status(r)).as(raw(r)).isEqualTo(200);
        String fid = json(r).get("proofs").get(0).get("id").asText();
        assertThat(raw(call(get(BASE + "/payroll/filings/" + id + "/proofs/" + fid), ownerToken(), workspaceId, null))).startsWith("%PDF");
        assertThat(status(call(get(BASE + "/payroll/filings/" + id + "/proofs/" + fid), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        JsonNode done = owner(post(BASE + "/payroll/filings/" + id + "/filed"), "{\"challanNumber\":\"CH-778\",\"paidDate\":\"2025-04-10\"}", 200);
        assertThat(done.get("status").asText()).isEqualTo("FILED"); assertThat(done.get("overdue").asBoolean()).isFalse();
        assertThat(raw(call(post(BASE + "/payroll/filings/" + id + "/filed"), ownerToken(), workspaceId, "{\"challanNumber\":\"X\",\"paidDate\":\"2025-04-11\"}"))).contains("NOT_PENDING");
        assertThat(json(call(get(BASE + "/payroll/filings"), otherOwnerToken(), otherWorkspaceId, null))).isEmpty();
    }

    // ───────────── PAY-001: dated bands, eligibility, placement rules, archive-or-delete ─────────────
    @Test void aChangedBandStartsOnADatedDayNeverInThePastAndPayIsJudgedByTheBandInForceThen() throws Exception {
        String g = grade("B1", "20000", "40000");
        String x = hire("Bea", "bea.b@corp.test", "2020-01-05");
        assertThat(raw(call(put(BASE + "/payroll/grades/" + g), ownerToken(), workspaceId, "{\"maxBasic\":\"50000\",\"bandEffectiveFrom\":\"2020-01-01\"}"))).contains("RETROACTIVE_BAND");
        String start = java.time.LocalDate.now().plusMonths(2).withDayOfMonth(1).toString();
        JsonNode v = owner(put(BASE + "/payroll/grades/" + g), "{\"maxBasic\":\"50000\",\"bandEffectiveFrom\":\"" + start + "\"}", 200);
        assertThat(v.get("bands").size()).isEqualTo(2);
        assertThat(v.get("maxBasic").asText()).as("today's band is still the old one").startsWith("40000");
        // 45000 is outside the band now, inside it once the new band starts
        assertThat(raw(call(post(BASE + "/payroll/employees/" + x + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-01\",\"monthlyBasic\":\"45000\",\"gradeId\":\"" + g + "\",\"items\":[]}"))).contains("OUTSIDE_GRADE");
        owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"" + start.substring(0, 7) + "\",\"monthlyBasic\":\"45000\",\"gradeId\":\"" + g + "\",\"items\":[]}", 201);
    }

    @Test void aComponentRestrictedToGradesNeedsAReasonForAnyoneElse() throws Exception {
        String g1 = grade("E1", "1", "99999"), g2 = grade("E2", "1", "99999");
        String c = comp("Special allowance", "EARNING", "FIXED", null);
        owner(put(BASE + "/payroll/components/" + c), "{\"eligibleGradeIds\":[\"" + g1 + "\"]}", 200);
        String x = hire("Eli", "eli.e@corp.test", "2020-01-05");
        String items = "[{\"componentId\":\"" + c + "\",\"amount\":\"500\"}]";
        assertThat(raw(call(post(BASE + "/payroll/employees/" + x + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-01\",\"monthlyBasic\":\"30000\",\"gradeId\":\"" + g2 + "\",\"items\":" + items + "}"))).contains("NOT_ELIGIBLE");
        JsonNode ok = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-01\",\"monthlyBasic\":\"30000\",\"gradeId\":\"" + g2 + "\",\"eligibilityException\":\"Agreed in offer letter\",\"items\":" + items + "}", 201);
        assertThat(ok.get("eligibilityException").asText()).isEqualTo("Agreed in offer letter");
        String y = hire("Fay", "fay.e@corp.test", "2020-01-05");
        owner(post(BASE + "/payroll/employees/" + y + "/assignments"), "{\"effectiveMonth\":\"2025-01\",\"monthlyBasic\":\"30000\",\"gradeId\":\"" + g1 + "\",\"items\":" + items + "}", 201);
        owner(put(BASE + "/payroll/components/" + c), "{\"eligibleGradeIds\":[\"nope\"]}", 400);
    }

    @Test void placementRulesChooseTheGradeAndADifferentChoiceNeedsAReasonAndTiesAreNotGuessed() throws Exception {
        String g1 = grade("P1", "1", "99999"), g2 = grade("P2", "1", "99999");
        String dep = owner(post(BASE + "/departments"), "{\"name\":\"Sales P\"}", 201).get("id").asText();
        String des = owner(post(BASE + "/designations"), "{\"title\":\"Rep P\"}", 201).get("id").asText();
        String x = owner(post(BASE + "/employees"), "{\"firstName\":\"Pat\",\"lastName\":\"T\",\"workEmail\":\"pat.p@corp.test\",\"joinDate\":\"2020-01-05\",\"designationId\":\"" + des + "\",\"departmentId\":\"" + dep + "\"}", 201).get("id").asText();
        String month = YearMonth.now().plusMonths(1).toString();
        owner(post(BASE + "/payroll/placement-rules"), "{\"name\":\"none\",\"gradeId\":\"" + g1 + "\"}", 400);
        owner(post(BASE + "/payroll/placement-rules"), "{\"name\":\"old\",\"designationId\":\"" + des + "\",\"gradeId\":\"" + g1 + "\",\"effectiveFrom\":\"2020-01\"}", 400);
        owner(post(BASE + "/payroll/placement-rules"), "{\"name\":\"D1\",\"designationId\":\"" + des + "\",\"gradeId\":\"" + g1 + "\",\"effectiveFrom\":\"" + month + "\"}", 201);
        assertThat(raw(call(post(BASE + "/payroll/placement-rules"), ownerToken(), workspaceId, "{\"name\":\"D1 other\",\"designationId\":\"" + des + "\",\"gradeId\":\"" + g2 + "\",\"effectiveFrom\":\"" + month + "\"}"))).as("equal matches are refused when the rule is saved").contains("RULE_OVERLAP");
        // a more specific rule (designation and department) wins over both
        JsonNode specific = owner(post(BASE + "/payroll/placement-rules"), "{\"name\":\"D1 in dep\",\"designationId\":\"" + des + "\",\"departmentId\":\"" + dep + "\",\"gradeId\":\"" + g2 + "\",\"effectiveFrom\":\"" + month + "\"}", 201);
        JsonNode sug = owner(get(BASE + "/payroll/placement-suggestion?employeeId=" + x + "&month=" + month), null, 200);
        assertThat(sug.get("result").asText()).isEqualTo("MATCH"); assertThat(sug.get("rule").get("gradeId").asText()).isEqualTo(g2);
        JsonNode placed = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"" + month + "\",\"monthlyBasic\":\"30000\",\"items\":[]}", 201);
        assertThat(placed.get("gradeId").asText()).isEqualTo(g2);
        // choosing a different grade against the rule needs a reason
        String later = YearMonth.now().plusMonths(2).toString();
        assertThat(raw(call(post(BASE + "/payroll/employees/" + x + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"" + later + "\",\"monthlyBasic\":\"31000\",\"gradeId\":\"" + g1 + "\",\"items\":[]}"))).contains("PLACEMENT_EXCEPTION");
        JsonNode exc = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"" + later + "\",\"monthlyBasic\":\"31000\",\"gradeId\":\"" + g1 + "\",\"placementException\":\"Acting role\",\"items\":[]}", 201);
        assertThat(exc.get("gradeId").asText()).isEqualTo(g1);
        // other workspace sees no rules; a member cannot read them
        assertThat(raw(call(get(BASE + "/payroll/placement-rules"), otherOwnerToken(), otherWorkspaceId, null))).doesNotContain("D1");
        assertThat(status(asMember(get(BASE + "/payroll/placement-rules"), null))).isGreaterThanOrEqualTo(400);
        // a rule that placed someone is archived, an unused one is deleted
        String ruleId = placed.get("placementRuleId").asText();
        assertThat(raw(call(put(BASE + "/payroll/placement-rules/" + ruleId), ownerToken(), workspaceId, "{\"gradeId\":\"" + g1 + "\"}"))).as("a rule that placed someone can't be rewritten").contains("RULE_IN_USE");
        assertThat(owner(delete(BASE + "/payroll/placement-rules/" + ruleId), null, 200).get("result").asText()).isEqualTo("ARCHIVED");
    }

    @Test void aGradeOrStructureThatHistoryUsesIsArchivedAndAnUnusedOneIsDeleted() throws Exception {
        String used = grade("U1", "1", "99999"), unused = grade("U2", "1", "99999");
        String x = hire("Gus", "gus.u@corp.test", "2020-01-05");
        owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"2025-01\",\"monthlyBasic\":\"30000\",\"gradeId\":\"" + used + "\",\"items\":[]}", 201);
        assertThat(owner(delete(BASE + "/payroll/grades/" + used), null, 200).get("result").asText()).isEqualTo("ARCHIVED");
        assertThat(owner(get(BASE + "/payroll/employees/" + x + "/assignments"), null, 200).get(0).get("gradeId").asText()).as("history keeps its grade").isEqualTo(used);
        assertThat(owner(delete(BASE + "/payroll/grades/" + unused), null, 200).get("result").asText()).isEqualTo("DELETED");
        owner(delete(BASE + "/payroll/grades/" + unused), null, 404);
        assertThat(status(asMember(delete(BASE + "/payroll/grades/" + used), null))).isGreaterThanOrEqualTo(400);
        assertThat(status(call(delete(BASE + "/payroll/grades/" + used), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
    }

    @Test void exceptionsAndBackDatedPayWaitForAnotherPayrollAdministrator() throws Exception {
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        owner(put(BASE + "/payroll/settings"), "{\"requireExceptionApproval\":true}", 200);
        String g = grade("X1", "20000", "40000");
        String x = hire("Xan", "xan.x@corp.test", "2020-01-05");
        String next = YearMonth.now().plusMonths(1).toString();
        // inside the band, dated in the future: applied straight away
        owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"" + next + "\",\"monthlyBasic\":\"30000\",\"gradeId\":\"" + g + "\",\"items\":[]}", 201);
        // outside the band with a reason: proposed, not applied
        String later = YearMonth.now().plusMonths(2).toString();
        JsonNode prop = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"" + later + "\",\"monthlyBasic\":\"45000\",\"gradeId\":\"" + g + "\",\"gradeException\":\"Scarce skill\",\"items\":[]}", 201);
        assertThat(prop.get("status").asText()).isEqualTo("PENDING"); assertThat(prop.get("gradeException").asText()).isEqualTo("Scarce skill");
        assertThat(owner(get(BASE + "/payroll/employees/" + x + "/assignments"), null, 200).size()).isEqualTo(1);
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/" + prop.get("id").asText() + "/approve"), ownerToken(), workspaceId, null))).contains("SAME_APPROVER");
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + prop.get("id").asText() + "/approve"), memberToken(), workspaceId, null))).isEqualTo(200);
        assertThat(owner(get(BASE + "/payroll/employees/" + x + "/assignments"), null, 200).size()).isEqualTo(2);
        // back-dated: needs a reason, then waits for approval and keeps the reason
        String past = YearMonth.now().minusMonths(2).toString();
        assertThat(raw(call(post(BASE + "/payroll/employees/" + x + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"" + past + "\",\"monthlyBasic\":\"30000\",\"items\":[]}"))).contains("RETRO_REASON");
        JsonNode back = owner(post(BASE + "/payroll/employees/" + x + "/assignments"), "{\"effectiveMonth\":\"" + past + "\",\"monthlyBasic\":\"30000\",\"retroReason\":\"Missed in last cycle\",\"items\":[]}", 201);
        assertThat(back.get("status").asText()).isEqualTo("PENDING"); assertThat(back.get("retroReason").asText()).isEqualTo("Missed in last cycle");
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + back.get("id").asText() + "/approve"), memberToken(), workspaceId, null))).isEqualTo(200);
        assertThat(owner(get(BASE + "/payroll/employees/" + x + "/assignments"), null, 200).toString()).contains("Missed in last cycle");
    }

    @Test void aStructureCannotCarryAComponentItsGradeIsNotEligibleFor() throws Exception {
        String g1 = grade("S1", "1", "99999"), g2 = grade("S2", "1", "99999");
        String c = comp("Grade bonus", "EARNING", "FIXED", null);
        owner(put(BASE + "/payroll/components/" + c), "{\"eligibleGradeIds\":[\"" + g1 + "\"]}", 200);
        assertThat(raw(call(post(BASE + "/payroll/structures"), ownerToken(), workspaceId, "{\"name\":\"Wrong\",\"gradeId\":\"" + g2 + "\",\"items\":[{\"componentId\":\"" + c + "\",\"amount\":\"100\"}]}"))).contains("NOT_ELIGIBLE");
        owner(post(BASE + "/payroll/structures"), "{\"name\":\"Right\",\"gradeId\":\"" + g1 + "\",\"items\":[{\"componentId\":\"" + c + "\",\"amount\":\"100\"}]}", 201);
    }

    @Test void withExceptionApprovalOnImportsRulesAndBandRenamesStillWork() throws Exception {
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        owner(put(BASE + "/payroll/settings"), "{\"requireExceptionApproval\":true}", 200);
        // a back-dated file row carries its own reason and waits for approval
        String x = hire("Ivy", "ivy.i@corp.test", "2020-01-05");
        String number = owner(get(BASE + "/employees/" + x), null, 200).get("employeeNumber").asText();
        String file = "employeeNumber,effectiveMonth,monthlyBasic,retroReason\n" + number + ",2025-02,30000,Missed in the February file";
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/import"), ownerToken(), workspaceId, om.writeValueAsString(Map.of("csv", number + ",2025-02,30000"))))).contains("dated in the past");
        JsonNode imp = owner(post(BASE + "/payroll/pay-changes/import"), om.writeValueAsString(Map.of("csv", file)), 200);
        assertThat(imp.get("proposed").asInt()).isEqualTo(1);
        // a grade rename that repeats today's band does not erase a scheduled band
        String g = grade("R1", "20000", "40000");
        String start = java.time.LocalDate.now().plusMonths(1).withDayOfMonth(1).toString();
        owner(put(BASE + "/payroll/grades/" + g), "{\"maxBasic\":\"60000\",\"bandEffectiveFrom\":\"" + start + "\"}", 200);
        JsonNode renamed = owner(put(BASE + "/payroll/grades/" + g), "{\"name\":\"R1 renamed\",\"minBasic\":\"20000\",\"maxBasic\":\"40000\"}", 200);
        assertThat(renamed.get("bands").size()).isEqualTo(2);
        assertThat(renamed.get("bands").get(1).get("max").asText()).startsWith("60000");
        // a rule's own structure comes with its grade, and a proposal placed by the rule keeps the rule recorded after approval
        String dep = owner(post(BASE + "/departments"), "{\"name\":\"Ops R\"}", 201).get("id").asText();
        String c = comp("Rule bonus", "EARNING", "FIXED", null);
        String st = owner(post(BASE + "/payroll/structures"), "{\"name\":\"Ops pack\",\"gradeId\":\"" + g + "\",\"items\":[{\"componentId\":\"" + c + "\",\"amount\":\"250\"}]}", 201).get("id").asText();
        String month = YearMonth.now().plusMonths(1).toString();
        JsonNode rule = owner(post(BASE + "/payroll/placement-rules"), "{\"name\":\"Ops\",\"departmentId\":\"" + dep + "\",\"gradeId\":\"" + g + "\",\"structureId\":\"" + st + "\",\"effectiveFrom\":\"" + month + "\"}", 201);
        String y = owner(post(BASE + "/employees"), "{\"firstName\":\"Jo\",\"lastName\":\"T\",\"workEmail\":\"jo.r@corp.test\",\"joinDate\":\"2020-01-05\",\"departmentId\":\"" + dep + "\"}", 201).get("id").asText();
        JsonNode v = owner(post(BASE + "/payroll/employees/" + y + "/assignments"), "{\"effectiveMonth\":\"" + month + "\",\"monthlyBasic\":\"30000\"}", 201);
        assertThat(v.get("gradeId").asText()).isEqualTo(g); assertThat(v.get("structureId").asText()).isEqualTo(st); assertThat(v.get("items").size()).isEqualTo(1);
        assertThat(v.get("placementRuleId").asText()).isEqualTo(rule.get("id").asText());
    }

    // ── PAY-002: approvals of pay revisions under concurrency, retry and rollback (in-memory Mongo; the threads share one JVM) ──
    String proposeRevision(String emp, String month, String basic) throws Exception {
        return owner(post(BASE + "/payroll/employees/" + emp + "/assignments"), "{\"effectiveMonth\":\"" + month + "\",\"monthlyBasic\":\"" + basic + "\",\"items\":[]}", 201).get("id").asText();
    }
    org.bson.Document changeDoc(String id) {
        return mongoTemplate.findOne(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id)), org.bson.Document.class, "pay_changes");
    }
    void approvalOn() throws Exception {
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false,\"requirePayChangeApproval\":true}", 200);
    }
    MvcResult callQuiet(MockHttpServletRequestBuilder b, String token, String ws) { return callQuiet(b, token, ws, null); }
    MvcResult callQuiet(MockHttpServletRequestBuilder b, String token, String ws, String body) {
        try { return call(b, token, ws, body); } catch (Exception e) { throw new RuntimeException(e); }
    }
    java.util.List<Integer> inParallel(int n, java.util.function.IntFunction<Integer> job) throws Exception {
        java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(n);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        java.util.List<java.util.concurrent.Future<Integer>> fs = new java.util.ArrayList<>();
        for (int k = 0; k < n; k++) { final int kk = k; fs.add(ex.submit(() -> { go.await(); return job.apply(kk); })); }
        go.countDown();
        java.util.List<Integer> out = new java.util.ArrayList<>();
        for (var f : fs) out.add(f.get(60, java.util.concurrent.TimeUnit.SECONDS));
        ex.shutdown();
        return out;
    }

    @Test void manyReviewersApprovingTheSameRevisionApplyItExactlyOnce() throws Exception {
        String x = hire("Ann", "ann.c1@corp.test", "2020-01-05");
        assign(x, "2025-01", "30000.00", "[]");
        approvalOn();
        String id = proposeRevision(x, "2025-06", "36000");
        java.util.List<Integer> codes = inParallel(8, k -> status(callQuiet(post(BASE + "/payroll/pay-changes/" + id + "/approve"), memberToken(), workspaceId)));
        assertThat(codes.stream().filter(c -> c == 200).count()).as("exactly one reviewer applies it: " + codes).isEqualTo(1);
        assertThat(codes.stream().filter(c -> c != 200)).allMatch(c -> c == 409);
        assertThat(versions(x)).as("one new version, not eight").isEqualTo(2);
        assertThat(changeDoc(id).getString("status")).isEqualTo("APPLIED");
        // a later repeat (a double click, a retried request) changes nothing
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/" + id + "/approve"), memberToken(), workspaceId, null))).contains("WRONG_STATE");
        assertThat(versions(x)).isEqualTo(2);
    }

    @Test void approveAndRejectRacingEndInOneConsistentOutcome() throws Exception {
        String x = hire("Ann", "ann.c2@corp.test", "2020-01-05");
        assign(x, "2025-01", "30000.00", "[]");
        approvalOn();
        for (int round = 0; round < 5; round++) {
            String month = "2025-" + String.format("%02d", 6 + round);
            String id = proposeRevision(x, month, String.valueOf(31000 + round * 1000));
            int before = versions(x);
            java.util.List<Integer> codes = inParallel(4, k -> k % 2 == 0
                    ? status(callQuiet(post(BASE + "/payroll/pay-changes/" + id + "/approve"), memberToken(), workspaceId))
                    : status(callQuiet(post(BASE + "/payroll/pay-changes/" + id + "/reject"), memberToken(), workspaceId, "{\"reason\":\"No\"}")));
            assertThat(codes.stream().filter(c -> c == 200).count()).as("round " + round + ": " + codes).isEqualTo(1);
            String st = changeDoc(id).getString("status");
            assertThat(st).isIn("APPLIED", "REJECTED");
            assertThat(versions(x)).as("a version exists only if it was approved").isEqualTo("APPLIED".equals(st) ? before + 1 : before);
        }
    }

    @Test void aFailedApplyPutsTheRevisionBackWaitingAndALaterRetryAppliesItOnce() throws Exception {
        String x = hire("Ann", "ann.c3@corp.test", "2020-01-05");
        assign(x, "2025-01", "30000.00", "[]");
        approvalOn();
        String id = proposeRevision(x, "2025-06", "36000");
        // something makes the apply fail (here: a grade that no longer exists)
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id)), new org.springframework.data.mongodb.core.query.Update().set("gradeId", "gone-grade"), "pay_changes");
        int code = status(call(post(BASE + "/payroll/pay-changes/" + id + "/approve"), memberToken(), workspaceId, null));
        assertThat(code).isGreaterThanOrEqualTo(400);
        org.bson.Document d = changeDoc(id);
        assertThat(d.getString("status")).as("nothing is lost: it is waiting again").isEqualTo("PENDING");
        assertThat(d.get("decidedBy")).isNull();
        assertThat(versions(x)).as("no half-written version").isEqualTo(1);
        // fixed, retried: applied once
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id)), new org.springframework.data.mongodb.core.query.Update().unset("gradeId"), "pay_changes");
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + id + "/approve"), memberToken(), workspaceId, null))).isEqualTo(200);
        assertThat(versions(x)).isEqualTo(2);
    }

    @Test void rejectedRevisionLeavesPayUntouchedAndCanBeProposedAgainWithTheRecordKept() throws Exception {
        String x = hire("Ann", "ann.c4@corp.test", "2020-01-05");
        assign(x, "2025-01", "30000.00", "[]");
        approvalOn();
        String id = proposeRevision(x, "2025-06", "99000");
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + id + "/reject"), memberToken(), workspaceId, "{\"reason\":\"Too high\"}"))).isEqualTo(200);
        assertThat(versions(x)).isEqualTo(1);
        assertThat(changeDoc(id).getString("decisionNote")).isEqualTo("Too high");
        assertThat(changeDoc(id).getString("decidedBy")).isEqualTo(memberEmail);
        assertThat(raw(call(post(BASE + "/payroll/pay-changes/" + id + "/approve"), memberToken(), workspaceId, null))).as("a rejected change cannot be approved later").contains("WRONG_STATE");
        String again = proposeRevision(x, "2025-06", "34000");          // the month is free again
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + again + "/approve"), memberToken(), workspaceId, null))).isEqualTo(200);
        JsonNode versions = owner(get(BASE + "/payroll/employees/" + x + "/assignments"), null, 200);
        assertThat(versions).hasSize(2);
        assertThat(changeDoc(id).getString("status")).as("the rejected record is kept for the audit trail").isEqualTo("REJECTED");
    }

    @Test void anApprovedRevisionTakesEffectFromItsMonthOnlyAndKeepsEveryEarlierVersionAndWhoDecided() throws Exception {
        String x = hire("Ann", "ann.c5@corp.test", "2020-01-05");
        assign(x, "2025-01", "30000.00", "[]");
        approvalOn();
        String id = proposeRevision(x, "2025-10", "45000");
        assertThat(status(call(post(BASE + "/payroll/pay-changes/" + id + "/approve"), memberToken(), workspaceId, null))).isEqualTo(200);
        JsonNode list = owner(get(BASE + "/payroll/employees/" + x + "/assignments"), null, 200);
        assertThat(list).hasSize(2);
        JsonNode newest = list.get(0), oldest = list.get(1);
        assertThat(newest.get("effectiveFrom").asText()).isEqualTo("2025-10-01");
        assertThat(new java.math.BigDecimal(newest.get("monthlyBasic").asText())).isEqualByComparingTo("45000");
        assertThat(oldest.get("effectiveFrom").asText()).isEqualTo("2025-01-01");
        assertThat(new java.math.BigDecimal(oldest.get("monthlyBasic").asText())).as("the earlier version is not rewritten").isEqualByComparingTo("30000");
        assertThat(newest.get("proposedBy").asText()).isEqualTo(ownerEmail);
        assertThat(newest.get("createdBy").asText()).isEqualTo(memberEmail);
        assertThat(newest.get("changeId").asText()).isEqualTo(id);
        org.bson.Document d = changeDoc(id);
        assertThat(d.getString("decidedBy")).isEqualTo(memberEmail);
        assertThat(d.get("decidedAt")).isNotNull();
        assertThat(d.get("proposedAt")).isNotNull();
        // a second version for the same month can't be added any other way
        assertThat(raw(call(post(BASE + "/payroll/employees/" + x + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"2025-10\",\"monthlyBasic\":\"1\",\"items\":[]}"))).contains("REVISION_EXISTS");
    }
}
