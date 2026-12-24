package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** MFG-010: a production order's materials and finished goods go through work in progress, its conversion cost is booked once, and WIP ends at nil. */
class MfgPostingApiTest extends OpsApiTestBase {
    static final String ACC = "/api/accounting", I = "/api/inventory", M = "/api/manufacturing";
    Map<String, String> ids = new HashMap<>();
    String widget, cog, wh, bom;

    @BeforeEach
    void seed() throws Exception {
        for (String c : new String[]{"inv_items", "inv_warehouses", "inv_stock", "inv_movements", "mf_workcenters", "mf_boms", "mf_orders", "mf_inspections", "mf_serials", "mf_pm", "inv_settings", "inv_postings", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts"})
            mongoTemplate.remove(new Query(), c);
        ids.clear();
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2025\",\"startDate\":\"2025-01-01\",\"endDate\":\"2025-12-31\"}", 201);
        widget = owner(post(I + "/items"), "{\"sku\":\"W-1\",\"name\":\"Widget\",\"uom\":\"pcs\"}", 201).get("id").asText();
        cog = owner(post(I + "/items"), "{\"sku\":\"C-1\",\"name\":\"Cog\",\"uom\":\"pcs\"}", 201).get("id").asText();
        wh = owner(post(I + "/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        owner(post(I + "/receive"), "{\"itemId\":\"" + cog + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"100\",\"unitCost\":\"5.00\"}", 200);
        bom = owner(post(M + "/boms"), "{\"productItemId\":\"" + widget + "\",\"outputQty\":\"1\",\"lines\":[{\"itemId\":\"" + cog + "\",\"quantity\":\"2\"}]}", 201).get("id").asText();
        owner(post(M + "/boms/" + bom + "/activate"), null, 200);
    }
    void accounts(boolean withMfg) throws Exception {
        String extra = withMfg ? ",\"wipAccountId\":\"" + ids.get("1300") + "\",\"conversionAccountId\":\"" + ids.get("2200") + "\"" : "";
        owner(put(I + "/posting/accounts"), "{\"stockAccountId\":\"" + ids.get("1400") + "\",\"clearingAccountId\":\"" + ids.get("2300") + "\",\"cogsAccountId\":\"" + ids.get("5100") + "\",\"adjustmentAccountId\":\"" + ids.get("5900") + "\"" + extra + "}", 200);
    }
    /** 10 widgets: 20 cogs at 5.00 = 100.00 material, plus 30.00 packing = 130.00, 13.00 each. Everything is dated March 2025 afterwards. */
    String finishedOrder() throws Exception {
        String id = owner(post(M + "/orders"), "{\"bomId\":\"" + bom + "\",\"quantity\":\"10\",\"warehouseId\":\"" + wh + "\",\"plannedStart\":\"" + LocalDate.now() + "\",\"plannedEnd\":\"" + LocalDate.now().plusDays(3) + "\"}", 201).get("id").asText();
        owner(post(M + "/orders/" + id + "/release"), null, 200);
        owner(post(M + "/orders/" + id + "/consume"), "{\"itemId\":\"" + cog + "\",\"quantity\":\"20\"}", 200);
        owner(post(M + "/orders/" + id + "/costs"), "{\"label\":\"Packing\",\"amount\":\"30.00\"}", 200);
        owner(post(M + "/orders/" + id + "/complete"), "{}", 200);
        Date march = Date.from(Instant.parse("2025-03-10T10:00:00Z"));
        mongoTemplate.updateMulti(new Query(), new Update().set("at", march), "inv_movements");
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("completedAt", march), "mf_orders");
        return id;
    }
    BigDecimal bal(String code) throws Exception {
        for (JsonNode r : owner(get(ACC + "/reports/trial-balance?asOf=2025-12-31"), null, 200).get("rows"))
            if (r.get("code").asText().equals(code)) return r.get("debit").decimalValue().subtract(r.get("credit").decimalValue());
        return BigDecimal.ZERO;
    }

    @Test void materialsAndFinishedGoodsGoThroughWipAndConversionIsBookedOnceSoWipEndsAtNil() throws Exception {
        accounts(true);
        String id = finishedOrder();
        JsonNode run = owner(post(I + "/posting/run"), "{\"month\":\"2025-03\"}", 200);
        assertThat(run.get("wipIn").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(run.get("wipOut").decimalValue()).isEqualByComparingTo("130.00");
        assertThat(run.get("issued").decimalValue()).isEqualByComparingTo("0");               // nothing went to cost of goods: it was all production
        JsonNode post = owner(post(M + "/orders/" + id + "/post"), null, 200);
        assertThat(post.get("amount").decimalValue()).isEqualByComparingTo("30.00");
        assertThat(owner(post(M + "/orders/" + id + "/post"), null, 200).get("alreadyPosted").asBoolean()).isTrue();
        assertThat(bal("1300")).as("work in progress").isEqualByComparingTo("0");             // 100 in + 30 conversion - 130 out
        assertThat(bal("1400")).as("stock").isEqualByComparingTo("530.00");                    // 500 received - 100 used + 130 made
        assertThat(bal("2200")).isEqualByComparingTo("-30.00");
        assertThat(bal("5100")).isEqualByComparingTo("0");
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).isEqualTo(2);
    }

    @Test void refusalsAreClear() throws Exception {
        accounts(false);
        String id = finishedOrder();
        assertThat(code(owner(post(I + "/posting/run"), "{\"month\":\"2025-03\"}", 409))).isEqualTo("WIP_ACCOUNT_MISSING");
        assertThat(code(owner(post(M + "/orders/" + id + "/post"), null, 409))).isEqualTo("ACCOUNTS_MISSING");
        accounts(true);
        String open = owner(post(M + "/orders"), "{\"bomId\":\"" + bom + "\",\"quantity\":\"1\",\"warehouseId\":\"" + wh + "\",\"plannedStart\":\"" + LocalDate.now() + "\",\"plannedEnd\":\"" + LocalDate.now().plusDays(3) + "\"}", 201).get("id").asText();
        assertThat(code(owner(post(M + "/orders/" + open + "/post"), null, 409))).isEqualTo("NOT_COMPLETED");
        member(post(M + "/orders/" + id + "/post"), null, 403);
        outsider(post(M + "/orders/" + id + "/post"), null, 404);
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).isZero();
    }
}
