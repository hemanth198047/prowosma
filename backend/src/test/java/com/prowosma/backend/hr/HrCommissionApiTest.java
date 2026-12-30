package com.prowosma.backend.hr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.accounting.model.AccInvoice;
import com.prowosma.backend.accounting.model.AccNote;
import com.prowosma.backend.accounting.model.AccReceipt;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** PAY-009: commission plans, sales credits, statements, manager approval and reversal (in-memory database). */
class HrCommissionApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String PAYBASE = "/api/hr/payroll/commission";
    @Autowired ObjectMapper om;
    String mgr, sam, pat;           // manager (the member), salesperson, a second salesperson
    final String period = YearMonth.now().minusMonths(1).toString();
    final String inPeriod = YearMonth.now().minusMonths(1).atDay(10).toString();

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
    String hire(String first, String email, String extra) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2020-01-05\"" + extra + "}", 201).get("id").asText();
    }

    @BeforeEach
    void setUp() throws Exception {
        for (String c : new String[]{"hr_employees", "pay_commission_plans", "pay_sales_credits", "pay_commission_statements", "pay_adjustments", "pay_settings", "pay_assignments", "acc_invoices", "acc_receipts", "acc_notes", "ap_cases", "pay_admins", "payroll_admins", "pay_runs"})
            mongoTemplate.remove(new Query(), c);
        mgr = hire("Mgr", memberEmail, "");
        sam = hire("Sam", "sam.c@corp.test", ",\"managerId\":\"" + mgr + "\"");
        pat = hire("Pat", "pat.c@corp.test", ",\"managerId\":\"" + mgr + "\"");
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"INR\",\"requireExceptionApproval\":true}", 200);
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + adminEmail + "\",\"admin\":true}", 200);
    }

    String invoice(String label, String subtotal, String tax, String date) {
        AccInvoice i = new AccInvoice(); i.setId(UUID.randomUUID().toString()); i.setOrganizationId(workspaceId); i.setLabel(label); i.setPartyName("Customer"); i.setStatus("ISSUED"); i.setCurrency("INR"); i.setBaseCurrency("INR");
        i.setSubtotal(new BigDecimal(subtotal)); i.setTaxTotal(new BigDecimal(tax)); i.setTotal(new BigDecimal(subtotal).add(new BigDecimal(tax))); i.setIssueDate(date);
        AccInvoice.Line l1 = new AccInvoice.Line(); l1.setDescription("Widgets"); l1.setAmount(new BigDecimal(subtotal).multiply(new BigDecimal("0.6")));
        AccInvoice.Line l2 = new AccInvoice.Line(); l2.setDescription("Service"); l2.setAmount(new BigDecimal(subtotal).multiply(new BigDecimal("0.4")));
        i.getLines().add(l1); i.getLines().add(l2);
        mongoTemplate.insert(i);
        return i.getId();
    }
    void receipt(String invoiceId, String amount, String date) {
        AccReceipt r = new AccReceipt(); r.setId(UUID.randomUUID().toString()); r.setOrganizationId(workspaceId); r.setInvoiceId(invoiceId); r.setAmount(new BigDecimal(amount)); r.setDate(date); r.setReference("RC-" + r.getId().substring(0, 4)); r.setIdempotencyKey("t-" + r.getId());
        mongoTemplate.insert(r);
    }
    void creditNote(String invoiceId, String gross, String tax, String date) {
        AccNote n = new AccNote(); n.setId(UUID.randomUUID().toString()); n.setOrganizationId(workspaceId); n.setSide("SALES"); n.setDocumentId(invoiceId); n.setAmount(new BigDecimal(gross)); n.setTaxAmount(new BigDecimal(tax)); n.setDate(date); n.setLabel("CN-1"); n.setIdempotencyKey("t-" + n.getId());
        mongoTemplate.insert(n);
    }
    String plan(String extra) throws Exception {
        String start = YearMonth.now().minusMonths(6).toString();
        return owner(post(PAYBASE + "/plans"), "{\"name\":\"Sales plan " + UUID.randomUUID().toString().substring(0, 4) + "\",\"tiers\":[{\"from\":\"0\",\"ratePercent\":\"2\"},{\"from\":\"100000\",\"ratePercent\":\"5\"}],\"taxable\":true,\"effectiveFrom\":\"" + start + "\"" + extra + "}", 201).get("id").asText();
    }
    void credit(String inv, String emp, String split, String extra) throws Exception {
        owner(post(PAYBASE + "/credits"), "{\"invoiceId\":\"" + inv + "\",\"employeeId\":\"" + emp + "\",\"splitPercent\":\"" + split + "\"" + extra + "}", 201);
    }
    JsonNode calc(String plan, String emp) throws Exception { return owner(post(PAYBASE + "/statements"), "{\"planId\":\"" + plan + "\",\"employeeId\":\"" + emp + "\",\"period\":\"" + period + "\"}", 201); }
    void eq(JsonNode n, String f, String v) { assertThat(new BigDecimal(n.get(f).asText())).as(f).isEqualByComparingTo(v); }

    @Test void plansAreValidatedAndTaxTreatmentMustBeChosenAndNeverAssumed() throws Exception {
        String start = YearMonth.now().minusMonths(3).toString();
        assertThat(raw(call(post(PAYBASE + "/plans"), ownerToken(), workspaceId, "{\"name\":\"P\",\"tiers\":[{\"from\":\"0\",\"ratePercent\":\"2\"}],\"effectiveFrom\":\"" + start + "\"}"))).contains("TAXABLE_REQUIRED");
        assertThat(raw(call(post(PAYBASE + "/plans"), ownerToken(), workspaceId, "{\"name\":\"P\",\"taxable\":false,\"tiers\":[{\"from\":\"10\",\"ratePercent\":\"2\"}],\"effectiveFrom\":\"" + start + "\"}"))).contains("first tier starts at 0");
        assertThat(raw(call(post(PAYBASE + "/plans"), ownerToken(), workspaceId, "{\"name\":\"P\",\"taxable\":false,\"tiers\":[{\"from\":\"0\",\"ratePercent\":\"2\"},{\"from\":\"0\",\"ratePercent\":\"3\"}],\"effectiveFrom\":\"" + start + "\"}"))).contains("go up");
        assertThat(raw(call(post(PAYBASE + "/plans"), ownerToken(), workspaceId, "{\"name\":\"P\",\"taxable\":false,\"tiers\":[{\"from\":\"0\",\"ratePercent\":\"120\"}],\"effectiveFrom\":\"" + start + "\"}"))).contains("INVALID_RATE");
        assertThat(call(get(PAYBASE + "/plans"), memberToken(), workspaceId, null).getResponse().getStatus()).isGreaterThanOrEqualTo(400);
        String p = plan("");
        String inv = invoice("INV-1", "100000", "0", inPeriod);
        credit(inv, sam, "100", "");
        calc(p, sam);
        assertThat(raw(call(put(PAYBASE + "/plans/" + p), ownerToken(), workspaceId, "{\"threshold\":\"5\"}"))).as("a plan a statement uses can't change its rates").contains("PLAN_IN_USE");
        assertThat(raw(call(get(PAYBASE + "/plans"), otherOwnerToken(), otherWorkspaceId, null))).doesNotContain("Sales plan");
    }

    @Test void creditsCannotExceedOneHundredPercentOfAnyPartOfAnInvoice() throws Exception {
        String inv = invoice("INV-2", "100000", "0", inPeriod);
        credit(inv, sam, "60", "");
        credit(inv, pat, "40", "");
        assertThat(raw(call(post(PAYBASE + "/credits"), ownerToken(), workspaceId, "{\"invoiceId\":\"" + inv + "\",\"employeeId\":\"" + mgr + "\",\"splitPercent\":\"1\"}"))).contains("OVER_100");
        String inv2 = invoice("INV-3", "50000", "0", inPeriod);
        credit(inv2, sam, "100", ",\"lineIndex\":0");
        credit(inv2, pat, "100", ",\"lineIndex\":1");
        assertThat(raw(call(post(PAYBASE + "/credits"), ownerToken(), workspaceId, "{\"invoiceId\":\"" + inv2 + "\",\"employeeId\":\"" + mgr + "\",\"splitPercent\":\"10\"}"))).as("whole-invoice credit overlaps both lines").contains("OVER_100");
        assertThat(raw(call(post(PAYBASE + "/credits"), ownerToken(), workspaceId, "{\"invoiceId\":\"nope\",\"employeeId\":\"" + sam + "\",\"splitPercent\":\"10\"}"))).contains("INVOICE_NOT_FOUND");
        mongoTemplate.updateFirst(Query.query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(inv2)), new org.springframework.data.mongodb.core.query.Update().set("status", "DRAFT"), AccInvoice.class);
        assertThat(raw(call(post(PAYBASE + "/credits"), ownerToken(), workspaceId, "{\"invoiceId\":\"" + inv2 + "\",\"employeeId\":\"" + mgr + "\",\"splitPercent\":\"10\"}"))).contains("INVOICE_NOT_ISSUED");
    }

    @Test void commissionIsWorkedOutFromCollectedNetOfTaxSalesAfterCreditNotesWithSplitsAndTiers() throws Exception {
        String p = plan("");
        // invoice 118,000 incl. 18,000 tax; 60/40 split; collected 59,000 in the period and 59,000 later; a 11,800 credit note (10,000 net) in the period
        String inv = invoice("INV-4", "100000", "18000", inPeriod);
        credit(inv, sam, "60", ""); credit(inv, pat, "40", "");
        receipt(inv, "59000", inPeriod);
        receipt(inv, "59000", YearMonth.now().atDay(3).toString());
        creditNote(inv, "11800", "1800", inPeriod);
        // Sam: receipts 59,000 x 100/118 = 50,000 x 60% = 30,000; credit note -10,000 x 60% = -6,000; net 24,000; 2% marginal => 480.00
        JsonNode s = calc(p, sam);
        eq(s, "netSales", "24000"); eq(s, "commission", "480");
        assertThat(s.get("lines").size()).isEqualTo(2);
        assertThat(s.get("lines").toString()).contains("RECEIPT").contains("CREDIT_NOTE");
        // Pat: 20,000 - 4,000 = 16,000 => 320
        eq(calc(p, pat), "commission", "320");
        // recalculating a draft replaces it and keeps one per plan, person and period
        calc(p, sam);
        assertThat(owner(get(PAYBASE + "/statements"), null, 200).size()).isEqualTo(2);
    }

    @Test void marginalWholeThresholdAndAcceleratorWorkOutByHand() throws Exception {
        String inv = invoice("INV-5", "200000", "0", inPeriod);
        credit(inv, sam, "100", "");
        receipt(inv, "150000", inPeriod);
        // marginal: 100,000 at 2% = 2,000 + 50,000 at 5% = 2,500 => 4,500
        eq(calc(plan(""), sam), "commission", "4500");
        // whole: 150,000 reaches the 5% band => 7,500
        eq(calc(plan(",\"tierMode\":\"WHOLE\""), sam), "commission", "7500");
        // threshold 200,000 not reached => nothing
        JsonNode below = calc(plan(",\"threshold\":\"200000\""), sam);
        eq(below, "commission", "0"); assertThat(below.get("workings").toString()).contains("below the threshold");
        // target 120,000 with 3% accelerator on 30,000 above it => 4,500 + 900
        eq(calc(plan(",\"target\":\"120000\",\"acceleratorPercent\":\"3\""), sam), "commission", "5400");
    }

    @Test void aStatementIsFrozenAndGoesStaleWhenItsSourcesChangeBeforeApproval() throws Exception {
        String p = plan("");
        String inv = invoice("INV-6", "100000", "0", inPeriod);
        credit(inv, sam, "100", ""); receipt(inv, "50000", inPeriod);
        String id = calc(p, sam).get("id").asText();
        receipt(inv, "10000", inPeriod);       // a late receipt dated inside the period
        assertThat(raw(call(post(PAYBASE + "/statements/" + id + "/submit"), ownerToken(), workspaceId, null))).contains("STALE");
        assertThat(owner(get(PAYBASE + "/statements/" + id), null, 200).get("status").asText()).isEqualTo("STALE");
        eq(calc(p, sam), "commission", "1200");
    }

    @Test void onlyTheManagerApprovesNeverThePreparerOrThePersonAndApprovalPaysExactlyOnce() throws Exception {
        String p = plan("");
        String inv = invoice("INV-7", "100000", "0", inPeriod);
        credit(inv, sam, "100", ""); receipt(inv, "100000", inPeriod);
        String id = calc(p, sam).get("id").asText();
        JsonNode sub = owner(post(PAYBASE + "/statements/" + id + "/submit"), null, 200);
        assertThat(sub.get("status").asText()).isEqualTo("PENDING_APPROVAL");
        String caseId = sub.get("approvalId").asText();
        // the preparer cannot decide it, and the manager sees it
        assertThat(call(post("/api/approvals/" + caseId + "/decision"), ownerToken(), workspaceId, "{\"decision\":\"APPROVE\"}").getResponse().getStatus()).isGreaterThanOrEqualTo(400);
        assertThat(om.readTree(raw(call(get("/api/approvals/inbox"), memberToken(), workspaceId, null))).toString()).contains(caseId);
        // nothing is paid before approval
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + YearMonth.now()), null, 200).toString()).doesNotContain("Commission");
        as(memberToken(), post("/api/approvals/" + caseId + "/decision"), "{\"decision\":\"APPROVE\"}", 200);
        assertThat(owner(get(PAYBASE + "/statements/" + id), null, 200).get("status").asText()).isEqualTo("APPROVED");
        JsonNode adj = owner(get(BASE + "/payroll/adjustments?month=" + YearMonth.now()), null, 200);
        int n = 0; for (JsonNode a : adj) if (a.get("name").asText().startsWith("Commission")) { n++; eq(a, "amount", "2000"); assertThat(a.get("category").asText()).isEqualTo("COMMISSION"); assertThat(a.get("taxable").asBoolean()).isTrue(); }
        assertThat(n).isEqualTo(1);
        // a second decision on the same case can't pay again
        assertThat(call(post("/api/approvals/" + caseId + "/decision"), memberToken(), workspaceId, "{\"decision\":\"APPROVE\"}").getResponse().getStatus()).isGreaterThanOrEqualTo(400);
        // an approved one-off cannot be voided from the one-off screen
        String adjId = null; for (JsonNode a : adj) if (a.get("name").asText().startsWith("Commission")) adjId = a.get("id").asText();
        assertThat(raw(call(post(BASE + "/payroll/adjustments/" + adjId + "/void"), ownerToken(), workspaceId, null))).contains("USE_REVERSE");
    }

    @Test void aRejectedStatementPaysNothingAndAStatementOfZeroCannotBeSent() throws Exception {
        String p = plan("");
        String inv = invoice("INV-8", "100000", "0", inPeriod);
        credit(inv, sam, "100", ""); receipt(inv, "100000", inPeriod);
        String id = calc(p, sam).get("id").asText();
        String caseId = owner(post(PAYBASE + "/statements/" + id + "/submit"), null, 200).get("approvalId").asText();
        as(memberToken(), post("/api/approvals/" + caseId + "/decision"), "{\"decision\":\"REJECT\",\"comment\":\"not agreed\"}", 200);
        assertThat(owner(get(PAYBASE + "/statements/" + id), null, 200).get("status").asText()).isEqualTo("REJECTED");
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + YearMonth.now()), null, 200).toString()).doesNotContain("Commission");
        String zero = plan(",\"threshold\":\"900000\"");
        String zid = calc(zero, sam).get("id").asText();
        assertThat(raw(call(post(PAYBASE + "/statements/" + zid + "/submit"), ownerToken(), workspaceId, null))).contains("NOTHING_TO_PAY");
    }

    @Test void reversingAnApprovedStatementNeedsASecondAdministratorAndTakesTheEarningBack() throws Exception {
        String p = plan("");
        String inv = invoice("INV-9", "100000", "0", inPeriod);
        credit(inv, sam, "100", ""); receipt(inv, "100000", inPeriod);
        String id = calc(p, sam).get("id").asText();
        String caseId = owner(post(PAYBASE + "/statements/" + id + "/submit"), null, 200).get("approvalId").asText();
        as(memberToken(), post("/api/approvals/" + caseId + "/decision"), "{\"decision\":\"APPROVE\"}", 200);
        assertThat(raw(call(post(PAYBASE + "/statements/" + id + "/reverse"), ownerToken(), workspaceId, "{\"reason\":\"Customer returned goods\"}"))).contains("REVERSAL_REQUESTED");
        assertThat(raw(call(post(PAYBASE + "/statements/" + id + "/reverse/confirm"), ownerToken(), workspaceId, null))).contains("SAME_APPROVER");
        JsonNode done = as(adminToken(), post(PAYBASE + "/statements/" + id + "/reverse/confirm"), null, 200);
        assertThat(done.get("status").asText()).isEqualTo("REVERSED");
        for (JsonNode a : owner(get(BASE + "/payroll/adjustments?month=" + YearMonth.now()), null, 200)) if (a.get("name").asText().startsWith("Commission")) assertThat(a.get("voided").asBoolean()).isTrue();
        assertThat(raw(call(post(PAYBASE + "/statements/" + id + "/reverse"), ownerToken(), workspaceId, "{\"reason\":\"again\"}"))).contains("WRONG_STATE");
        // the same period can be worked out again once reversed? No: a reversed statement is final
        assertThat(raw(call(post(PAYBASE + "/statements"), ownerToken(), workspaceId, "{\"planId\":\"" + p + "\",\"employeeId\":\"" + sam + "\",\"period\":\"" + period + "\"}"))).contains("STATEMENT_EXISTS");
    }

    @Test void anApprovedOneOffIsVoidedOnlyWhenASecondAdministratorConfirms() throws Exception {
        owner(post(BASE + "/payroll/employees/" + sam + "/assignments"), "{\"effectiveMonth\":\"" + YearMonth.now().minusMonths(3) + "\",\"monthlyBasic\":\"30000\",\"retroReason\":\"Setup for test\",\"items\":[]}", 201);
        String month = YearMonth.now().toString();
        String adjId = owner(post(BASE + "/payroll/employees/" + sam + "/adjustments"), "{\"month\":\"" + month + "\",\"kind\":\"EARNING\",\"name\":\"Spot bonus\",\"amount\":\"500\"}", 201).get("id").asText();
        JsonNode ask = owner(post(BASE + "/payroll/adjustments/" + adjId + "/void"), null, 200);
        assertThat(ask.get("voided").asBoolean()).isFalse(); assertThat(ask.get("voidRequestedBy").asText()).isEqualTo(ownerEmail);
        assertThat(raw(call(post(BASE + "/payroll/adjustments/" + adjId + "/void"), ownerToken(), workspaceId, null))).contains("SAME_APPROVER");
        assertThat(as(adminToken(), post(BASE + "/payroll/adjustments/" + adjId + "/void"), null, 200).get("voided").asBoolean()).isTrue();
        String other = owner(post(BASE + "/payroll/employees/" + sam + "/adjustments"), "{\"month\":\"" + month + "\",\"kind\":\"EARNING\",\"name\":\"Another\",\"amount\":\"100\"}", 201).get("id").asText();
        owner(post(BASE + "/payroll/adjustments/" + other + "/void"), null, 200);
        assertThat(as(adminToken(), post(BASE + "/payroll/adjustments/" + other + "/void-request/cancel"), null, 200).get("voidRequestedBy").isNull()).isTrue();
    }

    JsonNode calcFor(String plan, String emp, String per) throws Exception { return owner(post(PAYBASE + "/statements"), "{\"planId\":\"" + plan + "\",\"employeeId\":\"" + emp + "\",\"period\":\"" + per + "\"}", 201); }

    @Test void aNegativeMonthIsCarriedForwardAndEatenByTheNextOne() throws Exception {
        String p = plan("");
        String prevMonth = YearMonth.now().minusMonths(2).atDay(10).toString();
        String inv = invoice("INV-10", "100000", "0", prevMonth);
        credit(inv, sam, "100", "");
        receipt(inv, "10000", prevMonth);
        creditNote(inv, "15000", "0", prevMonth);
        JsonNode prev = calcFor(p, sam, YearMonth.now().minusMonths(2).toString());
        eq(prev, "netSales", "-5000"); eq(prev, "commission", "0");
        String pid = prev.get("id").asText();
        String pcase = owner(post(PAYBASE + "/statements/" + pid + "/submit"), null, 200).get("approvalId").asText();
        as(memberToken(), post("/api/approvals/" + pcase + "/decision"), "{\"decision\":\"APPROVE\"}", 200);
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + YearMonth.now()), null, 200).toString()).as("a shortfall month pays nothing").doesNotContain("Commission");
        String inv2 = invoice("INV-11", "100000", "0", inPeriod);
        credit(inv2, sam, "100", ""); receipt(inv2, "30000", inPeriod);
        JsonNode cur = calc(p, sam);
        eq(cur, "carryIn", "-5000"); eq(cur, "eligible", "25000"); eq(cur, "commission", "500");
    }

    @Test void invoicesNotInPayrollCurrencyAreRefusedNotConverted() throws Exception {
        String p = plan("");
        String inv = invoice("INV-12", "100000", "0", inPeriod);
        mongoTemplate.updateFirst(Query.query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(inv)), new org.springframework.data.mongodb.core.query.Update().set("baseCurrency", "USD"), AccInvoice.class);
        credit(inv, sam, "100", ""); receipt(inv, "100000", inPeriod);
        assertThat(raw(call(post(PAYBASE + "/statements"), ownerToken(), workspaceId, "{\"planId\":\"" + p + "\",\"employeeId\":\"" + sam + "\",\"period\":\"" + period + "\"}"))).contains("CURRENCY_MISMATCH");
    }

    @Test void aQuarterlyPlanCoversTheWholeQuarterAndOnlyOnceItIsOver() throws Exception {
        String p = plan(",\"payoutPeriod\":\"QUARTERLY\"");
        YearMonth thisQ = YearMonth.now().withMonth(((YearMonth.now().getMonthValue() - 1) / 3) * 3 + 1);
        YearMonth prevQStart = thisQ.minusMonths(3);
        String q = prevQStart.getYear() + "-Q" + ((prevQStart.getMonthValue() - 1) / 3 + 1);
        String inv = invoice("INV-13", "100000", "0", prevQStart.atDay(5).toString());
        credit(inv, sam, "100", "");
        receipt(inv, "20000", prevQStart.atDay(5).toString()); receipt(inv, "30000", prevQStart.plusMonths(2).atDay(20).toString());
        receipt(inv, "99999", thisQ.atDay(2).toString());      // next quarter: not counted
        JsonNode s = calcFor(p, sam, q);
        eq(s, "netSales", "50000"); eq(s, "commission", "1000");
        String current = YearMonth.now().getYear() + "-Q" + ((YearMonth.now().getMonthValue() - 1) / 3 + 1);
        assertThat(raw(call(post(PAYBASE + "/statements"), ownerToken(), workspaceId, "{\"planId\":\"" + p + "\",\"employeeId\":\"" + sam + "\",\"period\":\"" + current + "\"}"))).contains("PERIOD_NOT_OVER");
    }

    @Test void aPlanOnlyCoversItsRolesTeamsAndProducts() throws Exception {
        String inv = invoice("INV-14", "100000", "0", inPeriod);
        credit(inv, sam, "100", ",\"productTag\":\"widgets\""); receipt(inv, "100000", inPeriod);
        String dept = owner(post(BASE + "/departments"), "{\"name\":\"Sales\"}", 201).get("id").asText();
        assertThat(raw(call(post(PAYBASE + "/statements"), ownerToken(), workspaceId, "{\"planId\":\"" + plan(",\"departmentIds\":[\"" + dept + "\"]") + "\",\"employeeId\":\"" + sam + "\",\"period\":\"" + period + "\"}"))).as("sam is not in that team").doesNotContain("\"commission\"");
        eq(calc(plan(",\"productTags\":[\"widgets\"]"), sam), "commission", "2000");
        JsonNode other = calc(plan(",\"productTags\":[\"gadgets\"]"), sam);
        eq(other, "netSales", "0");
    }

    @Test void anotherWorkspaceCannotSeeOrActOnCommissionData() throws Exception {
        String p = plan("");
        String inv = invoice("INV-15", "100000", "0", inPeriod);
        credit(inv, sam, "100", ""); receipt(inv, "100000", inPeriod);
        String id = calc(p, sam).get("id").asText();
        assertThat(raw(call(get(PAYBASE + "/statements"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo("[]");
        assertThat(raw(call(get(PAYBASE + "/credits"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo("[]");
        assertThat(call(get(PAYBASE + "/statements/" + id), otherOwnerToken(), otherWorkspaceId, null).getResponse().getStatus()).isEqualTo(404);
        assertThat(call(post(PAYBASE + "/statements/" + id + "/submit"), otherOwnerToken(), otherWorkspaceId, null).getResponse().getStatus()).isEqualTo(404);
        assertThat(call(post(PAYBASE + "/credits/anything/void"), otherOwnerToken(), otherWorkspaceId, null).getResponse().getStatus()).isEqualTo(404);
    }

    @Test void commissionApprovedAfterSomeoneLeftIsNotPaidOnANormalPayslipAndSaysWhy() throws Exception {
        String p = plan("");
        String inv = invoice("INV-16", "100000", "0", inPeriod);
        credit(inv, sam, "100", ""); receipt(inv, "100000", inPeriod);
        String id = calc(p, sam).get("id").asText();
        mongoTemplate.updateFirst(Query.query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(sam)), new org.springframework.data.mongodb.core.query.Update().set("exitDate", YearMonth.now().minusMonths(2).atEndOfMonth().toString()), com.prowosma.backend.hr.model.HrEmployee.class);
        String caseId = owner(post(PAYBASE + "/statements/" + id + "/submit"), null, 200).get("approvalId").asText();
        as(memberToken(), post("/api/approvals/" + caseId + "/decision"), "{\"decision\":\"APPROVE\"}", 200);
        JsonNode st = owner(get(PAYBASE + "/statements/" + id), null, 200);
        assertThat(st.get("status").asText()).isEqualTo("APPROVED");
        assertThat(st.get("payoutError").asText()).contains("final settlement");
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + YearMonth.now()), null, 200).toString()).doesNotContain("Commission");
    }

    @Test void aStatementCannotBeCancelledOnceApproved() throws Exception {
        String p = plan("");
        String inv = invoice("INV-17", "100000", "0", inPeriod);
        credit(inv, sam, "100", ""); receipt(inv, "100000", inPeriod);
        String id = calc(p, sam).get("id").asText();
        String caseId = owner(post(PAYBASE + "/statements/" + id + "/submit"), null, 200).get("approvalId").asText();
        as(memberToken(), post("/api/approvals/" + caseId + "/decision"), "{\"decision\":\"APPROVE\"}", 200);
        assertThat(raw(call(post(PAYBASE + "/statements/" + id + "/cancel"), ownerToken(), workspaceId, null))).contains("WRONG_STATE");
        assertThat(owner(get(PAYBASE + "/statements/" + id), null, 200).get("status").asText()).isEqualTo("APPROVED");
    }

    @Test void reversingCommissionPaidInAMonthThatIsNowLockedTakesItBackAsADeductionInAnOpenMonth() throws Exception {
        String p = plan("");
        String last = YearMonth.now().minusMonths(1).toString();
        owner(post(BASE + "/payroll/employees/" + sam + "/assignments"), "{\"effectiveMonth\":\"" + YearMonth.now().minusMonths(4) + "\",\"monthlyBasic\":\"30000\",\"retroReason\":\"Setup for test\",\"items\":[]}", 201);
        String inv = invoice("INV-18", "100000", "0", inPeriod);
        credit(inv, sam, "100", ""); receipt(inv, "100000", inPeriod);
        String id = calc(p, sam).get("id").asText();
        String caseId = owner(post(PAYBASE + "/statements/" + id + "/submit"), null, 200).get("approvalId").asText();
        as(memberToken(), post("/api/approvals/" + caseId + "/decision"), "{\"decision\":\"APPROVE\"}", 200);
        // the one-off sits in the current month; move it to last month, then lock last month by approving its payroll run
        mongoTemplate.updateFirst(Query.query(org.springframework.data.mongodb.core.query.Criteria.where("arrearsKey").is("commission:" + id)), new org.springframework.data.mongodb.core.query.Update().set("month", last), com.prowosma.backend.hr.payroll.PayAdjustment.class);
        owner(post(BASE + "/payroll/runs/" + last + "/calculate"), null, 200);
        as(adminToken(), post(BASE + "/payroll/runs/" + last + "/approve"), null, 200);
        owner(post(PAYBASE + "/statements/" + id + "/reverse"), "{\"reason\":\"Customer returned goods\"}", 200);
        JsonNode done = as(adminToken(), post(PAYBASE + "/statements/" + id + "/reverse/confirm"), null, 200);
        assertThat(done.get("status").asText()).isEqualTo("REVERSED");
        assertThat(done.get("reversalMonth").asText()).isEqualTo(YearMonth.now().toString());
        boolean deduction = false;
        for (JsonNode a : owner(get(BASE + "/payroll/adjustments?month=" + YearMonth.now()), null, 200)) if (a.get("name").asText().startsWith("Commission reversal")) { deduction = true; assertThat(a.get("kind").asText()).isEqualTo("DEDUCTION"); eq(a, "amount", "2000"); }
        assertThat(deduction).isTrue();
        for (JsonNode a : owner(get(BASE + "/payroll/adjustments?month=" + last), null, 200)) if (a.get("name").asText().startsWith("Commission")) assertThat(a.get("voided").asBoolean()).as("the locked month's pay is not rewritten").isFalse();
    }
}
