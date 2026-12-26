package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrPromotion;
import com.prowosma.backend.hr.model.HrPromotionProposal;
import com.prowosma.backend.hr.payroll.HrPayroll;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Promotions, transfers and title changes. The change itself goes through the normal employee update (so reporting-line cycle checks, the hierarchy lock and the history entries all apply);
 * this adds an append-only record of why. It does not change anyone's pay: a salary revision is a new pay assignment, made by payroll administrators, who alone see salary.
 */
@Service
public class HrPromotions {
    private static final Set<String> KINDS = Set.of("PROMOTION", "TRANSFER", "REVISION");
    private final MongoTemplate mongo;
    private final HrService hr;
    private final HrPayroll pay;
    private final com.prowosma.backend.hr.payroll.HrPayChanges payChanges;

    public HrPromotions(MongoTemplate mongo, HrService hr, HrPayroll pay, com.prowosma.backend.hr.payroll.HrPayChanges payChanges) { this.mongo = mongo; this.hr = hr; this.pay = pay; this.payChanges = payChanges; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private Map<String, Object> view(HrPromotion p, HrViews.Names n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId()); m.put("employeeId", p.getEmployeeId()); m.put("employee", n.employee(p.getEmployeeId())); m.put("kind", p.getKind()); m.put("effectiveDate", p.getEffectiveDate());
        m.put("fromDesignation", n.designation(p.getFromDesignationId())); m.put("toDesignation", n.designation(p.getToDesignationId()));
        m.put("fromDepartment", n.department(p.getFromDepartmentId())); m.put("toDepartment", n.department(p.getToDepartmentId()));
        m.put("fromManager", n.employee(p.getFromManagerId())); m.put("toManager", n.employee(p.getToManagerId()));
        m.put("reason", p.getReason());
        return m;
    }

