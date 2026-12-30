package com.prowosma.backend.hr.app;

import com.prowosma.backend.approvals.ApprovalCase;
import com.prowosma.backend.approvals.ApprovalHandler;
import com.prowosma.backend.approvals.ApprovalHub;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrBenefitEnrolment;
import com.prowosma.backend.hr.model.HrBenefitPlan;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.payroll.HrPayroll;
import com.prowosma.backend.hr.payroll.PayBenefitChange;
import com.prowosma.backend.hr.payroll.PayBenefitTaxRule;
import com.prowosma.backend.hr.payroll.PayrollRun;
import com.prowosma.backend.hr.payroll.Payslip;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.*;

/**
 * PAY-012: a benefit enrolment or end date that reaches back into a month payroll has already approved. Closed months are never rewritten. The change waits for a second
 * administrator; once approved, the cover is changed and one visible catch-up (or refund) line per closed month is added to the first month still open. Also holds the dated
 * rules that say how the company's share of each benefit type is taxed (official source, date checked, payroll or accountant sign-off).
 */
@Service
public class HrBenefitChanges implements ApprovalHandler {
    private static final List<String> LIVE = List.of("SUBMITTING", "PENDING_APPROVAL", "APPLYING");
    private static final Set<String> TREATMENTS = Set.of("TAXABLE", "NON_TAXABLE", "PARTLY_EXEMPT");
    private final MongoTemplate mongo;
    private final HrPayroll pay;
    private final HrBenefits benefits;
    private final ApprovalHub hub;

    public HrBenefitChanges(MongoTemplate mongo, @Lazy HrPayroll pay, @Lazy HrBenefits benefits, @Lazy ApprovalHub hub) {
        this.mongo = mongo; this.pay = pay; this.benefits = benefits; this.hub = hub;
    }

