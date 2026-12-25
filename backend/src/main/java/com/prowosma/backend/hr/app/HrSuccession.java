package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrDesignation;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrSuccessor;
import com.prowosma.backend.hr.model.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Update;
import java.time.LocalDate;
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

    // ───────────────────────── suggestions from skills ─────────────────────────

    /**
     * People who could be considered for a role, ranked by how many of the role's skill requirements (HR-014) they already meet. A suggestion is a starting point for
     * HR's judgement: it ignores performance, potential and willingness, and naming someone is still a separate act.
     */
    public Map<String, Object> suggest(HrContext.Ctx c, String designationId) {
        c.requireAdmin();
        HrDesignation d = designationId == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(designationId)), HrDesignation.class);
        if (d == null) throw HrException.notFound("role");
        List<HrRoleRequirement> reqs = mongo.find(Query.query(org(c.org()).and("designationId").is(designationId)), HrRoleRequirement.class);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("designationId", d.getId()); out.put("title", d.getTitle()); out.put("required", reqs.size());
        if (reqs.isEmpty()) { out.put("suggestions", List.of()); out.put("message", "This role has no skill requirements yet, so there is nothing to match people against. Add them under Workforce."); return out; }
        Map<String, HrSkill> skills = new HashMap<>();
        for (HrSkill k : mongo.find(Query.query(org(c.org())), HrSkill.class)) skills.put(k.getId(), k);
        Set<String> named = new HashSet<>();
        for (HrSuccessor s : mongo.find(Query.query(org(c.org()).and("designationId").is(designationId)), HrSuccessor.class)) named.add(s.getEmployeeId());
        Map<String, Map<String, HrEmployeeSkill>> have = new HashMap<>();
        for (HrEmployeeSkill k : mongo.find(Query.query(org(c.org())), HrEmployeeSkill.class)) have.computeIfAbsent(k.getEmployeeId(), x -> new HashMap<>()).put(k.getSkillId(), k);
        String today = LocalDate.now().toString();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (HrEmployee e : mongo.find(Query.query(org(c.org()).and("status").ne("TERMINATED")), HrEmployee.class)) {
            if (designationId.equals(e.getDesignationId())) continue;
            int met = 0; List<String> missing = new ArrayList<>();
            for (HrRoleRequirement r : reqs) {
                HrEmployeeSkill k = have.getOrDefault(e.getId(), Map.of()).get(r.getSkillId());
                if ("MET".equals(HrCompetency.statusOf(k, r.getRequiredLevel(), today))) met++;
                else missing.add((skills.get(r.getSkillId()) == null ? "a skill" : skills.get(r.getSkillId()).getName()) + " level " + r.getRequiredLevel());
            }
            if (met == 0) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("employeeId", e.getId()); m.put("name", name(e)); m.put("met", met); m.put("required", reqs.size());
            m.put("coveragePercent", Math.round(met * 10000.0 / reqs.size()) / 100.0); m.put("stillNeeds", missing); m.put("alreadyNamed", named.contains(e.getId()));
            rows.add(m);
        }
        rows.sort(Comparator.<Map<String, Object>>comparingInt(m -> -((Number) m.get("met")).intValue()).thenComparing(m -> String.valueOf(m.get("name"))));
        out.put("suggestions", rows.size() > 10 ? new ArrayList<>(rows.subList(0, 10)) : rows);
        return out;
    }

    // ───────────────────────── talent pools ─────────────────────────
    static final int MAX_POOLS = 20, MAX_MEMBERS = 100;

    private HrTalentPool pool(HrContext.Ctx c, String id) {
        HrTalentPool p = id == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrTalentPool.class);
        if (p == null) throw HrException.notFound("talent pool");
        return p;
    }

    private Map<String, Object> poolView(HrContext.Ctx c, HrTalentPool p) {
        Map<String, HrEmployee> people = new HashMap<>();
        for (HrEmployee e : mongo.find(Query.query(org(c.org()).and("_id").in(p.getMembers().stream().map(HrTalentPool.Member::getEmployeeId).toList())), HrEmployee.class)) people.put(e.getId(), e);
        List<Map<String, Object>> ms = new ArrayList<>();
        for (HrTalentPool.Member m : p.getMembers()) {
            HrEmployee e = people.get(m.getEmployeeId());
            if (e == null || !isActive(e)) continue;   // someone who has left drops out of the view; the record stays until removed
            Map<String, Object> x = new LinkedHashMap<>(); x.put("employeeId", e.getId()); x.put("name", name(e)); x.put("note", m.getNote()); x.put("addedBy", m.getAddedBy());
            ms.add(x);
        }
        ms.sort(Comparator.comparing(m -> String.valueOf(m.get("name"))));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", p.getId()); v.put("name", p.getName()); v.put("description", p.getDescription()); v.put("members", ms);
        return v;
    }

    public List<Map<String, Object>> pools(HrContext.Ctx c) {
        c.requireAdmin();
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrTalentPool p : mongo.find(Query.query(org(c.org())).with(org.springframework.data.domain.Sort.by("name")), HrTalentPool.class)) out.add(poolView(c, p));
        return out;
    }

    public Map<String, Object> createPool(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        String n = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim();
        if (n.isEmpty() || n.length() > 60) throw HrException.invalid("INVALID_NAME", "Enter a name of at most 60 characters.");
        String d = b.get("description") == null ? null : String.valueOf(b.get("description")).trim();
        if (d != null && d.length() > 300) throw HrException.invalid("INVALID_DESCRIPTION", "The description can be at most 300 characters.");
        if (mongo.count(Query.query(org(c.org())), HrTalentPool.class) >= MAX_POOLS) throw HrException.conflict("TOO_MANY_POOLS", "There can be at most " + MAX_POOLS + " talent pools.");
        HrTalentPool p = new HrTalentPool(); p.setId(UUID.randomUUID().toString()); p.setOrganizationId(c.org()); p.setName(n); p.setDescription(d == null || d.isEmpty() ? null : d); p.setCreatedBy(c.email()); p.setCreatedAt(Instant.now());
        try { mongo.insert(p); } catch (DuplicateKeyException e) { throw HrException.conflict("NAME_TAKEN", "A pool with that name already exists."); }
        return poolView(c, p);
    }

    public void deletePool(HrContext.Ctx c, String id) {
        c.requireAdmin();
        if (mongo.remove(Query.query(org(c.org()).and("_id").is(id)), HrTalentPool.class).getDeletedCount() == 0) throw HrException.notFound("talent pool");
    }

    /** Adds a person, or updates their note if they are already in. The size limit is part of the conditional update, so two people adding at once can't pass it. */
    public Map<String, Object> addToPool(HrContext.Ctx c, String id, String employeeId, String note) {
        c.requireAdmin();
        pool(c, id);
        HrEmployee e = employeeId == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(employeeId)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        if (!isActive(e)) throw HrException.invalid("NOT_ACTIVE", "That person has left the company.");
        String n = note == null ? null : note.trim();
        if (n != null && n.length() > 300) throw HrException.invalid("NOTE_TOO_LONG", "Keep the note to 300 characters.");
        // people who have since left no longer count towards the size limit
        HrTalentPool current = pool(c, id);
        List<String> gone = new ArrayList<>();
        for (HrEmployee x : mongo.find(Query.query(org(c.org()).and("_id").in(current.getMembers().stream().map(HrTalentPool.Member::getEmployeeId).toList()).and("status").is("TERMINATED")), HrEmployee.class)) gone.add(x.getId());
        if (!gone.isEmpty()) mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id)), new Update().pull("members", new org.bson.Document("employeeId", new org.bson.Document("$in", gone))), HrTalentPool.class);
        HrTalentPool.Member m = new HrTalentPool.Member(); m.setEmployeeId(employeeId); m.setNote(n == null || n.isEmpty() ? null : n); m.setAddedBy(c.email()); m.setAddedAt(Instant.now());
        long updated = mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id).and("members.employeeId").is(employeeId)), new Update().set("members.$.note", m.getNote()), HrTalentPool.class).getModifiedCount();
        if (updated == 0) {
            boolean exists = mongo.exists(Query.query(org(c.org()).and("_id").is(id).and("members.employeeId").is(employeeId)), HrTalentPool.class);
            if (!exists) {
                HrTalentPool won = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("members.employeeId").ne(employeeId).and("members." + (MAX_MEMBERS - 1)).exists(false)), new Update().push("members", m), FindAndModifyOptions.options().returnNew(true), HrTalentPool.class);
                if (won == null) throw HrException.conflict("POOL_FULL", "A pool can hold at most " + MAX_MEMBERS + " people.");
            }
        }
        return poolView(c, pool(c, id));
    }

    public Map<String, Object> removeFromPool(HrContext.Ctx c, String id, String employeeId) {
        c.requireAdmin();
        pool(c, id);
        mongo.updateFirst(Query.query(org(c.org()).and("_id").is(id)), new Update().pull("members", new org.bson.Document("employeeId", employeeId)), HrTalentPool.class);
        return poolView(c, pool(c, id));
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
