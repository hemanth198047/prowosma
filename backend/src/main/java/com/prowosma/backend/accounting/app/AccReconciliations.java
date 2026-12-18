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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * Bank reconciliation. The person ticks the ledger lines of a bank or cash account that appear on the statement; the reconciliation completes
 * only when the lines already reconciled plus the ticked ones add up to exactly the statement's closing balance. Cleared lines are marked
 * with a unique index, so concurrent reconciliations can't clear the same line, and the latest reconciliation can be undone.
 */
@Component
public class AccReconciliations {
    private static final int LIMIT = 20_000;
    private final MongoTemplate mongo;
    private final AccPeriods periods;
    private final AccAudit audit;

    public AccReconciliations(MongoTemplate mongo, AccPeriods periods, AccAudit audit) { this.mongo = mongo; this.periods = periods; this.audit = audit; }

    private static Criteria org(AccContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    public record Candidate(String entryId, int lineIndex, String entryLabel, String date, String memo, String description, BigDecimal amount) {}
    public record Candidates(AccAccount account, String statementDate, String currency, BigDecimal reconciledBalance, String lastStatementDate, List<Candidate> lines) {}
    public record LineRef(String entryId, int lineIndex) {}

    private AccAccount bankAccount(AccContext.Ctx c, String accountId) {
        AccAccount a = accountId == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(accountId)), AccAccount.class);
        if (a == null) throw AccException.notFound("account");
        if (a.isGroup() || !"ASSET".equals(a.getRootType())) throw AccException.invalid("NOT_BANK", "Only a bank or cash account (an asset account that isn't a group) can be reconciled.");
        return a;
    }

    private BigDecimal reconciled(AccContext.Ctx c, String accountId) {
        BigDecimal sum = BigDecimal.ZERO;
        for (AccClearedLine l : mongo.find(Query.query(org(c).and("accountId").is(accountId)), AccClearedLine.class)) sum = sum.add(l.getAmount());
        return sum;
    }

    private AccReconciliation latest(AccContext.Ctx c, String accountId) {
        return mongo.findOne(Query.query(org(c).and("accountId").is(accountId).and("status").is("COMPLETED")).with(Sort.by(Sort.Order.desc("statementDate"), Sort.Order.desc("createdAt"))), AccReconciliation.class);
    }

    public Candidates candidates(AccContext.Ctx c, String accountId, String statementDate) {
        c.require(AccAction.READ);
        AccAccount a = bankAccount(c, accountId);
        String day = PostingGate.parse(statementDate, "statement date").toString();
        String cur = periods.settings(c).getBaseCurrency();
        Criteria cr = org(c).and("lines.accountId").is(accountId).and("date").lte(day);
        if (mongo.count(Query.query(cr), AccJournalEntry.class) > LIMIT) throw AccException.conflict("TOO_LARGE", "This account has too many entries to reconcile at once. Choose an earlier statement date.");
        Set<String> done = new HashSet<>();
        for (AccClearedLine l : mongo.find(Query.query(org(c).and("accountId").is(accountId)), AccClearedLine.class)) done.add(l.getEntryId() + "#" + l.getLineIndex());
        List<Candidate> out = new ArrayList<>();
        for (AccJournalEntry e : mongo.find(Query.query(cr).with(Sort.by(Sort.Order.asc("date"), Sort.Order.asc("number"))), AccJournalEntry.class)) {
            for (int i = 0; i < e.getLines().size(); i++) {
                AccJournalEntry.Line l = e.getLines().get(i);
                if (!accountId.equals(l.getAccountId()) || done.contains(e.getId() + "#" + i)) continue;
                out.add(new Candidate(e.getId(), i, e.getLabel(), e.getDate(), e.getMemo(), l.getDescription(), AccMoney.fit(l.getDebit().subtract(l.getCredit()), cur)));
            }
        }
        AccReconciliation last = latest(c, accountId);
        return new Candidates(a, day, cur, AccMoney.fit(reconciled(c, accountId), cur), last == null ? null : last.getStatementDate(), out);
    }

    public AccReconciliation complete(AccContext.Ctx c, String accountId, String statementDate, BigDecimal statementBalance, List<LineRef> refs) {
        c.require(AccAction.POST_JOURNAL);
        AccAccount a = bankAccount(c, accountId);
        String day = PostingGate.parse(statementDate, "statement date").toString();
        String cur = periods.settings(c).getBaseCurrency();
        if (statementBalance == null) throw AccException.invalid("BALANCE", "Enter the statement's closing balance.");
        BigDecimal closing = AccMoney.exact(statementBalance, cur);
        if (refs == null || refs.isEmpty()) throw AccException.invalid("LINES", "Tick at least one line that appears on the statement.");
        if (refs.size() > 2000) throw AccException.invalid("LINES", "A reconciliation is limited to 2,000 lines.");
        AccReconciliation prev = latest(c, accountId);
        if (prev != null && day.compareTo(prev.getStatementDate()) < 0)
            throw AccException.invalid("STATEMENT_DATE", "The statement date can't be before the last reconciled statement (" + prev.getStatementDate() + "). Undo that one first.");

        Map<String, AccJournalEntry> entries = new HashMap<>();
        Set<String> seen = new LinkedHashSet<>();
        List<AccReconciliation.Item> items = new ArrayList<>();
        BigDecimal cleared = BigDecimal.ZERO;
        for (LineRef r : refs) {
            if (r == null || r.entryId() == null) throw AccException.invalid("LINES", "A ticked line is missing its entry.");
            if (!seen.add(r.entryId() + "#" + r.lineIndex())) throw AccException.invalid("LINES", "The same line was ticked twice.");
            AccJournalEntry e = entries.computeIfAbsent(r.entryId(), id -> mongo.findOne(Query.query(org(c).and("_id").is(id)), AccJournalEntry.class));
            if (e == null || r.lineIndex() < 0 || r.lineIndex() >= e.getLines().size() || !accountId.equals(e.getLines().get(r.lineIndex()).getAccountId()))
                throw AccException.invalid("LINES", "A ticked line doesn't belong to this account.");
            if (e.getDate().compareTo(day) > 0) throw AccException.invalid("LINES", e.getLabel() + " is dated after the statement date.");
            AccJournalEntry.Line l = e.getLines().get(r.lineIndex());
            BigDecimal amt = l.getDebit().subtract(l.getCredit());
            AccReconciliation.Item it = new AccReconciliation.Item();
            it.setEntryId(e.getId()); it.setLineIndex(r.lineIndex()); it.setEntryLabel(e.getLabel()); it.setDate(e.getDate()); it.setAmount(amt);
            items.add(it);
            cleared = cleared.add(amt);
        }
        BigDecimal opening = reconciled(c, accountId);
        BigDecimal diff = closing.subtract(opening.add(cleared));
        if (diff.signum() != 0)
            throw AccException.conflict("DIFFERENCE", "The ticked lines don't add up to the statement balance. The difference is " + AccMoney.fit(diff, cur).toPlainString() + ".");

        AccReconciliation rec = new AccReconciliation();
        rec.setId(UUID.randomUUID().toString());
        rec.setOrganizationId(c.org()); rec.setAccountId(accountId); rec.setAccountCode(a.getCode()); rec.setAccountName(a.getName());
        rec.setStatementDate(day); rec.setStatementBalance(closing); rec.setOpeningBalance(AccMoney.fit(opening, cur)); rec.setClearedTotal(AccMoney.fit(cleared, cur));
        rec.setItems(items); rec.setCreatedBy(c.email()); rec.setCreatedAt(Instant.now());
        List<String> marked = new ArrayList<>();
        try {
            for (AccReconciliation.Item it : items) {
                AccClearedLine m = new AccClearedLine();
                m.setOrganizationId(c.org()); m.setAccountId(accountId); m.setEntryId(it.getEntryId()); m.setLineIndex(it.getLineIndex()); m.setReconciliationId(rec.getId()); m.setAmount(it.getAmount());
                m = mongo.insert(m);
                marked.add(m.getId());
            }
            rec = mongo.insert(rec);
        } catch (DuplicateKeyException dup) {
            mongo.remove(Query.query(Criteria.where("reconciliationId").is(rec.getId())), AccClearedLine.class);
            throw AccException.conflict("ALREADY_CLEARED", "One of those lines was reconciled by someone else a moment ago. Reload and try again.");
        } catch (RuntimeException ex) {
            mongo.remove(Query.query(Criteria.where("reconciliationId").is(rec.getId())), AccClearedLine.class);
            throw ex;
        }
        audit.record(c, "RECONCILED", "ACCOUNT", accountId, Map.of("statementDate", day, "lines", String.valueOf(items.size())));
        return rec;
    }

    public List<AccReconciliation> history(AccContext.Ctx c, String accountId) {
        c.require(AccAction.READ);
        bankAccount(c, accountId);
        return mongo.find(Query.query(org(c).and("accountId").is(accountId)).with(Sort.by(Sort.Order.desc("statementDate"), Sort.Order.desc("createdAt"))).limit(100), AccReconciliation.class);
    }

    /** Only the most recent completed reconciliation of an account can be undone, so the reconciled balance always rests on an unbroken chain. */
    public AccReconciliation undo(AccContext.Ctx c, String id) {
        c.require(AccAction.MANAGE_PERIODS);
        AccReconciliation r = id == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(id)), AccReconciliation.class);
        if (r == null) throw AccException.notFound("reconciliation");
        if (!"COMPLETED".equals(r.getStatus())) throw AccException.conflict("NOT_ACTIVE", "This reconciliation was already undone.");
        AccReconciliation last = latest(c, r.getAccountId());
        if (last == null || !last.getId().equals(id)) throw AccException.conflict("NOT_LATEST", "Only the latest reconciliation of an account can be undone.");
        AccReconciliation claimed = mongo.findAndModify(Query.query(org(c).and("_id").is(id).and("status").is("COMPLETED")),
                new Update().set("status", "UNDONE").set("undoneBy", c.email()).set("undoneAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), AccReconciliation.class);
        if (claimed == null) throw AccException.conflict("NOT_ACTIVE", "This reconciliation was already undone.");
        mongo.remove(Query.query(Criteria.where("reconciliationId").is(id)), AccClearedLine.class);
        audit.record(c, "RECONCILIATION_UNDONE", "ACCOUNT", r.getAccountId(), Map.of("statementDate", r.getStatementDate()));
        return claimed;
    }
}
