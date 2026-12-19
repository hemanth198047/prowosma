package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrPromotion;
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

    public HrPromotions(MongoTemplate mongo, HrService hr) { this.mongo = mongo; this.hr = hr; }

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
}
