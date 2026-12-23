package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrGrievance;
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
 * Confidential grievances. Only the person who raised one and HR administrators can see it: not their manager, not other employees. The raiser can't change the status.
 * An HR administrator can't work a case they raised themselves. Every note is attributed and appended, never edited.
 */
@Service
public class HrGrievances {
    private static final Set<String> STATUSES = Set.of("OPEN", "INVESTIGATING", "RESOLVED", "CLOSED");
    private final MongoTemplate mongo;

    public HrGrievances(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private Map<String, Object> view(HrGrievance g, HrContext.Ctx c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", g.getId()); m.put("category", g.getCategory()); m.put("subject", g.getSubject()); m.put("description", g.getDescription()); m.put("status", g.getStatus()); m.put("resolution", g.getResolution());
        m.put("createdAt", g.getCreatedAt().toString()); m.put("mine", g.getRaisedById().equals(c.employeeId()));
        if (c.admin() && !g.getRaisedById().equals(c.employeeId())) {
            HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(g.getRaisedById())), HrEmployee.class);
            m.put("raisedBy", e == null ? null : (e.getFirstName() + " " + e.getLastName()).trim()); m.put("assignedTo", g.getAssignedTo());
        }
        List<Map<String, Object>> notes = new ArrayList<>();
        for (HrGrievance.Note n : g.getNotes()) notes.add(Map.of("by", n.getBy(), "text", n.getText(), "at", n.getAt().toString()));
        m.put("notes", notes);
        return m;
    }

    public Map<String, Object> raise(HrContext.Ctx c, Map<String, Object> b) {
        if (c.employeeId() == null) throw HrException.forbidden("You don't have an employee record.");
        String cat = b.get("category") == null ? "" : String.valueOf(b.get("category")).trim(), sub = b.get("subject") == null ? "" : String.valueOf(b.get("subject")).trim(), desc = b.get("description") == null ? "" : String.valueOf(b.get("description")).trim();
        if (cat.isEmpty() || cat.length() > 60) throw HrException.invalid("INVALID_CATEGORY", "Enter a category of at most 60 characters.");
        if (sub.isEmpty() || sub.length() > 120) throw HrException.invalid("INVALID_SUBJECT", "Enter a subject of at most 120 characters.");
        if (desc.isEmpty() || desc.length() > 5000) throw HrException.invalid("INVALID_DESCRIPTION", "Describe it, in up to 5,000 characters.");
        HrGrievance g = new HrGrievance(); g.setId(UUID.randomUUID().toString()); g.setOrganizationId(c.org()); g.setRaisedById(c.employeeId()); g.setCategory(cat); g.setSubject(sub); g.setDescription(desc); g.setCreatedAt(Instant.now()); g.setUpdatedAt(Instant.now());
        mongo.insert(g);
        return view(g, c);
    }

    /** "mine": what I raised. "all": every case, HR only (except ones HR raised themselves). */
    public List<Map<String, Object>> list(HrContext.Ctx c, String scope, String status) {
        Query q = Query.query(org(c.org()));
        if ("all".equals(scope)) { c.requireAdmin(); q.addCriteria(Criteria.where("raisedById").ne(c.employeeId())); }
        else { if (c.employeeId() == null) return List.of(); q.addCriteria(Criteria.where("raisedById").is(c.employeeId())); }
        if (status != null && !status.isBlank()) q.addCriteria(Criteria.where("status").is(status));
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrGrievance g : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(300), HrGrievance.class)) out.add(view(g, c));
        return out;
    }

    private HrGrievance load(HrContext.Ctx c, String id, boolean needAdmin) {
        HrGrievance g = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrGrievance.class);
        boolean mine = g != null && g.getRaisedById().equals(c.employeeId());
        if (g == null || (needAdmin ? !(c.admin() && !mine) : !(mine || c.admin()))) throw HrException.notFound("case");
        return g;
    }

    public Map<String, Object> get(HrContext.Ctx c, String id) { return view(load(c, id, false), c); }

    /** Adds a note. The raiser may add to their own case until it is closed; HR can always add. */
    public Map<String, Object> addNote(HrContext.Ctx c, String id, String text) {
        HrGrievance g = load(c, id, false);
        String t = text == null ? "" : text.trim();
        if (t.isEmpty() || t.length() > 2000) throw HrException.invalid("INVALID_NOTE", "Write the note, up to 2,000 characters.");
        if ("CLOSED".equals(g.getStatus())) throw HrException.conflict("CLOSED", "This case is closed.");
        HrGrievance.Note n = new HrGrievance.Note(); n.setBy(c.email()); n.setText(t); n.setAt(Instant.now());
        HrGrievance done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").ne("CLOSED")), new Update().push("notes", n).set("updatedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), HrGrievance.class);
        if (done == null) throw HrException.conflict("CLOSED", "This case is closed.");
        return view(done, c);
    }

    public Map<String, Object> setStatus(HrContext.Ctx c, String id, Map<String, Object> b) {
        HrGrievance g = load(c, id, true);
        String st = b.get("status") == null ? "" : String.valueOf(b.get("status"));
        if (!STATUSES.contains(st)) throw HrException.invalid("INVALID_STATUS", "The status is one of " + new TreeSet<>(STATUSES) + ".");
        String res = b.get("resolution") == null ? null : String.valueOf(b.get("resolution")).trim();
        if (("RESOLVED".equals(st) || "CLOSED".equals(st)) && (res == null || res.isEmpty()) && g.getResolution() == null) throw HrException.invalid("RESOLUTION_REQUIRED", "Say how it was resolved.");
        if (res != null && res.length() > 2000) throw HrException.invalid("INVALID_RESOLUTION", "The resolution can be at most 2,000 characters.");
        if ("CLOSED".equals(g.getStatus())) throw HrException.conflict("CLOSED", "This case is closed.");
        Update u = new Update().set("status", st).set("assignedTo", c.email()).set("updatedAt", Instant.now());
        if (res != null && !res.isEmpty()) u.set("resolution", res);
        HrGrievance done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").ne("CLOSED")), u, FindAndModifyOptions.options().returnNew(true), HrGrievance.class);
        if (done == null) throw HrException.conflict("CLOSED", "This case is closed.");
        return view(done, c);
    }
}
