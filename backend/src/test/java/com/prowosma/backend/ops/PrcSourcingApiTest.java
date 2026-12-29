package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** PRC-001: requisitions with a budget check and a separate approver, and requests for quotation compared and awarded into a draft order. */
class PrcSourcingApiTest extends OpsApiTestBase {
    static final String P = "/api/procurement";
    String item, wh, s1, s2;

    @BeforeEach
    void seed() throws Exception {
        for (String c : new String[]{"inv_items", "inv_warehouses", "prc_suppliers", "prc_orders", "prc_requisitions", "prc_rfqs", "acc_budgets", "ops_counters"}) mongoTemplate.remove(new Query(), c);
        item = owner(post("/api/inventory/items"), "{\"sku\":\"P-1\",\"name\":\"Part\"}", 201).get("id").asText();
        wh = owner(post("/api/inventory/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        s1 = owner(post(P + "/suppliers"), "{\"code\":\"ACME\",\"name\":\"Acme\",\"status\":\"APPROVED\"}", 201).get("id").asText();
        s2 = owner(post(P + "/suppliers"), "{\"code\":\"BOLT\",\"name\":\"Bolt\",\"status\":\"APPROVED\"}", 201).get("id").asText();
    }

    String req(String qty, String price) { return "{\"title\":\"Parts\",\"currency\":\"INR\",\"neededBy\":\"2099-03-10\",\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"" + qty + "\",\"estimatedPrice\":\"" + price + "\"}]}"; }
    void budget(String expense) {
        mongoTemplate.save(new Document("_id", workspaceId + ":2099").append("organizationId", workspaceId).append("year", 2099).append("currency", "INR").append("planName", "Plan 2099")
                .append("months", List.of(new Document("month", "2099-03").append("expense", new Decimal128(new BigDecimal(expense))))), "acc_budgets");
    }
    String quote(String rfq, String supplier, String price, String validUntil, String cur) throws Exception {
        owner(post(P + "/rfqs/" + rfq + "/quotes"), "{\"supplierId\":\"" + supplier + "\",\"currency\":\"" + cur + "\",\"validUntil\":\"" + validUntil + "\",\"leadDays\":\"7\",\"lines\":[{\"itemId\":\"" + item + "\",\"unitPrice\":\"" + price + "\"}]}", 200);
        return rfq;
    }

    @Test void aRequisitionIsCheckedAgainstTheBudgetAndDecidedByADifferentManager() throws Exception {
        String a = member(post(P + "/requisitions"), req("10", "50"), 201).get("id").asText();
        JsonNode sub = member(post(P + "/requisitions/" + a + "/submit"), null, 200);
        assertThat(sub.get("budgetCheck").get("status").asText()).isEqualTo("NO_BUDGET");
        member(post(P + "/requisitions/" + a + "/approve"), "{}", 403);
        assertThat(owner(post(P + "/requisitions/" + a + "/approve"), "{}", 200).get("status").asText()).isEqualTo("APPROVED");
        budget("1000");
        String b = member(post(P + "/requisitions"), req("12", "50"), 201).get("id").asText();      // 600 against 1000 - 500 already approved
        JsonNode chk = member(post(P + "/requisitions/" + b + "/submit"), null, 200).get("budgetCheck");
        assertThat(chk.get("status").asText()).isEqualTo("OVER"); assertThat(chk.get("remaining").decimalValue()).isEqualByComparingTo("500");
        assertThat(owner(post(P + "/requisitions/" + b + "/approve"), "{}", 409).toString()).contains("OVER_BUDGET");
        assertThat(owner(post(P + "/requisitions/" + b + "/approve"), "{\"note\":\"Customer order\"}", 200).get("status").asText()).isEqualTo("APPROVED");
        // nobody decides their own, and a member sees only theirs
        String own = owner(post(P + "/requisitions"), req("1", "10"), 201).get("id").asText();
        owner(post(P + "/requisitions/" + own + "/submit"), null, 200);
        owner(post(P + "/requisitions/" + own + "/approve"), "{}", 403);
        assertThat(member(get(P + "/requisitions"), null, 200)).hasSize(2);
        assertThat(owner(post(P + "/requisitions/" + own + "/reject"), "{}", 403).toString()).doesNotContain("REJECTED");
    }

    @Test void quotesAreComparedTheLowestCompleteValidOneIsMarkedAndAwardingMakesADraftOrder() throws Exception {
        String a = member(post(P + "/requisitions"), req("10", "50"), 201).get("id").asText();
        member(post(P + "/requisitions/" + a + "/submit"), null, 200);
        owner(post(P + "/rfqs"), "{\"title\":\"x\",\"requisitionId\":\"" + a + "\",\"supplierIds\":[\"" + s1 + "\",\"" + s2 + "\"]}", 409);       // not approved yet
        owner(post(P + "/requisitions/" + a + "/approve"), "{}", 200);
        owner(post(P + "/rfqs"), "{\"title\":\"x\",\"requisitionId\":\"" + a + "\",\"supplierIds\":[\"" + s1 + "\"]}", 400);
        String rfq = owner(post(P + "/rfqs"), "{\"title\":\"Parts quotes\",\"requisitionId\":\"" + a + "\",\"supplierIds\":[\"" + s1 + "\",\"" + s2 + "\"]}", 201).get("id").asText();
        quote(rfq, s1, "60", "2099-01-01", "INR"); quote(rfq, s2, "48", "2099-01-01", "INR");
        JsonNode cmp = owner(get(P + "/rfqs/" + rfq + "/comparison"), null, 200);
        for (JsonNode q : cmp.get("quotes")) assertThat(q.get("lowest").asBoolean()).isEqualTo(q.get("supplierId").asText().equals(s2));
        assertThat(owner(post(P + "/rfqs/" + rfq + "/award"), "{\"supplierId\":\"" + s1 + "\",\"warehouseId\":\"" + wh + "\"}", 409).toString()).contains("REASON_REQUIRED");
        quote(rfq, s1, "40", "2000-01-01", "INR");          // cheaper but expired: replaces the first quote, never counts
        for (JsonNode q : owner(get(P + "/rfqs/" + rfq + "/comparison"), null, 200).get("quotes")) if (q.get("supplierId").asText().equals(s1)) assertThat(q.get("expired").asBoolean()).isTrue();
        assertThat(owner(post(P + "/rfqs/" + rfq + "/award"), "{\"supplierId\":\"" + s1 + "\",\"warehouseId\":\"" + wh + "\",\"reason\":\"x\"}", 409).toString()).contains("QUOTE_EXPIRED");
        JsonNode done = owner(post(P + "/rfqs/" + rfq + "/award"), "{\"supplierId\":\"" + s2 + "\",\"warehouseId\":\"" + wh + "\"}", 200);
        assertThat(done.get("status").asText()).isEqualTo("AWARDED");
        JsonNode po = owner(get(P + "/orders"), null, 200).get(0);
        assertThat(po.get("status").asText()).isEqualTo("DRAFT"); assertThat(po.get("supplierId").asText()).isEqualTo(s2); assertThat(po.get("total").decimalValue()).isEqualByComparingTo("480.00");
        assertThat(owner(get(P + "/requisitions"), null, 200).get(0).get("status").asText()).isEqualTo("ORDERED");
        assertThat(owner(post(P + "/rfqs/" + rfq + "/award"), "{\"supplierId\":\"" + s2 + "\",\"warehouseId\":\"" + wh + "\"}", 409).toString()).contains("NOT_OPEN");
        assertThat(mongoTemplate.getCollection("prc_orders").countDocuments()).isEqualTo(1);
    }

    @Test void quotesInDifferentCurrenciesAreNotRankedAndOnlyInvitedSuppliersMayQuote() throws Exception {
        String rfq = owner(post(P + "/rfqs"), "{\"title\":\"x\",\"supplierIds\":[\"" + s1 + "\",\"" + s2 + "\"],\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"5\"}]}", 201).get("id").asText();
        quote(rfq, s1, "10", "2099-01-01", "INR"); quote(rfq, s2, "1", "2099-01-01", "USD");
        JsonNode cmp = owner(get(P + "/rfqs/" + rfq + "/comparison"), null, 200);
        for (JsonNode q : cmp.get("quotes")) assertThat(q.get("lowest").asBoolean()).isFalse();
        assertThat(cmp.get("note").asText()).contains("different currencies");
        owner(post(P + "/rfqs/" + rfq + "/quotes"), "{\"supplierId\":\"nope\",\"currency\":\"INR\",\"validUntil\":\"2099-01-01\",\"lines\":[{\"itemId\":\"" + item + "\",\"unitPrice\":\"1\"}]}", 400);
        member(get(P + "/rfqs"), null, 403);
    }
}
