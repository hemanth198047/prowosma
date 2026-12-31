package com.prowosma.backend.hr.payroll;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.app.HrFeature;
import com.prowosma.backend.hr.app.HrLeave;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrDepartment;
import com.prowosma.backend.hr.model.HrLeaveType;
import com.prowosma.backend.accounting.app.AccContext;
import com.prowosma.backend.accounting.app.AccJournals;
import com.prowosma.backend.accounting.app.AccPeriods;
import com.prowosma.backend.accounting.core.AccException;
import com.prowosma.backend.accounting.core.AccMoney;
import com.prowosma.backend.accounting.core.JournalRules;
import com.prowosma.backend.accounting.model.AccAccount;
import com.prowosma.backend.accounting.model.AccJournalEntry;
import java.nio.charset.StandardCharsets;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Payroll: components, pay assignments, monthly runs and payslips. See DECISIONS D-008.
 * Calculation is separate from payment: nothing here pays anyone. Statutory deductions (EPF, ESI, professional tax, TDS) are calculated only when switched on in settings, from rules held as data (see PayStatutory); gratuity can be paid through final settlement and a bonus run can be applied as voidable lines, both from rules on file; otherwise no statutory deduction is calculated,
 * because no official rate has been fetched and cited; a deduction like that has to be set up by hand as an ordinary component.
 */
@Service
public class HrPayroll {
    static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    static final long CLAIM_MS = 5 * 60_000L;
    private final MongoTemplate mongo;
    private final HrFeature feature;
    private final HrLeave leave;

    private final AccContext accCtx;
    private final AccJournals journals;
    private final AccPeriods periods;
    private final PayStatutory stat;
    @org.springframework.beans.factory.annotation.Autowired @org.springframework.context.annotation.Lazy private HrBonusSurplus bonusSurplus;

    public HrPayroll(MongoTemplate mongo, HrFeature feature, HrLeave leave, AccContext accCtx, AccJournals journals, AccPeriods periods, com.prowosma.backend.hr.app.HrAttendanceLopService unpaid, com.prowosma.backend.hr.app.HrOvertimeFromAttendance overtimeAtt, com.prowosma.backend.hr.app.HrDocuments files, com.prowosma.backend.service.FileStorageService storage, PayCalendars calendars) {
        this.calendars = calendars;
        this.files = files; this.storage = storage; this.overtimeAtt = overtimeAtt; this.unpaid = unpaid; this.mongo = mongo; this.feature = feature; this.leave = leave; this.accCtx = accCtx; this.journals = journals; this.periods = periods; this.stat = new PayStatutory(mongo);
    }

    private final PayCalendars calendars;
    private final com.prowosma.backend.hr.app.HrAttendanceLopService unpaid;
    private final com.prowosma.backend.hr.app.HrDocuments files;
    private final com.prowosma.backend.service.FileStorageService storage;
    private final com.prowosma.backend.hr.app.HrOvertimeFromAttendance overtimeAtt;

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    // ───────────────────────── access ─────────────────────────
    /** The separate-approver setting, for the pay-change approval to follow. */
    public boolean separateApproverRequired(String org) { return settings(org).isRequireSeparateApprover(); }

    public boolean isPayrollAdmin(HrContext.Ctx c) {
        return c.workspaceAdmin() || mongo.exists(Query.query(Criteria.where("_id").is(c.org() + ":" + c.email())), PayrollAdmin.class);
    }

    private void requireOn(HrContext.Ctx c) {
        if (!feature.payrollOn(c.org())) throw new HrException(HttpStatus.NOT_FOUND, "FEATURE_DISABLED", "Payroll isn't turned on for this workspace. An admin can turn it on under Admin Centre → Feature flags (payroll).");
    }

    /** For services outside this package that act for payroll administrators only. */
    public void requireAdminAccess(HrContext.Ctx c) { requireAdmin(c); }

    private void requireAdmin(HrContext.Ctx c) {
        requireOn(c);
        if (!isPayrollAdmin(c)) throw HrException.forbidden("Only payroll administrators can do that.");
    }

    public Map<String, Object> access(HrContext.Ctx c) {
        Map<String, Object> m = new LinkedHashMap<>();
        boolean on = feature.payrollOn(c.org());
        m.put("enabled", on); m.put("admin", on && isPayrollAdmin(c)); m.put("workspaceAdmin", c.workspaceAdmin());
        return m;
    }

    public List<String> admins(HrContext.Ctx c) {
        requireOn(c);
        if (!c.workspaceAdmin()) throw HrException.forbidden("Only a workspace owner or admin can see this.");
        List<String> out = new ArrayList<>();
        for (PayrollAdmin a : mongo.find(Query.query(org(c.org())).with(Sort.by("email")), PayrollAdmin.class)) out.add(a.getEmail());
        return out;
    }

    public void grant(HrContext.Ctx c, String email, boolean on, java.util.function.Predicate<String> isMember) {
        requireOn(c);
        if (!c.workspaceAdmin()) throw HrException.forbidden("Only a workspace owner or admin can grant payroll access.");
        String e = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (e.isEmpty()) throw HrException.invalid("INVALID_EMAIL", "Enter an email address.");
        if (on) {
            if (!isMember.test(e)) throw HrException.invalid("NOT_A_MEMBER", "That person isn't a member of this workspace.");
            PayrollAdmin a = new PayrollAdmin(); a.setId(c.org() + ":" + e); a.setOrganizationId(c.org()); a.setEmail(e);
            try { mongo.insert(a); } catch (DuplicateKeyException already) { /* idempotent */ }
        } else mongo.remove(Query.query(Criteria.where("_id").is(c.org() + ":" + e)), PayrollAdmin.class);
    }

    // ───────────────────────── settings ─────────────────────────
    private PaySettings settings(String org) { PaySettings s = mongo.findOne(Query.query(Criteria.where("_id").is(org)), PaySettings.class); if (s == null) { s = new PaySettings(); s.setId(org); s.setOrganizationId(org); } return s; }

    public Map<String, Object> getSettings(HrContext.Ctx c) {
        requireAdmin(c);
        PaySettings s = settings(c.org());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("requireSettlementApproval", s.isRequireSettlementApproval()); m.put("settlementAcknowledgement", s.isSettlementAcknowledgement()); m.put("loanInterestSignedOff", s.getLoanInterestSignedOffBy() != null); m.put("correctionSignedOff", s.getCorrectionSignedOffBy() != null); m.put("currency", s.getCurrency() == null ? "" : s.getCurrency()); m.put("requireSeparateApprover", s.isRequireSeparateApprover()); m.put("requirePayChangeApproval", s.isRequirePayChangeApproval()); m.put("requireExceptionApproval", s.isRequireExceptionApproval()); m.put("benefitsInPayroll", s.isBenefitsInPayroll()); m.put("requireOneOffApproval", s.isRequireOneOffApproval()); m.put("inputCutoffDay", s.getInputCutoffDay());
        m.put("expenseAccountId", s.getExpenseAccountId()); m.put("netPayableAccountId", s.getNetPayableAccountId()); m.put("deductionsPayableAccountId", s.getDeductionsPayableAccountId()); m.put("loanRecoveryAccountId", s.getLoanRecoveryAccountId()); m.put("loanInterestAccountId", s.getLoanInterestAccountId()); m.put("payDay", s.getPayDay()); m.put("paidInNextMonth", s.isPaidInNextMonth()); m.put("standardMonthlyHours", s.getStandardMonthlyHours());
        m.put("declarationProofRequired", s.isDeclarationProofRequired()); m.put("declarationLockedYears", s.getDeclarationLockedYears() == null ? List.of() : s.getDeclarationLockedYears()); m.put("epfOn", s.isEpfOn()); m.put("esiOn", s.isEsiOn()); m.put("ptOn", s.isPtOn()); m.put("tdsOn", s.isTdsOn()); m.put("employerContribExpenseAccountId", s.getEmployerContribExpenseAccountId());
        m.put("bankLayout", layoutView(s.getBankLayout())); m.put("bankColumns", BANK_COLUMNS); m.put("bankDateFormats", BANK_DATE_FORMATS);
        return m;
    }

    static final List<String> BANK_COLUMNS = List.of("employee_number", "name", "account_holder", "account_number", "bank_code", "amount", "currency", "payment_date", "reference");
    static final List<String> BANK_DATE_FORMATS = List.of("yyyy-MM-dd", "dd/MM/yyyy", "dd-MM-yyyy", "MM/dd/yyyy", "yyyyMMdd", "dd-MMM-yyyy");
    private static final Map<String, Character> BANK_DELIMITERS = Map.of("COMMA", ',', "SEMICOLON", ';', "TAB", '\t', "PIPE", '|');

    private static PaySettings.BankLayout defaultLayout() { PaySettings.BankLayout l = new PaySettings.BankLayout(); l.setColumns(new ArrayList<>(BANK_COLUMNS)); return l; }

    private static Map<String, Object> layoutView(PaySettings.BankLayout l) {
        PaySettings.BankLayout x = l == null ? defaultLayout() : l;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("columns", x.getColumns()); m.put("labels", x.getLabels()); m.put("delimiter", x.getDelimiter()); m.put("header", x.isHeader()); m.put("dateFormat", x.getDateFormat()); m.put("decimalSeparator", x.getDecimalSeparator()); m.put("quoteAll", x.isQuoteAll());
        return m;
    }

    @SuppressWarnings("unchecked")
    private static PaySettings.BankLayout parseLayout(Object raw) {
        if (raw == null) return null;
        if (!(raw instanceof Map<?, ?> in)) throw HrException.invalid("INVALID_LAYOUT", "The bank file layout must be an object.");
        Map<String, Object> b = (Map<String, Object>) in;
        PaySettings.BankLayout l = new PaySettings.BankLayout();
        Object cols = b.get("columns");
        if (!(cols instanceof List<?> cl) || cl.isEmpty() || cl.size() > BANK_COLUMNS.size()) throw HrException.invalid("INVALID_LAYOUT", "Choose which columns the bank file has, in order (at most " + BANK_COLUMNS.size() + ").");
        for (Object o : cl) {
            String col = String.valueOf(o);
            if (!BANK_COLUMNS.contains(col)) throw HrException.invalid("INVALID_LAYOUT", "\"" + col + "\" is not a bank file column. Choose from: " + String.join(", ", BANK_COLUMNS) + ".");
            if (l.getColumns().contains(col)) throw HrException.invalid("INVALID_LAYOUT", "The column " + col + " is listed twice.");
            l.getColumns().add(col);
        }
        if (!l.getColumns().contains("account_number") || !l.getColumns().contains("amount")) throw HrException.invalid("INVALID_LAYOUT", "A payment file needs at least the account number and the amount.");
        if (b.get("labels") instanceof Map<?, ?> lb) for (Map.Entry<?, ?> en : lb.entrySet()) {
            String k = String.valueOf(en.getKey()), v = en.getValue() == null ? "" : String.valueOf(en.getValue()).trim();
            if (!l.getColumns().contains(k)) continue;
            if (v.length() > 40 || v.chars().anyMatch(ch -> ch < 32)) throw HrException.invalid("INVALID_LAYOUT", "A header label can be at most 40 characters, on one line.");
            if (!v.isEmpty()) l.getLabels().put(k, v);
        }
        String del = b.get("delimiter") == null ? "COMMA" : String.valueOf(b.get("delimiter"));
        if (!BANK_DELIMITERS.containsKey(del)) throw HrException.invalid("INVALID_LAYOUT", "The delimiter must be COMMA, SEMICOLON, TAB or PIPE.");
        l.setDelimiter(del);
        l.setHeader(b.get("header") == null || Boolean.parseBoolean(String.valueOf(b.get("header"))));
        String df = b.get("dateFormat") == null ? "yyyy-MM-dd" : String.valueOf(b.get("dateFormat"));
        if (!BANK_DATE_FORMATS.contains(df)) throw HrException.invalid("INVALID_LAYOUT", "The date format must be one of: " + String.join(", ", BANK_DATE_FORMATS) + ".");
        l.setDateFormat(df);
        String ds = b.get("decimalSeparator") == null ? "." : String.valueOf(b.get("decimalSeparator"));
        if (!ds.equals(".") && !ds.equals(",")) throw HrException.invalid("INVALID_LAYOUT", "The decimal separator must be . or ,");
        if (ds.equals(",") && del.equals("COMMA")) throw HrException.invalid("INVALID_LAYOUT", "A comma can't be both the delimiter and the decimal separator.");
        l.setDecimalSeparator(ds);
        l.setQuoteAll(b.get("quoteAll") == null || Boolean.parseBoolean(String.valueOf(b.get("quoteAll"))));
        return l;
    }

    public Map<String, Object> saveSettings(HrContext.Ctx c, Map<String, Object> b) {
        requireAdmin(c);
        PaySettings s = settings(c.org());
        if (b.containsKey("currency")) {
            String cur = String.valueOf(b.get("currency")).trim().toUpperCase(Locale.ROOT);
            if (!AccMoney.validCurrency(cur)) throw HrException.invalid("INVALID_CURRENCY", "Enter a three-letter currency code such as INR.");
            if (!cur.equals(s.getCurrency()) && mongo.exists(Query.query(org(c.org())), PayrollRun.class)) throw HrException.conflict("CURRENCY_LOCKED", "The currency can't be changed once a payroll run exists.");
            if (!cur.equals(s.getCurrency()) && (mongo.exists(Query.query(org(c.org())), PayAssignment.class))) throw HrException.conflict("CURRENCY_LOCKED", "The currency can't be changed once pay has been set up for anyone.");
            s.setCurrency(cur);
        }
        if (b.containsKey("payDay")) { try { int d = Integer.parseInt(String.valueOf(b.get("payDay")).trim()); if (d < 0 || d > 28) throw new NumberFormatException(); s.setPayDay(d); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_PAY_DAY", "The pay day must be 1 to 28, or 0 for the last day of the month."); } }
        if (b.containsKey("inputCutoffDay")) {
            int d; try { d = Integer.parseInt(String.valueOf(b.get("inputCutoffDay")).trim()); if (d < 0 || d > 28) throw new NumberFormatException(); }
            catch (NumberFormatException e) { throw HrException.invalid("INVALID_CUTOFF", "The input cut-off day must be 1 to 28, or 0 for none."); }
            if (d != s.getInputCutoffDay() && !c.workspaceAdmin()) throw HrException.forbidden("Only a workspace administrator can change the input cut-off day.");
            s.setInputCutoffDay(d);
        }
        if (b.containsKey("paidInNextMonth")) s.setPaidInNextMonth(Boolean.parseBoolean(String.valueOf(b.get("paidInNextMonth"))));
        if (b.containsKey("requireSettlementApproval")) s.setRequireSettlementApproval(Boolean.parseBoolean(String.valueOf(b.get("requireSettlementApproval"))));
        if (b.containsKey("settlementAcknowledgement")) s.setSettlementAcknowledgement(Boolean.parseBoolean(String.valueOf(b.get("settlementAcknowledgement"))));
        if (b.containsKey("standardMonthlyHours")) {
            String v = b.get("standardMonthlyHours") == null ? "" : String.valueOf(b.get("standardMonthlyHours")).trim();
            if (v.isEmpty() || v.equals("0")) s.setStandardMonthlyHours(null);
            else { try { BigDecimal h = new BigDecimal(v); if (h.signum() <= 0 || h.compareTo(BigDecimal.valueOf(744)) > 0 || h.stripTrailingZeros().scale() > 2) throw new NumberFormatException(); s.setStandardMonthlyHours(h); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_HOURS", "Standard monthly hours must be above 0 and at most 744, with at most 2 decimals."); } }
        }
        for (String flag : List.of("epfOn", "esiOn", "ptOn", "tdsOn")) if (b.containsKey(flag)) {
            boolean on = Boolean.parseBoolean(String.valueOf(b.get(flag)));
            switch (flag) { case "epfOn" -> s.setEpfOn(on); case "esiOn" -> s.setEsiOn(on); case "ptOn" -> s.setPtOn(on); default -> s.setTdsOn(on); }
        }
        if (b.containsKey("declarationProofRequired")) s.setDeclarationProofRequired(Boolean.parseBoolean(String.valueOf(b.get("declarationProofRequired"))));
        if (b.containsKey("declarationLockedYears")) {
            if (!(b.get("declarationLockedYears") instanceof List<?> ly)) throw HrException.invalid("INVALID_YEAR", "Locked years are a list such as [\"2026-27\"].");
            List<String> years = new ArrayList<>();
            for (Object o : ly) { String y = String.valueOf(o).trim(); if (!y.matches("[0-9]{4}(-[0-9]{2,4})?")) throw HrException.invalid("INVALID_YEAR", "Enter each year as 2026 or 2026-27."); if (!years.contains(y)) years.add(y); }
            s.setDeclarationLockedYears(years);
        }
        if (b.containsKey("bankLayout")) s.setBankLayout(parseLayout(b.get("bankLayout")));
        if (b.containsKey("requireSeparateApprover")) s.setRequireSeparateApprover(Boolean.parseBoolean(String.valueOf(b.get("requireSeparateApprover"))));
        if (b.containsKey("benefitsInPayroll")) s.setBenefitsInPayroll(Boolean.parseBoolean(String.valueOf(b.get("benefitsInPayroll"))));
        if (b.containsKey("requireOneOffApproval")) {
            boolean on = Boolean.parseBoolean(String.valueOf(b.get("requireOneOffApproval")));
            if (on != s.isRequireOneOffApproval() && !c.workspaceAdmin()) throw HrException.forbidden("Only a workspace administrator can turn one-off approval on or off.");
            s.setRequireOneOffApproval(on);
        }
        if (b.containsKey("requireExceptionApproval")) {
            boolean on = Boolean.parseBoolean(String.valueOf(b.get("requireExceptionApproval")));
            if (on != s.isRequireExceptionApproval() && !c.workspaceAdmin()) throw HrException.forbidden("Only a workspace administrator can turn exception approval on or off.");
            s.setRequireExceptionApproval(on);
        }
        if (b.containsKey("requirePayChangeApproval")) {
            boolean on = Boolean.parseBoolean(String.valueOf(b.get("requirePayChangeApproval")));
            if (on != s.isRequirePayChangeApproval() && !c.workspaceAdmin()) throw HrException.forbidden("Only a workspace administrator can turn pay-change approval on or off.");
            s.setRequirePayChangeApproval(on);
        }
        for (String[] f : new String[][]{{"expenseAccountId", "EXPENSE"}, {"netPayableAccountId", "LIABILITY"}, {"deductionsPayableAccountId", "LIABILITY"}, {"loanRecoveryAccountId", "ASSET"}, {"loanInterestAccountId", "INCOME"}, {"employerContribExpenseAccountId", "EXPENSE"}}) {
            if (!b.containsKey(f[0])) continue;
            String id = b.get(f[0]) == null ? "" : String.valueOf(b.get(f[0])).trim();
            if (!id.isEmpty()) {
                AccAccount a = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), AccAccount.class);
                if (a == null) throw HrException.invalid("ACCOUNT_UNKNOWN", "That account doesn't exist in this workspace's chart.");
                if (a.isGroup() || !a.isActive()) throw HrException.invalid("ACCOUNT_UNUSABLE", a.getCode() + " " + a.getName() + " is a group or archived account.");
                if (!f[1].equals(a.getRootType())) throw HrException.invalid("ACCOUNT_TYPE", a.getCode() + " " + a.getName() + " must be a " + f[1].toLowerCase(Locale.ROOT) + " account.");
            }
            String v = id.isEmpty() ? null : id;
            switch (f[0]) { case "loanInterestAccountId" -> s.setLoanInterestAccountId(v); case "expenseAccountId" -> s.setExpenseAccountId(v); case "netPayableAccountId" -> s.setNetPayableAccountId(v); case "deductionsPayableAccountId" -> s.setDeductionsPayableAccountId(v); case "employerContribExpenseAccountId" -> s.setEmployerContribExpenseAccountId(v); default -> s.setLoanRecoveryAccountId(v); }
        }
        if (s.getNetPayableAccountId() != null && s.getNetPayableAccountId().equals(s.getDeductionsPayableAccountId())) throw HrException.invalid("ACCOUNT_SAME", "Net pay and deductions need different payable accounts, so each can be reconciled on its own.");
        mongo.save(s);
        return getSettings(c);
    }

    public String currencyFor(String org) { return currency(org); }

    public String currencyOf(String org) { return currency(org); }
    String currency(String org) {
        String cur = settings(org).getCurrency();
        if (cur == null || cur.isBlank()) throw HrException.conflict("CURRENCY_MISSING", "Set the payroll currency in payroll settings first.");
        return cur;
    }

    // ───────────────────────── money helpers ─────────────────────────
    static BigDecimal money(Object o, String field, String currency, boolean allowZero) {
        BigDecimal d;
        try { d = new BigDecimal(String.valueOf(o).trim()); } catch (RuntimeException e) { throw HrException.invalid("INVALID_AMOUNT", field + " must be a number."); }
        if (d.signum() < 0 || (!allowZero && d.signum() == 0)) throw HrException.invalid("INVALID_AMOUNT", field + (allowZero ? " can't be negative." : " must be more than zero."));
        if (d.stripTrailingZeros().scale() > AccMoney.digits(currency)) throw HrException.invalid("INVALID_AMOUNT", field + " can have at most " + AccMoney.digits(currency) + " decimal places.");
        if (d.compareTo(new BigDecimal("1000000000")) > 0) throw HrException.invalid("INVALID_AMOUNT", field + " is too large.");
        return d.setScale(AccMoney.digits(currency), RoundingMode.UNNECESSARY);
    }

    static BigDecimal round(BigDecimal v, String currency) { return v.setScale(AccMoney.digits(currency), RoundingMode.HALF_UP); }

    // ───────────────────────── components ─────────────────────────
    public List<Map<String, Object>> components(HrContext.Ctx c) {
        requireAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayComponent p : mongo.find(Query.query(org(c.org())).with(Sort.by("kind", "sortOrder", "name")), PayComponent.class)) out.add(componentView(p));
        return out;
    }

    private Map<String, Object> componentView(PayComponent p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId()); m.put("name", p.getName()); m.put("kind", p.getKind()); m.put("calc", p.getCalc()); m.put("percent", p.getPercent()); m.put("taxable", p.isTaxable()); m.put("active", p.isActive()); m.put("wageClass", p.getWageClass()); m.put("sortOrder", p.getSortOrder());
        return m;
    }

    public Map<String, Object> saveComponent(HrContext.Ctx c, String id, Map<String, Object> b) {
        requireAdmin(c);
        PayComponent p;
        if (id == null) { p = new PayComponent(); p.setOrganizationId(c.org()); }
        else {
            p = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayComponent.class);
            if (p == null) throw HrException.notFound("component");
            for (String k : List.of("kind", "calc", "percent")) if (b.containsKey(k) && !String.valueOf(b.get(k)).equals(String.valueOf(k.equals("percent") ? (p.getPercent() == null ? "null" : p.getPercent().toPlainString()) : k.equals("kind") ? p.getKind() : p.getCalc())))
                throw HrException.conflict("COMPONENT_FIXED", "A component's kind, method and percentage can't change, because payslips already refer to it. Add a new component instead.");
        }
        if (id == null || b.containsKey("name")) { String n = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim(); if (n.isEmpty() || n.length() > 80) throw HrException.invalid("INVALID_NAME", "Enter a name of at most 80 characters."); p.setName(n); }
        if (id == null) {
            String kind = String.valueOf(b.get("kind")), calc = String.valueOf(b.get("calc"));
            if (!kind.equals("EARNING") && !kind.equals("DEDUCTION")) throw HrException.invalid("INVALID_KIND", "The kind must be EARNING or DEDUCTION.");
            if (!Set.of("FIXED", "PERCENT_OF_BASIC", "PERCENT_OF_GROSS").contains(calc)) throw HrException.invalid("INVALID_CALC", "The method must be FIXED, PERCENT_OF_BASIC or PERCENT_OF_GROSS.");
            if (calc.equals("PERCENT_OF_GROSS") && kind.equals("EARNING")) throw HrException.invalid("INVALID_CALC", "An earning can't be a percentage of gross, because gross is made of earnings.");
            p.setKind(kind); p.setCalc(calc);
            if (calc.equals("FIXED")) { if (b.get("percent") != null && !String.valueOf(b.get("percent")).isBlank()) throw HrException.invalid("INVALID_PERCENT", "A fixed component has no percentage."); }
            else {
                BigDecimal pc;
                try { pc = new BigDecimal(String.valueOf(b.get("percent")).trim()); } catch (RuntimeException e) { throw HrException.invalid("INVALID_PERCENT", "Enter a percentage."); }
                if (pc.signum() <= 0 || pc.compareTo(HUNDRED) > 0 || pc.stripTrailingZeros().scale() > 4) throw HrException.invalid("INVALID_PERCENT", "The percentage must be above 0 and at most 100, with at most 4 decimals.");
                p.setPercent(pc.stripTrailingZeros().scale() < 0 ? pc.setScale(0) : pc.stripTrailingZeros());
            }
        }
        if (b.containsKey("wageClass")) {
            String wc = b.get("wageClass") == null ? "" : String.valueOf(b.get("wageClass")).trim();
            if (wc.isEmpty()) { if (p.getWageClass() != null && mongo.exists(Query.query(org(c.org()).and("status").in("APPROVED", "POSTED")), PayrollRun.class)) throw HrException.conflict("WAGE_CLASS_LOCKED", "A wage class can be changed but not removed once payroll has been approved."); p.setWageClass(null); }
            else if (!Set.of("BASIC_DA", "EXCLUDED", "NOT_PART").contains(wc)) throw HrException.invalid("INVALID_WAGE_CLASS", "The wage class is BASIC_DA, EXCLUDED or NOT_PART.");
            else if (!"EARNING".equals(p.getKind())) throw HrException.invalid("INVALID_WAGE_CLASS", "Only an earning has a wage class.");
            else p.setWageClass(wc);
        }
        if (b.containsKey("eligibleGradeIds")) {
            List<String> ids = new ArrayList<>();
            if (b.get("eligibleGradeIds") instanceof List<?> l) for (Object o : l) { String gid = text(o); if (gid != null && !ids.contains(gid)) { if (!mongo.exists(Query.query(org(c.org()).and("_id").is(gid)), PayGrade.class)) throw HrException.invalid("GRADE_NOT_FOUND", "A grade in the eligibility list doesn't exist."); ids.add(gid); } }
            p.setEligibleGradeIds(ids);
        }
        if (b.containsKey("taxable")) p.setTaxable(Boolean.parseBoolean(String.valueOf(b.get("taxable"))));
        if (b.containsKey("active")) p.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
        if (b.containsKey("sortOrder")) { try { p.setSortOrder(Integer.parseInt(String.valueOf(b.get("sortOrder")).trim())); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_ORDER", "The order must be a whole number."); } }
        mongo.save(p);
        return componentView(p);
    }

    // ───────────────────────── pay assignments ─────────────────────────
    private HrEmployee employee(HrContext.Ctx c, String id) {
        HrEmployee e = id == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        return e;
    }

    private Map<String, Object> assignmentView(PayAssignment a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId()); m.put("employeeId", a.getEmployeeId()); m.put("effectiveFrom", a.getEffectiveFrom()); m.put("monthlyBasic", a.getMonthlyBasic());
        List<Map<String, Object>> items = new ArrayList<>();
        for (PayAssignment.Item i : a.getItems()) { Map<String, Object> x = new LinkedHashMap<>(); x.put("componentId", i.getComponentId()); x.put("amount", i.getAmount()); items.add(x); }
        m.put("items", items); m.put("note", a.getNote()); m.put("createdBy", a.getCreatedBy()); m.put("proposedBy", a.getProposedBy()); m.put("changeId", a.getChangeId()); m.put("gradeId", a.getGradeId()); m.put("placementRuleId", a.getPlacementRuleId()); m.put("placementException", a.getPlacementException()); m.put("eligibilityException", a.getEligibilityException()); m.put("retroReason", a.getRetroReason()); m.put("structureId", a.getStructureId()); m.put("gradeException", a.getGradeException()); m.put("gradeRemoved", a.isGradeRemoved());
        return m;
    }

    public List<Map<String, Object>> assignments(HrContext.Ctx c, String employeeId) {
        requireOn(c);
        employee(c, employeeId);
        if (!isPayrollAdmin(c) && !employeeId.equals(c.employeeId())) throw HrException.notFound("employee");
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayAssignment a : mongo.find(Query.query(org(c.org()).and("employeeId").is(employeeId)).with(Sort.by(Sort.Direction.DESC, "effectiveFrom")), PayAssignment.class)) out.add(assignmentView(a));
        return out;
    }

    @SuppressWarnings("unchecked")
    static String text(Object o) { if (o == null) return null; String t = String.valueOf(o).trim(); return t.isEmpty() ? null : t; }

    private PayAssignment buildAssignment(HrContext.Ctx c, String cur, String employeeId, YearMonth ym, Map<String, Object> b) {
        String from = ym.atDay(1).toString();
        PayAssignment a = new PayAssignment();
        String retro = null;
        if (exceptionApprovalRequired(c.org()) && ym.isBefore(YearMonth.now()) && !Boolean.TRUE.equals(b.get("approvedChange"))) {   // judged when proposed; a change approved in a later month stays valid
            retro = text(b.get("retroReason"));
            if (retro == null || retro.length() < 3 || retro.length() > 300) throw HrException.invalid("RETRO_REASON", "Pay from " + ym + " is dated in the past. Give the reason (3 to 300 characters); another payroll administrator must approve it, and it is recorded as a visible back-dated change.");
            a.setRetroReason(retro);
        } else if (Boolean.TRUE.equals(b.get("approvedChange"))) a.setRetroReason(text(b.get("retroReason")));
        a.setId(c.org() + ":" + employeeId + ":" + ym); a.setOrganizationId(c.org()); a.setEmployeeId(employeeId); a.setEffectiveFrom(from);
        a.setMonthlyBasic(money(b.get("monthlyBasic"), "Basic salary", cur, false));
        String note = b.get("note") == null ? null : String.valueOf(b.get("note")).trim();
        if (note != null && note.length() > 300) throw HrException.invalid("INVALID_NOTE", "The note can be at most 300 characters.");
        a.setNote(note == null || note.isEmpty() ? null : note);
        Set<String> seen = new HashSet<>();
        String structureId = text(b.get("structureId")), gradeId = text(b.get("gradeId")), ref = text(b.get("structureRef"));
        Object rawItems = b.get("items");
        PayAssignment inForce = latestAssignment(c.org(), employeeId, ym.atEndOfMonth().toString());
        HrEmployee emp = employee(c, employeeId);
        com.prowosma.backend.hr.payroll.PayPlacementRule rule = PayPlacement.match(mongo, c.org(), emp.getDesignationId(), emp.getDepartmentId(), from);
        if (rule != null && !"AMBIGUOUS".equals(rule.getId()) && rule.getStructureId() != null && structureId == null && gradeId == null && !(rawItems instanceof List<?> given0 && !given0.isEmpty()) && (inForce == null || inForce.getGradeId() == null)
                && mongo.exists(Query.query(org(c.org()).and("_id").is(rule.getStructureId()).and("active").is(true)), PayStructure.class)) structureId = rule.getStructureId();   // the rule's salary structure comes with its grade
        if (structureId != null) {
            PayStructure st = mongo.findOne(Query.query(org(c.org()).and("_id").is(structureId)), PayStructure.class);
            if (st == null) throw HrException.invalid("STRUCTURE_NOT_FOUND", "That salary structure doesn't exist.");
            if (!st.isActive()) throw HrException.invalid("STRUCTURE_INACTIVE", "\"" + st.getName() + "\" is switched off.");
            if (rawItems instanceof List<?> given && !given.isEmpty()) throw HrException.invalid("STRUCTURE_AND_ITEMS", "Use either a salary structure or components, not both.");
            List<Map<String, Object>> copied = new ArrayList<>();
            for (PayAssignment.Item i : st.getItems()) { Map<String, Object> m = new LinkedHashMap<>(); m.put("componentId", i.getComponentId()); if (i.getAmount() != null) m.put("amount", i.getAmount().toPlainString()); copied.add(m); }
            rawItems = copied; ref = structureId;
            if (gradeId == null) gradeId = st.getGradeId();
        } else if (ref != null && !mongo.exists(Query.query(org(c.org()).and("_id").is(ref)), PayStructure.class)) ref = null;
        a.setStructureId(ref);
        boolean remove = "NONE".equalsIgnoreCase(gradeId);
        // placement rules: the rule that matches the person's designation and department chooses the grade when none is chosen and they aren't in one; choosing a different one needs a reason
        if (rule != null && "AMBIGUOUS".equals(rule.getId())) {
            if (gradeId == null && (inForce == null || inForce.getGradeId() == null)) throw HrException.conflict("PLACEMENT_AMBIGUOUS", "Two placement rules match this person equally well. Choose the grade yourself with a reason, or change a rule's priority.");
            rule = null;
        }
        if (rule != null && !remove) {
            if (gradeId == null && (inForce == null || inForce.getGradeId() == null)) { gradeId = rule.getGradeId(); }
            else if (gradeId != null && !gradeId.equals(rule.getGradeId()) && !(inForce != null && gradeId.equals(inForce.getGradeId()))) {
                String why = text(b.get("placementException"));
                if (why == null || why.length() < 3 || why.length() > 300) throw HrException.invalid("PLACEMENT_EXCEPTION", "The placement rules put this person in a different grade. Give a reason of 3 to 300 characters to place them elsewhere; the pay-change approver sees it.");
                a.setPlacementException(why);
            }
        }
        if (gradeId == null && inForce != null) gradeId = inForce.getGradeId();   // nothing chosen: the grade the person is in keeps applying, so a blank field can't pay someone outside it
        if (rule != null && !remove && gradeId != null && gradeId.equals(rule.getGradeId())) a.setPlacementRuleId(rule.getId());   // recorded however the grade was chosen, so a rule that placed anyone can't be rewritten
        boolean carried = !remove && gradeId != null && inForce != null && gradeId.equals(inForce.getGradeId());   // a grade they are already in that was switched off later doesn't stop their pay changing
        if (remove) {
            String why = text(b.get("gradeException"));
            if (why == null || why.length() < 3 || why.length() > 300) throw HrException.invalid("GRADE_REMOVAL_REASON", "Taking someone out of their grade needs a reason of 3 to 300 characters.");
            a.setGradeRemoved(true); a.setGradeException(why);
        } else if (gradeId != null) {
            PayGrade g = mongo.findOne(Query.query(org(c.org()).and("_id").is(gradeId)), PayGrade.class);
            if (g == null) throw HrException.invalid("GRADE_NOT_FOUND", "That salary grade doesn't exist.");
            if (!g.isActive() && !carried) throw HrException.invalid("GRADE_INACTIVE", "Grade \"" + g.getName() + "\" is switched off.");
            a.setGradeId(gradeId);
            PayGrade.Band band = g.bandOn(from);
            if (a.getMonthlyBasic().compareTo(band.getMin()) < 0 || a.getMonthlyBasic().compareTo(band.getMax()) > 0) {
                String why = text(b.get("gradeException"));
                if (why == null || why.length() < 3 || why.length() > 300) throw HrException.invalid("OUTSIDE_GRADE", "The basic " + a.getMonthlyBasic().toPlainString() + " is outside grade \"" + g.getName() + "\" (" + band.getMin().toPlainString() + " to " + band.getMax().toPlainString() + "). Choose another grade, take the person out of their grade, or give the reason in 3 to 300 characters.");
                a.setGradeException(why);
            }
        }
        if (rawItems instanceof List<?> raw) {
            if (raw.size() > 50) throw HrException.invalid("INVALID_ITEMS", "At most 50 components.");
            for (Object o : raw) {
                if (!(o instanceof Map<?, ?> m)) throw HrException.invalid("INVALID_ITEMS", "Each component needs an id.");
                String cid = String.valueOf(m.get("componentId"));
                if (!seen.add(cid)) throw HrException.invalid("DUPLICATE_COMPONENT", "A component can be used only once.");
                PayComponent p = mongo.findOne(Query.query(org(c.org()).and("_id").is(cid)), PayComponent.class);
                if (p == null) throw HrException.invalid("COMPONENT_NOT_FOUND", "A component doesn't exist.");
                if (!p.isActive()) throw HrException.invalid("COMPONENT_INACTIVE", "\"" + p.getName() + "\" is switched off.");
                if (p.getEligibleGradeIds() != null && !p.getEligibleGradeIds().isEmpty() && (a.getGradeId() == null || !p.getEligibleGradeIds().contains(a.getGradeId()))) {
                    String why = text(b.get("eligibilityException"));
                    if (why == null || why.length() < 3 || why.length() > 300) throw HrException.invalid("NOT_ELIGIBLE", "\"" + p.getName() + "\" is only for certain grades and this person's isn't one of them. Remove it, change the grade, or give an exception reason of 3 to 300 characters.");
                    a.setEligibilityException(why);
                }
                PayAssignment.Item it = new PayAssignment.Item(); it.setComponentId(cid);
                if (p.getCalc().equals("FIXED")) it.setAmount(money(m.get("amount"), "The amount for " + p.getName(), cur, true));
                a.getItems().add(it);
            }
        }
        return a;
    }

    /** Whether pay versions must be proposed and approved by two people in this workspace. */
    public boolean payChangeApprovalRequired(String org) { return settings(org).isRequirePayChangeApproval(); }
    public boolean exceptionApprovalRequired(String org) { return settings(org).isRequireExceptionApproval(); }
    /** An exception, or a change dated before this month, is something another payroll administrator must approve when exception approval is on. */
    public static boolean needsReview(PayAssignment a) { return a.getGradeException() != null || a.getPlacementException() != null || a.getEligibilityException() != null || a.getRetroReason() != null; }

    /** Everything adding a pay version checks, without writing anything. Returns the validated version. */
    PayAssignment prepareVersion(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        requireAdmin(c);
        String cur = currency(c.org());
        HrEmployee e = employee(c, employeeId);
        if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This person has left.");
        YearMonth ym = month(b.get("effectiveMonth"), "effectiveMonth");
        if (monthOrLaterClosed(c.org(), employeeId, ym, false))
            throw HrException.conflict("PAYROLL_LOCKED", "Payroll for " + ym + " or a later month has already been approved. Make the change effective from a later month.");
        if (mongo.exists(Query.query(Criteria.where("_id").is(c.org() + ":" + employeeId + ":" + ym)), PayAssignment.class))
            throw HrException.conflict("REVISION_EXISTS", "Pay for this person already has a version effective from " + ym + ". Pay history is never edited: make the change effective from a later month.");
        return buildAssignment(c, cur, employeeId, ym, b);
    }

    /** Writes a validated pay version. Only the pay-change service calls this, so approval can't be bypassed. A retry with the same changeId is a no-op. */
    PayAssignment insertVersion(HrContext.Ctx c, String employeeId, Map<String, Object> b, String changeId, String proposedBy) {
        PayAssignment a = prepareVersion(c, employeeId, b);
        a.setCreatedBy(c.email()); a.setCreatedAt(Instant.now()); a.setChangeId(changeId); a.setProposedBy(proposedBy);
        try { mongo.insert(a); } catch (DuplicateKeyException dup) { throw HrException.conflict("REVISION_EXISTS", "Pay for this person already has a version effective from " + a.getEffectiveFrom().substring(0, 7) + ". Pay history is never edited: make the change effective from a later month."); }
        return a;
    }

    PayAssignment findVersion(String id) { return mongo.findOne(Query.query(Criteria.where("_id").is(id)), PayAssignment.class); }
    PayAssignment versionInForce(String org, String employeeId, YearMonth ym) { return latestAssignment(org, employeeId, ym.atEndOfMonth().toString()); }
    Map<String, Object> versionView(PayAssignment a) { return assignmentView(a); }

    /** Checks everything a pay revision from a promotion needs without writing: payroll on, payroll administrator, current pay exists, month unlocked and free, amount valid. */
    public void checkRevision(HrContext.Ctx c, String employeeId, Object effectiveMonth, Object newBasic) {
        requireAdmin(c);
        String cur = currency(c.org());
        HrEmployee e = employee(c, employeeId);
        if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This person has left.");
        YearMonth ym = month(effectiveMonth, "The pay month");
        if (ym.atEndOfMonth().toString().compareTo(e.getJoinDate()) < 0) throw HrException.invalid("BEFORE_JOINING", "That month is before this person joined.");
        money(newBasic, "The new basic salary", cur, false);
        if (latestAssignment(c.org(), employeeId, ym.atEndOfMonth().toString()) == null) throw HrException.conflict("NO_PAY_ASSIGNMENT", "This person has no pay set up to revise.");
        if (monthOrLaterClosed(c.org(), employeeId, ym, false))
            throw HrException.conflict("PAYROLL_LOCKED", "Payroll for " + ym + " or a later month has already been approved. Choose a later month.");
        if (mongo.exists(Query.query(Criteria.where("_id").is(c.org() + ":" + employeeId + ":" + ym)), PayAssignment.class))
            throw HrException.conflict("REVISION_EXISTS", "Pay for this person already has a version effective from " + ym + ". Choose a later month.");
    }

    /** The pay version a basic revision would add: the components in force with a new basic. Checks everything first. */
    Map<String, Object> revisionBody(HrContext.Ctx c, String employeeId, Object effectiveMonth, Object newBasic, String note, String gradeId, String gradeException) {
        checkRevision(c, employeeId, effectiveMonth, newBasic);
        YearMonth ym = month(effectiveMonth, "The pay month");
        PayAssignment latest = latestAssignment(c.org(), employeeId, ym.atEndOfMonth().toString());
        List<Map<String, Object>> items = new ArrayList<>();
        for (PayAssignment.Item it : latest.getItems()) { Map<String, Object> m = new LinkedHashMap<>(); m.put("componentId", it.getComponentId()); if (it.getAmount() != null) m.put("amount", it.getAmount().toPlainString()); items.add(m); }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("effectiveMonth", ym.toString()); body.put("monthlyBasic", String.valueOf(newBasic)); body.put("items", items); body.put("note", note);
        body.put("gradeId", gradeId); body.put("gradeException", gradeException); body.put("structureRef", latest.getStructureId());
        String why = note == null ? "Promotion pay revision" : note;   // the promotion decision is the recorded reason; the change still waits for another payroll administrator
        body.put("retroReason", why); body.put("placementException", why); body.put("eligibilityException", why);
        return body;
    }

    private static YearMonth month(Object o, String field) {
        try { return YearMonth.parse(String.valueOf(o).trim()); } catch (DateTimeParseException | NullPointerException e) { throw HrException.invalid("INVALID_MONTH", field + " must be a month like 2027-04."); }
    }

    // ───────────────────────── runs ─────────────────────────
    /** When salary for a month is paid, from the payroll calendar settings. */
    static String paymentDate(PaySettings s, YearMonth m) {
        YearMonth pm = s.isPaidInNextMonth() ? m.plusMonths(1) : m;
        int day = s.getPayDay() == 0 ? pm.lengthOfMonth() : Math.min(s.getPayDay(), pm.lengthOfMonth());
        return pm.atDay(day).toString();
    }

    private String runId(String org, YearMonth ym) { return org + ":payroll:" + ym; }

    private String runId(String org, PayCalendars.Period p) { return PayCalendars.runIdOf(org, p); }

    /** The period a stored run covers. Runs made before calendars existed have no calendar and cover their whole month. */
    private PayCalendars.Period periodOf(PayrollRun r) {
        if (r.getCalendarId() == null) return calendars.periodContaining(null, YearMonth.parse(r.getMonth()).atDay(1));
        return calendars.periodContaining(calendars.byId(r.getOrganizationId(), r.getCalendarId()), LocalDate.parse(r.getPeriodStart()));
    }

    /** A person's slip id: unchanged on the default calendar. */
    private static String slipId(String org, PayCalendars.Period p, String employeeId) { return p.cal() == null ? org + ":" + p.month() + ":" + employeeId : org + ":" + p.cal().getCode() + ":" + p.start() + ":" + employeeId; }

    private Map<String, Object> runView(PayrollRun r) {
        Map<String, Object> m = new LinkedHashMap<>();
        PayCalendars.Period per = periodOf(r);
        m.put("id", r.getId()); m.put("month", r.getMonth()); m.put("key", per.key()); m.put("calendarId", r.getCalendarId()); m.put("calendarName", r.getCalendarName() == null ? "Default (monthly)" : r.getCalendarName()); m.put("frequency", per.cal() == null ? "MONTHLY" : per.cal().getFrequency());
        m.put("periodStart", per.start().toString()); m.put("periodEnd", per.end().toString()); m.put("closing", per.closing()); m.put("label", per.label());
        m.put("status", r.getStatus()); m.put("paymentDate", PayCalendars.payDate(settings(r.getOrganizationId()), per)); m.put("currency", r.getCurrency()); m.put("employeeCount", r.getEmployeeCount());
        m.put("totalGross", r.getTotalGross()); m.put("totalDeductions", r.getTotalDeductions()); m.put("totalNet", r.getTotalNet()); m.put("totalLoanRecovery", r.getTotalLoanRecovery()); m.put("totalLoanInterest", r.getTotalLoanInterest()); m.put("totalEmployerContrib", r.getTotalEmployerContrib());
        m.put("calculatedBy", r.getCalculatedBy()); m.put("approvedBy", r.getApprovedBy());
        m.put("postedBy", r.getPostedBy()); m.put("entryId", r.getEntryId()); m.put("entryLabel", r.getEntryLabel()); m.put("postedDate", r.getPostedDate());
        m.put("bankMatchAt", r.getBankMatchAt()); m.put("bankMatchBy", r.getBankMatchBy()); m.put("bankMatchedCount", r.getBankMatchedCount()); m.put("bankNotFoundCount", r.getBankNotFoundCount()); m.put("bankFileStatus", r.getBankFileStatus()); m.put("bankFileCount", r.getBankFileCount()); m.put("bankFileTotal", r.getBankFileTotal());
        List<Map<String, Object>> sk = new ArrayList<>();
        for (PayrollRun.Skip s : r.getSkipped()) sk.add(Map.of("employeeId", s.getEmployeeId(), "name", s.getName(), "reason", s.getReason()));
        m.put("skipped", sk);
        return m;
    }

    // ───────────────────────── pay calendars ─────────────────────────
    public List<Map<String, Object>> calendarList(HrContext.Ctx c) { requireAdmin(c); return calendars.list(c.org()); }

    public Map<String, Object> createCalendar(HrContext.Ctx c, Map<String, Object> b) { requireAdmin(c); return calendars.create(c.org(), c.email(), b); }

    public Map<String, Object> saveCalendar(HrContext.Ctx c, String id, Map<String, Object> b) { requireAdmin(c); return calendars.save(c.org(), id, b); }

    /** Moves one person to a calendar (null or blank = the default monthly one) from the first day of a pay period on both calendars. */
    public Map<String, Object> assignCalendar(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        requireAdmin(c);
        HrEmployee e = employee(c, employeeId);
        if (employeeId.equals(c.employeeId())) throw HrException.forbidden("You can't change your own pay calendar. Ask another payroll administrator.");
        return calendars.assign(c.org(), c.email(), e, b.get("calendarId") == null ? null : String.valueOf(b.get("calendarId")), b.get("effectiveFrom") == null ? null : String.valueOf(b.get("effectiveFrom")));
    }

    /** Everyone who has joined, with the calendar they are paid on today and since when. */
    public List<Map<String, Object>> calendarMembers(HrContext.Ctx c) {
        requireAdmin(c);
        Map<String, List<PayCalendarMember>> ms = calendars.memberships(c.org());
        Map<String, String> names = new HashMap<>();
        for (Map<String, Object> cal : calendars.list(c.org())) names.put(String.valueOf(cal.get("id")), String.valueOf(cal.get("name")));
        List<Map<String, Object>> out = new ArrayList<>();
        String today = LocalDate.now().toString();
        for (HrEmployee e : mongo.find(Query.query(org(c.org()).and("status").ne("TERMINATED")).with(Sort.by("employeeNumber")).limit(20000), HrEmployee.class)) {
            String cal = null, since = null;
            for (PayCalendarMember m : ms.getOrDefault(e.getId(), List.of())) if (m.getEffectiveFrom().compareTo(today) <= 0) { cal = m.getCalendarId(); since = m.getEffectiveFrom(); }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("employeeId", e.getId()); m.put("employeeNumber", e.getEmployeeNumber()); m.put("name", (e.getFirstName() + " " + e.getLastName()).trim());
            m.put("calendarId", cal); m.put("calendarName", cal == null ? "Default (monthly)" : names.getOrDefault(cal, "?")); m.put("since", since);
            out.add(m);
        }
        return out;
    }

    public List<Map<String, Object>> runs(HrContext.Ctx c) {
        requireAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayrollRun r : mongo.find(Query.query(org(c.org()).and("calendarId").is(null)).with(Sort.by(Sort.Direction.DESC, "month")).limit(60), PayrollRun.class)) out.add(runView(r));      // the default calendar's last five years
        for (PayrollRun r : mongo.find(Query.query(org(c.org()).and("calendarId").ne(null)).with(Sort.by(Sort.Direction.DESC, "month").and(Sort.by(Sort.Direction.DESC, "periodStart"))).limit(400), PayrollRun.class)) out.add(runView(r));
        return out;
    }

    public Map<String, Object> run(HrContext.Ctx c, String monthText) {
        requireAdmin(c);
        PayrollRun r = mongo.findOne(Query.query(Criteria.where("_id").is(runId(c.org(), calendars.periodFor(c.org(), monthText)))), PayrollRun.class);
        if (r == null) throw HrException.notFound("payroll run");
        return runView(r);
    }

    public Map<String, Object> calculate(HrContext.Ctx c, String monthText) {
        requireAdmin(c);
        PayCalendars.Period per = calendars.periodFor(c.org(), monthText);
        YearMonth ym = per.month();
        if (per.cal() == null ? ym.isAfter(YearMonth.now()) : per.start().isAfter(LocalDate.now())) throw HrException.invalid("FUTURE_MONTH", "Payroll can't be run for a period that hasn't started.");
        PaySettings pst = settings(c.org());
        if (per.cal() != null && !per.cal().isActive()) throw HrException.conflict("CALENDAR_INACTIVE", "The calendar " + per.cal().getName() + " is switched off.");
        if (!per.monthly() && (pst.isEpfOn() || pst.isEsiOn() || pst.isPtOn() || pst.isTdsOn()))
            throw HrException.conflict("NONMONTHLY_STATUTORY", "Statutory deductions (provident fund, ESI, professional tax, income tax) are switched on, and their rules are monthly. A " + per.cal().getFrequency().toLowerCase(Locale.ROOT) + " run would apply monthly limits and slabs to part of a month, so it is refused. Switch them off, or pay these people on a monthly calendar.");
        String cur = currency(c.org());
        String id = runId(c.org(), per);
        PayrollRun fresh = new PayrollRun(); fresh.setId(id); fresh.setOrganizationId(c.org()); fresh.setMonth(ym.toString()); fresh.setCurrency(cur);
        fresh.setCalendarId(per.calendarId()); fresh.setCalendarName(per.cal() == null ? null : per.cal().getName()); fresh.setPeriodStart(per.start().toString()); fresh.setPeriodEnd(per.end().toString()); fresh.setClosing(per.closing());
        try { mongo.insert(fresh); } catch (DuplicateKeyException exists) { /* the run for this month already exists */ }
        long now = System.currentTimeMillis();
        PayrollRun claimed = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).orOperator(Criteria.where("status").in("DRAFT", "CALCULATED"), Criteria.where("status").is("CALCULATING").and("calculatingSince").lt(now - CLAIM_MS))),
                new Update().set("status", "CALCULATING").set("calculatingSince", now), FindAndModifyOptions.options().returnNew(false), PayrollRun.class);
        if (claimed == null) {
            PayrollRun cur2 = mongo.findOne(Query.query(Criteria.where("_id").is(id)), PayrollRun.class);
            if (cur2 != null && ("APPROVED".equals(cur2.getStatus()) || "POSTED".equals(cur2.getStatus()))) throw HrException.conflict("RUN_APPROVED", "Payroll for " + per.label() + " is approved and can't be recalculated.");
            throw HrException.conflict("RUN_BUSY", "Payroll for " + per.label() + " is being calculated by someone else right now.");
        }
        String before = claimed.getStatus();
        try {
            String stamp0 = benefitsStampFor(c.org(), per);     // taken before any payslip is built, so a change made during the calculation shows up as stale
            List<Payslip> slips = new ArrayList<>();
            List<PayrollRun.Skip> skipped = new ArrayList<>();
            List<String> negatives = new ArrayList<>();
            calculateAll(c.org(), per, cur, id, slips, skipped, negatives);
            if (!negatives.isEmpty()) throw HrException.conflict("NEGATIVE_NET", "Deductions are more than earnings for: " + String.join(", ", negatives) + ". Fix their pay setup and calculate again.").with("employees", negatives);
            mongo.remove(Query.query(org(c.org()).and("runId").is(id)), Payslip.class);
            BigDecimal g = BigDecimal.ZERO, d = BigDecimal.ZERO, n = BigDecimal.ZERO, lr = BigDecimal.ZERO, li = BigDecimal.ZERO, ec = BigDecimal.ZERO;
            for (Payslip p : slips) { mongo.insert(p); for (Payslip.Line ln : p.getLines()) if ("LOAN".equals(ln.getSource())) { lr = lr.add(ln.getAmount()); if (ln.getInterest() != null) li = li.add(ln.getInterest()); } g = g.add(p.getGross()); ec = ec.add(p.getEmployerTotal() == null ? BigDecimal.ZERO : p.getEmployerTotal()); d = d.add(p.getTotalDeductions()); n = n.add(p.getNet()); }
            PayrollRun done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("CALCULATING")),
                    new Update().set("status", "CALCULATED").set("calculatedBy", c.email()).set("calculatedAt", Instant.now()).set("employeeCount", slips.size()).set("currency", cur)
                            .set("totalGross", g).set("totalDeductions", d).set("totalNet", n).set("totalLoanRecovery", lr).set("totalLoanInterest", li).set("totalEmployerContrib", ec).set("benefitsStamp", stamp0).set("skipped", skipped).unset("approvedBy").unset("approvedAt"),
                    FindAndModifyOptions.options().returnNew(true), PayrollRun.class);
            if (done == null) throw HrException.conflict("RUN_BUSY", "Payroll for " + per.label() + " was changed by someone else while calculating.");
            return runView(done);
        } catch (RuntimeException ex) {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is("CALCULATING")), new Update().set("status", before), PayrollRun.class);
            throw ex;
        }
    }

    private void calculateAll(String org, PayCalendars.Period per, String cur, String runId, List<Payslip> slips, List<PayrollRun.Skip> skipped, List<String> negatives) {
        LocalDate first = per.start(), last = per.end();
        Map<String, PayComponent> comps = new HashMap<>();
        for (PayComponent p : mongo.find(Query.query(org(org)), PayComponent.class)) comps.put(p.getId(), p);
        Map<String, List<PayCalendarMember>> ms = calendars.memberships(org);
        Map<String, PayCalendar> byId = calendars.calendarsById(org);
        for (HrEmployee e : mongo.find(Query.query(org(org).and("joinDate").lte(last.toString())).with(Sort.by("employeeNumber")).limit(20000), HrEmployee.class)) {
            List<PayCalendars.Win> ws = PayCalendars.windows(ms, e.getId(), LocalDate.parse(e.getJoinDate()));
            if (!PayCalendars.overlaps(ws, per.calendarId(), per)) continue;      // not paid on this calendar in this period
            PayCalendars.Period ip = calendars.inputPeriod(ws, byId, per.month());
            boolean inputs = ip != null && Objects.equals(ip.calendarId(), per.calendarId()) && ip.start().equals(per.start());
            if ("TERMINATED".equals(e.getStatus()) && e.getExitDate() != null && e.getExitDate().compareTo(first.toString()) < 0
                    && !(inputs && hasMonthInputs(org, e, per.month()))) continue;   // a leaver is paid after leaving only for settlement items
            String name = (e.getFirstName() + " " + e.getLastName()).trim();
            LocalDate at = LocalDate.parse(e.getJoinDate()).isAfter(first) ? LocalDate.parse(e.getJoinDate()) : first;      // the pay in force on their first day of this period, not before they joined
            PayAssignment a = mongo.findOne(Query.query(org(org).and("employeeId").is(e.getId()).and("effectiveFrom").lte(at.toString())).with(Sort.by(Sort.Direction.DESC, "effectiveFrom")).limit(1), PayAssignment.class);
            if (a == null) { PayrollRun.Skip s = new PayrollRun.Skip(); s.setEmployeeId(e.getId()); s.setName(name); s.setReason("NO_PAY_ASSIGNMENT"); skipped.add(s); continue; }
            Payslip p = buildSlip(org, per, ws, inputs, cur, runId, e, a, comps, true);
            if (p == null) continue;
            if (p.getNet().signum() < 0) { negatives.add(e.getEmployeeNumber() + " " + name); continue; }
            slips.add(p);
        }
    }

    /** Pay for one calendar month on the default calendar (arrears compare slips this way). */
    private Payslip buildSlip(String org, YearMonth ym, String cur, String runId, HrEmployee e, PayAssignment a, Map<String, PayComponent> comps, boolean extras) {
        return buildSlip(org, calendars.periodContaining(null, ym.atDay(1)), null, true, cur, runId, e, a, comps, extras);
    }

    /** A monthly figure as one period's full pay: unchanged on a monthly calendar, 12 / 52 (weekly) or 12 / 26 (fortnightly) of it otherwise. */
    private static BigDecimal periodShare(BigDecimal monthly, PayCalendars.Period per, String cur) {
        if (per.monthly()) return monthly;
        return monthly.multiply(BigDecimal.valueOf(12)).divide(BigDecimal.valueOf(per.days() == 7 ? 52 : 26), cur.length() + 10, RoundingMode.HALF_UP);
    }

    /**
     * One person's slip for one pay period. ws: the stretches the person is paid on this calendar (null = the whole period). inputs: this period is the one that takes the person's month-based inputs
     * (one-offs, loan instalments, benefits, unpaid days from attendance) for the month.
     */
    private Payslip buildSlip(String org, PayCalendars.Period per, List<PayCalendars.Win> ws, boolean inputs, String cur, String runId, HrEmployee e, PayAssignment a, Map<String, PayComponent> comps, boolean extras) {
        YearMonth ym = per.month();
        LocalDate first = per.start(), last = per.end();
        int dim = per.days();
        String name = (e.getFirstName() + " " + e.getLastName()).trim();
        LocalDate join = LocalDate.parse(e.getJoinDate()), exit = e.getExitDate() == null ? null : LocalDate.parse(e.getExitDate());
        int employed = 0; LocalDate start = null, end = null, runStart = null, prev = null;
        BigDecimal leaveLop = BigDecimal.ZERO;
        for (LocalDate d = first; !d.isAfter(last.plusDays(1)); d = d.plusDays(1)) {       // the days of this period that the person is employed and paid on this calendar, in unbroken stretches
            boolean in = !d.isAfter(last) && !d.isBefore(join) && (exit == null || !d.isAfter(exit)) && (ws == null || PayCalendars.onCalendar(ws, per.calendarId(), d));
            if (in) { employed++; if (start == null) start = d; end = d; if (runStart == null) runStart = d; prev = d; }
            else if (runStart != null) { leaveLop = leaveLop.add(leave.unpaidLeaveDays(org, e.getId(), runStart, prev)); runStart = null; }     // leave is counted per stretch so a gap on another calendar is not deducted here too
        }
        boolean employedInMonth = !join.isAfter(ym.atEndOfMonth()) && (exit == null || !exit.isBefore(ym.atDay(1)));
        if (employed <= 0 && !(extras && inputs)) return null;
        BigDecimal lop = leaveLop;
        if (inputs && extras && employedInMonth) {   // unpaid days HR confirmed from attendance for this month
            com.prowosma.backend.hr.model.HrAttendanceLop al = mongo.findOne(Query.query(Criteria.where("_id").is(org + ":" + e.getId() + ":" + ym)), com.prowosma.backend.hr.model.HrAttendanceLop.class);
            if (al != null && al.getDays().signum() > 0 && PayCalendars.touchesNonMonthly(ws == null ? List.of() : ws, calendars.calendarsById(org), ym.atDay(1), ym.atEndOfMonth()))
                throw HrException.conflict("UNPAID_DAYS_PERIOD", name + " is paid weekly or fortnightly for part of " + ym + ", and unpaid days confirmed from attendance are a count for the whole month that can't be taken off one period. Remove the confirmation and record the absence as unpaid leave (which is by date), or pay them monthly.");
            if (al != null && employed > 0) lop = lop.add(al.getDays());
        }
        BigDecimal payable = BigDecimal.valueOf(employed).subtract(lop).max(BigDecimal.ZERO);
        Payslip p = new Payslip();
        p.setId(slipId(org, per, e.getId())); p.setOrganizationId(org); p.setRunId(runId); p.setMonth(ym.toString()); p.setCalendarId(per.calendarId()); p.setPeriodStart(first.toString()); p.setPeriodEnd(last.toString()); p.setEmployeeId(e.getId()); p.setEmployeeNumber(e.getEmployeeNumber()); p.setDepartmentId(e.getDepartmentId()); p.setEmployeeName(name);
        p.setDaysInMonth(dim); p.setEmployedDays(employed); p.setLopDays(lop); p.setPayableDays(payable); p.setAssignmentId(a.getId());
        BigDecimal factor = payable;
        String proration = "payable " + payable.stripTrailingZeros().toPlainString() + " of " + dim + " days" + (per.monthly() ? "" : " of the " + (dim == 7 ? "week" : "fortnight") + ", monthly pay x 12 / " + (dim == 7 ? 52 : 26));
        BigDecimal basic = round(periodShare(a.getMonthlyBasic(), per, cur).multiply(factor).divide(BigDecimal.valueOf(dim), cur.length() + 10, RoundingMode.HALF_UP), cur);
        { Payslip.Line bl = line(null, "Basic", "EARNING", "monthly basic " + a.getMonthlyBasic().toPlainString() + ", " + proration, basic); bl.setSource("BASIC"); p.getLines().add(bl); }
        BigDecimal gross = basic;
        List<PayAssignment.Item> items = new ArrayList<>(a.getItems());
        items.removeIf(i -> comps.get(i.getComponentId()) == null || !comps.get(i.getComponentId()).isActive());
        items.sort(Comparator.comparing((PayAssignment.Item i) -> comps.get(i.getComponentId()).getKind()).thenComparingInt(i -> comps.get(i.getComponentId()).getSortOrder()).thenComparing(i -> comps.get(i.getComponentId()).getName()));
        for (PayAssignment.Item i : items) {
            PayComponent pc = comps.get(i.getComponentId());
            if (!pc.getKind().equals("EARNING")) continue;
            BigDecimal amt; String basis;
            if (pc.getCalc().equals("FIXED")) { amt = round(periodShare(i.getAmount(), per, cur).multiply(factor).divide(BigDecimal.valueOf(dim), cur.length() + 10, RoundingMode.HALF_UP), cur); basis = "monthly " + i.getAmount().toPlainString() + ", " + proration; }
            else { amt = round(basic.multiply(pc.getPercent()).divide(HUNDRED, 12, RoundingMode.HALF_UP), cur); basis = pc.getPercent().toPlainString() + "% of basic " + basic.toPlainString(); }
            p.getLines().add(line(pc.getId(), pc.getName(), "EARNING", basis, amt)); gross = gross.add(amt);
        }
        List<PayAdjustment> oneOffs = !(extras && inputs) ? List.of() : mongo.find(Query.query(org(org).and("employeeId").is(e.getId()).and("month").is(ym.toString()).and("voided").is(false).and("status").nin("PENDING", "REJECTED")).with(Sort.by("createdAt")), PayAdjustment.class);
        BigDecimal arrearsEarn = BigDecimal.ZERO;      // arrears earnings are not in the base for percentage-of-gross deductions: the arrears tool already took those per month
        for (PayAdjustment adj : oneOffs) if (adj.getKind().equals("EARNING") && !adj.isReimbursement()) { Payslip.Line ol = line(null, adj.getName(), "EARNING", adj.isDeductionRefund() ? "deductions taken too much earlier, given back" : "one-off, not prorated", round(adj.getAmount(), cur)); ol.setSource(adj.isDeductionRefund() ? "DEDREFUND" : "ONEOFF"); ol.setTaxable(adj.isTaxable()); if (adj.getArrearsKey() != null && adj.getArrearsKey().startsWith("overtime")) ol.setOvertime(true); if (adj.getArrearsKey() != null && adj.getArrearsKey().startsWith("settlement:") && adj.getName() != null && adj.getName().startsWith("Gratuity")) ol.setTerminal(true); p.getLines().add(ol); gross = gross.add(round(adj.getAmount(), cur)); if (adj.isArrears()) arrearsEarn = arrearsEarn.add(round(adj.getAmount(), cur)); }
        BigDecimal ded = BigDecimal.ZERO;
        for (PayAdjustment adj : oneOffs) if (adj.getKind().equals("DEDUCTION") && !(adj.getAmount().signum() == 0 && adj.getEmployerAmount() != null)) { Payslip.Line dl = line(null, adj.getName(), "DEDUCTION", "one-off", round(adj.getAmount(), cur)); if (isLoanRecoveryLine(adj)) dl.setSource("LOAN"); else if (isSalaryRecoveryLine(adj)) dl.setSource("RECOVERY"); p.getLines().add(dl); ded = ded.add(round(adj.getAmount(), cur)); }
        { PaySettings stx = settings(org); BigDecimal erAdj = BigDecimal.ZERO;      // PAY-012: the company's share of a one-off (a benefit catch-up or refund) is employer cost, and may count as income
            for (PayAdjustment adj : oneOffs) if (adj.getEmployerAmount() != null && adj.getEmployerAmount().signum() != 0) {
                BigDecimal share = round(adj.getEmployerAmount(), cur);
                Payslip.Line el = line(null, adj.getName() + " (employer)", "EMPLOYER", "paid by the company, not deducted" + (share.signum() < 0 ? "; a refund of earlier company cost" : ""), share); el.setSource("BENEFIT"); p.getEmployerLines().add(el); erAdj = erAdj.add(share);
                if (adj.getArrearsKey() != null && adj.getArrearsKey().startsWith("benefitcatchup:")) {      // taxed under the rule of the month it corrects, worked out when the change was asked for
                    PayBenefitChange ch = mongo.findOne(Query.query(org(org).and("_id").is(adj.getArrearsKey().split(":")[1])), PayBenefitChange.class);
                    if (ch != null) for (PayBenefitChange.Item it : ch.getCatchUp()) if (adj.getArrearsKey().equals(it.getAdjustmentKey()) && it.getTaxableDelta() != null) p.setTaxableBenefit(p.getTaxableBenefit().add(it.getTaxableDelta()));
                }
            }
            if (erAdj.signum() != 0) p.setEmployerTotal((p.getEmployerTotal() == null ? BigDecimal.ZERO : p.getEmployerTotal()).add(erAdj)); }
        for (PayLoanInstalment li : !(extras && inputs) ? List.<PayLoanInstalment>of() : mongo.find(Query.query(org(org).and("employeeId").is(e.getId()).and("month").is(ym.toString()).and("status").is("PENDING")).with(Sort.by("loanId")), PayLoanInstalment.class)) {
            PayLoan loan = mongo.findOne(Query.query(Criteria.where("_id").is(li.getLoanId())), PayLoan.class);
            if (loan == null) continue;
            Payslip.Line l = line(null, loan.getKind().equals("ADVANCE") ? "Advance recovery" : "Loan recovery", "DEDUCTION", "repayment " + li.getSeq() + " of " + loan.getKind().toLowerCase(Locale.ROOT) + " " + loan.getPrincipal().toPlainString() + " (not prorated)", round(li.getAmount(), cur));
            l.setSource("LOAN"); if (li.getInterestPart() != null && li.getInterestPart().signum() > 0) { l.setInterest(li.getInterestPart()); l.setBasis(l.getBasis().replace(" (not prorated)", "") + ", of which interest " + li.getInterestPart().toPlainString() + " (not prorated)"); }
            p.getLines().add(l); ded = ded.add(l.getAmount());
        }
        for (PayAssignment.Item i : items) {
            PayComponent pc = comps.get(i.getComponentId());
            if (!pc.getKind().equals("DEDUCTION")) continue;
            BigDecimal amt; String basis;
            if (pc.getCalc().equals("FIXED")) { amt = round(periodShare(i.getAmount(), per, cur), cur); basis = "fixed " + i.getAmount().toPlainString() + (per.monthly() ? " (not prorated)" : " a month, x 12 / " + (dim == 7 ? 52 : 26) + " (not prorated)"); }
            else if (pc.getCalc().equals("PERCENT_OF_BASIC")) { amt = round(basic.multiply(pc.getPercent()).divide(HUNDRED, 12, RoundingMode.HALF_UP), cur); basis = pc.getPercent().toPlainString() + "% of basic " + basic.toPlainString(); }
            else { BigDecimal base = gross.subtract(arrearsEarn); amt = round(base.multiply(pc.getPercent()).divide(HUNDRED, 12, RoundingMode.HALF_UP), cur); basis = pc.getPercent().toPlainString() + "% of gross " + base.toPlainString() + (arrearsEarn.signum() > 0 ? " (arrears left out)" : ""); }
            p.getLines().add(line(pc.getId(), pc.getName(), "DEDUCTION", basis, amt)); ded = ded.add(amt);
        }
        for (PayAdjustment adj : oneOffs) if (adj.isReimbursement()) { Payslip.Line l = line(null, adj.getName(), "EARNING", "expense reimbursement, paid in full", round(adj.getAmount(), cur)); l.setSource("REIMBURSEMENT"); if (Boolean.TRUE.equals(adj.getReimbursementTaxable())) l.setTaxable(true); p.getLines().add(l); gross = gross.add(l.getAmount()); }
        p.setGross(gross); p.setTotalDeductions(ded); p.setNet(gross.subtract(ded));
        if (extras) { PaySettings st = settings(org); if (st.isBenefitsInPayroll() && employedInMonth && inputs) addBenefits(org, ym, cur, e, p); if (per.monthly()) stat.apply(org, ym, cur, st, e, p, comps); }
        return p;
    }

    /**
     * Charges the person's benefit enrolments that cover any part of the month: the employee share is a deduction line, the employer share goes into the employer cost.
     * Whole monthly cost, no proration for a part month. The deduction does not reduce the tax base (no rule is assumed that it should).
     */
    /** A fingerprint of everything addBenefits reads for the month, so a run calculated before an enrolment or plan cost changed can be told apart. Empty when benefits are not charged. */
    /** Benefits are charged once a month, in the closing run: any other run has nothing to go stale. */
    private String benefitsStampFor(String org, PayCalendars.Period per) { return per.closing() ? benefitsStamp(org, per.month()) : ""; }

    private String benefitsStamp(String org, YearMonth ym) {
        if (!settings(org).isBenefitsInPayroll()) return "";
        String first = ym.atDay(1).toString(), last = ym.atEndOfMonth().toString();
        List<String> parts = new ArrayList<>();
        for (com.prowosma.backend.hr.model.HrBenefitEnrolment en : mongo.find(Query.query(org(org).and("startDate").lte(last).orOperator(Criteria.where("endDate").is(null), Criteria.where("endDate").gte(first))), com.prowosma.backend.hr.model.HrBenefitEnrolment.class))
            parts.add(en.getId() + "|" + en.getEmployeeId() + "|" + en.getPlanId() + "|" + en.getStatus() + "|" + en.getStartDate() + "|" + en.getEndDate());
        for (com.prowosma.backend.hr.model.HrBenefitPlan pl : mongo.find(Query.query(org(org)), com.prowosma.backend.hr.model.HrBenefitPlan.class))
            parts.add(pl.getId() + "|" + pl.getEmployeeMonthlyCost() + "|" + pl.getEmployerMonthlyCost() + "|" + pl.getCurrency() + "|" + benefitMode(pl) + "|" + pl.getType());
        for (PayBenefitTaxRule tr : mongo.find(Query.query(org(org)), PayBenefitTaxRule.class))
            parts.add("tax|" + tr.getId() + "|" + tr.getBenefitType() + "|" + tr.getTreatment() + "|" + tr.getExemptMonthlyAmount() + "|" + tr.getEffectiveFrom() + "|" + tr.getEffectiveTo());
        java.util.Collections.sort(parts);
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(String.join(";", parts).getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    /** What one plan charges one person for a month, with the days it rests on. Employee and employer shares are worked out the same way. */
    public record BenefitCharge(int eligibleDays, int daysInMonth, BigDecimal employee, BigDecimal employer, String mode, String basis) {}

    private static String benefitMode(com.prowosma.backend.hr.model.HrBenefitPlan plan) { return plan.getProrationMode() == null ? "DAYS" : plan.getProrationMode(); }

    /**
     * PAY-012: the days the person is both covered by the plan and employed, counted once even when they hold several enrolments in the plan, over the calendar days of the month.
     * DAYS charges that share of the monthly cost; FULL_PERIOD charges the whole cost for any covered day; FIRST_DAY_ONLY charges it only when cover includes the first of the month.
     */
    public BenefitCharge benefitCharge(String cur, YearMonth ym, HrEmployee e, com.prowosma.backend.hr.model.HrBenefitPlan plan, List<com.prowosma.backend.hr.model.HrBenefitEnrolment> enrols) {
        java.time.LocalDate first = ym.atDay(1), last = ym.atEndOfMonth();
        java.time.LocalDate from = first, to = last;
        if (e.getJoinDate() != null && java.time.LocalDate.parse(e.getJoinDate()).isAfter(from)) from = java.time.LocalDate.parse(e.getJoinDate());
        if (e.getExitDate() != null && java.time.LocalDate.parse(e.getExitDate()).isBefore(to)) to = java.time.LocalDate.parse(e.getExitDate());
        int dim = ym.lengthOfMonth(), days = 0;
        boolean onFirst = false;
        for (java.time.LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            boolean covered = false;
            for (com.prowosma.backend.hr.model.HrBenefitEnrolment en : enrols) {
                if ("CANCELLED".equals(en.getStatus()) || !en.getPlanId().equals(plan.getId())) continue;
                if (java.time.LocalDate.parse(en.getStartDate()).isAfter(d)) continue;
                if (en.getEndDate() != null && java.time.LocalDate.parse(en.getEndDate()).isBefore(d)) continue;
                covered = true; break;
            }
            if (covered) { days++; if (d.equals(first)) onFirst = true; }
        }
        String mode = benefitMode(plan);
        BigDecimal ee = round(plan.getEmployeeMonthlyCost() == null ? BigDecimal.ZERO : plan.getEmployeeMonthlyCost(), cur), rr = round(plan.getEmployerMonthlyCost() == null ? BigDecimal.ZERO : plan.getEmployerMonthlyCost(), cur);
        BigDecimal ce, cr; String how;
        if (days == 0) { ce = BigDecimal.ZERO; cr = BigDecimal.ZERO; how = "no covered days"; }
        else if ("FULL_PERIOD".equals(mode)) { ce = ee; cr = rr; how = "full month (plan exception: " + plan.getProrationReason() + "), " + days + " of " + dim + " days covered"; }
        else if ("FIRST_DAY_ONLY".equals(mode)) { ce = onFirst ? ee : BigDecimal.ZERO; cr = onFirst ? rr : BigDecimal.ZERO; how = (onFirst ? "full month, covered on the 1st" : "nothing, not covered on the 1st") + " (plan exception: " + plan.getProrationReason() + "), " + days + " of " + dim + " days covered"; }
        else {
            BigDecimal f = BigDecimal.valueOf(days);
            ce = round(ee.multiply(f).divide(BigDecimal.valueOf(dim), cur.length() + 10, RoundingMode.HALF_UP), cur);
            cr = round(rr.multiply(f).divide(BigDecimal.valueOf(dim), cur.length() + 10, RoundingMode.HALF_UP), cur);
            how = days + " of " + dim + " calendar days covered and employed";
        }
        return new BenefitCharge(days, dim, ce, cr, mode, how);
    }

    /** The tax rule for a benefit type on a date, or null. */
    public PayBenefitTaxRule benefitTaxRule(String org, String type, java.time.LocalDate on) {
        for (PayBenefitTaxRule r : mongo.find(Query.query(org(org).and("benefitType").is(type).and("effectiveFrom").lte(on.toString())), PayBenefitTaxRule.class))
            if (r.getEffectiveTo() == null || r.getEffectiveTo().compareTo(on.toString()) >= 0) return r;
        return null;
    }

    public boolean exceptionApprovalOn(String org) { return settings(org).isRequireExceptionApproval(); }

    /** Change in what counts as income when a month's company share goes from before to after, under the rule in force in that month. Refuses when income tax is on and there is no rule. */
    public BigDecimal benefitTaxableDelta(String org, com.prowosma.backend.hr.model.HrBenefitPlan plan, YearMonth ym, BigDecimal before, BigDecimal after) {
        String cur = currency(org);
        PayBenefitTaxRule rule = requireBenefitTax(org, settings(org), plan, ym);
        if (rule == null) return BigDecimal.ZERO;
        return taxableShare(rule, after, cur).subtract(taxableShare(rule, before, cur));
    }

    /** The value of an employer share that counts as income for tax: all, none, or what is over the monthly exempt amount. Signed shares (a refund) give a signed result. */
    private BigDecimal taxableShare(PayBenefitTaxRule r, BigDecimal share, String cur) {
        if ("NON_TAXABLE".equals(r.getTreatment()) || share.signum() == 0) return BigDecimal.ZERO;
        if ("TAXABLE".equals(r.getTreatment())) return share;
        BigDecimal ex = r.getExemptMonthlyAmount() == null ? BigDecimal.ZERO : r.getExemptMonthlyAmount();
        return share.signum() > 0 ? round(share.subtract(ex).max(BigDecimal.ZERO), cur) : share;
    }

    private PayBenefitTaxRule requireBenefitTax(String org, PaySettings st, com.prowosma.backend.hr.model.HrBenefitPlan plan, YearMonth ym) {
        PayBenefitTaxRule r = benefitTaxRule(org, plan.getType(), ym.atDay(1));
        if (r == null && st.isTdsOn())
            throw HrException.conflict("BENEFIT_TAX_RULE_MISSING", "RULE_MISSING: the company pays part of \"" + plan.getName() + "\" and income tax is on, but there is no checked tax rule for " + plan.getType() + " benefits on " + ym.atDay(1) + ". Add one (official source, date checked, payroll or accountant sign-off) before calculating.");
        return r;
    }

    private void addBenefits(String org, YearMonth ym, String cur, HrEmployee e, Payslip p) {
        String first = ym.atDay(1).toString(), last = ym.atEndOfMonth().toString();
        PaySettings st = settings(org);
        List<com.prowosma.backend.hr.model.HrBenefitEnrolment> enrols = mongo.find(Query.query(org(org).and("employeeId").is(e.getId()).and("startDate").lte(last).orOperator(Criteria.where("endDate").is(null), Criteria.where("endDate").gte(first))), com.prowosma.backend.hr.model.HrBenefitEnrolment.class);
        BigDecimal emp = BigDecimal.ZERO, er = BigDecimal.ZERO, perq = BigDecimal.ZERO;
        Set<String> charged = new HashSet<>();      // one charge per plan per month, however many enrolments the person held in it
        for (com.prowosma.backend.hr.model.HrBenefitEnrolment en : enrols) {
            if ("CANCELLED".equals(en.getStatus()) || !charged.add(en.getPlanId())) continue;
            com.prowosma.backend.hr.model.HrBenefitPlan plan = mongo.findOne(Query.query(org(org).and("_id").is(en.getPlanId())), com.prowosma.backend.hr.model.HrBenefitPlan.class);
            if (plan == null) continue;
            if (plan.getCurrency() != null && !plan.getCurrency().equals(cur)) throw HrException.conflict("BENEFIT_CURRENCY", "The benefit plan \"" + plan.getName() + "\" is priced in " + plan.getCurrency() + " but payroll is in " + cur + ".");
            BenefitCharge bc = benefitCharge(cur, ym, e, plan, enrols);
            if (bc.employee().signum() > 0) { Payslip.Line l = line(null, "Benefit: " + plan.getName(), "DEDUCTION", "monthly cost " + round(plan.getEmployeeMonthlyCost(), cur).toPlainString() + ", " + bc.basis(), bc.employee()); l.setSource("BENEFIT"); l.setPlanId(plan.getId()); l.setUnitCost(round(plan.getEmployeeMonthlyCost(), cur)); p.getLines().add(l); emp = emp.add(bc.employee()); }
            if (bc.employer().signum() > 0) {
                PayBenefitTaxRule rule = requireBenefitTax(org, st, plan, ym);
                BigDecimal tx = rule == null ? BigDecimal.ZERO : taxableShare(rule, bc.employer(), cur);
                String taxNote = rule == null ? "income tax treatment not applied (income tax is off)" : "tax: " + rule.getTreatment().toLowerCase(Locale.ROOT).replace('_', ' ') + (tx.signum() > 0 ? ", " + tx.toPlainString() + " counts as income" : ", nothing counts as income") + " (rule " + rule.getId() + ")";
                Payslip.Line l = line(null, "Benefit (employer): " + plan.getName(), "EMPLOYER", "paid by the company, not deducted; monthly cost " + round(plan.getEmployerMonthlyCost(), cur).toPlainString() + ", " + bc.basis() + "; " + taxNote, bc.employer()); l.setSource("BENEFIT"); l.setPlanId(plan.getId()); l.setUnitCost(round(plan.getEmployerMonthlyCost(), cur)); p.getEmployerLines().add(l); er = er.add(bc.employer());
                perq = perq.add(tx);
                if (rule != null) { Payslip.RuleUse u = new Payslip.RuleUse(); u.setRuleId(rule.getId()); u.setKind("BENEFIT_TAX"); u.setJurisdiction(plan.getType()); u.setEffectiveFrom(rule.getEffectiveFrom()); u.setSourceUrl(rule.getSourceUrl()); u.setVerifiedOn(rule.getVerifiedOn()); u.setVerifiedBy(rule.getSignedOffBy() + " (" + rule.getSignedOffRole() + ")"); u.setNote(taxNote); List<Payslip.RuleUse> all = new ArrayList<>(p.getRulesUsed() == null ? List.<Payslip.RuleUse>of() : p.getRulesUsed()); all.add(u); p.setRulesUsed(all); }
            }
        }
        if (emp.signum() > 0) { p.setTotalDeductions(p.getTotalDeductions().add(emp)); p.setNet(p.getNet().subtract(emp)); }
        if (er.signum() > 0) p.setEmployerTotal((p.getEmployerTotal() == null ? BigDecimal.ZERO : p.getEmployerTotal()).add(er));
        if (perq.signum() > 0) { p.setTaxableBenefit(p.getTaxableBenefit().add(perq)); p.setTaxableBenefitRecurring(p.getTaxableBenefitRecurring().add(perq)); }
    }

    private static Payslip.Line line(String cid, String name, String kind, String basis, BigDecimal amount) {
        Payslip.Line l = new Payslip.Line(); l.setComponentId(cid); l.setName(name); l.setKind(kind); l.setBasis(basis); l.setAmount(amount); return l;
    }

    public Map<String, Object> approve(HrContext.Ctx c, String monthText) {
        requireAdmin(c);
        String id = runId(c.org(), calendars.periodFor(c.org(), monthText));
        PayrollRun r = mongo.findOne(Query.query(Criteria.where("_id").is(id)), PayrollRun.class);
        if (r == null) throw HrException.notFound("payroll run");
        if (!"CALCULATED".equals(r.getStatus())) throw HrException.conflict("NOT_CALCULATED", "Only a calculated run can be approved (this one is " + r.getStatus() + ").");
        // a settlement that waits for its own approval has already closed the person's loans: the month can't be approved without the recovery line, or the loan would be closed with nothing taken
        if (mongo.exists(Query.query(org(c.org()).and("month").is(r.getMonth()).and("status").is("PENDING").and("voided").is(false).and("arrearsKey").regex("^settlement:")), PayAdjustment.class))
            throw HrException.conflict("SETTLEMENT_AWAITING_APPROVAL", "A final settlement paid in this month is waiting for its second approval. Approve (or undo) it first, then calculate and approve this month.");
        if (settings(c.org()).isRequireSeparateApprover() && c.email().equalsIgnoreCase(r.getCalculatedBy()))
            throw HrException.forbidden("The person who calculated payroll can't also approve it. Ask another payroll administrator, or turn off \"separate approver\" in payroll settings.");
        PayCalendars.Period per = periodOf(r);
        Map<String, List<PayCalendarMember>> ms = calendars.memberships(c.org());
        Set<String> who = calendars.inputMembersOf(c.org(), per, ms);   // only the people whose month-based inputs this run takes can hold it up on those; other calendars are none of its business
        boolean closing = !who.isEmpty();
        Set<String> everyone = new HashSet<>(); for (HrEmployee m : calendars.membersOf(c.org(), per, ms)) everyone.add(m.getId());
        java.time.LocalDate through = per.month().atEndOfMonth().isAfter(per.end()) ? per.month().atEndOfMonth() : per.end();
        if (mongo.exists(Query.query(org(c.org()).and("createdAt").gt(r.getCalculatedAt()).and("effectiveFrom").lte(through.toString())), PayCalendarMember.class))
            throw HrException.conflict("STALE_RUN", "Someone was moved to or from a pay calendar after this run was calculated, so who it pays has changed. Recalculate before approving.");
        if (closing && mongo.exists(Query.query(org(c.org()).and("month").is(r.getMonth()).and("status").is("PENDING").and("voided").is(false).and("employeeId").in(who)), PayAdjustment.class))
            throw HrException.conflict("ONEOFFS_PENDING", "Some one-off earnings or deductions for this month are still waiting for approval and would be left out. Approve, reject or void them first.");
        Criteria changed = new Criteria().orOperator(Criteria.where("createdAt").gt(r.getCalculatedAt()), Criteria.where("voidedAt").gt(r.getCalculatedAt()), Criteria.where("decidedAt").gt(r.getCalculatedAt()));
        if (closing && mongo.exists(Query.query(org(c.org()).and("month").is(r.getMonth()).and("employeeId").in(who).andOperator(changed)), PayAdjustment.class))
            throw HrException.conflict("STALE_RUN", "One-off earnings or deductions changed after this run was calculated. Recalculate before approving.");
        if (closing && mongo.exists(Query.query(org(c.org()).and("month").is(r.getMonth()).and("employeeId").in(who).and("confirmedAt").gt(r.getCalculatedAt())), com.prowosma.backend.hr.model.HrAttendanceLop.class))
            throw HrException.conflict("STALE_RUN", "Unpaid days from attendance changed after this run was calculated. Recalculate before approving.");
        if (mongo.exists(Query.query(org(c.org()).and("createdAt").gt(r.getCalculatedAt()).and("effectiveFrom").lte(per.end().toString()).and("employeeId").in(everyone)), PayAssignment.class))
            throw HrException.conflict("STALE_RUN", "Someone's pay changed after this run was calculated. Recalculate before approving.");
        if (closing && unpaid.staleConfirmations(c.org(), per.month()).stream().anyMatch(who::contains))
            throw HrException.conflict("UNPAID_DAYS_CHANGED", "Attendance or leave changed for someone whose unpaid days HR confirmed, so the days could be counted twice. Open Unpaid days from attendance, check them, confirm again, then recalculate.");
        if (closing && overtimeAtt.staleApprovals(c.org(), per.month()).stream().anyMatch(who::contains))
            throw HrException.conflict("OVERTIME_CHANGED", "Attendance now shows less overtime than was approved for someone this month. Open Overtime from attendance, void the approved overtime one-offs, approve again, then recalculate.");
        PaySettings ps = settings(c.org());
        if ((ps.isEpfOn() || ps.isEsiOn() || ps.isPtOn() || ps.isTdsOn()) && (mongo.exists(Query.query(org(c.org()).and("updatedAt").gt(r.getCalculatedAt())), PayStatProfile.class) || mongo.exists(Query.query(org(c.org()).and("createdAt").gt(r.getCalculatedAt())), PayStatutoryRule.class)))
            throw HrException.conflict("STALE_RUN", "A statutory profile or rule changed after this run was calculated. Recalculate before approving.");
        if (!java.util.Objects.equals(r.getBenefitsStamp() == null ? "" : r.getBenefitsStamp(), benefitsStampFor(c.org(), per)))
            throw HrException.conflict("STALE_RUN", "Benefit enrolments, plan costs or the benefits setting changed after this run was calculated. Recalculate before approving.");
        if (closing && mongo.exists(Query.query(org(c.org()).and("month").is(r.getMonth()).and("employeeId").in(who).and("changedAt").gt(r.getCalculatedAt())), PayLoanInstalment.class))
            throw HrException.conflict("STALE_RUN", "A loan or advance changed after this run was calculated. Recalculate before approving.");
        PayrollRun done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("CALCULATED").and("calculatedAt").is(r.getCalculatedAt())),
                new Update().set("status", "APPROVED").set("approvedBy", c.email()).set("approvedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), PayrollRun.class);
        if (done == null) throw HrException.conflict("RUN_CHANGED", "This run was recalculated or approved by someone else. Reload and check it again.");
        settleInstalments(done); settleClaims(done);
        return runView(done);
    }

    /** A leaver is still paid after leaving for settlement items; for a loan instalment or a benefit they are paid only in the month they leave (or later in it). */
    private boolean hasMonthInputs(String org, HrEmployee e, YearMonth ym) {
        if (mongo.exists(Query.query(org(org).and("employeeId").is(e.getId()).and("month").is(ym.toString()).and("voided").is(false).and("status").nin("PENDING", "REJECTED")), PayAdjustment.class)) return true;
        if (e.getExitDate() != null && e.getExitDate().compareTo(ym.atDay(1).toString()) < 0) return false;      // left before the month: only settlement items are still paid
        if (mongo.exists(Query.query(org(org).and("employeeId").is(e.getId()).and("month").is(ym.toString()).and("status").is("PENDING")), PayLoanInstalment.class)) return true;
        return settings(org).isBenefitsInPayroll() && mongo.exists(Query.query(org(org).and("employeeId").is(e.getId()).and("status").ne("CANCELLED").and("startDate").lte(ym.atEndOfMonth().toString()).orOperator(Criteria.where("endDate").is(null), Criteria.where("endDate").gte(ym.atDay(1).toString()))), com.prowosma.backend.hr.model.HrBenefitEnrolment.class);
    }

    /** Ids of the people whose month-based inputs (one-offs, instalments, claims) this run takes. */
    private Set<String> runMembers(String org, PayCalendars.Period per) { return calendars.inputMembersOf(org, per, calendars.memberships(org)); }

    // ───────────────────────── loans and advances ─────────────────────────
    private void settleInstalments(PayrollRun r) {
        PayCalendars.Period per = periodOf(r);
        Set<String> members = runMembers(r.getOrganizationId(), per);      // instalments are taken in the run that takes the person's month inputs
        if (members.isEmpty()) return;
        List<PayLoanInstalment> due = mongo.find(Query.query(org(r.getOrganizationId()).and("month").is(r.getMonth()).and("status").is("PENDING").and("employeeId").in(members)), PayLoanInstalment.class);
        Set<String> slipEmployees = new HashSet<>();
        for (Payslip p : mongo.find(Query.query(org(r.getOrganizationId()).and("runId").is(r.getId())), Payslip.class)) slipEmployees.add(p.getEmployeeId());
        Set<String> loans = new HashSet<>();
        for (PayLoanInstalment i : due) {
            if (!slipEmployees.contains(i.getEmployeeId())) {                // not paid this month: the instalment moves to the end of the loan so it isn't stranded in a closed month
                HrEmployee who = mongo.findOne(Query.query(Criteria.where("_id").is(i.getEmployeeId())), HrEmployee.class);
                if (who != null && !"TERMINATED".equals(who.getStatus())) rollInstalmentOver(i);   // a leaver's balance is recovered in the final settlement instead
                continue;
            }
            mongo.updateFirst(Query.query(Criteria.where("_id").is(i.getId()).and("status").is("PENDING")), new Update().set("status", "DEDUCTED").set("runId", r.getId()).set("changedAt", Instant.now()), PayLoanInstalment.class);
            loans.add(i.getLoanId());
        }
        for (String id : loans) if (!mongo.exists(Query.query(Criteria.where("loanId").is(id).and("status").is("PENDING")), PayLoanInstalment.class))
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is("ACTIVE")), new Update().set("status", "CLOSED"), PayLoan.class);
    }

    private Map<String, Object> loanView(PayLoan l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", l.getId()); m.put("employeeId", l.getEmployeeId()); m.put("kind", l.getKind()); m.put("principal", l.getPrincipal()); m.put("count", l.getCount()); m.put("firstMonth", l.getFirstMonth()); m.put("lastMonth", l.getLastMonth()); m.put("status", l.getStatus()); m.put("note", l.getNote()); m.put("annualRatePercent", l.getAnnualRatePercent() == null ? BigDecimal.ZERO : l.getAnnualRatePercent()); m.put("payoutEntryId", l.getPayoutEntryId()); m.put("payoutDate", l.getPayoutDate());
        BigDecimal outstanding = BigDecimal.ZERO, repaid = BigDecimal.ZERO, interestPending = BigDecimal.ZERO, interestPaid = BigDecimal.ZERO;
        List<Map<String, Object>> inst = new ArrayList<>();
        for (PayLoanInstalment i : mongo.find(Query.query(Criteria.where("loanId").is(l.getId())).with(Sort.by("month")), PayLoanInstalment.class)) {
            BigDecimal ip = i.getInterestPart() == null ? BigDecimal.ZERO : i.getInterestPart(), pp = i.getPrincipalPart() != null ? i.getPrincipalPart() : i.getAmount();
            if ("PENDING".equals(i.getStatus())) { outstanding = outstanding.add(pp); interestPending = interestPending.add(ip); }
            if ("DEDUCTED".equals(i.getStatus())) { repaid = repaid.add(pp); interestPaid = interestPaid.add(ip); }
            inst.add(Map.of("id", i.getId(), "month", i.getMonth(), "seq", i.getSeq(), "amount", i.getAmount(), "principal", i.getPrincipalPart() != null ? i.getPrincipalPart() : i.getAmount(), "interest", i.getInterestPart() != null ? i.getInterestPart() : BigDecimal.ZERO, "status", i.getStatus()));
        }
        m.put("payoutRecorded", l.getPayoutEntryId() != null); m.put("payoutVersion", l.getPayoutVersion()); m.put("outstanding", outstanding); m.put("repaid", repaid); m.put("interestScheduled", interestPending); m.put("interestPaid", interestPaid); m.put("instalments", inst);
        return m;
    }

    public List<Map<String, Object>> loans(HrContext.Ctx c) {
        requireAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayLoan l : mongo.find(Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(500), PayLoan.class)) out.add(loanView(l));
        return out;
    }

    public Map<String, Object> addLoan(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        requireAdmin(c);
        String cur = currency(c.org());
        HrEmployee e = employee(c, employeeId);
        if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This person has left.");
        String kind = String.valueOf(b.get("kind"));
        if (!kind.equals("ADVANCE") && !kind.equals("LOAN")) throw HrException.invalid("INVALID_KIND", "The kind must be ADVANCE or LOAN.");
        BigDecimal principal = money(b.get("principal"), "The amount", cur, false);
        int n;
        try { n = Integer.parseInt(String.valueOf(b.get("instalments")).trim()); } catch (NumberFormatException ex) { throw HrException.invalid("INVALID_INSTALMENTS", "Enter the number of monthly instalments."); }
        if (n < 1 || n > 120) throw HrException.invalid("INVALID_INSTALMENTS", "Instalments must be between 1 and 120.");
        YearMonth first = month(b.get("firstMonth"), "firstMonth");
        requireNoLockedFrom(c, e.getId(), first);
        String note = b.get("note") == null ? null : String.valueOf(b.get("note")).trim();
        if (note != null && note.length() > 300) throw HrException.invalid("INVALID_NOTE", "The note can be at most 300 characters.");
        BigDecimal rate = BigDecimal.ZERO;
        if (b.get("annualRatePercent") != null && !String.valueOf(b.get("annualRatePercent")).isBlank()) {
            try { rate = new BigDecimal(String.valueOf(b.get("annualRatePercent")).trim()); } catch (NumberFormatException ex) { throw HrException.invalid("INVALID_RATE", "The yearly interest rate must be a number."); }
            if (rate.signum() < 0 || rate.compareTo(BigDecimal.valueOf(60)) > 0 || rate.scale() > 4) throw HrException.invalid("INVALID_RATE", "The yearly interest rate must be between 0 and 60 percent, with at most 4 decimals.");
            if (rate.signum() > 0 && kind.equals("ADVANCE")) throw HrException.invalid("INVALID_RATE", "An advance carries no interest. Make it a loan to charge interest.");
        }
        if (settings(c.org()).isRequireOneOffApproval() && employeeId.equals(c.employeeId())) throw HrException.forbidden("You can't add a loan or advance to your own pay while approval is on.");
        int digits = AccMoney.digits(cur);
        List<BigDecimal[]> plan = loanPlan(principal, rate, n, digits);      // {amount, principal, interest} per month
        PayLoan l = new PayLoan(); l.setId(UUID.randomUUID().toString()); l.setOrganizationId(c.org()); l.setEmployeeId(employeeId); l.setKind(kind); l.setPrincipal(principal); l.setCount(n);
        l.setAnnualRatePercent(rate.signum() > 0 ? rate : null);
        l.setFirstMonth(first.toString()); l.setLastMonth(first.plusMonths(n - 1).toString()); l.setNote(note == null || note.isEmpty() ? null : note); l.setCreatedBy(c.email()); l.setCreatedAt(Instant.now());
        mongo.insert(l);
        for (int k = 0; k < n; k++) {
            PayLoanInstalment i = new PayLoanInstalment(); i.setId(l.getId() + ":" + first.plusMonths(k)); i.setOrganizationId(c.org()); i.setLoanId(l.getId()); i.setEmployeeId(employeeId);
            i.setMonth(first.plusMonths(k).toString()); i.setSeq(k + 1); i.setAmount(plan.get(k)[0]); i.setPrincipalPart(plan.get(k)[1]); i.setInterestPart(plan.get(k)[2]); i.setChangedAt(Instant.now());
            mongo.insert(i);
        }
        return loanView(l);
    }

    /**
     * The repayment plan. Without interest: equal instalments, the remainder on the last. With interest: a fixed instalment on the reducing balance
     * (instalment = P x r / (1 - (1 + r)^-n), r = yearly rate / 12), interest each month on what is still owed, the last instalment clearing the balance.
     * Rounded to the currency's decimals; the rate is whatever the administrator typed, nothing is assumed about tax on a cheap loan.
     */
    static List<BigDecimal[]> loanPlan(BigDecimal principal, BigDecimal annualRatePercent, int n, int digits) {
        List<BigDecimal[]> out = new ArrayList<>();
        if (annualRatePercent.signum() == 0) {
            BigDecimal each = principal.divide(BigDecimal.valueOf(n), digits, RoundingMode.DOWN);
            for (int k = 0; k < n; k++) { BigDecimal amt = k == n - 1 ? principal.subtract(each.multiply(BigDecimal.valueOf(n - 1))) : each; out.add(new BigDecimal[]{amt, amt, BigDecimal.ZERO.setScale(digits)}); }
            return out;
        }
        java.math.MathContext mc = new java.math.MathContext(30);
        BigDecimal r = annualRatePercent.divide(BigDecimal.valueOf(1200), mc);
        BigDecimal growth = BigDecimal.ONE.add(r).pow(n, mc);
        BigDecimal emi = principal.multiply(r, mc).multiply(growth, mc).divide(growth.subtract(BigDecimal.ONE), mc).setScale(digits, RoundingMode.HALF_UP);
        BigDecimal bal = principal;
        for (int k = 0; k < n; k++) {
            BigDecimal interest = bal.multiply(r, mc).setScale(digits, RoundingMode.HALF_UP);
            BigDecimal princ = k == n - 1 ? bal : emi.subtract(interest);
            out.add(new BigDecimal[]{princ.add(interest), princ, interest});
            bal = bal.subtract(princ);
        }
        return out;
    }

    private void requireNoLockedFrom(HrContext.Ctx c, String employeeId, YearMonth ym) {
        if (monthOrLaterClosed(c.org(), employeeId, ym, true))
            throw HrException.conflict("PAYROLL_LOCKED", "Payroll for " + ym + " or a later month is already approved. Start the repayments in a later month.");
    }

    public Map<String, Object> cancelLoan(HrContext.Ctx c, String id) {
        requireAdmin(c);
        PayLoan l = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayLoan.class);
        if (l == null) throw HrException.notFound("loan");
        if (!"ACTIVE".equals(l.getStatus())) throw HrException.conflict("NOT_ACTIVE", "This " + l.getKind().toLowerCase(Locale.ROOT) + " is " + l.getStatus() + ".");
        if (settings(c.org()).isRequireOneOffApproval() && l.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't cancel a loan or advance on your own pay while approval is on.");
        if (l.getPayoutEntryId() != null) throw HrException.conflict("PAYOUT_RECORDED", "The payout of this " + l.getKind().toLowerCase(Locale.ROOT) + " is already in the books, so cancelling it would leave the money unaccounted for. Recover the rest through payroll or a final settlement.");
        PayLoan done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("ACTIVE").and("payoutEntryId").is(null).and("payoutClaimedAt").is(null)), new Update().set("status", "CANCELLED"), FindAndModifyOptions.options().returnNew(true), PayLoan.class);
        if (done == null) throw HrException.conflict("NOT_ACTIVE", "This was just changed by someone else.");
        mongo.updateMulti(Query.query(Criteria.where("loanId").is(id).and("status").is("PENDING")), new Update().set("status", "CANCELLED").set("changedAt", Instant.now()), PayLoanInstalment.class);
        return loanView(done);
    }

    /**
     * Records in the books that the money was handed over: debit the loan account, credit the bank or cash account chosen. This only writes the accounting entry; payroll never pays anyone.
     * Done once per loan (the entry has a fixed key), never for a cancelled loan, and not for a person on their own pay while approval is on.
     */
    public Map<String, Object> recordLoanPayout(HrContext.Ctx c, String loanId, Map<String, Object> b) {
        requireAdmin(c);
        PayLoan l = mongo.findOne(Query.query(org(c.org()).and("_id").is(loanId)), PayLoan.class);
        if (l == null) throw HrException.notFound("loan");
        if ("CANCELLED".equals(l.getStatus())) throw HrException.conflict("CANCELLED", "This was cancelled, so there is nothing to pay out.");
        if (settings(c.org()).isRequireOneOffApproval() && l.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't record the payout of your own loan or advance while approval is on.");
        PaySettings s = settings(c.org());
        if (s.getLoanRecoveryAccountId() == null) throw HrException.conflict("ACCOUNTS_MISSING", "Choose the loan account in payroll settings first.");
        String accountId = b.get("accountId") == null ? "" : String.valueOf(b.get("accountId")).trim();
        AccAccount from = accountId.isEmpty() ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(accountId)), AccAccount.class);
        if (from == null) throw HrException.invalid("ACCOUNT_UNKNOWN", "Choose the bank or cash account the money came from.");
        if (from.isGroup() || !from.isActive() || !"ASSET".equals(from.getRootType()) || accountId.equals(s.getLoanRecoveryAccountId())) throw HrException.invalid("ACCOUNT_TYPE", "The payout account must be an active bank or cash (asset) account other than the loan account.");
        String date = b.get("date") == null ? "" : String.valueOf(b.get("date")).trim();
        java.time.LocalDate d; try { d = java.time.LocalDate.parse(date); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_DATE", "Enter the payout date as YYYY-MM-DD."); }
        if (d.isAfter(java.time.LocalDate.now())) throw HrException.invalid("INVALID_DATE", "The payout date can't be in the future.");
        if (l.getPayoutEntryId() != null) return loanView(l);
        long nowMs = System.currentTimeMillis();
        PayLoan claim = mongo.findAndModify(Query.query(Criteria.where("_id").is(l.getId()).and("status").ne("CANCELLED").and("payoutEntryId").is(null)
                .orOperator(Criteria.where("payoutClaimedAt").is(null), Criteria.where("payoutClaimedAt").lt(nowMs - CLAIM_MS))), new Update().set("payoutClaimedAt", nowMs), FindAndModifyOptions.options().returnNew(true), PayLoan.class);
        if (claim == null) {
            PayLoan now = mongo.findOne(Query.query(Criteria.where("_id").is(l.getId())), PayLoan.class);
            if (now != null && now.getPayoutEntryId() != null) return loanView(now);
            if (now != null && "CANCELLED".equals(now.getStatus())) throw HrException.conflict("CANCELLED", "This was cancelled, so there is nothing to pay out.");
            throw HrException.conflict("PAYOUT_BUSY", "This payout is being recorded by someone else right now. Try again in a minute.");
        }
        BigDecimal amount = l.getPrincipal();
        AccJournalEntry e;
        try {
            AccContext.Ctx ac = accCtx.of(c.email());
            String base = periods.settings(ac).getBaseCurrency();
            if (!base.equals(currency(c.org()))) throw HrException.conflict("CURRENCY_MISMATCH", "Payroll is in " + currency(c.org()) + " but the books are kept in " + base + ".");
            String label = (l.getKind().equals("ADVANCE") ? "Salary advance paid out" : "Loan paid out") + " " + l.getId().substring(0, 8);
            e = journals.postSystem(ac, "PAYROLL", d.toString(), label, "loan:" + l.getId().substring(0, 8), "payroll-loan-payout:" + l.getId() + (l.getPayoutVersion() > 0 ? ":v" + l.getPayoutVersion() : ""),
                    List.of(new JournalRules.LineIn(s.getLoanRecoveryAccountId(), amount, BigDecimal.ZERO, label), new JournalRules.LineIn(accountId, BigDecimal.ZERO, amount, label)));
        } catch (RuntimeException ex) {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(l.getId()).and("payoutEntryId").is(null)), new Update().unset("payoutClaimedAt"), PayLoan.class);
            if (ex instanceof AccException ae) throw new HrException(ae.getStatus(), ae.getCode(), ae.getMessage());
            throw ex;
        }
        mongo.updateFirst(Query.query(Criteria.where("_id").is(l.getId()).and("payoutEntryId").is(null)), new Update().set("payoutEntryId", e.getId()).set("payoutDate", e.getDate()).set("payoutBy", c.email()).unset("payoutClaimedAt"), PayLoan.class);
        return loanView(mongo.findOne(Query.query(Criteria.where("_id").is(l.getId())), PayLoan.class));
    }

    /** Moves one pending instalment to a new month after the last and keeps the loan's count and last month in step. Returns the loan, or null if the instalment was already dealt with. */
    private PayLoan rollInstalmentOver(PayLoanInstalment i) {
        PayLoanInstalment claimed = mongo.findAndModify(Query.query(Criteria.where("_id").is(i.getId()).and("status").is("PENDING")), new Update().set("status", "DEFERRED").set("changedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), PayLoanInstalment.class);
        if (claimed == null) return null;
        PayLoan l = mongo.findAndModify(Query.query(Criteria.where("_id").is(i.getLoanId())), new Update().inc("count", 1), FindAndModifyOptions.options().returnNew(true), PayLoan.class);
        YearMonth next = YearMonth.parse(l.getLastMonth()).plusMonths(1);
        while (monthClosed(l.getOrganizationId(), l.getEmployeeId(), next)) next = next.plusMonths(1);   // never into a month that is already closed
        mongo.updateFirst(Query.query(Criteria.where("_id").is(l.getId())), new Update().set("lastMonth", next.toString()), PayLoan.class);
        PayLoanInstalment extra = new PayLoanInstalment(); extra.setId(l.getId() + ":" + next); extra.setOrganizationId(l.getOrganizationId()); extra.setLoanId(l.getId()); extra.setEmployeeId(l.getEmployeeId());
        extra.setMonth(next.toString()); extra.setSeq(l.getCount()); extra.setAmount(i.getAmount()); extra.setPrincipalPart(i.getPrincipalPart()); extra.setInterestPart(i.getInterestPart()); extra.setChangedAt(Instant.now());
        mongo.insert(extra);
        return l;
    }

    /** Skips one instalment this month and adds the same amount as an extra one after the last. */
    public Map<String, Object> deferInstalment(HrContext.Ctx c, String instalmentId) {
        requireAdmin(c);
        PayLoanInstalment i = mongo.findOne(Query.query(org(c.org()).and("_id").is(instalmentId)), PayLoanInstalment.class);
        if (i == null) throw HrException.notFound("instalment");
        requireOpenMonth(c, i.getMonth(), i.getEmployeeId());
        if (settings(c.org()).isRequireOneOffApproval() && i.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't defer a repayment on your own pay while approval is on.");
        PayLoan l = rollInstalmentOver(i);
        if (l == null) throw HrException.conflict("NOT_PENDING", "Only an instalment that hasn't been deducted yet can be deferred.");
        return loanView(mongo.findOne(Query.query(Criteria.where("_id").is(l.getId())), PayLoan.class));
    }

    // ───────────────────────── loan changes: reschedule, part-repayment, payout reversal, settlement corrections (PAY-011) ─────────────────────────
    public record Planned(String month, BigDecimal amount, BigDecimal principal, BigDecimal interest) {}

    public PayLoan loanOf(String org, String id) {
        PayLoan l = mongo.findOne(Query.query(org(org).and("_id").is(id)), PayLoan.class);
        if (l == null) throw HrException.notFound("loan");
        return l;
    }

    public boolean ownPayRuleOn(String org) { return settings(org).isRequireOneOffApproval(); }

    /** An accountant confirms the interest basis. Until this is recorded, changes that move interest (accrual on a deferral) are refused; interest-free loans never need it. */
    public Map<String, Object> signOffLoanInterest(HrContext.Ctx c, Map<String, Object> b) {
        requireAdmin(c);
        String role = b.get("role") == null ? "" : String.valueOf(b.get("role")).trim().toUpperCase(Locale.ROOT), name = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim();
        if (!Set.of("CHARTERED_ACCOUNTANT", "ACCOUNTANT", "FINANCE_HEAD").contains(role)) throw HrException.invalid("INVALID_ROLE", "role is CHARTERED_ACCOUNTANT, ACCOUNTANT or FINANCE_HEAD.");
        if (name.length() < 2 || name.length() > 120) throw HrException.invalid("INVALID_NAME", "Give the name of the accountant or firm.");
        if (!Boolean.parseBoolean(String.valueOf(b.get("confirmReviewed")))) throw HrException.invalid("CONFIRM_REQUIRED", "Confirm the accountant reviewed the loan interest basis: reducing balance on a fixed instalment, with the treatment of deferred months and part-repayments described in the loan screen.");
        PaySettings s = settings(c.org());
        mongo.updateFirst(Query.query(Criteria.where("_id").is(c.org())), new Update().set("loanInterestSignedOffBy", c.email()).set("loanInterestSignedOffName", name).set("loanInterestSignedOffRole", role).set("loanInterestSignedOffAt", Instant.now()), PaySettings.class);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("signedOffBy", c.email()); m.put("name", name); m.put("role", role); return m;
    }

    /** KI-116/117: an accountant confirms the posting date, tax and loan treatment of correcting entries for earlier settlements. Until then no correction can be requested. */
    public Map<String, Object> signOffCorrections(HrContext.Ctx c, Map<String, Object> b) {
        requireAdmin(c);
        String role = b.get("role") == null ? "" : String.valueOf(b.get("role")).trim().toUpperCase(Locale.ROOT), name = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim();
        if (!Set.of("CHARTERED_ACCOUNTANT", "ACCOUNTANT", "FINANCE_HEAD").contains(role)) throw HrException.invalid("INVALID_ROLE", "role is CHARTERED_ACCOUNTANT, ACCOUNTANT or FINANCE_HEAD.");
        if (name.length() < 2 || name.length() > 120) throw HrException.invalid("INVALID_NAME", "Give the name of the accountant or firm.");
        if (!Boolean.parseBoolean(String.valueOf(b.get("confirmReviewed")))) throw HrException.invalid("CONFIRM_REQUIRED", "Confirm the accountant reviewed the correcting entries: the accounts used, the posting date, and any tax or loan-agreement effect of moving these amounts.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(c.org())), new Update().set("correctionSignedOffBy", c.email()).set("correctionSignedOffName", name).set("correctionSignedOffRole", role).set("correctionSignedOffAt", Instant.now()), PaySettings.class);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("signedOffBy", c.email()); m.put("name", name); m.put("role", role); return m;
    }
    public boolean correctionsSignedOff(String org) { return settings(org).getCorrectionSignedOffBy() != null; }

    public boolean loanInterestSignedOff(String org) { return settings(org).getLoanInterestSignedOffBy() != null; }

    private List<PayLoanInstalment> pending(String loanId) { return mongo.find(Query.query(Criteria.where("loanId").is(loanId).and("status").is("PENDING")).with(Sort.by("month")), PayLoanInstalment.class); }
    private static BigDecimal principalOf(PayLoanInstalment i) { return i.getPrincipalPart() != null ? i.getPrincipalPart() : i.getAmount(); }

    private YearMonth nextFreeMonth(PayLoan l) {
        YearMonth last = YearMonth.parse(l.getLastMonth());
        for (PayLoanInstalment i : mongo.find(Query.query(Criteria.where("loanId").is(l.getId())), PayLoanInstalment.class)) { YearMonth m = YearMonth.parse(i.getMonth()); if (m.isAfter(last)) last = m; }
        YearMonth next = last.plusMonths(1);
        while (monthClosed(l.getOrganizationId(), l.getEmployeeId(), next)) next = next.plusMonths(1);
        return next;
    }

    /** What the pending repayments would be after the change. Pure: writes nothing, so the approver sees exactly what will be applied. */
    public List<Planned> planLoanChange(String org, PayLoan l, String kind, Map<String, String> p) {
        if (!"ACTIVE".equals(l.getStatus())) throw HrException.conflict("NOT_ACTIVE", "This " + l.getKind().toLowerCase(Locale.ROOT) + " is " + l.getStatus() + ".");
        int digits = AccMoney.digits(currency(org));
        List<PayLoanInstalment> pend = pending(l.getId());
        if (pend.isEmpty()) throw HrException.conflict("NOTHING_PENDING", "No repayment is waiting.");
        BigDecimal rate = l.getAnnualRatePercent() == null ? BigDecimal.ZERO : l.getAnnualRatePercent();
        BigDecimal outstanding = BigDecimal.ZERO; for (PayLoanInstalment i : pend) outstanding = outstanding.add(principalOf(i));
        List<Planned> out = new ArrayList<>();
        if ("RESCHEDULE".equals(kind)) {
            PayLoanInstalment skip = pend.stream().filter(i -> i.getId().equals(p.get("instalmentId"))).findFirst().orElseThrow(() -> HrException.conflict("NOT_PENDING", "Only an instalment that hasn't been deducted yet can be rescheduled."));
            boolean accrue = Boolean.parseBoolean(p.getOrDefault("accrueInterest", "false"));
            YearMonth extra = nextFreeMonth(l);
            if (!accrue || rate.signum() == 0) {
                for (PayLoanInstalment i : pend) if (!i.getId().equals(skip.getId())) out.add(new Planned(i.getMonth(), i.getAmount(), principalOf(i), i.getInterestPart() == null ? BigDecimal.ZERO.setScale(digits) : i.getInterestPart()));
                out.add(new Planned(extra.toString(), skip.getAmount(), principalOf(skip), skip.getInterestPart() == null ? BigDecimal.ZERO.setScale(digits) : skip.getInterestPart()));
            } else {
                List<String> months = new ArrayList<>(); for (PayLoanInstalment i : pend) if (!i.getId().equals(skip.getId())) months.add(i.getMonth()); months.add(extra.toString());
                List<BigDecimal[]> plan = loanPlan(outstanding, rate, months.size(), digits);
                BigDecimal carry = skip.getInterestPart() == null ? BigDecimal.ZERO : skip.getInterestPart();
                for (int k = 0; k < months.size(); k++) { BigDecimal[] r = plan.get(k); BigDecimal ex = k == 0 ? carry : BigDecimal.ZERO; out.add(new Planned(months.get(k), r[0].add(ex), r[1], r[2].add(ex))); }
            }
        } else if ("PART_PAYMENT".equals(kind)) {
            BigDecimal amount = money(p.get("amount"), "The part-payment", currency(org), false);
            if (amount.compareTo(outstanding) > 0) throw HrException.conflict("MORE_THAN_OWED", "That is more than the " + outstanding.toPlainString() + " still owed.");
            if (amount.compareTo(outstanding) == 0) return out;      // clears the loan
            BigDecimal rest = outstanding.subtract(amount);
            String effect = p.getOrDefault("effect", "REDUCE");
            int n = pend.size();
            if ("SHORTEN".equals(effect)) {
                BigDecimal keep = pend.get(0).getAmount();
                for (int k = 1; k <= pend.size(); k++) { List<BigDecimal[]> t = loanPlan(rest, rate, k, digits); if (t.get(0)[0].compareTo(keep) <= 0) { n = k; break; } }
            } else if (!"REDUCE".equals(effect)) throw HrException.invalid("INVALID_EFFECT", "effect is REDUCE (smaller instalments) or SHORTEN (fewer instalments).");
            List<BigDecimal[]> plan = loanPlan(rest, rate, n, digits);
            for (int k = 0; k < n; k++) out.add(new Planned(pend.get(k).getMonth(), plan.get(k)[0], plan.get(k)[1], plan.get(k)[2]));
        } else throw HrException.invalid("INVALID_KIND", "Unknown loan change.");
        return out;
    }

    private void writeSchedule(PayLoan l, List<Planned> plan, String skipId) {
        Map<String, PayLoanInstalment> old = new HashMap<>(); for (PayLoanInstalment i : pending(l.getId())) old.put(i.getMonth(), i);
        Set<String> keep = new HashSet<>(); int seq = (int) mongo.count(Query.query(Criteria.where("loanId").is(l.getId()).and("status").in("DEDUCTED", "DEFERRED")), PayLoanInstalment.class);
        for (Planned pl : plan) {
            keep.add(pl.month()); seq++;
            PayLoanInstalment i = old.get(pl.month());
            if (i != null) mongo.updateFirst(Query.query(Criteria.where("_id").is(i.getId()).and("status").is("PENDING")), new Update().set("amount", pl.amount()).set("principalPart", pl.principal()).set("interestPart", pl.interest()).set("seq", seq).set("changedAt", Instant.now()), PayLoanInstalment.class);
            else {
                PayLoanInstalment n = new PayLoanInstalment(); n.setId(l.getId() + ":" + pl.month()); n.setOrganizationId(l.getOrganizationId()); n.setLoanId(l.getId()); n.setEmployeeId(l.getEmployeeId()); n.setMonth(pl.month()); n.setSeq(seq);
                n.setAmount(pl.amount()); n.setPrincipalPart(pl.principal()); n.setInterestPart(pl.interest()); n.setChangedAt(Instant.now());
                try { mongo.insert(n); } catch (DuplicateKeyException ex) { /* a retry after a crash: the row is already there */ }
            }
        }
        for (PayLoanInstalment i : old.values()) if (!keep.contains(i.getMonth())) mongo.updateFirst(Query.query(Criteria.where("_id").is(i.getId()).and("status").is("PENDING")), new Update().set("status", "CANCELLED").set("changedAt", Instant.now()), PayLoanInstalment.class);
        String last = plan.isEmpty() ? l.getLastMonth() : plan.get(plan.size() - 1).month();
        mongo.updateFirst(Query.query(Criteria.where("_id").is(l.getId())), new Update().set("lastMonth", last.compareTo(l.getLastMonth()) > 0 ? last : l.getLastMonth()).set("count", (int) mongo.count(Query.query(Criteria.where("loanId").is(l.getId()).and("status").ne("CANCELLED")), PayLoanInstalment.class)), PayLoan.class);
    }

    /** Applies a change that a second administrator approved, using the schedule stored with the request. Safe to run again. */
    public void applyLoanChange(String org, String changeId, String by, PayLoan l, String kind, Map<String, String> p, List<Planned> plan) {
        if ("RESCHEDULE".equals(kind)) {
            PayLoanInstalment skip = mongo.findOne(Query.query(Criteria.where("_id").is(p.get("instalmentId"))), PayLoanInstalment.class);
            if (skip != null && "PENDING".equals(skip.getStatus())) mongo.updateFirst(Query.query(Criteria.where("_id").is(skip.getId()).and("status").is("PENDING")), new Update().set("status", "DEFERRED").set("changedAt", Instant.now()), PayLoanInstalment.class);
            writeSchedule(l, plan, p.get("instalmentId"));
        } else if ("PART_PAYMENT".equals(kind)) {
            PaySettings s = settings(org);
            if (s.getLoanRecoveryAccountId() == null) throw HrException.conflict("ACCOUNTS_MISSING", "Choose the loan account in payroll settings first.");
            if (l.getPayoutEntryId() == null) throw HrException.conflict("PAYOUT_NOT_RECORDED", "Record the payout of this loan before recording money coming back.");
            String accountId = p.get("accountId");
            AccAccount from = accountId == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(accountId)), AccAccount.class);
            if (from == null || from.isGroup() || !from.isActive() || !"ASSET".equals(from.getRootType()) || accountId.equals(s.getLoanRecoveryAccountId())) throw HrException.invalid("ACCOUNT_TYPE", "The receiving account must be an active bank or cash (asset) account other than the loan account.");
            BigDecimal amount = money(p.get("amount"), "The part-payment", currency(org), false);
            AccContext.Ctx ac = accCtx.of(by);
            String label = "Part-repayment of " + l.getKind().toLowerCase(Locale.ROOT) + " " + l.getId().substring(0, 8);
            journals.postSystem(ac, "PAYROLL", p.get("date"), label, "loan:" + l.getId().substring(0, 8), "payroll-loan-part:" + changeId,
                    List.of(new JournalRules.LineIn(accountId, amount, BigDecimal.ZERO, label), new JournalRules.LineIn(s.getLoanRecoveryAccountId(), BigDecimal.ZERO, amount, label)));
            writeSchedule(l, plan, null);
            if (plan.isEmpty()) mongo.updateFirst(Query.query(Criteria.where("_id").is(l.getId())), new Update().set("status", "CLOSED"), PayLoan.class);
        }
    }

    /** Undoes the recorded handing-over with a linked contra entry; the original is never touched. Refused once any repayment has been taken, because the loan then really exists. */
    public void reverseLoanPayout(String org, String changeId, String by, String loanId, String date) {
        PayLoan l = loanOf(org, loanId);
        if (l.getPayoutEntryId() == null) { if (l.getLastReversalEntryId() != null) return; throw HrException.conflict("NO_PAYOUT", "No payout is recorded for this loan."); }
        if (mongo.exists(Query.query(Criteria.where("loanId").is(loanId).and("status").is("DEDUCTED")), PayLoanInstalment.class)) throw HrException.conflict("REPAYMENTS_TAKEN", "Repayments have already been taken from pay, so the payout can't be reversed. Record the correct loan instead and recover the difference.");
        AccJournalEntry orig = mongo.findOne(Query.query(org(org).and("_id").is(l.getPayoutEntryId())), AccJournalEntry.class);
        if (orig == null) throw HrException.conflict("ENTRY_MISSING", "The payout entry can't be found.");
        String bankId = null, loanAcc = null; BigDecimal amount = BigDecimal.ZERO;
        for (AccJournalEntry.Line ln : orig.getLines()) { if (ln.getCredit() != null && ln.getCredit().signum() > 0) { bankId = ln.getAccountId(); amount = ln.getCredit(); } else if (ln.getDebit() != null && ln.getDebit().signum() > 0) loanAcc = ln.getAccountId(); }
        if (bankId == null || loanAcc == null) throw HrException.conflict("ENTRY_UNEXPECTED", "The payout entry doesn't have the shape this system posts.");
        String label = "Reversal of payout " + orig.getLabel();
        AccJournalEntry e = journals.postSystem(accCtx.of(by), "PAYROLL", date, label, "loan:" + l.getId().substring(0, 8), "payroll-loan-payout-reversal:" + l.getId() + ":" + l.getPayoutVersion(),
                List.of(new JournalRules.LineIn(bankId, amount, BigDecimal.ZERO, label), new JournalRules.LineIn(loanAcc, BigDecimal.ZERO, amount, label)));
        mongo.updateFirst(Query.query(Criteria.where("_id").is(l.getId()).and("payoutEntryId").is(l.getPayoutEntryId())), new Update().unset("payoutEntryId").unset("payoutDate").unset("payoutBy").inc("payoutVersion", 1).set("lastReversalEntryId", e.getId()), PayLoan.class);
    }

    // KI-116 and KI-117: earlier posted settlement lines that went to deductions payable. Found by key, name and posting date; the accountant checks the preview before a second administrator approves.
    static final Instant SETTLEMENT_FIX_DATE = Instant.parse("2026-12-26T00:00:00Z");

    public List<Map<String, Object>> correctionCandidates(HrContext.Ctx c) {
        requireAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        PaySettings s = settings(c.org());
        for (PayAdjustment a : mongo.find(Query.query(org(c.org()).and("kind").is("DEDUCTION").and("voided").is(false).and("arrearsKey").regex("^settlement:")), PayAdjustment.class)) {
            String type = SETTLEMENT_LOAN_LINE.equals(a.getName()) && !a.isLoanRecovery() ? "LOAN" : "Notice period recovery".equals(a.getName()) && !a.isSalaryRecovery() ? "RECOVERY" : null;
            if (type == null) continue;
            PayrollRun r = mongo.findOne(Query.query(org(c.org()).and("month").is(a.getMonth()).and("status").is("POSTED")), PayrollRun.class);
            if (r == null || r.getPostedAt() == null || !r.getPostedAt().isBefore(SETTLEMENT_FIX_DATE)) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("adjustmentId", a.getId()); m.put("employeeId", a.getEmployeeId()); m.put("month", a.getMonth()); m.put("type", type); m.put("amount", a.getAmount()); m.put("runId", r.getId()); m.put("entryId", r.getEntryId()); m.put("name", a.getName());
            m.put("debit", s.getDeductionsPayableAccountId()); m.put("credit", "LOAN".equals(type) ? s.getLoanRecoveryAccountId() : s.getExpenseAccountId());
            m.put("corrected", mongo.exists(Query.query(org(c.org()).and("kind").is("CORRECTION").and("status").is("APPLIED").and("params.adjustmentId").is(a.getId())), PayLoanChange.class));
            out.add(m);
        }
        return out;
    }

    public void postCorrection(String org, String changeId, String by, String adjustmentId, String date) {
        PayAdjustment a = mongo.findOne(Query.query(org(org).and("_id").is(adjustmentId)), PayAdjustment.class);
        if (a == null) throw HrException.notFound("settlement line");
        PaySettings s = settings(org);
        boolean loan = SETTLEMENT_LOAN_LINE.equals(a.getName());
        String credit = loan ? s.getLoanRecoveryAccountId() : s.getExpenseAccountId();
        if (s.getDeductionsPayableAccountId() == null || credit == null) throw HrException.conflict("ACCOUNTS_MISSING", "Choose the payroll accounts in settings first.");
        PayrollRun run = mongo.findOne(Query.query(org(org).and("month").is(a.getMonth()).and("status").is("POSTED")), PayrollRun.class);
        AccJournalEntry orig = run == null || run.getEntryId() == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(run.getEntryId())), AccJournalEntry.class);
        String label = "Correction: " + (loan ? "loan recovery at exit" : "notice recovery at exit") + " posted to deductions payable (" + a.getMonth() + ")" + (orig == null ? "" : ", corrects entry " + (orig.getLabel() == null ? orig.getNumber() : orig.getLabel()));
        String when = date == null || date.isBlank() ? java.time.LocalDate.now().toString() : date;
        AccJournalEntry e = journals.postSystem(accCtx.of(by), "PAYROLL", when, label, "settlement:" + a.getEmployeeId().substring(0, Math.min(8, a.getEmployeeId().length())), "payroll-correction:" + adjustmentId,
                List.of(new JournalRules.LineIn(s.getDeductionsPayableAccountId(), a.getAmount(), BigDecimal.ZERO, label), new JournalRules.LineIn(credit, BigDecimal.ZERO, a.getAmount(), label)));
        if (orig != null && e != null) mongo.updateFirst(Query.query(Criteria.where("_id").is(e.getId())), new Update().set("correctsId", orig.getId()), AccJournalEntry.class);
    }

    // ───────────────────────── expense claims ─────────────────────────
    private void settleClaims(PayrollRun r) {
        Set<String> takes = runMembers(r.getOrganizationId(), periodOf(r));      // claims are paid as one-offs in the run that takes the person's month inputs
        if (takes.isEmpty()) return;
        Set<String> slipEmployees = new HashSet<>();
        for (Payslip p : mongo.find(Query.query(org(r.getOrganizationId()).and("runId").is(r.getId())), Payslip.class)) slipEmployees.add(p.getEmployeeId());
        for (PayClaim cl : mongo.find(Query.query(org(r.getOrganizationId()).and("status").is("APPROVED").and("targetMonth").is(r.getMonth())), PayClaim.class))
            if (slipEmployees.contains(cl.getEmployeeId()) && takes.contains(cl.getEmployeeId())) mongo.updateFirst(Query.query(Criteria.where("_id").is(cl.getId()).and("status").is("APPROVED")), new Update().set("status", "PAID"), PayClaim.class);
    }

    private Map<String, Object> claimView(PayClaim c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId()); m.put("employeeId", c.getEmployeeId()); m.put("category", c.getCategory()); m.put("description", c.getDescription()); m.put("expenseDate", c.getExpenseDate()); m.put("amount", c.getAmount());
        m.put("status", c.getStatus()); m.put("targetMonth", c.getTargetMonth()); m.put("categoryId", c.getCategoryId()); m.put("receipts", c.getReceipts() == null ? List.of() : c.getReceipts().stream().map(r -> Map.of("id", r.getId(), "name", r.getName(), "size", r.getSize())).toList()); m.put("decisionNote", c.getDecisionNote()); m.put("decidedBy", c.getDecidedBy());
        return m;
    }

    private Map<String, Object> categoryView(PayClaimCategory k) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", k.getId()); m.put("name", k.getName()); m.put("perClaimLimit", k.getPerClaimLimit()); m.put("monthlyLimit", k.getMonthlyLimit()); m.put("taxable", k.isTaxable()); m.put("receiptRequired", k.isReceiptRequired()); m.put("active", k.isActive());
        return m;
    }

    /** Active categories are visible to everyone who can submit a claim (so the form can offer them); inactive ones only to payroll administrators. */
    public List<Map<String, Object>> claimCategories(HrContext.Ctx c) {
        requireOn(c);
        boolean admin = isPayrollAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayClaimCategory k : mongo.find(Query.query(org(c.org())).with(Sort.by("name")), PayClaimCategory.class)) if (k.isActive() || admin) out.add(categoryView(k));
        return out;
    }

    private BigDecimal limit(Object o, String field, String cur) {
        if (o == null || String.valueOf(o).isBlank()) return null;
        return money(o, field, cur, false);
    }

    public Map<String, Object> saveClaimCategory(HrContext.Ctx c, String id, Map<String, Object> b) {
        requireAdmin(c);
        String cur = currency(c.org());
        PayClaimCategory k = id == null ? new PayClaimCategory() : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayClaimCategory.class);
        if (k == null) throw HrException.notFound("category");
        if (id == null) { k.setId(UUID.randomUUID().toString()); k.setOrganizationId(c.org()); k.setCreatedBy(c.email()); k.setCreatedAt(Instant.now()); }
        if (b.containsKey("name") || id == null) {
            String name = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim();
            if (name.isEmpty() || name.length() > 40) throw HrException.invalid("INVALID_NAME", "Give the category a name of at most 40 characters.");
            k.setName(name); k.setNameKey(name.toLowerCase(Locale.ROOT));
        }
        if (b.containsKey("perClaimLimit")) k.setPerClaimLimit(limit(b.get("perClaimLimit"), "The per-claim limit", cur));
        if (b.containsKey("monthlyLimit")) k.setMonthlyLimit(limit(b.get("monthlyLimit"), "The monthly limit", cur));
        if (k.getPerClaimLimit() != null && k.getMonthlyLimit() != null && k.getPerClaimLimit().compareTo(k.getMonthlyLimit()) > 0) throw HrException.invalid("INVALID_LIMIT", "The per-claim limit can't be more than the monthly limit.");
        if (b.containsKey("taxable")) k.setTaxable(Boolean.parseBoolean(String.valueOf(b.get("taxable"))));
        if (b.containsKey("receiptRequired")) k.setReceiptRequired(Boolean.parseBoolean(String.valueOf(b.get("receiptRequired"))));
        if (b.containsKey("active")) k.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
        try { mongo.save(k); } catch (DuplicateKeyException dup) { throw HrException.conflict("DUPLICATE_NAME", "There is already a claim category with that name."); }
        return categoryView(k);
    }

    public Map<String, Object> submitClaim(HrContext.Ctx c, Map<String, Object> b) {
        requireOn(c);
        if (c.employeeId() == null) throw HrException.forbidden("You don't have an employee record, so you can't submit claims.");
        String cur = currency(c.org());
        String cat = b.get("category") == null ? "" : String.valueOf(b.get("category")).trim(), desc = b.get("description") == null ? "" : String.valueOf(b.get("description")).trim();
        if (cat.isEmpty() || cat.length() > 40) throw HrException.invalid("INVALID_CATEGORY", "Enter a category of at most 40 characters, such as Travel.");
        List<PayClaimCategory> policy = mongo.find(Query.query(org(c.org()).and("active").is(true)), PayClaimCategory.class);
        PayClaimCategory pcat = null;
        if (!policy.isEmpty()) {
            for (PayClaimCategory k : policy) if (k.getName().equalsIgnoreCase(cat)) pcat = k;
            if (pcat == null) throw HrException.invalid("INVALID_CATEGORY", "Choose one of the claim categories: " + policy.stream().map(PayClaimCategory::getName).sorted().collect(java.util.stream.Collectors.joining(", ")) + ".");
        }
        if (desc.isEmpty() || desc.length() > 300) throw HrException.invalid("INVALID_DESCRIPTION", "Say what it was for, in at most 300 characters.");
        LocalDate date;
        try { date = LocalDate.parse(String.valueOf(b.get("expenseDate")).trim()); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", "Enter the date of the expense."); }
        if (date.isAfter(LocalDate.now())) throw HrException.invalid("INVALID_DATE", "The expense can't be in the future.");
        if (date.isBefore(LocalDate.now().minusDays(400))) throw HrException.invalid("INVALID_DATE", "Claims older than about 13 months can't be submitted.");
        PayClaim cl = new PayClaim(); cl.setId(UUID.randomUUID().toString()); cl.setOrganizationId(c.org()); cl.setEmployeeId(c.employeeId()); cl.setEmployeeEmail(c.email()); cl.setCategory(cat); cl.setDescription(desc);
        cl.setExpenseDate(date.toString()); cl.setAmount(money(b.get("amount"), "The amount", cur, false)); cl.setCreatedAt(Instant.now());
        if (pcat != null) {
            cl.setCategory(pcat.getName()); cl.setCategoryId(pcat.getId());
            if (pcat.getPerClaimLimit() != null && cl.getAmount().compareTo(pcat.getPerClaimLimit()) > 0) throw HrException.conflict("OVER_LIMIT", pcat.getName() + " claims are limited to " + pcat.getPerClaimLimit().toPlainString() + " each.");
            if (pcat.getMonthlyLimit() != null) {
                String mth = date.toString().substring(0, 7);
                BigDecimal used = BigDecimal.ZERO;
                for (PayClaim o : mongo.find(Query.query(org(c.org()).and("employeeId").is(c.employeeId()).and("categoryId").is(pcat.getId()).and("status").in("SUBMITTED", "APPROVED", "PAID").and("expenseDate").regex("^" + mth)), PayClaim.class)) used = used.add(o.getAmount());
                if (used.add(cl.getAmount()).compareTo(pcat.getMonthlyLimit()) > 0) throw HrException.conflict("OVER_LIMIT", pcat.getName() + " claims for " + mth + " are limited to " + pcat.getMonthlyLimit().toPlainString() + " a person; " + used.toPlainString() + " is already claimed.");
            }
        }
        mongo.insert(cl);
        return claimView(cl);
    }

    public List<Map<String, Object>> myClaims(HrContext.Ctx c) {
        requireOn(c);
        List<Map<String, Object>> out = new ArrayList<>();
        if (c.employeeId() == null) return out;
        for (PayClaim cl : mongo.find(Query.query(org(c.org()).and("employeeId").is(c.employeeId())).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), PayClaim.class)) out.add(claimView(cl));
        return out;
    }

    private static final int MAX_RECEIPTS = 5;

    /** The claimant adds a receipt while the claim is still waiting for a decision (up to 5 files; same size and type limits as employee documents). */
    public Map<String, Object> attachReceipt(HrContext.Ctx c, String id, org.springframework.web.multipart.MultipartFile file) {
        requireOn(c);
        PayClaim cl = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayClaim.class);
        if (cl == null || !cl.getEmployeeId().equals(c.employeeId())) throw HrException.notFound("claim");
        if (!"SUBMITTED".equals(cl.getStatus())) throw HrException.conflict("NOT_SUBMITTED", "A receipt can only be added while the claim is waiting for a decision.");
        com.prowosma.backend.hr.app.HrDocuments.Stored st = files.storeFile(file);
        PayClaim.Receipt r = new PayClaim.Receipt();
        r.setId(UUID.randomUUID().toString()); r.setName(st.original()); r.setContentType(st.type()); r.setSize(file.getSize()); r.setStoredName(st.stored()); r.setBy(c.email()); r.setAt(Instant.now());
        PayClaim done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("SUBMITTED").and("receipts." + (MAX_RECEIPTS - 1)).exists(false)), new Update().push("receipts", r), FindAndModifyOptions.options().returnNew(true), PayClaim.class);
        if (done == null) { files.discard(st.stored()); throw HrException.conflict("RECEIPT_REFUSED", "The claim was decided meanwhile, or already carries " + MAX_RECEIPTS + " receipts."); }
        return claimView(done);
    }

    /** Only the claimant and payroll administrators may open a receipt. */
    public com.prowosma.backend.hr.app.HrDocuments.Download receipt(HrContext.Ctx c, String id, String receiptId) {
        requireOn(c);
        PayClaim cl = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayClaim.class);
        if (cl == null || !(isPayrollAdmin(c) || cl.getEmployeeId().equals(c.employeeId()))) throw HrException.notFound("claim");
        PayClaim.Receipt r = (cl.getReceipts() == null ? List.<PayClaim.Receipt>of() : cl.getReceipts()).stream().filter(x -> x.getId().equals(receiptId)).findFirst().orElseThrow(() -> HrException.notFound("receipt"));
        try { return new com.prowosma.backend.hr.app.HrDocuments.Download(r.getName(), r.getContentType(), r.getSize(), storage.openStream(r.getStoredName())); }
        catch (java.io.IOException ex) { throw new HrException(org.springframework.http.HttpStatus.NOT_FOUND, "FILE_MISSING", "The stored file couldn't be found."); }
    }

    public Map<String, Object> cancelClaim(HrContext.Ctx c, String id) {
        requireOn(c);
        PayClaim cl = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayClaim.class);
        if (cl == null || !cl.getEmployeeId().equals(c.employeeId())) throw HrException.notFound("claim");
        PayClaim done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("SUBMITTED")), new Update().set("status", "CANCELLED"), FindAndModifyOptions.options().returnNew(true), PayClaim.class);
        if (done == null) throw HrException.conflict("NOT_SUBMITTED", "Only a claim that hasn't been decided can be cancelled.");
        return claimView(done);
    }

    public List<Map<String, Object>> claims(HrContext.Ctx c, String status) {
        requireAdmin(c);
        Query q = Query.query(org(c.org()));
        if (status != null && !status.isBlank()) q.addCriteria(Criteria.where("status").is(status));
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayClaim cl : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(500), PayClaim.class)) out.add(claimView(cl));
        return out;
    }

    private PayClaim claim(HrContext.Ctx c, String id) {
        PayClaim cl = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayClaim.class);
        if (cl == null) throw HrException.notFound("claim");
        return cl;
    }

    /** Approving queues the amount as an expense reimbursement in an open payroll month. Nobody approves their own claim. */
    public Map<String, Object> approveClaim(HrContext.Ctx c, String id, Map<String, Object> b) {
        requireAdmin(c);
        PayClaim cl = claim(c, id);
        if (c.email().equalsIgnoreCase(cl.getEmployeeEmail())) throw HrException.forbidden("You can't approve your own claim. Ask another payroll administrator.");
        YearMonth ym = month(b.get("targetMonth"), "targetMonth");
        HrEmployee e = employee(c, cl.getEmployeeId());
        PayClaimCategory kat = cl.getCategoryId() == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(cl.getCategoryId())), PayClaimCategory.class);
        if (kat != null && kat.isReceiptRequired() && (cl.getReceipts() == null || cl.getReceipts().isEmpty())) throw HrException.conflict("RECEIPT_REQUIRED", kat.getName() + " claims need a receipt before they can be approved.");
        if (kat != null && kat.getMonthlyLimit() != null) {
            BigDecimal soFar = cl.getAmount();
            for (PayClaim o : mongo.find(Query.query(org(c.org()).and("employeeId").is(cl.getEmployeeId()).and("categoryId").is(kat.getId()).and("status").in("APPROVED", "PAID").and("expenseDate").regex("^" + cl.getExpenseDate().substring(0, 7)).and("_id").ne(cl.getId())), PayClaim.class)) soFar = soFar.add(o.getAmount());
            if (soFar.compareTo(kat.getMonthlyLimit()) > 0) throw HrException.conflict("OVER_LIMIT", "Approving this would take " + kat.getName() + " claims for " + cl.getExpenseDate().substring(0, 7) + " to " + soFar.toPlainString() + ", above the monthly limit of " + kat.getMonthlyLimit().toPlainString() + ".");
        }
        if (ym.isAfter(YearMonth.now())) throw HrException.invalid("FUTURE_MONTH", "That month hasn't started.");
        if (ym.atEndOfMonth().toString().compareTo(e.getJoinDate()) < 0) throw HrException.invalid("BEFORE_JOINING", "That month is before this person joined.");
        requireOpenMonth(c, ym.toString(), cl.getEmployeeId());
        PayClaim claimed = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("SUBMITTED")), new Update().set("status", "APPROVED").set("targetMonth", ym.toString()).set("decidedBy", c.email()).set("decidedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), PayClaim.class);
        if (claimed == null) throw HrException.conflict("NOT_SUBMITTED", "This claim has already been decided.");
        PayAdjustment a = new PayAdjustment(); a.setOrganizationId(c.org()); a.setEmployeeId(cl.getEmployeeId()); a.setMonth(ym.toString()); a.setKind("EARNING"); a.setReimbursement(true);
        a.setName("Reimbursement: " + cl.getCategory()); if (kat != null && kat.isTaxable()) a.setReimbursementTaxable(true); a.setAmount(cl.getAmount()); a.setNote(cl.getDescription()); a.setArrearsKey("claim:" + id); a.setCreatedBy(c.email()); a.setCreatedAt(Instant.now());
        try { mongo.insert(a); } catch (RuntimeException ex) { mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "SUBMITTED").unset("targetMonth"), PayClaim.class); throw ex; }
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("adjustmentId", a.getId()), PayClaim.class);
        return claimView(mongo.findOne(Query.query(Criteria.where("_id").is(id)), PayClaim.class));
    }

    public Map<String, Object> rejectClaim(HrContext.Ctx c, String id, String reason) {
        requireAdmin(c);
        PayClaim cl = claim(c, id);
        if (c.email().equalsIgnoreCase(cl.getEmployeeEmail())) throw HrException.forbidden("You can't decide your own claim.");
        String why = reason == null ? "" : reason.trim();
        if (why.isEmpty() || why.length() > 300) throw HrException.invalid("INVALID_NOTE", "Say why, in at most 300 characters.");
        PayClaim done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("SUBMITTED")), new Update().set("status", "REJECTED").set("decidedBy", c.email()).set("decisionNote", why).set("decidedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), PayClaim.class);
        if (done == null) throw HrException.conflict("NOT_SUBMITTED", "This claim has already been decided.");
        return claimView(done);
    }

    /** Takes an approved claim back out of a month that hasn't been approved yet, returning it to SUBMITTED. */
    public Map<String, Object> reopenClaim(HrContext.Ctx c, String id) {
        requireAdmin(c);
        PayClaim cl = claim(c, id);
        if (!"APPROVED".equals(cl.getStatus())) throw HrException.conflict("NOT_APPROVED", "Only a claim waiting for a payroll month can be taken back (this one is " + cl.getStatus() + ").");
        requireOpenMonth(c, cl.getTargetMonth(), cl.getEmployeeId());
        PayClaim done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("APPROVED")), new Update().set("status", "SUBMITTED").unset("targetMonth").unset("adjustmentId"), FindAndModifyOptions.options().returnNew(true), PayClaim.class);
        if (done == null) throw HrException.conflict("NOT_APPROVED", "This claim was just changed by someone else.");
        mongo.updateFirst(Query.query(org(c.org()).and("arrearsKey").is("claim:" + id).and("voided").is(false)), new Update().set("voided", true).set("voidedBy", c.email()).set("voidedAt", Instant.now()), PayAdjustment.class);
        return claimView(done);
    }

    // ───────────────────────── overtime ─────────────────────────
    /**
     * Records overtime for one person and month as a one-off earning: hours x multiplier x (monthly basic / standard monthly hours). The basic is the pay version in force that month.
     * Void the one-off to take it back. Needs the standard monthly hours set in payroll settings.
     */
    /** Hand-typed overtime: waits for approval when the workspace asks for it. */
    public Map<String, Object> addOvertime(HrContext.Ctx c, String employeeId, Map<String, Object> b) { return addOvertime(c, employeeId, b, true); }

    /** Overtime already approved from attendance by its own flow: never waits a second time. */
    public Map<String, Object> addApprovedOvertime(HrContext.Ctx c, String employeeId, Map<String, Object> b) { return addOvertime(c, employeeId, b, false); }

    private Map<String, Object> addOvertime(HrContext.Ctx c, String employeeId, Map<String, Object> b, boolean manual) {
        requireAdmin(c);
        String cur = currency(c.org());
        PaySettings s = settings(c.org());
        if (s.getStandardMonthlyHours() == null) throw HrException.conflict("OVERTIME_NOT_SET_UP", "Set the standard monthly hours in payroll settings before recording overtime.");
        HrEmployee e = employee(c, employeeId);
        YearMonth ym = month(b.get("month"), "month");
        if (ym.isAfter(YearMonth.now())) throw HrException.invalid("FUTURE_MONTH", "That month hasn't started.");
        if (ym.atEndOfMonth().toString().compareTo(e.getJoinDate()) < 0) throw HrException.invalid("BEFORE_JOINING", "That month is before this person joined.");
        requireInputOpen(c, ym.toString(), e.getId());
        if (hasLiveOvertimeRequests(c.org(), e.getId(), ym)) throw HrException.conflict("OVERTIME_REQUESTS_EXIST", "This person has per-day overtime requests that still count in that month. Overtime entered here as well would pay the same time twice. Cancel those requests first.");
        BigDecimal hours, mult;
        try { hours = new BigDecimal(String.valueOf(b.get("hours")).trim()); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_HOURS", "Hours must be a number."); }
        try { mult = new BigDecimal(String.valueOf(b.get("multiplier")).trim()); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_MULTIPLIER", "Enter the pay multiplier, such as 1.5."); }
        if (hours.signum() <= 0 || hours.compareTo(BigDecimal.valueOf(200)) > 0 || hours.multiply(BigDecimal.valueOf(4)).stripTrailingZeros().scale() > 0) throw HrException.invalid("INVALID_HOURS", "Hours must be above 0 and at most 200, in steps of a quarter hour.");
        if (mult.compareTo(BigDecimal.ONE) < 0 || mult.compareTo(BigDecimal.valueOf(5)) > 0 || mult.stripTrailingZeros().scale() > 2) throw HrException.invalid("INVALID_MULTIPLIER", "The multiplier must be between 1 and 5, with at most 2 decimals.");
        PayAssignment pa = latestAssignment(c.org(), employeeId, ym.atDay(1).toString());
        if (pa == null) throw HrException.conflict("NO_PAY_ASSIGNMENT", "This person has no pay set up for that month.");
        BigDecimal hourly = pa.getMonthlyBasic().divide(s.getStandardMonthlyHours(), cur.length() + 10, RoundingMode.HALF_UP);
        BigDecimal amount = round(hourly.multiply(hours).multiply(mult), cur);
        if (amount.signum() <= 0) throw HrException.invalid("INVALID_AMOUNT", "That works out to nothing.");
        PayAdjustment a = new PayAdjustment(); a.setOrganizationId(c.org()); a.setEmployeeId(employeeId); a.setMonth(ym.toString()); a.setKind("EARNING"); a.setName("Overtime " + hours.stripTrailingZeros().toPlainString() + " h at " + mult.stripTrailingZeros().toPlainString() + "x");
        a.setAmount(amount); a.setNote("monthly basic " + pa.getMonthlyBasic().toPlainString() + " / " + s.getStandardMonthlyHours().stripTrailingZeros().toPlainString() + " standard hours"); a.setArrearsKey("overtime"); a.setCreatedBy(c.email()); a.setCreatedAt(Instant.now());
        if (manual && settings(c.org()).isRequireOneOffApproval()) {
            if (employeeId.equals(c.employeeId())) throw HrException.forbidden("You can't add overtime to your own pay while approval is on.");
            a.setStatus("PENDING");
        }
        mongo.insert(a);
        return adjView(a);
    }

    // ───────────────────────── leave pay-out while employed ─────────────────────────
    private Map<String, Object> encashView(PayLeaveEncashment x) {
        Map<String, Object> m = new LinkedHashMap<>();
        HrEmployee who = mongo.findOne(Query.query(org(x.getOrganizationId()).and("_id").is(x.getEmployeeId())), HrEmployee.class);
        m.put("id", x.getId()); m.put("employeeId", x.getEmployeeId()); m.put("employeeName", who == null ? null : (who.getFirstName() + " " + who.getLastName()).trim()); m.put("typeId", x.getTypeId()); m.put("type", x.getType()); m.put("year", x.getYear()); m.put("days", BigDecimal.valueOf(x.getHalves()).divide(BigDecimal.valueOf(2)).stripTrailingZeros().toPlainString());
        m.put("status", x.getStatus()); m.put("targetMonth", x.getTargetMonth()); m.put("amount", x.getAmount()); m.put("note", x.getNote()); m.put("decisionNote", x.getDecisionNote()); m.put("decidedBy", x.getDecidedBy());
        return m;
    }

    private static long toHalvesStrict(Object o) {
        BigDecimal d;
        try { d = new BigDecimal(String.valueOf(o).trim()); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_DAYS", "Days must be a number."); }
        if (d.signum() <= 0 || d.compareTo(BigDecimal.valueOf(366)) > 0 || d.multiply(BigDecimal.valueOf(2)).stripTrailingZeros().scale() > 0) throw HrException.invalid("INVALID_DAYS", "Days must be more than zero, in whole or half days.");
        return d.multiply(BigDecimal.valueOf(2)).longValueExact();
    }

    /** The person asks to be paid for some unused days of a leave type that HR has made payable. Nothing moves until HR approves. */
    public Map<String, Object> submitEncashment(HrContext.Ctx c, Map<String, Object> b) {
        requireOn(c);
        if (c.employeeId() == null) throw HrException.forbidden("You don't have an employee record.");
        HrEmployee e = employee(c, c.employeeId());
        if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This person has left. Final pay-outs are done at settlement.");
        HrLeaveType t0 = b.get("typeId") == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(String.valueOf(b.get("typeId")))), HrLeaveType.class);
        if (t0 == null || !t0.isActive()) throw HrException.invalid("TYPE_NOT_FOUND", "Choose a leave type from the list.");
        HrLeaveType t = leave.effective(e, t0);
        if (!t.isPaid() || t.getEncashMaxHalves() <= 0) throw HrException.invalid("TYPE_NOT_ENCASHABLE", t.getName() + " can't be paid out.");
        long halves = toHalvesStrict(b.get("days"));
        int year = LocalDate.now().getYear();
        String note = b.get("note") == null ? null : String.valueOf(b.get("note")).trim();
        if (note != null && note.length() > 300) throw HrException.invalid("INVALID_NOTE", "The note can be at most 300 characters.");
        if (note != null && note.isEmpty()) note = null;
        long already = 0;
        for (PayLeaveEncashment x : mongo.find(Query.query(org(c.org()).and("employeeId").is(e.getId()).and("typeId").is(t.getId()).and("year").is(year).and("status").in("SUBMITTED", "APPROVED")), PayLeaveEncashment.class)) already += x.getHalves();
        if (already + halves > t.getEncashMaxHalves()) throw HrException.conflict("OVER_LIMIT", "At most " + BigDecimal.valueOf(t.getEncashMaxHalves()).divide(BigDecimal.valueOf(2)).stripTrailingZeros().toPlainString() + " days of " + t.getName() + " can be paid out per year, and " + BigDecimal.valueOf(already).divide(BigDecimal.valueOf(2)).stripTrailingZeros().toPlainString() + " are already requested or paid.");
        long have = leave.paidBalances(c.org(), e.getId(), year).stream().filter(m -> t.getId().equals(m.get("typeId"))).mapToLong(m -> ((Number) m.get("availableHalves")).longValue()).findFirst().orElse(0);
        if (have - halves < t.getEncashKeepHalves()) throw HrException.conflict("BELOW_MINIMUM", "You must keep at least " + BigDecimal.valueOf(t.getEncashKeepHalves()).divide(BigDecimal.valueOf(2)).stripTrailingZeros().toPlainString() + " days of " + t.getName() + ", and you have " + BigDecimal.valueOf(have).divide(BigDecimal.valueOf(2)).stripTrailingZeros().toPlainString() + ".");
        PayLeaveEncashment x = new PayLeaveEncashment(); x.setId(UUID.randomUUID().toString()); x.setOrganizationId(c.org()); x.setEmployeeId(e.getId()); x.setEmployeeEmail(c.email()); x.setTypeId(t.getId()); x.setType(t.getName());
        x.setYear(year); x.setHalves(halves); x.setNote(note); x.setCreatedAt(Instant.now());
        mongo.insert(x);
        return encashView(x);
    }

    /** The leave types this person may ask to be paid out, with the limits that apply to them (their group's override, else the type's). */
    public List<Map<String, Object>> encashOptions(HrContext.Ctx c) {
        requireOn(c);
        List<Map<String, Object>> out = new ArrayList<>();
        if (c.employeeId() == null) return out;
        HrEmployee e = employee(c, c.employeeId());
        for (HrLeaveType t0 : mongo.find(Query.query(org(c.org()).and("active").is(true).and("paid").is(true)).with(Sort.by("name")), HrLeaveType.class)) {
            HrLeaveType t = leave.effective(e, t0);
            if (t.getEncashMaxHalves() <= 0) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", t.getId()); m.put("name", t.getName()); m.put("encashMax", BigDecimal.valueOf(t.getEncashMaxHalves()).divide(BigDecimal.valueOf(2)).stripTrailingZeros()); m.put("encashKeep", BigDecimal.valueOf(t.getEncashKeepHalves()).divide(BigDecimal.valueOf(2)).stripTrailingZeros());
            out.add(m);
        }
        return out;
    }

    public List<Map<String, Object>> encashments(HrContext.Ctx c, String scope, String status) {
        requireOn(c);
        boolean all = "all".equals(scope);
        if (all) requireAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        if (!all && c.employeeId() == null) return out;
        Criteria cr = org(c.org());
        if (!all) cr = cr.and("employeeId").is(c.employeeId());
        if (status != null && !status.isBlank()) cr = cr.and("status").is(status);
        for (PayLeaveEncashment x : mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(300), PayLeaveEncashment.class)) out.add(encashView(x));
        return out;
    }

    private PayLeaveEncashment encashment(HrContext.Ctx c, String id) {
        PayLeaveEncashment x = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayLeaveEncashment.class);
        if (x == null) throw HrException.notFound("pay-out request");
        return x;
    }

    public Map<String, Object> cancelEncashment(HrContext.Ctx c, String id) {
        requireOn(c);
        PayLeaveEncashment x = encashment(c, id);
        if (!x.getEmployeeId().equals(c.employeeId())) throw HrException.notFound("pay-out request");
        PayLeaveEncashment won = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("SUBMITTED")), new Update().set("status", "CANCELLED").set("decidedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), PayLeaveEncashment.class);
        if (won == null) throw HrException.conflict("NOT_SUBMITTED", "Only a request that is still waiting can be withdrawn.");
        return encashView(won);
    }

    public Map<String, Object> rejectEncashment(HrContext.Ctx c, String id, String reason) {
        requireAdmin(c);
        PayLeaveEncashment x = encashment(c, id);
        if (c.email().equalsIgnoreCase(x.getEmployeeEmail())) throw HrException.forbidden("You can't decide your own pay-out.");
        String why = reason == null ? "" : reason.trim();
        if (why.isEmpty() || why.length() > 300) throw HrException.invalid("INVALID_NOTE", "Say why, in at most 300 characters.");
        PayLeaveEncashment won = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("SUBMITTED")), new Update().set("status", "REJECTED").set("decisionNote", why).set("decidedBy", c.email()).set("decidedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), PayLeaveEncashment.class);
        if (won == null) throw HrException.conflict("NOT_SUBMITTED", "This request has already been decided.");
        return encashView(won);
    }

    /**
     * Approves a pay-out into one payroll month. The days leave the balance in one conditional update, and the earning is the monthly basic in force that month divided by the days in that month, times the days.
     * If anything fails after the request was claimed, the claim and the balance are put back.
     */
    public Map<String, Object> approveEncashment(HrContext.Ctx c, String id, Object monthText) {
        requireAdmin(c);
        String cur = currency(c.org());
        PayLeaveEncashment x = encashment(c, id);
        if (c.email().equalsIgnoreCase(x.getEmployeeEmail())) throw HrException.forbidden("You can't decide your own pay-out.");
        HrEmployee e = employee(c, x.getEmployeeId());
        if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This person has left. Pay out leave through settlement.");
        YearMonth ym = month(monthText, "month");
        if (ym.isAfter(YearMonth.now())) throw HrException.invalid("FUTURE_MONTH", "That month hasn't started.");
        if (ym.atEndOfMonth().toString().compareTo(e.getJoinDate()) < 0) throw HrException.invalid("BEFORE_JOINING", "That month is before this person joined.");
        requireOpenMonth(c, ym.toString(), e.getId());
        PayAssignment pa = latestAssignment(c.org(), e.getId(), ym.atDay(1).toString());
        if (pa == null) throw HrException.conflict("NO_PAY_ASSIGNMENT", "This person has no pay set up for that month.");
        HrLeaveType t0 = mongo.findOne(Query.query(org(c.org()).and("_id").is(x.getTypeId())), HrLeaveType.class);
        HrLeaveType t = t0 == null ? null : leave.effective(e, t0);
        if (t == null || !t.isPaid() || t.getEncashMaxHalves() <= 0) throw HrException.conflict("TYPE_NOT_ENCASHABLE", "This leave type can no longer be paid out.");
        if (leave.carriedForward(c.org(), e.getId(), x.getTypeId(), x.getYear())) throw HrException.conflict("ALREADY_CARRIED_FORWARD", "This request is for " + x.getYear() + ", and the days left in that year have already been carried into the next one. Reject it and ask for a new request.");
        long others = 0;
        for (PayLeaveEncashment o : mongo.find(Query.query(org(c.org()).and("employeeId").is(e.getId()).and("typeId").is(x.getTypeId()).and("year").is(x.getYear()).and("status").is("APPROVED")), PayLeaveEncashment.class)) others += o.getHalves();
        if (others + x.getHalves() > t.getEncashMaxHalves()) throw HrException.conflict("OVER_LIMIT", "That would take the pay-outs for " + x.getYear() + " over the yearly limit of " + BigDecimal.valueOf(t.getEncashMaxHalves()).divide(BigDecimal.valueOf(2)).stripTrailingZeros().toPlainString() + " days.");
        BigDecimal days = BigDecimal.valueOf(x.getHalves()).divide(BigDecimal.valueOf(2));
        BigDecimal amount = round(dayRate(pa, ym, cur).multiply(days), cur);
        if (amount.signum() <= 0) throw HrException.invalid("INVALID_AMOUNT", "That works out to nothing.");
        PayLeaveEncashment claimed = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("SUBMITTED")), new Update().set("status", "APPROVED").set("targetMonth", ym.toString()).set("amount", amount).set("decidedBy", c.email()).set("decidedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), PayLeaveEncashment.class);
        if (claimed == null) throw HrException.conflict("NOT_SUBMITTED", "This request has already been decided.");
        boolean taken = false;
        try {
            long keep = t.getEncashKeepHalves();
            long have = leave.paidBalances(c.org(), e.getId(), x.getYear()).stream().filter(m -> t.getId().equals(m.get("typeId"))).mapToLong(m -> ((Number) m.get("availableHalves")).longValue()).findFirst().orElse(0);
            if (have - x.getHalves() < keep) throw HrException.conflict("BELOW_MINIMUM", "That would leave less than the " + BigDecimal.valueOf(keep).divide(BigDecimal.valueOf(2)).stripTrailingZeros().toPlainString() + " days that must be kept.");
            leave.encash(c.org(), e.getId(), x.getTypeId(), x.getYear(), x.getHalves(), c.email()); taken = true;
            PayAdjustment a = new PayAdjustment(); a.setOrganizationId(c.org()); a.setEmployeeId(e.getId()); a.setMonth(ym.toString()); a.setKind("EARNING"); a.setName("Leave pay-out: " + x.getType() + " " + days.stripTrailingZeros().toPlainString() + " days");
            a.setAmount(amount); a.setNote("monthly basic " + pa.getMonthlyBasic().toPlainString() + " / " + ym.lengthOfMonth() + " days in the month"); a.setArrearsKey("encash:" + id); a.setCreatedBy(c.email()); a.setCreatedAt(Instant.now());
            mongo.insert(a);
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("adjustmentId", a.getId()), PayLeaveEncashment.class);
        } catch (RuntimeException ex) {
            if (taken) leave.unEncash(c.org(), e.getId(), x.getTypeId(), x.getYear(), x.getHalves());
            // the earning may already be in the month: take it out, or approving again would pay twice
            mongo.updateFirst(Query.query(org(c.org()).and("arrearsKey").is("encash:" + id).and("voided").is(false)), new Update().set("voided", true).set("voidedBy", c.email()).set("voidedAt", Instant.now()), PayAdjustment.class);
            // by collection name: unsetting the Decimal128 "amount" through the entity type fails to convert the unset marker
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "SUBMITTED").unset("targetMonth").unset("amount").unset("decidedBy").unset("decidedAt"), "pay_leave_encashments");
            throw ex;
        }
        return encashView(encashment(c, id));
    }

    /** Takes an approved pay-out back out of a month that hasn't been approved yet: the earning is voided and the days return to the balance. */
    public Map<String, Object> reverseEncashment(HrContext.Ctx c, String id) {
        requireAdmin(c);
        PayLeaveEncashment x = encashment(c, id);
        if (!"APPROVED".equals(x.getStatus())) throw HrException.conflict("NOT_APPROVED", "Only an approved pay-out can be reversed (this one is " + x.getStatus() + ").");
        requireOpenMonth(c, x.getTargetMonth(), x.getEmployeeId());
        if (leave.carriedForward(c.org(), x.getEmployeeId(), x.getTypeId(), x.getYear())) throw HrException.conflict("ALREADY_CARRIED_FORWARD", "The days left in " + x.getYear() + " have already been carried into the next year, so these days can't be put back. Adjust the balance in leave instead.");
        PayLeaveEncashment won = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("APPROVED")), new Update().set("status", "REVERSED").set("decisionNote", "Reversed by " + c.email()), FindAndModifyOptions.options().returnNew(true), PayLeaveEncashment.class);
        if (won == null) throw HrException.conflict("NOT_APPROVED", "This pay-out was just changed by someone else.");
        mongo.updateFirst(Query.query(org(c.org()).and("arrearsKey").is("encash:" + id).and("voided").is(false)), new Update().set("voided", true).set("voidedBy", c.email()).set("voidedAt", Instant.now()), PayAdjustment.class);
        leave.unEncash(c.org(), x.getEmployeeId(), x.getTypeId(), x.getYear(), x.getHalves());
        return encashView(won);
    }

    /**
     * Yearly basic pay (12 x the monthly basic in force today) of the given people, for headcount budgeting. Basic only: allowances, bonuses, employer costs and one-offs are not included.
     * Null unless payroll is on and the caller is a payroll administrator, so HR administrators without payroll access never see amounts through it.
     */
    public Map<String, Object> annualBasic(HrContext.Ctx c, Collection<String> employeeIds) {
        if (!feature.payrollOn(c.org()) || !isPayrollAdmin(c)) return null;
        String cur;
        try { cur = currency(c.org()); } catch (HrException ex) { return null; }   // no pay currency yet: no amounts to show
        BigDecimal total = BigDecimal.ZERO; int unpriced = 0;
        String today = LocalDate.now().toString();
        for (String id : employeeIds) {
            PayAssignment pa = latestAssignment(c.org(), id, today);
            if (pa == null) unpriced++; else total = total.add(pa.getMonthlyBasic().multiply(BigDecimal.valueOf(12)));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("amount", total); m.put("currency", cur); m.put("unpriced", unpriced);
        return m;
    }

    // ───────────────────────── tax declarations (capture and verification only) ─────────────────────────
    private Map<String, Object> declView(PayDeclaration d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", d.getId()); m.put("employeeId", d.getEmployeeId()); m.put("yearLabel", d.getYearLabel()); m.put("category", d.getCategory()); m.put("note", d.getNote()); m.put("declaredAmount", d.getDeclaredAmount());
        m.put("status", d.getStatus()); m.put("verifiedAmount", d.getVerifiedAmount()); m.put("decisionNote", d.getDecisionNote());
        m.put("proofs", d.getProofs() == null ? List.of() : d.getProofs().stream().map(r -> Map.of("id", r.getId(), "name", r.getName(), "size", r.getSize())).toList());
        return m;
    }

    private void requireYearOpen(String org, String year) {
        PaySettings st = settings(org);
        if (st.getDeclarationLockedYears() != null && st.getDeclarationLockedYears().contains(year)) throw HrException.conflict("YEAR_LOCKED", "Declarations for " + year + " are closed.");
    }

    /** In-app reminders, worked out when asked (nothing is sent). Employees see their own; payroll admins see everyone's waiting items. */
    public List<Map<String, Object>> declarationReminders(HrContext.Ctx c, boolean admin) {
        requireOn(c);
        if (admin) requireAdmin(c);
        PaySettings st = settings(c.org());
        Criteria q = org(c.org()).and("status").in("SUBMITTED", "REJECTED");
        if (!admin) { if (c.employeeId() == null) return List.of(); q = q.and("employeeId").is(c.employeeId()); }
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayDeclaration d : mongo.find(Query.query(q).with(Sort.by(Sort.Direction.ASC, "createdAt")).limit(500), PayDeclaration.class)) {
            boolean locked = st.getDeclarationLockedYears() != null && st.getDeclarationLockedYears().contains(d.getYearLabel());
            boolean noProof = d.getProofs() == null || d.getProofs().isEmpty();
            String kind, text;
            if ("REJECTED".equals(d.getStatus())) { if (admin) continue; kind = "REJECTED"; text = "Your " + d.getCategory() + " declaration for " + d.getYearLabel() + " was rejected: " + d.getDecisionNote(); }
            else if (st.isDeclarationProofRequired() && noProof) { kind = "PROOF_MISSING"; text = admin ? "A " + d.getCategory() + " declaration for " + d.getYearLabel() + " has no proof yet." : "Attach proof to your " + d.getCategory() + " declaration for " + d.getYearLabel() + "."; }
            else if (admin) { kind = "AWAITING_DECISION"; text = "A " + d.getCategory() + " declaration for " + d.getYearLabel() + " is waiting for a decision."; }
            else continue;
            Map<String, Object> m = new LinkedHashMap<>(); m.put("declarationId", d.getId()); m.put("employeeId", d.getEmployeeId()); m.put("kind", kind); m.put("yearLabel", d.getYearLabel()); m.put("locked", locked); m.put("message", text);
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> submitDeclaration(HrContext.Ctx c, Map<String, Object> b) {
        requireOn(c);
        if (c.employeeId() == null) throw HrException.forbidden("You don't have an employee record.");
        String cur = currency(c.org());
        String year = b.get("yearLabel") == null ? "" : String.valueOf(b.get("yearLabel")).trim(), cat = b.get("category") == null ? "" : String.valueOf(b.get("category")).trim(), note = b.get("note") == null ? "" : String.valueOf(b.get("note")).trim();
        if (!year.matches("[0-9]{4}(-[0-9]{2,4})?")) throw HrException.invalid("INVALID_YEAR", "Enter the year, such as 2026 or 2026-27.");
        requireYearOpen(c.org(), year);
        if (cat.isEmpty() || cat.length() > 60) throw HrException.invalid("INVALID_CATEGORY", "Enter a category of at most 60 characters.");
        if (note.length() > 300) throw HrException.invalid("INVALID_NOTE", "The note can be at most 300 characters.");
        PayDeclaration d = new PayDeclaration(); d.setId(UUID.randomUUID().toString()); d.setOrganizationId(c.org()); d.setEmployeeId(c.employeeId()); d.setEmployeeEmail(c.email()); d.setYearLabel(year); d.setCategory(cat); d.setNote(note.isEmpty() ? null : note);
        d.setDeclaredAmount(money(b.get("declaredAmount"), "The amount", cur, false)); d.setCreatedAt(Instant.now());
        mongo.insert(d);
        return declView(d);
    }

    public List<Map<String, Object>> myDeclarations(HrContext.Ctx c) {
        requireOn(c);
        List<Map<String, Object>> out = new ArrayList<>();
        if (c.employeeId() == null) return out;
        for (PayDeclaration d : mongo.find(Query.query(org(c.org()).and("employeeId").is(c.employeeId())).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), PayDeclaration.class)) out.add(declView(d));
        return out;
    }

    public Map<String, Object> attachDeclarationProof(HrContext.Ctx c, String id, org.springframework.web.multipart.MultipartFile file) {
        requireOn(c);
        PayDeclaration d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayDeclaration.class);
        if (d == null || !d.getEmployeeId().equals(c.employeeId())) throw HrException.notFound("declaration");
        requireYearOpen(c.org(), d.getYearLabel());
        if (!"SUBMITTED".equals(d.getStatus())) throw HrException.conflict("NOT_SUBMITTED", "A proof can only be added while the declaration is waiting for a decision.");
        com.prowosma.backend.hr.app.HrDocuments.Stored st = files.storeFile(file);
        PayClaim.Receipt r = new PayClaim.Receipt();
        r.setId(UUID.randomUUID().toString()); r.setName(st.original()); r.setContentType(st.type()); r.setSize(file.getSize()); r.setStoredName(st.stored()); r.setBy(c.email()); r.setAt(Instant.now());
        PayDeclaration done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("SUBMITTED").and("proofs.4").exists(false)), new Update().push("proofs", r), FindAndModifyOptions.options().returnNew(true), PayDeclaration.class);
        if (done == null) { files.discard(st.stored()); throw HrException.conflict("PROOF_REFUSED", "The declaration was decided meanwhile, or already carries 5 proofs."); }
        return declView(done);
    }

    /** Only the person and payroll administrators may open a proof. */
    public com.prowosma.backend.hr.app.HrDocuments.Download declarationProof(HrContext.Ctx c, String id, String fileId) {
        requireOn(c);
        PayDeclaration d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayDeclaration.class);
        if (d == null || !(isPayrollAdmin(c) || d.getEmployeeId().equals(c.employeeId()))) throw HrException.notFound("declaration");
        PayClaim.Receipt r = (d.getProofs() == null ? List.<PayClaim.Receipt>of() : d.getProofs()).stream().filter(x -> x.getId().equals(fileId)).findFirst().orElseThrow(() -> HrException.notFound("proof"));
        try { return new com.prowosma.backend.hr.app.HrDocuments.Download(r.getName(), r.getContentType(), r.getSize(), storage.openStream(r.getStoredName())); }
        catch (java.io.IOException ex) { throw new HrException(org.springframework.http.HttpStatus.NOT_FOUND, "FILE_MISSING", "The stored file couldn't be found."); }
    }

    public Map<String, Object> cancelDeclaration(HrContext.Ctx c, String id) {
        requireOn(c);
        PayDeclaration d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayDeclaration.class);
        if (d == null || !d.getEmployeeId().equals(c.employeeId())) throw HrException.notFound("declaration");
        requireYearOpen(c.org(), d.getYearLabel());
        PayDeclaration done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("SUBMITTED")), new Update().set("status", "CANCELLED"), FindAndModifyOptions.options().returnNew(true), PayDeclaration.class);
        if (done == null) throw HrException.conflict("NOT_SUBMITTED", "Only a declaration that hasn't been decided can be cancelled.");
        return declView(done);
    }

    public List<Map<String, Object>> declarations(HrContext.Ctx c, String status) {
        requireAdmin(c);
        Query q = Query.query(org(c.org()));
        if (status != null && !status.isBlank()) q.addCriteria(Criteria.where("status").is(status));
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayDeclaration d : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(500), PayDeclaration.class)) out.add(declView(d));
        return out;
    }

    public Map<String, Object> decideDeclaration(HrContext.Ctx c, String id, boolean verify, Map<String, Object> b) {
        requireAdmin(c);
        String cur = currency(c.org());
        PayDeclaration d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayDeclaration.class);
        if (d == null) throw HrException.notFound("declaration");
        if (c.email().equalsIgnoreCase(d.getEmployeeEmail())) throw HrException.forbidden("You can't decide your own declaration.");
        requireYearOpen(c.org(), d.getYearLabel());
        if (verify && settings(c.org()).isDeclarationProofRequired() && (d.getProofs() == null || d.getProofs().isEmpty())) throw HrException.conflict("PROOF_REQUIRED", "This organisation requires a proof before a declaration can be verified.");
        String note = b.get("note") == null ? "" : String.valueOf(b.get("note")).trim();
        if (note.length() > 300 || (!verify && note.isEmpty())) throw HrException.invalid("INVALID_NOTE", verify ? "The note can be at most 300 characters." : "Say why it is rejected, in at most 300 characters.");
        Update u = new Update().set("status", verify ? "VERIFIED" : "REJECTED").set("decidedBy", c.email()).set("decidedAt", Instant.now());
        if (!note.isEmpty()) u.set("decisionNote", note);
        if (verify) {
            BigDecimal v = b.get("verifiedAmount") == null ? d.getDeclaredAmount() : money(b.get("verifiedAmount"), "The verified amount", cur, true);
            u.set("verifiedAmount", v);
        }
        PayDeclaration done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("SUBMITTED")), u, FindAndModifyOptions.options().returnNew(true), PayDeclaration.class);
        if (done == null) throw HrException.conflict("NOT_SUBMITTED", "This declaration has already been decided.");
        return declView(done);
    }

    // ───────────────────────── filing register (a record of what was filed and paid; nothing is sent) ─────────────────────────
    private Map<String, Object> filingView(PayFiling f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", f.getId()); m.put("returnType", f.getReturnType()); m.put("period", f.getPeriod()); m.put("dueDate", f.getDueDate()); m.put("amount", f.getAmount()); m.put("challanNumber", f.getChallanNumber()); m.put("paidDate", f.getPaidDate()); m.put("exportId", f.getExportId()); m.put("exportSha256", f.getExportSha256()); m.put("exportApprovedBy", f.getExportApprovedBy()); m.put("exportApprovedAt", f.getExportApprovedAt()); m.put("status", f.getStatus()); m.put("note", f.getNote());
        m.put("overdue", "PENDING".equals(f.getStatus()) && f.getDueDate() != null && f.getDueDate().compareTo(LocalDate.now().toString()) < 0);
        m.put("proofs", f.getProofs() == null ? List.of() : f.getProofs().stream().map(r -> Map.of("id", r.getId(), "name", r.getName(), "size", r.getSize())).toList());
        return m;
    }
    private String text(Map<String, Object> b, String k, int max, boolean required) {
        String v = b.get(k) == null ? "" : String.valueOf(b.get(k)).trim();
        if ((required && v.isEmpty()) || v.length() > max) throw HrException.invalid("INVALID_" + k.toUpperCase(Locale.ROOT), "Enter " + k + (required ? "" : " (optional)") + " in at most " + max + " characters.");
        return v;
    }
    private String isoDate(Map<String, Object> b, String k, boolean required) {
        String v = text(b, k, 10, required);
        if (v.isEmpty()) return null;
        try { return LocalDate.parse(v).toString(); } catch (java.time.format.DateTimeParseException e) { throw HrException.invalid("INVALID_" + k.toUpperCase(Locale.ROOT), "Enter " + k + " as a date such as 2026-04-15."); }
    }
    public Map<String, Object> addFiling(HrContext.Ctx c, Map<String, Object> b) {
        requireAdmin(c);
        PayFiling f = new PayFiling(); f.setId(UUID.randomUUID().toString()); f.setOrganizationId(c.org());
        f.setReturnType(text(b, "returnType", 60, true)); f.setPeriod(text(b, "period", 10, true));
        if (!f.getPeriod().matches("[0-9]{4}-[0-9]{2}|[0-9]{4}(-[0-9]{2,4})?")) throw HrException.invalid("INVALID_PERIOD", "Enter the period as a month (2026-03) or a year (2026-27).");
        f.setDueDate(isoDate(b, "dueDate", true)); f.setNote(text(b, "note", 300, false).isEmpty() ? null : text(b, "note", 300, false));
        if (b.get("amount") != null && !String.valueOf(b.get("amount")).isBlank()) f.setAmount(money(b.get("amount"), "The amount", currency(c.org()), true));
        f.setCreatedBy(c.email()); f.setCreatedAt(Instant.now());
        mongo.insert(f);
        return filingView(f);
    }
    public List<Map<String, Object>> filings(HrContext.Ctx c, String status) {
        requireAdmin(c);
        Criteria q = org(c.org()); if (status != null && !status.isBlank()) q = q.and("status").is(status);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayFiling f : mongo.find(Query.query(q).with(Sort.by(Sort.Direction.ASC, "dueDate")).limit(500), PayFiling.class)) out.add(filingView(f));
        return out;
    }
    /** Record the challan number and paid date once the return has been filed and paid outside this system. */
    public Map<String, Object> markFiled(HrContext.Ctx c, String id, Map<String, Object> b) {
        requireAdmin(c);
        String challan = text(b, "challanNumber", 60, true), paid = isoDate(b, "paidDate", true);
        if (paid.compareTo(LocalDate.now().toString()) > 0) throw HrException.invalid("INVALID_PAIDDATE", "The paid date can't be in the future.");
        Update u = new Update().set("status", "FILED").set("challanNumber", challan).set("paidDate", paid);
        if (b.get("amount") != null && !String.valueOf(b.get("amount")).isBlank()) u.set("amount", money(b.get("amount"), "The amount", currency(c.org()), true));
        PayFiling done = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").is("PENDING")), u, FindAndModifyOptions.options().returnNew(true), PayFiling.class);
        if (done == null) throw HrException.conflict("NOT_PENDING", "This filing is already recorded as filed, or doesn't exist.");
        return filingView(done);
    }
    public Map<String, Object> attachFilingProof(HrContext.Ctx c, String id, org.springframework.web.multipart.MultipartFile file) {
        requireAdmin(c);
        if (mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayFiling.class) == null) throw HrException.notFound("filing");
        com.prowosma.backend.hr.app.HrDocuments.Stored st = files.storeFile(file);
        PayClaim.Receipt r = new PayClaim.Receipt();
        r.setId(UUID.randomUUID().toString()); r.setName(st.original()); r.setContentType(st.type()); r.setSize(file.getSize()); r.setStoredName(st.stored()); r.setBy(c.email()); r.setAt(Instant.now());
        PayFiling done = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("proofs.9").exists(false)), new Update().push("proofs", r), FindAndModifyOptions.options().returnNew(true), PayFiling.class);
        if (done == null) { files.discard(st.stored()); throw HrException.conflict("PROOF_REFUSED", "A filing can carry at most 10 proofs."); }
        return filingView(done);
    }
    public com.prowosma.backend.hr.app.HrDocuments.Download filingProof(HrContext.Ctx c, String id, String fileId) {
        requireAdmin(c);
        PayFiling f = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayFiling.class);
        if (f == null) throw HrException.notFound("filing");
        PayClaim.Receipt r = f.getProofs().stream().filter(x -> x.getId().equals(fileId)).findFirst().orElseThrow(() -> HrException.notFound("proof"));
        try { return new com.prowosma.backend.hr.app.HrDocuments.Download(r.getName(), r.getContentType(), r.getSize(), storage.openStream(r.getStoredName())); }
        catch (java.io.IOException ex) { throw new HrException(org.springframework.http.HttpStatus.NOT_FOUND, "FILE_MISSING", "The stored file couldn't be found."); }
    }

    // ───────────────────────── statutory rules held as data ─────────────────────────
    private Map<String, Object> ruleView(PayStatutoryRule r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId()); m.put("kind", r.getKind()); m.put("jurisdiction", r.getJurisdiction()); m.put("effectiveFrom", r.getEffectiveFrom()); m.put("effectiveTo", r.getEffectiveTo()); m.put("origin", r.getOrigin()); m.put("parameters", r.getParameters());
        m.put("sourceTitle", r.getSourceTitle()); m.put("sourceUrl", r.getSourceUrl()); m.put("verifiedOn", r.getVerifiedOn()); m.put("verifiedBy", r.getVerifiedBy());
        return m;
    }

    public List<Map<String, Object>> rules(HrContext.Ctx c) {
        requireAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayStatutoryRule r : mongo.find(Query.query(org(c.org())).with(Sort.by("kind", "jurisdiction").and(Sort.by(Sort.Direction.DESC, "effectiveFrom"))), PayStatutoryRule.class)) out.add(ruleView(r));
        return out;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> addRule(HrContext.Ctx c, Map<String, Object> b) {
        requireAdmin(c);
        String kind = b.get("kind") == null ? "" : String.valueOf(b.get("kind")).trim().toUpperCase(Locale.ROOT), jur = b.get("jurisdiction") == null ? "" : String.valueOf(b.get("jurisdiction")).trim().toUpperCase(Locale.ROOT);
        if (!kind.matches("[A-Z][A-Z0-9_]{1,29}")) throw HrException.invalid("INVALID_KIND", "The kind is a short code such as EPF or PROFESSIONAL_TAX.");
        if (!jur.matches("[A-Z]{2}(-[A-Z0-9]{1,3})?")) throw HrException.invalid("INVALID_JURISDICTION", "The jurisdiction is a country code, optionally with a state, such as IN or IN-MH.");
        YearMonth from = month(b.get("effectiveFrom"), "effectiveFrom");
        YearMonth to = b.get("effectiveTo") == null || String.valueOf(b.get("effectiveTo")).isBlank() ? null : month(b.get("effectiveTo"), "effectiveTo");
        if (to != null && to.isBefore(from)) throw HrException.invalid("INVALID_END", "The last month can't be before the first month.");
        String url = b.get("sourceUrl") == null ? "" : String.valueOf(b.get("sourceUrl")).trim(), title = b.get("sourceTitle") == null ? "" : String.valueOf(b.get("sourceTitle")).trim();
        if (!url.startsWith("https://") || url.length() > 500 || url.contains(" ")) throw HrException.invalid("INVALID_SOURCE", "Give the official source as an https link.");
        if (title.isEmpty() || title.length() > 200) throw HrException.invalid("INVALID_SOURCE", "Name the source document, in at most 200 characters.");
        LocalDate verified;
        try { verified = LocalDate.parse(String.valueOf(b.get("verifiedOn")).trim()); } catch (RuntimeException e) { throw HrException.invalid("INVALID_VERIFIED", "Say the date you checked it against the source."); }
        if (verified.isAfter(LocalDate.now())) throw HrException.invalid("INVALID_VERIFIED", "The verification date can't be in the future.");
        Map<String, String> params = new LinkedHashMap<>();
        if (!(b.get("parameters") instanceof Map<?, ?> raw) || raw.isEmpty() || raw.size() > 30) throw HrException.invalid("INVALID_PARAMETERS", "Give between 1 and 30 parameters.");
        for (Map.Entry<?, ?> en : raw.entrySet()) {
            String k = String.valueOf(en.getKey()).trim(), v = String.valueOf(en.getValue()).trim();
            if (!k.matches("[A-Za-z][A-Za-z0-9_]{0,39}")) throw HrException.invalid("INVALID_PARAMETERS", "Parameter names are letters, digits and underscores.");
            try { new BigDecimal(v); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_PARAMETERS", "Parameter " + k + " must be a number."); }
            params.put(k, v);
        }
        List<String> need = PayStatCatalogue.KINDS.get(kind);
        if (need != null) for (String k : need) if (!params.containsKey(k)) throw HrException.invalid("INVALID_PARAMETERS", kind + " needs the parameter " + k + ". Needed: " + String.join(", ", need) + ".");
        if (kind.equals("PT") && !jur.matches("[A-Z]{2}-[A-Z0-9]{1,3}")) throw HrException.invalid("INVALID_JURISDICTION", "Professional tax rules are per state, e.g. IN-MH.");
        if (need == null && (kind.startsWith("EPF") || kind.startsWith("ESI") || kind.startsWith("TDS") || kind.startsWith("PROFESSIONAL") || kind.startsWith("BONUS") || kind.startsWith("GRATUITY"))) throw HrException.invalid("INVALID_KIND", "Unknown kind " + kind + ". The calculations look up only: " + String.join(", ", PayStatCatalogue.KINDS.keySet()) + ".");
        if (mongo.exists(Query.query(org(c.org()).and("kind").is(kind).and("jurisdiction").is(jur).and("effectiveFrom").is(from.atDay(1).toString())), PayStatutoryRule.class))
            throw HrException.conflict("RULE_EXISTS", "A rule for " + kind + " in " + jur + " from " + from + " already exists. Rules are never edited: add one that is effective from a later month.");
        PayStatutoryRule overlap = to == null ? mongo.findOne(Query.query(org(c.org()).and("kind").is(kind).and("jurisdiction").is(jur).and("effectiveTo").is(null).and("effectiveFrom").gt(from.atDay(1).toString())), PayStatutoryRule.class) : null;
        if (overlap != null) throw HrException.conflict("RULE_OVERLAP", "A later open-ended " + kind + " rule from " + overlap.getEffectiveFrom().substring(0, 7) + " exists, so this one needs a last month.");
        PayStatutoryRule r = new PayStatutoryRule(); r.setId(UUID.randomUUID().toString()); r.setOrganizationId(c.org()); r.setKind(kind); r.setJurisdiction(jur); r.setEffectiveFrom(from.atDay(1).toString()); r.setEffectiveTo(to == null ? null : to.atDay(1).toString()); r.setOrigin("MANUAL"); r.setParameters(params);
        r.setSourceTitle(title); r.setSourceUrl(url); r.setVerifiedOn(verified.toString()); r.setVerifiedBy(c.email()); r.setCreatedAt(Instant.now());
        mongo.insert(r);
        return ruleView(r);
    }

    /** The rule in force for a kind, place and month. Refuses when there isn't one: a calculation must never fall back to a remembered or default number. */
    public PayStatutoryRule ruleFor(String org, String kind, String jurisdiction, YearMonth month) { return stat.ruleFor(org, kind, jurisdiction, month); }

    // ───────────────────────── statutory set-up, catalogue and previews ─────────────────────────
    public List<Map<String, Object>> catalogue(HrContext.Ctx c) {
        requireAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayStatCatalogue.Entry e : PayStatCatalogue.ENTRIES) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", e.key()); m.put("kind", e.kind()); m.put("jurisdiction", e.jurisdiction()); m.put("effectiveFrom", e.effectiveFrom()); m.put("effectiveTo", e.effectiveTo()); m.put("parameters", e.params());
            m.put("sourceTitle", e.sourceTitle()); m.put("sourceUrl", e.sourceUrl()); m.put("readOn", PayStatCatalogue.VERIFIED); m.put("note", e.note());
            m.put("adopted", mongo.exists(Query.query(org(c.org()).and("origin").is("CATALOGUE:" + e.key())), PayStatutoryRule.class));
            out.add(m);
        }
        return out;
    }

    /** Turns a catalogue entry into an ordinary rule in this workspace, in the adopter's name. They must confirm they checked it against the source. */
    public Map<String, Object> adoptCatalogue(HrContext.Ctx c, String key, Map<String, Object> b) {
        requireAdmin(c);
        PayStatCatalogue.Entry e = PayStatCatalogue.find(key);
        if (e == null) throw HrException.notFound("catalogue entry");
        if (!Boolean.parseBoolean(String.valueOf(b.get("confirmChecked")))) throw HrException.invalid("CONFIRM_REQUIRED", "Open the source, check the figures against it, then confirm. Adopting makes you the person who verified the rule.");
        if (mongo.exists(Query.query(org(c.org()).and("origin").is("CATALOGUE:" + key)), PayStatutoryRule.class)) throw HrException.conflict("ALREADY_ADOPTED", "This entry is already in this workspace's rules.");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("kind", e.kind()); body.put("jurisdiction", e.jurisdiction()); body.put("effectiveFrom", e.effectiveFrom().substring(0, 7)); if (e.effectiveTo() != null) body.put("effectiveTo", e.effectiveTo().substring(0, 7));
        body.put("sourceUrl", e.sourceUrl()); body.put("sourceTitle", e.sourceTitle()); body.put("verifiedOn", LocalDate.now().toString()); body.put("parameters", e.params());
        Map<String, Object> v = addRule(c, body);
        mongo.updateFirst(Query.query(Criteria.where("_id").is(v.get("id"))), new Update().set("origin", "CATALOGUE:" + key), PayStatutoryRule.class);
        v.put("origin", "CATALOGUE:" + key);
        return v;
    }

    public List<Map<String, Object>> statKinds(HrContext.Ctx c) {
        requireAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, List<String>> k : PayStatCatalogue.KINDS.entrySet()) out.add(Map.of("kind", k.getKey(), "required", k.getValue(), "note", PayStatCatalogue.KIND_NOTES.getOrDefault(k.getKey(), "")));
        return out;
    }

    public List<Map<String, Object>> statProfiles(HrContext.Ctx c) {
        requireAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayStatProfile p : mongo.find(Query.query(org(c.org())).limit(20000), PayStatProfile.class)) out.add(profileView(p));
        return out;
    }

    private Map<String, Object> profileView(PayStatProfile p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("employeeId", p.getEmployeeId()); m.put("epfMember", p.isEpfMember()); m.put("esiMember", p.isEsiMember()); m.put("ptJurisdiction", p.getPtJurisdiction()); m.put("taxRegime", p.getTaxRegime()); m.put("uan", p.getUan()); m.put("esiNumber", p.getEsiNumber()); m.put("esiDisability", p.isEsiDisability()); m.put("esiExemptFrom", p.getEsiExemptFrom()); m.put("esiExemptTo", p.getEsiExemptTo()); m.put("esiExemptReason", p.getEsiExemptReason()); m.put("esiExemptRef", p.getEsiExemptRef()); m.put("esiExemptScope", p.getEsiExemptScope()); m.put("updatedBy", p.getUpdatedBy()); m.put("updatedAt", p.getUpdatedAt());
        return m;
    }

    public Map<String, Object> saveStatProfile(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        requireAdmin(c);
        employee(c, employeeId);
        PayStatProfile p = stat.profile(c.org(), employeeId);
        if (p == null) {
            for (String k : List.of("epfMember", "esiMember", "ptJurisdiction", "taxRegime")) if (!b.containsKey(k)) throw HrException.invalid("PROFILE_INCOMPLETE", "A first profile must state all four: epfMember, esiMember, ptJurisdiction (empty if none) and taxRegime (NONE if none).");
            p = new PayStatProfile(); p.setId(c.org() + ":" + employeeId); p.setOrganizationId(c.org()); p.setEmployeeId(employeeId);
        }
        if (b.containsKey("epfMember")) p.setEpfMember(Boolean.parseBoolean(String.valueOf(b.get("epfMember"))));
        if (b.containsKey("esiMember")) p.setEsiMember(Boolean.parseBoolean(String.valueOf(b.get("esiMember"))));
        if (b.containsKey("ptJurisdiction")) {
            String j = b.get("ptJurisdiction") == null ? "" : String.valueOf(b.get("ptJurisdiction")).trim().toUpperCase(Locale.ROOT);
            if (!j.isEmpty() && !j.matches("[A-Z]{2}-[A-Z0-9]{1,3}")) throw HrException.invalid("INVALID_JURISDICTION", "Use a state code such as IN-MH, or leave empty if no professional tax applies.");
            p.setPtJurisdiction(j.isEmpty() ? null : j);
        }
        if (b.containsKey("taxRegime")) {
            String r = String.valueOf(b.get("taxRegime")).trim().toUpperCase(Locale.ROOT);
            if (!Set.of("NONE", "NEW", "OLD").contains(r)) throw HrException.invalid("INVALID_REGIME", "The tax regime is NONE, NEW or OLD. Only NEW is computed.");
            p.setTaxRegime(r);
        }
        for (String k : List.of("uan", "esiNumber")) if (b.containsKey(k)) {
            String v = b.get(k) == null ? "" : String.valueOf(b.get(k)).trim();
            if (!v.isEmpty() && !v.matches("[A-Za-z0-9-]{1,20}")) throw HrException.invalid("INVALID_NUMBER", "A member number is letters, digits and dashes, up to 20 characters.");
            if (k.equals("uan")) p.setUan(v.isEmpty() ? null : v); else p.setEsiNumber(v.isEmpty() ? null : v);
        }
        if (b.containsKey("esiDisability")) p.setEsiDisability(Boolean.parseBoolean(String.valueOf(b.get("esiDisability"))));
        if (b.containsKey("esiExemptFrom") || b.containsKey("esiExemptTo") || b.containsKey("esiExemptReason") || b.containsKey("esiExemptRef") || b.containsKey("esiExemptScope")) {
            String f = b.get("esiExemptFrom") == null ? "" : String.valueOf(b.get("esiExemptFrom")).trim(), to = b.get("esiExemptTo") == null ? "" : String.valueOf(b.get("esiExemptTo")).trim();
            String why = b.get("esiExemptReason") == null ? "" : String.valueOf(b.get("esiExemptReason")).trim(), ref = b.get("esiExemptRef") == null ? "" : String.valueOf(b.get("esiExemptRef")).trim();
            String scope = b.get("esiExemptScope") == null ? "" : String.valueOf(b.get("esiExemptScope")).trim().toUpperCase(Locale.ROOT);
            if (f.isEmpty() && to.isEmpty() && why.isEmpty() && ref.isEmpty() && scope.isEmpty()) { p.setEsiExemptFrom(null); p.setEsiExemptTo(null); p.setEsiExemptReason(null); p.setEsiExemptRef(null); p.setEsiExemptScope(null); }
            else {
                if (!f.matches("\\d{4}-\\d{2}") || (!to.isEmpty() && !to.matches("\\d{4}-\\d{2}"))) throw HrException.invalid("INVALID_EXEMPTION", "Give the exemption's first month (yyyy-mm) and, if it ends, its last month.");
                if (!to.isEmpty() && to.compareTo(f) < 0) throw HrException.invalid("INVALID_EXEMPTION", "The exemption ends before it starts.");
                if (why.length() < 5 || why.length() > 200 || ref.length() < 3 || ref.length() > 200) throw HrException.invalid("EXEMPTION_EVIDENCE", "Say why the person is exempt and give the reference of the document that supports it (the notification, certificate or order). The system doesn't judge the reason.");
                if (!scope.equals("EMPLOYEE_ONLY") && !scope.equals("BOTH")) throw HrException.invalid("EXEMPTION_SCOPE", "Say whether the exemption is from the employee share only (EMPLOYEE_ONLY, the employer still contributes) or from both (BOTH), as the supporting document says.");
                p.setEsiExemptFrom(f); p.setEsiExemptTo(to.isEmpty() ? null : to); p.setEsiExemptReason(why); p.setEsiExemptRef(ref); p.setEsiExemptScope(scope);
            }
        }
        p.setUpdatedBy(c.email()); p.setUpdatedAt(Instant.now());
        mongo.save(p);
        return profileView(p);
    }

    private Map<String, String> ruleParams(String org, String kind, String jur, YearMonth ym, List<Map<String, Object>> used) {
        PayStatutoryRule r;
        try { r = stat.ruleFor(org, kind, jur, ym); } catch (HrException ex) { throw ex; }
        used.add(ruleView(r));
        return r.getParameters();
    }

    private static BigDecimal dec(Object o, String field) {
        try { BigDecimal v = new BigDecimal(String.valueOf(o).trim()); if (v.signum() < 0) throw new NumberFormatException(); return v; }
        catch (RuntimeException e) { throw HrException.invalid("INVALID_" + field.toUpperCase(Locale.ROOT), "Enter " + field + " as a number that isn't negative."); }
    }

    /** A bonus estimate from the rules on file. Preview only: nothing is paid or posted. */
    public Map<String, Object> bonusPreview(HrContext.Ctx c, Map<String, Object> b) {
        requireAdmin(c);
        YearMonth ym = month(b.get("month"), "month"); String cur = currency(c.org()); int d = AccMoney.digits(cur);
        List<Map<String, Object>> used = new ArrayList<>();
        Map<String, String> rate = ruleParams(c.org(), "BONUS_RATE", "IN", ym, used), ceil = ruleParams(c.org(), "BONUS_CEILING", "IN", ym, used);
        try {
            StatutoryCalc.Bonus r = StatutoryCalc.bonus(dec(b.get("monthlyWage"), "monthlyWage"), dec(b.get("wageEarned"), "wageEarned"), (int) dec(b.get("daysWorked"), "daysWorked").longValue(), (int) dec(b.get("workingDays"), "workingDays").longValue(), dec(b.get("percent"), "percent"), rate, StatutoryCalc.p(ceil, "wageCeiling"), d);
            Map<String, Object> m = new LinkedHashMap<>(); m.put("eligible", r.eligible()); m.put("reason", r.reason()); m.put("amount", r.amount()); m.put("currency", cur); m.put("rules", used);
            m.put("limits", "Estimate only. The percentage between the minimum and maximum depends on the establishment's allocable surplus, which this does not work out. Nothing is paid or posted.");
            return m;
        } catch (StatutoryCalc.Missing ex) { throw HrException.conflict(ex.code(), ex.getMessage()); }
    }

    // ---- Statutory bonus run (PAY-025) ----

    private static final int BONUS_MAX_MONTHS = 12;

    /** Works out the bonus lines for the period from approved payslips. Saves nothing. */
    private PayBonusRun bonusRunDraft(HrContext.Ctx c, Map<String, Object> b) {
        requireAdmin(c);
        YearMonth from = month(b.get("fromMonth"), "fromMonth"), to = month(b.get("toMonth"), "toMonth"), target = month(b.get("targetMonth"), "targetMonth");
        if (to.isBefore(from)) throw HrException.invalid("INVALID_PERIOD", "The period ends before it starts.");
        if (java.time.temporal.ChronoUnit.MONTHS.between(from, to) + 1 > BONUS_MAX_MONTHS) throw HrException.invalid("INVALID_PERIOD", "A bonus period is at most 12 months.");
        if (!target.isAfter(to)) throw HrException.invalid("INVALID_TARGET", "Pay the bonus in a month after the period it is for.");
        if (target.isAfter(YearMonth.now())) throw HrException.invalid("FUTURE_MONTH", "That month hasn't started.");
        BigDecimal pct = dec(b.get("percent"), "percent");
        String above = b.get("aboveCeiling") == null || String.valueOf(b.get("aboveCeiling")).isBlank() ? null : String.valueOf(b.get("aboveCeiling")).trim().toUpperCase(Locale.ROOT);
        if (above != null && !above.equals("EXCLUDE") && !above.equals("CAP")) throw HrException.invalid("INVALID_ABOVE_CEILING", "aboveCeiling is EXCLUDE (not eligible) or CAP (counted as if the wage were the ceiling).");
        BigDecimal surplus = b.get("allocableSurplus") == null || String.valueOf(b.get("allocableSurplus")).isBlank() ? null : dec(b.get("allocableSurplus"), "allocableSurplus");
        String scheduleId = b.get("surplusScheduleId") == null || String.valueOf(b.get("surplusScheduleId")).isBlank() ? null : String.valueOf(b.get("surplusScheduleId")).trim();
        if (scheduleId != null) {          // PAY-025: the surplus comes from a signed-off schedule built from the ledger, not from a typed number
            if (surplus != null) throw HrException.invalid("SURPLUS_FROM_SCHEDULE", "Either type the allocable surplus or use a signed-off surplus schedule, not both.");
            surplus = bonusSurplus.forRun(c, scheduleId, from.toString(), to.toString()).getAllocableSurplus();
        }
        String cur = currency(c.org()); int d = AccMoney.digits(cur);
        List<Map<String, Object>> used = new ArrayList<>();
        Map<String, String> rate = ruleParams(c.org(), "BONUS_RATE", "IN", to, used), ceil = ruleParams(c.org(), "BONUS_CEILING", "IN", to, used);
        BigDecimal ceiling = StatutoryCalc.p(ceil, "wageCeiling");
        // KI-127: Code on Wages s.26(2) works bonus as if wages were the notified amount (or the minimum wage, if higher) when wages exceed it. The treatment is read from the ceiling rule (aboveCeilingCap 1/0, optional minimumWage); an older rule without it keeps EXCLUDE
        if (above == null) above = ceil.get("aboveCeilingCap") != null && new BigDecimal(ceil.get("aboveCeilingCap")).signum() > 0 ? "CAP" : "EXCLUDE";
        boolean capAbove = above.equals("CAP");
        if (capAbove && ceil.get("minimumWage") != null) ceiling = ceiling.max(new BigDecimal(ceil.get("minimumWage")));
        List<String> months = new ArrayList<>();
        for (YearMonth m = from; !m.isAfter(to); m = m.plusMonths(1)) months.add(m.toString());
        List<String> runIds = new ArrayList<>();
        for (PayrollRun r : mongo.find(Query.query(org(c.org()).and("month").in(months).and("status").in("APPROVED", "POSTED")), PayrollRun.class)) runIds.add(r.getId());
        if (runIds.isEmpty()) throw HrException.conflict("NO_PAYSLIPS", "No payroll for this period is approved, so there are no wages to work the bonus from.");
        Map<String, List<Payslip>> byPerson = new LinkedHashMap<>();
        for (Payslip p : mongo.find(Query.query(org(c.org()).and("runId").in(runIds)).with(Sort.by("month")), Payslip.class)) byPerson.computeIfAbsent(p.getEmployeeId(), k -> new ArrayList<>()).add(p);
        PayBonusRun run = new PayBonusRun(); run.setOrganizationId(c.org()); run.setFromMonth(from.toString()); run.setToMonth(to.toString()); run.setTargetMonth(target.toString());
        run.setPercent(pct); run.setAboveCeiling(above); run.setAllocableSurplus(surplus); run.setSurplusScheduleId(scheduleId); run.setCurrency(cur); run.setRules(used);
        BigDecimal total = BigDecimal.ZERO.setScale(d);
        try {
            for (Map.Entry<String, List<Payslip>> en : byPerson.entrySet()) {
                Map<String, BigDecimal> wageByMonth = new TreeMap<>(), payableByMonth = new TreeMap<>(); Map<String, Integer> dim = new TreeMap<>();
                Payslip any = en.getValue().get(0);
                for (Payslip p : en.getValue()) {             // several slips in one month (weekly or fortnightly calendars) add up; a month's length is counted once
                    BigDecimal w = p.getStatutoryWage();      // basic + dearness allowance when statutory deductions are on
                    if (w == null) { w = BigDecimal.ZERO; for (Payslip.Line l : p.getLines()) if ("BASIC".equals(l.getSource())) w = w.add(l.getAmount()); }
                    wageByMonth.merge(p.getMonth(), w, BigDecimal::add); payableByMonth.merge(p.getMonth(), p.getPayableDays(), BigDecimal::add); dim.put(p.getMonth(), p.getDaysInMonth());
                }
                BigDecimal wage = wageByMonth.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add), payable = payableByMonth.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
                int workingDays = dim.values().stream().mapToInt(Integer::intValue).sum(), daysWorked = payable.setScale(0, RoundingMode.FLOOR).intValue();
                PayAssignment pa = latestAssignment(c.org(), en.getKey(), to.atEndOfMonth().toString());       // the full monthly rate in force, not a part-month payslip
                BigDecimal monthlyRate = pa != null ? pa.getMonthlyBasic() : wage.divide(BigDecimal.valueOf(Math.max(1, wageByMonth.size())), 12, RoundingMode.HALF_UP);
                BigDecimal base = wage; String capNote = "";
                if (capAbove && monthlyRate.compareTo(ceiling) > 0) { base = wage.multiply(ceiling).divide(monthlyRate, 12, RoundingMode.HALF_UP); capNote = " Wages counted as if the monthly wage were the ceiling " + ceiling.toPlainString() + "."; }
                StatutoryCalc.Bonus r = StatutoryCalc.bonus(capAbove ? monthlyRate.min(ceiling) : monthlyRate, base, daysWorked, workingDays, pct, rate, ceiling, d);
                boolean eligible = r.eligible(); String why = r.reason() + capNote; BigDecimal amount = r.amount();
                HrEmployee emp = mongo.findOne(Query.query(org(c.org()).and("_id").is(en.getKey())), HrEmployee.class);
                PaySettlement st = mongo.findOne(Query.query(org(c.org()).and("_id").is(c.org() + ":" + en.getKey())), PaySettlement.class);
                if (eligible && emp != null && emp.getExitDate() != null && YearMonth.parse(emp.getExitDate().substring(0, 7)).isBefore(target)) { eligible = false; amount = BigDecimal.ZERO.setScale(d); why = "Left on " + emp.getExitDate() + ", before the pay month. Pay any bonus through the final settlement."; }
                else if (eligible && st != null && "APPLIED".equals(st.getStatus()) && st.getBonusAmount() != null && st.getBonusAmount().signum() > 0) { eligible = false; amount = BigDecimal.ZERO.setScale(d); why = "Already received a bonus of " + st.getBonusAmount().toPlainString() + " in the final settlement."; }
                PayBonusRun.Line l = new PayBonusRun.Line(); l.setEmployeeId(en.getKey()); l.setEmployeeNumber(any.getEmployeeNumber()); l.setEmployeeName(any.getEmployeeName());
                l.setMonthlyWage(monthlyRate); l.setWageEarned(wage); l.setDaysWorked(daysWorked); l.setWorkingDays(workingDays);
                l.setEligible(eligible); l.setReason(why); l.setAmount(amount); run.getLines().add(l);
                if (eligible) total = total.add(amount);
            }
        } catch (StatutoryCalc.Missing ex) { throw HrException.conflict(ex.code(), ex.getMessage()); }
        run.setTotal(total);
        if (surplus != null && total.compareTo(surplus) > 0) throw HrException.conflict("BONUS_EXCEEDS_SURPLUS", "The bonus total " + total.toPlainString() + " is above the allocable surplus " + surplus.toPlainString() + ". Lower the percentage or check the surplus.");
        return run;
    }

    private Map<String, Object> bonusRunView(PayBonusRun r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId()); m.put("fromMonth", r.getFromMonth()); m.put("toMonth", r.getToMonth()); m.put("targetMonth", r.getTargetMonth()); m.put("percent", r.getPercent()); m.put("aboveCeiling", r.getAboveCeiling()); m.put("allocableSurplus", r.getAllocableSurplus()); m.put("surplusScheduleId", r.getSurplusScheduleId()); m.put("surplusSource", r.getSurplusScheduleId() != null ? "SIGNED_OFF_SCHEDULE" : (r.getAllocableSurplus() != null ? "TYPED_BY_USER" : "NOT_CHECKED"));
        m.put("status", r.getStatus() == null ? "PREVIEW" : r.getStatus()); m.put("currency", r.getCurrency()); m.put("total", r.getTotal()); m.put("rules", r.getRules()); m.put("createdBy", r.getCreatedBy()); m.put("createdAt", r.getCreatedAt()); m.put("voidedAt", r.getVoidedAt());
        List<Map<String, Object>> ls = new ArrayList<>();
        for (PayBonusRun.Line l : r.getLines()) {
            Map<String, Object> x = new LinkedHashMap<>(); x.put("employeeId", l.getEmployeeId()); x.put("employeeNumber", l.getEmployeeNumber()); x.put("employeeName", l.getEmployeeName()); x.put("monthlyWage", l.getMonthlyWage()); x.put("wageEarned", l.getWageEarned());
            x.put("daysWorked", l.getDaysWorked()); x.put("workingDays", l.getWorkingDays()); x.put("eligible", l.isEligible()); x.put("reason", l.getReason()); x.put("amount", l.getAmount()); x.put("adjustmentId", l.getAdjustmentId()); ls.add(x);
        }
        m.put("lines", ls);
        m.put("limits", "Wages are the basic and dearness allowance on approved payslips (the basic line when statutory deductions are off); the ceiling test uses the full monthly basic in force in the last month, not a part-month payslip. Whether someone above the ceiling is left out or counted as if their wage were the ceiling is your choice (aboveCeiling): the official text has to be checked before you rely on either. The percentage is chosen within the rule's range; the allocable surplus is typed in, not worked out. Nothing is paid until the target month's payroll is approved.");
        return m;
    }

    /** What the run would pay, per person, with the rules used. Saves nothing. */
    public Map<String, Object> bonusRunPreview(HrContext.Ctx c, Map<String, Object> b) { return bonusRunView(bonusRunDraft(c, b)); }

    /** Applies the run: one voidable bonus earning per eligible person in the target month. All or nothing: a person whose target month is closed stops the whole run. */
    public Map<String, Object> bonusRunApply(HrContext.Ctx c, Map<String, Object> b) {
        PayBonusRun run = bonusRunDraft(c, b);
        String key = c.org() + ":" + run.getFromMonth() + ":" + run.getToMonth();
        if (mongo.exists(Query.query(Criteria.where("activeKey").is(key)), PayBonusRun.class)) throw HrException.conflict("BONUS_RUN_EXISTS", "A bonus run for this period is already applied. Void it first to run it again.");
        List<PayBonusRun.Line> paid = new ArrayList<>();
        for (PayBonusRun.Line l : run.getLines()) if (l.isEligible() && l.getAmount().signum() > 0) paid.add(l);
        if (paid.isEmpty()) throw HrException.conflict("NOTHING_TO_PAY", "Nobody is eligible for a bonus with these settings.");
        for (PayBonusRun.Line l : paid) {        // check everything first so a closed month leaves nothing half-applied
            employee(c, l.getEmployeeId());
            requireInputOpen(c, run.getTargetMonth(), l.getEmployeeId());
        }
        run.setStatus("APPLIED"); run.setActiveKey(key); run.setCreatedBy(c.email()); run.setCreatedAt(Instant.now());
        try { mongo.insert(run); } catch (org.springframework.dao.DuplicateKeyException ex) { throw HrException.conflict("BONUS_RUN_EXISTS", "A bonus run for this period is already applied. Void it first to run it again."); }
        try {            // one claim per month: two runs can never pay the same month, even when two are applied at the same moment
            for (YearMonth m = YearMonth.parse(run.getFromMonth()); !m.isAfter(YearMonth.parse(run.getToMonth())); m = m.plusMonths(1))
                mongo.insert(new org.bson.Document("_id", c.org() + ":" + m).append("organizationId", c.org()).append("runId", run.getId()), "pay_bonus_claims");
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            mongo.remove(Query.query(Criteria.where("runId").is(run.getId())), "pay_bonus_claims"); mongo.remove(Query.query(Criteria.where("_id").is(run.getId())), PayBonusRun.class);
            throw HrException.conflict("BONUS_PERIOD_OVERLAPS", "Another applied bonus run already covers part of this period. Void it first, or choose a period that doesn't overlap.");
        }
        boolean waits = settings(c.org()).isRequireOneOffApproval();
        List<PayAdjustment> made = new ArrayList<>();
        try {
            for (PayBonusRun.Line l : paid) {
                PayAdjustment a = new PayAdjustment(); a.setOrganizationId(c.org()); a.setEmployeeId(l.getEmployeeId()); a.setMonth(run.getTargetMonth()); a.setKind("EARNING"); a.setName("Statutory bonus " + run.getFromMonth() + " to " + run.getToMonth());
                a.setCategory("BONUS"); a.setTaxable(true); a.setAmount(l.getAmount()); a.setArrearsKey("bonusrun:" + run.getId() + ":" + l.getEmployeeId()); a.setCreatedBy(c.email()); a.setCreatedAt(Instant.now());
                if (waits) a.setStatus("PENDING");
                mongo.insert(a); made.add(a); l.setAdjustmentId(a.getId());
            }
            mongo.save(run);
        } catch (RuntimeException ex) {          // undo what was made so the period can be run again
            for (PayAdjustment a : made) mongo.remove(Query.query(Criteria.where("_id").is(a.getId())), PayAdjustment.class);
            mongo.remove(Query.query(Criteria.where("runId").is(run.getId())), "pay_bonus_claims");
            mongo.remove(Query.query(Criteria.where("_id").is(run.getId())), PayBonusRun.class);
            throw ex;
        }
        return bonusRunView(run);
    }

    public List<Map<String, Object>> bonusRuns(HrContext.Ctx c) {
        requireAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayBonusRun r : mongo.find(Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "createdAt")), PayBonusRun.class)) out.add(bonusRunView(r));
        return out;
    }

    /** Takes the whole run back: every line it made is voided (the target month must still be open for each person) and the period is free again. */
    public Map<String, Object> bonusRunVoid(HrContext.Ctx c, String id) {
        requireAdmin(c);
        PayBonusRun r = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayBonusRun.class);
        if (r == null) throw HrException.notFound("bonus run");
        if (!"APPLIED".equals(r.getStatus())) throw HrException.conflict("NOT_APPLIED", "This run is not applied.");
        for (PayBonusRun.Line l : r.getLines()) if (l.getAdjustmentId() != null) requireInputOpen(c, r.getTargetMonth(), l.getEmployeeId());
        Instant now = Instant.now();
        mongo.updateMulti(Query.query(org(c.org()).and("arrearsKey").regex("^bonusrun:" + java.util.regex.Pattern.quote(id) + ":").and("voided").is(false)), new Update().set("voided", true).set("voidedBy", c.email()).set("voidedAt", now), PayAdjustment.class);
        mongo.remove(Query.query(Criteria.where("runId").is(id)), "pay_bonus_claims");
        PayBonusRun done = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").is("APPLIED")), new Update().set("status", "VOIDED").set("voidedBy", c.email()).set("voidedAt", now).unset("activeKey"), FindAndModifyOptions.options().returnNew(true), PayBonusRun.class);
        return bonusRunView(done != null ? done : r);
    }

    /** A gratuity estimate from a GRATUITY rule on file (daysPerYear, wageDivisor, maxAmount, minYears, fixedTermMinYears). Preview only. */
    public Map<String, Object> gratuityPreview(HrContext.Ctx c, Map<String, Object> b) {
        requireAdmin(c);
        YearMonth ym = month(b.get("month"), "month"); String cur = currency(c.org()); int d = AccMoney.digits(cur);
        String reason = String.valueOf(b.get("reason")).trim().toUpperCase(Locale.ROOT);
        if (!Set.of("RETIREMENT", "RESIGNATION", "SUPERANNUATION", "FIXED_TERM", "DEATH", "DISABLEMENT").contains(reason)) throw HrException.invalid("INVALID_REASON", "The reason is RETIREMENT, RESIGNATION, SUPERANNUATION, FIXED_TERM, DEATH or DISABLEMENT.");
        List<Map<String, Object>> used = new ArrayList<>();
        Map<String, String> rule = ruleParams(c.org(), "GRATUITY", "IN", ym, used);
        try {
            StatutoryCalc.Gratuity g = StatutoryCalc.gratuity(dec(b.get("lastMonthlyWage"), "lastMonthlyWage"), (int) dec(b.get("completedYears"), "completedYears").longValue(), (int) dec(b.get("extraMonths"), "extraMonths").longValue(), reason, rule, d);
            Map<String, Object> m = new LinkedHashMap<>(); m.put("eligible", g.eligible()); m.put("reason", g.reason()); m.put("years", g.years()); m.put("uncapped", g.uncapped()); m.put("amount", g.amount()); m.put("capped", g.capped()); m.put("currency", cur); m.put("rules", used);
            m.put("limits", "Estimate only. Use the statutory wage for the last month. It is not added to any settlement automatically and nothing is posted.");
            return m;
        } catch (StatutoryCalc.Missing ex) { throw HrException.conflict(ex.code(), ex.getMessage()); }
    }

    /** Statutory deductions and employer contributions for a month, with the rules each payslip used: the working paper behind provident fund, ESI, professional tax and TDS payments. */
    public Map<String, Object> statutoryReport(HrContext.Ctx c, String monthText) {
        requireAdmin(c);
        PayrollRun r = loadRun(c, monthText);
        Map<String, BigDecimal> emp = new TreeMap<>(), er = new TreeMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Payslip p : mongo.find(Query.query(org(c.org()).and("runId").is(r.getId())).with(Sort.by("employeeNumber")), Payslip.class)) {
            Map<String, Object> row = new LinkedHashMap<>(); row.put("employeeNumber", p.getEmployeeNumber()); row.put("employee", p.getEmployeeName()); row.put("statutoryWage", p.getStatutoryWage());
            for (Payslip.Line l : p.getLines()) if (l.getSource() != null && l.getSource().startsWith("STAT_")) { row.put(l.getSource().substring(5).toLowerCase(Locale.ROOT) + "Employee", l.getAmount()); add(emp, l.getSource().substring(5), l.getAmount()); }
            for (Payslip.Line l : p.getEmployerLines()) if (l.getSource() != null && l.getSource().startsWith("STAT_")) { row.put(l.getSource().substring(5).toLowerCase(Locale.ROOT) + "Employer", l.getAmount()); add(er, l.getSource().substring(5), l.getAmount()); }
            row.put("rulesUsed", p.getRulesUsed());
            rows.add(row);
        }
        Map<String, Object> m = new LinkedHashMap<>(); m.put("month", r.getMonth()); m.put("runStatus", r.getStatus()); m.put("employeeTotals", emp); m.put("employerTotals", er); m.put("rows", rows);
        m.put("limits", "A working paper, not a filing. No return, challan or payment file is produced, and nothing is sent to any authority or bank.");
        return m;
    }

    /** One employee's year of earnings and statutory deductions from approved runs. Labelled plainly as not Form 16, whose current format was not read from an official source. */
    public Map<String, Object> annualStatement(HrContext.Ctx c, String employeeId, String fyStartYear) {
        requireAdmin(c);
        HrEmployee e = employee(c, employeeId);
        int y; try { y = Integer.parseInt(fyStartYear.trim()); if (y < 2000 || y > 2100) throw new NumberFormatException(); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_YEAR", "Give the year the tax year starts in, e.g. 2026 for April 2026 to March 2027."); }
        String from = YearMonth.of(y, 4).toString(), to = YearMonth.of(y + 1, 3).toString();
        List<Payslip> all = mongo.find(Query.query(org(c.org()).and("employeeId").is(employeeId).and("month").gte(from).lte(to)).with(Sort.by("month")), Payslip.class);
        Set<String> runIds = new HashSet<>(); for (Payslip p : all) runIds.add(p.getRunId());
        Set<String> fin = new HashSet<>(); for (PayrollRun r : mongo.find(Query.query(Criteria.where("_id").in(runIds).and("status").in("APPROVED", "POSTED")), PayrollRun.class)) fin.add(r.getId());
        BigDecimal gross = BigDecimal.ZERO, taxableG = BigDecimal.ZERO, net = BigDecimal.ZERO; Map<String, BigDecimal> ded = new TreeMap<>(); List<Map<String, Object>> months = new ArrayList<>();
        for (Payslip p : all) {
            if (!fin.contains(p.getRunId())) continue;
            gross = gross.add(p.getGross()); net = net.add(p.getNet()); taxableG = taxableG.add(p.getTaxableGross() == null ? BigDecimal.ZERO : p.getTaxableGross());
            for (Payslip.Line l : p.getLines()) if (l.getSource() != null && l.getSource().startsWith("STAT_")) add(ded, l.getSource().substring(5), l.getAmount());
            months.add(Map.of("month", p.getMonth(), "gross", p.getGross(), "net", p.getNet()));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", "Annual salary and deduction statement (NOT a Form 16 or any statutory certificate)");
        m.put("employee", (e.getFirstName() + " " + e.getLastName()).trim()); m.put("employeeNumber", e.getEmployeeNumber()); m.put("from", from); m.put("to", to);
        m.put("gross", gross); m.put("taxableGross", taxableG); m.put("net", net); m.put("statutoryDeductions", ded); m.put("months", months);
        m.put("limits", "Built from approved payslips in this workspace only. It does not include salary from other employers, other income, or deductions the employee declared, and it carries no certificate or digital signature. Use the Income Tax Department's own Form 16 for filing.");
        return m;
    }


    // ───────────────────────── analytics ─────────────────────────
    private static BigDecimal add(Map<String, BigDecimal> m, String k, BigDecimal v) { m.merge(k, v, BigDecimal::add); return v; }

    /** Cost and headcount from approved and posted runs only, between two months (at most 24). Departments are each person's department now, not when they were paid. */
    public Map<String, Object> analytics(HrContext.Ctx c, String fromText, String toText) {
        requireAdmin(c);
        YearMonth to = toText == null || toText.isBlank() ? YearMonth.now() : month(toText, "to");
        YearMonth from = fromText == null || fromText.isBlank() ? to.minusMonths(5) : month(fromText, "from");
        if (from.isAfter(to)) throw HrException.invalid("INVALID_RANGE", "The first month must not be after the last.");
        if (from.plusMonths(24).compareTo(to) <= 0) throw HrException.invalid("INVALID_RANGE", "Choose at most 24 months.");
        List<PayrollRun> runs = mongo.find(Query.query(org(c.org()).and("status").in("APPROVED", "POSTED").and("month").gte(from.toString()).lte(to.toString())).with(Sort.by("month")), PayrollRun.class);
        List<Map<String, Object>> months = new ArrayList<>();
        Map<String, BigDecimal> deptGross = new TreeMap<>(), deptNet = new TreeMap<>(), comp = new TreeMap<>();
        Map<String, Set<String>> deptPeople = new HashMap<>();
        Map<String, String> deptNames = new HashMap<>();
        for (HrDepartment d : mongo.find(Query.query(org(c.org())), HrDepartment.class)) deptNames.put(d.getId(), d.getName());
        Map<String, String> empDept = new HashMap<>();
        for (HrEmployee e : mongo.find(Query.query(org(c.org())).limit(20000), HrEmployee.class)) empDept.put(e.getId(), e.getDepartmentId() == null ? "No department" : deptNames.getOrDefault(e.getDepartmentId(), "No department"));
        BigDecimal tg = BigDecimal.ZERO, td = BigDecimal.ZERO, tn = BigDecimal.ZERO;
        Map<String, List<PayrollRun>> byMonth = new LinkedHashMap<>();      // several calendars can pay in one month: a month is the sum of its runs, a person counted once
        for (PayrollRun r : runs) byMonth.computeIfAbsent(r.getMonth(), k -> new ArrayList<>()).add(r);
        for (Map.Entry<String, List<PayrollRun>> me : byMonth.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            BigDecimal rg = BigDecimal.ZERO, rd = BigDecimal.ZERO, rn = BigDecimal.ZERO, rl = BigDecimal.ZERO, empContrib = BigDecimal.ZERO;
            Set<String> paid = new HashSet<>(); boolean allPosted = true;
            BigDecimal ot = BigDecimal.ZERO, statEe = BigDecimal.ZERO, statEr = BigDecimal.ZERO, refund = BigDecimal.ZERO, recov = BigDecimal.ZERO;
            for (PayrollRun r : me.getValue()) {
                rg = rg.add(r.getTotalGross()); rd = rd.add(r.getTotalDeductions()); rn = rn.add(r.getTotalNet()); rl = rl.add(r.getTotalLoanRecovery());
                empContrib = empContrib.add(r.getTotalEmployerContrib() == null ? BigDecimal.ZERO : r.getTotalEmployerContrib());
                if (!"POSTED".equals(r.getStatus())) allPosted = false;
                for (Payslip p : mongo.find(Query.query(org(c.org()).and("runId").is(r.getId())), Payslip.class)) {
                    paid.add(p.getEmployeeId());
                    for (Payslip.Line l : p.getLines()) { if ("RECOVERY".equals(l.getSource())) recov = recov.add(l.getAmount()); else if ("DEDREFUND".equals(l.getSource())) refund = refund.add(l.getAmount()); if ("EARNING".equals(l.getKind()) && (Boolean.TRUE.equals(l.getOvertime()) || l.getOvertime() == null && "ONEOFF".equals(l.getSource()) && l.getName() != null && l.getName().startsWith("Overtime "))) ot = ot.add(l.getAmount()); if (l.getSource() != null && l.getSource().startsWith("STAT_")) statEe = statEe.add(l.getAmount());  }
                    for (Payslip.Line l : p.getEmployerLines()) if (l.getSource() != null && l.getSource().startsWith("STAT_")) statEr = statEr.add(l.getAmount());
                    String d = p.getDepartmentId() != null ? deptNames.getOrDefault(p.getDepartmentId(), "No department") : empDept.getOrDefault(p.getEmployeeId(), "No department");
                    add(deptGross, d, p.getGross()); add(deptNet, d, p.getNet()); deptPeople.computeIfAbsent(d, k -> new HashSet<>()).add(p.getEmployeeId());
                    for (Payslip.Line l : p.getLines()) add(comp, l.getKind() + ":" + l.getName(), l.getAmount());
                }
            }
            int headcount = paid.size();
            m.put("month", me.getKey()); m.put("status", allPosted ? "POSTED" : "APPROVED"); m.put("headcount", headcount); m.put("gross", rg); m.put("deductions", rd); m.put("net", rn); m.put("loanRecovery", rl); m.put("runs", me.getValue().size());
            String first = YearMonth.parse(me.getKey()).atDay(1).toString(), last = YearMonth.parse(me.getKey()).atEndOfMonth().toString();
            long joiners = mongo.count(Query.query(org(c.org()).and("joinDate").gte(first).lte(last)), HrEmployee.class), leavers = mongo.count(Query.query(org(c.org()).and("exitDate").gte(first).lte(last)), HrEmployee.class);
            m.put("joiners", joiners); m.put("leavers", leavers);
            m.put("attritionPercent", headcount > 0 ? BigDecimal.valueOf(leavers).multiply(HUNDRED).divide(BigDecimal.valueOf(headcount), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO);
            m.put("overtime", ot); m.put("statutoryEmployee", statEe); m.put("statutoryEmployer", statEr); m.put("employerContributions", empContrib); m.put("payrollExpense", rg.subtract(refund).add(empContrib).subtract(recov));
            if (!months.isEmpty()) { Map<String, Object> prev = months.get(months.size() - 1); m.put("grossChange", rg.subtract((BigDecimal) prev.get("gross"))); m.put("headcountChange", headcount - (Integer) prev.get("headcount")); }
            months.add(m); tg = tg.add(rg); td = td.add(rd); tn = tn.add(rn);
        }
        List<Map<String, Object>> depts = new ArrayList<>();
        for (String d : deptGross.keySet()) { Map<String, Object> x = new LinkedHashMap<>(); x.put("department", d); x.put("people", deptPeople.get(d).size()); x.put("gross", deptGross.get(d)); x.put("net", deptNet.get(d)); depts.add(x); }
        List<Map<String, Object>> comps = new ArrayList<>();
        for (Map.Entry<String, BigDecimal> en : comp.entrySet()) { Map<String, Object> x = new LinkedHashMap<>(); int i = en.getKey().indexOf(':'); x.put("kind", en.getKey().substring(0, i)); x.put("name", en.getKey().substring(i + 1)); x.put("total", en.getValue()); comps.add(x); }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", from.toString()); out.put("to", to.toString()); out.put("currency", settings(c.org()).getCurrency());
        out.put("months", months); out.put("departments", depts); out.put("components", comps);
        out.put("variance", variance(c.org(), runs.stream().filter(r -> r.getCalendarId() == null).toList()));
        out.put("notes", "Joiners and leavers are by joining and exit date in the month. Attrition is leavers over the headcount paid that month. Overtime is the earning lines named Overtime. Department is the person's department when the payslip was worked out (older payslips use the current one).");
        out.put("totalGross", tg); out.put("totalDeductions", td); out.put("totalNet", tn);
        return out;
    }

    /** Biggest changes in net pay between the last two months of the range, per person. */
    private List<Map<String, Object>> variance(String org, List<PayrollRun> runs) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (runs.size() < 2) return out;
        PayrollRun now = runs.get(runs.size() - 1), was = runs.get(runs.size() - 2);
        Map<String, Payslip> before = new HashMap<>();
        for (Payslip p : mongo.find(Query.query(org(org).and("runId").is(was.getId())), Payslip.class)) before.put(p.getEmployeeId(), p);
        for (Payslip p : mongo.find(Query.query(org(org).and("runId").is(now.getId())), Payslip.class)) {
            Payslip b = before.remove(p.getEmployeeId());
            BigDecimal prev = b == null ? BigDecimal.ZERO : b.getNet();
            BigDecimal ch = p.getNet().subtract(prev);
            if (ch.signum() != 0) out.add(varianceRow(p.getEmployeeNumber(), p.getEmployeeName(), prev, p.getNet(), ch, b == null ? "NEW_IN_MONTH" : "CHANGED"));
        }
        for (Payslip b : before.values()) out.add(varianceRow(b.getEmployeeNumber(), b.getEmployeeName(), b.getNet(), BigDecimal.ZERO, b.getNet().negate(), "NOT_PAID_THIS_MONTH"));
        out.sort((x, y) -> ((BigDecimal) y.get("change")).abs().compareTo(((BigDecimal) x.get("change")).abs()));
        return out.size() > 20 ? new ArrayList<>(out.subList(0, 20)) : out;
    }

    private static Map<String, Object> varianceRow(String no, String name, BigDecimal prev, BigDecimal now, BigDecimal change, String why) {
        Map<String, Object> x = new LinkedHashMap<>(); x.put("employeeNumber", no); x.put("employee", name); x.put("previousNet", prev); x.put("net", now); x.put("change", change); x.put("reason", why); return x;
    }

    /** The monthly table as a CSV, for payroll administrators. Names starting like a formula are neutralised. */
    public BankFile analyticsCsv(HrContext.Ctx c, String from, String to) {
        Map<String, Object> a = analytics(c, from, to);
        StringBuilder sb = new StringBuilder("month,status,headcount,gross,deductions,net,loan_recovery,joiners,leavers,attrition_percent,overtime,statutory_employee,statutory_employer,employer_cost\r\n");
        for (Object o : (List<?>) a.get("months")) {
            Map<?, ?> m = (Map<?, ?>) o;
            sb.append(java.util.stream.Stream.of("month", "status", "headcount", "gross", "deductions", "net", "loanRecovery", "joiners", "leavers", "attritionPercent", "overtime", "statutoryEmployee", "statutoryEmployer", "employerContributions", "payrollExpense").map(k -> csv(String.valueOf(m.get(k)), ',', false)).collect(java.util.stream.Collectors.joining(","))).append("\r\n");
        }
        return new BankFile("payroll-analytics-" + a.get("from") + "-to-" + a.get("to") + ".csv", sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    // ───────────────────────── full and final settlement ─────────────────────────
    PayAssignment latestAssignment(String org, String employeeId, String uptoDate) {
        return mongo.findOne(Query.query(org(org).and("employeeId").is(employeeId).and("effectiveFrom").lte(uptoDate)).with(Sort.by(Sort.Direction.DESC, "effectiveFrom")).limit(1), PayAssignment.class);
    }

    private BigDecimal outstandingLoans(String org, String employeeId) {
        BigDecimal sum = BigDecimal.ZERO;
        for (PayLoanInstalment i : mongo.find(Query.query(org(org).and("employeeId").is(employeeId).and("status").is("PENDING")), PayLoanInstalment.class)) sum = sum.add(i.getPrincipalPart() != null ? i.getPrincipalPart() : i.getAmount());
        return sum;
    }

    private BigDecimal dayRate(PayAssignment a, YearMonth exitMonth, String cur) {
        return a.getMonthlyBasic().divide(BigDecimal.valueOf(exitMonth.lengthOfMonth()), cur.length() + 10, RoundingMode.HALF_UP);
    }

    public Map<String, Object> settlementPreview(HrContext.Ctx c, String employeeId) {
        requireAdmin(c);
        String cur = currency(c.org());
        HrEmployee e = employee(c, employeeId);
        if (!"TERMINATED".equals(e.getStatus()) || e.getExitDate() == null) throw HrException.conflict("NOT_LEFT", "Settlement is only for someone whose exit has been recorded.");
        YearMonth exit = YearMonth.parse(e.getExitDate().substring(0, 7));
        PayAssignment a = latestAssignment(c.org(), employeeId, e.getExitDate());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("employeeId", employeeId); m.put("exitDate", e.getExitDate()); m.put("currency", cur);
        PaySettlement done = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + employeeId)), PaySettlement.class);
        m.put("settled", done != null && "APPLIED".equals(done.getStatus())); m.put("targetMonth", done == null ? null : done.getTargetMonth());
        m.put("hasPay", a != null);
        m.put("dailyRate", a == null ? null : round(dayRate(a, exit, cur), cur));
        m.put("rateBasis", a == null ? null : "monthly basic " + a.getMonthlyBasic().toPlainString() + " divided by the " + exit.lengthOfMonth() + " days of " + exit);
        List<String> unpaid = new ArrayList<>();
        for (YearMonth ym = YearMonth.parse(e.getJoinDate().substring(0, 7)); !ym.isAfter(exit); ym = ym.plusMonths(1)) {
            boolean approved = monthClosed(c.org(), employeeId, ym);
            if (!approved && (a != null && a.getEffectiveFrom().compareTo(ym.atEndOfMonth().toString()) <= 0)) unpaid.add(ym.toString());
        }
        m.put("monthsNotYetApproved", unpaid);
        long openTasks = 0, lists = 0;
        for (com.prowosma.backend.hr.model.HrChecklist cl : mongo.find(Query.query(org(c.org()).and("employeeId").is(employeeId).and("kind").is("OFFBOARDING").and("cancelled").is(false)), com.prowosma.backend.hr.model.HrChecklist.class)) {
            lists++; openTasks += mongo.count(Query.query(org(c.org()).and("checklistId").is(cl.getId()).and("done").is(false)), com.prowosma.backend.hr.model.HrChecklistTask.class);
        }
        m.put("offboardingChecklists", lists); m.put("openOffboardingTasks", openTasks);
        m.put("unreturnedAssets", mongo.count(Query.query(org(c.org()).and("holderEmployeeId").is(employeeId).and("status").is("ISSUED")), com.prowosma.backend.hr.model.HrAsset.class));
        m.put("loanOutstanding", outstandingLoans(c.org(), employeeId));
        if (done != null) { m.put("noticePayDays", done.getNoticePayDays()); m.put("noticeRecoveryDays", done.getNoticeRecoveryDays()); m.put("noticeAmount", done.getNoticeAmount()); m.put("bonus", done.getBonusAmount()); m.put("gratuity", done.getGratuityAmount()); }
        m.put("paidLeave", leave.paidBalances(c.org(), employeeId, exit.getYear()));
        m.put("contractNoticeDays", contractNoticeDays(c.org(), employeeId, e.getExitDate()));
        m.put("approvalRequired", settings(c.org()).isRequireSettlementApproval());
        m.put("acknowledgedAt", done == null ? null : done.getAcknowledgedAt()); m.put("acknowledgedBy", done == null ? null : done.getAcknowledgedBy()); m.put("acknowledgedByEmployee", done != null && done.isAcknowledgedByEmployee());
        m.put("acknowledgementOn", settings(c.org()).isSettlementAcknowledgement());
        m.put("waitingForApproval", done != null && mongo.exists(Query.query(org(c.org()).and("employeeId").is(employeeId).and("arrearsKey").is("settlement:" + employeeId).and("voided").is(false).and("status").is("PENDING")), PayAdjustment.class));
        return m;
    }

    /**
     * Adds the settlement to one payroll month as one-offs: paid-out leave (days x daily rate) and the outstanding balance of loans and advances. Done once per person.
     * Salary up to the exit date is paid by the normal run for the exit month, not here.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> settle(HrContext.Ctx c, String employeeId, Map<String, Object> b) { return settle(c, employeeId, b, false); }

    /** The same working as {@link #settle} with nothing written: every line, its tax treatment and the net, so a person can check it before it is applied. */
    public Map<String, Object> settlementDryRun(HrContext.Ctx c, String employeeId, Map<String, Object> b) { return settle(c, employeeId, b, true); }

    @SuppressWarnings("unchecked")
    private Map<String, Object> settle(HrContext.Ctx c, String employeeId, Map<String, Object> b, boolean dry) {
        requireAdmin(c);
        String cur = currency(c.org());
        HrEmployee e = employee(c, employeeId);
        if (!"TERMINATED".equals(e.getStatus()) || e.getExitDate() == null) throw HrException.conflict("NOT_LEFT", "Settlement is only for someone whose exit has been recorded.");
        YearMonth exit = YearMonth.parse(e.getExitDate().substring(0, 7)), target = month(b.get("targetMonth"), "targetMonth");
        if (target.isBefore(exit)) throw HrException.invalid("INVALID_MONTH", "The settlement can't be paid before the month the person left.");
        if (target.isAfter(YearMonth.now())) throw HrException.invalid("FUTURE_MONTH", "That month hasn't started.");
        requireOpenMonth(c, target.toString(), employeeId);
        PayAssignment pa = latestAssignment(c.org(), employeeId, e.getExitDate());
        if (pa == null) throw HrException.conflict("NO_PAY_ASSIGNMENT", "This person has no pay set up, so nothing can be worked out.");
        List<PaySettlement.Encashment> enc = new ArrayList<>();
        BigDecimal encTotal = BigDecimal.ZERO;
        BigDecimal rate = dayRate(pa, exit, cur);
        if (b.get("encashments") instanceof List<?> raw) {
            Set<String> seen = new HashSet<>();
            for (Object o : raw) {
                if (!(o instanceof Map<?, ?> m)) throw HrException.invalid("INVALID_ENCASHMENT", "Each entry needs a leave type and days.");
                String typeId = String.valueOf(m.get("typeId"));
                if (!seen.add(typeId)) throw HrException.invalid("INVALID_ENCASHMENT", "A leave type can be paid out only once.");
                BigDecimal days;
                try { days = new BigDecimal(String.valueOf(m.get("days")).trim()); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_DAYS", "Days must be a number."); }
                if (days.signum() <= 0 || days.multiply(BigDecimal.valueOf(2)).stripTrailingZeros().scale() > 0 || days.compareTo(BigDecimal.valueOf(366)) > 0) throw HrException.invalid("INVALID_DAYS", "Days must be more than zero, in whole or half days.");
                PaySettlement.Encashment en = new PaySettlement.Encashment(); en.setTypeId(typeId); en.setHalves(days.multiply(BigDecimal.valueOf(2)).longValueExact()); en.setYear(exit.getYear());
                HrLeaveType lt = mongo.findOne(Query.query(org(c.org()).and("_id").is(typeId)), HrLeaveType.class);
                if (lt == null) throw HrException.invalid("TYPE_NOT_FOUND", "That leave type doesn't exist.");
                en.setType(lt.getName());
                enc.add(en); encTotal = encTotal.add(round(rate.multiply(days), cur));
            }
        }
        BigDecimal loans = outstandingLoans(c.org(), employeeId);
        BigDecimal payDays = settlementDays(b.get("noticePayDays"), "noticePayDays"), recoverDays = settlementDays(b.get("noticeRecoveryDays"), "noticeRecoveryDays");
        Integer contractNotice = contractNoticeDays(c.org(), employeeId, e.getExitDate());
        String fromContract = b.get("noticeFromContract") == null ? "" : String.valueOf(b.get("noticeFromContract")).trim().toUpperCase(Locale.ROOT);
        BigDecimal servedDays = b.get("noticeGivenOn") == null || String.valueOf(b.get("noticeGivenOn")).isBlank() ? null : BigDecimal.valueOf(java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(String.valueOf(b.get("noticeGivenOn")).trim()), LocalDate.parse(e.getExitDate()))).max(BigDecimal.ZERO);
        if (!fromContract.isEmpty()) {
            if (!fromContract.equals("PAY") && !fromContract.equals("RECOVER")) throw HrException.invalid("INVALID_NOTICE", "noticeFromContract is PAY (the company ends the notice early and pays for the days not served) or RECOVER (the person leaves without serving it).");
            if (contractNotice == null) throw HrException.conflict("NO_CONTRACT_NOTICE", "This person has no active contract with a notice period, so the days can't be read from it. Type the days instead.");
            if (servedDays == null) throw HrException.invalid("NOTICE_DATE_MISSING", "Give noticeGivenOn (the day notice was given, yyyy-mm-dd) so the days served can be worked out.");
            BigDecimal short_ = BigDecimal.valueOf(contractNotice).subtract(servedDays).max(BigDecimal.ZERO);
            if (payDays.signum() > 0 || recoverDays.signum() > 0) throw HrException.invalid("INVALID_NOTICE", "Either type the notice days or read them from the contract, not both.");
            if (fromContract.equals("PAY")) payDays = short_; else recoverDays = short_;
        } else if (contractNotice != null && (payDays.compareTo(BigDecimal.valueOf(contractNotice)) > 0 || recoverDays.compareTo(BigDecimal.valueOf(contractNotice)) > 0)) throw HrException.conflict("NOTICE_EXCEEDS_CONTRACT", "That is more than the " + contractNotice + " days of notice in the contract.");
        if (payDays.signum() > 0 && recoverDays.signum() > 0) throw HrException.invalid("INVALID_NOTICE", "Notice is either paid in lieu or recovered, not both.");
        BigDecimal noticeAmount = round(rate.multiply(payDays.signum() > 0 ? payDays : recoverDays), cur);
        BigDecimal bonus = BigDecimal.ZERO; boolean bonusTaxable = true;
        if (b.get("bonus") != null && !String.valueOf(b.get("bonus")).isBlank()) bonus = money(b.get("bonus"), "The bonus", cur, false);
        if (b.get("bonusTaxable") != null) { String t = String.valueOf(b.get("bonusTaxable")).trim(); if (!t.equalsIgnoreCase("true") && !t.equalsIgnoreCase("false")) throw HrException.invalid("INVALID_TAXABLE", "Taxable is true or false."); bonusTaxable = Boolean.parseBoolean(t); }
        BigDecimal gratuity = BigDecimal.ZERO; boolean gratuityTaxable = true; String gratuityNote = null, gratuityWageNote = null;
        if (b.get("gratuity") != null && !(b.get("gratuity") instanceof Map)) throw HrException.invalid("INVALID_GRATUITY", "Gratuity is an object with a reason.");
        if (b.get("gratuity") instanceof Map<?, ?> gm) {          // gratuity from the GRATUITY rule on file; service comes from the join and exit dates
            String reason = String.valueOf(gm.get("reason")).trim().toUpperCase(Locale.ROOT);
            if (!Set.of("RETIREMENT", "RESIGNATION", "SUPERANNUATION", "FIXED_TERM", "DEATH", "DISABLEMENT").contains(reason)) throw HrException.invalid("INVALID_REASON", "The gratuity reason is RETIREMENT, RESIGNATION, SUPERANNUATION, FIXED_TERM, DEATH or DISABLEMENT.");
            if (gm.get("taxable") != null) throw HrException.invalid("TAX_FROM_RULE", "Whether gratuity is taxed is not a choice: it follows the GRATUITY_EXEMPTION rule on file (added with its official source and sign-off). Leave \"taxable\" out.");
            if (gm.get("lastMonthlyWage") != null && !String.valueOf(gm.get("lastMonthlyWage")).isBlank()) throw HrException.invalid("WAGE_FROM_RECORDS", "The wage is worked out from the person's pay set-up (basic plus the components classed as dearness allowance). To change it, correct their pay assignment.");
            BigDecimal wage = qualifyingWage(c.org(), pa); gratuityWageNote = "basic " + pa.getMonthlyBasic().toPlainString() + " plus dearness-allowance components, " + wage.toPlainString() + " a month";
            java.time.Period svc = java.time.Period.between(LocalDate.parse(e.getJoinDate()), LocalDate.parse(e.getExitDate()).plusDays(1));
            List<Map<String, Object>> used = new ArrayList<>();
            Map<String, String> grule = ruleParams(c.org(), "GRATUITY", "IN", exit, used);
            try {
                StatutoryCalc.Gratuity g = StatutoryCalc.gratuity(wage, svc.getYears(), svc.getMonths(), reason, grule, AccMoney.digits(cur));
                if (!g.eligible()) throw HrException.conflict("GRATUITY_NOT_DUE", g.reason());
                gratuity = g.amount(); gratuityNote = svc.getYears() + " years " + svc.getMonths() + " months, last monthly wage " + wage.toPlainString() + " (" + gratuityWageNote + ")" + (g.capped() ? ", capped" : "");
            } catch (StatutoryCalc.Missing ex) { throw HrException.conflict(ex.code(), ex.getMessage()); }
        }
        if (enc.isEmpty() && loans.signum() == 0 && noticeAmount.signum() == 0 && bonus.signum() == 0 && gratuity.signum() == 0) throw HrException.conflict("NOTHING_TO_SETTLE", "There is no leave to pay out, no notice pay or recovery, no bonus, no gratuity and no loan balance to recover.");
        PaySettings ps = settings(c.org());
        boolean waits = ps.isRequireOneOffApproval(), waitsAll = ps.isRequireSettlementApproval();      // the amounts an administrator chooses wait for a second person, like any other one-off; with settlement approval on, every line does
        boolean taxOn = ps.isTdsOn();
        // tax treatment comes from dated rules, never from a choice made here
        BigDecimal[] gSplit = gratuity.signum() > 0 ? exemptSplit(c.org(), "GRATUITY_EXEMPTION", target, gratuity, taxOn, employeeId) : new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO};
        BigDecimal[] eSplit = encTotal.signum() > 0 ? exemptSplit(c.org(), "LEAVE_ENCASHMENT_EXEMPTION", target, encTotal, taxOn, employeeId) : new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO};
        List<PayAdjustment> lines = new ArrayList<>();
        BigDecimal exemptLeft = eSplit[1];
        for (PaySettlement.Encashment en : enc) {
            BigDecimal days = BigDecimal.valueOf(en.getHalves()).divide(BigDecimal.valueOf(2));
            BigDecimal amt = round(rate.multiply(days), cur), ex = exemptLeft.min(amt); exemptLeft = exemptLeft.subtract(ex);
            String note = days.stripTrailingZeros().toPlainString() + " days at " + round(rate, cur).toPlainString() + " a day";
            if (amt.subtract(ex).signum() > 0) lines.add(settlementLine(c, employeeId, target, "EARNING", "Leave pay-out: " + en.getType(), amt.subtract(ex), note, true, waitsAll));
            if (ex.signum() > 0) lines.add(settlementLine(c, employeeId, target, "EARNING", "Leave pay-out: " + en.getType() + (amt.subtract(ex).signum() > 0 ? " (exempt part)" : ""), ex, note + ", not taxed under the LEAVE_ENCASHMENT_EXEMPTION rule", false, waitsAll));
        }
        if (noticeAmount.signum() > 0) {
            boolean pay = payDays.signum() > 0; BigDecimal days = pay ? payDays : recoverDays;
            PayAdjustment a = settlementLine(c, employeeId, target, pay ? "EARNING" : "DEDUCTION", pay ? "Notice pay in lieu" : "Notice period recovery", noticeAmount, days.stripTrailingZeros().toPlainString() + " days at " + round(rate, cur).toPlainString() + " a day" + (contractNotice == null ? "" : "; contract notice " + contractNotice + " days"), true, waits || waitsAll);
            a.setSalaryRecovery(!pay); lines.add(a);
        }
        if (bonus.signum() > 0) { PayAdjustment a = settlementLine(c, employeeId, target, "EARNING", "Bonus at exit", bonus, null, bonusTaxable, waits || waitsAll); a.setCategory("BONUS"); lines.add(a); }
        if (gratuity.signum() > 0) {
            if (gSplit[0].signum() > 0) { PayAdjustment a = settlementLine(c, employeeId, target, "EARNING", "Gratuity", gSplit[0], gratuityNote, true, waits || waitsAll); a.setCategory("OTHER"); lines.add(a); }
            if (gSplit[1].signum() > 0) { PayAdjustment a = settlementLine(c, employeeId, target, "EARNING", gSplit[0].signum() > 0 ? "Gratuity (exempt part)" : "Gratuity", gSplit[1], gratuityNote + ", not taxed under the GRATUITY_EXEMPTION rule", false, waits || waitsAll); a.setCategory("OTHER"); lines.add(a); }
        }
        if (loans.signum() > 0) { PayAdjustment a = settlementLine(c, employeeId, target, "DEDUCTION", SETTLEMENT_LOAN_LINE, loans, null, true, waitsAll); a.setLoanRecovery(true); lines.add(a); }
        BigDecimal earnTotal = BigDecimal.ZERO, dedTotal = BigDecimal.ZERO;
        List<Map<String, Object>> items = new ArrayList<>();
        for (PayAdjustment a : lines) {
            Map<String, Object> im = new LinkedHashMap<>(); im.put("name", a.getName()); im.put("kind", a.getKind()); im.put("amount", a.getAmount()); im.put("taxable", a.isTaxable()); im.put("basis", a.getNote()); items.add(im);
            if ("EARNING".equals(a.getKind())) earnTotal = earnTotal.add(a.getAmount()); else dedTotal = dedTotal.add(a.getAmount());
        }
        if (dry) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("dryRun", true); out.put("employeeId", employeeId); out.put("targetMonth", target.toString()); out.put("currency", cur); out.put("items", items); out.put("totalEarnings", earnTotal); out.put("totalDeductions", dedTotal); out.put("net", earnTotal.subtract(dedTotal));
            out.put("contractNoticeDays", contractNotice); out.put("noticeDaysServed", servedDays); out.put("dayRate", round(rate, cur));
            boolean risk = earnTotal.subtract(dedTotal).signum() < 0 && !target.equals(exit);
            out.put("negativeNetRisk", risk);
            out.put("warnings", risk ? List.of("These lines add up to a negative amount and " + target + " is not the month the person left, so there is no salary in that month to absorb it. Payroll would refuse to calculate that month (NEGATIVE_NET). Pay the settlement with the exit month, or lower the recovery.") : List.of());
            out.put("taxNote", taxOn ? "Tax treatment follows the dated exemption rules on file." : "Income tax is not switched on, so no tax is worked out on these lines.");
            out.put("approvalNote", waitsAll ? "Settlement approval is on: every line waits for a second payroll administrator." : null);
            return out;
        }
        PaySettlement s = new PaySettlement(); s.setId(c.org() + ":" + employeeId); s.setOrganizationId(c.org()); s.setEmployeeId(employeeId); s.setTargetMonth(target.toString());
        s.setEncashments(enc); s.setEncashmentAmount(encTotal); s.setLoanRecovered(loans); s.setNoticePayDays(payDays); s.setNoticeRecoveryDays(recoverDays); s.setNoticeAmount(noticeAmount); s.setBonusAmount(bonus); s.setBonusTaxable(bonusTaxable); s.setGratuityAmount(gratuity); s.setGratuityTaxable(gSplit[0].signum() > 0); s.setCreatedBy(c.email()); s.setCreatedAt(Instant.now());
        try { mongo.insert(s); } catch (DuplicateKeyException dup) { throw HrException.conflict("ALREADY_SETTLED", "This person's settlement has already been done."); }
        List<PaySettlement.Encashment> doneEnc = new ArrayList<>();
        try {
            for (PaySettlement.Encashment en : enc) { leave.encash(c.org(), employeeId, en.getTypeId(), en.getYear(), en.getHalves(), c.email()); doneEnc.add(en); }
            for (PayAdjustment a : lines) mongo.insert(a);
            if (loans.signum() > 0) {
                mongo.updateMulti(Query.query(org(c.org()).and("employeeId").is(employeeId).and("status").is("PENDING")), new Update().set("status", "CANCELLED").set("settlementId", s.getId()).set("changedAt", Instant.now()), PayLoanInstalment.class);
                mongo.updateMulti(Query.query(org(c.org()).and("employeeId").is(employeeId).and("status").is("ACTIVE")), new Update().set("status", "CLOSED").set("closedBySettlementId", s.getId()), PayLoan.class);
            }
            mongo.updateFirst(Query.query(Criteria.where("_id").is(s.getId())), new Update().set("status", "APPLIED"), PaySettlement.class);
        } catch (RuntimeException ex) {
            mongo.remove(Query.query(org(c.org()).and("employeeId").is(employeeId).and("arrearsKey").is("settlement:" + employeeId)), PayAdjustment.class);
            for (PaySettlement.Encashment en : doneEnc) leave.unEncash(c.org(), employeeId, en.getTypeId(), en.getYear(), en.getHalves());
            restoreSettlementLoans(c.org(), employeeId, s.getId());
            mongo.remove(Query.query(Criteria.where("_id").is(s.getId())), PaySettlement.class);
            throw ex;
        }
        Map<String, Object> out = settlementPreview(c, employeeId);
        out.put("applied", true); out.put("encashmentAmount", encTotal); out.put("loanRecovered", loans); out.put("noticeAmount", noticeAmount); out.put("bonus", bonus); out.put("gratuity", gratuity);
        return out;
    }

    static final String STATEMENT_WORDING = "This statement records the final settlement components, applicable deductions and net amount payable, subject to verified records and applicable law.";

    private PayAdjustment settlementLine(HrContext.Ctx c, String employeeId, YearMonth target, String kind, String name, BigDecimal amount, String note, boolean taxable, boolean pending) {
        PayAdjustment a = new PayAdjustment(); a.setOrganizationId(c.org()); a.setEmployeeId(employeeId); a.setMonth(target.toString()); a.setKind(kind); a.setName(name); a.setAmount(amount); a.setNote(note); a.setTaxable(taxable);
        a.setArrearsKey("settlement:" + employeeId); a.setCreatedBy(c.email()); a.setCreatedAt(Instant.now()); if (pending) a.setStatus("PENDING");
        return a;
    }

    /** Basic pay plus the components the company classed as dearness allowance (fixed amounts, or a percentage of basic), from the person's latest pay set-up. */
    private BigDecimal qualifyingWage(String org, PayAssignment pa) {
        BigDecimal w = pa.getMonthlyBasic();
        for (PayAssignment.Item it : pa.getItems()) {
            PayComponent pc = mongo.findOne(Query.query(org(org).and("_id").is(it.getComponentId())), PayComponent.class);
            if (pc == null || !"BASIC_DA".equals(pc.getWageClass()) || !"EARNING".equals(pc.getKind())) continue;
            if ("PERCENT_OF_BASIC".equals(pc.getCalc())) w = w.add(pa.getMonthlyBasic().multiply(pc.getPercent() == null ? BigDecimal.ZERO : pc.getPercent()).divide(BigDecimal.valueOf(100), 12, RoundingMode.HALF_UP));
            else if (it.getAmount() != null) w = w.add(it.getAmount());
        }
        return w.setScale(AccMoney.digits(currency(org)), RoundingMode.HALF_UP);
    }

    /**
     * {taxable, exempt} for an amount under a dated exemption rule. The exempt part is the LEAST of the limits the rule states: the amount itself, exemptCap, exemptSharePct of the amount, and
     * (when salaryMonths is given) that many months of the person's average basic+DA over the last averageMonths (default 1) approved payslips. A limit the rule doesn't state isn't applied.
     * With income tax on and no rule it refuses; with it off, nothing is exempted because no tax is worked out.
     */
    private BigDecimal[] exemptSplit(String org, String kind, YearMonth month, BigDecimal amount, boolean taxOn, String employeeId) {
        if (!taxOn) return new BigDecimal[]{amount, BigDecimal.ZERO};
        PayStatutoryRule r = stat.ruleFor(org, kind, "IN", month);
        Map<String, String> p = r.getParameters();
        BigDecimal cap = StatutoryCalc.p(p, "exemptCap"), share = p.get("exemptSharePct") == null ? BigDecimal.valueOf(100) : new BigDecimal(p.get("exemptSharePct"));
        BigDecimal exempt = amount.multiply(share).divide(BigDecimal.valueOf(100), 12, RoundingMode.HALF_UP).min(cap).min(amount).max(BigDecimal.ZERO);
        if (p.get("salaryMonths") != null) {
            int n = p.get("averageMonths") == null ? 1 : new BigDecimal(p.get("averageMonths")).intValue();
            // the average is over full months only (a part-month payslip would drag it down), of the basic plus dearness allowance in force in each month
            List<BigDecimal> wages = new ArrayList<>();
            for (PayrollRun run : mongo.find(Query.query(org(org).and("month").lte(month.toString()).and("status").in("APPROVED", "POSTED")).with(Sort.by(Sort.Direction.DESC, "month")).limit(Math.max(1, n) * 4), PayrollRun.class)) {
                Payslip sl = mongo.findOne(Query.query(org(org).and("runId").is(run.getId()).and("employeeId").is(employeeId)), Payslip.class);
                if (sl == null || sl.getPayableDays() == null || sl.getPayableDays().compareTo(BigDecimal.valueOf(sl.getDaysInMonth())) < 0) continue;
                PayAssignment pa = latestAssignment(org, employeeId, YearMonth.parse(run.getMonth()).atEndOfMonth().toString());
                if (pa != null) wages.add(qualifyingWage(org, pa));
                if (wages.size() >= n) break;
            }
            if (wages.size() < n) throw HrException.conflict("WAGE_HISTORY_MISSING", "The " + kind + " rule limits the exemption to " + p.get("salaryMonths") + " months of average pay over the last " + n + " full approved months, but only " + wages.size() + " exist for this person.");
            BigDecimal sum = BigDecimal.ZERO; for (BigDecimal w : wages) sum = sum.add(w);
            exempt = exempt.min(sum.divide(BigDecimal.valueOf(wages.size()), 12, RoundingMode.HALF_UP).multiply(new BigDecimal(p.get("salaryMonths"))));
        }
        exempt = exempt.setScale(amount.scale(), RoundingMode.HALF_UP);
        return new BigDecimal[]{amount.subtract(exempt), exempt};
    }

    private Integer contractNoticeDays(String org, String employeeId, String exitDate) {
        com.prowosma.backend.hr.model.HrContract k = mongo.findOne(Query.query(org(org).and("employeeId").is(employeeId).and("status").is("ACTIVE").and("startDate").lte(exitDate)).with(Sort.by(Sort.Direction.DESC, "startDate")).limit(1), com.prowosma.backend.hr.model.HrContract.class);
        return k == null || k.getNoticeDays() <= 0 ? null : k.getNoticeDays();
    }

    /** A second payroll administrator approves every waiting line of a settlement at once. The person who made it can't. */
    public Map<String, Object> approveSettlement(HrContext.Ctx c, String employeeId) {
        requireAdmin(c);
        PaySettlement s = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + employeeId)), PaySettlement.class);
        if (s == null || !"APPLIED".equals(s.getStatus())) throw HrException.conflict("NOT_SETTLED", "There is no applied settlement for this person.");
        if (s.getCreatedBy().equalsIgnoreCase(c.email())) throw HrException.forbidden("Someone other than the person who made the settlement must approve it.");
        if (employeeId.equals(c.employeeId())) throw HrException.forbidden("You can't approve your own settlement.");
        requireOpenMonth(c, s.getTargetMonth(), employeeId);
        var r = mongo.updateMulti(Query.query(org(c.org()).and("employeeId").is(employeeId).and("arrearsKey").is("settlement:" + employeeId).and("voided").is(false).and("status").is("PENDING")), new Update().set("status", "APPROVED").set("decidedBy", c.email()).set("decidedAt", Instant.now()), PayAdjustment.class);
        if (r.getModifiedCount() == 0) throw HrException.conflict("NOTHING_WAITING", "No line of this settlement is waiting for approval.");
        return settlementPreview(c, employeeId);
    }

    /** Records that the leaver (or HR for them) has the statement. A record of receipt only: it is not a qualified electronic signature and releases nothing. */
    public Map<String, Object> acknowledgeSettlement(HrContext.Ctx c, String employeeId) {
        requireOn(c);
        if (!settings(c.org()).isSettlementAcknowledgement()) throw HrException.conflict("ACKNOWLEDGEMENT_OFF", "Acknowledgement of the settlement statement isn't switched on in payroll settings.");
        if (!employeeId.equals(c.employeeId()) && !isPayrollAdmin(c)) throw HrException.forbidden("Only the person or a payroll administrator can record this.");
        PaySettlement s = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + employeeId)), PaySettlement.class);
        if (s == null || !"APPLIED".equals(s.getStatus())) throw HrException.conflict("NOT_SETTLED", "There is no applied settlement for this person.");
        if (mongo.exists(Query.query(org(c.org()).and("employeeId").is(employeeId).and("arrearsKey").is("settlement:" + employeeId).and("voided").is(false).and("status").is("PENDING")), PayAdjustment.class))
            throw HrException.conflict("SETTLEMENT_AWAITING_APPROVAL", "The settlement is still waiting for its approval. The statement can be acknowledged once it is approved.");
        boolean self = employeeId.equals(c.employeeId());
        mongo.updateFirst(Query.query(Criteria.where("_id").is(s.getId()).and("acknowledgedAt").is(null)), new Update().set("acknowledgedAt", Instant.now()).set("acknowledgedBy", c.email()).set("acknowledgedByEmployee", self), PaySettlement.class);
        PaySettlement now = mongo.findOne(Query.query(Criteria.where("_id").is(s.getId())), PaySettlement.class);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("acknowledgedAt", now.getAcknowledgedAt()); m.put("acknowledgedBy", now.getAcknowledgedBy()); m.put("acknowledgedByEmployee", now.isAcknowledgedByEmployee()); return m;
    }

    /** Whole or half days for notice, zero when left out. */
    private static BigDecimal settlementDays(Object v, String field) {
        if (v == null || String.valueOf(v).isBlank()) return BigDecimal.ZERO;
        BigDecimal d;
        try { d = new BigDecimal(String.valueOf(v).trim()); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_DAYS", "The " + field + " must be a number of days."); }
        if (d.signum() < 0 || d.multiply(BigDecimal.valueOf(2)).stripTrailingZeros().scale() > 0 || d.compareTo(BigDecimal.valueOf(365)) > 0) throw HrException.invalid("INVALID_DAYS", "The " + field + " must be 0 to 365, in whole or half days.");
        return d;
    }

    private static final String SETTLEMENT_LOAN_LINE = "Loan and advance balance recovered at exit";

    /** Settlements made before the flag existed are recognised by their key and name. */
    /** A deduction that takes back overpaid pay or unserved notice. Older notice recoveries (before the flag existed) are recognised by name. */
    static boolean isSalaryRecoveryLine(PayAdjustment a) {
        return a.isSalaryRecovery() || ("DEDUCTION".equals(a.getKind()) && "Notice period recovery".equals(a.getName()) && a.getArrearsKey() != null && a.getArrearsKey().startsWith("settlement:"));
    }

    private static boolean isLoanRecoveryLine(PayAdjustment a) {
        return a.isLoanRecovery() || ("DEDUCTION".equals(a.getKind()) && SETTLEMENT_LOAN_LINE.equals(a.getName()) && a.getArrearsKey() != null && a.getArrearsKey().startsWith("settlement:"));
    }

    /**
     * Brings back the loans and instalments a settlement closed. Settlements made before the markers existed are found by what only a settlement leaves behind:
     * a CANCELLED instalment on a CLOSED loan (a cancelled loan is CANCELLED, never CLOSED).
     */
    private void restoreSettlementLoans(String org, String employeeId, String settlementId) {
        Set<String> loanIds = new HashSet<>();
        for (PayLoan l : mongo.find(Query.query(org(org).and("employeeId").is(employeeId).and("closedBySettlementId").is(settlementId)), PayLoan.class)) loanIds.add(l.getId());
        for (PayLoan l : mongo.find(Query.query(org(org).and("employeeId").is(employeeId).and("status").is("CLOSED").and("closedBySettlementId").is(null)), PayLoan.class))
            if (mongo.exists(Query.query(Criteria.where("loanId").is(l.getId()).and("status").is("CANCELLED").and("settlementId").is(null)), PayLoanInstalment.class)) loanIds.add(l.getId());
        if (loanIds.isEmpty()) return;
        mongo.updateMulti(Query.query(org(org).and("loanId").in(loanIds).orOperator(Criteria.where("settlementId").is(settlementId), Criteria.where("status").is("CANCELLED").and("settlementId").is(null))),
                new Update().set("status", "PENDING").unset("settlementId").set("changedAt", Instant.now()), PayLoanInstalment.class);
        mongo.updateMulti(Query.query(org(org).and("_id").in(loanIds)), new Update().set("status", "ACTIVE").unset("closedBySettlementId"), PayLoan.class);
    }

    /** What a settlement adds to one month, line by line, for the printed statement. Salary to the exit date is on the normal payslip and is not here. */
    public Map<String, Object> settlementStatement(HrContext.Ctx c, String employeeId) {
        requireAdmin(c);
        HrEmployee e = employee(c, employeeId);
        PaySettlement st = mongo.findOne(Query.query(org(c.org()).and("_id").is(c.org() + ":" + employeeId)), PaySettlement.class);
        if (st == null || !"APPLIED".equals(st.getStatus())) throw HrException.conflict("NOT_SETTLED", "This person has no applied settlement.");
        List<Map<String, Object>> earn = new ArrayList<>(), ded = new ArrayList<>();
        BigDecimal te = BigDecimal.ZERO, td = BigDecimal.ZERO; boolean waiting = false;
        for (PayAdjustment a : mongo.find(Query.query(org(c.org()).and("employeeId").is(employeeId).and("arrearsKey").is("settlement:" + employeeId).and("voided").is(false).and("status").ne("REJECTED")).with(Sort.by("createdAt")), PayAdjustment.class)) {
            Map<String, Object> m = new LinkedHashMap<>(); m.put("name", a.getName()); m.put("note", a.getNote()); m.put("amount", a.getAmount()); m.put("pending", "PENDING".equals(a.getStatus()));
            if ("PENDING".equals(a.getStatus())) waiting = true;
            if (a.getKind().equals("EARNING")) { earn.add(m); te = te.add(a.getAmount()); } else { ded.add(m); td = td.add(a.getAmount()); }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("employee", (e.getFirstName() + " " + e.getLastName()).trim()); out.put("employeeNumber", e.getEmployeeNumber()); out.put("exitDate", e.getExitDate()); out.put("targetMonth", st.getTargetMonth()); out.put("currency", currency(c.org()));
        out.put("earnings", earn); out.put("deductions", ded); out.put("totalEarnings", te); out.put("totalDeductions", td); out.put("net", te.subtract(td)); out.put("waitingForApproval", waiting);
        out.put("settledBy", st.getCreatedBy()); out.put("wording", STATEMENT_WORDING); out.put("acknowledgedAt", st.getAcknowledgedAt()); out.put("acknowledgedBy", st.getAcknowledgedBy()); out.put("acknowledgedByEmployee", st.isAcknowledgedByEmployee());
        return out;
    }

    /** Takes a final settlement back while its month is still open: the one-offs are voided, the leave days return to the balance and the loans and advances it closed come back with their instalments. */
    public Map<String, Object> undoSettlement(HrContext.Ctx c, String employeeId) {
        requireAdmin(c);
        HrEmployee e = employee(c, employeeId);
        PaySettlement s = mongo.findOne(Query.query(org(c.org()).and("_id").is(c.org() + ":" + employeeId)), PaySettlement.class);
        if (s == null || !("APPLIED".equals(s.getStatus()) || "UNDOING".equals(s.getStatus()))) throw HrException.conflict("NOT_SETTLED", "There is no applied settlement to undo for this person.");
        requireOpenMonth(c, s.getTargetMonth(), employeeId);
        if ("APPLIED".equals(s.getStatus()) && mongo.findAndModify(Query.query(Criteria.where("_id").is(s.getId()).and("status").is("APPLIED")), new Update().set("status", "UNDOING"), FindAndModifyOptions.options().returnNew(true), PaySettlement.class) == null)
            throw HrException.conflict("NOT_SETTLED", "This settlement was just changed by someone else.");
        // Safe to repeat after a failure: lines first, then the loans, then the leave days one type at a time, each removed from the settlement as it goes back.
        mongo.updateMulti(Query.query(org(c.org()).and("employeeId").is(employeeId).and("arrearsKey").is("settlement:" + employeeId).and("voided").is(false)),
                new Update().set("voided", true).set("voidedBy", c.email()).set("voidedAt", Instant.now()), PayAdjustment.class);
        restoreSettlementLoans(c.org(), employeeId, s.getId());
        for (PaySettlement.Encashment en : new ArrayList<>(s.getEncashments())) {
            leave.unEncash(c.org(), employeeId, en.getTypeId(), en.getYear(), en.getHalves());
            mongo.updateFirst(Query.query(Criteria.where("_id").is(s.getId())), new Update().pull("encashments", Query.query(Criteria.where("typeId").is(en.getTypeId())).getQueryObject()), PaySettlement.class);
        }
        mongo.remove(Query.query(Criteria.where("_id").is(s.getId())), PaySettlement.class);
        return settlementPreview(c, employeeId);
    }

    // ───────────────────────── arrears ─────────────────────────
    /** Earnings of a payslip that count as taxable income by the component's own flag (basic always does). */
    private static BigDecimal taxableEarnings(Payslip p, Map<String, PayComponent> comps) {
        BigDecimal t = BigDecimal.ZERO;
        for (Payslip.Line l : p.getLines()) {
            if (!"EARNING".equals(l.getKind())) continue;
            PayComponent pc = l.getComponentId() == null ? null : comps.get(l.getComponentId());
            if ("BASIC".equals(l.getSource()) || pc == null || pc.isTaxable()) t = t.add(l.getAmount());
        }
        return t;
    }

    /** What earlier arrears already paid (or took back) for one past month, by part: positive means paid to the person. Lines that were voided or rejected don't count. */
    private Map<String, BigDecimal> arrearsAlreadyPaid(String org, String employeeId, String month) {
        Map<String, BigDecimal> paid = new HashMap<>(Map.of("TAXABLE", BigDecimal.ZERO, "NONTAXABLE", BigDecimal.ZERO, "DEDUCTIONS", BigDecimal.ZERO));
        for (PayAdjustment a : mongo.find(Query.query(org(org).and("employeeId").is(employeeId).and("arrears").is(true).and("arrearsMonth").is(month).and("voided").is(false).and("status").ne("REJECTED")), PayAdjustment.class)) {
            if (a.getArrearsPart() == null) continue;
            boolean toPerson = "EARNING".equals(a.getKind());
            BigDecimal signed = "DEDUCTIONS".equals(a.getArrearsPart()) ? (toPerson ? a.getAmount().negate() : a.getAmount()) : (toPerson ? a.getAmount() : a.getAmount().negate());
            paid.merge(a.getArrearsPart(), signed, BigDecimal::add);
        }
        return paid;
    }

    private PayAdjustment arrearsLine(HrContext.Ctx c, String employeeId, YearMonth target, String key, String month, String part, BigDecimal signed, String note, boolean waits) {
        PayAdjustment a = new PayAdjustment(); a.setOrganizationId(c.org()); a.setEmployeeId(employeeId); a.setMonth(target.toString());
        boolean ded = "DEDUCTIONS".equals(part);
        // TAXABLE / NONTAXABLE: a positive difference is paid, a negative one taken back. DEDUCTIONS: a positive difference is taken (more deducted), a negative one given back.
        boolean toPerson = ded ? signed.signum() < 0 : signed.signum() > 0;
        a.setKind(toPerson ? "EARNING" : "DEDUCTION"); a.setAmount(signed.abs());
        String nt = "NONTAXABLE".equals(part) ? " (not taxable)" : "";
        a.setName(ded ? (toPerson ? "Arrears deductions given back for " + month : "Arrears deductions for " + month) : (toPerson ? "Arrears for " + month + nt : "Arrears recovery for " + month + nt));
        a.setArrears(true); a.setArrearsMonth(month); a.setArrearsPart(part); a.setArrearsKey(key);
        a.setTaxable("TAXABLE".equals(part));
        if (toPerson && ded) a.setDeductionRefund(true);
        if (!toPerson && !ded) a.setSalaryRecovery(true);
        a.setNote(note); a.setCreatedBy(c.email()); a.setCreatedAt(Instant.now());
        if (waits) a.setStatus("PENDING");
        return a;
    }

    /**
     * Pay revised back to an earlier month after those months were approved. For each paid month from effectiveFrom up to the month before targetMonth, works the month out
     * again with the revised pay and with the pay version actually used, ignoring one-offs and loans on both sides, and turns the differences into one-off lines in targetMonth:
     * taxable earnings, non-taxable earnings (by each component's own flag) and deductions, separately. Anything earlier arrears already paid for that month is taken off first,
     * so a second revision doesn't pay the first again. Nothing already approved is touched. Leave and attendance corrections are not part of this.
     */
    public Map<String, Object> arrears(HrContext.Ctx c, String employeeId, Map<String, Object> b, boolean apply) {
        requireAdmin(c);
        String cur = currency(c.org());
        HrEmployee e = employee(c, employeeId);
        YearMonth from = month(b.get("effectiveFrom"), "effectiveFrom"), target = month(b.get("targetMonth"), "targetMonth");
        if (!from.isBefore(target)) throw HrException.invalid("INVALID_RANGE", "The arrears must be paid in a month after the first revised month.");
        if (target.isAfter(YearMonth.now())) throw HrException.invalid("FUTURE_MONTH", "That month hasn't started.");
        boolean approval = settings(c.org()).isRequireOneOffApproval();
        if (apply) {
            requireInputOpen(c, target.toString(), employeeId);
            if (approval && employeeId.equals(c.employeeId())) throw HrException.forbidden("You can't add arrears to your own pay while approval is on.");
        } else requireOpenMonth(c, target.toString(), employeeId);
        PayAssignment revised = buildAssignment(c, cur, employeeId, from, b);
        Map<String, PayComponent> comps = new HashMap<>();
        for (PayComponent p : mongo.find(Query.query(org(c.org())), PayComponent.class)) comps.put(p.getId(), p);
        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        List<PayAdjustment> toAdd = new ArrayList<>();
        String key = employeeId + ":" + from + ":" + target;
        if (calendars.onOtherCalendar(c.org(), employeeId, from.atDay(1), target.atEndOfMonth()))
            throw HrException.conflict("ARREARS_CALENDAR", "This person is paid on a pay calendar other than the default in some of these months. Arrears compare each paid month with one payslip, so they are only worked out for people on the default monthly calendar. Pay the difference as a one-off instead.");
        for (YearMonth m = from; m.isBefore(target); m = m.plusMonths(1)) {
            Map<String, Object> row = new LinkedHashMap<>(); row.put("month", m.toString());
            Payslip slip = mongo.findOne(Query.query(org(c.org()).and("_id").is(c.org() + ":" + m + ":" + employeeId)), Payslip.class);
            PayrollRun run = slip == null ? null : mongo.findOne(Query.query(Criteria.where("_id").is(slip.getRunId())), PayrollRun.class);
            PayAssignment old = slip == null ? null : mongo.findOne(Query.query(Criteria.where("_id").is(slip.getAssignmentId())), PayAssignment.class);
            if (run == null || old == null || !("APPROVED".equals(run.getStatus()) || "POSTED".equals(run.getStatus()))) { row.put("skipped", "NOT_PAID_THIS_MONTH"); rows.add(row); continue; }
            Payslip was = buildSlip(c.org(), m, cur, run.getId(), e, old, comps, false), now = buildSlip(c.org(), m, cur, run.getId(), e, revised, comps, false);
            if (was == null || now == null) { row.put("skipped", "NOT_EMPLOYED"); rows.add(row); continue; }
            BigDecimal tNow = taxableEarnings(now, comps), tWas = taxableEarnings(was, comps);
            BigDecimal dTax = tNow.subtract(tWas), dNon = now.getGross().subtract(was.getGross()).subtract(dTax), dDed = now.getTotalDeductions().subtract(was.getTotalDeductions());
            Map<String, BigDecimal> paid = arrearsAlreadyPaid(c.org(), employeeId, m.toString());
            dTax = dTax.subtract(paid.get("TAXABLE")); dNon = dNon.subtract(paid.get("NONTAXABLE")); dDed = dDed.subtract(paid.get("DEDUCTIONS"));
            BigDecimal delta = dTax.add(dNon).subtract(dDed);
            row.put("oldNet", was.getNet()); row.put("revisedNet", now.getNet()); row.put("oldGross", was.getGross()); row.put("revisedGross", now.getGross());
            row.put("taxableEarnings", dTax); row.put("nonTaxableEarnings", dNon); row.put("deductions", dDed); row.put("alreadyPaid", paid); row.put("difference", delta);
            rows.add(row); total = total.add(delta);
            String note = "Pay revised from " + from + ": net " + was.getNet().toPlainString() + " became " + now.getNet().toPlainString();
            if (dTax.signum() != 0) toAdd.add(arrearsLine(c, employeeId, target, key, m.toString(), "TAXABLE", dTax, note, approval));
            if (dNon.signum() != 0) toAdd.add(arrearsLine(c, employeeId, target, key, m.toString(), "NONTAXABLE", dNon, note, approval));
            if (dDed.signum() != 0) toAdd.add(arrearsLine(c, employeeId, target, key, m.toString(), "DEDUCTIONS", dDed, note, approval));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("employeeId", employeeId); out.put("targetMonth", target.toString()); out.put("months", rows); out.put("totalNet", total); out.put("applied", false);
        out.put("limits", "Statutory effects are not worked out. In the month they are paid, arrears count as an excluded payment (which the statutory wage rules can add back above their threshold, so large arrears can raise that month\'s provident fund or ESI), and taxable arrears are taxed in that month. A recovery of overpaid pay does not reduce that month\'s professional tax or income tax base. Nothing is apportioned to the months or tax year the arrears relate to. Leave and attendance corrections to past months are not included.");
        if (apply) {
            if (mongo.exists(Query.query(org(c.org()).and("arrearsKey").is(key).and("voided").is(false)), PayAdjustment.class))
                throw HrException.conflict("ARREARS_EXIST", "These arrears are already in " + target + ". Void them first if they need redoing.");
            if (toAdd.isEmpty()) throw HrException.conflict("NO_DIFFERENCE", "The revised pay makes no difference to any paid month.");
            // the lines go in as one set with fixed ids: two people applying the same arrears at once collide on the first id, and a failure part-way takes back what went in
            long generation = mongo.count(Query.query(org(c.org()).and("arrearsKey").is(key).and("voided").is(true).and("_id").regex(":0$")), PayAdjustment.class);   // one first line per taken-back set   // only taken-back sets count, so two people applying at once pick the same ids and collide
            List<String> inserted = new ArrayList<>();
            try {
                int n = 0;
                for (PayAdjustment a : toAdd) { a.setId(c.org() + ":arrears:" + key + ":" + generation + ":" + (n++)); mongo.insert(a); inserted.add(a.getId()); }
            } catch (DuplicateKeyException dup) {
                if (!inserted.isEmpty()) mongo.remove(Query.query(Criteria.where("_id").in(inserted)), PayAdjustment.class);
                throw HrException.conflict("ARREARS_EXIST", "These arrears were just added by someone else. Reload to see them.");
            } catch (RuntimeException ex) {
                if (!inserted.isEmpty()) mongo.remove(Query.query(Criteria.where("_id").in(inserted)), PayAdjustment.class);
                throw ex;
            }
            out.put("applied", true); out.put("adjustments", toAdd.size());
        }
        return out;
    }

    // ───────────────────────── one-off earnings and deductions ─────────────────────────
    private Map<String, Object> adjView(PayAdjustment a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId()); m.put("employeeId", a.getEmployeeId()); m.put("month", a.getMonth()); m.put("kind", a.getKind()); m.put("name", a.getName()); m.put("amount", a.getAmount()); m.put("note", a.getNote()); m.put("voided", a.isVoided()); m.put("createdBy", a.getCreatedBy());
        m.put("category", a.getCategory()); m.put("taxable", a.isTaxable()); m.put("voidRequestedBy", a.getVoidRequestedBy()); m.put("voidReason", a.getVoidReason()); m.put("employerAmount", a.getEmployerAmount()); m.put("arrears", a.isArrears()); m.put("status", a.getStatus() == null ? "APPROVED" : a.getStatus()); m.put("decidedBy", a.getDecidedBy()); m.put("decisionNote", a.getDecisionNote());
        return m;
    }

    /** The last day inputs for a month are open to ordinary payroll administrators on the default calendar, or null when no cut-off is set. */
    public static java.time.LocalDate cutoffDate(PaySettings s, YearMonth ym) { return PayCalendars.cutoff(s, null, ym); }

    /** For anything that changes what a month will pay: the month must be open and, once the cut-off has passed, only a workspace administrator may still change it. The calendar is the person's own. */
    private void requireInputOpen(HrContext.Ctx c, String month, String employeeId) {
        requireOpenMonth(c, month, employeeId);
        java.time.LocalDate cut = PayCalendars.cutoff(settings(c.org()), calendars.calendarOf(c.org(), employeeId, YearMonth.parse(month).atEndOfMonth()), YearMonth.parse(month));
        if (cut != null && java.time.LocalDate.now().isAfter(cut) && !c.workspaceAdmin())
            throw HrException.conflict("INPUT_CUTOFF", "Inputs for " + month + " closed on " + cut + ". A workspace administrator can still change them.");
    }

    private void requireOpenMonth(HrContext.Ctx c, String month, String employeeId) {
        if (calendars.noInputPeriod(c.org(), employeeId, YearMonth.parse(month)))
            throw HrException.conflict("NO_PAY_PERIOD", "No pay run that ends in " + month + " pays this person, so anything added for that month would never be paid. Put it in the month after.");
        if (monthClosed(c.org(), employeeId, YearMonth.parse(month)))
            throw HrException.conflict("PAYROLL_LOCKED", "Payroll for " + month + " is already approved. Put it in a later month.");
    }

    boolean monthClosed(String org, String employeeId, YearMonth ym) { return calendars.monthClosed(org, employeeId, ym); }
    boolean monthOrLaterClosed(String org, String employeeId, YearMonth ym, boolean inputsOnly) { return calendars.monthOrLaterClosed(org, employeeId, ym, inputsOnly); }

    public List<Map<String, Object>> adjustments(HrContext.Ctx c, String monthText) {
        requireAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayAdjustment a : mongo.find(Query.query(org(c.org()).and("month").is(month(monthText, "month").toString())).with(Sort.by("createdAt")), PayAdjustment.class)) out.add(adjView(a));
        return out;
    }

    public Map<String, Object> addAdjustment(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        requireAdmin(c);
        PayAdjustment a = buildAdjustment(c, employeeId, b);
        mongo.insert(a);
        return adjView(a);
    }

    /**
     * Bulk one-offs from CSV: employeeNumber,month,kind,name,amount[,note]. All or nothing: every row is checked with the same rules as adding one by hand and
     * nothing is saved if any row fails. Errors name the row. At most 500 rows.
     */
    public Map<String, Object> importAdjustments(HrContext.Ctx c, String csv) {
        requireAdmin(c);
        if (csv == null || csv.isBlank()) throw HrException.invalid("EMPTY_FILE", "Paste at least one row.");
        List<PayAdjustment> ready = new ArrayList<>(); List<String> errors = new ArrayList<>(); java.util.Set<String> seen = new java.util.HashSet<>();
        String[] lines = csv.split("\\r?\\n"); int rowNo = 0, data = 0; java.util.List<String> hdr = null;
        for (String raw : lines) {
            rowNo++;
            if (raw.isBlank()) continue;
            String[] f = raw.split(",", hdr == null && !(data == 0 && raw.toLowerCase(Locale.ROOT).startsWith("employeenumber")) ? 6 : -1); for (int i = 0; i < f.length; i++) f[i] = f[i].trim();
            if (data == 0 && f[0].equalsIgnoreCase("employeeNumber")) {
                java.util.List<String> names = new ArrayList<>(); for (String h : f) names.add(h.toLowerCase(Locale.ROOT));
                java.util.List<String> first = java.util.List.of("employeenumber", "month", "kind", "name", "amount");
                boolean legacy = names.equals(first) || names.equals(java.util.List.of("employeenumber", "month", "kind", "name", "amount", "note"));
                if (!legacy) {
                    boolean ok = names.size() >= 5 && names.subList(0, 5).equals(first) && new java.util.HashSet<>(names).size() == names.size();
                    for (String h : names.subList(Math.min(5, names.size()), names.size())) if (!java.util.Set.of("category", "taxable", "note").contains(h)) ok = false;
                    if (!ok) throw HrException.invalid("INVALID_HEADER", "Row " + rowNo + ": the header must start employeeNumber,month,kind,name,amount and may then add category, taxable and note, each once. Nothing was saved.");
                    hdr = names;
                }
                continue;
            }
            if (++data > 500) throw HrException.invalid("TOO_MANY_ROWS", "Import at most 500 rows at a time.");
            try {
                if (f.length < 5) throw HrException.invalid("INVALID_ROW", "Expected employeeNumber,month,kind,name,amount[,note].");
                HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("employeeNumber").is(f[0])), HrEmployee.class);
                if (e == null) throw HrException.invalid("UNKNOWN_EMPLOYEE", "No employee has the number '" + f[0] + "'.");
                Map<String, Object> b = new LinkedHashMap<>(); b.put("month", f[1]); b.put("kind", f[2].toUpperCase()); b.put("name", f[3]); b.put("amount", f[4]);
                if (hdr == null) { if (f.length > 5) b.put("note", f[5]); }
                else {
                    if (f.length != hdr.size()) throw HrException.invalid("INVALID_ROW", "This row has " + f.length + " columns but the header has " + hdr.size() + ". Commas in the note aren't allowed when the header names columns.");
                    for (String key : new String[]{"category", "taxable", "note"}) { int ix = hdr.indexOf(key); if (ix >= 0 && ix < f.length && !f[ix].isEmpty()) b.put(key, f[ix]); }
                }
                PayAdjustment a = buildAdjustment(c, e.getId(), b);
                if (!seen.add(e.getId() + "|" + a.getMonth() + "|" + a.getKind() + "|" + a.getName().toLowerCase())) throw HrException.invalid("DUPLICATE_ROW", "The same person, month, kind and name appear twice in this file.");
                ready.add(a);
            } catch (HrException ex) { errors.add("row " + rowNo + ": " + ex.getMessage()); }
        }
        if (data == 0) throw HrException.invalid("EMPTY_FILE", "Paste at least one row.");
        if (!errors.isEmpty()) throw HrException.invalid("IMPORT_REJECTED", "Nothing was saved. " + String.join(" | ", errors.subList(0, Math.min(errors.size(), 10))) + (errors.size() > 10 ? " | and " + (errors.size() - 10) + " more" : ""));
        mongo.insertAll(ready);
        return Map.of("imported", ready.size(), "pendingApproval", settings(c.org()).isRequireOneOffApproval());
    }

    private PayAdjustment buildAdjustment(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        String cur = currency(c.org());
        HrEmployee e = employee(c, employeeId);
        YearMonth ym = month(b.get("month"), "month");
        if (ym.isAfter(YearMonth.now())) throw HrException.invalid("FUTURE_MONTH", "That month hasn't started.");
        if (ym.atEndOfMonth().toString().compareTo(e.getJoinDate()) < 0) throw HrException.invalid("BEFORE_JOINING", "That month is before this person joined.");
        if (e.getExitDate() != null && ym.atDay(1).toString().compareTo(e.getExitDate()) > 0) throw HrException.invalid("AFTER_EXIT", "That month is after this person left.");
        requireInputOpen(c, ym.toString(), e.getId());
        String kind = String.valueOf(b.get("kind"));
        if (!kind.equals("EARNING") && !kind.equals("DEDUCTION")) throw HrException.invalid("INVALID_KIND", "The kind must be EARNING or DEDUCTION.");
        String name = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim();
        if (name.isEmpty() || name.length() > 80) throw HrException.invalid("INVALID_NAME", "Enter a name of at most 80 characters.");
        String note = b.get("note") == null ? null : String.valueOf(b.get("note")).trim();
        if (note != null && note.length() > 300) throw HrException.invalid("INVALID_NOTE", "The note can be at most 300 characters.");
        PayAdjustment a = new PayAdjustment(); a.setOrganizationId(c.org()); a.setEmployeeId(employeeId); a.setMonth(ym.toString()); a.setKind(kind); a.setName(name);
        a.setAmount(money(b.get("amount"), "The amount", cur, false)); a.setNote(note == null || note.isEmpty() ? null : note); a.setCreatedBy(c.email()); a.setCreatedAt(Instant.now());
        String cat = text(b.get("category"));
        if (cat != null && !java.util.Set.of("INCENTIVE", "BONUS", "COMMISSION", "OTHER").contains(cat.toUpperCase(Locale.ROOT))) throw HrException.invalid("INVALID_CATEGORY", "The category is INCENTIVE, BONUS, COMMISSION or OTHER.");
        if (cat != null && kind.equals("DEDUCTION") && !cat.equalsIgnoreCase("OTHER")) throw HrException.invalid("INVALID_CATEGORY", "A deduction has no incentive, bonus or commission category.");
        a.setCategory(cat == null ? "OTHER" : cat.toUpperCase(Locale.ROOT));
        if (b.get("taxable") != null) {
            String t = String.valueOf(b.get("taxable")).trim();
            if (!t.equalsIgnoreCase("true") && !t.equalsIgnoreCase("false")) throw HrException.invalid("INVALID_TAXABLE", "Taxable is true or false.");
            if (kind.equals("DEDUCTION")) throw HrException.invalid("INVALID_TAXABLE", "Only an earning has a taxable flag.");
            a.setTaxable(Boolean.parseBoolean(t));
        }
        if (settings(c.org()).isRequireOneOffApproval()) {
            if (employeeId.equals(c.employeeId())) throw HrException.forbidden("You can't add a one-off to your own pay while approval is on.");
            a.setStatus("PENDING");
        }
        return a;
    }

    private PayAdjustment waitingOneOff(HrContext.Ctx c, String id) {
        requireAdmin(c);
        PayAdjustment a = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayAdjustment.class);
        if (a == null) throw HrException.notFound("adjustment");
        if (!"PENDING".equals(a.getStatus()) || a.isVoided()) throw HrException.conflict("WRONG_STATE", "That one-off isn't waiting for approval.");
        requireInputOpen(c, a.getMonth(), a.getEmployeeId());
        return a;
    }

    private Map<String, Object> decideOneOff(HrContext.Ctx c, PayAdjustment a, String to, String note) {
        PayAdjustment done = mongo.findAndModify(Query.query(Criteria.where("_id").is(a.getId()).and("status").is("PENDING").and("voided").is(false)),
                new Update().set("status", to).set("decidedBy", c.email()).set("decidedAt", Instant.now()).set("decisionNote", note), FindAndModifyOptions.options().returnNew(true), PayAdjustment.class);
        if (done == null) throw HrException.conflict("WRONG_STATE", "That one-off has already been decided or voided. Reload it.");
        if (done.isArrears() && done.getArrearsKey() != null)      // the lines of one arrears set are decided together
            mongo.updateMulti(Query.query(org(c.org()).and("arrearsKey").is(done.getArrearsKey()).and("arrears").is(true).and("status").is("PENDING").and("voided").is(false)),
                    new Update().set("status", to).set("decidedBy", c.email()).set("decidedAt", Instant.now()).set("decisionNote", note), PayAdjustment.class);
        return adjView(done);
    }

    public Map<String, Object> approveAdjustment(HrContext.Ctx c, String id) {
        PayAdjustment a = waitingOneOff(c, id);
        if (a.getCreatedBy().equalsIgnoreCase(c.email())) throw HrException.conflict("SAME_APPROVER", "You added this one-off, so another payroll administrator has to approve it.");
        if (a.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't approve a one-off for your own pay.");
        return decideOneOff(c, a, "APPROVED", null);
    }

    /** Approves exactly the listed one-offs, each with the single-item checks. Anything refused is reported with the reason; the rest still go through. */
    public Map<String, Object> approveAdjustments(HrContext.Ctx c, List<?> ids) {
        requireAdmin(c);
        if (ids == null || ids.isEmpty() || ids.size() > 500) throw HrException.invalid("INVALID_IDS", "Send between 1 and 500 one-off ids.");
        int approved = 0; List<Map<String, Object>> skipped = new ArrayList<>();
        for (Object o : new java.util.LinkedHashSet<>(ids)) {
            String id = String.valueOf(o);
            try { approveAdjustment(c, id); approved++; }
            catch (HrException ex) {
                PayAdjustment now = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayAdjustment.class);
                if (now != null && now.isArrears() && "APPROVED".equals(now.getStatus()) && c.email().equalsIgnoreCase(now.getDecidedBy())) approved++;     // approved a moment ago together with the rest of its arrears set
                else skipped.add(Map.of("id", id, "reason", String.valueOf(ex.getMessage())));
            }
        }
        return Map.of("approved", approved, "skipped", skipped);
    }

    public Map<String, Object> rejectAdjustment(HrContext.Ctx c, String id, String reason) {
        PayAdjustment a = waitingOneOff(c, id);
        if (a.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't reject a one-off on your own pay.");
        String r = reason == null ? "" : reason.trim();
        if (r.isEmpty() || r.length() > 500) throw HrException.invalid("REASON_REQUIRED", "Give the reason, in up to 500 characters.");
        return decideOneOff(c, a, "REJECTED", r);
    }

    /** Whether pay inputs for the month are still open for this person (not approved, and a run that pays them exists). */
    public boolean inputMonthOpen(String org, String employeeId, YearMonth ym) { return !calendars.noInputPeriod(org, employeeId, ym) && !monthClosed(org, employeeId, ym); }

    /** A one-off made by a flow with its own approval (commission, overtime, benefit catch-up). Idempotent on the key: asking twice returns the first. Never waits a second time. */
    public PayAdjustment insertGenerated(HrContext.Ctx c, String employeeId, YearMonth ym, String kind, String name, BigDecimal amount, String key, String category, boolean taxable, String note, BigDecimal employerAmount) {
        return insertGenerated(c, employeeId, ym, kind, name, amount, key, category, taxable, note, employerAmount, false);
    }

    public PayAdjustment insertGenerated(HrContext.Ctx c, String employeeId, YearMonth ym, String kind, String name, BigDecimal amount, String key, String category, boolean taxable, String note, BigDecimal employerAmount, boolean deductionRefund) {
        PayAdjustment existing = mongo.findOne(Query.query(org(c.org()).and("employeeId").is(employeeId).and("arrearsKey").is(key).and("voided").is(false)), PayAdjustment.class);
        if (existing != null) return existing;
        HrEmployee e = employee(c, employeeId);
        if (ym.atEndOfMonth().toString().compareTo(e.getJoinDate()) < 0) throw HrException.invalid("BEFORE_JOINING", "That month is before this person joined.");
        if (e.getExitDate() != null && ym.atDay(1).toString().compareTo(e.getExitDate()) > 0) throw HrException.invalid("AFTER_EXIT", "That month is after this person left.");
        requireOpenMonth(c, ym.toString(), employeeId);
        PayAdjustment a = new PayAdjustment(); a.setOrganizationId(c.org()); a.setEmployeeId(employeeId); a.setMonth(ym.toString()); a.setKind(kind); a.setName(name.length() > 80 ? name.substring(0, 80) : name);
        a.setAmount(amount); a.setNote(note); a.setArrearsKey(key); a.setCategory(category); a.setTaxable(taxable); a.setEmployerAmount(employerAmount); a.setDeductionRefund(deductionRefund); a.setCreatedBy(c.email()); a.setCreatedAt(Instant.now());
        mongo.insert(a);
        return a;
    }

    /** Takes back what a flow with its own approval made. Used only by that flow. Returns true when something was voided. */
    /** Pay for overtime minutes: the hourly rate comes from the pay that applied on the day it was worked (monthly basic over the standard monthly hours), times the multiplier. */
    public BigDecimal overtimeAmount(String org, String employeeId, java.time.LocalDate workDate, long minutes, BigDecimal multiplier) {
        PaySettings s = settings(org);
        if (s.getStandardMonthlyHours() == null) throw HrException.conflict("OVERTIME_NOT_SET_UP", "Set the standard monthly hours in payroll settings before paying overtime.");
        PayAssignment pa = latestAssignment(org, employeeId, workDate.toString());
        if (pa == null) throw HrException.conflict("NO_PAY_ASSIGNMENT", "This person had no pay set up on the day the overtime was worked.");
        String cur = currency(org);
        BigDecimal hourly = pa.getMonthlyBasic().divide(s.getStandardMonthlyHours(), cur.length() + 10, RoundingMode.HALF_UP);
        BigDecimal amount = round(hourly.multiply(BigDecimal.valueOf(minutes)).divide(BigDecimal.valueOf(60), cur.length() + 10, RoundingMode.HALF_UP).multiply(multiplier), cur);
        if (amount.signum() <= 0) throw HrException.invalid("INVALID_AMOUNT", "That works out to nothing.");
        return amount;
    }

    /** True when per-day overtime requests that still count exist for the person in that month: hand-entered or monthly overtime would pay the same time twice. */
    public boolean hasLiveOvertimeRequests(String org, String employeeId, YearMonth ym) {
        return mongo.exists(Query.query(org(org).and("employeeId").is(employeeId).and("date").gte(ym.atDay(1).toString()).lte(ym.atEndOfMonth().toString()).and("status").in("PENDING_APPROVAL", "APPROVED", "SETTLING", "SETTLED")), PayOvertimeRequest.class);
    }

    public boolean voidGenerated(HrContext.Ctx c, String key) {
        return mongo.updateMulti(Query.query(org(c.org()).and("arrearsKey").is(key).and("voided").is(false)), new Update().set("voided", true).set("voidedBy", c.email()).set("voidedAt", Instant.now()), PayAdjustment.class).getModifiedCount() > 0;
    }


    public Map<String, Object> voidAdjustment(HrContext.Ctx c, String id) {
        requireAdmin(c);
        PayAdjustment a = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayAdjustment.class);
        if (a == null) throw HrException.notFound("adjustment");
        if (a.getArrearsKey() != null && a.getArrearsKey().startsWith("commission")) throw HrException.conflict("USE_REVERSE", "This earning came from a commission statement. Reverse the statement instead: one administrator asks, another confirms.");
        if (a.getArrearsKey() != null && a.getArrearsKey().startsWith("otreq:")) throw HrException.conflict("USE_CANCEL", "This earning came from approved overtime requests. Cancel the settlement instead.");
        if (a.getArrearsKey() != null && a.getArrearsKey().startsWith("benefitcatchup:")) throw HrException.conflict("USE_CANCEL", "This line is a benefit catch-up. Change it by requesting an opposite change from the benefit back-dating screen.");
        if (a.getArrearsKey() != null && a.getArrearsKey().startsWith("encash:")) throw HrException.conflict("USE_REVERSE", "This earning is a leave pay-out. Reverse the pay-out instead so the days go back to the balance.");
        if (a.getArrearsKey() != null && a.getArrearsKey().startsWith("bonusrun:")) throw HrException.conflict("USE_UNDO", "This line belongs to a bonus run. Void the bonus run instead so the whole period is freed.");
        if (a.getArrearsKey() != null && a.getArrearsKey().startsWith("settlement:")) throw HrException.conflict("USE_UNDO", "This line belongs to a final settlement. Undo the settlement instead so the loans and leave days come back with it.");
        requireInputOpen(c, a.getMonth(), a.getEmployeeId());
        if (settings(c.org()).isRequireOneOffApproval() && a.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't void a one-off on your own pay while approval is on.");
        boolean counting = !a.isVoided() && !"PENDING".equals(a.getStatus()) && !"REJECTED".equals(a.getStatus());
        if (counting && settings(c.org()).isRequireExceptionApproval()) {
            // an approved one-off is taken back only when a second administrator confirms
            if (a.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't void a one-off on your own pay.");
            if (a.getVoidRequestedBy() == null) {
                mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("voided").is(false).and("voidRequestedBy").is(null)), new Update().set("voidRequestedBy", c.email()).set("voidRequestedAt", Instant.now()), PayAdjustment.class);
                return adjView(mongo.findOne(Query.query(Criteria.where("_id").is(id)), PayAdjustment.class));
            }
            if (a.getVoidRequestedBy().equalsIgnoreCase(c.email())) throw HrException.conflict("SAME_APPROVER", "You asked for this to be voided, so another payroll administrator has to confirm it.");
        }
        return finishVoid(c, a, id);
    }

    /** Voids a one-off the calling flow just made itself (a rollback); no second person is needed because nothing was ever counted. */
    public void voidInternal(HrContext.Ctx c, String id) { mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id).and("voided").is(false)), new Update().set("voided", true).set("voidedBy", c.email()).set("voidedAt", Instant.now()), PayAdjustment.class); }

    /** Withdraws a request to void an approved one-off (the asker, or the second administrator declining). */
    public Map<String, Object> cancelVoidRequest(HrContext.Ctx c, String id) {
        requireAdmin(c);
        PayAdjustment a = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayAdjustment.class);
        if (a == null) throw HrException.notFound("adjustment");
        if (a.getVoidRequestedBy() == null || a.isVoided()) throw HrException.conflict("WRONG_STATE", "Nobody has asked to void that one-off.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().unset("voidRequestedBy").unset("voidRequestedAt").unset("voidReason"), PayAdjustment.class);
        return adjView(mongo.findOne(Query.query(Criteria.where("_id").is(id)), PayAdjustment.class));
    }

    private Map<String, Object> finishVoid(HrContext.Ctx c, PayAdjustment a, String id) {
        PayAdjustment done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("voided").is(false)), new Update().set("voided", true).set("voidedBy", c.email()).set("voidedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), PayAdjustment.class);
        if (a.isArrears() && a.getArrearsKey() != null)        // taking back one line of an arrears set takes back the whole set, so it can't be left half-paid
            mongo.updateMulti(Query.query(org(c.org()).and("arrearsKey").is(a.getArrearsKey()).and("arrears").is(true).and("voided").is(false)), new Update().set("voided", true).set("voidedBy", c.email()).set("voidedAt", Instant.now()), PayAdjustment.class);
        return adjView(done != null ? done : a);
    }

    // ───────────────────────── bank details ─────────────────────────
    private static final java.util.regex.Pattern ACCT = java.util.regex.Pattern.compile("[A-Za-z0-9 -]{4,34}"), CODE = java.util.regex.Pattern.compile("[A-Za-z0-9-]{3,20}"), HOLDER = java.util.regex.Pattern.compile("[\\p{L}][\\p{L} .'-]{1,79}");

    private static String mask(String n) { String d = n.replaceAll("[^A-Za-z0-9]", ""); return "****" + d.substring(Math.max(0, d.length() - 4)); }

    /** Masked: the full number is only ever written to a bank file. */
    public List<Map<String, Object>> bankAccounts(HrContext.Ctx c) {
        requireAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayBankAccount b : mongo.find(Query.query(org(c.org())), PayBankAccount.class)) out.add(Map.of("employeeId", b.getEmployeeId(), "holderName", b.getHolderName(), "accountMasked", mask(b.getAccountNumber()), "bankCode", b.getBankCode()));
        return out;
    }

    public Map<String, Object> saveBank(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        requireAdmin(c);
        employee(c, employeeId);
        String holder = b.get("holderName") == null ? "" : String.valueOf(b.get("holderName")).trim(), acct = b.get("accountNumber") == null ? "" : String.valueOf(b.get("accountNumber")).trim(), code = b.get("bankCode") == null ? "" : String.valueOf(b.get("bankCode")).trim();
        if (!HOLDER.matcher(holder).matches()) throw HrException.invalid("INVALID_HOLDER", "Enter the account holder's name (letters, spaces, dots, hyphens).");
        if (!ACCT.matcher(acct).matches()) throw HrException.invalid("INVALID_ACCOUNT", "The account number must be 4 to 34 letters and digits.");
        if (!CODE.matcher(code).matches()) throw HrException.invalid("INVALID_BANK_CODE", "Enter the bank or branch code (3 to 20 letters and digits).");
        PayBankAccount x = new PayBankAccount(); x.setId(c.org() + ":" + employeeId); x.setOrganizationId(c.org()); x.setEmployeeId(employeeId);
        x.setHolderName(holder); x.setAccountNumber(acct); x.setBankCode(code); x.setUpdatedBy(c.email()); x.setUpdatedAt(Instant.now());
        mongo.save(x);
        return Map.of("employeeId", employeeId, "holderName", holder, "accountMasked", mask(acct), "bankCode", code);
    }

    // ───────────────────────── posting to accounting ─────────────────────────
    private PayrollRun loadRun(HrContext.Ctx c, String monthText) {
        PayrollRun r = mongo.findOne(Query.query(Criteria.where("_id").is(runId(c.org(), calendars.periodFor(c.org(), monthText)))), PayrollRun.class);
        if (r == null) throw HrException.notFound("payroll run");
        return r;
    }

    /** Posts one balanced journal for an approved run: expense = gross, net payable = net, deductions payable = deductions. Asking again returns the same entry. */
    public Map<String, Object> post(HrContext.Ctx c, String monthText) {
        requireAdmin(c);
        PayrollRun r = loadRun(c, monthText);
        if ("POSTED".equals(r.getStatus())) return runView(r);
        if (!"APPROVED".equals(r.getStatus())) throw HrException.conflict("NOT_APPROVED", "Only an approved run can be posted (this one is " + r.getStatus() + ").");
        PaySettings s = settings(c.org());
        if (s.getExpenseAccountId() == null || s.getNetPayableAccountId() == null || s.getDeductionsPayableAccountId() == null)
            throw HrException.conflict("ACCOUNTS_MISSING", "Choose the salary expense, net pay payable and deductions payable accounts in payroll settings first.");
        if (r.getTotalLoanInterest() != null && r.getTotalLoanInterest().signum() > 0 && s.getLoanInterestAccountId() == null) throw HrException.conflict("ACCOUNTS_MISSING", "This run recovers loan interest. Choose the loan interest income account in payroll settings first.");
        if (r.getTotalLoanRecovery().signum() > 0 && s.getLoanRecoveryAccountId() == null) throw HrException.conflict("ACCOUNTS_MISSING", "This run recovers loans or advances. Choose the loan recovery account in payroll settings first.");
        settleInstalments(r); settleClaims(r);
        if (r.getTotalGross().signum() <= 0) throw HrException.conflict("EMPTY_RUN", "There is nothing to post: the run has no pay.");
        AccJournalEntry e;
        try {
            AccContext.Ctx ac = accCtx.of(c.email());
            String base = periods.settings(ac).getBaseCurrency();
            if (!base.equals(r.getCurrency())) throw HrException.conflict("CURRENCY_MISMATCH", "Payroll is in " + r.getCurrency() + " but the books are kept in " + base + ". Accounting has no currency conversion for payroll.");
            List<JournalRules.LineIn> lines = new ArrayList<>();
            PayCalendars.Period per = periodOf(r);
            String label = "Payroll " + per.label();
            BigDecimal emp = r.getTotalEmployerContrib() == null ? BigDecimal.ZERO : r.getTotalEmployerContrib();
            boolean sepEmp = emp.signum() != 0 && s.getEmployerContribExpenseAccountId() != null && !s.getEmployerContribExpenseAccountId().equals(s.getExpenseAccountId());
            lines.add(new JournalRules.LineIn(s.getExpenseAccountId(), sepEmp ? r.getTotalGross() : r.getTotalGross().add(emp), BigDecimal.ZERO, label + (sepEmp || emp.signum() == 0 ? " salaries" : " salaries and employer contributions")));
            if (sepEmp && emp.signum() > 0) lines.add(new JournalRules.LineIn(s.getEmployerContribExpenseAccountId(), emp, BigDecimal.ZERO, label + " employer contributions"));
            if (sepEmp && emp.signum() < 0) lines.add(new JournalRules.LineIn(s.getEmployerContribExpenseAccountId(), BigDecimal.ZERO, emp.negate(), label + " employer contributions refunded"));      // a refund of earlier company cost lowers the employer-cost account, not salaries
            if (r.getTotalNet().signum() > 0) lines.add(new JournalRules.LineIn(s.getNetPayableAccountId(), BigDecimal.ZERO, r.getTotalNet(), label + " net pay"));
            BigDecimal interestTotal = r.getTotalLoanInterest() == null ? BigDecimal.ZERO : r.getTotalLoanInterest();
            BigDecimal recovery = BigDecimal.ZERO, refund = BigDecimal.ZERO;
            for (Payslip ps : mongo.find(Query.query(org(c.org()).and("runId").is(r.getId())), Payslip.class))
                for (Payslip.Line ln : ps.getLines()) { if ("RECOVERY".equals(ln.getSource())) recovery = recovery.add(ln.getAmount()); else if ("DEDREFUND".equals(ln.getSource())) refund = refund.add(ln.getAmount()); }
            if (refund.signum() > 0) {      // deductions given back were cleared against deductions payable, not expensed as salary
                lines.set(0, new JournalRules.LineIn(s.getExpenseAccountId(), lines.get(0).debit().subtract(refund), BigDecimal.ZERO, lines.get(0).description()));
                lines.add(new JournalRules.LineIn(s.getDeductionsPayableAccountId(), refund, BigDecimal.ZERO, label + " deductions given back"));
            }
            if (recovery.signum() > 0) lines.add(new JournalRules.LineIn(s.getExpenseAccountId(), BigDecimal.ZERO, recovery, label + " recovery of overpaid pay and notice"));
            BigDecimal otherDed = r.getTotalDeductions().subtract(r.getTotalLoanRecovery()).subtract(recovery).add(emp);
            if (otherDed.signum() > 0) lines.add(new JournalRules.LineIn(s.getDeductionsPayableAccountId(), BigDecimal.ZERO, otherDed, label + " deductions"));
            else if (otherDed.signum() < 0) lines.add(new JournalRules.LineIn(s.getDeductionsPayableAccountId(), otherDed.negate(), BigDecimal.ZERO, label + " company share of benefits refunded"));      // PAY-012: a refund of earlier company cost lowers what is owed to the provider
            if (r.getTotalLoanRecovery().subtract(interestTotal).signum() > 0) lines.add(new JournalRules.LineIn(s.getLoanRecoveryAccountId(), BigDecimal.ZERO, r.getTotalLoanRecovery().subtract(interestTotal), label + " loan and advance recovery"));
            if (interestTotal.signum() > 0) lines.add(new JournalRules.LineIn(s.getLoanInterestAccountId(), BigDecimal.ZERO, interestTotal, label + " loan interest"));
            String date = per.monthly() ? per.month().atEndOfMonth().toString() : per.end().toString();
            e = journals.postSystem(ac, "PAYROLL", date, label, per.cal() == null ? r.getMonth() : per.key(), "payroll:" + r.getId(), lines);
        } catch (AccException ex) {
            throw new HrException(ex.getStatus(), ex.getCode(), ex.getMessage());
        }
        PayrollRun done = mongo.findAndModify(Query.query(Criteria.where("_id").is(r.getId()).and("status").is("APPROVED")),
                new Update().set("status", "POSTED").set("postedBy", c.email()).set("postedAt", Instant.now()).set("entryId", e.getId()).set("entryLabel", e.getLabel()).set("postedDate", e.getDate()),
                FindAndModifyOptions.options().returnNew(true), PayrollRun.class);
        if (done == null) done = mongo.findOne(Query.query(Criteria.where("_id").is(r.getId())), PayrollRun.class);
        return runView(done);
    }

    // ───────────────────────── bank file ─────────────────────────
    /** One text value of a delimited file. A value that starts like a spreadsheet formula gets a leading apostrophe; quotes, delimiters and line breaks are escaped. */
    private static String csv(String v, char delimiter, boolean quoteAll) {
        String s = v == null ? "" : v;
        if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) s = "'" + s;       // a spreadsheet must not run a name as a formula
        boolean needs = quoteAll || s.indexOf(delimiter) >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0 || s.indexOf('\t') >= 0;
        return needs ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    public record BankFile(String name, byte[] bytes) {}

    /** A CSV of who to pay and how much. This only produces a file: nothing is sent to a bank and nobody is marked paid. */
    public BankFile bankFile(HrContext.Ctx c, String monthText) {
        requireAdmin(c);
        PayrollRun r = loadRun(c, monthText);
        if (!"APPROVED".equals(r.getStatus()) && !"POSTED".equals(r.getStatus())) throw HrException.conflict("NOT_APPROVED", "A bank file can only be made from an approved run.");
        PaySettings st = settings(c.org());
        PaySettings.BankLayout lay = st.getBankLayout() == null ? defaultLayout() : st.getBankLayout();
        char dl = BANK_DELIMITERS.get(lay.getDelimiter());
        java.time.format.DateTimeFormatter df = java.time.format.DateTimeFormatter.ofPattern(lay.getDateFormat(), Locale.ENGLISH);
        PayCalendars.Period per = periodOf(r);
        String payDate = java.time.LocalDate.parse(PayCalendars.payDate(st, per)).format(df);
        StringBuilder sb = new StringBuilder();
        if (lay.isHeader()) { List<String> h = new ArrayList<>(); for (String col : lay.getColumns()) h.add(csv(lay.getLabels().getOrDefault(col, col), dl, false)); sb.append(String.join(String.valueOf(dl), h)).append("\r\n"); }
        List<String> missing = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO; int n = 0;
        for (Payslip p : mongo.find(Query.query(org(c.org()).and("runId").is(r.getId())).with(Sort.by("employeeNumber")), Payslip.class)) {
            if (p.getNet().signum() == 0) continue;
            PayBankAccount b = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + p.getEmployeeId())), PayBankAccount.class);
            if (b == null) { missing.add(p.getEmployeeNumber() + " " + p.getEmployeeName()); continue; }
            List<String> cells = new ArrayList<>();
            for (String col : lay.getColumns()) cells.add(switch (col) {
                case "employee_number" -> csv(p.getEmployeeNumber(), dl, lay.isQuoteAll());
                case "name" -> csv(p.getEmployeeName(), dl, lay.isQuoteAll());
                case "account_holder" -> csv(b.getHolderName(), dl, lay.isQuoteAll());
                case "account_number" -> csv(b.getAccountNumber(), dl, lay.isQuoteAll());
                case "bank_code" -> csv(b.getBankCode(), dl, lay.isQuoteAll());
                case "amount" -> p.getNet().toPlainString().replace(".", lay.getDecimalSeparator());
                case "currency" -> r.getCurrency();
                case "payment_date" -> payDate;
                default -> csv("Salary " + per.label(), dl, lay.isQuoteAll());
            });
            sb.append(String.join(String.valueOf(dl), cells)).append("\r\n");
            total = total.add(p.getNet()); n++;
        }
        if (!missing.isEmpty()) throw HrException.conflict("MISSING_BANK_DETAILS", "No bank details for: " + String.join(", ", missing) + ". Add them and generate the file again.").with("employees", missing);
        mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("bankFileStatus", "GENERATED_NOT_RELEASED").set("bankFileAt", Instant.now()).set("bankFileBy", c.email()).set("bankFileCount", n).set("bankFileTotal", total), PayrollRun.class);
        return new BankFile("payroll-" + per.key().replace("~", "-") + ".csv", sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Compares a bank statement with what the run should have paid. Reports only: nobody is marked paid and nothing is stored but a summary on the run. */
    public Map<String, Object> bankStatementMatch(HrContext.Ctx c, String monthText, String csv) {
        requireAdmin(c);
        PayrollRun r = loadRun(c, monthText);
        if (!"APPROVED".equals(r.getStatus()) && !"POSTED".equals(r.getStatus())) throw HrException.conflict("NOT_APPROVED", "A bank statement can only be matched to an approved run.");
        List<String> problems = new ArrayList<>();
        PayBankMatch.Result res; PayBankMatch.Statement lines;
        try {
            lines = PayBankMatch.parse(csv, problems);
            List<PayBankMatch.Slip> slips = new ArrayList<>();
            for (Payslip p : mongo.find(Query.query(org(c.org()).and("runId").is(r.getId())).with(Sort.by("employeeNumber")), Payslip.class)) if (p.getNet().signum() > 0) slips.add(new PayBankMatch.Slip(p.getEmployeeId(), p.getEmployeeNumber(), p.getEmployeeName(), p.getNet()));
            res = PayBankMatch.match(slips, lines, problems);
        } catch (PayBankMatch.BadStatement ex) { throw HrException.invalid("INVALID_STATEMENT", ex.getMessage()); }
        Map<String, Object> m = new LinkedHashMap<>();
        BigDecimal matchedTotal = BigDecimal.ZERO;
        List<Map<String, Object>> matched = new ArrayList<>();
        for (PayBankMatch.Match x : res.matched()) { matchedTotal = matchedTotal.add(x.slip().net()); Map<String, Object> y = new LinkedHashMap<>(); y.put("employeeNumber", x.slip().employeeNumber()); y.put("employee", x.slip().name()); y.put("amount", x.slip().net()); y.put("statementRow", x.line().row()); y.put("date", x.line().date()); y.put("how", x.how()); matched.add(y); }
        List<Map<String, Object>> missing = new ArrayList<>();
        for (PayBankMatch.Slip x : res.notFound()) missing.add(Map.of("employeeNumber", String.valueOf(x.employeeNumber()), "employee", String.valueOf(x.name()), "amount", x.net()));
        List<Map<String, Object>> extra = new ArrayList<>();
        for (PayBankMatch.Line x : res.unexplained()) extra.add(Map.of("statementRow", x.row(), "date", x.date(), "text", x.text(), "amount", x.amount()));
        m.put("month", r.getMonth()); m.put("matched", matched); m.put("notFoundInStatement", missing); m.put("notInPayroll", extra); m.put("problems", problems); m.put("matchedTotal", matchedTotal);
        m.put("complete", missing.isEmpty() && problems.isEmpty());
        m.put("notes", lines.notes());
        m.put("possibleReturnedPayments", res.possibleReturns().stream().map(x -> Map.of("statementRow", (Object) x.row(), "date", x.date(), "text", x.text(), "amount", x.amount())).toList());
        m.put("lumpSumLines", res.lumpSum().stream().map(x -> Map.of("statementRow", (Object) x.row(), "date", x.date(), "text", x.text(), "amount", x.amount())).toList());
        m.put("limits", "A match by amount alone (line names nobody in this run) is a guess: check those lines. One debit for the whole run total is listed separately, and credits equal to someone's pay are listed as possible returned payments. This reports differences; it does not mark anyone as paid, and the statement is not stored.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("bankMatchAt", Instant.now()).set("bankMatchBy", c.email()).set("bankMatchedCount", matched.size()).set("bankNotFoundCount", missing.size()), PayrollRun.class);
        return m;
    }

    // ───────────────────────── reconciliation ─────────────────────────
    public Map<String, Object> reconciliation(HrContext.Ctx c, String monthText) {
        requireAdmin(c);
        PayrollRun r = loadRun(c, monthText);
        BigDecimal slipNet = BigDecimal.ZERO, slipGross = BigDecimal.ZERO, slipDed = BigDecimal.ZERO, payable = BigDecimal.ZERO, slipRecovery = BigDecimal.ZERO, slipRefund = BigDecimal.ZERO;
        for (Payslip p : mongo.find(Query.query(org(c.org()).and("runId").is(r.getId())), Payslip.class)) { for (Payslip.Line ln : p.getLines()) { if ("RECOVERY".equals(ln.getSource())) slipRecovery = slipRecovery.add(ln.getAmount()); else if ("DEDREFUND".equals(ln.getSource())) slipRefund = slipRefund.add(ln.getAmount()); } slipNet = slipNet.add(p.getNet()); slipGross = slipGross.add(p.getGross()); slipDed = slipDed.add(p.getTotalDeductions()); if (p.getNet().signum() != 0) payable = payable.add(p.getNet()); }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("month", r.getMonth()); m.put("status", r.getStatus());
        m.put("payslipNet", slipNet); m.put("runNet", r.getTotalNet()); m.put("payslipGross", slipGross); m.put("payslipDeductions", slipDed);
        boolean ok = slipNet.compareTo(r.getTotalNet()) == 0 && slipGross.compareTo(r.getTotalGross()) == 0 && slipDed.compareTo(r.getTotalDeductions()) == 0;
        PaySettings s = settings(c.org());
        if (r.getEntryId() != null) {
            AccJournalEntry e = mongo.findOne(Query.query(org(c.org()).and("_id").is(r.getEntryId())), AccJournalEntry.class);
            BigDecimal net = BigDecimal.ZERO, ded = BigDecimal.ZERO, exp = BigDecimal.ZERO, loan = BigDecimal.ZERO, expCredit = BigDecimal.ZERO, dedDebit = BigDecimal.ZERO;
            if (e != null) for (AccJournalEntry.Line l : e.getLines()) {
                if (l.getAccountId().equals(s.getNetPayableAccountId())) net = net.add(l.getCredit());
                else if (l.getAccountId().equals(s.getDeductionsPayableAccountId())) { ded = ded.add(l.getCredit()); dedDebit = dedDebit.add(l.getDebit()); }
                else if (l.getAccountId().equals(s.getLoanRecoveryAccountId()) || l.getAccountId().equals(s.getLoanInterestAccountId())) loan = loan.add(l.getCredit());
                else { exp = exp.add(l.getDebit()); expCredit = expCredit.add(l.getCredit()); }
            }
            BigDecimal runEmp = r.getTotalEmployerContrib() == null ? BigDecimal.ZERO : r.getTotalEmployerContrib();
            boolean sepAcct = s.getEmployerContribExpenseAccountId() != null && !s.getEmployerContribExpenseAccountId().equals(s.getExpenseAccountId());
            BigDecimal expEmp = (sepAcct && runEmp.signum() < 0) ? BigDecimal.ZERO : runEmp, empRefundCredit = (sepAcct && runEmp.signum() < 0) ? runEmp.negate() : BigDecimal.ZERO;
            m.put("journalExpense", exp); m.put("journalNetPayable", net); m.put("journalDeductionsPayable", ded);
            ok = ok && e != null && exp.compareTo(slipGross.subtract(slipRefund).add(expEmp)) == 0 && expCredit.compareTo(slipRecovery.add(empRefundCredit)) == 0 && dedDebit.compareTo(slipRefund) >= 0 && net.compareTo(slipNet) == 0 && ded.subtract(dedDebit.subtract(slipRefund)).add(loan).add(expCredit.subtract(empRefundCredit)).compareTo(slipDed.add(r.getTotalEmployerContrib() == null ? BigDecimal.ZERO : r.getTotalEmployerContrib())) == 0 && loan.compareTo(r.getTotalLoanRecovery()) == 0;
        } else m.put("journalExpense", null);
        if (r.getBankFileTotal() != null) { m.put("bankFileTotal", r.getBankFileTotal()); ok = ok && r.getBankFileTotal().compareTo(payable) == 0; }
        m.put("reconciled", ok);
        return m;
    }

    // ───────────────────────── payslips ─────────────────────────
    private Map<String, Object> slipView(Payslip p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId()); m.put("month", p.getMonth()); m.put("employeeId", p.getEmployeeId()); m.put("employeeNumber", p.getEmployeeNumber()); m.put("employee", p.getEmployeeName());
        m.put("daysInMonth", p.getDaysInMonth()); m.put("employedDays", p.getEmployedDays()); m.put("lopDays", p.getLopDays()); m.put("payableDays", p.getPayableDays());
        List<Map<String, Object>> lines = new ArrayList<>();
        for (Payslip.Line l : p.getLines()) { Map<String, Object> x = new LinkedHashMap<>(); x.put("name", l.getName()); x.put("kind", l.getKind()); x.put("basis", l.getBasis()); x.put("amount", l.getAmount()); if (l.getSource() != null) x.put("source", l.getSource()); if (l.getTaxable() != null) x.put("taxable", l.getTaxable()); lines.add(x); }
        List<Map<String, Object>> el = new ArrayList<>();
        for (Payslip.Line l : p.getEmployerLines()) { Map<String, Object> x = new LinkedHashMap<>(); x.put("name", l.getName()); x.put("basis", l.getBasis()); x.put("amount", l.getAmount()); el.add(x); }
        m.put("employerLines", el); m.put("employerTotal", p.getEmployerTotal()); m.put("taxableBenefit", p.getTaxableBenefit()); m.put("rulesUsed", p.getRulesUsed()); m.put("statutoryWage", p.getStatutoryWage());
        m.put("lines", lines); m.put("gross", p.getGross()); m.put("totalDeductions", p.getTotalDeductions()); m.put("net", p.getNet());
        PayrollRun r = mongo.findOne(Query.query(Criteria.where("_id").is(p.getRunId())), PayrollRun.class);
        m.put("currency", r == null ? null : r.getCurrency()); m.put("runStatus", r == null ? null : r.getStatus()); m.put("paymentDate", r == null ? paymentDate(settings(p.getOrganizationId()), YearMonth.parse(p.getMonth())) : PayCalendars.payDate(settings(p.getOrganizationId()), periodOf(r)));
        m.put("periodStart", p.getPeriodStart()); m.put("periodEnd", p.getPeriodEnd()); m.put("calendarName", r == null ? null : r.getCalendarName());
        return m;
    }

    public List<Map<String, Object>> payslips(HrContext.Ctx c, String monthText) {
        requireAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Payslip p : mongo.find(Query.query(org(c.org()).and("runId").is(runId(c.org(), calendars.periodFor(c.org(), monthText)))).with(Sort.by("employeeNumber")), Payslip.class)) out.add(slipView(p));
        return out;
    }

    private static boolean isFinal(Map<String, Object> v) { return "APPROVED".equals(v.get("runStatus")) || "POSTED".equals(v.get("runStatus")); }

    /** The caller's own payslips from approved runs, newest first. */
    public List<Map<String, Object>> mine(HrContext.Ctx c) {
        requireOn(c);
        List<Map<String, Object>> out = new ArrayList<>();
        if (c.employeeId() == null) return out;
        for (Payslip p : mongo.find(Query.query(org(c.org()).and("employeeId").is(c.employeeId())).with(Sort.by(Sort.Direction.DESC, "month")).limit(60), Payslip.class)) {
            Map<String, Object> v = slipView(p);
            if (isFinal(v)) out.add(v);
        }
        return out;
    }

    public Map<String, Object> payslip(HrContext.Ctx c, String id) {
        requireOn(c);
        Payslip p = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), Payslip.class);
        if (p == null) throw HrException.notFound("payslip");
        Map<String, Object> v = slipView(p);
        if (isPayrollAdmin(c)) return v;
        if (p.getEmployeeId().equals(c.employeeId()) && isFinal(v)) return v;
        throw HrException.notFound("payslip");
    }
}
