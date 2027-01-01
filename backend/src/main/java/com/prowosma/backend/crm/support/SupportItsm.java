package com.prowosma.backend.crm.support;

import com.prowosma.backend.crm.app.*;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import com.prowosma.backend.crm.support.SupportModels.*;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

import com.prowosma.backend.crm.support.SupportModels.Freeze;
import static com.prowosma.backend.crm.support.SupportAdmin.s;

/** Incident, problem and change records with their own workflows. A change can't be carried out until the configured approvers have approved it. */
@Service
public class SupportItsm {
    static final Map<String, Map<String, List<String>>> FLOW = new HashMap<>();
    static final Map<String, String> PREFIX = Map.of("INCIDENT", "INC", "PROBLEM", "PRB", "CHANGE", "CHG");
    static {
        FLOW.put("INCIDENT", Map.of("NEW", List.of("INVESTIGATING", "MITIGATED", "RESOLVED"), "INVESTIGATING", List.of("MITIGATED", "RESOLVED"), "MITIGATED", List.of("INVESTIGATING", "RESOLVED"), "RESOLVED", List.of("CLOSED", "INVESTIGATING"), "CLOSED", List.of()));
        FLOW.put("PROBLEM", Map.of("NEW", List.of("ANALYSIS"), "ANALYSIS", List.of("KNOWN_ERROR", "RESOLVED"), "KNOWN_ERROR", List.of("RESOLVED", "ANALYSIS"), "RESOLVED", List.of("CLOSED", "ANALYSIS"), "CLOSED", List.of()));
        // APPROVED and REJECTED are reached only through the approval decision, never by moving the record by hand.
        FLOW.put("CHANGE", Map.of("DRAFT", List.of("SUBMITTED", "CANCELLED"), "SUBMITTED", List.of("DRAFT"), "APPROVED", List.of("SCHEDULED", "CANCELLED"), "SCHEDULED", List.of("IMPLEMENTING", "CANCELLED"), "IMPLEMENTING", List.of("COMPLETED", "FAILED"), "REJECTED", List.of("DRAFT"), "COMPLETED", List.of("CLOSED"), "FAILED", List.of("CLOSED"), "CANCELLED", List.of(), "CLOSED", List.of()));
    }
    static final Set<String> COMMON = Set.of("title", "description", "priority", "problemId", "resolution", "rootCause", "workaround");
    static final Set<String> CHANGE_FIELDS = Set.of("title", "description", "priority", "risk", "plannedStart", "plannedEnd", "rollbackPlan", "testPlan", "affectedAssets", "emergency", "emergencyReason");

    private final CrmStore store; private final CrmAudit audit; private final SupportAdmin admin;
    public SupportItsm(CrmStore store, CrmAudit audit, SupportAdmin admin) { this.store = store; this.audit = audit; this.admin = admin; }

    private static String type(String t) {
        String x = s(t).toUpperCase(Locale.ROOT);
        if (!FLOW.containsKey(x)) throw CrmException.invalid("Type is INCIDENT, PROBLEM or CHANGE.");
        return x;
    }

    public CrmStore.Page<Itsm> list(CrmContext.Ctx ctx, String type, String status, int page, int size) {
        Criteria extra = new Criteria();
        List<Criteria> cs = new ArrayList<>();
        if (!s(type).isEmpty()) cs.add(Criteria.where("type").is(type(type)));
        if (!s(status).isEmpty()) cs.add(Criteria.where("status").is(status.toUpperCase(Locale.ROOT)));
        if (!cs.isEmpty()) extra = new Criteria().andOperator(cs.toArray(new Criteria[0]));
        return store.page(Itsm.class, ctx, CrmObject.TICKET, extra, null, List.of("title", "number", "description"), false, "createdAt", true, page, size);
    }

    public Itsm get(CrmContext.Ctx ctx, String id) { return store.load(Itsm.class, ctx, CrmObject.TICKET, CrmAction.READ, id, "record"); }

