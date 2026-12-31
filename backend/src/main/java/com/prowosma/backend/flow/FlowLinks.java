package com.prowosma.backend.flow;

import com.prowosma.backend.crm.app.CrmContext;
import com.prowosma.backend.crm.core.CrmObject;
import com.prowosma.backend.crm.core.CrmAction;
import com.prowosma.backend.hr.app.HrContext;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Steps of a business process that are tied to a record in another module (FLW-010). A process can carry references to real records
 * (a requisition, an application, an employee, a ticket, a quote, a contract). For each linked step this reads the other module and says
 * whether the record that proves the step exists and is in the right state. It only reads, it never creates or changes anything there,
 * and it reads a module only for someone who may see it: HR for HR administrators, the service desk, quotes and contracts for people
 * whose CRM role can read them. Steps that are not listed here stay ticked by a person.
 */
@Component
public class FlowLinks {
    public enum Kind { REQUISITION("requisitionId", "rec_requisitions", "HR"), APPLICATION("applicationId", "rec_applications", "HR"), EMPLOYEE("employeeId", "hr_employees", "HR"),
        TICKET("ticketId", "crm_tickets", "CRM_TICKET"), QUOTE("quoteId", "crm_quotes", "CRM_QUOTE"), CONTRACT("contractId", "crm_contracts", "CRM_CONTRACT"),
        PURCHASE_ORDER("purchaseOrderId", "prc_orders", "OPS:procurement"), EXPENSE_CLAIM("expenseClaimId", "exp_claims", "OPS:expense"), SALES_ORDER("salesOrderId", "cm_orders", "OPS:commerce"),
        PRODUCTION_ORDER("productionOrderId", "mf_orders", "OPS:manufacturing"), MEETING("meetingId", "meetings", "OPS:flows"), GOAL("goalId", "goals", "OPS:flows"),
        PROJECT("projectId", "projects", "OPS:flows"), INVOICE("invoiceId", "acc_invoices", "OPS:flows");
        final String key, collection, module; public String key() { return key; }
        Kind(String key, String collection, String module) { this.key = key; this.collection = collection; this.module = module; }
    }
    public static final Set<String> REF_KEYS = new LinkedHashSet<>(); static { for (Kind k : Kind.values()) REF_KEYS.add(k.key); }

    public record Result(String state, String detail, String reference) { }   // state: FOUND, NOT_FOUND, NEEDS_REF, NO_ACCESS

    private final MongoTemplate mongo; private final HrContext hr; private final CrmContext crm; private final com.prowosma.backend.ops.OpsContext ops; private final com.prowosma.backend.hr.app.HrFeature hrFeature; private final com.prowosma.backend.service.VisibilityService visibility;
    public FlowLinks(MongoTemplate mongo, HrContext hr, CrmContext crm, com.prowosma.backend.ops.OpsContext ops, com.prowosma.backend.hr.app.HrFeature hrFeature, com.prowosma.backend.service.VisibilityService visibility) { this.mongo = mongo; this.hr = hr; this.crm = crm; this.ops = ops; this.hrFeature = hrFeature; this.visibility = visibility; }

    // ── who may look ──
    /** Set while the background catch-up runs: there is no signed-in request then, so access is worked out from stored roles. HR administrators and module managers only; CRM records are not read in the background. */
    static final ThreadLocal<Boolean> BACKGROUND = new ThreadLocal<>();
    private boolean canSeeInBackground(Kind k, String org, String email) {
        try {
            if (visibility.scopeFor(email, org).isRestricted()) return false;   // a restricted access profile reads none of this (fails closed if the profile can't be worked out)
            if (k.module.startsWith("OPS:")) return ops.isManager(org, email, k.module.substring(4));
            if ("HR".equals(k.module)) return hrFeature.isOn(org) && hr.isAdminEmail(org, email);
            return false;
        } catch (RuntimeException e) { return false; }
    }
    public boolean canSee(Kind k, String org, String email) {
        if (Boolean.TRUE.equals(BACKGROUND.get())) return canSeeInBackground(k, org, email);
        try {
            if (k.module.startsWith("OPS:")) return ops.of(email, k.module.substring(4)).manager();
            switch (k.module) {
                case "HR": return hr.of(email).admin();
                case "CRM_TICKET": return reachesAll(crm.of(email), CrmObject.TICKET);
                case "CRM_QUOTE": return reachesAll(crm.of(email), CrmObject.QUOTE);
                default: return reachesAll(crm.of(email), CrmObject.CONTRACT);
            }
        } catch (RuntimeException noAccess) { return false; }
    }
    /** A reference is looked up by id, so it needs the right to read every record of that kind, not only one's own. */
    private static boolean reachesAll(CrmContext.Ctx c, CrmObject o) { return c.can(o, CrmAction.READ) && c.scope(o, CrmAction.READ) == com.prowosma.backend.crm.core.CrmScope.ALL; }
    private static String orgField(String collection) { return "meetings".equals(collection) ? "workspaceId" : "organizationId"; }
    private Document one(String org, String collection, Criteria extra) { return mongo.findOne(Query.query(Criteria.where(orgField(collection)).is(org).andOperator(extra)), Document.class, collection); }
    private Document byId(String org, Kind k, String id) { return id == null ? null : one(org, k.collection, k.module.startsWith("CRM") ? new Criteria().andOperator(Criteria.where("_id").is(id), Criteria.where("archived").ne(true)) : Criteria.where("_id").is(id)); }
    private static String idOf(Document d) { return d == null || d.get("_id") == null ? null : String.valueOf(d.get("_id")); }

