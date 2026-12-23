package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.*;
import com.prowosma.backend.accounting.model.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Reverse a manual journal entry automatically on a later date. Each due item is claimed with one atomic status change, and the reversal itself
 * is idempotent (keyed on the original entry), so a retry or a second server running the job can't reverse an entry twice. A reversal that
 * can't be posted (a locked period, say) is marked FAILED with the reason instead of being lost.
 */
@Component
public class AccScheduledReversals {
    private final MongoTemplate mongo;
    private final AccPeriods periods;
    private final AccJournals journals;
    private final AccAudit audit;

    public AccScheduledReversals(MongoTemplate mongo, AccPeriods periods, AccJournals journals, AccAudit audit) {
        this.mongo = mongo; this.periods = periods; this.journals = journals; this.audit = audit;
    }

    private static Criteria org(AccContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    public List<AccScheduledReversal> list(AccContext.Ctx c, String status) {
        c.require(AccAction.READ);
        Criteria cr = org(c);
        if (status != null && !status.isBlank()) cr = cr.and("status").is(status.trim().toUpperCase(Locale.ROOT));
        return mongo.find(Query.query(cr).with(Sort.by(Sort.Order.asc("reverseOn"), Sort.Order.asc("createdAt"))).limit(500), AccScheduledReversal.class);
    }

    public AccScheduledReversal schedule(AccContext.Ctx c, String entryId, String date) {
        c.require(AccAction.POST_JOURNAL);
        AccJournalEntry e = entryId == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(entryId)), AccJournalEntry.class);
        if (e == null) throw AccException.notFound("journal entry");
        if (!List.of("MANUAL", "REVALUATION").contains(e.getKind())) throw AccException.conflict("NOT_MANUAL", "Only manual journal entries and currency revaluations can be reversed automatically.");
        String day = PostingGate.parse(date, "reversal date").toString();
        if (day.compareTo(e.getDate()) <= 0) throw AccException.invalid("REVERSAL_DATE", "The reversal date must be after the entry's date (" + e.getDate() + ").");
        if (mongo.exists(Query.query(org(c).and("reversesId").is(entryId)), AccJournalEntry.class))
            throw AccException.conflict("ALREADY_REVERSED", e.getLabel() + " has already been reversed.");
        AccSettings s = periods.settings(c);
        PostingGate.check(day, periods.gateYears(c), s.getPeriodLockDate());

