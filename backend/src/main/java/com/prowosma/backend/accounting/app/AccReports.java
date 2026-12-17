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
}
