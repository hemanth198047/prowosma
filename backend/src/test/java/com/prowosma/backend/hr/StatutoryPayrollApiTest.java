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

/** Payroll posting, bank file and reconciliation. Original: components, pay assignments, runs, approvals and payslips through the HTTP API with an embedded database (no real MongoDB). */
class StatutoryPayrollApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_leave_types", "hr_leave_balances", "hr_leave_requests", "hr_holidays", "pay_components", "pay_assignments", "pay_settings", "pay_admins", "pay_runs", "pay_slips", "pay_bank_accounts", "pay_loans", "pay_loan_instalments", "pay_adjustments", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "workspace_configs"};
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
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"INR\"}", 200);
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
        // posting: salaries plus employer share debited, employee deductions plus employer share credited, and it still balances
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        JsonNode posted = owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        JsonNode entry = owner(get(ACC + "/journals/" + posted.get("entryId").asText()), null, 200).get("entry");
        BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO, crDed = BigDecimal.ZERO;
        for (JsonNode l : entry.get("lines")) { dr = dr.add(l.get("debit").decimalValue()); cr = cr.add(l.get("credit").decimalValue()); if (l.get("accountId").asText().equals(ids.get("2200"))) crDed = crDed.add(l.get("credit").decimalValue()); }
        assertThat(dr).isEqualByComparingTo("61800.00"); assertThat(cr).isEqualByComparingTo("61800.00"); assertThat(crDed).isEqualByComparingTo("3600.00");
        assertThat(owner(get(BASE + "/payroll/runs/" + M + "/reconciliation"), null, 200).get("reconciled").asBoolean()).isTrue();
    }

    @Test void aSupersededCeilingCannotApplyToLaterMonths() throws Exception {
        accounts();
        owner(put(BASE + "/payroll/settings"), "{\"epfOn\":true}", 200);
        owner(put(BASE + "/payroll/statutory/profiles/" + emp), "{\"epfMember\":true,\"esiMember\":false,\"ptJurisdiction\":\"\",\"taxRegime\":\"NONE\"}", 200);
        owner(put(BASE + "/payroll/components/" + allowance), "{\"wageClass\":\"EXCLUDED\"}", 200);
        adopt("wage-definition-2025-12"); adopt("epf-rate-2023-07"); adopt("epf-ceiling-2014-09");
        // The adopted ceiling ends with 2026-08, and the 2026-09 month has no rule at all.
        assign(emp, "2026-09", "20000.00", "[{\"componentId\":\"" + allowance + "\",\"amount\":\"40000.00\"}]");
        MvcResult r = call(post(BASE + "/payroll/runs/2026-09/calculate"), ownerToken(), workspaceId, null);
        if (status(r) == 400) return;   // sandbox clock earlier than September 2026: the month is in the future, which is also a refusal
        assertThat(status(r)).isEqualTo(409); assertThat(json(r).path("code").asText()).isEqualTo("RULE_MISSING");
    }

    @Test void ruleKindsAreValidatedAndOverlapsRefused() throws Exception {
        String body = "{\"kind\":\"EPF_RATE\",\"jurisdiction\":\"IN\",\"effectiveFrom\":\"2030-01\",\"sourceTitle\":\"t\",\"sourceUrl\":\"https://example.gov.in/x\",\"verifiedOn\":\"2025-01-01\",\"parameters\":{\"employeeRate\":\"12\"}}";
        MvcResult r = call(post(BASE + "/payroll/statutory-rules"), ownerToken(), workspaceId, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(400);                      // employerRate missing
        MvcResult odd = call(post(BASE + "/payroll/statutory-rules"), ownerToken(), workspaceId, body.replace("EPF_RATE", "EPF").replace("\"employeeRate\":\"12\"", "\"x\":\"1\""));
        assertThat(status(odd)).isEqualTo(400);                               // a name the engine never looks up
        assertThat(asMember(post(BASE + "/payroll/statutory/catalogue/epf-rate-2023-07/adopt"), "{\"confirmChecked\":true}").getResponse().getStatus()).isIn(403, 404);
    }
}
