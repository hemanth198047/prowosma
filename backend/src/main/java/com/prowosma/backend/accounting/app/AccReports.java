package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.*;
import com.prowosma.backend.accounting.model.AccAccount;
import com.prowosma.backend.accounting.model.AccClearedLine;
import com.prowosma.backend.accounting.model.AccJournalEntry;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/**
 * Reports computed straight from the posted entries (there is no separately stored balance that could drift from them).
 * Every report is added up by the database or streamed one entry at a time, so no report is capped by the number of entries (LIMIT is kept only for callers that still read it). Database
 * aggregation or a read model before large ledgers are claimed. See docs/platform/DECISIONS.md.
 */
@Component
public class AccReports {
    public static final int LIMIT = 50_000;
    private final MongoTemplate mongo;

    private final AccPeriods periods;

    private final AccBalances balances;
    public AccReports(MongoTemplate mongo, AccPeriods periods, AccBalances balances) { this.mongo = mongo; this.periods = periods; this.balances = balances; }

    public record LedgerRow(String date, String label, String entryId, String memo, String description, BigDecimal debit, BigDecimal credit, BigDecimal balance) {}
    /** {@code rows} is one page; {@code totalRows} counts every row in the range, so {@code page * size < totalRows} means there are more. Totals and closing cover the whole range, not just the page. */
    public record Ledger(AccAccount account, String from, String to, BigDecimal opening, List<LedgerRow> rows, BigDecimal totalDebit, BigDecimal totalCredit, BigDecimal closing, long totalRows, int page, int size) {}
    public static final int DEFAULT_PAGE_SIZE = 1000, MAX_PAGE_SIZE = 5000;
    public record TbRow(String accountId, String code, String name, String rootType, BigDecimal debit, BigDecimal credit) {}
    public record TrialBalance(String asOf, String currency, List<TbRow> rows, BigDecimal totalDebit, BigDecimal totalCredit, boolean balanced) {}

    public record StmtRow(String accountId, String code, String name, BigDecimal amount) {}
    public record Section(String rootType, List<StmtRow> rows, BigDecimal total) {}
    public record ProfitAndLoss(String from, String to, String currency, Section income, Section expense, BigDecimal netProfit) {}
    /** earnings = income minus expense up to the date, shown inside equity until a period-closing entry moves it (not built yet). */
    public record BalanceSheet(String asOf, String currency, Section assets, Section liabilities, Section equity, BigDecimal earnings, BigDecimal totalLiabilitiesAndEquity, boolean balanced) {}

