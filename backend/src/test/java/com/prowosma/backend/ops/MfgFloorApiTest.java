package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** MFG-010: the shop-floor terminal, subcontracting beyond a cost entry, and rate setup help. */
class MfgFloorApiTest extends OpsApiTestBase {
    static final String M = "/api/manufacturing";
    String widget, cog, wh, bom, press, order;

    @BeforeEach
    void seed() throws Exception {
        for (String c : new String[]{"inv_items", "inv_warehouses", "inv_stock", "inv_movements", "mf_workcenters", "mf_boms", "mf_orders", "mf_inspections", "mf_serials", "mf_pm", "prc_orders"}) mongoTemplate.remove(new Query(), c);
        widget = owner(post("/api/inventory/items"), "{\"sku\":\"W-1\",\"name\":\"Widget\",\"uom\":\"pcs\"}", 201).get("id").asText();
        cog = owner(post("/api/inventory/items"), "{\"sku\":\"C-1\",\"name\":\"Cog\",\"uom\":\"pcs\"}", 201).get("id").asText();
        wh = owner(post("/api/inventory/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        owner(post("/api/inventory/receive"), "{\"itemId\":\"" + cog + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"100\",\"unitCost\":\"5.00\"}", 200);
        press = owner(post(M + "/work-centers"), "{\"code\":\"PRESS\",\"name\":\"Press line\",\"laborCostPerHour\":\"30\",\"machineCostPerHour\":\"10\",\"overheadPercent\":\"0\"}", 201).get("id").asText();
        String plating = owner(post(M + "/work-centers"), "{\"code\":\"PLATE\",\"name\":\"Plating\"}", 201).get("id").asText();
        bom = owner(post(M + "/boms"), "{\"productItemId\":\"" + widget + "\",\"outputQty\":\"1\",\"lines\":[{\"itemId\":\"" + cog + "\",\"quantity\":\"2\"}],\"operations\":["
                + "{\"workCenterId\":\"" + press + "\",\"name\":\"Press\",\"setupMinutes\":\"10\",\"runMinutesPerUnit\":\"1\"},"
                + "{\"workCenterId\":\"" + plating + "\",\"name\":\"Plate\",\"setupMinutes\":\"0\",\"runMinutesPerUnit\":\"1\",\"subcontract\":true,\"vendor\":\"Plating Co\"},"
                + "{\"workCenterId\":\"" + press + "\",\"name\":\"Pack\",\"setupMinutes\":\"0\",\"runMinutesPerUnit\":\"1\"}]}", 201).get("id").asText();
        owner(post(M + "/boms/" + bom + "/activate"), null, 200);
        order = owner(post(M + "/orders"), "{\"bomId\":\"" + bom + "\",\"quantity\":\"10\",\"warehouseId\":\"" + wh + "\",\"plannedStart\":\"" + LocalDate.now() + "\",\"plannedEnd\":\"" + LocalDate.now().plusDays(3) + "\"}", 201).get("id").asText();
        owner(post(M + "/orders/" + order + "/release"), null, 200);
        owner(post(M + "/orders/" + order + "/consume"), "{\"itemId\":\"" + cog + "\",\"quantity\":\"20\"}", 200);
    }

    @Test void anOperatorWhoIsNotAManagerWorksThroughTheirQueueInOrder() throws Exception {
        JsonNode q = member(get(M + "/terminal/queue?workCenterId=" + press), null, 200);
        assertThat(q).hasSize(1);                                              // the second press operation waits behind the plating
        assertThat(q.get(0).get("operation").asText()).isEqualTo("Press"); assertThat(q.get(0).get("status").asText()).isEqualTo("PENDING");
        member(post(M + "/orders/" + order + "/operations/1/start"), null, 403);             // the manager endpoints stay manager-only
        member(post(M + "/terminal/orders/" + order + "/operations/1/start"), null, 200);
        assertThat(code(member(post(M + "/terminal/orders/" + order + "/operations/1/start"), null, 409))).isEqualTo("WRONG_STATE");
        assertThat(code(member(post(M + "/terminal/orders/" + order + "/operations/2/start"), null, 409))).isEqualTo("SUBCONTRACTED");
        JsonNode running = member(get(M + "/terminal/queue?workCenterId=" + press), null, 200).get(0);
        assertThat(running.get("status").asText()).isEqualTo("RUNNING"); assertThat(running.get("operator").asText()).as("who started it").isEqualTo(memberEmail);
        JsonNode done = member(post(M + "/terminal/orders/" + order + "/operations/1/finish"), "{}", 200);
        JsonNode op = done.get("workOrders").get(0);
        assertThat(op.get("status").asText()).isEqualTo("DONE"); assertThat(op.get("operator").asText()).isEqualTo(memberEmail);
        assertThat(op.get("actualMinutes").decimalValue().signum()).isPositive();
        assertThat(member(get(M + "/terminal/queue?workCenterId=" + press), null, 200)).as("the plating is still outstanding").isEmpty();
        assertThat(code(member(post(M + "/terminal/orders/" + order + "/operations/1/finish"), "{}", 409))).isEqualTo("NOT_RUNNING");
        outsider(get(M + "/terminal/queue?workCenterId=" + press), null, 404);
    }

    @Test void aSubcontractOperationGoesOutAndComesBackWithItsChargeThenTheNextStepOpens() throws Exception {
        owner(post(M + "/terminal/orders/" + order + "/operations/1/start"), null, 200);
        owner(post(M + "/terminal/orders/" + order + "/operations/1/finish"), "{\"actualMinutes\":\"20\"}", 200);
        member(post(M + "/orders/" + order + "/operations/2/send-out"), "{\"expectedBack\":\"2030-01-01\"}", 403);
        assertThat(code(owner(post(M + "/orders/" + order + "/operations/2/send-out"), "{\"expectedBack\":\"2030-01-01\",\"poNumber\":\"PO-NONE\"}", 400))).isEqualTo("UNKNOWN_PO");
        assertThat(code(owner(post(M + "/orders/" + order + "/operations/3/send-out"), "{\"expectedBack\":\"2030-01-01\"}", 409))).isEqualTo("NOT_SUBCONTRACT");
        mongoTemplate.getCollection("prc_orders").insertOne(new Document("_id", "po1").append("organizationId", workspaceId).append("number", "PO-7").append("status", "APPROVED"));
        owner(post(M + "/orders/" + order + "/operations/2/send-out"), "{\"expectedBack\":\"2020-01-01\",\"poNumber\":\"PO-7\",\"quantity\":\"10\"}", 200);
        assertThat(code(owner(post(M + "/orders/" + order + "/operations/2/send-out"), "{\"expectedBack\":\"2030-01-01\"}", 409))).isEqualTo("WRONG_STATE");
        JsonNode out = owner(get(M + "/at-suppliers"), null, 200);
        assertThat(out).hasSize(1); assertThat(out.get(0).get("vendor").asText()).isEqualTo("Plating Co"); assertThat(out.get(0).get("late").asBoolean()).isTrue(); assertThat(out.get(0).get("poNumber").asText()).isEqualTo("PO-7");
        assertThat(member(get(M + "/terminal/queue?workCenterId=" + press), null, 200)).as("the pack step must wait for the plating").isEmpty();
        assertThat(code(owner(post(M + "/orders/" + order + "/operations/2/receive-back"), "{\"quantity\":\"11\",\"cost\":\"80.00\"}", 400))).isEqualTo("MORE_THAN_SENT");
        JsonNode part = owner(post(M + "/orders/" + order + "/operations/2/receive-back"), "{\"quantity\":\"6\",\"cost\":\"50.00\"}", 200);
        assertThat(part.get("workOrders").get(1).get("status").asText()).as("still with the supplier").isEqualTo("AT_SUPPLIER");
        assertThat(code(owner(post(M + "/orders/" + order + "/operations/2/receive-back"), "{\"quantity\":\"3\",\"cost\":\"30.00\",\"closeShort\":true}", 400))).isEqualTo("REASON_REQUIRED");
        JsonNode back = owner(post(M + "/orders/" + order + "/operations/2/receive-back"), "{\"quantity\":\"3\",\"cost\":\"30.00\",\"closeShort\":true,\"reason\":\"One lost in plating\"}", 200);
        assertThat(back.get("workOrders").get(1).get("status").asText()).isEqualTo("DONE"); assertThat(back.get("workOrders").get(1).get("shortBy").decimalValue()).isEqualByComparingTo("1");
        assertThat(back.get("scrapQty").decimalValue()).as("the missing unit is written off").isEqualByComparingTo("1");
        assertThat(back.get("costing").get("subcontract").decimalValue()).isEqualByComparingTo("80.00");
        assertThat(code(owner(post(M + "/orders/" + order + "/operations/2/receive-back"), "{\"quantity\":\"1\",\"cost\":\"1.00\"}", 409))).isEqualTo("NOT_AT_SUPPLIER");
        assertThat(owner(get(M + "/at-suppliers"), null, 200)).isEmpty();
        assertThat(member(get(M + "/terminal/queue?workCenterId=" + press), null, 200)).hasSize(1);
        member(post(M + "/terminal/orders/" + order + "/operations/3/start"), null, 200);
        member(post(M + "/terminal/orders/" + order + "/operations/3/finish"), "{\"actualMinutes\":\"10\"}", 200);
        owner(post(M + "/orders/" + order + "/complete"), "{}", 200);
        JsonNode stock = owner(get("/api/inventory/stock?itemId=" + widget), null, 200).get(0);
        assertThat(stock.get("onHand").decimalValue()).as("only the 9 that exist are in stock").isEqualByComparingTo("9");
    }

    @Test void onlyTheWholeGoodQuantityCanBeSentOut() throws Exception {
        owner(post(M + "/terminal/orders/" + order + "/operations/1/start"), null, 200);
        owner(post(M + "/terminal/orders/" + order + "/operations/1/finish"), "{\"actualMinutes\":\"20\"}", 200);
        assertThat(code(owner(post(M + "/orders/" + order + "/operations/2/send-out"), "{\"expectedBack\":\"2030-01-01\",\"quantity\":\"5\"}", 400))).isEqualTo("SEND_ALL");
        assertThat(code(owner(post(M + "/orders/" + order + "/operations/2/send-out"), "{\"expectedBack\":\"2030-01-01\",\"quantity\":\"50\"}", 400))).isEqualTo("MORE_THAN_MADE");
    }

    @Test void rateHelpShowsItsWorkAndRefusesNonsense() throws Exception {
        String body = "{\"people\":\"2\",\"hoursPerYear\":\"1800\",\"machineHoursPerYear\":\"3600\",\"utilisationPercent\":\"80\",\"yearlyPayAndOnCosts\":\"144000\",\"machines\":\"1\",\"yearlyMachineCosts\":\"11520\",\"yearlyOverhead\":\"10000\"}";
        JsonNode r = owner(post(M + "/rate-help"), body, 200);
        assertThat(r.get("laborCostPerHour").decimalValue()).isEqualByComparingTo("50.00");    // 144000 / (2 x 1800 x 0.8 = 2880)
        assertThat(r.get("machineCostPerHour").decimalValue()).isEqualByComparingTo("4.00");   // 11520 / (1 x 3600 x 0.8): two shifts, not one person's hours
        assertThat(r.get("overheadPercent").decimalValue()).isEqualByComparingTo("6.43");      // 10000 / (144000 + 11520)
        assertThat(r.get("steps")).hasSize(4);
        member(post(M + "/rate-help"), body, 403);
        owner(post(M + "/rate-help"), body.replace("\"80\"", "\"120\""), 400);
        owner(post(M + "/rate-help"), body.replace("\"2\"", "\"0\""), 400);
    }
}
