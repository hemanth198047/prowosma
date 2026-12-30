package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.AccAction;
import com.prowosma.backend.accounting.core.AccException;
import com.prowosma.backend.accounting.model.AccJournalEntry;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/**
 * ACC-012 stored period balances. For every month that lies wholly on or before the period lock date, the debit and credit totals per account are kept in
 * {@code acc_period_balances}, together with the number of entries and the grand totals they came from. Reports that need "everything up to a date" (trial balance, balance sheet)
 * then add up those stored months and only aggregate the entries after them. A stored month is used only while it is VALID, contiguous from the first month, and on or before the lock date.
 * It becomes STALE as soon as an entry is inserted into it, and {@link #verify} recomputes every stored month from the ledger and reports any difference. {@link #rebuild} is the controlled
 * way to (re)create months, and is also the backfill. Nothing here changes the ledger.
 */
@Service
public class AccBalances {
    static final String COLL = "acc_period_balances";
    private final MongoTemplate mongo; private final AccPeriods periods;
    public AccBalances(MongoTemplate mongo, AccPeriods periods) { this.mongo = mongo; this.periods = periods; }

    private static BigDecimal money(Object o) { return o == null ? BigDecimal.ZERO : o instanceof org.bson.types.Decimal128 d ? d.bigDecimalValue() : new BigDecimal(String.valueOf(o)); }
    private static org.bson.types.Decimal128 dec(BigDecimal v) { return new org.bson.types.Decimal128(v); }
    private static String id(String org, String month) { return org + ":" + month; }
    private static String lastDay(String month) { return YearMonth.parse(month).atEndOfMonth().toString(); }

    /** What one month holds, straight from the ledger: per account [debit, credit], entry count and grand totals. */
    private Document compute(String org, String month) {
        String from = month + "-01", to = lastDay(month);
        Criteria cr = new Criteria().andOperator(Criteria.where("organizationId").is(org), Criteria.where("date").gte(from), Criteria.where("date").lte(to));
        List<Document> g = mongo.aggregate(Aggregation.newAggregation(Aggregation.match(cr), Aggregation.unwind("lines"),
                Aggregation.group("lines.accountId").sum("lines.debit").as("d").sum("lines.credit").as("c")), AccJournalEntry.class, Document.class).getMappedResults();
        Document accounts = new Document(); BigDecimal td = BigDecimal.ZERO, tc = BigDecimal.ZERO;
        for (Document x : g) { BigDecimal d = money(x.get("d")), c = money(x.get("c")); accounts.append(x.getString("_id"), new Document("d", dec(d)).append("c", dec(c))); td = td.add(d); tc = tc.add(c); }
        long entries = mongo.count(Query.query(cr), AccJournalEntry.class);
        return new Document("accounts", accounts).append("entryCount", entries).append("totalDebit", dec(td)).append("totalCredit", dec(tc));
    }

    private String firstMonth(String org) {
        AccJournalEntry e = mongo.findOne(Query.query(Criteria.where("organizationId").is(org)).with(Sort.by("date")).limit(1), AccJournalEntry.class);
        return e == null ? null : e.getDate().substring(0, 7);
    }

    /** Months that may be stored: from the first entry's month to the last month that ends on or before the lock date. */
    private List<String> eligible(AccContext.Ctx c) {
        String lock = periods.settings(c).getPeriodLockDate();
        if (lock == null) throw AccException.conflict("NO_LOCK_DATE", "Set the period lock date first. Only months on or before it can be stored, because nothing can be posted into them.");
        String first = firstMonth(c.org());
        if (first == null) return List.of();
        List<String> out = new ArrayList<>();
        LocalDate lockD = LocalDate.parse(lock);
        for (YearMonth m = YearMonth.parse(first); !m.atEndOfMonth().isAfter(lockD); m = m.plusMonths(1)) out.add(m.toString());
        return out;
    }

    /** Stores (or re-stores) the balances of every eligible month, oldest first. Safe to repeat; each month is replaced as one write. */
    public Map<String, Object> rebuild(AccContext.Ctx c) {
        c.require(AccAction.MANAGE_PERIODS);
        List<String> months = eligible(c);
        int built = 0;
        for (String m : months) {
            Document d = compute(c.org(), m);
            d.append("_id", id(c.org(), m)).append("organizationId", c.org()).append("month", m).append("state", "VALID").append("builtAt", new Date()).append("builtBy", c.email());
            mongo.save(d, COLL); built++;
        }
        // months beyond the lock date, or from an earlier longer history, are not trusted any more
        mongo.remove(Query.query(Criteria.where("organizationId").is(c.org()).and("month").nin(months.isEmpty() ? List.of("") : months)), COLL);
        mongo.insert(new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("module", "accounting").append("type", "BALANCES").append("action", "BALANCES_REBUILT").append("by", c.email()).append("at", new Date()).append("note", built + " months"), "ops_audit");
        return status(c);
    }

