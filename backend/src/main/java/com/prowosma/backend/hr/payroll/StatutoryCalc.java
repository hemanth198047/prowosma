package com.prowosma.backend.hr.payroll;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/**
 * Pure statutory arithmetic. No database, no clock, no built-in rates: every number comes in as a rule parameter that carries an official source,
 * and a missing parameter refuses with {@link Missing} instead of falling back to a remembered value.
 */
public final class StatutoryCalc {
    private StatutoryCalc() {}

    static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** A rule parameter that the calculation needs is not on the rule. */
    public static final class Missing extends RuntimeException {
        private final String code;
        public Missing(String code, String message) { super(message); this.code = code; }
        public String code() { return code; }
    }

    public static BigDecimal p(Map<String, String> params, String key) {
        String v = params == null ? null : params.get(key);
        if (v == null) throw new Missing("RULE_PARAMETER_MISSING", "The rule on file has no \"" + key + "\" value.");
        return new BigDecimal(v);
    }

    static BigDecimal r(BigDecimal v, int digits) { return v.setScale(digits, RoundingMode.HALF_UP); }

    /** The statutory wage: basic and dearness allowance, plus whatever part of the excluded payments is above the threshold share of total remuneration (Code on Wages, section 2(y); FAQ worked example 60,000 to 30,000). */
    public record WageBase(BigDecimal basicDa, BigDecimal excluded, BigDecimal remuneration, BigDecimal addBack, BigDecimal wage) {}

    public static WageBase wageBase(BigDecimal basicDa, BigDecimal excluded, BigDecimal thresholdPct, int digits) {
        BigDecimal remuneration = basicDa.add(excluded);
        BigDecimal limit = remuneration.multiply(thresholdPct).divide(HUNDRED, 12, RoundingMode.HALF_UP);
        BigDecimal addBack = excluded.compareTo(limit) > 0 ? r(excluded.subtract(limit), digits) : BigDecimal.ZERO.setScale(digits);
        return new WageBase(basicDa, excluded, remuneration, addBack, r(basicDa.add(addBack), digits));
    }

    public record Contribution(BigDecimal base, BigDecimal employee, BigDecimal employer, String note) {}

    /** EPF: employee and employer rate on the wage, capped at the ceiling. */
    public static Contribution epf(BigDecimal wage, BigDecimal ceiling, BigDecimal employeeRate, BigDecimal employerRate, int digits) {
        BigDecimal base = wage.min(ceiling);
        String note = wage.compareTo(ceiling) > 0 ? "wage " + wage.toPlainString() + " capped at ceiling " + ceiling.toPlainString() : "wage " + wage.toPlainString() + " (below ceiling " + ceiling.toPlainString() + ")";
        return new Contribution(base, r(base.multiply(employeeRate).divide(HUNDRED, 12, RoundingMode.HALF_UP), digits), r(base.multiply(employerRate).divide(HUNDRED, 12, RoundingMode.HALF_UP), digits), note);
    }

    /** ESI: payable only while the wage is at or below the ceiling; no contribution above it. */
    public static Contribution esi(BigDecimal wage, BigDecimal ceiling, BigDecimal employeeRate, BigDecimal employerRate, int digits) {
        if (wage.compareTo(ceiling) > 0) return new Contribution(wage, BigDecimal.ZERO.setScale(digits), BigDecimal.ZERO.setScale(digits), "wage " + wage.toPlainString() + " is above the ESI ceiling " + ceiling.toPlainString() + ", so no ESI");
        return new Contribution(wage, r(wage.multiply(employeeRate).divide(HUNDRED, 12, RoundingMode.HALF_UP), digits), r(wage.multiply(employerRate).divide(HUNDRED, 12, RoundingMode.HALF_UP), digits), "wage " + wage.toPlainString() + " is within the ESI ceiling " + ceiling.toPlainString());
    }

