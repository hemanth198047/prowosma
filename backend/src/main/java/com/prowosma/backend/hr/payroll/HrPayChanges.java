package com.prowosma.backend.hr.payroll;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * PAY-002: pay changes in bulk and with a second pair of eyes. When the workspace turns approval on, a pay version is only proposed and another payroll administrator applies it;
 * the proposer can withdraw it, the approver can reject it with a reason. Nothing is applied until approval, and what is applied is the ordinary append-only pay version.
 * A bulk file revises the basic of many people at once (same components, new basic), all or nothing, and follows the same approval rule.
 */
@Service
public class HrPayChanges {
    private final MongoTemplate mongo;
    private final HrPayroll pay;

    public HrPayChanges(MongoTemplate mongo, HrPayroll pay) { this.mongo = mongo; this.pay = pay; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private Map<String, Object> view(PayChange p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId()); m.put("employeeId", p.getEmployeeId()); m.put("effectiveMonth", p.getEffectiveMonth()); m.put("monthlyBasic", p.getBody().get("monthlyBasic")); m.put("note", p.getBody().get("note"));
        m.put("status", p.getStatus()); m.put("source", p.getSource()); m.put("proposedBy", p.getProposedBy()); m.put("decidedBy", p.getDecidedBy()); m.put("decisionNote", p.getDecisionNote());
        HrEmployee e = mongo.findOne(Query.query(org(p.getOrganizationId()).and("_id").is(p.getEmployeeId())), HrEmployee.class);
        m.put("employeeName", e == null ? null : (e.getFirstName() + " " + e.getLastName()).trim());
        return m;
    }

    private PayChange propose(HrContext.Ctx c, String employeeId, Map<String, Object> body, String source) {
        pay.checkAssignment(c, employeeId, body);
        String month = String.valueOf(body.get("effectiveMonth")).trim();
        if (mongo.exists(Query.query(org(c.org()).and("employeeId").is(employeeId).and("effectiveMonth").is(month).and("status").is("PENDING")), PayChange.class))
            throw HrException.conflict("CHANGE_PENDING", "A pay change for this person from " + month + " is already waiting for approval.");
        PayChange p = new PayChange();
        p.setId(UUID.randomUUID().toString()); p.setOrganizationId(c.org()); p.setEmployeeId(employeeId); p.setEffectiveMonth(month); p.setBody(new LinkedHashMap<>(body)); p.setSource(source); p.setProposedBy(c.email()); p.setProposedAt(Instant.now());
        return p;
    }

    /** Adds the pay version straight away when approval is off, or proposes it when approval is on. */
    public Map<String, Object> submit(HrContext.Ctx c, String employeeId, Map<String, Object> body) {
        pay.requireAdminAccess(c);
        if (!pay.payChangeApprovalRequired(c.org())) return pay.addAssignment(c, employeeId, body);
        PayChange p = propose(c, employeeId, body, "SINGLE");
        mongo.insert(p);
        return view(p);
    }

