package com.prowosma.backend.hr.payroll;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.*;

/**
 * Applies statutory rules (held as data) to a payslip. Switched off by default per workspace; when on, anything the calculation needs that is not on file
 * (a rule, a component class, an employee's statutory profile) makes the run refuse rather than guess.
 */
class PayStatutory {
    static final String IN = "IN";
    static final String DATE = "2026-12-23";
    private final MongoTemplate mongo;
    PayStatutory(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    /** The rule in force for a kind, place and month: effective on or before the month, and not ended before it. */
    PayStatutoryRule ruleFor(String org, String kind, String jurisdiction, YearMonth month) {
        String m = month.atDay(1).toString();
        Criteria open = new Criteria().orOperator(Criteria.where("effectiveTo").is(null), Criteria.where("effectiveTo").gte(m));
        PayStatutoryRule r = mongo.findOne(Query.query(org(org).and("kind").is(kind).and("jurisdiction").is(jurisdiction).and("effectiveFrom").lte(m).andOperator(open)).with(Sort.by(Sort.Direction.DESC, "effectiveFrom")).limit(1), PayStatutoryRule.class);
        if (r == null) throw HrException.conflict("RULE_MISSING", "No verified " + kind + " rule for " + jurisdiction + " is on file for " + month + ". Add one, with its official source, before running this.");
        return r;
    }

    /** Payslips of approved or posted runs for one person between two months (inclusive). Drafts never count as history. */
    private List<Payslip> approvedSlips(String org, String employeeId, String fromMonth, String toMonth) {
        Set<String> ok = new HashSet<>();
        for (PayrollRun r : mongo.find(Query.query(org(org).and("month").gte(fromMonth).lte(toMonth).and("status").in("APPROVED", "POSTED")), PayrollRun.class)) ok.add(r.getId());
        if (ok.isEmpty()) return List.of();
        return mongo.find(Query.query(org(org).and("employeeId").is(employeeId).and("runId").in(ok)), Payslip.class);
    }
    private static boolean hasEsi(Payslip q) {
        for (Payslip.Line l : q.getLines()) if ("STAT_ESI".equals(l.getSource()) && l.getAmount() != null && l.getAmount().signum() > 0) return true;
        return false;
    }

    /** A rule that is allowed to be absent: null when none is on file for the month. */
    PayStatutoryRule optionalRule(String org, String kind, String jurisdiction, YearMonth month) {
        try { return ruleFor(org, kind, jurisdiction, month); } catch (HrException ex) { if ("RULE_MISSING".equals(ex.getCode())) return null; throw ex; }
    }

    private static HrException refuse(StatutoryCalc.Missing m) { return HrException.conflict(m.code(), m.getMessage()); }

    PayStatProfile profile(String org, String employeeId) { return mongo.findOne(Query.query(Criteria.where("_id").is(org + ":" + employeeId)), PayStatProfile.class); }

    private static Payslip.RuleUse use(PayStatutoryRule r, String note) {
        Payslip.RuleUse u = new Payslip.RuleUse(); u.setRuleId(r.getId()); u.setKind(r.getKind()); u.setJurisdiction(r.getJurisdiction()); u.setEffectiveFrom(r.getEffectiveFrom());
        u.setSourceUrl(r.getSourceUrl()); u.setVerifiedOn(r.getVerifiedOn()); u.setVerifiedBy(r.getVerifiedBy()); u.setParameters(new LinkedHashMap<>(r.getParameters())); u.setNote(note); return u;
    }

    private static Payslip.Line line(String name, String source, String basis, BigDecimal amount) {
        Payslip.Line l = new Payslip.Line(); l.setName(name); l.setKind("DEDUCTION"); l.setSource(source); l.setBasis(basis); l.setAmount(amount); return l;
    }

    /** Adds statutory deductions and employer contributions to a calculated payslip. Does nothing when no statutory scheme is switched on. */
    void apply(String org, YearMonth ym, String cur, PaySettings s, HrEmployee e, Payslip p, Map<String, PayComponent> comps) {
        if (!(s.isEpfOn() || s.isEsiOn() || s.isPtOn() || s.isTdsOn())) return;
        int digits = com.prowosma.backend.accounting.core.AccMoney.digits(cur);
        String who = e.getEmployeeNumber() + " " + p.getEmployeeName();
        PayStatProfile pr = profile(org, e.getId());
        if (pr == null) throw HrException.conflict("STAT_PROFILE_MISSING", "Statutory payroll is on, but " + who + " has no statutory profile. Set their provident fund, ESI, professional tax state and tax regime first (it can say none apply).").with("employee", who);
        BigDecimal basicDa = BigDecimal.ZERO, excluded = BigDecimal.ZERO, taxable = BigDecimal.ZERO, recurring = BigDecimal.ZERO;
        for (Payslip.Line l : p.getLines()) {
            if (!"EARNING".equals(l.getKind())) continue;
            if ("DEDREFUND".equals(l.getSource())) continue;     // deductions given back are not wages and not taxable income
            if ("REIMBURSEMENT".equals(l.getSource())) { if (Boolean.TRUE.equals(l.getTaxable())) taxable = taxable.add(l.getAmount()); continue; }     // only a reimbursement the company marked taxable counts, and only toward tax
            String cls; boolean tax = true;
            if ("BASIC".equals(l.getSource())) cls = "BASIC_DA";
            else if ("ONEOFF".equals(l.getSource())) { cls = Boolean.TRUE.equals(l.getTerminal()) ? "NOT_WAGE" : "EXCLUDED"; tax = !Boolean.FALSE.equals(l.getTaxable()); }       // KI-126: termination gratuity is outside the wage test (Code on Wages s.2(y)(j)); bonus, commission, overtime and the like stay in it
            else {
                PayComponent pc = comps.get(l.getComponentId());
                cls = pc == null ? null : pc.getWageClass(); tax = pc == null || pc.isTaxable();
                if (cls == null && (pr.isEpfMember() && s.isEpfOn() || pr.isEsiMember() && s.isEsiOn()))
                    throw HrException.conflict("COMPONENT_UNCLASSIFIED", "The earning \"" + l.getName() + "\" has no wage class (basic and dearness allowance, excluded payment, or not part), so the statutory wage can't be worked out.").with("component", l.getName());
            }
            if ("BASIC_DA".equals(cls)) basicDa = basicDa.add(l.getAmount()); else if ("EXCLUDED".equals(cls)) excluded = excluded.add(l.getAmount());
            if (tax) { taxable = taxable.add(l.getAmount()); if (!"ONEOFF".equals(l.getSource())) recurring = recurring.add(l.getAmount()); }
        }
        // employer-paid benefit value that the dated tax rule says counts as income (PAY-012): for income tax only, not for provident fund, ESI or professional tax
        BigDecimal benefitTax = p.getTaxableBenefit() == null ? BigDecimal.ZERO : p.getTaxableBenefit(), benefitRecurring = p.getTaxableBenefitRecurring() == null ? BigDecimal.ZERO : p.getTaxableBenefitRecurring();
        if (taxable.add(benefitTax).signum() < 0) benefitTax = taxable.negate();      // a refund of earlier taxed value can lower this month to nothing, not below
        List<Payslip.Line> add = new ArrayList<>(), employer = new ArrayList<>();
        List<Payslip.RuleUse> used = new ArrayList<>();
        try {
            if ((s.isEpfOn() && pr.isEpfMember()) || (s.isEsiOn() && pr.isEsiMember())) {
                PayStatutoryRule wd = ruleFor(org, "WAGE_DEFINITION", IN, ym);
                StatutoryCalc.WageBase wb = StatutoryCalc.wageBase(basicDa, excluded, StatutoryCalc.p(wd.getParameters(), "addBackThresholdPct"), digits);
                p.setStatutoryWage(wb.wage()); used.add(use(wd, "basic+DA " + wb.basicDa() + ", excluded payments " + wb.excluded() + ", added back " + wb.addBack() + ", statutory wage " + wb.wage()));
                if (s.isEpfOn() && pr.isEpfMember()) {
                    PayStatutoryRule rate = ruleFor(org, "EPF_RATE", IN, ym), ceil = ruleFor(org, "EPF_CEILING", IN, ym);
                    StatutoryCalc.Contribution c = StatutoryCalc.epf(wb.wage(), StatutoryCalc.p(ceil.getParameters(), "wageCeiling"), StatutoryCalc.p(rate.getParameters(), "employeeRate"), StatutoryCalc.p(rate.getParameters(), "employerRate"), digits);
                    add.add(line("Provident fund (employee)", "STAT_EPF", "employee rate on " + c.base() + ": " + c.note(), c.employee()));
                    employer.add(line("Provident fund (employer)", "STAT_EPF", "employer rate on " + c.base() + ": " + c.note(), c.employer()));
                    used.add(use(rate, null)); used.add(use(ceil, c.note()));
                }
                if (s.isEsiOn() && pr.isEsiMember()) {
                    boolean exempt = pr.getEsiExemptFrom() != null && pr.getEsiExemptFrom().compareTo(ym.toString()) <= 0 && (pr.getEsiExemptTo() == null || pr.getEsiExemptTo().compareTo(ym.toString()) >= 0);
                    boolean employeeOnly = exempt && "EMPLOYEE_ONLY".equals(pr.getEsiExemptScope());
                    if (exempt) { Payslip.RuleUse ex = new Payslip.RuleUse(); ex.setKind("ESI_EXEMPTION"); ex.setJurisdiction(IN); ex.setNote((employeeOnly ? "No employee ESI for " : "No ESI for ") + ym + ": " + pr.getEsiExemptReason() + " (" + pr.getEsiExemptRef() + ")"); used.add(ex); }
                    if (!exempt || employeeOnly) {
                    PayStatutoryRule rate = ruleFor(org, "ESI_RATE", IN, ym), ceil;
                    try { ceil = ruleFor(org, pr.isEsiDisability() ? "ESI_DISABILITY_CEILING" : "ESI_CEILING", IN, ym); }
                    catch (HrException ex) { if (pr.isEsiDisability()) throw HrException.conflict("RULE_MISSING", who + " is marked as having a disability, which has its own ESI wage ceiling, but no verified ESI_DISABILITY_CEILING rule is on file for " + ym + ". Add it from the official text, or correct the profile."); throw ex; }
                    BigDecimal ceilingAmt = StatutoryCalc.p(ceil.getParameters(), "wageCeiling");
                    String periodNote = "";
                    if (wb.wage().compareTo(ceilingAmt) > 0) {
                        // Someone who was charged ESI earlier may have to stay in until the contribution period ends. That is decided by the ESI_PERIOD rule, never assumed either way.
                        PayStatutoryRule period = optionalRule(org, "ESI_PERIOD", IN, ym);
                        YearMonth prev = ym.minusMonths(1); boolean chargedLastMonth = false;
                        if (period == null) {
                            for (Payslip q : approvedSlips(org, e.getId(), prev.toString(), prev.toString())) if (hasEsi(q)) chargedLastMonth = true;
                            if (chargedLastMonth) throw HrException.conflict("ESI_PERIOD_RULE_MISSING", who + " had ESI deducted in " + prev + " and now earns above the ESI ceiling. Whether it continues until the end of the contribution period is set by an ESI_PERIOD rule, which isn't on file. Add it from the official text, or mark the person as no longer an ESI member.");
                        } else {
                            int m1 = new BigDecimal(period.getParameters().get("firstPeriodStartMonth")).intValue(), m2 = new BigDecimal(period.getParameters().get("secondPeriodStartMonth")).intValue();
                            int startMonth = ym.getMonthValue() >= m2 ? m2 : ym.getMonthValue() >= m1 ? m1 : m2;
                            YearMonth periodStart = YearMonth.of(startMonth > ym.getMonthValue() ? ym.getYear() - 1 : ym.getYear(), startMonth);
                            boolean inside = false;
                            for (Payslip q : approvedSlips(org, e.getId(), periodStart.toString(), prev.toString())) if (hasEsi(q)) inside = true;
                            if (inside) { ceilingAmt = wb.wage(); periodNote = " Continues because ESI was deducted earlier in the contribution period that began " + periodStart + "."; used.add(use(period, "contribution period from " + periodStart)); }
                        }
                    }
                    StatutoryCalc.Contribution c = StatutoryCalc.esi(wb.wage(), ceilingAmt, StatutoryCalc.p(rate.getParameters(), "employeeRate"), StatutoryCalc.p(rate.getParameters(), "employerRate"), digits);
                    if (c.employee().signum() > 0 || c.employer().signum() > 0) {
                        if (!employeeOnly) add.add(line("ESI (employee)", "STAT_ESI", c.note() + periodNote, c.employee()));
                        employer.add(line("ESI (employer)", "STAT_ESI", c.note() + periodNote, c.employer()));
                    }
                    used.add(use(rate, null)); used.add(use(ceil, c.note()));
                    }
                }
            }
            if (s.isPtOn() && pr.getPtJurisdiction() != null) {
                PayStatutoryRule pt = ruleFor(org, "PT", pr.getPtJurisdiction(), ym);
                BigDecimal amt = StatutoryCalc.professionalTax(taxable, pt.getParameters(), digits);
                if (amt.signum() > 0) add.add(line("Professional tax", "STAT_PT", pr.getPtJurisdiction() + " slab on earnings " + taxable.toPlainString(), amt));
                used.add(use(pt, "earnings " + taxable.toPlainString() + " gives " + amt.toPlainString()));
            }
            BigDecimal tds = BigDecimal.ZERO;
            if (s.isTdsOn() && pr.getTaxRegime() != null && !"NONE".equals(pr.getTaxRegime())) {
                String regime = pr.getTaxRegime();
                int fyStartYear = ym.getMonthValue() >= 4 ? ym.getYear() : ym.getYear() - 1;
                PayStatutoryRule tr;
                if ("NEW".equals(regime)) tr = ruleFor(org, "TDS_SLABS", IN, ym);
                else {
                    // old regime: the slab rule for the person's age band on the last day of the tax year; none on file means the run refuses rather than borrowing the new-regime slabs
                    if (e.getDateOfBirth() == null || e.getDateOfBirth().isBlank()) throw HrException.conflict("DOB_MISSING", who + " is on the old tax regime, whose slabs depend on age, but has no date of birth on file.");
                    int age = java.time.Period.between(java.time.LocalDate.parse(e.getDateOfBirth().substring(0, 10)), java.time.LocalDate.of(fyStartYear + 1, 3, 31)).getYears();
                    tr = null;
                    for (String k : List.of("TDS_SLABS_OLD", "TDS_SLABS_OLD_B", "TDS_SLABS_OLD_C")) {
                        PayStatutoryRule cand = optionalRule(org, k, IN, ym);
                        if (cand == null) continue;
                        Map<String, String> cp = cand.getParameters();
                        if ((cp.get("minAge") == null || age >= new BigDecimal(cp.get("minAge")).intValue()) && (cp.get("maxAge") == null || age < new BigDecimal(cp.get("maxAge")).intValue())) { tr = cand; break; }
                    }
                    if (tr == null) throw HrException.conflict("RULE_MISSING", "No verified old-regime slab rule (TDS_SLABS_OLD) covering age " + age + " (on 31 March " + (fyStartYear + 1) + ") is on file for " + ym + " for " + who + ". Add it from the official text.");
                }
                YearMonth fyStart = YearMonth.of(fyStartYear, 4);
                if (tr.getEffectiveFrom().compareTo(fyStart.atDay(1).toString()) < 0)
                    throw HrException.conflict("TDS_RULE_STALE", "The income-tax rule on file starts " + tr.getEffectiveFrom().substring(0, 7) + ", before this tax year began (" + fyStart + "). Slabs and rebates change by year: add a checked rule for the tax year starting " + fyStart + ".");
                int monthsLeft = (fyStartYear + 1 - ym.getYear()) * 12 + 3 - ym.getMonthValue() + 1;
                YearMonth joined = YearMonth.parse(e.getJoinDate().substring(0, 7));
                YearMonth first = joined.isAfter(fyStart) ? joined : fyStart;
                Map<String, Payslip> priorByMonth = new HashMap<>();
                Set<String> manySlips = new HashSet<>();      // a month paid in several weekly or fortnightly slips can't stand for one month of tax: treated as a gap
                for (Payslip q : mongo.find(Query.query(org(org).and("employeeId").is(e.getId()).and("month").gte(first.toString()).lt(ym.toString())), Payslip.class)) if (priorByMonth.put(q.getMonth(), q) != null) manySlips.add(q.getMonth());
                Set<String> runIds = new HashSet<>(); for (Payslip q : priorByMonth.values()) runIds.add(q.getRunId());
                Set<String> final_ = new HashSet<>(); if (!runIds.isEmpty()) for (PayrollRun r : mongo.find(Query.query(Criteria.where("_id").in(runIds).and("status").in("APPROVED", "POSTED")), PayrollRun.class)) final_.add(r.getId());
                BigDecimal priorGross = BigDecimal.ZERO, priorTds = BigDecimal.ZERO;
                List<String> gaps = new ArrayList<>();
                for (YearMonth m = first; m.isBefore(ym); m = m.plusMonths(1)) {
                    Payslip q = priorByMonth.get(m.toString());
                    if (q == null || manySlips.contains(m.toString()) || !final_.contains(q.getRunId()) || q.getTaxableGross() == null) { gaps.add(m.toString()); continue; }
                    priorGross = priorGross.add(q.getTaxableGross()); priorTds = priorTds.add(q.getTdsAmount() == null ? BigDecimal.ZERO : q.getTdsAmount());
                }
                if (!gaps.isEmpty()) throw HrException.conflict("TDS_HISTORY_INCOMPLETE", "Income tax needs every earlier month of the tax year for " + who + " from an approved run with statutory figures, but these are missing: " + String.join(", ", gaps) + ". Approve those runs (recalculated with statutory payroll on), or switch income tax on from April.").with("months", gaps);
                BigDecimal projected = StatutoryCalc.projectAnnual(priorGross, taxable.add(benefitTax), recurring.add(benefitRecurring), monthsLeft);
                BigDecimal surchargeFloor = StatutoryCalc.p(tr.getParameters(), "surchargeFloor");
                HrDeclRules.Applied decl = HrDeclRules.applied(mongo, org, e.getId(), fyStartYear, regime, IN, digits);      // PAY-017: accepted rules only; zero when there are none
                if (decl.deduction().signum() > 0) p.setDeclarationDeduction(decl.deduction());
                StatutoryCalc.TaxResult t = StatutoryCalc.annualTax(projected.subtract(decl.deduction()).max(BigDecimal.ZERO), tr.getParameters(), digits);
                if (t.taxableIncome().compareTo(surchargeFloor) > 0) throw HrException.conflict("TDS_SURCHARGE_UNSUPPORTED", who + "'s projected taxable income is above " + surchargeFloor.toPlainString() + ", where surcharge applies. Surcharge isn't computed; deduct their tax manually.");
                tds = StatutoryCalc.monthlyTds(t.total(), priorTds, monthsLeft, digits);
                String basis = (decl.deduction().signum() > 0 ? "verified declarations " + decl.deduction().toPlainString() + " (" + String.join("; ", decl.notes()) + ") deducted; " : "") + "projected annual earnings " + projected.toPlainString() + " (earlier months " + priorGross.toPlainString() + " + this month " + taxable.add(benefitTax).toPlainString() + (benefitTax.signum() > 0 ? " incl. " + benefitTax.toPlainString() + " employer-paid benefit value" : "") + " + " + (monthsLeft - 1) + " x recurring " + recurring.add(benefitRecurring).toPlainString() + "), annual tax " + t.total().toPlainString() + ", less already deducted " + priorTds.toPlainString() + ", over " + monthsLeft + " month(s)";
                if (tds.signum() > 0) add.add(line("Income tax (TDS)", "STAT_TDS", basis, tds));
                used.add(use(tr, basis));
            }
            p.setTdsAmount(tds);
        } catch (StatutoryCalc.Missing m) { throw refuse(m); }
        p.setTaxableGross(taxable.add(benefitTax));
        BigDecimal ded = BigDecimal.ZERO, emp = BigDecimal.ZERO;
        for (Payslip.Line l : add) { p.getLines().add(l); ded = ded.add(l.getAmount()); }
        for (Payslip.Line l : employer) { p.getEmployerLines().add(l); emp = emp.add(l.getAmount()); }
        p.setTotalDeductions(p.getTotalDeductions().add(ded)); p.setNet(p.getNet().subtract(ded)); p.setEmployerTotal((p.getEmployerTotal() == null ? BigDecimal.ZERO : p.getEmployerTotal()).add(emp)); { List<Payslip.RuleUse> all = new ArrayList<>(p.getRulesUsed() == null ? List.<Payslip.RuleUse>of() : p.getRulesUsed()); all.addAll(used); p.setRulesUsed(all); }
    }
}
