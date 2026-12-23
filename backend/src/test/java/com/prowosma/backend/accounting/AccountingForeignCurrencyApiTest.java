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

/** Multi-currency journals (ACC-011): dated sourced rates, conversion that balances, revaluation, realised difference. Base currency is INR. */
class AccountingForeignCurrencyApiTest extends TwoWorkspaceTestBase {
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
        return "{\"date\":\"" + date + "\",\"memo\":\"accrual\",\"lines\":[{\"accountId\":\"" + ids.get(debitCode) + "\",\"debit\":" + amount + "},{\"accountId\":\"" + ids.get(creditCode) + "\",\"credit\":" + amount + "}]}";
    }
    String posted(String body) throws Exception { return parse(owner(post(BASE + "/journals"), body, 201)).get("id").asText(); }
    String S = BASE + "/scheduled-reversals";
    JsonNode schedule(String id, String date, int expect) throws Exception { return parse(owner(post(BASE + "/journals/" + id + "/schedule-reversal"), "{\"date\":\"" + date + "\"}", expect)); }
    JsonNode run() throws Exception { return parse(owner(post(S + "/run"), null, 200)); }
    BigDecimalHolder bal(String code) throws Exception {
        for (JsonNode r : parse(owner(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), null, 200)).get("rows"))
            if (r.get("code").asText().equals(code)) return new BigDecimalHolder(r.get("debit").decimalValue().subtract(r.get("credit").decimalValue()));
        return new BigDecimalHolder(java.math.BigDecimal.ZERO);
    }
    record BigDecimalHolder(java.math.BigDecimal v) {}

    void rate(String cur, String date, String rate, int expect) throws Exception {
        owner(post(BASE + "/exchange-rates"), "{\"currency\":\"" + cur + "\",\"date\":\"" + date + "\",\"rate\":" + rate + ",\"source\":\"RBI reference rate\"}", expect);
    }
    String fx(String cur, String date, String lines, int expect) throws Exception {
        return owner(post(BASE + "/journals/foreign"), "{\"currency\":\"" + cur + "\",\"date\":\"" + date + "\",\"memo\":\"fx\",\"lines\":" + lines + "}", expect);
    }
    String line(String code, String debit, String credit) {
        return "{\"accountId\":\"" + ids.get(code) + "\"," + (debit != null ? "\"debit\":" + debit : "\"credit\":" + credit) + "}";
    }
    String two(String dr, String cr, String amount) { return "[" + line(dr, amount, null) + "," + line(cr, null, amount) + "]"; }
    JsonNode reval(String cur, String asOf, String reverseOn, int expect) throws Exception {
        return parse(owner(post(BASE + "/fx/revalue"), "{\"currency\":\"" + cur + "\",\"asOf\":\"" + asOf + "\",\"unrealisedAccountId\":\"" + ids.get("4900") + "\"" + (reverseOn == null ? "" : ",\"reverseOn\":\"" + reverseOn + "\"") + "}", expect));
    }

    @Test void aRateNeedsASourceAndAnEntryIsRefusedWithoutOne() throws Exception {
        fx("USD", "2026-03-05", two("1120", "4200", "100.00"), 409);                                  // no rate at all: refused, never guessed
        owner(post(BASE + "/exchange-rates"), "{\"currency\":\"USD\",\"date\":\"2026-03-01\",\"rate\":83.1234}", 400);   // no source
        rate("INR", "2026-03-01", "1", 400);                                                           // the base currency has no rate
        rate("USD", "2026-03-01", "0", 400);
        rate("USD", "2026-03-01", "83.1234", 201);
        fx("USD", "2026-02-28", two("1120", "4200", "100.00"), 409);                                  // before the first rate
        fx("USD", "2026-05-15", two("1120", "4200", "100.00"), 409);                                  // rate is more than 31 days old
        fx("USD", "2026-03-05", "[" + line("1120", "100.00", null) + "," + line("4200", null, "99.00") + "]", 400);   // does not balance in USD
        fx("USD", "2026-03-05", two("1120", "4200", "100.005"), 400);                                 // USD has two decimals
    }

    @Test void aForeignEntryKeepsBothAmountsAndBalancesInTheBaseCurrency() throws Exception {
        rate("USD", "2026-03-01", "83.1234", 201);
        JsonNode e = parse(fx("USD", "2026-03-05", two("1120", "4200", "100.00"), 201));
        assertThat(e.get("currency").asText()).isEqualTo("INR");
        assertThat(e.get("foreignCurrency").asText()).isEqualTo("USD");
        assertThat(e.get("lines").get(0).get("debit").decimalValue()).isEqualByComparingTo("8312.34");
        assertThat(e.get("lines").get(0).get("foreignDebit").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(e.get("lines").get(1).get("credit").decimalValue()).isEqualByComparingTo("8312.34");
        assertThat(bal("1120").v()).isEqualByComparingTo("8312.34");
        // a rate that entries have used can't be changed
        rate("USD", "2026-03-01", "90", 409);
    }

    @Test void centRoundingIsMovedToOneLineAndRecorded_nothingIsLeftUnbalanced() throws Exception {
        rate("EUR", "2026-03-01", "0.333333", 201);
        String lines = "[" + line("5300", "10.01", null) + "," + line("5400", "10.01", null) + "," + line("1120", null, "20.02") + "]";
        JsonNode e = parse(fx("EUR", "2026-03-05", lines, 201));
        java.math.BigDecimal d = java.math.BigDecimal.ZERO, c = java.math.BigDecimal.ZERO;
        for (JsonNode l : e.get("lines")) { d = d.add(l.get("debit").decimalValue()); c = c.add(l.get("credit").decimalValue()); }
        assertThat(d).isEqualByComparingTo(c);
        assertThat(e.get("roundingAdjustment").decimalValue()).isEqualByComparingTo("0.01");
        assertThat(e.get("lines").get(2).get("foreignCredit").decimalValue()).isEqualByComparingTo("20.02");   // the typed foreign amount is untouched
    }

    @Test void revaluationMovesTheBaseValueToTheClosingRate_andTheUnrealisedPartIsReversedOnItsDate() throws Exception {
        rate("USD", "2026-03-01", "83.1234", 201);
        rate("USD", "2026-03-31", "84.00", 201);
        fx("USD", "2026-03-05", two("1120", "4200", "100.00"), 201);
        JsonNode r = reval("USD", "2026-03-31", "2026-04-01", 200);
        assertThat(r.get("unrealised").get("kind").asText()).isEqualTo("REVALUATION");
        assertThat(bal("1120").v()).isEqualByComparingTo("8400.00");                // 100 USD x 84.00
        assertThat(bal("4900").v()).isEqualByComparingTo("-87.66");                 // gain (credit)
        assertThat(r.get("realised").isNull()).isTrue();
        // the same day again returns the same entry and posts nothing new
        assertThat(reval("USD", "2026-03-31", null, 200).get("unrealisedPosted").asBoolean()).isFalse();     // already at the closing rate: nothing new to post
        assertThat(bal("1120").v()).isEqualByComparingTo("8400.00");
        // reversal on 1 April puts the books back to the entered amounts
        assertThat(parse(owner(post(S + "/run"), null, 200)).get("done").asInt()).isEqualTo(1);
        assertThat(bal("1120").v()).isEqualByComparingTo("8312.34");
        assertThat(bal("4900").v()).isEqualByComparingTo("0");
    }

    @Test void aBalanceSettledInForeignCurrencyBooksItsRealisedDifference_once() throws Exception {
        rate("USD", "2026-03-01", "83.1234", 201);
        rate("USD", "2026-04-05", "85.00", 201);
        fx("USD", "2026-03-05", two("1120", "4200", "100.00"), 201);       // received 100 USD worth 8312.34
        fx("USD", "2026-04-06", two("5900", "1120", "100.00"), 201);       // spent 100 USD worth 8500.00
        assertThat(bal("1120").v()).isEqualByComparingTo("-187.66");      // nothing left in USD but the base balance is not zero
        JsonNode r = reval("USD", "2026-04-10", null, 200);
        assertThat(r.get("realised").get("kind").asText()).isEqualTo("FX_REALISED");
        assertThat(r.get("unrealised").isNull()).isTrue();
        assertThat(bal("1120").v()).isEqualByComparingTo("0");
        assertThat(bal("4900").v()).isEqualByComparingTo("-187.66");
        assertThat(reval("USD", "2026-04-10", null, 200).get("realisedPosted").asBoolean()).isFalse();       // asking again books nothing twice
        assertThat(bal("4900").v()).isEqualByComparingTo("-187.66");
    }

    @Test void aLateEntryDatedBeforeAnEarlierRevaluationCanBeRevaluedAgain() throws Exception {
        rate("USD", "2026-03-01", "83.1234", 201);
        rate("USD", "2026-03-31", "84.00", 201);
        fx("USD", "2026-03-05", two("1120", "4200", "100.00"), 201);
        reval("USD", "2026-03-31", null, 200);
        assertThat(bal("1120").v()).isEqualByComparingTo("8400.00");
        fx("USD", "2026-03-10", two("1120", "4200", "50.00"), 201);       // a backdated entry arrives after the revaluation was run
        reval("USD", "2026-03-31", null, 200);                            // asking again posts only the new difference, not a conflict
        assertThat(bal("1120").v()).isEqualByComparingTo("12600.00");     // 150 USD x 84.00
    }

    @Test void gainsAndLossesGoToAnIncomeOrExpenseAccountOnly_andARealisedDifferenceCannotBeReversed() throws Exception {
        rate("USD", "2026-03-01", "83.1234", 201);
        owner(post(BASE + "/fx/revalue"), "{\"currency\":\"USD\",\"asOf\":\"2026-03-05\",\"unrealisedAccountId\":\"" + ids.get("1120") + "\"}", 400);
        rate("USD", "2026-04-05", "85.00", 201);
        fx("USD", "2026-03-05", two("1120", "4200", "100.00"), 201);
        fx("USD", "2026-04-06", two("5900", "1120", "100.00"), 201);
        String id = reval("USD", "2026-04-10", null, 200).get("realised").get("id").asText();
        owner(post(BASE + "/journals/" + id + "/reverse"), "{\"date\":\"2026-04-11\"}", 409);
    }

    @Test void ratesAndEntriesBelongToOneWorkspace() throws Exception {
        rate("USD", "2026-03-01", "83.1234", 201);
        MvcResult r = call(get(BASE + "/exchange-rates"), otherOwnerToken(), otherWorkspaceId, null);
        assertThat(r.getResponse().getContentAsString()).doesNotContain("83.1234");
    }

    @Test void entriesWithoutAForeignCurrencyAreUnchanged() throws Exception {
        JsonNode e = parse(owner(post(BASE + "/journals"), entry("2026-03-05", "1120", "4200", "500.00"), 201));
        assertThat(e.get("foreignCurrency") == null || e.get("foreignCurrency").isNull()).isTrue();
    }
}
