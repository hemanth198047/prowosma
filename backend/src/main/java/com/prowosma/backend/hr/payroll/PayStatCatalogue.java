package com.prowosma.backend.hr.payroll;

import java.util.*;

/**
 * Statutory figures that were read from an official page while this was built, each with the page, and the day it was read. They are NOT active: a payroll
 * administrator reviews an entry against its source and adopts it, which writes an ordinary rule in their name. Anything not read from an official page
 * (state professional-tax slabs, income-tax slabs for the current tax year, the gratuity wage divisor, the EPS/EDLI split) is deliberately absent.
 */
final class PayStatCatalogue {
    private PayStatCatalogue() {}

    record Entry(String key, String kind, String jurisdiction, String effectiveFrom, String effectiveTo, Map<String, String> params, String sourceTitle, String sourceUrl, String note) {}

    static final String VERIFIED = "2026-12-23";
    private static final String FAQ = "https://www.labour.gov.in/static/uploads/2026/11/da640b1558a315e81e22ce5ac12f463f.pdf";

    private static Map<String, String> m(String... kv) { Map<String, String> r = new LinkedHashMap<>(); for (int i = 0; i < kv.length; i += 2) r.put(kv[i], kv[i + 1]); return r; }

    static final List<Entry> ENTRIES = List.of(
        new Entry("epf-rate-2023-07", "EPF_RATE", "IN", "2023-07-01", null, m("employeeRate", "12", "employerRate", "12"),
            "Ministry of Labour & Employment, Employees' Provident Fund Scheme page (posted 24 July 2023)", "https://www.labour.gov.in/static/uploads/2025/06/93561f36d5094b0cfe52570b4e8d2dc1.pdf",
            "12% each for employee and employer on wages. The page does not give the pension (EPS) or insurance (EDLI) split or admin charges, so the employer figure is one undivided 12%. The start month is the page's posting date; earlier months have no rule."),
        new Entry("epf-ceiling-2014-09", "EPF_CEILING", "IN", "2014-09-01", "2026-08-01", m("wageCeiling", "15000"),
            "Ministry of Labour & Employment, Employees' Provident Fund Scheme page (posted 24 July 2023)", "https://www.labour.gov.in/static/uploads/2025/06/93561f36d5094b0cfe52570b4e8d2dc1.pdf",
            "Rs 15,000 per month since 01.09.2014, ended with August 2026 because the ceiling was raised on 17 September 2026."),
        new Entry("epf-ceiling-2026-10", "EPF_CEILING", "IN", "2026-10-01", null, m("wageCeiling", "25000"),
            "Ministry of Labour & Employment press release, 16 September 2026: wage ceiling for mandatory EPFO coverage raised to Rs 25,000 from 17 September 2026", "https://www.labour.gov.in/static/uploads/2026/09/4f607a88c5342aeb980c6b999997caab.pdf",
            "The release states the coverage ceiling. Using it as the contribution cap is the adopter's judgement. September 2026 is deliberately left without a rule because the change took effect mid-month and the release doesn't say how that month is treated: payroll for it refuses until you add a rule for it."),
        new Entry("esi-rate-2019-07", "ESI_RATE", "IN", "2019-07-01", null, m("employeeRate", "0.75", "employerRate", "3.25"),
            "ESIC, Contribution page (dated 2025-04-04)", "https://esic.gov.in/contribution",
            "Employee 0.75% and employer 3.25% from 01.07.2019. The page's exemption for daily wage up to Rs 176 is not applied by this system."),
        new Entry("esi-ceiling-2026-03", "ESI_CEILING", "IN", "2026-03-01", null, m("wageCeiling", "21000"),
            "Ministry of Labour & Employment, Additional FAQs on Labour Codes (as on 16.03.2026), question 12", "https://www.labour.gov.in/static/uploads/2026/03/a4ccf4c6d97c4f1f36a6d83f8c64213d.pdf",
            "Rs 21,000 per month notified for ESI coverage. The page says nothing about a higher ceiling for persons with disability, which this system does not model."),
        new Entry("wage-definition-2025-12", "WAGE_DEFINITION", "IN", "2025-12-01", null, m("addBackThresholdPct", "50"),
            "Ministry of Labour & Employment, Compilation of FAQs on Four Labour Codes and Central Rules (as on 25.10.2026)", FAQ,
            "Wages are basic, dearness allowance and retaining allowance; excluded payments above 50% of total remuneration are added back (worked example: remuneration 60,000, basic+DA 20,000, allowances 40,000, wage 30,000). The codes took effect 21.11.2025; the first full month is December 2025."),
        new Entry("bonus-rate-2025-12", "BONUS_RATE", "IN", "2025-12-01", null, m("minPct", "8.333333333", "maxPct", "20", "minAmount", "100", "minDays", "30"),
            "Code on Wages, 2019, section 26 (Ministry of Labour & Employment text)", "https://www.labour.gov.in/static/uploads/2025/06/c328da14bbb15fc4ad571dc33e7a4ab3.pdf",
            "Minimum bonus eight and one-third per cent of wages or Rs 100 whichever is higher; maximum 20%; at least 30 days worked. 8.333333333 is a rounding of one-third of 25."),
        new Entry("gratuity-2025-12", "GRATUITY", "IN", "2025-12-01", null, m("daysPerYear", "15", "wageDivisor", "26", "maxAmount", "2000000", "minYears", "5", "fixedTermMinYears", "1"),
            "Code on Social Security, 2020, section 53 (Ministry of Labour & Employment text); cap and fixed-term service from the FAQ compilation as on 25.10.2026", "https://apps.labour.gov.in/cgit/sites/default/files/Social%20Security%20Code,%202020.pdf",
            "Fifteen days' wages per year of service, a monthly-rated employee's day rate is the last monthly wage divided by twenty-six (section 53, Explanation 3), five years' continuous service. The Act leaves the maximum amount to a notification; the Rs 20 lakh cap and one-year service for fixed-term employees come from the Labour Ministry FAQ compilation (" + FAQ + "), not from the notification itself."),
        new Entry("bonus-ceiling-2026-08", "BONUS_CEILING", "IN", "2026-08-01", null, m("wageCeiling", "21000", "aboveCeilingCap", "1"),
            "Ministry of Labour & Employment, Compilation of FAQs on Four Labour Codes (as on 25.10.2026), question 56: the Rs 21,000 ceiling continues under the notification dated 25.08.2026", FAQ,
            "The start month is the notification's month; the FAQ says the ceiling continues, so earlier months may also be covered by the previous notification, which was not read.")
    );