    /** Professional tax from state slabs: params slab1_from, slab1_amount, slab2_from ... The slab with the highest "from" at or below the gross applies. */
    public static BigDecimal professionalTax(BigDecimal gross, Map<String, String> params, int digits) {
        BigDecimal tax = null; BigDecimal bestFrom = null;
        for (int n = 1; n <= 12; n++) {
            String f = params.get("slab" + n + "_from"), a = params.get("slab" + n + "_amount");
            if (f == null && a == null) continue;
            if (f == null || a == null) throw new Missing("RULE_PARAMETER_MISSING", "Slab " + n + " needs both slab" + n + "_from and slab" + n + "_amount.");
            BigDecimal from = new BigDecimal(f), amt = new BigDecimal(a);
            if (gross.compareTo(from) >= 0 && (bestFrom == null || from.compareTo(bestFrom) > 0)) { bestFrom = from; tax = amt; }
        }
        if (bestFrom == null && params.keySet().stream().noneMatch(k -> k.startsWith("slab"))) throw new Missing("RULE_PARAMETER_MISSING", "The professional tax rule has no slabs.");
        return r(tax == null ? BigDecimal.ZERO : tax, digits);
    }

    public record TaxResult(BigDecimal taxableIncome, BigDecimal slabTax, BigDecimal afterRebate, BigDecimal cess, BigDecimal total) {}

    /**
     * Annual income tax under a slab rule: params standardDeduction, slab1_upto/slab1_rate ... (last slab has a rate and no upto), rebateLimit, rebateMax, cessPct.
     * Rebate is allowed when taxable income is within rebateLimit; above it, marginal relief caps the tax at the excess over the limit. Surcharge is not computed: callers must refuse above surchargeFloor.
     */
    public static TaxResult annualTax(BigDecimal annualGross, Map<String, String> params, int digits) {
        BigDecimal std = p(params, "standardDeduction");
        BigDecimal taxable = annualGross.subtract(std).max(BigDecimal.ZERO);
        BigDecimal tax = BigDecimal.ZERO, lower = BigDecimal.ZERO; boolean closed = false;
        for (int n = 1; n <= 10; n++) {
            String rate = params.get("slab" + n + "_rate");
            if (rate == null) break;
            String upto = params.get("slab" + n + "_upto");
            BigDecimal rt = new BigDecimal(rate);
            BigDecimal top = upto == null ? null : new BigDecimal(upto);
            if (top != null && top.compareTo(lower) <= 0) throw new Missing("RULE_PARAMETER_INVALID", "Slab " + n + " ends below where it starts.");
            BigDecimal slice = (top == null ? taxable : taxable.min(top)).subtract(lower).max(BigDecimal.ZERO);
            tax = tax.add(slice.multiply(rt).divide(HUNDRED, 12, RoundingMode.HALF_UP));
            if (top == null) { closed = true; break; }
            lower = top;
        }
        if (!closed) throw new Missing("RULE_PARAMETER_INVALID", "The last slab must have a rate and no upper limit.");
        BigDecimal rebateLimit = p(params, "rebateLimit"), rebateMax = p(params, "rebateMax"), cessPct = p(params, "cessPct");
        BigDecimal after = tax;
        if (taxable.compareTo(rebateLimit) <= 0) after = tax.subtract(rebateMax.min(tax));
        else after = tax.min(taxable.subtract(rebateLimit));
        after = r(after.max(BigDecimal.ZERO), digits);
        BigDecimal cess = r(after.multiply(cessPct).divide(HUNDRED, 12, RoundingMode.HALF_UP), digits);
        return new TaxResult(r(taxable, digits), r(tax, digits), after, cess, after.add(cess));
    }

    /** Monthly tax deduction: the annual tax on the projected income, less tax already deducted this year, spread over the months left. */
    public static BigDecimal monthlyTds(BigDecimal projectedAnnualTax, BigDecimal alreadyDeducted, int monthsLeft, int digits) {
        if (monthsLeft < 1) throw new IllegalArgumentException("monthsLeft");
        BigDecimal remaining = projectedAnnualTax.subtract(alreadyDeducted).max(BigDecimal.ZERO);
        return r(remaining.divide(BigDecimal.valueOf(monthsLeft), 12, RoundingMode.HALF_UP), digits);
    }