    @Override public String module() { return "BENEFIT_CHANGE"; }
    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String clean(Object o) { return o == null ? null : String.valueOf(o).trim().isEmpty() ? null : String.valueOf(o).trim(); }
    private static LocalDate date(Object raw, String what) {
        try { return LocalDate.parse(String.valueOf(raw).trim()); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", "Give " + what + " as yyyy-mm-dd."); }
    }
    private HrContext.Ctx system(String org, String by) { return new HrContext.Ctx(org, by == null ? "system" : by, true, null, true); }
    private HrEmployee employee(String org, String id) {
        HrEmployee e = id == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(id)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        return e;
    }
    private HrBenefitPlan plan(String org, String id) {
        HrBenefitPlan p = id == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(id)), HrBenefitPlan.class);
        if (p == null) throw HrException.notFound("benefit plan");
        return p;
    }
    private PayBenefitChange load(String org, String id) {
        PayBenefitChange r = mongo.findOne(Query.query(org(org).and("_id").is(id)), PayBenefitChange.class);
        if (r == null) throw HrException.notFound("benefit change");
        return r;
    }

    // ───────────────────────── what a month already charged ─────────────────────────
    /** True when the person has a payslip in an approved or posted run for the month whose run charged benefits. */
    private boolean charged(String org, String employeeId, YearMonth ym) {
        Set<String> runIds = new HashSet<>();
        for (Payslip p : mongo.find(Query.query(org(org).and("employeeId").is(employeeId).and("month").is(ym.toString())), Payslip.class)) runIds.add(p.getRunId());
        if (runIds.isEmpty()) return false;
        for (PayrollRun r : mongo.find(Query.query(Criteria.where("_id").in(runIds).and("status").in("APPROVED", "POSTED")), PayrollRun.class))
            if (r.getBenefitsStamp() != null && !r.getBenefitsStamp().isEmpty()) return true;
        return false;
    }

    /** The months a change reaches that were already approved and had benefits charged. Months from the start to this month, or for an end date those with cover left after it. */
    List<YearMonth> closedMonths(String org, String employeeId, LocalDate from, boolean isEnd) {
        List<YearMonth> out = new ArrayList<>();
        YearMonth now = YearMonth.now(ZoneOffset.UTC);
        for (YearMonth m = YearMonth.from(from); !m.isAfter(now); m = m.plusMonths(1)) {
            if (isEnd && !from.isBefore(m.atEndOfMonth())) continue;
            if (!pay.inputMonthOpen(org, employeeId, m) && charged(org, employeeId, m)) out.add(m);
        }
        return out;
    }

    /** Called by the direct enrol and end paths: a change that reaches an approved month has to go through a request instead. */
    void guard(HrContext.Ctx c, String employeeId, String dateText, String planIdForEnd) {
        List<YearMonth> months = closedMonths(c.org(), employeeId, LocalDate.parse(dateText), planIdForEnd != null);
        if (!months.isEmpty())
            throw HrException.conflict("BACKDATED_NEEDS_APPROVAL", "This reaches back into " + months.get(0) + (months.size() > 1 ? " and " + (months.size() - 1) + " more approved month(s)" : "") + ", which payroll has already approved. Ask for a back-dated change instead: a second administrator approves it and the difference is added to the first open month.");
    }

    private List<PayBenefitChange.Item> items(String org, PayBenefitChange ch, HrEmployee e, HrBenefitPlan plan, List<YearMonth> months) {
        String cur = pay.currencyFor(org);
        if (plan.getCurrency() != null && !plan.getCurrency().equals(cur)) throw HrException.conflict("BENEFIT_CURRENCY", "The benefit plan is priced in " + plan.getCurrency() + " but payroll is in " + cur + ".");
        List<HrBenefitEnrolment> before = mongo.find(Query.query(org(org).and("employeeId").is(e.getId()).and("planId").is(plan.getId()).and("status").ne("CANCELLED")), HrBenefitEnrolment.class);
        List<HrBenefitEnrolment> after = new ArrayList<>();
        if ("ENROL".equals(ch.getKind())) {
            after.addAll(before);
            HrBenefitEnrolment n = new HrBenefitEnrolment(); n.setPlanId(plan.getId()); n.setEmployeeId(e.getId()); n.setStartDate(ch.getDate()); n.setStatus("ACTIVE"); after.add(n);
        } else {
            for (HrBenefitEnrolment en : before) {
                if (en.getId().equals(ch.getEnrolmentId())) { HrBenefitEnrolment k = new HrBenefitEnrolment(); k.setId(en.getId()); k.setPlanId(en.getPlanId()); k.setEmployeeId(en.getEmployeeId()); k.setStartDate(en.getStartDate()); k.setEndDate(ch.getDate()); k.setStatus("ENDED"); after.add(k); }
                else after.add(en);
            }
        }
        List<PayBenefitChange.Item> out = new ArrayList<>();
        for (YearMonth m : months) {
            HrPayroll.BenefitCharge b = pay.benefitCharge(cur, m, e, plan, before), a = pay.benefitCharge(cur, m, e, plan, after);
            BigDecimal de = a.employee().subtract(b.employee()), dr = a.employer().subtract(b.employer());
            if (de.signum() == 0 && dr.signum() == 0) continue;
            PayBenefitChange.Item it = new PayBenefitChange.Item();
            it.setMonth(m.toString()); it.setAdjustmentKey("benefitcatchup:" + ch.getId() + ":" + m); it.setEmployeeDelta(de); it.setEmployerDelta(dr);
            it.setBasis(m + ": " + b.eligibleDays() + " of " + b.daysInMonth() + " days charged, " + a.eligibleDays() + " now covered; employee " + b.employee().toPlainString() + " to " + a.employee().toPlainString() + ", company " + b.employer().toPlainString() + " to " + a.employer().toPlainString() + " (" + a.mode().toLowerCase(Locale.ROOT).replace('_', ' ') + ")");
            out.add(it);
        }
        return out;
    }

    private PayBenefitChange draft(HrContext.Ctx c, Map<String, Object> b, boolean forPreview) {
        c.requireAdmin();
        String kind = clean(b.get("kind")) == null ? "" : clean(b.get("kind")).toUpperCase(Locale.ROOT);
        if (!kind.equals("ENROL") && !kind.equals("END")) throw HrException.invalid("INVALID_KIND", "Say whether this enrols someone (ENROL) or ends cover (END).");
        PayBenefitChange ch = new PayBenefitChange(); ch.setId(UUID.randomUUID().toString()); ch.setOrganizationId(c.org()); ch.setKind(kind); ch.setRequestedBy(c.email()); ch.setCreatedAt(Instant.now());
        LocalDate d = date(b.get("date"), kind.equals("ENROL") ? "the day cover starts" : "the day cover ends");
        if (d.isAfter(LocalDate.now(ZoneOffset.UTC))) throw HrException.invalid("NOT_BACKDATED", "That date isn't in the past. Enrol or end the cover directly.");
        ch.setDate(d.toString());
        String reason = clean(b.get("reason"));
        if (!forPreview && (reason == null || reason.length() < 3 || reason.length() > 500)) throw HrException.invalid("REASON_REQUIRED", "Say why the cover is being back-dated (3 to 500 characters).");
        ch.setReason(reason);
        if (kind.equals("ENROL")) {
            ch.setEmployeeId(clean(b.get("employeeId"))); employee(c.org(), ch.getEmployeeId());
            ch.setPlanId(clean(b.get("planId"))); benefits.requireEligible(c, ch.getPlanId(), ch.getEmployeeId());
            if (mongo.exists(Query.query(org(c.org()).and("planId").is(ch.getPlanId()).and("employeeId").is(ch.getEmployeeId()).and("status").is("ACTIVE")), HrBenefitEnrolment.class))
                throw HrException.conflict("ALREADY_ENROLLED", "This person is already enrolled in this plan. End that cover first, or ask to change its end date.");
            if (b.get("dependants") instanceof List<?> l) for (Object o : l) if (o instanceof Map<?, ?> m) { HrBenefitEnrolment.Dependant dep = new HrBenefitEnrolment.Dependant(); dep.setName(clean(m.get("name"))); dep.setRelationship(clean(m.get("relationship"))); dep.setDateOfBirth(clean(m.get("dateOfBirth"))); ch.getDependants().add(dep); }
        } else {
            HrBenefitEnrolment en = benefits.enrolmentFor(c.org(), clean(b.get("enrolmentId")));
            if (en == null) throw HrException.notFound("enrolment");
            if (!"ACTIVE".equals(en.getStatus())) throw HrException.conflict("ALREADY_ENDED", "This cover has already ended.");
            if (d.toString().compareTo(en.getStartDate()) < 0) throw HrException.invalid("INVALID_DATE", "Cover can't end before it starts.");
            ch.setEnrolmentId(en.getId()); ch.setEmployeeId(en.getEmployeeId()); ch.setPlanId(en.getPlanId());
        }
        ch.setPlanName(plan(c.org(), ch.getPlanId()).getName());
        return ch;
    }

    private List<PayBenefitChange.Item> reach(String org, PayBenefitChange ch) {
        HrEmployee e = employee(org, ch.getEmployeeId());
        List<YearMonth> months = closedMonths(org, ch.getEmployeeId(), LocalDate.parse(ch.getDate()), "END".equals(ch.getKind()));
        return months.isEmpty() ? List.of() : items(org, ch, e, plan(org, ch.getPlanId()), months);
    }

    // ───────────────────────── requests ─────────────────────────
    public Map<String, Object> preview(HrContext.Ctx c, Map<String, Object> b) {
        PayBenefitChange ch = draft(c, b, true);
        ch.setCatchUp(reach(c.org(), ch));
        return view(ch, employee(c.org(), ch.getEmployeeId()), true);
    }

    public Map<String, Object> request(HrContext.Ctx c, Map<String, Object> b) {
        PayBenefitChange ch = draft(c, b, false);
        HrEmployee e = employee(c.org(), ch.getEmployeeId());
        if (closedMonths(c.org(), ch.getEmployeeId(), LocalDate.parse(ch.getDate()), "END".equals(ch.getKind())).isEmpty())
            throw HrException.conflict("NOT_BACKDATED", "This doesn't reach any month payroll has already approved. " + ("ENROL".equals(ch.getKind()) ? "Enrol" : "End the cover") + " directly instead.");
        ch.setCatchUp(reach(c.org(), ch));
        ch.setStatus("SUBMITTING"); ch.setSlotKey(c.org() + ":" + ch.getEmployeeId() + ":" + ch.getPlanId());
        ch.setVersion(versionOf(c.org(), ch));
        try { mongo.insert(ch); } catch (DuplicateKeyException ex) { throw HrException.conflict("ALREADY_REQUESTED", "There is already a live back-dated change for this person and plan. Cancel it first."); }
        try {
            ApprovalCase made = hub.create(spec(c, ch, e));
            mongo.updateFirst(Query.query(Criteria.where("_id").is(ch.getId()).and("status").is("SUBMITTING")), new Update().set("status", "PENDING_APPROVAL").set("approvalId", made.getId()), PayBenefitChange.class);
        } catch (RuntimeException ex) {
            mongo.remove(Query.query(Criteria.where("_id").is(ch.getId()).and("status").is("SUBMITTING")), PayBenefitChange.class);
            throw ex;
        }
        return view(load(c.org(), ch.getId()), e, false);
    }

    private ApprovalHub.Spec spec(HrContext.Ctx c, PayBenefitChange ch, HrEmployee e) {
        String me = c.email().toLowerCase(Locale.ROOT), self = e.getWorkEmail() == null ? "" : e.getWorkEmail().toLowerCase(Locale.ROOT);
        List<String> admins = new ArrayList<>();
        for (String a : hub.admins(c.org())) if (!a.equals(me) && !a.equals(self)) admins.add(a);
        if (admins.isEmpty()) throw HrException.conflict("NO_APPROVER", "A back-dated benefit change needs a second administrator, other than you and the person. Add another administrator.");
        ApprovalHub.Spec s = new ApprovalHub.Spec();
        s.org = c.org(); s.module = "BENEFIT_CHANGE"; s.type = "BENEFIT_BACKDATED"; s.sourceId = ch.getId(); s.version = ch.getVersion(); s.requestedBy = c.email();
        s.title = ("ENROL".equals(ch.getKind()) ? "Back-dated cover from " : "Back-dated end of cover on ") + ch.getDate() + ": " + ch.getPlanName() + " for " + (e.getFirstName() + " " + e.getLastName()).trim();
        s.summary.add(Map.of("label", "Reason", "value", ch.getReason()));
        for (PayBenefitChange.Item it : ch.getCatchUp()) s.summary.add(Map.of("label", "Closed month " + it.getMonth(), "value", it.getBasis()));
        s.summary.add(Map.of("label", "How it is paid", "value", "Closed months are not changed. A visible catch-up or refund line is added to the first open month."));
        s.stages.add(new ApprovalHub.StageSpec("Second payroll administrator", "ANY", admins));
        return s;
    }

    private String versionOf(String org, PayBenefitChange ch) {
        HrBenefitPlan plan = plan(org, ch.getPlanId());
        List<String> parts = new ArrayList<>(List.of(ch.getKind(), ch.getDate(), String.valueOf(ch.getEnrolmentId()), ch.getEmployeeId(), plan.getId(), String.valueOf(plan.getEmployeeMonthlyCost()), String.valueOf(plan.getEmployerMonthlyCost()), String.valueOf(plan.getProrationMode())));
        for (HrBenefitEnrolment en : mongo.find(Query.query(org(org).and("employeeId").is(ch.getEmployeeId()).and("planId").is(plan.getId())), HrBenefitEnrolment.class)) parts.add(en.getId() + "|" + en.getStatus() + "|" + en.getStartDate() + "|" + en.getEndDate());
        for (PayBenefitChange.Item it : ch.getCatchUp()) parts.add(it.getMonth() + "|" + it.getEmployeeDelta() + "|" + it.getEmployerDelta());
        Collections.sort(parts);
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(String.join(";", parts).getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    @Override public String currentVersion(ApprovalCase c) {
        PayBenefitChange ch = mongo.findOne(Query.query(Criteria.where("_id").is(c.getSourceId())), PayBenefitChange.class);
        if (ch == null) return "GONE";
        if ("PENDING_APPROVAL".equals(ch.getStatus()) || "SUBMITTING".equals(ch.getStatus())) {
            try { PayBenefitChange fresh = new PayBenefitChange(); fresh.setId(ch.getId()); fresh.setKind(ch.getKind()); fresh.setDate(ch.getDate()); fresh.setEnrolmentId(ch.getEnrolmentId()); fresh.setEmployeeId(ch.getEmployeeId()); fresh.setPlanId(ch.getPlanId());
                fresh.setCatchUp(reach(ch.getOrganizationId(), fresh)); return versionOf(ch.getOrganizationId(), fresh); }
            catch (HrException ex) { return "GONE"; }
        }
        return ch.getVersion();
    }

    @Override public void onApproved(ApprovalCase c) {
        PayBenefitChange ch = mongo.findAndModify(Query.query(Criteria.where("_id").is(c.getSourceId()).and("status").is("PENDING_APPROVAL")), new Update().set("status", "APPLYING").set("decidedNote", "Approved"), FindAndModifyOptions.options().returnNew(true), PayBenefitChange.class);
        if (ch == null) return;
        apply(ch);
    }

    @Override public void onRejected(ApprovalCase c) { close(c.getSourceId(), "REJECTED", "Rejected"); }
    @Override public void onClosedWithoutDecision(ApprovalCase c, String why) { close(c.getSourceId(), "STALE", why); }

    private void close(String id, String status, String note) {
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is("PENDING_APPROVAL")), new Update().set("status", status).set("decidedNote", note).unset("slotKey"), PayBenefitChange.class);
    }

    /** Changes the cover, then adds the catch-up lines. Safe to run again: the cover change is done once and each line is keyed on the change and month. */
    private void apply(PayBenefitChange ch) {
        String org = ch.getOrganizationId();
        try {
            HrContext.Ctx sys = system(org, ch.getRequestedBy());
            List<PayBenefitChange.Item> list = ch.getCatchUp();
            if ("ENROL".equals(ch.getKind())) {
                if (ch.getEnrolmentId() == null) {
                    Map<String, Object> body = new LinkedHashMap<>(); body.put("employeeId", ch.getEmployeeId()); body.put("startDate", ch.getDate());
                    List<Map<String, Object>> deps = new ArrayList<>(); for (HrBenefitEnrolment.Dependant d : ch.getDependants()) { Map<String, Object> dm = new LinkedHashMap<>(); if (d.getName() != null) dm.put("name", d.getName()); if (d.getRelationship() != null) dm.put("relationship", d.getRelationship()); if (d.getDateOfBirth() != null) dm.put("dateOfBirth", d.getDateOfBirth()); deps.add(dm); }
                    body.put("dependants", deps);
                    // the days charged before are worked out from the cover as it was, so they are taken before it changes
                    if (list.isEmpty()) list = reach(org, ch);
                    mongo.updateFirst(Query.query(Criteria.where("_id").is(ch.getId())), new Update().set("catchUp", list), PayBenefitChange.class);
                    Object id = benefits.enrolApproved(sys, ch.getPlanId(), body).get("id");
                    mongo.updateFirst(Query.query(Criteria.where("_id").is(ch.getId())), new Update().set("enrolmentId", String.valueOf(id)), PayBenefitChange.class);
                }
            } else {
                HrBenefitEnrolment en = benefits.enrolmentFor(org, ch.getEnrolmentId());
                if (en != null && "ACTIVE".equals(en.getStatus())) benefits.endApproved(sys, ch.getEnrolmentId(), Map.of("date", ch.getDate()));
            }
            HrEmployee e = employee(org, ch.getEmployeeId());
            String cur = pay.currencyFor(org);
            YearMonth payout = YearMonth.now(ZoneOffset.UTC);
            for (int i = 0; i < 24 && !pay.inputMonthOpen(org, ch.getEmployeeId(), payout); i++) payout = payout.plusMonths(1);
            if (!pay.inputMonthOpen(org, ch.getEmployeeId(), payout)) throw HrException.conflict("NO_OPEN_MONTH", "There is no open payroll month to put the catch-up in yet.");
            List<PayBenefitChange.Item> done = new ArrayList<>();
            for (PayBenefitChange.Item it : list) {
                boolean refund = it.getEmployeeDelta().signum() < 0;
                String name = (refund ? "Benefit refund: " : "Benefit catch-up: ") + ch.getPlanName() + " " + it.getMonth();
                com.prowosma.backend.hr.payroll.PayAdjustment a = pay.insertGenerated(sys, ch.getEmployeeId(), payout, refund ? "EARNING" : "DEDUCTION", name, it.getEmployeeDelta().abs(), it.getAdjustmentKey(), "BENEFIT_CATCHUP", false, it.getBasis(), it.getEmployerDelta(), refund);
                it.setAdjustmentId(a.getId()); it.setPayoutMonth(payout.toString()); done.add(it);
            }
            mongo.updateFirst(Query.query(Criteria.where("_id").is(ch.getId())), new Update().set("catchUp", done).set("status", "APPLIED").set("appliedAt", Instant.now()).unset("applyError").unset("slotKey"), PayBenefitChange.class);
        } catch (RuntimeException ex) {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(ch.getId())), new Update().set("applyError", ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage()), PayBenefitChange.class);
        }
    }

    public Map<String, Object> retry(HrContext.Ctx c, String id) {
        pay.requireAdminAccess(c);
        PayBenefitChange ch = load(c.org(), id);
        if (!"APPLYING".equals(ch.getStatus())) throw HrException.conflict("WRONG_STATE", "Only an approved change that hasn't finished can be retried (this one is " + ch.getStatus() + ").");
        apply(ch);
        return view(load(c.org(), id), employee(c.org(), ch.getEmployeeId()), false);
    }

    public Map<String, Object> cancel(HrContext.Ctx c, String id) {
        PayBenefitChange ch = load(c.org(), id);
        if (!ch.getRequestedBy().equalsIgnoreCase(c.email())) pay.requireAdminAccess(c);
        if (!"PENDING_APPROVAL".equals(ch.getStatus())) throw HrException.conflict("WRONG_STATE", "Only a change still waiting can be cancelled (this one is " + ch.getStatus() + ").");
        if (mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is("PENDING_APPROVAL")), new Update().set("status", "CANCELLED").unset("slotKey"), PayBenefitChange.class).getModifiedCount() == 0)
            throw HrException.conflict("WRONG_STATE", "This change was decided while you were cancelling it. Reload.");
        if (ch.getApprovalId() != null) { try { hub.cancelBySystem(c.org(), ch.getApprovalId(), "Back-dated benefit change cancelled by " + c.email()); } catch (RuntimeException ignored) { } }
        return view(load(c.org(), id), employee(c.org(), ch.getEmployeeId()), false);
    }

    public List<Map<String, Object>> list(HrContext.Ctx c, String status) {
        pay.requireAdminAccess(c);
        Criteria cr = org(c.org());
        if (clean(status) != null) cr = cr.and("status").is(status);
        List<Map<String, Object>> out = new ArrayList<>(); Map<String, HrEmployee> cache = new HashMap<>();
        for (PayBenefitChange ch : mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(300), PayBenefitChange.class))
            out.add(view(ch, cache.computeIfAbsent(ch.getEmployeeId(), k -> mongo.findOne(Query.query(org(c.org()).and("_id").is(k)), HrEmployee.class)), false));
        return out;
    }

    public Map<String, Object> get(HrContext.Ctx c, String id) {
        pay.requireAdminAccess(c);
        PayBenefitChange ch = load(c.org(), id);
        return view(ch, employee(c.org(), ch.getEmployeeId()), false);
    }

    private Map<String, Object> view(PayBenefitChange ch, HrEmployee e, boolean preview) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", preview ? null : ch.getId()); m.put("kind", ch.getKind()); m.put("planId", ch.getPlanId()); m.put("planName", ch.getPlanName()); m.put("employeeId", ch.getEmployeeId()); m.put("employeeName", e == null ? null : (e.getFirstName() + " " + e.getLastName()).trim());
        m.put("date", ch.getDate()); m.put("enrolmentId", ch.getEnrolmentId()); m.put("reason", ch.getReason()); m.put("status", preview ? "PREVIEW" : ch.getStatus()); m.put("approvalId", ch.getApprovalId()); m.put("requestedBy", ch.getRequestedBy());
        m.put("decidedNote", ch.getDecidedNote()); m.put("applyError", ch.getApplyError());
        List<Map<String, Object>> its = new ArrayList<>();
        for (PayBenefitChange.Item it : ch.getCatchUp()) { Map<String, Object> x = new LinkedHashMap<>(); x.put("month", it.getMonth()); x.put("employeeDelta", it.getEmployeeDelta().toPlainString()); x.put("employerDelta", it.getEmployerDelta().toPlainString()); x.put("basis", it.getBasis()); x.put("payoutMonth", it.getPayoutMonth()); x.put("adjustmentId", it.getAdjustmentId()); its.add(x); }
        m.put("catchUp", its);
        m.put("note", "Closed months are not changed. Each line above is added to the first open month as a visible catch-up (positive) or refund (negative).");
        return m;
    }

    // ───────────────────────── tax rules ─────────────────────────
    private Map<String, Object> ruleView(PayBenefitTaxRule r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId()); m.put("benefitType", r.getBenefitType()); m.put("treatment", r.getTreatment()); m.put("exemptMonthlyAmount", r.getExemptMonthlyAmount() == null ? null : r.getExemptMonthlyAmount().toPlainString());
        m.put("effectiveFrom", r.getEffectiveFrom()); m.put("effectiveTo", r.getEffectiveTo()); m.put("sourceUrl", r.getSourceUrl()); m.put("verifiedOn", r.getVerifiedOn()); m.put("signedOffBy", r.getSignedOffBy()); m.put("signedOffRole", r.getSignedOffRole()); m.put("note", r.getNote()); m.put("createdBy", r.getCreatedBy());
        return m;
    }

    public List<Map<String, Object>> taxRules(HrContext.Ctx c) {
        pay.requireAdminAccess(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayBenefitTaxRule r : mongo.find(Query.query(org(c.org())).with(Sort.by("benefitType", "effectiveFrom")), PayBenefitTaxRule.class)) out.add(ruleView(r));
        return out;
    }

    public Map<String, Object> addTaxRule(HrContext.Ctx c, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        PayBenefitTaxRule r = new PayBenefitTaxRule(); r.setId(UUID.randomUUID().toString()); r.setOrganizationId(c.org());
        String type = clean(b.get("benefitType")) == null ? "" : clean(b.get("benefitType")).toUpperCase(Locale.ROOT);
        if (!HrBenefits.TYPES.contains(type)) throw HrException.invalid("INVALID_TYPE", "Benefit type must be one of " + new TreeSet<>(HrBenefits.TYPES) + ".");
        r.setBenefitType(type);
        String t = clean(b.get("treatment")) == null ? "" : clean(b.get("treatment")).toUpperCase(Locale.ROOT);
        if (!TREATMENTS.contains(t)) throw HrException.invalid("INVALID_TREATMENT", "Treatment must be TAXABLE, NON_TAXABLE or PARTLY_EXEMPT.");
        r.setTreatment(t);
        if (t.equals("PARTLY_EXEMPT")) {
            try { BigDecimal ex = new BigDecimal(String.valueOf(b.get("exemptMonthlyAmount")).trim()); if (ex.signum() < 0 || ex.scale() > 2) throw new NumberFormatException(); r.setExemptMonthlyAmount(ex); }
            catch (RuntimeException ex) { throw HrException.invalid("INVALID_EXEMPT", "Give the monthly exempt amount (zero or more, at most two decimals)."); }
        }
        LocalDate from = date(b.get("effectiveFrom"), "the first day"); r.setEffectiveFrom(from.toString());
        if (clean(b.get("effectiveTo")) != null) { LocalDate to = date(b.get("effectiveTo"), "the last day"); if (to.isBefore(from)) throw HrException.invalid("INVALID_DATE", "The last day can't be before the first."); r.setEffectiveTo(to.toString()); }
        String url = clean(b.get("sourceUrl")); if (url == null || !url.startsWith("https://") || url.length() > 300) throw HrException.invalid("SOURCE_REQUIRED", "Give the official source as an https address.");
        r.setSourceUrl(url);
        LocalDate ver = date(b.get("verifiedOn"), "the date you checked it"); if (ver.isAfter(LocalDate.now(ZoneOffset.UTC))) throw HrException.invalid("INVALID_DATE", "The date checked can't be in the future.");
        r.setVerifiedOn(ver.toString());
        String by = clean(b.get("signedOffBy")); if (by == null || by.length() > 120) throw HrException.invalid("SIGNOFF_REQUIRED", "Say who signed this rule off (payroll or chartered accountant).");
        String role = clean(b.get("signedOffRole")) == null ? "" : clean(b.get("signedOffRole")).toUpperCase(Locale.ROOT);
        if (!role.equals("PAYROLL") && !role.equals("CHARTERED_ACCOUNTANT")) throw HrException.invalid("SIGNOFF_REQUIRED", "The sign-off role must be PAYROLL or CHARTERED_ACCOUNTANT.");
        r.setSignedOffBy(by); r.setSignedOffRole(role); r.setNote(clean(b.get("note"))); r.setCreatedBy(c.email()); r.setCreatedAt(Instant.now());
        for (PayBenefitTaxRule o : mongo.find(Query.query(org(c.org()).and("benefitType").is(type)), PayBenefitTaxRule.class)) {
            boolean overlaps = (o.getEffectiveTo() == null || o.getEffectiveTo().compareTo(r.getEffectiveFrom()) >= 0) && (r.getEffectiveTo() == null || o.getEffectiveFrom().compareTo(r.getEffectiveTo()) <= 0);
            if (overlaps) throw HrException.conflict("RULE_OVERLAP", "Another rule for this benefit type already covers some of those dates. End it first, then add the new one.");
        }
        mongo.insert(r);
        return ruleView(r);
    }

    public Map<String, Object> endTaxRule(HrContext.Ctx c, String id, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        PayBenefitTaxRule r = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayBenefitTaxRule.class);
        if (r == null) throw HrException.notFound("tax rule");
        LocalDate to = date(b == null ? null : b.get("effectiveTo"), "the last day it applies");
        if (to.toString().compareTo(r.getEffectiveFrom()) < 0) throw HrException.invalid("INVALID_DATE", "The last day can't be before the first.");
        if (r.getEffectiveTo() != null && r.getEffectiveTo().compareTo(to.toString()) <= 0) throw HrException.conflict("ALREADY_ENDED", "This rule already ends on or before that day.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("effectiveTo", to.toString()), PayBenefitTaxRule.class);
        return ruleView(mongo.findOne(Query.query(Criteria.where("_id").is(id)), PayBenefitTaxRule.class));
    }
}
