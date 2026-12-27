package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** AST-010: straight-line depreciation posted to accounting once per asset and month, adding up exactly to cost less salvage. */
class AssetDepreciationApiTest extends OpsApiTestBase {
    static final String ACC = "/api/accounting", A = "/api/assets";
    Map<String, String> ids = new HashMap<>();

    @BeforeEach
    void clean() throws Exception {
        for (String c : new String[]{"ast_assets", "ast_assignments", "ast_depreciation", "ast_settings", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts"})
            mongoTemplate.remove(new Query(), c);
        ids.clear();
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2025\",\"startDate\":\"2025-01-01\",\"endDate\":\"2025-12-31\"}", 201);
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2026\",\"startDate\":\"2026-01-01\",\"endDate\":\"2026-12-31\"}", 201);
    }

    void accounts() throws Exception {
        owner(put(A + "/depreciation/accounts"), "{\"expenseAccountId\":\"" + ids.get("5300") + "\",\"accumulatedAccountId\":\"" + ids.get("1200") + "\"}", 200);
    }
    String asset(String tag, String cost, int life, String date) throws Exception {
        return owner(post(A + "/items"), "{\"type\":\"HARDWARE\",\"name\":\"" + tag + "\",\"tag\":\"" + tag + "\",\"purchaseCost\":\"" + cost + "\",\"usefulLifeMonths\":" + life + ",\"purchaseDate\":\"" + date + "\"}", 201).get("id").asText();
    }
    JsonNode run(String month, int expect) throws Exception { return owner(post(A + "/depreciation/run"), "{\"month\":\"" + month + "\"}", expect); }
    BigDecimal bal(String code) throws Exception {
        for (JsonNode r : owner(get(ACC + "/reports/trial-balance?asOf=2026-12-31"), null, 200).get("rows"))
            if (r.get("code").asText().equals(code)) return r.get("debit").decimalValue().subtract(r.get("credit").decimalValue());
        return BigDecimal.ZERO;
    }

    @Test void monthsAddUpExactlyToCostAndRunningAMonthAgainPostsNothingNew() throws Exception {
        accounts();
        asset("B-1", "100.00", 3, "2025-05-10");
        JsonNode r = run("2025-06", 200);
        assertThat(r.get("posted").asInt()).isEqualTo(1);
        assertThat(r.get("total").decimalValue()).isEqualByComparingTo("33.33");
        JsonNode again = run("2025-06", 200);
        assertThat(again.get("posted").asInt()).isZero();
        assertThat(again.get("alreadyPosted").asInt()).isEqualTo(1);
        assertThat(run("2025-05", 200).get("skipped").asInt()).isEqualTo(1);              // the purchase month itself is not charged
        run("2025-07", 200); run("2025-08", 200);
        assertThat(run("2025-09", 200).get("skipped").asInt()).isEqualTo(1);              // past its life
        assertThat(bal("5300")).isEqualByComparingTo("100.00");                           // 33.33 + 33.34 + 33.33
        assertThat(bal("1200")).isEqualByComparingTo("-100.00");
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).isEqualTo(3);
        assertThat(owner(get(A + "/depreciation?month=2025-07"), null, 200)).hasSize(1);
    }

    @Test void aDecliningBalanceAssetIsPostedMonthByMonthAndItsMethodIsLockedOnceDepreciationIsPosted() throws Exception {
        accounts();
        String id = owner(post(A + "/items"), "{\"type\":\"HARDWARE\",\"name\":\"Press\",\"tag\":\"D-1\",\"purchaseCost\":\"1200.00\",\"usefulLifeMonths\":24,\"purchaseDate\":\"2025-01-10\",\"depreciationMethod\":\"DECLINING_BALANCE\",\"decliningRatePct\":\"60\"}", 201).get("id").asText();
        assertThat(run("2025-02", 200).get("total").decimalValue()).isEqualByComparingTo("60.00");
        assertThat(run("2025-03", 200).get("total").decimalValue()).isEqualByComparingTo("57.00");
        assertThat(run("2025-04", 200).get("total").decimalValue()).isEqualByComparingTo("54.15");
        assertThat(bal("5300")).isEqualByComparingTo("171.15");
        assertThat(run("2025-03", 200).get("posted").asInt()).as("running the month again posts nothing").isZero();
        assertThat(bal("5300")).isEqualByComparingTo("171.15");
        assertThat(code(owner(put(A + "/items/" + id), "{\"name\":\"Press\",\"decliningRatePct\":\"30\",\"depreciationMethod\":\"DECLINING_BALANCE\"}", 409))).isEqualTo("DEPRECIATION_STARTED");
        assertThat(code(owner(put(A + "/items/" + id), "{\"name\":\"Press\",\"depreciationMethod\":\"STRAIGHT_LINE\"}", 409))).isEqualTo("DEPRECIATION_STARTED");
        owner(put(A + "/items/" + id), "{\"name\":\"Press 2\",\"decliningRatePct\":\"60\",\"depreciationMethod\":\"DECLINING_BALANCE\"}", 200);
        owner(post(A + "/items"), "{\"type\":\"HARDWARE\",\"name\":\"Bad\",\"purchaseCost\":\"10.00\",\"depreciationMethod\":\"DECLINING_BALANCE\"}", 400);
        owner(post(A + "/items"), "{\"type\":\"HARDWARE\",\"name\":\"Bad2\",\"depreciationMethod\":\"MAGIC\"}", 400);
        assertThat(owner(get(A + "/items/" + id), null, 200).get("depreciationMethod").asText()).isEqualTo("DECLINING_BALANCE");
    }

    @Test void refusesClearlyAndLeavesNothingHalfDone() throws Exception {
        asset("C-1", "1200.00", 12, "2025-01-15");
        assertThat(code(owner(post(A + "/depreciation/run"), "{\"month\":\"2025-02\"}", 409))).isEqualTo("ACCOUNTS_MISSING");
        accounts();
        owner(put(A + "/depreciation/accounts"), "{\"expenseAccountId\":\"" + ids.get("5300") + "\",\"accumulatedAccountId\":\"" + ids.get("5300") + "\"}", 400);
        member(post(A + "/depreciation/run"), "{\"month\":\"2025-02\"}", 403);
        outsider(post(A + "/depreciation/run"), "{\"month\":\"2025-02\"}", 409);          // another workspace has no accounts chosen: nothing of ours is touched
        assertThat(code(owner(post(A + "/depreciation/run"), "{\"month\":\"2999-01\"}", 409))).isEqualTo("MONTH_NOT_OVER");
        owner(post(A + "/depreciation/run"), "{\"month\":\"nope\"}", 400);
        owner(put(ACC + "/settings/lock-date"), "{\"lockDate\":\"2025-03-31\"}", 200);
        JsonNode locked = owner(post(A + "/depreciation/run"), "{\"month\":\"2025-02\"}", 409);
        assertThat(locked.get("code").asText()).isNotBlank();
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).isZero();
        owner(put(ACC + "/settings/lock-date"), "{\"lockDate\":null}", 200);
        assertThat(run("2025-02", 200).get("total").decimalValue()).isEqualByComparingTo("100.00");
    }
}
