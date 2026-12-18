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

/** Tax codes, tax on invoices, bills and notes, and the tax summary through the HTTP API with an embedded database. */
class AccountingTaxApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/accounting";
    static final String[] COLLECTIONS = {"acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts",
            "acc_vendors", "acc_bills", "acc_payments", "acc_parties", "acc_invoices", "acc_receipts", "acc_notes", "acc_tax_codes", "workspace_configs"};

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
    void useControls() throws Exception {
        owner(put(BASE + "/settings/payables-account"), "{\"accountId\":\"" + ids.get("2100") + "\"}", 200);
        owner(put(BASE + "/settings/receivables-account"), "{\"accountId\":\"" + ids.get("1200") + "\"}", 200);
    }
    String code(String name, String kind, String rate, String account) throws Exception {
        return parse(owner(post(BASE + "/tax-codes"), "{\"name\":\"" + name + "\",\"kind\":\"" + kind + "\",\"rate\":" + rate + ",\"accountId\":\"" + ids.get(account) + "\"}", 201)).get("id").asText();
    }
    String taxLine(String price, String accountCode, String taxId) {
        return "{\"description\":\"x\",\"quantity\":1,\"unitPrice\":" + price + ",\"accountId\":\"" + ids.get(accountCode) + "\"" + (taxId == null ? "" : ",\"taxCodeId\":\"" + taxId + "\"") + "}";
    }
    int seq = 0;
    String customer() throws Exception { return parse(owner(post(BASE + "/customers"), "{\"name\":\"Cust" + (++seq) + "\"}", 201)).get("id").asText(); }
    String vendor() throws Exception { return parse(owner(post(BASE + "/vendors"), "{\"name\":\"Vend" + (++seq) + "\"}", 201)).get("id").asText(); }
    String invoice(String lines) throws Exception {
        return parse(owner(post(BASE + "/invoices"), "{\"partyId\":\"" + customer() + "\",\"issueDate\":\"2026-01-10\",\"lines\":[" + lines + "]}", 201)).get("id").asText();
    }

    @Test void taxCodesAreValidated() throws Exception {
        String p = BASE + "/tax-codes";
        owner(post(p), "{\"name\":\"GST\",\"kind\":\"SALES\",\"rate\":101,\"accountId\":\"" + ids.get("2200") + "\"}", 400);
        owner(post(p), "{\"name\":\"GST\",\"kind\":\"SALES\",\"rate\":-1,\"accountId\":\"" + ids.get("2200") + "\"}", 400);
        owner(post(p), "{\"name\":\"GST\",\"kind\":\"SALES\",\"rate\":1.00001,\"accountId\":\"" + ids.get("2200") + "\"}", 400);
        owner(post(p), "{\"name\":\"GST\",\"kind\":\"OTHER\",\"rate\":5,\"accountId\":\"" + ids.get("2200") + "\"}", 400);
        owner(post(p), "{\"name\":\"GST\",\"kind\":\"SALES\",\"rate\":5,\"accountId\":\"" + ids.get("4100") + "\"}", 400);   // income is not a tax account
        owner(post(p), "{\"name\":\"GST\",\"kind\":\"SALES\",\"rate\":5,\"accountId\":\"" + ids.get("1120") + "\"}", 400);   // sales tax can't sit in an asset
        owner(post(p), "{\"name\":\" \",\"kind\":\"SALES\",\"rate\":5,\"accountId\":\"" + ids.get("2200") + "\"}", 400);
        code("GST 18", "SALES", "18", "2200");
        code("Input GST", "PURCHASE", "18", "1300");   // purchase tax may be an asset
        owner(post(p), "{\"name\":\"GST 18\",\"kind\":\"SALES\",\"rate\":5,\"accountId\":\"" + ids.get("2200") + "\"}", 409);
        assertThat(status(call(post(p), memberToken(), workspaceId, "{\"name\":\"X\",\"kind\":\"SALES\",\"rate\":5,\"accountId\":\"" + ids.get("2200") + "\"}"))).isEqualTo(403);
        assertThat(parse(owner(get(p), null, 200)).size()).isEqualTo(2);
    }

    @Test void anInvoiceWithTaxPostsNetIncomeAndTaxSeparatelyAndBalances() throws Exception {
        useControls();
        String gst18 = code("GST 18", "SALES", "18", "2200");
        String gst5 = code("GST 5", "SALES", "5", "2200");
        String id = invoice(taxLine("1000.50", "4100", gst18) + "," + taxLine("333.33", "4100", gst5) + "," + taxLine("10", "4100", null));
        JsonNode d = parse(owner(get(BASE + "/invoices/" + id), null, 200)).get("invoice");
        assertThat(d.get("subtotal").decimalValue()).isEqualByComparingTo("1343.83");
        assertThat(d.get("taxTotal").decimalValue()).isEqualByComparingTo("196.76");   // 180.09 + 16.67 (16.6665 rounds half up)
        assertThat(d.get("total").decimalValue()).isEqualByComparingTo("1540.59");
        assertThat(d.get("totalMinor").asLong()).isEqualTo(154059);
        owner(post(BASE + "/invoices/" + id + "/issue"), null, 200);
        JsonNode tb = parse(owner(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), null, 200));
        assertThat(tb.get("balanced").asBoolean()).isTrue();
        Map<String, JsonNode> byCode = new HashMap<>();
        for (JsonNode r : tb.get("rows")) byCode.put(r.get("code").asText(), r);
        assertThat(byCode.get("1200").get("debit").decimalValue()).isEqualByComparingTo("1540.59");
        assertThat(byCode.get("4100").get("credit").decimalValue()).isEqualByComparingTo("1343.83");
        assertThat(byCode.get("2200").get("credit").decimalValue()).isEqualByComparingTo("196.76");
        // the customer can pay the gross amount, and no more
        owner(post(BASE + "/invoices/" + id + "/receipts"), "{\"date\":\"2026-01-20\",\"amount\":1540.60,\"bankAccountId\":\"" + ids.get("1120") + "\"}", 409);
        owner(post(BASE + "/invoices/" + id + "/receipts"), "{\"date\":\"2026-01-20\",\"amount\":1540.59,\"bankAccountId\":\"" + ids.get("1120") + "\"}", 201);
    }

    @Test void taxCodesOfTheWrongKindOrArchivedAreRefusedAndPostedRatesAreSnapshots() throws Exception {
        useControls();
        String sales = code("GST 18", "SALES", "18", "2200");
        String purchase = code("Input", "PURCHASE", "18", "2200");
        owner(post(BASE + "/invoices"), "{\"partyId\":\"" + customer() + "\",\"issueDate\":\"2026-01-10\",\"lines\":[" + taxLine("100", "4100", purchase) + "]}", 400);
        owner(post(BASE + "/invoices"), "{\"partyId\":\"" + customer() + "\",\"issueDate\":\"2026-01-10\",\"lines\":[" + taxLine("100", "4100", "nope") + "]}", 404);
        String id = invoice(taxLine("100", "4100", sales));
        owner(post(BASE + "/invoices/" + id + "/issue"), null, 200);
        owner(put(BASE + "/tax-codes/" + sales), "{\"active\":false}", 200);
        JsonNode inv = parse(owner(get(BASE + "/invoices/" + id), null, 200)).get("invoice");
        assertThat(inv.get("lines").get(0).get("taxAmount").decimalValue()).isEqualByComparingTo("18");   // unchanged after archiving
        assertThat(inv.get("total").decimalValue()).isEqualByComparingTo("118");
        owner(post(BASE + "/invoices"), "{\"partyId\":\"" + inv.get("partyId").asText() + "\",\"issueDate\":\"2026-01-10\",\"lines\":[" + taxLine("100", "4100", sales) + "]}", 400);   // archived
        owner(put(BASE + "/tax-codes/" + sales), "{\"active\":true}", 200);
    }

    @Test void aBillWithPurchaseTaxDebitsTheInputTaxAccount() throws Exception {
        useControls();
        String input = code("Input GST", "PURCHASE", "12.5", "1300");
        String b = parse(owner(post(BASE + "/bills"), "{\"partyId\":\"" + vendor() + "\",\"issueDate\":\"2026-01-10\",\"lines\":[" + taxLine("200", "5300", input) + "]}", 201)).get("id").asText();
        assertThat(parse(owner(get(BASE + "/bills/" + b), null, 200)).get("bill").get("total").decimalValue()).isEqualByComparingTo("225");
        owner(post(BASE + "/bills/" + b + "/post"), null, 200);
        JsonNode tb = parse(owner(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), null, 200));
        assertThat(tb.get("balanced").asBoolean()).isTrue();
        Map<String, JsonNode> byCode = new HashMap<>();
        for (JsonNode r : tb.get("rows")) byCode.put(r.get("code").asText(), r);
        assertThat(byCode.get("5300").get("debit").decimalValue()).isEqualByComparingTo("200");
        assertThat(byCode.get("1300").get("debit").decimalValue()).isEqualByComparingTo("25");
        assertThat(byCode.get("2100").get("credit").decimalValue()).isEqualByComparingTo("225");
        assertThat(parse(owner(get(BASE + "/reports/payables-ageing?asOf=2026-03-01"), null, 200)).get("reconciled").asBoolean()).isTrue();
    }

    @Test void notesCarryTheirTaxAndTheSummaryNetsThemOffAndSkipsVoidedDocuments() throws Exception {
        useControls();
        String gst = code("GST 18", "SALES", "18", "2200");
        String input = code("Input GST", "PURCHASE", "18", "1300");
        String inv = invoice(taxLine("1000", "4100", gst));
        owner(post(BASE + "/invoices/" + inv + "/issue"), null, 200);
        String gone = invoice(taxLine("500", "4100", gst));
        owner(post(BASE + "/invoices/" + gone + "/issue"), null, 200);
        owner(post(BASE + "/invoices/" + gone + "/void"), "{\"date\":\"2026-01-12\"}", 200);
        // a credit note for 118 gross contains 18 of tax
        JsonNode n = parse(owner(post(BASE + "/invoices/" + inv + "/credit-notes"), "{\"date\":\"2026-01-15\",\"amount\":118,\"accountId\":\"" + ids.get("4100") + "\",\"taxCodeId\":\"" + gst + "\",\"reason\":\"Returned\"}", 201));
        assertThat(n.get("taxAmount").decimalValue()).isEqualByComparingTo("18");
        owner(post(BASE + "/invoices/" + inv + "/credit-notes"), "{\"date\":\"2026-01-15\",\"amount\":10,\"accountId\":\"" + ids.get("4100") + "\",\"taxCodeId\":\"" + input + "\",\"reason\":\"wrong kind\"}", 400);
        String b = parse(owner(post(BASE + "/bills"), "{\"partyId\":\"" + vendor() + "\",\"issueDate\":\"2026-01-10\",\"lines\":[" + taxLine("400", "5300", input) + "]}", 201)).get("id").asText();
        owner(post(BASE + "/bills/" + b + "/post"), null, 200);
        JsonNode tb = parse(owner(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), null, 200));
        assertThat(tb.get("balanced").asBoolean()).isTrue();
        assertThat(parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-03-01"), null, 200)).get("reconciled").asBoolean()).isTrue();

        JsonNode s = parse(owner(get(BASE + "/reports/tax-summary?from=2026-01-01&to=2026-01-31"), null, 200));
        assertThat(s.get("collected").decimalValue()).isEqualByComparingTo("162");   // 180 on the invoice, less 18 on the credit note; the voided invoice is skipped
        assertThat(s.get("paid").decimalValue()).isEqualByComparingTo("72");
        assertThat(s.get("payable").decimalValue()).isEqualByComparingTo("90");
        assertThat(s.get("rows").size()).isEqualTo(2);
        // outside the period nothing is reported
        assertThat(parse(owner(get(BASE + "/reports/tax-summary?from=2026-02-01&to=2026-02-28"), null, 200)).get("rows").size()).isEqualTo(0);
        owner(get(BASE + "/reports/tax-summary?from=2026-02-01&to=2026-01-01"), null, 400);
    }
}
