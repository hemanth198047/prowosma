package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.prowosma.backend.flow.FlowSweeper;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.prowosma.backend.access.AccessScope;
import com.prowosma.backend.service.VisibilityService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import java.util.Set;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** FLW-010 batch: more steps proven from other modules (pick to pack, quotation, budget, posted bill, HR steps) and the background catch-up. In-memory database, no real scheduler. */
class FlowAutoApiTest extends OpsApiTestBase {
    static final String F = "/api/flows";
    static final String[] COLS = {"cm_orders", "inv_picks", "prc_orders", "prc_rfqs", "prc_budget_ledger", "prc_receipts", "acc_bills", "hr_employees", "ast_assignments", "lms_enrollments", "hr_attendance", "attendance_logs", "hr_assets", "hr_checklists", "hr_checklist_tasks", "prc_requisitions"};
    @Autowired FlowSweeper sweeper;
    @MockitoSpyBean VisibilityService visibility;
    @Autowired com.prowosma.backend.repository.WorkspaceConfigRepository configs;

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

    @Test void stockIsReservedWhenTheOrderIsPlacedAndEveryPickListWithTheOrderNumberMustReachThePackingState() throws Exception {
        Document o = insert("cm_orders", new Document("organizationId", workspaceId).append("number", "ORD-1").append("status", "PLACED").append("paymentStatus", "UNPAID").append("warehouseId", "w1").append("lines", java.util.List.of(new Document("itemId", "i1").append("quantity", 2))));
        String id = start("ORDER_TO_DELIVERY", "ORD-1"); link(id, "salesOrderId", o.get("_id").toString());
        JsonNode r = sync(id);
        assertThat(names(r.get("ticked"))).isEqualTo("Customer order|Stock verification|Reservation|");
        assertThat(r.get("reason").asText()).as("no pick list yet").contains("No pick list carries the reference ORD-1");
        Document p1 = insert("inv_picks", new Document("organizationId", workspaceId).append("number", "PK-1").append("reference", "ORD-1").append("status", "PACKED"));
        Document p2 = insert("inv_picks", new Document("organizationId", workspaceId).append("number", "PK-2").append("reference", "ORD-1").append("status", "RELEASED"));
        insert("inv_picks", new Document("organizationId", otherWorkspaceId).append("number", "PK-9").append("reference", "ORD-1").append("status", "RELEASED"));
        assertThat(result(id, "Picking")).as("a second list for the same order is still open").isEqualTo("NOT_FOUND");
        assertThat(detail(id, "Picking")).contains("PK-2");
        set("inv_picks", p2.get("_id"), "status", "CANCELLED");
        r = sync(id);
        assertThat(names(r.get("ticked"))).isEqualTo("Picking|Packing|");
        assertThat(sync(id).get("ticked")).isEmpty();
    }
    @Test void anOrderWithNoStockTrackedLinesProvesNoReservationAndACancelledOrderProvesNothing() throws Exception {
        Document o = insert("cm_orders", new Document("organizationId", workspaceId).append("number", "ORD-2").append("status", "PLACED").append("lines", java.util.List.of(new Document("name", "Service"))));
        String id = start("ORDER_TO_DELIVERY", "ORD-2"); link(id, "salesOrderId", o.get("_id").toString());
        assertThat(result(id, "Reservation")).isEqualTo("NOT_FOUND");
        assertThat(detail(id, "Reservation")).contains("no stock-tracked lines");
        set("cm_orders", o.get("_id"), "status", "CANCELLED");
        assertThat(detail(id, "Stock verification")).contains("cancelled");
    }

