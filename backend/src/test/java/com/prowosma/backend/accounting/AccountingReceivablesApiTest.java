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

/** Customers, invoices, receipts and the ageing report through the HTTP API with an embedded database. */
class AccountingReceivablesApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/accounting";
    static final String[] COLLECTIONS = {"acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts",
            "acc_parties", "acc_invoices", "acc_receipts", "acc_vendors", "acc_bills", "acc_payments", "workspace_configs"};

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
    void useReceivables() throws Exception { owner(put(BASE + "/settings/receivables-account"), "{\"accountId\":\"" + ids.get("1200") + "\"}", 200); }
    String customer(String name) throws Exception { return parse(owner(post(BASE + "/customers"), "{\"name\":\"" + name + "\"}", 201)).get("id").asText(); }
    String invoiceBody(String partyId, String date, String due, String lines) {
        return "{\"partyId\":\"" + partyId + "\",\"issueDate\":\"" + date + "\"," + (due == null ? "" : "\"dueDate\":\"" + due + "\",") + "\"memo\":\"m\",\"lines\":" + lines + "}";
    }
    String line(String desc, String qty, String price, String code) { return "{\"description\":\"" + desc + "\",\"quantity\":" + qty + ",\"unitPrice\":" + price + ",\"accountId\":\"" + ids.get(code) + "\"}"; }
    String issued(String partyId, String date, String due, String amount) throws Exception {
        String id = parse(owner(post(BASE + "/invoices"), invoiceBody(partyId, date, due, "[" + line("work", "1", amount, "4100") + "]"), 201)).get("id").asText();
        owner(post(BASE + "/invoices/" + id + "/issue"), null, 200);
        return id;
    }
    String receiptBody(String date, String amount) { return "{\"date\":\"" + date + "\",\"amount\":" + amount + ",\"bankAccountId\":\"" + ids.get("1120") + "\"}"; }
    JsonNode inv(String id) throws Exception { return parse(owner(get(BASE + "/invoices/" + id), null, 200)); }

    @Test void invoicesCannotBeIssuedUntilTheReceivablesAccountIsChosenAndItMustBeASuitableAccount() throws Exception {
        String c = customer("Acme");
        String id = parse(owner(post(BASE + "/invoices"), invoiceBody(c, "2026-03-01", null, "[" + line("x", "1", "100", "4100") + "]"), 201)).get("id").asText();
        owner(post(BASE + "/invoices/" + id + "/issue"), null, 409);
        owner(put(BASE + "/settings/receivables-account"), "{\"accountId\":\"" + ids.get("1000") + "\"}", 400);   // a group
        owner(put(BASE + "/settings/receivables-account"), "{\"accountId\":\"" + ids.get("4100") + "\"}", 400);   // income, not an asset
        useReceivables();
        owner(post(BASE + "/invoices/" + id + "/issue"), null, 200);
        owner(put(BASE + "/settings/receivables-account"), "{\"accountId\":\"" + ids.get("1110") + "\"}", 409);   // fixed once an invoice is issued
    }

    @Test void issuingPostsABalancedEntryAndTheInvoiceIsThenLocked() throws Exception {
        useReceivables();
        String c = customer("Acme");
        String id = parse(owner(post(BASE + "/invoices"), invoiceBody(c, "2026-01-10", null, "[" + line("a", "3", "100.10", "4100") + "," + line("b", "0.5", "200", "4200") + "]"), 201)).get("id").asText();
        JsonNode draft = inv(id).get("invoice");
        assertThat(draft.get("total").decimalValue()).isEqualByComparingTo("400.30");
        assertThat(draft.get("dueDate").asText()).isEqualTo("2026-02-09");   // 30 days of terms
        owner(put(BASE + "/invoices/" + id), invoiceBody(c, "2026-01-10", null, "[" + line("a", "1", "10", "4100") + "]"), 200);   // drafts are editable
        owner(put(BASE + "/invoices/" + id), invoiceBody(c, "2026-01-10", null, "[" + line("a", "3", "100.10", "4100") + "," + line("b", "0.5", "200", "4200") + "]"), 200);

        JsonNode issued = parse(owner(post(BASE + "/invoices/" + id + "/issue"), null, 200));
        assertThat(issued.get("invoice").get("label").asText()).isEqualTo("INV-000001");
        assertThat(issued.get("outstanding").decimalValue()).isEqualByComparingTo("400.30");
        assertThat(parse(owner(post(BASE + "/invoices/" + id + "/issue"), null, 200)).get("invoice").get("entryId").asText()).isEqualTo(issued.get("invoice").get("entryId").asText());   // same answer again
        assertThat(parse(owner(get(BASE + "/journals"), null, 200)).get("total").asInt()).isEqualTo(1);

        JsonNode tb = parse(owner(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), null, 200));
        assertThat(tb.get("balanced").asBoolean()).isTrue();
        assertThat(tb.get("totalDebit").decimalValue()).isEqualByComparingTo("400.30");

        owner(put(BASE + "/invoices/" + id), invoiceBody(c, "2026-01-10", null, "[" + line("a", "1", "10", "4100") + "]"), 409);   // issued invoices are not edited
        owner(delete(BASE + "/invoices/" + id), null, 409);
        // the entry it made can't be reversed or imitated from the journal screens
        String entryId = issued.get("invoice").get("entryId").asText();
        owner(post(BASE + "/journals/" + entryId + "/reverse"), "{\"date\":\"2026-02-01\"}", 409);
        owner(post(BASE + "/journals"), "{\"date\":\"2026-02-01\",\"memo\":\"x\",\"lines\":[{\"accountId\":\"" + ids.get("1200") + "\",\"debit\":5},{\"accountId\":\"" + ids.get("4100") + "\",\"credit\":5}]}", 400);
    }

    @Test void invoiceValidationRejectsBadInput() throws Exception {
        useReceivables();
        String c = customer("Acme");
        owner(post(BASE + "/invoices"), invoiceBody(c, "2026-01-10", null, "[]"), 400);
        owner(post(BASE + "/invoices"), invoiceBody(c, "2026-01-10", null, "[" + line("x", "0", "10", "4100") + "]"), 400);   // zero quantity
        owner(post(BASE + "/invoices"), invoiceBody(c, "2026-01-10", null, "[" + line("x", "1", "10.001", "4100") + "]"), 400);   // too many decimals
        owner(post(BASE + "/invoices"), invoiceBody(c, "2026-01-10", null, "[" + line("x", "1", "10", "5300") + "]"), 400);   // an expense account
        owner(post(BASE + "/invoices"), invoiceBody(c, "2026-01-10", null, "[" + line("x", "1", "0", "4100") + "]"), 400);   // total of zero
        owner(post(BASE + "/invoices"), invoiceBody(c, "2026-01-10", "2026-01-01", "[" + line("x", "1", "10", "4100") + "]"), 400);   // due before issue
        owner(post(BASE + "/invoices"), invoiceBody("nope", "2026-01-10", null, "[" + line("x", "1", "10", "4100") + "]"), 404);
        owner(post(BASE + "/customers"), "{\"name\":\"Acme\"}", 409);   // duplicate name
        owner(post(BASE + "/customers"), "{\"name\":\" \"}", 400);
    }

    @Test void receiptsSettleTheInvoiceAndNeverMoreThanIsOwed() throws Exception {
        useReceivables();
        String c = customer("Acme");
        String id = issued(c, "2026-01-10", null, "400.30");
        owner(post(BASE + "/invoices/" + id + "/receipts"), receiptBody("2026-01-05", "10"), 400);   // before the invoice date
        owner(post(BASE + "/invoices/" + id + "/receipts"), receiptBody("2026-01-20", "0"), 400);
        owner(post(BASE + "/invoices/" + id + "/receipts"), "{\"date\":\"2026-01-20\",\"amount\":10,\"bankAccountId\":\"" + ids.get("1200") + "\"}", 400);   // the receivables account is not a bank
        owner(post(BASE + "/invoices/" + id + "/receipts"), "{\"date\":\"2026-01-20\",\"amount\":10,\"bankAccountId\":\"" + ids.get("4100") + "\"}", 400);
        JsonNode part = parse(owner(post(BASE + "/invoices/" + id + "/receipts"), receiptBody("2026-01-20", "100.30"), 201));
        assertThat(part.get("outstanding").decimalValue()).isEqualByComparingTo("300.00");
        assertThat(part.get("paid").asBoolean()).isFalse();
        owner(post(BASE + "/invoices/" + id + "/receipts"), receiptBody("2026-01-21", "300.01"), 409);   // a paisa too much
        JsonNode full = parse(owner(post(BASE + "/invoices/" + id + "/receipts"), receiptBody("2026-01-21", "300"), 201));
        assertThat(full.get("paid").asBoolean()).isTrue();
        assertThat(full.get("receipts")).hasSize(2);
        owner(post(BASE + "/invoices/" + id + "/receipts"), receiptBody("2026-01-22", "0.01"), 409);   // already settled

        JsonNode tb = parse(owner(get(BASE + "/reports/trial-balance?asOf=2026-12-31"), null, 200));
        for (JsonNode r : tb.get("rows")) assertThat(r.get("code").asText()).isNotEqualTo("1200");   // receivables are back to nil
        JsonNode age = parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-12-31"), null, 200));
        assertThat(age.get("rows")).isEmpty();
        assertThat(age.get("reconciled").asBoolean()).isTrue();
    }

    @Test void aRepeatedReceiptKeyRecordsOneReceiptAndReusingItForADifferentAmountIsRefused() throws Exception {
        useReceivables();
        String id = issued(customer("Acme"), "2026-01-10", null, "100");
        MockHttpServletRequestBuilder first = post(BASE + "/invoices/" + id + "/receipts").header("Idempotency-Key", "r-1");
        assertThat(status(call(first, ownerToken(), workspaceId, receiptBody("2026-01-12", "40")))).isEqualTo(201);
        MockHttpServletRequestBuilder again = post(BASE + "/invoices/" + id + "/receipts").header("Idempotency-Key", "r-1");
        assertThat(status(call(again, ownerToken(), workspaceId, receiptBody("2026-01-12", "40")))).isEqualTo(201);
        assertThat(inv(id).get("receipts")).hasSize(1);
        assertThat(inv(id).get("outstanding").decimalValue()).isEqualByComparingTo("60");
        MockHttpServletRequestBuilder other = post(BASE + "/invoices/" + id + "/receipts").header("Idempotency-Key", "r-1");
        assertThat(status(call(other, ownerToken(), workspaceId, receiptBody("2026-01-12", "41")))).isEqualTo(409);
    }

    @Test void concurrentReceiptsCanNeverTakeMoreThanTheInvoiceTotal() throws Exception {
        useReceivables();
        String id = issued(customer("Acme"), "2026-01-10", null, "100");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<Integer>> results = new ArrayList<>();
        CountDownLatch go = new CountDownLatch(1);
        for (int n = 0; n < 8; n++) results.add(pool.submit(() -> {
            go.await();
            return status(call(post(BASE + "/invoices/" + id + "/receipts"), ownerToken(), workspaceId, receiptBody("2026-01-15", "30")));
        }));
        go.countDown();
        int ok = 0, conflict = 0;
        for (Future<Integer> f : results) { int s = f.get(30, TimeUnit.SECONDS); if (s == 201) ok++; else if (s == 409) conflict++; }
        pool.shutdown();
        assertThat(ok).isEqualTo(3);   // 3 × 30 = 90 fits in 100; a fourth would not
        assertThat(conflict).isEqualTo(5);
        JsonNode v = inv(id);
        assertThat(v.get("outstanding").decimalValue()).isEqualByComparingTo("10");
        assertThat(v.get("receipts")).hasSize(3);
        assertThat(parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-12-31"), null, 200)).get("reconciled").asBoolean()).isTrue();
    }

    @Test void voidingReversesTheEntryOnlyWhileNothingHasBeenPaid() throws Exception {
        useReceivables();
        String c = customer("Acme");
        String unpaid = issued(c, "2026-01-10", null, "250");
        JsonNode v = parse(owner(post(BASE + "/invoices/" + unpaid + "/void"), "{\"date\":\"2026-01-11\"}", 200));
        assertThat(v.get("invoice").get("status").asText()).isEqualTo("VOID");
        assertThat(v.get("outstanding").decimalValue()).isEqualByComparingTo("0");
        owner(post(BASE + "/invoices/" + unpaid + "/receipts"), receiptBody("2026-01-12", "10"), 409);   // a voided invoice takes no money
        assertThat(parse(owner(post(BASE + "/invoices/" + unpaid + "/void"), null, 200)).get("invoice").get("status").asText()).isEqualTo("VOID");   // again: same answer
        assertThat(parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-12-31"), null, 200)).get("reconciled").asBoolean()).isTrue();

        String paid = issued(c, "2026-01-10", null, "100");
        owner(post(BASE + "/invoices/" + paid + "/receipts"), receiptBody("2026-01-12", "1"), 201);
        owner(post(BASE + "/invoices/" + paid + "/void"), null, 409);
        assertThat(inv(paid).get("invoice").get("status").asText()).isEqualTo("ISSUED");
    }

    @Test void ageingBucketsByDaysPastDueAndAgreesWithTheLedger() throws Exception {
        useReceivables();
        String a = customer("Alpha"), b = customer("Beta");
        issued(a, "2026-01-10", "2026-03-01", "100");   // as of 2026-03-15: 14 days late
        issued(a, "2026-01-10", "2026-02-01", "200");   // 42 days late
        issued(b, "2026-01-10", "2026-01-10", "300");   // due on its issue date: 64 days late
        issued(b, "2026-03-01", "2026-04-30", "50");   // not yet due
        String late = issued(b, "2026-01-10", "2026-01-10", "400");   // 64 days late, paid in part
        owner(post(BASE + "/invoices/" + late + "/receipts"), receiptBody("2026-02-01", "150"), 201);

        JsonNode age = parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-03-15"), null, 200));
        assertThat(age.get("reconciled").asBoolean()).isTrue();
        assertThat(age.get("rows")).hasSize(2);
        JsonNode alpha = age.get("rows").get(0), beta = age.get("rows").get(1);
        assertThat(alpha.get("partyName").asText()).isEqualTo("Alpha");
        assertThat(alpha.get("d1to30").decimalValue()).isEqualByComparingTo("100");
        assertThat(alpha.get("d31to60").decimalValue()).isEqualByComparingTo("200");
        assertThat(beta.get("current").decimalValue()).isEqualByComparingTo("50");
        assertThat(beta.get("d61to90").decimalValue()).isEqualByComparingTo("550");   // 300 + (400 − 150)
        assertThat(age.get("totals").get("total").decimalValue()).isEqualByComparingTo("900");
        assertThat(age.get("ledgerBalance").decimalValue()).isEqualByComparingTo("900");

        // before the part payment the same invoice was fully outstanding
        JsonNode before = parse(owner(get(BASE + "/reports/receivables-ageing?asOf=2026-01-31"), null, 200));
        assertThat(before.get("totals").get("total").decimalValue()).isEqualByComparingTo("1000");
        assertThat(before.get("reconciled").asBoolean()).isTrue();
    }

    @Test void theLockDateStopsAnInvoiceFromBeingIssuedAndItStaysADraft() throws Exception {
        useReceivables();
        String c = customer("Acme");
        String id = parse(owner(post(BASE + "/invoices"), invoiceBody(c, "2026-02-10", null, "[" + line("x", "1", "100", "4100") + "]"), 201)).get("id").asText();
        owner(put(BASE + "/settings/lock-date"), "{\"lockDate\":\"2026-02-28\"}", 200);
        owner(post(BASE + "/invoices/" + id + "/issue"), null, 409);
        assertThat(inv(id).get("invoice").get("status").asText()).isEqualTo("DRAFT");
        assertThat(parse(owner(get(BASE + "/journals"), null, 200)).get("total").asInt()).isZero();
        owner(put(BASE + "/invoices/" + id), invoiceBody(c, "2026-03-10", null, "[" + line("x", "1", "100", "4100") + "]"), 200);   // move the date past the lock
        assertThat(parse(owner(post(BASE + "/invoices/" + id + "/issue"), null, 200)).get("invoice").get("label").asText()).isEqualTo("INV-000001");   // the number reserved earlier is reused, no gap
    }

    @Test void rolesTenantsAndTheAuditTrail() throws Exception {
        useReceivables();
        String c = customer("Acme");
        String id = issued(c, "2026-01-10", null, "100");
        owner(put(BASE + "/members"), "{\"email\":\"" + memberEmail + "\",\"role\":\"VIEWER\"}", 200);
        assertThat(status(call(get(BASE + "/invoices"), memberToken(), workspaceId, null))).isEqualTo(200);
        assertThat(status(call(get(BASE + "/reports/receivables-ageing"), memberToken(), workspaceId, null))).isEqualTo(200);
        assertThat(status(call(post(BASE + "/customers"), memberToken(), workspaceId, "{\"name\":\"Nope\"}"))).isEqualTo(403);
        assertThat(status(call(post(BASE + "/invoices/" + id + "/receipts"), memberToken(), workspaceId, receiptBody("2026-01-12", "5")))).isEqualTo(403);
        assertThat(status(call(put(BASE + "/settings/receivables-account"), memberToken(), workspaceId, "{\"accountId\":\"" + ids.get("1110") + "\"}"))).isEqualTo(403);
        owner(put(BASE + "/members"), "{\"email\":\"" + memberEmail + "\",\"role\":\"ACCOUNTANT\"}", 200);
        assertThat(status(call(post(BASE + "/invoices/" + id + "/receipts"), memberToken(), workspaceId, receiptBody("2026-01-12", "5")))).isEqualTo(201);

        assertThat(status(call(get(BASE + "/invoices/" + id), otherOwnerToken(), otherWorkspaceId, null))).isIn(403, 404);
        assertThat(status(call(post(BASE + "/invoices/" + id + "/receipts"), otherOwnerToken(), otherWorkspaceId, receiptBody("2026-01-12", "5")))).isIn(403, 404);

        String audit = mongoTemplate.findAll(org.bson.Document.class, "acc_audit").toString();
        assertThat(audit).contains("INVOICE_ISSUED").contains("RECEIPT_RECORDED");
    }
}
