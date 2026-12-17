package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.*;
import com.prowosma.backend.accounting.model.AccAccount;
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
 * Both reports read every matching entry in memory and refuse above {@link #LIMIT}: fine for a foundation, to be replaced by database
 * aggregation or a read model before large ledgers are claimed. See docs/platform/DECISIONS.md.
 */
@Component
public class AccReports {
    public static final int LIMIT = 50_000;
    private final MongoTemplate mongo;

    private final AccPeriods periods;

    public AccReports(MongoTemplate mongo, AccPeriods periods) { this.mongo = mongo; this.periods = periods; }

    public record LedgerRow(String date, String label, String entryId, String memo, String description, BigDecimal debit, BigDecimal credit, BigDecimal balance) {}
    public record Ledger(AccAccount account, String from, String to, BigDecimal opening, List<LedgerRow> rows, BigDecimal totalDebit, BigDecimal totalCredit, BigDecimal closing) {}
    public record TbRow(String accountId, String code, String name, String rootType, BigDecimal debit, BigDecimal credit) {}
    public record TrialBalance(String asOf, String currency, List<TbRow> rows, BigDecimal totalDebit, BigDecimal totalCredit, boolean balanced) {}

    public record StmtRow(String accountId, String code, String name, BigDecimal amount) {}
    public record Section(String rootType, List<StmtRow> rows, BigDecimal total) {}
    public record ProfitAndLoss(String from, String to, String currency, Section income, Section expense, BigDecimal netProfit) {}
    /** earnings = income minus expense up to the date, shown inside equity until a period-closing entry moves it (not built yet). */
    public record BalanceSheet(String asOf, String currency, Section assets, Section liabilities, Section equity, BigDecimal earnings, BigDecimal totalLiabilitiesAndEquity, boolean balanced) {}

    private static Criteria org(AccContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    public Ledger generalLedger(AccContext.Ctx c, String accountId, String from, String to) {
        c.require(AccAction.READ);
        AccAccount a = accountId == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(accountId)), AccAccount.class);
        if (a == null) throw AccException.notFound("account");
        String f = from == null || from.isBlank() ? "0000-01-01" : PostingGate.parse(from, "from date").toString();
        String t = to == null || to.isBlank() ? LocalDate.now().toString() : PostingGate.parse(to, "to date").toString();
        if (f.compareTo(t) > 0) throw AccException.invalid("RANGE", "The from date is after the to date.");
        Query q = Query.query(org(c).and("lines.accountId").is(accountId).and("date").lte(t)).with(Sort.by(Sort.Order.asc("date"), Sort.Order.asc("number")));
        if (mongo.count(Query.query(org(c).and("lines.accountId").is(accountId).and("date").lte(t)), AccJournalEntry.class) > LIMIT)
            throw AccException.conflict("TOO_LARGE", "This account has too many entries for one report. Narrow the 'to' date.");
        String cur = periods.settings(c).getBaseCurrency();
        boolean debitNormal = AccRootType.parse(a.getRootType()).debitNormal();
        BigDecimal opening = BigDecimal.ZERO, running = BigDecimal.ZERO, td = BigDecimal.ZERO, tc = BigDecimal.ZERO;
        List<LedgerRow> rows = new ArrayList<>();
        for (AccJournalEntry e : mongo.find(q, AccJournalEntry.class)) {
            for (AccJournalEntry.Line l : e.getLines()) {
                if (!accountId.equals(l.getAccountId())) continue;
                BigDecimal net = l.getDebit().subtract(l.getCredit());
                BigDecimal natural = debitNormal ? net : net.negate();
                if (e.getDate().compareTo(f) < 0) { opening = opening.add(natural); running = running.add(natural); continue; }
                running = running.add(natural); td = td.add(l.getDebit()); tc = tc.add(l.getCredit());
                rows.add(new LedgerRow(e.getDate(), e.getLabel(), e.getId(), e.getMemo(), l.getDescription(), AccMoney.fit(l.getDebit(), cur), AccMoney.fit(l.getCredit(), cur), AccMoney.fit(running, cur)));
            }
        }
        return new Ledger(a, f, t, AccMoney.fit(opening, cur), rows, AccMoney.fit(td, cur), AccMoney.fit(tc, cur), AccMoney.fit(running, cur));
    }

    public TrialBalance trialBalance(AccContext.Ctx c, String asOf, boolean includeZero) {
        c.require(AccAction.READ);
        String t = asOf == null || asOf.isBlank() ? LocalDate.now().toString() : PostingGate.parse(asOf, "as-of date").toString();
        Criteria cr = org(c).and("date").lte(t);
        if (mongo.count(Query.query(cr), AccJournalEntry.class) > LIMIT) throw AccException.conflict("TOO_LARGE", "There are too many entries for one report. Choose an earlier date.");
        Map<String, BigDecimal> net = new HashMap<>();
        String currency = periods.settings(c).getBaseCurrency();
        for (AccJournalEntry e : mongo.find(Query.query(cr), AccJournalEntry.class)) {
            for (AccJournalEntry.Line l : e.getLines()) net.merge(l.getAccountId(), l.getDebit().subtract(l.getCredit()), BigDecimal::add);
        }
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
        if (mongo.count(Query.query(cr), AccJournalEntry.class) > LIMIT) throw AccException.conflict("TOO_LARGE", "There are too many entries for one report. Narrow the dates.");
        Map<String, BigDecimal> out = new HashMap<>();
        for (AccJournalEntry e : mongo.find(Query.query(cr), AccJournalEntry.class)) {
            // A profit-and-loss report shows the year's trading, so the closing entry and its reversal are left out of it.
            if (closing.contains(e.getId()) || (e.getReversesId() != null && closing.contains(e.getReversesId()))) continue;
            for (AccJournalEntry.Line l : e.getLines()) {
                AccAccount a = accounts.get(l.getAccountId());
                if (a == null) continue;
                BigDecimal net = l.getDebit().subtract(l.getCredit());
                out.merge(a.getId(), AccRootType.parse(a.getRootType()).debitNormal() ? net : net.negate(), BigDecimal::add);
            }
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
}
