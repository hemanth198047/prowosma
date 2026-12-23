package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** A production order from bill of materials to finished stock, with the cost worked out by hand. */
class ManufacturingApiTest extends OpsApiTestBase {
    String widget, cog, wh, bom;

    @BeforeEach
    void seed() throws Exception {
        for (String c : new String[]{"inv_items", "inv_warehouses", "inv_stock", "inv_movements", "mf_workcenters", "mf_boms", "mf_orders", "mf_inspections", "mf_serials", "mf_pm"}) mongoTemplate.remove(new Query(), c);
        widget = owner(post("/api/inventory/items"), "{\"sku\":\"W-1\",\"name\":\"Widget\",\"uom\":\"pcs\"}", 201).get("id").asText();
        cog = owner(post("/api/inventory/items"), "{\"sku\":\"C-1\",\"name\":\"Cog\",\"uom\":\"pcs\"}", 201).get("id").asText();
        wh = owner(post("/api/inventory/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        owner(post("/api/inventory/receive"), "{\"itemId\":\"" + cog + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"100\",\"unitCost\":\"5.00\"}", 200);
        bom = owner(post("/api/manufacturing/boms"), "{\"productItemId\":\"" + widget + "\",\"outputQty\":\"1\",\"lines\":[{\"itemId\":\"" + cog + "\",\"quantity\":\"2\"}]}", 201).get("id").asText();
        owner(post("/api/manufacturing/boms/" + bom + "/activate"), null, 200);
    }
    String order(String qty) throws Exception {
        return owner(post("/api/manufacturing/orders"), "{\"bomId\":\"" + bom + "\",\"quantity\":\"" + qty + "\",\"warehouseId\":\"" + wh + "\",\"plannedStart\":\"" + LocalDate.now() + "\",\"plannedEnd\":\"" + LocalDate.now().plusDays(3) + "\"}", 201).get("id").asText();
    }
    JsonNode stock(String item) throws Exception { return owner(get("/api/inventory/stock?itemId=" + item), null, 200).get(0); }

    @Test void orderConsumesComponentsAndReceivesFinishedStockAtHandComputedCost() throws Exception {
        String id = order("10");                                    // 10 widgets x 2 cogs = 20 cogs planned
        owner(post("/api/manufacturing/orders/" + id + "/release"), null, 200);
        assertThat(code(owner(post("/api/manufacturing/orders/" + id + "/release"), null, 409))).isEqualTo("NOT_DRAFT");
        assertThat(code(owner(post("/api/manufacturing/orders/" + id + "/consume"), "{\"itemId\":\"" + cog + "\",\"quantity\":\"41\"}", 409))).isEqualTo("OVER_CONSUMPTION");   // more than twice the 20 planned
        owner(post("/api/manufacturing/orders/" + id + "/consume"), "{\"itemId\":\"" + cog + "\",\"quantity\":\"20\"}", 200);
        assertThat(stock(cog).get("onHand").decimalValue()).isEqualByComparingTo("80");
        owner(post("/api/manufacturing/orders/" + id + "/complete"), "{}", 200);
        JsonNode w = stock(widget);
        assertThat(w.get("onHand").decimalValue()).isEqualByComparingTo("10");
        assertThat(w.get("avgCost").decimalValue()).isEqualByComparingTo("10");            // 20 cogs x 5.00 = 100.00 over 10 widgets
        assertThat(code(owner(post("/api/manufacturing/orders/" + id + "/complete"), "{}", 409))).isEqualTo("NOT_RUNNING");
        assertThat(stock(widget).get("onHand").decimalValue()).isEqualByComparingTo("10"); // the refused repeat added nothing
    }

    @Test void anOrderThatNeedsMoreThanIsInStockIsRefusedAtRelease() throws Exception {
        String id = order("60");                                    // needs 120 cogs, 100 on hand
        assertThat(code(owner(post("/api/manufacturing/orders/" + id + "/release"), null, 409))).isEqualTo("SHORTAGE");
    }

    @Test void membersCannotPlanAndOtherWorkspacesCannotReachTheOrder() throws Exception {
        String id = order("1");
        member(post("/api/manufacturing/boms"), "{\"productItemId\":\"" + widget + "\",\"lines\":[]}", 403);
        member(post("/api/manufacturing/orders/" + id + "/release"), null, 403);
        outsider(get("/api/manufacturing/orders/" + id), null, 404);
        outsider(post("/api/manufacturing/orders/" + id + "/release"), null, 404);
        assertThat(owner(get("/api/manufacturing/orders/" + id), null, 200).get("status").asText()).isEqualTo("DRAFT");
    }
}
