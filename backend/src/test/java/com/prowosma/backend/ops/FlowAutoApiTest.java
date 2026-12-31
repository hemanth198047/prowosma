package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.prowosma.backend.flow.FlowSweeper;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** FLW-010 batch: more steps proven from other modules (pick to pack, quotation, budget, posted bill, HR steps) and the background catch-up. In-memory database, no real scheduler. */
class FlowAutoApiTest extends OpsApiTestBase {
    static final String F = "/api/flows";
    static final String[] COLS = {"cm_orders", "inv_picks", "prc_orders", "prc_rfqs", "prc_budget_ledger", "prc_receipts", "acc_bills", "hr_employees", "ast_assignments", "lms_enrollments", "hr_attendance"};
    @Autowired FlowSweeper sweeper;

    @BeforeEach void clean() {
        for (var n : mongoTemplate.getDb().listCollectionNames()) if (n.startsWith("fl_")) mongoTemplate.remove(new Query(), n);
        for (String n : COLS) mongoTemplate.remove(new Query(), n);
    }
    private Document insert(String coll, Document d) { mongoTemplate.getCollection(coll).insertOne(d); return d; }
    private void set(String coll, Object id, String k, Object v) { mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set(k, v), coll); }
    private String start(String type, String anchor) throws Exception { return owner(post(F + "/instances"), "{\"type\":\"" + type + "\",\"anchor\":\"" + anchor + "\"}", 201).get("id").asText(); }
    private void link(String id, String key, Object val) throws Exception { owner(put(F + "/instances/" + id + "/refs"), "{\"" + key + "\":\"" + val + "\"}", 200); }
    private JsonNode sync(String id) throws Exception { return owner(post(F + "/instances/" + id + "/sync"), null, 200); }
    private static String names(JsonNode a) { StringBuilder b = new StringBuilder(); a.forEach(x -> b.append(x.asText()).append('|')); return b.toString(); }
    private String result(String id, String step) throws Exception { for (JsonNode c : owner(get(F + "/instances/" + id + "/checks"), null, 200).get("checks")) if (step.equals(c.get("name").asText())) return c.get("result").asText(); return "NONE"; }
    private String detail(String id, String step) throws Exception { for (JsonNode c : owner(get(F + "/instances/" + id + "/checks"), null, 200).get("checks")) if (step.equals(c.get("name").asText())) return c.get("detail").asText(); return ""; }

    @Test void stockReservationPickingAndPackingFollowThePickListMatchedByTheOrderNumber() throws Exception {
        Document o = insert("cm_orders", new Document("organizationId", workspaceId).append("number", "ORD-1").append("status", "PLACED").append("paymentStatus", "UNPAID"));
        Document pick = insert("inv_picks", new Document("organizationId", workspaceId).append("number", "PK-1").append("reference", "ORD-1").append("status", "DRAFT"));
        insert("inv_picks", new Document("organizationId", otherWorkspaceId).append("number", "PK-9").append("reference", "ORD-1").append("status", "PACKED"));
        String id = start("ORDER_TO_DELIVERY", "ORD-1"); link(id, "salesOrderId", o.get("_id").toString());
        JsonNode r = sync(id);
        assertThat(names(r.get("ticked"))).isEqualTo("Customer order|");
        assertThat(r.get("reason").asText()).as("a draft list and another workspace's packed list prove nothing").contains("not far enough");
        set("inv_picks", pick.get("_id"), "status", "RELEASED");
        r = sync(id);
        assertThat(names(r.get("ticked"))).isEqualTo("Stock verification|Reservation|");
        assertThat(r.get("reason").asText()).contains("not far enough");
        set("inv_picks", pick.get("_id"), "status", "PACKED");
        r = sync(id);
        assertThat(names(r.get("ticked"))).isEqualTo("Picking|Packing|");
        assertThat(r.get("stoppedAt").asText()).isEqualTo("Shipment");
        assertThat(sync(id).get("ticked")).as("repeating changes nothing").isEmpty();
    }
    @Test void aCancelledPickListOrAnOrderWithoutOneProvesNothing() throws Exception {
        Document o = insert("cm_orders", new Document("organizationId", workspaceId).append("number", "ORD-2").append("status", "PLACED"));
        insert("inv_picks", new Document("organizationId", workspaceId).append("number", "PK-2").append("reference", "ORD-2").append("status", "CANCELLED"));
        String id = start("ORDER_TO_DELIVERY", "ORD-2"); link(id, "salesOrderId", o.get("_id").toString());
        assertThat(result(id, "Reservation")).isEqualTo("NOT_FOUND");
        assertThat(detail(id, "Reservation")).contains("No pick list carries the reference ORD-2");
    }

    @Test void budgetQuotationAndPostedBillAreProvenFromProcurementAndAccounting() throws Exception {
        Document po = insert("prc_orders", new Document("organizationId", workspaceId).append("number", "PO-1").append("status", "APPROVED").append("approvedBy", "boss@x.com"));
        String pid = po.get("_id").toString();
        String id = start("PROCURE_TO_PAY", "Chairs"); link(id, "purchaseOrderId", pid);
        owner(post(F + "/instances/" + id + "/steps/0"), "{}", 200);   // purchase request: by hand
        JsonNode r = sync(id);
        assertThat(r.get("ticked")).isEmpty();
        assertThat(r.get("reason").asText()).contains("No budget was held");
        insert("prc_budget_ledger", new Document("organizationId", workspaceId).append("orderId", pid).append("type", "RESERVE").append("amount", "100"));
        r = sync(id);
        assertThat(names(r.get("ticked"))).isEqualTo("Budget verification|Approval|");
        assertThat(r.get("reason").asText()).contains("awarded");
        Document rfq = insert("prc_rfqs", new Document("organizationId", workspaceId).append("number", "RFQ-1").append("orderId", pid).append("status", "OPEN"));
        assertThat(result(id, "Supplier quotation")).as("an open request is not an award").isEqualTo("NOT_FOUND");
        set("prc_rfqs", rfq.get("_id"), "status", "AWARDED");
        assertThat(names(sync(id).get("ticked"))).isEqualTo("Supplier quotation|Purchase order|");
        // posted bill
        Document bill = insert("acc_bills", new Document("organizationId", workspaceId).append("number", 7L).append("status", "DRAFT"));
        insert("prc_receipts", new Document("organizationId", workspaceId).append("orderId", pid).append("billId", bill.get("_id").toString()));
        assertThat(result(id, "Accounting")).as("a draft bill is not posted").isEqualTo("NOT_FOUND");
        set("acc_bills", bill.get("_id"), "entryId", "J-1"); set("acc_bills", bill.get("_id"), "status", "ISSUED");
        assertThat(result(id, "Accounting")).isEqualTo("FOUND");
        set("acc_bills", bill.get("_id"), "status", "VOID");
        assertThat(result(id, "Accounting")).as("a voided bill is not proof").isEqualTo("NOT_FOUND");
        set("prc_orders", po.get("_id"), "status", "CANCELLED");
        assertThat(result(id, "Budget verification")).isEqualTo("NOT_FOUND");
    }

    @Test void hrStepsAreProvenFromAssetsTrainingAttendanceAndTheExitRecord() throws Exception {
        Document e = insert("hr_employees", new Document("organizationId", workspaceId).append("firstName", "Asha").append("lastName", "Rao").append("workEmail", "Asha@Test.com").append("status", "ACTIVE"));
        String eid = e.get("_id").toString();
        String id = start("HIRE_TO_RETIRE", "Asha"); link(id, "employeeId", eid);
        for (String s : new String[]{"Asset assignment", "Training", "Attendance", "Resignation", "Clearance"}) assertThat(result(id, s)).as(s).isEqualTo("NOT_FOUND");
        insert("ast_assignments", new Document("organizationId", workspaceId).append("assetId", "a1").append("to", "asha@test.com").append("kind", "OUT").append("open", true));
        insert("ast_assignments", new Document("organizationId", otherWorkspaceId).append("assetId", "a9").append("to", "asha@test.com").append("kind", "OUT").append("open", true));
        assertThat(result(id, "Asset assignment")).isEqualTo("FOUND");
        insert("lms_enrollments", new Document("organizationId", workspaceId).append("employeeId", eid).append("courseId", "c1").append("status", "IN_PROGRESS"));
        assertThat(detail(id, "Training")).contains("none passed");
        insert("lms_enrollments", new Document("organizationId", workspaceId).append("employeeId", eid).append("courseId", "c2").append("status", "PASSED").append("certificateNo", "CERT-1"));
        assertThat(result(id, "Training")).isEqualTo("FOUND");
        insert("hr_attendance", new Document("organizationId", workspaceId).append("employeeId", eid).append("date", "2026-12-01").append("workedMinutes", 0L));
        assertThat(result(id, "Attendance")).as("a day with no worked time is not attendance").isEqualTo("NOT_FOUND");
        insert("hr_attendance", new Document("organizationId", workspaceId).append("employeeId", eid).append("date", "2026-12-02").append("workedMinutes", 480L));
        assertThat(result(id, "Attendance")).isEqualTo("FOUND");
        assertThat(detail(id, "Clearance")).contains("nothing to clear");
        set("hr_employees", e.get("_id"), "exitDate", "2026-12-31"); set("hr_employees", e.get("_id"), "exitReason", "RESIGNATION");
        assertThat(result(id, "Resignation")).isEqualTo("FOUND");
        assertThat(detail(id, "Clearance")).contains("still checked out");
        mongoTemplate.updateMulti(Query.query(Criteria.where("to").is("asha@test.com")), new Update().set("open", false), "ast_assignments");
        assertThat(result(id, "Clearance")).isEqualTo("FOUND");
        assertThat(detail(id, "Clearance")).contains("Only assets are checked");
    }

    @Test void theBackgroundCatchUpTicksWhatIsProvenWithTheOwnersAccessMarksItAutomaticAndIsSafeToRepeat() throws Exception {
        Document po = insert("prc_orders", new Document("organizationId", workspaceId).append("number", "PO-5").append("status", "APPROVED"));
        String pid = po.get("_id").toString();
        String id = start("PROCURE_TO_PAY", "Desks"); link(id, "purchaseOrderId", pid);
        owner(post(F + "/instances/" + id + "/steps/0"), "{}", 200);
        insert("prc_budget_ledger", new Document("organizationId", workspaceId).append("orderId", pid).append("type", "RESERVE"));
        int n = sweeper.run(); assertThat(n).as(String.valueOf(mongoTemplate.getCollection("fl_instances").find().first())).isEqualTo(2);   // budget verification, approval
        JsonNode st = owner(get(F + "/instances/" + id), null, 200).get("stages");
        assertThat(st.get(1).get("state").asText()).isEqualTo("DONE");
        assertThat(st.get(1).get("auto").asBoolean()).isTrue();
        assertThat(st.get(0).has("auto")).as("a step ticked by a person is not marked automatic").isFalse();
        assertThat(owner(get(F + "/instances/" + id), null, 200).has("autoSyncAt")).isTrue();
        assertThat(sweeper.run()).as("a second pass has nothing to do").isEqualTo(0);
        // the owner loses access: the sweep must not tick on someone else's rights
        insert("prc_rfqs", new Document("organizationId", workspaceId).append("number", "RFQ-5").append("orderId", pid).append("status", "AWARDED"));
        set("fl_instances", id, "owner", memberEmail);
        assertThat(sweeper.run()).as("a member owner cannot read procurement as a manager").isEqualTo(0);
        set("fl_instances", id, "owner", ownerEmail);
        assertThat(sweeper.run()).isEqualTo(2);   // supplier quotation, purchase order
        // a cancelled process is left alone
        set("prc_orders", po.get("_id"), "status", "RECEIVED");
        owner(post(F + "/instances/" + id + "/cancel"), "{\"reason\":\"stopped on purpose\"}", 200);
        assertThat(sweeper.run()).isEqualTo(0);
    }
}
