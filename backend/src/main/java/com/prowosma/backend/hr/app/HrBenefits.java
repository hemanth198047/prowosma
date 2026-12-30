package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Benefits and insurance administration (HR-019): plans, eligibility, enrolment with dependants, the roster and cost for the insurer, renewal dates and claim tracking.
 * Amounts are BigDecimal. Nothing here pays anyone or deducts from pay: the monthly costs are for HR's budget and the insurer's roster, and payroll does not read them.
 */
@Service
public class HrBenefits {
    static final Set<String> TYPES = Set.of("HEALTH_INSURANCE", "LIFE_INSURANCE", "ACCIDENT_INSURANCE", "MEAL", "TRANSPORT", "WELLNESS", "OTHER");
    static final Set<String> INSURANCE = Set.of("HEALTH_INSURANCE", "LIFE_INSURANCE", "ACCIDENT_INSURANCE");
    static final Set<String> CLAIM_STATUS = Set.of("SUBMITTED", "WITH_INSURER", "APPROVED", "REJECTED", "SETTLED");
    /** Where a claim may go next; settled and rejected are final. */
    static final Map<String, Set<String>> NEXT = Map.of(
            "SUBMITTED", Set.of("WITH_INSURER", "APPROVED", "REJECTED"),
            "WITH_INSURER", Set.of("APPROVED", "REJECTED"),
            "APPROVED", Set.of("SETTLED", "REJECTED"),
            "REJECTED", Set.of(), "SETTLED", Set.of());
    static final BigDecimal MAX_MONEY = new BigDecimal("1000000000");

    private final MongoTemplate mongo;

    public HrBenefits(MongoTemplate mongo) { this.mongo = mongo; }

    /** A change that reaches into a month payroll has already approved needs a second administrator (PAY-012). Set by Spring; absent in a bare instance. */
    @org.springframework.beans.factory.annotation.Autowired @org.springframework.context.annotation.Lazy private HrBenefitChanges changes;

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    // ------------------------------------------------------------------ helpers

    private static String text(Object o, int max, String code, String msg, boolean required) {
        String s = o == null ? "" : String.valueOf(o).trim();
        if (required && s.isEmpty()) throw HrException.invalid(code, msg);
        if (s.length() > max) throw HrException.invalid(code, msg);
        return s.isEmpty() ? null : s;
    }

    static BigDecimal money(Object o, String field, boolean required) {
        if (o == null || String.valueOf(o).isBlank()) { if (required) throw HrException.invalid("INVALID_" + field.toUpperCase(Locale.ROOT), field + " is required."); return null; }
        try {
            BigDecimal v = new BigDecimal(String.valueOf(o).trim());
            if (v.signum() < 0 || v.compareTo(MAX_MONEY) > 0 || v.scale() > 2) throw new NumberFormatException();
            return v.setScale(2, RoundingMode.UNNECESSARY);
        } catch (RuntimeException e) { throw HrException.invalid("INVALID_" + field.toUpperCase(Locale.ROOT), field + " must be an amount of zero or more with at most two decimals."); }
    }

    private static String date(Object o, String field, boolean required) {
        if (o == null || String.valueOf(o).isBlank()) { if (required) throw HrException.invalid("INVALID_" + field.toUpperCase(Locale.ROOT), field + " is required."); return null; }
        try { return LocalDate.parse(String.valueOf(o).trim()).toString(); }
        catch (RuntimeException e) { throw HrException.invalid("INVALID_" + field.toUpperCase(Locale.ROOT), field + " must be a date as YYYY-MM-DD."); }
    }

