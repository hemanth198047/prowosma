package com.prowosma.backend.accounting;

import com.fasterxml.jackson.databind.DeserializationFeature;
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

import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** The cash flow statement through the HTTP API with an embedded database. */
class AccountingCashFlowApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/accounting";
    static final String[] COLLECTIONS = {"acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts",
            "acc_vendors", "acc_bills", "acc_payments", "acc_parties", "acc_invoices", "acc_receipts", "acc_notes", "acc_tax_codes", "acc_reconciliations", "acc_cleared_lines", "acc_scheduled_reversals", "workspace_configs"};

    @Autowired com.prowosma.backend.accounting.app.AccScheduledReversals reversalService;
    @Autowired ObjectMapper om;
    Map<String, String> ids = new HashMap<>();

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        ids.clear();
        assertThat(status(call(post(BASE + "/accounts/seed-default"), ownerToken(), workspaceId, null))).isEqualTo(201);
        for (JsonNode a : json(call(get(BASE + "/accounts"), ownerToken(), workspaceId, null))) ids.put(a.get("code").asText(), a.get("id").asText());
        assertThat(status(call(post(BASE + "/fiscal-years"), ownerToken(), workspaceId, "{\"name\":\"FY 2026\",\"startDate\":\"2026-01-01\",\"endDate\":\"2026-12-31\"}"))).isEqualTo(201);
    }

    // ── helpers ──
    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    JsonNode parse(String s) throws Exception { return om.readerFor(JsonNode.class).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readValue(s); }
    JsonNode json(MvcResult r) throws Exception { return parse(r.getResponse().getContentAsString()); }
    int status(MvcResult r) { return r.getResponse().getStatus(); }
    String owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        assertThat(status(r)).as(r.getResponse().getContentAsString()).isEqualTo(expect);
        return r.getResponse().getContentAsString();
    }
    String entry(String date, String debitCode, String creditCode, String amount) {
        return "{\"date\":\"" + date + "\",\"memo\":\"m\",\"lines\":[{\"accountId\":\"" + ids.get(debitCode) + "\",\"debit\":" + amount + "},{\"accountId\":\"" + ids.get(creditCode) + "\",\"credit\":" + amount + "}]}";
    }
    void posted(String body) throws Exception { owner(post(BASE + "/journals"), body, 201); }
    void cash(String... codes) throws Exception {
        StringBuilder b = new StringBuilder("{\"accountIds\":[");
        for (int i = 0; i < codes.length; i++) b.append(i > 0 ? "," : "").append("\"").append(ids.get(codes[i])).append("\"");
        owner(put(BASE + "/settings/cash-accounts"), b.append("]}").toString(), 200);
    }
    JsonNode flow(String from, String to) throws Exception { return parse(owner(get(BASE + "/reports/cash-flow?from=" + from + "&to=" + to), null, 200)); }
    java.math.BigDecimal section(JsonNode f, String key) {
        for (JsonNode s : f.get("sections")) if (s.get("key").asText().equals(key)) return s.get("total").decimalValue();
        throw new AssertionError(key);
    }

    @Test void anAccountCanBeMovedToAnotherSectionAndStillReconciles() throws Exception {
        cash("1120", "1110");
        posted(entry("2026-01-05", "1120", "4100", "1000.00"));
        posted(entry("2026-01-12", "1500", "1120", "800.00"));       // equipment: investing by default
        String eq = ids.get("1500");
        owner(put(BASE + "/settings/cash-flow-classes"), "{\"classes\":{\"" + eq + "\":\"FINANCING\"}}", 200);
        JsonNode f = flow("2026-01-01", "2026-01-31");
        assertThat(section(f, "INVESTING")).isEqualByComparingTo("0");
        assertThat(section(f, "FINANCING")).isEqualByComparingTo("-800");
        assertThat(f.get("reconciled").asBoolean()).isTrue();
        owner(put(BASE + "/settings/cash-flow-classes"), "{\"classes\":{\"" + eq + "\":\"NONSENSE\"}}", 400);
        owner(put(BASE + "/settings/cash-flow-classes"), "{\"classes\":{\"nope\":\"OPERATING\"}}", 400);
        owner(put(BASE + "/settings/cash-flow-classes"), "{\"classes\":{\"" + ids.get("1120") + "\":\"OPERATING\"}}", 400);     // a cash account
        owner(put(BASE + "/settings/cash-flow-classes"), "{\"classes\":{\"" + ids.get("1100") + "\":\"OPERATING\"}}", 400);     // a group
        assertThat(status(call(put(BASE + "/settings/cash-flow-classes"), memberToken(), workspaceId, "{\"classes\":{}}"))).isEqualTo(403);
        // a refused change leaves the earlier choice in place; DEFAULT removes it
        assertThat(section(flow("2026-01-01", "2026-01-31"), "FINANCING")).isEqualByComparingTo("-800");
        owner(put(BASE + "/settings/cash-flow-classes"), "{\"classes\":{\"" + eq + "\":\"DEFAULT\"}}", 200);
        assertThat(section(flow("2026-01-01", "2026-01-31"), "INVESTING")).isEqualByComparingTo("-800");
    }

    @Test void theStatementNeedsCashAccountsAndValidatesThem() throws Exception {
        owner(get(BASE + "/reports/cash-flow?from=2026-01-01&to=2026-12-31"), null, 409);
        owner(put(BASE + "/settings/cash-accounts"), "{\"accountIds\":[\"" + ids.get("4100") + "\"]}", 400);   // income isn't cash
        owner(put(BASE + "/settings/cash-accounts"), "{\"accountIds\":[\"nope\"]}", 400);
        owner(put(BASE + "/settings/cash-accounts"), "{\"accountIds\":[\"" + ids.get("1100") + "\"]}", 400);   // a group
        assertThat(status(call(put(BASE + "/settings/cash-accounts"), memberToken(), workspaceId, "{\"accountIds\":[]}"))).isEqualTo(403);
        cash("1120", "1110");
        owner(get(BASE + "/reports/cash-flow?from=2026-02-01&to=2026-01-01"), null, 400);
    }

    @Test void everyMovementOfCashIsExplainedAndOpeningPlusChangeEqualsClosing() throws Exception {
        cash("1120", "1110");
        posted(entry("2026-01-02", "1120", "3100", "5000.00"));      // owner puts money in before the period: opening balance
        posted(entry("2026-01-05", "1120", "4100", "1000.00"));      // sales receipt (operating)
        posted(entry("2026-01-10", "5300", "1120", "200.50"));       // rent paid (operating)
        posted(entry("2026-01-12", "1500", "1120", "800.00"));       // equipment bought (investing)
        posted(entry("2026-01-15", "1120", "3100", "300.00"));       // capital introduced (financing)
        posted(entry("2026-01-20", "1110", "1120", "100.00"));       // transfer between cash accounts: not an activity
        posted(entry("2026-02-15", "1120", "4100", "70.00"));        // after the period
        JsonNode f = flow("2026-01-03", "2026-01-31");
        assertThat(f.get("opening").decimalValue()).isEqualByComparingTo("5000");
        assertThat(section(f, "OPERATING")).isEqualByComparingTo("799.50");
        assertThat(section(f, "INVESTING")).isEqualByComparingTo("-800");
        assertThat(section(f, "FINANCING")).isEqualByComparingTo("300");
        assertThat(f.get("netChange").decimalValue()).isEqualByComparingTo("299.50");
        assertThat(f.get("closing").decimalValue()).isEqualByComparingTo("5299.50");
        assertThat(f.get("reconciled").asBoolean()).isTrue();
        // the closing balance equals the cash accounts in the trial balance
        java.math.BigDecimal cashTb = java.math.BigDecimal.ZERO;
        for (JsonNode r : parse(owner(get(BASE + "/reports/trial-balance?asOf=2026-01-31"), null, 200)).get("rows"))
            if (r.get("code").asText().equals("1120") || r.get("code").asText().equals("1110")) cashTb = cashTb.add(r.get("debit").decimalValue()).subtract(r.get("credit").decimalValue());
        assertThat(cashTb).isEqualByComparingTo(f.get("closing").decimalValue());
        // a later period starts from the earlier closing
        JsonNode feb = flow("2026-02-01", "2026-02-28");
        assertThat(feb.get("opening").decimalValue()).isEqualByComparingTo("5299.50");
        assertThat(feb.get("netChange").decimalValue()).isEqualByComparingTo("70");
    }

    @Test void invoicesAndPaymentsCountAsOperatingOnlyWhenCashMoves() throws Exception {
        cash("1120");
        owner(put(BASE + "/settings/receivables-account"), "{\"accountId\":\"" + ids.get("1200") + "\"}", 200);
        String cust = parse(owner(post(BASE + "/customers"), "{\"name\":\"C\"}", 201)).get("id").asText();
        String inv = parse(owner(post(BASE + "/invoices"), "{\"partyId\":\"" + cust + "\",\"issueDate\":\"2026-01-10\",\"lines\":[{\"description\":\"x\",\"quantity\":1,\"unitPrice\":400,\"accountId\":\"" + ids.get("4100") + "\"}]}", 201)).get("id").asText();
        owner(post(BASE + "/invoices/" + inv + "/issue"), null, 200);
        assertThat(flow("2026-01-01", "2026-01-31").get("netChange").decimalValue()).isEqualByComparingTo("0");   // issuing an invoice moves no cash
        owner(post(BASE + "/invoices/" + inv + "/receipts"), "{\"date\":\"2026-01-20\",\"amount\":150,\"bankAccountId\":\"" + ids.get("1120") + "\"}", 201);
        JsonNode f = flow("2026-01-01", "2026-01-31");
        assertThat(section(f, "OPERATING")).isEqualByComparingTo("150");
        assertThat(f.get("reconciled").asBoolean()).isTrue();
    }

    @Test void aSingleEntryWithSeveralCounterpartsIsSplitBetweenSections() throws Exception {
        cash("1120");
        posted("{\"date\":\"2026-01-05\",\"memo\":\"mixed\",\"lines\":[{\"accountId\":\"" + ids.get("1120") + "\",\"debit\":1000},{\"accountId\":\"" + ids.get("4100") + "\",\"credit\":600},{\"accountId\":\"" + ids.get("3100") + "\",\"credit\":400}]}");
        JsonNode f = flow("2026-01-01", "2026-01-31");
        assertThat(section(f, "OPERATING")).isEqualByComparingTo("600");
        assertThat(section(f, "FINANCING")).isEqualByComparingTo("400");
        assertThat(f.get("reconciled").asBoolean()).isTrue();
    }
}
