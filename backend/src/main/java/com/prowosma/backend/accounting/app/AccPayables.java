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
 * Vendors, purchase bills, payments and the ageing report.
 * A posted bill is in the ledger (debit expense, credit payables) and is never edited. A payment reserves its share of the bill with one atomic
 * conditional update (so two payments can't exceed the total), then posts (debit payables, credit bank). Vendor balances are always the sum of
 * bill totals minus payments, and the ageing report proves they equal the payables account in the ledger.
 */
@Component
public class AccPayables {
    private static final int PAGE = 100;
    private final MongoTemplate mongo;
    private final AccJournals journals;
    private final AccPeriods periods;
    private final AccAudit audit;

    public AccPayables(MongoTemplate mongo, AccJournals journals, AccPeriods periods, AccAudit audit) { this.mongo = mongo; this.journals = journals; this.periods = periods; this.audit = audit; }

    private static Criteria org(AccContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    // ── vendors ──
    public List<AccVendor> vendors(AccContext.Ctx c, boolean includeInactive) {
        c.require(AccAction.READ);
        Criteria cr = org(c);
        if (!includeInactive) cr = cr.and("active").is(true);
        return mongo.find(Query.query(cr).with(Sort.by("name")).limit(1000), AccVendor.class);
    }

    public AccVendor createVendor(AccContext.Ctx c, String name, String email, String taxId, Integer termsDays) {
        c.require(AccAction.POST_JOURNAL);
        AccVendor p = new AccVendor();
        p.setOrganizationId(c.org()); p.setCreatedBy(c.email()); p.setCreatedAt(Instant.now());
        applyVendor(p, name, email, taxId, termsDays, null);
        p.setUpdatedAt(Instant.now());
        try { p = mongo.insert(p); } catch (DuplicateKeyException e) { throw AccException.conflict("VENDOR_EXISTS", "A vendor called \"" + p.getName() + "\" already exists."); }
        audit.record(c, "VENDOR_CREATED", "VENDOR", p.getId(), Map.of());
        return p;
    }

    public AccVendor updateVendor(AccContext.Ctx c, String id, String name, String email, String taxId, Integer termsDays, Boolean active) {
        c.require(AccAction.POST_JOURNAL);
        AccVendor p = vendor(c, id);
        applyVendor(p, name, email, taxId, termsDays, active);
        p.setUpdatedAt(Instant.now());
        try { return mongo.save(p); }
        catch (DuplicateKeyException e) { throw AccException.conflict("VENDOR_EXISTS", "A vendor called \"" + p.getName() + "\" already exists."); }
        catch (OptimisticLockingFailureException e) { throw AccException.conflict("CHANGED", "Someone else changed this vendor. Reload and try again."); }
    }

    private static void applyVendor(AccVendor p, String name, String email, String taxId, Integer terms, Boolean active) {
        if (name != null || p.getName() == null) {
            if (name == null || name.isBlank()) throw AccException.invalid("NAME", "A vendor needs a name.");
            if (name.trim().length() > 200) throw AccException.invalid("NAME", "The name is limited to 200 characters.");
            p.setName(name.trim());
        }
        if (email != null) { if (email.length() > 200) throw AccException.invalid("EMAIL", "The email is limited to 200 characters."); p.setEmail(email.isBlank() ? null : email.trim()); }
        if (taxId != null) { if (taxId.length() > 50) throw AccException.invalid("TAX_ID", "The tax number is limited to 50 characters."); p.setTaxId(taxId.isBlank() ? null : taxId.trim()); }
        if (terms != null) { if (terms < 0 || terms > 365) throw AccException.invalid("TERMS", "Payment terms are between 0 and 365 days."); p.setTermsDays(terms); }
        if (active != null) p.setActive(active);
    }

    private AccVendor vendor(AccContext.Ctx c, String id) {
        AccVendor p = id == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(id)), AccVendor.class);
        if (p == null) throw AccException.notFound("vendor");
        return p;
    }

    // ── bills ──
    public record LineIn(String description, BigDecimal quantity, BigDecimal unitPrice, String accountId, String taxCodeId) {}
    public record BillView(AccBill bill, long outstandingMinor, BigDecimal outstanding, boolean paid, List<AccPayment> payments) {}

    public List<BillView> bills(AccContext.Ctx c, String status, String partyId) {
        c.require(AccAction.READ);
        Criteria cr = org(c);
        if (status != null && !status.isBlank()) cr = cr.and("status").is(status.toUpperCase(Locale.ROOT));
        if (partyId != null && !partyId.isBlank()) cr = cr.and("partyId").is(partyId);
        List<BillView> out = new ArrayList<>();
        for (AccBill i : mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "updatedAt")).limit(PAGE), AccBill.class)) out.add(view(i, null));
        return out;
    }

    public BillView billView(AccContext.Ctx c, String id) {
        c.require(AccAction.READ);
        AccBill i = bill(c, id);
        return view(i, mongo.find(Query.query(org(c).and("billId").is(i.getId())).with(Sort.by("date", "createdAt")), AccPayment.class));
    }

    private BillView view(AccBill i, List<AccPayment> payments) {
        long out = "ISSUED".equals(i.getStatus()) ? i.getTotalMinor() - i.getPaidMinor() : 0;
        int d = AccMoney.digits(i.getCurrency());
        return new BillView(i, out, BigDecimal.valueOf(out, d), "ISSUED".equals(i.getStatus()) && out == 0, payments);
    }

    public AccBill createDraft(AccContext.Ctx c, String partyId, String supplierRef, String issueDate, String dueDate, String memo, List<LineIn> lines) { return createDraft(c, partyId, supplierRef, issueDate, dueDate, memo, lines, null); }

    public AccBill createDraft(AccContext.Ctx c, String partyId, String supplierRef, String issueDate, String dueDate, String memo, List<LineIn> lines, String currency) {
        c.require(AccAction.POST_JOURNAL);
        AccBill i = new AccBill();
        i.setOrganizationId(c.org()); i.setCreatedBy(c.email()); i.setCreatedAt(Instant.now());
        fill(c, i, partyId, supplierRef, issueDate, dueDate, memo, lines, currency);
        i = mongo.insert(i);
        audit.record(c, "BILL_DRAFTED", "BILL", i.getId(), Map.of());
        return i;
    }

    public AccBill updateDraft(AccContext.Ctx c, String id, String partyId, String supplierRef, String issueDate, String dueDate, String memo, List<LineIn> lines) { return updateDraft(c, id, partyId, supplierRef, issueDate, dueDate, memo, lines, null); }

    public AccBill updateDraft(AccContext.Ctx c, String id, String partyId, String supplierRef, String issueDate, String dueDate, String memo, List<LineIn> lines, String currency) {
        c.require(AccAction.POST_JOURNAL);
        AccBill i = bill(c, id);
        if (!"DRAFT".equals(i.getStatus())) throw AccException.conflict("BILL_LOCKED", "Only a draft bill can be changed. A posted bill is voided and re-entered instead.");
        fill(c, i, partyId, supplierRef, issueDate, dueDate, memo, lines, currency);
        return save(i);
    }

    public void discardDraft(AccContext.Ctx c, String id) {
        c.require(AccAction.POST_JOURNAL);
        AccBill i = bill(c, id);
        if (!"DRAFT".equals(i.getStatus()) || i.getEntryId() != null) throw AccException.conflict("BILL_LOCKED", "Only a draft bill can be discarded. Void a posted one instead.");
        mongo.remove(Query.query(org(c).and("_id").is(id).and("status").is("DRAFT")), AccBill.class);
        audit.record(c, "BILL_DISCARDED", "BILL", id, Map.of());
    }

    private void fill(AccContext.Ctx c, AccBill i, String partyId, String supplierRef, String issueDate, String dueDate, String memo, List<LineIn> lines, String currencyIn) {
        AccVendor p = vendor(c, partyId);
        if (!p.isActive()) throw AccException.invalid("VENDOR_INACTIVE", p.getName() + " is archived. Restore the vendor or choose another.");
        String base = periods.settings(c).getBaseCurrency();
        String cur = currencyIn != null && !currencyIn.isBlank() ? currencyIn.trim().toUpperCase(Locale.ROOT) : i.getBaseCurrency() != null ? i.getCurrency() : base;
        if (!AccMoney.validCurrency(cur)) throw AccException.invalid("CURRENCY", "Choose a three-letter currency code, for example USD.");
        int d = AccMoney.digits(cur);
        LocalDate issue = PostingGate.parse(issueDate, "bill date");
        LocalDate due = dueDate == null || dueDate.isBlank() ? issue.plusDays(p.getTermsDays()) : PostingGate.parse(dueDate, "due date");
        if (due.isBefore(issue)) throw AccException.invalid("DUE_DATE", "The due date can't be before the bill date.");
        if (lines == null || lines.isEmpty()) throw AccException.invalid("LINES", "Add at least one line.");
        if (lines.size() > 200) throw AccException.invalid("LINES", "A bill is limited to 200 lines.");
        List<AccBill.Line> out = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO, net = BigDecimal.ZERO, taxSum = BigDecimal.ZERO;
        for (LineIn l : lines) {
            if (l == null || l.accountId() == null) throw AccException.invalid("LINE_ACCOUNT", "Every line needs an expense account.");
            AccAccount a = mongo.findOne(Query.query(org(c).and("_id").is(l.accountId())), AccAccount.class);
            if (a == null || a.isGroup() || !"EXPENSE".equals(a.getRootType())) throw AccException.invalid("LINE_ACCOUNT", "Every line needs an expense account that isn't a group.");
            BigDecimal q = l.quantity() == null ? BigDecimal.ONE : l.quantity();
            if (q.signum() <= 0 || q.stripTrailingZeros().scale() > 4 || q.compareTo(new BigDecimal("1000000000")) > 0) throw AccException.invalid("QUANTITY", "Quantity must be above zero, with at most 4 decimals.");
            BigDecimal price = l.unitPrice() == null ? BigDecimal.ZERO : AccMoney.exact(l.unitPrice(), cur);
            if (price.signum() < 0) throw AccException.invalid("PRICE", "A price can't be negative.");
            AccBill.Line x = new AccBill.Line();
            x.setDescription(l.description() == null ? null : l.description().length() > 300 ? l.description().substring(0, 300) : l.description().trim());
            x.setQuantity(q); x.setUnitPrice(price); x.setAccountId(a.getId());
            x.setAmount(q.multiply(price).setScale(d, RoundingMode.HALF_UP));
            if (l.taxCodeId() != null && !l.taxCodeId().isBlank()) {
                AccTaxCode tc = tax.forLine(c, l.taxCodeId(), "PURCHASE");
                x.setTaxCodeId(tc.getId()); x.setTaxRate(tc.getRate()); x.setTaxAmount(AccTax.taxOn(x.getAmount(), tc.getRate(), d));
            }
            net = net.add(x.getAmount()); taxSum = taxSum.add(x.getTaxAmount());
            total = total.add(x.getAmount()).add(x.getTaxAmount());
            out.add(x);
        }
        if (total.signum() <= 0) throw AccException.invalid("TOTAL", "The bill total must be above zero.");
        if (supplierRef != null && supplierRef.length() > 100) throw AccException.invalid("SUPPLIER_REF", "The supplier's invoice number is limited to 100 characters.");
        i.setSupplierRef(supplierRef == null || supplierRef.isBlank() ? null : supplierRef.trim());
        i.setPartyId(p.getId()); i.setPartyName(p.getName()); i.setIssueDate(issue.toString()); i.setDueDate(due.toString());
        i.setMemo(memo == null || memo.isBlank() ? null : memo.length() > 500 ? memo.substring(0, 500) : memo.trim());
        i.setCurrency(cur); i.setBaseCurrency(cur.equals(base) ? null : base); i.setLines(out); i.setSubtotal(net); i.setTaxTotal(taxSum); i.setTotal(total); i.setTotalMinor(total.movePointRight(d).longValueExact());
    }

    public BillView issue(AccContext.Ctx c, String id) {
        c.require(AccAction.POST_JOURNAL);
        AccBill i = bill(c, id);
        if ("ISSUED".equals(i.getStatus())) return view(i, null);   // asking again is the same answer
        if (!"DRAFT".equals(i.getStatus())) throw AccException.conflict("BILL_VOID", "A voided bill can't be posted.");
        AccSettings s = periods.settings(c);
        String ar = s.getPayablesAccountId();
        if (ar == null) throw AccException.conflict("PAYABLES_NOT_SET", "Choose the payables account in Setup before posting bills.");
        boolean foreign = i.getBaseCurrency() != null;
        if (foreign ? !i.getBaseCurrency().equals(s.getBaseCurrency()) : !i.getCurrency().equals(s.getBaseCurrency())) throw AccException.conflict("CURRENCY_CHANGED", "The base currency changed after this draft was written. Edit the draft and save it again.");
        if (i.getNumber() == null) { i.setNumber(nextNumber(c)); i.setLabel(String.format("BILL-%06d", i.getNumber())); i = save(i); }   // kept on the draft so a retry reuses it
        List<JournalRules.LineIn> lines = new ArrayList<>();
        Map<String, BigDecimal> byAccount = new LinkedHashMap<>();
        for (AccBill.Line l : i.getLines()) byAccount.merge(l.getAccountId(), l.getAmount(), BigDecimal::add);
        for (Map.Entry<String, BigDecimal> e : byAccount.entrySet()) lines.add(new JournalRules.LineIn(e.getKey(), e.getValue(), BigDecimal.ZERO, i.getLabel()));
        for (Map.Entry<String, BigDecimal> e : taxByAccount(c, i.getLines()).entrySet()) lines.add(new JournalRules.LineIn(e.getKey(), e.getValue(), BigDecimal.ZERO, i.getLabel() + " tax"));
        lines.add(new JournalRules.LineIn(ar, BigDecimal.ZERO, i.getTotal(), i.getLabel() + " " + i.getPartyName()));
        AccJournalEntry e;
        if (foreign) {
            AccForeignCurrency.Conv cv = fx.convert(c, i.getCurrency(), i.getIssueDate(), lines);
            e = journals.postForeign(c, "BILL", i.getIssueDate(), i.getLabel() + " · " + i.getPartyName(), i.getLabel(), "bill:" + i.getId(), cv.baseLines(),
                    new AccJournals.Foreign(i.getCurrency(), cv.rate().getRate(), cv.rate().getDate(), cv.rounding(), cv.amounts()));
            BigDecimal baseTotal = e.getLines().get(e.getLines().size() - 1).getCredit();   // the payables line is last
            i.setExchangeRate(cv.rate().getRate()); i.setRateDate(cv.rate().getDate()); i.setBaseTotal(baseTotal); i.setBaseTotalMinor(baseTotal.movePointRight(AccMoney.digits(i.getBaseCurrency())).longValueExact());
        } else e = journals.postSystem(c, "BILL", i.getIssueDate(), i.getLabel() + " · " + i.getPartyName(), i.getLabel(), "bill:" + i.getId(), lines);
        i.setStatus("ISSUED"); i.setEntryId(e.getId());
        i = save(i);
        audit.record(c, "BILL_ISSUED", "BILL", i.getId(), Map.of("number", i.getLabel()));
        return view(i, null);
    }

    public BillView voidBill(AccContext.Ctx c, String id, String date) {
        c.require(AccAction.POST_JOURNAL);
        AccBill i = bill(c, id);
        if ("VOID".equals(i.getStatus())) return view(i, null);
        if (!"ISSUED".equals(i.getStatus())) throw AccException.conflict("BILL_NOT_ISSUED", "Only a posted bill can be voided. Discard a draft instead.");
        // Claim the bill atomically: only when nothing has been paid, and a payment arriving now will find it no longer ISSUED.
        AccBill claimed = mongo.findAndModify(Query.query(org(c).and("_id").is(id).and("status").is("ISSUED").and("paidMinor").is(0L)),
                new Update().set("status", "VOID").set("updatedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), AccBill.class);
        if (claimed == null) throw AccException.conflict("BILL_HAS_RECEIPTS", "This bill has payments against it, so it can't be voided.");
        try {
            AccJournalEntry r = journals.reverseSystem(c, claimed.getEntryId(), date == null || date.isBlank() ? LocalDate.now().toString() : date, "Void " + claimed.getLabel());
            claimed.setVoidEntryId(r.getId());
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("voidEntryId", r.getId()), AccBill.class);
        } catch (RuntimeException ex) {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "ISSUED"), AccBill.class);   // put it back: the books still show it as owed
            throw ex;
        }
        audit.record(c, "BILL_VOIDED", "BILL", id, Map.of("number", claimed.getLabel()));
        return view(claimed, null);
    }

    // ── payments ──
    public BillView pay(AccContext.Ctx c, String billId, String date, BigDecimal amount, String bankAccountId, String reference, String idempotencyKey) {
        return pay(c, billId, date, amount, bankAccountId, reference, idempotencyKey, null, null);
    }

    /** {@code amount} is in the bill's currency; for a foreign bill {@code baseAmount} is what actually left the bank in the base currency (blank: the dated rate). */
    public BillView pay(AccContext.Ctx c, String billId, String date, BigDecimal amount, String bankAccountId, String reference, String idempotencyKey, BigDecimal baseAmount, String gainLossAccountId) {
        c.require(AccAction.POST_JOURNAL);
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.trim();
        if (key != null && key.length() > 100) throw AccException.invalid("IDEMPOTENCY_KEY", "The idempotency key is limited to 100 characters.");
        if (key != null) {
            AccPayment again = mongo.findOne(Query.query(org(c).and("idempotencyKey").is(key)), AccPayment.class);
            if (again != null) {
                if (!again.getBillId().equals(billId) || again.getAmount().compareTo(amount == null ? BigDecimal.ZERO : amount) != 0) throw AccException.conflict("KEY_REUSED", "That idempotency key was already used for a different receipt.");
                return billView(c, billId);
            }
        }
        AccBill inv = bill(c, billId);
        if (!"ISSUED".equals(inv.getStatus())) throw AccException.conflict("BILL_NOT_ISSUED", "Payments can only be recorded against a posted bill.");
        AccSettings s = periods.settings(c);
        boolean foreign = inv.getBaseCurrency() != null;
        if (foreign && !inv.getBaseCurrency().equals(s.getBaseCurrency())) throw AccException.conflict("CURRENCY_CHANGED", "The base currency has changed since this bill was posted.");
        String base = s.getBaseCurrency();
        String cur = foreign ? inv.getCurrency() : base;
        int d = AccMoney.digits(cur);
        if (amount == null) throw AccException.invalid("AMOUNT", "Enter the amount paid.");
        BigDecimal exact = AccMoney.exact(amount, cur);
        if (exact.signum() <= 0) throw AccException.invalid("AMOUNT", "The amount paid must be above zero.");
        long minor = exact.movePointRight(d).longValueExact();
        String day = PostingGate.parse(date, "payment date").toString();
        if (day.compareTo(inv.getIssueDate()) < 0) throw AccException.invalid("PAYMENT_DATE", "The payment can't be dated before the bill (" + inv.getIssueDate() + ").");
        PostingGate.check(day, periods.gateYears(c), s.getPeriodLockDate());   // fail before reserving anything
        AccAccount bank = bankAccountId == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(bankAccountId)), AccAccount.class);
        if (bank == null || bank.isGroup() || !bank.isActive() || !"ASSET".equals(bank.getRootType()) || bank.getId().equals(s.getPayablesAccountId()))
            throw AccException.invalid("BANK_ACCOUNT", "Choose the bank or cash account the money came from.");
        if (reference != null && reference.length() > 100) throw AccException.invalid("REFERENCE", "The reference is limited to 100 characters.");
        BigDecimal paidBase = null;
        if (foreign) {
            if (baseAmount != null) paidBase = AccMoney.exact(baseAmount, base);
            else paidBase = AccForeignCurrency.toBase(exact, fx.rateOn(c, cur, day).getRate(), base);
            if (paidBase.signum() <= 0) throw AccException.invalid("BASE_AMOUNT", "The amount that left the bank must be above zero.");
        } else if (baseAmount != null) throw AccException.invalid("BASE_AMOUNT", "This bill is in " + base + ". Enter the amount paid only.");

        // Reserve this amount: one conditional update that only succeeds while it still fits.
        AccBill reserved = mongo.findAndModify(Query.query(org(c).and("_id").is(billId).and("status").is("ISSUED").and("paidMinor").lte(inv.getTotalMinor() - minor)),
                new Update().inc("paidMinor", minor).set("updatedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), AccBill.class);
        if (reserved == null) throw AccException.conflict("OVERPAYMENT", "That is more than is still owed on " + inv.getLabel() + ", or the bill has just changed. Reload and check the balance.");
        AccPayment r = new AccPayment();
        r.setOrganizationId(c.org()); r.setBillId(billId); r.setBillLabel(inv.getLabel()); r.setPartyId(inv.getPartyId()); r.setDate(day); r.setAmount(exact); r.setAmountMinor(minor);
        r.setBankAccountId(bank.getId()); r.setReference(reference == null || reference.isBlank() ? null : reference.trim()); r.setIdempotencyKey(key != null ? key : "auto:" + UUID.randomUUID());
        r.setCreatedBy(c.email()); r.setCreatedAt(Instant.now());
        try {
            try { r = mongo.insert(r); }
            catch (DuplicateKeyException dup) { release(c, billId, minor); return billView(c, billId); }   // the same key arrived twice at once
            AccJournalEntry e;
            if (foreign) {
                int bd = AccMoney.digits(base);
                long after = reserved.getPaidMinor(), before = after - minor;
                BigDecimal carry = BigDecimal.valueOf(AccForeignCurrency.carriedMinor(inv.getBaseTotalMinor(), inv.getTotalMinor(), after) - AccForeignCurrency.carriedMinor(inv.getBaseTotalMinor(), inv.getTotalMinor(), before), bd);
                BigDecimal diff = carry.subtract(paidBase);   // owed carried at `carry`, paid `paidBase`: paying less is a gain
                List<JournalRules.LineIn> ls = new ArrayList<>();
                List<BigDecimal[]> amts = new ArrayList<>();
                ls.add(new JournalRules.LineIn(s.getPayablesAccountId(), carry, BigDecimal.ZERO, inv.getLabel())); amts.add(new BigDecimal[]{exact, null});
                ls.add(new JournalRules.LineIn(bank.getId(), BigDecimal.ZERO, paidBase, inv.getLabel())); amts.add(new BigDecimal[]{null, null});
                if (diff.signum() != 0) {
                    AccAccount gl = fx.gainLossAccount(c, gainLossAccountId);
                    ls.add(new JournalRules.LineIn(gl.getId(), diff.signum() < 0 ? diff.negate() : BigDecimal.ZERO, diff.signum() > 0 ? diff : BigDecimal.ZERO, "Exchange difference " + inv.getLabel())); amts.add(new BigDecimal[]{null, null});
                }
                e = journals.postForeign(c, "PAYMENT", day, "Payment " + inv.getLabel() + " · " + inv.getPartyName(), inv.getLabel(), "payment:" + r.getId(), ls,
                        new AccJournals.Foreign(cur, paidBase.divide(exact, 8, RoundingMode.HALF_UP), day, null, amts));
                mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("baseAmount", paidBase).set("baseCarried", carry).set("exchangeDifference", diff), AccPayment.class);
            } else e = journals.postSystem(c, "PAYMENT", day, "Payment " + inv.getLabel() + " · " + inv.getPartyName(), inv.getLabel(), "payment:" + r.getId(),
                    List.of(new JournalRules.LineIn(s.getPayablesAccountId(), exact, BigDecimal.ZERO, inv.getLabel()), new JournalRules.LineIn(bank.getId(), BigDecimal.ZERO, exact, inv.getLabel())));
            mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("entryId", e.getId()), AccPayment.class);
        } catch (RuntimeException ex) {
            if (r.getId() != null) mongo.remove(Query.query(Criteria.where("_id").is(r.getId()).and("entryId").is(null)), AccPayment.class);
            release(c, billId, minor);
            throw ex;
        }
        audit.record(c, "PAYMENT_RECORDED", "BILL", billId, Map.of("payment", r.getId()));
        return billView(c, billId);
    }

    private void release(AccContext.Ctx c, String billId, long minor) {
        mongo.updateFirst(Query.query(org(c).and("_id").is(billId)), new Update().inc("paidMinor", -minor), AccBill.class);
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

    /** What each supplier still is owed in the currency of the documents, next to its value in the base currency as booked. Same open-document rule as the ageing report. */
    public OpenByCurrency openByCurrency(AccContext.Ctx c, String asOfText) {
        c.require(AccAction.READ);
        String base = periods.settings(c).getBaseCurrency();
        int bd = AccMoney.digits(base);
        LocalDate asOf = asOfText == null || asOfText.isBlank() ? LocalDate.now() : PostingGate.parse(asOfText, "as-of date");
        String ao = asOf.toString();
        Map<String, Long> settledTo = new HashMap<>();
        Map<String, Long> carriedTo = new HashMap<>();
        for (AccPayment r : mongo.find(Query.query(org(c).and("date").lte(ao)), AccPayment.class)) {
            settledTo.merge(r.getBillId(), r.getAmountMinor(), Long::sum);
            if (r.getBaseCarried() != null) carriedTo.merge(r.getBillId(), r.getBaseCarried().movePointRight(bd).longValueExact(), Long::sum);
        }
        notes.carriedTo(c, "PURCHASE", ao).forEach((k, v) -> carriedTo.merge(k, v, Long::sum));
        notes.notedTo(c, "PURCHASE", ao).forEach((k, v) -> settledTo.merge(k, v, Long::sum));
        Map<String, long[]> sums = new TreeMap<>();       // key party|currency -> {document currency minor, base minor, documents}
        Map<String, String[]> labels = new HashMap<>();
        Map<String, long[]> tot = new TreeMap<>();
        for (AccBill i : mongo.find(Query.query(org(c).and("status").is("ISSUED").and("issueDate").lte(ao)), AccBill.class)) {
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
        Map<String, Long> paidTo = new HashMap<>();
        Map<String, Long> carriedTo = new HashMap<>();
        for (AccPayment r : mongo.find(Query.query(org(c).and("date").lte(ao)), AccPayment.class)) {
            paidTo.merge(r.getBillId(), r.getAmountMinor(), Long::sum);
            if (r.getBaseCarried() != null) carriedTo.merge(r.getBillId(), r.getBaseCarried().movePointRight(d).longValueExact(), Long::sum);
        }
        notes.carriedTo(c, "PURCHASE", ao).forEach((k, v) -> carriedTo.merge(k, v, Long::sum));
        notes.notedTo(c, "PURCHASE", ao).forEach((k, v) -> paidTo.merge(k, v, Long::sum));
        for (AccBill i : mongo.find(Query.query(org(c).and("status").is("ISSUED").and("issueDate").lte(ao)), AccBill.class)) {
            long paid = paidTo.getOrDefault(i.getId(), 0L);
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
        String ar = s.getPayablesAccountId();
        if (ar != null) {
            Set<String> revals = fx.revaluationIds(c, ao);
            for (AccJournalEntry e : mongo.find(Query.query(org(c).and("date").lte(ao).and("lines.accountId").is(ar)), AccJournalEntry.class)) {
                if (fx.isRevaluation(e, revals)) { revalued = true; continue; }
                for (AccJournalEntry.Line l : e.getLines()) if (ar.equals(l.getAccountId())) ledger = ledger.add(l.getCredit()).subtract(l.getDebit());
            }
        }
        ledger = AccMoney.fit(ledger, cur);
        boolean ok = ar != null && ledger.compareTo(totals.total()) == 0;
        String note = ar == null ? "Choose the payables account in Setup." : ok ? null : "Vendor balances don't match the payables account in the ledger. This should never happen; please report it.";
        if (ok && revalued) note = "Vendor balances are shown at the rate each foreign bill was booked at. The ledger also holds unrealised exchange revaluations, which are left out of this comparison.";
        return new Ageing(ao, cur, rows, totals, ledger, ok || ar == null && totals.total().signum() == 0, note);
    }

    private static AgeRow row(String id, String name, long[] m, int d) {
        long t = 0; for (long v : m) t += v;
        return new AgeRow(id, name, BigDecimal.valueOf(m[0], d), BigDecimal.valueOf(m[1], d), BigDecimal.valueOf(m[2], d), BigDecimal.valueOf(m[3], d), BigDecimal.valueOf(m[4], d), BigDecimal.valueOf(t, d));
    }

    // ── helpers ──
    private Map<String, BigDecimal> taxByAccount(AccContext.Ctx c, List<AccBill.Line> lines) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        for (AccBill.Line l : lines) {
            if (l.getTaxCodeId() == null || l.getTaxAmount().signum() == 0) continue;
            out.merge(tax.get(c, l.getTaxCodeId()).getAccountId(), l.getTaxAmount(), BigDecimal::add);
        }
        return out;
    }

    private AccBill bill(AccContext.Ctx c, String id) {
        AccBill i = id == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(id)), AccBill.class);
        if (i == null) throw AccException.notFound("bill");
        return i;
    }

    private AccBill save(AccBill i) {
        i.setUpdatedAt(Instant.now());
        try { return mongo.save(i); }
        catch (OptimisticLockingFailureException e) { throw AccException.conflict("CHANGED", "Someone else changed this bill. Reload and try again."); }
    }

    private long nextNumber(AccContext.Ctx c) {
        AccCounter k = mongo.findAndModify(Query.query(Criteria.where("_id").is(c.org() + ":bill")), new Update().inc("value", 1).set("organizationId", c.org()),
                FindAndModifyOptions.options().upsert(true).returnNew(true), AccCounter.class);
        if (k == null) throw AccException.conflict("TRY_AGAIN", "Couldn't number the bill. Please try again.");
        return k.getValue();
    }
}
