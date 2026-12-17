package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.*;
import com.prowosma.backend.accounting.model.AccAccount;
import com.prowosma.backend.accounting.model.AccDraft;
import com.prowosma.backend.accounting.model.AccJournalEntry;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Draft journals with a maker-checker step. A draft can be incomplete while it is being prepared; it must balance to be submitted; someone with the
 * approval permission (and, unless the workspace allows it, not the submitter) approves it, and approval posts a normal immutable entry.
 */
@Component
public class AccDrafts {
    public static final int MAX_PAGE = 100;
    private final MongoTemplate mongo;
    private final AccJournals journals;
    private final AccPeriods periods;
    private final AccAudit audit;

    public AccDrafts(MongoTemplate mongo, AccJournals journals, AccPeriods periods, AccAudit audit) { this.mongo = mongo; this.journals = journals; this.periods = periods; this.audit = audit; }

    private static Criteria org(AccContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    public List<AccDraft> list(AccContext.Ctx c, String status) {
        c.require(AccAction.READ);
        Criteria cr = org(c);
        if (status != null && !status.isBlank()) cr = cr.and("status").is(status.toUpperCase(java.util.Locale.ROOT));
        return mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "updatedAt")).limit(MAX_PAGE), AccDraft.class);
    }

    public AccDraft get(AccContext.Ctx c, String id) { c.require(AccAction.READ); return load(c, id); }

    public AccDraft create(AccContext.Ctx c, String date, String memo, String reference, List<JournalRules.LineIn> lines) {
        c.require(AccAction.POST_JOURNAL);
        AccDraft d = new AccDraft();
        d.setOrganizationId(c.org()); d.setCreatedBy(c.email()); d.setCreatedAt(Instant.now());
        fill(c, d, date, memo, reference, lines);
        d = mongo.insert(d);
        audit.record(c, "DRAFT_CREATED", "DRAFT", d.getId(), Map.of());
        return d;
    }

    public AccDraft update(AccContext.Ctx c, String id, String date, String memo, String reference, List<JournalRules.LineIn> lines) {
        c.require(AccAction.POST_JOURNAL);
        AccDraft d = load(c, id);
        mine(c, d);
        if (!"DRAFT".equals(d.getStatus()) && !"REJECTED".equals(d.getStatus())) throw AccException.conflict("DRAFT_LOCKED", "Only a draft that hasn't been submitted, or one that was sent back, can be changed.");
        fill(c, d, date, memo, reference, lines);
        d.setStatus("DRAFT"); d.setRejectReason(null);
        return save(d);
    }

    public void discard(AccContext.Ctx c, String id) {
        c.require(AccAction.POST_JOURNAL);
        AccDraft d = load(c, id);
        mine(c, d);
        if ("POSTED".equals(d.getStatus())) throw AccException.conflict("DRAFT_POSTED", "This draft has been posted. Reverse the posted entry instead.");
        if ("SUBMITTED".equals(d.getStatus())) throw AccException.conflict("DRAFT_SUBMITTED", "This draft is waiting for approval. Ask the approver to send it back first.");
        mongo.remove(Query.query(org(c).and("_id").is(d.getId())), AccDraft.class);
        audit.record(c, "DRAFT_DISCARDED", "DRAFT", d.getId(), Map.of());
    }

    public AccDraft submit(AccContext.Ctx c, String id) {
        c.require(AccAction.POST_JOURNAL);
        AccDraft d = load(c, id);
        mine(c, d);
        if (!"DRAFT".equals(d.getStatus()) && !"REJECTED".equals(d.getStatus())) throw AccException.conflict("DRAFT_LOCKED", "This draft has already been submitted.");
        check(c, d);   // must be complete and balanced before anyone is asked to approve it
        d.setStatus("SUBMITTED"); d.setSubmittedBy(c.email()); d.setSubmittedAt(Instant.now()); d.setRejectReason(null);
        d = save(d);
        audit.record(c, "DRAFT_SUBMITTED", "DRAFT", d.getId(), Map.of());
        return d;
    }

    public AccDraft approve(AccContext.Ctx c, String id) {
        c.require(AccAction.APPROVE_JOURNAL);
        AccDraft d = load(c, id);
        if ("POSTED".equals(d.getStatus())) return d;   // asking again is the same answer
        if (!"SUBMITTED".equals(d.getStatus())) throw AccException.conflict("DRAFT_NOT_SUBMITTED", "Only a submitted draft can be approved.");
        if (!periods.settings(c).isSelfApproval() && c.email().equalsIgnoreCase(d.getSubmittedBy()))
            throw AccException.forbidden("You submitted this draft, so someone else needs to approve it. (An accounting admin can allow self-approval in Setup.)");
        // The posting key makes a retry or a second approver land on the same entry, never a second one.
        AccJournalEntry e = journals.post(c, d.getDate(), d.getMemo(), d.getReference(), "draft:" + d.getId(), toLines(d));
        d.setStatus("POSTED"); d.setReviewedBy(c.email()); d.setReviewedAt(Instant.now()); d.setPostedEntryId(e.getId()); d.setPostedLabel(e.getLabel());
        d = save(d);
        audit.record(c, "DRAFT_APPROVED", "DRAFT", d.getId(), Map.of("entry", e.getLabel()));
        return d;
    }

    public AccDraft reject(AccContext.Ctx c, String id, String reason) {
        c.require(AccAction.APPROVE_JOURNAL);
        AccDraft d = load(c, id);
        if (!"SUBMITTED".equals(d.getStatus())) throw AccException.conflict("DRAFT_NOT_SUBMITTED", "Only a submitted draft can be sent back.");
        if (reason == null || reason.isBlank()) throw AccException.invalid("REASON", "Say why the draft is being sent back so the preparer knows what to fix.");
        if (reason.length() > 500) throw AccException.invalid("REASON", "The reason is limited to 500 characters.");
        d.setStatus("REJECTED"); d.setRejectReason(reason.trim()); d.setReviewedBy(c.email()); d.setReviewedAt(Instant.now());
        d = save(d);
        audit.record(c, "DRAFT_REJECTED", "DRAFT", d.getId(), Map.of("reason", d.getRejectReason()));
        return d;
    }

    // ── helpers ──
    private AccDraft load(AccContext.Ctx c, String id) {
        AccDraft d = id == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(id)), AccDraft.class);
        if (d == null) throw AccException.notFound("draft");
        return d;
    }

    private static void mine(AccContext.Ctx c, AccDraft d) {
        if (!c.email().equalsIgnoreCase(d.getCreatedBy()) && c.role() != AccRole.ACC_ADMIN) throw AccException.forbidden("Only the person who prepared this draft, or an accounting admin, can change it.");
    }

    private AccDraft save(AccDraft d) {
        d.setUpdatedAt(Instant.now());
        try { return mongo.save(d); }
        catch (org.springframework.dao.OptimisticLockingFailureException ex) { throw AccException.conflict("CHANGED", "Someone else changed this draft. Reload and try again."); }
    }

    /** Lenient while preparing: amounts must be valid, but lines may be unfinished. */
    private void fill(AccContext.Ctx c, AccDraft d, String date, String memo, String reference, List<JournalRules.LineIn> lines) {
        if (lines != null && lines.size() > JournalRules.MAX_LINES) throw AccException.invalid("TOO_MANY_LINES", "A journal entry is limited to " + JournalRules.MAX_LINES + " lines.");
        String cur = periods.settings(c).getBaseCurrency();
        List<AccDraft.Line> out = new ArrayList<>();
        if (lines != null) for (JournalRules.LineIn l : lines) {
            if (l == null) continue;
            AccDraft.Line x = new AccDraft.Line();
            x.setAccountId(l.accountId());
            x.setDebit(clean(l.debit(), cur)); x.setCredit(clean(l.credit(), cur));
            x.setDescription(l.description());
            out.add(x);
        }
        if (date != null && !date.isBlank()) PostingGate.parse(date, "date");
        d.setDate(date == null || date.isBlank() ? null : date.trim());
        d.setMemo(clip(memo, 500)); d.setReference(clip(reference, 100));
        d.setLines(out);
    }

    private static BigDecimal clean(BigDecimal v, String cur) {
        if (v == null) return BigDecimal.ZERO;
        if (v.signum() < 0) throw AccException.invalid("NEGATIVE", "Amounts can't be negative. Use the other side instead.");
        return AccMoney.exact(v, cur);
    }

    private static String clip(String s, int max) {
        if (s == null || s.isBlank()) return null;
        if (s.length() > max) throw AccException.invalid("TOO_LONG", "That text is limited to " + max + " characters.");
        return s.trim();
    }

    private static List<JournalRules.LineIn> toLines(AccDraft d) {
        List<JournalRules.LineIn> out = new ArrayList<>();
        for (AccDraft.Line l : d.getLines()) out.add(new JournalRules.LineIn(l.getAccountId(), l.getDebit(), l.getCredit(), l.getDescription()));
        return out;
    }

    private void check(AccContext.Ctx c, AccDraft d) {
        if (d.getDate() == null) throw AccException.invalid("DATE", "Add a date before submitting.");
        JournalRules.check(toLines(d), periods.settings(c).getBaseCurrency());
        List<String> ids = d.getLines().stream().map(AccDraft.Line::getAccountId).toList();
        for (String aid : ids) {
            AccAccount a = aid == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(aid)), AccAccount.class);
            if (a == null) throw AccException.invalid("ACCOUNT_UNKNOWN", "Every line needs an account from this workspace's chart.");
            if (a.isGroup()) throw AccException.invalid("ACCOUNT_GROUP", a.getCode() + " " + a.getName() + " is a group account. Post to one of the accounts under it.");
            if (!a.isActive()) throw AccException.invalid("ACCOUNT_ARCHIVED", a.getCode() + " " + a.getName() + " is archived. Restore it or choose another account.");
        }
    }
}