    /** Every reference must name a record of this workspace, and the ones that belong together must agree. Returns the cleaned references. */
    public Map<String, String> validate(String org, String email, Map<String, Object> in) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Kind k : Kind.values()) {
            Object v = in.get(k.key); if (v == null || String.valueOf(v).isBlank()) continue;
            String id = String.valueOf(v).trim();
            if (!canSee(k, org, email)) throw com.prowosma.backend.ops.OpsException.forbidden("You can't link " + k.key.replace("Id", "") + " records: you don't have access to that module.");
            if (byId(org, k, id) == null) throw com.prowosma.backend.ops.OpsException.invalid("BAD_LINK", k.key + " doesn't match a record in this workspace.");
            out.put(k.key, id);
        }
        if (out.containsKey("quoteId") && out.containsKey("contractId") && !out.get("quoteId").equals(String.valueOf(byId(org, Kind.CONTRACT, out.get("contractId")).get("quoteId")))) throw com.prowosma.backend.ops.OpsException.invalid("BAD_LINK", "That contract was not made from that quote.");
        if (out.containsKey("applicationId") && out.containsKey("requisitionId")) {
            Document app = byId(org, Kind.APPLICATION, out.get("applicationId")); Document job = app == null ? null : one(org, "rec_jobs", Criteria.where("_id").is(app.getString("jobId")));
            if (job == null || !out.get("requisitionId").equals(job.getString("requisitionId"))) throw com.prowosma.backend.ops.OpsException.invalid("BAD_LINK", "That application is not for a job opened from that requisition.");
        }
        if (out.containsKey("applicationId") && out.containsKey("employeeId") && one(org, "rec_offers", Criteria.where("applicationId").is(out.get("applicationId")).and("employeeId").is(out.get("employeeId"))) == null)
            throw com.prowosma.backend.ops.OpsException.invalid("BAD_LINK", "That employee was not hired from that application.");
        return out;
    }

    // ── what the other modules can show to this person ──
    public record Option(String id, String label) { }
    /** A short list of records a person may link, for a picker. Only for a kind the person may read. */
    public List<Option> options(String org, String email, Kind k, String q) {
        if (!canSee(k, org, email)) throw com.prowosma.backend.ops.OpsException.forbidden("You don't have access to that module.");
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT); List<Option> out = new ArrayList<>();
        Criteria c = Criteria.where(orgField(k.collection)).is(org); if (k.module.startsWith("CRM")) c = c.and("archived").ne(true);
        for (Document d : mongo.find(Query.query(c).limit(400), Document.class, k.collection)) {
            String label;
            switch (k) {
                case REQUISITION: label = d.getString("title") + " (" + low(d.getString("status")) + ")"; break;
                case EMPLOYEE: label = ((d.getString("firstName") == null ? "" : d.getString("firstName")) + " " + (d.getString("lastName") == null ? "" : d.getString("lastName"))).trim() + (d.getString("employeeNumber") == null ? "" : " (" + d.getString("employeeNumber") + ")"); break;
                case APPLICATION: { Document cand = one(org, "rec_candidates", Criteria.where("_id").is(d.get("candidateId"))); Document job = one(org, "rec_jobs", Criteria.where("_id").is(d.get("jobId")));
                    label = (cand == null ? "Candidate" : ((cand.getString("firstName") == null ? "" : cand.getString("firstName")) + " " + (cand.getString("lastName") == null ? "" : cand.getString("lastName"))).trim()) + " for " + (job == null ? "a job" : job.getString("title")) + " (" + low(d.getString("stage")) + ")"; break; }
                case PURCHASE_ORDER: label = d.getString("number") + " (" + low(d.getString("status")) + ")"; break;
                case PRODUCTION_ORDER: label = d.getString("number") + " (" + low(d.getString("status")) + ")"; break;
                case MEETING: label = d.getString("title") + " (" + low(d.getString("status")) + ")"; break;
                case GOAL: label = d.getString("title") + " (" + low(d.getString("level")) + ", " + d.get("progress") + "%)"; break;
                case SALES_ORDER: label = d.getString("number") + " (" + low(d.getString("status")) + ", " + low(d.getString("paymentStatus")) + ")"; break;
                case EXPENSE_CLAIM: label = d.getString("number") + " " + (d.getString("title") == null ? "" : d.getString("title")) + " (" + low(d.getString("status")) + ")"; break;
                case PROJECT: label = d.getString("name") + " (" + low(d.getString("status")) + ")"; break;
                case INVOICE: label = (d.getString("label") == null ? String.valueOf(d.get("number")) : d.getString("label")) + " " + (d.getString("partyName") == null ? "" : d.getString("partyName")) + " (" + low(d.getString("status")) + ")"; break;
                case TICKET: label = d.getString("number") + " " + d.getString("subject"); break;
                default: label = d.getString("number") + " " + (d.getString("title") == null ? "" : d.getString("title"));
            }
            if (needle.isEmpty() || label.toLowerCase(Locale.ROOT).contains(needle)) out.add(new Option(idOf(d), label.trim()));
            if (out.size() >= 25) break;
        }
        return out;
    }

    // ── the checks ──
    private static String key(String type, String step) { return type + "|" + step; }
    public Kind needed(String type, String step) {
        switch (key(type, step)) {
            case "HIRE_TO_RETIRE|Hiring request": case "HIRE_TO_RETIRE|Job posting": return Kind.REQUISITION;
            case "HIRE_TO_RETIRE|Candidate": case "HIRE_TO_RETIRE|Interview": case "HIRE_TO_RETIRE|Offer": return Kind.APPLICATION;
            case "HIRE_TO_RETIRE|Employee onboarding": case "HIRE_TO_RETIRE|Payroll": case "HIRE_TO_RETIRE|Performance": case "HIRE_TO_RETIRE|Promotion": case "HIRE_TO_RETIRE|Final settlement": return Kind.EMPLOYEE;
            case "SUPPORT_TO_RESOLUTION|Ticket": case "SUPPORT_TO_RESOLUTION|Classification": case "SUPPORT_TO_RESOLUTION|Assignment": case "SUPPORT_TO_RESOLUTION|Customer communication": case "SUPPORT_TO_RESOLUTION|Feedback": return Kind.TICKET;
            case "LEAD_TO_CASH|Customer acceptance": return Kind.QUOTE;
            case "LEAD_TO_CASH|Contract": return Kind.CONTRACT;
            case "PROCURE_TO_PAY|Approval": case "PROCURE_TO_PAY|Purchase order": case "PROCURE_TO_PAY|Goods receipt": case "PROCURE_TO_PAY|Supplier bill": case "PROCURE_TO_PAY|Payment authorization": return Kind.PURCHASE_ORDER;
            case "EXPENSE_TO_REIMBURSEMENT|Receipt": case "EXPENSE_TO_REIMBURSEMENT|Expense claim": case "EXPENSE_TO_REIMBURSEMENT|Approval": case "EXPENSE_TO_REIMBURSEMENT|Reimbursement": case "EXPENSE_TO_REIMBURSEMENT|Accounting": return Kind.EXPENSE_CLAIM;
            case "MANUFACTURING|Production scheduling": case "MANUFACTURING|Material consumption": case "MANUFACTURING|Manufacturing": case "MANUFACTURING|Quality inspection": case "MANUFACTURING|Cost accounting": return Kind.PRODUCTION_ORDER;
            case "MEETING_TO_EXECUTION|Meeting": case "MEETING_TO_EXECUTION|Summary": case "MEETING_TO_EXECUTION|Action items": case "MEETING_TO_EXECUTION|Assignment confirmation": case "MEETING_TO_EXECUTION|Tasks": case "MEETING_TO_EXECUTION|Deadlines": case "MEETING_TO_EXECUTION|Completion": return Kind.MEETING;
            case "GOAL_TO_RESULT|Company objective": case "GOAL_TO_RESULT|Team goal": case "GOAL_TO_RESULT|Progress": case "GOAL_TO_RESULT|KPI measurement": case "GOAL_TO_RESULT|Performance review": return Kind.GOAL;
            case "ORDER_TO_DELIVERY|Customer order": case "ORDER_TO_DELIVERY|Shipment": case "ORDER_TO_DELIVERY|Delivery confirmation": case "ORDER_TO_DELIVERY|Payment": return Kind.SALES_ORDER;
            case "HIRE_TO_RETIRE|Asset assignment": case "HIRE_TO_RETIRE|Training": case "HIRE_TO_RETIRE|Attendance": case "HIRE_TO_RETIRE|Clearance": return Kind.EMPLOYEE;
            case "PROCURE_TO_PAY|Reconciliation": case "PROCURE_TO_PAY|Purchase request": case "PROCURE_TO_PAY|Budget verification": case "PROCURE_TO_PAY|Supplier quotation": case "PROCURE_TO_PAY|Accounting": return Kind.PURCHASE_ORDER;
            case "LEAD_TO_CASH|Project": case "LEAD_TO_CASH|Tasks": case "LEAD_TO_CASH|Timesheets": case "GOAL_TO_RESULT|Project": case "GOAL_TO_RESULT|Tasks": return Kind.PROJECT;
            case "LEAD_TO_CASH|Invoice": case "LEAD_TO_CASH|Payment": case "LEAD_TO_CASH|Reconciliation": case "LEAD_TO_CASH|Accounting": case "ORDER_TO_DELIVERY|Invoice": return Kind.INVOICE;
            case "ORDER_TO_DELIVERY|Stock verification": case "ORDER_TO_DELIVERY|Reservation": case "ORDER_TO_DELIVERY|Picking": case "ORDER_TO_DELIVERY|Packing": return Kind.SALES_ORDER;
            default: return null;
        }
    }
    /** The page where a checked step is done, when there is one. */
    public String pageFor(String type, String step) {
        switch (key(type, step)) {
            case "HIRE_TO_RETIRE|Hiring request": case "HIRE_TO_RETIRE|Job posting": case "HIRE_TO_RETIRE|Candidate": case "HIRE_TO_RETIRE|Offer": return "/hr/recruiting";
            case "HIRE_TO_RETIRE|Interview": return "/hr/interviews";
            case "HIRE_TO_RETIRE|Payroll": case "HIRE_TO_RETIRE|Final settlement": return "/hr/payroll";
            case "HIRE_TO_RETIRE|Performance": return "/hr/performance";
            case "HIRE_TO_RETIRE|Promotion": return "/hr/people";
            case "SUPPORT_TO_RESOLUTION|Ticket": case "SUPPORT_TO_RESOLUTION|Classification": case "SUPPORT_TO_RESOLUTION|Assignment": case "SUPPORT_TO_RESOLUTION|Customer communication": case "SUPPORT_TO_RESOLUTION|Feedback": return "/crm/desk";
            case "LEAD_TO_CASH|Contract": return "/crm/contract-docs";
            case "PROCURE_TO_PAY|Approval": case "PROCURE_TO_PAY|Purchase order": case "PROCURE_TO_PAY|Goods receipt": case "PROCURE_TO_PAY|Supplier bill": case "PROCURE_TO_PAY|Payment authorization": return "/procurement";
            case "EXPENSE_TO_REIMBURSEMENT|Receipt": case "EXPENSE_TO_REIMBURSEMENT|Expense claim": case "EXPENSE_TO_REIMBURSEMENT|Approval": case "EXPENSE_TO_REIMBURSEMENT|Reimbursement": return "/expenses";
            case "EXPENSE_TO_REIMBURSEMENT|Accounting": return "/accounting";
            case "MANUFACTURING|Production scheduling": case "MANUFACTURING|Material consumption": case "MANUFACTURING|Manufacturing": case "MANUFACTURING|Quality inspection": return "/manufacturing";
            case "MANUFACTURING|Cost accounting": return "/accounting";
            case "MEETING_TO_EXECUTION|Meeting": case "MEETING_TO_EXECUTION|Summary": case "MEETING_TO_EXECUTION|Action items": case "MEETING_TO_EXECUTION|Assignment confirmation": return "/meetings";
            case "MEETING_TO_EXECUTION|Tasks": case "MEETING_TO_EXECUTION|Deadlines": case "MEETING_TO_EXECUTION|Completion": return "/tasks";
            case "GOAL_TO_RESULT|Company objective": case "GOAL_TO_RESULT|Team goal": case "GOAL_TO_RESULT|Progress": case "GOAL_TO_RESULT|KPI measurement": return "/planning";
            case "ORDER_TO_DELIVERY|Customer order": case "ORDER_TO_DELIVERY|Payment": return "/commerce";
            case "ORDER_TO_DELIVERY|Shipment": case "ORDER_TO_DELIVERY|Delivery confirmation": return "/fieldservice";
            case "HIRE_TO_RETIRE|Asset assignment": case "HIRE_TO_RETIRE|Clearance": return "/assets";
            case "HIRE_TO_RETIRE|Training": return "/hr/learning";
            case "HIRE_TO_RETIRE|Attendance": return "/attendance";
            case "PROCURE_TO_PAY|Purchase request": case "PROCURE_TO_PAY|Budget verification": case "PROCURE_TO_PAY|Supplier quotation": return "/procurement";
            case "PROCURE_TO_PAY|Accounting": return "/accounting";
            case "ORDER_TO_DELIVERY|Stock verification": case "ORDER_TO_DELIVERY|Reservation": case "ORDER_TO_DELIVERY|Picking": case "ORDER_TO_DELIVERY|Packing": return "/inventory";
            case "LEAD_TO_CASH|Project": case "GOAL_TO_RESULT|Project": return "/projects";
            case "LEAD_TO_CASH|Tasks": case "GOAL_TO_RESULT|Tasks": case "LEAD_TO_CASH|Timesheets": return "/tasks";
            case "LEAD_TO_CASH|Invoice": case "LEAD_TO_CASH|Payment": case "ORDER_TO_DELIVERY|Invoice": case "LEAD_TO_CASH|Reconciliation": case "LEAD_TO_CASH|Accounting": case "PROCURE_TO_PAY|Reconciliation": return "/accounting";
            default: return "";
        }
    }
    public boolean linked(String type, String step) { return needed(type, step) != null; }

    public Result check(String org, String email, String type, String step, Map<String, String> refs) {
        Kind need = needed(type, step); if (need == null) return null;
        String id = refs == null ? null : refs.get(need.key);
        if (id == null) return new Result("NEEDS_REF", "Link the " + need.key.replace("Id", "") + " to check this step.", null);
        if (!canSee(need, org, email)) return new Result("NO_ACCESS", "You don't have access to the module this step is checked in.", null);
        Document d = byId(org, need, id); if (d == null) return new Result("NOT_FOUND", "The linked " + need.key.replace("Id", "") + " no longer exists.", id);
        String s = d.getString("status");
        switch (key(type, step)) {
            case "HIRE_TO_RETIRE|Hiring request": return "APPROVED".equals(s) ? found("Requisition approved", id) : notYet("The requisition is " + low(s) + ", not approved", id);
            case "HIRE_TO_RETIRE|Job posting": { Document j = one(org, "rec_jobs", Criteria.where("requisitionId").is(id)); return j == null ? notYet("No job has been posted from this requisition", id) : found("Job \"" + j.getString("title") + "\" (" + low(j.getString("status")) + ")", idOf(j)); }
            case "HIRE_TO_RETIRE|Candidate": return found("Application at stage " + low(d.getString("stage")), id);
            case "HIRE_TO_RETIRE|Interview": { Document i = one(org, "rec_interviews", Criteria.where("applicationId").is(id).and("status").ne("CANCELLED")); return i == null ? notYet("No interview is scheduled for this application", id) : found("Interview \"" + i.getString("round") + "\" (" + low(i.getString("status")) + ")", idOf(i)); }
            case "HIRE_TO_RETIRE|Offer": { Document o = one(org, "rec_offers", Criteria.where("applicationId").is(id).and("status").in("ACCEPTED", "CONVERTED")); return o == null ? notYet("No accepted offer for this application", id) : found("Offer " + low(o.getString("status")), idOf(o)); }
            case "HIRE_TO_RETIRE|Employee onboarding": return "TERMINATED".equals(s) ? notYet("The employee record is terminated", id) : found("Employee record exists (" + low(s) + ")", id);
            case "HIRE_TO_RETIRE|Payroll": {
                for (Document p : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("employeeId").is(id)), Document.class, "pay_slips")) {
                    Document run = one(org, "pay_runs", Criteria.where("_id").is(p.get("runId")).and("status").in("APPROVED", "POSTED"));
                    if (run != null) return found("Payslip for " + p.getString("month") + " in an " + low(run.getString("status")) + " run", idOf(p));
                }
                return notYet("No payslip in an approved or posted payroll run for this employee", id); }
            case "HIRE_TO_RETIRE|Performance": { Document r = one(org, "hr_reviews", Criteria.where("employeeId").is(id).and("status").in("CALIBRATED", "SHARED", "ACKNOWLEDGED")); return r == null ? notYet("No calibrated review for this employee", id) : found("Review " + low(r.getString("status")), idOf(r)); }
            case "HIRE_TO_RETIRE|Promotion": { Document p = one(org, "hr_promotions", Criteria.where("employeeId").is(id).and("kind").is("PROMOTION")); return p == null ? notYet("No promotion is recorded for this employee", id) : found("Promotion effective " + p.getString("effectiveDate"), idOf(p)); }
            case "HIRE_TO_RETIRE|Final settlement": { Document p = one(org, "pay_settlements", Criteria.where("employeeId").is(id).and("status").is("APPLIED")); return p == null ? notYet("No applied final settlement for this employee", id) : found("Settlement applied for " + p.getString("targetMonth"), idOf(p)); }
            case "SUPPORT_TO_RESOLUTION|Ticket": return found("Ticket " + d.getString("number") + " (" + low(s) + ")", id);
            case "SUPPORT_TO_RESOLUTION|Classification": return blank(d.getString("category")) ? notYet("The ticket has no category", id) : found("Category " + d.getString("category"), id);
            case "SUPPORT_TO_RESOLUTION|Assignment": return blank(d.getString("ownerEmail")) ? notYet("The ticket has no owner", id) : found("Owned by " + d.getString("ownerEmail"), id);
            case "SUPPORT_TO_RESOLUTION|Customer communication": return d.get("firstResponseAt") != null ? found("The first reply to the customer was sent", id) : notYet("No reply to the customer is on the ticket", id);
            case "SUPPORT_TO_RESOLUTION|Feedback": return d.get("csatScore") == null ? notYet("The customer hasn't rated this ticket", id) : found("Customer rating " + d.get("csatScore"), id);
            case "LEAD_TO_CASH|Customer acceptance": return "ACCEPTED".equals(s) ? found("Quote " + d.getString("number") + " accepted", id) : notYet("Quote " + d.getString("number") + " is " + low(s), id);
            case "LEAD_TO_CASH|Contract": {
                if (!"ACTIVE".equals(s)) return notYet("Contract " + d.getString("number") + " is " + low(s), id);
                Document doc = one(org, "crm_contract_docs", Criteria.where("contractId").is(id).and("status").is("SIGNED"));
                return found("Contract " + d.getString("number") + " is active" + (doc != null ? "; signed document " + doc.getString("number") : "; no signed contract document is linked, so signing is not checked"), id); }
            case "PROCURE_TO_PAY|Approval": case "PROCURE_TO_PAY|Purchase order": return Set.of("APPROVED", "PARTIALLY_RECEIVED", "RECEIVED").contains(s) ? found("Order " + d.getString("number") + " is approved" + (blank(d.getString("approvedBy")) ? "" : " by " + d.getString("approvedBy")), id) : notYet("Order " + d.getString("number") + " is " + low(s) + ", not approved", id);
            case "PROCURE_TO_PAY|Goods receipt": return "RECEIVED".equals(s) ? found("Order " + d.getString("number") + " is fully received", id) : notYet("Order " + d.getString("number") + " is " + low(s) + (("PARTIALLY_RECEIVED".equals(s)) ? ": only part of it has been received" : ""), id);
            case "PROCURE_TO_PAY|Supplier bill": { Document r = one(org, "prc_receipts", Criteria.where("orderId").is(id).and("billId").ne(null)); return r == null ? notYet("No supplier bill is recorded against a receipt of order " + d.getString("number"), id) : found("Supplier bill recorded against a receipt of order " + d.getString("number"), id); }
            case "PROCURE_TO_PAY|Payment authorization": { Document p = one(org, "prc_payments", Criteria.where("orderId").is(id)); return p == null ? notYet("No payment has been recorded for order " + d.getString("number"), id) : found("Payment " + p.getString("amount") + " recorded by " + p.getString("by") + (Boolean.TRUE.equals(p.getBoolean("overridden")) ? " with a manager override" : "") + "; recorded in the books only, no money is sent from here", id); }
            case "ORDER_TO_DELIVERY|Customer order": return Set.of("CANCELLED", "REFUNDED").contains(s) ? notYet("Order " + d.getString("number") + " is " + low(s), id) : found("Order " + d.getString("number") + " is " + low(s), id);
            case "ORDER_TO_DELIVERY|Shipment": return "FULFILLED".equals(s) ? found("Order " + d.getString("number") + " fulfilled" + (blank(d.getString("trackingNumber")) ? "" : ", tracking " + d.getString("trackingNumber")), id) : notYet("Order " + d.getString("number") + " is " + low(s) + ", not fulfilled", id);
            case "ORDER_TO_DELIVERY|Delivery confirmation": { Document dl = one(org, "fs_deliveries", Criteria.where("reference").is(d.getString("number")).and("status").is("DELIVERED")); return dl == null ? notYet("No delivery for order " + d.getString("number") + " is marked delivered", id) : found("Delivery " + dl.getString("number") + " delivered, received by " + dl.getString("receivedBy"), id); }
            case "ORDER_TO_DELIVERY|Payment": return "PAID".equals(d.getString("paymentStatus")) ? found("Order " + d.getString("number") + " is paid in full", id) : notYet("Order " + d.getString("number") + " payment is " + low(d.getString("paymentStatus")), id);
            case "MANUFACTURING|Production scheduling": { boolean any = false; for (Document w : docsOf(d.get("workOrders"))) if (w.get("scheduledStart") != null) any = true; return any ? found("At least one operation of " + d.getString("number") + " is scheduled", id) : notYet("No operation of " + d.getString("number") + " is scheduled", id); }
            case "MANUFACTURING|Material consumption": { java.math.BigDecimal used = java.math.BigDecimal.ZERO; for (Document cm : docsOf(d.get("components"))) used = used.add(dec(cm.get("consumed"))); return used.signum() > 0 ? found("Material has been issued to " + d.getString("number") + " (total quantity " + used.stripTrailingZeros().toPlainString() + ")", id) : notYet("No material has been issued to " + d.getString("number"), id); }
            case "MANUFACTURING|Manufacturing": return "DONE".equals(s) ? found("Production order " + d.getString("number") + " is done", id) : notYet("Production order " + d.getString("number") + " is " + low(s), id);
            case "MANUFACTURING|Quality inspection": { long pass = mongo.count(Query.query(Criteria.where("organizationId").is(org).and("orderId").is(id).and("result").is("PASS")), "mf_inspections"); long fail = mongo.count(Query.query(Criteria.where("organizationId").is(org).and("orderId").is(id).and("result").is("FAIL")), "mf_inspections"); return pass > 0 ? found(pass + " passed check(s)" + (fail > 0 ? " and " + fail + " failed check(s) with a recorded disposition" : ""), id) : notYet(fail > 0 ? "Only failed checks are recorded for " + d.getString("number") : "No quality check is recorded for " + d.getString("number"), id); }
            case "MANUFACTURING|Cost accounting": return d.get("postedEntryId") != null ? found("Order " + d.getString("number") + " was posted to accounting (" + d.getString("postedEntryLabel") + ")", id) : notYet("Order " + d.getString("number") + " has not been posted to accounting", id);
            case "MEETING_TO_EXECUTION|Meeting": return "CANCELLED".equals(s) ? notYet("The meeting was cancelled", id) : found("Meeting \"" + d.getString("title") + "\" is " + low(s), id);
            case "MEETING_TO_EXECUTION|Summary": return blank(d.getString("summary")) ? notYet("The meeting has no summary", id) : found("The meeting has a summary", id);
            case "MEETING_TO_EXECUTION|Action items": { int n = docsOf(d.get("actionItems")).size(); return n == 0 ? notYet("The meeting has no action items", id) : found(n + " action item(s) recorded", id); }
            case "MEETING_TO_EXECUTION|Assignment confirmation": { List<Document> a = docsOf(d.get("actionItems")); long un = a.stream().filter(x -> blank(x.getString("assignee"))).count(); return a.isEmpty() ? notYet("The meeting has no action items", id) : un > 0 ? notYet(un + " of " + a.size() + " action item(s) have no assignee", id) : found("All " + a.size() + " action item(s) have an assignee", id); }
            case "MEETING_TO_EXECUTION|Tasks": { List<Document> a = docsOf(d.get("actionItems")); long missing = a.stream().filter(x -> blank(x.getString("taskId")) || mongo.count(Query.query(Criteria.where("_id").is(x.getString("taskId")).and("organizationId").is(org)), "tasks") == 0).count(); return a.isEmpty() ? notYet("The meeting has no action items", id) : missing > 0 ? notYet(missing + " of " + a.size() + " action item(s) have no task", id) : found("All " + a.size() + " action item(s) became tasks", id); }
            case "MEETING_TO_EXECUTION|Deadlines": { List<Document> a = docsOf(d.get("actionItems")); long none = a.stream().filter(x -> blank(x.getString("dueDate"))).count(); return a.isEmpty() ? notYet("The meeting has no action items", id) : none > 0 ? notYet(none + " of " + a.size() + " action item(s) have no due date", id) : found("All " + a.size() + " action item(s) have a due date", id); }
            case "MEETING_TO_EXECUTION|Completion": { List<Document> a = docsOf(d.get("actionItems")); long open = a.stream().filter(x -> !Boolean.TRUE.equals(x.getBoolean("done")) && (blank(x.getString("taskId")) || mongo.count(Query.query(Criteria.where("_id").is(x.getString("taskId")).and("organizationId").is(org).and("status").is("DONE")), "tasks") == 0)).count(); return a.isEmpty() ? notYet("The meeting has no action items", id) : open > 0 ? notYet(open + " of " + a.size() + " action item(s) are not finished", id) : found("All " + a.size() + " action item(s) are finished", id); }
            case "GOAL_TO_RESULT|Company objective": return "COMPANY".equals(d.getString("level")) ? found("Company goal \"" + d.getString("title") + "\" exists (" + low(s) + ")", id) : notYet("The linked goal is a " + low(d.getString("level")) + " goal, not a company goal", id);
            case "GOAL_TO_RESULT|Team goal": { Document ch = one(org, "goals", Criteria.where("parentGoalId").is(id).and("level").is("TEAM")); return ch == null ? notYet("No team goal sits under this goal", id) : found("Team goal \"" + ch.getString("title") + "\" sits under this goal", idOf(ch)); }
            case "GOAL_TO_RESULT|Progress": { int checkIns = docsOf(d.get("checkIns")).size(); Object pr = d.get("progress"); int p = pr instanceof Number nn ? nn.intValue() : 0; return checkIns > 0 || p > 0 ? found("Progress " + p + "% with " + checkIns + " check-in(s)", id) : notYet("No progress or check-in is recorded on this goal", id); }
            case "GOAL_TO_RESULT|KPI measurement": { List<Document> k = docsOf(d.get("keyResults")); return k.isEmpty() ? notYet("This goal has no key results to measure", id) : found(k.size() + " key result(s) measured, " + k.stream().filter(x -> "ACHIEVED".equals(x.getString("status"))).count() + " achieved", id); }
            case "GOAL_TO_RESULT|Performance review": { Document r = one(org, "hr_reviews", Criteria.where("goalIds").is(id)); return r == null ? notYet("No performance review links this goal", id) : found("A performance review links this goal (" + low(r.getString("status")) + ")", idOf(r)); }
            case "EXPENSE_TO_REIMBURSEMENT|Receipt": { boolean any = false; if (d.get("lines") instanceof List<?> ls) for (Object o : ls) if (o instanceof Document l && !blank(l.getString("receiptRef"))) any = true; return any ? found("At least one line of claim " + d.getString("number") + " has a receipt reference", id) : notYet("No line of claim " + d.getString("number") + " has a receipt reference", id); }
            case "EXPENSE_TO_REIMBURSEMENT|Expense claim": return Set.of("DRAFT", "CANCELLED").contains(s) ? notYet("Claim " + d.getString("number") + " is " + low(s) + ", not submitted", id) : found("Claim " + d.getString("number") + " is " + low(s), id);
            case "EXPENSE_TO_REIMBURSEMENT|Approval": return Set.of("APPROVED", "PAID").contains(s) ? found("Claim " + d.getString("number") + " is approved", id) : notYet("Claim " + d.getString("number") + " is " + low(s) + ", not fully approved", id);
            case "EXPENSE_TO_REIMBURSEMENT|Reimbursement": return "PAID".equals(s) ? found("Claim " + d.getString("number") + " is paid" + (blank(d.getString("paymentRef")) ? "" : ", payment reference " + d.getString("paymentRef")), id) : notYet("Claim " + d.getString("number") + " is " + low(s) + ", not paid", id);
            case "EXPENSE_TO_REIMBURSEMENT|Accounting": return d.get("postedDate") != null ? found("Claim " + d.getString("number") + " was posted to accounting", id) : notYet("Claim " + d.getString("number") + " has not been posted to accounting", id);
            case "PROCURE_TO_PAY|Purchase request": { Document rq = one(org, "prc_requisitions", Criteria.where("orderId").is(id)); return rq == null ? notYet("No purchase request led to order " + d.getString("number") + ". Orders made directly have none: skip this step with a reason.", id) : found("Request " + rq.getString("number") + " was turned into this order", idOf(rq)); }
            case "PROCURE_TO_PAY|Budget verification": {
                if ("CANCELLED".equals(s)) return notYet("Order " + d.getString("number") + " is cancelled", id);
                Document held = one(org, "prc_budget_ledger", Criteria.where("orderId").is(id).and("type").is("RESERVE"));
                return held == null ? notYet("No budget was reserved for order " + d.getString("number") + ". Where no budget applies, a person can skip this step with a reason.", id)
                        : found("Budget was reserved for order " + d.getString("number") + (Boolean.TRUE.equals(held.getBoolean("override")) ? " with a budget override" : ""), idOf(held)); }
            case "PROCURE_TO_PAY|Supplier quotation": { Document q = one(org, "prc_rfqs", Criteria.where("orderId").is(id).and("status").is("AWARDED")); return q == null ? notYet("No quotation request was awarded into order " + d.getString("number"), id) : found("Request " + q.getString("number") + " awarded and turned into this order", idOf(q)); }
            case "PROCURE_TO_PAY|Accounting": {
                List<Document> rs = mongo.find(Query.query(Criteria.where("organizationId").is(org).and("orderId").is(id)), Document.class, "prc_receipts");
                if (rs.isEmpty()) return notYet("Nothing has been received on order " + d.getString("number") + " yet", id);
                String lastBill = null;
                for (Document r : rs) {
                    if (blank(r.getString("billId"))) return notYet("A receipt on order " + d.getString("number") + " has no supplier bill yet", id);
                    Document bill = one(org, "acc_bills", Criteria.where("_id").is(r.getString("billId")));
                    if (bill == null || bill.get("entryId") == null || "VOID".equals(bill.getString("status"))) return notYet("A supplier bill for order " + d.getString("number") + " is not posted in accounting (draft, voided or missing)", id);
                    lastBill = idOf(bill);
                }
                return found("Every receipt on order " + d.getString("number") + " has a supplier bill posted in accounting", lastBill); }
            case "ORDER_TO_DELIVERY|Stock verification": case "ORDER_TO_DELIVERY|Reservation": {
                if (Set.of("CANCELLED", "REFUNDED").contains(s)) return notYet("Order " + d.getString("number") + " is " + low(s), id);
                boolean tracked = !blank(d.getString("warehouseId")) && docsOf(d.get("lines")).stream().anyMatch(l -> !blank(l.getString("itemId")));
                return tracked ? found("Stock was reserved for order " + d.getString("number") + " when it was placed (an order is refused when stock is short)", id) : notYet("Order " + d.getString("number") + " has no stock-tracked lines or no warehouse, so no stock was reserved. Skip this step with a reason.", id); }
            case "ORDER_TO_DELIVERY|Picking": case "ORDER_TO_DELIVERY|Packing": {
                Set<String> ok = "Picking".equals(step) ? Set.of("PICKED", "PACKED", "DISPATCHING", "DISPATCHED") : Set.of("PACKED", "DISPATCHING", "DISPATCHED");
                List<Document> lists = mongo.find(Query.query(Criteria.where("organizationId").is(org).and("reference").is(d.getString("number")).and("status").ne("CANCELLED")), Document.class, "inv_picks");
                if (lists.isEmpty()) return notYet("No pick list carries the reference " + d.getString("number") + ". Pick lists are matched by that reference.", id);
                for (Document pk : lists) if (!ok.contains(pk.getString("status"))) return notYet("Pick list " + pk.getString("number") + " is " + low(pk.getString("status")) + ", not far enough yet (every list with this reference must be)", idOf(pk));
                return found(lists.size() + " pick list(s) with this reference, all " + ("Picking".equals(step) ? "picked" : "packed") + " or further. The lists' lines are not compared with the order's lines.", idOf(lists.get(0))); }
            case "HIRE_TO_RETIRE|Asset assignment": { String mail = d.getString("workEmail");
                long n = blank(mail) ? 0 : mongo.count(Query.query(Criteria.where("organizationId").is(org).and("to").is(mail.trim().toLowerCase(Locale.ROOT)).and("kind").is("OUT")), "ast_assignments");
                long hrIssued = mongo.count(Query.query(Criteria.where("organizationId").is(org).and("log").elemMatch(Criteria.where("employeeId").is(id).and("action").is("ISSUED"))), "hr_assets");
                return n + hrIssued == 0 ? notYet("No asset has been issued to this employee (the asset register is matched by work e-mail, the HR asset list by employee)", id) : found((n + hrIssued) + " asset issue(s) recorded for this employee", id); }
            case "HIRE_TO_RETIRE|Training": { Document e = one(org, "lms_enrollments", Criteria.where("employeeId").is(id).and("status").is("PASSED")); if (e != null) return found("Course passed" + (blank(e.getString("certificateNo")) ? "" : ", certificate " + e.getString("certificateNo")), idOf(e));
                long any = mongo.count(Query.query(Criteria.where("organizationId").is(org).and("employeeId").is(id)), "lms_enrollments"); return notYet(any == 0 ? "The employee is not enrolled in any course" : "Enrolled in " + any + " course(s), none passed yet", id); }
            case "HIRE_TO_RETIRE|Attendance": { String mail = d.getString("workEmail");
                long a = mongo.count(Query.query(Criteria.where("organizationId").is(org).and("employeeId").is(id).and("workedMinutes").gt(0)), "hr_attendance");
                long b = blank(mail) ? 0 : mongo.count(Query.query(Criteria.where("organizationId").is(org).and("email").is(mail.trim().toLowerCase(Locale.ROOT)).and("workedMinutes").gt(0)), "attendance_logs");
                return a + b == 0 ? notYet("No attendance with worked time is recorded for this employee", id) : found((a + b) + " day(s) of attendance recorded", id); }
            case "LEAD_TO_CASH|Project": case "GOAL_TO_RESULT|Project": return Boolean.TRUE.equals(d.getBoolean("archived")) ? notYet("Project \"" + d.getString("name") + "\" is archived", id) : found("Project \"" + d.getString("name") + "\" exists (" + low(s) + ")", id);
            case "LEAD_TO_CASH|Tasks": case "GOAL_TO_RESULT|Tasks": { long n = mongo.count(Query.query(Criteria.where("organizationId").is(org).and("projectId").is(id)), "tasks"); return n == 0 ? notYet("The project has no tasks", id) : found(n + " task(s) in the project", id); }
            case "LEAD_TO_CASH|Timesheets": { long n = mongo.count(Query.query(Criteria.where("organizationId").is(org).and("projectId").is(id).and("timeLogs.0").exists(true)), "tasks"); return n == 0 ? notYet("No time has been logged on this project's tasks", id) : found("Time is logged on " + n + " task(s) of the project", id); }
            case "LEAD_TO_CASH|Invoice": case "ORDER_TO_DELIVERY|Invoice": return d.get("entryId") != null && !"VOID".equals(s) ? found("Invoice " + invoiceLabel(d) + " is issued (" + low(s) + ")", id) : notYet("Invoice " + invoiceLabel(d) + " is " + low(s) + (d.get("entryId") == null ? ", not issued" : ""), id);
            case "LEAD_TO_CASH|Payment": { long total = d.get("totalMinor") instanceof Number t ? t.longValue() : 0, paid = d.get("paidMinor") instanceof Number pm ? pm.longValue() : 0; return total > 0 && paid >= total && !"VOID".equals(s) ? found("Invoice " + invoiceLabel(d) + " is paid in full", id) : notYet("Invoice " + invoiceLabel(d) + " is " + (paid == 0 ? "unpaid" : "only part paid"), id); }
            case "LEAD_TO_CASH|Accounting": {
                if (d.get("entryId") == null || "VOID".equals(s)) return notYet("Invoice " + invoiceLabel(d) + " is not posted in accounting", id);
                List<Document> rc = mongo.find(Query.query(Criteria.where("organizationId").is(org).and("invoiceId").is(id)), Document.class, "acc_receipts");
                if (rc.isEmpty()) return notYet("No payment has been recorded against invoice " + invoiceLabel(d), id);
                for (Document r : rc) if (r.get("entryId") == null) return notYet("A payment on invoice " + invoiceLabel(d) + " is not posted in accounting", id);
                return found("The invoice and all " + rc.size() + " payment(s) on it are posted in accounting", id); }
            case "LEAD_TO_CASH|Reconciliation": {
                List<Document> rc = mongo.find(Query.query(Criteria.where("organizationId").is(org).and("invoiceId").is(id)), Document.class, "acc_receipts");
                if (rc.isEmpty()) return notYet("No payment has been recorded against invoice " + invoiceLabel(d), id);
                for (Document r : rc) if (!reconciled(org, r.getString("entryId"))) return notYet("A payment on invoice " + invoiceLabel(d) + " is not in a completed bank reconciliation yet", id);
                return found("All " + rc.size() + " payment(s) on invoice " + invoiceLabel(d) + " are in completed bank reconciliations", id); }
            case "PROCURE_TO_PAY|Reconciliation": {
                List<String> bills = new ArrayList<>(); for (Document r : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("orderId").is(id).and("billId").ne(null)), Document.class, "prc_receipts")) if (!bills.contains(r.getString("billId"))) bills.add(r.getString("billId"));
                if (bills.isEmpty()) return notYet("No supplier bill exists for order " + d.getString("number"), id);
                List<Document> pays = mongo.find(Query.query(Criteria.where("organizationId").is(org).and("billId").in(bills)), Document.class, "acc_payments");
                if (pays.isEmpty()) return notYet("No payment has been recorded in accounting against the bill(s) of order " + d.getString("number"), id);
                for (Document pm : pays) if (!reconciled(org, pm.getString("entryId"))) return notYet("A payment for order " + d.getString("number") + " is not in a completed bank reconciliation yet", id);
                return found("All " + pays.size() + " payment(s) for order " + d.getString("number") + " are in completed bank reconciliations", id); }
            case "HIRE_TO_RETIRE|Clearance": {
                if (blank(d.getString("exitDate"))) return notYet("No exit is recorded for this employee, so there is nothing to clear", id);
                List<Document> lists = mongo.find(Query.query(Criteria.where("organizationId").is(org).and("employeeId").is(id).and("kind").is("OFFBOARDING").and("cancelled").ne(true)), Document.class, "hr_checklists");
                if (lists.isEmpty()) return notYet("No exit checklist exists for this employee. Start one in HR, or tick this step by hand.", id);
                for (Document l : lists) if (mongo.exists(Query.query(Criteria.where("organizationId").is(org).and("checklistId").is(idOf(l)).and("done").ne(true)), "hr_checklist_tasks")) return notYet("The exit checklist \"" + l.getString("name") + "\" still has open tasks", idOf(l));
                String mail = d.getString("workEmail");
                long open = blank(mail) ? 0 : mongo.count(Query.query(Criteria.where("organizationId").is(org).and("to").is(mail.trim().toLowerCase(Locale.ROOT)).and("open").is(true)), "ast_assignments");
                long held = mongo.count(Query.query(Criteria.where("organizationId").is(org).and("holderEmployeeId").is(id).and("status").ne("AVAILABLE")), "hr_assets");
                return open + held > 0 ? notYet((open + held) + " asset(s) are still with this employee", id) : found("The exit checklist is complete and no asset is still with the employee", idOf(lists.get(0))); }
            default: return null;
        }
    }
    private static String invoiceLabel(Document d) { return d.getString("label") != null ? d.getString("label") : "#" + d.get("number"); }
    /** True when this journal entry is one of the lines of a completed (not undone) bank reconciliation. */
    private boolean reconciled(String org, String entryId) {
        return entryId != null && mongo.exists(Query.query(Criteria.where("organizationId").is(org).and("status").is("COMPLETED").and("items").elemMatch(Criteria.where("entryId").is(entryId))), "acc_reconciliations");
    }
    private static Result found(String d, String ref) { return new Result("FOUND", d, ref); }
    private static Result notYet(String d, String ref) { return new Result("NOT_FOUND", d, ref); }
    @SuppressWarnings("unchecked") private static List<Document> docsOf(Object o) { List<Document> out = new ArrayList<>(); if (o instanceof List<?> l) for (Object x : l) if (x instanceof Document d) out.add(d); return out; }
    private static java.math.BigDecimal dec(Object o) { if (o instanceof org.bson.types.Decimal128 d) return d.bigDecimalValue(); if (o instanceof Number n) return java.math.BigDecimal.valueOf(n.doubleValue()); return java.math.BigDecimal.ZERO; }
    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static String low(String s) { return s == null ? "unknown" : s.toLowerCase(Locale.ROOT).replace('_', ' '); }
}