    public Itsm create(CrmContext.Ctx ctx, Map<String, Object> body) {
        ctx.require(CrmObject.TICKET, CrmAction.CREATE);
        String type = type(s(body.get("type")));
        Itsm r = store.create(Itsm.class, body, "CHANGE".equals(type) ? CHANGE_FIELDS : COMMON);
        r.setType(type);
        if (s(r.getTitle()).isEmpty() || r.getTitle().length() > 200) throw CrmException.invalid("Give it a title of up to 200 characters.");
        r.setTitle(r.getTitle().trim());
        r.setStatus("CHANGE".equals(type) ? "DRAFT" : "NEW");
        validate(ctx, r);
        r.setNumber(String.format("%s-%05d", PREFIX.get(type), store.nextNumber(ctx.org(), "itsm-" + PREFIX.get(type))));
        Itsm saved = store.insert(r, ctx, CrmObject.TICKET);
        audit.record(ctx, "CREATE", type, saved.getId(), Map.of("number", Arrays.asList(null, saved.getNumber())), null);
        return saved;
    }

    private void validate(CrmContext.Ctx ctx, Itsm r) {
        if (!CrmServiceDesk.PRIORITIES.contains(r.getPriority())) throw CrmException.invalid("Priority is LOW, MEDIUM, HIGH or URGENT.");
        if (s(r.getDescription()).length() > 10000) throw CrmException.invalid("The description is too long.");
        if ("CHANGE".equals(r.getType()) && !Set.of("LOW", "MEDIUM", "HIGH").contains(r.getRisk())) throw CrmException.invalid("Risk is LOW, MEDIUM or HIGH.");
        if ("CHANGE".equals(r.getType())) {
            List<String> as = new ArrayList<>();
            for (String x : r.getAffectedAssets()) { String t = s(x).trim(); if (t.isEmpty()) continue; if (t.length() > 120) throw CrmException.invalid("An asset name is at most 120 characters."); if (as.stream().noneMatch(y -> y.equalsIgnoreCase(t))) as.add(t); }
            if (as.size() > 50) throw CrmException.invalid("At most 50 assets per change.");
            r.setAffectedAssets(as);
            if (r.isEmergency() && s(r.getEmergencyReason()).isEmpty()) throw CrmException.invalid("An emergency change needs its reason written down.");
            if (!r.isEmergency()) r.setEmergencyReason(null);
        }
        if (!s(r.getProblemId()).isEmpty()) {
            if (!"INCIDENT".equals(r.getType())) throw CrmException.invalid("Only an incident can point at a problem.");
            Itsm p = store.mongo().findOne(Query.query(Criteria.where("_id").is(r.getProblemId()).and("organizationId").is(ctx.org()).and("type").is("PROBLEM")), Itsm.class);
            if (p == null) throw CrmException.invalid("That problem doesn't exist in this workspace.");
        } else r.setProblemId(null);
    }

    public Itsm update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        Itsm r = store.load(Itsm.class, ctx, CrmObject.TICKET, CrmAction.UPDATE, id, "record");
        if ("CLOSED".equals(r.getStatus())) throw CrmException.conflict("CLOSED", "A closed record can't be changed.");
        if ("CHANGE".equals(r.getType()) && !Set.of("DRAFT", "REJECTED").contains(r.getStatus())) throw CrmException.conflict("LOCKED", "A change that has been submitted can't be edited. Move it back to draft first so approvers aren't approving something that then changes.");
        Map<String, Object> changes = store.patch(r, body, "CHANGE".equals(r.getType()) ? CHANGE_FIELDS : COMMON);
        if (s(r.getTitle()).isEmpty()) throw CrmException.invalid("Give it a title.");
        validate(ctx, r);
        Itsm saved = store.save(r, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", r.getType(), id, changes, null);
        return saved;
    }

