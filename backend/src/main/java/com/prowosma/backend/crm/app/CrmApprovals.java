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
            boolean waiting = "PENDING".equals(r.getStatus()) && r.getCurrentStep() < r.getSteps().size();
            String turn = waiting ? r.getSteps().get(r.getCurrentStep()).getApproverEmail() : null;
            String cover = turn == null ? null : activeCover(ctx.org(), turn);
            boolean covering = me != null && cover != null && me.equalsIgnoreCase(cover);
            boolean involved = covering || r.getSteps().stream().anyMatch(s -> me != null && me.equalsIgnoreCase(s.getApproverEmail()));
            boolean myTurn = waiting && me != null && (me.equalsIgnoreCase(turn) || covering);
            if (waiting) {
                CrmApprovalRequest.Step cur = r.getSteps().get(r.getCurrentStep());
                r.setCoveredBy(cover);
                if (r.getDeadlineHours() != null && r.getDeadlineHours() > 0 && cur.getAskedAt() != null) { r.setDueAt(cur.getAskedAt().plus(r.getDeadlineHours(), java.time.temporal.ChronoUnit.HOURS)); r.setOverdue(Instant.now().isAfter(r.getDueAt())); }
            }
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
        CrmApprovalRequest r = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CrmApprovalRequest.class);
        if (r == null) throw CrmException.notFound("approval");
        if (!"PENDING".equals(r.getStatus())) throw CrmException.conflict("ALREADY_DECIDED", "This approval is already " + r.getStatus().toLowerCase(Locale.ROOT) + ".");
        CrmApprovalRequest.Step step = r.getSteps().get(r.getCurrentStep());
        String me = CrmNormalize.email(ctx.email());
        boolean self = me != null && me.equalsIgnoreCase(step.getApproverEmail());
        boolean covering = !self && me != null && me.equalsIgnoreCase(activeCover(ctx.org(), step.getApproverEmail()));
        boolean escalated = !self && !covering && me != null && me.equalsIgnoreCase(step.getEscalatedTo());
        if (!self && !covering && !escalated) throw CrmException.forbidden("It isn't your turn to decide this approval.");
        return apply(ctx, r, decision, comment, me, covering || escalated ? "COVER" : "SCREEN");
    }

    /** The same decision for someone who may have no access to the CRM at all: being the named approver is enough, and nothing but the request itself is opened to them. */
    public CrmApprovalRequest decideAsApprover(String org, String email, String id, String decision, String comment) {
        String me = CrmNormalize.email(email);
        if (me == null || !inWorkspace(org, me)) throw CrmException.forbidden("You aren't a member of this workspace.");
        return decide(new CrmContext.Ctx(org, me, CrmRole.READ_ONLY), id, decision, comment);
    }

    /** One decision, whoever made it and however. A conditional write means only one decision can ever win a step. */
    private CrmApprovalRequest apply(CrmContext.Ctx ctx, CrmApprovalRequest r, String decision, String comment, String actor, String via) {
        if (!"APPROVE".equals(decision) && !"REJECT".equals(decision)) throw CrmException.invalid("Choose approve or reject.");
        if (comment != null && comment.length() > 500) throw CrmException.invalid("A comment can be up to 500 characters.");
        String id = r.getId();
        CrmApprovalRequest.Step step = r.getSteps().get(r.getCurrentStep());
        boolean approve = "APPROVE".equals(decision);
        guard(r, step, actor, approve);
        boolean last = approve && r.getCurrentStep() == r.getSteps().size() - 1;
        String pre = "steps." + r.getCurrentStep();
        org.springframework.data.mongodb.core.query.Update u = new org.springframework.data.mongodb.core.query.Update()
                .set(pre + ".status", approve ? "APPROVED" : "REJECTED")
                .set(pre + ".decidedAt", Instant.now()).set(pre + ".decidedBy", actor).set(pre + ".decidedVia", via)
                .unset(pre + ".tokenHash").unset(pre + ".tokenExpiresAt");      // the e-mailed link is used up by any decision
        if (comment != null && !comment.isBlank()) u.set(pre + ".comment", comment.trim());
        if (!approve) u.set("status", "REJECTED").set("decidedAt", Instant.now());
        else if (last) u.set("status", "APPROVED").set("decidedAt", Instant.now());
        else u.inc("currentStep", 1).set("steps." + (r.getCurrentStep() + 1) + ".askedAt", Instant.now());
        // only on a request still waiting at this step can this write win
        var res = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(r.getOrganizationId()).and("status").is("PENDING").and("currentStep").is(r.getCurrentStep())), u, CrmApprovalRequest.class);
        if (res.getModifiedCount() == 0) throw CrmException.conflict("ALREADY_DECIDED", "Someone has just decided this approval.");
        Map<String, Object> ch = new LinkedHashMap<>(); ch.put("step", Arrays.asList(null, String.valueOf(r.getCurrentStep() + 1)));
        if (!actor.equalsIgnoreCase(step.getApproverEmail())) ch.put("onBehalfOf", Arrays.asList(null, step.getApproverEmail()));
        if ("LINK".equals(via)) ch.put("via", Arrays.asList(null, "e-mailed link"));
        audit.record(ctx, approve ? "APPROVE" : "REJECT", "APPROVAL", id, ch, null);
        CrmApprovalRequest now = store.mongo().findOne(Query.query(Criteria.where("_id").is(id)), CrmApprovalRequest.class);
        if (last) now = runWaitingActions(ctx, now);
        else if (approve) automation.notifyApprover(r.getOrganizationId(), now);
        return now;
    }

    /** Checks made on every decision, however it is made: not your own request, not expired, and the record is still the one that was asked about. */
    private void guard(CrmApprovalRequest r, CrmApprovalRequest.Step step, String actor, boolean approve) {
        String req = r.getRequestedBy();
        if (req != null && !"system".equalsIgnoreCase(req) && (req.equalsIgnoreCase(actor) || req.equalsIgnoreCase(step.getApproverEmail())))
            throw CrmException.forbidden("You can't decide a request that you made yourself.");
        if (r.getExpiresAt() != null && Instant.now().isAfter(r.getExpiresAt())) {
            closeIfPending(r, "EXPIRED", "Expired before anyone decided");
            throw CrmException.conflict("EXPIRED", "This approval has expired.");
        }
        if (approve && r.getRecordVersion() != null) {
            String now = automation.currentVersion(r.getOrganizationId(), r.getRecordType(), r.getRecordId());
            if (now != null && !now.equals(r.getRecordVersion())) {
                closeIfPending(r, "CANCELLED", "The record changed after approval was asked for");
                throw CrmException.conflict("RECORD_CHANGED", "The record has changed since approval was asked for, so this request is closed. It will be asked again if the rule fires again.");
            }
        }
    }

    private void closeIfPending(CrmApprovalRequest r, String status, String why) {
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("status").is("PENDING")), new org.springframework.data.mongodb.core.query.Update().set("status", status).set("decidedAt", Instant.now()).set("outcome", why), CrmApprovalRequest.class);
    }

    // ── cover while away ─────────────────────────────────────────────────────
    static final String COVER = "crm_approval_cover";
    private com.prowosma.backend.repository.TeamMemberRepository members;
    @org.springframework.beans.factory.annotation.Autowired(required = false) public void setMembers(com.prowosma.backend.repository.TeamMemberRepository m) { this.members = m; }
    private CrmContext membership;
    @org.springframework.beans.factory.annotation.Autowired(required = false) public void setMembership(CrmContext c) { this.membership = c; }
    private boolean inWorkspace(String org, String email) { return membership != null ? membership.isMember(org, email) : members != null && !members.findAllByEmailAndOrganizationId(email, org).isEmpty(); }

    /** Who decides for this approver today, or null. */
    public String activeCover(String org, String approverEmail) {
        if (approverEmail == null) return null;
        org.bson.Document d = store.mongo().findOne(Query.query(Criteria.where("_id").is(org + ":" + approverEmail.toLowerCase(Locale.ROOT))), org.bson.Document.class, COVER);
        if (d == null) return null;
        String today = java.time.LocalDate.now().toString();
        return today.compareTo(d.getString("from")) >= 0 && today.compareTo(d.getString("to")) <= 0 ? d.getString("coverEmail") : null;
    }

    public Map<String, Object> myCover(CrmContext.Ctx ctx) {
        org.bson.Document d = store.mongo().findOne(Query.query(Criteria.where("_id").is(ctx.org() + ":" + ctx.email().toLowerCase(Locale.ROOT))), org.bson.Document.class, COVER);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("coverEmail", d == null ? null : d.getString("coverEmail")); m.put("from", d == null ? null : d.getString("from")); m.put("to", d == null ? null : d.getString("to"));
        return m;
    }

    /** Anyone can hand their own approvals to another workspace member for up to 90 days. Nothing else is handed over: the cover decides as themselves and is recorded as covering. */
    public Map<String, Object> setCover(CrmContext.Ctx ctx, Map<String, Object> b) {
        String cover = CrmNormalize.email(b.get("coverEmail") == null ? null : String.valueOf(b.get("coverEmail")));
        if (cover == null || !CrmNormalize.validEmail(cover)) throw CrmException.invalid("Give the e-mail address of the person who will decide for you.");
        if (cover.equalsIgnoreCase(ctx.email())) throw CrmException.invalid("Choose someone other than yourself.");
        if (!inWorkspace(ctx.org(), cover)) throw CrmException.invalid(cover + " isn't a member of this workspace.");
        java.time.LocalDate from, to;
        try { from = java.time.LocalDate.parse(String.valueOf(b.get("from"))); to = java.time.LocalDate.parse(String.valueOf(b.get("to"))); } catch (java.time.format.DateTimeParseException e) { throw CrmException.invalid("Give the first and last day as dates like 2027-01-15."); }
        if (to.isBefore(from)) throw CrmException.invalid("The last day can't be before the first.");
        if (to.isBefore(java.time.LocalDate.now())) throw CrmException.invalid("The last day is already past.");
        if (java.time.temporal.ChronoUnit.DAYS.between(from, to) > 90) throw CrmException.invalid("Cover can last up to 90 days. Set it again after that.");
        org.bson.Document d = new org.bson.Document("_id", ctx.org() + ":" + ctx.email().toLowerCase(Locale.ROOT)).append("organizationId", ctx.org()).append("email", ctx.email().toLowerCase(Locale.ROOT)).append("coverEmail", cover).append("from", from.toString()).append("to", to.toString());
        store.mongo().save(d, COVER);
        audit.record(ctx, "UPDATE", "APPROVAL_COVER", String.valueOf(d.get("_id")), Map.of("coverEmail", Arrays.asList(null, cover), "to", Arrays.asList(null, to.toString())), null);
        return myCover(ctx);
    }

    public void clearCover(CrmContext.Ctx ctx) {
        store.mongo().remove(Query.query(Criteria.where("_id").is(ctx.org() + ":" + ctx.email().toLowerCase(Locale.ROOT))), COVER);
        audit.record(ctx, "DELETE", "APPROVAL_COVER", ctx.email(), Map.of(), null);
    }

    // ── deciding from the e-mailed link ──────────────────────────────────────
    private CrmApprovalRequest byToken(String tok) {
        if (tok == null || tok.length() < 20 || tok.length() > 80) throw CrmException.notFound("approval link");
        String hash = SignatureRules.sha256(tok);
        CrmApprovalRequest r = store.mongo().findOne(Query.query(Criteria.where("status").is("PENDING").and("steps").elemMatch(Criteria.where("tokenHash").is(hash).and("status").is("WAITING"))), CrmApprovalRequest.class);
        if (r == null) throw CrmException.notFound("approval link");
        com.prowosma.backend.config.TenantGate.require(r.getOrganizationId());
        CrmApprovalRequest.Step cur = r.getCurrentStep() < r.getSteps().size() ? r.getSteps().get(r.getCurrentStep()) : null;
        if (cur == null || !hash.equals(cur.getTokenHash()) || cur.getTokenExpiresAt() == null || cur.getTokenExpiresAt().isBefore(Instant.now())) throw CrmException.notFound("approval link");
        // a link belongs to a person who is still in the workspace; once they have left it decides nothing
        if (!inWorkspace(r.getOrganizationId(), cur.getApproverEmail())) throw CrmException.notFound("approval link");
        return r;
    }

    /** What the person sees before deciding. Nothing from the record beyond its name and the approval's own title. */
    public Map<String, Object> linkView(String tok) {
        CrmApprovalRequest r = byToken(tok);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", r.getTitle()); m.put("rule", r.getRuleName()); m.put("record", nameOf(r.getFacts())); m.put("recordType", r.getRecordType());
        m.put("step", r.getCurrentStep() + 1); m.put("of", r.getSteps().size()); m.put("approver", r.getSteps().get(r.getCurrentStep()).getApproverEmail());
        return m;
    }

    public Map<String, Object> linkDecide(String tok, String decision, String comment) {
        CrmApprovalRequest r = byToken(tok);
        String approver = r.getSteps().get(r.getCurrentStep()).getApproverEmail();
        CrmApprovalRequest done = apply(new CrmContext.Ctx(r.getOrganizationId(), approver, CrmRole.READ_ONLY), r, decision, comment, approver, "LINK");
        return Map.of("status", done.getStatus());
    }

    // ── reminders ────────────────────────────────────────────────────────────
    /** Every hour: an approver whose turn has run past the deadline is reminded once (with a fresh link; any earlier one stops working). */
    @org.springframework.scheduling.annotation.Scheduled(cron = "0 10 * * * *")
    public void remindOverdueHourly() { try { remindOverdue(Instant.now()); } catch (RuntimeException e) { org.slf4j.LoggerFactory.getLogger(CrmApprovals.class).warn("approval reminders failed: {}", e.toString()); } }

    public int remindOverdue(Instant now) {
        int sent = 0;
        Query q = Query.query(Criteria.where("status").is("PENDING").and("deadlineHours").gt(0)).with(Sort.by("_id")).limit(5000);
        for (CrmApprovalRequest r : store.mongo().find(q, CrmApprovalRequest.class)) {
            if (r.getCurrentStep() >= r.getSteps().size()) continue;
            CrmApprovalRequest.Step st = r.getSteps().get(r.getCurrentStep());
            if (st.getAskedAt() == null || st.getRemindedAt() != null || now.isBefore(st.getAskedAt().plus(r.getDeadlineHours(), java.time.temporal.ChronoUnit.HOURS))) continue;
            String pre = "steps." + r.getCurrentStep();
            var claim = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("status").is("PENDING").and("currentStep").is(r.getCurrentStep()).and(pre + ".remindedAt").is(null)), new org.springframework.data.mongodb.core.query.Update().set(pre + ".remindedAt", now), CrmApprovalRequest.class);
            if (claim.getModifiedCount() == 0) continue;
            try { automation.notifyApprover(r.getOrganizationId(), r, true); sent++; } catch (RuntimeException e) { /* recorded as reminded: a failed e-mail is not retried every hour */ }
        }
        return sent;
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
