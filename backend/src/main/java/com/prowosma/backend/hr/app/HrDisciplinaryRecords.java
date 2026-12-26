package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrDisciplinary;
import com.prowosma.backend.hr.model.HrEmployee;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Disciplinary records (HR-021). HR administrators write and issue them; the person concerned sees them only once issued and can acknowledge or appeal.
 * An HR administrator cannot create, issue or decide a record about themselves. Managers and other staff never see any.
 */
@Service
public class HrDisciplinaryRecords {
    private static final Set<String> TYPES = Set.of("VERBAL_WARNING", "WRITTEN_WARNING", "FINAL_WARNING", "SUSPENSION", "OTHER");
    private final MongoTemplate mongo;

    public HrDisciplinaryRecords(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private static String text(Map<String, Object> b, String k) { return b.get(k) == null ? "" : String.valueOf(b.get(k)).trim(); }

    private static String date(String raw, String what, boolean required) {
        if (raw.isEmpty()) { if (required) throw HrException.invalid("INVALID_DATE", "Enter the " + what + " as year-month-day."); return null; }
        try { return LocalDate.parse(raw).toString(); } catch (DateTimeParseException ex) { throw HrException.invalid("INVALID_DATE", "Enter the " + what + " as year-month-day, for example 2026-11-30."); }
    }

    private Map<String, Object> view(HrDisciplinary d, HrContext.Ctx c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", d.getId()); m.put("employeeId", d.getEmployeeId()); m.put("type", d.getType()); m.put("incidentDate", d.getIncidentDate()); m.put("summary", d.getSummary());
        m.put("action", d.getAction()); m.put("suspendedFrom", d.getSuspendedFrom()); m.put("suspendedTo", d.getSuspendedTo()); m.put("validUntil", d.getValidUntil()); m.put("status", d.getStatus());
        m.put("issuedAt", d.getIssuedAt() == null ? null : d.getIssuedAt().toString()); m.put("acknowledgedAt", d.getAcknowledgedAt() == null ? null : d.getAcknowledgedAt().toString());
        m.put("appealStatement", d.getAppealStatement()); m.put("decisionReason", d.getDecisionReason());
        if (c.admin() && !d.getEmployeeId().equals(c.employeeId())) {
            HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(d.getEmployeeId())), HrEmployee.class);
            m.put("employeeName", e == null ? null : (e.getFirstName() + " " + e.getLastName()).trim());
            m.put("createdBy", d.getCreatedBy()); m.put("issuedBy", d.getIssuedBy()); m.put("decisionBy", d.getDecisionBy()); m.put("trail", d.getTrail());
        }
        return m;
    }

    private static void trail(Update u, String line) { u.push("trail", line + " · " + Instant.now()); }

    public Map<String, Object> create(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        String empId = text(b, "employeeId");
        if (empId.equals(c.employeeId())) throw HrException.forbidden("You can't write a disciplinary record about yourself. Ask another HR administrator.");
        HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(empId)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        String type = text(b, "type");
        if (!TYPES.contains(type)) throw HrException.invalid("INVALID_TYPE", "The type is one of " + new TreeSet<>(TYPES) + ".");
        String incident = date(text(b, "incidentDate"), "incident date", true);
        if (LocalDate.parse(incident).isAfter(LocalDate.now().plusDays(1))) throw HrException.invalid("INVALID_DATE", "The incident date can't be in the future.");
        String summary = text(b, "summary"), action = text(b, "action");
        if (summary.isEmpty() || summary.length() > 3000) throw HrException.invalid("INVALID_SUMMARY", "Describe what happened, in up to 3,000 characters.");
        if (action.isEmpty() || action.length() > 500) throw HrException.invalid("INVALID_ACTION", "Say what was decided, in up to 500 characters.");
        String until = date(text(b, "validUntil"), "valid-until date", false);
        if (until != null && until.compareTo(incident) < 0) throw HrException.invalid("INVALID_DATE", "The valid-until date can't be before the incident.");
        String susFrom = null, susTo = null;
        if ("SUSPENSION".equals(type)) {
            susFrom = date(text(b, "suspendedFrom"), "first day of the suspension", true); susTo = date(text(b, "suspendedTo"), "last day of the suspension", true);
            if (susTo.compareTo(susFrom) < 0) throw HrException.invalid("INVALID_DATE", "The suspension can't end before it starts.");
        }
        HrDisciplinary d = new HrDisciplinary();
        d.setSuspendedFrom(susFrom); d.setSuspendedTo(susTo);
        d.setId(UUID.randomUUID().toString()); d.setOrganizationId(c.org()); d.setEmployeeId(empId); d.setType(type); d.setIncidentDate(incident); d.setSummary(summary); d.setAction(action); d.setValidUntil(until);
        d.setCreatedBy(c.email()); d.setCreatedAt(Instant.now()); d.getTrail().add("Drafted by " + c.email() + " · " + Instant.now());
        mongo.insert(d);
        return view(d, c);
    }

    /** HR: every record, optionally for one person. Not the ones about themselves. */
    public List<Map<String, Object>> list(HrContext.Ctx c, String employeeId) {
        c.requireAdmin();
        boolean one = employeeId != null && !employeeId.isBlank();
        if (one && employeeId.equals(c.employeeId())) return List.of();          // never about themselves
        Query q = Query.query(org(c.org()));
        if (one) q.addCriteria(Criteria.where("employeeId").is(employeeId));
        else if (c.employeeId() != null) q.addCriteria(Criteria.where("employeeId").ne(c.employeeId()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrDisciplinary d : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(300), HrDisciplinary.class)) out.add(view(d, c));
        return out;
    }

    /** What the signed-in person can see about themselves: issued records only, never drafts. */
    public List<Map<String, Object>> mine(HrContext.Ctx c) {
        if (c.employeeId() == null) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrDisciplinary d : mongo.find(Query.query(org(c.org()).and("employeeId").is(c.employeeId()).and("status").ne("DRAFT")).with(Sort.by(Sort.Direction.DESC, "issuedAt")), HrDisciplinary.class)) {
            Map<String, Object> m = view(d, c);
            m.remove("createdBy"); m.remove("issuedBy"); m.remove("decisionBy"); m.remove("trail"); m.remove("employeeName");
            out.add(m);
        }
        return out;
    }

    private HrDisciplinary adminLoad(HrContext.Ctx c, String id) {
        c.requireAdmin();
        HrDisciplinary d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrDisciplinary.class);
        if (d == null || d.getEmployeeId().equals(c.employeeId())) throw HrException.notFound("record");
        return d;
    }

    private Map<String, Object> move(HrContext.Ctx c, String id, Set<String> from, Update u) {
        HrDisciplinary done = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").in(from)), u, FindAndModifyOptions.options().returnNew(true), HrDisciplinary.class);
        if (done == null) throw HrException.conflict("WRONG_STATE", "That record has moved on. Reload it and check its status.");
        return view(done, c);
    }

    /** The person who drafted a record must not also issue it, unless the workspace has turned that rule off. A workspace with one HR administrator turns it off. */
    public Map<String, Object> settings(HrContext.Ctx c) {
        c.requireAdmin();
        return Map.of("requireSeparateIssuer", separateIssuer(c.org()));
    }
    private boolean separateIssuer(String org) {
        Document d = mongo.findOne(Query.query(Criteria.where("_id").is(org)), Document.class, "hr_disciplinary_settings");
        return d == null || !Boolean.FALSE.equals(d.get("requireSeparateIssuer"));
    }
    public Map<String, Object> saveSettings(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        if (!c.workspaceAdmin()) throw HrException.forbidden("Only a workspace owner or admin can change this rule.");
        boolean on = !b.containsKey("requireSeparateIssuer") || Boolean.parseBoolean(String.valueOf(b.get("requireSeparateIssuer")));
        mongo.upsert(Query.query(Criteria.where("_id").is(c.org())), new Update().set("requireSeparateIssuer", on).set("changedBy", c.email()), "hr_disciplinary_settings");
        return Map.of("requireSeparateIssuer", on);
    }

    private static final Set<String> CITABLE = Set.of("ISSUED", "ACKNOWLEDGED", "UPHELD");

    /** A record can be named as the ground for someone leaving only if it is about that person and stands: issued, acknowledged or upheld, not a draft, withdrawn or under appeal. */
    public void checkCitable(HrContext.Ctx c, String employeeId, String recordId) {
        c.requireAdmin();
        HrDisciplinary d = mongo.findOne(Query.query(org(c.org()).and("_id").is(recordId)), HrDisciplinary.class);
        if (d == null || !d.getEmployeeId().equals(employeeId) || employeeId.equals(c.employeeId())) throw HrException.invalid("INVALID_DISCIPLINARY", "That record doesn't exist for this person.");
        if (!CITABLE.contains(d.getStatus())) throw HrException.conflict("RECORD_NOT_STANDING", "That record is " + d.getStatus().toLowerCase(Locale.ROOT).replace('_', ' ') + ". Only an issued, acknowledged or upheld record can be named as a ground for leaving.");
    }

    public void citeInExit(HrContext.Ctx c, String employeeId, String recordId) {
        mongo.updateFirst(Query.query(org(c.org()).and("_id").is(employeeId)), new Update().set("exitDisciplinaryId", recordId), HrEmployee.class);
        Update u = new Update(); trail(u, "Named as a ground for the person leaving, by " + c.email());
        mongo.updateFirst(Query.query(org(c.org()).and("_id").is(recordId)), u, HrDisciplinary.class);
    }

    public Map<String, Object> issue(HrContext.Ctx c, String id) {
        HrDisciplinary rec = adminLoad(c, id);
        if (separateIssuer(c.org()) && c.email().equalsIgnoreCase(rec.getCreatedBy()))
            throw HrException.conflict("SAME_ISSUER", "You drafted this record, so another HR administrator has to issue it. A workspace owner or admin can turn this rule off in the disciplinary settings.");
        Update u = new Update().set("status", "ISSUED").set("issuedBy", c.email()).set("issuedAt", Instant.now());
        trail(u, "Issued by " + c.email());
        return move(c, id, Set.of("DRAFT"), u);
    }

    /** A draft can be thrown away; an issued record cannot (withdraw it instead). */
    public void discard(HrContext.Ctx c, String id) {
        adminLoad(c, id);
        if (mongo.remove(Query.query(org(c.org()).and("_id").is(id).and("status").is("DRAFT")), HrDisciplinary.class).getDeletedCount() == 0)
            throw HrException.conflict("ISSUED", "An issued record can't be deleted. Withdraw it with a reason instead.");
    }

    private HrDisciplinary mineLoad(HrContext.Ctx c, String id) {
        HrDisciplinary d = c.employeeId() == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id).and("employeeId").is(c.employeeId()).and("status").ne("DRAFT")), HrDisciplinary.class);
        if (d == null) throw HrException.notFound("record");
        return d;
    }

    /** Confirms the person has received and read it. It does not mean they agree. */
    public Map<String, Object> acknowledge(HrContext.Ctx c, String id) {
        mineLoad(c, id);
        Update u = new Update().set("status", "ACKNOWLEDGED").set("acknowledgedAt", Instant.now());
        trail(u, "Acknowledged by the employee");
        return move(c, id, Set.of("ISSUED"), u);
    }

    public Map<String, Object> appeal(HrContext.Ctx c, String id, String statement) {
        mineLoad(c, id);
        String s = statement == null ? "" : statement.trim();
        if (s.isEmpty() || s.length() > 2000) throw HrException.invalid("INVALID_APPEAL", "Say why you are appealing, in up to 2,000 characters.");
        Update u = new Update().set("status", "APPEALED").set("appealStatement", s).set("appealedAt", Instant.now());
        trail(u, "Appealed by the employee");
        return move(c, id, Set.of("ISSUED", "ACKNOWLEDGED"), u);
    }

    /** UPHELD or WITHDRAWN, with a written reason. A withdrawn record stays on file but no longer counts. HR can also withdraw an issued record without an appeal. */
    public Map<String, Object> decide(HrContext.Ctx c, String id, String decision, String reason) {
        adminLoad(c, id);
        if (!"UPHELD".equals(decision) && !"WITHDRAWN".equals(decision)) throw HrException.invalid("INVALID_DECISION", "Choose UPHELD or WITHDRAWN.");
        String r = reason == null ? "" : reason.trim();
        if (r.isEmpty() || r.length() > 2000) throw HrException.invalid("REASON_REQUIRED", "Give the reason, in up to 2,000 characters.");
        Update u = new Update().set("status", decision).set("decisionBy", c.email()).set("decisionReason", r).set("decidedAt", Instant.now());
        trail(u, decision + " by " + c.email());
        Set<String> from = "UPHELD".equals(decision) ? Set.of("APPEALED") : Set.of("ISSUED", "ACKNOWLEDGED", "APPEALED");
        return move(c, id, from, u);
    }
}
