package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** INV-001: batches with expiry, serial numbers and landed cost, kept consistent with the stock row. */
class InvLotsApiTest extends OpsApiTestBase {
    static final String I = "/api/inventory";
    String wh, wh2;

    @BeforeEach
    void clean() throws Exception {
        for (String c : new String[]{"inv_items", "inv_warehouses", "inv_stock", "inv_lots", "inv_movements"}) mongoTemplate.remove(new Query(), c);
        wh = owner(post(I + "/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        wh2 = owner(post(I + "/warehouses"), "{\"code\":\"B2\",\"name\":\"Second\"}", 201).get("id").asText();
    }

    String item(String sku, String extra) throws Exception { return owner(post(I + "/items"), "{\"sku\":\"" + sku + "\",\"name\":\"" + sku + "\"" + extra + "}", 201).get("id").asText(); }
    JsonNode on(String item, String warehouse) throws Exception {
        for (JsonNode s : owner(get(I + "/stock?itemId=" + item + "&warehouseId=" + warehouse), null, 200)) return s;
        return null;
    }
    BigDecimal lotSum(String item, String warehouse) throws Exception {
        BigDecimal t = BigDecimal.ZERO;
        for (JsonNode l : owner(get(I + "/lots?itemId=" + item + "&warehouseId=" + warehouse), null, 200)) t = t.add(l.get("onHand").decimalValue());
        return t;
    }
    BigDecimal lot(String item, String warehouse, String no) throws Exception {
        for (JsonNode l : owner(get(I + "/lots?itemId=" + item + "&warehouseId=" + warehouse), null, 200)) if (l.get("lotNo").asText().equals(no)) return l.get("onHand").decimalValue();
        return BigDecimal.ZERO;
    }
    String recv(String item, String w, String qty, String extra) { return "{\"itemId\":\"" + item + "\",\"warehouseId\":\"" + w + "\",\"quantity\":\"" + qty + "\",\"unitCost\":\"10\"" + extra + "}"; }

    @Test void batchesNeedANumberAndExpiryAreIssuedFirstToExpireAndNeverLeaveStockAndLotsApart() throws Exception {
        String it = item("MILK", ",\"tracking\":\"BATCH\",\"expiryRequired\":true");
        assertThat(owner(post(I + "/receive"), recv(it, wh, "5", ""), 400).toString()).contains("LOT_REQUIRED");
        assertThat(owner(post(I + "/receive"), recv(it, wh, "5", ",\"lotNo\":\"A\""), 400).toString()).contains("EXPIRY_REQUIRED");
        owner(post(I + "/receive"), recv(it, wh, "5", ",\"lotNo\":\"A\",\"expiryDate\":\"2099-01-01\""), 200);
        owner(post(I + "/receive"), recv(it, wh, "5", ",\"lotNo\":\"B\",\"expiryDate\":\"2098-01-01\""), 200);
        assertThat(owner(post(I + "/receive"), recv(it, wh, "1", ",\"lotNo\":\"B\",\"expiryDate\":\"2097-01-01\""), 409).toString()).contains("LOT_EXPIRY_MISMATCH");
        owner(post(I + "/receive"), recv(it, wh, "2", ",\"lotNo\":\"OLD\",\"expiryDate\":\"2020-01-01\""), 200);
        // first to expire first out, and the expired batch is left alone
        owner(post(I + "/issue"), "{\"itemId\":\"" + it + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"7\"}", 200);
        assertThat(lot(it, wh, "B")).isEqualByComparingTo("0"); assertThat(lot(it, wh, "A")).isEqualByComparingTo("3"); assertThat(lot(it, wh, "OLD")).isEqualByComparingTo("2");
        assertThat(owner(post(I + "/issue"), "{\"itemId\":\"" + it + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"4\"}", 409).toString()).contains("INSUFFICIENT_STOCK");
        assertThat(owner(post(I + "/issue"), "{\"itemId\":\"" + it + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"1\",\"lotNo\":\"OLD\"}", 409).toString()).contains("LOT_EXPIRED");
        assertThat(lot(it, wh, "OLD")).as("a refused issue puts the batch back").isEqualByComparingTo("2");
        owner(post(I + "/issue"), "{\"itemId\":\"" + it + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"1\",\"lotNo\":\"OLD\",\"allowExpired\":true}", 200);
        assertThat(owner(get(I + "/lots?expiringWithinDays=30"), null, 200)).as("only the expired batch is due").hasSize(1);
        assertThat(on(it, wh).get("onHand").decimalValue()).isEqualByComparingTo(lotSum(it, wh)).isEqualByComparingTo("4");
        // transfer carries the batch and its expiry; count is per batch
        owner(post(I + "/transfer"), "{\"itemId\":\"" + it + "\",\"fromWarehouseId\":\"" + wh + "\",\"toWarehouseId\":\"" + wh2 + "\",\"quantity\":\"2\",\"lotNo\":\"A\"}", 200);
        assertThat(lot(it, wh2, "A")).isEqualByComparingTo("2");
        assertThat(owner(post(I + "/count"), "{\"itemId\":\"" + it + "\",\"warehouseId\":\"" + wh + "\",\"counted\":\"1\",\"reason\":\"x\"}", 400).toString()).contains("LOT_REQUIRED");
        owner(post(I + "/count"), "{\"itemId\":\"" + it + "\",\"warehouseId\":\"" + wh + "\",\"counted\":\"0\",\"lotNo\":\"A\",\"reason\":\"Damaged\"}", 200);
        assertThat(on(it, wh).get("onHand").decimalValue()).isEqualByComparingTo(lotSum(it, wh)).isEqualByComparingTo("1");
        assertThat(on(it, wh2).get("onHand").decimalValue()).isEqualByComparingTo(lotSum(it, wh2));
        assertThat(owner(put(I + "/items/" + it), "{\"name\":\"MILK\",\"tracking\":\"NONE\",\"expiryRequired\":false}", 409).toString()).contains("TRACKING_LOCKED");
    }

    @Test void serialNumbersAreUniqueInStockMustBeNamedOnIssueAndCanComeBack() throws Exception {
        String it = item("PHONE", ",\"tracking\":\"SERIAL\"");
        assertThat(owner(post(I + "/receive"), recv(it, wh, "2", ",\"serials\":[\"S1\"]"), 400).toString()).contains("SERIALS_REQUIRED");
        owner(post(I + "/receive"), recv(it, wh, "2", ",\"serials\":[\"S1\",\"S2\"]"), 200);
        assertThat(owner(post(I + "/receive"), recv(it, wh, "1", ",\"serials\":[\"S2\"]"), 409).toString()).contains("SERIAL_EXISTS");
        assertThat(owner(post(I + "/issue"), "{\"itemId\":\"" + it + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"1\"}", 400).toString()).contains("SERIALS_REQUIRED");
        assertThat(owner(post(I + "/issue"), "{\"itemId\":\"" + it + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"1\",\"serials\":[\"S9\"]}", 409).toString()).contains("SERIAL_NOT_IN_STOCK");
        owner(post(I + "/issue"), "{\"itemId\":\"" + it + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"1\",\"serials\":[\"S1\"]}", 200);
        assertThat(on(it, wh).get("onHand").decimalValue()).isEqualByComparingTo("1"); assertThat(lotSum(it, wh)).isEqualByComparingTo("1");
        assertThat(owner(post(I + "/count"), "{\"itemId\":\"" + it + "\",\"warehouseId\":\"" + wh + "\",\"counted\":\"1\",\"reason\":\"x\"}", 409).toString()).contains("COUNT_NOT_FOR_SERIAL");
        owner(post(I + "/receive"), recv(it, wh, "1", ",\"serials\":[\"S1\"]"), 200);      // the unit comes back
        assertThat(lotSum(it, wh)).isEqualByComparingTo("2");
    }

    @Test void landedCostRaisesTheUnitCostAndUntrackedItemsRefuseBatchNumbers() throws Exception {
        String it = item("BOLT", "");
        owner(post(I + "/receive"), recv(it, wh, "10", ",\"landedCost\":\"20\""), 200);
        assertThat(on(it, wh).get("avgCost").decimalValue()).isEqualByComparingTo("12.0000");      // 10 + 20/10
        assertThat(owner(post(I + "/receive"), recv(it, wh, "1", ",\"lotNo\":\"X\""), 400).toString()).contains("LOT_NOT_TRACKED");
        assertThat(owner(post(I + "/receive"), recv(it, wh, "1", ",\"landedCost\":\"-1\""), 400).toString()).contains("INVALID_COST");
    }
}
