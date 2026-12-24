package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.*;
import com.prowosma.backend.accounting.model.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

/** Tax codes and the tax summary (what was collected on sales and paid on purchases in a period). */
@Component
public class AccTax {
    private final MongoTemplate mongo;
    private final AccPeriods periods;
    private final AccAudit audit;

    public AccTax(MongoTemplate mongo, AccPeriods periods, AccAudit audit) { this.mongo = mongo; this.periods = periods; this.audit = audit; }

    private static Criteria org(AccContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    public List<AccTaxCode> list(AccContext.Ctx c, boolean includeInactive) {
        c.require(AccAction.READ);
        Criteria cr = org(c);
        if (!includeInactive) cr = cr.and("active").is(true);
        return mongo.find(Query.query(cr).with(Sort.by("kind", "name")), AccTaxCode.class);
    }

    public AccTaxCode create(AccContext.Ctx c, String name, String kind, BigDecimal rate, String accountId) {
        c.require(AccAction.MANAGE_ACCOUNTS);
        if (name == null || name.isBlank()) throw AccException.invalid("NAME", "A tax code needs a name.");
        if (name.length() > 100) throw AccException.invalid("NAME", "The name is limited to 100 characters.");
        if (!"SALES".equals(kind) && !"PURCHASE".equals(kind)) throw AccException.invalid("KIND", "Choose SALES or PURCHASE.");
        if (rate == null || rate.signum() < 0 || rate.compareTo(new BigDecimal("100")) > 0 || rate.stripTrailingZeros().scale() > 4)
            throw AccException.invalid("RATE", "The rate must be between 0 and 100 percent, with at most 4 decimals.");
        AccAccount a = accountId == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(accountId)), AccAccount.class);
        boolean ok = a != null && !a.isGroup() && a.isActive() && ("LIABILITY".equals(a.getRootType()) || ("PURCHASE".equals(kind) && "ASSET".equals(a.getRootType())));
        if (!ok) throw AccException.invalid("TAX_ACCOUNT", "SALES tax goes to a liability account; PURCHASE tax to a liability or asset account. It can't be a group.");
        AccSettings s = periods.settings(c);
        if (accountId.equals(s.getReceivablesAccountId()) || accountId.equals(s.getPayablesAccountId()))
            throw AccException.invalid("TAX_ACCOUNT", "The tax account can't be the receivables or payables control account.");
        AccTaxCode t = new AccTaxCode();
        t.setOrganizationId(c.org()); t.setName(name.trim()); t.setKind(kind); t.setRate(rate.stripTrailingZeros().scale() < 0 ? rate.setScale(0) : rate.stripTrailingZeros());
        t.setAccountId(accountId); t.setCreatedBy(c.email()); t.setCreatedAt(Instant.now());
        try { t = mongo.insert(t); }
        catch (DuplicateKeyException e) { throw AccException.conflict("TAX_EXISTS", "A tax code called \"" + name.trim() + "\" already exists."); }
        audit.record(c, "TAX_CODE_CREATED", "TAX_CODE", t.getId(), Map.of("name", t.getName(), "rate", t.getRate().toPlainString()));
        return t;
    }

    public AccTaxCode setActive(AccContext.Ctx c, String id, boolean active) {
        c.require(AccAction.MANAGE_ACCOUNTS);
        AccTaxCode t = get(c, id);
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("active", active), AccTaxCode.class);
        t.setActive(active);
        audit.record(c, active ? "TAX_CODE_RESTORED" : "TAX_CODE_ARCHIVED", "TAX_CODE", id, Map.of());
        return t;
    }

    public AccTaxCode get(AccContext.Ctx c, String id) {
        AccTaxCode t = id == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(id)), AccTaxCode.class);
        if (t == null) throw AccException.notFound("tax code");
        return t;
    }

    /** The active code for a document line, of the right kind. */
    public AccTaxCode forLine(AccContext.Ctx c, String id, String kind) {
        AccTaxCode t = get(c, id);
        if (!t.isActive()) throw AccException.invalid("TAX_INACTIVE", t.getName() + " is archived. Choose another tax code.");
        if (!kind.equals(t.getKind())) throw AccException.invalid("TAX_KIND", t.getName() + " is a " + t.getKind().toLowerCase() + " tax code and can't be used here.");
        return t;
    }

    /** tax = net x rate / 100, rounded half up to the currency's minor unit. */
    public static BigDecimal taxOn(BigDecimal net, BigDecimal rate, int digits) {
        return net.multiply(rate).divide(new BigDecimal("100"), digits, RoundingMode.HALF_UP);
    }

    /** The tax inside a gross amount: gross minus gross / (1 + rate). */
    public static BigDecimal taxInside(BigDecimal gross, BigDecimal rate, int digits) {
        BigDecimal net = gross.divide(BigDecimal.ONE.add(rate.divide(new BigDecimal("100"))), digits, RoundingMode.HALF_UP);
        return gross.subtract(net);
    }

    public record TaxRow(String taxCodeId, String name, String kind, BigDecimal rate, BigDecimal base, BigDecimal tax) {}
    public record Summary(String from, String to, String currency, List<TaxRow> rows, BigDecimal collected, BigDecimal paid, BigDecimal payable) {}

    /** Tax on posted (not voided) invoices and bills dated in the range, less the tax on credit and debit notes in the range. */
    public Summary summary(AccContext.Ctx c, String from, String to) {
        c.require(AccAction.READ);
        String cur = periods.settings(c).getBaseCurrency();
        int d = AccMoney.digits(cur);
        String f = PostingGate.parse(from, "from date").toString(), t = PostingGate.parse(to, "to date").toString();
        if (f.compareTo(t) > 0) throw AccException.invalid("RANGE", "The from date can't be after the to date.");
        Map<String, AccTaxCode> codes = new HashMap<>();
        for (AccTaxCode k : mongo.find(Query.query(org(c)), AccTaxCode.class)) codes.put(k.getId(), k);
        Map<String, BigDecimal[]> acc = new LinkedHashMap<>();   // [base, tax]
        java.util.function.BiConsumer<String, BigDecimal[]> add = (id, v) -> { BigDecimal[] a = acc.computeIfAbsent(id, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO}); a[0] = a[0].add(v[0]); a[1] = a[1].add(v[1]); };
        Criteria range = org(c).and("status").is("ISSUED");
        for (AccInvoice i : mongo.find(Query.query(range.and("issueDate").gte(f).lte(t)), AccInvoice.class))
            for (AccInvoice.Line l : i.getLines()) if (l.getTaxCodeId() != null) add.accept(l.getTaxCodeId(), new BigDecimal[]{inBase(l.getAmount(), i.getBaseCurrency(), i.getExchangeRate()), inBase(l.getTaxAmount(), i.getBaseCurrency(), i.getExchangeRate())});
        for (AccBill b : mongo.find(Query.query(org(c).and("status").is("ISSUED").and("issueDate").gte(f).lte(t)), AccBill.class))
            for (AccBill.Line l : b.getLines()) if (l.getTaxCodeId() != null) add.accept(l.getTaxCodeId(), new BigDecimal[]{inBase(l.getAmount(), b.getBaseCurrency(), b.getExchangeRate()), inBase(l.getTaxAmount(), b.getBaseCurrency(), b.getExchangeRate())});
        for (AccNote n : mongo.find(Query.query(org(c).and("date").gte(f).lte(t).and("taxCodeId").ne(null)), AccNote.class))
            add.accept(n.getTaxCodeId(), new BigDecimal[]{inBase(n.getAmount().subtract(n.getTaxAmount()), n.getBaseCurrency(), n.getExchangeRate()).negate(), inBase(n.getTaxAmount(), n.getBaseCurrency(), n.getExchangeRate()).negate()});
        List<TaxRow> rows = new ArrayList<>();
        BigDecimal collected = BigDecimal.ZERO, paid = BigDecimal.ZERO;
        for (Map.Entry<String, BigDecimal[]> e : acc.entrySet()) {
            AccTaxCode k = codes.get(e.getKey());
            if (k == null) continue;
            rows.add(new TaxRow(k.getId(), k.getName(), k.getKind(), k.getRate(), AccMoney.fit(e.getValue()[0], cur), AccMoney.fit(e.getValue()[1], cur)));
            if ("SALES".equals(k.getKind())) collected = collected.add(e.getValue()[1]); else paid = paid.add(e.getValue()[1]);
        }
        rows.sort(Comparator.comparing(TaxRow::kind).thenComparing(TaxRow::name, String.CASE_INSENSITIVE_ORDER));
        return new Summary(f, t, cur, rows, AccMoney.fit(collected, cur), AccMoney.fit(paid, cur), AccMoney.fit(collected.subtract(paid), cur));
    }

    /** A foreign document's line amounts are in its own currency; the tax summary is in the base currency, at the rate the document was booked at (line by line, so it can differ from the ledger by a paisa of rounding). */
    private static BigDecimal inBase(BigDecimal amount, String baseCurrency, BigDecimal rate) {
        return baseCurrency == null || rate == null || amount == null ? amount : AccForeignCurrency.toBase(amount, rate, baseCurrency);
    }
}
