package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** MFG-010: badge and PIN operators, subcontract materials and purchase-order checks, authorised rate snapshots. In-memory Mongo only. */
class MfgSubcontractApiTest extends OpsApiTestBase {
    static final String M = "/api/manufacturing";
    String widget, cog, wh, bom, press, order;

    @BeforeEach
    void seed() throws Exception {
        for (String c : new String[]{"inv_items", "inv_warehouses", "inv_stock", "inv_movements", "mf_workcenters", "mf_boms", "mf_orders", "mf_inspections", "mf_serials", "mf_pm", "prc_orders", "prc_suppliers", "mfg_operators", "mfg_operator_sessions", "mfg_settings", "mfg_sub_materials", "mfg_rate_snapshots", "ast_assets", "pay_assignments", "ops_audit"}) mongoTemplate.remove(new Query(), c);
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

    static final String PIN = "482915";
    String badge(String name) throws Exception { return owner(post(M + "/operators"), "{\"name\":\"" + name + "\"}", 201).get("badge").asText(); }
    String session(String badge, String pin) throws Exception { return member(post(M + "/terminal/operator-session"), "{\"badge\":\"" + badge + "\",\"pin\":\"" + pin + "\"}", 200).get("session").asText(); }
    JsonNode withSession(String token, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        b.header("X-Operator-Session", token);
        return member(b, body, expect);
    }

    @Test void anOperatorSignsInWithTheirOwnBadgeAndPinAndEveryJobRecordsWhoAndWhere() throws Exception {
        member(post(M + "/operators"), "{\"name\":\"Asha\"}", 403);
        assertThat(outsider(get(M + "/operators"), null, 200)).as("another workspace sees none").isEmpty();
        String b = badge("Asha Rao");
        assertThat(mongoTemplate.findAll(Document.class, "mfg_operators").toString()).as("only a hash of the badge is kept").doesNotContain(b);
        assertThat(code(owner(post(M + "/operators"), "{\"name\":\"asha rao\"}", 409))).isEqualTo("DUPLICATE_NAME");
        assertThat(code(member(post(M + "/terminal/operator-session"), "{\"badge\":\"" + b + "\",\"pin\":\"" + PIN + "\"}", 401))).as("no PIN yet").isEqualTo("BADGE_OR_PIN_WRONG");
        assertThat(code(member(post(M + "/terminal/operator-pin"), "{\"badge\":\"" + b + "\",\"newPin\":\"123456\"}", 400))).isEqualTo("WEAK_PIN");
        assertThat(code(member(post(M + "/terminal/operator-pin"), "{\"badge\":\"" + b + "\",\"newPin\":\"111111\"}", 400))).isEqualTo("WEAK_PIN");
        member(post(M + "/terminal/operator-pin"), "{\"badge\":\"" + b + "\",\"newPin\":\"" + PIN + "\"}", 200);
        assertThat(mongoTemplate.findAll(Document.class, "mfg_operators").toString()).as("the PIN is a hash").doesNotContain(PIN);
        assertThat(code(member(post(M + "/terminal/operator-pin"), "{\"badge\":\"" + b + "\",\"newPin\":\"739204\"}", 401))).as("changing needs the current PIN").isEqualTo("BADGE_OR_PIN_WRONG");
        // a PIN alone opens nothing; a wrong badge with the right PIN opens nothing
        assertThat(code(member(post(M + "/terminal/operator-session"), "{\"pin\":\"" + PIN + "\"}", 401))).isEqualTo("BADGE_OR_PIN_WRONG");
        assertThat(code(member(post(M + "/terminal/operator-session"), "{\"badge\":\"BNOTABADGE\",\"pin\":\"" + PIN + "\"}", 401))).isEqualTo("BADGE_OR_PIN_WRONG");
        outsider(post(M + "/terminal/operator-session"), "{\"badge\":\"" + b + "\",\"pin\":\"" + PIN + "\"}", 401);
        String t = session(b, PIN);
        withSession(t, post(M + "/terminal/orders/" + order + "/operations/1/start"), null, 200);
        JsonNode running = member(get(M + "/terminal/queue?workCenterId=" + press), null, 200).get(0);
        assertThat(running.get("operator").asText()).isEqualTo("Asha Rao");
        withSession(t, post(M + "/terminal/orders/" + order + "/operations/1/finish"), "{\"actualMinutes\":\"15\"}", 200);
        Document op = ((java.util.List<Document>) mongoTemplate.findOne(new Query(), Document.class, "mf_orders").get("workOrders")).get(0);
        assertThat(op.getString("operator")).isEqualTo("Asha Rao"); assertThat(op.getString("operatorId")).isNotBlank(); assertThat(op.getString("terminalUser")).isEqualTo(memberEmail);
        // the session belongs to the terminal login that opened it
        assertThat(code(as(otherOwnerToken(), otherWorkspaceId, post(M + "/terminal/orders/" + order + "/operations/1/start").header("X-Operator-Session", t), null, 401))).isEqualTo("OPERATOR_SESSION_ENDED");
        assertThat(code(as(adminToken(), workspaceId, post(M + "/terminal/orders/" + order + "/operations/3/start").header("X-Operator-Session", t), null, 401))).as("another login in the same workspace can't borrow it").isEqualTo("OPERATOR_SESSION_ENDED");
        owner(post(M + "/terminal/operator-session/end").header("X-Operator-Session", t), null, 204);
        assertThat(code(withSession(t, post(M + "/terminal/orders/" + order + "/operations/3/start"), null, 401))).isEqualTo("OPERATOR_SESSION_ENDED");
    }

    @Test void requiringSignInLockoutIdleExpiryDisableAndReissueAllCutAccess() throws Exception {
        assertThat(code(owner(put(M + "/operator-settings"), "{\"requireOperator\":true}", 409))).as("nobody could sign in").isEqualTo("NO_OPERATORS");
        String b = badge("Asha Rao");
        member(post(M + "/terminal/operator-pin"), "{\"badge\":\"" + b + "\",\"newPin\":\"" + PIN + "\"}", 200);
        owner(put(M + "/operator-settings"), "{\"requireOperator\":true}", 200);
        assertThat(code(member(post(M + "/terminal/orders/" + order + "/operations/1/start"), null, 403))).isEqualTo("OPERATOR_REQUIRED");
        for (int i = 0; i < 5; i++) member(post(M + "/terminal/operator-session"), "{\"badge\":\"" + b + "\",\"pin\":\"000019\"}", 401);
        assertThat(code(member(post(M + "/terminal/operator-session"), "{\"badge\":\"" + b + "\",\"pin\":\"" + PIN + "\"}", 401))).as("locked even with the right PIN").isEqualTo("BADGE_OR_PIN_WRONG");
        mongoTemplate.updateFirst(new Query(), new org.springframework.data.mongodb.core.query.Update().unset("lockedUntil"), "mfg_operators");
        String t = session(b, PIN);
        // idle for more than 15 minutes ends the session
        mongoTemplate.updateFirst(new Query(), new org.springframework.data.mongodb.core.query.Update().set("lastSeen", new java.util.Date(System.currentTimeMillis() - 16 * 60_000L)), "mfg_operator_sessions");
        assertThat(code(withSession(t, post(M + "/terminal/orders/" + order + "/operations/1/start"), null, 401))).isEqualTo("OPERATOR_SESSION_ENDED");
        String t2 = session(b, PIN);
        String id = owner(get(M + "/operators"), null, 200).get(0).get("id").asText();
        owner(post(M + "/operators/" + id + "/disable"), null, 200);
        assertThat(code(withSession(t2, post(M + "/terminal/orders/" + order + "/operations/1/start"), null, 401))).isEqualTo("OPERATOR_SESSION_ENDED");
        owner(post(M + "/operators/" + id + "/enable"), null, 200);
        String fresh = owner(post(M + "/operators/" + id + "/reissue-badge"), null, 200).get("badge").asText();
        member(post(M + "/terminal/operator-session"), "{\"badge\":\"" + b + "\",\"pin\":\"" + PIN + "\"}", 401);
        session(fresh, PIN);
        assertThat(mongoTemplate.count(new Query(org.springframework.data.mongodb.core.query.Criteria.where("action").is("OPERATOR_LOCKED")), "ops_audit")).isEqualTo(1);
    }

    String vendorPo(String number, String status, String supplierId, String total) {
        mongoTemplate.getCollection("prc_orders").insertOne(new Document("_id", number).append("organizationId", workspaceId).append("number", number).append("status", status).append("supplierId", supplierId).append("total", new org.bson.types.Decimal128(new BigDecimal(total))));
        return number;
    }

    @Test void aSubcontractMustNameAnApprovedPoOfThatSupplierMaterialsAreTrackedAtTheSupplierAndChargesAreHeldToThePo() throws Exception {
        String plating = owner(post("/api/procurement/suppliers"), "{\"code\":\"PLC\",\"name\":\"Plating Co\",\"status\":\"APPROVED\"}", 201).get("id").asText();
        String other = owner(post("/api/procurement/suppliers"), "{\"code\":\"OTH\",\"name\":\"Other Ltd\",\"status\":\"APPROVED\"}", 201).get("id").asText();
        owner(post(M + "/terminal/orders/" + order + "/operations/1/start"), null, 200);
        owner(post(M + "/terminal/orders/" + order + "/operations/1/finish"), "{\"actualMinutes\":\"20\"}", 200);
        vendorPo("PO-DRAFT", "DRAFT", plating, "100.00"); vendorPo("PO-WRONG", "APPROVED", other, "100.00"); vendorPo("PO-OK", "APPROVED", plating, "100.00");
        assertThat(code(owner(post(M + "/orders/" + order + "/operations/2/send-out"), "{\"expectedBack\":\"2030-01-01\",\"poNumber\":\"PO-DRAFT\"}", 409))).isEqualTo("PO_NOT_APPROVED");
        assertThat(code(owner(post(M + "/orders/" + order + "/operations/2/send-out"), "{\"expectedBack\":\"2030-01-01\",\"poNumber\":\"PO-WRONG\"}", 409))).isEqualTo("PO_SUPPLIER_MISMATCH");
        owner(post(M + "/orders/" + order + "/operations/2/send-out"), "{\"expectedBack\":\"2030-01-01\",\"poNumber\":\"PO-OK\"}", 200);
        // materials go to a location held in the supplier's name
        member(post(M + "/orders/" + order + "/operations/2/materials/issue"), "{\"itemId\":\"" + cog + "\",\"quantity\":\"10\",\"fromWarehouseId\":\"" + wh + "\"}", 403);
        assertThat(code(owner(post(M + "/orders/" + order + "/operations/2/materials/issue"), "{\"itemId\":\"" + cog + "\",\"quantity\":\"500\",\"fromWarehouseId\":\"" + wh + "\"}", 409))).isEqualTo("INSUFFICIENT_STOCK");
        owner(post(M + "/orders/" + order + "/operations/2/materials/issue"), "{\"itemId\":\"" + cog + "\",\"quantity\":\"10\",\"fromWarehouseId\":\"" + wh + "\"}", 200);
        assertThat(code(owner(post(M + "/orders/" + order + "/operations/2/materials/return"), "{\"itemId\":\"" + cog + "\",\"quantity\":\"11\",\"toWarehouseId\":\"" + wh + "\"}", 400))).isEqualTo("MORE_THAN_OUT");
        owner(post(M + "/orders/" + order + "/operations/2/materials/return"), "{\"itemId\":\"" + cog + "\",\"quantity\":\"4\",\"toWarehouseId\":\"" + wh + "\"}", 200);
        assertThat(code(owner(post(M + "/orders/" + order + "/operations/2/materials/scrap"), "{\"itemId\":\"" + cog + "\",\"quantity\":\"2\"}", 400))).isEqualTo("REASON_REQUIRED");
        JsonNode rec = owner(post(M + "/orders/" + order + "/operations/2/materials/scrap"), "{\"itemId\":\"" + cog + "\",\"quantity\":\"2\",\"reason\":\"Dropped in the bath\"}", 200);
        assertThat(rec.get("materials").get(0).get("atSupplier").decimalValue()).isEqualByComparingTo("4");
        assertThat(rec.get("materialValueOut").decimalValue()).isEqualByComparingTo("50"); assertThat(rec.get("materialValueBack").decimalValue()).isEqualByComparingTo("20"); assertThat(rec.get("materialValueScrapped").decimalValue()).isEqualByComparingTo("10"); assertThat(rec.get("materialValueAtSupplier").decimalValue()).isEqualByComparingTo("20");
        // the operation can't be closed while material is out there
        assertThat(code(owner(post(M + "/orders/" + order + "/operations/2/receive-back"), "{\"quantity\":\"10\",\"cost\":\"60.00\"}", 409))).isEqualTo("MATERIAL_AT_SUPPLIER");
        owner(post(M + "/orders/" + order + "/operations/2/materials/return"), "{\"itemId\":\"" + cog + "\",\"quantity\":\"4\",\"toWarehouseId\":\"" + wh + "\"}", 200);
        // charges are held to the purchase order total
        owner(post(M + "/orders/" + order + "/operations/2/receive-back"), "{\"quantity\":\"6\",\"cost\":\"80.00\"}", 200);
        JsonNode over = owner(post(M + "/orders/" + order + "/operations/2/receive-back"), "{\"quantity\":\"4\",\"cost\":\"30.00\"}", 409);
        assertThat(code(over)).isEqualTo("OVER_PO");
        owner(post(M + "/orders/" + order + "/operations/2/receive-back"), "{\"quantity\":\"4\",\"cost\":\"30.00\",\"overPoReason\":\"Extra polishing agreed by phone\"}", 200);
        JsonNode done = owner(get(M + "/orders/" + order + "/operations/2/reconciliation"), null, 200);
        assertThat(done.get("settled").asBoolean()).isTrue(); assertThat(done.get("charges").decimalValue()).isEqualByComparingTo("110"); assertThat(done.get("poRemaining").decimalValue()).isEqualByComparingTo("-10");
        assertThat(done.get("materials").get(0).get("atSupplier").decimalValue()).isEqualByComparingTo("0");
        outsider(get(M + "/orders/" + order + "/operations/2/reconciliation"), null, 404);
        outsider(post(M + "/orders/" + order + "/operations/2/materials/issue"), "{\"itemId\":\"" + cog + "\",\"quantity\":\"1\",\"fromWarehouseId\":\"" + wh + "\"}", 404);
    }

    @Test void rateSnapshotsAreReleasedByTheOwnerOfTheDataThenAppliedAsASeparateStepAndNeverEditedOrShowPay() throws Exception {
        mongoTemplate.getCollection("ast_assets").insertOne(new Document("_id", "a1").append("organizationId", workspaceId).append("tag", "PRESS-1").append("purchaseCost", new org.bson.types.Decimal128(new BigDecimal("120000"))).append("salvageValue", new org.bson.types.Decimal128(new BigDecimal("0"))).append("usefulLifeMonths", 60).append("status", "IN_STOCK"));
        assertThat(code(owner(post(M + "/rate-snapshots"), "{\"workCenterId\":\"" + press + "\",\"hoursPerMonth\":\"200\"}", 400))).isEqualTo("NO_SOURCE");
        assertThat(call(post(M + "/rate-snapshots"), ownerToken(), workspaceId, "{\"workCenterId\":\"" + press + "\",\"hoursPerMonth\":\"200\",\"employeeIds\":[\"e1\",\"e2\"]}").getResponse().getStatus()).as("fewer than 3 people, or not a payroll administrator").isIn(400, 403);
        assertThat(call(post(M + "/rate-snapshots"), memberToken(), workspaceId, "{\"workCenterId\":\"" + press + "\",\"hoursPerMonth\":\"200\",\"employeeIds\":[\"e1\",\"e2\",\"e3\"]}").getResponse().getStatus()).isEqualTo(403);
        outsider(post(M + "/rate-snapshots"), "{\"workCenterId\":\"" + press + "\",\"hoursPerMonth\":\"200\",\"assetIds\":[\"a1\"]}", 404);
        JsonNode s = owner(post(M + "/rate-snapshots"), "{\"workCenterId\":\"" + press + "\",\"hoursPerMonth\":\"200\",\"assetIds\":[\"a1\"]}", 201);
        assertThat(s.get("machineCostPerHour").decimalValue()).as("120000 / 60 months / 200 hours").isEqualByComparingTo("10.00");
        assertThat(owner(get(M + "/work-centers"), null, 200).toString()).as("not applied yet: still the typed 10 and 30").contains("30");
        member(post(M + "/rate-snapshots"), "{\"workCenterId\":\"" + press + "\",\"hoursPerMonth\":\"200\",\"assetIds\":[\"a1\"]}", 403);
        member(post(M + "/rate-snapshots/" + s.get("id").asText() + "/apply"), null, 403);
        owner(post(M + "/rate-snapshots/" + s.get("id").asText() + "/apply"), null, 200);
        assertThat(code(owner(post(M + "/rate-snapshots/" + s.get("id").asText() + "/apply"), null, 409))).isEqualTo("ALREADY_APPLIED");
        outsider(post(M + "/rate-snapshots/" + s.get("id").asText() + "/apply"), null, 404);
        assertThat(s.toString()).doesNotContain("monthlyBasic");
    }
}
