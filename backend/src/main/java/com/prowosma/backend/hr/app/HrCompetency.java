package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.*;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Competency framework and gap analysis (HR-014). HR says which skills and certifications each role needs and at what level; a person's gaps are then the differences between
 * that and the skills recorded for them. An expired certification counts as missing. It informs development and hiring; it does not decide pay, promotion or access.
 */
@Service
public class HrCompetency {
    private final MongoTemplate mongo;
    private final HrService hr;

    public HrCompetency(MongoTemplate mongo, HrService hr) { this.mongo = mongo; this.hr = hr; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String name(HrEmployee e) { return (e.getFirstName() + " " + e.getLastName()).trim(); }

    private HrDesignation designation(String org, String id) {
        HrDesignation d = id == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(id)), HrDesignation.class);
        if (d == null) throw HrException.notFound("role");
        return d;
    }

    /** Requirements of one role (everyone may read: it is what the role asks of people), or of every role. */
    public List<Map<String, Object>> requirements(HrContext.Ctx c, String designationId) {
        Criteria cr = org(c.org());
        if (designationId != null && !designationId.isBlank()) cr = cr.and("designationId").is(designationId);
        Map<String, HrSkill> skills = new HashMap<>(); Map<String, HrDesignation> roles = new HashMap<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrRoleRequirement r : mongo.find(Query.query(cr).limit(2000), HrRoleRequirement.class)) {
            HrSkill s = skills.computeIfAbsent(r.getSkillId(), k -> mongo.findOne(Query.query(org(c.org()).and("_id").is(k)), HrSkill.class));
            HrDesignation d = roles.computeIfAbsent(r.getDesignationId(), k -> mongo.findOne(Query.query(org(c.org()).and("_id").is(k)), HrDesignation.class));
            if (s == null || d == null) continue;
            out.add(Map.of("id", r.getId(), "designationId", d.getId(), "role", d.getTitle(), "skillId", s.getId(), "skill", s.getName(), "kind", s.getKind(), "requiredLevel", r.getRequiredLevel()));
        }
        out.sort(Comparator.comparing((Map<String, Object> m) -> String.valueOf(m.get("role"))).thenComparing(m -> String.valueOf(m.get("skill"))));
        return out;
    }

    public Map<String, Object> setRequirement(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        HrDesignation d = designation(c.org(), b.get("designationId") == null ? null : String.valueOf(b.get("designationId")));
        HrSkill s = mongo.findOne(Query.query(org(c.org()).and("_id").is(String.valueOf(b.get("skillId"))).and("active").is(true)), HrSkill.class);
        if (s == null) throw HrException.invalid("INVALID_SKILL", "Choose a skill or certification from the list.");
        int level;
        try { level = Integer.parseInt(String.valueOf(b.get("requiredLevel")).trim()); if (level < 1 || level > 5) throw new NumberFormatException(); }
        catch (NumberFormatException e) { throw HrException.invalid("INVALID_LEVEL", "The level is a whole number from 1 to 5."); }
        // one row per role and skill: the id is the pair, so two requests at once land on the same row
        String id = c.org() + ":" + d.getId() + ":" + s.getId();
        HrRoleRequirement r = new HrRoleRequirement();
        r.setId(id); r.setOrganizationId(c.org()); r.setDesignationId(d.getId()); r.setSkillId(s.getId()); r.setRequiredLevel(level); r.setUpdatedBy(c.email()); r.setUpdatedAt(Instant.now());
        mongo.save(r);
        return Map.of("id", id, "designationId", d.getId(), "role", d.getTitle(), "skillId", s.getId(), "skill", s.getName(), "kind", s.getKind(), "requiredLevel", level);
    }

    public void removeRequirement(HrContext.Ctx c, String id) {
        c.requireAdmin();
        if (mongo.remove(Query.query(org(c.org()).and("_id").is(id)), HrRoleRequirement.class).getDeletedCount() == 0) throw HrException.notFound("requirement");
    }

    /** MET, BELOW (has it, level too low), MISSING (not recorded), or EXPIRED (a certification that has lapsed). */
    public static String statusOf(HrEmployeeSkill have, int required, String today) {
        if (have == null) return "MISSING";
        if (have.getExpiresOn() != null && have.getExpiresOn().compareTo(today) < 0) return "EXPIRED";
        return have.getLevel() >= required ? "MET" : "BELOW";
    }

    /** One person against the requirements of their own role. The person, the managers above them and HR may read it. */
    public Map<String, Object> gapsFor(HrContext.Ctx c, String employeeId) {
        HrEmployee e = employeeId == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(employeeId)), HrEmployee.class);
        if (e == null || (!e.getId().equals(c.employeeId()) && !hr.canManage(c, e))) throw HrException.notFound("employee");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("employeeId", e.getId()); out.put("employee", name(e));
        HrDesignation d = e.getDesignationId() == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(e.getDesignationId())), HrDesignation.class);
        out.put("role", d == null ? null : d.getTitle());
        if (d == null) { out.put("rows", List.of()); out.put("message", "This person has no role set, so there is nothing to compare against."); return out; }
        String today = LocalDate.now().toString();
        Map<String, HrEmployeeSkill> have = new HashMap<>();
        for (HrEmployeeSkill k : mongo.find(Query.query(org(c.org()).and("employeeId").is(e.getId())), HrEmployeeSkill.class)) have.put(k.getSkillId(), k);
        List<Map<String, Object>> rows = new ArrayList<>();
        int met = 0;
        for (Map<String, Object> r : requirements(c, d.getId())) {
            HrEmployeeSkill k = have.get((String) r.get("skillId"));
            int req = (Integer) r.get("requiredLevel");
            String st = statusOf(k, req, today);
            if ("MET".equals(st)) met++;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("skill", r.get("skill")); m.put("kind", r.get("kind")); m.put("requiredLevel", req); m.put("currentLevel", k == null ? null : k.getLevel()); m.put("status", st);
            m.put("gap", "MET".equals(st) ? 0 : k == null || "EXPIRED".equals(st) ? req : req - k.getLevel());
            if (k != null && k.getExpiresOn() != null) m.put("expiresOn", k.getExpiresOn());
            rows.add(m);
        }
        out.put("rows", rows); out.put("met", met); out.put("required", rows.size());
        out.put("coveragePercent", rows.isEmpty() ? null : Math.round(met * 10000.0 / rows.size()) / 100.0);
        return out;
    }

    /** Across the company: for each role, how many people meet each requirement; and the skills with the biggest shortfall. HR only. */
    public Map<String, Object> summary(HrContext.Ctx c) {
        c.requireAdmin();
        String today = LocalDate.now().toString();
        Map<String, List<HrEmployee>> byRole = new HashMap<>();
        for (HrEmployee e : mongo.find(Query.query(org(c.org()).and("status").ne("TERMINATED")).limit(10000), HrEmployee.class)) if (e.getDesignationId() != null) byRole.computeIfAbsent(e.getDesignationId(), k -> new ArrayList<>()).add(e);
        Map<String, Map<String, HrEmployeeSkill>> held = new HashMap<>();
        for (HrEmployeeSkill k : mongo.find(Query.query(org(c.org())), HrEmployeeSkill.class)) held.computeIfAbsent(k.getEmployeeId(), x -> new HashMap<>()).put(k.getSkillId(), k);
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, long[]> shortfall = new HashMap<>();   // skill name -> [people short, requirement rows]
        for (Map<String, Object> r : requirements(c, null)) {
            List<HrEmployee> people = byRole.getOrDefault((String) r.get("designationId"), List.of());
            long met = 0, below = 0, missing = 0, expired = 0;
            for (HrEmployee e : people) {
                switch (statusOf(held.getOrDefault(e.getId(), Map.of()).get((String) r.get("skillId")), (Integer) r.get("requiredLevel"), today)) {
                    case "MET" -> met++; case "BELOW" -> below++; case "EXPIRED" -> expired++; default -> missing++;
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("role", r.get("role")); m.put("skill", r.get("skill")); m.put("requiredLevel", r.get("requiredLevel")); m.put("people", people.size());
            m.put("met", met); m.put("below", below); m.put("missing", missing); m.put("expired", expired);
            rows.add(m);
            shortfall.computeIfAbsent((String) r.get("skill"), k -> new long[2])[0] += below + missing + expired;
        }
        List<Map<String, Object>> top = new ArrayList<>();
        shortfall.forEach((k, v) -> { if (v[0] > 0) top.add(Map.of("skill", k, "peopleShort", v[0])); });
        top.sort(Comparator.comparingLong((Map<String, Object> m) -> -(long) m.get("peopleShort")).thenComparing(m -> String.valueOf(m.get("skill"))));
        return Map.of("rows", rows, "biggestGaps", top.stream().limit(10).toList());
    }
}
