package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** PRC-001: a goods receipt becomes one draft supplier bill, and the order can be matched ordered / received / billed. */
class PrcBillingApiTest extends OpsApiTestBase {
    static final String ACC = "/api/accounting", P = "/api/procurement";
    Map<String, String> ids = new HashMap<>();
    String item, wh, supplier, vendor;

    @BeforeEach
    void seed() throws Exception {
        for (String c : new String[]{"inv_items", "inv_warehouses", "inv_stock", "inv_movements", "prc_suppliers", "prc_orders", "prc_receipts", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts", "acc_vendors", "acc_bills"})
            mongoTemplate.remove(new Query(), c);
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

    @Test void aReceiptMakesOneDraftBillAndTheMatchFollowsWhatIsBilled() throws Exception {
        String order = receivedOrder("10", "4");
        String receipt = owner(get(P + "/orders/" + order + "/receipts"), null, 200).get(0).get("id").asText();
        JsonNode first = owner(post(P + "/receipts/" + receipt + "/draft-bill"), body(), 200);
        assertThat(first.get("created").asBoolean()).isTrue();
        JsonNode again = owner(post(P + "/receipts/" + receipt + "/draft-bill"), body(), 200);
        assertThat(again.get("created").asBoolean()).isFalse();
        assertThat(again.get("billId").asText()).isEqualTo(first.get("billId").asText());
        assertThat(mongoTemplate.count(new Query(), "acc_bills")).isEqualTo(1);
        JsonNode bill = owner(get(ACC + "/bills/" + first.get("billId").asText()), null, 200).get("bill");
        assertThat(bill.get("status").asText()).isEqualTo("DRAFT");
        assertThat(bill.get("lines").get(0).get("quantity").decimalValue()).isEqualByComparingTo("4");
        assertThat(bill.get("total").decimalValue()).isEqualByComparingTo("50.00");
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).as("a draft posts nothing").isZero();

        JsonNode m = owner(get(P + "/orders/" + order + "/match"), null, 200);
        assertThat(m.get("matched").asBoolean()).as("4 of 10 received and billed, nothing outstanding that was received").isTrue();
        // Someone edits the draft to bill more than arrived, at another price.
        owner(put(ACC + "/bills/" + first.get("billId").asText()), "{\"partyId\":\"" + vendor + "\",\"issueDate\":\"" + bill.get("issueDate").asText() + "\",\"lines\":[{\"description\":\"P-1 - Part\",\"quantity\":\"6\",\"unitPrice\":\"13.00\",\"accountId\":\"" + ids.get("5300") + "\"}]}", 200);
        m = owner(get(P + "/orders/" + order + "/match"), null, 200);
        assertThat(m.get("matched").asBoolean()).isFalse();
        assertThat(m.get("lines").get(0).get("issues").toString()).contains("BILLED_MORE_THAN_RECEIVED").contains("PRICE_DIFFERS");
        // A second receipt that is not billed yet shows as part billed.
        owner(put(ACC + "/bills/" + first.get("billId").asText()), "{\"partyId\":\"" + vendor + "\",\"issueDate\":\"" + bill.get("issueDate").asText() + "\",\"lines\":[{\"description\":\"P-1 - Part\",\"quantity\":\"4\",\"unitPrice\":\"12.50\",\"accountId\":\"" + ids.get("5300") + "\"}]}", 200);
        owner(post(P + "/orders/" + order + "/receive"), "{\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"6\"}]}", 200);
        m = owner(get(P + "/orders/" + order + "/match"), null, 200);
        assertThat(m.get("lines").get(0).get("issues").toString()).contains("PART_BILLED");
        assertThat(m.get("matched").asBoolean()).isFalse();
    }

    @Test void refusesWithoutAVendorOrAnAccountAndKeepsOtherWorkspacesOut() throws Exception {
        String order = receivedOrder("10", "4");
        String receipt = owner(get(P + "/orders/" + order + "/receipts"), null, 200).get(0).get("id").asText();
        assertThat(code(owner(post(P + "/receipts/" + receipt + "/draft-bill"), "{}", 400))).isEqualTo("CHOOSE_VENDOR_AND_ACCOUNT");
        member(post(P + "/receipts/" + receipt + "/draft-bill"), body(), 403);
        outsider(post(P + "/receipts/" + receipt + "/draft-bill"), body(), 404);
        outsider(get(P + "/orders/" + order + "/match"), null, 404);
        outsider(get(P + "/orders/" + order + "/receipts"), null, 200);                    // lists nothing of ours
        assertThat(outsider(get(P + "/orders/" + order + "/receipts"), null, 200)).isEmpty();
        owner(post(P + "/receipts/" + receipt + "/draft-bill"), "{\"vendorId\":\"nope\",\"accountId\":\"" + ids.get("5300") + "\"}", 404);
        // The failed attempt did not leave the receipt claimed: a correct request still works.
        assertThat(owner(post(P + "/receipts/" + receipt + "/draft-bill"), body(), 200).get("created").asBoolean()).isTrue();
        // A discarded draft is reported, not an error.
        String billId = mongoTemplate.findAll(org.bson.Document.class, "prc_receipts").get(0).getString("billId");
        owner(delete(ACC + "/bills/" + billId), null, 204);
        assertThat(owner(get(P + "/orders/" + order + "/match"), null, 200).get("discardedDrafts").asInt()).isEqualTo(1);
    }
}