        AccScheduledReversal cur = mongo.findOne(Query.query(org(c).and("entryId").is(entryId)), AccScheduledReversal.class);
        if (cur != null) {
            if ("DONE".equals(cur.getStatus())) throw AccException.conflict("ALREADY_REVERSED", e.getLabel() + " has already been reversed.");
            if ("RUNNING".equals(cur.getStatus())) throw AccException.conflict("RUNNING", "This reversal is running right now. Check again in a moment.");
            AccScheduledReversal u = mongo.findAndModify(Query.query(org(c).and("_id").is(cur.getId()).and("status").in("PENDING", "FAILED", "CANCELLED")),
                    new Update().set("status", "PENDING").set("reverseOn", day).set("error", null).set("updatedAt", Instant.now()).set("createdBy", c.email()),
                    FindAndModifyOptions.options().returnNew(true), AccScheduledReversal.class);
            if (u == null) throw AccException.conflict("RUNNING", "This reversal is running right now. Check again in a moment.");
            audit.record(c, "REVERSAL_RESCHEDULED", "JOURNAL", entryId, Map.of("on", day));
            return u;
        }
        AccScheduledReversal n = new AccScheduledReversal();
        n.setOrganizationId(c.org()); n.setEntryId(entryId); n.setEntryLabel(e.getLabel()); n.setEntryDate(e.getDate()); n.setReverseOn(day);
        n.setCreatedBy(c.email()); n.setCreatedAt(Instant.now()); n.setUpdatedAt(n.getCreatedAt());
        try { n = mongo.insert(n); }
        catch (DuplicateKeyException dup) { return mongo.findOne(Query.query(org(c).and("entryId").is(entryId)), AccScheduledReversal.class); }
        audit.record(c, "REVERSAL_SCHEDULED", "JOURNAL", entryId, Map.of("on", day));
        return n;
    }

    public AccScheduledReversal cancel(AccContext.Ctx c, String id) {
        c.require(AccAction.POST_JOURNAL);
        AccScheduledReversal r = mongo.findAndModify(Query.query(org(c).and("_id").is(id).and("status").in("PENDING", "FAILED")),
                new Update().set("status", "CANCELLED").set("updatedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), AccScheduledReversal.class);
        if (r == null) {
            if (mongo.exists(Query.query(org(c).and("_id").is(id)), AccScheduledReversal.class)) throw AccException.conflict("NOT_CANCELLABLE", "Only a waiting or failed reversal can be cancelled.");
            throw AccException.notFound("scheduled reversal");
        }
        audit.record(c, "REVERSAL_CANCELLED", "JOURNAL", r.getEntryId(), Map.of());
        return r;
    }

    public record RunResult(int done, int failed) {}

    /** Reverses everything in this workspace that is due on or before today. Safe to call any number of times, from any server. */
    public RunResult runDue(AccContext.Ctx c, LocalDate today) {
        c.require(AccAction.POST_JOURNAL);
        // An item left RUNNING by a crashed server is put back in the queue after 15 minutes; the reversal is idempotent, so a retry is safe.
        mongo.updateMulti(Query.query(org(c).and("status").is("RUNNING").and("updatedAt").lt(Instant.now().minusSeconds(900))), new Update().set("status", "PENDING"), AccScheduledReversal.class);
        int done = 0, failed = 0;
        List<AccScheduledReversal> due = mongo.find(Query.query(org(c).and("status").is("PENDING").and("reverseOn").lte(today.toString())).with(Sort.by("reverseOn")).limit(200), AccScheduledReversal.class);
        for (AccScheduledReversal item : due) {
            AccScheduledReversal claimed = mongo.findAndModify(Query.query(Criteria.where("_id").is(item.getId()).and("status").is("PENDING")),
                    new Update().set("status", "RUNNING").set("updatedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), AccScheduledReversal.class);
            if (claimed == null) continue;   // someone else took it
            try {
                AccContext.Ctx as = new AccContext.Ctx(c.org(), claimed.getCreatedBy() == null ? c.email() : claimed.getCreatedBy(), AccRole.ACC_ADMIN);
                AccJournalEntry rev = journals.reverseSystem(as, claimed.getEntryId(), claimed.getReverseOn(), "Automatic reversal of " + claimed.getEntryLabel());
                mongo.updateFirst(Query.query(Criteria.where("_id").is(claimed.getId())), new Update().set("status", "DONE").set("reversalEntryId", rev.getId()).set("error", null).set("finishedAt", Instant.now()).set("updatedAt", Instant.now()), AccScheduledReversal.class);
                audit.record(c, "REVERSAL_RUN", "JOURNAL", claimed.getEntryId(), Map.of("reversal", rev.getLabel()));
                done++;
            } catch (RuntimeException ex) {
                String msg = ex instanceof AccException ? ex.getMessage() : "Unexpected error while posting the reversal.";
                mongo.updateFirst(Query.query(Criteria.where("_id").is(claimed.getId())), new Update().set("status", "FAILED").set("error", msg).set("finishedAt", Instant.now()).set("updatedAt", Instant.now()), AccScheduledReversal.class);
                failed++;
            }
        }
        return new RunResult(done, failed);
    }

    /** Workspaces that have something due, for the background job. */
    public List<String> organizationsWithDueItems(LocalDate today) {
        return mongo.findDistinct(Query.query(Criteria.where("status").is("PENDING").and("reverseOn").lte(today.toString())), "organizationId", AccScheduledReversal.class, String.class);
    }
}
