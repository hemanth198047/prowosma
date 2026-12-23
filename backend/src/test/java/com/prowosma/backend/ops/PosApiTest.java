package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** A till shift from opening float to closing count: one sale, a part return, the drawer total worked out by hand, and a return larger than the sale refused. */
class PosApiTest extends OpsApiTestBase {
    String product, variant, register, shift;

    @BeforeEach
    void seed() throws Exception {
        for (String c : new String[]{"inv_items", "inv_warehouses", "inv_stock", "inv_movements", "cm_stores", "cm_products", "cm_registers", "cm_sessions", "cm_sales", "cm_orders", "cm_returns", "cm_giftcards", "cm_customers", "cm_pages", "cm_coupons", "cm_carts", "cm_credits", "cm_loyalty"}) mongoTemplate.remove(new Query(), c);
        String wh = owner(post("/api/inventory/warehouses"), "{\"code\":\"SHOP\",\"name\":\"Shop\"}", 201).get("id").asText();
        String store = owner(post("/api/commerce/stores"), "{\"slug\":\"main-store\",\"name\":\"Main\",\"currency\":\"INR\",\"warehouseId\":\"" + wh + "\"}", 201).get("id").asText();
        JsonNode p = owner(post("/api/commerce/products"), "{\"title\":\"Gadget\",\"slug\":\"gadget-x\",\"storeId\":\"" + store + "\",\"status\":\"ACTIVE\",\"variants\":[{\"sku\":\"G1\",\"price\":\"250.00\"}]}", 201);
        product = p.get("id").asText(); variant = p.get("variants").get(0).get("id").asText();
        register = owner(post("/api/commerce/pos/registers"), "{\"name\":\"Till 1\",\"storeId\":\"" + store + "\",\"warehouseId\":\"" + wh + "\"}", 201).get("id").asText();
        shift = owner(post("/api/commerce/pos/registers/" + register + "/open"), "{\"openingFloat\":\"1000.00\"}", 200).get("id").asText();
    }
    String sale() throws Exception {
        return owner(post("/api/commerce/pos/sales"), "{\"sessionId\":\"" + shift + "\",\"clientId\":\"c-1\",\"lines\":[{\"productId\":\"" + product + "\",\"variantId\":\"" + variant + "\",\"quantity\":\"2\"}],\"payments\":[{\"method\":\"CASH\",\"amount\":\"500.00\"}]}", 200).get("id").asText();
    }

    @Test void saleReturnAndClosingCountAgreeWithTheDrawer() throws Exception {
        String id = sale();                                                                  // 2 x 250.00 = 500.00 cash in
        String back = "{\"sessionId\":\"" + shift + "\",\"reason\":\"Faulty item\",\"refundTo\":\"CASH\",\"lines\":[{\"variantId\":\"" + variant + "\",\"quantity\":\"%s\"}]}";
        owner(post("/api/commerce/pos/sales/" + id + "/return"), back.formatted("1"), 200);       // 250.00 cash out
        assertThat(owner(post("/api/commerce/pos/sales/" + id + "/return"), back.formatted("2"), 409)).isNotNull();   // only 1 of the 2 is left to return
        // drawer = 1000.00 float + 500.00 sale - 250.00 refund = 1250.00
        assertThat(code(owner(post("/api/commerce/pos/shifts/" + shift + "/close"), "{\"countedCash\":\"1200.00\"}", 400))).isEqualTo("VARIANCE_NOTE_REQUIRED");
        owner(post("/api/commerce/pos/shifts/" + shift + "/close"), "{\"countedCash\":\"1250.00\"}", 200);
        assertThat(code(owner(post("/api/commerce/pos/shifts/" + shift + "/close"), "{\"countedCash\":\"1250.00\"}", 409))).isEqualTo("SHIFT_CLOSED");
    }

    @Test void membersCannotRunTheTillAndOtherWorkspacesCannotReachTheShift() throws Exception {
        member(post("/api/commerce/pos/registers/" + register + "/open"), "{\"openingFloat\":\"1.00\"}", 403);
        outsider(get("/api/commerce/pos/shifts/" + shift), null, 404);
        outsider(post("/api/commerce/pos/shifts/" + shift + "/close"), "{\"countedCash\":\"1000.00\"}", 404);
        assertThat(owner(get("/api/commerce/pos/shifts/" + shift), null, 200).get("status").asText()).isEqualTo("OPEN");
    }
}