    private static Criteria org(AccContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    public Ledger generalLedger(AccContext.Ctx c, String accountId, String from, String to) { return generalLedger(c, accountId, from, to, 0, MAX_PAGE_SIZE); }

    /**
     * One page (0-based) of an account's ledger. The entries are streamed from the database in date order and only the rows of the requested page are kept, so the size of the ledger
     * no longer matters; the opening balance is added up by the database. Totals and the closing balance always cover the whole range.
     */
    public Ledger generalLedger(AccContext.Ctx c, String accountId, String from, String to, int page, int size) {
        c.require(AccAction.READ);
        AccAccount a = accountId == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(accountId)), AccAccount.class);
        if (a == null) throw AccException.notFound("account");
        String f = from == null || from.isBlank() ? "0000-01-01" : PostingGate.parse(from, "from date").toString();
        String t = to == null || to.isBlank() ? LocalDate.now().toString() : PostingGate.parse(to, "to date").toString();
        if (f.compareTo(t) > 0) throw AccException.invalid("RANGE", "The from date is after the to date.");
        if (page < 0) throw AccException.invalid("PAGE", "The page can't be negative.");
        int sz = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        String cur = periods.settings(c).getBaseCurrency();
        boolean debitNormal = AccRootType.parse(a.getRootType()).debitNormal();
        BigDecimal rawOpening = netByAccount(org(c).and("lines.accountId").is(accountId).and("date").lt(f), null).getOrDefault(accountId, BigDecimal.ZERO);
        BigDecimal opening = debitNormal ? rawOpening : rawOpening.negate(), running = opening, td = BigDecimal.ZERO, tc = BigDecimal.ZERO;
        List<LedgerRow> rows = new ArrayList<>();
        long seen = 0, start = (long) page * sz;
        Query q = Query.query(org(c).and("lines.accountId").is(accountId).and("date").gte(f).lte(t)).with(Sort.by(Sort.Order.asc("date"), Sort.Order.asc("number")));
        try (java.util.stream.Stream<AccJournalEntry> stream = mongo.stream(q, AccJournalEntry.class)) {
            java.util.Iterator<AccJournalEntry> it = stream.iterator();
            while (it.hasNext()) {
                AccJournalEntry e = it.next();
                for (AccJournalEntry.Line l : e.getLines()) {
                    if (!accountId.equals(l.getAccountId())) continue;
                    BigDecimal net = l.getDebit().subtract(l.getCredit());
                    running = running.add(debitNormal ? net : net.negate()); td = td.add(l.getDebit()); tc = tc.add(l.getCredit());
                    if (seen >= start && rows.size() < sz) rows.add(new LedgerRow(e.getDate(), e.getLabel(), e.getId(), e.getMemo(), l.getDescription(), AccMoney.fit(l.getDebit(), cur), AccMoney.fit(l.getCredit(), cur), AccMoney.fit(running, cur)));
                    seen++;
                }
            }
        }
        return new Ledger(a, f, t, AccMoney.fit(opening, cur), rows, AccMoney.fit(td, cur), AccMoney.fit(tc, cur), AccMoney.fit(running, cur), seen, page, sz);
    }

    /**
     * Net (debit minus credit) per account for the entries matching {@code cr}, added up by the database instead of read into memory, so the size of the ledger no longer limits the report.
     * Entries whose id or reversed-entry id is in {@code leaveOut} are skipped.
     */
    private Map<String, BigDecimal> netByAccount(Criteria cr, java.util.Collection<String> leaveOut) {
        List<Criteria> all = new ArrayList<>(); all.add(cr);
        if (leaveOut != null && !leaveOut.isEmpty()) { all.add(Criteria.where("_id").nin(leaveOut)); all.add(Criteria.where("reversesId").nin(leaveOut)); }
        org.springframework.data.mongodb.core.aggregation.Aggregation agg = org.springframework.data.mongodb.core.aggregation.Aggregation.newAggregation(
                org.springframework.data.mongodb.core.aggregation.Aggregation.match(new Criteria().andOperator(all.toArray(new Criteria[0]))),
                org.springframework.data.mongodb.core.aggregation.Aggregation.unwind("lines"),
                org.springframework.data.mongodb.core.aggregation.Aggregation.group("lines.accountId").sum("lines.debit").as("d").sum("lines.credit").as("c"));
        Map<String, BigDecimal> out = new HashMap<>();
        for (org.bson.Document d : mongo.aggregate(agg, AccJournalEntry.class, org.bson.Document.class).getMappedResults())
            out.put(d.getString("_id"), money(d.get("d")).subtract(money(d.get("c"))));
        return out;
    }

    public TrialBalance trialBalance(AccContext.Ctx c, String asOf, boolean includeZero) {
        c.require(AccAction.READ);
        String t = asOf == null || asOf.isBlank() ? LocalDate.now().toString() : PostingGate.parse(asOf, "as-of date").toString();
        Map<String, BigDecimal> net = balances.netUpTo(c, t, cr -> netByAccount(cr, null));
        String currency = periods.settings(c).getBaseCurrency();
        List<TbRow> rows = new ArrayList<>();
        BigDecimal td = BigDecimal.ZERO, tc = BigDecimal.ZERO;
        for (AccAccount a : mongo.find(Query.query(org(c)).with(Sort.by("code")), AccAccount.class)) {
            if (a.isGroup()) continue;
            BigDecimal n = net.getOrDefault(a.getId(), BigDecimal.ZERO);
            if (n.signum() == 0 && !includeZero) continue;
            BigDecimal d = n.signum() > 0 ? n : BigDecimal.ZERO, cc = n.signum() < 0 ? n.negate() : BigDecimal.ZERO;
            td = td.add(d); tc = tc.add(cc);
            rows.add(new TbRow(a.getId(), a.getCode(), a.getName(), a.getRootType(), AccMoney.fit(d, currency), AccMoney.fit(cc, currency)));
        }
        return new TrialBalance(t, currency, rows, AccMoney.fit(td, currency), AccMoney.fit(tc, currency), td.compareTo(tc) == 0);
    }

    /** Natural-direction balance per ledger account for entries dated in [from, to] (from may be null). */
    private Map<String, BigDecimal> naturalBalances(AccContext.Ctx c, String from, String to, Map<String, AccAccount> accounts, boolean excludeClosing) {
        Criteria cr = org(c).and("date").lte(to);
        if (from != null) cr = org(c).andOperator(Criteria.where("date").gte(from), Criteria.where("date").lte(to));
        java.util.Set<String> closing = new java.util.HashSet<>();
        if (excludeClosing) for (AccJournalEntry e : mongo.find(Query.query(org(c).and("kind").is("CLOSING")), AccJournalEntry.class)) closing.add(e.getId());
        Map<String, BigDecimal> out = new HashMap<>();
        if (from == null && !excludeClosing) {
            for (Map.Entry<String, BigDecimal> en : balances.netUpTo(c, to, x -> netByAccount(x, null)).entrySet()) {
                AccAccount a = accounts.get(en.getKey());
                if (a != null) out.merge(a.getId(), AccRootType.parse(a.getRootType()).debitNormal() ? en.getValue() : en.getValue().negate(), BigDecimal::add);
            }
            return out;
        }
        // A profit-and-loss report shows the year's trading, so the closing entry and its reversal are left out of it.
        for (Map.Entry<String, BigDecimal> en : netByAccount(cr, closing).entrySet()) {
            AccAccount a = accounts.get(en.getKey());
            if (a == null) continue;
            out.merge(a.getId(), AccRootType.parse(a.getRootType()).debitNormal() ? en.getValue() : en.getValue().negate(), BigDecimal::add);
        }
        return out;
    }

    private Section section(AccRootType type, Map<String, AccAccount> accounts, Map<String, BigDecimal> bal, String cur) {
        List<StmtRow> rows = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (AccAccount a : accounts.values().stream().sorted(java.util.Comparator.comparing(AccAccount::getCode)).toList()) {
            if (a.isGroup() || !type.name().equals(a.getRootType())) continue;
            BigDecimal v = bal.getOrDefault(a.getId(), BigDecimal.ZERO);
            if (v.signum() == 0) continue;
            total = total.add(v);
            rows.add(new StmtRow(a.getId(), a.getCode(), a.getName(), AccMoney.fit(v, cur)));
        }
        return new Section(type.name(), rows, AccMoney.fit(total, cur));
    }

    private Map<String, AccAccount> accountsById(AccContext.Ctx c) {
        Map<String, AccAccount> m = new java.util.LinkedHashMap<>();
        for (AccAccount a : mongo.find(Query.query(org(c)).with(Sort.by("code")), AccAccount.class)) m.put(a.getId(), a);
        return m;
    }

    public ProfitAndLoss profitAndLoss(AccContext.Ctx c, String from, String to) {
        c.require(AccAction.READ);
        String t = to == null || to.isBlank() ? LocalDate.now().toString() : PostingGate.parse(to, "to date").toString();
        String f = from == null || from.isBlank() ? t.substring(0, 4) + "-01-01" : PostingGate.parse(from, "from date").toString();
        if (f.compareTo(t) > 0) throw AccException.invalid("RANGE", "The from date is after the to date.");
        String cur = periods.settings(c).getBaseCurrency();
        Map<String, AccAccount> accounts = accountsById(c);
        Map<String, BigDecimal> bal = naturalBalances(c, f, t, accounts, true);
        Section inc = section(AccRootType.INCOME, accounts, bal, cur), exp = section(AccRootType.EXPENSE, accounts, bal, cur);
        return new ProfitAndLoss(f, t, cur, inc, exp, AccMoney.fit(inc.total().subtract(exp.total()), cur));
    }

    private static BigDecimal money(Object o) { return o == null ? BigDecimal.ZERO : o instanceof org.bson.types.Decimal128 d ? d.bigDecimalValue() : new BigDecimal(String.valueOf(o)); }

    /**
     * The budget published for a year (from an approved plan in Business planning) against the posted profit and loss, month by month for the months that have
     * ended. The budget lives in the acc_budgets collection; nothing in it is ever posted to the ledger.
     */
    public Map<String, Object> budgetVsActual(AccContext.Ctx c, int year) {
        c.require(AccAction.READ);
        org.bson.Document bud = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + year)), org.bson.Document.class, "acc_budgets");
        if (bud == null) throw AccException.notFound("budget for " + year);
        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal bR = BigDecimal.ZERO, aR = BigDecimal.ZERO, bE = BigDecimal.ZERO, aE = BigDecimal.ZERO;
        for (org.bson.Document m : bud.getList("months", org.bson.Document.class)) {
            java.time.YearMonth ym = java.time.YearMonth.parse(m.getString("calendar"));
            BigDecimal budR = money(m.get("revenue")).setScale(2, java.math.RoundingMode.HALF_UP), budE = money(m.get("expense")).setScale(2, java.math.RoundingMode.HALF_UP);
            Map<String, Object> r = new LinkedHashMap<>(); r.put("month", m.get("month")); r.put("calendar", ym.toString()); r.put("budgetRevenue", budR); r.put("budgetExpense", budE);
            if (ym.atEndOfMonth().isBefore(LocalDate.now())) {
                ProfitAndLoss pl = profitAndLoss(c, ym.atDay(1).toString(), ym.atEndOfMonth().toString());
                BigDecimal ar = pl.income().total(), ae = pl.expense().total();
                r.put("actualRevenue", ar); r.put("actualExpense", ae); r.put("revenueVariance", ar.subtract(budR)); r.put("expenseVariance", ae.subtract(budE));
                bR = bR.add(budR); bE = bE.add(budE); aR = aR.add(ar); aE = aE.add(ae);
            }
            rows.add(r);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("year", year); out.put("planId", bud.getString("planId")); out.put("budgetFrom", bud.getString("planName") + " v" + bud.getInteger("planVersion", 1) + ", scenario " + bud.getString("scenario")); out.put("currency", bud.getString("currency"));
        out.put("months", rows);
        Map<String, Object> to = new LinkedHashMap<>(); to.put("budgetRevenue", bR); to.put("actualRevenue", aR); to.put("budgetExpense", bE); to.put("actualExpense", aE); to.put("revenueVariance", aR.subtract(bR)); to.put("expenseVariance", aE.subtract(bE));
        out.put("toDate", to);
        return out;
    }

    /** Natural-sign amounts per account for a period on an accrual basis (what the ledger says happened in the period). */
    public Map<String, BigDecimal> accrualByAccount(AccContext.Ctx c, String from, String to) {
        c.require(AccAction.READ);
        return naturalBalances(c, from, to, accountsById(c), true);
    }

    /**
     * Natural-sign amounts per account for a period on a cash basis: the counterpart lines of entries that touch a bank or cash account, counted only when every cash line of the entry has been reconciled
     * against a statement. Streamed, so the number of entries doesn't matter. The method is the same one the cash flow statement uses; whether it is the right cash basis for a company is for its accountant (KI-119).
     */
    public Map<String, BigDecimal> cashByAccount(AccContext.Ctx c, String from, String to) {
        c.require(AccAction.READ);
        List<String> cashIds = periods.settings(c).getCashAccountIds() == null ? List.of() : periods.settings(c).getCashAccountIds();
        if (cashIds.isEmpty()) throw AccException.conflict("CASH_NOT_SET", "Choose the bank and cash accounts in Setup before using a cash basis.");
        java.util.Set<String> cash = new java.util.HashSet<>(cashIds), cleared = new java.util.HashSet<>();
        for (AccClearedLine l : mongo.find(Query.query(org(c).and("accountId").in(cash)), AccClearedLine.class)) cleared.add(l.getEntryId() + "#" + l.getLineIndex());
        Map<String, AccAccount> accounts = accountsById(c);
        Map<String, BigDecimal> out = new HashMap<>();
        try (java.util.stream.Stream<AccJournalEntry> stream = mongo.stream(Query.query(org(c).and("lines.accountId").in(cash).and("date").gte(from).lte(to)), AccJournalEntry.class)) {
            java.util.Iterator<AccJournalEntry> it = stream.iterator();
            while (it.hasNext()) {
                AccJournalEntry e = it.next();
                boolean all = true;
                for (int i = 0; i < e.getLines().size(); i++) if (cash.contains(e.getLines().get(i).getAccountId()) && !cleared.contains(e.getId() + "#" + i)) { all = false; break; }
                if (!all) continue;
                for (AccJournalEntry.Line l : e.getLines()) {
                    if (cash.contains(l.getAccountId())) continue;
                    AccAccount a = accounts.get(l.getAccountId()); if (a == null) continue;
                    BigDecimal net = l.getDebit().subtract(l.getCredit());
                    out.merge(l.getAccountId(), AccRootType.parse(a.getRootType()).debitNormal() ? net : net.negate(), BigDecimal::add);
                }
            }
        }
        return out;
    }

    public BalanceSheet balanceSheet(AccContext.Ctx c, String asOf) {
        c.require(AccAction.READ);
        String t = asOf == null || asOf.isBlank() ? LocalDate.now().toString() : PostingGate.parse(asOf, "as-of date").toString();
        String cur = periods.settings(c).getBaseCurrency();
        Map<String, AccAccount> accounts = accountsById(c);
        Map<String, BigDecimal> bal = naturalBalances(c, null, t, accounts, false);
        Section a = section(AccRootType.ASSET, accounts, bal, cur), l = section(AccRootType.LIABILITY, accounts, bal, cur), e = section(AccRootType.EQUITY, accounts, bal, cur);
        BigDecimal earnings = section(AccRootType.INCOME, accounts, bal, cur).total().subtract(section(AccRootType.EXPENSE, accounts, bal, cur).total());
        BigDecimal right = l.total().add(e.total()).add(earnings);
        return new BalanceSheet(t, cur, a, l, e, AccMoney.fit(earnings, cur), AccMoney.fit(right, cur), a.total().compareTo(AccMoney.fit(right, cur)) == 0);
    }

    public record CashRow(String accountId, String code, String name, BigDecimal amount) {}
    public record CashSection(String key, String title, List<CashRow> rows, BigDecimal total) {}
    public record CashFlow(String from, String to, String currency, BigDecimal opening, List<CashSection> sections, BigDecimal netChange, BigDecimal closing, boolean reconciled) {}

    /**
     * Direct-method cash flow. Every entry that touches a cash account is explained by its other lines: for each non-cash line, minus its
     * (debit minus credit) is the cash that moved because of it, and those amounts add up to the entry's net cash movement exactly. Transfers
     * between cash accounts cancel out. Counterparts are grouped as operating (income, expenses, receivables, payables, tax), financing
     * (equity and other liabilities) or investing (other assets). Opening plus net change must equal the cash accounts' closing balance.
     */
    public CashFlow cashFlow(AccContext.Ctx c, String from, String to) {
        c.require(AccAction.READ);
        com.prowosma.backend.accounting.model.AccSettings settings = periods.settings(c);
        List<String> cashIds = settings.getCashAccountIds() == null ? List.of() : settings.getCashAccountIds();
        if (cashIds.isEmpty()) throw AccException.conflict("CASH_NOT_SET", "Choose the bank and cash accounts in Setup before running the cash flow statement.");
        String t = to == null || to.isBlank() ? LocalDate.now().toString() : PostingGate.parse(to, "to date").toString();
        String f = from == null || from.isBlank() ? t.substring(0, 4) + "-01-01" : PostingGate.parse(from, "from date").toString();
        if (f.compareTo(t) > 0) throw AccException.invalid("RANGE", "The from date is after the to date.");
        String cur = settings.getBaseCurrency();
        Map<String, AccAccount> accounts = accountsById(c);
        java.util.Set<String> cash = new java.util.HashSet<>(cashIds);
        java.util.Set<String> operatingControl = new java.util.HashSet<>();
        if (settings.getReceivablesAccountId() != null) operatingControl.add(settings.getReceivablesAccountId());
        if (settings.getPayablesAccountId() != null) operatingControl.add(settings.getPayablesAccountId());
        for (com.prowosma.backend.accounting.model.AccTaxCode tc : mongo.find(Query.query(org(c)), com.prowosma.backend.accounting.model.AccTaxCode.class)) operatingControl.add(tc.getAccountId());

        Criteria cr = org(c).and("lines.accountId").in(cash).and("date").lte(t);
        BigDecimal opening = BigDecimal.ZERO, closing = BigDecimal.ZERO;
        Map<String, BigDecimal> byAccount = new HashMap<>();
        // streamed one entry at a time: memory holds only the per-account totals, so the number of entries doesn't matter
        try (java.util.stream.Stream<AccJournalEntry> stream = mongo.stream(Query.query(cr), AccJournalEntry.class)) {
            java.util.Iterator<AccJournalEntry> it = stream.iterator();
            while (it.hasNext()) {
                AccJournalEntry e = it.next();
                boolean before = e.getDate().compareTo(f) < 0;
                for (AccJournalEntry.Line l : e.getLines()) {
                    BigDecimal net = l.getDebit().subtract(l.getCredit());
                    if (cash.contains(l.getAccountId())) { closing = closing.add(net); if (before) opening = opening.add(net); }
                    else if (!before) byAccount.merge(l.getAccountId(), net.negate(), BigDecimal::add);
                }
            }
        }
        Map<String, List<CashRow>> rows = new java.util.LinkedHashMap<>();
        Map<String, BigDecimal> totals = new HashMap<>();
        for (String k : List.of("OPERATING", "INVESTING", "FINANCING")) { rows.put(k, new ArrayList<>()); totals.put(k, BigDecimal.ZERO); }
        for (AccAccount a : accounts.values().stream().sorted(java.util.Comparator.comparing(AccAccount::getCode)).toList()) {
            BigDecimal v = byAccount.get(a.getId());
            if (v == null || v.signum() == 0) continue;
            String k;
            String forced = settings.getCashFlowClasses() == null ? null : settings.getCashFlowClasses().get(a.getId());
            if (forced != null) k = forced;
            else if (operatingControl.contains(a.getId()) || "INCOME".equals(a.getRootType()) || "EXPENSE".equals(a.getRootType())) k = "OPERATING";
            else if ("ASSET".equals(a.getRootType())) k = "INVESTING";
            else k = "FINANCING";
            rows.get(k).add(new CashRow(a.getId(), a.getCode(), a.getName(), AccMoney.fit(v, cur)));
            totals.merge(k, v, BigDecimal::add);
        }
        String[][] titles = {{"OPERATING", "Operating activities"}, {"INVESTING", "Investing activities"}, {"FINANCING", "Financing activities"}};
        List<CashSection> sections = new ArrayList<>();
        BigDecimal net = BigDecimal.ZERO;
        for (String[] ti : titles) { sections.add(new CashSection(ti[0], ti[1], rows.get(ti[0]), AccMoney.fit(totals.get(ti[0]), cur))); net = net.add(totals.get(ti[0])); }
        BigDecimal opening2 = opening;
        return new CashFlow(f, t, cur, AccMoney.fit(opening2, cur), sections, AccMoney.fit(net, cur), AccMoney.fit(closing, cur), opening2.add(net).compareTo(closing) == 0);
    }
}