    public Map<String, Object> record(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        c.requireAdmin();
        HrEmployee e = employeeId == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(employeeId)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("TERMINATED", "This employee has left.");
        String kind = b.get("kind") == null ? "PROMOTION" : String.valueOf(b.get("kind"));
        if (!KINDS.contains(kind)) throw HrException.invalid("INVALID_KIND", "The kind is one of " + new TreeSet<>(KINDS) + ".");
        LocalDate eff;
        try { eff = b.get("effectiveDate") == null ? LocalDate.now() : LocalDate.parse(String.valueOf(b.get("effectiveDate")).trim()); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_DATE", "Enter the date it takes effect."); }
        if (eff.isAfter(LocalDate.now())) throw HrException.invalid("FUTURE_DATE", "A change that takes effect later can't be recorded yet. Record it on the day it applies.");
        if (eff.toString().compareTo(e.getJoinDate()) < 0) throw HrException.invalid("BEFORE_JOINING", "That is before this person joined.");
        String reason = b.get("reason") == null ? "" : String.valueOf(b.get("reason")).trim();
        if (reason.isEmpty() || reason.length() > 500) throw HrException.invalid("INVALID_REASON", "Say why, in at most 500 characters.");
        Map<String, Object> change = new LinkedHashMap<>();
        String toDes = blank(b.get("designationId")), toDep = blank(b.get("departmentId")), toMgr = blank(b.get("managerId"));
        if (toDes != null && !toDes.equals(e.getDesignationId())) change.put("designationId", toDes);
        if (toDep != null && !toDep.equals(e.getDepartmentId())) change.put("departmentId", toDep);
        if (toMgr != null && !toMgr.equals(e.getManagerId())) change.put("managerId", toMgr);
        if (change.isEmpty()) throw HrException.invalid("NO_CHANGE", "Choose at least one thing that changes: the designation, department or manager.");
        HrPromotion p = new HrPromotion();
        p.setId(UUID.randomUUID().toString()); p.setOrganizationId(c.org()); p.setEmployeeId(e.getId()); p.setKind(kind); p.setEffectiveDate(eff.toString()); p.setReason(reason);
        p.setFromDesignationId(e.getDesignationId()); p.setFromDepartmentId(e.getDepartmentId()); p.setFromManagerId(e.getManagerId());
        p.setToDesignationId((String) change.getOrDefault("designationId", e.getDesignationId())); p.setToDepartmentId((String) change.getOrDefault("departmentId", e.getDepartmentId())); p.setToManagerId((String) change.getOrDefault("managerId", e.getManagerId()));
        p.setCreatedBy(c.email()); p.setCreatedAt(Instant.now());
        change.put("effectiveDate", eff.toString());
        hr.update(c, e.getId(), change); // refuses on unknown ids, reporting-line cycles or a locked hierarchy, before anything is recorded here
        mongo.insert(p);
        return view(p, hr.names(c.org()));
    }

    private static String blank(Object v) { String s = v == null ? "" : String.valueOf(v).trim(); return s.isEmpty() ? null : s; }

    /** HR sees everyone's; a person sees their own and a manager sees their reports'. Salary never appears. */
    public List<Map<String, Object>> list(HrContext.Ctx c, String employeeId) {
        HrEmployee e = employeeId == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(employeeId)), HrEmployee.class);
        if (e == null || (!e.getId().equals(c.employeeId()) && !hr.canManage(c, e))) throw HrException.notFound("employee");
        HrViews.Names n = hr.names(c.org());
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrPromotion p : mongo.find(Query.query(org(c.org()).and("employeeId").is(employeeId)).with(Sort.by(Sort.Direction.DESC, "effectiveDate")).limit(100), HrPromotion.class)) out.add(view(p, n));
        return out;
    }

    // ───────────────────────── proposals ─────────────────────────
    private static String openKey(String org, String emp) { return org + ":" + emp; }

    private void release(String org, String emp) { mongo.remove(Query.query(Criteria.where("_id").is(openKey(org, emp))), "hr_promotion_open"); }

    private Map<String, Object> proposalView(HrContext.Ctx c, HrPromotionProposal p, HrViews.Names n, boolean payAdmin) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId()); m.put("employeeId", p.getEmployeeId()); m.put("employee", n.employee(p.getEmployeeId())); m.put("kind", p.getKind()); m.put("effectiveDate", p.getEffectiveDate());
        m.put("toDesignation", n.designation(p.getToDesignationId())); m.put("toDepartment", n.department(p.getToDepartmentId())); m.put("toManager", n.employee(p.getToManagerId()));
        m.put("reason", p.getReason()); m.put("status", p.getStatus()); m.put("proposedBy", p.getProposedBy()); m.put("decidedBy", p.getDecidedBy()); m.put("decisionNote", p.getDecisionNote()); m.put("failure", p.getFailure());
        m.put("hasPayRevision", p.getNewMonthlyBasic() != null);
        if (payAdmin && p.getNewMonthlyBasic() != null) { m.put("newMonthlyBasic", p.getNewMonthlyBasic()); m.put("payEffectiveMonth", p.getPayEffectiveMonth()); m.put("payGradeId", p.getPayGradeId()); m.put("gradeException", p.getPayGradeException()); }
        m.put("payNote", p.getPayNote());
        return m;
    }

    /** A manager proposes a change for someone below them, or HR for anyone. Nothing changes until HR approves and the date comes. */
    public Map<String, Object> propose(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        HrEmployee e = employeeId == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(employeeId)), HrEmployee.class);
        if (e == null || !hr.canManage(c, e)) throw HrException.notFound("employee");
        if (e.getId().equals(c.employeeId())) throw HrException.forbidden("You can't propose a change for yourself.");
        if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("TERMINATED", "This employee has left.");
        String kind = b.get("kind") == null ? "PROMOTION" : String.valueOf(b.get("kind"));
        if (!KINDS.contains(kind)) throw HrException.invalid("INVALID_KIND", "The kind is one of " + new TreeSet<>(KINDS) + ".");
        LocalDate eff;
        try { eff = b.get("effectiveDate") == null ? LocalDate.now() : LocalDate.parse(String.valueOf(b.get("effectiveDate")).trim()); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_DATE", "Enter the date it takes effect."); }
        if (eff.isBefore(LocalDate.now().minusDays(31)) || eff.isAfter(LocalDate.now().plusDays(366))) throw HrException.invalid("INVALID_DATE", "Choose a date from the last month up to a year ahead.");
        if (eff.toString().compareTo(e.getJoinDate()) < 0) throw HrException.invalid("BEFORE_JOINING", "That is before this person joined.");
        String reason = b.get("reason") == null ? "" : String.valueOf(b.get("reason")).trim();
        if (reason.isEmpty() || reason.length() > 500) throw HrException.invalid("INVALID_REASON", "Say why, in at most 500 characters.");
        String toDes = blank(b.get("designationId")), toDep = blank(b.get("departmentId")), toMgr = blank(b.get("managerId"));
        if (toDes != null && !mongo.exists(Query.query(org(c.org()).and("_id").is(toDes)), com.prowosma.backend.hr.model.HrDesignation.class)) throw HrException.invalid("INVALID_DESIGNATION", "That designation doesn't exist.");
        if (toDep != null && !mongo.exists(Query.query(org(c.org()).and("_id").is(toDep)), com.prowosma.backend.hr.model.HrDepartment.class)) throw HrException.invalid("INVALID_DEPARTMENT", "That department doesn't exist.");
        if (toMgr != null && !mongo.exists(Query.query(org(c.org()).and("_id").is(toMgr).and("status").ne("TERMINATED")), HrEmployee.class)) throw HrException.invalid("INVALID_MANAGER", "That manager doesn't exist or has left.");
        if (toMgr != null && toMgr.equals(e.getId())) throw HrException.invalid("INVALID_MANAGER", "Nobody can report to themselves.");
        boolean differs = (toDes != null && !toDes.equals(e.getDesignationId())) || (toDep != null && !toDep.equals(e.getDepartmentId())) || (toMgr != null && !toMgr.equals(e.getManagerId()));
        if (!differs) throw HrException.invalid("NO_CHANGE", "Choose at least one thing that changes: the designation, department or manager.");
        try { mongo.insert(new org.bson.Document("_id", openKey(c.org(), e.getId())).append("at", java.util.Date.from(Instant.now())), "hr_promotion_open"); }
        catch (DuplicateKeyException dup) { throw HrException.conflict("ALREADY_PROPOSED", "There is already a proposed change for this person. Withdraw or finish it first."); }
        HrPromotionProposal p = new HrPromotionProposal();
        p.setId(UUID.randomUUID().toString()); p.setOrganizationId(c.org()); p.setEmployeeId(e.getId()); p.setKind(kind); p.setEffectiveDate(eff.toString()); p.setReason(reason);
        p.setToDesignationId(toDes); p.setToDepartmentId(toDep); p.setToManagerId(toMgr); p.setProposedBy(c.email()); p.setProposedByEmployeeId(c.employeeId()); p.setCreatedAt(Instant.now());
        try { mongo.insert(p); } catch (RuntimeException ex) { release(c.org(), e.getId()); throw ex; }
        return proposalView(c, p, hr.names(c.org()), false);
    }

    /** HR sees every proposal; anyone else sees the ones they made. The person concerned does not see a proposal until it has been applied. */
    public List<Map<String, Object>> proposals(HrContext.Ctx c, String status) {
        Criteria cr = org(c.org());
        if (!c.admin()) { if (c.employeeId() == null) return List.of(); cr = cr.and("proposedByEmployeeId").is(c.employeeId()); }
        if (status != null && !status.isBlank()) cr = cr.and("status").is(status);
        HrViews.Names n = hr.names(c.org());
        boolean payAdmin = c.admin() && pay.isPayrollAdmin(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrPromotionProposal p : mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(300), HrPromotionProposal.class)) out.add(proposalView(c, p, n, payAdmin));
        return out;
    }

    private HrPromotionProposal proposal(HrContext.Ctx c, String id) {
        HrPromotionProposal p = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrPromotionProposal.class);
        if (p == null) throw HrException.notFound("proposal");
        return p;
    }

    public Map<String, Object> withdraw(HrContext.Ctx c, String id) {
        HrPromotionProposal p = proposal(c, id);
        if (!c.admin() && !(c.employeeId() != null && c.employeeId().equals(p.getProposedByEmployeeId()))) throw HrException.notFound("proposal");
        HrPromotionProposal won = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").in("PROPOSED", "APPROVED")), new Update().set("status", "WITHDRAWN").set("decidedBy", c.email()).set("decidedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), HrPromotionProposal.class);
        if (won == null) throw HrException.conflict("NOT_OPEN", "Only a proposal that hasn't been applied yet can be withdrawn.");
        release(c.org(), p.getEmployeeId());
        return proposalView(c, won, hr.names(c.org()), false);
    }

    /** HR decides. The proposer and the person concerned can't. Approving a proposal dated today or earlier applies it straight away. A payroll administrator can attach a new basic salary from a month. */
    public Map<String, Object> decide(HrContext.Ctx c, String id, boolean approve, String note, Object newBasic, Object payMonth, Object gradeId, Object gradeException) {
        c.requireAdmin();
        HrPromotionProposal p = proposal(c, id);
        if (c.email().equalsIgnoreCase(p.getProposedBy())) throw HrException.forbidden("You can't decide a change you proposed.");
        if (c.employeeId() != null && c.employeeId().equals(p.getEmployeeId())) throw HrException.forbidden("You can't decide a change about yourself.");
        String why = note == null ? "" : note.trim();
        if (why.length() > 300) throw HrException.invalid("INVALID_NOTE", "The note can be at most 300 characters.");
        boolean withPay = approve && newBasic != null && !String.valueOf(newBasic).isBlank();
        if (!approve && why.isEmpty()) throw HrException.invalid("INVALID_NOTE", "Say why it is declined.");
        if (withPay) {
            if (payMonth == null || String.valueOf(payMonth).isBlank()) throw HrException.invalid("INVALID_MONTH", "Choose the month the new pay starts.");
            pay.checkRevision(c, p.getEmployeeId(), payMonth, newBasic);   // refuses before anything changes
            payChanges.checkRevision(c, p.getEmployeeId(), payMonth, newBasic, HrPayrollText.of(gradeId), HrPayrollText.of(gradeException));
        }
        Update u = new Update().set("status", approve ? "APPROVED" : "REJECTED").set("decidedBy", c.email()).set("decidedAt", Instant.now()).set("decisionNote", why.isEmpty() ? null : why);
        if (withPay) u.set("newMonthlyBasic", String.valueOf(newBasic).trim()).set("payEffectiveMonth", String.valueOf(payMonth).trim()).set("payGradeId", HrPayrollText.of(gradeId)).set("payGradeException", HrPayrollText.of(gradeException));
        HrPromotionProposal won = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("PROPOSED")), u, FindAndModifyOptions.options().returnNew(true), HrPromotionProposal.class);
        if (won == null) throw HrException.conflict("NOT_PROPOSED", "This proposal has already been decided or withdrawn.");
        if (!approve) { release(c.org(), p.getEmployeeId()); return proposalView(c, won, hr.names(c.org()), true); }
        if (won.getEffectiveDate().compareTo(LocalDate.now().toString()) <= 0) won = applyOne(c, won);
        return proposalView(c, won, hr.names(c.org()), pay.isPayrollAdmin(c));
    }

    /** Applies every approved proposal whose date has come. HR runs it; running it again does nothing for ones already applied. */
    public Map<String, Object> applyDue(HrContext.Ctx c) {
        c.requireAdmin();
        long applied = 0, failed = 0, skipped = 0;
        boolean payAdmin = pay.isPayrollAdmin(c);
        for (HrPromotionProposal p : mongo.find(Query.query(org(c.org()).and("status").is("APPROVED").and("effectiveDate").lte(LocalDate.now().toString())).limit(500), HrPromotionProposal.class)) {
            if (p.getNewMonthlyBasic() != null && !payAdmin) { skipped++; continue; }
            HrPromotionProposal r = applyOne(c, p);
            if ("APPLIED".equals(r.getStatus())) applied++; else if ("FAILED".equals(r.getStatus())) failed++;
        }
        return Map.of("applied", applied, "failed", failed, "skippedNeedingPayrollAdmin", skipped);
    }

    private HrPromotionProposal applyOne(HrContext.Ctx c, HrPromotionProposal p) {
        HrPromotionProposal claimed = mongo.findAndModify(Query.query(Criteria.where("_id").is(p.getId()).and("status").is("APPROVED")), new Update().set("status", "APPLYING"), FindAndModifyOptions.options().returnNew(true), HrPromotionProposal.class);
        if (claimed == null) return mongo.findOne(Query.query(Criteria.where("_id").is(p.getId())), HrPromotionProposal.class);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("kind", claimed.getKind()); body.put("effectiveDate", claimed.getEffectiveDate()); body.put("reason", claimed.getReason());
        if (claimed.getToDesignationId() != null) body.put("designationId", claimed.getToDesignationId());
        if (claimed.getToDepartmentId() != null) body.put("departmentId", claimed.getToDepartmentId());
        if (claimed.getToManagerId() != null) body.put("managerId", claimed.getToManagerId());
        Map<String, Object> done;
        try { done = record(c, claimed.getEmployeeId(), body); }
        catch (RuntimeException ex) {
            String msg = ex instanceof HrException ? ex.getMessage() : "It couldn't be applied.";
            mongo.updateFirst(Query.query(Criteria.where("_id").is(claimed.getId())), new Update().set("status", "FAILED").set("failure", msg), HrPromotionProposal.class);
            release(c.org(), claimed.getEmployeeId());
            return mongo.findOne(Query.query(Criteria.where("_id").is(claimed.getId())), HrPromotionProposal.class);
        }
        Update u = new Update().set("status", "APPLIED").set("appliedAt", Instant.now()).set("promotionId", String.valueOf(done.get("id")));
        if (claimed.getNewMonthlyBasic() != null) {
            try { Map<String, Object> rev = payChanges.reviseBasic(c, claimed.getEmployeeId(), claimed.getPayEffectiveMonth(), claimed.getNewMonthlyBasic(), "Promotion " + done.get("id"), claimed.getPayGradeId(), claimed.getPayGradeException(), claimed.getDecidedBy()); u.set("payNote", Boolean.TRUE.equals(rev.get("pending")) ? "The new pay from " + claimed.getPayEffectiveMonth() + " is waiting for a second payroll administrator to approve it under Payroll, pay changes." : "New pay applied from " + claimed.getPayEffectiveMonth() + ".");
            } catch (RuntimeException ex) { u.set("payNote", "The role changed but the pay revision was not applied: " + (ex instanceof HrException ? ex.getMessage() : "it failed") + " Revise pay in payroll."); }
        }
        mongo.updateFirst(Query.query(Criteria.where("_id").is(claimed.getId())), u, HrPromotionProposal.class);
        release(c.org(), claimed.getEmployeeId());
        return mongo.findOne(Query.query(Criteria.where("_id").is(claimed.getId())), HrPromotionProposal.class);
    }

    private static final class HrPayrollText { static String of(Object o) { if (o == null) return null; String t = String.valueOf(o).trim(); return t.isEmpty() ? null : t; } }
}
