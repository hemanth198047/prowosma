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
 * Credit notes against invoices and debit notes against bills. A note reserves its amount on the document with one atomic conditional
 * update (so notes and payments together can never exceed the total), then posts a journal entry. A failed post releases the reservation.
 */
@Component
public class AccNotes {
    private final MongoTemplate mongo;
    private final AccPeriods periods;
    private final AccJournals journals;
    private final AccAudit audit;
    private AccTax tax;
    @org.springframework.beans.factory.annotation.Autowired public void setTax(AccTax tax) { this.tax = tax; }

    public AccNotes(MongoTemplate mongo, AccPeriods periods, AccJournals journals, AccAudit audit) {
        this.mongo = mongo; this.periods = periods; this.journals = journals; this.audit = audit;
    }

    private static Criteria org(AccContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    public List<AccNote> list(AccContext.Ctx c, String side, String documentId) {
        c.require(AccAction.READ);
        Criteria cr = org(c).and("side").is(side);
        if (documentId != null && !documentId.isBlank()) cr = cr.and("documentId").is(documentId);
        return mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), AccNote.class);
    }

    /** side SALES: credit note against an invoice. side PURCHASE: debit note against a bill. */
    public AccNote create(AccContext.Ctx c, String side, String documentId, String date, BigDecimal amount, String accountId, String taxCodeId, String reason, String idempotencyKey) {
        c.require(AccAction.POST_JOURNAL);
        boolean sales = "SALES".equals(side);
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.trim();
        if (key != null && key.length() > 100) throw AccException.invalid("IDEMPOTENCY_KEY", "The idempotency key is limited to 100 characters.");
        if (key != null) {
            AccNote again = mongo.findOne(Query.query(org(c).and("idempotencyKey").is(key)), AccNote.class);
            if (again != null) {
                if (!again.getDocumentId().equals(documentId) || again.getAmount().compareTo(amount == null ? BigDecimal.ZERO : amount) != 0)
                    throw AccException.conflict("KEY_REUSED", "That idempotency key was already used for a different note.");
                return again;
            }
        }
        // The document, read through a small adapter so both sides share the one reservation path.
        String status, label, partyId, issueDate, docCurrency; long totalMinor;
        if (sales) {
            AccInvoice i = documentId == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(documentId)), AccInvoice.class);
            if (i == null) throw AccException.notFound("invoice");
            if (i.getBaseCurrency() != null) throw AccException.conflict("FOREIGN_DOCUMENT", "This invoice is in " + i.getCurrency() + ". Credit notes against foreign-currency invoices are not supported yet; void the invoice (if nothing is paid) and raise it again.");
            status = i.getStatus(); label = i.getLabel(); partyId = i.getPartyId(); issueDate = i.getIssueDate(); totalMinor = i.getTotalMinor();
        } else {
            AccBill b = documentId == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(documentId)), AccBill.class);
            if (b == null) throw AccException.notFound("bill");
            if (b.getBaseCurrency() != null) throw AccException.conflict("FOREIGN_DOCUMENT", "This bill is in " + b.getCurrency() + ". Debit notes against foreign-currency bills are not supported yet; void the bill (if nothing is paid) and enter it again.");
            status = b.getStatus(); label = b.getLabel(); partyId = b.getPartyId(); issueDate = b.getIssueDate(); totalMinor = b.getTotalMinor();
        }
        String what = sales ? "invoice" : "bill";
        if (!"ISSUED".equals(status)) throw AccException.conflict("DOCUMENT_NOT_POSTED", (sales ? "Credit" : "Debit") + " notes can only be raised against a posted " + what + ".");
        AccSettings s = periods.settings(c);
        String control = sales ? s.getReceivablesAccountId() : s.getPayablesAccountId();
        String cur = s.getBaseCurrency();
        int d = AccMoney.digits(cur);
        if (amount == null) throw AccException.invalid("AMOUNT", "Enter the amount.");
        BigDecimal exact = AccMoney.exact(amount, cur);
        if (exact.signum() <= 0) throw AccException.invalid("AMOUNT", "The amount must be above zero.");
        long minor = exact.movePointRight(d).longValueExact();
        String day = PostingGate.parse(date, "note date").toString();
        if (day.compareTo(issueDate) < 0) throw AccException.invalid("NOTE_DATE", "The note can't be dated before the " + what + " (" + issueDate + ").");
        PostingGate.check(day, periods.gateYears(c), s.getPeriodLockDate());
        AccAccount acct = accountId == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(accountId)), AccAccount.class);
        String want = sales ? "INCOME" : "EXPENSE";
        if (acct == null || acct.isGroup() || !acct.isActive() || !want.equals(acct.getRootType()))
            throw AccException.invalid("NOTE_ACCOUNT", "Choose the " + want.toLowerCase() + " account to adjust.");
        AccTaxCode tc = null; BigDecimal taxAmt = BigDecimal.ZERO;
        if (taxCodeId != null && !taxCodeId.isBlank()) {
            tc = tax.forLine(c, taxCodeId, sales ? "SALES" : "PURCHASE");
            taxAmt = AccTax.taxInside(exact, tc.getRate(), d);
        }
        if (reason == null || reason.isBlank()) throw AccException.invalid("REASON", "Give a reason for the note.");
        if (reason.length() > 500) throw AccException.invalid("REASON", "The reason is limited to 500 characters.");

        // Reserve: one conditional update that only succeeds while the amount still fits.
        Query q = Query.query(org(c).and("_id").is(documentId).and("status").is("ISSUED").and("paidMinor").lte(totalMinor - minor));
        Update u = new Update().inc("paidMinor", minor).set("updatedAt", Instant.now());
        Object reserved = sales ? mongo.findAndModify(q, u, FindAndModifyOptions.options().returnNew(true), AccInvoice.class)
                                : mongo.findAndModify(q, u, FindAndModifyOptions.options().returnNew(true), AccBill.class);
        if (reserved == null) throw AccException.conflict("OVERPAYMENT", "That is more than is still owed on " + label + ", or the " + what + " has just changed. Reload and check the balance.");

        AccNote n = new AccNote();
        n.setOrganizationId(c.org()); n.setSide(side); n.setDocumentId(documentId); n.setDocumentLabel(label); n.setPartyId(partyId); n.setDate(day);
        n.setAmount(exact); n.setAmountMinor(minor); n.setAccountId(acct.getId()); n.setReason(reason.trim());
        if (tc != null) { n.setTaxCodeId(tc.getId()); n.setTaxAmount(taxAmt); }
        n.setIdempotencyKey(key != null ? key : "auto:" + UUID.randomUUID()); n.setCreatedBy(c.email()); n.setCreatedAt(Instant.now());
        try {
            n.setNumber(nextNumber(c, sales));
            n.setLabel(String.format(sales ? "CN-%06d" : "DN-%06d", n.getNumber()));
            try { n = mongo.insert(n); }
            catch (DuplicateKeyException dup) { release(c, sales, documentId, minor); return mongo.findOne(Query.query(org(c).and("idempotencyKey").is(n.getIdempotencyKey())), AccNote.class); }
            BigDecimal netAmt = exact.subtract(taxAmt);
            List<JournalRules.LineIn> lines = new ArrayList<>();
            if (sales) {
                lines.add(new JournalRules.LineIn(acct.getId(), netAmt, BigDecimal.ZERO, n.getLabel()));
                if (tc != null && taxAmt.signum() > 0) lines.add(new JournalRules.LineIn(tc.getAccountId(), taxAmt, BigDecimal.ZERO, n.getLabel() + " tax"));
                lines.add(new JournalRules.LineIn(control, BigDecimal.ZERO, exact, n.getLabel()));
            } else {
                lines.add(new JournalRules.LineIn(control, exact, BigDecimal.ZERO, n.getLabel()));
                lines.add(new JournalRules.LineIn(acct.getId(), BigDecimal.ZERO, netAmt, n.getLabel()));
                if (tc != null && taxAmt.signum() > 0) lines.add(new JournalRules.LineIn(tc.getAccountId(), BigDecimal.ZERO, taxAmt, n.getLabel() + " tax"));
            }
            AccJournalEntry e = journals.postSystem(c, sales ? "CREDIT_NOTE" : "DEBIT_NOTE", day, n.getLabel() + " · " + label, label, "note:" + n.getId(), lines);
            mongo.updateFirst(Query.query(Criteria.where("_id").is(n.getId())), new Update().set("entryId", e.getId()), AccNote.class);
            n.setEntryId(e.getId());
        } catch (RuntimeException ex) {
            if (n.getId() != null) mongo.remove(Query.query(Criteria.where("_id").is(n.getId()).and("entryId").is(null)), AccNote.class);
            release(c, sales, documentId, minor);
            throw ex;
        }
        audit.record(c, sales ? "CREDIT_NOTE_RAISED" : "DEBIT_NOTE_RAISED", sales ? "INVOICE" : "BILL", documentId, Map.of("note", n.getLabel()));
        return n;
    }

    /** Amount of notes per document up to a date, so ageing can subtract them like payments. */
    public Map<String, Long> notedTo(AccContext.Ctx c, String side, String asOf) {
        Map<String, Long> m = new HashMap<>();
        for (AccNote n : mongo.find(Query.query(org(c).and("side").is(side).and("date").lte(asOf)), AccNote.class)) m.merge(n.getDocumentId(), n.getAmountMinor(), Long::sum);
        return m;
    }

    private void release(AccContext.Ctx c, boolean sales, String documentId, long minor) {
        Query q = Query.query(org(c).and("_id").is(documentId)); Update u = new Update().inc("paidMinor", -minor);
        if (sales) mongo.updateFirst(q, u, AccInvoice.class); else mongo.updateFirst(q, u, AccBill.class);
    }

    private long nextNumber(AccContext.Ctx c, boolean sales) {
        AccCounter k = mongo.findAndModify(Query.query(Criteria.where("_id").is(c.org() + (sales ? ":creditnote" : ":debitnote"))), new Update().inc("value", 1).set("organizationId", c.org()),
                FindAndModifyOptions.options().upsert(true).returnNew(true), AccCounter.class);
        return k.getValue();
    }
}