    /** What each rule kind the engine looks up needs. A rule saved under any other kind or without these is never found or refused at once. */
    static final Map<String, List<String>> KINDS = new LinkedHashMap<>();
    static {
        KINDS.put("ESI_DISABILITY_CEILING", List.of("wageCeiling")); KINDS.put("ESI_PERIOD", List.of("firstPeriodStartMonth", "secondPeriodStartMonth")); KINDS.put("BONUS_SURPLUS", List.of("allocablePct")); KINDS.put("GRATUITY_EXEMPTION", List.of("exemptCap")); KINDS.put("LEAVE_ENCASHMENT_EXEMPTION", List.of("exemptCap"));
        KINDS.put("EPF_SPLIT", List.of("epsRate", "epsWageCeiling", "edliWageCeiling"));
        KINDS.put("WAGE_DEFINITION", List.of("addBackThresholdPct"));
        KINDS.put("EPF_RATE", List.of("employeeRate", "employerRate")); KINDS.put("EPF_CEILING", List.of("wageCeiling"));
        KINDS.put("ESI_RATE", List.of("employeeRate", "employerRate")); KINDS.put("ESI_CEILING", List.of("wageCeiling"));
        KINDS.put("PT", List.of("slab1_from", "slab1_amount"));
        KINDS.put("TDS_SLABS", List.of("standardDeduction", "slab1_rate", "rebateLimit", "rebateMax", "cessPct", "surchargeFloor"));
        // old regime: slabs depend on the person's age band, so the rule says which ages it covers (minAge inclusive, maxAge exclusive; an absent bound is open). Up to three bands, checked in this order.
        KINDS.put("TDS_SLABS_OLD", List.of("standardDeduction", "slab1_rate", "rebateLimit", "rebateMax", "cessPct", "surchargeFloor"));
        KINDS.put("TDS_SLABS_OLD_B", List.of("standardDeduction", "slab1_rate", "rebateLimit", "rebateMax", "cessPct", "surchargeFloor"));
        KINDS.put("TDS_SLABS_OLD_C", List.of("standardDeduction", "slab1_rate", "rebateLimit", "rebateMax", "cessPct", "surchargeFloor"));
        KINDS.put("BONUS_RATE", List.of("minPct", "maxPct", "minAmount", "minDays")); KINDS.put("BONUS_CEILING", List.of("wageCeiling"));
        KINDS.put("GRATUITY", List.of("daysPerYear", "wageDivisor", "maxAmount", "minYears", "fixedTermMinYears"));
    }
    static final Map<String, String> KIND_NOTES = Map.of("PT", "Jurisdiction is a state such as IN-MH; add slabN_from and slabN_amount pairs (N=1..12).",
        "TDS_SLABS", "Add slabN_upto and slabN_rate for N=1.. (the last slab has a rate and no upto). surchargeFloor is the taxable income above which surcharge applies and payroll refuses.",
        "GRATUITY", "wageDivisor is the days a month is divided into (see the Act).");

    static Entry find(String key) { for (Entry e : ENTRIES) if (e.key().equals(key)) return e; return null; }
}
