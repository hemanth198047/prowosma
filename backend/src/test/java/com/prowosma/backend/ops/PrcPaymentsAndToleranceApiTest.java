package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** PRC-001: matching tolerance, paying a matched order's bill through accounting, and the supplier's invoice file. */
class PrcPaymentsAndToleranceApiTest extends OpsApiTestBase {
    static final String ACC = "/api/accounting", P = "/api/procurement";
    Map<String, String> ids = new HashMap<>();
    String item, wh, supplier, vendor;

    @BeforeEach
    void seed() throws Exception {
        for (String c : new String[]{"inv_items", "inv_warehouses", "inv_stock", "inv_movements", "prc_suppliers", "prc_orders", "prc_receipts", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts", "acc_vendors", "acc_bills"})
            mongoTemplate.remove(new Query(), c);
        for (String c : new String[]{"acc_payments", "prc_payments", "prc_settings", "acc_bills"}) mongoTemplate.remove(new Query(), c);
        item = owner(post("/api/inventory/items"), "{\"sku\":\"P-1\",\"name\":\"Part\",\"uom\":\"pcs\"}", 201).get("id").asText();
        wh = owner(post("/api/inventory/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        supplier = owner(post(P + "/suppliers"), "{\"code\":\"ACME\",\"name\":\"Acme\",\"status\":\"APPROVED\"}", 201).get("id").asText();
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        int y = LocalDate.now().getYear();
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY\",\"startDate\":\"" + y + "-01-01\",\"endDate\":\"" + y + "-12-31\"}", 201);
        owner(put(ACC + "/settings/payables-account"), "{\"accountId\":\"" + ids.get("2100") + "\"}", 200);
        vendor = owner(post(ACC + "/vendors"), "{\"name\":\"Acme Ltd\"}", 201).get("id").asText();
    }

    String receivedOrder(String qty, String firstReceive) throws Exception {
        String id = owner(post(P + "/orders"), "{\"supplierId\":\"" + supplier + "\",\"warehouseId\":\"" + wh + "\",\"currency\":\"INR\",\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"" + qty + "\",\"unitPrice\":\"12.50\"}]}", 201).get("id").asText();
        owner(post(P + "/orders/" + id + "/submit"), null, 200);
        as(adminToken(), workspaceId, post(P + "/orders/" + id + "/approve"), null, 200);
        owner(post(P + "/orders/" + id + "/receive"), "{\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"" + firstReceive + "\"}]}", 200);
        return id;
    }
    String body() { return "{\"vendorId\":\"" + vendor + "\",\"accountId\":\"" + ids.get("5300") + "\"}"; }

    String draftBill(String order) throws Exception {
        String receipt = owner(get(P + "/orders/" + order + "/receipts"), null, 200).get(0).get("id").asText();
        return owner(post(P + "/receipts/" + receipt + "/draft-bill"), body(), 200).get("billId").asText();
    }
    String payBody(String bill, String amount, String key, String reason) {
        return "{\"billId\":\"" + bill + "\",\"amount\":\"" + amount + "\",\"bankAccountId\":\"" + ids.get("1120") + "\",\"date\":\"" + LocalDate.now() + "\",\"clientKey\":\"" + key + "\"" + (reason == null ? "" : ",\"overrideReason\":\"" + reason + "\"") + "}";
    }
    void setBill(String bill, String qty, String price) throws Exception {
        JsonNode b = owner(get(ACC + "/bills/" + bill), null, 200).get("bill");
        owner(put(ACC + "/bills/" + bill), "{\"partyId\":\"" + vendor + "\",\"issueDate\":\"" + b.get("issueDate").asText() + "\",\"lines\":[{\"description\":\"P-1 - Part\",\"quantity\":\"" + qty + "\",\"unitPrice\":\"" + price + "\",\"accountId\":\"" + ids.get("5300") + "\"}]}", 200);
    }

    @Test void theToleranceIsAPercentageAndOnlyHidesDifferencesThatSmall() throws Exception {
        String order = receivedOrder("10", "10");
        String bill = draftBill(order);
        setBill(bill, "10", "12.75");   // 2% over the ordered 12.50
        assertThat(owner(get(P + "/orders/" + order + "/match"), null, 200).get("lines").get(0).get("issues").toString()).as("exact by default").contains("PRICE_DIFFERS");
        member(put(P + "/settings"), "{\"priceTolerancePct\":\"3\"}", 403);
        assertThat(code(owner(put(P + "/settings"), "{\"priceTolerancePct\":\"25\"}", 400))).isEqualTo("TOLERANCE");
        assertThat(code(owner(put(P + "/settings"), "{\"priceTolerancePct\":\"-1\"}", 400))).isEqualTo("TOLERANCE");
        owner(put(P + "/settings"), "{\"priceTolerancePct\":\"3\",\"quantityTolerancePct\":\"0\"}", 200);
        JsonNode m = owner(get(P + "/orders/" + order + "/match"), null, 200);
        assertThat(m.get("lines").get(0).get("issues")).isEmpty();
        assertThat(m.get("lines").get(0).get("withinTolerance").asBoolean()).isTrue();
        assertThat(m.get("matched").asBoolean()).isTrue();
        setBill(bill, "10", "13.00");   // 4% over
        assertThat(owner(get(P + "/orders/" + order + "/match"), null, 200).get("lines").get(0).get("issues").toString()).contains("PRICE_DIFFERS");
        owner(put(P + "/settings"), "{\"priceTolerancePct\":\"0\",\"quantityTolerancePct\":\"10\"}", 200);
        setBill(bill, "9.5", "12.50");  // 5% short of what arrived, within 10%
        assertThat(owner(get(P + "/orders/" + order + "/match"), null, 200).get("lines").get(0).get("issues")).isEmpty();
        setBill(bill, "8", "12.50");    // 20% short
        assertThat(owner(get(P + "/orders/" + order + "/match"), null, 200).get("lines").get(0).get("issues").toString()).contains("PART_BILLED");
        outsider(get(P + "/settings"), null, 200);
        assertThat(outsider(get(P + "/settings"), null, 200).get("priceTolerancePct").asText()).as("another workspace has its own").isEqualTo("0");
    }

    @Test void aMatchedBillIsPaidThroughAccountingOnceAndAMismatchNeedsAReason() throws Exception {
        String order = receivedOrder("10", "10");
        String bill = draftBill(order);
        owner(post(ACC + "/bills/" + bill + "/post"), null, 200);
        member(post(P + "/orders/" + order + "/pay"), payBody(bill, "50", "key-0000001", null), 403);
        assertThat(code(owner(post(P + "/orders/" + order + "/pay"), "{\"billId\":\"" + bill + "\"}", 400))).isEqualTo("CHOOSE_BILL_BANK_DATE");
        assertThat(code(owner(post(P + "/orders/" + order + "/pay"), payBody(bill, "50", "short", null), 400))).isEqualTo("CLIENT_KEY");
        assertThat(code(owner(post(P + "/orders/" + order + "/pay"), payBody(bill, "0", "key-0000002", null), 400))).isEqualTo("AMOUNT");
        assertThat(code(owner(post(P + "/orders/" + order + "/pay"), payBody("not-ours", "50", "key-0000003", null), 400))).isEqualTo("NOT_THIS_ORDER");
        JsonNode r = owner(post(P + "/orders/" + order + "/pay"), payBody(bill, "125", "key-0000004", null), 200);
        assertThat(r.get("overridden").asBoolean()).isFalse();
        assertThat(r.get("note").asText()).contains("No money was sent");
        JsonNode again = owner(post(P + "/orders/" + order + "/pay"), payBody(bill, "125", "key-0000004", null), 200);
        assertThat(again.get("paid").asBoolean()).isTrue();
        assertThat(mongoTemplate.count(new Query(), "acc_payments")).as("a repeat click records one payment").isEqualTo(1);
        assertThat(mongoTemplate.count(new Query(), "prc_payments")).isEqualTo(1);
        assertThat(owner(get(P + "/orders/" + order + "/payments"), null, 200)).hasSize(1);
        member(get(P + "/orders/" + order + "/payments"), null, 403);
        outsider(post(P + "/orders/" + order + "/pay"), payBody(bill, "10", "key-0000005", null), 404);
    }

    @Test void aMismatchedOrderIsNotPaidWithoutAReasonThatIsKept() throws Exception {
        String order = receivedOrder("10", "10");
        String bill = draftBill(order);
        setBill(bill, "10", "14.00");
        owner(post(ACC + "/bills/" + bill + "/post"), null, 200);
        JsonNode refused = owner(post(P + "/orders/" + order + "/pay"), payBody(bill, "70", "key-1000001", null), 409);
        assertThat(code(refused)).isEqualTo("NOT_MATCHED");
        assertThat(code(owner(post(P + "/orders/" + order + "/pay"), payBody(bill, "70", "key-1000001", "ok"), 409))).as("a reason needs 5 characters").isEqualTo("NOT_MATCHED");
        assertThat(mongoTemplate.count(new Query(), "acc_payments")).isZero();
        JsonNode done = owner(post(P + "/orders/" + order + "/pay"), payBody(bill, "70", "key-1000001", "Price rise agreed by phone"), 200);
        assertThat(done.get("overridden").asBoolean()).isTrue();
        assertThat(owner(get(P + "/orders/" + order + "/payments"), null, 200).get(0).get("reason").asText()).isEqualTo("Price rise agreed by phone");
        // paying more than is owed is refused by accounting, and a draft bill can't be paid at all
        assertThat(mvc.perform(post(P + "/orders/" + order + "/pay").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId).contentType("application/json").content(payBody(bill, "5000", "key-1000002", "Price rise agreed by phone"))).andReturn().getResponse().getStatus()).isIn(400, 409);
    }

    @Test void theSuppliersInvoiceFileIsKeptOnTheReceiptAndOnlyOfAllowedTypes() throws Exception {
        String order = receivedOrder("10", "4");
        String receipt = owner(get(P + "/orders/" + order + "/receipts"), null, 200).get(0).get("id").asText();
        MockMultipartFile pdf = new MockMultipartFile("file", "invoice 7.pdf", "application/pdf", "%PDF-1.4 test".getBytes());
        MvcResult r = mvc.perform(multipart(P + "/receipts/" + receipt + "/invoice").file(pdf).header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId)).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(owner(get(P + "/orders/" + order + "/receipts"), null, 200).get(0).get("invoiceName").asText()).isEqualTo("invoice 7.pdf");
        assertThat(owner(get(P + "/orders/" + order + "/receipts"), null, 200).get(0).toString()).as("the private storage name is never shown").doesNotContain("stored");
        MvcResult dl = mvc.perform(get(P + "/receipts/" + receipt + "/invoice").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId)).andReturn();
        assertThat(dl.getResponse().getStatus()).isEqualTo(200);
        assertThat(dl.getResponse().getContentAsString()).isEqualTo("%PDF-1.4 test");
        assertThat(dl.getResponse().getHeader("Content-Disposition")).contains("attachment");
        MockMultipartFile exe = new MockMultipartFile("file", "x.html", "text/html", "<script>1</script>".getBytes());
        assertThat(mvc.perform(multipart(P + "/receipts/" + receipt + "/invoice").file(exe).header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId)).andReturn().getResponse().getStatus()).isEqualTo(400);
        MockMultipartFile otherUser = pdf;
        assertThat(mvc.perform(multipart(P + "/receipts/" + receipt + "/invoice").file(otherUser).header("Authorization", authHeader(memberToken())).header("X-Workspace-Id", workspaceId)).andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(mvc.perform(get(P + "/receipts/" + receipt + "/invoice").header("Authorization", authHeader(otherOwnerToken())).header("X-Workspace-Id", otherWorkspaceId)).andReturn().getResponse().getStatus()).isEqualTo(404);
    }
}
