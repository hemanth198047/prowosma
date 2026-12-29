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
        for (String c : new String[]{"acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles"}) mongoTemplate.remove(new Query(), c);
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
}
