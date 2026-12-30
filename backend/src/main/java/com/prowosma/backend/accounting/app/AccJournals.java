package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.*;
import com.prowosma.backend.accounting.model.AccAccount;
import com.prowosma.backend.accounting.model.AccCounter;
import com.prowosma.backend.accounting.model.AccFiscalYear;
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
        return postKind(c, "MANUAL", date, memo, reference, idempotencyKey, lines);
    }

    /** Posts an entry created by a sub-ledger (an invoice or a receipt). Same checks and atomic insert as a manual entry, but not reversible from the journal list. */
    public AccJournalEntry postSystem(AccContext.Ctx c, String kind, String date, String memo, String reference, String idempotencyKey, List<JournalRules.LineIn> lines) {
        return postKind(c, kind, date, memo, reference, idempotencyKey, lines);
    }

    /** Reverses an entry that a sub-ledger posted (voiding an invoice). */
    public AccJournalEntry reverseSystem(AccContext.Ctx c, String entryId, String date, String memo) {
        c.require(AccAction.POST_JOURNAL);
        return reverseEntry(c, load(c, entryId), date, memo);
    }

    /** What makes an entry foreign: its currency, the rate used (and the date of that rate), cent rounding moved onto a line, and the foreign amount of each line (null on a revaluation). */
    public record Foreign(String currency, java.math.BigDecimal rate, String rateDate, java.math.BigDecimal rounding, List<java.math.BigDecimal[]> amounts) {}

    /** Posts an entry whose lines were entered in a foreign currency and converted to the base currency. Same checks as any entry. */
    public AccJournalEntry postForeign(AccContext.Ctx c, String kind, String date, String memo, String reference, String idempotencyKey, List<JournalRules.LineIn> baseLines, Foreign f) {
        return postKind(c, kind, date, memo, reference, idempotencyKey, baseLines, f);
    }

    private AccJournalEntry postKind(AccContext.Ctx c, String kind, String date, String memo, String reference, String idempotencyKey, List<JournalRules.LineIn> lines) {
        return postKind(c, kind, date, memo, reference, idempotencyKey, lines, null);
    }

    private AccJournalEntry postKind(AccContext.Ctx c, String kind, String date, String memo, String reference, String idempotencyKey, List<JournalRules.LineIn> lines, Foreign f) {
        c.require(AccAction.POST_JOURNAL);
        AccSettings settings = periods.settings(c);
        JournalRules.Checked checked = JournalRules.check(lines, settings.getBaseCurrency());
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? "auto:" + UUID.randomUUID() : idempotencyKey.trim();
        if (key.length() > 100) throw AccException.invalid("IDEMPOTENCY_KEY", "The idempotency key is limited to 100 characters.");
        String m = clip(memo, 500, "memo"), ref = clip(reference, 100, "reference");
        String d = PostingGate.parse(date, "date").toString();
        String fp = fingerprint(d, settings.getBaseCurrency(), m, ref, checked.lines()) + foreignPrint(f);

        AccJournalEntry again = byKey(c, key);
        if (again != null) return replay(again, fp);

        PostingGate.check(d, periods.gateYears(c), settings.getPeriodLockDate());
        Map<String, AccAccount> accounts = accountsFor(c, checked.lines());
        for (JournalRules.LineIn l : checked.lines()) {
            AccAccount a = accounts.get(l.accountId());
            if (a == null) throw AccException.invalid("ACCOUNT_UNKNOWN", "One of the accounts doesn't exist in this workspace.");
            if (a.isGroup()) throw AccException.invalid("ACCOUNT_GROUP", a.getCode() + " " + a.getName() + " is a group account. Post to one of the accounts under it.");
            if (!a.isActive()) throw AccException.invalid("ACCOUNT_ARCHIVED", a.getCode() + " " + a.getName() + " is archived. Restore it or choose another account.");
            // The receivables control account is only moved by invoices and receipts, so the customer balances always agree with the ledger.
            if ("MANUAL".equals(kind) && a.getId().equals(settings.getReceivablesAccountId()))
                throw AccException.invalid("CONTROL_ACCOUNT", a.getCode() + " " + a.getName() + " is the receivables control account. Raise an invoice or record a receipt instead of a manual entry.");
            if ("MANUAL".equals(kind) && a.getId().equals(settings.getPayablesAccountId()))
                throw AccException.invalid("CONTROL_ACCOUNT", a.getCode() + " " + a.getName() + " is the payables control account. Enter a bill or record a payment instead of a manual entry.");
        }
        return insert(c, build(c, d, m, ref, key, fp, settings.getBaseCurrency(), checked.lines(), checked.total(), accounts, kind, null, f), "JOURNAL_POSTED");
    }

    /** Posts the opposite of an entry. Asking again returns the reversal that already exists. */
    public AccJournalEntry reverse(AccContext.Ctx c, String id, String date, String memo) {
        c.require(AccAction.POST_JOURNAL);
        AccJournalEntry orig = load(c, id);
        if ("REVERSAL".equals(orig.getKind())) throw AccException.conflict("REVERSAL_OF_REVERSAL", "This entry is already a reversal. Post a new entry instead.");
        if (List.of("INVOICE", "RECEIPT", "BILL", "PAYMENT", "CREDIT_NOTE", "DEBIT_NOTE").contains(orig.getKind())) throw AccException.conflict("SUBLEDGER_ENTRY", "This entry came from an invoice, bill, receipt or payment. Void the invoice or bill instead of reversing the entry.");
        if ("FX_REALISED".equals(orig.getKind())) throw AccException.conflict("FX_REALISED_ENTRY", "A realised exchange difference is final and can't be reversed. Post a new entry if it needs correcting.");
        if ("PAYROLL".equals(orig.getKind())) throw AccException.conflict("PAYROLL_ENTRY", "This entry came from a payroll run. It can't be reversed from here.");
        if ("DEPRECIATION".equals(orig.getKind())) throw AccException.conflict("DEPRECIATION_ENTRY", "This entry came from asset depreciation. It can't be reversed from here.");
        if ("ASSET_DISPOSAL".equals(orig.getKind())) throw AccException.conflict("DISPOSAL_ENTRY", "This entry came from an asset disposal. It can't be reversed from here.");
        if ("INVENTORY".equals(orig.getKind())) throw AccException.conflict("INVENTORY_ENTRY", "This entry came from stock movements. It can't be reversed from here.");
        if ("MANUFACTURING".equals(orig.getKind())) throw AccException.conflict("MANUFACTURING_ENTRY", "This entry came from a production order. It can't be reversed from here.");
        if ("EXPENSE".equals(orig.getKind())) throw AccException.conflict("EXPENSE_ENTRY", "This entry came from an expense claim. It can't be reversed from here.");
        if ("CLOSING".equals(orig.getKind())) throw AccException.conflict("CLOSING_ENTRY", "A closing entry is undone by reopening the fiscal year, not by reversing it here.");
        return reverseEntry(c, orig, date, memo);
    }

    private AccJournalEntry reverseEntry(AccContext.Ctx c, AccJournalEntry orig, String date, String memo) {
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
        Foreign f = null;
        if (orig.getForeignCurrency() != null) {
            List<java.math.BigDecimal[]> amounts = null;
            if (orig.getLines().stream().anyMatch(l -> l.getForeignDebit() != null || l.getForeignCredit() != null)) {
                amounts = new ArrayList<>();
                for (AccJournalEntry.Line l : orig.getLines()) amounts.add(new java.math.BigDecimal[]{ l.getForeignCredit(), l.getForeignDebit() });
            }
            java.math.BigDecimal r = orig.getRoundingAdjustment() == null ? null : orig.getRoundingAdjustment().negate();
            f = new Foreign(orig.getForeignCurrency(), orig.getExchangeRate(), orig.getRateDate(), r, amounts);
        }
        String fp = fingerprint(d, orig.getCurrency(), m, orig.getLabel(), checked.lines()) + foreignPrint(f);
        return insert(c, build(c, d, m, orig.getLabel(), key, fp, orig.getCurrency(), checked.lines(), checked.total(), accounts, "REVERSAL", orig.getId(), f), "JOURNAL_REVERSED");
    }

    /**
     * Year-end close: moves each income and expense balance of the year into one equity account with a CLOSING entry dated on the last day,
     * then closes the year. Asking again returns the same closing entry (idempotent), and finishes closing the year if an earlier try stopped half way.
     */
    public AccFiscalYear closeYear(AccContext.Ctx c, String yearId, String closingAccountId) {
        c.require(AccAction.MANAGE_PERIODS); c.require(AccAction.POST_JOURNAL);
        AccFiscalYear y = periods.year(c, yearId);
        if ("CLOSED".equals(y.getStatus()) && y.getClosingEntryId() != null) return y;   // already closed this way: same answer
        if (!"OPEN".equals(y.getStatus())) throw AccException.conflict("YEAR_NOT_OPEN", "Only an open fiscal year can be closed this way.");
        List<AccJournalEntry> past = mongo.find(Query.query(org(c).and("kind").is("CLOSING").and("reference").is(y.getName()).and("idempotencyKey").regex("^close:" + Pattern.quote(y.getId()) + ":")).with(Sort.by("number")), AccJournalEntry.class);
        AccJournalEntry entry = null;
        if (!past.isEmpty()) {   // an earlier try posted the entry but stopped before closing the year: reuse it if it is still in force
            AccJournalEntry last = past.get(past.size() - 1);
            if (reversals(c, List.of(last.getId())).isEmpty()) entry = fit(last);
        }
        if (entry == null) {
            AccAccount eq = closingAccountId == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(closingAccountId)), AccAccount.class);
            if (eq == null) throw AccException.invalid("ACCOUNT_UNKNOWN", "Choose the equity account that receives the year's profit or loss.");
            if (eq.isGroup() || !eq.isActive() || !"EQUITY".equals(eq.getRootType())) throw AccException.invalid("CLOSING_ACCOUNT", "The closing account must be an active equity account that isn't a group.");
            AccSettings settings = periods.settings(c);
            List<String> closingIds = closingEntryIds(c);
            Map<String, java.math.BigDecimal> net = new LinkedHashMap<>();
            Criteria cr = org(c).andOperator(Criteria.where("date").gte(y.getStartDate()), Criteria.where("date").lte(y.getEndDate()), Criteria.where("kind").ne("CLOSING"));
            for (AccJournalEntry e : mongo.find(Query.query(cr), AccJournalEntry.class)) {
                if (e.getReversesId() != null && closingIds.contains(e.getReversesId())) continue;
                for (AccJournalEntry.Line l : e.getLines())
                    if ("INCOME".equals(l.getRootType()) || "EXPENSE".equals(l.getRootType())) net.merge(l.getAccountId(), l.getDebit().subtract(l.getCredit()), java.math.BigDecimal::add);
            }
            List<JournalRules.LineIn> lines = new ArrayList<>();
            java.math.BigDecimal profit = java.math.BigDecimal.ZERO;   // credits minus debits across income and expense = profit
            String why = "Close to " + eq.getCode();
            for (Map.Entry<String, java.math.BigDecimal> n : net.entrySet()) {
                java.math.BigDecimal v = n.getValue();
                if (v.signum() == 0) continue;
                lines.add(v.signum() > 0 ? new JournalRules.LineIn(n.getKey(), java.math.BigDecimal.ZERO, v, why) : new JournalRules.LineIn(n.getKey(), v.negate(), java.math.BigDecimal.ZERO, why));
                profit = profit.subtract(v);
            }
            if (lines.isEmpty()) throw AccException.conflict("NOTHING_TO_CLOSE", "There are no income or expense postings in this year, so there is nothing to move to equity. Use Close year in the list instead.");
            if (lines.size() > 499) throw AccException.conflict("TOO_MANY_ACCOUNTS", "Too many income and expense accounts to close in one entry.");
            String what = "Profit or loss for " + y.getName();
            if (profit.signum() > 0) lines.add(new JournalRules.LineIn(eq.getId(), java.math.BigDecimal.ZERO, profit, what));
            else if (profit.signum() < 0) lines.add(new JournalRules.LineIn(eq.getId(), profit.negate(), java.math.BigDecimal.ZERO, what));
            JournalRules.Checked checked = JournalRules.check(lines, settings.getBaseCurrency());
            String m = "Closing entry for " + y.getName();
            PostingGate.check(y.getEndDate(), periods.gateYears(c), settings.getPeriodLockDate());
            Map<String, AccAccount> accounts = accountsFor(c, checked.lines());
            String fp = fingerprint(y.getEndDate(), settings.getBaseCurrency(), m, y.getName(), checked.lines());
            entry = insert(c, build(c, y.getEndDate(), m, y.getName(), "close:" + y.getId() + ":" + (past.size() + 1), fp, settings.getBaseCurrency(), checked.lines(), checked.total(), accounts, "CLOSING", null), "YEAR_CLOSING_POSTED");
        }
        y.setClosingEntryId(entry.getId());
        y.setStatus("CLOSED");
        y = periods.saveYear(y);
        audit.record(c, "FISCAL_YEAR_CLOSED_WITH_ENTRY", "FISCAL_YEAR", y.getId(), Map.of("entry", entry.getLabel()));
        return y;
    }

    /** Undo a year-end close: reopens the year, reverses the closing entry, and clears the link. If the reversal fails the year goes back to closed. */
    public AccFiscalYear reopenYear(AccContext.Ctx c, String yearId, String memo) {
        c.require(AccAction.MANAGE_PERIODS); c.require(AccAction.POST_JOURNAL);
        AccFiscalYear y = periods.year(c, yearId);
        if (y.getClosingEntryId() == null) throw AccException.conflict("NO_CLOSING_ENTRY", "This year wasn't closed with a closing entry. Use Reopen in the list instead.");
        AccJournalEntry closing = load(c, y.getClosingEntryId());
        y.setStatus("OPEN");
        y = periods.saveYear(y);
        try {
            reverseEntry(c, closing, y.getEndDate(), memo == null || memo.isBlank() ? "Reopening " + y.getName() : memo);
        } catch (RuntimeException ex) {
            y.setStatus("CLOSED"); periods.saveYear(y);
            throw ex;
        }
        y.setClosingEntryId(null);
        y = periods.saveYear(y);
        audit.record(c, "FISCAL_YEAR_REOPENED", "FISCAL_YEAR", y.getId(), Map.of("reversed", closing.getLabel()));
        return y;
    }

    public List<String> closingEntryIds(AccContext.Ctx c) {
        List<String> ids = new ArrayList<>();
        for (AccJournalEntry e : mongo.find(Query.query(org(c).and("kind").is("CLOSING")), AccJournalEntry.class)) ids.add(e.getId());
        return ids;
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
        String fc = e.getForeignCurrency();
        for (AccJournalEntry.Line l : e.getLines()) {
            l.setDebit(AccMoney.fit(l.getDebit(), cur)); l.setCredit(AccMoney.fit(l.getCredit(), cur));
            if (fc != null) { l.setForeignDebit(AccMoney.fit(l.getForeignDebit(), fc)); l.setForeignCredit(AccMoney.fit(l.getForeignCredit(), fc)); }
        }
        if (fc != null && e.getRoundingAdjustment() != null) e.setRoundingAdjustment(AccMoney.fit(e.getRoundingAdjustment(), cur));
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
        return build(c, date, memo, ref, key, fp, currency, lines, total, accounts, kind, reverses, null);
    }

    private static String foreignPrint(Foreign f) {
        if (f == null) return "";
        StringBuilder sb = new StringBuilder("|FX|").append(f.currency()).append('|').append(f.rate().toPlainString()).append('|').append(f.rateDate());
        if (f.amounts() != null) for (java.math.BigDecimal[] a : f.amounts()) sb.append('|').append(a[0] == null ? "" : a[0].toPlainString()).append('/').append(a[1] == null ? "" : a[1].toPlainString());
        return sb.toString();
    }

    private AccJournalEntry build(AccContext.Ctx c, String date, String memo, String ref, String key, String fp, String currency, List<JournalRules.LineIn> lines,
                                  java.math.BigDecimal total, Map<String, AccAccount> accounts, String kind, String reverses, Foreign f) {
        AccJournalEntry e = new AccJournalEntry();
        e.setOrganizationId(c.org()); e.setDate(date); e.setMemo(memo); e.setReference(ref); e.setCurrency(currency); e.setTotal(total);
        e.setIdempotencyKey(key); e.setFingerprint(fp); e.setKind(kind); e.setReversesId(reverses); e.setCreatedBy(c.email()); e.setCreatedAt(Instant.now());
        if (f != null) { e.setForeignCurrency(f.currency()); e.setExchangeRate(f.rate()); e.setRateDate(f.rateDate()); e.setRoundingAdjustment(f.rounding()); }
        int idx = 0;
        for (JournalRules.LineIn l : lines) {
            AccAccount a = accounts.get(l.accountId());
            if (a == null) throw AccException.invalid("ACCOUNT_UNKNOWN", "One of the accounts doesn't exist in this workspace.");
            AccJournalEntry.Line x = new AccJournalEntry.Line();
            x.setAccountId(a.getId()); x.setAccountCode(a.getCode()); x.setAccountName(a.getName()); x.setRootType(a.getRootType());
            x.setDebit(l.debit()); x.setCredit(l.credit()); x.setDescription(l.description());
            if (f != null && f.amounts() != null) { x.setForeignDebit(f.amounts().get(idx)[0]); x.setForeignCredit(f.amounts().get(idx)[1]); }
            idx++;
            e.getLines().add(x);
        }
        return e;
    }

    private AccJournalEntry insert(AccContext.Ctx c, AccJournalEntry e, String action) {
        e.setNumber(nextNumber(c));
        e.setLabel(String.format("JE-%06d", e.getNumber()));
        try { mongo.insert(e); AccBalances.touch(mongo, c.org(), e.getDate()); }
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