    public Itsm move(CrmContext.Ctx ctx, String id, String to) {
        Itsm r = store.load(Itsm.class, ctx, CrmObject.TICKET, CrmAction.UPDATE, id, "record");
        String target = s(to).toUpperCase(Locale.ROOT), from = r.getStatus();
        if (!FLOW.get(r.getType()).getOrDefault(from, List.of()).contains(target))
            throw CrmException.conflict("BAD_TRANSITION", "A " + r.getType().toLowerCase(Locale.ROOT) + " can't go from " + from + " to " + (target.isEmpty() ? "that" : target) + " this way.").with("allowed", FLOW.get(r.getType()).getOrDefault(from, List.of()));
        switch (r.getType()) {
            case "INCIDENT" -> { if ("RESOLVED".equals(target) && s(r.getResolution()).isEmpty()) throw CrmException.invalid("Describe how the incident was resolved first."); }
            case "PROBLEM" -> {
                if ("KNOWN_ERROR".equals(target) && s(r.getWorkaround()).isEmpty()) throw CrmException.invalid("A known error needs its workaround written down.");
                if ("RESOLVED".equals(target) && (s(r.getRootCause()).isEmpty() || s(r.getResolution()).isEmpty())) throw CrmException.invalid("Record the root cause and the resolution before resolving a problem.");
            }
            default -> {
                if ("SUBMITTED".equals(target)) {
                    if (s(r.getRollbackPlan()).isEmpty()) throw CrmException.invalid("A change needs a rollback plan before it is submitted.");
                    if (s(r.getPlannedStart()).isEmpty() || s(r.getPlannedEnd()).isEmpty()) throw CrmException.invalid("Give the planned start and end before submitting.");
                    Instant a, b;
                    try { a = Instant.parse(r.getPlannedStart()); b = Instant.parse(r.getPlannedEnd()); } catch (RuntimeException e) { throw CrmException.invalid("Planned start and end must be date-times such as 2027-01-15T09:00:00Z."); }
                    if (!b.isAfter(a)) throw CrmException.invalid("The planned end must be after the start.");
                    checkWindow(ctx.org(), r, a, b);
                    r.setConflicts(clashes(ctx.org(), r, a, b, false));
                    r.setApprovals(new ArrayList<>());
                }
                if ("SCHEDULED".equals(target)) {
                    Instant a = Instant.parse(r.getPlannedStart()), b = Instant.parse(r.getPlannedEnd());
                    checkWindow(ctx.org(), r, a, b);
                    List<String> hard = clashes(ctx.org(), r, a, b, true);
                    r.setConflicts(hard);
                    if (!hard.isEmpty()) throw CrmException.conflict("CHANGE_CLASH", "Another scheduled change touches the same thing at the same time: " + String.join("; ", hard) + ". Move one of them.");
                }
                if ("DRAFT".equals(target)) r.setApprovals(new ArrayList<>());
            }
        }
        Step st = new Step(); st.setFrom(from); st.setTo(target); st.setBy(ctx.email()); st.setAt(Instant.now());
        r.getHistory().add(st); r.setStatus(target);
        Itsm saved = store.save(r, ctx, null);
        audit.record(ctx, "MOVE", r.getType(), id, Map.of("status", Arrays.asList(from, target)), null);
        return saved;
    }

    /** A change can't be planned inside a freeze window unless it is an emergency change with a reason. */
    private void checkWindow(String org, Itsm r, Instant a, Instant b) {
        for (Freeze f : admin.config(org).getFreezeWindows()) {
            Instant fs = Instant.parse(f.getStart()), fe = Instant.parse(f.getEnd());
            if (a.isBefore(fe) && b.isAfter(fs)) {
                if (r.isEmergency() && !s(r.getEmergencyReason()).isEmpty()) continue;
                throw CrmException.conflict("FREEZE_WINDOW", "This falls inside a change freeze (" + s(f.getReason()) + ", " + f.getStart() + " to " + f.getEnd() + "). Choose other dates, or mark it as an emergency change with a reason.");
            }
        }
    }

