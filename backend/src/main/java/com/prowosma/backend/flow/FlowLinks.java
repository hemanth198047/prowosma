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
        TICKET("ticketId", "crm_tickets", "CRM_TICKET"), QUOTE("quoteId", "crm_quotes", "CRM_QUOTE"), CONTRACT("contractId", "crm_contracts", "CRM_CONTRACT");
        final String key, collection, module;
        Kind(String key, String collection, String module) { this.key = key; this.collection = collection; this.module = module; }
    }
    public static final Set<String> REF_KEYS = new LinkedHashSet<>(); static { for (Kind k : Kind.values()) REF_KEYS.add(k.key); }

    public record Result(String state, String detail, String reference) { }   // state: FOUND, NOT_FOUND, NEEDS_REF, NO_ACCESS

    private final MongoTemplate mongo; private final HrContext hr; private final CrmContext crm;
    public FlowLinks(MongoTemplate mongo, HrContext hr, CrmContext crm) { this.mongo = mongo; this.hr = hr; this.crm = crm; }

    // ── who may look ──
    public boolean canSee(Kind k, String org, String email) {
        try {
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
    private Document one(String org, String collection, Criteria extra) { return mongo.findOne(Query.query(Criteria.where("organizationId").is(org).andOperator(extra)), Document.class, collection); }
    private Document byId(String org, Kind k, String id) { return id == null ? null : one(org, k.collection, Criteria.where("_id").is(id)); }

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
            default: return null;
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
            case "HIRE_TO_RETIRE|Job posting": { Document j = one(org, "rec_jobs", Criteria.where("requisitionId").is(id)); return j == null ? notYet("No job has been posted from this requisition", id) : found("Job \"" + j.getString("title") + "\" (" + low(j.getString("status")) + ")", j.getString("_id")); }
            case "HIRE_TO_RETIRE|Candidate": return found("Application at stage " + low(s), id);
            case "HIRE_TO_RETIRE|Interview": { Document i = one(org, "rec_interviews", Criteria.where("applicationId").is(id).and("status").ne("CANCELLED")); return i == null ? notYet("No interview is scheduled for this application", id) : found("Interview \"" + i.getString("round") + "\" (" + low(i.getString("status")) + ")", i.getString("_id")); }
            case "HIRE_TO_RETIRE|Offer": { Document o = one(org, "rec_offers", Criteria.where("applicationId").is(id).and("status").in("ACCEPTED", "CONVERTED")); return o == null ? notYet("No accepted offer for this application", id) : found("Offer " + low(o.getString("status")), o.getString("_id")); }
            case "HIRE_TO_RETIRE|Employee onboarding": return "TERMINATED".equals(s) ? notYet("The employee record is terminated", id) : found("Employee record exists (" + low(s) + ")", id);
            case "HIRE_TO_RETIRE|Payroll": { Document p = one(org, "pay_slips", Criteria.where("employeeId").is(id)); return p == null ? notYet("No payslip has been produced for this employee", id) : found("Payslip for " + p.getString("month"), p.getString("_id")); }
            case "HIRE_TO_RETIRE|Performance": { Document r = one(org, "hr_reviews", Criteria.where("employeeId").is(id).and("status").in("CALIBRATED", "SHARED", "ACKNOWLEDGED")); return r == null ? notYet("No calibrated review for this employee", id) : found("Review " + low(r.getString("status")), r.getString("_id")); }
            case "HIRE_TO_RETIRE|Promotion": { Document p = one(org, "hr_promotions", Criteria.where("employeeId").is(id)); return p == null ? notYet("No promotion or change is recorded for this employee", id) : found("Recorded effective " + p.getString("effectiveDate"), p.getString("_id")); }
            case "HIRE_TO_RETIRE|Final settlement": { Document p = one(org, "pay_settlements", Criteria.where("employeeId").is(id).and("status").ne("APPLYING")); return p == null ? notYet("No completed final settlement for this employee", id) : found("Settlement " + low(p.getString("status")), p.getString("_id")); }
            case "SUPPORT_TO_RESOLUTION|Ticket": return found("Ticket " + d.getString("number") + " (" + low(s) + ")", id);
            case "SUPPORT_TO_RESOLUTION|Classification": return blank(d.getString("category")) ? notYet("The ticket has no category", id) : found("Category " + d.getString("category"), id);
            case "SUPPORT_TO_RESOLUTION|Assignment": return blank(d.getString("ownerEmail")) ? notYet("The ticket has no owner", id) : found("Owned by " + d.getString("ownerEmail"), id);
            case "SUPPORT_TO_RESOLUTION|Customer communication": { boolean reply = false; for (Object o : d.getList("comments", Object.class, List.of())) if (o instanceof Document c && !Boolean.TRUE.equals(c.getBoolean("internal"))) reply = true; return reply ? found("A reply to the customer is on the ticket", id) : notYet("No reply to the customer is on the ticket", id); }
            case "SUPPORT_TO_RESOLUTION|Feedback": return d.get("csatScore") == null ? notYet("The customer hasn't rated this ticket", id) : found("Customer rating " + d.get("csatScore"), id);
            case "LEAD_TO_CASH|Customer acceptance": return "ACCEPTED".equals(s) ? found("Quote " + d.getString("number") + " accepted", id) : notYet("Quote " + d.getString("number") + " is " + low(s), id);
            case "LEAD_TO_CASH|Contract": return "ACTIVE".equals(s) ? found("Contract " + d.getString("number") + " is active", id) : notYet("Contract " + d.getString("number") + " is " + low(s), id);
            default: return null;
        }
    }
    private static Result found(String d, String ref) { return new Result("FOUND", d, ref); }
    private static Result notYet(String d, String ref) { return new Result("NOT_FOUND", d, ref); }
    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static String low(String s) { return s == null ? "unknown" : s.toLowerCase(Locale.ROOT).replace('_', ' '); }
}
