package com.prowosma.backend.hr.payroll;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * PAY-001: salary grades (bands for the basic) and reusable salary structures (component sets). Both are setup data for payroll administrators only.
 * Neither rewrites pay: a structure is copied into each pay version, and a grade is checked when a version is added, so editing either later changes nothing already set.
 */
@Service
public class HrPayStructures {
    private final MongoTemplate mongo;
    private final HrPayroll pay;

    public HrPayStructures(MongoTemplate mongo, HrPayroll pay) { this.mongo = mongo; this.pay = pay; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private static String name(Object o) {
        String n = HrPayroll.text(o);
        if (n == null || n.length() > 80) throw HrException.invalid("INVALID_NAME", "Enter a name of at most 80 characters.");
        return n;
    }

    // ───────────────────────── grades ─────────────────────────
    private Map<String, Object> gradeView(PayGrade g) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", g.getId()); m.put("name", g.getName()); m.put("minBasic", g.getMinBasic().toPlainString()); m.put("maxBasic", g.getMaxBasic().toPlainString()); m.put("active", g.isActive()); m.put("note", g.getNote());
        m.put("inUse", mongo.exists(Query.query(org(g.getOrganizationId()).and("gradeId").is(g.getId())), PayAssignment.class));
        return m;
    }

    public List<Map<String, Object>> grades(HrContext.Ctx c) {
        pay.requireAdminAccess(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayGrade g : mongo.find(Query.query(org(c.org())).with(Sort.by("minBasic", "name")), PayGrade.class)) out.add(gradeView(g));
        return out;
    }

    public Map<String, Object> saveGrade(HrContext.Ctx c, String id, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        String cur = pay.currency(c.org());
        PayGrade g;
        if (id == null) { g = new PayGrade(); g.setId(UUID.randomUUID().toString()); g.setOrganizationId(c.org()); g.setCreatedBy(c.email()); g.setCreatedAt(Instant.now()); }
        else { g = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayGrade.class); if (g == null) throw HrException.notFound("grade"); }
        if (id == null || b.containsKey("name")) g.setName(name(b.get("name")));
        if (id == null || b.containsKey("minBasic")) g.setMinBasic(HrPayroll.money(b.get("minBasic"), "The lowest basic", cur, true));
        if (id == null || b.containsKey("maxBasic")) g.setMaxBasic(HrPayroll.money(b.get("maxBasic"), "The highest basic", cur, false));
        if (g.getMinBasic().compareTo(g.getMaxBasic()) > 0) throw HrException.invalid("INVALID_RANGE", "The lowest basic can't be above the highest.");
        if (b.containsKey("note")) { String n = HrPayroll.text(b.get("note")); if (n != null && n.length() > 300) throw HrException.invalid("INVALID_NOTE", "The note can be at most 300 characters."); g.setNote(n); }
        if (b.containsKey("active")) g.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
        try { mongo.save(g); } catch (DuplicateKeyException e) { throw HrException.conflict("NAME_TAKEN", "A grade with that name already exists."); }
        return gradeView(g);
    }

    // ───────────────────────── structures ─────────────────────────
    private Map<String, Object> structureView(PayStructure s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId()); m.put("name", s.getName()); m.put("description", s.getDescription()); m.put("gradeId", s.getGradeId()); m.put("active", s.isActive());
        List<Map<String, Object>> items = new ArrayList<>();
        for (PayAssignment.Item i : s.getItems()) {
            PayComponent p = mongo.findOne(Query.query(org(s.getOrganizationId()).and("_id").is(i.getComponentId())), PayComponent.class);
            Map<String, Object> x = new LinkedHashMap<>(); x.put("componentId", i.getComponentId()); x.put("name", p == null ? "(removed component)" : p.getName()); x.put("amount", i.getAmount() == null ? null : i.getAmount().toPlainString());
            items.add(x);
        }
        m.put("items", items);
        m.put("timesUsed", mongo.count(Query.query(org(s.getOrganizationId()).and("structureId").is(s.getId())), PayAssignment.class));
        return m;
    }

    public List<Map<String, Object>> structures(HrContext.Ctx c) {
        pay.requireAdminAccess(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayStructure s : mongo.find(Query.query(org(c.org())).with(Sort.by("name")), PayStructure.class)) out.add(structureView(s));
        return out;
    }

    public Map<String, Object> saveStructure(HrContext.Ctx c, String id, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        String cur = pay.currency(c.org());
        PayStructure s;
        if (id == null) { s = new PayStructure(); s.setId(UUID.randomUUID().toString()); s.setOrganizationId(c.org()); s.setCreatedBy(c.email()); s.setCreatedAt(Instant.now()); }
        else { s = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayStructure.class); if (s == null) throw HrException.notFound("structure"); }
        if (id == null || b.containsKey("name")) s.setName(name(b.get("name")));
        if (b.containsKey("description")) { String d = HrPayroll.text(b.get("description")); if (d != null && d.length() > 300) throw HrException.invalid("INVALID_NOTE", "The description can be at most 300 characters."); s.setDescription(d); }
        if (b.containsKey("gradeId")) {
            String gid = HrPayroll.text(b.get("gradeId"));
            if (gid != null && !mongo.exists(Query.query(org(c.org()).and("_id").is(gid)), PayGrade.class)) throw HrException.invalid("GRADE_NOT_FOUND", "That salary grade doesn't exist.");
            s.setGradeId(gid);
        }
        if (b.containsKey("items") || id == null) {
            List<PayAssignment.Item> items = new ArrayList<>(); Set<String> seen = new HashSet<>();
            if (b.get("items") instanceof List<?> raw) {
                if (raw.size() > 50) throw HrException.invalid("INVALID_ITEMS", "At most 50 components.");
                for (Object o : raw) {
                    if (!(o instanceof Map<?, ?> m)) throw HrException.invalid("INVALID_ITEMS", "Each component needs an id.");
                    String cid = String.valueOf(m.get("componentId"));
                    if (!seen.add(cid)) throw HrException.invalid("DUPLICATE_COMPONENT", "A component can be used only once.");
                    PayComponent p = mongo.findOne(Query.query(org(c.org()).and("_id").is(cid)), PayComponent.class);
                    if (p == null) throw HrException.invalid("COMPONENT_NOT_FOUND", "A component doesn't exist.");
                    if (!p.isActive()) throw HrException.invalid("COMPONENT_INACTIVE", "\"" + p.getName() + "\" is switched off.");
                    PayAssignment.Item it = new PayAssignment.Item(); it.setComponentId(cid);
                    if (p.getCalc().equals("FIXED")) it.setAmount(HrPayroll.money(m.get("amount"), "The amount for " + p.getName(), cur, true));
                    items.add(it);
                }
            }
            s.setItems(items);
        }
        if (b.containsKey("active")) s.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
        s.setUpdatedAt(Instant.now());
        try { mongo.save(s); } catch (DuplicateKeyException e) { throw HrException.conflict("NAME_TAKEN", "A structure with that name already exists."); }
        return structureView(s);
    }
}
