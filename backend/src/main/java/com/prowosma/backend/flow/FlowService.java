package com.prowosma.backend.flow;

import com.prowosma.backend.devqa.DevQaService;
import com.prowosma.backend.field.FieldService;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.util.*;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Tracks the nine end-to-end business processes as step lists. Each process instance is tied to one anchor (an order number, a deal name, a PO number)
 * and there can be only one instance per process and anchor, so the same business action can't be started twice.
 * Steps are ticked by people, in order, or skipped with a reason. Two links between modules are real and repeat-safe:
 * a shop order can create one field-service delivery, and a development incident can create one bug. Everything else is tracked, not automated:
 * the other steps are done in their own pages (or in modules this product does not have yet) and recorded here.
 */
@Service
public class FlowService {
    private final OpsStore store;
    private final FieldService field;
    private final DevQaService devqa;
    public FlowService(OpsStore store, FieldService field, DevQaService devqa) { this.store = store; this.field = field; this.devqa = devqa; }

    /** step name, then the page where it is done ("" means no page in this product yet). */
    private static final Map<String, String[][]> FLOWS = new LinkedHashMap<>();
    private static String[] s(String name, String page) { return new String[]{name, page}; }
    static {
        FLOWS.put("LEAD_TO_CASH", new String[][]{s("Lead", "/crm"), s("Qualification", "/crm"), s("Sales opportunity", "/crm"), s("Quotation", "/crm"), s("Customer acceptance", ""), s("Contract", ""), s("Project", "/projects"), s("Tasks", "/tasks"), s("Timesheets", ""), s("Invoice", "/invoices"), s("Payment", "/invoices"), s("Reconciliation", ""), s("Accounting", "/accounting"), s("Profitability", "")});
        FLOWS.put("HIRE_TO_RETIRE", new String[][]{s("Hiring request", ""), s("Job posting", ""), s("Candidate", ""), s("Interview", ""), s("Offer", ""), s("Employee onboarding", "/team"), s("Asset assignment", "/assets"), s("Training", ""), s("Attendance", "/attendance"), s("Payroll", ""), s("Performance", ""), s("Promotion", ""), s("Resignation", ""), s("Clearance", "/assets"), s("Final settlement", "")});
        FLOWS.put("PROCURE_TO_PAY", new String[][]{s("Purchase request", "/procurement"), s("Budget verification", "/planning"), s("Approval", "/procurement"), s("Supplier quotation", "/procurement"), s("Purchase order", "/procurement"), s("Goods receipt", "/procurement"), s("Quality inspection", ""), s("Supplier bill", ""), s("Payment authorization", ""), s("Reconciliation", ""), s("Accounting", "/accounting")});
        FLOWS.put("MEETING_TO_EXECUTION", new String[][]{s("Meeting", "/meetings"), s("Recording with consent", "/meetings"), s("Transcript", "/meetings"), s("Summary", "/meetings"), s("Decisions", "/command"), s("Action items", "/tasks"), s("Assignment confirmation", "/tasks"), s("Tasks", "/tasks"), s("Deadlines", "/tasks"), s("Follow-ups", "/tasks"), s("Completion", "/tasks")});
        FLOWS.put("SUPPORT_TO_RESOLUTION", new String[][]{s("Customer issue", ""), s("Ticket", ""), s("Classification", ""), s("Assignment", ""), s("Investigation", ""), s("Development task if required", "/devqa"), s("Fix", "/devqa"), s("Testing", "/devqa"), s("Release", "/devqa"), s("Customer communication", ""), s("Feedback", "/command"), s("Knowledge article", "")});
        FLOWS.put("ORDER_TO_DELIVERY", new String[][]{s("Customer order", "/commerce"), s("Stock verification", "/inventory"), s("Reservation", "/inventory"), s("Picking", "/inventory"), s("Packing", ""), s("Shipment", "/fieldservice"), s("Invoice", "/invoices"), s("Delivery confirmation", "/fieldservice"), s("Payment", "/commerce"), s("Inventory accounting", "/accounting")});
        FLOWS.put("MANUFACTURING", new String[][]{s("Sales demand", ""), s("Material planning", "/manufacturing"), s("Procurement", "/procurement"), s("Production scheduling", "/manufacturing"), s("Material consumption", "/manufacturing"), s("Manufacturing", "/manufacturing"), s("Quality inspection", "/manufacturing"), s("Finished goods", "/inventory"), s("Delivery", "/fieldservice"), s("Cost accounting", "/manufacturing")});
        FLOWS.put("EXPENSE_TO_REIMBURSEMENT", new String[][]{s("Receipt", "/expenses"), s("OCR", ""), s("Expense claim", "/expenses"), s("Policy check", "/expenses"), s("Approval", "/expenses"), s("Payment authorization", ""), s("Reimbursement", ""), s("Accounting", "/accounting")});
        FLOWS.put("GOAL_TO_RESULT", new String[][]{s("Company objective", "/planning"), s("Department objective", "/planning"), s("Team goal", "/planning"), s("Project", "/projects"), s("Tasks", "/tasks"), s("Progress", "/planning"), s("KPI measurement", "/planning"), s("Performance review", "")});
    }

