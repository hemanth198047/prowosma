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

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** ACC-020: bank statement import: columns, debit/credit form, bad lines reported, re-import adds nothing, identical lines kept, only bank/cash accounts. */
class AccountingStatementImportApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/accounting";
    static final String[] COLLECTIONS = {"acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts",
            "acc_vendors", "acc_bills", "acc_payments", "acc_parties", "acc_invoices", "acc_receipts", "acc_notes", "acc_tax_codes", "acc_reconciliations", "acc_cleared_lines", "workspace_configs"};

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
    String csv(String... rows) { return String.join("\n", rows); }
    JsonNode imp(String account, String csv, int expect) throws Exception { return parse(owner(post(BASE + "/statements/" + ids.get(account)), om.writeValueAsString(java.util.Map.of("csv", csv)), expect)); }
    JsonNode lines() throws Exception { return parse(owner(get(BASE + "/statements/" + ids.get("1120") + "?upTo=2026-12-31"), null, 200)); }

    @Test void importAddsLinesReportsBadOnesAndReimportingAddsNothing() throws Exception {
        String file = csv("date,description,amount", "2026-03-01,Customer A,1000.50", "2026-03-02,\"Rent, March\",(200.00)", "03/04/2026,Bad date,5.00", "2026-03-05,Zero,0", "2026-03-06,Too precise,1.234");
        JsonNode r = imp("1120", file, 200);
        assertThat(r.get("added").asInt()).isEqualTo(2);
        assertThat(r.get("skipped").asInt()).isEqualTo(3);
        assertThat(r.get("problems")).hasSize(3);
        assertThat(r.get("problems").get(0).asText()).contains("Line 4").contains("date must look like");
        JsonNode again = imp("1120", file, 200);
        assertThat(again.get("added").asInt()).isZero();
        assertThat(again.get("alreadyThere").asInt()).isEqualTo(2);
        JsonNode ls = lines();
        assertThat(ls).hasSize(2);
        assertThat(ls.toString()).contains("Rent, March");
        BigDecimal sum = BigDecimal.ZERO; for (JsonNode l : ls) sum = sum.add(l.get("amount").decimalValue());
        assertThat(sum).isEqualByComparingTo("800.50");
    }

    @Test void debitCreditColumnsAndGenuinelyIdenticalLinesAreKept() throws Exception {
        JsonNode r = imp("1120", csv("date,description,debit,credit", "2026-03-01,Fee,10.00,", "2026-03-01,Fee,10.00,", "2026-03-02,Deposit,,500.00"), 200);
        assertThat(r.get("added").asInt()).isEqualTo(3);                                           // two same-day same-amount fees are two lines
        JsonNode ls = lines();
        BigDecimal sum = BigDecimal.ZERO; for (JsonNode l : ls) sum = sum.add(l.get("amount").decimalValue());
        assertThat(sum).isEqualByComparingTo("480.00");                                           // credit is money in, debit is money out
        assertThat(imp("1120", csv("date,description,debit,credit", "2026-03-01,Fee,10.00,", "2026-03-01,Fee,10.00,", "2026-03-02,Deposit,,500.00"), 200).get("added").asInt()).isZero();
    }

    @Test void refusalsAreClearAndOnlyBankOrCashAccountsTakeAStatement() throws Exception {
        owner(post(BASE + "/statements/" + ids.get("4100")), om.writeValueAsString(java.util.Map.of("csv", "date,description,amount\n2026-03-01,x,1")), 400);   // an income account
        assertThat(imp("1120", "date,amount\n2026-03-01,5", 400).toString()).contains("COLUMNS");
        assertThat(imp("1120", " ", 400).toString()).contains("EMPTY");
        assertThat(imp("1120", "date,description,amount", 400).toString()).contains("EMPTY");
        assertThat(status(call(post(BASE + "/statements/" + ids.get("1120")), memberToken(), workspaceId, om.writeValueAsString(java.util.Map.of("csv", "date,description,amount\n2026-03-01,x,1"))))).isEqualTo(403);
        assertThat(status(call(post(BASE + "/statements/" + ids.get("1120")), otherOwnerToken(), otherWorkspaceId, om.writeValueAsString(java.util.Map.of("csv", "date,description,amount\n2026-03-01,x,1"))))).isEqualTo(404);
        assertThat(lines()).isEmpty();
    }
}