    /** Projected annual taxable earnings: earlier months as actually paid, this month in full (including one-offs), and the recurring part for each month left after this one. A one-off is never repeated. */
    public static BigDecimal projectAnnual(BigDecimal priorActual, BigDecimal thisMonthTaxable, BigDecimal thisMonthRecurring, int monthsLeft) {
        if (monthsLeft < 1) throw new IllegalArgumentException("monthsLeft");
        return priorActual.add(thisMonthTaxable).add(thisMonthRecurring.multiply(BigDecimal.valueOf(monthsLeft - 1L)));
    }

    public record Bonus(boolean eligible, String reason, BigDecimal amount) {}

    /** Annual bonus preview: eligible when the monthly wage is within the ceiling and at least the minimum days were worked. The percentage is chosen by the employer within the rule's minimum and maximum. */
    public static Bonus bonus(BigDecimal monthlyWage, BigDecimal wageEarned, int daysWorked, int workingDays, BigDecimal pct, Map<String, String> rate, BigDecimal ceiling, int digits) {
        BigDecimal minPct = p(rate, "minPct"), maxPct = p(rate, "maxPct"), floor = p(rate, "minAmount"); int minDays = p(rate, "minDays").intValueExact();
        if (pct.compareTo(minPct) < 0 || pct.compareTo(maxPct) > 0) throw new Missing("PERCENT_OUT_OF_RANGE", "The bonus percentage must be between " + minPct.stripTrailingZeros().toPlainString() + " and " + maxPct.stripTrailingZeros().toPlainString() + ".");
        if (monthlyWage.compareTo(ceiling) > 0) return new Bonus(false, "Monthly wage " + monthlyWage.toPlainString() + " is above the bonus wage ceiling " + ceiling.toPlainString() + ".", BigDecimal.ZERO.setScale(digits));
        if (daysWorked < minDays) return new Bonus(false, "Worked " + daysWorked + " days; at least " + minDays + " are needed.", BigDecimal.ZERO.setScale(digits));
        BigDecimal byPct = wageEarned.multiply(pct).divide(HUNDRED, 12, RoundingMode.HALF_UP);
        BigDecimal floorPro = workingDays > 0 ? floor.multiply(BigDecimal.valueOf(Math.min(daysWorked, workingDays))).divide(BigDecimal.valueOf(workingDays), 12, RoundingMode.HALF_UP) : floor;
        return new Bonus(true, "Higher of " + pct.stripTrailingZeros().toPlainString() + "% of wages earned and the minimum amount reduced for days not worked.", r(byPct.max(floorPro), digits));
    }

    public record Gratuity(boolean eligible, String reason, int years, BigDecimal uncapped, BigDecimal amount, boolean capped) {}

    /** Gratuity: last monthly wage / divisor x days per year x years (a part year over six months counts as a year), capped. Fixed-term and death/disablement have their own service thresholds. */
    public static Gratuity gratuity(BigDecimal lastMonthlyWage, int completedYears, int extraMonths, String reason, Map<String, String> rule, int digits) {
        BigDecimal days = p(rule, "daysPerYear"), divisor = p(rule, "wageDivisor"), cap = p(rule, "maxAmount");
        int minYears = p(rule, "minYears").intValueExact(), fixedMin = p(rule, "fixedTermMinYears").intValueExact();
        int years = completedYears + (extraMonths > 6 ? 1 : 0);
        boolean exempt = "DEATH".equals(reason) || "DISABLEMENT".equals(reason);
        int need = exempt ? 0 : "FIXED_TERM".equals(reason) ? fixedMin : minYears;
        if (completedYears < need) return new Gratuity(false, "Needs " + need + " years of continuous service for " + reason + "; has " + completedYears + ".", years, BigDecimal.ZERO.setScale(digits), BigDecimal.ZERO.setScale(digits), false);
        BigDecimal un = r(lastMonthlyWage.divide(divisor, 12, RoundingMode.HALF_UP).multiply(days).multiply(BigDecimal.valueOf(years)), digits);
        boolean capped = un.compareTo(cap) > 0;
        return new Gratuity(true, "Last wage / " + divisor.stripTrailingZeros().toPlainString() + " x " + days.stripTrailingZeros().toPlainString() + " days x " + years + " years" + (capped ? ", capped" : ""), years, un, capped ? r(cap, digits) : un, capped);
    }
}
