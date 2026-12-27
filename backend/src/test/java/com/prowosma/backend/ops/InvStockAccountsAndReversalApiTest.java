package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.prowosma.backend.inventory.InvItem;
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

/** INV-001: own stock accounts per category and per warehouse, transfers between them, and reversing a posted month. */
class InvStockAccountsAndReversalApiTest extends OpsApiTestBase {
    static final String ACC = "/api/accounting", I = "/api/inventory";
    Map<String, String> ids = new HashMap<>();

    @BeforeEach
    void clean() throws Exception {
        for (String c : new String[]{"inv_movements", "inv_items", "inv_warehouses", "inv_settings", "inv_postings", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts"})
            mongoTemplate.remove(new Query(), c);
        ids.clear();
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2025\",\"startDate\":\"2025-01-01\",\"endDate\":\"2025-12-31\"}", 201);
    }

    void accounts() throws Exception {
        owner(put(I + "/posting/accounts"), "{\"stockAccountId\":\"" + ids.get("1400") + "\",\"clearingAccountId\":\"" + ids.get("2300") + "\",\"cogsAccountId\":\"" + ids.get("5100") + "\",\"adjustmentAccountId\":\"" + ids.get("5900") + "\"}", 200);
    }
    void move(String type, String qty, String cost, String at) { moveIn("i1", "w1", type, qty, cost, at); }
    void moveIn(String item, String wh, String type, String qty, String cost, String at) {
        InvMovement m = new InvMovement(); m.setId(UUID.randomUUID().toString()); m.setOrganizationId(workspaceId); m.setItemId(item); m.setWarehouseId(wh); m.setType(type);
        m.setQuantity(new BigDecimal(qty)); m.setUnitCost(new BigDecimal(cost)); m.setReference("T"); m.setBy("t"); m.setAt(Instant.parse(at));
        mongoTemplate.insert(m);
    }
    BigDecimal bal(String code) throws Exception {
        for (JsonNode r : owner(get(ACC + "/reports/trial-balance?asOf=2025-12-31"), null, 200).get("rows"))
            if (r.get("code").asText().equals(code)) return r.get("debit").decimalValue().subtract(r.get("credit").decimalValue());
        return BigDecimal.ZERO;
    }


    String item(String sku, String category) {
        InvItem it = new InvItem(); it.setOrganizationId(workspaceId); it.setSku(sku); it.setName(sku); it.setCategory(category);
        return mongoTemplate.insert(it).getId();
    }

    @Test void aCategoryAndAWarehouseCanHaveTheirOwnStockAccountAndTransfersBetweenThemMoveValue() throws Exception {
        accounts();
        String main = owner(post(I + "/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        String bonded = owner(post(I + "/warehouses"), "{\"code\":\"BOND\",\"name\":\"Bonded\"}", 201).get("id").asText();
        String raw = item("R-1", "Raw materials"), fin = item("F-1", "Finished goods");
        member(put(I + "/posting/stock-accounts"), "{}", 403);
        assertThat(code(owner(put(I + "/posting/stock-accounts"), "{\"byWarehouse\":{\"nope\":\"" + ids.get("1300") + "\"}}", 400))).isEqualTo("UNKNOWN_WAREHOUSE");
        assertThat(code(owner(put(I + "/posting/stock-accounts"), "{\"byCategory\":{\"Raw materials\":\"" + ids.get("2300") + "\"}}", 400))).isEqualTo("SAME_ACCOUNT");
        owner(put(I + "/posting/stock-accounts"), "{\"byCategory\":{\"Raw materials\":\"" + ids.get("1300") + "\"},\"byWarehouse\":{\"" + bonded + "\":\"" + ids.get("1500") + "\"}}", 200);
        moveIn(raw, main, "RECEIPT", "10", "10.0000", "2025-03-05T10:00:00Z");        // 100.00 -> raw account 1300
        moveIn(fin, main, "RECEIPT", "5", "20.0000", "2025-03-06T10:00:00Z");         // 100.00 -> default 1400
        moveIn(fin, main, "ISSUE", "-2", "20.0000", "2025-03-07T10:00:00Z");          // 40.00 out of 1400, cost of goods
        moveIn(fin, main, "TRANSFER_OUT", "-3", "20.0000", "2025-03-08T10:00:00Z");   // 60.00 leaves 1400
        moveIn(fin, bonded, "TRANSFER_IN", "3", "20.0000", "2025-03-08T10:00:00Z");   // 60.00 arrives in 1500 (the bonded warehouse's account)
        JsonNode r = owner(post(I + "/posting/run"), "{\"month\":\"2025-03\"}", 200);
        assertThat(r.get("posted").asBoolean()).isTrue();
        assertThat(bal("1300")).isEqualByComparingTo("100.00");
        assertThat(bal("1400")).isEqualByComparingTo("0.00");                               // 100 - 40 - 60
        assertThat(bal("1500")).isEqualByComparingTo("60.00");
        assertThat(bal("2300")).isEqualByComparingTo("-200.00");
        assertThat(bal("5100")).isEqualByComparingTo("40.00");
    }

    @Test void aTransferThatDoesNotNetToZeroPostsNothing() throws Exception {
        accounts();
        String main = owner(post(I + "/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        String bonded = owner(post(I + "/warehouses"), "{\"code\":\"BOND\",\"name\":\"Bonded\"}", 201).get("id").asText();
        owner(put(I + "/posting/stock-accounts"), "{\"byWarehouse\":{\"" + bonded + "\":\"" + ids.get("1500") + "\"}}", 200);
        moveIn("i1", main, "TRANSFER_OUT", "-3", "20.0000", "2025-03-08T10:00:00Z");
        moveIn("i1", bonded, "TRANSFER_IN", "3", "21.0000", "2025-03-08T10:00:00Z");
        assertThat(code(owner(post(I + "/posting/run"), "{\"month\":\"2025-03\"}", 409))).isEqualTo("TRANSFER_UNBALANCED");
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).isZero();
    }

    @Test void aPostedMonthIsReversedWithAReasonAndCanBePostedAgain() throws Exception {
        accounts();
        move("RECEIPT", "10", "10.0000", "2025-03-05T10:00:00Z");
        String entry = owner(post(I + "/posting/run"), "{\"month\":\"2025-03\"}", 200).get("entryId").asText();
        member(post(I + "/posting/reverse"), "{\"month\":\"2025-03\",\"reason\":\"Wrong costs\",\"date\":\"2025-12-31\"}", 403);
        assertThat(code(owner(post(I + "/posting/reverse"), "{\"month\":\"2025-03\",\"date\":\"2025-12-31\"}", 400))).isEqualTo("REASON");
        assertThat(code(owner(post(I + "/posting/reverse"), "{\"month\":\"2025-02\",\"reason\":\"Wrong costs\",\"date\":\"2025-12-31\"}", 404))).isEqualTo("NOT_POSTED");
        JsonNode rev = owner(post(I + "/posting/reverse"), "{\"month\":\"2025-03\",\"reason\":\"Wrong costs\",\"date\":\"2025-12-31\"}", 200);
        assertThat(rev.get("reversed").asBoolean()).isTrue();
        assertThat(bal("1400")).isEqualByComparingTo("0.00");
        assertThat(bal("2300")).isEqualByComparingTo("0.00");
        assertThat(code(owner(post(I + "/posting/reverse"), "{\"month\":\"2025-03\",\"reason\":\"Again\",\"date\":\"2025-12-31\"}", 404))).isEqualTo("NOT_POSTED");
        // the month can now be posted afresh, as a new entry
        JsonNode again = owner(post(I + "/posting/run"), "{\"month\":\"2025-03\"}", 200);
        assertThat(again.get("posted").asBoolean()).isTrue();
        assertThat(again.get("entryId").asText()).isNotEqualTo(entry);
        assertThat(bal("1400")).isEqualByComparingTo("100.00");
        JsonNode history = owner(get(I + "/posting"), null, 200);
        assertThat(history).hasSize(2);
        assertThat(history.toString()).contains("\"reversed\":true");
    }
}
