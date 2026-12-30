package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.time.YearMonth;
import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** PRC-001: budget lines by department, category and item; reserve on approval, release on cancel, consume at receipt, short close, finance override, concurrent approvals. In-memory Mongo only. */
class PrcBudgetsApiTest extends OpsApiTestBase {
    static final String P = "/api/procurement", I = "/api/inventory";
    String wh, supplier, bolt, nut;
    String from = YearMonth.now().minusMonths(1).toString(), to = YearMonth.now().plusMonths(1).toString();

    @BeforeEach
    void clean() throws Exception {
        for (String c : new String[]{"inv_items", "inv_warehouses", "inv_stock", "inv_lots", "inv_movements", "inv_settings", "prc_suppliers", "prc_orders", "prc_receipts", "prc_budget_lines", "prc_budget_ledger", "prc_budget_settings", "ops_counters", "ops_roles"}) mongoTemplate.remove(new Query(), c);
        wh = owner(post(I + "/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        bolt = owner(post(I + "/items"), "{\"sku\":\"BOLT\",\"name\":\"Bolt\",\"category\":\"Tools\"}", 201).get("id").asText();
        nut = owner(post(I + "/items"), "{\"sku\":\"NUT\",\"name\":\"Nut\",\"category\":\"Hardware\"}", 201).get("id").asText();
        supplier = owner(post(P + "/suppliers"), "{\"code\":\"ACME\",\"name\":\"Acme\",\"status\":\"APPROVED\"}", 201).get("id").asText();
    }

    String line(String extra, String amount) throws Exception { return owner(post(P + "/budgets"), "{\"name\":\"B\",\"fromMonth\":\"" + from + "\",\"toMonth\":\"" + to + "\",\"currency\":\"INR\",\"amount\":\"" + amount + "\"" + extra + "}", 201).get("id").asText(); }
    String po(String item, String qty, String price, String extra) throws Exception {
        String id = owner(post(P + "/orders"), "{\"supplierId\":\"" + supplier + "\",\"warehouseId\":\"" + wh + "\",\"currency\":\"INR\"" + extra + ",\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"" + qty + "\",\"unitPrice\":\"" + price + "\"}]}", 201).get("id").asText();
        owner(post(P + "/orders/" + id + "/submit"), null, 200);
        return id;
    }
    JsonNode budget(String id) throws Exception { for (JsonNode b : owner(get(P + "/budgets"), null, 200)) if (b.get("id").asText().equals(id)) return b; return null; }

    @Test void anOrderReservesOnApprovalIsRefusedWhenItDoesntFitAndAFinanceApproverCanOverrideWithAReason() throws Exception {
        String b = line(",\"department\":\"Ops\"", "1000.00");
        String p1 = po(bolt, "6", "100", ",\"department\":\"ops\"");
        admin(post(P + "/orders/" + p1 + "/approve"), null, 200);
        assertThat(budget(b).get("committed").asText()).isEqualTo("600.00"); assertThat(budget(b).get("remaining").asText()).isEqualTo("400.00");
        String p2 = po(bolt, "5", "100", ",\"department\":\"ops\"");
        assertThat(code(admin(post(P + "/orders/" + p2 + "/approve"), null, 409))).isEqualTo("OVER_BUDGET");
        assertThat(owner(get(P + "/orders"), null, 200).toString()).as("the order stays waiting").contains("PENDING_APPROVAL");
        assertThat(budget(b).get("committed").asText()).isEqualTo("600.00");
        // an order for another department isn't measured against this line at all
        String p3 = po(bolt, "50", "100", ",\"department\":\"sales\"");
        admin(post(P + "/orders/" + p3 + "/approve"), null, 200);
        assertThat(budget(b).get("committed").asText()).isEqualTo("600.00");
        // a manager without a finance role can't override; an admin (accounting admin) can, with a reason
        com.prowosma.backend.ops.OpsRole r = new com.prowosma.backend.ops.OpsRole(); r.setId("r1"); r.setOrganizationId(workspaceId); r.setModule("procurement"); r.setEmail(memberEmail); mongoTemplate.insert(r);
        member(post(P + "/orders/" + p2 + "/approve"), "{\"overBudgetReason\":\"Customer rush order\"}", 403);
        assertThat(code(admin(post(P + "/orders/" + p2 + "/approve"), "{\"overBudgetReason\":\"short\"}", 400))).isEqualTo("REASON_REQUIRED");
        admin(post(P + "/orders/" + p2 + "/approve"), "{\"overBudgetReason\":\"Customer rush order, CFO agreed\"}", 200);
        assertThat(budget(b).get("committed").asText()).isEqualTo("1100.00");
        assertThat(owner(get(P + "/budgets/ledger?orderId=" + p2), null, 200).get(0).get("override").asBoolean()).isTrue();
    }

    @Test void cancellingReleasesAndReceivingConsumesOnceAndClosingShortGivesBackTheRest() throws Exception {
        String b = line("", "1000.00");
        String p1 = po(bolt, "10", "50", "");
        admin(post(P + "/orders/" + p1 + "/approve"), null, 200);
        assertThat(budget(b).get("reserved").asText()).isEqualTo("500.00");
        owner(post(P + "/orders/" + p1 + "/receive"), "{\"lines\":[{\"itemId\":\"" + bolt + "\",\"quantity\":\"4\"}]}", 200);
        assertThat(budget(b).get("consumed").asText()).isEqualTo("200.00"); assertThat(budget(b).get("reserved").asText()).isEqualTo("300.00"); assertThat(budget(b).get("committed").asText()).isEqualTo("500.00");
        owner(post(P + "/orders/" + p1 + "/cancel"), null, 409);                       // goods were received
        owner(post(P + "/orders/" + p1 + "/close-short"), "{\"reason\":\"x\"}", 400);
        owner(post(P + "/orders/" + p1 + "/close-short"), "{\"reason\":\"Supplier stopped making it\"}", 200);
        assertThat(budget(b).get("committed").asText()).as("what was never received is given back").isEqualTo("200.00");
        assertThat(budget(b).get("reserved").asText()).isEqualTo("0.00");
        owner(post(P + "/orders/" + p1 + "/close-short"), "{\"reason\":\"Supplier stopped making it\"}", 409);   // not twice
        // cancel before receipt releases everything
        String p2 = po(bolt, "10", "50", "");
        admin(post(P + "/orders/" + p2 + "/approve"), null, 200);
        assertThat(budget(b).get("committed").asText()).isEqualTo("700.00");
        owner(post(P + "/orders/" + p2 + "/cancel"), null, 200);
        assertThat(budget(b).get("committed").asText()).isEqualTo("200.00");
        assertThat(mongoTemplate.count(new Query(), "prc_budget_ledger")).isEqualTo(5);   // reserve, consume, release / reserve, release
    }

    @Test void categoryAndItemLinesOnlyCountTheMatchingOrderLinesAndANoBudgetWorkspaceIsUnchanged() throws Exception {
        String tools = line(",\"category\":\"tools\"", "100.00"), nutLine = line(",\"itemId\":\"" + nut + "\"", "10.00");
        String p = po(nut, "3", "20", "");
        assertThat(code(admin(post(P + "/orders/" + p + "/approve"), null, 409))).isEqualTo("OVER_BUDGET");
        assertThat(budget(tools).get("committed").asText()).as("a Hardware item isn't a Tools item").isEqualTo("0.00");
        String q = po(bolt, "1", "90", "");
        admin(post(P + "/orders/" + q + "/approve"), null, 200);
        assertThat(budget(tools).get("committed").asText()).isEqualTo("90.00"); assertThat(budget(nutLine).get("committed").asText()).isEqualTo("0.00");
        owner(post(P + "/budgets/" + tools + "/void"), null, 409);                     // an open order holds it
        mongoTemplate.remove(new Query(), "prc_budget_lines");
        String free = po(nut, "100", "1000", "");
        admin(post(P + "/orders/" + free + "/approve"), null, 200);                     // no line, no check
    }

    @Test void twoApprovalsAtTheSameMomentCantBothTakeTheLastOfTheBudget() throws Exception {
        String b = line("", "1000.00");
        String p1 = po(bolt, "1", "600", ""), p2 = po(bolt, "1", "600", "");
        ExecutorService ex = Executors.newFixedThreadPool(2);
        List<Future<Integer>> fs = new java.util.ArrayList<>();
        CountDownLatch go = new CountDownLatch(1);
        for (String id : List.of(p1, p2)) fs.add(ex.submit(() -> { go.await(); return call(post(P + "/orders/" + id + "/approve"), adminToken(), workspaceId, null).getResponse().getStatus(); }));
        go.countDown();
        List<Integer> codes = new java.util.ArrayList<>(); for (Future<Integer> f : fs) codes.add(f.get(60, TimeUnit.SECONDS));
        ex.shutdown();
        assertThat(codes).containsExactlyInAnyOrder(200, 409);
        assertThat(budget(b).get("committed").asText()).isEqualTo("600.00");
    }

    @Test void policyIsLockedOnceOrdersHoldBudgetInvoiceModeConsumesAtTheBillAndOtherWorkspacesSeeNothing() throws Exception {
        String b = line("", "1000.00");
        assertThat(owner(put(P + "/budgets/settings"), "{\"consumeOn\":\"INVOICE\"}", 200).get("consumeOn").asText()).isEqualTo("INVOICE");
        owner(put(P + "/budgets/settings"), "{\"consumeOn\":\"WEEKLY\"}", 400);
        String p1 = po(bolt, "2", "100", "");
        admin(post(P + "/orders/" + p1 + "/approve"), null, 200);
        owner(put(P + "/budgets/settings"), "{\"consumeOn\":\"RECEIPT\"}", 409);
        owner(post(P + "/orders/" + p1 + "/receive"), "{\"lines\":[{\"itemId\":\"" + bolt + "\",\"quantity\":\"2\"}]}", 200);
        assertThat(budget(b).get("consumed").asText()).as("invoice mode: not consumed by receipt").isEqualTo("0.00");
        assertThat(outsider(get(P + "/budgets"), null, 200)).isEmpty();
        outsider(post(P + "/budgets/" + b + "/void"), null, 404);
        member(post(P + "/budgets"), "{\"name\":\"X\"}", 403);
        assertThat(code(owner(post(P + "/budgets"), "{\"name\":\"B\",\"fromMonth\":\"2026-05\",\"toMonth\":\"2026-01\",\"currency\":\"INR\",\"amount\":\"1\"}", 400))).isEqualTo("INVALID_PERIOD");
    }
}
