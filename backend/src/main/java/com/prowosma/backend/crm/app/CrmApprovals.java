package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Decisions on approvals that rules asked for. Only the person whose turn it is can decide, an administrator can cancel but never decide for someone,
 * and once the last approver says yes the actions that waited run once. A decision is taken with a conditional write, so two clicks cannot decide twice.
 */
@Service
public class CrmApprovals {
    private final CrmStore store;
    private final CrmAutomation automation;
    private final CrmAudit audit;

    public CrmApprovals(CrmStore store, CrmAutomation automation, CrmAudit audit) { this.store = store; this.automation = automation; this.audit = audit; }

    /** {@code mine}: only those waiting for the caller. Administrators see every approval; everyone else sees those they are an approver on. */
    public List<CrmApprovalRequest> list(CrmContext.Ctx ctx, boolean mine) {
        List<CrmApprovalRequest> all = store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org())).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), CrmApprovalRequest.class);
        String me = CrmNormalize.email(ctx.email());
        boolean admin = ctx.can(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        List<CrmApprovalRequest> out = new ArrayList<>();
        for (CrmApprovalRequest r : all) {
            boolean involved = r.getSteps().stream().anyMatch(s -> me != null && me.equalsIgnoreCase(s.getApproverEmail()));
            boolean myTurn = "PENDING".equals(r.getStatus()) && r.getCurrentStep() < r.getSteps().size() && me != null && me.equalsIgnoreCase(r.getSteps().get(r.getCurrentStep()).getApproverEmail());
            if (mine ? myTurn : (admin || involved)) { r.setRecordName(nameOf(r.getFacts())); out.add(r); }
        }
        return out;
    }

    static String nameOf(java.util.Map<String, Object> f) {
        if (f == null) return null;
        for (String k : new String[]{"displayName", "name", "title", "subject", "companyName", "company"}) if (f.get(k) instanceof String t && !t.isBlank()) return t.length() > 120 ? t.substring(0, 120) : t.trim();
        String first = f.get("firstName") instanceof String a ? a : "", last = f.get("lastName") instanceof String z ? z : "";
        String both = (first + " " + last).trim();
        return both.isEmpty() ? null : both;
    }

    public CrmApprovalRequest decide(CrmContext.Ctx ctx, String id, String decision, String comment) {
        if (!"APPROVE".equals(decision) && !"REJECT".equals(decision)) throw CrmException.invalid("Choose approve or reject.");
        if (comment != null && comment.length() > 500) throw CrmException.invalid("A comment can be up to 500 characters.");
        CrmApprovalRequest r = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CrmApprovalRequest.class);
        if (r == null) throw CrmException.notFound("approval");
        if (!"PENDING".equals(r.getStatus())) throw CrmException.conflict("ALREADY_DECIDED", "This approval is already " + r.getStatus().toLowerCase(Locale.ROOT) + ".");
        CrmApprovalRequest.Step step = r.getSteps().get(r.getCurrentStep());
        String me = CrmNormalize.email(ctx.email());
        if (me == null || !me.equalsIgnoreCase(step.getApproverEmail())) throw CrmException.forbidden("It isn't your turn to decide this approval.");
        boolean approve = "APPROVE".equals(decision);
        boolean last = approve && r.getCurrentStep() == r.getSteps().size() - 1;
        org.springframework.data.mongodb.core.query.Update u = new org.springframework.data.mongodb.core.query.Update()
                .set("steps." + r.getCurrentStep() + ".status", approve ? "APPROVED" : "REJECTED")
                .set("steps." + r.getCurrentStep() + ".decidedAt", Instant.now());
        if (comment != null && !comment.isBlank()) u.set("steps." + r.getCurrentStep() + ".comment", comment.trim());
        if (!approve) u.set("status", "REJECTED").set("decidedAt", Instant.now());
        else if (last) u.set("status", "APPROVED").set("decidedAt", Instant.now());
        else u.inc("currentStep", 1);
        // only the person whose turn it is, on a request still waiting at this step, can win this write
        var res = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org()).and("status").is("PENDING").and("currentStep").is(r.getCurrentStep())), u, CrmApprovalRequest.class);
        if (res.getModifiedCount() == 0) throw CrmException.conflict("ALREADY_DECIDED", "Someone has just decided this approval.");
        audit.record(ctx, approve ? "APPROVE" : "REJECT", "APPROVAL", id, Map.of("step", Arrays.asList(null, String.valueOf(r.getCurrentStep() + 1))), null);
        CrmApprovalRequest now = store.mongo().findOne(Query.query(Criteria.where("_id").is(id)), CrmApprovalRequest.class);
        if (last) now = runWaitingActions(ctx, now);
        else if (approve) automation.notifyApprover(ctx.org(), now);
        return now;
    }

    /** Runs what waited, as the system, once. The conditional write below makes sure it is only ever run once. */
    private CrmApprovalRequest runWaitingActions(CrmContext.Ctx ctx, CrmApprovalRequest r) {
        var claim = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("outcome").is(null)), new org.springframework.data.mongodb.core.query.Update().set("outcome", "RUNNING"), CrmApprovalRequest.class);
        if (claim.getModifiedCount() == 0) return r;
        CrmContext.Ctx sys = new CrmContext.Ctx(ctx.org(), "system", CrmRole.CRM_ADMIN);
        List<String> done = new ArrayList<>(), failed = new ArrayList<>();
        try {
        for (CrmAutomationRule.Act a : r.getAfterApproval()) {
            try { done.add(automation.perform(sys, a, r.getRecordType(), r.getRecordId(), r.getFacts() == null ? Map.of() : r.getFacts())); }
            catch (RuntimeException e) { failed.add(a.getType() + ": " + (e instanceof CrmException ? e.getMessage() : "could not be done")); }
        }
        } catch (RuntimeException e) { failed.add("the waiting actions could not be run"); }
        String outcome = done.isEmpty() && failed.isEmpty() ? "NOTHING_WAITING" : String.join("; ", done) + (failed.isEmpty() ? "" : (done.isEmpty() ? "" : " | ") + "failed: " + String.join("; ", failed));
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new org.springframework.data.mongodb.core.query.Update().set("outcome", outcome), CrmApprovalRequest.class);
        r.setOutcome(outcome);
        return r;
    }

    public CrmApprovalRequest cancel(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        var res = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org()).and("status").is("PENDING")), new org.springframework.data.mongodb.core.query.Update().set("status", "CANCELLED").set("decidedAt", Instant.now()), CrmApprovalRequest.class);
        if (res.getModifiedCount() == 0) throw CrmException.conflict("NOT_PENDING", "Only an approval that is still waiting can be cancelled.");
        audit.record(ctx, "CANCEL", "APPROVAL", id, Map.of(), null);
        return store.mongo().findOne(Query.query(Criteria.where("_id").is(id)), CrmApprovalRequest.class);
    }
}
