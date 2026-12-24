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

/** INV-001: a finished month of stock movements becomes one balanced journal, once, and transfers move no value. */
class InvPostingApiTest extends OpsApiTestBase {
    static final String ACC = "/api/accounting", I = "/api/inventory";
    Map<String, String> ids = new HashMap<>();

    @BeforeEach
    void clean() throws Exception {
        for (String c : new String[]{"inv_movements", "inv_settings", "inv_postings", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts"})
            mongoTemplate.remove(new Query(), c);
        ids.clear();
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY 2025\",\"startDate\":\"2025-01-01\",\"endDate\":\"2025-12-31\"}", 201);
    }

    void accounts() throws Exception {
        owner(put(I + "/posting/accounts"), "{\"stockAccountId\":\"" + ids.get("1400") + "\",\"clearingAccountId\":\"" + ids.get("2300") + "\",\"cogsAccountId\":\"" + ids.get("5100") + "\",\"adjustmentAccountId\":\"" + ids.get("5900") + "\"}", 200);
    }
    void move(String type, String qty, String cost, String at) {
        InvMovement m = new InvMovement(); m.setId(UUID.randomUUID().toString()); m.setOrganizationId(workspaceId); m.setItemId("i1"); m.setWarehouseId("w1"); m.setType(type);
        m.setQuantity(new BigDecimal(qty)); m.setUnitCost(new BigDecimal(cost)); m.setReference("T"); m.setBy("t"); m.setAt(Instant.parse(at));
        mongoTemplate.insert(m);
    }
    BigDecimal bal(String code) throws Exception {
        for (JsonNode r : owner(get(ACC + "/reports/trial-balance?asOf=2025-12-31"), null, 200).get("rows"))
            if (r.get("code").asText().equals(code)) return r.get("debit").decimalValue().subtract(r.get("credit").decimalValue());
        return BigDecimal.ZERO;
    }

    @Test void aMonthPostsOneBalancedEntryOnceAndTransfersAreIgnored() throws Exception {
        accounts();
        move("RECEIPT", "10", "12.3456", "2025-03-05T10:00:00Z");            // 123.456 -> 123.46
        move("ISSUE", "-4", "12.3456", "2025-03-20T10:00:00Z");              // 49.3824 -> 49.38
        move("ADJUSTMENT", "-1", "12.3456", "2025-03-25T10:00:00Z");         // loss 12.3456 -> 12.35
        move("ADJUSTMENT", "2", "10.0000", "2025-03-26T10:00:00Z");          // gain 20.00
        move("TRANSFER_OUT", "-3", "12.3456", "2025-03-27T10:00:00Z");
        move("TRANSFER_IN", "3", "12.3456", "2025-03-27T10:00:00Z");
        move("RECEIPT", "5", "9.0000", "2025-04-02T10:00:00Z");              // other month
        JsonNode r = owner(post(I + "/posting/run"), "{\"month\":\"2025-03\"}", 200);
        assertThat(r.get("posted").asBoolean()).isTrue();
        assertThat(r.get("movements").asInt()).isEqualTo(4);
        assertThat(bal("2300")).isEqualByComparingTo("-123.46");
        assertThat(bal("5100")).isEqualByComparingTo("49.38");
        assertThat(bal("5900")).isEqualByComparingTo("-7.65");                // loss 12.35 less gain 20.00
        assertThat(bal("1400")).isEqualByComparingTo("81.73");                    // 123.46 - 49.38 - 12.35 + 20.00
        JsonNode again = owner(post(I + "/posting/run"), "{\"month\":\"2025-03\"}", 200);
        assertThat(again.get("alreadyPosted").asBoolean()).isTrue();
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).isEqualTo(1);
        assertThat(owner(get(I + "/posting"), null, 200)).hasSize(1);
        // it cannot be reversed from the journal list
        String entry = r.get("entryId").asText();
        assertThat(owner(post(ACC + "/journals/" + entry + "/reverse"), "{}", 409).toString()).contains("INVENTORY_ENTRY");
    }

    @Test void refusalsAreClear() throws Exception {
        owner(post(I + "/posting/run"), "{\"month\":\"2025-03\"}", 409);                 // accounts missing
        accounts();
        owner(post(I + "/posting/run"), "{\"month\":\"nope\"}", 400);
        assertThat(code(owner(post(I + "/posting/run"), "{\"month\":\"2025-03\"}", 409))).isEqualTo("NOTHING_TO_POST");
        assertThat(code(owner(post(I + "/posting/run"), "{\"month\":\"" + java.time.YearMonth.now() + "\"}", 409))).isEqualTo("MONTH_NOT_OVER");
        owner(put(I + "/posting/accounts"), "{\"stockAccountId\":\"" + ids.get("1400") + "\",\"clearingAccountId\":\"" + ids.get("1400") + "\"}", 400);
        member(post(I + "/posting/run"), "{\"month\":\"2025-03\"}", 403);
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).isZero();
    }
}