    @Test void budgetQuotationAndPostedBillAreProvenFromProcurementAndAccounting() throws Exception {
        Document po = insert("prc_orders", new Document("organizationId", workspaceId).append("number", "PO-1").append("status", "APPROVED").append("approvedBy", "boss@x.com"));
        String pid = po.get("_id").toString();
        String id = start("PROCURE_TO_PAY", "Chairs"); link(id, "purchaseOrderId", pid);
        assertThat(detail(id, "Purchase request")).contains("skip this step");
        owner(post(F + "/instances/" + id + "/steps/0"), "{\"skip\":true,\"note\":\"bought directly\"}", 200);
        JsonNode r = sync(id);
        assertThat(r.get("ticked")).isEmpty();
        assertThat(r.get("reason").asText()).contains("No budget was reserved");
        insert("prc_budget_ledger", new Document("organizationId", workspaceId).append("orderId", pid).append("type", "RESERVE").append("amount", "100").append("override", true));
        r = sync(id);
        assertThat(names(r.get("ticked"))).isEqualTo("Budget verification|Approval|");
        assertThat(owner(get(F + "/instances/" + id), null, 200).get("stages").get(1).get("evidence").asText()).contains("budget override");
        assertThat(r.get("reason").asText()).contains("awarded");
        Document rfq = insert("prc_rfqs", new Document("organizationId", workspaceId).append("number", "RFQ-1").append("orderId", pid).append("status", "OPEN"));
        assertThat(result(id, "Supplier quotation")).as("an open request is not an award").isEqualTo("NOT_FOUND");
        set("prc_rfqs", rfq.get("_id"), "status", "AWARDED");
        assertThat(names(sync(id).get("ticked"))).isEqualTo("Supplier quotation|Purchase order|");
        // posted bill
        assertThat(result(id, "Accounting")).as("nothing received yet").isEqualTo("NOT_FOUND");
        Document bill = insert("acc_bills", new Document("organizationId", workspaceId).append("number", 7L).append("status", "DRAFT"));
        insert("prc_receipts", new Document("organizationId", workspaceId).append("orderId", pid).append("billId", bill.get("_id").toString()));
        assertThat(result(id, "Accounting")).as("a draft bill is not posted").isEqualTo("NOT_FOUND");
        set("acc_bills", bill.get("_id"), "entryId", "J-1"); set("acc_bills", bill.get("_id"), "status", "ISSUED");
        assertThat(result(id, "Accounting")).isEqualTo("FOUND");
        insert("prc_receipts", new Document("organizationId", workspaceId).append("orderId", pid));
        assertThat(result(id, "Accounting")).as("a second receipt has no bill").isEqualTo("NOT_FOUND");
        mongoTemplate.remove(Query.query(Criteria.where("billId").exists(false).and("orderId").is(pid)), "prc_receipts");
        set("acc_bills", bill.get("_id"), "status", "VOID");
        assertThat(result(id, "Accounting")).as("a voided bill is not proof").isEqualTo("NOT_FOUND");
        set("prc_orders", po.get("_id"), "status", "CANCELLED");
        assertThat(result(id, "Budget verification")).isEqualTo("NOT_FOUND");
    }

