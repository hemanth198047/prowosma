package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.*;
import com.prowosma.backend.accounting.model.AccAccount;
import com.prowosma.backend.accounting.model.AccExchangeRate;
import com.prowosma.backend.accounting.model.AccJournalEntry;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Multi-currency for the general ledger (ACC-011, journal level).
 * <ul>
 * <li>Rates are dated, carry a source, and are never guessed: an entry dated before any rate, or more than {@link #MAX_RATE_AGE_DAYS} days after the latest one, is refused.</li>
 * <li>An entry typed in a foreign currency balances in that currency, is converted line by line to the base currency at the rate in force on its date,
 *     and balances in the base currency too (a rounding difference of at most one smallest unit per line is put on the largest opposite line and recorded on the entry).</li>
 * <li>Revaluation brings the base-currency value of foreign balance-sheet accounts to the closing rate. A balance that has been settled to zero in the foreign
 *     currency but still carries a base-currency amount is the realised gain or loss, booked as its own entry that is never reversed. The unrealised entry can be reversed automatically on a later date.</li>
 * </ul>
 * Invoices and bills can be raised in a foreign currency; settling them books the realised exchange difference. Credit and debit notes are base-currency only.
 */
@Component
public class AccForeignCurrency {
    public static final int MAX_RATE_AGE_DAYS = 31;
    private final MongoTemplate mongo;
    private final AccPeriods periods;
    private final AccJournals journals;
    private final AccScheduledReversals reversals;
    private final AccAudit audit;

    public AccForeignCurrency(MongoTemplate mongo, AccPeriods periods, AccJournals journals, AccScheduledReversals reversals, AccAudit audit) {
        this.mongo = mongo; this.periods = periods; this.journals = journals; this.reversals = reversals; this.audit = audit;
    }

    private static Criteria org(AccContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    private String foreign(AccContext.Ctx c, String currency) {
        String cur = currency == null ? "" : currency.trim().toUpperCase(Locale.ROOT);
        if (!AccMoney.validCurrency(cur)) throw AccException.invalid("CURRENCY", "Choose a three-letter currency code, for example USD.");
        if (cur.equals(periods.settings(c).getBaseCurrency())) throw AccException.invalid("BASE_CURRENCY", cur + " is this workspace's own currency. It needs no exchange rate.");
        return cur;
    }

    public AccExchangeRate setRate(AccContext.Ctx c, String currency, String date, BigDecimal rate, String source) {
        c.require(AccAction.MANAGE_ACCOUNTS);
        String cur = foreign(c, currency);
        String d = PostingGate.parse(date, "date").toString();
        if (rate == null || rate.signum() <= 0) throw AccException.invalid("RATE", "The rate must be greater than zero.");
        if (rate.stripTrailingZeros().scale() > 8) throw AccException.invalid("RATE", "A rate can have at most 8 decimals.");
        String src = source == null ? "" : source.trim();
        if (src.length() < 3 || src.length() > 200) throw AccException.invalid("RATE_SOURCE", "Say where this rate comes from (3 to 200 characters), for example the bank or the published rate.");
        AccExchangeRate cur0 = mongo.findOne(Query.query(org(c).and("currency").is(cur).and("date").is(d)), AccExchangeRate.class);
        if (cur0 != null) {
            if (mongo.exists(Query.query(org(c).and("foreignCurrency").is(cur).and("rateDate").is(d)), AccJournalEntry.class))
                throw AccException.conflict("RATE_IN_USE", "Entries have already been posted at the " + cur + " rate for " + d + ", so it can't be changed.");
            mongo.remove(cur0);
        }
        AccExchangeRate r = new AccExchangeRate();
        r.setOrganizationId(c.org()); r.setCurrency(cur); r.setDate(d); r.setRate(rate); r.setSource(src); r.setEnteredBy(c.email()); r.setCreatedAt(Instant.now());
        try { r = mongo.insert(r); }
        catch (DuplicateKeyException dup) { throw AccException.conflict("TRY_AGAIN", "Another rate was entered at the same moment. Please try again."); }
        audit.record(c, "EXCHANGE_RATE_SET", "EXCHANGE_RATE", r.getId(), Map.of("currency", cur, "date", d, "rate", rate.toPlainString(), "source", src));
        return r;
    }

    /** What an import did. {@code errors} holds problems as "row 3: ..."; when it is not empty nothing was saved. */
    public record ImportResult(int imported, int unchanged, List<String> errors) {}

    /**
     * Imports rates from CSV text: one rate per line as {@code currency,date,rate} (a header line is allowed). Every line is checked first and nothing is saved unless all are fine.
     * A line that matches a rate already stored is skipped; one that differs from a stored rate is applied only if no entry has used that rate. The source is required once for the whole file.
     */
    public ImportResult importRates(AccContext.Ctx c, String csv, String source) {
        c.require(AccAction.MANAGE_ACCOUNTS);
        String src = source == null ? "" : source.trim();
        if (src.length() < 3 || src.length() > 200) throw AccException.invalid("RATE_SOURCE", "Say where these rates come from (3 to 200 characters), for example the bank or the published rate.");
        if (csv == null || csv.isBlank()) throw AccException.invalid("CSV", "Paste the rates, one per line: currency,date,rate.");
        String[] rows = csv.split("\\R");
        if (rows.length > 500) throw AccException.invalid("CSV", "Import at most 500 lines at a time.");
        List<String> errors = new ArrayList<>();
        List<String[]> ok = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < rows.length; i++) {
            String line = rows[i].trim();
            if (line.isEmpty()) continue;
            String[] f = line.split("[,;\\t]");
            if (i == 0 && f.length >= 3 && f[0].trim().equalsIgnoreCase("currency")) continue;       // header
            String where = "row " + (i + 1) + ": ";
            if (f.length != 3) { errors.add(where + "expected currency,date,rate"); continue; }
            try {
                String cur = foreign(c, f[0].trim());
                String d = PostingGate.parse(f[1].trim(), "date").toString();
                BigDecimal r = new BigDecimal(f[2].trim());
                if (r.signum() <= 0) throw AccException.invalid("RATE", "The rate must be greater than zero.");
                if (r.stripTrailingZeros().scale() > 8) throw AccException.invalid("RATE", "A rate can have at most 8 decimals.");
                if (!seen.add(cur + "|" + d)) { errors.add(where + cur + " appears twice for " + d); continue; }
                AccExchangeRate old = mongo.findOne(Query.query(org(c).and("currency").is(cur).and("date").is(d)), AccExchangeRate.class);
                if (old != null && old.getRate().compareTo(r) != 0 && mongo.exists(Query.query(org(c).and("foreignCurrency").is(cur).and("rateDate").is(d)), AccJournalEntry.class)) {
                    errors.add(where + "entries already use the " + cur + " rate for " + d + ", so it can't be changed"); continue;
                }
                ok.add(new String[]{cur, d, r.toPlainString(), old != null && old.getRate().compareTo(r) == 0 ? "same" : "apply"});
            } catch (AccException | NumberFormatException ex) { errors.add(where + (ex instanceof AccException ? ex.getMessage() : "the rate isn't a number")); }
            if (errors.size() >= 20) break;
        }
        if (!errors.isEmpty()) return new ImportResult(0, 0, errors);
        if (ok.isEmpty()) throw AccException.invalid("CSV", "No rates found. Use one per line: currency,date,rate.");
        int imported = 0, unchanged = 0;
        for (String[] r : ok) {
            if ("same".equals(r[3])) { unchanged++; continue; }
            setRate(c, r[0], r[1], new BigDecimal(r[2]), src);
            imported++;
        }
        audit.record(c, "EXCHANGE_RATES_IMPORTED", "EXCHANGE_RATE", null, Map.of("imported", imported, "unchanged", unchanged, "source", src));
        return new ImportResult(imported, unchanged, List.of());
    }

    public List<AccExchangeRate> rates(AccContext.Ctx c, String currency) {
        c.require(AccAction.READ);
        Criteria cr = org(c);
        if (currency != null && !currency.isBlank()) cr = cr.and("currency").is(currency.trim().toUpperCase(Locale.ROOT));
        return mongo.find(Query.query(cr).with(Sort.by(Sort.Order.asc("currency"), Sort.Order.desc("date"))).limit(500), AccExchangeRate.class);
    }

    /** The latest rate on or before the date. Refuses rather than guessing when there is none, or it is too old to trust. */
    public AccExchangeRate rateOn(AccContext.Ctx c, String currency, String date) {
        AccExchangeRate r = mongo.findOne(Query.query(org(c).and("currency").is(currency).and("date").lte(date)).with(Sort.by(Sort.Direction.DESC, "date")), AccExchangeRate.class);
        if (r == null) throw AccException.conflict("RATE_MISSING", "There is no " + currency + " exchange rate on or before " + date + ". Enter one first.").with("currency", currency).with("date", date);
        if (ChronoUnit.DAYS.between(LocalDate.parse(r.getDate()), LocalDate.parse(date)) > MAX_RATE_AGE_DAYS)
            throw AccException.conflict("RATE_STALE", "The latest " + currency + " rate is from " + r.getDate() + ", more than " + MAX_RATE_AGE_DAYS + " days before " + date + ". Enter a current rate.").with("currency", currency).with("date", date);
        return r;
    }

    /** Converts one amount to the base currency at a rate: half-up at the base currency's own number of decimals. */
    public static BigDecimal toBase(BigDecimal foreignAmount, BigDecimal rate, String baseCurrency) {
        return foreignAmount.multiply(rate).setScale(AccMoney.digits(baseCurrency), RoundingMode.HALF_UP);
    }

    /** A foreign-currency entry converted to the base currency: the rate used, balanced base lines, each line's foreign amount, and any rounding moved onto a line. */
    public record Conv(AccExchangeRate rate, List<JournalRules.LineIn> baseLines, List<BigDecimal[]> amounts, BigDecimal rounding) {}

    /** Converts lines typed in a foreign currency line by line at the rate in force on the date. Refuses when there is no rate, or it is too old. */
    public Conv convert(AccContext.Ctx c, String cur, String date, List<JournalRules.LineIn> lines) {
        String base = periods.settings(c).getBaseCurrency();
        JournalRules.Checked inForeign = JournalRules.check(lines, cur);           // balances in the foreign currency, at its scale
        AccExchangeRate rate = rateOn(c, cur, date);
        List<JournalRules.LineIn> in = inForeign.lines();
        List<BigDecimal[]> amounts = new ArrayList<>();
        BigDecimal[] bd = new BigDecimal[in.size()], bc = new BigDecimal[in.size()];
        BigDecimal debits = BigDecimal.ZERO, credits = BigDecimal.ZERO;
        for (int i = 0; i < in.size(); i++) {
            JournalRules.LineIn l = in.get(i);
            bd[i] = l.debit().signum() > 0 ? toBase(l.debit(), rate.getRate(), base) : BigDecimal.ZERO;
            bc[i] = l.credit().signum() > 0 ? toBase(l.credit(), rate.getRate(), base) : BigDecimal.ZERO;
            debits = debits.add(bd[i]); credits = credits.add(bc[i]);
            amounts.add(new BigDecimal[]{ l.debit().signum() > 0 ? l.debit() : null, l.credit().signum() > 0 ? l.credit() : null });
        }
        BigDecimal diff = debits.subtract(credits), unit = BigDecimal.ONE.movePointLeft(AccMoney.digits(base));
        BigDecimal rounding = null;
        if (diff.signum() != 0) {
            if (diff.abs().compareTo(unit.multiply(BigDecimal.valueOf(in.size()))) > 0) throw AccException.conflict("FX_ROUNDING", "The converted amounts differ by more than rounding allows. Check the lines.");
            // Too much debit: raise the biggest credit; too much credit: raise the biggest debit. The foreign amounts stay exactly as typed.
            boolean raiseCredit = diff.signum() > 0;
            int at = -1;
            for (int i = 0; i < in.size(); i++) {
                BigDecimal v = raiseCredit ? bc[i] : bd[i];
                if (v.signum() > 0 && (at < 0 || v.compareTo(raiseCredit ? bc[at] : bd[at]) > 0)) at = i;
            }
            if (at < 0) throw AccException.conflict("FX_ROUNDING", "The converted amounts don't balance and there is no line to carry the rounding.");
            if (raiseCredit) bc[at] = bc[at].add(diff); else bd[at] = bd[at].add(diff.negate());
            rounding = diff.abs();
        }
        List<JournalRules.LineIn> baseLines = new ArrayList<>();
        for (int i = 0; i < in.size(); i++) baseLines.add(new JournalRules.LineIn(in.get(i).accountId(), bd[i], bc[i], in.get(i).description()));
        return new Conv(rate, baseLines, amounts, rounding);
    }

    /** Posts an entry typed in a foreign currency. Lines carry foreign amounts; the stored entry carries both. */
    public AccJournalEntry post(AccContext.Ctx c, String currency, String date, String memo, String reference, String key, List<JournalRules.LineIn> lines) {
        c.require(AccAction.POST_JOURNAL);
        String cur = foreign(c, currency);
        String d = PostingGate.parse(date, "date").toString();
        Conv cv = convert(c, cur, d, lines);
        return journals.postForeign(c, "MANUAL", d, memo, reference, key, cv.baseLines(), new AccJournals.Foreign(cur, cv.rate().getRate(), cv.rate().getDate(), cv.rounding(), cv.amounts()));
    }

    /**
     * How much of a foreign document's base-currency value has been carried out after {@code paidMinor} of {@code totalMinor} has been settled.
     * Worked out from the paid amount alone (not stored), so two receipts at once can never carry out more than the invoice was booked at, and the last one takes the exact remainder.
     */
    public static long carriedMinor(long baseTotalMinor, long totalMinor, long paidMinor) {
        if (paidMinor <= 0) return 0;
        if (paidMinor >= totalMinor) return baseTotalMinor;
        return BigDecimal.valueOf(baseTotalMinor).multiply(BigDecimal.valueOf(paidMinor)).divide(BigDecimal.valueOf(totalMinor), 0, RoundingMode.HALF_UP).longValueExact();
    }

    /** Ids of the unrealised revaluation entries up to a date. A reversal of one is recognised through {@code reversesId}. */
    public Set<String> revaluationIds(AccContext.Ctx c, String upTo) {
        Set<String> ids = new HashSet<>();
        for (AccJournalEntry e : mongo.find(Query.query(org(c).and("kind").in("REVALUATION", "FX_REALISED").and("date").lte(upTo)), AccJournalEntry.class)) ids.add(e.getId());
        return ids;
    }

    public boolean isRevaluation(AccJournalEntry e, Set<String> revaluationIds) {
        // FX_REALISED on a control account only unwinds an earlier revaluation: foreign documents book their own realised difference when they are settled.
        return "REVALUATION".equals(e.getKind()) || "FX_REALISED".equals(e.getKind()) || ("REVERSAL".equals(e.getKind()) && e.getReversesId() != null && revaluationIds.contains(e.getReversesId()));
    }

    /** The account that takes a realised exchange difference when a foreign document is settled: income or expense, postable, active. */
    public AccAccount gainLossAccount(AccContext.Ctx c, String id) {
        AccAccount g = id == null || id.isBlank() ? null : mongo.findOne(Query.query(org(c).and("_id").is(id)), AccAccount.class);
        if (g == null) throw AccException.invalid("GAIN_LOSS_ACCOUNT", "Choose the account that takes the exchange gain or loss. The amount received differs from the amount the invoice was booked at.");
        if (g.isGroup() || !g.isActive() || (!"INCOME".equals(g.getRootType()) && !"EXPENSE".equals(g.getRootType())))
            throw AccException.invalid("GAIN_LOSS_ACCOUNT", "Exchange gains and losses go to an active income or expense account, not " + g.getCode() + " " + g.getName() + ".");
        return g;
    }

    /** {@code unrealised} / {@code realised} are the entry posted by this call, or (when the books were already at the closing rate) the latest one posted for that day; {@code posted...} says which. */
    public record Revaluation(String currency, String asOf, String rate, String rateDate, AccJournalEntry unrealised, boolean unrealisedPosted, AccJournalEntry realised, boolean realisedPosted, AccScheduledReversalInfo reversal) {}
    public record AccScheduledReversalInfo(String on, String status) {}

    /**
     * Revalues every asset and liability account that holds {@code currency} to the rate in force on {@code asOf}. It only ever posts the difference
     * between the books as they are now and the closing rate, so running it again after a late entry posts just the new difference, and running it
     * with nothing new posts nothing (it returns the day's existing entry instead). {@code reverseOn} (optional, after asOf) schedules the unrealised entry to be reversed automatically.
     */
    public Revaluation revalue(AccContext.Ctx c, String currency, String asOf, String unrealisedAccountId, String realisedAccountId, String reverseOn) {
        c.require(AccAction.POST_JOURNAL);
        String cur = foreign(c, currency);
        String base = periods.settings(c).getBaseCurrency();
        String d = PostingGate.parse(asOf, "date").toString();
        if (unrealisedAccountId == null || unrealisedAccountId.isBlank()) throw AccException.invalid("GAIN_LOSS_ACCOUNT", "Choose the account that takes exchange gains and losses.");
        for (String id : new String[]{ unrealisedAccountId, realisedAccountId }) {
            if (id == null || id.isBlank()) continue;
            AccAccount g = mongo.findOne(Query.query(org(c).and("_id").is(id)), AccAccount.class);
            if (g == null) throw AccException.invalid("ACCOUNT_UNKNOWN", "The gain/loss account doesn't exist in this workspace.");
            if (!"INCOME".equals(g.getRootType()) && !"EXPENSE".equals(g.getRootType()))
                throw AccException.invalid("GAIN_LOSS_ACCOUNT", "Exchange gains and losses go to an income or expense account, not " + g.getCode() + " " + g.getName() + ".");
        }
        AccExchangeRate rate = rateOn(c, cur, d);

        Map<String, BigDecimal> foreignBal = new LinkedHashMap<>(), baseBal = new LinkedHashMap<>();
        for (AccJournalEntry e : mongo.find(Query.query(org(c).and("foreignCurrency").is(cur).and("date").lte(d)), AccJournalEntry.class)) {
            for (AccJournalEntry.Line l : e.getLines()) {
                if (!"ASSET".equals(l.getRootType()) && !"LIABILITY".equals(l.getRootType())) continue;   // income and expense lines are not revalued
                // The bank side of a foreign receipt or payment is a base-currency line with no foreign balance to revalue. Earlier revaluation entries
                // carry no foreign amounts either, but they do move base values, so they still count.
                if (l.getForeignDebit() == null && l.getForeignCredit() == null && !"REVALUATION".equals(e.getKind()) && !"FX_REALISED".equals(e.getKind()) && !"REVERSAL".equals(e.getKind())) continue;
                BigDecimal fd = nz(l.getForeignDebit()).subtract(nz(l.getForeignCredit()));
                BigDecimal bd = nz(l.getDebit()).subtract(nz(l.getCredit()));
                foreignBal.merge(l.getAccountId(), fd, BigDecimal::add);
                baseBal.merge(l.getAccountId(), bd, BigDecimal::add);
            }
        }
        List<JournalRules.LineIn> unreal = new ArrayList<>(), real = new ArrayList<>();
        BigDecimal netUnreal = BigDecimal.ZERO, netReal = BigDecimal.ZERO;
        for (String acc : foreignBal.keySet()) {
            BigDecimal f = foreignBal.get(acc), b = baseBal.get(acc);
            boolean settled = f.signum() == 0;
            BigDecimal adj = (settled ? BigDecimal.ZERO : toBase(f, rate.getRate(), base)).subtract(b);
            if (adj.signum() == 0) continue;
            JournalRules.LineIn line = adj.signum() > 0 ? new JournalRules.LineIn(acc, adj, BigDecimal.ZERO, "Revaluation at " + rate.getRate().toPlainString())
                                                        : new JournalRules.LineIn(acc, BigDecimal.ZERO, adj.negate(), "Revaluation at " + rate.getRate().toPlainString());
            if (settled) { real.add(line); netReal = netReal.add(adj); } else { unreal.add(line); netUnreal = netUnreal.add(adj); }
        }
        String realAcc = realisedAccountId == null || realisedAccountId.isBlank() ? unrealisedAccountId : realisedAccountId;
        AccJournals.Foreign tag = new AccJournals.Foreign(cur, rate.getRate(), rate.getDate(), null, null);
        AccJournalEntry u = unreal.isEmpty() ? latest(c, "REVALUATION", cur, d) : journals.postForeign(c, "REVALUATION", d, "Revaluation of " + cur + " balances at " + d, cur, "fx-reval:" + cur + ":" + d + ":" + count(c, "REVALUATION", cur, d), withGainLoss(unreal, unrealisedAccountId, netUnreal), tag);
        AccJournalEntry r = real.isEmpty() ? latest(c, "FX_REALISED", cur, d) : journals.postForeign(c, "FX_REALISED", d, "Realised exchange difference on settled " + cur + " balances at " + d, cur, "fx-real:" + cur + ":" + d + ":" + count(c, "FX_REALISED", cur, d), withGainLoss(real, realAcc, netReal), tag);
        AccScheduledReversalInfo rev = null;
        if (u != null && reverseOn != null && !reverseOn.isBlank()) { var s = reversals.schedule(c, u.getId(), reverseOn); rev = new AccScheduledReversalInfo(s.getReverseOn(), s.getStatus()); }
        return new Revaluation(cur, d, rate.getRate().toPlainString(), rate.getDate(), u, !unreal.isEmpty(), r, !real.isEmpty(), rev);
    }

    private long count(AccContext.Ctx c, String kind, String cur, String date) {
        return mongo.count(Query.query(org(c).and("kind").is(kind).and("foreignCurrency").is(cur).and("date").is(date)), AccJournalEntry.class);
    }

    private AccJournalEntry latest(AccContext.Ctx c, String kind, String cur, String date) {
        return mongo.findOne(Query.query(org(c).and("kind").is(kind).and("foreignCurrency").is(cur).and("date").is(date)).with(Sort.by(Sort.Direction.DESC, "number")), AccJournalEntry.class);
    }

    private static BigDecimal nz(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    /** The offset to the gain/loss account: the opposite of everything adjusted. */
    private static List<JournalRules.LineIn> withGainLoss(List<JournalRules.LineIn> lines, String gainLossAccount, BigDecimal netAdjustment) {
        List<JournalRules.LineIn> out = new ArrayList<>(lines);
        if (netAdjustment.signum() > 0) out.add(new JournalRules.LineIn(gainLossAccount, BigDecimal.ZERO, netAdjustment, "Exchange gain / loss"));
        else if (netAdjustment.signum() < 0) out.add(new JournalRules.LineIn(gainLossAccount, netAdjustment.negate(), BigDecimal.ZERO, "Exchange gain / loss"));
        return out;
    }
}