    public List<Map<String, Object>> definitions() {
        List<Map<String, Object>> out = new ArrayList<>(); for (var e : FLOWS.entrySet()) { List<Map<String, Object>> steps = new ArrayList<>(); for (String[] st : e.getValue()) steps.add(Map.of("name", st[0], "page", st[1], "hasPage", !st[1].isEmpty())); out.add(Map.of("type", e.getKey(), "steps", steps, "note", "Steps without a page are done outside this product and ticked here by a person.")); } return out;
    }
    private static String norm(String a) { return a.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " "); }

    public Map<String, Object> start(OpsContext.Ctx c, Map<String, Object> b) {
        String type = oneOf(b, "type", FLOWS.keySet(), null), anchor = text(b, "anchor", 100, true); String id = c.org() + ":" + type + ":" + norm(anchor);
        List<Document> stages = new ArrayList<>(); for (String[] st : FLOWS.get(type)) stages.add(new Document("name", st[0]).append("page", st[1]).append("state", "PENDING"));
        Document d = new Document("_id", id).append("type", type).append("anchor", anchor.trim()).append("title", text(b, "title", 150, false)).append("owner", c.email()).append("status", "ACTIVE").append("stages", stages).append("links", new ArrayList<Document>());
        try { store.insert(c, "fl_instances", d); } catch (DuplicateKeyException e) { throw OpsException.conflict("DUPLICATE_PROCESS", "A " + type.replace('_', ' ').toLowerCase(Locale.ROOT) + " for \"" + anchor.trim() + "\" already exists. Open it instead of starting another.").with("existingId", id); }
        store.audit(c, "flows", "instance", id, "STARTED", type); return OpsStore.view(d);
    }
    public List<Map<String, Object>> list(OpsContext.Ctx c, String type, String status) {
        Criteria cr = null; if (type != null && !type.isBlank()) cr = Criteria.where("type").is(type); if (status != null && !status.isBlank()) cr = (cr == null ? Criteria.where("status") : cr.and("status")).is(status);
        List<Map<String, Object>> out = new ArrayList<>(); for (Document d : store.list(c, "fl_instances", cr, Sort.by(Sort.Direction.DESC, "createdAt"), 500)) { Map<String, Object> v = OpsStore.view(d); long done = 0; for (Object o : (List<?>) d.get("stages")) if (!"PENDING".equals(((Document) o).getString("state"))) done++; v.put("progress", done + "/" + ((List<?>) d.get("stages")).size()); out.add(v); } return out;
    }
    public Map<String, Object> get(OpsContext.Ctx c, String id) { return OpsStore.view(store.get(c, "fl_instances", id, "process")); }

    /** Ticks step `index` as done, or skips it with a reason. Steps go in order: the one before must be done or skipped. */
    public Map<String, Object> step(OpsContext.Ctx c, String id, int index, boolean skip, String note, String link) {
        Document d = store.get(c, "fl_instances", id, "process"); List<?> st = (List<?>) d.get("stages"); if (index < 0 || index >= st.size()) throw OpsException.notFound("step");
        if (!"ACTIVE".equals(d.getString("status"))) throw OpsException.conflict("NOT_ACTIVE", "This process is " + d.getString("status").toLowerCase(Locale.ROOT) + ".");
        if (skip && (note == null || note.trim().length() < 5)) throw OpsException.invalid("REASON_REQUIRED", "Say why the step is skipped (5+ characters).");
        if (link != null && !link.isBlank() && !link.startsWith("https://") && !link.startsWith("/")) throw OpsException.invalid("INVALID_LINK", "A link must be https or a page of this product.");
        Criteria cr = Criteria.where("_id").is(id).and("organizationId").is(c.org()).and("stages." + index + ".state").is("PENDING"); if (index > 0) cr = cr.and("stages." + (index - 1) + ".state").in("DONE", "SKIPPED");
        Update u = new Update().set("stages." + index + ".state", skip ? "SKIPPED" : "DONE").set("stages." + index + ".by", c.email()).set("stages." + index + ".at", new Date()).set("stages." + index + ".note", note == null ? null : note.trim()).set("stages." + index + ".link", link == null || link.isBlank() ? null : link.trim());
        if (store.mongo().updateFirst(Query.query(cr), u, "fl_instances").getModifiedCount() != 1) throw OpsException.conflict("OUT_OF_ORDER", "That step is already done, or the step before it isn't done yet.");
        if (index == st.size() - 1) store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is("ACTIVE")), new Update().set("status", "COMPLETE").set("completedAt", new Date()), "fl_instances");
        store.audit(c, "flows", "instance", id, skip ? "SKIPPED" : "DONE", ((Document) st.get(index)).getString("name")); return get(c, id);
    }
    public Map<String, Object> cancel(OpsContext.Ctx c, String id, String reason) { c.requireManager(); if (reason == null || reason.trim().length() < 5) throw OpsException.invalid("REASON_REQUIRED", "Give a reason."); if (!store.claim(c, "fl_instances", id, List.of("ACTIVE"), new Update().set("status", "CANCELLED").set("cancelReason", reason.trim()).set("cancelledBy", c.email()))) throw OpsException.conflict("NOT_ACTIVE", "Already finished or cancelled."); return get(c, id); }

    private void link(OpsContext.Ctx c, String type, String anchor, String text, String page) {
        String id = c.org() + ":" + type + ":" + norm(anchor); store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org())), new Update().push("links", new Document("text", text).append("page", page).append("at", new Date()).append("by", c.email())), "fl_instances");
    }

    // ───────────── real links between modules ─────────────
    /** One shop order creates at most one delivery. A marker is written first, so a second click or a retry can't make another. */
    public Map<String, Object> orderToDelivery(OpsContext.Ctx c, String orderId, Map<String, Object> b) {
        c.requireManager(); Document o = store.mongo().findOne(Query.query(Criteria.where("_id").is(orderId).and("organizationId").is(c.org())), Document.class, "cm_orders"); if (o == null) throw OpsException.notFound("order");
        if (Set.of("CANCELLED", "REFUNDED").contains(o.getString("status"))) throw OpsException.conflict("ORDER_CLOSED", "That order is " + o.getString("status").toLowerCase(Locale.ROOT) + ".");
        String key = c.org() + ":order-delivery:" + orderId; try { store.mongo().insert(new Document("_id", key).append("organizationId", c.org()).append("kind", "ORDER_DELIVERY").append("source", orderId).append("at", new Date()).append("by", c.email()), "fl_bridges"); }
        catch (DuplicateKeyException e) { Document m = store.mongo().findOne(Query.query(Criteria.where("_id").is(key)), Document.class, "fl_bridges"); throw OpsException.conflict("ALREADY_LINKED", "A delivery was already created for order " + o.getString("number") + (m == null || m.getString("target") == null ? "." : " (" + m.getString("targetNumber") + ").")); }
        try {
            Document cust = o.get("customer", Document.class); Map<String, Object> in = new HashMap<>(); in.put("customerName", cust.getString("name")); in.put("address", cust.getString("address")); in.put("description", "Order " + o.getString("number")); in.put("reference", o.getString("number")); in.put("plannedOn", b.get("plannedOn")); if (b.get("driverEmail") != null) in.put("driverEmail", b.get("driverEmail"));
            Map<String, Object> dl = field.createDelivery(c, in); store.mongo().updateFirst(Query.query(Criteria.where("_id").is(key)), new Update().set("target", dl.get("id")).set("targetNumber", dl.get("number")), "fl_bridges");
            link(c, "ORDER_TO_DELIVERY", o.getString("number"), "Delivery " + dl.get("number") + " created", "/fieldservice"); store.audit(c, "flows", "bridge", key, "ORDER_TO_DELIVERY", o.getString("number") + " -> " + dl.get("number")); return Map.of("delivery", dl, "order", o.getString("number"));
        } catch (RuntimeException e) { store.mongo().remove(Query.query(Criteria.where("_id").is(key)), "fl_bridges"); throw e; }
    }
    /** One development incident can raise at most one bug, in a project the manager chooses. */
    public Map<String, Object> incidentToBug(OpsContext.Ctx c, String incidentId, String projectId) {
        c.requireManager(); Document inc = store.mongo().findOne(Query.query(Criteria.where("_id").is(incidentId).and("organizationId").is(c.org())), Document.class, "dq_incidents"); if (inc == null) throw OpsException.notFound("incident");
        String key = c.org() + ":incident-bug:" + incidentId; try { store.mongo().insert(new Document("_id", key).append("organizationId", c.org()).append("kind", "INCIDENT_BUG").append("source", incidentId).append("at", new Date()).append("by", c.email()), "fl_bridges"); }
        catch (DuplicateKeyException e) { throw OpsException.conflict("ALREADY_LINKED", "A bug was already raised from incident " + inc.getString("number") + "."); }
        try {
            Map<String, Object> in = new HashMap<>(); in.put("projectId", projectId); in.put("type", "BUG"); in.put("title", "Incident " + inc.getString("number") + ": " + inc.getString("title")); in.put("description", inc.getString("summary")); in.put("steps", "See incident " + inc.getString("number") + ": " + inc.getString("title")); in.put("severity", Set.of("SEV1", "SEV2").contains(inc.getString("severity")) ? "CRITICAL" : "MAJOR");
            Map<String, Object> bug = devqa.createIssue(c, in); store.mongo().updateFirst(Query.query(Criteria.where("_id").is(key)), new Update().set("target", bug.get("id")).set("targetNumber", bug.get("key")), "fl_bridges"); store.audit(c, "flows", "bridge", key, "INCIDENT_BUG", inc.getString("number") + " -> " + bug.get("key")); return Map.of("bug", bug);
        } catch (RuntimeException e) { store.mongo().remove(Query.query(Criteria.where("_id").is(key)), "fl_bridges"); throw e; }
    }
    public List<Map<String, Object>> bridges(OpsContext.Ctx c) { c.requireManager(); return OpsStore.views(store.list(c, "fl_bridges", null, Sort.by(Sort.Direction.DESC, "at"), 200)); }

    public List<Map<String, String>> limits() {
        return List.of(
                Map.of("item", "Automatic hand-over between most steps", "note", "Only shop order to delivery and incident to bug move data between modules. Other steps are ticked by a person."),
                Map.of("item", "Recruitment, payroll, performance, tickets, contracts, timesheets", "note", "Recruitment, payroll, performance, the CRM service desk and contract signing exist as modules, but no workflow step reads or writes them: those steps are ticked by a person. Timesheets were not checked."),
                Map.of("item", "Accounting entries", "note", "No step posts to the ledger automatically."),
                Map.of("item", "Duplicate guard", "note", "Covers starting the same process twice and the two links above. It does not detect duplicate records created by hand in other modules."));
    }
}