    @Test void hrStepsAreProvenFromAssetsTrainingAttendanceAndAnExitChecklistAndAResignationIsLeftToAPerson() throws Exception {
        Document e = insert("hr_employees", new Document("organizationId", workspaceId).append("firstName", "Asha").append("lastName", "Rao").append("workEmail", "Asha@Test.com").append("status", "ACTIVE"));
        String eid = e.get("_id").toString();
        String id = start("HIRE_TO_RETIRE", "Asha"); link(id, "employeeId", eid);
        for (String s : new String[]{"Asset assignment", "Training", "Attendance", "Clearance"}) assertThat(result(id, s)).as(s).isEqualTo("NOT_FOUND");
        assertThat(result(id, "Resignation")).as("a free-text exit reason can't prove a resignation, so it stays manual").isEqualTo("NONE");
        insert("ast_assignments", new Document("organizationId", workspaceId).append("assetId", "a1").append("to", "asha@test.com").append("kind", "OUT").append("open", true));
        insert("ast_assignments", new Document("organizationId", otherWorkspaceId).append("assetId", "a9").append("to", "asha@test.com").append("kind", "OUT").append("open", true));
        assertThat(result(id, "Asset assignment")).isEqualTo("FOUND");
        mongoTemplate.remove(new Query(), "ast_assignments");
        assertThat(result(id, "Asset assignment")).isEqualTo("NOT_FOUND");
        insert("hr_assets", new Document("organizationId", workspaceId).append("tag", "T1").append("status", "ISSUED").append("holderEmployeeId", eid).append("log", java.util.List.of(new Document("action", "ISSUED").append("employeeId", eid))));
        assertThat(result(id, "Asset assignment")).as("the HR asset list counts too").isEqualTo("FOUND");
        insert("lms_enrollments", new Document("organizationId", workspaceId).append("employeeId", eid).append("courseId", "c1").append("status", "IN_PROGRESS"));
        assertThat(detail(id, "Training")).contains("none passed");
        insert("lms_enrollments", new Document("organizationId", workspaceId).append("employeeId", eid).append("courseId", "c2").append("status", "PASSED").append("certificateNo", "CERT-1"));
        assertThat(result(id, "Training")).isEqualTo("FOUND");
        insert("hr_attendance", new Document("organizationId", workspaceId).append("employeeId", eid).append("date", "2026-12-01").append("workedMinutes", 0L));
        assertThat(result(id, "Attendance")).as("a day with no worked time is not attendance").isEqualTo("NOT_FOUND");
        insert("attendance_logs", new Document("organizationId", workspaceId).append("email", "asha@test.com").append("date", "2026-12-02").append("workedMinutes", 480L));
        assertThat(result(id, "Attendance")).as("the attendance module's own log counts").isEqualTo("FOUND");
        // clearance: exit recorded, exit checklist complete, nothing still with the person
        assertThat(detail(id, "Clearance")).contains("nothing to clear");
        set("hr_employees", e.get("_id"), "exitDate", "2026-12-31");
        assertThat(detail(id, "Clearance")).contains("No exit checklist");
        Document cl = insert("hr_checklists", new Document("organizationId", workspaceId).append("employeeId", eid).append("kind", "OFFBOARDING").append("name", "Exit").append("cancelled", false));
        Document task = insert("hr_checklist_tasks", new Document("organizationId", workspaceId).append("checklistId", cl.get("_id").toString()).append("title", "Return laptop").append("done", false));
        assertThat(detail(id, "Clearance")).contains("open tasks");
        set("hr_checklist_tasks", task.get("_id"), "done", true);
        assertThat(detail(id, "Clearance")).as("the HR asset list still shows the laptop with the employee").contains("still with this employee");
        set("hr_assets", mongoTemplate.getCollection("hr_assets").find().first().get("_id"), "status", "AVAILABLE");
        mongoTemplate.getCollection("hr_assets").updateMany(new Document(), new Document("$unset", new Document("holderEmployeeId", "")));
        assertThat(result(id, "Clearance")).isEqualTo("FOUND");
    }

