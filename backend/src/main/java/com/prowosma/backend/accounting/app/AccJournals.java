package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.*;
import com.prowosma.backend.accounting.model.AccAccount;
import com.prowosma.backend.accounting.model.AccCounter;
import com.prowosma.backend.accounting.model.AccJournalEntry;
import com.prowosma.backend.accounting.model.AccSettings;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Posting and reading journal entries. The guarantees, in one place:
 * <ul>
 * <li>an entry always balances, has at least two lines, and uses only active, non-group accounts of this workspace;</li>
 * <li>it can only be dated in an open fiscal year after the period lock date;</li>
 * <li>it is one document, inserted once: atomic without a transaction, and never updated or deleted afterwards;</li>
 * <li>the same idempotency key never posts twice, even for two requests at the same moment (unique index);</li>
 * <li>a mistake is corrected by a reversal entry that points at the original, and an entry can be reversed only once.</li>
 * </ul>
 */
@Component
public class AccJournals {
    public static final int MAX_PAGE = 100;
    private final MongoTemplate mongo;
    private final AccPeriods periods;
    private final AccAudit audit;

    public AccJournals(MongoTemplate mongo, AccPeriods periods, AccAudit audit) { this.mongo = mongo; this.periods = periods; this.audit = audit; }

    public record Row(AccJournalEntry entry, String reversedById, String reversedByLabel) {}
    public record Page(List<Row> items, long total, int page, int size) {}

