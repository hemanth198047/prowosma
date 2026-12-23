package com.prowosma.backend.hr.payroll;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** Worked examples for the pure statutory arithmetic. The rule numbers here are test inputs, not statements of current law. */
class StatutoryCalcTest {
    private static BigDecimal b(String v) { return new BigDecimal(v); }

    @Test void faqWageExample() {
        // Labour ministry FAQ: remuneration 60,000, basic+DA 20,000, allowances 40,000 -> 10,000 added back, wage 30,000.
        StatutoryCalc.WageBase w = StatutoryCalc.wageBase(b("20000"), b("40000"), b("50"), 2);
        assertEquals(0, b("10000").compareTo(w.addBack()));
        assertEquals(0, b("30000").compareTo(w.wage()));
    }
    @Test void wageNoAddBackAtExactlyHalf() {
        StatutoryCalc.WageBase w = StatutoryCalc.wageBase(b("30000"), b("30000"), b("50"), 2);
        assertEquals(0, w.addBack().signum());
        assertEquals(0, b("30000").compareTo(w.wage()));
    }
    @Test void epfEitherSideOfCeiling() {
        StatutoryCalc.Contribution below = StatutoryCalc.epf(b("24999"), b("25000"), b("12"), b("12"), 2);
        assertEquals(0, b("2999.88").compareTo(below.employee()));
        StatutoryCalc.Contribution at = StatutoryCalc.epf(b("25000"), b("25000"), b("12"), b("12"), 2);
        assertEquals(0, b("3000.00").compareTo(at.employee()));
        StatutoryCalc.Contribution above = StatutoryCalc.epf(b("40000"), b("25000"), b("12"), b("12"), 2);
        assertEquals(0, b("3000.00").compareTo(above.employer()));
        StatutoryCalc.Contribution old = StatutoryCalc.epf(b("30000"), b("15000"), b("12"), b("12"), 2);
        assertEquals(0, b("1800.00").compareTo(old.employee()));
    }
    @Test void esiEitherSideOfCeiling() {
        StatutoryCalc.Contribution at = StatutoryCalc.esi(b("21000"), b("21000"), b("0.75"), b("3.25"), 2);
        assertEquals(0, b("157.50").compareTo(at.employee()));
        assertEquals(0, b("682.50").compareTo(at.employer()));
        StatutoryCalc.Contribution over = StatutoryCalc.esi(b("21000.01"), b("21000"), b("0.75"), b("3.25"), 2);
        assertEquals(0, over.employee().signum());
        assertEquals(0, over.employer().signum());
    }
    @Test void professionalTaxSlabs() {
        Map<String, String> p = Map.of("slab1_from", "10000", "slab1_amount", "100", "slab2_from", "20000", "slab2_amount", "200");
        assertEquals(0, StatutoryCalc.professionalTax(b("9999"), p, 2).signum());
        assertEquals(0, b("100").compareTo(StatutoryCalc.professionalTax(b("10000"), p, 2)));
        assertEquals(0, b("100").compareTo(StatutoryCalc.professionalTax(b("19999.99"), p, 2)));
        assertEquals(0, b("200").compareTo(StatutoryCalc.professionalTax(b("90000"), p, 2)));
        assertThrows(StatutoryCalc.Missing.class, () -> StatutoryCalc.professionalTax(b("1"), Map.of(), 2));
    }
    private static final Map<String, String> TAX = Map.ofEntries(Map.entry("standardDeduction", "75000"), Map.entry("slab1_upto", "400000"), Map.entry("slab1_rate", "0"), Map.entry("slab2_upto", "800000"), Map.entry("slab2_rate", "5"),
        Map.entry("slab3_upto", "1200000"), Map.entry("slab3_rate", "10"), Map.entry("slab4_rate", "15"), Map.entry("rebateLimit", "1200000"), Map.entry("rebateMax", "60000"), Map.entry("cessPct", "4"));
    @Test void taxRebateAndMarginalRelief() {
        // Invented slab numbers to exercise the arithmetic: taxable 1,200,000 gets the full rebate; just above it, tax is capped at the excess.
        assertEquals(0, StatutoryCalc.annualTax(b("1275000"), TAX, 2).total().signum());
        StatutoryCalc.TaxResult over = StatutoryCalc.annualTax(b("1275100"), TAX, 2);   // taxable 1,200,100: slab tax 60,015 but relief caps at 100
        assertEquals(0, b("100.00").compareTo(over.afterRebate()));
        assertEquals(0, b("104.00").compareTo(over.total()));
        StatutoryCalc.TaxResult high = StatutoryCalc.annualTax(b("1675000"), TAX, 2);   // taxable 1,600,000: 5% of 400k + 10% of 400k + 15% of 400k
        assertEquals(0, b("120000.00").compareTo(high.afterRebate()));
    }
    @Test void tdsSpreadsRemainingTax() {
        assertEquals(0, b("1000.00").compareTo(StatutoryCalc.monthlyTds(b("12000"), BigDecimal.ZERO, 12, 2)));
        assertEquals(0, b("1500.00").compareTo(StatutoryCalc.monthlyTds(b("12000"), b("3000"), 6, 2)));
        assertEquals(0, StatutoryCalc.monthlyTds(b("1000"), b("5000"), 3, 2).signum());
    }
    @Test void projectionDoesNotRepeatOneOffs() {
        // April: 100,000 recurring plus a 100,000 one-off, 12 months left. Only the recurring part repeats.
        assertEquals(0, b("1300000").compareTo(StatutoryCalc.projectAnnual(BigDecimal.ZERO, b("200000"), b("100000"), 12)));
        // December: 8 months paid at 100,000, this month 100,000, 3 months left including this one.
        assertEquals(0, b("1100000").compareTo(StatutoryCalc.projectAnnual(b("800000"), b("100000"), b("100000"), 3)));
        assertEquals(0, b("100000").compareTo(StatutoryCalc.projectAnnual(BigDecimal.ZERO, b("100000"), b("100000"), 1)));
    }
    @Test void bonusRules() {
        Map<String, String> rate = Map.of("minPct", "8.333333333", "maxPct", "20", "minAmount", "100", "minDays", "30");
        StatutoryCalc.Bonus ok = StatutoryCalc.bonus(b("21000"), b("252000"), 300, 300, b("8.333333333"), rate, b("21000"), 2);
        assertTrue(ok.eligible());
        assertEquals(0, b("21000.00").compareTo(ok.amount()));
        assertFalse(StatutoryCalc.bonus(b("21001"), b("252000"), 300, 300, b("10"), rate, b("21000"), 2).eligible());
        assertFalse(StatutoryCalc.bonus(b("10000"), b("5000"), 29, 300, b("10"), rate, b("21000"), 2).eligible());
        assertThrows(StatutoryCalc.Missing.class, () -> StatutoryCalc.bonus(b("10000"), b("5000"), 100, 300, b("21"), rate, b("21000"), 2));
        assertThrows(StatutoryCalc.Missing.class, () -> StatutoryCalc.bonus(b("10000"), b("5000"), 100, 300, b("8"), rate, b("21000"), 2));
    }
    @Test void gratuityRules() {
        Map<String, String> rule = Map.of("daysPerYear", "15", "wageDivisor", "26", "maxAmount", "2000000", "minYears", "5", "fixedTermMinYears", "1");
        StatutoryCalc.Gratuity g = StatutoryCalc.gratuity(b("26000"), 5, 7, "RESIGNATION", rule, 2);   // 7 extra months counts as 6th year: 26000/26*15*6
        assertEquals(6, g.years()); assertEquals(0, b("90000.00").compareTo(g.amount()));
        assertEquals(5, StatutoryCalc.gratuity(b("26000"), 5, 6, "RESIGNATION", rule, 2).years());
        assertFalse(StatutoryCalc.gratuity(b("26000"), 4, 11, "RESIGNATION", rule, 2).eligible());
        assertTrue(StatutoryCalc.gratuity(b("26000"), 1, 0, "FIXED_TERM", rule, 2).eligible());
        assertTrue(StatutoryCalc.gratuity(b("26000"), 0, 3, "DEATH", rule, 2).eligible());
        StatutoryCalc.Gratuity cap = StatutoryCalc.gratuity(b("1000000"), 30, 0, "RETIREMENT", rule, 2);
        assertTrue(cap.capped()); assertEquals(0, b("2000000.00").compareTo(cap.amount()));
        assertThrows(StatutoryCalc.Missing.class, () -> StatutoryCalc.gratuity(b("26000"), 5, 0, "RESIGNATION", Map.of("daysPerYear", "15"), 2));
    }
}