    /** Other live changes that overlap in time and share an asset. With {@code scheduledOnly} only changes already scheduled or being implemented count. */
    private List<String> clashes(String org, Itsm r, Instant a, Instant b, boolean scheduledOnly) {
        List<String> out = new ArrayList<>();
        if (r.getAffectedAssets().isEmpty()) return out;
        Set<String> mine = new HashSet<>(); for (String x : r.getAffectedAssets()) mine.add(s(x).toLowerCase(Locale.ROOT));
        List<String> states = scheduledOnly ? List.of("SCHEDULED", "IMPLEMENTING") : List.of("SUBMITTED", "APPROVED", "SCHEDULED", "IMPLEMENTING");
        for (Itsm o : store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("type").is("CHANGE").and("status").in(states).and("_id").ne(r.getId())).limit(500), Itsm.class)) {
            try {
                Instant oa = Instant.parse(o.getPlannedStart()), ob = Instant.parse(o.getPlannedEnd());
                if (!(a.isBefore(ob) && b.isAfter(oa))) continue;
                for (String x : o.getAffectedAssets()) if (mine.contains(s(x).toLowerCase(Locale.ROOT))) { out.add(o.getNumber() + " on " + x); break; }
            } catch (RuntimeException ignored) { /* a record with unreadable dates can't clash */ }
        }
        return out;
    }

    /** How many approvals this change needs: one, or the configured number for a high-risk or emergency change. */
    public int required(String org, Itsm r) { return "HIGH".equals(r.getRisk()) || r.isEmergency() ? admin.config(org).getHighRiskApprovalsRequired() : 1; }

    public Itsm decide(CrmContext.Ctx ctx, String id, String decision, String note) {
        Itsm r = store.load(Itsm.class, ctx, CrmObject.TICKET, CrmAction.READ, id, "record");
        if (!"CHANGE".equals(r.getType())) throw CrmException.invalid("Only changes need approval.");
        if (!"SUBMITTED".equals(r.getStatus())) throw CrmException.conflict("NOT_SUBMITTED", "This change isn't waiting for approval.");
        String d = s(decision).toUpperCase(Locale.ROOT);
        if (!Set.of("APPROVE", "REJECT").contains(d)) throw CrmException.invalid("Decision is APPROVE or REJECT.");
        Config c = admin.config(ctx.org());
        boolean listed = c.getChangeApprovers().stream().anyMatch(x -> x.equalsIgnoreCase(ctx.email()));
        if (!listed && !(c.getChangeApprovers().isEmpty() && ctx.admin())) throw CrmException.forbidden("You aren't one of the people who approve changes.");
        if (ctx.email().equalsIgnoreCase(s(r.getCreatedBy()))) throw CrmException.forbidden("You can't approve a change you raised yourself.");
        if (r.getApprovals().stream().anyMatch(a -> a.getEmail().equalsIgnoreCase(ctx.email()))) throw CrmException.conflict("ALREADY_DECIDED", "You have already decided on this change.");
        if ("REJECT".equals(d) && s(note).isEmpty()) throw CrmException.invalid("Say why you are rejecting it.");
        Approval a = new Approval(); a.setEmail(ctx.email()); a.setDecision(d); a.setNote(s(note)); a.setAt(Instant.now());
        r.getApprovals().add(a);
        String before = r.getStatus();
        if ("REJECT".equals(d)) r.setStatus("REJECTED");
        else if (r.getApprovals().stream().filter(x -> "APPROVE".equals(x.getDecision())).count() >= required(ctx.org(), r)) r.setStatus("APPROVED");
        if (!before.equals(r.getStatus())) { Step st = new Step(); st.setFrom(before); st.setTo(r.getStatus()); st.setBy(ctx.email()); st.setAt(Instant.now()); r.getHistory().add(st); }
        Itsm saved = store.save(r, ctx, null);
        audit.record(ctx, d, "CHANGE", id, Map.of("status", Arrays.asList(before, saved.getStatus())), null);
        return saved;
    }

    public Itsm link(CrmContext.Ctx ctx, String id, String ticketId) {
        Itsm r = store.load(Itsm.class, ctx, CrmObject.TICKET, CrmAction.UPDATE, id, "record");
        store.load(CrmTicket.class, ctx, CrmObject.TICKET, CrmAction.READ, ticketId, "ticket");
        if (r.getLinkedTicketIds().contains(ticketId)) return r;
        if (r.getLinkedTicketIds().size() >= 200) throw CrmException.invalid("At most 200 linked tickets.");
        r.getLinkedTicketIds().add(ticketId);
        Itsm saved = store.save(r, ctx, null);
        audit.record(ctx, "LINK", r.getType(), id, Map.of("ticket", Arrays.asList(null, ticketId)), null);
        return saved;
    }

    /** The incidents that point at a problem. */
    public List<Itsm> incidentsOf(CrmContext.Ctx ctx, String problemId) {
        store.load(Itsm.class, ctx, CrmObject.TICKET, CrmAction.READ, problemId, "record");
        return store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org()).and("problemId").is(problemId)).with(Sort.by("createdAt")).limit(200), Itsm.class);
    }
}
