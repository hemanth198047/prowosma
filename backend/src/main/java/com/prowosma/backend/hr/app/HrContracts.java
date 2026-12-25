package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrContract;
import com.prowosma.backend.hr.model.HrDocument;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrEvent;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Employment contract terms with history. HR records them; the person can read their own. A change is a new record that supersedes the current one, so the
 * earlier terms always remain. The check for the current record and the insert of the next happen under one lock per person, so two HR people can't both end up current.
 */
@Service
public class HrContracts {
    static final Set<String> TYPES = Set.of("PERMANENT", "FIXED_TERM", "CONTRACTOR", "INTERN");
    private final MongoTemplate mongo;
    private final HrHierarchyLock lock;

    public HrContracts(MongoTemplate mongo, HrHierarchyLock lock) { this.mongo = mongo; this.lock = lock; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private HrEmployee employee(HrContext.Ctx c, String id) {
        HrEmployee e = id == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        return e;
    }

    private static LocalDate date(Object v, String label) {
        try { return LocalDate.parse(String.valueOf(v).trim()); }
        catch (DateTimeParseException | NullPointerException e) { throw HrException.invalid("INVALID_DATE", label + " must be a date in year-month-day form."); }
    }

    private static Map<String, Object> view(HrContract k) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", k.getId()); m.put("type", k.getType()); m.put("startDate", k.getStartDate()); m.put("endDate", k.getEndDate()); m.put("noticeDays", k.getNoticeDays());
        m.put("weeklyHours", k.getWeeklyHours()); m.put("jobTitle", k.getJobTitle()); m.put("documentId", k.getDocumentId()); m.put("reason", k.getReason());
        m.put("status", k.getStatus()); m.put("supersededOn", k.getSupersededOn()); m.put("createdBy", k.getCreatedBy());
        return m;
    }