    private static Criteria org(AccContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    public AccJournalEntry post(AccContext.Ctx c, String date, String memo, String reference, String idempotencyKey, List<JournalRules.LineIn> lines) {
        c.require(AccAction.POST_JOURNAL);
        AccSettings settings = periods.settings(c);
        JournalRules.Checked checked = JournalRules.check(lines, settings.getBaseCurrency());
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? "auto:" + UUID.randomUUID() : idempotencyKey.trim();
        if (key.length() > 100) throw AccException.invalid("IDEMPOTENCY_KEY", "The idempotency key is limited to 100 characters.");
        String m = clip(memo, 500, "memo"), ref = clip(reference, 100, "reference");
        String d = PostingGate.parse(date, "date").toString();
        String fp = fingerprint(d, settings.getBaseCurrency(), m, ref, checked.lines());

        AccJournalEntry again = byKey(c, key);
        if (again != null) return replay(again, fp);

        PostingGate.check(d, periods.gateYears(c), settings.getPeriodLockDate());
        Map<String, AccAccount> accounts = accountsFor(c, checked.lines());
        for (JournalRules.LineIn l : checked.lines()) {
            AccAccount a = accounts.get(l.accountId());
            if (a == null) throw AccException.invalid("ACCOUNT_UNKNOWN", "One of the accounts doesn't exist in this workspace.");
            if (a.isGroup()) throw AccException.invalid("ACCOUNT_GROUP", a.getCode() + " " + a.getName() + " is a group account. Post to one of the accounts under it.");
            if (!a.isActive()) throw AccException.invalid("ACCOUNT_ARCHIVED", a.getCode() + " " + a.getName() + " is archived. Restore it or choose another account.");
        }
        return insert(c, build(c, d, m, ref, key, fp, settings.getBaseCurrency(), checked.lines(), checked.total(), accounts, "MANUAL", null), "JOURNAL_POSTED");
    }

    /** Posts the opposite of an entry. Asking again returns the reversal that already exists. */
    public AccJournalEntry reverse(AccContext.Ctx c, String id, String date, String memo) {
        c.require(AccAction.POST_JOURNAL);
        AccJournalEntry orig = load(c, id);
        if ("REVERSAL".equals(orig.getKind())) throw AccException.conflict("REVERSAL_OF_REVERSAL", "This entry is already a reversal. Post a new entry instead.");
        String key = "reverse:" + orig.getId();
        AccJournalEntry existing = byKey(c, key);
        if (existing != null) return existing;

        AccSettings settings = periods.settings(c);
        String d = PostingGate.parse(date, "reversal date").toString();
        PostingGate.check(d, periods.gateYears(c), settings.getPeriodLockDate());
        List<JournalRules.LineIn> swapped = new ArrayList<>();
        for (AccJournalEntry.Line l : orig.getLines()) swapped.add(new JournalRules.LineIn(l.getAccountId(), l.getCredit(), l.getDebit(), l.getDescription()));
        JournalRules.Checked checked = JournalRules.check(swapped, orig.getCurrency());
        Map<String, AccAccount> accounts = accountsFor(c, checked.lines());
        String m = clip(memo, 500, "memo");
        if (m == null) m = "Reversal of " + orig.getLabel();
        String fp = fingerprint(d, orig.getCurrency(), m, orig.getLabel(), checked.lines());
        return insert(c, build(c, d, m, orig.getLabel(), key, fp, orig.getCurrency(), checked.lines(), checked.total(), accounts, "REVERSAL", orig.getId()), "JOURNAL_REVERSED");
    }

    public Row get(AccContext.Ctx c, String id) {
        c.require(AccAction.READ);
        AccJournalEntry e = load(c, id);
        Map<String, AccJournalEntry> rev = reversals(c, List.of(e.getId()));
        return row(e, rev);
    }

    public Page list(AccContext.Ctx c, String from, String to, String accountId, String q, String kind, int page, int size) {
        c.require(AccAction.READ);
        Criteria cr = org(c);
        if (from != null && !from.isBlank()) cr = cr.and("date").gte(PostingGate.parse(from, "from date").toString());
        if (to != null && !to.isBlank()) {
            String t = PostingGate.parse(to, "to date").toString();
            cr = (from != null && !from.isBlank()) ? new Criteria().andOperator(cr, Criteria.where("date").lte(t)) : cr.and("date").lte(t);
        }
        if (accountId != null && !accountId.isBlank()) cr = cr.and("lines.accountId").is(accountId);
        if (kind != null && !kind.isBlank()) cr = cr.and("kind").is(kind.toUpperCase(Locale.ROOT));
        if (q != null && !q.isBlank()) {
            Pattern p = Pattern.compile(Pattern.quote(q.trim()), Pattern.CASE_INSENSITIVE);
            cr = new Criteria().andOperator(cr, new Criteria().orOperator(Criteria.where("label").regex(p), Criteria.where("memo").regex(p), Criteria.where("reference").regex(p)));
        }
        int sz = Math.max(1, Math.min(size, MAX_PAGE)), pg = Math.max(0, page);
        long total = mongo.count(Query.query(cr), AccJournalEntry.class);
        List<AccJournalEntry> items = mongo.find(Query.query(cr).with(Sort.by(Sort.Order.desc("date"), Sort.Order.desc("number"))).with(PageRequest.of(pg, sz)), AccJournalEntry.class);
        items.forEach(AccJournals::fit);
        Map<String, AccJournalEntry> rev = reversals(c, items.stream().map(AccJournalEntry::getId).toList());
        return new Page(items.stream().map(e -> row(e, rev)).toList(), total, pg, sz);
    }

    // ── internals ──
    private AccJournalEntry load(AccContext.Ctx c, String id) {
        AccJournalEntry e = id == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(id)), AccJournalEntry.class);
        if (e == null) throw AccException.notFound("journal entry");
        return fit(e);
    }

    private AccJournalEntry byKey(AccContext.Ctx c, String key) {
        AccJournalEntry e = mongo.findOne(Query.query(org(c).and("idempotencyKey").is(key)), AccJournalEntry.class);
        return e == null ? null : fit(e);
    }

    /** Every amount of an entry read from storage, at its currency's scale. */
    static AccJournalEntry fit(AccJournalEntry e) {
        String cur = e.getCurrency();
        e.setTotal(AccMoney.fit(e.getTotal(), cur));
        for (AccJournalEntry.Line l : e.getLines()) { l.setDebit(AccMoney.fit(l.getDebit(), cur)); l.setCredit(AccMoney.fit(l.getCredit(), cur)); }
        return e;
    }

    private static AccJournalEntry replay(AccJournalEntry existing, String fp) {
        if (!fp.equals(existing.getFingerprint()))
            throw AccException.conflict("IDEMPOTENCY_KEY_REUSED", "That idempotency key was already used for a different entry (" + existing.getLabel() + ").").with("existing", existing.getLabel());
        return existing;
    }

    private Map<String, AccAccount> accountsFor(AccContext.Ctx c, List<JournalRules.LineIn> lines) {
        Set<String> ids = new LinkedHashSet<>();
        for (JournalRules.LineIn l : lines) ids.add(l.accountId());
        Map<String, AccAccount> out = new HashMap<>();
        for (AccAccount a : mongo.find(Query.query(org(c).and("_id").in(ids)), AccAccount.class)) out.put(a.getId(), a);
        return out;
    }

    private AccJournalEntry build(AccContext.Ctx c, String date, String memo, String ref, String key, String fp, String currency, List<JournalRules.LineIn> lines,
                                  java.math.BigDecimal total, Map<String, AccAccount> accounts, String kind, String reverses) {
        AccJournalEntry e = new AccJournalEntry();
        e.setOrganizationId(c.org()); e.setDate(date); e.setMemo(memo); e.setReference(ref); e.setCurrency(currency); e.setTotal(total);
        e.setIdempotencyKey(key); e.setFingerprint(fp); e.setKind(kind); e.setReversesId(reverses); e.setCreatedBy(c.email()); e.setCreatedAt(Instant.now());
        for (JournalRules.LineIn l : lines) {
            AccAccount a = accounts.get(l.accountId());
            if (a == null) throw AccException.invalid("ACCOUNT_UNKNOWN", "One of the accounts doesn't exist in this workspace.");
            AccJournalEntry.Line x = new AccJournalEntry.Line();
            x.setAccountId(a.getId()); x.setAccountCode(a.getCode()); x.setAccountName(a.getName()); x.setRootType(a.getRootType());
            x.setDebit(l.debit()); x.setCredit(l.credit()); x.setDescription(l.description());
            e.getLines().add(x);
        }
        return e;
    }

    private AccJournalEntry insert(AccContext.Ctx c, AccJournalEntry e, String action) {
        e.setNumber(nextNumber(c));
        e.setLabel(String.format("JE-%06d", e.getNumber()));
        try { mongo.insert(e); }
        catch (DuplicateKeyException dup) {
            AccJournalEntry won = byKey(c, e.getIdempotencyKey());
            if (won != null) return replay(won, e.getFingerprint());
            throw AccException.conflict("TRY_AGAIN", "Another entry was posted at the same moment. Please try again.");
        }
        audit.record(c, action, "JOURNAL", e.getId(), Map.of("label", e.getLabel(), "date", e.getDate(), "total", e.getTotal().toPlainString(), "currency", e.getCurrency()));
        return e;
    }

    private long nextNumber(AccContext.Ctx c) {
        AccCounter k = mongo.findAndModify(Query.query(Criteria.where("_id").is(c.org() + ":journal")), new Update().inc("value", 1).set("organizationId", c.org()),
                FindAndModifyOptions.options().upsert(true).returnNew(true), AccCounter.class);
        if (k == null) throw AccException.conflict("TRY_AGAIN", "Couldn't number the entry. Please try again.");
        return k.getValue();
    }

    private Map<String, AccJournalEntry> reversals(AccContext.Ctx c, List<String> ids) {
        Map<String, AccJournalEntry> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        for (AccJournalEntry r : mongo.find(Query.query(org(c).and("reversesId").in(ids)), AccJournalEntry.class)) out.put(r.getReversesId(), fit(r));
        return out;
    }

    private static Row row(AccJournalEntry e, Map<String, AccJournalEntry> rev) {
        AccJournalEntry r = rev.get(e.getId());
        return new Row(e, r == null ? null : r.getId(), r == null ? null : r.getLabel());
    }

    private static String clip(String s, int max, String what) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        if (t.length() > max) throw AccException.invalid(what.toUpperCase(Locale.ROOT), "The " + what + " is limited to " + max + " characters.");
        return t;
    }

    public static String fingerprint(String date, String currency, String memo, String ref, List<JournalRules.LineIn> lines) {
        StringBuilder sb = new StringBuilder().append(date).append('|').append(currency).append('|').append(memo).append('|').append(ref);
        for (JournalRules.LineIn l : lines) sb.append('|').append(l.accountId()).append(':').append(l.debit().toPlainString()).append(':').append(l.credit().toPlainString()).append(':').append(l.description());
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : h) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