    public List<Map<String, Object>> list(HrContext.Ctx c, String status) {
        pay.requireAdminAccess(c);
        Query q = Query.query(org(c.org()));
        if (status != null && !status.isBlank()) q.addCriteria(Criteria.where("status").is(status));
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayChange p : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "proposedAt")).limit(300), PayChange.class)) out.add(view(p));
        return out;
    }

    private PayChange load(HrContext.Ctx c, String id) {
        pay.requireAdminAccess(c);
        PayChange p = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayChange.class);
        if (p == null) throw HrException.notFound("pay change");
        return p;
    }

    private PayChange claim(HrContext.Ctx c, String id, String to, String note) {
        PayChange done = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").is("PENDING")),
                new Update().set("status", to).set("decidedBy", c.email()).set("decidedAt", Instant.now()).set("decisionNote", note), FindAndModifyOptions.options().returnNew(true), PayChange.class);
        if (done == null) throw HrException.conflict("WRONG_STATE", "That change has already been decided. Reload it.");
        return done;
    }

    public Map<String, Object> approve(HrContext.Ctx c, String id) {
        PayChange p = load(c, id);
        if (pay.separateApproverRequired(c.org()) && p.getProposedBy().equalsIgnoreCase(c.email()))
            throw HrException.conflict("SAME_APPROVER", "You proposed this change, so another payroll administrator has to approve it.");
        if (p.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't approve a change to your own pay.");
        PayChange done = claim(c, id, "APPLIED", null);
        try { pay.addAssignment(c, done.getEmployeeId(), done.getBody()); }
        catch (RuntimeException ex) {   // payroll for that month got locked, or the person left: put it back so nothing is lost
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "PENDING").unset("decidedBy").unset("decidedAt"), PayChange.class);
            throw ex;
        }
        return view(done);
    }

    public Map<String, Object> reject(HrContext.Ctx c, String id, String reason) {
        load(c, id);
        String r = reason == null ? "" : reason.trim();
        if (r.isEmpty() || r.length() > 500) throw HrException.invalid("REASON_REQUIRED", "Give the reason, in up to 500 characters.");
        return view(claim(c, id, "REJECTED", r));
    }

    public Map<String, Object> withdraw(HrContext.Ctx c, String id) {
        PayChange p = load(c, id);
        if (!p.getProposedBy().equalsIgnoreCase(c.email())) throw HrException.forbidden("Only the person who proposed a change can withdraw it. Reject it instead.");
        return view(claim(c, id, "WITHDRAWN", null));
    }

    /** employeeNumber,effectiveMonth,monthlyBasic[,note]: each person's pay revised from that month with the same components. All or nothing. */
    public Map<String, Object> importCsv(HrContext.Ctx c, String csv) {
        pay.requireAdminAccess(c);
        if (csv == null || csv.isBlank()) throw HrException.invalid("EMPTY_FILE", "Paste at least one row.");
        boolean approval = pay.payChangeApprovalRequired(c.org());
        List<Object[]> ready = new ArrayList<>(); List<String> errors = new ArrayList<>(); Set<String> seen = new HashSet<>();
        int rowNo = 0, data = 0;
        for (String raw : csv.split("\\r?\\n")) {
            rowNo++;
            if (raw.isBlank()) continue;
            String[] f = raw.split(",", 4); for (int i = 0; i < f.length; i++) f[i] = f[i].trim();
            if (data == 0 && f[0].equalsIgnoreCase("employeeNumber")) continue;
            if (++data > 500) throw HrException.invalid("TOO_MANY_ROWS", "Import at most 500 rows at a time.");
            try {
                if (f.length < 3) throw HrException.invalid("INVALID_ROW", "Expected employeeNumber,effectiveMonth,monthlyBasic[,note].");
                HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("employeeNumber").is(f[0])), HrEmployee.class);
                if (e == null) throw HrException.invalid("UNKNOWN_EMPLOYEE", "No employee has the number '" + f[0] + "'.");
                if (!seen.add(e.getId() + "|" + f[1])) throw HrException.invalid("DUPLICATE_ROW", "The same person and month appear twice in this file.");
                pay.checkRevision(c, e.getId(), f[1], f[2]);
                if (approval && e.getId().equals(c.employeeId())) throw HrException.forbidden("You can't propose a change to your own pay.");
                ready.add(new Object[]{e.getId(), f[1], f[2], f.length > 3 ? f[3] : null});
            } catch (HrException ex) { errors.add("row " + rowNo + ": " + ex.getMessage()); }
        }
        if (data == 0) throw HrException.invalid("EMPTY_FILE", "Paste at least one row.");
        if (!errors.isEmpty()) throw HrException.invalid("IMPORT_REJECTED", "Nothing was saved. " + String.join(" | ", errors.subList(0, Math.min(errors.size(), 10))) + (errors.size() > 10 ? " | and " + (errors.size() - 10) + " more" : ""));
        int done = 0;
        try {
            for (Object[] r : ready) {
                if (approval) {
                    @SuppressWarnings("unchecked") Map<String, Object> body = pay.revisionBody(c, (String) r[0], r[1], r[2], (String) r[3]);
                    PayChange p = propose(c, (String) r[0], body, "IMPORT"); mongo.insert(p);
                } else pay.reviseBasic(c, (String) r[0], r[1], r[2], (String) r[3]);
                done++;
            }
        } catch (RuntimeException ex) {
            throw HrException.conflict("IMPORT_INTERRUPTED", "The file passed every check, but something changed while saving: " + ex.getMessage() + " " + done + " of " + ready.size() + " rows were saved before it stopped; the rest were not.");
        }
        return Map.of(approval ? "proposed" : "imported", done);
    }
}
