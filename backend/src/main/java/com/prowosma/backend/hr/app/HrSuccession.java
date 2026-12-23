package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrDesignation;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrSuccessor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Succession planning: for a role (designation), who could step into it and how soon. Confidential to HR administrators; the people named are not told.
 * It records a judgement, nothing more: naming a successor changes nobody's role, pay or access.
 */
@Service
public class HrSuccession {
    public static final List<String> READINESS = List.of("READY_NOW", "WITHIN_1_YEAR", "WITHIN_2_YEARS", "LATER");
    static final int MAX_PER_ROLE = 10;

    private final MongoTemplate mongo;

    public HrSuccession(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    public Map<String, Object> add(HrContext.Ctx c, String designationId, String employeeId, String readiness, String notes) {
        c.requireAdmin();
        HrDesignation d = designationId == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(designationId)), HrDesignation.class);
        if (d == null) throw HrException.notFound("role");
        HrEmployee e = employeeId == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(employeeId)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        if (!READINESS.contains(readiness)) throw HrException.invalid("INVALID_READINESS", "Choose ready now, within 1 year, within 2 years or later.");
        if (notes != null && notes.length() > 500) throw HrException.invalid("NOTES_TOO_LONG", "Keep notes to 500 characters.");
        if (!isActive(e)) throw HrException.invalid("NOT_ACTIVE", "That person has left the company.");
        if (designationId.equals(e.getDesignationId()))
            throw HrException.invalid("ALREADY_IN_ROLE", "That person already holds this role.");
        HrSuccessor existing = mongo.findOne(Query.query(org(c.org()).and("designationId").is(designationId).and("employeeId").is(employeeId)), HrSuccessor.class);
        if (existing == null && mongo.count(Query.query(org(c.org()).and("designationId").is(designationId)), HrSuccessor.class) >= MAX_PER_ROLE)
            throw HrException.invalid("TOO_MANY", "A role can have at most " + MAX_PER_ROLE + " named successors.");
        HrSuccessor s = existing != null ? existing : new HrSuccessor();
        if (existing == null) { s.setId(UUID.randomUUID().toString()); s.setOrganizationId(c.org()); s.setDesignationId(designationId); s.setEmployeeId(employeeId); }
        s.setReadiness(readiness); s.setNotes(notes == null || notes.isBlank() ? null : notes.trim()); s.setAddedBy(c.email()); s.setAddedAt(Instant.now());
        mongo.save(s);
        return view(s, e);
    }

    public void remove(HrContext.Ctx c, String id) {
        c.requireAdmin();
        if (mongo.remove(Query.query(org(c.org()).and("_id").is(id)), HrSuccessor.class).getDeletedCount() == 0) throw HrException.notFound("successor");
    }

    /** Every role that has named successors, plus roles held by one person only and with nobody named (a succession gap). */
    public Map<String, Object> plan(HrContext.Ctx c) {
        c.requireAdmin();
        Map<String, HrEmployee> people = new HashMap<>();
        for (HrEmployee e : mongo.find(Query.query(org(c.org())), HrEmployee.class)) people.put(e.getId(), e);
        Map<String, List<HrSuccessor>> byRole = new HashMap<>();
        for (HrSuccessor s : mongo.find(Query.query(org(c.org())), HrSuccessor.class)) byRole.computeIfAbsent(s.getDesignationId(), k -> new ArrayList<>()).add(s);
        Map<String, List<HrEmployee>> holders = new HashMap<>();
        for (HrEmployee e : people.values()) if (e.getDesignationId() != null && isActive(e)) holders.computeIfAbsent(e.getDesignationId(), k -> new ArrayList<>()).add(e);
        List<Map<String, Object>> roles = new ArrayList<>();
        List<Map<String, Object>> gaps = new ArrayList<>();
        for (HrDesignation d : mongo.find(Query.query(org(c.org())), HrDesignation.class)) {
            List<HrEmployee> h = holders.getOrDefault(d.getId(), List.of());
            // a named successor who has since left, or who now holds this very role, no longer counts
            List<HrSuccessor> ss = byRole.getOrDefault(d.getId(), List.of()).stream().filter(x -> { HrEmployee pe = people.get(x.getEmployeeId()); return pe != null && isActive(pe) && !d.getId().equals(pe.getDesignationId()); }).toList();
            if (ss.isEmpty() && h.size() == 1) { gaps.add(Map.of("designationId", d.getId(), "title", d.getTitle(), "holder", name(h.get(0)))); }
            if (ss.isEmpty()) continue;
            List<Map<String, Object>> sv = new ArrayList<>();
            for (HrSuccessor s : ss) if (people.get(s.getEmployeeId()) != null) sv.add(view(s, people.get(s.getEmployeeId())));
            sv.sort(Comparator.comparingInt(m -> READINESS.indexOf(String.valueOf(m.get("readiness")))));
            roles.add(Map.of("designationId", d.getId(), "title", d.getTitle(), "holders", h.stream().map(HrSuccession::name).sorted().toList(), "successors", sv));
        }
        roles.sort(Comparator.comparing(m -> String.valueOf(m.get("title"))));
        gaps.sort(Comparator.comparing(m -> String.valueOf(m.get("title"))));
        return Map.of("roles", roles, "gaps", gaps);
    }

    private static boolean isActive(HrEmployee e) { return !"TERMINATED".equals(e.getStatus()); }
    private static String name(HrEmployee e) { return ((e.getFirstName() == null ? "" : e.getFirstName()) + " " + (e.getLastName() == null ? "" : e.getLastName())).trim(); }
    private static Map<String, Object> view(HrSuccessor s, HrEmployee e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId()); m.put("designationId", s.getDesignationId()); m.put("employeeId", s.getEmployeeId()); m.put("name", name(e));
        m.put("readiness", s.getReadiness()); m.put("notes", s.getNotes()); m.put("addedBy", s.getAddedBy());
        return m;
    }
}
