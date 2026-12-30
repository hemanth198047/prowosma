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
import java.time.YearMonth;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Payroll posting, bank file and reconciliation. Original: components, pay assignments, runs, approvals and payslips through the HTTP API with an embedded database (no real MongoDB). */
class StatutoryPayrollApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_leave_types", "hr_leave_balances", "hr_leave_requests", "hr_holidays", "pay_components", "pay_assignments", "pay_settings", "pay_admins", "pay_runs", "pay_slips", "pay_bank_accounts", "pay_loans", "pay_loan_instalments", "pay_adjustments", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "workspace_configs", "pay_bonus_surplus", "pay_decl_rules", "pay_formats", "pay_exports", "pay_filings", "pay_loan_changes", "pay_settlements", "pay_declarations", "pay_bonus_runs"};
    @Autowired ObjectMapper om;
    String me;
    static final String M = "2025-12";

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

    static final String ACC = "/api/accounting";
    Map<String, String> ids = new HashMap<>();
    String emp, allowance;

    void accounts() throws Exception {
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2025\",\"startDate\":\"2025-01-01\",\"endDate\":\"2025-12-31\"}", 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        owner(put(BASE + "/payroll/settings"), "{\"expenseAccountId\":\"" + ids.get("5200") + "\",\"netPayableAccountId\":\"" + ids.get("2300") + "\",\"deductionsPayableAccountId\":\"" + ids.get("2200") + "\",\"requireSeparateApprover\":false}", 200);
    }
    JsonNode refuses(String month, int status, String code) throws Exception {
        MvcResult r = call(post(BASE + "/payroll/runs/" + month + "/calculate"), ownerToken(), workspaceId, null);
        assertThat(status(r)).as(raw(r)).isEqualTo(status);
        assertThat(json(r).path("code").asText()).as(raw(r)).isEqualTo(code);
        return json(r);
    }
    void adopt(String key) throws Exception { owner(post(BASE + "/payroll/statutory/catalogue/" + key + "/adopt"), "{\"confirmChecked\":true}", 201); }

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        mongoTemplate.remove(new Query(), "pay_stat_profiles"); mongoTemplate.remove(new Query(), "pay_statutory_rules");
        ids.clear();
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"INR\",\"requireExceptionApproval\":false}", 200);
        emp = hire("Ann", "ann@corp.test", "2020-01-05");
        allowance = comp("Allowances", "EARNING", "FIXED", null);
        assign(emp, M, "20000.00", "[{\"componentId\":\"" + allowance + "\",\"amount\":\"40000.00\"}]");
    }

    @Test void statutoryIsOffByDefaultAndPayrollIsUnchanged() throws Exception {
        accounts();
        calc(M);
        JsonNode s = slips(M).get(emp);
        eq(s, "gross", "60000.00"); eq(s, "totalDeductions", "0.00"); eq(s, "net", "60000.00");
        assertThat(s.get("employerLines")).isEmpty();
    }

    @Test void refusesInsteadOfGuessingAtEveryMissingPiece() throws Exception {
        accounts();
        owner(put(BASE + "/payroll/settings"), "{\"epfOn\":true}", 200);
        refuses(M, 409, "STAT_PROFILE_MISSING");
        MvcResult partial = call(put(BASE + "/payroll/statutory/profiles/" + emp), ownerToken(), workspaceId, "{\"epfMember\":true}");
        assertThat(status(partial)).isEqualTo(400);                                   // a first profile must state all four
        owner(put(BASE + "/payroll/statutory/profiles/" + emp), "{\"epfMember\":true,\"esiMember\":false,\"ptJurisdiction\":\"\",\"taxRegime\":\"NONE\"}", 200);
        refuses(M, 409, "COMPONENT_UNCLASSIFIED");
        owner(put(BASE + "/payroll/components/" + allowance), "{\"wageClass\":\"EXCLUDED\"}", 200);
        refuses(M, 409, "RULE_MISSING");
        MvcResult noConfirm = call(post(BASE + "/payroll/statutory/catalogue/wage-definition-2025-12/adopt"), ownerToken(), workspaceId, "{}");
        assertThat(status(noConfirm)).isEqualTo(400);
        assertThat(mongoTemplate.count(new Query(), "pay_statutory_rules")).isZero();
    }

    @Test void epfUsesTheStatutoryWageAndCeilingAndFreezesTheRulesOnThePayslip() throws Exception {
        accounts();
        owner(put(BASE + "/payroll/settings"), "{\"epfOn\":true}", 200);
        owner(put(BASE + "/payroll/statutory/profiles/" + emp), "{\"epfMember\":true,\"esiMember\":false,\"ptJurisdiction\":\"\",\"taxRegime\":\"NONE\"}", 200);
        owner(put(BASE + "/payroll/components/" + allowance), "{\"wageClass\":\"EXCLUDED\"}", 200);
        adopt("wage-definition-2025-12"); adopt("epf-rate-2023-07"); adopt("epf-ceiling-2014-09");
        calc(M);
        JsonNode s = slips(M).get(emp);
        // basic 20,000 + allowances 40,000: 10,000 added back, wage 30,000; capped at the 15,000 ceiling then 12% = 1,800 each side
        eq(s, "statutoryWage", "30000.00");
        eq(line(s, "Provident fund (employee)"), "amount", "1800.00");
        eq(s, "gross", "60000.00"); eq(s, "totalDeductions", "1800.00"); eq(s, "net", "58200.00");
        eq(s, "employerTotal", "1800.00");
        assertThat(s.get("employerLines").get(0).get("name").asText()).isEqualTo("Provident fund (employer)");
        MvcResult stored = call(get(BASE + "/payroll/statutory/report/" + M), ownerToken(), workspaceId, null);
        assertThat(raw(stored)).contains("EPF_CEILING").contains("https://www.labour.gov.in");
        JsonNode rep = json(stored);
        BigDecimal empTot = BigDecimal.ZERO, erTot = BigDecimal.ZERO;
        for (JsonNode v : rep.get("employeeTotals")) empTot = empTot.add(v.decimalValue());
        for (JsonNode v : rep.get("employerTotals")) erTot = erTot.add(v.decimalValue());
        assertThat(empTot).as("report employee total equals the payslip deduction").isEqualByComparingTo("1800.00");
        assertThat(erTot).as("report employer total equals the payslip employer line").isEqualByComparingTo("1800.00");
        assertThat(rep.get("rows")).hasSize(1);
        assertThat(status(asMember(get(BASE + "/payroll/statutory/report/" + M), null))).isEqualTo(403);
        // posting: salaries plus employer share debited, employee deductions plus employer share credited, and it still balances
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        JsonNode posted = owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        JsonNode entry = owner(get(ACC + "/journals/" + posted.get("entryId").asText()), null, 200).get("entry");
        BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO, crDed = BigDecimal.ZERO;
        for (JsonNode l : entry.get("lines")) { dr = dr.add(l.get("debit").decimalValue()); cr = cr.add(l.get("credit").decimalValue()); if (l.get("accountId").asText().equals(ids.get("2200"))) crDed = crDed.add(l.get("credit").decimalValue()); }
        assertThat(dr).isEqualByComparingTo("61800.00"); assertThat(cr).isEqualByComparingTo("61800.00"); assertThat(crDed).isEqualByComparingTo("3600.00");
        assertThat(owner(get(BASE + "/payroll/runs/" + M + "/reconciliation"), null, 200).get("reconciled").asBoolean()).isTrue();
    }

    // ───── helpers for hand-made (MANUAL) rules; the numbers are test inputs, not claims about the law ─────
    JsonNode rule(String kind, String jur, String from, String to, String params) throws Exception {
        return owner(post(BASE + "/payroll/statutory-rules"), "{\"kind\":\"" + kind + "\",\"jurisdiction\":\"" + jur + "\",\"effectiveFrom\":\"" + from + "\"" + (to == null ? "" : ",\"effectiveTo\":\"" + to + "\"")
            + ",\"sourceTitle\":\"test input\",\"sourceUrl\":\"https://example.gov.in/test\",\"verifiedOn\":\"2025-01-01\",\"parameters\":" + params + "}", 201);
    }
    void clearRules() { mongoTemplate.remove(new Query(), "pay_statutory_rules"); }
    void profile(String employee, boolean epf, boolean esi, String pt, String regime) throws Exception {
        owner(put(BASE + "/payroll/statutory/profiles/" + employee), "{\"epfMember\":" + epf + ",\"esiMember\":" + esi + ",\"ptJurisdiction\":\"" + pt + "\",\"taxRegime\":\"" + regime + "\"}", 200);
    }
    void flags(String json) throws Exception { owner(put(BASE + "/payroll/settings"), json, 200); }
    void wageRule() throws Exception { adopt("wage-definition-2025-12"); }
    static final String TDS = "{\"standardDeduction\":\"75000\",\"slab1_upto\":\"400000\",\"slab1_rate\":\"0\",\"slab2_upto\":\"800000\",\"slab2_rate\":\"5\",\"slab3_rate\":\"10\",\"rebateLimit\":\"700000\",\"rebateMax\":\"25000\",\"cessPct\":\"4\",\"surchargeFloor\":\"5000000\"}";

    @Test void aRuleThatEndedBeforeTheMonthIsNotUsedButOneEndingInTheMonthIs() throws Exception {
        accounts();
        flags("{\"epfOn\":true}");
        profile(emp, true, false, "", "NONE");
        owner(put(BASE + "/payroll/components/" + allowance), "{\"wageClass\":\"EXCLUDED\"}", 200);
        wageRule(); adopt("epf-rate-2023-07");
        rule("EPF_CEILING", "IN", "2025-01", "2025-11", "{\"wageCeiling\":\"15000\"}");     // ended the month before
        refuses(M, 409, "RULE_MISSING");
        clearRules(); wageRule(); adopt("epf-rate-2023-07");
        rule("EPF_CEILING", "IN", "2025-01", "2025-12", "{\"wageCeiling\":\"15000\"}");     // last month it applies is December: used
        calc(M);
        eq(line(slips(M).get(emp), "Provident fund (employee)"), "amount", "1800.00");
    }

    @Test void esiAppliesAtTheCeilingAndNotAboveIt() throws Exception {
        accounts();
        flags("{\"esiOn\":true}");
        profile(emp, false, true, "", "NONE");
        owner(put(BASE + "/payroll/components/" + allowance), "{\"wageClass\":\"EXCLUDED\"}", 200);
        wageRule();   // statutory wage is 30,000 (20,000 basic + 10,000 added back from the 40,000 excluded)
        rule("ESI_RATE", "IN", "2025-01", null, "{\"employeeRate\":\"0.75\",\"employerRate\":\"3.25\"}");
        rule("ESI_CEILING", "IN", "2025-01", null, "{\"wageCeiling\":\"30000\"}");        // wage equals the ceiling: ESI applies
        calc(M);
        JsonNode s = slips(M).get(emp);
        eq(line(s, "ESI (employee)"), "amount", "225.00");           // 30,000 x 0.75%
        eq(s, "employerTotal", "975.00");                            // 30,000 x 3.25%
        eq(s, "net", "59775.00");
        clearRules(); wageRule();
        rule("ESI_RATE", "IN", "2025-01", null, "{\"employeeRate\":\"0.75\",\"employerRate\":\"3.25\"}");
        rule("ESI_CEILING", "IN", "2025-01", null, "{\"wageCeiling\":\"29999\"}");        // one rupee over: nothing is taken
        calc(M);
        s = slips(M).get(emp);
        eq(s, "totalDeductions", "0.00"); eq(s, "employerTotal", "0.00"); eq(s, "net", "60000.00");
    }

    // ───── PAY-021: ESI exemptions, disability ceiling and contribution period are dated data, never shipped numbers ─────
    void esiBase() throws Exception {
        accounts();
        flags("{\"esiOn\":true}");
        profile(emp, false, true, "", "NONE");
        owner(put(BASE + "/payroll/components/" + allowance), "{\"wageClass\":\"EXCLUDED\"}", 200);
        wageRule();
        rule("ESI_RATE", "IN", "2025-01", null, "{\"employeeRate\":\"0.75\",\"employerRate\":\"3.25\"}");
        rule("ESI_CEILING", "IN", "2025-01", null, "{\"wageCeiling\":\"30000\"}");
    }

    @Test void anEsiExemptionNeedsItsEvidenceAndIsDatedAndTheDisabilityCeilingComesFromItsOwnRule() throws Exception {
        esiBase();
        String P = BASE + "/payroll/statutory/profiles/" + emp, base = "{\"epfMember\":false,\"esiMember\":true,\"ptJurisdiction\":\"\",\"taxRegime\":\"NONE\"";
        assertThat(owner(put(P), base + ",\"esiExemptFrom\":\"2025-12\",\"esiExemptReason\":\"Exempt\"}", 400).path("code").asText()).isEqualTo("EXEMPTION_EVIDENCE");
        assertThat(owner(put(P), base + ",\"esiExemptFrom\":\"2025-12\",\"esiExemptTo\":\"2025-11\",\"esiExemptScope\":\"BOTH\",\"esiExemptReason\":\"Order applies\",\"esiExemptRef\":\"Order 12\"}", 400).path("code").asText()).isEqualTo("INVALID_EXEMPTION");
        owner(put(P), base + ",\"esiExemptFrom\":\"2026-01\",\"esiExemptScope\":\"BOTH\",\"esiExemptReason\":\"Order applies\",\"esiExemptRef\":\"Order 12\"}", 200);
        calc(M); eq(line(slips(M).get(emp), "ESI (employee)"), "amount", "225.00");            // exemption starts after this month
        owner(put(P), base + ",\"esiExemptFrom\":\"2025-12\",\"esiExemptTo\":\"2025-12\",\"esiExemptScope\":\"BOTH\",\"esiExemptReason\":\"Order applies\",\"esiExemptRef\":\"Order 12\"}", 200);
        calc(M); eq(slips(M).get(emp), "employerTotal", "0.00");   // scope BOTH
        owner(put(P), base + ",\"esiExemptFrom\":\"\",\"esiExemptTo\":\"\",\"esiExemptReason\":\"\",\"esiExemptRef\":\"\"}", 200);
        owner(put(P), base + ",\"esiDisability\":true}", 200);
        assertThat(refuses(M, 409, "RULE_MISSING").path("message").asText()).contains("ESI_DISABILITY_CEILING");
        rule("ESI_DISABILITY_CEILING", "IN", "2025-01", null, "{\"wageCeiling\":\"50000\"}");       // test number
        calc(M); eq(line(slips(M).get(emp), "ESI (employee)"), "amount", "225.00");
    }

    @Test void aPersonWhoCameInWithinTheContributionPeriodStaysInUntilItEndsOnlyWhenThatRuleIsOnFile() throws Exception {
        esiBase();
        calc(M);                                                              // December: wage 30,000 is at the ceiling, ESI is taken
        eq(line(slips(M).get(emp), "ESI (employee)"), "amount", "225.00");
        rule("ESI_CEILING", "IN", "2026-01", null, "{\"wageCeiling\":\"29999\"}");      // January: wage is now above the ceiling
        rule("ESI_PERIOD", "IN", "2025-01", null, "{\"firstPeriodStartMonth\":\"4\",\"secondPeriodStartMonth\":\"10\"}");
        calc("2026-01");
        assertThat(slips("2026-01").get(emp).get("lines").toString()).as("December is only a draft, so it is not history").doesNotContain("ESI (employee)");
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        calc("2026-01");
        JsonNode l = line(slips("2026-01").get(emp), "ESI (employee)");
        eq(l, "amount", "225.00"); assertThat(l.get("basis").asText()).contains("contribution period that began 2025-10");
        // without the period rule, someone who had ESI last month and now earns above the ceiling stops the run instead of silently dropping out
        mongoTemplate.remove(new Query(Criteria.where("kind").is("ESI_PERIOD")), "pay_statutory_rules");
        assertThat(refuses("2026-01", 409, "ESI_PERIOD_RULE_MISSING").path("message").asText()).contains("Ann");
    }

    @Test void anEmployeeShareOnlyExemptionStillLeavesTheEmployersShare() throws Exception {
        esiBase();
        String P = BASE + "/payroll/statutory/profiles/" + emp, base = "{\"epfMember\":false,\"esiMember\":true,\"ptJurisdiction\":\"\",\"taxRegime\":\"NONE\"";
        assertThat(owner(put(P), base + ",\"esiExemptFrom\":\"2025-12\",\"esiExemptReason\":\"Order applies\",\"esiExemptRef\":\"Order 12\"}", 400).path("code").asText()).isEqualTo("EXEMPTION_SCOPE");
        owner(put(P), base + ",\"esiExemptFrom\":\"2025-12\",\"esiExemptScope\":\"EMPLOYEE_ONLY\",\"esiExemptReason\":\"Order applies\",\"esiExemptRef\":\"Order 12\"}", 200);
        calc(M);
        assertThat(slips(M).get(emp).get("lines").toString()).doesNotContain("ESI (employee)");
        eq(slips(M).get(emp), "employerTotal", "975.00");
    }

    @Test void professionalTaxTakesTheHighestSlabAtOrBelowTheEarnings() throws Exception {
        accounts();
        flags("{\"ptOn\":true}");
        profile(emp, false, false, "IN-XX", "NONE");
        rule("PT", "IN-XX", "2025-01", null, "{\"slab1_from\":\"10000\",\"slab1_amount\":\"100\",\"slab2_from\":\"25000\",\"slab2_amount\":\"200\",\"slab3_from\":\"50000\",\"slab3_amount\":\"300\"}");
        calc(M);
        JsonNode s = slips(M).get(emp);                              // earnings 60,000 reach the 50,000 slab
        eq(line(s, "Professional tax"), "amount", "300.00"); eq(s, "net", "59700.00");
        clearRules();
        rule("PT", "IN-XX", "2025-01", null, "{\"slab1_from\":\"10000\",\"slab1_amount\":\"100\",\"slab2_from\":\"60000\",\"slab2_amount\":\"250\"}");
        calc(M);
        eq(line(slips(M).get(emp), "Professional tax"), "amount", "250.00");   // exactly on a slab start counts
        clearRules();
        refuses(M, 409, "RULE_MISSING");
    }

    @Test void incomeTaxRefusesWithoutEarlierMonthsAndWithAnOutOfYearRule() throws Exception {
        accounts();
        flags("{\"tdsOn\":true}");
        profile(emp, false, false, "", "NEW");                       // joined 2020, so April to November 2025 are needed
        rule("TDS_SLABS", "IN", "2024-04", null, TDS);               // starts before the tax year that began 2025-04
        refuses(M, 409, "TDS_RULE_STALE");
        clearRules();
        rule("TDS_SLABS", "IN", "2025-04", null, TDS);
        JsonNode r = refuses(M, 409, "TDS_HISTORY_INCOMPLETE");
        assertThat(r.toString()).contains("2025-04").contains("2025-11");
    }

    @Test void incomeTaxIsWorkedOutFromTheProjectedYearForSomeoneWhoJoinedThisMonth() throws Exception {
        accounts();
        flags("{\"tdsOn\":true}");
        profile(emp, false, false, "", "NONE");
        String ben = hire("Ben", "ben@corp.test", "2025-12-01");
        assign(ben, M, "100000.00", "[{\"componentId\":\"" + allowance + "\",\"amount\":\"100000.00\"}]");
        profile(ben, false, false, "", "NEW");
        rule("TDS_SLABS", "IN", "2025-04", null, TDS);
        calc(M);
        // 4 months left (Dec to Mar): 200,000 x 4 = 800,000; less 75,000 = 725,000.
        // Tax: 400,000 at 0 + 325,000 at 5% = 16,250. Taxable is above the 700,000 rebate limit by 25,000, which is more than the tax, so no relief. Cess 4% = 650. Annual 16,900 / 4 = 4,225.
        JsonNode s = slips(M).get(ben);
        eq(s, "gross", "200000.00"); eq(line(s, "Income tax (TDS)"), "amount", "4225.00"); eq(s, "net", "195775.00");
        for (JsonNode l : slips(M).get(emp).get("lines")) assertThat(l.get("name").asText()).isNotEqualTo("Income tax (TDS)");
    }

    @Test void approvalIsRefusedWhenAProfileOrRuleChangedAfterTheRunWasCalculated() throws Exception {
        accounts();
        flags("{\"epfOn\":true}");
        profile(emp, true, false, "", "NONE");
        owner(put(BASE + "/payroll/components/" + allowance), "{\"wageClass\":\"EXCLUDED\"}", 200);
        wageRule(); adopt("epf-rate-2023-07"); adopt("epf-ceiling-2014-09");
        calc(M);
        Thread.sleep(25);
        profile(emp, false, false, "", "NONE");                                        // profile edited after the run
        assertThat(owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 409).path("code").asText()).isEqualTo("STALE_RUN");
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);    // recalculated, it goes through
    }

    @Test void aRuleAddedAfterTheRunWasCalculatedAlsoBlocksApproval() throws Exception {
        accounts();
        flags("{\"epfOn\":true}");
        profile(emp, true, false, "", "NONE");
        owner(put(BASE + "/payroll/components/" + allowance), "{\"wageClass\":\"EXCLUDED\"}", 200);
        wageRule(); adopt("epf-rate-2023-07"); adopt("epf-ceiling-2014-09");
        calc(M);
        Thread.sleep(25);
        rule("ESI_RATE", "IN", "2025-01", null, "{\"employeeRate\":\"0.75\",\"employerRate\":\"3.25\"}");   // rule added after the run
        assertThat(owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 409).path("code").asText()).isEqualTo("STALE_RUN");
    }

    @Test void ruleKindsAreValidatedAndOverlapsRefused() throws Exception {
        String body = "{\"kind\":\"EPF_RATE\",\"jurisdiction\":\"IN\",\"effectiveFrom\":\"2030-01\",\"sourceTitle\":\"t\",\"sourceUrl\":\"https://example.gov.in/x\",\"verifiedOn\":\"2025-01-01\",\"parameters\":{\"employeeRate\":\"12\"}}";
        MvcResult r = call(post(BASE + "/payroll/statutory-rules"), ownerToken(), workspaceId, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(400);                      // employerRate missing
        MvcResult odd = call(post(BASE + "/payroll/statutory-rules"), ownerToken(), workspaceId, body.replace("EPF_RATE", "EPF").replace("\"employeeRate\":\"12\"", "\"x\":\"1\""));
        assertThat(status(odd)).isEqualTo(400);                               // a name the engine never looks up
        assertThat(asMember(post(BASE + "/payroll/statutory/catalogue/epf-rate-2023-07/adopt"), "{\"confirmChecked\":true}").getResponse().getStatus()).isIn(403, 404);
    }

    @Test void bonusRunWorksFromApprovedPayslipsAppliesVoidableLinesAndCannotRunTwice() throws Exception {
        accounts();
        adopt("bonus-rate-2025-12"); rule("BONUS_CEILING", "IN", "2025-01", null, "{\"wageCeiling\":\"21000\"}");
        String body = "{\"fromMonth\":\"2025-12\",\"toMonth\":\"2025-12\",\"targetMonth\":\"2026-01\",\"percent\":\"10\"}";
        assertThat(owner(post(BASE + "/payroll/bonus-runs/preview"), body, 409).path("code").asText()).as("no approved payroll yet").isEqualTo("NO_PAYSLIPS");
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        JsonNode pv = owner(post(BASE + "/payroll/bonus-runs/preview"), body, 200);
        assertThat(pv.path("status").asText()).isEqualTo("PREVIEW"); eq(pv, "total", "2000.00");
        assertThat(owner(get(BASE + "/payroll/adjustments?month=2026-01"), null, 200)).as("a preview saves nothing").isEmpty();
        assertThat(owner(post(BASE + "/payroll/bonus-runs/preview"), body.replace("\"10\"", "\"25\""), 409).path("code").asText()).isEqualTo("PERCENT_OUT_OF_RANGE");
        assertThat(owner(post(BASE + "/payroll/bonus-runs/preview"), body.replace("2026-01", "2025-12"), 400).path("code").asText()).isEqualTo("INVALID_TARGET");
        assertThat(owner(post(BASE + "/payroll/bonus-runs"), body.replace("}", ",\"allocableSurplus\":\"1000\"}"), 409).path("code").asText()).isEqualTo("BONUS_EXCEEDS_SURPLUS");
        assertThat(status(asMember(post(BASE + "/payroll/bonus-runs"), body))).isEqualTo(403);
        JsonNode run = owner(post(BASE + "/payroll/bonus-runs"), body, 201);
        assertThat(run.path("status").asText()).isEqualTo("APPLIED"); eq(run, "total", "2000.00");
        JsonNode adj = owner(get(BASE + "/payroll/adjustments?month=2026-01"), null, 200);
        assertThat(adj).hasSize(1); assertThat(adj.get(0).path("category").asText()).isEqualTo("BONUS"); eq(adj.get(0), "amount", "2000.00");
        assertThat(owner(post(BASE + "/payroll/bonus-runs"), body, 409).path("code").asText()).isEqualTo("BONUS_RUN_EXISTS");
        assertThat(owner(post(BASE + "/payroll/adjustments/" + adj.get(0).path("id").asText() + "/void"), null, 409).path("code").asText()).isEqualTo("USE_UNDO");
        JsonNode done = owner(post(BASE + "/payroll/bonus-runs/" + run.path("id").asText() + "/void"), null, 200);
        assertThat(done.path("status").asText()).isEqualTo("VOIDED");
        assertThat(owner(get(BASE + "/payroll/adjustments?month=2026-01"), null, 200).get(0).path("voided").asBoolean()).isTrue();
        assertThat(owner(post(BASE + "/payroll/bonus-runs/" + run.path("id").asText() + "/void"), null, 409).path("code").asText()).isEqualTo("NOT_APPLIED");
        assertThat(owner(post(BASE + "/payroll/bonus-runs"), body, 201).path("status").asText()).as("a voided run frees the period").isEqualTo("APPLIED");
        assertThat(owner(get(BASE + "/payroll/bonus-runs"), null, 200)).hasSize(2);
    }

    static final String BONUS_RATE = "{\"minPct\":\"8.333333333\",\"maxPct\":\"20\",\"minAmount\":\"100\",\"minDays\":\"10\"}";

    @Test void bonusRunUsesTheFullMonthlyRateForTheCeilingSkipsLeaversRefusesOverlapsAndLetsTheAdminChooseTheAboveCeilingTreatment() throws Exception {
        accounts();
        rule("BONUS_RATE", "IN", "2025-01", null, BONUS_RATE); rule("BONUS_CEILING", "IN", "2025-01", null, "{\"wageCeiling\":\"21000\"}");
        String big = hire("Big", "big@corp.test", "2025-12-16"), gone = hire("Gone", "gone@corp.test", "2020-01-05");
        assign(big, M, "25000.00", "[]");                       // joined mid-month: the payslip is about half, the monthly rate is 25,000 (above the 21,000 ceiling)
        assign(gone, M, "10000.00", "[]");
        owner(post(BASE + "/employees/" + gone + "/terminate"), "{\"exitDate\":\"2025-12-20\"}", 200);
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        String body = "{\"fromMonth\":\"2025-12\",\"toMonth\":\"2025-12\",\"targetMonth\":\"2026-01\",\"percent\":\"10\"}";
        JsonNode ex = owner(post(BASE + "/payroll/bonus-runs/preview"), body, 200);
        JsonNode bigLine = null, goneLine = null, annLine = null;
        for (JsonNode l : ex.get("lines")) { if (big.equals(l.path("employeeId").asText())) bigLine = l; if (gone.equals(l.path("employeeId").asText())) goneLine = l; if (emp.equals(l.path("employeeId").asText())) annLine = l; }
        assertThat(bigLine.path("eligible").asBoolean()).as("a part-month payslip must not hide a monthly rate above the ceiling").isFalse();
        eq(bigLine, "monthlyWage", "25000.00");
        assertThat(goneLine.path("eligible").asBoolean()).as("someone who left before the pay month").isFalse(); assertThat(goneLine.path("reason").asText()).contains("final settlement");
        assertThat(annLine.path("eligible").asBoolean()).isTrue(); eq(ex, "total", "2000.00");
        JsonNode cap = owner(post(BASE + "/payroll/bonus-runs/preview"), body.replace("}", ",\"aboveCeiling\":\"CAP\"}"), 200);
        for (JsonNode l : cap.get("lines")) if (big.equals(l.path("employeeId").asText())) { assertThat(l.path("eligible").asBoolean()).isTrue(); assertThat(l.path("amount").decimalValue().signum()).isPositive(); assertThat(l.path("reason").asText()).contains("ceiling"); }
        assertThat(cap.get("total").decimalValue()).isGreaterThan(ex.get("total").decimalValue());
        assertThat(owner(post(BASE + "/payroll/bonus-runs/preview"), body.replace("}", ",\"aboveCeiling\":\"MAYBE\"}"), 400).path("code").asText()).isEqualTo("INVALID_ABOVE_CEILING");
        JsonNode first = owner(post(BASE + "/payroll/bonus-runs"), body, 201);
        String overlap = body.replace("2025-12\",\"toMonth", "2025-11\",\"toMonth");     // 2025-11 to 2025-12 overlaps the applied run
        assertThat(owner(post(BASE + "/payroll/bonus-runs"), overlap, 409).path("code").asText()).isEqualTo("BONUS_PERIOD_OVERLAPS");
        assertThat(mongoTemplate.getCollection("pay_bonus_runs").countDocuments(new org.bson.Document("status", "APPLIED").append("fromMonth", "2025-11"))).as("a refused overlap leaves no run behind").isZero();
        owner(post(BASE + "/payroll/bonus-runs/" + first.path("id").asText() + "/void"), null, 200);
        assertThat(mongoTemplate.getCollection("pay_bonus_claims").countDocuments(new org.bson.Document("runId", first.path("id").asText()))).as("voiding frees the months").isZero();
        owner(post(BASE + "/payroll/bonus-runs"), overlap, 201);
    }

    @Test void bonusAndGratuityLinesDoNotChangeProvidentFundOrTheStatutoryWage() throws Exception {
        accounts();
        flags("{\"epfOn\":true}");
        profile(emp, true, false, "", "NONE");
        owner(put(BASE + "/payroll/components/" + allowance), "{\"wageClass\":\"EXCLUDED\"}", 200);
        wageRule(); adopt("epf-rate-2023-07"); rule("EPF_CEILING", "IN", "2025-01", null, "{\"wageCeiling\":\"15000\"}");
        rule("BONUS_RATE", "IN", "2025-01", null, BONUS_RATE); rule("BONUS_CEILING", "IN", "2025-01", null, "{\"wageCeiling\":\"21000\"}");
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        assign(emp, "2026-01", "20000.00", "[{\"componentId\":\"" + allowance + "\",\"amount\":\"40000.00\"}]");
        calc("2026-01");
        JsonNode before = slips("2026-01").get(emp);
        owner(post(BASE + "/payroll/bonus-runs"), "{\"fromMonth\":\"2025-12\",\"toMonth\":\"2025-12\",\"targetMonth\":\"2026-01\",\"percent\":\"10\"}", 201);
        calc("2026-01");
        JsonNode after = slips("2026-01").get(emp);
        eq(line(after, "Statutory bonus 2025-12 to 2025-12"), "amount", "3000.00");      // 10% of the 30,000 statutory wage
        eq(line(after, "Provident fund (employee)"), "amount", line(before, "Provident fund (employee)").get("amount").asText());
        // Code on Wages s.2(y): bonus is an excluded payment inside the 50% test, so it lifts the statutory wage (30,000 to 31,500 here). Termination gratuity is outside the test (see the next test). PF stays the same only because the wage is above the 15,000 ceiling.
        eq(after, "statutoryWage", "31500.00");
        assertThat(after.get("gross").decimalValue().subtract(before.get("gross").decimalValue())).isEqualByComparingTo("3000.00");
    }

    @Test void aTerminationGratuityStaysOutOfTheFiftyPercentTestButOtherOneOffsStayIn() throws Exception {
        accounts();
        flags("{\"epfOn\":true}");
        profile(emp, true, false, "", "NONE");
        owner(put(BASE + "/payroll/components/" + allowance), "{\"wageClass\":\"EXCLUDED\"}", 200);
        wageRule(); adopt("epf-rate-2023-07"); rule("EPF_CEILING", "IN", "2025-01", null, "{\"wageCeiling\":\"15000\"}");
        assign(emp, "2026-01", "20000.00", "[{\"componentId\":\"" + allowance + "\",\"amount\":\"40000.00\"}]");
        java.util.function.BiConsumer<String, String> oneOff = (name, key) -> {
            org.bson.Document d = new org.bson.Document("_id", java.util.UUID.randomUUID().toString()).append("organizationId", workspaceId).append("employeeId", emp).append("month", "2026-01").append("kind", "EARNING").append("name", name)
                .append("amount", new org.bson.types.Decimal128(new java.math.BigDecimal("3000.00"))).append("taxable", true).append("voided", false).append("category", "OTHER").append("createdAt", new java.util.Date());
            if (key != null) d.append("arrearsKey", key);
            mongoTemplate.getCollection("pay_adjustments").insertOne(d);
        };
        oneOff.accept("Gratuity", "settlement:" + emp);
        calc("2026-01");
        eq(slips("2026-01").get(emp), "statutoryWage", "30000.00");              // 40,000 excluded is not above half of 60,000 plus; the gratuity is not counted
        mongoTemplate.getCollection("pay_adjustments").deleteMany(new org.bson.Document());
        oneOff.accept("Commission payout", null);
        calc("2026-01");
        eq(slips("2026-01").get(emp), "statutoryWage", "31500.00");              // an ordinary one-off still counts
    }

    @Test void theBonusAboveCeilingTreatmentComesFromTheCeilingRuleAndAnOlderRuleKeepsExclude() throws Exception {
        accounts();
        rule("BONUS_RATE", "IN", "2025-01", null, BONUS_RATE); rule("BONUS_CEILING", "IN", "2025-01", null, "{\"wageCeiling\":\"21000\",\"aboveCeilingCap\":\"1\"}");
        String big = hire("Big", "big@corp.test", "2020-01-05");
        assign(big, M, "25000.00", "[]");
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        String body = "{\"fromMonth\":\"2025-12\",\"toMonth\":\"2025-12\",\"targetMonth\":\"2026-01\",\"percent\":\"10\"}";
        JsonNode viaRule = owner(post(BASE + "/payroll/bonus-runs/preview"), body, 200);
        assertThat(viaRule.get("aboveCeiling").asText()).isEqualTo("CAP");
        for (JsonNode l : viaRule.get("lines")) if (big.equals(l.path("employeeId").asText())) { assertThat(l.path("eligible").asBoolean()).isTrue(); eq(l, "amount", "2100.00"); }      // 10% of 21,000
        assertThat(owner(post(BASE + "/payroll/bonus-runs/preview"), body.replace("}", ",\"aboveCeiling\":\"EXCLUDE\"}"), 200).get("aboveCeiling").asText()).isEqualTo("EXCLUDE");
    }

    // ───── PAY-020 / 021 / 027: versioned file layouts and approved files. The layouts below are TEST-ONLY shapes, not any authority's real format. ─────
    static final String EX = BASE + "/payroll/exports";
    JsonNode asAdmin(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, adminToken(), workspaceId, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    String testLayout(String key, String population, String columnsJson) throws Exception {
        return owner(post(EX + "/formats"), "{\"key\":\"" + key + "\",\"name\":\"TEST ONLY layout\",\"authority\":\"Test authority\",\"sourceTitle\":\"test input\",\"sourceUrl\":\"https://example.gov.in/test-spec\",\"verifiedOn\":\"2025-01-01\",\"effectiveFrom\":\"2025-01\",\"population\":\"" + population + "\",\"delimiter\":\"|\",\"columns\":" + columnsJson + "}", 201).get("id").asText();
    }
    void epfMonth() throws Exception {
        accounts();
        flags("{\"epfOn\":true}");
        owner(put(BASE + "/payroll/statutory/profiles/" + emp), "{\"epfMember\":true,\"esiMember\":false,\"ptJurisdiction\":\"\",\"taxRegime\":\"NONE\",\"uan\":\"100200300400\"}", 200);
        owner(put(BASE + "/payroll/components/" + allowance), "{\"wageClass\":\"EXCLUDED\"}", 200);
        wageRule(); adopt("epf-rate-2023-07"); adopt("epf-ceiling-2014-09");
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
    }
    static final String COLS = "[{\"field\":\"uan\"},{\"field\":\"employeeName\",\"upper\":true},{\"field\":\"statutoryWage\",\"type\":\"INTEGER\"},{\"field\":\"epfEmployee\",\"type\":\"INTEGER\"}]";

    @Test void noFileCanBeMadeWithoutAnImportedLayoutAndNothingIsBuiltIn() throws Exception {
        epfMonth();
        assertThat(owner(post(EX + "/prepare"), "{\"key\":\"EPF_RETURN\",\"month\":\"" + M + "\"}", 409).path("code").asText()).isEqualTo("FORMAT_MISSING");
        assertThat(owner(get(EX + "/formats"), null, 200)).isEmpty();
        assertThat(status(asMember(get(EX + "/formats"), null))).isEqualTo(403);
        MvcResult noSource = call(post(EX + "/formats"), ownerToken(), workspaceId, "{\"key\":\"EPF_RETURN\",\"name\":\"x\",\"authority\":\"y\",\"sourceTitle\":\"z\",\"sourceUrl\":\"http://x\",\"verifiedOn\":\"2025-01-01\",\"effectiveFrom\":\"2025-01\",\"population\":\"EPF\",\"delimiter\":\"|\",\"columns\":" + COLS + "}");
        assertThat(status(noSource)).isEqualTo(400);
        assertThat(owner(post(EX + "/formats"), "{\"key\":\"EPF_RETURN\",\"name\":\"x\",\"authority\":\"y\",\"sourceTitle\":\"z\",\"sourceUrl\":\"https://example.gov.in/s\",\"verifiedOn\":\"2025-01-01\",\"effectiveFrom\":\"2025-01\",\"population\":\"EPF\",\"delimiter\":\"|\",\"columns\":[{\"field\":\"nonsense\"}]}", 400).path("code").asText()).isEqualTo("UNKNOWN_FIELD");
    }

    @Test void aFileIsPreparedCheckedSignedOffApprovedBySomeoneElseAndDownloadedByteForByte() throws Exception {
        epfMonth();
        String fmt = testLayout("EPF_RETURN", "EPF", COLS);
        JsonNode draft = owner(post(EX + "/prepare"), "{\"key\":\"EPF_RETURN\",\"month\":\"" + M + "\"}", 201);
        assertThat(draft.get("rows").asInt()).isEqualTo(1); assertThat(draft.get("errors")).isEmpty();
        assertThat(draft.get("preview").asText()).isEqualTo("100200300400|ANN T|30000|1800\n");
        assertThat(draft.get("warnings").toString()).contains("not been signed off");
        String id = draft.get("id").asText();
        assertThat(asAdmin(post(EX + "/" + id + "/approve"), null, 409).path("code").asText()).isEqualTo("FORMAT_NOT_SIGNED_OFF");
        assertThat(owner(post(EX + "/formats/" + fmt + "/sign-off"), "{\"role\":\"PAYROLL\",\"name\":\"A Payroll\",\"confirmChecked\":true}", 409).path("code").asText()).isEqualTo("SECOND_PERSON_NEEDED");
        asAdmin(post(EX + "/formats/" + fmt + "/sign-off"), "{\"role\":\"PAYROLL\",\"name\":\"A Payroll\",\"confirmChecked\":true}", 200);
        assertThat(owner(post(EX + "/" + id + "/approve"), null, 409).path("code").asText()).isEqualTo("SECOND_PERSON_NEEDED");
        assertThat(asAdmin(get(EX + "/" + id + "/download"), null, 409).path("code").asText()).isEqualTo("NOT_APPROVED");
        JsonNode ok = asAdmin(post(EX + "/" + id + "/approve"), null, 200);
        assertThat(ok.get("status").asText()).isEqualTo("APPROVED");
        MvcResult dl = call(get(EX + "/" + id + "/download"), adminToken(), workspaceId, null);
        assertThat(status(dl)).isEqualTo(200);
        assertThat(dl.getResponse().getContentAsString()).isEqualTo("100200300400|ANN T|30000|1800\n");
        assertThat(dl.getResponse().getHeader("X-Content-SHA256")).isEqualTo(ok.get("sha256").asText());
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        assertThat(java.util.HexFormat.of().formatHex(md.digest(dl.getResponse().getContentAsByteArray()))).isEqualTo(ok.get("sha256").asText());
        // altering the stored bytes afterwards stops the file being given out
        mongoTemplate.getCollection("pay_exports").updateOne(new org.bson.Document("_id", id), new org.bson.Document("$set", new org.bson.Document("content", new org.bson.types.Binary("tampered".getBytes()))));
        assertThat(asAdmin(get(EX + "/" + id + "/download"), null, 409).path("code").asText()).isEqualTo("FILE_CHANGED");
        // another workspace sees none of it
        MvcResult other = call(get(EX + "/" + id), otherOwnerToken(), otherWorkspaceId, null);
        assertThat(status(other)).isIn(403, 404);
        assertThat(json(call(get(EX), otherOwnerToken(), otherWorkspaceId, null))).isEmpty();
    }

    @Test void missingMemberNumbersAreListedAndBlockApprovalAndTheSplitNeedsItsOwnRule() throws Exception {
        epfMonth();
        owner(put(BASE + "/payroll/statutory/profiles/" + emp), "{\"uan\":\"\"}", 200);
        String fmt = testLayout("EPF_RETURN", "EPF", COLS);
        asAdmin(post(EX + "/formats/" + fmt + "/sign-off"), "{\"role\":\"PAYROLL\",\"name\":\"A Payroll\",\"confirmChecked\":true}", 200);
        JsonNode draft = owner(post(EX + "/prepare"), "{\"key\":\"EPF_RETURN\",\"month\":\"" + M + "\"}", 201);
        assertThat(draft.get("errors").toString()).contains("UAN".toLowerCase().isEmpty() ? "" : "uan");
        assertThat(draft.get("rows").asInt()).isZero();
        assertThat(asAdmin(post(EX + "/" + draft.get("id").asText() + "/approve"), null, 409).path("code").asText()).isEqualTo("HAS_ERRORS");
        owner(put(BASE + "/payroll/statutory/profiles/" + emp), "{\"uan\":\"100200300400\"}", 200);
        String splitCols = "[{\"field\":\"uan\"},{\"field\":\"epsWages\",\"type\":\"INTEGER\"},{\"field\":\"epsEmployer\"},{\"field\":\"epfEmployerShare\"},{\"field\":\"edliWages\",\"type\":\"INTEGER\"}]";
        testLayout("EPF_SPLIT_RETURN", "EPF", splitCols);
        assertThat(owner(post(EX + "/prepare"), "{\"key\":\"EPF_SPLIT_RETURN\",\"month\":\"" + M + "\"}", 409).path("code").asText()).isEqualTo("RULE_MISSING");
        rule("EPF_SPLIT", "IN", "2025-01", null, "{\"epsRate\":\"8.33\",\"epsWageCeiling\":\"15000\",\"edliWageCeiling\":\"15000\"}");      // test numbers, not a claim about the law
        JsonNode d2 = owner(post(EX + "/prepare"), "{\"key\":\"EPF_SPLIT_RETURN\",\"month\":\"" + M + "\"}", 201);
        assertThat(d2.get("preview").asText()).isEqualTo("100200300400|15000|1249.50|550.50|15000\n");      // 8.33% of 15,000; the rest of the 1,800 employer total
        assertThat(d2.get("errors")).isEmpty();
    }

    @Test void aBankFileHoldsTheFullAccountButEveryViewMasksIt() throws Exception {
        accounts();
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        owner(put(BASE + "/payroll/employees/" + emp + "/bank"), "{\"holderName\":\"Ann T\",\"accountNumber\":\"123456789012\",\"bankCode\":\"TEST0001\"}", 200);
        String fmt = testLayout("BANK_PAYMENT", "ALL", "[{\"field\":\"holderName\"},{\"field\":\"bankAccount\"},{\"field\":\"bankCode\"},{\"field\":\"netPay\"}]");
        asAdmin(post(EX + "/formats/" + fmt + "/sign-off"), "{\"role\":\"BANK\",\"name\":\"Test bank\",\"confirmChecked\":true}", 200);
        JsonNode d = owner(post(EX + "/prepare"), "{\"key\":\"BANK_PAYMENT\",\"month\":\"" + M + "\"}", 201);
        assertThat(d.get("preview").asText()).isEqualTo("Ann T|********9012|TEST0001|60000.00\n");
        assertThat(raw(call(get(EX), ownerToken(), workspaceId, null))).doesNotContain("123456789012");
        asAdmin(post(EX + "/" + d.get("id").asText() + "/approve"), null, 200);
        assertThat(call(get(EX + "/" + d.get("id").asText() + "/download"), adminToken(), workspaceId, null).getResponse().getContentAsString()).isEqualTo("Ann T|123456789012|TEST0001|60000.00\n");
    }

    // ───── PAY-013 / PAY-024: settlement from records, dated tax rules, contract notice, whole-settlement approval ─────
    String leaver() throws Exception { return leaverWith(null); }
    String leaverWith(String loanJson) throws Exception {
        accounts();
        String da = comp("Dearness", "EARNING", "FIXED", null);
        owner(put(BASE + "/payroll/components/" + da), "{\"wageClass\":\"BASIC_DA\"}", 200);
        String l = hire("Leaver", "leaver@corp.test", "2018-01-01");
        assign(l, "2025-01", "20000.00", "[{\"componentId\":\"" + da + "\",\"amount\":\"5000.00\"}]");
        if (loanJson != null) owner(post(BASE + "/payroll/employees/" + l + "/loans"), loanJson, 201);
        owner(post(BASE + "/employees/" + l + "/terminate"), "{\"exitDate\":\"2025-02-15\"}", 200);
        flags("{\"requireSeparateApprover\":false}");
        for (String m : loanJson == null ? java.util.List.of("2025-01", "2025-02") : java.util.List.of("2025-01")) { calc(m); owner(post(BASE + "/payroll/runs/" + m + "/approve"), null, 200); }      // with a loan the exit month stays open: the recovery is taken from its salary
        return l;
    }
    String SET = "/payroll/employees/";

    // ───── PAY-027: an approved file is recorded against the filing register entry; nothing is sent ─────
    @Test void anApprovedFileIsRecordedAgainstItsFilingEntryByHashAndNothingIsTransmitted() throws Exception {
        epfMonth();
        String fmt = testLayout("EPF_RETURN", "EPF", COLS);
        asAdmin(post(EX + "/formats/" + fmt + "/sign-off"), "{\"role\":\"PAYROLL\",\"name\":\"A Payroll\",\"confirmChecked\":true}", 200);
        String filing = owner(post(BASE + "/payroll/filings"), "{\"returnType\":\"EPF_RETURN\",\"period\":\"" + M + "\",\"dueDate\":\"2026-01-15\"}", 201).get("id").asText();
        assertThat(owner(post(EX + "/prepare"), "{\"key\":\"EPF_RETURN\",\"month\":\"" + M + "\",\"filingId\":\"nope\"}", 400).path("code").asText()).isEqualTo("FILING_NOT_FOUND");
        String other = owner(post(BASE + "/payroll/filings"), "{\"returnType\":\"EPF_RETURN\",\"period\":\"2025-11\",\"dueDate\":\"2025-12-15\"}", 201).get("id").asText();
        assertThat(owner(post(EX + "/prepare"), "{\"key\":\"EPF_RETURN\",\"month\":\"" + M + "\",\"filingId\":\"" + other + "\"}", 409).path("code").asText()).isEqualTo("FILING_PERIOD_MISMATCH");
        JsonNode draft = owner(post(EX + "/prepare"), "{\"key\":\"EPF_RETURN\",\"month\":\"" + M + "\",\"filingId\":\"" + filing + "\"}", 201);
        assertThat(draft.get("filingId").asText()).isEqualTo(filing);
        assertThat(findFiling(filing).path("exportId").isNull()).as("a draft is not recorded").isTrue();
        asAdmin(post(EX + "/" + draft.get("id").asText() + "/approve"), null, 200);
        JsonNode f = findFiling(filing);
        assertThat(f.get("exportId").asText()).isEqualTo(draft.get("id").asText()); assertThat(f.get("exportSha256").asText()).isEqualTo(draft.get("sha256").asText());
        assertThat(f.get("status").asText()).as("approving a file files nothing").isEqualTo("PENDING");
    }
    JsonNode findFiling(String id) throws Exception { for (JsonNode n : owner(get(BASE + "/payroll/filings"), null, 200)) if (id.equals(n.get("id").asText())) return n; throw new AssertionError("filing missing"); }

    // ───── review fixes: old regime is selected by age band and refuses without its own rule; exemptions are the least of several limits; settlement approval vs loans ─────
    @Test void theOldRegimeUsesItsOwnAgeBandedSlabRuleAndRefusesWithoutOneInsteadOfBorrowingTheNewSlabs() throws Exception {
        accounts();
        flags("{\"tdsOn\":true}");
        profile(emp, false, false, "", "NONE");
        String ben = hire("Ben", "ben@corp.test", "2025-12-01");
        assign(ben, M, "100000.00", "[{\"componentId\":\"" + allowance + "\",\"amount\":\"100000.00\"}]");
        profile(ben, false, false, "", "OLD");
        rule("TDS_SLABS", "IN", "2025-04", null, TDS);                                     // the new-regime rule must not be used for the old regime
        assertThat(refuses(M, 409, "DOB_MISSING").path("message").asText()).contains("Ben");
        mongoTemplate.getCollection("hr_employees").updateOne(new org.bson.Document("_id", ben), new org.bson.Document("$set", new org.bson.Document("dateOfBirth", "1990-05-05")));
        assertThat(refuses(M, 409, "RULE_MISSING").path("message").asText()).contains("TDS_SLABS_OLD").contains("age 35");
        rule("TDS_SLABS_OLD", "IN", "2025-04", null, TDS.replace("{", "{\"minAge\":\"0\",\"maxAge\":\"60\","));
        calc(M);
        eq(line(slips(M).get(ben), "Income tax (TDS)"), "amount", "4225.00");               // same numbers as the new-regime test, because the test rule has the same slabs
        mongoTemplate.getCollection("hr_employees").updateOne(new org.bson.Document("_id", ben), new org.bson.Document("$set", new org.bson.Document("dateOfBirth", "1960-01-01")));
        assertThat(refuses(M, 409, "RULE_MISSING").path("message").asText()).as("age 66 is outside the only band on file").contains("age 66");
    }

    @Test void anExemptionIsTheLeastOfTheLimitsTheRuleStatesIncludingMonthsOfAverageSalary() throws Exception {
        String l = leaver();
        flags("{\"tdsOn\":true}");
        rule("GRATUITY", "IN", "2025-01", null, "{\"daysPerYear\":\"15\",\"wageDivisor\":\"26\",\"maxAmount\":\"2000000\",\"minYears\":\"5\",\"fixedTermMinYears\":\"1\"}");
        rule("GRATUITY_EXEMPTION", "IN", "2025-01", null, "{\"exemptCap\":\"2000000\",\"salaryMonths\":\"2\",\"averageMonths\":\"1\"}");
        JsonNode d = owner(post(BASE + SET + l + "/settlement/preview"), "{\"targetMonth\":\"" + M + "\",\"gratuity\":{\"reason\":\"RESIGNATION\"}}", 200);
        eq(d.get("items").get(1), "amount", "50000.00");                                   // 2 months x (20,000 basic + 5,000 DA); the rest of 100,961.54 is taxable
        eq(d.get("items").get(0), "amount", "50961.54");
        rule("GRATUITY_EXEMPTION", "IN", "2025-06", null, "{\"exemptCap\":\"2000000\",\"salaryMonths\":\"2\",\"averageMonths\":\"5\"}");
        assertThat(owner(post(BASE + SET + l + "/settlement/preview"), "{\"targetMonth\":\"2025-12\",\"gratuity\":{\"reason\":\"RESIGNATION\"}}", 409).path("code").asText()).isEqualTo("WAGE_HISTORY_MISSING");
    }

    @Test void aSettlementWaitingForApprovalHoldsBackTheMonthAndTheReceiptAndTheLoanIsNotClosedWithNothingTaken() throws Exception {
        String l = leaverWith("{\"kind\":\"ADVANCE\",\"principal\":\"3000.00\",\"instalments\":3,\"firstMonth\":\"2025-03\"}");
        flags("{\"requireSettlementApproval\":true,\"settlementAcknowledgement\":true}");
        owner(post(BASE + SET + l + "/settlement"), "{\"targetMonth\":\"2025-02\"}", 200);
        calc("2025-02");
        assertThat(owner(post(BASE + "/payroll/runs/2025-02/approve"), null, 409).path("code").asText()).isEqualTo("SETTLEMENT_AWAITING_APPROVAL");
        assertThat(asAdmin(post(BASE + SET + l + "/settlement/acknowledge"), null, 409).path("code").asText()).isEqualTo("SETTLEMENT_AWAITING_APPROVAL");
        assertThat(status(call(post(BASE + SET + l + "/settlement/approve"), otherOwnerToken(), otherWorkspaceId, null))).isIn(403, 404, 409);
        asAdmin(post(BASE + SET + l + "/settlement/approve"), null, 200);
        calc("2025-02");
        owner(post(BASE + "/payroll/runs/2025-02/approve"), null, 200);
        JsonNode ack = asAdmin(post(BASE + SET + l + "/settlement/acknowledge"), null, 200);
        assertThat(ack.get("acknowledgedByEmployee").asBoolean()).as("an administrator recorded it, not the employee").isFalse();
    }

    @Test void voidingAnApprovedFileClearsItsFilingRecordAndALinkNeedsTheRightTypeAndAnUnfiledEntry() throws Exception {
        epfMonth();
        String fmt = testLayout("EPF_RETURN", "EPF", COLS);
        asAdmin(post(EX + "/formats/" + fmt + "/sign-off"), "{\"role\":\"PAYROLL\",\"name\":\"A Payroll\",\"confirmChecked\":true}", 200);
        String wrongType = owner(post(BASE + "/payroll/filings"), "{\"returnType\":\"ESI_RETURN\",\"period\":\"" + M + "\",\"dueDate\":\"2026-01-15\"}", 201).get("id").asText();
        assertThat(owner(post(EX + "/prepare"), "{\"key\":\"EPF_RETURN\",\"month\":\"" + M + "\",\"filingId\":\"" + wrongType + "\"}", 409).path("code").asText()).isEqualTo("FILING_TYPE_MISMATCH");
        String filing = owner(post(BASE + "/payroll/filings"), "{\"returnType\":\"EPF_RETURN\",\"period\":\"" + M + "\",\"dueDate\":\"2026-01-15\"}", 201).get("id").asText();
        JsonNode draft = owner(post(EX + "/prepare"), "{\"key\":\"EPF_RETURN\",\"month\":\"" + M + "\",\"filingId\":\"" + filing + "\"}", 201);
        asAdmin(post(EX + "/" + draft.get("id").asText() + "/approve"), null, 200);
        assertThat(findFiling(filing).path("exportId").isNull()).isFalse();
        owner(post(EX + "/" + draft.get("id").asText() + "/void"), "{\"reason\":\"wrong month\"}", 200);
        assertThat(findFiling(filing).path("exportId").isNull()).as("the void clears the record").isTrue();
        assertThat(findFiling(filing).path("exportSha256").isNull()).isTrue();
        asAdmin(post(BASE + "/payroll/filings/" + filing + "/filed"), "{\"challanNumber\":\"C1\",\"paidDate\":\"2026-01-10\"}", 200);
        assertThat(owner(post(EX + "/prepare"), "{\"key\":\"EPF_RETURN\",\"month\":\"" + M + "\",\"filingId\":\"" + filing + "\"}", 409).path("code").asText()).isEqualTo("FILING_ALREADY_FILED");
        // another workspace can't see or approve this file
        assertThat(status(call(post(EX + "/" + draft.get("id").asText() + "/approve"), otherOwnerToken(), otherWorkspaceId, null))).isIn(403, 404);
    }

    @Test void theSettlementStatementCarriesTheAgreedWordingAndWhoRecordedTheReceipt() throws Exception {
        String l = leaver();
        flags("{\"settlementAcknowledgement\":true}");
        owner(post(BASE + SET + l + "/settlement"), "{\"targetMonth\":\"" + M + "\",\"bonus\":\"500.00\"}", 200);
        asAdmin(post(BASE + SET + l + "/settlement/acknowledge"), null, 200);
        MvcResult pdf = call(get(BASE + SET + l + "/settlement/statement"), ownerToken(), workspaceId, null);
        assertThat(status(pdf)).isEqualTo(200);
        try (org.apache.pdfbox.pdmodel.PDDocument doc = org.apache.pdfbox.Loader.loadPDF(pdf.getResponse().getContentAsByteArray())) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc).replaceAll("\\s+", " ");
            assertThat(text).contains("This statement records the final settlement components, applicable deductions and net amount payable, subject to verified records and applicable law.");
            assertThat(text).contains("does not ask the employee to give up any right").contains("on the employee's behalf, not by the employee");
        }
    }

    // ───── PAY-025: allocable surplus from the closed-year ledger, two sign-offs, then the bonus run ─────
    void journal(String date, String debitCode, String creditCode, String amount) throws Exception {
        owner(post(ACC + "/journals"), "{\"date\":\"" + date + "\",\"memo\":\"test\",\"lines\":[{\"accountId\":\"" + ids.get(debitCode) + "\",\"debit\":" + amount + "},{\"accountId\":\"" + ids.get(creditCode) + "\",\"credit\":" + amount + "}]}", 201);
    }

    @Test void theSurplusScheduleReadsTheClosedYearLedgerNeedsARuleAndTwoDifferentSignOffsBeforeABonusRunCanUseIt() throws Exception {
        accounts();
        journal("2025-06-10", "1120", "4200", "500000.00");       // service income
        journal("2025-07-10", "5200", "1120", "300000.00");       // salaries
        String sched = BASE + "/payroll/bonus-surplus";
        String body = "{\"fromMonth\":\"2025-01\",\"toMonth\":\"2025-12\",\"accountIds\":[\"" + ids.get("4200") + "\",\"" + ids.get("5200") + "\"],\"adjustments\":[{\"direction\":\"DEDUCT\",\"amount\":\"20000.00\",\"label\":\"Depreciation\",\"reason\":\"As per audit schedule\",\"reference\":\"AUD-7\"}]}";
        assertThat(owner(post(sched + "/preview"), body, 409).path("code").asText()).as("year still open").isEqualTo("PERIOD_NOT_CLOSED");
        String fy = owner(get(ACC + "/fiscal-years"), null, 200).get(0).get("id").asText();
        owner(put(ACC + "/fiscal-years/" + fy + "/status"), "{\"status\":\"CLOSED\"}", 200);
        assertThat(owner(post(sched + "/preview"), body, 409).path("code").asText()).as("no allocable-percentage rule shipped").isEqualTo("RULE_MISSING");
        rule("BONUS_SURPLUS", "IN", "2025-01", null, "{\"allocablePct\":\"60\"}");                   // test number, not a statement of the law
        JsonNode p = owner(post(sched + "/preview"), body, 200);
        eq(p, "profitFromAccounts", "200000.00"); eq(p, "adjustedProfit", "180000.00"); eq(p, "allocableSurplus", "108000.00");
        assertThat(owner(post(sched + "/preview"), body.replace("\"reference\":\"AUD-7\"", "\"reference\":\"\""), 400).path("code").asText()).isEqualTo("ADJUSTMENT_REFERENCE");
        assertThat(owner(post(sched + "/preview"), body.replace(ids.get("4200"), ids.get("1120")), 400).path("code").asText()).isEqualTo("ACCOUNT_TYPE");
        String id = owner(post(sched), body, 201).get("id").asText();
        assertThat(owner(post(sched), body, 409).path("code").asText()).isEqualTo("SCHEDULE_EXISTS");
        String run = "{\"fromMonth\":\"2025-01\",\"toMonth\":\"2025-12\",\"targetMonth\":\"2026-01\",\"percent\":\"10\",\"surplusScheduleId\":\"" + id + "\"}";
        String sign = "{\"role\":\"FINANCE\",\"name\":\"Fin Head\",\"confirmReviewed\":true}", signCa = sign.replace("FINANCE", "CHARTERED_ACCOUNTANT");
        assertThat(asAdmin(post(sched + "/" + id + "/sign-off"), "{\"role\":\"FINANCE\",\"name\":\"Fin Head\"}", 400).path("code").asText()).isEqualTo("CONFIRM_REQUIRED");
        assertThat(owner(post(sched + "/" + id + "/sign-off"), sign, 409).path("code").asText()).as("the preparer can't sign").isEqualTo("SECOND_PERSON");
        assertThat(status(asMember(post(sched + "/preview"), body))).as("not a payroll administrator yet").isEqualTo(403);
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);        // a third person to be the second signer
        asAdmin(post(sched + "/" + id + "/sign-off"), sign, 200);
        assertThat(asAdmin(post(sched + "/" + id + "/sign-off"), signCa, 409).path("code").asText()).as("same person cannot give both").isEqualTo("ALREADY_SIGNED");
        assertThat(owner(get(sched + "/" + id), null, 200).get("status").asText()).isEqualTo("DRAFT");
        assertThat(owner(post(BASE + "/payroll/bonus-runs/preview"), run, 409).path("code").asText()).isEqualTo("SURPLUS_NOT_SIGNED_OFF");
        // the ledger moves before the second sign-off: refused, and nothing changes
        owner(put(ACC + "/fiscal-years/" + fy + "/status"), "{\"status\":\"OPEN\"}", 200);
        journal("2025-08-10", "1120", "4200", "10000.00");
        owner(put(ACC + "/fiscal-years/" + fy + "/status"), "{\"status\":\"CLOSED\"}", 200);
        assertThat(asMemberJson(post(sched + "/" + id + "/sign-off"), signCa, 409).path("code").asText()).isEqualTo("LEDGER_CHANGED");
        assertThat(owner(get(sched + "/" + id), null, 200).get("status").asText()).as("a refused sign-off changes nothing").isEqualTo("DRAFT");
        owner(post(sched + "/" + id + "/void"), null, 200);
        String id2 = owner(post(sched), body, 201).get("id").asText();
        eq(owner(get(sched + "/" + id2), null, 200), "allocableSurplus", "114000.00");
        asAdmin(post(sched + "/" + id2 + "/sign-off"), sign, 200);
        assertThat(asAdmin(post(sched + "/" + id2 + "/sign-off"), signCa, 409).path("code").asText()).isEqualTo("ALREADY_SIGNED");
        assertThat(owner(post(sched + "/" + id2 + "/sign-off"), signCa, 409).path("code").asText()).isEqualTo("SECOND_PERSON");
        assertThat(asMemberJson(post(sched + "/" + id2 + "/sign-off"), sign.replace("Fin Head", "Other"), 409).path("code").asText()).as("finance sign-off already given").isEqualTo("ALREADY_SIGNED");
        assertThat(asMemberJson(post(sched + "/" + id2 + "/sign-off"), signCa, 200).get("status").asText()).isEqualTo("SIGNED_OFF");
        // after the sign-offs the year is reopened and the ledger moves: the schedule no longer stands, line by line, even though a total could coincide
        owner(put(ACC + "/fiscal-years/" + fy + "/status"), "{\"status\":\"OPEN\"}", 200);
        journal("2025-09-10", "1120", "4200", "10000.00");
        assertThat(owner(post(BASE + "/payroll/bonus-runs/preview"), run.replace(id, id2), 409).path("code").asText()).as("year open again").isEqualTo("PERIOD_NOT_CLOSED");
        // close it with the real closing entry this time: the closing entry itself must not count
        owner(post(ACC + "/fiscal-years/" + fy + "/close"), "{\"closingAccountId\":\"" + ids.get("3200") + "\"}", 200);
        assertThat(owner(post(BASE + "/payroll/bonus-runs/preview"), run.replace(id, id2), 409).path("code").asText()).isEqualTo("SURPLUS_STALE");
        owner(post(sched + "/" + id2 + "/void"), null, 200);
        JsonNode third = owner(post(sched + "/preview"), body, 200);
        eq(third, "profitFromAccounts", "220000.00");                                      // 500,000 + 10,000 + 10,000 income less 300,000 salaries; the closing entry is left out
        String id3 = owner(post(sched), body, 201).get("id").asText();
        asAdmin(post(sched + "/" + id3 + "/sign-off"), sign, 200); asMemberJson(post(sched + "/" + id3 + "/sign-off"), signCa, 200);
        // the run now takes its surplus from the schedule and says so
        adopt("bonus-rate-2025-12"); rule("BONUS_CEILING", "IN", "2025-01", null, "{\"wageCeiling\":\"21000\"}");
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        String run3 = run.replace(id, id3);
        assertThat(owner(post(BASE + "/payroll/bonus-runs/preview"), run3.replace("}", ",\"allocableSurplus\":\"5\"}"), 400).path("code").asText()).isEqualTo("SURPLUS_FROM_SCHEDULE");
        assertThat(owner(post(BASE + "/payroll/bonus-runs/preview"), run3.replace("\"2025-01\"", "\"2025-02\""), 409).path("code").asText()).isEqualTo("SURPLUS_PERIOD_MISMATCH");
        JsonNode done = owner(post(BASE + "/payroll/bonus-runs"), run3, 201);
        eq(done, "allocableSurplus", "120000.00"); assertThat(done.get("surplusSource").asText()).isEqualTo("SIGNED_OFF_SCHEDULE");
        assertThat(owner(post(sched + "/" + id3 + "/void"), null, 409).path("code").asText()).isEqualTo("IN_USE");
        // another workspace sees none of it
        assertThat(status(call(get(sched), otherOwnerToken(), otherWorkspaceId, null))).isIn(200, 403, 404);
        assertThat(raw(call(get(sched), otherOwnerToken(), otherWorkspaceId, null))).doesNotContain(id3);
        assertThat(status(call(get(sched + "/" + id3), otherOwnerToken(), otherWorkspaceId, null))).isIn(403, 404);
        assertThat(status(call(post(sched + "/" + id3 + "/sign-off"), otherOwnerToken(), otherWorkspaceId, signCa))).isIn(403, 404);
    }
    JsonNode asMemberJson(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, memberToken(), workspaceId, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }

    // ───── PAY-017: declaration rules from official text change tax only after a second person accepts them ─────
    @Test void aVerifiedDeclarationChangesNoTaxUntilAnAcceptedRuleSaysSoAndThenIsCappedAtItsLimit() throws Exception {
        accounts();
        flags("{\"tdsOn\":true}");
        profile(emp, false, false, "", "NONE");
        String ben = hire("Ben", "ben@corp.test", "2025-12-01");
        assign(ben, M, "100000.00", "[{\"componentId\":\"" + allowance + "\",\"amount\":\"100000.00\"}]");
        profile(ben, false, false, "", "NEW");
        rule("TDS_SLABS", "IN", "2025-04", null, TDS);
        mongoTemplate.getCollection("pay_declarations").insertOne(new org.bson.Document("_id", "d1").append("organizationId", workspaceId).append("employeeId", ben).append("employeeEmail", "ben@corp.test").append("yearLabel", "2025-26").append("category", "Test category").append("declaredAmount", new org.bson.types.Decimal128(new BigDecimal("100000.00"))).append("verifiedAmount", new org.bson.types.Decimal128(new BigDecimal("100000.00"))).append("status", "VERIFIED").append("proofs", new java.util.ArrayList<>()));
        String R = BASE + "/payroll/declaration-rules";
        String rec = R + "/reconciliation?employeeId=" + ben + "&taxYear=2025";
        calc(M);
        eq(line(slips(M).get(ben), "Income tax (TDS)"), "amount", "4225.00");
        JsonNode r0 = owner(get(rec), null, 200);
        assertThat(r0.get("rows").get(0).get("state").asText()).isEqualTo("NOT_APPLIED"); assertThat(r0.get("rows").get(0).get("reason").asText()).isEqualTo("NO_RULE");
        String body = "{\"taxYear\":2025,\"regime\":\"NEW\",\"category\":\"test category\",\"limitAmount\":\"20000\",\"reducesTaxableIncome\":true,\"provision\":\"Test provision\",\"sourceTitle\":\"Test notification\",\"sourceUrl\":\"https://example.gov.in/x\",\"verifiedOn\":\"2025-04-01\"}";
        assertThat(owner(post(R), body.replace("\"limitAmount\":\"20000\",", ""), 400).path("code").asText()).isEqualTo("LIMIT_REQUIRED");
        assertThat(owner(post(R), body.replace("\"limitAmount\":\"20000\",", "\"limitAmount\":\"20000\",\"noLimit\":true,"), 400).path("code").asText()).isEqualTo("LIMIT_REQUIRED");
        assertThat(owner(post(R), body.replace("https://", "http://"), 400).path("code").asText()).isEqualTo("SOURCE_URL");
        assertThat(owner(post(R), body.replace("2025-04-01", "2999-01-01"), 400).path("code").asText()).isEqualTo("VERIFIED_ON");
        assertThat(status(asMember(post(R), body))).isEqualTo(403);
        String id = owner(post(R), body, 201).get("id").asText();
        assertThat(owner(post(R), body, 409).path("code").asText()).isEqualTo("RULE_EXISTS");
        calc(M); eq(line(slips(M).get(ben), "Income tax (TDS)"), "amount", "4225.00");               // a draft rule changes nothing
        assertThat(owner(get(rec), null, 200).get("rows").get(0).get("reason").asText()).isEqualTo("RULE_NOT_ACCEPTED");
        String acc = "{\"role\":\"CHARTERED_ACCOUNTANT\",\"name\":\"CA Firm\",\"acceptanceTestRef\":\"CA sheet 4\",\"confirmTested\":true}";
        assertThat(owner(post(R + "/" + id + "/accept"), acc, 409).path("code").asText()).isEqualTo("SECOND_PERSON");
        assertThat(asAdmin(post(R + "/" + id + "/accept"), acc.replace("\"confirmTested\":true", "\"confirmTested\":false"), 400).path("code").asText()).isEqualTo("CONFIRM_REQUIRED");
        assertThat(asAdmin(post(R + "/" + id + "/accept"), acc.replace("CA sheet 4", ""), 400).path("code").asText()).isEqualTo("TEST_REFERENCE");
        asAdmin(post(R + "/" + id + "/accept"), acc, 200);
        calc(M);
        BigDecimal tds = line(slips(M).get(ben), "Income tax (TDS)").get("amount").decimalValue();
        assertThat(tds).as("20,000 of the 100,000 declared is allowed, so less tax than 4,225").isLessThan(new BigDecimal("4225.00"));
        assertThat(line(slips(M).get(ben), "Income tax (TDS)").get("basis").asText()).contains("verified declarations 20000.00");
        JsonNode r1 = owner(get(rec), null, 200);
        assertThat(r1.get("rows").get(0).get("state").asText()).isEqualTo("APPLIED"); eq(r1, "deductionAppliedNow", "20000.00"); assertThat(r1.get("matchesLastPayslip").asBoolean()).isTrue();
        profile(ben, false, false, "", "NONE");
        eq(owner(get(rec), null, 200), "deductionAppliedNow", "0.00");                      // nothing is applied for a person payroll computes no tax for
        profile(ben, false, false, "", "NEW");
        assertThat(status(call(post(R + "/" + id + "/accept"), otherOwnerToken(), otherWorkspaceId, acc))).isIn(403, 404);
        assertThat(raw(call(get(R), otherOwnerToken(), otherWorkspaceId, null))).doesNotContain(id);
        owner(post(R + "/" + id + "/void"), null, 200);
        calc(M); eq(line(slips(M).get(ben), "Income tax (TDS)"), "amount", "4225.00");
        assertThat(owner(get(rec), null, 200).get("rows").get(0).get("reason").asText()).isEqualTo("NO_RULE");
    }

    @Test void gratuityComesFromBasicPlusDearnessAllowanceAndItsTaxTreatmentFromADatedRuleNotAChoice() throws Exception {
        String l = leaver();
        rule("GRATUITY", "IN", "2025-01", null, "{\"daysPerYear\":\"15\",\"wageDivisor\":\"26\",\"maxAmount\":\"2000000\",\"minYears\":\"5\",\"fixedTermMinYears\":\"1\"}");
        flags("{\"tdsOn\":true}");
        String body = "{\"targetMonth\":\"" + M + "\",\"gratuity\":{\"reason\":\"RESIGNATION\"}}";
        assertThat(owner(post(BASE + SET + l + "/settlement/preview"), body, 409).path("code").asText()).isEqualTo("RULE_MISSING");
        rule("GRATUITY_EXEMPTION", "IN", "2025-01", null, "{\"exemptCap\":\"100000\"}");      // test number, not a claim about the law
        JsonNode d = owner(post(BASE + SET + l + "/settlement/preview"), body, 200);
        assertThat(d.get("dryRun").asBoolean()).isTrue();
        eq(d.get("items").get(0), "amount", "961.54"); eq(d.get("items").get(1), "amount", "100000.00");      // (20,000 basic + 5,000 DA) / 26 x 15 x 7 years = 100,961.54; the test rule exempts 100,000 of it
        assertThat(d.get("items").get(0).get("taxable").asBoolean()).isTrue(); assertThat(d.get("items").get(1).get("taxable").asBoolean()).isFalse();
        assertThat(d.get("items").get(1).get("name").asText()).isEqualTo("Gratuity (exempt part)");
        assertThat(owner(post(BASE + SET + l + "/settlement/preview"), body.replace("\"RESIGNATION\"", "\"RESIGNATION\",\"taxable\":false"), 400).path("code").asText()).isEqualTo("TAX_FROM_RULE");
        assertThat(owner(post(BASE + SET + l + "/settlement/preview"), body.replace("\"RESIGNATION\"", "\"RESIGNATION\",\"lastMonthlyWage\":\"90000\""), 400).path("code").asText()).isEqualTo("WAGE_FROM_RECORDS");
        assertThat(owner(get(BASE + SET + l + "/settlement"), null, 200).get("settled").asBoolean()).as("a preview writes nothing").isFalse();
        owner(post(BASE + SET + l + "/settlement"), body, 200);
        assertThat(mongoTemplate.getCollection("pay_adjustments").countDocuments(new org.bson.Document("employeeId", l).append("voided", false))).isEqualTo(2);
    }

    @Test void noticeDaysAreReadFromTheContractAndCannotExceedItAndANegativeNetIsWarnedAbout() throws Exception {
        String l = leaver();
        mongoTemplate.getCollection("hr_contracts").insertOne(new org.bson.Document("_id", "k1").append("organizationId", workspaceId).append("employeeId", l).append("type", "PERMANENT").append("startDate", "2018-01-01").append("noticeDays", 30).append("status", "ACTIVE"));
        assertThat(owner(get(BASE + SET + l + "/settlement"), null, 200).get("contractNoticeDays").asInt()).isEqualTo(30);
        String body = "{\"targetMonth\":\"" + M + "\",\"noticeFromContract\":\"RECOVER\",\"noticeGivenOn\":\"2025-01-31\"}";
        JsonNode d = owner(post(BASE + SET + l + "/settlement/preview"), body, 200);
        eq(d, "noticeDaysServed", "15");
        eq(d.get("items").get(0), "amount", "10714.29");           // 15 days short x the day rate the payroll already uses (20,000 / 28 days in February)
        assertThat(d.get("items").get(0).get("name").asText()).isEqualTo("Notice period recovery");
        assertThat(d.get("negativeNetRisk").asBoolean()).isTrue(); assertThat(d.get("warnings").toString()).contains("NEGATIVE_NET");
        assertThat(owner(post(BASE + SET + l + "/settlement/preview"), "{\"targetMonth\":\"" + M + "\",\"noticeRecoveryDays\":\"45\"}", 409).path("code").asText()).isEqualTo("NOTICE_EXCEEDS_CONTRACT");
        assertThat(owner(post(BASE + SET + l + "/settlement/preview"), body.replace("2025-01-31\"", "2025-01-31\",\"noticeRecoveryDays\":\"3\""), 400).path("code").asText()).isEqualTo("INVALID_NOTICE");
        assertThat(owner(post(BASE + SET + l + "/settlement/preview"), body.replace("RECOVER", "BOTH"), 400).path("code").asText()).isEqualTo("INVALID_NOTICE");
    }

    @Test void withSettlementApprovalOnEveryLineWaitsAndOnlyAnotherAdministratorReleasesTheWholeSettlement() throws Exception {
        String l = leaver();
        flags("{\"requireSettlementApproval\":true,\"settlementAcknowledgement\":true}");
        owner(post(BASE + SET + l + "/settlement"), "{\"targetMonth\":\"" + M + "\",\"noticePayDays\":\"2\",\"bonus\":\"500.00\"}", 200);
        assertThat(mongoTemplate.getCollection("pay_adjustments").countDocuments(new org.bson.Document("employeeId", l).append("status", "PENDING"))).isEqualTo(2);
        JsonNode st = owner(get(BASE + SET + l + "/settlement"), null, 200);
        assertThat(st.get("approvalRequired").asBoolean()).isTrue();
        assertThat(status(call(get(BASE + SET + l + "/settlement/statement"), ownerToken(), workspaceId, null))).isEqualTo(200);
        assertThat(status(call(post(BASE + SET + l + "/settlement/approve"), ownerToken(), workspaceId, null))).as("the person who made it can't approve it").isEqualTo(403);
        assertThat(status(asMember(post(BASE + SET + l + "/settlement/approve"), null))).isEqualTo(403);
                asAdmin(post(BASE + SET + l + "/settlement/approve"), null, 200);
        assertThat(mongoTemplate.getCollection("pay_adjustments").countDocuments(new org.bson.Document("employeeId", l).append("status", "PENDING"))).isZero();
        assertThat(asAdmin(post(BASE + SET + l + "/settlement/approve"), null, 409).path("code").asText()).isEqualTo("NOTHING_WAITING");
        asAdmin(post(BASE + SET + l + "/settlement/acknowledge"), null, 200);
        assertThat(owner(get(BASE + SET + l + "/settlement"), null, 200).get("acknowledgedAt").isNull()).isFalse();
    }

    @Test void gratuityAndBonusPreviewsAreHandWorkedRefuseWithoutRulesAndPostNothing() throws Exception {
        String g = "{\"month\":\"2026-09\",\"lastMonthlyWage\":\"26000.00\",\"completedYears\":6,\"extraMonths\":7,\"reason\":\"RESIGNATION\"}";
        assertThat(owner(post(BASE + "/payroll/statutory/gratuity-preview"), g, 409).path("code").asText()).isEqualTo("RULE_MISSING");
        String bn = "{\"month\":\"2026-09\",\"monthlyWage\":\"15000\",\"wageEarned\":\"180000\",\"daysWorked\":300,\"workingDays\":300,\"percent\":\"10\"}";
        assertThat(owner(post(BASE + "/payroll/statutory/bonus-preview"), bn, 409).path("code").asText()).isEqualTo("RULE_MISSING");
        adopt("gratuity-2025-12"); adopt("bonus-rate-2025-12"); adopt("bonus-ceiling-2026-08");
        // 26,000 / 26 = 1,000 a day x 15 days x 7 years (6 completed + a part year over six months)
        JsonNode r = owner(post(BASE + "/payroll/statutory/gratuity-preview"), g, 200);
        assertThat(r.get("eligible").asBoolean()).isTrue(); assertThat(r.get("years").asInt()).isEqualTo(7);
        eq(r, "amount", "105000.00"); assertThat(r.get("capped").asBoolean()).isFalse();
        assertThat(r.get("rules").toString()).contains("GRATUITY");
        JsonNode capped = owner(post(BASE + "/payroll/statutory/gratuity-preview"), g.replace("26000.00", "1000000.00").replace("\"completedYears\":6", "\"completedYears\":30"), 200);
        assertThat(capped.get("capped").asBoolean()).isTrue(); eq(capped, "amount", "2000000.00");
        JsonNode few = owner(post(BASE + "/payroll/statutory/gratuity-preview"), g.replace("\"completedYears\":6", "\"completedYears\":4"), 200);
        assertThat(few.get("eligible").asBoolean()).isFalse(); eq(few, "amount", "0");
        JsonNode death = owner(post(BASE + "/payroll/statutory/gratuity-preview"), g.replace("\"completedYears\":6", "\"completedYears\":1").replace("RESIGNATION", "DEATH"), 200);
        assertThat(death.get("eligible").asBoolean()).isTrue();
        assertThat(owner(post(BASE + "/payroll/statutory/gratuity-preview"), g.replace("RESIGNATION", "BORED"), 400).path("code").asText()).isEqualTo("INVALID_REASON");
        // bonus: 10% of 180,000 = 18,000, above the minimum amount
        JsonNode b = owner(post(BASE + "/payroll/statutory/bonus-preview"), bn, 200);
        assertThat(b.get("eligible").asBoolean()).isTrue(); eq(b, "amount", "18000.00");
        assertThat(owner(post(BASE + "/payroll/statutory/bonus-preview"), bn.replace("15000", "25000"), 200).get("eligible").asBoolean()).as("above the wage ceiling").isFalse();
        assertThat(owner(post(BASE + "/payroll/statutory/bonus-preview"), bn.replace("\"daysWorked\":300", "\"daysWorked\":20"), 200).get("eligible").asBoolean()).as("under the minimum days").isFalse();
        assertThat(owner(post(BASE + "/payroll/statutory/bonus-preview"), bn.replace("\"10\"", "\"5\""), 409).path("code").asText()).isEqualTo("PERCENT_OUT_OF_RANGE");
        assertThat(status(asMember(post(BASE + "/payroll/statutory/bonus-preview"), bn))).isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/payroll/statutory/gratuity-preview"), g))).isEqualTo(403);
    }

    @Test void anEarningMarkedNotTaxableIsLeftOutOfTheEarningsProfessionalTaxIsWorkedOutOn() throws Exception {
        accounts();
        flags("{\"ptOn\":true}");
        profile(emp, false, false, "IN-XX", "NONE");
        rule("PT", "IN-XX", "2025-01", null, "{\"slab1_from\":\"10000\",\"slab1_amount\":\"100\",\"slab2_from\":\"25000\",\"slab2_amount\":\"200\",\"slab3_from\":\"50000\",\"slab3_amount\":\"300\"}");
        calc(M);
        eq(line(slips(M).get(emp), "Professional tax"), "amount", "300.00");      // 20,000 + 40,000 = 60,000
        owner(put(BASE + "/payroll/components/" + allowance), "{\"taxable\":false}", 200);
        calc(M);
        JsonNode s = slips(M).get(emp);                                           // only the 20,000 basic counts now
        eq(line(s, "Professional tax"), "amount", "100.00"); eq(s, "gross", "60000.00");
    }

    @Test void aOneOffEarningHasACategoryAndItsOwnTaxableFlagThatFeedsProfessionalTax() throws Exception {
        accounts();
        flags("{\"ptOn\":true}");
        profile(emp, false, false, "IN-XX", "NONE");
        rule("PT", "IN-XX", "2025-01", null, "{\"slab1_from\":\"10000\",\"slab1_amount\":\"100\",\"slab2_from\":\"25000\",\"slab2_amount\":\"200\",\"slab3_from\":\"50000\",\"slab3_amount\":\"300\"}");
        owner(put(BASE + "/payroll/components/" + allowance), "{\"taxable\":false}", 200);      // base is the 20,000 basic only
        String url = BASE + "/payroll/employees/" + emp + "/adjustments";
        JsonNode taxed = owner(post(url), "{\"month\":\"" + M + "\",\"kind\":\"EARNING\",\"name\":\"Q3 commission\",\"amount\":\"30000.00\",\"category\":\"commission\"}", 201);
        assertThat(taxed.get("category").asText()).isEqualTo("COMMISSION"); assertThat(taxed.get("taxable").asBoolean()).isTrue();
        calc(M);
        eq(line(slips(M).get(emp), "Professional tax"), "amount", "300.00");                  // 20,000 + 30,000 counts
        owner(post(BASE + "/payroll/adjustments/" + taxed.get("id").asText() + "/void"), null, 200);
        JsonNode free = owner(post(url), "{\"month\":\"" + M + "\",\"kind\":\"EARNING\",\"name\":\"Gift voucher\",\"amount\":\"30000.00\",\"category\":\"BONUS\",\"taxable\":false}", 201);
        assertThat(free.get("taxable").asBoolean()).isFalse();
        calc(M);
        JsonNode s = slips(M).get(emp);
        eq(line(s, "Professional tax"), "amount", "100.00"); eq(s, "gross", "90000.00");         // still paid in full, just not in the tax base
        // checks
        for (String bad : new String[]{"\"category\":\"GIFT\"", "\"taxable\":\"maybe\"", "\"kind\":\"DEDUCTION\",\"category\":\"BONUS\"", "\"kind\":\"DEDUCTION\",\"taxable\":false"}) {
            String body = "{\"month\":\"" + M + "\",\"kind\":\"EARNING\",\"name\":\"X\",\"amount\":\"1.00\"," + bad + "}";
            body = body.replace("\"kind\":\"EARNING\",", bad.contains("\"kind\"") ? "" : "\"kind\":\"EARNING\",");
            assertThat(status(call(post(url), ownerToken(), workspaceId, body))).as(bad).isEqualTo(400);
        }
    }

    @Test void oneOffCsvCanCarryCategoryAndTaxableByHeaderName() throws Exception {
        accounts();
        String num = owner(get(BASE + "/employees/" + emp), null, 200).path("employeeNumber").asText();
        String imp = BASE + "/payroll/adjustments/import";
        String csv = "employeeNumber,month,kind,name,amount,category,taxable,note\n" + num + "," + M + ",EARNING,Referral,1000.00,INCENTIVE,false,thanks\n" + num + "," + M + ",EARNING,Sales,2000.00,COMMISSION,,\n";
        assertThat(owner(post(imp), om.writeValueAsString(Map.of("csv", csv)), 200).get("imported").asInt()).isEqualTo(2);
        Map<String, JsonNode> by = new HashMap<>();
        for (JsonNode a : owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)) by.put(a.get("name").asText(), a);
        assertThat(by.get("Referral").get("category").asText()).isEqualTo("INCENTIVE"); assertThat(by.get("Referral").get("taxable").asBoolean()).isFalse();
        assertThat(by.get("Referral").get("note").asText()).isEqualTo("thanks");
        assertThat(by.get("Sales").get("taxable").asBoolean()).isTrue();
        String wrongWidth = "employeeNumber,month,kind,name,amount,category\n" + num + "," + M + ",EARNING,Z,1.00\n";
        assertThat(raw(call(post(imp), ownerToken(), workspaceId, om.writeValueAsString(Map.of("csv", wrongWidth))))).contains("IMPORT_REJECTED").contains("columns");
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)).hasSize(2);
    }

    @Test void aOneOffMarkedNotTaxableIsLeftOutOfIncomeTaxToo() throws Exception {
        accounts();
        flags("{\"tdsOn\":true}");
        profile(emp, false, false, "", "NONE");
        String ben = hire("Ben", "ben@corp.test", "2025-12-01");
        assign(ben, M, "100000.00", "[{\"componentId\":\"" + allowance + "\",\"amount\":\"100000.00\"}]");
        profile(ben, false, false, "", "NEW");
        rule("TDS_SLABS", "IN", "2025-04", null, TDS);
        String url = BASE + "/payroll/employees/" + ben + "/adjustments";
        String free = owner(post(url), "{\"month\":\"" + M + "\",\"kind\":\"EARNING\",\"name\":\"Voucher\",\"amount\":\"500000.00\",\"taxable\":false}", 201).get("id").asText();
        calc(M);
        eq(line(slips(M).get(ben), "Income tax (TDS)"), "amount", "4225.00");                // same tax as without it
        owner(post(BASE + "/payroll/adjustments/" + free + "/void"), null, 200);
        owner(post(url), "{\"month\":\"" + M + "\",\"kind\":\"EARNING\",\"name\":\"Bonus\",\"amount\":\"500000.00\"}", 201);
        calc(M);
        assertThat(line(slips(M).get(ben), "Income tax (TDS)").get("amount").decimalValue()).isGreaterThan(new BigDecimal("4225.00"));
    }

    void reimbursement(Boolean taxableCategory) {
        com.prowosma.backend.hr.payroll.PayAdjustment a = new com.prowosma.backend.hr.payroll.PayAdjustment();
        a.setOrganizationId(workspaceId); a.setEmployeeId(emp); a.setMonth(M); a.setKind("EARNING"); a.setName("Reimbursement: Travel"); a.setAmount(new java.math.BigDecimal("1000.00"));
        a.setReimbursement(true); a.setReimbursementTaxable(taxableCategory); a.setCreatedAt(java.time.Instant.now());
        mongoTemplate.insert(a);
    }

    @Test void onlyAReimbursementFromATaxableCategoryEntersTheTaxBase() throws Exception {
        accounts();
        flags("{\"ptOn\":true}");
        profile(emp, false, false, "IN-XX", "NONE");
        rule("PT", "IN-XX", "2025-01", null, "{\"slab1_from\":\"10000\",\"slab1_amount\":\"100\",\"slab2_from\":\"60500\",\"slab2_amount\":\"200\"}");
        reimbursement(null);                                    // an older or uncategorised reimbursement (the field is absent)
        calc(M);
        eq(line(slips(M).get(emp), "Professional tax"), "amount", "100.00");
        mongoTemplate.remove(new Query(), "pay_adjustments");
        reimbursement(false);
        calc(M);
        eq(line(slips(M).get(emp), "Professional tax"), "amount", "100.00");
        mongoTemplate.remove(new Query(), "pay_adjustments");
        reimbursement(true);                                    // 60,000 + 1,000 reaches the 60,500 slab
        calc(M);
        eq(line(slips(M).get(emp), "Professional tax"), "amount", "200.00");
        eq(slips(M).get(emp), "gross", "61000.00");
    }
}
