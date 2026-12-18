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

/** Bank reconciliation through the HTTP API with an embedded database. */
class AccountingReconciliationApiTest extends TwoWorkspaceTestBase {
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
    String entry(String date, String debitCode, String creditCode, String amount) {
        return "{\"date\":\"" + date + "\",\"memo\":\"test\",\"lines\":[{\"accountId\":\"" + ids.get(debitCode) + "\",\"debit\":" + amount + "},{\"accountId\":\"" + ids.get(creditCode) + "\",\"credit\":" + amount + "}]}";
    }
    JsonNode posted(String body) throws Exception { return parse(owner(post(BASE + "/journals"), body, 201)); }
    String R() { return BASE + "/reconciliation/" + ids.get("1120"); }
    JsonNode candidates(String date) throws Exception { return parse(owner(get(R() + "/candidates?statementDate=" + date), null, 200)); }
    String body(String date, String balance, String... refs) {
        StringBuilder b = new StringBuilder("{\"statementDate\":\"" + date + "\",\"statementBalance\":" + balance + ",\"lines\":[");
        for (int i = 0; i < refs.length; i++) b.append(i > 0 ? "," : "").append(refs[i]);
        return b.append("]}").toString();
    }
    String ref(JsonNode c) { return "{\"entryId\":\"" + c.get("entryId").asText() + "\",\"lineIndex\":" + c.get("lineIndex").asInt() + "}"; }
    JsonNode[] seed() throws Exception {
        posted(entry("2026-01-05", "1120", "4100", "1000.00"));
        posted(entry("2026-01-20", "5300", "1120", "200.25"));
        posted(entry("2026-02-15", "1120", "4100", "50.00"));
        return null;
    }

    @Test void aStatementIsReconciledOnlyWhenTheTickedLinesExplainItsBalanceExactly() throws Exception {
        seed();
        JsonNode c = candidates("2026-01-31");
        assertThat(c.get("lines").size()).isEqualTo(2);   // the February line is after the statement date
        assertThat(c.get("lines").get(0).get("amount").decimalValue()).isEqualByComparingTo("1000");
        assertThat(c.get("lines").get(1).get("amount").decimalValue()).isEqualByComparingTo("-200.25");
        String both = body("2026-01-31", "799.75", ref(c.get("lines").get(0)), ref(c.get("lines").get(1)));
        // off by a cent: refused and nothing is cleared
        owner(post(R()), body("2026-01-31", "799.74", ref(c.get("lines").get(0)), ref(c.get("lines").get(1))), 409);
        owner(post(R()), body("2026-01-31", "1000", ref(c.get("lines").get(0))).replace("1000,", "1000.01,"), 409);
        assertThat(candidates("2026-01-31").get("lines").size()).isEqualTo(2);
        JsonNode rec = parse(owner(post(R()), both, 201));
        assertThat(rec.get("clearedTotal").decimalValue()).isEqualByComparingTo("799.75");
        assertThat(rec.get("status").asText()).isEqualTo("COMPLETED");
        JsonNode after = candidates("2026-02-28");
        assertThat(after.get("reconciledBalance").decimalValue()).isEqualByComparingTo("799.75");
        assertThat(after.get("lines").size()).isEqualTo(1);
        // the next statement builds on the first
        owner(post(R()), body("2026-02-28", "849.75", ref(after.get("lines").get(0))), 201);
        assertThat(parse(owner(get(R()), null, 200)).size()).isEqualTo(2);
        // a line can't be cleared twice
        owner(post(R()), both.replace("2026-01-31", "2026-03-31"), 409);
    }

    @Test void badInputIsRefused() throws Exception {
        seed();
        JsonNode c = candidates("2026-02-28");
        String l0 = ref(c.get("lines").get(0)), feb = ref(c.get("lines").get(2));
        owner(post(R()), body("2026-01-31", "0"), 400);                                   // nothing ticked
        owner(post(R()), body("2026-01-31", "2000", l0, l0), 400);                        // the same line twice
        owner(post(R()), body("2026-01-31", "1050", l0, feb), 400);                       // a line dated after the statement
        owner(post(R()), body("2026-01-31", "1000", "{\"entryId\":\"nope\",\"lineIndex\":0}"), 400);
        owner(post(R()), body("2026-01-31", "1000", "{\"entryId\":\"" + c.get("lines").get(0).get("entryId").asText() + "\",\"lineIndex\":1}"), 400);   // that entry's other line is the sales line
        owner(post(R()), body("not-a-date", "1000", l0), 400);
        owner(post(BASE + "/reconciliation/" + ids.get("4100")), body("2026-01-31", "1000", l0), 400);   // an income account isn't a bank
        owner(post(BASE + "/reconciliation/nope"), body("2026-01-31", "1000", l0), 404);
        assertThat(status(call(post(R()), memberToken(), workspaceId, body("2026-01-31", "1000", l0)))).isEqualTo(403);
        owner(post(R()), body("2026-01-31", "1000", l0), 201);
        // a statement can't be dated before the last reconciled one
        owner(post(R()), body("2026-01-15", "950", ref(candidates("2026-02-28").get("lines").get(0))), 400);
    }

    @Test void onlyTheLatestReconciliationCanBeUndoneAndItsLinesComeBack() throws Exception {
        seed();
        JsonNode c = candidates("2026-02-28");
        JsonNode first = parse(owner(post(R()), body("2026-01-31", "1000", ref(c.get("lines").get(0))), 201));
        JsonNode second = parse(owner(post(R()), body("2026-02-28", "799.75", ref(c.get("lines").get(1))), 201));
        owner(post(BASE + "/reconciliation/undo/" + first.get("id").asText()), null, 409);   // not the latest
        assertThat(status(call(post(BASE + "/reconciliation/undo/" + second.get("id").asText()), memberToken(), workspaceId, null))).isEqualTo(403);
        owner(post(BASE + "/reconciliation/undo/" + second.get("id").asText()), null, 200);
        owner(post(BASE + "/reconciliation/undo/" + second.get("id").asText()), null, 409);   // already undone
        assertThat(candidates("2026-02-28").get("lines").size()).isEqualTo(2);   // the withdrawal and February's deposit are open again
        owner(post(BASE + "/reconciliation/undo/" + first.get("id").asText()), null, 200);   // now the latest
        assertThat(candidates("2026-02-28").get("lines").size()).isEqualTo(3);
        owner(post(BASE + "/reconciliation/undo/nope"), null, 404);
        owner(post(R()), body("2026-01-31", "1000", ref(candidates("2026-02-28").get("lines").get(0))), 201);   // reconcile again
    }

    @Test void twoReconciliationsRacingForTheSameLinesCanOnlyOneWin() throws Exception {
        seed();
        JsonNode c = candidates("2026-01-31");
        String b = body("2026-01-31", "799.75", ref(c.get("lines").get(0)), ref(c.get("lines").get(1)));
        ExecutorService pool = Executors.newFixedThreadPool(6);
        List<Future<Integer>> fs = new ArrayList<>();
        for (int i = 0; i < 6; i++) fs.add(pool.submit(() -> status(call(post(R()), ownerToken(), workspaceId, b))));
        int ok = 0; for (Future<Integer> f : fs) if (f.get() == 201) ok++;
        pool.shutdown();
        assertThat(ok).isEqualTo(1);
        assertThat(parse(owner(get(R()), null, 200)).size()).isEqualTo(1);
        assertThat(candidates("2026-01-31").get("lines").size()).isEqualTo(0);
    }
}