    /** Newest first. HR and the person themselves. */
    public List<Map<String, Object>> history(HrContext.Ctx c, String employeeId) {
        HrEmployee e = employee(c, employeeId);
        if (!c.admin() && !e.getId().equals(c.employeeId())) throw HrException.notFound("employee");
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrContract k : mongo.find(Query.query(org(c.org()).and("employeeId").is(employeeId)).with(Sort.by(Sort.Direction.DESC, "startDate", "createdAt")), HrContract.class)) out.add(view(k));
        return out;
    }

    public Map<String, Object> record(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        c.requireAdmin();
        HrEmployee e = employee(c, employeeId);
        if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This person has left; their contract history is closed.");
        String type = b.get("type") == null ? "" : String.valueOf(b.get("type")).trim();
        if (!TYPES.contains(type)) throw HrException.invalid("INVALID_TYPE", "Choose permanent, fixed term, contractor or intern.");
        LocalDate start = date(b.get("startDate"), "The start date");
        String endText = b.get("endDate") == null || String.valueOf(b.get("endDate")).isBlank() ? null : date(b.get("endDate"), "The end date").toString();
        if ("PERMANENT".equals(type) && endText != null) throw HrException.invalid("END_NOT_ALLOWED", "A permanent contract has no end date.");
        if (!"PERMANENT".equals(type) && endText == null) throw HrException.invalid("END_REQUIRED", "Enter the end date.");
        if (endText != null && !LocalDate.parse(endText).isAfter(start)) throw HrException.invalid("INVALID_DATE", "The end date must be after the start date.");
        int notice = intIn(b.get("noticeDays"), 0, 365, "Notice period");
        int hours = intIn(b.get("weeklyHours"), 1, 80, "Weekly hours");
        String title = trimmed(b.get("jobTitle"), 100, "Job title");
        String reason = trimmed(b.get("reason"), 300, "Reason");
        String docId = b.get("documentId") == null || String.valueOf(b.get("documentId")).isBlank() ? null : String.valueOf(b.get("documentId"));
        if (docId != null) {
            HrDocument d = mongo.findOne(Query.query(org(c.org()).and("_id").is(docId).and("employeeId").is(employeeId)), HrDocument.class);
            if (d == null || !("CONTRACT".equals(d.getCategory()) || "OFFER_LETTER".equals(d.getCategory()))) throw HrException.invalid("DOCUMENT_NOT_FOUND", "Choose a contract or offer letter that is on this person's record.");
        }
        return lock.run(c.org() + ":contract:" + employeeId, () -> {
            HrContract current = mongo.findOne(Query.query(org(c.org()).and("employeeId").is(employeeId).and("status").is("ACTIVE")), HrContract.class);
            if (current != null) {
                if (reason == null) throw HrException.invalid("REASON_REQUIRED", "Say why this replaces the current contract (for example renewal or promotion).");
                if (!start.isAfter(LocalDate.parse(current.getStartDate()))) throw HrException.invalid("INVALID_DATE", "The new contract must start after the current one started (" + current.getStartDate() + ").");
            }
            HrContract k = new HrContract();
            k.setId(UUID.randomUUID().toString()); k.setOrganizationId(c.org()); k.setEmployeeId(employeeId); k.setType(type); k.setStartDate(start.toString()); k.setEndDate(endText);
            k.setNoticeDays(notice); k.setWeeklyHours(hours); k.setJobTitle(title); k.setDocumentId(docId); k.setReason(reason); k.setCreatedBy(c.email()); k.setCreatedAt(Instant.now());
            mongo.insert(k);
            if (current != null) {
                HrContract won = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(current.getId()).and("status").is("ACTIVE")),
                        new Update().set("status", "SUPERSEDED").set("supersededOn", start.toString()).set("supersededBy", k.getId()), FindAndModifyOptions.options().returnNew(true), HrContract.class);
                if (won == null) { mongo.remove(Query.query(Criteria.where("_id").is(k.getId())), HrContract.class); throw HrException.conflict("CHANGED", "The contract was changed by someone else. Look again and retry."); }
            }
            HrEvent v = new HrEvent(); v.setOrganizationId(c.org()); v.setEmployeeId(employeeId); v.setType(current == null ? "CONTRACT_RECORDED" : "CONTRACT_AMENDED"); v.setEffectiveDate(start.toString()); v.setToValue(type); v.setBy(c.email()); v.setAt(Instant.now());
            mongo.insert(v);
            return view(k);
        });
    }

    /** Current contracts that end within {@code days} days, or ended already without a replacement. People who have left are not listed. */
    public List<Map<String, Object>> ending(HrContext.Ctx c, int days) {
        c.requireAdmin();
        if (days < 1 || days > 365) throw HrException.invalid("INVALID_DAYS", "Choose between 1 and 365 days.");
        LocalDate today = LocalDate.now();
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrContract k : mongo.find(Query.query(org(c.org()).and("status").is("ACTIVE").and("endDate").ne(null).lte(today.plusDays(days).toString())).with(Sort.by("endDate")).limit(500), HrContract.class)) {
            HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(k.getEmployeeId())), HrEmployee.class);
            if (e == null || "TERMINATED".equals(e.getStatus())) continue;
            Map<String, Object> m = view(k);
            m.put("employeeName", (e.getFirstName() + " " + e.getLastName()).trim());
            m.put("daysLeft", java.time.temporal.ChronoUnit.DAYS.between(today, LocalDate.parse(k.getEndDate())));
            out.add(m);
        }
        return out;
    }

    private static int intIn(Object v, int lo, int hi, String label) {
        try {
            int n = Integer.parseInt(String.valueOf(v).trim());
            if (n < lo || n > hi) throw new NumberFormatException();
            return n;
        } catch (NumberFormatException e) { throw HrException.invalid("INVALID_NUMBER", label + " must be a whole number from " + lo + " to " + hi + "."); }
    }

    private static String trimmed(Object v, int max, String label) {
        if (v == null || String.valueOf(v).isBlank()) return null;
        String t = String.valueOf(v).trim();
        if (t.length() > max || t.chars().anyMatch(Character::isISOControl)) throw HrException.invalid("INVALID_TEXT", label + " can be at most " + max + " characters.");
        return t;
    }
}
