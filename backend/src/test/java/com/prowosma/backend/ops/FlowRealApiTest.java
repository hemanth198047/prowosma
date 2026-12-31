package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** FLW-010: the new proofs checked against records made by the real inventory, procurement and accounting endpoints, not by hand-made documents. */
class FlowRealApiTest extends OpsApiTestBase {
    static final String F = "/api/flows", P = "/api/procurement", I = "/api/inventory", ACC = "/api/accounting";
    Map<String, String> ids = new HashMap<>();
    String item, wh, supplier, supplier2, vendor;

    @BeforeEach void seed() throws Exception {
        for (var n : mongoTemplate.getDb().listCollectionNames()) if (n.startsWith("fl_")) mongoTemplate.remove(new Query(), n);
        for (String c : new String[]{"inv_items", "inv_warehouses", "inv_stock", "inv_movements", "inv_picks", "cm_orders", "prc_suppliers", "prc_orders", "prc_receipts", "prc_requisitions", "prc_rfqs", "prc_budget_ledger", "prc_budget_lines", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts", "acc_vendors", "acc_bills", "acc_budgets", "ops_counters", "acc_receipts", "acc_reconciliations", "acc_invoices", "acc_parties", "projects", "tasks"})
            mongoTemplate.remove(new Query(), c);
        item = owner(post(I + "/items"), "{\"sku\":\"P-1\",\"name\":\"Part\",\"uom\":\"pcs\"}", 201).get("id").asText();
        wh = owner(post(I + "/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        supplier = owner(post(P + "/suppliers"), "{\"code\":\"ACME\",\"name\":\"Acme\",\"status\":\"APPROVED\"}", 201).get("id").asText();
        supplier2 = owner(post(P + "/suppliers"), "{\"code\":\"BOLT\",\"name\":\"Bolt\",\"status\":\"APPROVED\"}", 201).get("id").asText();
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        int y = LocalDate.now().getYear();
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY\",\"startDate\":\"" + y + "-01-01\",\"endDate\":\"" + y + "-12-31\"}", 201);
        owner(put(ACC + "/settings/payables-account"), "{\"accountId\":\"" + ids.get("2100") + "\"}", 200);
        owner(put(ACC + "/settings/receivables-account"), "{\"accountId\":\"" + ids.get("1200") + "\"}", 200);
        vendor = owner(post(ACC + "/vendors"), "{\"name\":\"Acme Ltd\"}", 201).get("id").asText();
    }
    private String start(String type, String anchor) throws Exception { return owner(post(F + "/instances"), "{\"type\":\"" + type + "\",\"anchor\":\"" + anchor + "\"}", 201).get("id").asText(); }
    private void link(String id, String key, String val) throws Exception { owner(put(F + "/instances/" + id + "/refs"), "{\"" + key + "\":\"" + val + "\"}", 200); }
    private String result(String id, String step) throws Exception { for (JsonNode c : owner(get(F + "/instances/" + id + "/checks"), null, 200).get("checks")) if (step.equals(c.get("name").asText())) return c.get("result").asText(); return "NONE"; }
    private String detail(String id, String step) throws Exception { for (JsonNode c : owner(get(F + "/instances/" + id + "/checks"), null, 200).get("checks")) if (step.equals(c.get("name").asText())) return c.get("detail").asText(); return ""; }

    @Test void pickAndPackThroughTheRealInventoryEndpointsMoveTheOrderProcess() throws Exception {
        org.bson.Document o = new org.bson.Document("organizationId", workspaceId).append("number", "ORD-R1").append("status", "PLACED");
        mongoTemplate.getCollection("cm_orders").insertOne(o);
        owner(post(I + "/receive"), "{\"itemId\":\"" + item + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"10\",\"unitCost\":\"2\"}", 200);
        String id = start("ORDER_TO_DELIVERY", "ORD-R1"); link(id, "salesOrderId", o.get("_id").toString());
        String pick = owner(post(I + "/picks"), "{\"warehouseId\":\"" + wh + "\",\"reference\":\"ORD-R1\",\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"3\"}]}", 201).get("id").asText();
        assertThat(result(id, "Picking")).isEqualTo("NOT_FOUND");
        owner(post(I + "/picks/" + pick + "/release"), null, 200);
        owner(post(I + "/picks/" + pick + "/scan"), "{\"code\":\"P-1\",\"quantity\":\"3\"}", 200);
        assertThat(result(id, "Picking")).isEqualTo("FOUND");
        assertThat(result(id, "Packing")).isEqualTo("NOT_FOUND");
        owner(post(I + "/picks/" + pick + "/pack"), "{\"packages\":1}", 200);
        assertThat(result(id, "Packing")).isEqualTo("FOUND");
        owner(post(I + "/picks/" + pick + "/cancel"), null, 200);
        assertThat(result(id, "Packing")).as("once the only list is cancelled there is nothing packed").isEqualTo("NOT_FOUND");
    }

    @Test void requisitionBudgetQuotationAndPostedBillThroughTheRealEndpoints() throws Exception {
        String req = owner(post(P + "/requisitions"), "{\"title\":\"Parts\",\"currency\":\"INR\",\"neededBy\":\"2099-03-10\",\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"10\",\"estimatedPrice\":\"12.50\"}]}", 201).get("id").asText();
        owner(post(P + "/requisitions/" + req + "/submit"), null, 200);
        owner(post(P + "/requisitions/" + req + "/approve"), "{}", 403);   // the requester can't approve their own
        as(adminToken(), workspaceId, post(P + "/requisitions/" + req + "/approve"), "{}", 200);
        String rfq = owner(post(P + "/rfqs"), "{\"title\":\"Parts quotes\",\"requisitionId\":\"" + req + "\",\"supplierIds\":[\"" + supplier + "\",\"" + supplier2 + "\"]}", 201).get("id").asText();
        owner(post(P + "/rfqs/" + rfq + "/quotes"), "{\"supplierId\":\"" + supplier + "\",\"currency\":\"INR\",\"validUntil\":\"2099-12-31\",\"leadDays\":\"7\",\"lines\":[{\"itemId\":\"" + item + "\",\"unitPrice\":\"12.50\"}]}", 200);
        String order = owner(post(P + "/rfqs/" + rfq + "/award"), "{\"supplierId\":\"" + supplier + "\",\"warehouseId\":\"" + wh + "\"}", 200).get("orderId").asText();
        String id = start("PROCURE_TO_PAY", "Parts run"); link(id, "purchaseOrderId", order);
        assertThat(result(id, "Purchase request")).isEqualTo("FOUND");
        assertThat(result(id, "Supplier quotation")).isEqualTo("FOUND");
        owner(post(P + "/orders/" + order + "/submit"), null, 200);
        as(adminToken(), workspaceId, post(P + "/orders/" + order + "/approve"), null, 200);
        owner(post(P + "/orders/" + order + "/receive"), "{\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"10\"}]}", 200);
        String receipt = owner(get(P + "/orders/" + order + "/receipts"), null, 200).get(0).get("id").asText();
        assertThat(detail(id, "Accounting")).contains("has no supplier bill yet");
        String bill = owner(post(P + "/receipts/" + receipt + "/draft-bill"), "{\"vendorId\":\"" + vendor + "\",\"accountId\":\"" + ids.get("5300") + "\"}", 200).get("billId").asText();
        assertThat(result(id, "Accounting")).as("a draft bill is not posted").isEqualTo("NOT_FOUND");
        owner(post(ACC + "/bills/" + bill + "/post"), null, 200);
        assertThat(result(id, "Accounting")).isEqualTo("FOUND");
        owner(post(ACC + "/bills/" + bill + "/void"), "{\"reason\":\"wrong supplier\"}", 200);
        assertThat(result(id, "Accounting")).as("a voided bill proves nothing").isEqualTo("NOT_FOUND");
    }

    @Test void invoicePaymentPostingAndBankReconciliationAreProvenFromTheRealAccountingRecords() throws Exception {
        String cust = owner(post(ACC + "/customers"), "{\"name\":\"Cust\"}", 201).get("id").asText();
        String today = LocalDate.now().toString();
        String inv = owner(post(ACC + "/invoices"), "{\"partyId\":\"" + cust + "\",\"issueDate\":\"" + today + "\",\"lines\":[{\"description\":\"Work\",\"quantity\":1,\"unitPrice\":1000,\"accountId\":\"" + ids.get("4100") + "\"}]}", 201).get("id").asText();
        String id = start("LEAD_TO_CASH", "Deal A"); link(id, "invoiceId", inv);
        assertThat(result(id, "Invoice")).as("a draft is not issued").isEqualTo("NOT_FOUND");
        owner(post(ACC + "/invoices/" + inv + "/issue"), null, 200);
        assertThat(result(id, "Invoice")).isEqualTo("FOUND");
        assertThat(result(id, "Payment")).isEqualTo("NOT_FOUND");
        assertThat(detail(id, "Accounting")).contains("No payment has been recorded");
        owner(post(ACC + "/invoices/" + inv + "/receipts"), "{\"date\":\"" + today + "\",\"amount\":400,\"bankAccountId\":\"" + ids.get("1120") + "\"}", 201);
        assertThat(detail(id, "Payment")).contains("only part paid");
        owner(post(ACC + "/invoices/" + inv + "/receipts"), "{\"date\":\"" + today + "\",\"amount\":600,\"bankAccountId\":\"" + ids.get("1120") + "\"}", 201);
        assertThat(result(id, "Payment")).isEqualTo("FOUND");
        assertThat(result(id, "Accounting")).isEqualTo("FOUND");
        assertThat(detail(id, "Reconciliation")).contains("not in a completed bank reconciliation");
        java.util.List<org.bson.Document> receipts = mongoTemplate.getCollection("acc_receipts").find(new org.bson.Document("invoiceId", inv)).into(new java.util.ArrayList<>());
        assertThat(receipts).hasSize(2);
        org.bson.Document rec = new org.bson.Document("organizationId", workspaceId).append("status", "COMPLETED").append("items", java.util.List.of(new org.bson.Document("entryId", receipts.get(0).getString("entryId"))));
        mongoTemplate.getCollection("acc_reconciliations").insertOne(rec);
        assertThat(result(id, "Reconciliation")).as("only one of the two payments is reconciled").isEqualTo("NOT_FOUND");
        mongoTemplate.getCollection("acc_reconciliations").updateOne(new org.bson.Document("_id", rec.get("_id")), new org.bson.Document("$push", new org.bson.Document("items", new org.bson.Document("entryId", receipts.get(1).getString("entryId")))));
        assertThat(result(id, "Reconciliation")).isEqualTo("FOUND");
        mongoTemplate.getCollection("acc_reconciliations").updateOne(new org.bson.Document("_id", rec.get("_id")), new org.bson.Document("$set", new org.bson.Document("status", "UNDONE")));
        assertThat(result(id, "Reconciliation")).as("an undone reconciliation proves nothing").isEqualTo("NOT_FOUND");
        // project, tasks and time
        org.bson.Document pr = new org.bson.Document("organizationId", workspaceId).append("name", "Delivery").append("status", "ACTIVE");
        mongoTemplate.getCollection("projects").insertOne(pr);
        link(id, "projectId", pr.get("_id").toString());
        assertThat(result(id, "Project")).isEqualTo("FOUND");
        assertThat(result(id, "Tasks")).isEqualTo("NOT_FOUND");
        mongoTemplate.getCollection("tasks").insertOne(new org.bson.Document("organizationId", workspaceId).append("projectId", pr.get("_id").toString()).append("title", "Build").append("timeLogs", java.util.List.of()));
        assertThat(result(id, "Tasks")).isEqualTo("FOUND");
        assertThat(result(id, "Timesheets")).isEqualTo("NOT_FOUND");
        mongoTemplate.getCollection("tasks").updateMany(new org.bson.Document(), new org.bson.Document("$set", new org.bson.Document("timeLogs", java.util.List.of(new org.bson.Document("minutes", 60)))));
        assertThat(result(id, "Timesheets")).isEqualTo("FOUND");
        owner(put(F + "/instances/" + id + "/refs"), "{\"projectId\":\"nope\"}", 400);
    }
}