    @Test void theBackgroundCatchUpTicksWhatIsProvenWithTheOwnersAccessMarksItAutomaticAndIsSafeToRepeat() throws Exception {
        Document po = insert("prc_orders", new Document("organizationId", workspaceId).append("number", "PO-5").append("status", "APPROVED"));
        String pid = po.get("_id").toString();
        String id = start("PROCURE_TO_PAY", "Desks"); link(id, "purchaseOrderId", pid);
        owner(post(F + "/instances/" + id + "/steps/0"), "{\"skip\":true,\"note\":\"direct purchase\"}", 200);
        insert("prc_budget_ledger", new Document("organizationId", workspaceId).append("orderId", pid).append("type", "RESERVE"));
        int n = sweeper.run(); assertThat(n).as(String.valueOf(mongoTemplate.getCollection("fl_instances").find().first())).isEqualTo(2);   // budget verification, approval
        JsonNode st = owner(get(F + "/instances/" + id), null, 200).get("stages");
        assertThat(st.get(1).get("state").asText()).isEqualTo("DONE");
        assertThat(st.get(1).get("auto").asBoolean()).isTrue();
        assertThat(st.get(0).get("auto").asBoolean()).as("a step done by a person is not marked automatic").isFalse();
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

    @Test void processesTheSweepCannotWorkOnNeverCrowdOutOthers() throws Exception {
        // 250 processes that can't be worked on (nothing linked): they must be stamped when picked up so the next pass reaches the others
        for (int n = 0; n < 250; n++) mongoTemplate.getCollection("fl_instances").insertOne(new Document("_id", workspaceId + ":X:" + n).append("organizationId", workspaceId).append("type", "PROCURE_TO_PAY").append("anchor", "x" + n).append("owner", ownerEmail).append("status", "ACTIVE").append("refs", new Document()).append("stages", java.util.List.of()).append("links", java.util.List.of()));
        Document po = insert("prc_orders", new Document("organizationId", workspaceId).append("number", "PO-8").append("status", "APPROVED"));
        String id = start("PROCURE_TO_PAY", "Late one"); link(id, "purchaseOrderId", po.get("_id").toString());
        insert("prc_rfqs", new Document("organizationId", workspaceId).append("number", "RFQ-8").append("orderId", po.get("_id").toString()).append("status", "AWARDED"));
        owner(post(F + "/instances/" + id + "/steps/0"), "{\"skip\":true,\"note\":\"direct purchase\"}", 200);
        owner(post(F + "/instances/" + id + "/steps/1"), "{\"skip\":true,\"note\":\"no budget\"}", 200);
        owner(post(F + "/instances/" + id + "/steps/2"), "{}", 200);
        int total = 0; for (int pass = 0; pass < 4 && total == 0; pass++) total += sweeper.run();
        assertThat(total).as("the real process is reached within a few passes even behind 250 unworkable ones").isGreaterThan(0);
    }

    @Test void theSweepFailsClosedForARestrictedProfileAndWhenHrIsSwitchedOff() throws Exception {
        Document po = insert("prc_orders", new Document("organizationId", workspaceId).append("number", "PO-6").append("status", "APPROVED"));
        String pid = po.get("_id").toString();
        String id = start("PROCURE_TO_PAY", "Restricted"); link(id, "purchaseOrderId", pid);
        owner(post(F + "/instances/" + id + "/steps/0"), "{\"skip\":true,\"note\":\"direct purchase\"}", 200);
        insert("prc_budget_ledger", new Document("organizationId", workspaceId).append("orderId", pid).append("type", "RESERVE"));
        doReturn(AccessScope.of(ownerEmail, null, com.prowosma.backend.access.AccessConstants.MODE_ASSIGNED, Set.of(), false, Set.of(), "Limited")).when(visibility).scopeFor(eq(ownerEmail), any());
        assertThat(sweeper.run()).as("a restricted access profile reads none of this").isEqualTo(0);
        reset(visibility);
        assertThat(sweeper.run()).isEqualTo(2);
        // HR switched off for the workspace: HR-based steps are not read in the background
        Document e = insert("hr_employees", new Document("organizationId", workspaceId).append("firstName", "A").append("lastName", "B").append("workEmail", "a@test.com").append("status", "ACTIVE"));
        insert("lms_enrollments", new Document("organizationId", workspaceId).append("employeeId", e.get("_id").toString()).append("courseId", "c").append("status", "PASSED"));
        String h = start("HIRE_TO_RETIRE", "AB"); link(h, "employeeId", e.get("_id").toString());
        for (int i = 0; i < 6; i++) owner(post(F + "/instances/" + h + "/steps/" + i), "{\"skip\":true,\"note\":\"not applicable\"}", 200);
        owner(post(F + "/instances/" + h + "/steps/6"), "{\"skip\":true,\"note\":\"not applicable\"}", 200);
        com.prowosma.backend.model.WorkspaceConfig cfg = configs.findByWorkspaceId(workspaceId).orElseGet(() -> { var n = new com.prowosma.backend.model.WorkspaceConfig(); n.setWorkspaceId(workspaceId); return n; });
        cfg.getFeatureFlags().put("hr", false); configs.save(cfg);
        int off = sweeper.run(); assertThat(off).as("HR is off: " + mongoTemplate.getCollection("fl_instances").find().into(new java.util.ArrayList<>()).stream().map(d -> d.getString("type") + d.get("stages")).collect(java.util.stream.Collectors.joining(" || "))).isEqualTo(0);
        cfg.getFeatureFlags().remove("hr"); configs.save(cfg);
        assertThat(sweeper.run()).as("HR on again: training is ticked").isEqualTo(1);
    }
}
