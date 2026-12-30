package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.prowosma.backend.inventory.InvMovement;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** INV-001: FIFO and specific identification, the controlled method change, pick/pack/dispatch with scanning, and the per-receipt journal. In-memory Mongo only. */
class InvValuationApiTest extends OpsApiTestBase {
    static final String I = "/api/inventory", ACC = "/api/accounting";
    String wh, wh2;
    Map<String, String> ids = new HashMap<>();

    @BeforeEach
    void clean() throws Exception {
        for (String c : new String[]{"inv_items", "inv_warehouses", "inv_stock", "inv_lots", "inv_movements", "inv_settings", "inv_method_changes", "inv_picks", "inv_postings", "inv_receipt_journals", "prc_suppliers", "prc_orders", "prc_receipts", "ops_counters",
                "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts"}) mongoTemplate.remove(new Query(), c);
        wh = owner(post(I + "/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        wh2 = owner(post(I + "/warehouses"), "{\"code\":\"B2\",\"name\":\"Second\"}", 201).get("id").asText();
    }

    String item(String sku, String extra) throws Exception { return owner(post(I + "/items"), "{\"sku\":\"" + sku + "\",\"name\":\"" + sku + "\"" + extra + "}", 201).get("id").asText(); }
    String recv(String item, String w, String qty, String cost, String extra) { return "{\"itemId\":\"" + item + "\",\"warehouseId\":\"" + w + "\",\"quantity\":\"" + qty + "\",\"unitCost\":\"" + cost + "\"" + extra + "}"; }
    String iss(String item, String w, String qty, String extra) { return "{\"itemId\":\"" + item + "\",\"warehouseId\":\"" + w + "\",\"quantity\":\"" + qty + "\"" + extra + "}"; }
    JsonNode on(String item, String w) throws Exception { for (JsonNode s : owner(get(I + "/stock?itemId=" + item + "&warehouseId=" + w), null, 200)) return s; return null; }

    /** The issue movements of an item as "qty@cost" in the order they happened. */
    String issues(String item) throws Exception {
        StringBuilder sb = new StringBuilder();
        java.util.List<JsonNode> all = new java.util.ArrayList<>(); for (JsonNode m : owner(get(I + "/movements?itemId=" + item + "&limit=100"), null, 200)) all.add(m);
        java.util.Collections.reverse(all);
        for (JsonNode m : all) if (m.get("type").asText().equals("ISSUE")) sb.append(m.get("quantity").decimalValue().abs().stripTrailingZeros().toPlainString()).append("@").append(m.get("unitCost").decimalValue().stripTrailingZeros().toPlainString()).append(" ");
        return sb.toString().trim();
    }

    void change(String body) throws Exception {
        JsonNode ch = owner(post(I + "/valuation/changes"), body, 201);
        String id = ch.get("id").asText();
        assertThat(owner(post(I + "/valuation/changes/" + id + "/approve"), null, 409).toString()).as("the proposer can't approve").contains("SECOND_PERSON");
        admin(post(I + "/valuation/changes/" + id + "/approve"), null, 200);
        assertThat(owner(post(I + "/valuation/changes/" + id + "/apply"), null, 200).get("status").asText()).isEqualTo("APPLIED");
    }
    String proposal(String to, String scopeExtra) { return "{\"toMethod\":\"" + to + "\",\"reason\":\"Auditors approved FIFO for this stock\",\"accountantName\":\"R. Mehta\",\"approvalRef\":\"Audit memo 2026/14\"" + scopeExtra + "}"; }

    @Test void fifoUsesTheOldestCostFirstAndKeepsTheValueExactAndTransfersAndCountsFollowTheLayers() throws Exception {
        change(proposal("FIFO", ""));
        String it = item("BOLT", "");
        owner(post(I + "/receive"), recv(it, wh, "10", "10", ""), 200);
        owner(post(I + "/receive"), recv(it, wh, "10", "20", ""), 200);
        owner(post(I + "/issue"), iss(it, wh, "15", ""), 200);
        assertThat(issues(it)).isEqualTo("10@10 5@20");
        JsonNode s = on(it, wh);
        assertThat(s.get("onHand").decimalValue()).isEqualByComparingTo("5"); assertThat(s.get("value").decimalValue()).isEqualByComparingTo("100.00"); assertThat(s.get("avgCost").decimalValue()).isEqualByComparingTo("20");
        // transfer takes the oldest layer's cost with it, and the destination keeps it as its own layer
        owner(post(I + "/receive"), recv(it, wh, "5", "30", ""), 200);
        owner(post(I + "/transfer"), "{\"itemId\":\"" + it + "\",\"fromWarehouseId\":\"" + wh + "\",\"toWarehouseId\":\"" + wh2 + "\",\"quantity\":\"7\"}", 200);
        assertThat(on(it, wh2).get("value").decimalValue()).as("5@20 + 2@30").isEqualByComparingTo("160.00");
        assertThat(on(it, wh).get("value").decimalValue()).as("3@30 left").isEqualByComparingTo("90.00");
        owner(post(I + "/issue"), iss(it, wh2, "6", ""), 200);
        assertThat(issues(it)).endsWith("5@20 1@30");
        // a count loss takes the oldest cost, a gain comes in at the current average
        owner(post(I + "/count"), "{\"itemId\":\"" + it + "\",\"warehouseId\":\"" + wh + "\",\"counted\":\"2\",\"reason\":\"Damaged\"}", 200);
        assertThat(on(it, wh).get("value").decimalValue()).isEqualByComparingTo("60.00");
        owner(post(I + "/count"), "{\"itemId\":\"" + it + "\",\"warehouseId\":\"" + wh + "\",\"counted\":\"4\",\"reason\":\"Found\"}", 200);
        assertThat(on(it, wh).get("value").decimalValue()).isEqualByComparingTo("120.00");
        // stock can never be issued past what is there
        owner(post(I + "/issue"), iss(it, wh, "99", ""), 409);
    }

    @Test void theMethodIsStampedOnTheRowSoLaterPolicyChangesNeverSwitchExistingStockAndTheChangeConvertsWithValueKept() throws Exception {
        String it = item("NUT", "");
        owner(post(I + "/receive"), recv(it, wh, "10", "10", ""), 200);
        owner(post(I + "/receive"), recv(it, wh, "10", "20", ""), 200);          // weighted average 15
        assertThat(on(it, wh).get("value").decimalValue()).isEqualByComparingTo("300.00");
        change(proposal("FIFO", ""));
        assertThat(on(it, wh).get("value").decimalValue()).as("conversion keeps the value").isEqualByComparingTo("300.00");
        JsonNode ch = owner(get(I + "/valuation"), null, 200).get("changes").get(0);
        assertThat(ch.get("valueBefore").asText()).isEqualTo("300.00"); assertThat(ch.get("valueAfter").asText()).isEqualTo("300.00"); assertThat(ch.get("totalQuantity").asText()).isEqualTo("20");
        owner(post(I + "/receive"), recv(it, wh, "10", "30", ""), 200);
        owner(post(I + "/issue"), iss(it, wh, "25", ""), 200);
        assertThat(issues(it)).as("the converted stock is one layer at 15").isEqualTo("20@15 5@30");
        // back to weighted average
        change("{\"toMethod\":\"WEIGHTED_AVERAGE\",\"reason\":\"Reverting after the audit review\",\"accountantName\":\"R. Mehta\",\"approvalRef\":\"Audit memo 2026/19\"}");
        assertThat(on(it, wh).get("value").decimalValue()).isEqualByComparingTo("150.00");
        owner(post(I + "/issue"), iss(it, wh, "1", ""), 200);
        assertThat(issues(it)).endsWith("1@30");
    }

    @Test void specificIdentificationUsesTheCostOfTheNamedLotAndNeedsTrackedItems() throws Exception {
        String plain = item("PLAIN", "");
        owner(post(I + "/receive"), recv(plain, wh, "5", "10", ""), 200);
        // an untracked item that already has stock blocks the change, and says which
        assertThat(owner(post(I + "/valuation/changes"), proposal("SPECIFIC", ""), 409).toString()).contains("UNTRACKED_ITEMS").contains("PLAIN");
        owner(post(I + "/valuation/changes"), proposal("SPECIFIC", ",\"scope\":\"CATEGORY\",\"category\":\"gems\""), 201);
        // only one change may be open at a time
        assertThat(code(owner(post(I + "/valuation/changes"), proposal("FIFO", ""), 409))).isEqualTo("CHANGE_OPEN");
        String id = owner(get(I + "/valuation"), null, 200).get("changes").get(0).get("id").asText();
        owner(post(I + "/valuation/changes/" + id + "/cancel"), null, 200);
        String g = item("RUBY", ",\"tracking\":\"BATCH\",\"category\":\"Gems\"");
        owner(post(I + "/receive"), recv(g, wh, "10", "10", ",\"lotNo\":\"A\""), 200);
        change(proposal("SPECIFIC", ",\"scope\":\"CATEGORY\",\"category\":\"gems\""));
        owner(post(I + "/receive"), recv(g, wh, "10", "20", ",\"lotNo\":\"B\""), 200);
        owner(post(I + "/issue"), iss(g, wh, "4", ",\"lotNo\":\"B\""), 200);
        owner(post(I + "/issue"), iss(g, wh, "3", ",\"lotNo\":\"A\""), 200);
        assertThat(issues(g)).isEqualTo("4@20 3@10");
        assertThat(on(g, wh).get("value").decimalValue()).isEqualByComparingTo("190.00");   // 7@10 + 6@20
        // no lot named: the first-to-expire rule picks the batch, and that batch's own cost is used
        owner(post(I + "/issue"), iss(g, wh, "1", ""), 200);
        assertThat(issues(g)).endsWith("1@10");
        // the other categories keep weighted average
        assertThat(on(plain, wh).get("avgCost").decimalValue()).isEqualByComparingTo("10");
    }

    @Test void aChangeIsRefusedWhileAFinishedMonthIsUnpostedAndNeedsApprovalDetailsAndAManagerAndStaysInItsWorkspace() throws Exception {
        InvMovement m = new InvMovement(); m.setId(UUID.randomUUID().toString()); m.setOrganizationId(workspaceId); m.setItemId("i"); m.setWarehouseId("w"); m.setType("RECEIPT"); m.setQuantity(BigDecimal.ONE); m.setUnitCost(BigDecimal.ONE); m.setAt(Instant.parse("2025-03-05T10:00:00Z")); m.setBy("t");
        mongoTemplate.insert(m);
        assertThat(code(owner(post(I + "/valuation/changes"), proposal("FIFO", ""), 409))).isEqualTo("MONTHS_UNPOSTED");
        mongoTemplate.remove(new Query(), "inv_movements");
        assertThat(code(owner(post(I + "/valuation/changes"), "{\"toMethod\":\"FIFO\",\"reason\":\"A good enough reason\"}", 400))).isEqualTo("APPROVAL_REQUIRED");
        assertThat(code(owner(post(I + "/valuation/changes"), "{\"toMethod\":\"LIFO\",\"reason\":\"A good enough reason\",\"accountantName\":\"R M\",\"approvalRef\":\"memo\"}", 400))).isEqualTo("INVALID_METHOD");
        member(post(I + "/valuation/changes"), proposal("FIFO", ""), 403);
        owner(post(I + "/valuation/changes"), proposal("FIFO", ""), 201);
        String id = owner(get(I + "/valuation"), null, 200).get("changes").get(0).get("id").asText();
        assertThat(outsider(get(I + "/valuation"), null, 200).get("changes")).isEmpty();
        outsider(post(I + "/valuation/changes/" + id + "/approve"), null, 404);
        outsider(post(I + "/valuation/changes/" + id + "/cancel"), null, 404);
        admin(post(I + "/valuation/changes/" + id + "/apply"), null, 409);       // not approved yet
    }

    @Test void pickPackDispatchScansAUnitOnceIssuesOnceAndConsumesTheReservation() throws Exception {
        String s = item("PHONE", ",\"tracking\":\"SERIAL\",\"barcode\":\"8901\"");
        String p = item("CABLE", ",\"barcode\":\"7701\"");
        owner(post(I + "/receive"), recv(s, wh, "3", "100", ",\"serials\":[\"SN1\",\"SN2\",\"SN3\"]"), 200);
        owner(post(I + "/receive"), recv(p, wh, "10", "2", ""), 200);
        assertThat(owner(get(I + "/scan?code=7701"), null, 200).get("kind").asText()).isEqualTo("ITEM_BARCODE");
        assertThat(owner(get(I + "/scan?code=SN2"), null, 200).get("kind").asText()).isEqualTo("SERIAL");
        owner(get(I + "/scan?code=NOPE"), null, 404);
        // a code that is one item's barcode and another's SKU is refused, not guessed
        item("DUP", ",\"barcode\":\"CABLE\"");
        assertThat(code(owner(get(I + "/scan?code=CABLE"), null, 409))).isEqualTo("AMBIGUOUS_CODE");
        String pick = owner(post(I + "/picks"), "{\"warehouseId\":\"" + wh + "\",\"reference\":\"SO-9\",\"lines\":[{\"itemId\":\"" + s + "\",\"quantity\":\"2\"},{\"itemId\":\"" + p + "\",\"quantity\":\"3\"}]}", 201).get("id").asText();
        owner(post(I + "/picks/" + pick + "/scan"), "{\"code\":\"SN1\"}", 409);                           // not released yet
        owner(post(I + "/picks/" + pick + "/release"), null, 200);
        assertThat(on(s, wh).get("reserved").decimalValue()).isEqualByComparingTo("2");
        owner(post(I + "/picks/" + pick + "/scan"), "{\"code\":\"SN1\"}", 200);
        assertThat(code(owner(post(I + "/picks/" + pick + "/scan"), "{\"code\":\"SN1\"}", 409))).isEqualTo("ALREADY_SCANNED");
        assertThat(code(owner(post(I + "/picks/" + pick + "/scan"), "{\"code\":\"8901\"}", 400))).isEqualTo("SERIAL_REQUIRED");
        owner(post(I + "/picks/" + pick + "/pack"), "{\"packages\":1}", 409);                            // not fully picked
        owner(post(I + "/picks/" + pick + "/scan"), "{\"code\":\"SN2\"}", 200);
        owner(post(I + "/picks/" + pick + "/scan"), "{\"code\":\"7701\",\"quantity\":\"2\"}", 200);
        assertThat(code(owner(post(I + "/picks/" + pick + "/scan"), "{\"code\":\"7701\",\"quantity\":\"5\"}", 409))).isEqualTo("TOO_MANY");
        assertThat(owner(post(I + "/picks/" + pick + "/scan"), "{\"code\":\"7701\"}", 200).get("status").asText()).isEqualTo("PICKED");
        owner(post(I + "/picks/" + pick + "/dispatch"), "{}", 409);                                      // not packed
        owner(post(I + "/picks/" + pick + "/pack"), "{\"packages\":2}", 200);
        assertThat(owner(post(I + "/picks/" + pick + "/dispatch"), "{\"carrier\":\"DHL\",\"trackingRef\":\"T1\"}", 200).get("status").asText()).isEqualTo("DISPATCHED");
        owner(post(I + "/picks/" + pick + "/dispatch"), "{}", 409);                                      // a second dispatch can't issue again
        JsonNode st = on(s, wh);
        assertThat(st.get("onHand").decimalValue()).isEqualByComparingTo("1"); assertThat(st.get("reserved").decimalValue()).isEqualByComparingTo("0");
        assertThat(on(p, wh).get("onHand").decimalValue()).isEqualByComparingTo("7"); assertThat(on(p, wh).get("reserved").decimalValue()).isEqualByComparingTo("0");
        assertThat(owner(get(I + "/lots?itemId=" + s + "&warehouseId=" + wh), null, 200)).as("only SN3 is left").hasSize(1);
        // another workspace can't see or touch the list
        outsider(get(I + "/picks/" + pick), null, 404);
        outsider(post(I + "/picks/" + pick + "/cancel"), null, 404);
        assertThat(outsider(get(I + "/picks"), null, 200)).isEmpty();
        member(post(I + "/picks"), "{\"warehouseId\":\"" + wh + "\",\"lines\":[]}", 403);
    }

    @Test void cancellingAPickListLetsTheStockGoAndAReleaseThatCantHoldEverythingHoldsNothing() throws Exception {
        String a = item("A1", ""), b = item("B1", "");
        owner(post(I + "/receive"), recv(a, wh, "5", "1", ""), 200);
        owner(post(I + "/receive"), recv(b, wh, "1", "1", ""), 200);
        String pick = owner(post(I + "/picks"), "{\"warehouseId\":\"" + wh + "\",\"lines\":[{\"itemId\":\"" + a + "\",\"quantity\":\"4\"},{\"itemId\":\"" + b + "\",\"quantity\":\"3\"}]}", 201).get("id").asText();
        assertThat(code(owner(post(I + "/picks/" + pick + "/release"), null, 409))).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(on(a, wh).get("reserved").decimalValue()).as("nothing stays held").isEqualByComparingTo("0");
        String ok = owner(post(I + "/picks"), "{\"warehouseId\":\"" + wh + "\",\"lines\":[{\"itemId\":\"" + a + "\",\"quantity\":\"4\"}]}", 201).get("id").asText();
        owner(post(I + "/picks/" + ok + "/release"), null, 200);
        assertThat(on(a, wh).get("reserved").decimalValue()).isEqualByComparingTo("4");
        owner(post(I + "/picks/" + ok + "/cancel"), null, 200);
        assertThat(on(a, wh).get("reserved").decimalValue()).isEqualByComparingTo("0");
        owner(post(I + "/picks/" + ok + "/release"), null, 409);
    }

    @Test void aReceiptJournalPostsOncePerReceiptIsSkippedByTheMonthlyPostingAndStaysPendingWhenAccountingRefuses() throws Exception {
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        int y = java.time.LocalDate.now().getYear();
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY " + y + "\",\"startDate\":\"" + y + "-01-01\",\"endDate\":\"" + y + "-12-31\"}", 201);
        owner(put(I + "/posting/accounts"), "{\"stockAccountId\":\"" + ids.get("1400") + "\",\"clearingAccountId\":\"" + ids.get("2300") + "\",\"cogsAccountId\":\"" + ids.get("5100") + "\",\"adjustmentAccountId\":\"" + ids.get("5900") + "\"}", 200);
        String it = item("WIDGET", ""); String sup = owner(post("/api/procurement/suppliers"), "{\"code\":\"ACME\",\"name\":\"Acme\",\"status\":\"APPROVED\"}", 201).get("id").asText();
        String po = owner(post("/api/procurement/orders"), "{\"supplierId\":\"" + sup + "\",\"warehouseId\":\"" + wh + "\",\"currency\":\"INR\",\"lines\":[{\"itemId\":\"" + it + "\",\"quantity\":\"10\",\"unitPrice\":\"12.50\"}]}", 201).get("id").asText();
        owner(post("/api/procurement/orders/" + po + "/submit"), null, 200); admin(post("/api/procurement/orders/" + po + "/approve"), null, 200);
        // off by default: a receipt makes no journal
        JsonNode r0 = owner(post("/api/procurement/orders/" + po + "/receive"), "{\"lines\":[{\"itemId\":\"" + it + "\",\"quantity\":\"2\"}]}", 200);
        assertThat(r0.has("receiptJournal")).isFalse();
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).isZero();
        owner(put(I + "/posting/receipt-journal"), "{\"enabled\":true}", 200);
        JsonNode r1 = owner(post("/api/procurement/orders/" + po + "/receive"), "{\"lines\":[{\"itemId\":\"" + it + "\",\"quantity\":\"4\"}]}", 200);
        assertThat(r1.get("receiptJournal").get("status").asText()).isEqualTo("POSTED");
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).isEqualTo(1);
        String group = r1.get("receiptId").asText();
        JsonNode retry = owner(post(I + "/posting/receipt-journals/" + group + "/retry"), null, 200);
        assertThat(retry.get("status").asText()).isEqualTo("POSTED");
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).as("a retry never posts a second entry").isEqualTo(1);
        assertThat(mongoTemplate.findAll(InvMovement.class).stream().filter(m -> m.getJournalKey() != null).count()).isEqualTo(1);
        // accounting refuses (no stock account): the receipt stands and the journal is pending
        owner(put(I + "/posting/accounts"), "{\"stockAccountId\":\"" + ids.get("1400") + "\",\"clearingAccountId\":\"" + ids.get("2300") + "\",\"cogsAccountId\":\"" + ids.get("5100") + "\",\"adjustmentAccountId\":\"" + ids.get("5900") + "\"}", 200);
        mongoTemplate.remove(new Query(), "acc_fiscal_years");
        JsonNode r2 = owner(post("/api/procurement/orders/" + po + "/receive"), "{\"lines\":[{\"itemId\":\"" + it + "\",\"quantity\":\"4\"}]}", 200);
        assertThat(r2.get("receiptJournal").get("status").asText()).isEqualTo("PENDING");
        assertThat(on(it, wh).get("onHand").decimalValue()).isEqualByComparingTo("10");
        owner(post(I + "/posting/receipt-journals/" + r2.get("receiptId").asText() + "/retry"), null, 200);
        assertThat(owner(get(I + "/posting/receipt-journals"), null, 200)).hasSize(2);
        outsider(post(I + "/posting/receipt-journals/" + group + "/retry"), null, 404);
    }
}