    private HrBenefitPlan plan(String org, String id) {
        HrBenefitPlan p = id == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(id)), HrBenefitPlan.class);
        if (p == null) throw HrException.notFound("benefit plan");
        return p;
    }

    private HrEmployee employee(String org, String id) {
        HrEmployee e = id == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(id)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        return e;
    }

    private static String name(HrEmployee e) { return (e.getFirstName() + " " + e.getLastName()).trim(); }

    // ------------------------------------------------------------------ plans

    private Map<String, Object> planView(HrBenefitPlan p, boolean admin) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId()); m.put("name", p.getName()); m.put("type", p.getType()); m.put("provider", p.getProvider()); m.put("description", p.getDescription());
        m.put("currency", p.getCurrency()); m.put("coverageAmount", p.getCoverageAmount() == null ? null : p.getCoverageAmount().toPlainString());
        m.put("employeeMonthlyCost", p.getEmployeeMonthlyCost().toPlainString()); m.put("allowDependants", p.isAllowDependants()); m.put("maxDependants", p.getMaxDependants());
        m.put("eligibleEmploymentTypes", p.getEligibleEmploymentTypes()); m.put("minServiceMonths", p.getMinServiceMonths());
        m.put("prorationMode", p.getProrationMode() == null ? "DAYS" : p.getProrationMode()); m.put("prorationReason", p.getProrationReason());
        m.put("enrolFrom", p.getEnrolFrom()); m.put("enrolTo", p.getEnrolTo()); m.put("policyStart", p.getPolicyStart()); m.put("renewalDate", p.getRenewalDate()); m.put("active", p.isActive());
        if (admin) { m.put("policyNumber", p.getPolicyNumber()); m.put("employerMonthlyCost", p.getEmployerMonthlyCost().toPlainString()); }
        return m;
    }

    public Map<String, Object> savePlan(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        HrBenefitPlan p = id == null ? new HrBenefitPlan() : plan(c.org(), id);
        if (id == null) { p.setOrganizationId(c.org()); p.setCreatedAt(Instant.now()); }
        if (b.containsKey("name") || id == null) p.setName(text(b.get("name"), 120, "INVALID_NAME", "Give the plan a name (up to 120 characters).", true));
        if (b.containsKey("type") || id == null) {
            String t = String.valueOf(b.get("type"));
            if (!TYPES.contains(t)) throw HrException.invalid("INVALID_TYPE", "Type must be one of " + new TreeSet<>(TYPES) + ".");
            p.setType(t);
        }
        if (b.containsKey("provider")) p.setProvider(text(b.get("provider"), 120, "INVALID_PROVIDER", "Provider is too long.", false));
        if (b.containsKey("policyNumber")) p.setPolicyNumber(text(b.get("policyNumber"), 60, "INVALID_POLICYNUMBER", "Policy number is too long.", false));
        if (b.containsKey("description")) p.setDescription(text(b.get("description"), 1000, "INVALID_DESCRIPTION", "Description is too long.", false));
        if (b.containsKey("currency")) { String cur = String.valueOf(b.get("currency")).trim().toUpperCase(Locale.ROOT); if (!cur.matches("[A-Z]{3}")) throw HrException.invalid("INVALID_CURRENCY", "Currency must be a three-letter code."); p.setCurrency(cur); }
        if (b.containsKey("coverageAmount")) p.setCoverageAmount(money(b.get("coverageAmount"), "coverageAmount", false));
        if (b.containsKey("employeeMonthlyCost")) p.setEmployeeMonthlyCost(Optional.ofNullable(money(b.get("employeeMonthlyCost"), "employeeMonthlyCost", false)).orElse(BigDecimal.ZERO.setScale(2)));
        if (b.containsKey("employerMonthlyCost")) p.setEmployerMonthlyCost(Optional.ofNullable(money(b.get("employerMonthlyCost"), "employerMonthlyCost", false)).orElse(BigDecimal.ZERO.setScale(2)));
        if (b.containsKey("eligibleEmploymentTypes")) {
            List<String> types = new ArrayList<>();
            if (b.get("eligibleEmploymentTypes") instanceof List<?> l) for (Object o : l) types.add(String.valueOf(o));
            p.setEligibleEmploymentTypes(types);
        }
        if (b.containsKey("minServiceMonths")) {
            try { int n = Integer.parseInt(String.valueOf(b.get("minServiceMonths"))); if (n < 0 || n > 120) throw new NumberFormatException(); p.setMinServiceMonths(n); }
            catch (NumberFormatException e) { throw HrException.invalid("INVALID_MINSERVICEMONTHS", "Minimum service must be 0 to 120 months."); }
        }
        if (b.containsKey("allowDependants")) p.setAllowDependants(Boolean.parseBoolean(String.valueOf(b.get("allowDependants"))));
        if (b.containsKey("maxDependants")) {
            try { int n = Integer.parseInt(String.valueOf(b.get("maxDependants"))); if (n < 0 || n > 20) throw new NumberFormatException(); p.setMaxDependants(n); }
            catch (NumberFormatException e) { throw HrException.invalid("INVALID_MAXDEPENDANTS", "Maximum dependants must be 0 to 20."); }
        }
        if (!p.isAllowDependants()) p.setMaxDependants(0);
        if (b.containsKey("prorationMode") || b.containsKey("prorationReason") || id == null) {
            String mode = b.get("prorationMode") == null ? (p.getProrationMode() == null ? "DAYS" : p.getProrationMode()) : String.valueOf(b.get("prorationMode")).trim().toUpperCase(Locale.ROOT);
            if (!Set.of("DAYS", "FULL_PERIOD", "FIRST_DAY_ONLY").contains(mode)) throw HrException.invalid("INVALID_PRORATIONMODE", "Charging must be DAYS (by days covered), FULL_PERIOD or FIRST_DAY_ONLY.");
            String why = b.containsKey("prorationReason") ? text(b.get("prorationReason"), 300, "INVALID_PRORATIONREASON", "The reason is too long.", false) : p.getProrationReason();
            if (!mode.equals("DAYS") && why == null) throw HrException.invalid("PRORATION_REASON_REQUIRED", "Charging the full month is an exception to charging by days covered. Say why (for example, the insurer bills a whole month).");
            p.setProrationMode(mode); p.setProrationReason(mode.equals("DAYS") ? null : why);
        }
        if (b.containsKey("enrolFrom")) p.setEnrolFrom(date(b.get("enrolFrom"), "enrolFrom", false));
        if (b.containsKey("enrolTo")) p.setEnrolTo(date(b.get("enrolTo"), "enrolTo", false));
        if (p.getEnrolFrom() != null && p.getEnrolTo() != null && p.getEnrolTo().compareTo(p.getEnrolFrom()) < 0) throw HrException.invalid("INVALID_WINDOW", "The enrolment window can't end before it starts.");
        if (b.containsKey("policyStart")) p.setPolicyStart(date(b.get("policyStart"), "policyStart", false));
        if (b.containsKey("renewalDate")) p.setRenewalDate(date(b.get("renewalDate"), "renewalDate", false));
        if (p.getPolicyStart() != null && p.getRenewalDate() != null && p.getRenewalDate().compareTo(p.getPolicyStart()) <= 0) throw HrException.invalid("INVALID_RENEWAL", "The renewal date must be after the policy start.");
        if (b.containsKey("active")) p.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
        p.setUpdatedAt(Instant.now());
        return planView(mongo.save(p), true);
    }

    /** Eligibility reason, or null when the person may enrol. */
    private String ineligible(HrBenefitPlan p, HrEmployee e) {
        if (!p.isActive()) return "This plan is closed.";
        if ("TERMINATED".equals(e.getStatus())) return "This person has left the company.";
        if (!p.getEligibleEmploymentTypes().isEmpty() && !p.getEligibleEmploymentTypes().contains(e.getEmploymentType())) return "This plan is not offered to your employment type.";
        if (p.getMinServiceMonths() > 0) {
            long months = ChronoUnit.MONTHS.between(LocalDate.parse(e.getJoinDate()), LocalDate.now());
            if (months < p.getMinServiceMonths()) return "You become eligible after " + p.getMinServiceMonths() + " months of service.";
        }
        return null;
    }

    private boolean windowOpen(HrBenefitPlan p) {
        String t = LocalDate.now().toString();
        return (p.getEnrolFrom() == null || p.getEnrolFrom().compareTo(t) <= 0) && (p.getEnrolTo() == null || p.getEnrolTo().compareTo(t) >= 0);
    }

    /** HR sees every plan with its enrolment count; an employee sees open plans with whether they may join and their own enrolment. */
    public List<Map<String, Object>> plans(HrContext.Ctx c) {
        HrEmployee me = c.employeeId() == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(c.employeeId())), HrEmployee.class);
        List<Map<String, Object>> out = new ArrayList<>();
        Query q = Query.query(org(c.org()));
        if (!c.admin()) q.addCriteria(Criteria.where("active").is(true));
        for (HrBenefitPlan p : mongo.find(q.with(Sort.by("name")), HrBenefitPlan.class)) {
            Map<String, Object> m = planView(p, c.admin());
            if (c.admin()) m.put("enrolled", mongo.count(Query.query(org(c.org()).and("planId").is(p.getId()).and("status").is("ACTIVE")), HrBenefitEnrolment.class));
            else {
                if (me == null) continue;
                String why = ineligible(p, me);
                m.put("eligible", why == null); m.put("reason", why); m.put("windowOpen", windowOpen(p));
                HrBenefitEnrolment en = mongo.findOne(Query.query(org(c.org()).and("planId").is(p.getId()).and("employeeId").is(me.getId()).and("status").is("ACTIVE")), HrBenefitEnrolment.class);
                m.put("enrolmentId", en == null ? null : en.getId());
            }
            out.add(m);
        }
        return out;
    }

    // ------------------------------------------------------------------ enrolment

    private Map<String, Object> enrolmentView(HrBenefitEnrolment en, HrBenefitPlan p, HrEmployee e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", en.getId()); m.put("planId", en.getPlanId()); m.put("plan", p == null ? null : p.getName()); m.put("type", p == null ? null : p.getType());
        m.put("employeeId", en.getEmployeeId()); m.put("employee", e == null ? null : name(e)); m.put("status", en.getStatus());
        m.put("startDate", en.getStartDate()); m.put("endDate", en.getEndDate());
        List<Map<String, Object>> deps = new ArrayList<>();
        for (HrBenefitEnrolment.Dependant d : en.getDependants()) deps.add(Map.of("name", d.getName(), "relationship", d.getRelationship(), "dateOfBirth", d.getDateOfBirth() == null ? "" : d.getDateOfBirth()));
        m.put("dependants", deps);
        return m;
    }

    private List<HrBenefitEnrolment.Dependant> dependants(HrBenefitPlan p, Object raw) {
        List<HrBenefitEnrolment.Dependant> out = new ArrayList<>();
        if (raw == null) return out;
        if (!(raw instanceof List<?> l)) throw HrException.invalid("INVALID_DEPENDANTS", "Dependants must be a list.");
        if (l.isEmpty()) return out;
        if (!p.isAllowDependants()) throw HrException.invalid("DEPENDANTS_NOT_ALLOWED", "This plan covers the employee only.");
        if (l.size() > p.getMaxDependants()) throw HrException.invalid("TOO_MANY_DEPENDANTS", "This plan allows up to " + p.getMaxDependants() + " dependants.");
        Set<String> seen = new HashSet<>();
        for (Object o : l) {
            if (!(o instanceof Map<?, ?> d)) throw HrException.invalid("INVALID_DEPENDANTS", "Each dependant needs a name and a relationship.");
            HrBenefitEnrolment.Dependant x = new HrBenefitEnrolment.Dependant();
            x.setName(text(d.get("name"), 100, "INVALID_DEPENDANT_NAME", "Each dependant needs a name (up to 100 characters).", true));
            x.setRelationship(text(d.get("relationship"), 40, "INVALID_RELATIONSHIP", "Each dependant needs a relationship, such as spouse or child.", true));
            x.setDateOfBirth(date(d.get("dateOfBirth"), "dateOfBirth", false));
            if (x.getDateOfBirth() != null && x.getDateOfBirth().compareTo(LocalDate.now().toString()) > 0) throw HrException.invalid("INVALID_DATEOFBIRTH", "A dependant's date of birth can't be in the future.");
            if (!seen.add((x.getName() + "|" + x.getRelationship()).toLowerCase(Locale.ROOT))) throw HrException.invalid("DUPLICATE_DEPENDANT", "The same dependant is listed twice.");
            out.add(x);
        }
        return out;
    }

    /** An employee enrols themselves (inside the window, if eligible); HR can enrol anyone eligible at any time. One active enrolment per person per plan. */
    public Map<String, Object> enrol(HrContext.Ctx c, String planId, Map<String, Object> b) { return enrolInternal(c, planId, b, true); }

    /** The same as {@link #enrol} for a change a second administrator has approved: the back-dating check is already done. */
    public Map<String, Object> enrolApproved(HrContext.Ctx c, String planId, Map<String, Object> b) { return enrolInternal(c, planId, b, false); }

    /** Throws when the person could not join this plan; used when a back-dated request is made. */
    public void requireEligible(HrContext.Ctx c, String planId, String employeeId) {
        HrBenefitPlan p = plan(c.org(), planId);
        String why = ineligible(p, employee(c.org(), employeeId));
        if (why != null) throw HrException.conflict("NOT_ELIGIBLE", why);
    }

    private Map<String, Object> enrolInternal(HrContext.Ctx c, String planId, Map<String, Object> b, boolean checkBackdating) {
        HrBenefitPlan p = plan(c.org(), planId);
        String target = b.get("employeeId") == null ? c.employeeId() : String.valueOf(b.get("employeeId"));
        if (target == null) throw HrException.notFound("employee record");
        boolean self = target.equals(c.employeeId());
        if (!self) c.requireAdmin();
        HrEmployee e = employee(c.org(), target);
        String why = ineligible(p, e);
        if (why != null) throw HrException.conflict("NOT_ELIGIBLE", why);
        if (!c.admin() && !windowOpen(p)) throw HrException.conflict("WINDOW_CLOSED", "Enrolment for this plan is not open. Ask HR.");
        HrBenefitEnrolment en = new HrBenefitEnrolment();
        en.setOrganizationId(c.org()); en.setPlanId(p.getId()); en.setEmployeeId(e.getId());
        en.setStartDate(date(b.get("startDate"), "startDate", false) == null ? LocalDate.now().toString() : date(b.get("startDate"), "startDate", false));
        if (!c.admin() && !en.getStartDate().equals(LocalDate.now().toString())) throw HrException.invalid("INVALID_STARTDATE", "Cover starts today when you enrol yourself. Ask HR for another date.");
        if (checkBackdating && changes != null) changes.guard(c, e.getId(), en.getStartDate(), null);
        en.setDependants(dependants(p, b.get("dependants")));
        en.setEnrolledBy(c.email()); en.setCreatedAt(Instant.now());
        // one active cover per person per plan: a guard record whose id is the combination, so two requests at once cannot both get in
        String guard = c.org() + ":" + p.getId() + ":" + e.getId();
        try { mongo.insert(new org.bson.Document("_id", guard).append("organizationId", c.org()), "hr_benefit_active"); }
        catch (DuplicateKeyException d) { throw HrException.conflict("ALREADY_ENROLLED", "Already enrolled in this plan."); }
        try { mongo.save(en); }
        catch (RuntimeException x) { mongo.remove(Query.query(Criteria.where("_id").is(guard)), "hr_benefit_active"); throw x; }
        return enrolmentView(en, p, e);
    }

    private HrBenefitEnrolment enrolment(HrContext.Ctx c, String id) {
        HrBenefitEnrolment en = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrBenefitEnrolment.class);
        if (en == null || (!c.admin() && !en.getEmployeeId().equals(c.employeeId()))) throw HrException.notFound("enrolment");
        return en;
    }

    public Map<String, Object> end(HrContext.Ctx c, String id, Map<String, Object> b) { return endInternal(c, id, b, true); }

    public Map<String, Object> endApproved(HrContext.Ctx c, String id, Map<String, Object> b) { return endInternal(c, id, b, false); }

    /** Takes cover back as if it never started (a second administrator approved it). The one-per-person guard is released. */
    void cancelApproved(HrContext.Ctx c, String id) {
        HrBenefitEnrolment en = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrBenefitEnrolment.class);
        if (en == null) throw HrException.notFound("enrolment");
        if ("CANCELLED".equals(en.getStatus())) return;
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org()).and("status").in("ACTIVE", "ENDED")), new Update().set("status", "CANCELLED").set("endedBy", c.email()), HrBenefitEnrolment.class);
        if ("ACTIVE".equals(en.getStatus())) mongo.remove(Query.query(Criteria.where("_id").is(c.org() + ":" + en.getPlanId() + ":" + en.getEmployeeId())), "hr_benefit_active");
    }

    HrBenefitEnrolment enrolmentFor(String org, String id) { return mongo.findOne(Query.query(org(org).and("_id").is(id)), HrBenefitEnrolment.class); }

    private Map<String, Object> endInternal(HrContext.Ctx c, String id, Map<String, Object> b, boolean checkBackdating) {
        HrBenefitEnrolment en = enrolment(c, id);
        String on = date(b == null ? null : b.get("date"), "date", false);
        if (on == null) on = LocalDate.now().toString();
        if (!c.admin() && !on.equals(LocalDate.now().toString())) throw HrException.invalid("INVALID_DATE", "Cover ends today when you end it yourself. Ask HR for another date.");
        if (on.compareTo(en.getStartDate()) < 0) throw HrException.invalid("INVALID_DATE", "Cover can't end before it starts.");
        if (checkBackdating && changes != null && "ACTIVE".equals(en.getStatus())) changes.guard(c, en.getEmployeeId(), on, en.getPlanId());
        long n = mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org()).and("status").is("ACTIVE")),
                new Update().set("status", "ENDED").set("endDate", on).set("endedBy", c.email()), HrBenefitEnrolment.class).getModifiedCount();
        if (n == 0) throw HrException.conflict("ALREADY_ENDED", "This cover has already ended.");
        mongo.remove(Query.query(Criteria.where("_id").is(c.org() + ":" + en.getPlanId() + ":" + en.getEmployeeId())), "hr_benefit_active");
        return enrolmentView(enrolment(c, id), plan(c.org(), en.getPlanId()), employee(c.org(), en.getEmployeeId()));
    }

    /** scope "mine", or "all" (HR) optionally for one plan. */
    public List<Map<String, Object>> enrolments(HrContext.Ctx c, String scope, String planId) {
        Criteria cr = org(c.org());
        if ("all".equals(scope)) { c.requireAdmin(); if (planId != null && !planId.isBlank()) cr = cr.and("planId").is(planId); }
        else { if (c.employeeId() == null) return List.of(); cr = cr.and("employeeId").is(c.employeeId()); }
        Map<String, HrBenefitPlan> plans = new HashMap<>(); Map<String, HrEmployee> emps = new HashMap<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrBenefitEnrolment en : mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(2000), HrBenefitEnrolment.class))
            out.add(enrolmentView(en, plans.computeIfAbsent(en.getPlanId(), k -> mongo.findOne(Query.query(org(c.org()).and("_id").is(k)), HrBenefitPlan.class)),
                    emps.computeIfAbsent(en.getEmployeeId(), k -> mongo.findOne(Query.query(org(c.org()).and("_id").is(k)), HrEmployee.class))));
        return out;
    }

    // ------------------------------------------------------------------ insurer roster, cost and renewals (HR only)

    /** Who is covered now, with dependants, and what the cover costs per month. This is what HR sends the insurer. */
    public Map<String, Object> roster(HrContext.Ctx c, String planId) {
        c.requireAdmin();
        HrBenefitPlan p = plan(c.org(), planId);
        List<Map<String, Object>> rows = new ArrayList<>();
        int lives = 0;
        for (HrBenefitEnrolment en : mongo.find(Query.query(org(c.org()).and("planId").is(planId).and("status").is("ACTIVE")), HrBenefitEnrolment.class)) {
            HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(en.getEmployeeId())), HrEmployee.class);
            if (e == null) continue;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("employeeNumber", e.getEmployeeNumber()); r.put("employee", name(e)); r.put("startDate", en.getStartDate());
            r.put("dependants", en.getDependants().stream().map(d -> d.getName() + " (" + d.getRelationship() + (d.getDateOfBirth() == null ? "" : ", born " + d.getDateOfBirth()) + ")").toList());
            rows.add(r); lives += 1 + en.getDependants().size();
        }
        rows.sort(Comparator.comparing(r -> String.valueOf(r.get("employeeNumber"))));
        BigDecimal people = BigDecimal.valueOf(rows.size());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("plan", p.getName()); out.put("provider", p.getProvider()); out.put("policyNumber", p.getPolicyNumber()); out.put("currency", p.getCurrency());
        out.put("enrolled", rows.size()); out.put("coveredLives", lives);
        out.put("monthlyEmployerCost", p.getEmployerMonthlyCost().multiply(people).toPlainString());
        out.put("monthlyEmployeeContribution", p.getEmployeeMonthlyCost().multiply(people).toPlainString());
        out.put("rows", rows);
        return out;
    }

    /** Plans whose renewal falls within {@code days} days (or is already past), soonest first. */
    public List<Map<String, Object>> renewals(HrContext.Ctx c, int days) {
        c.requireAdmin();
        int n = Math.max(1, Math.min(365, days));
        String limit = LocalDate.now().plusDays(n).toString();
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrBenefitPlan p : mongo.find(Query.query(org(c.org()).and("active").is(true).and("renewalDate").ne(null).lte(limit)).with(Sort.by("renewalDate")), HrBenefitPlan.class)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.getId()); m.put("name", p.getName()); m.put("provider", p.getProvider()); m.put("renewalDate", p.getRenewalDate());
            m.put("daysLeft", ChronoUnit.DAYS.between(LocalDate.now(), LocalDate.parse(p.getRenewalDate())));
            out.add(m);
        }
        return out;
    }

    // ------------------------------------------------------------------ insurance claims

    private Map<String, Object> claimView(HrBenefitClaim k, HrBenefitPlan p, HrEmployee e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", k.getId()); m.put("planId", k.getPlanId()); m.put("plan", p == null ? null : p.getName()); m.put("employeeId", k.getEmployeeId()); m.put("employee", e == null ? null : name(e));
        m.put("claimant", k.getClaimant()); m.put("amount", k.getAmount().toPlainString()); m.put("incidentDate", k.getIncidentDate()); m.put("description", k.getDescription());
        m.put("status", k.getStatus()); m.put("approvedAmount", k.getApprovedAmount() == null ? null : k.getApprovedAmount().toPlainString()); m.put("note", k.getNote());
        m.put("createdAt", k.getCreatedAt() == null ? null : k.getCreatedAt().toString());
        return m;
    }

    public Map<String, Object> fileClaim(HrContext.Ctx c, Map<String, Object> b) {
        if (c.employeeId() == null) throw HrException.notFound("employee record");
        HrBenefitEnrolment en = enrolment(c, String.valueOf(b.get("enrolmentId")));
        if (!en.getEmployeeId().equals(c.employeeId())) throw HrException.notFound("enrolment");
        HrBenefitPlan p = plan(c.org(), en.getPlanId());
        if (!INSURANCE.contains(p.getType())) throw HrException.invalid("NOT_INSURANCE", "Claims can be made only under an insurance plan.");
        String incident = date(b.get("incidentDate"), "incidentDate", true);
        if (incident.compareTo(LocalDate.now().toString()) > 0) throw HrException.invalid("INVALID_INCIDENTDATE", "The date can't be in the future.");
        if (incident.compareTo(en.getStartDate()) < 0 || (en.getEndDate() != null && incident.compareTo(en.getEndDate()) > 0))
            throw HrException.invalid("NOT_COVERED", "The date is outside the period you were covered (" + en.getStartDate() + (en.getEndDate() == null ? " onwards" : " to " + en.getEndDate()) + ").");
        BigDecimal amount = money(b.get("amount"), "amount", true);
        if (amount.signum() == 0) throw HrException.invalid("INVALID_AMOUNT", "The claim amount must be more than zero.");
        if (p.getCoverageAmount() != null && amount.compareTo(p.getCoverageAmount()) > 0) throw HrException.invalid("ABOVE_COVER", "The amount is more than the cover of " + p.getCoverageAmount().toPlainString() + " " + p.getCurrency() + ".");
        HrEmployee e = employee(c.org(), c.employeeId());
        String claimant = text(b.get("claimant"), 100, "INVALID_CLAIMANT", "Say who the claim is for.", false);
        if (claimant == null) claimant = name(e);
        else if (!claimant.equals(name(e)) && en.getDependants().stream().noneMatch(d -> d.getName().equals(String.valueOf(b.get("claimant")).trim())))
            throw HrException.invalid("NOT_COVERED", "That person isn't covered on this enrolment.");
        HrBenefitClaim k = new HrBenefitClaim();
        k.setOrganizationId(c.org()); k.setEnrolmentId(en.getId()); k.setPlanId(p.getId()); k.setEmployeeId(e.getId()); k.setClaimant(claimant);
        k.setAmount(amount); k.setIncidentDate(incident); k.setDescription(text(b.get("description"), 1000, "INVALID_DESCRIPTION", "Describe the claim (up to 1000 characters).", true));
        k.setCreatedAt(Instant.now()); k.setUpdatedAt(k.getCreatedAt());
        mongo.save(k);
        return claimView(k, p, e);
    }

    public List<Map<String, Object>> claims(HrContext.Ctx c, String scope, String status) {
        Criteria cr = org(c.org());
        if ("all".equals(scope)) c.requireAdmin();
        else { if (c.employeeId() == null) return List.of(); cr = cr.and("employeeId").is(c.employeeId()); }
        if (status != null && !status.isBlank()) cr = cr.and("status").is(status);
        Map<String, HrBenefitPlan> plans = new HashMap<>(); Map<String, HrEmployee> emps = new HashMap<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrBenefitClaim k : mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(500), HrBenefitClaim.class))
            out.add(claimView(k, plans.computeIfAbsent(k.getPlanId(), x -> mongo.findOne(Query.query(org(c.org()).and("_id").is(x)), HrBenefitPlan.class)),
                    emps.computeIfAbsent(k.getEmployeeId(), x -> mongo.findOne(Query.query(org(c.org()).and("_id").is(x)), HrEmployee.class))));
        return out;
    }

    /** HR moves a claim forward. Approved needs an approved amount (not above the claim); rejected needs a note; settled and rejected are final. */
    public Map<String, Object> decideClaim(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        HrBenefitClaim k = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrBenefitClaim.class);
        if (k == null) throw HrException.notFound("claim");
        if (k.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't decide your own claim. Another HR administrator must.");
        String to = String.valueOf(b.get("status"));
        if (!CLAIM_STATUS.contains(to)) throw HrException.invalid("INVALID_STATUS", "Status must be one of " + new TreeSet<>(CLAIM_STATUS) + ".");
        if (!NEXT.getOrDefault(k.getStatus(), Set.of()).contains(to)) throw HrException.conflict("INVALID_MOVE", "A claim that is " + k.getStatus() + " can't become " + to + ".");
        String note = text(b.get("note"), 500, "INVALID_NOTE", "Keep the note under 500 characters.", false);
        BigDecimal approved = k.getApprovedAmount();
        if ("APPROVED".equals(to)) {
            approved = money(b.get("approvedAmount"), "approvedAmount", true);
            if (approved.compareTo(k.getAmount()) > 0) throw HrException.invalid("ABOVE_CLAIM", "The approved amount can't be more than the amount claimed.");
        }
        if ("REJECTED".equals(to) && note == null) throw HrException.invalid("NOTE_REQUIRED", "Say why it is being rejected.");
        Update u = new Update().set("status", to).set("decidedBy", c.email()).set("updatedAt", Instant.now());
        if (note != null) u.set("note", note);
        if (approved != null) u.set("approvedAmount", approved);
        long n = mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org()).and("status").is(k.getStatus())), u, HrBenefitClaim.class).getModifiedCount();
        if (n == 0) throw HrException.conflict("CHANGED", "This claim was changed by someone else. Reload and try again.");
        HrBenefitClaim fresh = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrBenefitClaim.class);
        return claimView(fresh, plan(c.org(), fresh.getPlanId()), employee(c.org(), fresh.getEmployeeId()));
    }
}