    public Map<String, Object> status(AccContext.Ctx c) {
        c.require(AccAction.READ);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Document d : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())).with(Sort.by("month")), Document.class, COLL)) {
            Map<String, Object> m = new LinkedHashMap<>(); m.put("month", d.getString("month")); m.put("state", d.getString("state")); m.put("entryCount", d.get("entryCount")); m.put("totalDebit", money(d.get("totalDebit"))); m.put("builtAt", d.get("builtAt")); rows.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>(); out.put("months", rows); out.put("coveredThrough", coveredThrough(c)); out.put("lockDate", periods.settings(c).getPeriodLockDate());
        return out;
    }

    /** Recomputes every stored month from the ledger and compares. A month that differs is marked STALE (no longer used) and listed. */
    public Map<String, Object> verify(AccContext.Ctx c) {
        c.require(AccAction.MANAGE_PERIODS);
        List<String> bad = new ArrayList<>(); int checked = 0;
        for (Document d : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())).with(Sort.by("month")), Document.class, COLL)) {
            checked++;
            Document fresh = compute(c.org(), d.getString("month"));
            boolean same = money(fresh.get("totalDebit")).compareTo(money(d.get("totalDebit"))) == 0 && money(fresh.get("totalCredit")).compareTo(money(d.get("totalCredit"))) == 0 && Objects.equals(fresh.get("entryCount"), d.get("entryCount")) && sameAccounts((Document) fresh.get("accounts"), (Document) d.get("accounts"));
            if (!same) { bad.add(d.getString("month")); mongo.updateFirst(Query.query(Criteria.where("_id").is(d.getString("_id"))), new Update().set("state", "STALE"), COLL); }
        }
        return Map.of("checked", checked, "differences", bad, "ok", bad.isEmpty());
    }

    private static boolean sameAccounts(Document a, Document b) {
        if (!a.keySet().equals(b.keySet())) return false;
        for (String k : a.keySet()) { Document x = (Document) a.get(k), y = (Document) b.get(k); if (money(x.get("d")).compareTo(money(y.get("d"))) != 0 || money(x.get("c")).compareTo(money(y.get("c"))) != 0) return false; }
        return true;
    }

    private List<Document> usable(AccContext.Ctx c) {
        String lock = periods.settings(c).getPeriodLockDate();
        if (lock == null) return List.of();
        String first = firstMonth(c.org());
        if (first == null) return List.of();
        List<Document> out = new ArrayList<>();
        YearMonth expect = YearMonth.parse(first);
        for (Document d : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())).with(Sort.by("month")), Document.class, COLL)) {
            if (!"VALID".equals(d.getString("state")) || !d.getString("month").equals(expect.toString()) || expect.atEndOfMonth().toString().compareTo(lock) > 0) break;
            out.add(d); expect = expect.plusMonths(1);
        }
        return out;
    }

    /** The last day the stored months cover, or null when none can be used. */
    public String coveredThrough(AccContext.Ctx c) { List<Document> u = usable(c); return u.isEmpty() ? null : lastDay(u.get(u.size() - 1).getString("month")); }

    /** Debit minus credit per account for everything dated on or before {@code to}: stored months plus the entries after them. */
    public Map<String, BigDecimal> netUpTo(AccContext.Ctx c, String to, java.util.function.Function<Criteria, Map<String, BigDecimal>> aggregate) {
        Map<String, BigDecimal> out = new HashMap<>();
        String covered = null;
        for (Document d : usable(c)) {
            String end = lastDay(d.getString("month"));
            if (end.compareTo(to) > 0) break;
            covered = end;
            for (String k : ((Document) d.get("accounts")).keySet()) { Document x = (Document) ((Document) d.get("accounts")).get(k); out.merge(k, money(x.get("d")).subtract(money(x.get("c"))), BigDecimal::add); }
        }
        Criteria rest = Criteria.where("organizationId").is(c.org()).and("date").lte(to);
        if (covered != null) rest = new Criteria().andOperator(Criteria.where("organizationId").is(c.org()), Criteria.where("date").gt(covered), Criteria.where("date").lte(to));
        for (Map.Entry<String, BigDecimal> e : aggregate.apply(rest).entrySet()) out.merge(e.getKey(), e.getValue(), BigDecimal::add);
        return out;
    }

    /** Called when an entry is inserted: a stored month it falls in can no longer be trusted. */
    static void touch(MongoTemplate mongo, String org, String date) {
        if (date == null || date.length() < 7) return;
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id(org, date.substring(0, 7))).and("state").is("VALID")), new Update().set("state", "STALE"), COLL);
    }
}
