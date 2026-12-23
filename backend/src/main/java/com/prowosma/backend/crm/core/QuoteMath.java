package com.prowosma.backend.crm.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/** Quote totals and the checks that run before a quote can be sent. Pure: no database, so every rule can be tested. */
public final class QuoteMath {
    private QuoteMath() {}

    /** A discount above this share of the list price needs a manager's approval before the quote can be sent. */
    public static final BigDecimal APPROVAL_DISCOUNT_PCT = new BigDecimal("15");

    /**
     * How many different people must approve: 0 for a normal quote, 1 above the first threshold. A second approver is required only when the workspace
     * has set a second threshold (app.crm.quote.second-approval-discount-pct); with none set, one approval is enough, as it always was.
     */
    public static int approvalsRequired(BigDecimal maxDiscountPct, BigDecimal secondThresholdPct) {
        if (maxDiscountPct == null || maxDiscountPct.compareTo(APPROVAL_DISCOUNT_PCT) <= 0) return 0;
        return secondThresholdPct != null && maxDiscountPct.compareTo(secondThresholdPct) > 0 ? 2 : 1;
    }

    public record Line(String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discountPct, BigDecimal taxPct) {}
    public record LineTotal(BigDecimal list, BigDecimal discount, BigDecimal net, BigDecimal tax, BigDecimal gross) {}
    public record Totals(List<LineTotal> lines, BigDecimal list, BigDecimal discount, BigDecimal subtotal, BigDecimal tax, BigDecimal total, BigDecimal maxDiscountPct, boolean needsApproval) {}

    private static BigDecimal nz(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    /** Plain-language problems with the lines; empty when the quote can be priced. */
    public static List<String> validate(List<Line> lines, String currency) {
        List<String> p = new ArrayList<>();
        if (!CrmMoney.validCurrency(currency)) p.add("\"" + currency + "\" isn't a currency code.");
        if (lines == null || lines.isEmpty()) { p.add("Add at least one line to the quote."); return p; }
        int i = 1;
        for (Line l : lines) {
            String at = "Line " + i++ + ": ";
            if (l.description() == null || l.description().isBlank()) p.add(at + "describe what is being sold.");
            if (l.quantity() == null || l.quantity().signum() <= 0) p.add(at + "quantity must be more than zero.");
            if (l.unitPrice() == null || l.unitPrice().signum() < 0) p.add(at + "price can't be negative.");
            if (nz(l.discountPct()).signum() < 0 || nz(l.discountPct()).compareTo(BigDecimal.valueOf(100)) > 0) p.add(at + "discount is 0 to 100 percent.");
            if (nz(l.taxPct()).signum() < 0 || nz(l.taxPct()).compareTo(BigDecimal.valueOf(100)) > 0) p.add(at + "tax is 0 to 100 percent.");
        }
        return p;
    }

    /** Each line is rounded to the currency's smallest unit, then summed, so the printed lines always add up to the printed total. */
    public static Totals price(List<Line> lines, String currency) {
        List<String> problems = validate(lines, currency);
        if (!problems.isEmpty()) throw new IllegalArgumentException(String.join(" ", problems));
        BigDecimal list = BigDecimal.ZERO, disc = BigDecimal.ZERO, sub = BigDecimal.ZERO, tax = BigDecimal.ZERO, maxPct = BigDecimal.ZERO;
        List<LineTotal> out = new ArrayList<>();
        for (Line l : lines) {
            BigDecimal gross = CrmMoney.round(l.quantity().multiply(l.unitPrice()), currency);
            BigDecimal pct = nz(l.discountPct());
            BigDecimal d = CrmMoney.round(gross.multiply(pct).divide(BigDecimal.valueOf(100), 10, RoundingMode.HALF_UP), currency);
            BigDecimal net = gross.subtract(d);
            BigDecimal t = CrmMoney.round(net.multiply(nz(l.taxPct())).divide(BigDecimal.valueOf(100), 10, RoundingMode.HALF_UP), currency);
            out.add(new LineTotal(gross, d, net, t, net.add(t)));
            list = list.add(gross); disc = disc.add(d); sub = sub.add(net); tax = tax.add(t);
            if (pct.compareTo(maxPct) > 0) maxPct = pct;
        }
        return new Totals(out, list, disc, sub, tax, sub.add(tax), maxPct, maxPct.compareTo(APPROVAL_DISCOUNT_PCT) > 0);
    }
}
