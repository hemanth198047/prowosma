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

/** Credit notes (against invoices) and debit notes (against bills) through the HTTP API with an embedded database. */
class AccountingNotesApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/accounting";
    static final String[] COLLECTIONS = {"acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts",
            "acc_vendors", "acc_bills", "acc_payments", "acc_parties", "acc_invoices", "acc_receipts", "acc_notes", "workspace_configs"};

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
    String line(String code, String price) { return "[{\"description\":\"x\",\"quantity\":1,\"unitPrice\":" + price + ",\"accountId\":\"" + ids.get(code) + "\"}]"; }
    String invoice(String amount) throws Exception {
        String cust = parse(owner(post(BASE + "/customers"), "{\"name\":\"Cust\"}", 201)).get("id").asText();
        String id = parse(owner(post(BASE + "/invoices"), "{\"partyId\":\"" + cust + "\",\"issueDate\":\"2026-01-10\",\"lines\":" + line("4100", amount) + "}", 201)).get("id").asText();
        owner(post(BASE + "/invoices/" + id + "/issue"), null, 200);
        return id;
    }
    String bill(String amount) throws Exception {
        String v = parse(owner(post(BASE + "/vendors"), "{\"name\":\"Vend\"}", 201)).get("id").asText();
        String id = parse(owner(post(BASE + "/bills"), "{\"partyId\":\"" + v + "\",\"issueDate\":\"2026-01-10\",\"lines\":" + line("5300", amount) + "}", 201)).get("id").asText();
        owner(post(BASE + "/bills/" + id + "/post"), null, 200);
        return id;
    }
    String note(String date, String amount, String code, String reason) {
        return "{\"date\":\"" + date + "\",\"amount\":" + amount + ",\"accountId\":\"" + ids.get(code) + "\",\"reason\":\"" + reason + "\"}";
    }

    @Test void aCreditNoteReducesWhatIsOwedAndAgeingStillMatchesTheLedger() throws Exception {
        useControls();
        String inv = invoice("1000");
        JsonNode n = parse(owner(post(BASE + "/invoices/" + inv + "/credit-notes"), note("2026-01-15", "250.50", "4100", "Returned goods"), 201));
        assertThat(n.get("label").asText()).isEqualTo("CN-000001");
        assertThat(parse(owner(get(BASE + "/invoices/" + inv), null, 200)).get("outstanding").decimalValue()).isEqualByComparingTo("749.50");
        JsonNode age = parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-03-15"), null, 200));
        assertThat(age.get("totals").get("total").decimalValue()).isEqualByComparingTo("749.50");
        assertThat(age.get("reconciled").asBoolean()).isTrue();
        // as of before the note, the full amount was still owed
        assertThat(parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-01-12"), null, 200)).get("totals").get("total").decimalValue()).isEqualByComparingTo("1000");
        owner(post(BASE + "/invoices/" + inv + "/void"), "{\"date\":\"2026-02-01\"}", 409);   // credited invoices are corrected, not voided
        assertThat(parse(owner(get(BASE + "/invoices/" + inv + "/credit-notes"), null, 200)).size()).isEqualTo(1);
        // its entry can't be reversed from the journal screens
        owner(post(BASE + "/journals/" + n.get("entryId").asText() + "/reverse"), "{\"date\":\"2026-02-01\"}", 409);
    }

    @Test void aDebitNoteReducesWhatWeOweAndAgeingStillMatchesTheLedger() throws Exception {
        useControls();
        String b = bill("800");
        JsonNode n = parse(owner(post(BASE + "/bills/" + b + "/debit-notes"), note("2026-01-15", "300", "5300", "Short delivery"), 201));
        assertThat(n.get("label").asText()).isEqualTo("DN-000001");
        assertThat(parse(owner(get(BASE + "/bills/" + b), null, 200)).get("outstanding").decimalValue()).isEqualByComparingTo("500");
        JsonNode age = parse(owner(get(BASE + "/reports/payables-ageing?asOf=2026-03-15"), null, 200));
        assertThat(age.get("totals").get("total").decimalValue()).isEqualByComparingTo("500");
        assertThat(age.get("reconciled").asBoolean()).isTrue();
        JsonNode tb = parse(owner(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), null, 200));
        assertThat(tb.get("balanced").asBoolean()).isTrue();
        // paying the rest settles it
        owner(post(BASE + "/bills/" + b + "/payments"), "{\"date\":\"2026-02-01\",\"amount\":500,\"bankAccountId\":\"" + ids.get("1120") + "\"}", 201);
        assertThat(parse(owner(get(BASE + "/bills/" + b), null, 200)).get("paid").asBoolean()).isTrue();
    }

    @Test void notesAreValidatedAndNeverExceedTheDocument() throws Exception {
        useControls();
        String inv = invoice("100");
        String p = BASE + "/invoices/" + inv + "/credit-notes";
        owner(post(p), note("2026-01-05", "10", "4100", "early"), 400);          // before the invoice
        owner(post(p), note("2026-01-15", "0", "4100", "zero"), 400);
        owner(post(p), note("2026-01-15", "10", "5300", "wrong side"), 400);     // an expense account on a credit note
        owner(post(p), note("2026-01-15", "10", "1120", "asset"), 400);
        owner(post(p), note("2026-01-15", "10", "4100", " "), 400);              // a reason is required
        owner(post(p), note("2026-01-15", "100.01", "4100", "too much"), 409);
        owner(post(p), note("2026-01-15", "60", "4100", "ok"), 201);
        owner(post(p), note("2026-01-16", "40.01", "4100", "too much now"), 409);   // 60 already reserved
        owner(post(p), note("2026-01-16", "40", "4100", "rest"), 201);
        assertThat(parse(owner(get(BASE + "/invoices/" + inv), null, 200)).get("paid").asBoolean()).isTrue();
        owner(post(BASE + "/invoices/nope/credit-notes"), note("2026-01-15", "1", "4100", "x"), 404);
        String draft = parse(owner(post(BASE + "/invoices"), "{\"partyId\":\"" + parse(owner(get(BASE + "/customers"), null, 200)).get(0).get("id").asText() + "\",\"issueDate\":\"2026-01-10\",\"lines\":" + line("4100", "5") + "}", 201)).get("id").asText();
        owner(post(BASE + "/invoices/" + draft + "/credit-notes"), note("2026-01-15", "1", "4100", "x"), 409);   // a draft isn't posted
    }

    @Test void aRepeatedKeyMakesOneNoteAndConcurrentNotesCanNeverOverCredit() throws Exception {
        useControls();
        String inv = invoice("100");
        String p = BASE + "/invoices/" + inv + "/credit-notes";
        MvcResult a = call(post(p).header("Idempotency-Key", "k1"), ownerToken(), workspaceId, note("2026-01-15", "30", "4100", "once"));
        MvcResult b = call(post(p).header("Idempotency-Key", "k1"), ownerToken(), workspaceId, note("2026-01-15", "30", "4100", "once"));
        assertThat(status(a)).isEqualTo(201);
        assertThat(json(b).get("id").asText()).isEqualTo(json(a).get("id").asText());
        assertThat(parse(owner(get(p), null, 200)).size()).isEqualTo(1);
        assertThat(status(call(post(p).header("Idempotency-Key", "k1"), ownerToken(), workspaceId, note("2026-01-15", "31", "4100", "other")))).isEqualTo(409);

        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<Integer>> fs = new ArrayList<>();
        for (int i = 0; i < 8; i++) fs.add(pool.submit(() -> status(call(post(p), ownerToken(), workspaceId, note("2026-01-16", "20", "4100", "race")))));
        int ok = 0; for (Future<Integer> f : fs) if (f.get() == 201) ok++;
        pool.shutdown();
        assertThat(ok).isEqualTo(3);   // 30 + 3 x 20 = 90; a fourth would exceed 100
        assertThat(parse(owner(get(BASE + "/invoices/" + inv), null, 200)).get("outstanding").decimalValue()).isEqualByComparingTo("10");
        assertThat(parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-03-15"), null, 200)).get("reconciled").asBoolean()).isTrue();
    }

    @Test void theLockDateAndRolesAreEnforced() throws Exception {
        useControls();
        String inv = invoice("100");
        assertThat(status(call(post(BASE + "/invoices/" + inv + "/credit-notes"), memberToken(), workspaceId, note("2026-01-15", "5", "4100", "x")))).isEqualTo(403);
        owner(put(BASE + "/settings/lock-date"), "{\"lockDate\":\"2026-01-31\"}", 200);
        owner(post(BASE + "/invoices/" + inv + "/credit-notes"), note("2026-01-20", "5", "4100", "locked"), 409);
        assertThat(parse(owner(get(BASE + "/invoices/" + inv), null, 200)).get("outstanding").decimalValue()).isEqualByComparingTo("100");   // nothing was reserved
        owner(post(BASE + "/invoices/" + inv + "/credit-notes"), note("2026-02-05", "5", "4100", "after lock"), 201);
    }
}
