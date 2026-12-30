package com.prowosma.backend.accounting;

import com.fasterxml.jackson.databind.JsonNode;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** ACC-012: the trial balance, profit and loss and balance sheet are added up by the database, so more entries than the old in-memory cap still report. */
class AccountingScaleApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/accounting";
    @Autowired ObjectMapper om;
    Map<String, String> ids = new HashMap<>();

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    JsonNode json(MvcResult r) throws Exception { return om.readerFor(JsonNode.class).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readValue(r.getResponse().getContentAsString()); }
    int status(MvcResult r) { return r.getResponse().getStatus(); }

    @BeforeEach
    void reset() throws Exception {
        for (String c : new String[]{"acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_period_balances"}) mongoTemplate.remove(new Query(), c);
        ids.clear();
        assertThat(status(call(post(BASE + "/accounts/seed-default"), ownerToken(), workspaceId, null))).isEqualTo(201);
        for (JsonNode a : json(call(get(BASE + "/accounts"), ownerToken(), workspaceId, null))) ids.put(a.get("code").asText(), a.get("id").asText());
        assertThat(status(call(post(BASE + "/fiscal-years"), ownerToken(), workspaceId, "{\"name\":\"FY 2026\",\"startDate\":\"2026-01-01\",\"endDate\":\"2026-12-31\"}"))).isEqualTo(201);
    }

    Document line(String code, String debit, String credit) {
        return new Document("accountId", ids.get(code)).append("accountCode", code).append("debit", new Decimal128(new BigDecimal(debit))).append("credit", new Decimal128(new BigDecimal(credit)));
    }

    @Test void reportsStillWorkAboveTheOldCapAndAddUpExactly() throws Exception {
        int n = com.prowosma.backend.accounting.app.AccReports.LIMIT + 200;
        List<Document> batch = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            batch.add(new Document("_id", "e" + i).append("organizationId", workspaceId).append("date", "2026-03-15").append("status", "POSTED").append("kind", "MANUAL").append("idempotencyKey", "k" + i).append("number", (long) i)
                    .append("lines", List.of(line("1120", "1.10", "0"), line("4100", "0", "1.10"))));
            if (batch.size() == 5000) { mongoTemplate.getCollection("acc_journal_entries").insertMany(batch); batch = new ArrayList<>(); }
        }
        if (!batch.isEmpty()) mongoTemplate.getCollection("acc_journal_entries").insertMany(batch);
        JsonNode tb = json(call(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), ownerToken(), workspaceId, null));
        assertThat(tb.get("balanced").asBoolean()).isTrue();
        assertThat(tb.get("totalDebit").decimalValue()).isEqualByComparingTo(new BigDecimal("1.10").multiply(BigDecimal.valueOf(n)));
        JsonNode pl = json(call(get(BASE + "/reports/profit-and-loss?from=2026-01-01&to=2026-12-31"), ownerToken(), workspaceId, null));
        assertThat(pl.get("netProfit").decimalValue()).isEqualByComparingTo(new BigDecimal("1.10").multiply(BigDecimal.valueOf(n)));
        JsonNode bs = json(call(get(BASE + "/reports/balance-sheet?asOf=2026-12-31"), ownerToken(), workspaceId, null));
        assertThat(bs.get("balanced").asBoolean()).isTrue();
        assertThat(status(call(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), otherOwnerToken(), otherWorkspaceId, null))).as("another workspace sees none of it").isEqualTo(200);
        assertThat(json(call(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), otherOwnerToken(), otherWorkspaceId, null)).get("rows")).isEmpty();
    }

    long seq = 1_000_000;
    void seed(int n, String date) {
        List<Document> batch = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            batch.add(new Document("_id", "s" + date + i).append("organizationId", workspaceId).append("date", date).append("status", "POSTED").append("kind", "MANUAL").append("idempotencyKey", "k" + date + i).append("number", seq++)
                    .append("lines", List.of(line("1120", "2.00", "0"), line("4100", "0", "2.00"))));
        }
        mongoTemplate.getCollection("acc_journal_entries").insertMany(batch);
    }

    @Test void ledgerPagesAddUpToTheWholeRangeAndOpeningComesFromTheDatabase() throws Exception {
        seed(30, "2026-01-10"); seed(45, "2026-02-10");
        String acct = ids.get("1120");
        JsonNode p0 = json(call(get(BASE + "/reports/general-ledger?accountId=" + acct + "&from=2026-02-01&to=2026-12-31&page=0&size=20"), ownerToken(), workspaceId, null));
        assertThat(p0.get("totalRows").asLong()).isEqualTo(45);
        assertThat(p0.get("rows")).hasSize(20);
        assertThat(p0.get("opening").decimalValue()).isEqualByComparingTo("60.00");
        assertThat(p0.get("totalDebit").decimalValue()).isEqualByComparingTo("90.00");
        assertThat(p0.get("closing").decimalValue()).isEqualByComparingTo("150.00");
        JsonNode p2 = json(call(get(BASE + "/reports/general-ledger?accountId=" + acct + "&from=2026-02-01&to=2026-12-31&page=2&size=20"), ownerToken(), workspaceId, null));
        assertThat(p2.get("rows")).hasSize(5);
        assertThat(p2.get("rows").get(4).get("balance").decimalValue()).isEqualByComparingTo("150.00");
        assertThat(p2.get("closing").decimalValue()).isEqualByComparingTo("150.00");
        JsonNode beyond = json(call(get(BASE + "/reports/general-ledger?accountId=" + acct + "&from=2026-02-01&to=2026-12-31&page=9&size=20"), ownerToken(), workspaceId, null));
        assertThat(beyond.get("rows")).isEmpty();
        assertThat(status(call(get(BASE + "/reports/general-ledger?accountId=" + acct + "&page=-1"), ownerToken(), workspaceId, null))).isEqualTo(400);
        assertThat(status(call(get(BASE + "/reports/general-ledger?accountId=" + acct), otherOwnerToken(), otherWorkspaceId, null))).as("another workspace can't read our account").isEqualTo(404);
    }

    @Test void cashFlowAndLedgerWorkAboveTheOldCapWithoutRefusing() throws Exception {
        int n = com.prowosma.backend.accounting.app.AccReports.LIMIT + 100;
        List<Document> batch = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            batch.add(new Document("_id", "c" + i).append("organizationId", workspaceId).append("date", "2026-03-15").append("status", "POSTED").append("kind", "MANUAL").append("idempotencyKey", "c" + i).append("number", (long) i)
                    .append("lines", List.of(line("1120", "1.00", "0"), line("4100", "0", "1.00"))));
            if (batch.size() == 5000) { mongoTemplate.getCollection("acc_journal_entries").insertMany(batch); batch = new ArrayList<>(); }
        }
        if (!batch.isEmpty()) mongoTemplate.getCollection("acc_journal_entries").insertMany(batch);
        assertThat(status(call(put(BASE + "/settings/cash-accounts"), ownerToken(), workspaceId, "{\"accountIds\":[\"" + ids.get("1120") + "\"]}"))).isEqualTo(200);
        MvcResult r = call(get(BASE + "/reports/cash-flow?from=2026-01-01&to=2026-12-31"), ownerToken(), workspaceId, null);
        assertThat(status(r)).isEqualTo(200);
        assertThat(json(r).get("closing").decimalValue()).isEqualByComparingTo(BigDecimal.valueOf(n));
        JsonNode gl = json(call(get(BASE + "/reports/general-ledger?accountId=" + ids.get("1120") + "&page=0&size=10"), ownerToken(), workspaceId, null));
        assertThat(gl.get("totalRows").asLong()).isEqualTo(n);
        assertThat(gl.get("closing").decimalValue()).isEqualByComparingTo(BigDecimal.valueOf(n));
    }

    @Test void storedMonthBalancesMatchTheLedgerAndGoStaleWhenAnEntryLandsInThem() throws Exception {
        seed(10, "2026-01-10"); seed(10, "2026-02-10"); seed(5, "2026-03-10");
        assertThat(status(call(post(BASE + "/reports/period-balances/rebuild"), ownerToken(), workspaceId, null))).as("no lock date yet").isEqualTo(409);
        assertThat(status(call(put(BASE + "/settings/lock-date"), ownerToken(), workspaceId, "{\"lockDate\":\"2026-02-28\"}"))).isEqualTo(200);
        JsonNode st = json(call(post(BASE + "/reports/period-balances/rebuild"), ownerToken(), workspaceId, null));
        assertThat(st.get("months")).hasSize(2);
        assertThat(st.get("coveredThrough").asText()).isEqualTo("2026-02-28");
        JsonNode tb = json(call(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), ownerToken(), workspaceId, null));
        assertThat(tb.get("totalDebit").decimalValue()).isEqualByComparingTo("50.00");
        assertThat(tb.get("balanced").asBoolean()).isTrue();
        JsonNode mid = json(call(get(BASE + "/reports/trial-balance?asOf=2026-02-15"), ownerToken(), workspaceId, null));
        assertThat(mid.get("totalDebit").decimalValue()).as("a date inside a stored month ignores that month's stored total").isEqualByComparingTo("40.00");
        assertThat(json(call(post(BASE + "/reports/period-balances/verify"), ownerToken(), workspaceId, null)).get("ok").asBoolean()).isTrue();
        // an entry added behind the stored months (direct insert) is caught by verify, and the month stops being used
        seed(1, "2026-01-20");
        JsonNode v = json(call(post(BASE + "/reports/period-balances/verify"), ownerToken(), workspaceId, null));
        assertThat(v.get("ok").asBoolean()).isFalse();
        assertThat(v.get("differences").get(0).asText()).isEqualTo("2026-01");
        JsonNode after = json(call(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), ownerToken(), workspaceId, null));
        assertThat(after.get("totalDebit").decimalValue()).as("stale month falls back to the ledger").isEqualByComparingTo("52.00");
        JsonNode rebuilt = json(call(post(BASE + "/reports/period-balances/rebuild"), ownerToken(), workspaceId, null));
        assertThat(rebuilt.get("coveredThrough").asText()).isEqualTo("2026-02-28");
        assertThat(json(call(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), ownerToken(), workspaceId, null)).get("totalDebit").decimalValue()).isEqualByComparingTo("52.00");
        // moving the lock date back stops the later month being used
        assertThat(status(call(put(BASE + "/settings/lock-date"), ownerToken(), workspaceId, "{\"lockDate\":\"2026-01-31\"}"))).isEqualTo(200);
        assertThat(json(call(get(BASE + "/reports/period-balances"), ownerToken(), workspaceId, null)).get("coveredThrough").asText()).isEqualTo("2026-01-31");
        assertThat(json(call(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), ownerToken(), workspaceId, null)).get("totalDebit").decimalValue()).isEqualByComparingTo("52.00");
        // tenant isolation
        assertThat(json(call(get(BASE + "/reports/period-balances"), otherOwnerToken(), otherWorkspaceId, null)).get("months")).isEmpty();
    }
}
