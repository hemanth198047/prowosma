package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/** Calls, notes, emails, meetings and follow-ups. A record's timeline is every activity that links to it. */
@Service
public class CrmTimeline {
    static final Set<String> FIELDS = Set.of("type", "subject", "description", "status", "startAt", "endAt", "dueAt", "durationMinutes", "direction", "outcome", "participants", "links", "visibility", "idempotencyKey", "meetingId", "tags", "ownerEmail");
    static final Set<String> TYPES = Set.of("CALL", "EMAIL", "MEETING", "NOTE", "TASK", "FOLLOW_UP", "MESSAGE");
    static final Map<String, CrmObject> LINKABLE = Map.of("COMPANY", CrmObject.COMPANY, "CONTACT", CrmObject.CONTACT, "LEAD", CrmObject.LEAD, "DEAL", CrmObject.DEAL);
    static final Map<String, Class<? extends CrmBase>> CLASSES = Map.of("COMPANY", CrmCompany.class, "CONTACT", CrmContact.class, "LEAD", CrmLead.class, "DEAL", CrmDeal.class);

    private final CrmStore store;
    private final CrmAudit audit;

    public CrmTimeline(CrmStore store, CrmAudit audit) { this.store = store; this.audit = audit; }

    public CrmActivity create(CrmContext.Ctx ctx, Map<String, Object> body) {
        ctx.require(CrmObject.ACTIVITY, CrmAction.CREATE);
        CrmActivity a = store.create(CrmActivity.class, body, FIELDS);
        if (a.getType() == null || !TYPES.contains(a.getType())) throw CrmException.invalid("Choose what kind of activity this is (call, email, meeting, note, task, follow-up or message).");
        if (a.getSubject() == null || a.getSubject().isBlank()) throw CrmException.invalid("Give the activity a short subject.");
        if (a.getLinks() == null || a.getLinks().isEmpty()) throw CrmException.invalid("Link the activity to a company, contact, lead or deal so it shows on a timeline.");
        if (a.getDurationMinutes() != null && a.getDurationMinutes() < 0) throw CrmException.invalid("Duration can't be negative.");
        if (a.getStartAt() != null && a.getEndAt() != null && a.getEndAt().isBefore(a.getStartAt())) throw CrmException.invalid("The end is before the start.");
        for (String link : a.getLinks()) checkLink(ctx, link);
        if ("PLANNED".equals(a.getStatus()) && a.getDueAt() == null && a.getStartAt() == null) throw CrmException.invalid("A planned activity needs a due date or a start time.");
        if (a.getStatus() == null || a.getStatus().isBlank()) a.setStatus("COMPLETED");
        if ("COMPLETED".equals(a.getStatus()) && a.getCompletedAt() == null) a.setCompletedAt(Instant.now());
        if (a.getIdempotencyKey() != null && !a.getIdempotencyKey().isBlank()) {
            CrmActivity existing = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(ctx.org()).and("idempotencyKey").is(a.getIdempotencyKey())), CrmActivity.class);
            if (existing != null && ctx.reaches(CrmObject.ACTIVITY, CrmAction.READ, existing.getOwnerEmail())) return existing;
        } else a.setIdempotencyKey(null);
        CrmActivity saved;
        try { saved = store.insert(a, ctx, CrmObject.ACTIVITY); }
        catch (DuplicateKeyException e) { throw CrmException.conflict("DUPLICATE_REQUEST", "That activity was already recorded."); }
        touch(ctx, saved);
        audit.record(ctx, "CREATE", "ACTIVITY", saved.getId(), Map.of("type", Arrays.asList(null, saved.getType()), "links", Arrays.asList(null, saved.getLinks())), null);
        return saved;
    }

    public CrmActivity complete(CrmContext.Ctx ctx, String id, String outcome) {
        CrmActivity a = store.load(CrmActivity.class, ctx, CrmObject.ACTIVITY, CrmAction.UPDATE, id, "activity");
        if ("CANCELLED".equals(a.getStatus())) throw CrmException.conflict("CANCELLED", "This activity was cancelled.");
        a.setStatus("COMPLETED"); a.setCompletedAt(Instant.now()); if (outcome != null && !outcome.isBlank()) a.setOutcome(outcome.trim());
        CrmActivity saved = store.save(a, ctx, null);
        touch(ctx, saved);
        audit.record(ctx, "COMPLETE", "ACTIVITY", id, Map.of("status", Arrays.asList("PLANNED", "COMPLETED")), null);
        return saved;
    }

    public CrmActivity cancel(CrmContext.Ctx ctx, String id) {
        CrmActivity a = store.load(CrmActivity.class, ctx, CrmObject.ACTIVITY, CrmAction.UPDATE, id, "activity");
        a.setStatus("CANCELLED");
        CrmActivity saved = store.save(a, ctx, null);
        audit.record(ctx, "CANCEL", "ACTIVITY", id, Map.of("status", Arrays.asList("PLANNED", "CANCELLED")), null);
        return saved;
    }

    /** The timeline of one record, newest first. The caller must be able to read the record itself; activities are narrowed by their own scope. */
    public CrmStore.Page<CrmActivity> forRecord(CrmContext.Ctx ctx, String type, String recordId, String activityType, int page, int size) {
        checkLink(ctx, type + ":" + recordId);
        Criteria extra = Criteria.where("links").is(type + ":" + recordId);
        if (activityType != null && !activityType.isBlank()) extra = CrmStore.and(extra, Criteria.where("type").is(activityType));
        return store.page(CrmActivity.class, ctx, CrmObject.ACTIVITY, extra, null, List.of(), false, "createdAt", true, page, size);
    }

    /** Planned activities that are due, for the "my work" list and overdue badges. */
    public List<CrmActivity> dueSoon(CrmContext.Ctx ctx, Instant before) {
        return store.page(CrmActivity.class, ctx, CrmObject.ACTIVITY, Criteria.where("status").is("PLANNED").and("dueAt").lte(before), null, List.of(), false, "dueAt", false, 0, 50).items();
    }

    private void checkLink(CrmContext.Ctx ctx, String link) {
        int i = link == null ? -1 : link.indexOf(':');
        String type = i < 0 ? "" : link.substring(0, i), id = i < 0 ? "" : link.substring(i + 1);
        Class<? extends CrmBase> cls = CLASSES.get(type);
        if (cls == null || id.isBlank()) throw CrmException.invalid("\"" + link + "\" isn't something an activity can be linked to.");
        store.load(cls, ctx, LINKABLE.get(type), CrmAction.READ, id, type.toLowerCase(Locale.ROOT));
    }

    /** Remember the latest touch on a lead so "no activity for N days" reports and scoring decay are real. */
    private void touch(CrmContext.Ctx ctx, CrmActivity a) {
        for (String link : a.getLinks()) if (link.startsWith("LEAD:") && "COMPLETED".equals(a.getStatus()))
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(link.substring(5)).and("organizationId").is(ctx.org())), new org.springframework.data.mongodb.core.query.Update().set("lastActivityAt", Instant.now()), CrmLead.class);
    }
}
