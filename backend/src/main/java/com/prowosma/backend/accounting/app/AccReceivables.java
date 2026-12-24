package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.*;
import com.prowosma.backend.accounting.model.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Customers, sales invoices, receipts and the ageing report.
 * An issued invoice is posted to the ledger (debit receivables, credit income) and is never edited. A receipt reserves its share of the invoice with one atomic
 * conditional update (so two receipts can't take more than the total), then posts (debit bank, credit receivables). Customer balances are always the sum of
 * invoice totals minus receipts, and the ageing report proves they equal the receivables account in the ledger.
 */
@Component
public class AccReceivables {
    private static final int PAGE = 100;
    private final MongoTemplate mongo;
    private final AccJournals journals;
    private final AccPeriods periods;
    private final AccAudit audit;

    public AccReceivables(MongoTemplate mongo, AccJournals journals, AccPeriods periods, AccAudit audit) { this.mongo = mongo; this.journals = journals; this.periods = periods; this.audit = audit; }

    private static Criteria org(AccContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    // ── customers ──
    public List<AccParty> parties(AccContext.Ctx c, boolean includeInactive) {
        c.require(AccAction.READ);
        Criteria cr = org(c);
        if (!includeInactive) cr = cr.and("active").is(true);
        return mongo.find(Query.query(cr).with(Sort.by("name")).limit(1000), AccParty.class);
    }

    public AccParty createParty(AccContext.Ctx c, String name, String email, String taxId, Integer termsDays) {
        c.require(AccAction.POST_JOURNAL);
        AccParty p = new AccParty();
        p.setOrganizationId(c.org()); p.setCreatedBy(c.email()); p.setCreatedAt(Instant.now());
        applyParty(p, name, email, taxId, termsDays, null);
        p.setUpdatedAt(Instant.now());
        try { p = mongo.insert(p); } catch (DuplicateKeyException e) { throw AccException.conflict("PARTY_EXISTS", "A customer called \"" + p.getName() + "\" already exists."); }
        audit.record(c, "CUSTOMER_CREATED", "CUSTOMER", p.getId(), Map.of());
        return p;
    }

    public AccParty updateParty(AccContext.Ctx c, String id, String name, String email, String taxId, Integer termsDays, Boolean active) {
        c.require(AccAction.POST_JOURNAL);
        AccParty p = party(c, id);
        applyParty(p, name, email, taxId, termsDays, active);
        p.setUpdatedAt(Instant.now());
        try { return mongo.save(p); }
        catch (DuplicateKeyException e) { throw AccException.conflict("PARTY_EXISTS", "A customer called \"" + p.getName() + "\" already exists."); }
        catch (OptimisticLockingFailureException e) { throw AccException.conflict("CHANGED", "Someone else changed this customer. Reload and try again."); }
    }

    private static void applyParty(AccParty p, String name, String email, String taxId, Integer terms, Boolean active) {
        if (name != null || p.getName() == null) {
            if (name == null || name.isBlank()) throw AccException.invalid("NAME", "A customer needs a name.");
            if (name.trim().length() > 200) throw AccException.invalid("NAME", "The name is limited to 200 characters.");
            p.setName(name.trim());
        }
        if (email != null) { if (email.length() > 200) throw AccException.invalid("EMAIL", "The email is limited to 200 characters."); p.setEmail(email.isBlank() ? null : email.trim()); }
        if (taxId != null) { if (taxId.length() > 50) throw AccException.invalid("TAX_ID", "The tax number is limited to 50 characters."); p.setTaxId(taxId.isBlank() ? null : taxId.trim()); }
        if (terms != null) { if (terms < 0 || terms > 365) throw AccException.invalid("TERMS", "Payment terms are between 0 and 365 days."); p.setTermsDays(terms); }
        if (active != null) p.setActive(active);
    }

    private AccParty party(AccContext.Ctx c, String id) {
        AccParty p = id == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(id)), AccParty.class);
        if (p == null) throw AccException.notFound("customer");
        return p;
    }

    // ── invoices ──
    public record LineIn(String description, BigDecimal quantity, BigDecimal unitPrice, String accountId, String taxCodeId) {}
    public record InvoiceView(AccInvoice invoice, long outstandingMinor, BigDecimal outstanding, boolean paid, List<AccReceipt> receipts) {}

    public List<InvoiceView> invoices(AccContext.Ctx c, String status, String partyId) {
        c.require(AccAction.READ);
        Criteria cr = org(c);
        if (status != null && !status.isBlank()) cr = cr.and("status").is(status.toUpperCase(Locale.ROOT));
        if (partyId != null && !partyId.isBlank()) cr = cr.and("partyId").is(partyId);
        List<InvoiceView> out = new ArrayList<>();
        for (AccInvoice i : mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "updatedAt")).limit(PAGE), AccInvoice.class)) out.add(view(i, null));
        return out;
    }

    public InvoiceView invoiceView(AccContext.Ctx c, String id) {
        c.require(AccAction.READ);
        AccInvoice i = invoice(c, id);
        return view(i, mongo.find(Query.query(org(c).and("invoiceId").is(i.getId())).with(Sort.by("date", "createdAt")), AccReceipt.class));
    }

    private InvoiceView view(AccInvoice i, List<AccReceipt> receipts) {
        long out = "ISSUED".equals(i.getStatus()) ? i.getTotalMinor() - i.getPaidMinor() : 0;
        int d = AccMoney.digits(i.getCurrency());
        return new InvoiceView(i, out, BigDecimal.valueOf(out, d), "ISSUED".equals(i.getStatus()) && out == 0, receipts);
    }

    public AccInvoice createDraft(AccContext.Ctx c, String partyId, String issueDate, String dueDate, String memo, List<LineIn> lines) { return createDraft(c, partyId, issueDate, dueDate, memo, lines, null); }

    /** {@code currency} blank means the workspace's own currency; any other code makes a foreign-currency invoice (booked at the dated rate when it is issued). */
    public AccInvoice createDraft(AccContext.Ctx c, String partyId, String issueDate, String dueDate, String memo, List<LineIn> lines, String currency) {
        c.require(AccAction.POST_JOURNAL);
        AccInvoice i = new AccInvoice();
        i.setOrganizationId(c.org()); i.setCreatedBy(c.email()); i.setCreatedAt(Instant.now());
        fill(c, i, partyId, issueDate, dueDate, memo, lines, currency);
        i = mongo.insert(i);
        audit.record(c, "INVOICE_DRAFTED", "INVOICE", i.getId(), Map.of());
        return i;
    }

    public AccInvoice updateDraft(AccContext.Ctx c, String id, String partyId, String issueDate, String dueDate, String memo, List<LineIn> lines) { return updateDraft(c, id, partyId, issueDate, dueDate, memo, lines, null); }

    public AccInvoice updateDraft(AccContext.Ctx c, String id, String partyId, String issueDate, String dueDate, String memo, List<LineIn> lines, String currency) {
        c.require(AccAction.POST_JOURNAL);
        AccInvoice i = invoice(c, id);
        if (!"DRAFT".equals(i.getStatus())) throw AccException.conflict("INVOICE_LOCKED", "Only a draft invoice can be changed. An issued invoice is voided and re-raised instead.");
        fill(c, i, partyId, issueDate, dueDate, memo, lines, currency);
        return save(i);
    }

    public void discardDraft(AccContext.Ctx c, String id) {
        c.require(AccAction.POST_JOURNAL);
        AccInvoice i = invoice(c, id);
        if (!"DRAFT".equals(i.getStatus()) || i.getEntryId() != null) throw AccException.conflict("INVOICE_LOCKED", "Only a draft invoice can be discarded. Void an issued one instead.");
        mongo.remove(Query.query(org(c).and("_id").is(id).and("status").is("DRAFT")), AccInvoice.class);
        audit.record(c, "INVOICE_DISCARDED", "INVOICE", id, Map.of());
    }

    private void fill(AccContext.Ctx c, AccInvoice i, String partyId, String issueDate, String dueDate, String memo, List<LineIn> lines, String currencyIn) {
        AccParty p = party(c, partyId);
        if (!p.isActive()) throw AccException.invalid("CUSTOMER_INACTIVE", p.getName() + " is archived. Restore the customer or choose another.");
        String base = periods.settings(c).getBaseCurrency();
        // blank keeps what the draft already had (a foreign draft stays foreign when edited without naming the currency)
        String cur = currencyIn != null && !currencyIn.isBlank() ? currencyIn.trim().toUpperCase(Locale.ROOT) : i.getBaseCurrency() != null ? i.getCurrency() : base;
        if (!AccMoney.validCurrency(cur)) throw AccException.invalid("CURRENCY", "Choose a three-letter currency code, for example USD.");
        int d = AccMoney.digits(cur);
        LocalDate issue = PostingGate.parse(issueDate, "invoice date");
        LocalDate due = dueDate == null || dueDate.isBlank() ? issue.plusDays(p.getTermsDays()) : PostingGate.parse(dueDate, "due date");
        if (due.isBefore(issue)) throw AccException.invalid("DUE_DATE", "The due date can't be before the invoice date.");
        if (lines == null || lines.isEmpty()) throw AccException.invalid("LINES", "Add at least one line.");
        if (lines.size() > 200) throw AccException.invalid("LINES", "An invoice is limited to 200 lines.");
        List<AccInvoice.Line> out = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO, net = BigDecimal.ZERO, taxSum = BigDecimal.ZERO;
        for (LineIn l : lines) {
            if (l == null || l.accountId() == null) throw AccException.invalid("LINE_ACCOUNT", "Every line needs an income account.");
            AccAccount a = mongo.findOne(Query.query(org(c).and("_id").is(l.accountId())), AccAccount.class);
            if (a == null || a.isGroup() || !"INCOME".equals(a.getRootType())) throw AccException.invalid("LINE_ACCOUNT", "Every line needs an income account that isn't a group.");
            BigDecimal q = l.quantity() == null ? BigDecimal.ONE : l.quantity();
            if (q.signum() <= 0 || q.stripTrailingZeros().scale() > 4 || q.compareTo(new BigDecimal("1000000000")) > 0) throw AccException.invalid("QUANTITY", "Quantity must be above zero, with at most 4 decimals.");
            BigDecimal price = l.unitPrice() == null ? BigDecimal.ZERO : AccMoney.exact(l.unitPrice(), cur);
            if (price.signum() < 0) throw AccException.invalid("PRICE", "A price can't be negative.");
            AccInvoice.Line x = new AccInvoice.Line();
            x.setDescription(l.description() == null ? null : l.description().length() > 300 ? l.description().substring(0, 300) : l.description().trim());
            x.setQuantity(q); x.setUnitPrice(price); x.setAccountId(a.getId());
            x.setAmount(q.multiply(price).setScale(d, RoundingMode.HALF_UP));
            if (l.taxCodeId() != null && !l.taxCodeId().isBlank()) {
                AccTaxCode tc = tax.forLine(c, l.taxCodeId(), "SALES");
                x.setTaxCodeId(tc.getId()); x.setTaxRate(tc.getRate()); x.setTaxAmount(AccTax.taxOn(x.getAmount(), tc.getRate(), d));
            }
            net = net.add(x.getAmount()); taxSum = taxSum.add(x.getTaxAmount());
            total = total.add(x.getAmount()).add(x.getTaxAmount());
            out.add(x);
        }
        if (total.signum() <= 0) throw AccException.invalid("TOTAL", "The invoice total must be above zero.");
        i.setPartyId(p.getId()); i.setPartyName(p.getName()); i.setIssueDate(issue.toString()); i.setDueDate(due.toString());
        i.setMemo(memo == null || memo.isBlank() ? null : memo.length() > 500 ? memo.substring(0, 500) : memo.trim());
        i.setCurrency(cur); i.setBaseCurrency(cur.equals(base) ? null : base); i.setLines(out); i.setSubtotal(net); i.setTaxTotal(taxSum); i.setTotal(total); i.setTotalMinor(total.movePointRight(d).longValueExact());
    }

    public InvoiceView issue(AccContext.Ctx c, String id) {
        c.require(AccAction.POST_JOURNAL);
        AccInvoice i = invoice(c, id);
        if ("ISSUED".equals(i.getStatus())) return view(i, null);   // asking again is the same answer
        if (!"DRAFT".equals(i.getStatus())) throw AccException.conflict("INVOICE_VOID", "A voided invoice can't be issued.");
        AccSettings s = periods.settings(c);
        String ar = s.getReceivablesAccountId();
        if (ar == null) throw AccException.conflict("RECEIVABLES_NOT_SET", "Choose the receivables account in Setup before issuing invoices.");
        boolean foreign = i.getBaseCurrency() != null;
        if (foreign ? !i.getBaseCurrency().equals(s.getBaseCurrency()) : !i.getCurrency().equals(s.getBaseCurrency())) throw AccException.conflict("CURRENCY_CHANGED", "The base currency changed after this draft was written. Edit the draft and save it again.");
        if (i.getNumber() == null) { i.setNumber(nextNumber(c)); i.setLabel(String.format("INV-%06d", i.getNumber())); i = save(i); }   // kept on the draft so a retry reuses it
        List<JournalRules.LineIn> lines = new ArrayList<>();
        lines.add(new JournalRules.LineIn(ar, i.getTotal(), BigDecimal.ZERO, i.getLabel() + " " + i.getPartyName()));
        Map<String, BigDecimal> byAccount = new LinkedHashMap<>();
        for (AccInvoice.Line l : i.getLines()) byAccount.merge(l.getAccountId(), l.getAmount(), BigDecimal::add);
        for (Map.Entry<String, BigDecimal> e : byAccount.entrySet()) lines.add(new JournalRules.LineIn(e.getKey(), BigDecimal.ZERO, e.getValue(), i.getLabel()));
        for (Map.Entry<String, BigDecimal> e : taxByAccount(c, i.getLines()).entrySet()) lines.add(new JournalRules.LineIn(e.getKey(), BigDecimal.ZERO, e.getValue(), i.getLabel() + " tax"));
        AccJournalEntry e;
        if (foreign) {
            // Booked at the rate in force on the invoice date; the base value it carries is fixed from here on.
            AccForeignCurrency.Conv cv = fx.convert(c, i.getCurrency(), i.getIssueDate(), lines);
            e = journals.postForeign(c, "INVOICE", i.getIssueDate(), i.getLabel() + " · " + i.getPartyName(), i.getLabel(), "invoice:" + i.getId(), cv.baseLines(),
                    new AccJournals.Foreign(i.getCurrency(), cv.rate().getRate(), cv.rate().getDate(), cv.rounding(), cv.amounts()));
            BigDecimal baseTotal = e.getLines().get(0).getDebit();
            i.setExchangeRate(cv.rate().getRate()); i.setRateDate(cv.rate().getDate()); i.setBaseTotal(baseTotal); i.setBaseTotalMinor(baseTotal.movePointRight(AccMoney.digits(i.getBaseCurrency())).longValueExact());
        } else e = journals.postSystem(c, "INVOICE", i.getIssueDate(), i.getLabel() + " · " + i.getPartyName(), i.getLabel(), "invoice:" + i.getId(), lines);
        i.setStatus("ISSUED"); i.setEntryId(e.getId());
        i = save(i);
        audit.record(c, "INVOICE_ISSUED", "INVOICE", i.getId(), Map.of("number", i.getLabel()));
        return view(i, null);
    }

    public InvoiceView voidInvoice(AccContext.Ctx c, String id, String date) {
        c.require(AccAction.POST_JOURNAL);
        AccInvoice i = invoice(c, id);
        if ("VOID".equals(i.getStatus())) return view(i, null);
        if (!"ISSUED".equals(i.getStatus())) throw AccException.conflict("INVOICE_NOT_ISSUED", "Only an issued invoice can be voided. Discard a draft instead.");
        // Claim the invoice atomically: only when nothing has been paid, and a receipt arriving now will find it no longer ISSUED.
        AccInvoice claimed = mongo.findAndModify(Query.query(org(c).and("_id").is(id).and("status").is("ISSUED").and("paidMinor").is(0L)),
                new Update().set("status", "VOID").set("updatedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), AccInvoice.class);
        if (claimed == null) throw AccException.conflict("INVOICE_HAS_RECEIPTS", "This invoice has receipts against it, so it can't be voided.");
        try {
            AccJournalEntry r = journals.reverseSystem(c, claimed.getEntryId(), date == null || date.isBlank() ? LocalDate.now().toString() : date, "Void " + claimed.getLabel());
            claimed.setVoidEntryId(r.getId());
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("voidEntryId", r.getId()), AccInvoice.class);
        } catch (RuntimeException ex) {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "ISSUED"), AccInvoice.class);   // put it back: the books still show it as owed
            throw ex;
        }
        audit.record(c, "INVOICE_VOIDED", "INVOICE", id, Map.of("number", claimed.getLabel()));
        return view(claimed, null);
    }

    // ── receipts ──
    public InvoiceView receive(AccContext.Ctx c, String invoiceId, String date, BigDecimal amount, String bankAccountId, String reference, String idempotencyKey) {
        return receive(c, invoiceId, date, amount, bankAccountId, reference, idempotencyKey, null, null);
    }

    /**
     * {@code amount} is in the invoice's own currency. For a foreign invoice, {@code baseAmount} is what actually reached the bank in the base currency
     * (blank: the dated rate is used) and {@code gainLossAccountId} takes the difference between that and the value the invoice was booked at.
     */
    public InvoiceView receive(AccContext.Ctx c, String invoiceId, String date, BigDecimal amount, String bankAccountId, String reference, String idempotencyKey, BigDecimal baseAmount, String gainLossAccountId) {
        c.require(AccAction.POST_JOURNAL);
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.trim();
        if (key != null && key.length() > 100) throw AccException.invalid("IDEMPOTENCY_KEY", "The idempotency key is limited to 100 characters.");
        if (key != null) {
            AccReceipt again = mongo.findOne(Query.query(org(c).and("idempotencyKey").is(key)), AccReceipt.class);
            if (again != null) {
                if (!again.getInvoiceId().equals(invoiceId) || again.getAmount().compareTo(amount == null ? BigDecimal.ZERO : amount) != 0) throw AccException.conflict("KEY_REUSED", "That idempotency key was already used for a different receipt.");
                return invoiceView(c, invoiceId);
            }
        }
        AccInvoice inv = invoice(c, invoiceId);
        if (!"ISSUED".equals(inv.getStatus())) throw AccException.conflict("INVOICE_NOT_ISSUED", "Receipts can only be recorded against an issued invoice.");
        AccSettings s = periods.settings(c);
        boolean foreign = inv.getBaseCurrency() != null;
        if (foreign && !inv.getBaseCurrency().equals(s.getBaseCurrency())) throw AccException.conflict("CURRENCY_CHANGED", "The base currency has changed since this invoice was issued.");
        String cur = foreign ? inv.getCurrency() : s.getBaseCurrency();
        String base = s.getBaseCurrency();
        int d = AccMoney.digits(cur);
        if (amount == null) throw AccException.invalid("AMOUNT", "Enter the amount received.");
        BigDecimal exact = AccMoney.exact(amount, cur);
        if (exact.signum() <= 0) throw AccException.invalid("AMOUNT", "The amount received must be above zero.");
        long minor = exact.movePointRight(d).longValueExact();
        String day = PostingGate.parse(date, "receipt date").toString();
        if (day.compareTo(inv.getIssueDate()) < 0) throw AccException.invalid("RECEIPT_DATE", "The receipt can't be dated before the invoice (" + inv.getIssueDate() + ").");
        PostingGate.check(day, periods.gateYears(c), s.getPeriodLockDate());   // fail before reserving anything
        AccAccount bank = bankAccountId == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(bankAccountId)), AccAccount.class);
        if (bank == null || bank.isGroup() || !bank.isActive() || !"ASSET".equals(bank.getRootType()) || bank.getId().equals(s.getReceivablesAccountId()))
            throw AccException.invalid("BANK_ACCOUNT", "Choose the bank or cash account the money went into.");
        if (reference != null && reference.length() > 100) throw AccException.invalid("REFERENCE", "The reference is limited to 100 characters.");
        BigDecimal received = null;
        if (foreign) {
            if (baseAmount != null) { received = AccMoney.exact(baseAmount, base); if (received.signum() <= 0) throw AccException.invalid("BASE_AMOUNT", "The amount that reached the bank must be above zero."); }
            else received = AccForeignCurrency.toBase(exact, fx.rateOn(c, cur, day).getRate(), base);   // refuses when there is no usable rate
            if (received.signum() <= 0) throw AccException.invalid("BASE_AMOUNT", "That amount is too small to convert at the current rate. Enter the amount that reached the bank.");
        } else if (baseAmount != null) throw AccException.invalid("BASE_AMOUNT", "This invoice is in " + base + ". Enter the amount received only.");

        // Reserve this amount: one conditional update that only succeeds while it still fits.
        AccInvoice reserved = mongo.findAndModify(Query.query(org(c).and("_id").is(invoiceId).and("status").is("ISSUED").and("paidMinor").lte(inv.getTotalMinor() - minor)),
                new Update().inc("paidMinor", minor).set("updatedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), AccInvoice.class);
        if (reserved == null) throw AccException.conflict("OVERPAYMENT", "That is more than is still owed on " + inv.getLabel() + ", or the invoice has just changed. Reload and check the balance.");
        AccReceipt r = new AccReceipt();
        r.setOrganizationId(c.org()); r.setInvoiceId(invoiceId); r.setInvoiceLabel(inv.getLabel()); r.setPartyId(inv.getPartyId()); r.setDate(day); r.setAmount(exact); r.setAmountMinor(minor);
        r.setBankAccountId(bank.getId()); r.setReference(reference == null || reference.isBlank() ? null : reference.trim()); r.setIdempotencyKey(key != null ? key : "auto:" + UUID.randomUUID());
        r.setCreatedBy(c.email()); r.setCreatedAt(Instant.now());
        try {
            try { r = mongo.insert(r); }
            catch (DuplicateKeyException dup) { release(c, invoiceId, minor); return invoiceView(c, invoiceId); }   // the same key arrived twice at once
            AccJournalEntry e;
            if (foreign) {
                // The invoice gives up the base value it was booked at for the part paid; the bank gets what really arrived; the difference is the realised exchange gain or loss.
                int bd = AccMoney.digits(base);
                long after = reserved.getPaidMinor(), before = after - minor;
                BigDecimal carry = BigDecimal.valueOf(AccForeignCurrency.carriedMinor(inv.getBaseTotalMinor(), inv.getTotalMinor(), after) - AccForeignCurrency.carriedMinor(inv.getBaseTotalMinor(), inv.getTotalMinor(), before), bd);
                BigDecimal diff = received.subtract(carry);
                List<JournalRules.LineIn> ls = new ArrayList<>();
                List<BigDecimal[]> amts = new ArrayList<>();
                ls.add(new JournalRules.LineIn(bank.getId(), received, BigDecimal.ZERO, inv.getLabel())); amts.add(new BigDecimal[]{null, null});
                ls.add(new JournalRules.LineIn(s.getReceivablesAccountId(), BigDecimal.ZERO, carry, inv.getLabel())); amts.add(new BigDecimal[]{null, exact});
                if (diff.signum() != 0) {
                    AccAccount gl = fx.gainLossAccount(c, gainLossAccountId);
                    ls.add(new JournalRules.LineIn(gl.getId(), diff.signum() < 0 ? diff.negate() : BigDecimal.ZERO, diff.signum() > 0 ? diff : BigDecimal.ZERO, "Exchange difference " + inv.getLabel())); amts.add(new BigDecimal[]{null, null});
                }
                BigDecimal effective = received.divide(exact, 8, RoundingMode.HALF_UP);
                if (effective.signum() <= 0) throw AccException.invalid("BASE_AMOUNT", "The amount that reached the bank is too small for this receipt.");
                e = journals.postForeign(c, "RECEIPT", day, "Receipt " + inv.getLabel() + " · " + inv.getPartyName(), inv.getLabel(), "receipt:" + r.getId(), ls, new AccJournals.Foreign(cur, effective, day, null, amts));
                mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("baseAmount", received).set("baseCarried", carry).set("exchangeDifference", diff), AccReceipt.class);
            } else e = journals.postSystem(c, "RECEIPT", day, "Receipt " + inv.getLabel() + " · " + inv.getPartyName(), inv.getLabel(), "receipt:" + r.getId(),
                    List.of(new JournalRules.LineIn(bank.getId(), exact, BigDecimal.ZERO, inv.getLabel()), new JournalRules.LineIn(s.getReceivablesAccountId(), BigDecimal.ZERO, exact, inv.getLabel())));
            mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("entryId", e.getId()), AccReceipt.class);
        } catch (RuntimeException ex) {
            if (r.getId() != null) mongo.remove(Query.query(Criteria.where("_id").is(r.getId()).and("entryId").is(null)), AccReceipt.class);
            release(c, invoiceId, minor);
            throw ex;
        }
        audit.record(c, "RECEIPT_RECORDED", "INVOICE", invoiceId, Map.of("receipt", r.getId()));
        return invoiceView(c, invoiceId);
    }

    private void release(AccContext.Ctx c, String invoiceId, long minor) {
        mongo.updateFirst(Query.query(org(c).and("_id").is(invoiceId)), new Update().inc("paidMinor", -minor), AccInvoice.class);
    }

    // ── ageing ──
    public record AgeRow(String partyId, String partyName, BigDecimal current, BigDecimal d1to30, BigDecimal d31to60, BigDecimal d61to90, BigDecimal over90, BigDecimal total) {}
    public record Ageing(String asOf, String currency, List<AgeRow> rows, AgeRow totals, BigDecimal ledgerBalance, boolean reconciled, String note) {}

    private AccNotes notes;
    private AccTax tax;
    @org.springframework.beans.factory.annotation.Autowired public void setTax(AccTax tax) { this.tax = tax; }
    private AccForeignCurrency fx;
    @org.springframework.beans.factory.annotation.Autowired public void setFx(AccForeignCurrency fx) { this.fx = fx; }
    @org.springframework.beans.factory.annotation.Autowired public void setNotes(AccNotes notes) { this.notes = notes; }

    // ── open balances by currency ──
    public record CurrencyBalance(String partyId, String partyName, String currency, BigDecimal outstanding, BigDecimal baseValue, int documents) {}
    public record OpenByCurrency(String asOf, String baseCurrency, List<CurrencyBalance> rows, List<CurrencyBalance> totals) {}

    /** What each customer still owes in the currency of the documents, next to its value in the base currency as booked. Same open-document rule as the ageing report. */
    public OpenByCurrency openByCurrency(AccContext.Ctx c, String asOfText) {
        c.require(AccAction.READ);
        String base = periods.settings(c).getBaseCurrency();
        int bd = AccMoney.digits(base);
        LocalDate asOf = asOfText == null || asOfText.isBlank() ? LocalDate.now() : PostingGate.parse(asOfText, "as-of date");
        String ao = asOf.toString();
        Map<String, Long> settledTo = new HashMap<>();
        Map<String, Long> carriedTo = new HashMap<>();
        for (AccReceipt r : mongo.find(Query.query(org(c).and("date").lte(ao)), AccReceipt.class)) {
            settledTo.merge(r.getInvoiceId(), r.getAmountMinor(), Long::sum);
            if (r.getBaseCarried() != null) carriedTo.merge(r.getInvoiceId(), r.getBaseCarried().movePointRight(bd).longValueExact(), Long::sum);
        }
        notes.carriedTo(c, "SALES", ao).forEach((k, v) -> carriedTo.merge(k, v, Long::sum));
        notes.notedTo(c, "SALES", ao).forEach((k, v) -> settledTo.merge(k, v, Long::sum));
        Map<String, long[]> sums = new TreeMap<>();       // key party|currency -> {document currency minor, base minor, documents}
        Map<String, String[]> labels = new HashMap<>();
        Map<String, long[]> tot = new TreeMap<>();
        for (AccInvoice i : mongo.find(Query.query(org(c).and("status").is("ISSUED").and("issueDate").lte(ao)), AccInvoice.class)) {
            long paid = settledTo.getOrDefault(i.getId(), 0L);
            long open = i.getTotalMinor() - paid;
            if (open <= 0) continue;
            long baseOut = i.getBaseCurrency() != null ? i.getBaseTotalMinor() - carriedTo.getOrDefault(i.getId(), 0L) : open;
            if (baseOut <= 0) continue;
            String cur = i.getCurrency() == null ? base : i.getCurrency();
            String key = i.getPartyId() + "|" + cur;
            long[] a = sums.computeIfAbsent(key, k -> new long[3]);
            a[0] += open; a[1] += baseOut; a[2]++;
            labels.put(key, new String[]{i.getPartyId(), i.getPartyName(), cur});
            long[] t = tot.computeIfAbsent(cur, k -> new long[3]);
            t[0] += open; t[1] += baseOut; t[2]++;
        }
        List<CurrencyBalance> rows = new ArrayList<>();
        sums.entrySet().stream().sorted(Comparator.comparing((Map.Entry<String, long[]> e) -> labels.get(e.getKey())[1], String.CASE_INSENSITIVE_ORDER).thenComparing(e -> labels.get(e.getKey())[2]))
            .forEach(e -> { String[] l = labels.get(e.getKey()); rows.add(balance(l[0], l[1], l[2], e.getValue(), bd)); });
        List<CurrencyBalance> totals = new ArrayList<>();
        tot.forEach((cur, v) -> totals.add(balance(null, "Total", cur, v, bd)));
        return new OpenByCurrency(ao, base, rows, totals);
    }

    private static CurrencyBalance balance(String id, String name, String cur, long[] v, int bd) {
        return new CurrencyBalance(id, name, cur, BigDecimal.valueOf(v[0], AccMoney.digits(cur)), BigDecimal.valueOf(v[1], bd), (int) v[2]);
    }

    public Ageing ageing(AccContext.Ctx c, String asOfText) {
        c.require(AccAction.READ);
        AccSettings s = periods.settings(c);
        String cur = s.getBaseCurrency();
        int d = AccMoney.digits(cur);
        LocalDate asOf = asOfText == null || asOfText.isBlank() ? LocalDate.now() : PostingGate.parse(asOfText, "as-of date");
        String ao = asOf.toString();
        Map<String, long[]> byParty = new LinkedHashMap<>();   // current, 1-30, 31-60, 61-90, 90+
        Map<String, String> names = new HashMap<>();
        Map<String, Long> receiptsTo = new HashMap<>();
        Map<String, Long> carriedTo = new HashMap<>();   // foreign invoices: the base value actually taken off, as posted
        for (AccReceipt r : mongo.find(Query.query(org(c).and("date").lte(ao)), AccReceipt.class)) {
            receiptsTo.merge(r.getInvoiceId(), r.getAmountMinor(), Long::sum);
            if (r.getBaseCarried() != null) carriedTo.merge(r.getInvoiceId(), r.getBaseCarried().movePointRight(d).longValueExact(), Long::sum);
        }
        notes.carriedTo(c, "SALES", ao).forEach((k, v) -> carriedTo.merge(k, v, Long::sum));
        notes.notedTo(c, "SALES", ao).forEach((k, v) -> receiptsTo.merge(k, v, Long::sum));
        for (AccInvoice i : mongo.find(Query.query(org(c).and("status").is("ISSUED").and("issueDate").lte(ao)), AccInvoice.class)) {
            long paid = receiptsTo.getOrDefault(i.getId(), 0L);
            // A foreign invoice ages at the base value it still carries in the ledger, not at today's rate.
            long out = i.getBaseCurrency() != null ? i.getBaseTotalMinor() - carriedTo.getOrDefault(i.getId(), 0L) : i.getTotalMinor() - paid;
            if (i.getTotalMinor() - paid <= 0 || out <= 0) continue;
            long days = ChronoUnit.DAYS.between(LocalDate.parse(i.getDueDate()), asOf);
            int b = days <= 0 ? 0 : days <= 30 ? 1 : days <= 60 ? 2 : days <= 90 ? 3 : 4;
            byParty.computeIfAbsent(i.getPartyId(), k -> new long[5])[b] += out;
            names.put(i.getPartyId(), i.getPartyName());
        }
        List<AgeRow> rows = new ArrayList<>();
        long[] all = new long[5];
        byParty.entrySet().stream().sorted(Comparator.comparing(e -> names.get(e.getKey()), String.CASE_INSENSITIVE_ORDER)).forEach(e -> {
            rows.add(row(e.getKey(), names.get(e.getKey()), e.getValue(), d));
            for (int k = 0; k < 5; k++) all[k] += e.getValue()[k];
        });
        AgeRow totals = row(null, "Total", all, d);
        BigDecimal ledger = BigDecimal.ZERO;
        boolean revalued = false;
        String ar = s.getReceivablesAccountId();
        if (ar != null) {
            Set<String> revals = fx.revaluationIds(c, ao);
            for (AccJournalEntry e : mongo.find(Query.query(org(c).and("date").lte(ao).and("lines.accountId").is(ar)), AccJournalEntry.class)) {
                if (fx.isRevaluation(e, revals)) { revalued = true; continue; }   // unrealised revaluations adjust the ledger but not what customers owe
                for (AccJournalEntry.Line l : e.getLines()) if (ar.equals(l.getAccountId())) ledger = ledger.add(l.getDebit()).subtract(l.getCredit());
            }
        }
        ledger = AccMoney.fit(ledger, cur);
        boolean ok = ar != null && ledger.compareTo(totals.total()) == 0;
        String note = ar == null ? "Choose the receivables account in Setup." : ok ? null : "Customer balances don't match the receivables account in the ledger. This should never happen; please report it.";
        if (ok && revalued) note = "Customer balances are shown at the rate each foreign invoice was booked at. The ledger also holds unrealised exchange revaluations, which are left out of this comparison.";
        return new Ageing(ao, cur, rows, totals, ledger, ok || ar == null && totals.total().signum() == 0, note);
    }

    private static AgeRow row(String id, String name, long[] m, int d) {
        long t = 0; for (long v : m) t += v;
        return new AgeRow(id, name, BigDecimal.valueOf(m[0], d), BigDecimal.valueOf(m[1], d), BigDecimal.valueOf(m[2], d), BigDecimal.valueOf(m[3], d), BigDecimal.valueOf(m[4], d), BigDecimal.valueOf(t, d));
    }

    // ── helpers ──
    private Map<String, BigDecimal> taxByAccount(AccContext.Ctx c, List<AccInvoice.Line> lines) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        for (AccInvoice.Line l : lines) {
            if (l.getTaxCodeId() == null || l.getTaxAmount().signum() == 0) continue;
            out.merge(tax.get(c, l.getTaxCodeId()).getAccountId(), l.getTaxAmount(), BigDecimal::add);
        }
        return out;
    }

    private AccInvoice invoice(AccContext.Ctx c, String id) {
        AccInvoice i = id == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(id)), AccInvoice.class);
        if (i == null) throw AccException.notFound("invoice");
        return i;
    }

    private AccInvoice save(AccInvoice i) {
        i.setUpdatedAt(Instant.now());
        try { return mongo.save(i); }
        catch (OptimisticLockingFailureException e) { throw AccException.conflict("CHANGED", "Someone else changed this invoice. Reload and try again."); }
    }

    private long nextNumber(AccContext.Ctx c) {
        AccCounter k = mongo.findAndModify(Query.query(Criteria.where("_id").is(c.org() + ":invoice")), new Update().inc("value", 1).set("organizationId", c.org()),
                FindAndModifyOptions.options().upsert(true).returnNew(true), AccCounter.class);
        if (k == null) throw AccException.conflict("TRY_AGAIN", "Couldn't number the invoice. Please try again.");
        return k.getValue();
    }
}
