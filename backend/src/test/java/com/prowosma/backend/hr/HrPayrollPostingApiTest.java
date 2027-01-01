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
class HrPayrollPostingApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_benefit_plans", "hr_benefit_enrolments", "hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_leave_types", "hr_leave_balances", "hr_leave_requests", "hr_holidays", "pay_components", "pay_assignments", "pay_settings", "pay_admins", "pay_runs", "pay_slips", "pay_bank_accounts", "pay_loans", "pay_loan_instalments", "pay_adjustments", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "workspace_configs"};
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

    static final String ACC = "/api/accounting";
    Map<String, String> ids = new HashMap<>();
    String a1, a2;

    void bank(String emp, String acct) throws Exception {
        owner(put(BASE + "/payroll/employees/" + emp + "/bank"), "{\"holderName\":\"Holder Name\",\"accountNumber\":\"" + acct + "\",\"bankCode\":\"BNK0001\"}", 200);
    }
    void accounts() throws Exception {
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2025\",\"startDate\":\"2025-01-01\",\"endDate\":\"2025-12-31\"}", 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        owner(put(BASE + "/payroll/settings"), "{\"expenseAccountId\":\"" + ids.get("5200") + "\",\"netPayableAccountId\":\"" + ids.get("2300") + "\",\"deductionsPayableAccountId\":\"" + ids.get("2200") + "\"}", 200);
    }
    void approvedRun() throws Exception {
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        calc(M);
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
    }

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        mongoTemplate.remove(new Query(), "pay_loan_changes");
        ids.clear();
        me = hire("Me", memberEmail, "2020-01-05");
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"INR\",\"requireExceptionApproval\":false}", 200);
        hra = comp("HRA", "EARNING", "PERCENT_OF_BASIC", "40"); transport = comp("Transport", "EARNING", "FIXED", null);
        pf = comp("Retirement fund", "DEDUCTION", "PERCENT_OF_BASIC", "12"); ins = comp("Insurance", "DEDUCTION", "FIXED", null); welfare = comp("Welfare", "DEDUCTION", "PERCENT_OF_GROSS", "1");
        a1 = hire("Ann", "ann@corp.test", "2020-01-05"); a2 = hire("Bob", "bob@corp.test", "2020-01-05");
        assign(a1, M, "31000.00", standardItems());       // gross 44,950.00, deductions 4,669.50, net 40,280.50
        assign(a2, M, "20000.00", "[]");                  // gross, net 20,000.00
    }

    @Test void postingWritesOneBalancedPayrollJournalAndReconciles() throws Exception {
        accounts(); approvedRun();
        JsonNode posted = owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        assertThat(posted.get("status").asText()).isEqualTo("POSTED"); assertThat(posted.get("postedDate").asText()).isEqualTo("2025-03-31");
        JsonNode entry = owner(get(ACC + "/journals/" + posted.get("entryId").asText()), null, 200).get("entry");
        assertThat(entry.get("kind").asText()).isEqualTo("PAYROLL");
        // gross 64,950.00 = net 60,280.50 + deductions 4,669.50
        BigDecimal dr = BigDecimal.ZERO, crNet = BigDecimal.ZERO, crDed = BigDecimal.ZERO;
        for (JsonNode l : entry.get("lines")) {
            dr = dr.add(l.get("debit").decimalValue());
            if (l.get("accountId").asText().equals(ids.get("2300"))) crNet = crNet.add(l.get("credit").decimalValue());
            if (l.get("accountId").asText().equals(ids.get("2200"))) crDed = crDed.add(l.get("credit").decimalValue());
        }
        assertThat(dr).isEqualByComparingTo("64950.00"); assertThat(crNet).isEqualByComparingTo("60280.50"); assertThat(crDed).isEqualByComparingTo("4669.50");
        JsonNode rec = owner(get(BASE + "/payroll/runs/" + M + "/reconciliation"), null, 200);
        assertThat(rec.get("reconciled").asBoolean()).isTrue(); eq(rec, "journalNetPayable", "60280.50"); eq(rec, "payslipNet", "60280.50");
        // asking again returns the same entry, not a second one
        assertThat(owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200).get("entryId").asText()).isEqualTo(posted.get("entryId").asText());
        assertThat(mongoTemplate.getCollection("acc_journal_entries").countDocuments(new org.bson.Document("kind", "PAYROLL"))).isEqualTo(1);
        // the entry can't be reversed by hand, and the run is now frozen
        assertThat(raw(call(post(ACC + "/journals/" + posted.get("entryId").asText() + "/reverse"), ownerToken(), workspaceId, "{\"date\":\"2025-04-01\",\"memo\":\"x\"}"))).contains("PAYROLL_ENTRY");
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/calculate"), ownerToken(), workspaceId, null))).contains("RUN_APPROVED");
        assertThat(raw(call(post(BASE + "/payroll/employees/" + a1 + "/assignments"), ownerToken(), workspaceId, "{\"effectiveMonth\":\"" + M + "\",\"monthlyBasic\":\"1.00\"}"))).contains("PAYROLL_LOCKED");
    }

    @Test void postingIsRefusedUntilItIsSafe() throws Exception {
        calc(M);
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/post"), ownerToken(), workspaceId, null))).contains("NOT_APPROVED");
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/post"), ownerToken(), workspaceId, null))).contains("ACCOUNTS_MISSING");
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        owner(put(BASE + "/payroll/settings"), "{\"expenseAccountId\":\"" + ids.get("1120") + "\"}", 400);          // an asset isn't an expense
        owner(put(BASE + "/payroll/settings"), "{\"netPayableAccountId\":\"" + ids.get("2000") + "\"}", 400);       // a group account
        owner(put(BASE + "/payroll/settings"), "{\"netPayableAccountId\":\"nope\"}", 400);
        owner(put(BASE + "/payroll/settings"), "{\"expenseAccountId\":\"" + ids.get("5200") + "\",\"netPayableAccountId\":\"" + ids.get("2300") + "\",\"deductionsPayableAccountId\":\"" + ids.get("2300") + "\"}", 400);
        assertThat(mongoTemplate.getCollection("acc_journal_entries").countDocuments()).isZero();
    }

    @Test void aCurrencyThatIsNotTheBooksCurrencyIsRefused() throws Exception {
        for (String c : List.of("pay_assignments", "pay_runs", "pay_slips", "pay_settings")) mongoTemplate.remove(new Query(), c);
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"USD\",\"requireExceptionApproval\":false}", 200);
        assign(a2, M, "1000.00", "[]");
        accounts(); approvedRun();
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/post"), ownerToken(), workspaceId, null))).contains("CURRENCY_MISMATCH");
        assertThat(owner(get(BASE + "/payroll/runs/" + M), null, 200).get("status").asText()).isEqualTo("APPROVED");
    }

    @Test void simultaneousPostsMakeOneJournal() throws Exception {
        accounts(); approvedRun();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<MvcResult>> fs = new ArrayList<>();
        for (int i = 0; i < 4; i++) fs.add(pool.submit(() -> call(post(BASE + "/payroll/runs/" + M + "/post"), ownerToken(), workspaceId, null)));
        Set<String> entries = new HashSet<>();
        for (Future<MvcResult> f : fs) { MvcResult r = f.get(90, TimeUnit.SECONDS); assertThat(status(r)).as(raw(r)).isEqualTo(200); entries.add(json(r).get("entryId").asText()); }
        pool.shutdown();
        assertThat(entries).hasSize(1);
        assertThat(mongoTemplate.getCollection("acc_journal_entries").countDocuments(new org.bson.Document("kind", "PAYROLL"))).isEqualTo(1);
    }

    private void expenseTiesToJournal(JsonNode entry) throws Exception {
        BigDecimal net = BigDecimal.ZERO;
        for (JsonNode l : entry.get("lines")) if (l.get("accountId").asText().equals(ids.get("5200"))) net = net.add(l.get("debit").decimalValue()).subtract(l.get("credit").decimalValue());
        JsonNode an = owner(get(BASE + "/payroll/analytics?from=" + M + "&to=" + M), null, 200);
        assertThat(an.get("months").get(0).get("payrollExpense").decimalValue()).as("analytics payroll expense equals the journal's expense").isEqualByComparingTo(net);
    }

    @Test void aBankStatementIsCheckedAgainstTheRunAndOnlyReportsDifferences() throws Exception {
        approvedRun();
        String stmt = "Date,Narration,Debit,Credit\n01-04-2025,NEFT salary Ann T,\"40,280.50\",\n01-04-2025,Transfer 9911,20000.00,\n02-04-2025,Rent,5000.00,\n03-04-2025,Deposit,,900.00\n04-04-2025,Odd,abc,\n";
        MvcResult ok = statementCall(stmt, ownerToken());
        assertThat(status(ok)).as(raw(ok)).isEqualTo(200);
        var j = json(ok);
        assertThat(j.get("matched")).hasSize(2);
        assertThat(j.get("matched").get(0).get("how").asText()).isEqualTo("AMOUNT_AND_NAME");
        assertThat(j.get("matched").get(1).get("how").asText()).isEqualTo("AMOUNT_ONLY");
        assertThat(j.get("notInPayroll")).hasSize(1);
        assertThat(j.get("notInPayroll").get(0).get("text").asText()).isEqualTo("Rent");
        assertThat(j.get("problems")).hasSize(1);
        assertThat(j.get("complete").asBoolean()).isFalse();
        // a statement missing Bob lists him and marks nobody paid
        String half = "Date,Narration,Debit\n01-04-2025,Ann,40280.50\n";
        var h = json(statementCall(half, ownerToken()));
        assertThat(h.get("notFoundInStatement")).hasSize(1);
        assertThat(h.get("notFoundInStatement").get(0).get("employee").asText()).isEqualTo("Bob T");
        assertThat(statementCall("Date,Narration\n1,2\n", ownerToken()).getResponse().getStatus()).isEqualTo(400);
        assertThat(statementCall("x", ownerToken()).getResponse().getStatus()).isEqualTo(400);
        assertThat(statementCall(stmt, memberToken()).getResponse().getStatus()).isEqualTo(403);
        assertThat(statementCall(stmt, otherOwnerToken(), otherWorkspaceId).getResponse().getStatus()).isIn(404, 403, 409);
    }

    private MvcResult statementCall(String csv, String token) throws Exception { return statementCall(csv, token, workspaceId); }
    private MvcResult statementCall(String csv, String token, String ws) throws Exception {
        var b = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(BASE + "/payroll/runs/" + M + "/bank-match").file(new org.springframework.mock.web.MockMultipartFile("file", "s.csv", "text/csv", csv.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        return mvc.perform(b).andReturn();
    }

    @Test void theBankFileNeedsEveryonesDetailsAndNeverReleasesAnything() throws Exception {
        approvedRun();
        MvcResult miss = call(get(BASE + "/payroll/runs/" + M + "/bank-file"), ownerToken(), workspaceId, null);
        assertThat(status(miss)).isEqualTo(409); assertThat(raw(miss)).contains("MISSING_BANK_DETAILS").contains("Ann").contains("Bob");
        owner(put(BASE + "/payroll/employees/" + a1 + "/bank"), "{\"holderName\":\"Ann\",\"accountNumber\":\"12\",\"bankCode\":\"BNK0001\"}", 400);
        owner(put(BASE + "/payroll/employees/" + a1 + "/bank"), "{\"holderName\":\"=cmd|x\",\"accountNumber\":\"123456789012\",\"bankCode\":\"BNK0001\"}", 400);
        owner(put(BASE + "/payroll/employees/nobody/bank"), "{\"holderName\":\"Ann\",\"accountNumber\":\"123456789012\",\"bankCode\":\"BNK0001\"}", 404);
        bank(a1, "111122223333"); bank(a2, "444455556666");
        assertThat(raw(call(get(BASE + "/payroll/bank-accounts"), ownerToken(), workspaceId, null))).contains("****3333").doesNotContain("111122223333");
        MvcResult ok = call(get(BASE + "/payroll/runs/" + M + "/bank-file"), ownerToken(), workspaceId, null);
        assertThat(status(ok)).isEqualTo(200);
        assertThat(ok.getResponse().getHeader("Content-Disposition")).contains("payroll-2025-03.csv");
        String csv = raw(ok);
        assertThat(csv).contains("\"111122223333\"").contains(",40280.50,INR,").contains(",20000.00,INR,");
        JsonNode run = owner(get(BASE + "/payroll/runs/" + M), null, 200);
        assertThat(run.get("bankFileStatus").asText()).isEqualTo("GENERATED_NOT_RELEASED"); eq(run, "bankFileTotal", "60280.50"); assertThat(run.get("bankFileCount").asInt()).isEqualTo(2);
        assertThat(run.toString()).doesNotContain("PAID");
        // the file total, the payslips and the run agree; a tampered total is caught
        assertThat(owner(get(BASE + "/payroll/runs/" + M + "/reconciliation"), null, 200).get("reconciled").asBoolean()).isTrue();
        mongoTemplate.getCollection("pay_runs").updateOne(new org.bson.Document(), new org.bson.Document("$set", new org.bson.Document("bankFileTotal", new org.bson.types.Decimal128(new BigDecimal("60000.00")))));
        assertThat(owner(get(BASE + "/payroll/runs/" + M + "/reconciliation"), null, 200).get("reconciled").asBoolean()).isFalse();
    }

    @Test void aRunThatIsNotApprovedHasNoBankFile() throws Exception {
        calc(M);
        assertThat(raw(call(get(BASE + "/payroll/runs/" + M + "/bank-file"), ownerToken(), workspaceId, null))).contains("NOT_APPROVED");
    }

    @Test void onlyTheRightPeopleCanPostOrSeeBankDetails() throws Exception {
        accounts(); approvedRun(); bank(a1, "111122223333");
        for (String path : List.of("/payroll/runs/" + M + "/reconciliation", "/payroll/runs/" + M + "/bank-file", "/payroll/bank-accounts")) assertThat(status(asMember(get(BASE + path), null))).as(path).isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/payroll/runs/" + M + "/post"), null))).isEqualTo(403);
        assertThat(status(asMember(put(BASE + "/payroll/employees/" + a1 + "/bank"), "{\"holderName\":\"Ann\",\"accountNumber\":\"123456789012\",\"bankCode\":\"BNK0001\"}"))).isEqualTo(403);
        // a payroll administrator still needs a role in accounting to post to the books
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        assertThat(status(asMember(post(BASE + "/payroll/runs/" + M + "/post"), null))).isEqualTo(403);
        assertThat(owner(get(BASE + "/payroll/runs/" + M), null, 200).get("status").asText()).isEqualTo("APPROVED");
        // other workspaces see nothing
        assertThat(status(call(get(BASE + "/payroll/runs/" + M + "/reconciliation"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(raw(call(get(BASE + "/payroll/bank-accounts"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo("[]");
        // bank details never appear in the HR record
        assertThat(raw(call(get(BASE + "/employees/" + a1), ownerToken(), workspaceId, null))).doesNotContain("111122223333").doesNotContain("BNK0001");
    }

    String loan(String emp, String kind, String principal, int n, String first) throws Exception {
        return owner(post(BASE + "/payroll/employees/" + emp + "/loans"), "{\"kind\":\"" + kind + "\",\"principal\":\"" + principal + "\",\"instalments\":" + n + ",\"firstMonth\":\"" + first + "\"}", 201).get("id").asText();
    }
    JsonNode loanOf(String id) throws Exception { for (JsonNode l : owner(get(BASE + "/payroll/loans"), null, 200)) if (l.get("id").asText().equals(id)) return l; throw new AssertionError("no loan"); }

    @Test void aLoanIsRecoveredInEqualInstalmentsWithTheRemainderLastAndThenCloses() throws Exception {
        String id = loan(a2, "LOAN", "10000.00", 3, M);
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        calc(M);
        JsonNode s = null; for (JsonNode x : owner(get(BASE + "/payroll/runs/" + M + "/payslips"), null, 200)) if (x.get("employeeId").asText().equals(a2)) s = x;
        eq(s, "totalDeductions", "3333.33"); eq(s, "net", "16666.67");
        assertThat(s.toString()).contains("Loan recovery").contains("repayment 1 of loan 10000.00");
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        eq(loanOf(id), "repaid", "3333.33"); eq(loanOf(id), "outstanding", "6666.67");
        calc("2025-04"); owner(post(BASE + "/payroll/runs/2025-04/approve"), null, 200);
        calc("2025-05"); owner(post(BASE + "/payroll/runs/2025-05/approve"), null, 200);
        JsonNode done = loanOf(id);
        assertThat(done.get("status").asText()).isEqualTo("CLOSED"); eq(done, "outstanding", "0"); eq(done, "repaid", "10000.00");
        assertThat(done.get("instalments").get(2).get("amount").decimalValue()).isEqualByComparingTo("3333.34");
    }

    @Test void recoveryIsPostedToItsOwnAccountAndReconciles() throws Exception {
        loan(a2, "ADVANCE", "3000.00", 1, M);
        accounts(); owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/post"), ownerToken(), workspaceId, null))).contains("ACCOUNTS_MISSING");
        owner(put(BASE + "/payroll/settings"), "{\"loanRecoveryAccountId\":\"" + ids.get("1110") + "\"}", 200);
        JsonNode posted = owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        JsonNode entry = owner(get(ACC + "/journals/" + posted.get("entryId").asText()), null, 200).get("entry");
        BigDecimal loanCredit = BigDecimal.ZERO, dedCredit = BigDecimal.ZERO;
        for (JsonNode l : entry.get("lines")) {
            if (l.get("accountId").asText().equals(ids.get("1110"))) loanCredit = loanCredit.add(l.get("credit").decimalValue());
            if (l.get("accountId").asText().equals(ids.get("2200"))) dedCredit = dedCredit.add(l.get("credit").decimalValue());
        }
        assertThat(loanCredit).isEqualByComparingTo("3000.00"); assertThat(dedCredit).isEqualByComparingTo("4669.50");
        assertThat(owner(get(BASE + "/payroll/runs/" + M + "/reconciliation"), null, 200).get("reconciled").asBoolean()).isTrue();
        owner(put(BASE + "/payroll/settings"), "{\"loanRecoveryAccountId\":\"" + ids.get("1000") + "\"}", 400);      // a group account
        owner(put(BASE + "/payroll/settings"), "{\"loanRecoveryAccountId\":\"" + ids.get("2300") + "\"}", 400);      // a liability
    }

    @Test void changingALoanAfterCalculationBlocksApprovalDeferCancelAndLockWork() throws Exception {
        String id = loan(a2, "LOAN", "6000.00", 2, M);
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        calc(M);
        loan(a1, "ADVANCE", "100.00", 1, M);                               // added after calculating
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/approve"), ownerToken(), workspaceId, null))).contains("STALE_RUN");
        calc(M);
        String first = loanOf(id).get("instalments").get(0).get("id").asText();
        owner(post(BASE + "/payroll/loan-instalments/" + first + "/defer"), null, 200);
        JsonNode after = loanOf(id);
        assertThat(after.get("instalments")).hasSize(3); assertThat(after.get("lastMonth").asText()).isEqualTo("2025-05");
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/approve"), ownerToken(), workspaceId, null))).contains("STALE_RUN");
        owner(post(BASE + "/payroll/loan-instalments/" + first + "/defer"), null, 409);       // already deferred
        calc(M);
        assertThat(owner(get(BASE + "/payroll/runs/" + M + "/payslips"), null, 200).toString()).doesNotContain("repayment 1 of loan 6000.00");
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        String second = loanOf(id).get("instalments").get(1).get("id").asText();
        assertThat(raw(call(post(BASE + "/payroll/loan-instalments/" + second + "/defer"), ownerToken(), workspaceId, null))).as("April isn't approved yet so this is allowed").doesNotContain("PAYROLL_LOCKED");
        assertThat(raw(call(post(BASE + "/payroll/employees/" + a2 + "/loans"), ownerToken(), workspaceId, "{\"kind\":\"LOAN\",\"principal\":\"1.00\",\"instalments\":1,\"firstMonth\":\"" + M + "\"}"))).contains("PAYROLL_LOCKED");
        JsonNode cancelled = owner(post(BASE + "/payroll/loans/" + id + "/cancel"), null, 200);
        assertThat(cancelled.get("status").asText()).isEqualTo("CANCELLED"); eq(cancelled, "outstanding", "0");
        owner(post(BASE + "/payroll/loans/" + id + "/cancel"), null, 409);
    }

    @Test void loanInputsAreValidatedAndLoansAreAdminOnly() throws Exception {
        String path = BASE + "/payroll/employees/" + a2 + "/loans";
        owner(post(path), "{\"kind\":\"GIFT\",\"principal\":\"100\",\"instalments\":2,\"firstMonth\":\"2025-03\"}", 400);
        owner(post(path), "{\"kind\":\"LOAN\",\"principal\":\"0\",\"instalments\":2,\"firstMonth\":\"2025-03\"}", 400);
        owner(post(path), "{\"kind\":\"LOAN\",\"principal\":\"100\",\"instalments\":0,\"firstMonth\":\"2025-03\"}", 400);
        owner(post(path), "{\"kind\":\"LOAN\",\"principal\":\"100\",\"instalments\":121,\"firstMonth\":\"2025-03\"}", 400);
        owner(post(path), "{\"kind\":\"LOAN\",\"principal\":\"100.123\",\"instalments\":2,\"firstMonth\":\"2025-03\"}", 400);
        owner(post(path), "{\"kind\":\"LOAN\",\"principal\":\"100\",\"instalments\":2,\"firstMonth\":\"soon\"}", 400);
        owner(post(BASE + "/payroll/employees/nobody/loans"), "{\"kind\":\"LOAN\",\"principal\":\"100\",\"instalments\":2,\"firstMonth\":\"2025-03\"}", 404);
        String id = loan(a2, "LOAN", "100.00", 2, M);
        assertThat(status(asMember(post(path), "{\"kind\":\"LOAN\",\"principal\":\"100\",\"instalments\":2,\"firstMonth\":\"2025-03\"}"))).isEqualTo(403);
        assertThat(status(asMember(get(BASE + "/payroll/loans"), null))).isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/payroll/loans/" + id + "/cancel"), null))).isEqualTo(403);
        assertThat(json(call(get(BASE + "/payroll/loans"), otherOwnerToken(), otherWorkspaceId, null)).size()).isZero();
        assertThat(status(call(post(BASE + "/payroll/loans/" + id + "/cancel"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        // a repayment that would take net below zero refuses the run
        loan(a2, "ADVANCE", "50000.00", 1, M);
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/calculate"), ownerToken(), workspaceId, null))).contains("NEGATIVE_NET");
    }

    @Test void aSettlementRecoversTheLoanThroughTheLoanAccountAndCanBeUndoneAsAWhole() throws Exception {
        String leaver = hire("Leaver", "leaver@corp.test", "2020-01-05");
        assign(leaver, "2025-01", "31000.00", "[]");
        String loanId = loan(leaver, "LOAN", "6000.00", 3, M);
        owner(post(BASE + "/employees/" + leaver + "/terminate"), "{\"exitDate\":\"2025-03-20\"}", 200);
        accounts(); owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false,\"loanRecoveryAccountId\":\"" + ids.get("1110") + "\"}", 200);
        String settle = BASE + "/payroll/employees/" + leaver + "/settlement";
        assertThat(raw(call(post(settle + "/undo"), ownerToken(), workspaceId, null))).contains("NOT_SETTLED");
        owner(post(settle), "{\"targetMonth\":\"" + M + "\"}", 200);
        // a single line cannot be voided: it would lose the debt
        String adjId = null; for (JsonNode a : owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200)) if (a.get("employeeId").asText().equals(leaver)) adjId = a.get("id").asText();
        assertThat(raw(call(post(BASE + "/payroll/adjustments/" + adjId + "/void"), ownerToken(), workspaceId, null))).contains("USE_UNDO");
        assertThat(status(asMember(post(settle + "/undo"), null))).isEqualTo(403);
        // undo: the loan is active again with all three instalments, and the line is gone
        owner(post(settle + "/undo"), null, 200);
        JsonNode back = loanOf(loanId);
        assertThat(back.get("status").asText()).isEqualTo("ACTIVE"); eq(back, "outstanding", "6000.00");
        assertThat(owner(get(BASE + "/payroll/adjustments?month=" + M), null, 200).get(0).get("voided").asBoolean()).isTrue();
        assertThat(mongoTemplate.getCollection("pay_settlements").countDocuments()).isZero();
        owner(post(settle), "{\"targetMonth\":\"" + M + "\"}", 200);                    // and it can be done again
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        JsonNode posted = owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        JsonNode entry = owner(get(ACC + "/journals/" + posted.get("entryId").asText()), null, 200).get("entry");
        BigDecimal loanCredit = BigDecimal.ZERO;
        for (JsonNode l : entry.get("lines")) if (l.get("accountId").asText().equals(ids.get("1110"))) loanCredit = loanCredit.add(l.get("credit").decimalValue());
        assertThat(loanCredit).as("the whole balance clears the loan asset").isEqualByComparingTo("6000.00");
        assertThat(owner(get(BASE + "/payroll/runs/" + M + "/reconciliation"), null, 200).get("reconciled").asBoolean()).isTrue();
        assertThat(raw(call(post(settle + "/undo"), ownerToken(), workspaceId, null))).contains("PAYROLL_LOCKED");
    }

    @Test void anInstalmentForSomeoneNotPaidThatMonthMovesToTheEndOfTheLoanInsteadOfBeingStranded() throws Exception {
        String nopay = hire("Nopay", "nopay@corp.test", "2020-01-05");
        String id = loan(nopay, "LOAN", "1000.00", 2, M);
        accounts(); owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false,\"loanRecoveryAccountId\":\"" + ids.get("1110") + "\"}", 200);
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        JsonNode l = loanOf(id);
        assertThat(l.get("lastMonth").asText()).isEqualTo("2025-05"); assertThat(l.get("count").asInt()).isEqualTo(3);
        eq(l, "outstanding", "1000.00");
        assertThat(l.get("instalments").get(0).get("status").asText()).isEqualTo("DEFERRED");
        assertThat(l.get("instalments").get(2).get("month").asText()).isEqualTo("2025-05");
    }

    @Test void aLoanWithInterestIsRepaidOnTheReducingBalanceAndInterestIsPostedToIncome() throws Exception {
        String id = owner(post(BASE + "/payroll/employees/" + a2 + "/loans"), "{\"kind\":\"LOAN\",\"principal\":\"10000.00\",\"instalments\":3,\"firstMonth\":\"" + M + "\",\"annualRatePercent\":\"12\"}", 201).get("id").asText();
        JsonNode l = loanOf(id);
        eq(l, "outstanding", "10000.00"); eq(l, "repaid", "0"); eq(l, "interestScheduled", "200.67"); eq(l, "interestPaid", "0");        // principal only, interest shown apart
        JsonNode in = l.get("instalments");
        String[][] expect = {{"3400.22", "3300.22", "100.00"}, {"3400.22", "3333.22", "67.00"}, {"3400.23", "3366.56", "33.67"}};
        for (int k = 0; k < 3; k++) { eq(in.get(k), "amount", expect[k][0]); eq(in.get(k), "principal", expect[k][1]); eq(in.get(k), "interest", expect[k][2]); }
        BigDecimal princ = BigDecimal.ZERO; for (JsonNode x : in) princ = princ.add(x.get("principal").decimalValue());
        assertThat(princ).isEqualByComparingTo("10000.00");
        // bad rates and an advance with interest are refused
        for (String bad : new String[]{"-1", "61", "abc", "5.12345"}) assertThat(raw(call(post(BASE + "/payroll/employees/" + a2 + "/loans"), ownerToken(), workspaceId, "{\"kind\":\"LOAN\",\"principal\":\"100.00\",\"instalments\":2,\"firstMonth\":\"" + M + "\",\"annualRatePercent\":\"" + bad + "\"}"))).as(bad).contains("INVALID_RATE");
        assertThat(raw(call(post(BASE + "/payroll/employees/" + a2 + "/loans"), ownerToken(), workspaceId, "{\"kind\":\"ADVANCE\",\"principal\":\"100.00\",\"instalments\":2,\"firstMonth\":\"" + M + "\",\"annualRatePercent\":\"5\"}"))).contains("INVALID_RATE");
        accounts(); owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false,\"loanRecoveryAccountId\":\"" + ids.get("1110") + "\"}", 200);
        calc(M);
        JsonNode slip = null; for (JsonNode x : owner(get(BASE + "/payroll/runs/" + M + "/payslips"), null, 200)) if (x.get("employeeId").asText().equals(a2)) slip = x;
        assertThat(slip.toString()).contains("of which interest 100.00");
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/post"), ownerToken(), workspaceId, null))).contains("ACCOUNTS_MISSING").contains("interest");
        String income = null; for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) if (a.get("rootType").asText().equals("INCOME") && !a.get("group").asBoolean()) { income = a.get("id").asText(); break; }
        assertThat(income).isNotNull();
        owner(put(BASE + "/payroll/settings"), "{\"loanInterestAccountId\":\"" + ids.get("1110") + "\"}", 400);          // not an income account
        owner(put(BASE + "/payroll/settings"), "{\"loanInterestAccountId\":\"" + income + "\"}", 200);
        JsonNode posted = owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        JsonNode entry = owner(get(ACC + "/journals/" + posted.get("entryId").asText()), null, 200).get("entry");
        BigDecimal loanCredit = BigDecimal.ZERO, interestCredit = BigDecimal.ZERO;
        for (JsonNode x : entry.get("lines")) {
            if (x.get("accountId").asText().equals(ids.get("1110"))) loanCredit = loanCredit.add(x.get("credit").decimalValue());
            if (x.get("accountId").asText().equals(income)) interestCredit = interestCredit.add(x.get("credit").decimalValue());
        }
        assertThat(loanCredit).isEqualByComparingTo("3300.22"); assertThat(interestCredit).isEqualByComparingTo("100.00");
        assertThat(owner(get(BASE + "/payroll/runs/" + M + "/reconciliation"), null, 200).get("reconciled").asBoolean()).isTrue();
        l = loanOf(id); eq(l, "outstanding", "6699.78"); eq(l, "repaid", "3300.22"); eq(l, "interestPaid", "100.00"); eq(l, "interestScheduled", "100.67");
    }

    @Test void aSettlementRecoversOnlyTheOutstandingPrincipalOfAnInterestLoan() throws Exception {
        String leaver = hire("Leaver", "leaver@corp.test", "2020-01-05");
        assign(leaver, "2025-01", "31000.00", "[]");
        owner(post(BASE + "/payroll/employees/" + leaver + "/loans"), "{\"kind\":\"LOAN\",\"principal\":\"10000.00\",\"instalments\":3,\"firstMonth\":\"" + M + "\",\"annualRatePercent\":\"12\"}", 201);
        owner(post(BASE + "/employees/" + leaver + "/terminate"), "{\"exitDate\":\"2025-03-20\"}", 200);
        eq(owner(get(BASE + "/payroll/employees/" + leaver + "/settlement"), null, 200), "loanOutstanding", "10000.00");      // no interest for months not yet run
    }

    @Test void thePayoutOfALoanIsRecordedOnceInTheBooksWithoutMovingAnyMoney() throws Exception {
        String id = loan(a2, "LOAN", "5000.00", 2, M);
        String body = "{\"accountId\":\"BANK\",\"date\":\"2025-03-01\"}";
        assertThat(raw(call(post(BASE + "/payroll/loans/" + id + "/payout"), ownerToken(), workspaceId, body))).contains("ACCOUNTS_MISSING");
        accounts(); owner(put(BASE + "/payroll/settings"), "{\"loanRecoveryAccountId\":\"" + ids.get("1110") + "\"}", 200);
        String bank = ids.get("1120") != null ? ids.get("1120") : ids.get("1100");
        String ok = "{\"accountId\":\"" + bank + "\",\"date\":\"2025-03-01\"}";
        assertThat(status(call(post(BASE + "/payroll/loans/" + id + "/payout"), ownerToken(), workspaceId, body))).isEqualTo(400);           // unknown account
        assertThat(status(call(post(BASE + "/payroll/loans/" + id + "/payout"), ownerToken(), workspaceId, "{\"accountId\":\"" + ids.get("1110") + "\",\"date\":\"2025-03-01\"}"))).isEqualTo(400);  // the loan account itself
        assertThat(status(call(post(BASE + "/payroll/loans/" + id + "/payout"), ownerToken(), workspaceId, ok.replace("2025-03-01", "2999-01-01")))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/payroll/loans/" + id + "/payout"), ok))).isEqualTo(403);
        JsonNode done = owner(post(BASE + "/payroll/loans/" + id + "/payout"), ok, 200);
        String entryId = done.get("payoutEntryId").asText();
        assertThat(owner(post(BASE + "/payroll/loans/" + id + "/payout"), ok, 200).get("payoutEntryId").asText()).as("asking again does not post twice").isEqualTo(entryId);
        JsonNode entry = owner(get(ACC + "/journals/" + entryId), null, 200).get("entry");
        assertThat(entry.get("lines")).hasSize(2);
        for (JsonNode x : entry.get("lines")) {
            if (x.get("accountId").asText().equals(ids.get("1110"))) assertThat(x.get("debit").decimalValue()).isEqualByComparingTo("5000.00");
            else { assertThat(x.get("accountId").asText()).isEqualTo(bank); assertThat(x.get("credit").decimalValue()).isEqualByComparingTo("5000.00"); }
        }
        assertThat(raw(call(post(BASE + "/payroll/loans/" + id + "/cancel"), ownerToken(), workspaceId, null))).contains("PAYOUT_RECORDED");
        // a loan with no payout recorded can still be cancelled
        String other = loan(a2, "ADVANCE", "100.00", 1, M);
        owner(post(BASE + "/payroll/loans/" + other + "/cancel"), null, 200);
        assertThat(raw(call(post(BASE + "/payroll/loans/" + other + "/payout"), ownerToken(), workspaceId, ok))).contains("CANCELLED");
    }

    // ───── PAY-011: approved loan changes ─────
    static final String LC = BASE + "/loan-changes";
    JsonNode asAdmin(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, adminToken(), workspaceId, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    JsonNode lc(String json, int expect) throws Exception { return owner(post(LC), json, expect); }
    JsonNode approveLc(JsonNode ch) throws Exception {
        asAdmin(post("/api/approvals/" + ch.get("approvalId").asText() + "/decision"), "{\"decision\":\"APPROVE\"}", 200);
        for (JsonNode x : owner(get(LC), null, 200)) if (x.get("id").asText().equals(ch.get("id").asText())) return x;
        throw new AssertionError("change not listed");
    }
    void applied(JsonNode x) { assertThat(x.get("status").asText()).as(x.toString()).isEqualTo("APPLIED"); }
    String instStatus(String loanId, String month) throws Exception { for (JsonNode i : loanOf(loanId).get("instalments")) if (i.get("month").asText().equals(month)) return i.get("status").asText(); return null; }
    String payoutRecorded(String id) throws Exception {
        accounts(); owner(put(BASE + "/payroll/settings"), "{\"loanRecoveryAccountId\":\"" + ids.get("1110") + "\"}", 200);
        String bank = ids.get("1120") != null ? ids.get("1120") : ids.get("1100");
        owner(post(BASE + "/payroll/loans/" + id + "/payout"), "{\"accountId\":\"" + bank + "\",\"date\":\"2025-03-01\"}", 200);
        return bank;
    }

    @Test void movingARepaymentNeedsASecondAdministratorAndShowsTheNewScheduleFirst() throws Exception {
        String id = loan(a2, "LOAN", "3000.00", 3, M);
        String req = "{\"kind\":\"RESCHEDULE\",\"loanId\":\"" + id + "\",\"reason\":\"Borrower asked for a month off\",\"params\":{\"instalmentId\":\"" + id + ":2025-03\"}}";
        JsonNode pre = owner(post(LC + "/preview"), req, 200);
        assertThat(pre.get("plan")).hasSize(3); assertThat(pre.get("plan").get(0).get("month").asText()).isEqualTo("2025-04"); assertThat(pre.get("plan").get(2).get("month").asText()).isEqualTo("2025-06");
        assertThat(loanOf(id).get("instalments")).as("a preview changes nothing").hasSize(3);
        assertThat(status(asMember(post(LC), req))).isEqualTo(403);
        JsonNode ch = lc(req, 201);
        assertThat(ch.get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(instStatus(id, "2025-03")).isEqualTo("PENDING");
        assertThat(lc(req, 409).path("code").asText()).isEqualTo("ALREADY_REQUESTED");
        MvcResult own = call(post("/api/approvals/" + ch.get("approvalId").asText() + "/decision"), ownerToken(), workspaceId, "{\"decision\":\"APPROVE\"}");
        assertThat(status(own)).as("the requester can't approve their own change").isIn(403, 409);
        JsonNode done = approveLc(ch);
        assertThat(done.get("status").asText()).isEqualTo("APPLIED");
        assertThat(instStatus(id, "2025-03")).isEqualTo("DEFERRED"); assertThat(instStatus(id, "2025-06")).isEqualTo("PENDING");
    }

    @Test void interestOnADeferredMonthNeedsAnAccountantsSignOffAndThenChargesIt() throws Exception {
        String id = owner(post(BASE + "/payroll/employees/" + a2 + "/loans"), "{\"kind\":\"LOAN\",\"principal\":\"12000.00\",\"instalments\":3,\"firstMonth\":\"" + M + "\",\"annualRatePercent\":\"12\"}", 201).get("id").asText();
        BigDecimal before = BigDecimal.ZERO; for (JsonNode i : loanOf(id).get("instalments")) before = before.add(i.get("interest").decimalValue());
        String req = "{\"kind\":\"RESCHEDULE\",\"loanId\":\"" + id + "\",\"reason\":\"Hardship\",\"params\":{\"instalmentId\":\"" + id + ":2025-03\",\"accrueInterest\":\"true\"}}";
        assertThat(lc(req, 409).path("code").asText()).isEqualTo("ACCOUNTANT_SIGNOFF_MISSING");
        MvcResult noConfirm = call(post(LC + "/interest-sign-off"), ownerToken(), workspaceId, "{\"role\":\"CHARTERED_ACCOUNTANT\",\"name\":\"A Firm\"}");
        assertThat(status(noConfirm)).isEqualTo(400);
        owner(post(LC + "/interest-sign-off"), "{\"role\":\"CHARTERED_ACCOUNTANT\",\"name\":\"A Firm\",\"confirmReviewed\":true}", 200);
        JsonNode ch = lc(req, 201);
        applied(approveLc(ch));
        BigDecimal after = BigDecimal.ZERO, principal = BigDecimal.ZERO;
        for (JsonNode i : loanOf(id).get("instalments")) if ("PENDING".equals(i.get("status").asText())) { after = after.add(i.get("interest").decimalValue()); principal = principal.add(i.get("principal").decimalValue()); }
        assertThat(principal).as("the whole principal is still owed").isEqualByComparingTo("12000.00");
        assertThat(after).as("the deferred month's interest is not waived and the extra month carries interest").isGreaterThan(before);
    }

    @Test void aPartRepaymentPostsABalancedEntryAndRebuildsTheScheduleOrClosesTheLoan() throws Exception {
        String id = loan(a2, "LOAN", "6000.00", 3, M);
        String req = "{\"kind\":\"PART_PAYMENT\",\"loanId\":\"" + id + "\",\"reason\":\"Bonus paid in\",\"params\":{\"amount\":\"3000.00\",\"date\":\"2025-03-02\",\"accountId\":\"BANKID\",\"effect\":\"REDUCE\"}}";
        String bank = payoutRecorded(id);
        req = req.replace("BANKID", bank);
        assertThat(lc(req.replace("\"effect\":\"REDUCE\"", "\"effect\":\"REDUCE\",\"allocation\":\"INTEREST_FIRST\""), 400).path("code").asText()).isEqualTo("ALLOCATION_UNSUPPORTED");
        assertThat(lc(req.replace("3000.00", "9000.00"), 409).path("code").asText()).isEqualTo("MORE_THAN_OWED");
        JsonNode ch = lc(req, 201);
        assertThat(ch.get("plan")).hasSize(3); assertThat(ch.get("plan").get(0).get("amount").asText()).isEqualTo("1000.00");
        applied(approveLc(ch));
        assertThat(loanOf(id).get("outstanding").decimalValue()).isEqualByComparingTo("3000.00");
        JsonNode e = null;
        for (JsonNode j : owner(get(ACC + "/journals"), null, 200)) if (j.toString().contains("Part-repayment")) e = j;
        assertThat(e).as("the money coming in is in the books").isNotNull();
        // paying off the rest closes the loan
        String rest = req.replace("3000.00", "3000.00").replace("\"reason\":\"Bonus paid in\"", "\"reason\":\"Cleared\"");
        applied(approveLc(lc(rest, 201)));
        assertThat(loanOf(id).get("status").asText()).isEqualTo("CLOSED"); assertThat(loanOf(id).get("outstanding").decimalValue()).isEqualByComparingTo("0");
    }

    @Test void aPayoutIsUndoneWithALinkedContraEntryAndACorrectedSecondPayoutIsNotSwallowed() throws Exception {
        String id = loan(a2, "LOAN", "5000.00", 2, M);
        String bank = payoutRecorded(id);
        String first = loanOf(id).path("payoutEntryId").asText();
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2026\",\"startDate\":\"2026-01-01\",\"endDate\":\"2026-12-31\"}", 201);
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2027\",\"startDate\":\"2027-01-01\",\"endDate\":\"2027-12-31\"}", 201);   // the tests run on today's date   // corrections and reversals post on the day they are approved
        String req = "{\"kind\":\"REVERSE_PAYOUT\",\"loanId\":\"" + id + "\",\"reason\":\"Wrong amount typed\"}";
        applied(approveLc(lc(req, 201)));
        JsonNode l = loanOf(id);
        assertThat(l.get("payoutRecorded").asBoolean()).isFalse(); assertThat(l.get("payoutVersion").asInt()).isEqualTo(1);
        JsonNode original = owner(get(ACC + "/journals/" + first), null, 200).get("entry");
        assertThat(original.get("lines")).as("the original entry is untouched").hasSize(2);
        owner(post(BASE + "/payroll/loans/" + id + "/payout"), "{\"accountId\":\"" + bank + "\",\"date\":\"2025-03-03\"}", 200);
        assertThat(loanOf(id).path("payoutEntryId").asText()).as("a corrected payout gets a new entry").isNotEqualTo(first).isNotEmpty();
    }

    @Test void aPayoutCannotBeReversedOnceARepaymentHasBeenTaken() throws Exception {
        String id = loan(a1, "LOAN", "2000.00", 2, M);
        String bank = payoutRecorded(id);
        approvedRun();
        assertThat(instStatus(id, M)).isEqualTo("DEDUCTED");
        String req = "{\"kind\":\"REVERSE_PAYOUT\",\"loanId\":\"" + id + "\",\"reason\":\"Wrong person\"}";
        JsonNode done = approveLc(lc(req, 201));
        assertThat(done.get("status").asText()).isEqualTo("APPLYING"); assertThat(done.get("applyError").asText()).contains("Repayments");
        assertThat(loanOf(id).get("payoutRecorded").asBoolean()).isTrue();
    }

    @Test void anEarlierSettlementPostedToDeductionsPayableIsCorrectedByAnApprovedEntryNeverByEditing() throws Exception {
        accounts(); owner(put(BASE + "/payroll/settings"), "{\"loanRecoveryAccountId\":\"" + ids.get("1110") + "\"}", 200);
        approvedRun(); owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        assertThat(owner(get(LC + "/corrections"), null, 200)).as("a run posted after the fix is not a candidate").isEmpty();
        mongoTemplate.getCollection("pay_runs").updateOne(new org.bson.Document("month", M), new org.bson.Document("$set", new org.bson.Document("postedAt", java.util.Date.from(java.time.Instant.parse("2026-12-01T00:00:00Z")))));
        org.bson.Document adj = new org.bson.Document("_id", "adj-legacy-1").append("organizationId", workspaceId).append("employeeId", a1).append("month", M).append("kind", "DEDUCTION").append("name", "Loan and advance balance recovered at exit")
            .append("amount", new org.bson.types.Decimal128(new BigDecimal("700.00"))).append("arrearsKey", "settlement:" + a1).append("voided", false).append("createdAt", new java.util.Date());
        mongoTemplate.getCollection("pay_adjustments").insertOne(adj);
        JsonNode cands = owner(get(LC + "/corrections"), null, 200);
        assertThat(cands).hasSize(1); assertThat(cands.get(0).get("type").asText()).isEqualTo("LOAN");
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2026\",\"startDate\":\"2026-01-01\",\"endDate\":\"2026-12-31\"}", 201);
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2027\",\"startDate\":\"2027-01-01\",\"endDate\":\"2027-12-31\"}", 201);   // the tests run on today's date   // corrections and reversals post on the day they are approved
        String req = "{\"kind\":\"CORRECTION\",\"reason\":\"KI-116 correction\",\"params\":{\"adjustmentId\":\"adj-legacy-1\"}}";
        assertThat(lc(req, 409).path("code").asText()).as("no correction before an accountant has signed off").isEqualTo("ACCOUNTANT_SIGNOFF_MISSING");
        owner(post(LC + "/correction-sign-off"), "{\"role\":\"ACCOUNTANT\",\"name\":\"A. Rao & Co\"}", 400);
        owner(post(LC + "/correction-sign-off"), "{\"role\":\"CLERK\",\"name\":\"A. Rao & Co\",\"confirmReviewed\":true}", 400);
        assertThat(status(asMember(post(LC + "/correction-sign-off"), "{\"role\":\"ACCOUNTANT\",\"name\":\"A. Rao & Co\",\"confirmReviewed\":true}"))).isEqualTo(403);
        owner(post(LC + "/correction-sign-off"), "{\"role\":\"ACCOUNTANT\",\"name\":\"A. Rao & Co\",\"confirmReviewed\":true}", 200);
        assertThat(owner(get(BASE + "/payroll/settings"), null, 200).get("correctionSignedOff").asBoolean()).isTrue();
        assertThat(lc("{\"kind\":\"CORRECTION\",\"reason\":\"KI-116 correction\",\"params\":{\"adjustmentId\":\"adj-legacy-1\",\"date\":\"2999-01-01\"}}", 400).path("code").asText()).isEqualTo("INVALID_DATE");
        assertThat(lc("{\"kind\":\"CORRECTION\",\"reason\":\"KI-116 correction\",\"params\":{\"adjustmentId\":\"adj-legacy-1\",\"date\":\"yesterday\"}}", 400).path("code").asText()).isEqualTo("INVALID_DATE");
        JsonNode ch = lc(req, 201);
        applied(approveLc(ch));
        org.bson.Document link = mongoTemplate.getCollection("acc_journal_entries").find(new org.bson.Document("correctsId", new org.bson.Document("$ne", null))).first();
        assertThat(link).as("the correcting entry points at the posted entry it corrects").isNotNull();
        assertThat(link.getString("correctsId")).isEqualTo(mongoTemplate.getCollection("pay_runs").find(new org.bson.Document("month", M)).first().getString("entryId"));
        assertThat(link.getString("memo")).contains("corrects entry");
        com.prowosma.backend.accounting.model.AccJournalEntry original = mongoTemplate.findById(link.getString("correctsId"), com.prowosma.backend.accounting.model.AccJournalEntry.class);
        assertThat(original).as("the original entry is still there and untouched").isNotNull(); assertThat(original.getCorrectsId()).isNull(); assertThat(original.getReversesId()).isNull();
        JsonNode corrected = null;
        for (JsonNode j : owner(get(ACC + "/journals"), null, 200)) if (j.toString().contains("Correction")) corrected = j;
        assertThat(corrected).isNotNull();
        assertThat(owner(get(LC + "/corrections"), null, 200).get(0).get("corrected").asBoolean()).isTrue();
        assertThat(lc(req, 409).path("code").asText()).isEqualTo("ALREADY_CORRECTED");
    }

    /** A settlement as it was stored before the markers and the loan-recovery flag existed. */
    void makeLegacy(String leaver) {
        mongoTemplate.getCollection("pay_loan_instalments").updateMany(new org.bson.Document(), new org.bson.Document("$unset", new org.bson.Document("settlementId", "")));
        mongoTemplate.getCollection("pay_loans").updateMany(new org.bson.Document(), new org.bson.Document("$unset", new org.bson.Document("closedBySettlementId", "")));
        mongoTemplate.getCollection("pay_adjustments").updateMany(new org.bson.Document(), new org.bson.Document("$unset", new org.bson.Document("loanRecovery", "")));
    }

    @Test void aSettlementMadeBeforeTheMarkersExistedStillCreditsTheLoanAccountAndCanBeUndone() throws Exception {
        String leaver = hire("Leaver", "leaver@corp.test", "2020-01-05");
        assign(leaver, "2025-01", "31000.00", "[]");
        String loanId = loan(leaver, "LOAN", "6000.00", 3, M);
        owner(post(BASE + "/employees/" + leaver + "/terminate"), "{\"exitDate\":\"2025-03-20\"}", 200);
        accounts(); owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false,\"loanRecoveryAccountId\":\"" + ids.get("1110") + "\"}", 200);
        String settle = BASE + "/payroll/employees/" + leaver + "/settlement";
        owner(post(settle), "{\"targetMonth\":\"" + M + "\"}", 200);
        makeLegacy(leaver);
        // a loan that simply finished normally must not be reopened by the fallback
        owner(post(settle + "/undo"), null, 200);
        JsonNode back = loanOf(loanId);
        assertThat(back.get("status").asText()).isEqualTo("ACTIVE"); eq(back, "outstanding", "6000.00");
        owner(post(settle), "{\"targetMonth\":\"" + M + "\"}", 200);
        makeLegacy(leaver);
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        JsonNode posted = owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        JsonNode entry = owner(get(ACC + "/journals/" + posted.get("entryId").asText()), null, 200).get("entry");
        BigDecimal loanCredit = BigDecimal.ZERO;
        for (JsonNode l : entry.get("lines")) if (l.get("accountId").asText().equals(ids.get("1110"))) loanCredit = loanCredit.add(l.get("credit").decimalValue());
        assertThat(loanCredit).as("an old settlement line is still recognised").isEqualByComparingTo("6000.00");
    }

    @Test void aFinishedLoanIsNotReopenedWhenAnotherLoanIsRestoredByAnOldSettlementUndo() throws Exception {
        String leaver = hire("Leaver", "leaver@corp.test", "2020-01-05");
        assign(leaver, "2025-01", "31000.00", "[]");
        String done = loan(leaver, "ADVANCE", "100.00", 1, "2025-01");
        String open = loan(leaver, "LOAN", "600.00", 2, M);
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        calc("2025-01"); owner(post(BASE + "/payroll/runs/2025-01/approve"), null, 200);
        owner(post(BASE + "/payroll/runs/2025-01/post"), null, 409);       // no accounts yet: stays approved, so the instalment is not marked deducted
        accounts(); owner(put(BASE + "/payroll/settings"), "{\"loanRecoveryAccountId\":\"" + ids.get("1110") + "\"}", 200);
        owner(post(BASE + "/payroll/runs/2025-01/post"), null, 200);
        assertThat(loanOf(done).get("status").asText()).isEqualTo("CLOSED");
        owner(post(BASE + "/employees/" + leaver + "/terminate"), "{\"exitDate\":\"2025-03-20\"}", 200);
        String settle = BASE + "/payroll/employees/" + leaver + "/settlement";
        owner(post(settle), "{\"targetMonth\":\"" + M + "\"}", 200);
        makeLegacy(leaver);
        owner(post(settle + "/undo"), null, 200);
        assertThat(loanOf(open).get("status").asText()).isEqualTo("ACTIVE");
        JsonNode finished = loanOf(done);
        assertThat(finished.get("status").asText()).isEqualTo("CLOSED"); eq(finished, "outstanding", "0");
    }

    @Test void aRolledOverInstalmentSkipsMonthsThatAreAlreadyApproved() throws Exception {
        String nopay = hire("Nopay", "nopay@corp.test", "2020-01-05");
        String id = loan(nopay, "LOAN", "1000.00", 2, M);              // March and April
        accounts(); owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false,\"loanRecoveryAccountId\":\"" + ids.get("1110") + "\"}", 200);
        calc("2025-05"); owner(post(BASE + "/payroll/runs/2025-05/approve"), null, 200);      // May is closed before March is posted
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        assertThat(loanOf(id).get("lastMonth").asText()).isEqualTo("2025-06");
    }

    @Test void aPayoutCannotBeClaimedTwiceOrCancelledWhileItIsBeingRecordedAndAnExpiredClaimIsTakenOver() throws Exception {
        String id = loan(a2, "LOAN", "5000.00", 2, M);
        accounts(); owner(put(BASE + "/payroll/settings"), "{\"loanRecoveryAccountId\":\"" + ids.get("1110") + "\"}", 200);
        String ok = "{\"accountId\":\"" + ids.get("1120") + "\",\"date\":\"2025-03-01\"}";
        mongoTemplate.getCollection("pay_loans").updateOne(new org.bson.Document("_id", id), new org.bson.Document("$set", new org.bson.Document("payoutClaimedAt", System.currentTimeMillis())));
        assertThat(raw(call(post(BASE + "/payroll/loans/" + id + "/payout"), ownerToken(), workspaceId, ok))).contains("PAYOUT_BUSY");
        assertThat(status(call(post(BASE + "/payroll/loans/" + id + "/cancel"), ownerToken(), workspaceId, null))).isEqualTo(409);
        mongoTemplate.getCollection("pay_loans").updateOne(new org.bson.Document("_id", id), new org.bson.Document("$set", new org.bson.Document("payoutClaimedAt", System.currentTimeMillis() - 600_000L)));
        assertThat(owner(post(BASE + "/payroll/loans/" + id + "/payout"), ok, 200).get("payoutEntryId").asText()).isNotBlank();
        assertThat(status(call(post(BASE + "/payroll/loans/" + id + "/payout"), ownerToken(), workspaceId, ok.replace("2025-03-01", "2025-03-02")))).as("already recorded: nothing new is posted").isEqualTo(200);
        assertThat(loanOf(id).get("payoutDate").asText()).isEqualTo("2025-03-01");
    }

    @Test void nobodyCanRecordThePayoutOfTheirOwnLoanWhileApprovalIsOn() throws Exception {
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        String id = loan(me, "LOAN", "1000.00", 2, M);
        accounts(); owner(put(BASE + "/payroll/settings"), "{\"loanRecoveryAccountId\":\"" + ids.get("1110") + "\",\"requireOneOffApproval\":true}", 200);
        assertThat(status(asMember(post(BASE + "/payroll/loans/" + id + "/payout"), "{\"accountId\":\"" + ids.get("1120") + "\",\"date\":\"2025-03-01\"}"))).isEqualTo(403);
    }

    @Test void noticeRecoveryInASettlementStaysOutOfTheLoanAccountWhileTheLoanBalanceClearsIt() throws Exception {
        String leaver = hire("Leaver", "leaver@corp.test", "2020-01-05");
        assign(leaver, "2025-01", "31000.00", "[]");
        loan(leaver, "LOAN", "6000.00", 3, M);
        owner(post(BASE + "/employees/" + leaver + "/terminate"), "{\"exitDate\":\"2025-03-20\"}", 200);
        accounts(); owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false,\"loanRecoveryAccountId\":\"" + ids.get("1110") + "\"}", 200);
        owner(post(BASE + "/payroll/employees/" + leaver + "/settlement"), "{\"targetMonth\":\"" + M + "\",\"noticeRecoveryDays\":2,\"bonus\":\"3000.00\"}", 200);
        calc(M); owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
        JsonNode posted = owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        JsonNode entry = owner(get(ACC + "/journals/" + posted.get("entryId").asText()), null, 200).get("entry");
        BigDecimal loanCredit = BigDecimal.ZERO;
        for (JsonNode l : entry.get("lines")) if (l.get("accountId").asText().equals(ids.get("1110"))) loanCredit = loanCredit.add(l.get("credit").decimalValue());
        assertThat(loanCredit).isEqualByComparingTo("6000.00");
        assertThat(owner(get(BASE + "/payroll/runs/" + M + "/reconciliation"), null, 200).get("reconciled").asBoolean()).isTrue();
    }

    @Test void benefitEnrolmentsAreChargedOnThePayslipAndPostedWhenSwitchedOn() throws Exception {
        accounts();
        assign(me, M, "10000.00", "[]");
        String plan = owner(post(BASE + "/benefits/plans"), "{\"name\":\"Family health\",\"type\":\"HEALTH_INSURANCE\",\"employeeMonthlyCost\":\"250.50\",\"employerMonthlyCost\":\"1234.50\"}", 201).get("id").asText();
        MvcResult enr = call(post(BASE + "/benefits/plans/" + plan + "/enrol"), ownerToken(), workspaceId, "{\"employeeId\":\"" + me + "\",\"startDate\":\"2025-02-01\"}");
        assertThat(status(enr)).as(raw(enr)).isEqualTo(201);
        String en = json(enr).get("id").asText();
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false}", 200);
        calc(M);
        assertThat(slips(M).get(me).get("lines").toString()).as("off by default: existing workspaces are not changed").doesNotContain("Benefit");
        owner(put(BASE + "/payroll/settings"), "{\"benefitsInPayroll\":true}", 200);
        calc(M);
        JsonNode s = slips(M).get(me);
        eq(line(s, "Benefit: Family health"), "amount", "250.50"); eq(s, "gross", "10000.00"); eq(s, "net", "9749.50"); eq(s, "employerTotal", "1234.50");
        assertThat(s.get("employerLines").get(0).get("name").asText()).isEqualTo("Benefit (employer): Family health");
        // ending the enrolment before the month means no charge; ending inside the month still charges the whole month
        owner(post(BASE + "/benefits/enrolments/" + en + "/end"), "{\"endDate\":\"2025-03-10\"}", 200);
        calc(M); eq(slips(M).get(me), "net", "9749.50");
        owner(post(BASE + "/benefits/enrolments/" + en + "/end"), "{\"endDate\":\"2025-02-20\"}", 409);
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(en)), new org.springframework.data.mongodb.core.query.Update().set("endDate", "2025-02-20"), com.prowosma.backend.hr.model.HrBenefitEnrolment.class);
        calc(M); eq(slips(M).get(me), "net", "10000.00");
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(en)), new org.springframework.data.mongodb.core.query.Update().set("endDate", null), com.prowosma.backend.hr.model.HrBenefitEnrolment.class);
        approvedRun();
        JsonNode posted = owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        JsonNode entry = owner(get(ACC + "/journals/" + posted.get("entryId").asText()), null, 200).get("entry");
        BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO, ded = BigDecimal.ZERO;
        for (JsonNode l : entry.get("lines")) { dr = dr.add(l.get("debit").decimalValue()); cr = cr.add(l.get("credit").decimalValue()); if (l.get("accountId").asText().equals(ids.get("2200"))) ded = ded.add(l.get("credit").decimalValue()); }
        assertThat(dr).as("balanced").isEqualByComparingTo(cr);
        assertThat(dr).isEqualByComparingTo("76184.50");                       // gross 74,950.00 + employer benefit 1,234.50
        assertThat(ded).isEqualByComparingTo("6154.50");                       // 4,669.50 + 250.50 employee benefit + 1,234.50 employer benefit
        expenseTiesToJournal(entry);
        assertThat(owner(get(BASE + "/payroll/runs/" + M + "/reconciliation"), null, 200).get("reconciled").asBoolean()).isTrue();
    }

    @Test void benefitsAreChargedOncePerPlanAndAChangeAfterCalculationMakesTheRunStale() throws Exception {
        accounts();
        assign(me, M, "10000.00", "[]");
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false,\"benefitsInPayroll\":true}", 200);
        String plan = owner(post(BASE + "/benefits/plans"), "{\"name\":\"Meal card\",\"type\":\"MEAL\",\"employeeMonthlyCost\":\"100.00\",\"employerMonthlyCost\":\"0\"}", 201).get("id").asText();
        String first = json(call(post(BASE + "/benefits/plans/" + plan + "/enrol"), ownerToken(), workspaceId, "{\"employeeId\":\"" + me + "\",\"startDate\":\"2025-03-01\"}")).get("id").asText();
        owner(post(BASE + "/benefits/enrolments/" + first + "/end"), "{\"endDate\":\"2025-03-10\"}", 200);
        assertThat(status(call(post(BASE + "/benefits/plans/" + plan + "/enrol"), ownerToken(), workspaceId, "{\"employeeId\":\"" + me + "\",\"startDate\":\"2025-03-15\"}"))).isEqualTo(201);
        calc(M);
        eq(slips(M).get(me), "net", "9900.00");                 // left on the 10th, back on the 15th: one month of the plan, not two
        // changing the plan's cost after the run was calculated blocks approval until it is recalculated
        owner(put(BASE + "/benefits/plans/" + plan), "{\"employeeMonthlyCost\":\"150.00\"}", 200);
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/approve"), ownerToken(), workspaceId, null))).contains("STALE_RUN");
        calc(M);
        eq(slips(M).get(me), "net", "9850.00");
        owner(put(BASE + "/payroll/settings"), "{\"benefitsInPayroll\":false}", 200);
        assertThat(raw(call(post(BASE + "/payroll/runs/" + M + "/approve"), ownerToken(), workspaceId, null))).contains("STALE_RUN");
        owner(put(BASE + "/payroll/settings"), "{\"benefitsInPayroll\":true}", 200);
        owner(post(BASE + "/payroll/runs/" + M + "/approve"), null, 200);
    }

    @Test void theBankFileLayoutIsConfigurableButStillOnlyAGenericFileThatReleasesNothing() throws Exception {
        approvedRun();
        bank(a1, "111122223333"); bank(a2, "444455556666");
        String before = raw(call(get(BASE + "/payroll/runs/" + M + "/bank-file"), ownerToken(), workspaceId, null));
        assertThat(before).startsWith("employee_number,name,account_holder,account_number,bank_code,amount,currency,payment_date,reference\r\n");      // the built-in layout is unchanged
        // refusals
        for (String bad : List.of("{\"columns\":[\"name\",\"amount\"]}", "{\"columns\":[\"account_number\",\"amount\",\"amount\"]}", "{\"columns\":[\"account_number\",\"amount\",\"iban\"]}",
                "{\"columns\":[\"account_number\",\"amount\"],\"delimiter\":\"SPACE\"}", "{\"columns\":[\"account_number\",\"amount\"],\"dateFormat\":\"yy/M/d\"}", "{\"columns\":[\"account_number\",\"amount\"],\"decimalSeparator\":\",\"}", "{\"columns\":[]}"))
            owner(put(BASE + "/payroll/settings"), "{\"bankLayout\":" + bad + "}", 400);
        owner(put(BASE + "/payroll/settings"), "{\"bankLayout\":{\"columns\":[\"account_number\",\"bank_code\",\"amount\",\"payment_date\",\"name\"],\"labels\":{\"account_number\":\"=ACCT\",\"amount\":\"Amt\"},\"delimiter\":\"SEMICOLON\",\"decimalSeparator\":\",\",\"dateFormat\":\"dd/MM/yyyy\",\"quoteAll\":false}}", 200);
        MvcResult ok = call(get(BASE + "/payroll/runs/" + M + "/bank-file"), ownerToken(), workspaceId, null);
        assertThat(status(ok)).isEqualTo(200);
        String[] rows = raw(ok).split("\r\n");
        assertThat(rows[0]).isEqualTo("'=ACCT;bank_code;Amt;payment_date;name");                // a label that looks like a formula is neutralised
        assertThat(rows[1]).isEqualTo("111122223333;BNK0001;40280,50;31/03/2025;Ann T");
        assertThat(rows).hasSize(3);
        owner(put(BASE + "/payroll/settings"), "{\"bankLayout\":{\"columns\":[\"account_number\",\"amount\"],\"header\":false,\"delimiter\":\"TAB\"}}", 200);
        assertThat(raw(call(get(BASE + "/payroll/runs/" + M + "/bank-file"), ownerToken(), workspaceId, null))).startsWith("\"111122223333\"\t40280.50\r\n");
        assertThat(owner(get(BASE + "/payroll/runs/" + M), null, 200).get("bankFileStatus").asText()).isEqualTo("GENERATED_NOT_RELEASED");
        assertThat(status(asMember(put(BASE + "/payroll/settings"), "{\"bankLayout\":null}"))).isNotEqualTo(500);
        owner(put(BASE + "/payroll/settings"), "{\"bankLayout\":null}", 200);
        assertThat(raw(call(get(BASE + "/payroll/runs/" + M + "/bank-file"), ownerToken(), workspaceId, null))).isEqualTo(before);
    }

    @Test void aLeaverIsNotChargedBenefitsForMonthsAfterTheyLeft() throws Exception {
        accounts();
        String lea = hire("Lea", "lea@corp.test", "2020-01-05");
        assign(lea, "2025-01", "10000.00", "[]");
        owner(put(BASE + "/payroll/settings"), "{\"requireSeparateApprover\":false,\"benefitsInPayroll\":true}", 200);
        String plan = owner(post(BASE + "/benefits/plans"), "{\"name\":\"Health\",\"type\":\"HEALTH_INSURANCE\",\"employeeMonthlyCost\":\"100.00\",\"employerMonthlyCost\":\"500.00\"}", 201).get("id").asText();
        assertThat(status(call(post(BASE + "/benefits/plans/" + plan + "/enrol"), ownerToken(), workspaceId, "{\"employeeId\":\"" + lea + "\",\"startDate\":\"2025-01-01\"}"))).isEqualTo(201);
        owner(post(BASE + "/employees/" + lea + "/terminate"), "{\"exitDate\":\"2025-02-15\"}", 200);
        owner(post(BASE + "/payroll/employees/" + lea + "/settlement"), "{\"targetMonth\":\"" + M + "\",\"bonus\":\"1000.00\"}", 200);
        calc(M);
        JsonNode s = slips(M).get(lea);
        eq(s, "gross", "1000.00"); eq(s, "net", "1000.00");
        assertThat(s.get("lines").toString()).doesNotContain("Benefit");
        assertThat(s.get("employerLines")).isEmpty();
    }

    @Test void onlyAPayrollAdministratorOtherThanTheClaimantOpensAReceipt() throws Exception {
        com.prowosma.backend.hr.payroll.PayClaim cl = new com.prowosma.backend.hr.payroll.PayClaim();
        cl.setOrganizationId(workspaceId); cl.setEmployeeId(a1); cl.setCategory("Travel"); cl.setDescription("x"); cl.setExpenseDate("2025-03-01"); cl.setAmount(new BigDecimal("10.00")); cl.setStatus("SUBMITTED"); cl.setCreatedAt(java.time.Instant.now());
        mongoTemplate.insert(cl);
        var rc = new com.prowosma.backend.hr.payroll.PayClaim.Receipt(); rc.setId("r1"); rc.setName("x.pdf"); rc.setContentType("application/pdf"); rc.setSize(1); rc.setStoredName("missing-file"); cl.getReceipts().add(rc);
        mongoTemplate.save(cl);
        String url = BASE + "/payroll/claims/" + cl.getId() + "/receipts/r1";
        assertThat(status(asMember(get(url), null))).as("a colleague who is not a payroll administrator is told the claim doesn't exist").isEqualTo(404);
        assertThat(raw(asMember(get(url), null))).doesNotContain("FILE_MISSING");
        owner(put(BASE + "/payroll/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        assertThat(status(asMember(get(url), null))).as("a delegated payroll administrator gets past the access check (the stored file is not there)").isEqualTo(404);
        assertThat(raw(asMember(get(url), null))).contains("FILE_MISSING");
    }

    @Test void recoveryOfUnservedNoticeReducesSalaryExpenseAndIsNotOwedToAnyone() throws Exception {
        accounts();
        String lea = hire("Lea", "lea@corp.test", "2020-01-05");
        assign(lea, M, "31000.00", "[]");
        owner(post(BASE + "/employees/" + lea + "/terminate"), "{\"exitDate\":\"2025-03-20\"}", 200);
        owner(post(BASE + "/payroll/employees/" + lea + "/settlement"), "{\"targetMonth\":\"" + M + "\",\"noticeRecoveryDays\":3}", 200);
        approvedRun();
        JsonNode slip = slips(M).get(lea);
        eq(line(slip, "Notice period recovery"), "amount", "3000.00");
        JsonNode posted = owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        JsonNode entry = owner(get(ACC + "/journals/" + posted.get("entryId").asText()), null, 200).get("entry");
        BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO, ded = BigDecimal.ZERO, expCr = BigDecimal.ZERO;
        for (JsonNode l : entry.get("lines")) {
            dr = dr.add(l.get("debit").decimalValue()); cr = cr.add(l.get("credit").decimalValue());
            if (l.get("accountId").asText().equals(ids.get("2200"))) ded = ded.add(l.get("credit").decimalValue());
            if (l.get("accountId").asText().equals(ids.get("5200"))) expCr = expCr.add(l.get("credit").decimalValue());
        }
        assertThat(dr).isEqualByComparingTo(cr);
        assertThat(expCr).as("the recovery takes back salary expense").isEqualByComparingTo("3000.00");
        assertThat(ded).as("only the real deductions are owed on").isEqualByComparingTo("4669.50");
        expenseTiesToJournal(entry);
        assertThat(owner(get(BASE + "/payroll/runs/" + M + "/reconciliation"), null, 200).get("reconciled").asBoolean()).isTrue();
    }

    @Test void deductionsGivenBackAreClearedAgainstDeductionsPayableNotExpensed() throws Exception {
        accounts();
        // March pays 4 days of retirement-fund deductions back (a refund line) on top of the normal pay
        com.prowosma.backend.hr.payroll.PayAdjustment r = new com.prowosma.backend.hr.payroll.PayAdjustment();
        r.setOrganizationId(workspaceId); r.setEmployeeId(a2); r.setMonth(M); r.setKind("EARNING"); r.setName("Arrears deductions given back for 2025-01"); r.setAmount(new BigDecimal("200.00")); r.setTaxable(false); r.setArrears(true); r.setDeductionRefund(true); r.setArrearsKey("x:y:z"); r.setCreatedAt(java.time.Instant.now());
        mongoTemplate.insert(r);
        approvedRun();
        eq(slips(M).get(a2), "gross", "20200.00");
        JsonNode posted = owner(post(BASE + "/payroll/runs/" + M + "/post"), null, 200);
        JsonNode entry = owner(get(ACC + "/journals/" + posted.get("entryId").asText()), null, 200).get("entry");
        BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO, expDr = BigDecimal.ZERO, dedDr = BigDecimal.ZERO;
        for (JsonNode l : entry.get("lines")) {
            dr = dr.add(l.get("debit").decimalValue()); cr = cr.add(l.get("credit").decimalValue());
            if (l.get("accountId").asText().equals(ids.get("5200"))) expDr = expDr.add(l.get("debit").decimalValue());
            if (l.get("accountId").asText().equals(ids.get("2200"))) dedDr = dedDr.add(l.get("debit").decimalValue());
        }
        assertThat(dr).isEqualByComparingTo(cr);
        assertThat(expDr).as("salary expense is the pay without the refund").isEqualByComparingTo("64950.00");
        assertThat(dedDr).isEqualByComparingTo("200.00");
        expenseTiesToJournal(entry);
        assertThat(owner(get(BASE + "/payroll/runs/" + M + "/reconciliation"), null, 200).get("reconciled").asBoolean()).isTrue();
    }
}
