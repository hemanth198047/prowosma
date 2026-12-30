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
import java.time.ZoneOffset;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** PAY-012: benefits charged by days covered, back-dated changes approved by a second administrator and paid as visible catch-up or refund lines, and dated benefit tax rules (in-memory database). */
class HrBenefitProrationApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String ACC = "/api/accounting";
    static final String CH = "/api/hr/benefit-changes";
    static final String M = "2025-03";
    static final String[] COLS = {"hr_benefit_plans", "hr_benefit_enrolments", "hr_benefit_active", "pay_benefit_changes", "pay_benefit_tax_rules", "pay_statutory_rules", "pay_statutory_profiles", "ap_cases", "hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_leave_types", "hr_leave_balances", "hr_leave_requests", "hr_holidays", "pay_components", "pay_assignments", "pay_settings", "pay_admins", "pay_runs", "pay_slips", "pay_bank_accounts", "pay_loans", "pay_loan_instalments", "pay_adjustments", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "workspace_configs"};
    @Autowired ObjectMapper om;
    String me, ann;
    Map<String, String> ids = new HashMap<>();
    final String now = YearMonth.now(ZoneOffset.UTC).toString();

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

    void eqs(JsonNode n, String field, String expected) { assertThat(new BigDecimal(n.get(field).asText())).as(field).isEqualByComparingTo(expected); }

    void accounts() throws Exception {
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2025\",\"startDate\":\"2025-01-01\",\"endDate\":\"2025-12-31\"}", 201);
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2026\",\"startDate\":\"2026-01-01\",\"endDate\":\"2026-12-31\"}", 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        owner(put(BASE + "/payroll/settings"), "{\"expenseAccountId\":\"" + ids.get("5200") + "\",\"netPayableAccountId\":\"" + ids.get("2300") + "\",\"deductionsPayableAccountId\":\"" + ids.get("2200") + "\"}", 200);
    }

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLS) mongoTemplate.remove(new Query(), c);
        ids.clear();
        me = hire("Me", memberEmail, "2020-01-05"); ann = hire("Ann", "ann@corp.test", "2020-01-05");
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"INR\",\"requireExceptionApproval\":false,\"requireSeparateApprover\":false,\"benefitsInPayroll\":true}", 200);
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + adminEmail + "\",\"admin\":true}", 200);
        assign(me, "2025-01", "10000.00", "[]"); assign(ann, "2025-01", "10000.00", "[]");
    }

    String plan(String name, String type, String ee, String er, String extra) throws Exception {
        return owner(post(BASE + "/benefits/plans"), "{\"name\":\"" + name + "\",\"type\":\"" + type + "\",\"employeeMonthlyCost\":\"" + ee + "\",\"employerMonthlyCost\":\"" + er + "\"" + extra + "}", 201).get("id").asText();
    }
    String enrol(String emp, String plan, String start) throws Exception {
        return owner(post(BASE + "/benefits/plans/" + plan + "/enrol"), "{\"employeeId\":\"" + emp + "\",\"startDate\":\"" + start + "\"}", 201).get("id").asText();
    }
    JsonNode asAdmin(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, adminToken(), workspaceId, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    JsonNode change(String id) throws Exception { return owner(get(CH + "/" + id), null, 200); }
    String approveByAdmin(JsonNode ch) throws Exception {
        asAdmin(post("/api/approvals/" + ch.get("approvalId").asText() + "/decision"), "{\"decision\":\"APPROVE\"}", 200);
        return ch.get("id").asText();
    }
    void approveRun(String month) throws Exception { calc(month); owner(post(BASE + "/payroll/runs/" + month + "/approve"), null, 200); }
    void assertPostedAndBalanced(String month) throws Exception {
        JsonNode posted = owner(post(BASE + "/payroll/runs/" + month + "/post"), null, 200);
        JsonNode entry = owner(get(ACC + "/journals/" + posted.get("entryId").asText()), null, 200).get("entry");
        BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO;
        for (JsonNode l : entry.get("lines")) { dr = dr.add(l.get("debit").decimalValue()); cr = cr.add(l.get("credit").decimalValue()); }
        assertThat(dr).as("the journal balances").isEqualByComparingTo(cr);
        assertThat(owner(get(BASE + "/payroll/runs/" + month + "/reconciliation"), null, 200).get("reconciled").asBoolean()).as("payroll reconciles to the books").isTrue();
    }

    // ───────────────────────── proration ─────────────────────────
    @Test void aBenefitIsChargedForTheDaysCoveredNotTheWholeMonth() throws Exception {
        String p = plan("Health", "HEALTH_INSURANCE", "310.00", "620.00", "");
        enrol(me, p, "2025-03-11");
        calc(M);
        JsonNode s = slips(M).get(me);
        eq(line(s, "Benefit: Health"), "amount", "210.00");                       // 21 of March's 31 days at 10.00 a day
        assertThat(line(s, "Benefit: Health").get("basis").asText()).contains("21 of 31");
        eq(s, "net", "9790.00"); eq(s, "employerTotal", "420.00");
        assertThat(s.get("employerLines").get(0).get("basis").asText()).contains("21 of 31");
    }

    @Test void aPlanExceptionNeedsAReasonAndChargesAsWritten() throws Exception {
        owner(post(BASE + "/benefits/plans"), "{\"name\":\"Bad\",\"type\":\"MEAL\",\"employeeMonthlyCost\":\"10.00\",\"prorationMode\":\"FULL_PERIOD\"}", 400);
        owner(post(BASE + "/benefits/plans"), "{\"name\":\"Bad\",\"type\":\"MEAL\",\"employeeMonthlyCost\":\"10.00\",\"prorationMode\":\"SOMETIMES\"}", 400);
        String full = plan("Whole month", "HEALTH_INSURANCE", "310.00", "0", ",\"prorationMode\":\"FULL_PERIOD\",\"prorationReason\":\"The insurer bills a whole month\"");
        String first = plan("First day", "MEAL", "100.00", "0", ",\"prorationMode\":\"FIRST_DAY_ONLY\",\"prorationReason\":\"Cover starts on the 1st\"");
        enrol(me, full, "2025-03-11"); enrol(me, first, "2025-03-11"); enrol(ann, first, "2025-03-01");
        calc(M);
        JsonNode s = slips(M).get(me);
        eq(line(s, "Benefit: Whole month"), "amount", "310.00");
        assertThat(line(s, "Benefit: Whole month").get("basis").asText()).contains("plan exception").contains("insurer bills");
        for (JsonNode l : s.get("lines")) assertThat(l.get("name").asText()).as("not covered on the 1st, so nothing").isNotEqualTo("Benefit: First day");
        eq(line(slips(M).get(ann), "Benefit: First day"), "amount", "100.00");
    }

    @Test void aLeaverIsChargedOnlyForTheDaysTheyWereEmployed() throws Exception {
        String p = plan("Health", "HEALTH_INSURANCE", "310.00", "620.00", "");
        enrol(ann, p, "2025-01-01");
        owner(post(BASE + "/employees/" + ann + "/terminate"), "{\"exitDate\":\"2025-03-20\"}", 200);
        calc(M);
        JsonNode s = slips(M).get(ann);
        eq(line(s, "Benefit: Health"), "amount", "200.00"); eq(s, "employerTotal", "400.00");      // 20 of 31 days
    }

    @Test void severalEnrolmentsInOnePlanCountEachDayOnce() throws Exception {
        String p = plan("Health", "HEALTH_INSURANCE", "310.00", "0", "");
        String first = enrol(me, p, "2025-03-01");
        owner(post(BASE + "/benefits/enrolments/" + first + "/end"), "{\"date\":\"2025-03-10\"}", 200);
        enrol(me, p, "2025-03-15");
        calc(M);
        eq(line(slips(M).get(me), "Benefit: Health"), "amount", "270.00");                       // days 1 to 10 and 15 to 31: 27 days
    }

    // ───────────────────────── back-dating ─────────────────────────
    @Test void aBackDatedEnrolmentWaitsForASecondAdministratorThenAddsAVisibleCatchUpLine() throws Exception {
        accounts();
        String p = plan("Health", "HEALTH_INSURANCE", "310.00", "620.00", "");
        approveRun(M);
        JsonNode refused = owner(post(BASE + "/benefits/plans/" + p + "/enrol"), "{\"employeeId\":\"" + me + "\",\"startDate\":\"2025-03-11\"}", 409);
        assertThat(refused.get("code").asText()).isEqualTo("BACKDATED_NEEDS_APPROVAL");
        String body = "{\"kind\":\"ENROL\",\"employeeId\":\"" + me + "\",\"planId\":\"" + p + "\",\"date\":\"2025-03-11\",\"reason\":\"HR missed the form in March\"}";
        JsonNode prev = owner(post(CH + "/preview"), body, 200);
        assertThat(prev.get("catchUp")).hasSize(1);
        eqs(prev.get("catchUp").get(0), "employeeDelta", "210.00"); eqs(prev.get("catchUp").get(0), "employerDelta", "420.00");
        owner(post(CH), "{\"kind\":\"ENROL\",\"employeeId\":\"" + me + "\",\"planId\":\"" + p + "\",\"date\":\"2025-03-11\"}", 400);          // a reason is required
        JsonNode ch = owner(post(CH), body, 201);
        assertThat(ch.get("status").asText()).isEqualTo("PENDING_APPROVAL");
        owner(post(CH), body, 409);                                                                                                           // one live request per person and plan
        assertThat(status(call(post("/api/approvals/" + ch.get("approvalId").asText() + "/decision"), ownerToken(), workspaceId, "{\"decision\":\"APPROVE\"}"))).as("the requester can't approve their own change").isNotEqualTo(200);
        assertThat(owner(get(BASE + "/benefits/enrolments?scope=all"), null, 200)).as("nothing changed before approval").isEmpty();
        approveByAdmin(ch);
        JsonNode done = change(ch.get("id").asText());
        assertThat(done.get("status").asText()).isEqualTo("APPLIED");
        assertThat(done.get("catchUp").get(0).get("payoutMonth").asText()).isEqualTo(now);
        assertThat(owner(get(BASE + "/benefits/enrolments?scope=all"), null, 200)).hasSize(1);
        eq(slips(M).get(me), "net", "10000.00");                                                // the closed month is not rewritten
        // tenant isolation: another workspace can neither see nor decide it
        assertThat(status(call(get(CH + "/" + ch.get("id").asText()), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(json(call(get(CH), otherOwnerToken(), otherWorkspaceId, null))).isEmpty();
        // the first open month carries the catch-up as its own lines, next to that month's normal charge
        calc(now);
        JsonNode s = slips(now).get(me);
        eq(line(s, "Benefit: Health"), "amount", "310.00");
        eq(line(s, "Benefit catch-up: Health " + M), "amount", "210.00");
        eq(s, "net", "9480.00"); eq(s, "employerTotal", "1040.00");
        assertThat(s.get("employerLines").toString()).contains("Benefit catch-up: Health " + M + " (employer)");
        owner(post(BASE + "/payroll/runs/" + now + "/approve"), null, 200);
        assertPostedAndBalanced(now);
        // the catch-up line can't be voided by hand
        String adjId = done.get("catchUp").get(0).get("adjustmentId").asText();
        assertThat(raw(call(post(BASE + "/payroll/adjustments/" + adjId + "/void"), ownerToken(), workspaceId, "{\"reason\":\"x\"}"))).contains("USE_CANCEL");
    }

    @Test void aBackDatedEndGivesARefundLineAndTheJournalStillBalances() throws Exception {
        accounts();
        String p = plan("Health", "HEALTH_INSURANCE", "310.00", "620.00", "");
        String en = enrol(me, p, "2025-03-01");
        approveRun(M);
        assertThat(owner(post(BASE + "/benefits/enrolments/" + en + "/end"), "{\"date\":\"2025-03-10\"}", 409).get("code").asText()).isEqualTo("BACKDATED_NEEDS_APPROVAL");
        JsonNode ch = owner(post(CH), "{\"kind\":\"END\",\"enrolmentId\":\"" + en + "\",\"date\":\"2025-03-10\",\"reason\":\"Left the scheme on the 10th\"}", 201);
        eqs(ch.get("catchUp").get(0), "employeeDelta", "-210.00"); eqs(ch.get("catchUp").get(0), "employerDelta", "-420.00");
        approveByAdmin(ch);
        assertThat(change(ch.get("id").asText()).get("status").asText()).isEqualTo("APPLIED");
        calc(now);
        JsonNode s = slips(now).get(me);
        assertThat(line(s, "Benefit refund: Health " + M).get("source").asText()).isEqualTo("DEDREFUND");
        eq(line(s, "Benefit refund: Health " + M), "amount", "210.00");
        eq(s, "employerTotal", "-420.00"); eq(s, "net", "10210.00");
        owner(post(BASE + "/payroll/runs/" + now + "/approve"), null, 200);
        assertPostedAndBalanced(now);
    }

    @Test void aChangeThatDoesNotReachAnApprovedMonthIsDoneDirectly() throws Exception {
        String p = plan("Health", "HEALTH_INSURANCE", "310.00", "0", "");
        enrol(me, p, "2025-03-11");                                                              // nothing approved yet, so no request is needed
        owner(post(CH), "{\"kind\":\"ENROL\",\"employeeId\":\"" + ann + "\",\"planId\":\"" + p + "\",\"date\":\"2025-03-11\",\"reason\":\"x y z\"}", 409);
    }

    @Test void aChangeWhoseNumbersMovedBeforeApprovalIsClosedNotApplied() throws Exception {
        accounts();
        String p = plan("Health", "HEALTH_INSURANCE", "310.00", "620.00", "");
        approveRun(M);
        JsonNode ch = owner(post(CH), "{\"kind\":\"ENROL\",\"employeeId\":\"" + me + "\",\"planId\":\"" + p + "\",\"date\":\"2025-03-11\",\"reason\":\"Missed form\"}", 201);
        owner(put(BASE + "/benefits/plans/" + p), "{\"employeeMonthlyCost\":\"400.00\"}", 200);
        assertThat(status(call(post("/api/approvals/" + ch.get("approvalId").asText() + "/decision"), adminToken(), workspaceId, "{\"decision\":\"APPROVE\"}"))).isEqualTo(409);
        assertThat(change(ch.get("id").asText()).get("status").asText()).isEqualTo("STALE");
        assertThat(owner(get(BASE + "/benefits/enrolments?scope=all"), null, 200)).isEmpty();
    }

    @Test void aWaitingChangeCanBeCancelled() throws Exception {
        accounts();
        String p = plan("Health", "HEALTH_INSURANCE", "310.00", "0", "");
        approveRun(M);
        JsonNode ch = owner(post(CH), "{\"kind\":\"ENROL\",\"employeeId\":\"" + me + "\",\"planId\":\"" + p + "\",\"date\":\"2025-03-11\",\"reason\":\"Missed form\"}", 201);
        assertThat(owner(post(CH + "/" + ch.get("id").asText() + "/cancel"), null, 200).get("status").asText()).isEqualTo("CANCELLED");
        owner(post(CH), "{\"kind\":\"ENROL\",\"employeeId\":\"" + me + "\",\"planId\":\"" + p + "\",\"date\":\"2025-03-11\",\"reason\":\"Missed form\"}", 201);   // a new one can be made after
    }

    // ───────────────────────── tax rules ─────────────────────────
    static final String TDS = "{\"standardDeduction\":\"75000\",\"slab1_upto\":\"400000\",\"slab1_rate\":\"0\",\"slab2_upto\":\"800000\",\"slab2_rate\":\"5\",\"slab3_rate\":\"10\",\"rebateLimit\":\"700000\",\"rebateMax\":\"25000\",\"cessPct\":\"4\",\"surchargeFloor\":\"5000000\"}";
    String taxRule(String type, String treatment, String from, String extra, int expect) throws Exception {
        JsonNode r = owner(post(CH + "/tax-rules"), "{\"benefitType\":\"" + type + "\",\"treatment\":\"" + treatment + "\",\"effectiveFrom\":\"" + from + "\",\"sourceUrl\":\"https://example.gov.in/test\",\"verifiedOn\":\"2025-01-01\",\"signedOffBy\":\"A. Accountant\",\"signedOffRole\":\"CHARTERED_ACCOUNTANT\"" + extra + "}", expect);
        return r.has("id") ? r.get("id").asText() : r.toString();
    }

    @Test void theCompanysShareIsTaxedOnlyUnderADatedRuleWithASourceAndASignOff() throws Exception {
        String ben = hire("Ben", "ben@corp.test", "2025-03-01");
        assign(ben, M, "900000.00", "[]");
        owner(put(BASE + "/payroll/settings"), "{\"tdsOn\":true}", 200);
        for (String e : List.of(me, ann)) owner(put(BASE + "/payroll/statutory/profiles/" + e), "{\"epfMember\":false,\"esiMember\":false,\"ptJurisdiction\":\"\",\"taxRegime\":\"NONE\"}", 200);
        owner(put(BASE + "/payroll/statutory/profiles/" + ben), "{\"epfMember\":false,\"esiMember\":false,\"ptJurisdiction\":\"\",\"taxRegime\":\"NEW\"}", 200);
        owner(post(BASE + "/payroll/statutory-rules"), "{\"kind\":\"TDS_SLABS\",\"jurisdiction\":\"IN\",\"effectiveFrom\":\"2024-04\",\"sourceTitle\":\"test input\",\"sourceUrl\":\"https://example.gov.in/test\",\"verifiedOn\":\"2025-01-01\",\"parameters\":" + TDS + "}", 201);
        String p = plan("Health", "HEALTH_INSURANCE", "0", "20000.00", "");
        enrol(ben, p, "2025-03-01");
        assertThat(owner(post(BASE + "/payroll/runs/" + M + "/calculate"), null, 409).get("code").asText()).isEqualTo("BENEFIT_TAX_RULE_MISSING");
        // a rule without a checked source or a sign-off is refused
        assertThat(owner(post(CH + "/tax-rules"), "{\"benefitType\":\"HEALTH_INSURANCE\",\"treatment\":\"TAXABLE\",\"effectiveFrom\":\"2025-01-01\",\"sourceUrl\":\"http://x.test\",\"verifiedOn\":\"2025-01-01\",\"signedOffBy\":\"A\",\"signedOffRole\":\"PAYROLL\"}", 400).get("code").asText()).isEqualTo("SOURCE_REQUIRED");
        assertThat(owner(post(CH + "/tax-rules"), "{\"benefitType\":\"HEALTH_INSURANCE\",\"treatment\":\"TAXABLE\",\"effectiveFrom\":\"2025-01-01\",\"sourceUrl\":\"https://x.test\",\"verifiedOn\":\"2025-01-01\"}", 400).get("code").asText()).isEqualTo("SIGNOFF_REQUIRED");
        assertThat(owner(post(CH + "/tax-rules"), "{\"benefitType\":\"HEALTH_INSURANCE\",\"treatment\":\"PARTLY_EXEMPT\",\"effectiveFrom\":\"2025-01-01\",\"sourceUrl\":\"https://x.test\",\"verifiedOn\":\"2025-01-01\",\"signedOffBy\":\"A\",\"signedOffRole\":\"PAYROLL\"}", 400).get("code").asText()).isEqualTo("INVALID_EXEMPT");
        String taxable = taxRule("HEALTH_INSURANCE", "TAXABLE", "2025-01-01", "", 201);
        assertThat(taxRule("HEALTH_INSURANCE", "NON_TAXABLE", "2025-02-01", "", 409)).contains("RULE_OVERLAP");
        assertThat(status(asMember(get(CH + "/tax-rules"), null))).as("only a payroll administrator sees the rules").isEqualTo(403);
        calc(M);
        JsonNode s = slips(M).get(ben);
        assertThat(s.get("employerLines").get(0).get("basis").asText()).contains("taxable").contains("20000.00 counts as income");
        eq(s, "taxableBenefit", "20000.00"); eq(line(s, "Income tax (TDS)"), "amount", "25480.00");
        assertThat(s.get("rulesUsed").toString()).contains("BENEFIT_TAX").contains("A. Accountant");
        // a rule added or ended after calculating makes the run stale until it is calculated again
        owner(post(CH + "/tax-rules/" + taxable + "/end"), "{\"effectiveTo\":\"2025-02-28\"}", 200);
        assertThat(owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 409).get("code").asText()).isEqualTo("STALE_RUN");
        assertThat(owner(post(BASE + "/payroll/runs/" + M + "/calculate"), null, 409).get("code").asText()).isEqualTo("BENEFIT_TAX_RULE_MISSING");
        taxRule("HEALTH_INSURANCE", "PARTLY_EXEMPT", "2025-03-01", ",\"exemptMonthlyAmount\":\"5000.00\"", 201);
        calc(M);
        s = slips(M).get(ben);
        eq(s, "taxableBenefit", "15000.00"); eq(line(s, "Income tax (TDS)"), "amount", "24960.00");
    }
}
