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

/** Foreign-currency invoices, bills, receipts and payments (ACC-011). Base currency is INR. */
class AccountingForeignInvoiceApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/accounting";
    static final String[] COLLECTIONS = {"acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts",
            "acc_vendors", "acc_bills", "acc_payments", "acc_parties", "acc_invoices", "acc_receipts", "acc_notes", "acc_tax_codes", "acc_reconciliations", "acc_cleared_lines", "acc_scheduled_reversals", "workspace_configs"};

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

    BigDecimal bal(String code) throws Exception {
        for (JsonNode r : parse(owner(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), null, 200)).get("rows"))
            if (r.get("code").asText().equals(code)) return r.get("debit").decimalValue().subtract(r.get("credit").decimalValue());
        return BigDecimal.ZERO;
    }
    void rate(String cur, String date, String rate) throws Exception {
        owner(post(BASE + "/exchange-rates"), "{\"currency\":\"" + cur + "\",\"date\":\"" + date + "\",\"rate\":" + rate + ",\"source\":\"RBI reference rate\"}", 201);
    }
    String customer() throws Exception { owner(put(BASE + "/settings/receivables-account"), "{\"accountId\":\"" + ids.get("1200") + "\"}", 200); return parse(owner(post(BASE + "/customers"), "{\"name\":\"Globex\"}", 201)).get("id").asText(); }
    String vendor() throws Exception { owner(put(BASE + "/settings/payables-account"), "{\"accountId\":\"" + ids.get("2100") + "\"}", 200); return parse(owner(post(BASE + "/vendors"), "{\"name\":\"Initech\"}", 201)).get("id").asText(); }
    String invoice(String party, String date, String amount, String currency, int issueExpect) throws Exception {
        String id = parse(owner(post(BASE + "/invoices"), "{\"partyId\":\"" + party + "\",\"issueDate\":\"" + date + "\",\"currency\":" + (currency == null ? "null" : "\"" + currency + "\"") + ",\"lines\":[{\"description\":\"work\",\"quantity\":1,\"unitPrice\":" + amount + ",\"accountId\":\"" + ids.get("4100") + "\"}]}", 201)).get("id").asText();
        owner(post(BASE + "/invoices/" + id + "/issue"), null, issueExpect);
        return id;
    }
    String bill(String party, String date, String amount, String currency) throws Exception {
        String id = parse(owner(post(BASE + "/bills"), "{\"partyId\":\"" + party + "\",\"issueDate\":\"" + date + "\",\"currency\":\"" + currency + "\",\"lines\":[{\"description\":\"hosting\",\"quantity\":1,\"unitPrice\":" + amount + ",\"accountId\":\"" + ids.get("5300") + "\"}]}", 201)).get("id").asText();
        owner(post(BASE + "/bills/" + id + "/post"), null, 200);
        return id;
    }
    String receipt(String date, String amount, String baseAmount, boolean gl) {
        return "{\"date\":\"" + date + "\",\"amount\":" + amount + ",\"bankAccountId\":\"" + ids.get("1120") + "\"" + (baseAmount == null ? "" : ",\"baseAmount\":" + baseAmount) + (gl ? ",\"gainLossAccountId\":\"" + ids.get("4900") + "\"" : "") + "}";
    }
    BigDecimal d(JsonNode n) { return n.decimalValue(); }

    @Test void aForeignInvoiceIsBookedAtTheDatedRateAndSettledWithARealisedGain() throws Exception {
        rate("USD", "2026-03-01", "80.00");
        String c = customer();
        String id = invoice(c, "2026-03-02", "100.00", "USD", 200);
        JsonNode inv = parse(owner(get(BASE + "/invoices/" + id), null, 200)).get("invoice");
        assertThat(inv.get("currency").asText()).isEqualTo("USD");
        assertThat(d(inv.get("baseTotal"))).isEqualByComparingTo("8000.00");
        assertThat(bal("1200")).isEqualByComparingTo("8000.00");
        assertThat(bal("4100")).isEqualByComparingTo("-8000.00");

        // 100 USD arrives as 8,250 INR: a 250 gain, which needs an account to land in.
        owner(post(BASE + "/invoices/" + id + "/receipts"), receipt("2026-04-01", "100.00", "8250.00", false), 400);
        assertThat(bal("1120")).isEqualByComparingTo("0");                                       // nothing posted, nothing reserved
        assertThat(parse(owner(get(BASE + "/invoices/" + id), null, 200)).get("outstandingMinor").asLong()).isEqualTo(10000);
        owner(post(BASE + "/invoices/" + id + "/receipts"), receipt("2026-04-01", "100.00", "8250.00", true), 201);
        assertThat(bal("1200")).isEqualByComparingTo("0");
        assertThat(bal("1120")).isEqualByComparingTo("8250.00");
        assertThat(bal("4900")).isEqualByComparingTo("-250.00");
        JsonNode r = parse(owner(get(BASE + "/invoices/" + id), null, 200)).get("receipts").get(0);
        assertThat(d(r.get("exchangeDifference"))).isEqualByComparingTo("250.00");
        owner(post(BASE + "/invoices/" + id + "/receipts"), receipt("2026-04-02", "0.01", "1.00", true), 409);   // already paid in full
    }

    @Test void partPaymentsCarryOutTheBookedValueAndTheLastOneTakesTheExactRemainder() throws Exception {
        rate("USD", "2026-03-01", "83.3333");
        String c = customer();
        String id = invoice(c, "2026-03-02", "100.00", "USD", 200);                                // 8,333.33 INR
        for (String[] p : new String[][]{{"33.33", "2777.00"}, {"33.33", "2777.00"}, {"33.34", "2779.33"}})
            owner(post(BASE + "/invoices/" + id + "/receipts"), receipt("2026-03-20", p[0], p[1], true), 201);
        assertThat(bal("1200")).isEqualByComparingTo("0");                                         // no stranded paise on the control account
        assertThat(bal("1120").add(bal("4900"))).isEqualByComparingTo("8333.33");                  // bank plus the difference equals the booked value
    }

    @Test void withoutABaseAmountTheDatedRateIsUsedAndAMissingRateIsRefused() throws Exception {
        rate("USD", "2026-03-01", "80.00");
        String c = customer();
        String id = invoice(c, "2026-03-02", "10.00", "USD", 200);
        owner(post(BASE + "/invoices/" + id + "/receipts"), receipt("2026-03-03", "10.00", null, false), 201);   // rate unchanged: no difference, no account needed
        assertThat(bal("1120")).isEqualByComparingTo("800.00");
        invoice(c, "2026-06-01", "10.00", "USD", 409);                                              // the rate is more than 31 days old: refused, never guessed
        invoice(c, "2026-03-02", "10.00", "EUR", 409);                                              // no EUR rate at all
        String inr = invoice(c, "2026-03-02", "10.00", null, 200);
        owner(post(BASE + "/invoices/" + inr + "/receipts"), receipt("2026-03-03", "10.00", "5.00", false), 400);   // base amount on a base invoice
    }

    @Test void ageingShowsForeignInvoicesAtTheirBookedValueAndStillReconcilesAfterRevaluation() throws Exception {
        rate("USD", "2026-03-01", "80.00");
        rate("USD", "2026-12-01", "90.00");
        String c = customer();
        String id = invoice(c, "2026-03-02", "100.00", "USD", 200);
        invoice(c, "2026-03-03", "50.00", null, 200);
        JsonNode a = parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-03-31"), null, 200));
        assertThat(a.get("reconciled").asBoolean()).isTrue();
        assertThat(d(a.get("totals").get("total"))).isEqualByComparingTo("8050.00");
        owner(post(BASE + "/fx/revalue"), "{\"currency\":\"USD\",\"asOf\":\"2026-12-01\",\"unrealisedAccountId\":\"" + ids.get("4900") + "\"}", 200);
        assertThat(bal("1200")).isEqualByComparingTo("9050.00");                                   // the ledger moved by the unrealised gain
        a = parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-12-31"), null, 200));
        assertThat(a.get("reconciled").asBoolean()).isTrue();
        assertThat(d(a.get("totals").get("total"))).isEqualByComparingTo("8050.00");
        assertThat(a.get("note").asText()).contains("revaluation");
        // Settling afterwards still works and the revaluation left the bank alone.
        owner(post(BASE + "/invoices/" + id + "/receipts"), receipt("2026-12-02", "100.00", "9000.00", true), 201);
        assertThat(bal("1120")).isEqualByComparingTo("9000.00");
    }

    @Test void aForeignBillIsPaidWithARealisedLossOrGain() throws Exception {
        rate("USD", "2026-03-01", "80.00");
        String v = vendor();
        String id = bill(v, "2026-03-02", "100.00", "USD");
        assertThat(bal("2100")).isEqualByComparingTo("-8000.00");
        String pay = "{\"date\":\"2026-04-01\",\"amount\":100.00,\"bankAccountId\":\"" + ids.get("1120") + "\",\"baseAmount\":8300.00";
        owner(post(BASE + "/bills/" + id + "/payments"), pay + "}", 400);                           // a loss of 300 needs an account
        owner(post(BASE + "/bills/" + id + "/payments"), pay + ",\"gainLossAccountId\":\"" + ids.get("4900") + "\"}", 201);
        assertThat(bal("2100")).isEqualByComparingTo("0");
        assertThat(bal("1120")).isEqualByComparingTo("-8300.00");
        assertThat(bal("4900")).isEqualByComparingTo("300.00");                                    // a debit: the loss
        JsonNode a = parse(owner(get(BASE + "/reports/payables-ageing?asOf=2026-12-31"), null, 200));
        assertThat(a.get("reconciled").asBoolean()).isTrue();
    }

    String note(String kind, String doc, String date, String amount, String taxCode, int expect) throws Exception {
        String account = "credit-notes".equals(kind) ? ids.get("4100") : ids.get("5300");
        String r = owner(post(BASE + ("credit-notes".equals(kind) ? "/invoices/" : "/bills/") + doc + "/" + kind), "{\"date\":\"" + date + "\",\"amount\":" + amount + ",\"accountId\":\"" + account + "\"" + (taxCode == null ? "" : ",\"taxCodeId\":\"" + taxCode + "\"") + ",\"reason\":\"Goods returned\"}", expect);
        return expect == 201 ? parse(r).get("id").asText() : null;
    }

    @Test void aCreditNoteAndAPartReceiptTogetherCloseAForeignInvoiceExactly() throws Exception {
        rate("USD", "2026-03-01", "83.3333");
        String c = customer();
        String id = invoice(c, "2026-03-02", "100.00", "USD", 200);                                // 8,333.33 INR
        note("credit-notes", id, "2026-03-10", "33.33", null, 201);
        assertThat(bal("1200")).isEqualByComparingTo("5555.83");                                   // 66.67 USD still owed, at its share of the booked value
        owner(post(BASE + "/invoices/" + id + "/receipts"), receipt("2026-03-20", "66.67", "5600.00", true), 201);
        assertThat(bal("1200")).isEqualByComparingTo("0");                                         // nothing stranded on the control account
        assertThat(parse(owner(get(BASE + "/invoices/" + id), null, 200)).get("outstandingMinor").asLong()).isZero();
        note("credit-notes", id, "2026-03-21", "0.01", null, 409);                                 // nothing left to credit
        JsonNode a = parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-03-31"), null, 200));
        assertThat(a.get("reconciled").asBoolean()).as(a.toString()).isTrue();
        assertThat(d(a.get("totals").get("total"))).isEqualByComparingTo("0");
        JsonNode mid = parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-03-15"), null, 200));   // between the note and the receipt
        assertThat(mid.get("reconciled").asBoolean()).as(mid.toString()).isTrue();
        assertThat(d(mid.get("totals").get("total"))).isEqualByComparingTo("5555.83");
    }

    @Test void aTaxedForeignCreditNoteReducesTheTaxSummaryInBaseCurrencyAndADebitNoteWorksOnABill() throws Exception {
        rate("USD", "2026-03-01", "80.00");
        String c = customer();
        String code = parse(owner(post(BASE + "/tax-codes"), "{\"name\":\"GST 10\",\"rate\":10,\"kind\":\"SALES\",\"accountId\":\"" + ids.get("2200") + "\"}", 201)).get("id").asText();
        String id = parse(owner(post(BASE + "/invoices"), "{\"partyId\":\"" + c + "\",\"issueDate\":\"2026-03-02\",\"currency\":\"USD\",\"lines\":[{\"description\":\"w\",\"quantity\":1,\"unitPrice\":100.00,\"accountId\":\"" + ids.get("4100") + "\",\"taxCodeId\":\"" + code + "\"}]}", 201)).get("id").asText();
        owner(post(BASE + "/invoices/" + id + "/issue"), null, 200);
        note("credit-notes", id, "2026-03-05", "11.00", code, 201);                                // 11.00 USD gross containing 1.00 USD tax
        JsonNode t = parse(owner(get(BASE + "/reports/tax-summary?from=2026-01-01&to=2026-12-31"), null, 200)).get("rows").get(0);
        assertThat(d(t.get("tax"))).isEqualByComparingTo("720");                                   // 800 on the invoice, less 80 on the note, in INR
        String v = vendor();
        String bill = bill(v, "2026-03-02", "10.00", "USD");
        note("debit-notes", bill, "2026-03-06", "1.00", null, 201);
        assertThat(bal("2100")).isEqualByComparingTo("-720.00");                                   // 9.00 USD still owed at 80
        JsonNode a = parse(owner(get(BASE + "/reports/payables-ageing?asOf=2026-12-31"), null, 200));
        assertThat(a.get("reconciled").asBoolean()).as(a.toString()).isTrue();
    }

    String imp(String csv, String source, int expect) throws Exception {
        return owner(post(BASE + "/exchange-rates/import"), "{\"csv\":" + om.writeValueAsString(csv) + ",\"source\":" + om.writeValueAsString(source) + "}", expect);
    }

    @Test void importingRatesIsAllOrNothingWithRowNumbersAndSkipsWhatIsAlreadyThere() throws Exception {
        JsonNode r = parse(imp("currency,date,rate\nUSD,2026-03-01,83.25\nEUR,2026-03-01,90.10\n", "RBI reference rates", 200));
        assertThat(r.get("imported").asInt()).isEqualTo(2);
        assertThat(parse(owner(get(BASE + "/exchange-rates"), null, 200))).hasSize(2);
        r = parse(imp("USD,2026-03-01,83.25\nUSD,2026-03-02,83.30", "RBI reference rates", 200));
        assertThat(r.get("imported").asInt()).isEqualTo(1);
        assertThat(r.get("unchanged").asInt()).isEqualTo(1);
        // One bad line saves nothing, and every problem is reported with its row.
        r = parse(imp("USD,2026-04-01,84\nUSD,not-a-date,84\nINR,2026-04-01,1\nGBP,2026-04-01,-3\nJPY,2026-04-01", "RBI reference rates", 200));
        assertThat(r.get("imported").asInt()).isZero();
        assertThat(r.get("errors")).hasSize(4);
        assertThat(r.get("errors").get(0).asText()).startsWith("row 2:");
        assertThat(parse(owner(get(BASE + "/exchange-rates"), null, 200))).hasSize(3);
        imp("USD,2026-05-01,80\nUSD,2026-05-01,81", "RBI reference rates", 200);                  // twice in one file is an error, not a silent overwrite
        assertThat(parse(owner(get(BASE + "/exchange-rates?currency=USD"), null, 200))).hasSize(2);
        imp("USD,2026-06-01,80", "", 400);                                                         // a source is required
        imp("   ", "RBI", 400);
    }

    @Test void aRateAlreadyUsedByAnEntryCannotBeChangedByAnImport() throws Exception {
        imp("USD,2026-03-01,80", "RBI reference rates", 200);
        String c = customer();
        invoice(c, "2026-03-02", "10.00", "USD", 200);
        JsonNode r = parse(imp("USD,2026-03-01,81", "RBI reference rates", 200));
        assertThat(r.get("imported").asInt()).isZero();
        assertThat(r.get("errors").get(0).asText()).contains("already use");
    }

    @Test void aMemberWithoutAccountingRightsCannotImportRates() throws Exception {
        assertThat(status(call(post(BASE + "/exchange-rates/import"), memberToken(), workspaceId, "{\"csv\":\"USD,2026-03-01,80\",\"source\":\"RBI\"}"))).isIn(403, 404);
    }

    @Test void clearingTheCurrencyOnAForeignDraftMakesItABaseCurrencyInvoiceAgain() throws Exception {
        rate("USD", "2026-03-01", "80.00");
        String c = customer();
        String id = parse(owner(post(BASE + "/invoices"), "{\"partyId\":\"" + c + "\",\"issueDate\":\"2026-03-02\",\"currency\":\"USD\",\"lines\":[{\"description\":\"w\",\"quantity\":1,\"unitPrice\":10.00,\"accountId\":\"" + ids.get("4100") + "\"}]}", 201)).get("id").asText();
        owner(put(BASE + "/invoices/" + id), "{\"partyId\":\"" + c + "\",\"issueDate\":\"2026-03-02\",\"currency\":\"INR\",\"lines\":[{\"description\":\"w\",\"quantity\":1,\"unitPrice\":10.00,\"accountId\":\"" + ids.get("4100") + "\"}]}", 200);
        owner(post(BASE + "/invoices/" + id + "/issue"), null, 200);
        assertThat(bal("1200")).isEqualByComparingTo("10.00");                                     // booked 1:1, not at 80
        assertThat(parse(owner(get(BASE + "/invoices/" + id), null, 200)).get("invoice").get("currency").asText()).isEqualTo("INR");
    }

    @Test void aSecondRevaluationAfterSettlementStillReconcilesAndPartReceiptsInReverseOrderDoNotDrift() throws Exception {
        rate("USD", "2026-03-01", "83.3333");
        rate("USD", "2026-12-01", "90.00");
        rate("USD", "2026-12-15", "91.00");
        String c = customer();
        String id = invoice(c, "2026-03-02", "100.00", "USD", 200);                                // 8,333.33 INR
        owner(post(BASE + "/fx/revalue"), "{\"currency\":\"USD\",\"asOf\":\"2026-12-01\",\"unrealisedAccountId\":\"" + ids.get("4900") + "\"}", 200);
        // Part receipts entered out of date order: the later one first.
        owner(post(BASE + "/invoices/" + id + "/receipts"), receipt("2026-12-10", "50.00", "4500.00", true), 201);
        owner(post(BASE + "/invoices/" + id + "/receipts"), receipt("2026-12-05", "50.00", "4400.00", true), 201);
        JsonNode mid = parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-12-07"), null, 200));
        assertThat(mid.get("reconciled").asBoolean()).as(mid.toString()).isTrue();
        owner(post(BASE + "/fx/revalue"), "{\"currency\":\"USD\",\"asOf\":\"2026-12-15\",\"unrealisedAccountId\":\"" + ids.get("4900") + "\"}", 200);
        JsonNode end = parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-12-31"), null, 200));
        assertThat(end.get("reconciled").asBoolean()).as(end.toString()).isTrue();
        assertThat(d(end.get("totals").get("total"))).isEqualByComparingTo("0");
        assertThat(bal("1120")).isEqualByComparingTo("8900.00");
    }

    @Test void theTaxSummaryCountsAForeignInvoiceInTheBaseCurrency() throws Exception {
        rate("USD", "2026-03-01", "80.00");
        String c = customer();
        String code = parse(owner(post(BASE + "/tax-codes"), "{\"name\":\"GST 10\",\"rate\":10,\"kind\":\"SALES\",\"accountId\":\"" + ids.get("2200") + "\"}", 201)).get("id").asText();
        String id = parse(owner(post(BASE + "/invoices"), "{\"partyId\":\"" + c + "\",\"issueDate\":\"2026-03-02\",\"currency\":\"USD\",\"lines\":[{\"description\":\"w\",\"quantity\":1,\"unitPrice\":100.00,\"accountId\":\"" + ids.get("4100") + "\",\"taxCodeId\":\"" + code + "\"}]}", 201)).get("id").asText();
        owner(post(BASE + "/invoices/" + id + "/issue"), null, 200);
        JsonNode t = parse(owner(get(BASE + "/reports/tax-summary?from=2026-01-01&to=2026-12-31"), null, 200));
        assertThat(d(t.get("rows").get(0).get("base"))).isEqualByComparingTo("8000");
        assertThat(d(t.get("rows").get(0).get("tax"))).isEqualByComparingTo("800");                                 // 100 USD net and 10 USD tax at 80, not 100 and 10
    }

    @Test void revaluingAfterAPartReceiptLeavesTheBankAloneAndOnlyAdjustsWhatIsStillOwed() throws Exception {
        rate("USD", "2026-03-01", "80.00");
        rate("USD", "2026-12-01", "90.00");
        String c = customer();
        String id = invoice(c, "2026-03-02", "100.00", "USD", 200);
        owner(post(BASE + "/invoices/" + id + "/receipts"), receipt("2026-03-10", "40.00", "3200.00", false), 201);   // 40 USD at the booked rate
        assertThat(bal("1200")).isEqualByComparingTo("4800.00");
        owner(post(BASE + "/fx/revalue"), "{\"currency\":\"USD\",\"asOf\":\"2026-12-01\",\"unrealisedAccountId\":\"" + ids.get("4900") + "\"}", 200);
        assertThat(bal("1120")).isEqualByComparingTo("3200.00");                                   // the bank is a base-currency balance: untouched
        assertThat(bal("1200")).isEqualByComparingTo("5400.00");                                   // the 60 USD still owed, at 90
        assertThat(bal("4900")).isEqualByComparingTo("-600.00");
    }

    @Test void aBillSettledBetweenTwoRevaluationsStillReconcilesInPayablesAgeing() throws Exception {
        rate("USD", "2026-03-01", "80.00");
        rate("USD", "2026-12-01", "90.00");
        rate("USD", "2026-12-15", "91.00");
        String v = vendor();
        String id = bill(v, "2026-03-02", "100.00", "USD");
        owner(post(BASE + "/fx/revalue"), "{\"currency\":\"USD\",\"asOf\":\"2026-12-01\",\"unrealisedAccountId\":\"" + ids.get("4900") + "\"}", 200);
        owner(post(BASE + "/bills/" + id + "/payments"), "{\"date\":\"2026-12-05\",\"amount\":100.00,\"bankAccountId\":\"" + ids.get("1120") + "\",\"baseAmount\":9000.00,\"gainLossAccountId\":\"" + ids.get("4900") + "\"}", 201);
        owner(post(BASE + "/fx/revalue"), "{\"currency\":\"USD\",\"asOf\":\"2026-12-15\",\"unrealisedAccountId\":\"" + ids.get("4900") + "\"}", 200);
        JsonNode a = parse(owner(get(BASE + "/reports/payables-ageing?asOf=2026-12-31"), null, 200));
        assertThat(a.get("reconciled").asBoolean()).as(a.toString()).isTrue();
        assertThat(d(a.get("totals").get("total"))).isEqualByComparingTo("0");
    }

    @Test void openBalancesAreListedPerPartyAndCurrencyAtTheirBookedValue() throws Exception {
        rate("USD", "2026-03-01", "80.00");
        String c = customer();
        String id = invoice(c, "2026-03-02", "100.00", "USD", 200);
        invoice(c, "2026-03-03", "50.00", "USD", 200);
        invoice(c, "2026-03-04", "50.00", null, 200);
        owner(post(BASE + "/invoices/" + id + "/receipts"), receipt("2026-03-10", "40.00", "3200.00", true), 201);
        JsonNode r = parse(owner(get(BASE + "/reports/receivables-by-currency?asOf=2026-03-31"), null, 200));
        assertThat(r.get("rows")).hasSize(2);
        JsonNode usd = null, inr = null;
        for (JsonNode x : r.get("rows")) { if ("USD".equals(x.get("currency").asText())) usd = x; else inr = x; }
        assertThat(d(usd.get("outstanding"))).isEqualByComparingTo("110.00");                       // 100 + 50 less the 40 received
        assertThat(d(usd.get("baseValue"))).isEqualByComparingTo("8800.00");                        // 150 booked at 80 = 12,000, less 40 carried at 80 = 3,200
        assertThat(usd.get("documents").asInt()).isEqualTo(2);
        assertThat(d(inr.get("outstanding"))).isEqualByComparingTo("50.00");
        assertThat(r.get("totals")).hasSize(2);
        // Everything the report shows in base currency agrees with the ageing report, which is proved against the ledger.
        JsonNode a = parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-03-31"), null, 200));
        assertThat(d(a.get("totals").get("total"))).isEqualByComparingTo(d(usd.get("baseValue")).add(d(inr.get("baseValue"))));
        assertThat(parse(owner(get(BASE + "/reports/receivables-by-currency?asOf=2026-03-01"), null, 200)).get("rows")).isEmpty();
        // A bill appears on the payables side only.
        String v = vendor();
        bill(v, "2026-03-05", "10.00", "USD");
        JsonNode p = parse(owner(get(BASE + "/reports/payables-by-currency?asOf=2026-03-31"), null, 200));
        assertThat(p.get("rows")).hasSize(1);
        assertThat(d(p.get("rows").get(0).get("baseValue"))).isEqualByComparingTo("800.00");
    }

    @Test void foreignDocumentsStayInsideTheirWorkspace() throws Exception {
        rate("USD", "2026-03-01", "80.00");
        String c = customer();
        String id = invoice(c, "2026-03-02", "10.00", "USD", 200);
        assertThat(status(call(get(BASE + "/invoices/" + id), ownerToken(), otherWorkspaceId, null))).isIn(403, 404);
    }
}
