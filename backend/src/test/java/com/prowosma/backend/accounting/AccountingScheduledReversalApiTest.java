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

/** Automatic reversal of manual journal entries through the HTTP API with an embedded database. */
class AccountingScheduledReversalApiTest extends TwoWorkspaceTestBase {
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

    @Test void anAccrualIsReversedOnItsDateAndOnlyOnce() throws Exception {
        String id = posted(entry("2026-01-31", "5300", "2300", "500.00"));   // accrue rent
        JsonNode s = schedule(id, "2026-02-01", 201);
        assertThat(s.get("status").asText()).isEqualTo("PENDING");
        assertThat(parse(owner(get(S + "?status=PENDING"), null, 200)).size()).isEqualTo(1);
        assertThat(bal("5300").v()).isEqualByComparingTo("500");
        assertThat(run().get("done").asInt()).isEqualTo(1);
        assertThat(bal("5300").v()).isEqualByComparingTo("0");   // the reversal cancels the accrual
        assertThat(bal("2300").v()).isEqualByComparingTo("0");
        assertThat(parse(owner(get(S + "?status=DONE"), null, 200)).get(0).get("reversalEntryId").asText()).isNotBlank();
        assertThat(run().get("done").asInt()).isEqualTo(0);   // nothing left to do
        schedule(id, "2026-03-01", 409);                      // it has been reversed
    }

    @Test void datesAndEntriesAreValidated() throws Exception {
        String id = posted(entry("2026-01-31", "5300", "2300", "10"));
        schedule(id, "2026-01-31", 400);        // not after the entry
        schedule(id, "2026-01-01", 400);
        schedule(id, "garbage", 400);
        schedule("nope", "2026-02-01", 404);
        assertThat(status(call(post(BASE + "/journals/" + id + "/schedule-reversal"), memberToken(), workspaceId, "{\"date\":\"2026-02-01\"}"))).isEqualTo(403);
        owner(post(BASE + "/journals/" + id + "/reverse"), "{\"date\":\"2026-02-01\"}", 201);
        schedule(id, "2026-03-01", 409);        // already reversed by hand
        owner(put(BASE + "/settings/lock-date"), "{\"lockDate\":\"2026-02-28\"}", 200);
        String id2 = posted(entry("2026-03-05", "5300", "2300", "10"));
        schedule(id2, "2026-03-10", 201);
        schedule(id2, "2026-02-20", 400);       // before the entry, and in the locked period
    }

    @Test void onlyDueItemsRunAndACancelledOneNeverDoes() throws Exception {
        String a = posted(entry("2026-01-10", "5300", "2300", "100"));
        String b = posted(entry("2026-01-11", "5300", "2300", "200"));
        JsonNode sa = schedule(a, "2026-01-20", 201);
        JsonNode sb = schedule(b, "2026-03-01", 201);
        var ctx = new com.prowosma.backend.accounting.app.AccContext.Ctx(workspaceId, "owner@test.com", com.prowosma.backend.accounting.core.AccRole.ACC_ADMIN);
        assertThat(reversalService.runDue(ctx, java.time.LocalDate.of(2026, 1, 15)).done()).isEqualTo(0);   // neither is due yet
        assertThat(reversalService.runDue(ctx, java.time.LocalDate.of(2026, 2, 1)).done()).isEqualTo(1);    // only the first
        assertThat(bal("5300").v()).isEqualByComparingTo("200");
        owner(delete(S + "/" + sb.get("id").asText()), null, 200);
        owner(delete(S + "/" + sb.get("id").asText()), null, 409);       // already cancelled
        owner(delete(S + "/" + sa.get("id").asText()), null, 409);       // already done
        owner(delete(S + "/nope"), null, 404);
        assertThat(reversalService.runDue(ctx, java.time.LocalDate.of(2026, 12, 1)).done()).isEqualTo(0);
        assertThat(bal("5300").v()).isEqualByComparingTo("200");
        assertThat(schedule(b, "2026-03-05", 201).get("status").asText()).isEqualTo("PENDING");   // can be scheduled again
        assertThat(run().get("done").asInt()).isEqualTo(1);
        assertThat(bal("5300").v()).isEqualByComparingTo("0");
    }

    @Test void aReversalThatCantBePostedFailsVisiblyAndCanBeRetried() throws Exception {
        String id = posted(entry("2026-01-10", "5300", "2300", "100"));
        schedule(id, "2026-01-20", 201);
        owner(put(BASE + "/settings/lock-date"), "{\"lockDate\":\"2026-02-15\"}", 200);   // the period closes before the job runs
        JsonNode r = run();
        assertThat(r.get("failed").asInt()).isEqualTo(1);
        JsonNode failed = parse(owner(get(S + "?status=FAILED"), null, 200)).get(0);
        assertThat(failed.get("error").asText()).isNotBlank();
        assertThat(bal("5300").v()).isEqualByComparingTo("100");   // nothing was posted
        owner(put(BASE + "/settings/lock-date"), "{\"lockDate\":\"2026-01-01\"}", 200);
        schedule(id, "2026-01-25", 201);
        assertThat(run().get("done").asInt()).isEqualTo(1);
        assertThat(bal("5300").v()).isEqualByComparingTo("0");
    }

    @Test void runningTheJobFromSeveralPlacesAtOnceReversesOnce() throws Exception {
        String id = posted(entry("2026-01-10", "5300", "2300", "100"));
        schedule(id, "2026-01-20", 201);
        ExecutorService pool = Executors.newFixedThreadPool(6);
        List<Future<Integer>> fs = new ArrayList<>();
        for (int i = 0; i < 6; i++) fs.add(pool.submit(() -> run().get("done").asInt()));
        int done = 0; for (Future<Integer> f : fs) done += f.get();
        pool.shutdown();
        assertThat(done).isEqualTo(1);
        assertThat(bal("5300").v()).isEqualByComparingTo("0");
    }
}
