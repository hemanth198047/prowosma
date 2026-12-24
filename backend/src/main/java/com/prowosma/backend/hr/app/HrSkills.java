package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrEmployeeSkill;
import com.prowosma.backend.hr.model.HrSkill;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** Skills and certifications: a workspace catalogue, and each person's level in it. People keep their own; HR and managers above them can read and edit too. */
@Service
public class HrSkills {
    private final MongoTemplate mongo;
    private final HrService hr;

    public HrSkills(MongoTemplate mongo, HrService hr) { this.mongo = mongo; this.hr = hr; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private Map<String, Object> skillView(HrSkill s) { return Map.of("id", s.getId(), "name", s.getName(), "kind", s.getKind(), "active", s.isActive()); }

    public List<Map<String, Object>> catalogue(HrContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrSkill s : mongo.find(Query.query(org(c.org())).with(Sort.by("name")), HrSkill.class)) out.add(skillView(s));
        return out;
    }

    public Map<String, Object> saveSkill(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        HrSkill s = id == null ? new HrSkill() : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrSkill.class);
        if (s == null) throw HrException.notFound("skill");
        String name = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim();
        if (name.isEmpty() || name.length() > 80) throw HrException.invalid("INVALID_NAME", "Give it a name of at most 80 characters.");
        if (!name.equalsIgnoreCase(s.getName() == null ? "" : s.getName()) && mongo.exists(Query.query(org(c.org()).and("name").regex("^" + java.util.regex.Pattern.quote(name) + "$", "i")), HrSkill.class)) throw HrException.conflict("DUPLICATE_SKILL", "That is already in the list.");
        if (id == null) { s.setId(UUID.randomUUID().toString()); s.setOrganizationId(c.org()); String k = b.get("kind") == null ? "SKILL" : String.valueOf(b.get("kind")); if (!k.equals("SKILL") && !k.equals("CERTIFICATION")) throw HrException.invalid("INVALID_KIND", "It is a SKILL or a CERTIFICATION."); s.setKind(k); }
        s.setName(name);
        if (b.containsKey("active")) s.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
        mongo.save(s);
        return skillView(s);
    }

    private HrEmployee target(HrContext.Ctx c, String employeeId, boolean write) {
        HrEmployee e = employeeId == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(employeeId)), HrEmployee.class);
        if (e == null || (!e.getId().equals(c.employeeId()) && !hr.canManage(c, e) && write)) throw HrException.notFound("employee");
        return e;
    }

    public List<Map<String, Object>> forEmployee(HrContext.Ctx c, String employeeId) {
        target(c, employeeId, false); // skills are directory-level information: anyone in the workspace with HR access can read
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, HrSkill> cat = new HashMap<>();
        String today = LocalDate.now().toString();
        for (HrEmployeeSkill k : mongo.find(Query.query(org(c.org()).and("employeeId").is(employeeId)), HrEmployeeSkill.class)) {
            HrSkill s = cat.computeIfAbsent(k.getSkillId(), id -> mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrSkill.class));
            if (s == null) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", k.getId()); m.put("skillId", s.getId()); m.put("name", s.getName()); m.put("kind", s.getKind()); m.put("level", k.getLevel()); m.put("issuedOn", k.getIssuedOn()); m.put("expiresOn", k.getExpiresOn()); m.put("note", k.getNote());
            m.put("expired", k.getExpiresOn() != null && k.getExpiresOn().compareTo(today) < 0);
            out.add(m);
        }
        out.sort(Comparator.comparing(m -> String.valueOf(m.get("name"))));
        return out;
    }

    /** Sets or updates one skill for a person. One row per person and skill. */
    public Map<String, Object> setSkill(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        HrEmployee e = target(c, employeeId, true);
        HrSkill s = mongo.findOne(Query.query(org(c.org()).and("_id").is(String.valueOf(b.get("skillId"))).and("active").is(true)), HrSkill.class);
        if (s == null) throw HrException.invalid("INVALID_SKILL", "Choose a skill from the list.");
        int level;
        try { level = Integer.parseInt(String.valueOf(b.get("level")).trim()); if (level < 1 || level > 5) throw new NumberFormatException(); } catch (NumberFormatException ex) { throw HrException.invalid("INVALID_LEVEL", "The level is 1 (beginner) to 5 (expert)."); }
        String issued = null, expires = null;
        if ("CERTIFICATION".equals(s.getKind())) {
            try { if (b.get("issuedOn") != null && !String.valueOf(b.get("issuedOn")).isBlank()) issued = LocalDate.parse(String.valueOf(b.get("issuedOn")).trim()).toString(); if (b.get("expiresOn") != null && !String.valueOf(b.get("expiresOn")).isBlank()) expires = LocalDate.parse(String.valueOf(b.get("expiresOn")).trim()).toString(); }
            catch (RuntimeException ex) { throw HrException.invalid("INVALID_DATE", "Enter dates as year-month-day."); }
            if (issued != null && expires != null && expires.compareTo(issued) < 0) throw HrException.invalid("INVALID_DATE", "It can't expire before it was issued.");
        }
        String note = b.get("note") == null ? null : String.valueOf(b.get("note")).trim();
        if (note != null && note.length() > 300) throw HrException.invalid("INVALID_NOTE", "The note can be at most 300 characters.");
        HrEmployeeSkill k = mongo.findOne(Query.query(org(c.org()).and("employeeId").is(e.getId()).and("skillId").is(s.getId())), HrEmployeeSkill.class);
        if (k == null) { k = new HrEmployeeSkill(); k.setId(UUID.randomUUID().toString()); k.setOrganizationId(c.org()); k.setEmployeeId(e.getId()); k.setSkillId(s.getId()); }
        k.setLevel(level); k.setIssuedOn(issued); k.setExpiresOn(expires); k.setNote(note == null || note.isEmpty() ? null : note); k.setUpdatedBy(c.email()); k.setUpdatedAt(Instant.now());
        mongo.save(k);
        return Map.of("id", k.getId(), "skillId", s.getId(), "level", level);
    }

    public void removeSkill(HrContext.Ctx c, String employeeId, String skillId) {
        HrEmployee e = target(c, employeeId, true);
        mongo.remove(Query.query(org(c.org()).and("employeeId").is(e.getId()).and("skillId").is(skillId)), HrEmployeeSkill.class);
    }

    /** Who has a skill at or above a level, for finding people. HR only; certifications show whether they have lapsed. */
    public List<Map<String, Object>> whoHas(HrContext.Ctx c, String skillId, int minLevel) {
        c.requireAdmin();
        String today = LocalDate.now().toString();
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, HrEmployee> cache = new HashMap<>();
        for (HrEmployeeSkill k : mongo.find(Query.query(org(c.org()).and("skillId").is(skillId).and("level").gte(Math.max(1, minLevel))).limit(1000), HrEmployeeSkill.class)) {
            HrEmployee e = cache.computeIfAbsent(k.getEmployeeId(), id -> mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrEmployee.class));
            if (e == null || "TERMINATED".equals(e.getStatus())) continue;
            out.add(Map.of("employeeId", e.getId(), "name", (e.getFirstName() + " " + e.getLastName()).trim(), "level", k.getLevel(), "expired", k.getExpiresOn() != null && k.getExpiresOn().compareTo(today) < 0));
        }
        out.sort(Comparator.comparing((Map<String, Object> m) -> (Integer) m.get("level")).reversed());
        return out;
    }

    /** Certifications that have lapsed or lapse within the next N days (1 to 365), for HR to chase. Current employees only. Nothing is sent. */
    public List<Map<String, Object>> expiringCertifications(HrContext.Ctx c, int days) {
        c.requireAdmin();
        if (days < 1 || days > 365) throw HrException.invalid("INVALID_DAYS", "Look ahead 1 to 365 days.");
        String today = LocalDate.now().toString(), limit = LocalDate.now().plusDays(days).toString();
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, HrEmployee> people = new HashMap<>(); Map<String, HrSkill> skills = new HashMap<>();
        for (HrEmployeeSkill k : mongo.find(Query.query(org(c.org()).and("expiresOn").ne(null).lte(limit)).with(Sort.by("expiresOn")).limit(1000), HrEmployeeSkill.class)) {
            HrEmployee e = people.computeIfAbsent(k.getEmployeeId(), id -> mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrEmployee.class));
            HrSkill s = skills.computeIfAbsent(k.getSkillId(), id -> mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrSkill.class));
            if (e == null || s == null || "TERMINATED".equals(e.getStatus()) || !"CERTIFICATION".equals(s.getKind())) continue;
            out.add(Map.of("employeeId", e.getId(), "name", (e.getFirstName() + " " + e.getLastName()).trim(), "certification", s.getName(), "expiresOn", k.getExpiresOn(), "expired", k.getExpiresOn().compareTo(today) < 0));
        }
        return out;
    }
}
