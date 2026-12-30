package com.prowosma.backend.hr.payroll;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** PAY-017: effective-dated declaration rules, and the reconciliation of what was declared, verified, applied and used in payroll. */
@Service
public class HrDeclRules {
    private final MongoTemplate mongo;
    private final HrPayroll pay;

    public HrDeclRules(MongoTemplate mongo, @Lazy HrPayroll pay) { this.mongo = mongo; this.pay = pay; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String t(Object o) { return o == null ? "" : String.valueOf(o).trim(); }

    private PayDeclRule load(String org, String id) {
        PayDeclRule r = mongo.findOne(Query.query(org(org).and("_id").is(id)), PayDeclRule.class);
        if (r == null) throw HrException.notFound("declaration rule");
        return r;
    }

    public Map<String, Object> add(HrContext.Ctx c, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        PayDeclRule r = new PayDeclRule(); r.setOrganizationId(c.org()); r.setJurisdiction(t(b.get("jurisdiction")).isEmpty() ? "IN" : t(b.get("jurisdiction")).toUpperCase(Locale.ROOT));
        try { r.setTaxYear(Integer.parseInt(t(b.get("taxYear")))); if (r.getTaxYear() < 2000 || r.getTaxYear() > 2100) throw new NumberFormatException(); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_TAX_YEAR", "taxYear is the year the tax year starts in, such as 2026 for 2026-27."); }
        r.setRegime(t(b.get("regime")).toUpperCase(Locale.ROOT));
        if (!r.getRegime().equals("NEW") && !r.getRegime().equals("OLD")) throw HrException.invalid("INVALID_REGIME", "regime is NEW or OLD.");
        r.setCategory(t(b.get("category")).toUpperCase(Locale.ROOT));
        if (r.getCategory().isEmpty() || r.getCategory().length() > 60) throw HrException.invalid("INVALID_CATEGORY", "Enter the category exactly as employees will declare it (at most 60 characters).");
        r.setNoLimit(Boolean.parseBoolean(t(b.get("noLimit"))));
        if (r.isNoLimit() == !t(b.get("limitAmount")).isEmpty()) throw HrException.invalid("LIMIT_REQUIRED", "Give the limit from the official text, or noLimit:true if the text sets none. A limit is never assumed.");
        if (!r.isNoLimit()) { try { BigDecimal v = new BigDecimal(t(b.get("limitAmount"))); if (v.signum() < 0) throw new NumberFormatException(); r.setLimitAmount(v); } catch (RuntimeException e) { throw HrException.invalid("INVALID_LIMIT", "limitAmount must be a number that isn't negative."); } }
        r.setReducesTaxableIncome(Boolean.parseBoolean(t(b.get("reducesTaxableIncome"))));
        r.setProvision(t(b.get("provision"))); r.setSourceTitle(t(b.get("sourceTitle"))); r.setSourceUrl(t(b.get("sourceUrl"))); r.setVerifiedOn(t(b.get("verifiedOn")));
        if (r.getProvision().length() < 2 || r.getProvision().length() > 200) throw HrException.invalid("PROVISION_REQUIRED", "Name the provision of the official text this comes from (for example the section and sub-section).");
        if (r.getSourceTitle().length() < 3 || r.getSourceTitle().length() > 200) throw HrException.invalid("SOURCE_REQUIRED", "Give the title of the official document.");
        if (!r.getSourceUrl().startsWith("https://") || r.getSourceUrl().length() > 500) throw HrException.invalid("SOURCE_URL", "Give the https address of the official text.");
        try { if (LocalDate.parse(r.getVerifiedOn()).isAfter(LocalDate.now())) throw new RuntimeException(); } catch (RuntimeException e) { throw HrException.invalid("VERIFIED_ON", "verifiedOn is the date somebody checked the text, yyyy-mm-dd, not in the future."); }
        if (mongo.exists(Query.query(org(c.org()).and("jurisdiction").is(r.getJurisdiction()).and("taxYear").is(r.getTaxYear()).and("regime").is(r.getRegime()).and("category").is(r.getCategory()).and("status").in("DRAFT", "ACCEPTED")), PayDeclRule.class))
            throw HrException.conflict("RULE_EXISTS", "There is already a rule for that category, regime and tax year. Void it first to replace it.");
        r.setCreatedBy(c.email()); r.setCreatedAt(Instant.now());
        return view(mongo.insert(r));
    }

    public Map<String, Object> accept(HrContext.Ctx c, String id, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        PayDeclRule r = load(c.org(), id);
        if (!"DRAFT".equals(r.getStatus())) throw HrException.conflict("NOT_DRAFT", "Only a draft rule can be accepted.");
        String role = t(b.get("role")).toUpperCase(Locale.ROOT), name = t(b.get("name")), ref = t(b.get("acceptanceTestRef"));
        if (!role.equals("PAYROLL") && !role.equals("CHARTERED_ACCOUNTANT")) throw HrException.invalid("INVALID_ROLE", "role is PAYROLL or CHARTERED_ACCOUNTANT.");
        if (name.length() < 2 || name.length() > 120) throw HrException.invalid("INVALID_NAME", "Give the name of the person or firm who ran the test.");
        if (ref.length() < 3 || ref.length() > 200) throw HrException.invalid("TEST_REFERENCE", "Give the reference of the acceptance test (the sheet or document where the worked examples were checked).");
        if (!Boolean.parseBoolean(t(b.get("confirmTested")))) throw HrException.invalid("CONFIRM_REQUIRED", "Confirm that worked examples for this rule were calculated by hand and match.");
        if (c.email().equals(r.getCreatedBy())) throw HrException.conflict("SECOND_PERSON", "The person who entered the rule can't accept it.");
        PayDeclRule done = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").is("DRAFT")), new Update().set("status", "ACCEPTED").set("acceptedBy", c.email()).set("acceptedName", name).set("acceptedRole", role).set("acceptanceTestRef", ref).set("acceptedAt", Instant.now()),
                org.springframework.data.mongodb.core.FindAndModifyOptions.options().returnNew(true), PayDeclRule.class);
        if (done == null) throw HrException.conflict("NOT_DRAFT", "Only a draft rule can be accepted.");
        return view(done);
    }

    public Map<String, Object> voidIt(HrContext.Ctx c, String id) {
        pay.requireAdminAccess(c);
        PayDeclRule r = load(c.org(), id);
        if ("VOID".equals(r.getStatus())) throw HrException.conflict("ALREADY_VOID", "Already void.");
        // a rule that a payslip of an approved run already used stays in the record; only its future effect ends
        mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id)), new Update().set("status", "VOID").set("voidedBy", c.email()).set("voidedAt", Instant.now()), PayDeclRule.class);
        return view(load(c.org(), id));
    }

    public List<Map<String, Object>> list(HrContext.Ctx c) {
        pay.requireAdminAccess(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayDeclRule r : mongo.find(Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "taxYear").and(Sort.by("regime", "category"))), PayDeclRule.class)) out.add(view(r));
        return out;
    }

    /** The result of applying verified declarations for one tax year and regime. */
    public record Applied(BigDecimal deduction, List<String> notes) {}

    /** Only ACCEPTED rules that reduce taxable income count; each declaration is capped at its limit. Nothing is applied for a category without such a rule. */
    public static Applied applied(MongoTemplate mongo, String org, String employeeId, int taxYear, String regime, String jurisdiction, int digits) {
        BigDecimal sum = BigDecimal.ZERO.setScale(digits); List<String> notes = new ArrayList<>();
        Map<String, BigDecimal> perCategory = new LinkedHashMap<>();
        for (PayDeclaration d : mongo.find(Query.query(org(org).and("employeeId").is(employeeId).and("status").is("VERIFIED")), PayDeclaration.class)) {
            if (!d.getYearLabel().startsWith(String.valueOf(taxYear))) continue;
            PayDeclRule r = mongo.findOne(Query.query(org(org).and("jurisdiction").is(jurisdiction).and("taxYear").is(taxYear).and("regime").is(regime).and("category").is(d.getCategory().trim().toUpperCase(Locale.ROOT)).and("status").is("ACCEPTED")), PayDeclRule.class);
            if (r == null || !r.isReducesTaxableIncome() || d.getVerifiedAmount() == null) continue;
            perCategory.merge(r.getCategory(), d.getVerifiedAmount(), BigDecimal::add);
        }
        for (Map.Entry<String, BigDecimal> en : perCategory.entrySet()) {
            PayDeclRule r = mongo.findOne(Query.query(org(org).and("jurisdiction").is(jurisdiction).and("taxYear").is(taxYear).and("regime").is(regime).and("category").is(en.getKey()).and("status").is("ACCEPTED")), PayDeclRule.class);
            BigDecimal v = r.isNoLimit() ? en.getValue() : en.getValue().min(r.getLimitAmount());
            sum = sum.add(v); notes.add(en.getKey() + " " + v.toPlainString() + (v.compareTo(en.getValue()) < 0 ? " (capped from " + en.getValue().toPlainString() + ")" : ""));
        }
        return new Applied(sum, notes);
    }

    private static Criteria org2(String o) { return org(o); }

    /** For one person and tax year: every declaration, whether the engine applies it, and why not. The tax computed for the person's regime is shown with it. */
    public Map<String, Object> reconcile(HrContext.Ctx c, String employeeId, int taxYear) {
        pay.requireAdminAccess(c);
        PayStatProfile pr = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + employeeId)), PayStatProfile.class);
        String regime = pr == null || pr.getTaxRegime() == null ? "NONE" : pr.getTaxRegime();
        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal declared = BigDecimal.ZERO, verified = BigDecimal.ZERO;
        for (PayDeclaration d : mongo.find(Query.query(org(c.org()).and("employeeId").is(employeeId)).with(Sort.by("createdAt")), PayDeclaration.class)) {
            if (!d.getYearLabel().startsWith(String.valueOf(taxYear))) continue;
            Map<String, Object> m = new LinkedHashMap<>(); m.put("declarationId", d.getId()); m.put("category", d.getCategory()); m.put("status", d.getStatus()); m.put("declaredAmount", d.getDeclaredAmount()); m.put("verifiedAmount", d.getVerifiedAmount());
            m.put("proofs", d.getProofs() == null ? 0 : d.getProofs().size());
            String why; String state = "NOT_APPLIED";
            if (!"VERIFIED".equals(d.getStatus())) why = "NOT_VERIFIED";
            else if (regime.equals("NONE")) why = "NO_REGIME";
            else {
                PayDeclRule r = mongo.findOne(Query.query(org(c.org()).and("jurisdiction").is("IN").and("taxYear").is(taxYear).and("regime").is(regime).and("category").is(d.getCategory().trim().toUpperCase(Locale.ROOT)).and("status").in("ACCEPTED", "DRAFT")), PayDeclRule.class);
                if (r == null) why = "NO_RULE";
                else if (!"ACCEPTED".equals(r.getStatus())) why = "RULE_NOT_ACCEPTED";
                else if (!r.isReducesTaxableIncome()) why = "RULE_DOES_NOT_REDUCE_TAX";
                else if (!regime.equals("NEW")) why = "REGIME_NOT_COMPUTED";      // payroll computes the new regime only
                else { state = "APPLIED"; why = r.isNoLimit() ? "NO_LIMIT" : "LIMIT_" + r.getLimitAmount().toPlainString(); }
            }
            m.put("state", state); m.put("reason", why); rows.add(m);
            if (d.getDeclaredAmount() != null) declared = declared.add(d.getDeclaredAmount()); if (d.getVerifiedAmount() != null) verified = verified.add(d.getVerifiedAmount());
        }
        Map<String, Object> out = new LinkedHashMap<>(); out.put("employeeId", employeeId); out.put("taxYear", taxYear); out.put("regime", regime); out.put("rows", rows);
        out.put("declaredTotal", declared); out.put("verifiedTotal", verified);
        int digits = com.prowosma.backend.accounting.core.AccMoney.digits(pay.currencyOf(c.org()));
        Applied a = applied(mongo, c.org(), employeeId, taxYear, regime.equals("OLD") ? "OLD" : "NEW", "IN", digits);
        out.put("deductionAppliedNow", a.deduction()); out.put("deductionNotes", a.notes());
        List<Map<String, Object>> used = new ArrayList<>();
        for (Payslip p : mongo.find(Query.query(org(c.org()).and("employeeId").is(employeeId).and("month").gte(taxYear + "-04").lte((taxYear + 1) + "-03")).with(Sort.by("month")), Payslip.class))
            if (p.getDeclarationDeduction() != null) { Map<String, Object> u = new LinkedHashMap<>(); u.put("month", p.getMonth()); u.put("declarationDeduction", p.getDeclarationDeduction()); used.add(u); }
        out.put("usedInPayslips", used);
        BigDecimal last = used.isEmpty() ? null : (BigDecimal) used.get(used.size() - 1).get("declarationDeduction");
        out.put("matchesLastPayslip", last == null ? null : last.compareTo(a.deduction()) == 0);
        out.put("note", "A declaration changes the tax only when an accepted rule for its category, regime and tax year says it reduces taxable income. This is a record of the rules entered from the authority's text, not tax advice.");
        return out;
    }

    static Map<String, Object> view(PayDeclRule r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId()); m.put("jurisdiction", r.getJurisdiction()); m.put("taxYear", r.getTaxYear()); m.put("regime", r.getRegime()); m.put("category", r.getCategory()); m.put("limitAmount", r.getLimitAmount()); m.put("noLimit", r.isNoLimit());
        m.put("reducesTaxableIncome", r.isReducesTaxableIncome()); m.put("provision", r.getProvision()); m.put("sourceTitle", r.getSourceTitle()); m.put("sourceUrl", r.getSourceUrl()); m.put("verifiedOn", r.getVerifiedOn()); m.put("status", r.getStatus());
        m.put("createdBy", r.getCreatedBy()); m.put("createdAt", r.getCreatedAt()); m.put("acceptedBy", r.getAcceptedBy()); m.put("acceptedName", r.getAcceptedName()); m.put("acceptedRole", r.getAcceptedRole()); m.put("acceptanceTestRef", r.getAcceptanceTestRef()); m.put("acceptedAt", r.getAcceptedAt());
        return m;
    }
}
