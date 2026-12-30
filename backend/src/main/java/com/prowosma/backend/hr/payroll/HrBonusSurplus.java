package com.prowosma.backend.hr.payroll;

import com.prowosma.backend.accounting.app.AccContext;
import com.prowosma.backend.accounting.app.AccReports;
import com.prowosma.backend.accounting.core.AccException;
import com.prowosma.backend.accounting.core.AccMoney;
import com.prowosma.backend.accounting.model.AccAccount;
import com.prowosma.backend.accounting.model.AccFiscalYear;
import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.YearMonth;
import java.util.*;

/** PAY-025: the allocable-surplus schedule behind a bonus run. Reads closed-year ledger balances; adds typed, documented adjustments; needs a BONUS_SURPLUS rule and two sign-offs. */
@Service
public class HrBonusSurplus {
    private final MongoTemplate mongo;
    private final HrPayroll pay;
    private final AccContext accCtx;
    private final AccReports reports;

    public HrBonusSurplus(MongoTemplate mongo, @Lazy HrPayroll pay, AccContext accCtx, AccReports reports) { this.mongo = mongo; this.pay = pay; this.accCtx = accCtx; this.reports = reports; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String t(Object o) { return o == null ? "" : String.valueOf(o).trim(); }

    private static YearMonth month(Object o, String f) {
        try { return YearMonth.parse(t(o)); } catch (RuntimeException e) { throw HrException.invalid("INVALID_" + f.toUpperCase(Locale.ROOT), f + " must be a month like 2026-03."); }
    }

    private PayBonusSurplus load(String org, String id) {
        PayBonusSurplus s = mongo.findOne(Query.query(org(org).and("_id").is(id)), PayBonusSurplus.class);
        if (s == null) throw HrException.notFound("surplus schedule");
        return s;
    }

    /** Builds (and recomputes) the schedule. Nothing is saved. */
    private PayBonusSurplus build(HrContext.Ctx c, Map<String, Object> b) { return build(c, b, false); }

    /** verify = a re-check of figures already prepared (at sign-off, or when a run uses them): it reads the ledger as a read-only viewer, so a signer without an accounting role can still confirm nothing moved. */
    private PayBonusSurplus build(HrContext.Ctx c, Map<String, Object> b, boolean verify) {
        pay.requireAdminAccess(c);
        YearMonth from = month(b.get("fromMonth"), "fromMonth"), to = month(b.get("toMonth"), "toMonth");
        if (to.isBefore(from)) throw HrException.invalid("INVALID_PERIOD", "The period ends before it starts.");
        if (java.time.temporal.ChronoUnit.MONTHS.between(from, to) + 1 > 12) throw HrException.invalid("INVALID_PERIOD", "A bonus period is at most 12 months.");
        String start = from.atDay(1).toString(), end = to.atEndOfMonth().toString();
        // the balances count only when the accounting period is approved, which here means the fiscal year covering the whole period is closed
        List<AccFiscalYear> years = mongo.find(Query.query(org(c.org()).and("status").is("CLOSED").and("startDate").lte(start).and("endDate").gte(end)), AccFiscalYear.class);
        if (years.isEmpty()) throw HrException.conflict("PERIOD_NOT_CLOSED", "The accounting period " + start + " to " + end + " is not inside a closed fiscal year, so its balances are not approved yet. Close the year first.");
        String cur = pay.currencyOf(c.org()); int d = AccMoney.digits(cur);
        PayBonusSurplus s = new PayBonusSurplus(); s.setOrganizationId(c.org()); s.setFromMonth(from.toString()); s.setToMonth(to.toString()); s.setCurrency(cur); s.setCreatedBy(c.email()); s.setCreatedAt(Instant.now());
        BigDecimal profit = BigDecimal.ZERO.setScale(d), adj = BigDecimal.ZERO.setScale(d);
        Set<String> seen = new HashSet<>();
        if (b.get("accountIds") instanceof List<?> ids) {
            AccContext.Ctx ac;
            try { ac = verify ? new AccContext.Ctx(c.org(), c.email(), com.prowosma.backend.accounting.core.AccRole.VIEWER) : accCtx.of(c.email()); } catch (AccException ex) { throw HrException.conflict("ACCOUNTING_UNAVAILABLE", ex.getMessage()); }
            for (Object o : ids) {
                String id = t(o);
                if (!seen.add(id)) throw HrException.invalid("DUPLICATE_ACCOUNT", "An account can be mapped once.");
                AccAccount a = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), AccAccount.class);
                if (a == null) throw HrException.invalid("ACCOUNT_NOT_FOUND", "That account doesn't exist.");
                boolean income = "INCOME".equals(a.getRootType()), expense = "EXPENSE".equals(a.getRootType());
                if (!income && !expense) throw HrException.invalid("ACCOUNT_TYPE", a.getCode() + " is not an income or expense account. Only those make up the profit of a period.");
                AccReports.Ledger lg;
                try { lg = reports.generalLedger(ac, id, start, end); } catch (AccException ex) { throw HrException.conflict("LEDGER_UNAVAILABLE", ex.getMessage()); }
                // the year-end closing entry moves every income and expense balance to equity, so it is left out: the schedule wants the period's own activity
                Set<String> closing = new HashSet<>(); for (AccFiscalYear y : years) if (y.getClosingEntryId() != null) closing.add(y.getClosingEntryId());
                BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO;
                for (AccReports.LedgerRow row : lg.rows()) { if (row.entryId() != null && closing.contains(row.entryId())) continue; if (row.debit() != null) dr = dr.add(row.debit()); if (row.credit() != null) cr = cr.add(row.credit()); }
                BigDecimal bal = income ? cr.subtract(dr) : dr.subtract(cr);
                PayBonusSurplus.Line l = new PayBonusSurplus.Line(); l.setKind("ACCOUNT"); l.setAccountId(id); l.setCode(a.getCode()); l.setName(a.getName()); l.setRootType(a.getRootType());
                l.setDirection(income ? "ADD" : "DEDUCT"); l.setAmount(bal.setScale(d, RoundingMode.HALF_UP)); l.setReason("Ledger balance for " + start + " to " + end);
                s.getLines().add(l); profit = profit.add(income ? l.getAmount() : l.getAmount().negate());
            }
        }
        if (s.getLines().isEmpty()) throw HrException.invalid("NO_ACCOUNTS", "Map at least one income or expense account.");
        if (b.get("adjustments") instanceof List<?> adjs) {
            for (Object o : adjs) {
                if (!(o instanceof Map<?, ?> m)) throw HrException.invalid("INVALID_ADJUSTMENT", "Each adjustment needs a direction, amount, reason and document reference.");
                String dir = t(m.get("direction")).toUpperCase(Locale.ROOT), reason = t(m.get("reason")), ref = t(m.get("reference"));
                if (!dir.equals("ADD") && !dir.equals("DEDUCT")) throw HrException.invalid("INVALID_ADJUSTMENT", "direction is ADD or DEDUCT.");
                if (reason.length() < 5 || reason.length() > 300) throw HrException.invalid("ADJUSTMENT_REASON", "Say why the adjustment is made (5 to 300 characters).");
                if (ref.length() < 2 || ref.length() > 200) throw HrException.invalid("ADJUSTMENT_REFERENCE", "Give the document the adjustment comes from, such as the audit schedule or board minute reference.");
                BigDecimal amt;
                try { amt = new BigDecimal(t(m.get("amount"))); if (amt.signum() <= 0) throw new NumberFormatException(); } catch (RuntimeException e) { throw HrException.invalid("INVALID_ADJUSTMENT", "An adjustment amount must be a number above zero."); }
                PayBonusSurplus.Line l = new PayBonusSurplus.Line(); l.setKind("ADJUSTMENT"); l.setName(t(m.get("label")).isEmpty() ? "Adjustment" : t(m.get("label"))); l.setDirection(dir); l.setAmount(amt.setScale(d, RoundingMode.HALF_UP)); l.setReason(reason); l.setReference(ref);
                s.getLines().add(l); adj = adj.add(dir.equals("ADD") ? l.getAmount() : l.getAmount().negate());
            }
        }
        s.setProfitFromAccounts(profit); s.setAdjustmentsTotal(adj); s.setAdjustedProfit(profit.add(adj));
        List<Map<String, Object>> used = new ArrayList<>();
        PayStatutoryRule r = pay.ruleFor(c.org(), "BONUS_SURPLUS", "IN", to);            // RULE_MISSING when no verified rule is on file; no percentage is assumed
        used.add(Map.of("kind", r.getKind(), "effectiveFrom", String.valueOf(r.getEffectiveFrom()), "sourceUrl", String.valueOf(r.getSourceUrl()), "verifiedOn", String.valueOf(r.getVerifiedOn())));
        BigDecimal pct = new BigDecimal(r.getParameters().get("allocablePct"));
        s.setAllocablePct(pct); s.setRules(used);
        s.setAllocableSurplus(s.getAdjustedProfit().signum() <= 0 ? BigDecimal.ZERO.setScale(d) : s.getAdjustedProfit().multiply(pct).divide(BigDecimal.valueOf(100), d, RoundingMode.HALF_UP));
        return s;
    }

    private PayBonusSurplus rebuild(HrContext.Ctx c, PayBonusSurplus s) {
        Map<String, Object> again = new LinkedHashMap<>(); again.put("fromMonth", s.getFromMonth()); again.put("toMonth", s.getToMonth());
        List<String> ids = new ArrayList<>(); List<Map<String, Object>> adjs = new ArrayList<>();
        for (PayBonusSurplus.Line l : s.getLines()) {
            if ("ACCOUNT".equals(l.getKind())) ids.add(l.getAccountId());
            else adjs.add(Map.of("label", l.getName(), "direction", l.getDirection(), "amount", l.getAmount().toPlainString(), "reason", l.getReason(), "reference", l.getReference()));
        }
        again.put("accountIds", ids); again.put("adjustments", adjs);
        return build(c, again, true);
    }

    /** Line by line: a loss makes the surplus zero whatever moved, so the total alone would hide a change. */
    private static boolean sameFigures(PayBonusSurplus a, PayBonusSurplus b) {
        if (a.getLines().size() != b.getLines().size() || a.getAllocablePct().compareTo(b.getAllocablePct()) != 0 || a.getAllocableSurplus().compareTo(b.getAllocableSurplus()) != 0) return false;
        for (int i = 0; i < a.getLines().size(); i++) {
            PayBonusSurplus.Line x = a.getLines().get(i), y = b.getLines().get(i);
            if (!Objects.equals(x.getKind(), y.getKind()) || !Objects.equals(x.getAccountId(), y.getAccountId()) || !Objects.equals(x.getDirection(), y.getDirection()) || x.getAmount().compareTo(y.getAmount()) != 0) return false;
        }
        return true;
    }

    public Map<String, Object> preview(HrContext.Ctx c, Map<String, Object> b) { return view(build(c, b)); }

    public Map<String, Object> create(HrContext.Ctx c, Map<String, Object> b) {
        PayBonusSurplus s = build(c, b);
        if (mongo.exists(Query.query(org(c.org()).and("fromMonth").is(s.getFromMonth()).and("toMonth").is(s.getToMonth()).and("status").in("DRAFT", "SIGNED_OFF")), PayBonusSurplus.class))
            throw HrException.conflict("SCHEDULE_EXISTS", "A schedule for this period already exists. Void it first to make another.");
        return view(mongo.insert(s));
    }

    public List<Map<String, Object>> list(HrContext.Ctx c) {
        pay.requireAdminAccess(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayBonusSurplus s : mongo.find(Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "createdAt")), PayBonusSurplus.class)) out.add(view(s));
        return out;
    }

    public Map<String, Object> get(HrContext.Ctx c, String id) { pay.requireAdminAccess(c); return view(load(c.org(), id)); }

    public Map<String, Object> signOff(HrContext.Ctx c, String id, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        PayBonusSurplus s = load(c.org(), id);
        if (!"DRAFT".equals(s.getStatus())) throw HrException.conflict("NOT_DRAFT", "Only a draft schedule can be signed off.");
        String role = t(b.get("role")).toUpperCase(Locale.ROOT), name = t(b.get("name"));
        if (c.email().equals(s.getCreatedBy())) throw HrException.conflict("SECOND_PERSON", "The person who prepared the schedule can't sign it off.");
        if (!role.equals("FINANCE") && !role.equals("CHARTERED_ACCOUNTANT")) throw HrException.invalid("INVALID_ROLE", "role is FINANCE or CHARTERED_ACCOUNTANT.");
        if (name.length() < 2 || name.length() > 120) throw HrException.invalid("INVALID_NAME", "Give the name of the person or firm signing off.");
        if (!Boolean.parseBoolean(t(b.get("confirmReviewed")))) throw HrException.invalid("CONFIRM_REQUIRED", "Confirm the mapped accounts, the adjustments and their documents were reviewed.");
        if (c.email().equals(s.getFinanceSignedBy()) || c.email().equals(s.getCaSignedBy())) throw HrException.conflict("ALREADY_SIGNED", "You have already signed this schedule. The finance and the chartered accountant sign-offs must come from two different people.");
        if (role.equals("FINANCE") && s.getFinanceSignedBy() != null || role.equals("CHARTERED_ACCOUNTANT") && s.getCaSignedBy() != null) throw HrException.conflict("ALREADY_SIGNED", "That sign-off is already given.");
        // sign-off applies to the figures as they stand now: they are recomputed, and any difference blocks it
        if (!sameFigures(rebuild(c, s), s)) throw HrException.conflict("LEDGER_CHANGED", "The ledger or the rule has changed since this schedule was prepared. Void it and prepare it again.");
        org.springframework.data.mongodb.core.query.Update u = new org.springframework.data.mongodb.core.query.Update();
        if (role.equals("FINANCE")) u.set("financeSignedBy", c.email()).set("financeSignedName", name).set("financeSignedAt", Instant.now());
        else u.set("caSignedBy", c.email()).set("caSignedName", name).set("caSignedAt", Instant.now());
        mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id).and("status").is("DRAFT")), u, PayBonusSurplus.class);
        PayBonusSurplus after = load(c.org(), id);
        if (after.getFinanceSignedBy() != null && after.getCaSignedBy() != null) { mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id)), new org.springframework.data.mongodb.core.query.Update().set("status", "SIGNED_OFF"), PayBonusSurplus.class); after = load(c.org(), id); }
        return view(after);
    }

    public Map<String, Object> voidIt(HrContext.Ctx c, String id) {
        pay.requireAdminAccess(c);
        PayBonusSurplus s = load(c.org(), id);
        if ("VOID".equals(s.getStatus())) throw HrException.conflict("ALREADY_VOID", "Already void.");
        if (mongo.exists(Query.query(org(c.org()).and("surplusScheduleId").is(id).and("status").is("APPLIED")), PayBonusRun.class)) throw HrException.conflict("IN_USE", "A bonus run that is applied uses this schedule. Void that run first.");
        mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id)), new org.springframework.data.mongodb.core.query.Update().set("status", "VOID").set("voidedBy", c.email()).set("voidedAt", Instant.now()), PayBonusSurplus.class);
        return view(load(c.org(), id));
    }

    /** For the bonus run: the signed-off surplus for exactly this period, or a refusal. */
    PayBonusSurplus forRun(HrContext.Ctx c, String id, String from, String to) {
        String org = c.org();
        PayBonusSurplus s = mongo.findOne(Query.query(org(org).and("_id").is(id)), PayBonusSurplus.class);
        if (s == null) throw HrException.invalid("SURPLUS_NOT_FOUND", "That surplus schedule doesn't exist.");
        if (!"SIGNED_OFF".equals(s.getStatus())) throw HrException.conflict("SURPLUS_NOT_SIGNED_OFF", "The surplus schedule needs both the finance and the chartered accountant sign-off before a bonus run can use it.");
        if (!s.getFromMonth().equals(from) || !s.getToMonth().equals(to)) throw HrException.conflict("SURPLUS_PERIOD_MISMATCH", "The schedule is for " + s.getFromMonth() + " to " + s.getToMonth() + ", not the bonus period.");
        // the sign-offs were given on figures; if the year was reopened or the ledger or rule moved since, they no longer stand
        if (!sameFigures(rebuild(c, s), s)) throw HrException.conflict("SURPLUS_STALE", "The ledger, the fiscal year or the allocable-percentage rule has changed since this schedule was signed off, so the sign-offs no longer apply. Void it and prepare it again.");
        return s;
    }

    static Map<String, Object> view(PayBonusSurplus s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId()); m.put("fromMonth", s.getFromMonth()); m.put("toMonth", s.getToMonth()); m.put("status", s.getStatus() == null ? "PREVIEW" : s.getStatus()); m.put("currency", s.getCurrency());
        List<Map<String, Object>> ls = new ArrayList<>();
        for (PayBonusSurplus.Line l : s.getLines()) {
            Map<String, Object> x = new LinkedHashMap<>(); x.put("kind", l.getKind()); x.put("accountId", l.getAccountId()); x.put("code", l.getCode()); x.put("name", l.getName()); x.put("rootType", l.getRootType()); x.put("direction", l.getDirection()); x.put("amount", l.getAmount()); x.put("reason", l.getReason()); x.put("reference", l.getReference()); ls.add(x);
        }
        m.put("lines", ls); m.put("profitFromAccounts", s.getProfitFromAccounts()); m.put("adjustmentsTotal", s.getAdjustmentsTotal()); m.put("adjustedProfit", s.getAdjustedProfit());
        m.put("allocablePct", s.getAllocablePct()); m.put("allocableSurplus", s.getAllocableSurplus()); m.put("rules", s.getRules()); m.put("createdBy", s.getCreatedBy()); m.put("createdAt", s.getCreatedAt());
        m.put("financeSignedBy", s.getFinanceSignedBy()); m.put("financeSignedName", s.getFinanceSignedName()); m.put("financeSignedAt", s.getFinanceSignedAt());
        m.put("caSignedBy", s.getCaSignedBy()); m.put("caSignedName", s.getCaSignedName()); m.put("caSignedAt", s.getCaSignedAt());
        m.put("limits", "Balances are read from the ledger of a closed fiscal year; adjustments are typed with their reason and document and are only as good as that document. The allocable percentage comes from the BONUS_SURPLUS rule on file, which is not shipped: it must be added from the official text. This schedule is not a legal opinion; finance and the chartered accountant sign it off.");
        return m;
    }
}
