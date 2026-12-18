package com.prowosma.backend.accounting;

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

/** Native accounting end to end through the HTTP API with an embedded database: posting rules, idempotency, locks, reversal, reports, roles and tenant isolation. */
class AccountingApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/accounting";
    static final String[] COLLECTIONS = {"acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts", "workspace_configs"};

    @Autowired ObjectMapper om;
    Map<String, String> ids = new HashMap<>();   // account code -> id

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        ids.clear();
        assertThat(call(post(BASE + "/accounts/seed-default"), ownerToken(), workspaceId, null).getResponse().getStatus()).isEqualTo(201);
        for (JsonNode a : json(call(get(BASE + "/accounts"), ownerToken(), workspaceId, null))) ids.put(a.get("code").asText(), a.get("id").asText());
        assertThat(call(post(BASE + "/fiscal-years"), ownerToken(), workspaceId, "{\"name\":\"FY 2026\",\"startDate\":\"2026-01-01\",\"endDate\":\"2026-12-31\"}").getResponse().getStatus()).isEqualTo(201);
    }

    // ── helpers ──
    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    /** Parses with exact decimals, so "1000.50" stays "1000.50" instead of becoming the double 1000.5. */
    JsonNode parse(String s) throws Exception { return om.readerFor(JsonNode.class).with(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readValue(s); }
    JsonNode json(MvcResult r) throws Exception { return parse(r.getResponse().getContentAsString()); }
    int status(MvcResult r) { return r.getResponse().getStatus(); }
    String owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        assertThat(status(r)).as(r.getResponse().getContentAsString()).isEqualTo(expect);
        return r.getResponse().getContentAsString();
    }
    String entry(String date, String key, String debitCode, String creditCode, String amount) {
        return "{\"date\":\"" + date + "\",\"memo\":\"test\",\"idempotencyKey\":" + (key == null ? "null" : "\"" + key + "\"") + ",\"lines\":[" +
                "{\"accountId\":\"" + ids.get(debitCode) + "\",\"debit\":" + amount + "},{\"accountId\":\"" + ids.get(creditCode) + "\",\"credit\":" + amount + "}]}";
    }
    JsonNode posted(String body) throws Exception { return parse(owner(post(BASE + "/journals"), body, 201)); }
    JsonNode rejected(String body, int status, String code) throws Exception {
        MvcResult r = call(post(BASE + "/journals"), ownerToken(), workspaceId, body);
        assertThat(status(r)).as(r.getResponse().getContentAsString()).isEqualTo(status);
        JsonNode j = json(r);
        assertThat(j.get("code").asText()).isEqualTo(code);
        return j;
    }
    long entryCount() { return mongoTemplate.count(new Query(), "acc_journal_entries"); }

    // ── setup ──
    @Test void starterChartIsCreatedOnceAndOnlyInAnEmptyWorkspace() throws Exception {
        assertThat(ids).containsKeys("1110", "2100", "3200", "4100", "5300");
        String again = owner(post(BASE + "/accounts/seed-default"), null, 409);
        assertThat(again).contains("CHART_EXISTS");
    }

    @Test void accountCodesAreUniqueAndGroupsMustMatchTheirChildren() throws Exception {
        owner(post(BASE + "/accounts"), "{\"code\":\"1110\",\"name\":\"Dup\",\"rootType\":\"ASSET\"}", 409);
        owner(post(BASE + "/accounts"), "{\"code\":\"1111\",\"name\":\"Petty cash\",\"rootType\":\"ASSET\",\"parentId\":\"" + ids.get("1100") + "\"}", 201);
        // a liability can't sit under an asset group
        owner(post(BASE + "/accounts"), "{\"code\":\"2999\",\"name\":\"Odd\",\"rootType\":\"LIABILITY\",\"parentId\":\"" + ids.get("1100") + "\"}", 400);
        // an account that isn't a group can't be a parent
        owner(post(BASE + "/accounts"), "{\"code\":\"1112\",\"name\":\"Odd\",\"rootType\":\"ASSET\",\"parentId\":\"" + ids.get("1110") + "\"}", 400);
        owner(post(BASE + "/accounts"), "{\"code\":\"bad code!\",\"name\":\"x\",\"rootType\":\"ASSET\"}", 400);
        owner(post(BASE + "/accounts"), "{\"code\":\"9000\",\"name\":\"x\",\"rootType\":\"PROFIT\"}", 400);
    }

    @Test void fiscalYearsCanNotOverlapOrExceedAYear() throws Exception {
        owner(post(BASE + "/fiscal-years"), "{\"name\":\"Overlap\",\"startDate\":\"2026-06-01\",\"endDate\":\"2027-05-31\"}", 409);
        owner(post(BASE + "/fiscal-years"), "{\"name\":\"Too long\",\"startDate\":\"2028-01-01\",\"endDate\":\"2029-06-30\"}", 400);
        owner(post(BASE + "/fiscal-years"), "{\"name\":\"Backwards\",\"startDate\":\"2028-01-01\",\"endDate\":\"2027-12-31\"}", 400);
        owner(post(BASE + "/fiscal-years"), "{\"name\":\"FY 2027\",\"startDate\":\"2027-01-01\",\"endDate\":\"2027-12-31\"}", 201);
        owner(post(BASE + "/fiscal-years"), "{\"name\":\"FY 2027\",\"startDate\":\"2030-01-01\",\"endDate\":\"2030-12-31\"}", 409);
    }

    // ── posting ──
    @Test void aBalancedEntryIsPostedAndNumbered() throws Exception {
        String raw = owner(post(BASE + "/journals"), entry("2026-04-10", "k-1", "1120", "4100", "1000.50"), 201);
        assertThat(raw).contains("\"total\":1000.50").contains("\"debit\":1000.50").contains("\"credit\":0.00");   // always the currency's decimals
        JsonNode e = parse(raw);
        assertThat(e.get("label").asText()).isEqualTo("JE-000001");
        assertThat(e.get("kind").asText()).isEqualTo("MANUAL");
        assertThat(e.get("total").decimalValue()).isEqualByComparingTo("1000.50");
        assertThat(posted(entry("2026-04-11", "k-2", "5300", "1120", "200")).get("label").asText()).isEqualTo("JE-000002");
        // amounts are stored as real decimals, not text or binary floating point
        org.bson.Document stored = mongoTemplate.getCollection("acc_journal_entries").find().first();
        assertThat(((org.bson.Document) ((List<?>) stored.get("lines")).get(0)).get("debit")).isInstanceOf(org.bson.types.Decimal128.class);
    }

    @Test void invalidEntriesAreRefusedAndNothingIsStored() throws Exception {
        String a = ids.get("1120"), b = ids.get("4100");
        rejected("{\"date\":\"2026-04-10\",\"lines\":[{\"accountId\":\"" + a + "\",\"debit\":100},{\"accountId\":\"" + b + "\",\"credit\":99}]}", 400, "UNBALANCED");
        rejected("{\"date\":\"2026-04-10\",\"lines\":[{\"accountId\":\"" + a + "\",\"debit\":100}]}", 400, "TOO_FEW_LINES");
        rejected("{\"date\":\"2026-04-10\",\"lines\":[{\"accountId\":\"" + a + "\",\"debit\":100.001},{\"accountId\":\"" + b + "\",\"credit\":100.001}]}", 400, "AMOUNT_PRECISION");
        rejected("{\"date\":\"2026-04-10\",\"lines\":[{\"accountId\":\"" + ids.get("1000") + "\",\"debit\":100},{\"accountId\":\"" + b + "\",\"credit\":100}]}", 400, "ACCOUNT_GROUP");
        rejected("{\"date\":\"2026-04-10\",\"lines\":[{\"accountId\":\"does-not-exist\",\"debit\":100},{\"accountId\":\"" + b + "\",\"credit\":100}]}", 400, "ACCOUNT_UNKNOWN");
        rejected("{\"date\":\"10-04-2026\",\"lines\":[{\"accountId\":\"" + a + "\",\"debit\":100},{\"accountId\":\"" + b + "\",\"credit\":100}]}", 400, "DATE_FORMAT");
        rejected(entry("2027-02-01", null, "1120", "4100", "5"), 409, "NO_FISCAL_YEAR");
        assertThat(entryCount()).isZero();
    }

    @Test void anArchivedAccountCanNotBePostedTo() throws Exception {
        owner(put(BASE + "/accounts/" + ids.get("5900")), "{\"active\":false}", 200);
        rejected(entry("2026-04-10", null, "5900", "1120", "10"), 400, "ACCOUNT_ARCHIVED");
        owner(put(BASE + "/accounts/" + ids.get("5900")), "{\"active\":true}", 200);
        posted(entry("2026-04-10", null, "5900", "1120", "10"));
    }

    @Test void postingTwiceWithTheSameKeyCreatesOneEntry() throws Exception {
        JsonNode first = posted(entry("2026-04-10", "pay-77", "1120", "4100", "500"));
        JsonNode second = posted(entry("2026-04-10", "pay-77", "1120", "4100", "500"));
        assertThat(second.get("id").asText()).isEqualTo(first.get("id").asText());
        assertThat(entryCount()).isEqualTo(1);
        // same key, different content: refused, not silently ignored
        rejected(entry("2026-04-10", "pay-77", "1120", "4100", "501"), 409, "IDEMPOTENCY_KEY_REUSED");
        assertThat(entryCount()).isEqualTo(1);
    }

    @Test void theIdempotencyKeyHeaderWorksToo() throws Exception {
        MvcResult a = mvc.perform(post(BASE + "/journals").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId)
                .header("Idempotency-Key", "hdr-1").contentType(MediaType.APPLICATION_JSON).content(entry("2026-04-10", null, "1120", "4100", "9"))).andReturn();
        MvcResult b = mvc.perform(post(BASE + "/journals").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId)
                .header("Idempotency-Key", "hdr-1").contentType(MediaType.APPLICATION_JSON).content(entry("2026-04-10", null, "1120", "4100", "9"))).andReturn();
        assertThat(json(a).get("id").asText()).isEqualTo(json(b).get("id").asText());
        assertThat(entryCount()).isEqualTo(1);
    }

    @Test void manySimultaneousRequestsWithOneKeyPostExactlyOnce() throws Exception {
        String body = entry("2026-05-05", "race-1", "1120", "4100", "250.25");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<MvcResult>> results = new ArrayList<>();
        CountDownLatch go = new CountDownLatch(1);
        for (int i = 0; i < 8; i++) results.add(pool.submit(() -> { go.await(); return call(post(BASE + "/journals"), ownerToken(), workspaceId, body); }));
        go.countDown();
        Set<String> entryIds = new HashSet<>();
        for (Future<MvcResult> f : results) {
            MvcResult r = f.get(60, TimeUnit.SECONDS);
            assertThat(status(r)).as(r.getResponse().getContentAsString()).isIn(201, 409);
            if (status(r) == 201) entryIds.add(json(r).get("id").asText());
        }
        pool.shutdown();
        assertThat(entryIds).hasSize(1);
        assertThat(entryCount()).isEqualTo(1);
    }

    // ── locks ──
    @Test void theLockDateBlocksPostingOnOrBeforeItAndIsAdminOnly() throws Exception {
        owner(put(BASE + "/settings/lock-date"), "{\"lockDate\":\"2026-03-31\"}", 200);
        rejected(entry("2026-03-31", null, "1120", "4100", "5"), 409, "PERIOD_LOCKED");
        rejected(entry("2026-01-15", null, "1120", "4100", "5"), 409, "PERIOD_LOCKED");
        posted(entry("2026-04-01", null, "1120", "4100", "5"));
        owner(put(BASE + "/settings/lock-date"), "{\"lockDate\":null}", 200);
        posted(entry("2026-01-15", null, "1120", "4100", "5"));
    }

    @Test void aClosedFiscalYearBlocksPostingUntilReopened() throws Exception {
        String year = json(call(get(BASE + "/fiscal-years"), ownerToken(), workspaceId, null)).get(0).get("id").asText();
        owner(put(BASE + "/fiscal-years/" + year + "/status"), "{\"status\":\"CLOSED\"}", 200);
        rejected(entry("2026-06-01", null, "1120", "4100", "5"), 409, "FISCAL_YEAR_CLOSED");
        owner(put(BASE + "/fiscal-years/" + year + "/status"), "{\"status\":\"OPEN\"}", 200);
        posted(entry("2026-06-01", null, "1120", "4100", "5"));
    }

    @Test void theCurrencyIsFixedOnceSomethingIsPosted() throws Exception {
        owner(put(BASE + "/settings/currency"), "{\"currency\":\"USD\"}", 200);
        posted(entry("2026-06-01", null, "1120", "4100", "5"));
        owner(put(BASE + "/settings/currency"), "{\"currency\":\"EUR\"}", 409);
        owner(put(BASE + "/settings/currency"), "{\"currency\":\"ZZZZ\"}", 400);
    }

    // ── reversal ──
    @Test void aReversalCancelsTheEntryAndLeavesTheOriginalUntouched() throws Exception {
        JsonNode original = posted(entry("2026-04-10", "o-1", "1120", "4100", "1000"));
        String id = original.get("id").asText();
        JsonNode rev = parse(owner(post(BASE + "/journals/" + id + "/reverse"), "{\"date\":\"2026-04-12\",\"memo\":\"entered twice\"}", 201));
        assertThat(rev.get("kind").asText()).isEqualTo("REVERSAL");
        assertThat(rev.get("reversesId").asText()).isEqualTo(id);
        assertThat(rev.get("lines").get(0).get("credit").decimalValue()).isEqualByComparingTo("1000.00");   // was the debit
        assertThat(rev.get("lines").get(1).get("debit").decimalValue()).isEqualByComparingTo("1000.00");    // was the credit

        JsonNode shown = parse(owner(get(BASE + "/journals/" + id), null, 200));
        assertThat(shown.get("reversedById").asText()).isEqualTo(rev.get("id").asText());
        assertThat(shown.at("/entry/lines/0/debit").decimalValue()).isEqualByComparingTo("1000.00");
        assertThat(shown.at("/entry/total").decimalValue()).isEqualByComparingTo("1000.00");

        // asking again returns the same reversal; it can't be reversed twice
        JsonNode again = parse(owner(post(BASE + "/journals/" + id + "/reverse"), "{\"date\":\"2026-04-20\"}", 201));
        assertThat(again.get("id").asText()).isEqualTo(rev.get("id").asText());
        assertThat(entryCount()).isEqualTo(2);
        // a reversal can't itself be reversed
        owner(post(BASE + "/journals/" + rev.get("id").asText() + "/reverse"), "{\"date\":\"2026-04-20\"}", 409);

        // the books net to zero for both accounts and still balance
        JsonNode tb = parse(owner(get(BASE + "/reports/trial-balance?asOf=2026-12-31&includeZero=false"), null, 200));
        assertThat(tb.get("rows")).isEmpty();
        assertThat(tb.get("balanced").asBoolean()).isTrue();
    }

    @Test void aReversalFollowsTheSameDateRules() throws Exception {
        String id = posted(entry("2026-04-10", null, "1120", "4100", "40")).get("id").asText();
        owner(put(BASE + "/settings/lock-date"), "{\"lockDate\":\"2026-06-30\"}", 200);
        owner(post(BASE + "/journals/" + id + "/reverse"), "{\"date\":\"2026-06-30\"}", 409);
        owner(post(BASE + "/journals/" + id + "/reverse"), "{\"date\":\"2026-07-01\"}", 201);
        assertThat(entryCount()).isEqualTo(2);
    }

    @Test void postedEntriesHaveNoUpdateOrDeleteEndpoints() throws Exception {
        String id = posted(entry("2026-04-10", null, "1120", "4100", "40")).get("id").asText();
        for (MockHttpServletRequestBuilder b : List.of(put(BASE + "/journals/" + id), delete(BASE + "/journals/" + id), patch(BASE + "/journals/" + id))) {
            assertThat(status(call(b, ownerToken(), workspaceId, "{\"memo\":\"changed\"}"))).isIn(404, 405);
        }
        assertThat(json(call(get(BASE + "/journals/" + id), ownerToken(), workspaceId, null)).at("/entry/memo").asText()).isEqualTo("test");
    }

    // ── an account with postings keeps its identity ──
    @Test void anAccountWithPostingsCanNotChangeItsCodeOrType() throws Exception {
        posted(entry("2026-04-10", null, "1120", "4100", "40"));
        owner(put(BASE + "/accounts/" + ids.get("1120")), "{\"code\":\"1999\"}", 409);
        owner(put(BASE + "/accounts/" + ids.get("1120")), "{\"rootType\":\"EXPENSE\"}", 409);
        owner(put(BASE + "/accounts/" + ids.get("1120")), "{\"name\":\"Main bank account\"}", 200);
    }

    // ── reports ──
    @Test void theLedgerShowsOpeningBalanceAndRunningBalanceInTheAccountsNaturalDirection() throws Exception {
        posted(entry("2026-01-10", null, "1120", "3100", "5000"));      // bank +5000 (owner puts money in)
        posted(entry("2026-02-10", null, "1120", "4100", "1200.25"));   // bank +1200.25 (sale)
        posted(entry("2026-02-20", null, "5300", "1120", "700"));       // bank -700 (rent)
        JsonNode l = parse(owner(get(BASE + "/reports/general-ledger?accountId=" + ids.get("1120") + "&from=2026-02-01&to=2026-02-28"), null, 200));
        assertThat(l.get("opening").decimalValue()).isEqualByComparingTo("5000.00");
        assertThat(l.get("rows")).hasSize(2);
        assertThat(l.at("/rows/0/balance").decimalValue()).isEqualByComparingTo("6200.25");
        assertThat(l.at("/rows/1/balance").decimalValue()).isEqualByComparingTo("5500.25");
        assertThat(l.get("closing").decimalValue()).isEqualByComparingTo("5500.25");
        // a credit-normal account (income) grows with credits
        JsonNode inc = parse(owner(get(BASE + "/reports/general-ledger?accountId=" + ids.get("4100") + "&to=2026-12-31"), null, 200));
        assertThat(inc.get("closing").decimalValue()).isEqualByComparingTo("1200.25");
    }

    @Test void theTrialBalanceAlwaysBalancesAndSplitsByNormalSide() throws Exception {
        posted(entry("2026-01-10", null, "1120", "3100", "5000"));
        posted(entry("2026-02-10", null, "1120", "4100", "1200.25"));
        posted(entry("2026-02-20", null, "5300", "1120", "700"));
        posted(entry("2026-03-05", null, "5300", "2100", "300"));
        String rawTb = owner(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), null, 200);
        // The server always writes amounts at the currency's scale. (Jackson's own tree reader strips trailing zeros, which is why the tests compare parsed values by value.)
        assertThat(rawTb).contains("\"totalDebit\":6500.25").doesNotContain("E+");
        JsonNode tb = parse(rawTb);
        assertThat(tb.get("balanced").asBoolean()).isTrue();
        assertThat(tb.get("totalDebit").decimalValue()).isEqualByComparingTo(tb.get("totalCredit").decimalValue());
        assertThat(tb.get("totalDebit").decimalValue()).isEqualByComparingTo("6500.25");   // bank 5500.25 + rent 1000.00
        Map<String, String> side = new HashMap<>();
        for (JsonNode r : tb.get("rows")) side.put(r.get("code").asText(), r.get("debit").decimalValue().signum() > 0 ? "D" : "C");
        assertThat(side).containsEntry("1120", "D").containsEntry("5300", "D").containsEntry("3100", "C").containsEntry("4100", "C").containsEntry("2100", "C");
        assertThat(side).doesNotContainKey("1000");   // group accounts hold no postings
    }

    @Test void profitAndLossCoversOnlyThePeriodAndTheBalanceSheetAlwaysBalances() throws Exception {
        posted(entry("2026-01-02", null, "1120", "3100", "5000"));
        posted(entry("2026-02-10", null, "1120", "4100", "1200.25"));
        posted(entry("2026-02-20", null, "5300", "1120", "700"));
        posted(entry("2026-03-05", null, "5300", "2100", "300"));
        JsonNode pl = parse(owner(get(BASE + "/reports/profit-and-loss?from=2026-01-01&to=2026-12-31"), null, 200));
        assertThat(pl.get("income").get("total").decimalValue()).isEqualByComparingTo("1200.25");
        assertThat(pl.get("expense").get("total").decimalValue()).isEqualByComparingTo("1000");
        assertThat(pl.get("netProfit").decimalValue()).isEqualByComparingTo("200.25");
        JsonNode feb = parse(owner(get(BASE + "/reports/profit-and-loss?from=2026-02-01&to=2026-02-28"), null, 200));
        assertThat(feb.get("netProfit").decimalValue()).isEqualByComparingTo("500.25");   // March expense is outside the period
        assertThat(feb.get("income").get("rows")).hasSize(1);

        String rawBs = owner(get(BASE + "/reports/balance-sheet?asOf=2026-12-31"), null, 200);
        assertThat(rawBs).doesNotContain("E+");
        JsonNode bs = parse(rawBs);
        assertThat(bs.get("balanced").asBoolean()).isTrue();
        assertThat(bs.get("assets").get("total").decimalValue()).isEqualByComparingTo("5500.25");
        assertThat(bs.get("liabilities").get("total").decimalValue()).isEqualByComparingTo("300");
        assertThat(bs.get("equity").get("total").decimalValue()).isEqualByComparingTo("5000");
        assertThat(bs.get("earnings").decimalValue()).isEqualByComparingTo("200.25");
        JsonNode early = parse(owner(get(BASE + "/reports/balance-sheet?asOf=2026-01-31"), null, 200));
        assertThat(early.get("balanced").asBoolean()).isTrue();
        assertThat(early.get("assets").get("total").decimalValue()).isEqualByComparingTo("5000");
        owner(get(BASE + "/reports/profit-and-loss?from=2026-05-01&to=2026-04-01"), null, 400);
    }

    @Test void closingTheYearMovesProfitToEquityKeepsTheBalanceSheetBalancedAndCanBeUndone() throws Exception {
        posted(entry("2026-01-02", null, "1120", "3100", "5000"));
        posted(entry("2026-02-10", null, "1120", "4100", "1200.25"));
        posted(entry("2026-02-20", null, "5300", "1120", "700"));
        String yearId = parse(owner(get(BASE + "/fiscal-years"), null, 200)).get(0).get("id").asText();
        String eq = ids.get("3100"), income = ids.get("4100"), bank = ids.get("1120");

        // not an equity account / not a real account
        owner(post(BASE + "/fiscal-years/" + yearId + "/close"), "{\"closingAccountId\":\"" + income + "\"}", 400);
        owner(post(BASE + "/fiscal-years/" + yearId + "/close"), "{}", 400);
        // closing needs the same permission as managing periods
        assertThat(status(call(post(BASE + "/fiscal-years/" + yearId + "/close"), memberToken(), workspaceId, "{\"closingAccountId\":\"" + eq + "\"}"))).isEqualTo(403);

        JsonNode closed = parse(owner(post(BASE + "/fiscal-years/" + yearId + "/close"), "{\"closingAccountId\":\"" + eq + "\"}", 200));
        assertThat(closed.get("status").asText()).isEqualTo("CLOSED");
        String closingId = closed.get("closingEntryId").asText();
        // asking again is the same answer, not a second closing entry
        assertThat(parse(owner(post(BASE + "/fiscal-years/" + yearId + "/close"), "{\"closingAccountId\":\"" + eq + "\"}", 200)).get("closingEntryId").asText()).isEqualTo(closingId);

        JsonNode entry = parse(owner(get(BASE + "/journals/" + closingId), null, 200)).get("entry");
        assertThat(entry.get("kind").asText()).isEqualTo("CLOSING");
        assertThat(entry.get("date").asText()).isEqualTo("2026-12-31");
        assertThat(entry.get("total").decimalValue()).isEqualByComparingTo("1200.25");   // income 1200.25 debited; expense 700 credited; 500.25 to equity; each side totals 1200.25

        // the year's own profit and loss is unchanged by the closing entry; the balance sheet now shows the profit inside equity with nothing left over
        assertThat(parse(owner(get(BASE + "/reports/profit-and-loss?from=2026-01-01&to=2026-12-31"), null, 200)).get("netProfit").decimalValue()).isEqualByComparingTo("500.25");
        JsonNode bs = parse(owner(get(BASE + "/reports/balance-sheet?asOf=2026-12-31"), null, 200));
        assertThat(bs.get("balanced").asBoolean()).isTrue();
        assertThat(bs.get("earnings").decimalValue()).isEqualByComparingTo("0");
        assertThat(bs.get("equity").get("total").decimalValue()).isEqualByComparingTo("5500.25");
        // the trial balance after closing has no income or expense left
        JsonNode tb = parse(owner(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), null, 200));
        for (JsonNode r : tb.get("rows")) assertThat(r.get("code").asText()).isNotIn("4100", "5300");

        // the year is closed, so nothing posts into it, and the closing entry can't be reversed on its own or by reopening through the plain status call
        owner(post(BASE + "/journals"), entry("2026-06-01", "late", "1120", "4100", "10"), 409);
        owner(post(BASE + "/journals/" + closingId + "/reverse"), "{\"date\":\"2026-12-31\"}", 409);
        owner(put(BASE + "/fiscal-years/" + yearId + "/status"), "{\"status\":\"OPEN\"}", 409);

        // reopening reverses the closing entry and puts income and expense back
        JsonNode reopened = parse(owner(post(BASE + "/fiscal-years/" + yearId + "/reopen"), "{}", 200));
        assertThat(reopened.get("status").asText()).isEqualTo("OPEN");
        assertThat(reopened.path("closingEntryId").isNull() || reopened.path("closingEntryId").isMissingNode()).isTrue();
        JsonNode tb2 = parse(owner(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), null, 200));
        java.util.Set<String> codes = new java.util.HashSet<>();
        for (JsonNode r : tb2.get("rows")) codes.add(r.get("code").asText());
        assertThat(codes).contains("4100", "5300");
        assertThat(parse(owner(get(BASE + "/reports/profit-and-loss?from=2026-01-01&to=2026-12-31"), null, 200)).get("netProfit").decimalValue()).isEqualByComparingTo("500.25");

        // and the year can be closed again, as a new closing entry
        JsonNode again = parse(owner(post(BASE + "/fiscal-years/" + yearId + "/close"), "{\"closingAccountId\":\"" + eq + "\"}", 200));
        assertThat(again.get("closingEntryId").asText()).isNotEqualTo(closingId);
        assertThat(parse(owner(get(BASE + "/reports/balance-sheet?asOf=2026-12-31"), null, 200)).get("balanced").asBoolean()).isTrue();
    }

    @Test void aYearWithNothingToCloseSaysSo() throws Exception {
        String yearId = parse(owner(get(BASE + "/fiscal-years"), null, 200)).get(0).get("id").asText();
        owner(post(BASE + "/fiscal-years/" + yearId + "/close"), "{\"closingAccountId\":\"" + ids.get("3100") + "\"}", 409);
    }

    @Test void theTrialBalanceAsOfADateIgnoresLaterEntries() throws Exception {
        posted(entry("2026-01-10", null, "1120", "3100", "100"));
        posted(entry("2026-09-10", null, "1120", "3100", "900"));
        JsonNode early = parse(owner(get(BASE + "/reports/trial-balance?asOf=2026-06-30"), null, 200));
        assertThat(early.get("totalDebit").decimalValue()).isEqualByComparingTo("100.00");
        JsonNode late = parse(owner(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), null, 200));
        assertThat(late.get("totalDebit").decimalValue()).isEqualByComparingTo("1000.00");
    }

    // ── draft journals: maker-checker ──
    String draftBody(String date, String debitCode, String creditCode, String debit, String credit) {
        return "{\"date\":" + (date == null ? "null" : "\"" + date + "\"") + ",\"memo\":\"draft\",\"lines\":[" +
                "{\"accountId\":\"" + ids.get(debitCode) + "\",\"debit\":" + debit + "},{\"accountId\":\"" + ids.get(creditCode) + "\",\"credit\":" + credit + "}]}";
    }

    @Test void aDraftChangesNothingUntilAnotherPersonApprovesIt() throws Exception {
        owner(put(BASE + "/members"), "{\"email\":\"" + memberEmail + "\",\"role\":\"ACCOUNTANT\"}", 200);
        // an accountant prepares a draft (even an unbalanced one while working on it)
        JsonNode d = json(call(post(BASE + "/drafts"), memberToken(), workspaceId, draftBody("2026-04-10", "1120", "4100", "100.50", "90")));
        String id = d.get("id").asText();
        assertThat(d.get("status").asText()).isEqualTo("DRAFT");
        assertThat(parse(owner(get(BASE + "/journals"), null, 200)).get("total").asInt()).isZero();   // nothing in the books yet
        // but it can't be submitted until it balances
        assertThat(status(call(post(BASE + "/drafts/" + id + "/submit"), memberToken(), workspaceId, null))).isEqualTo(400);
        assertThat(status(call(put(BASE + "/drafts/" + id), memberToken(), workspaceId, draftBody("2026-04-10", "1120", "4100", "100.50", "100.50")))).isEqualTo(200);
        assertThat(status(call(post(BASE + "/drafts/" + id + "/submit"), memberToken(), workspaceId, null))).isEqualTo(200);
        // an accountant can't approve, and a submitted draft can no longer be edited or discarded
        assertThat(status(call(post(BASE + "/drafts/" + id + "/approve"), memberToken(), workspaceId, null))).isEqualTo(403);
        assertThat(status(call(put(BASE + "/drafts/" + id), memberToken(), workspaceId, draftBody("2026-04-10", "1120", "4100", "1", "1")))).isEqualTo(409);
        assertThat(status(call(delete(BASE + "/drafts/" + id), memberToken(), workspaceId, null))).isEqualTo(409);

        JsonNode approved = parse(owner(post(BASE + "/drafts/" + id + "/approve"), null, 200));
        assertThat(approved.get("status").asText()).isEqualTo("POSTED");
        String entryId = approved.get("postedEntryId").asText();
        // asking again returns the same entry, and exactly one entry exists
        assertThat(parse(owner(post(BASE + "/drafts/" + id + "/approve"), null, 200)).get("postedEntryId").asText()).isEqualTo(entryId);
        JsonNode list = parse(owner(get(BASE + "/journals"), null, 200));
        assertThat(list.get("total").asInt()).isEqualTo(1);
        assertThat(parse(owner(get(BASE + "/journals/" + entryId), null, 200)).get("entry").get("total").decimalValue()).isEqualByComparingTo("100.50");
        // the posted draft can't be discarded or edited
        assertThat(status(call(delete(BASE + "/drafts/" + id), memberToken(), workspaceId, null))).isEqualTo(409);
    }

    @Test void theSubmitterCanNotApproveTheirOwnDraftUnlessTheWorkspaceAllowsIt() throws Exception {
        String id = parse(owner(post(BASE + "/drafts"), draftBody("2026-04-10", "1120", "4100", "20", "20"), 201)).get("id").asText();
        owner(post(BASE + "/drafts/" + id + "/submit"), null, 200);
        owner(post(BASE + "/drafts/" + id + "/approve"), null, 403);
        owner(put(BASE + "/settings/self-approval"), "{\"allowed\":true}", 200);
        assertThat(parse(owner(post(BASE + "/drafts/" + id + "/approve"), null, 200)).get("status").asText()).isEqualTo("POSTED");
    }

    @Test void aSentBackDraftNeedsAReasonAndCanBeFixedAndResubmitted() throws Exception {
        owner(put(BASE + "/members"), "{\"email\":\"" + memberEmail + "\",\"role\":\"ACCOUNTANT\"}", 200);
        String id = json(call(post(BASE + "/drafts"), memberToken(), workspaceId, draftBody("2026-04-10", "1120", "4100", "20", "20"))).get("id").asText();
        call(post(BASE + "/drafts/" + id + "/submit"), memberToken(), workspaceId, null);
        owner(post(BASE + "/drafts/" + id + "/reject"), "{\"reason\":\" \"}", 400);
        JsonNode rej = parse(owner(post(BASE + "/drafts/" + id + "/reject"), "{\"reason\":\"Wrong income account\"}", 200));
        assertThat(rej.get("status").asText()).isEqualTo("REJECTED");
        assertThat(rej.get("rejectReason").asText()).isEqualTo("Wrong income account");
        assertThat(status(call(put(BASE + "/drafts/" + id), memberToken(), workspaceId, draftBody("2026-04-10", "1120", "4100", "25", "25")))).isEqualTo(200);
        assertThat(status(call(post(BASE + "/drafts/" + id + "/submit"), memberToken(), workspaceId, null))).isEqualTo(200);
        assertThat(parse(owner(post(BASE + "/drafts/" + id + "/approve"), null, 200)).get("status").asText()).isEqualTo("POSTED");
    }

    @Test void approvalStillObeysTheLockDateAndOnlyThePreparerCanChangeADraft() throws Exception {
        owner(put(BASE + "/members"), "{\"email\":\"" + memberEmail + "\",\"role\":\"ACCOUNTANT\"}", 200);
        String id = json(call(post(BASE + "/drafts"), memberToken(), workspaceId, draftBody("2026-03-10", "1120", "4100", "20", "20"))).get("id").asText();
        call(post(BASE + "/drafts/" + id + "/submit"), memberToken(), workspaceId, null);
        owner(put(BASE + "/settings/lock-date"), "{\"lockDate\":\"2026-03-31\"}", 200);
        owner(post(BASE + "/drafts/" + id + "/approve"), null, 409);   // the date is now in a locked period; the draft stays waiting
        assertThat(parse(owner(get(BASE + "/drafts/" + id), null, 200)).get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(parse(owner(get(BASE + "/journals"), null, 200)).get("total").asInt()).isZero();
        // a draft with no date can't be submitted
        String undated = json(call(post(BASE + "/drafts"), memberToken(), workspaceId, draftBody(null, "1120", "4100", "20", "20"))).get("id").asText();
        assertThat(status(call(post(BASE + "/drafts/" + undated + "/submit"), memberToken(), workspaceId, null))).isEqualTo(400);
    }

    @Test void draftsBelongToTheirWorkspaceAndTheViewerCannotCreateThem() throws Exception {
        String id = parse(owner(post(BASE + "/drafts"), draftBody("2026-04-10", "1120", "4100", "20", "20"), 201)).get("id").asText();
        assertThat(status(call(get(BASE + "/drafts/" + id), otherOwnerToken(), otherWorkspaceId, null))).isIn(403, 404);
        owner(put(BASE + "/members"), "{\"email\":\"" + memberEmail + "\",\"role\":\"VIEWER\"}", 200);
        assertThat(status(call(post(BASE + "/drafts"), memberToken(), workspaceId, draftBody("2026-04-10", "1120", "4100", "1", "1")))).isEqualTo(403);
        assertThat(status(call(get(BASE + "/drafts"), memberToken(), workspaceId, null))).isEqualTo(200);
    }

    // ── who may do what ──
    @Test void membersSeeNothingUntilGivenARoleAndRolesLimitWhatTheyCanDo() throws Exception {
        // a plain member has no access at all by default
        assertThat(status(call(get(BASE + "/accounts"), memberToken(), workspaceId, null))).isEqualTo(403);
        assertThat(status(call(get(BASE + "/journals"), memberToken(), workspaceId, null))).isEqualTo(403);
        JsonNode st = json(call(get(BASE + "/status"), memberToken(), workspaceId, null));
        assertThat(st.get("allowed").asBoolean()).isFalse();

        owner(put(BASE + "/members"), "{\"email\":\"" + memberEmail + "\",\"role\":\"VIEWER\"}", 200);
        assertThat(status(call(get(BASE + "/accounts"), memberToken(), workspaceId, null))).isEqualTo(200);
        assertThat(status(call(post(BASE + "/journals"), memberToken(), workspaceId, entry("2026-04-10", null, "1120", "4100", "5")))).isEqualTo(403);

        owner(put(BASE + "/members"), "{\"email\":\"" + memberEmail + "\",\"role\":\"ACCOUNTANT\"}", 200);
        assertThat(status(call(post(BASE + "/journals"), memberToken(), workspaceId, entry("2026-04-10", null, "1120", "4100", "5")))).isEqualTo(201);
        // an accountant still can't move the lock date, close a year, or hand out roles
        assertThat(status(call(put(BASE + "/settings/lock-date"), memberToken(), workspaceId, "{\"lockDate\":\"2026-12-31\"}"))).isEqualTo(403);
        assertThat(status(call(post(BASE + "/fiscal-years"), memberToken(), workspaceId, "{\"name\":\"X\",\"startDate\":\"2030-01-01\",\"endDate\":\"2030-12-31\"}"))).isEqualTo(403);
        assertThat(status(call(put(BASE + "/members"), memberToken(), workspaceId, "{\"email\":\"" + adminEmail + "\",\"role\":\"VIEWER\"}"))).isEqualTo(403);
        assertThat(status(call(get(BASE + "/members"), memberToken(), workspaceId, null))).isEqualTo(403);

        owner(put(BASE + "/members"), "{\"email\":\"" + memberEmail + "\",\"role\":\"NONE\"}", 200);
        assertThat(status(call(get(BASE + "/accounts"), memberToken(), workspaceId, null))).isEqualTo(403);
    }

    @Test void aWorkspaceAdminHasFullAccessAndRolesCanOnlyGoToMembers() throws Exception {
        assertThat(status(call(put(BASE + "/settings/lock-date"), adminToken(), workspaceId, "{\"lockDate\":\"2026-01-31\"}"))).isEqualTo(200);
        owner(put(BASE + "/members"), "{\"email\":\"stranger@nowhere.test\",\"role\":\"VIEWER\"}", 400);
        owner(put(BASE + "/members"), "{\"email\":\"" + memberEmail + "\",\"role\":\"ACC_ADMIN\"}", 400);
    }

    // ── tenant isolation ──
    @Test void anotherWorkspaceSeesNoneOfThisWorkspacesBooks() throws Exception {
        JsonNode e = posted(entry("2026-04-10", "iso-1", "1120", "4100", "123"));
        String id = e.get("id").asText();
        // the other workspace's owner, in their own workspace
        assertThat(json(call(get(BASE + "/accounts"), otherOwnerToken(), otherWorkspaceId, null))).isEmpty();
        assertThat(json(call(get(BASE + "/journals"), otherOwnerToken(), otherWorkspaceId, null)).get("total").asInt()).isZero();
        assertThat(status(call(get(BASE + "/journals/" + id), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(status(call(post(BASE + "/journals/" + id + "/reverse"), otherOwnerToken(), otherWorkspaceId, "{\"date\":\"2026-04-12\"}"))).isEqualTo(404);
        assertThat(status(call(get(BASE + "/reports/general-ledger?accountId=" + ids.get("1120")), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(status(call(put(BASE + "/accounts/" + ids.get("1120")), otherOwnerToken(), otherWorkspaceId, "{\"name\":\"hijack\"}"))).isEqualTo(404);
        // their own books are separate: same codes and keys are fine there
        assertThat(status(call(post(BASE + "/accounts/seed-default"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(201);
        // posting with another workspace's account ids is refused
        String foreign = json(call(get(BASE + "/accounts"), otherOwnerToken(), otherWorkspaceId, null)).get(0).get("id").asText();
        rejected("{\"date\":\"2026-04-10\",\"lines\":[{\"accountId\":\"" + foreign + "\",\"debit\":5},{\"accountId\":\"" + ids.get("4100") + "\",\"credit\":5}]}", 400, "ACCOUNT_UNKNOWN");
        // using this workspace's id with the other owner's token is refused at the door
        assertThat(status(call(get(BASE + "/accounts"), otherOwnerToken(), workspaceId, null))).isIn(401, 403);
        // and the other workspace's trial balance excludes this one's entries
        assertThat(json(call(get(BASE + "/reports/trial-balance"), otherOwnerToken(), otherWorkspaceId, null)).get("rows")).isEmpty();
    }

    // ── audit & switch ──
    @Test void everyChangeLeavesAnAuditTrail() throws Exception {
        String id = posted(entry("2026-04-10", null, "1120", "4100", "40")).get("id").asText();
        owner(post(BASE + "/journals/" + id + "/reverse"), "{\"date\":\"2026-04-11\"}", 201);
        owner(put(BASE + "/settings/lock-date"), "{\"lockDate\":\"2026-02-01\"}", 200);
        Set<String> actions = new HashSet<>();
        mongoTemplate.getCollection("acc_audit").find().forEach(d -> actions.add(d.getString("action")));
        assertThat(actions).contains("CHART_SEEDED", "FISCAL_YEAR_CREATED", "JOURNAL_POSTED", "JOURNAL_REVERSED", "LOCK_DATE_CHANGED");
        org.bson.Document posted = mongoTemplate.getCollection("acc_audit").find(new org.bson.Document("action", "JOURNAL_POSTED")).first();
        assertThat(posted.getString("actor")).isEqualTo(ownerEmail);
    }

    @Test void theFeatureSwitchTurnsAccountingOff() throws Exception {
        owner(post("/api/admin/features"), "{\"key\":\"accounting\",\"enabled\":false}", 200);
        assertThat(json(call(get(BASE + "/status"), ownerToken(), workspaceId, null)).get("enabled").asBoolean()).isFalse();
        assertThat(status(call(get(BASE + "/accounts"), ownerToken(), workspaceId, null))).isEqualTo(404);
        owner(post("/api/admin/features"), "{\"key\":\"accounting\",\"enabled\":true}", 200);
        assertThat(status(call(get(BASE + "/accounts"), ownerToken(), workspaceId, null))).isEqualTo(200);
    }
}
