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
        PayGrade.Band now = g.bandOn(java.time.LocalDate.now().toString());
        m.put("id", g.getId()); m.put("name", g.getName()); m.put("minBasic", now.getMin().toPlainString()); m.put("maxBasic", now.getMax().toPlainString());
        List<Map<String, Object>> bands = new ArrayList<>();
        for (PayGrade.Band x : g.getBands()) { Map<String, Object> bm = new LinkedHashMap<>(); bm.put("from", "0000-01-01".equals(x.getFrom()) ? null : x.getFrom()); bm.put("min", x.getMin().toPlainString()); bm.put("max", x.getMax().toPlainString()); bm.put("changedBy", x.getChangedBy()); bands.add(bm); }
        m.put("bands", bands); m.put("active", g.isActive()); m.put("note", g.getNote());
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
        BigDecimal newMin = id == null || b.containsKey("minBasic") ? HrPayroll.money(b.get("minBasic"), "The lowest basic", cur, true) : g.getMinBasic();
        BigDecimal newMax = id == null || b.containsKey("maxBasic") ? HrPayroll.money(b.get("maxBasic"), "The highest basic", cur, false) : g.getMaxBasic();
        if (newMin.compareTo(newMax) > 0) throw HrException.invalid("INVALID_RANGE", "The lowest basic can't be above the highest.");
        if (id == null) {
            g.setMinBasic(newMin); g.setMaxBasic(newMax);
            PayGrade.Band first = new PayGrade.Band(); first.setFrom("0000-01-01"); first.setMin(newMin); first.setMax(newMax); first.setChangedBy(c.email()); first.setChangedAt(Instant.now()); g.getBands().add(first);
        } else if (!(newMin.compareTo(g.latestBand().getMin()) == 0 && newMax.compareTo(g.latestBand().getMax()) == 0)
                && !(HrPayroll.text(b.get("bandEffectiveFrom")) == null && newMin.compareTo(g.bandOn(java.time.LocalDate.now().toString()).getMin()) == 0 && newMax.compareTo(g.bandOn(java.time.LocalDate.now().toString()).getMax()) == 0)) {   // a rename that repeats today's band must not overwrite a scheduled one
            // a different band is a dated change: never from a day that has passed, so pay already set is not quietly judged by a new band
            String from = HrPayroll.text(b.get("bandEffectiveFrom"));
            String today = java.time.LocalDate.now().toString();
            if (from == null) from = java.time.LocalDate.now().plusMonths(1).withDayOfMonth(1).toString();
            try { java.time.LocalDate.parse(from); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", "Give the date the new band starts as yyyy-mm-dd."); }
            if (from.compareTo(today) < 0) throw HrException.invalid("RETROACTIVE_BAND", "A new band can't start on a day that has already passed. Choose today or later.");
            if (g.getBands().isEmpty()) { PayGrade.Band old = new PayGrade.Band(); old.setFrom("0000-01-01"); old.setMin(g.getMinBasic()); old.setMax(g.getMaxBasic()); old.setChangedBy("(before dated bands)"); g.getBands().add(old); }
            PayGrade.Band nb = new PayGrade.Band(); nb.setFrom(from); nb.setMin(newMin); nb.setMax(newMax); nb.setChangedBy(c.email()); nb.setChangedAt(Instant.now());
            PayGrade.Band sameDay = null; for (PayGrade.Band x : g.getBands()) if (x.getFrom().equals(from)) sameDay = x;
            if (sameDay != null) { if (from.compareTo(today) <= 0) throw HrException.conflict("BAND_EXISTS", "A band already starts on that day."); g.getBands().remove(sameDay); }
            g.getBands().add(nb);
            PayGrade.Band now = g.bandOn(today); g.setMinBasic(now.getMin()); g.setMaxBasic(now.getMax());
        }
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
                    String sg = b.containsKey("gradeId") ? HrPayroll.text(b.get("gradeId")) : s.getGradeId();
                    if (sg != null && p.getEligibleGradeIds() != null && !p.getEligibleGradeIds().isEmpty() && !p.getEligibleGradeIds().contains(sg))
                        throw HrException.invalid("NOT_ELIGIBLE", "\"" + p.getName() + "\" is only for certain grades and this structure's grade isn't one of them.");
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

    // ───────────────────────── delete or archive ─────────────────────────
    /** A grade nobody was ever paid in or placed by can be deleted. One that pay history refers to is archived instead, so history keeps its meaning. */
    public Map<String, Object> deleteGrade(HrContext.Ctx c, String id) {
        pay.requireAdminAccess(c);
        PayGrade g = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayGrade.class);
        if (g == null) throw HrException.notFound("grade");
        boolean used = mongo.exists(Query.query(org(c.org()).and("gradeId").is(id)), PayAssignment.class)
                || mongo.exists(Query.query(org(c.org()).and("gradeId").is(id)), PayStructure.class)
                || mongo.exists(Query.query(org(c.org()).and("gradeId").is(id)), PayPlacementRule.class)
                || mongo.exists(Query.query(org(c.org()).and("eligibleGradeIds").is(id)), PayComponent.class);
        Map<String, Object> out = new LinkedHashMap<>();
        if (used) { g.setActive(false); mongo.save(g); out.put("result", "ARCHIVED"); out.put("message", "\"" + g.getName() + "\" is used by pay history, structures or rules, so it was archived instead of deleted."); }
        else { mongo.remove(Query.query(org(c.org()).and("_id").is(id)), PayGrade.class); out.put("result", "DELETED"); out.put("message", "Deleted."); }
        return out;
    }

    public Map<String, Object> deleteStructure(HrContext.Ctx c, String id) {
        pay.requireAdminAccess(c);
        PayStructure s = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayStructure.class);
        if (s == null) throw HrException.notFound("structure");
        boolean used = mongo.exists(Query.query(org(c.org()).and("structureId").is(id)), PayAssignment.class) || mongo.exists(Query.query(org(c.org()).and("structureId").is(id)), PayPlacementRule.class);
        Map<String, Object> out = new LinkedHashMap<>();
        if (used) { s.setActive(false); mongo.save(s); out.put("result", "ARCHIVED"); out.put("message", "\"" + s.getName() + "\" is used by pay history or rules, so it was archived instead of deleted."); }
        else { mongo.remove(Query.query(org(c.org()).and("_id").is(id)), PayStructure.class); out.put("result", "DELETED"); out.put("message", "Deleted."); }
        return out;
    }

    // ───────────────────────── placement rules ─────────────────────────
    private Map<String, Object> ruleView(PayPlacementRule r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId()); m.put("name", r.getName()); m.put("designationId", r.getDesignationId()); m.put("departmentId", r.getDepartmentId()); m.put("gradeId", r.getGradeId()); m.put("structureId", r.getStructureId()); m.put("priority", r.getPriority()); m.put("effectiveFrom", r.getEffectiveFrom()); m.put("active", r.isActive());
        return m;
    }

    public List<Map<String, Object>> placementRules(HrContext.Ctx c) {
        pay.requireAdminAccess(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayPlacementRule r : mongo.find(Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "priority").and(Sort.by("name"))), PayPlacementRule.class)) out.add(ruleView(r));
        return out;
    }

    public Map<String, Object> savePlacementRule(HrContext.Ctx c, String id, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        PayPlacementRule r;
        if (id == null) { r = new PayPlacementRule(); r.setId(UUID.randomUUID().toString()); r.setOrganizationId(c.org()); r.setCreatedBy(c.email()); r.setCreatedAt(Instant.now()); }
        else { r = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayPlacementRule.class); if (r == null) throw HrException.notFound("rule"); }
        boolean used = id != null && mongo.exists(Query.query(org(c.org()).and("placementRuleId").is(id)), PayAssignment.class);
        if (used) for (String k : List.of("designationId", "departmentId", "gradeId", "structureId", "effectiveFrom"))
            if (b.containsKey(k)) throw HrException.conflict("RULE_IN_USE", "This rule has already placed someone, so its match, grade and start can't change. Switch it off and add a new rule from a later month.");
        if (id == null || b.containsKey("name")) r.setName(name(b.get("name")));
        if (b.containsKey("designationId")) r.setDesignationId(HrPayroll.text(b.get("designationId")));
        if (b.containsKey("departmentId")) r.setDepartmentId(HrPayroll.text(b.get("departmentId")));
        if (r.getDesignationId() == null && r.getDepartmentId() == null) throw HrException.invalid("RULE_NEEDS_MATCH", "A rule needs a designation, a department, or both.");
        if (id == null || b.containsKey("gradeId")) {
            String gid = HrPayroll.text(b.get("gradeId"));
            if (gid == null || !mongo.exists(Query.query(org(c.org()).and("_id").is(gid).and("active").is(true)), PayGrade.class)) throw HrException.invalid("GRADE_NOT_FOUND", "Choose an active salary grade.");
            r.setGradeId(gid);
        }
        if (b.containsKey("structureId")) {
            String sid = HrPayroll.text(b.get("structureId"));
            if (sid != null && !mongo.exists(Query.query(org(c.org()).and("_id").is(sid).and("active").is(true)), PayStructure.class)) throw HrException.invalid("STRUCTURE_NOT_FOUND", "Choose an active salary structure.");
            r.setStructureId(sid);
        }
        if (b.containsKey("priority")) { try { r.setPriority(Integer.parseInt(String.valueOf(b.get("priority")))); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_PRIORITY", "Priority is a whole number."); } }
        if (id == null || b.containsKey("effectiveFrom")) {
            String from = HrPayroll.text(b.get("effectiveFrom"));
            String month = from == null ? java.time.YearMonth.now().plusMonths(1).toString() : from.length() > 7 ? from.substring(0, 7) : from;
            try { java.time.YearMonth.parse(month); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", "Give the first month as yyyy-mm."); }
            if (month.compareTo(java.time.YearMonth.now().toString()) < 0) throw HrException.invalid("RETROACTIVE_RULE", "A rule can't start in a month that has already passed.");
            r.setEffectiveFrom(month + "-01");
        }
        if (b.containsKey("active")) r.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
        if (r.isActive()) {
            // two live rules with the same match and priority but different grades would overlap: refuse now instead of guessing at placement time
            for (PayPlacementRule o : mongo.find(Query.query(org(c.org()).and("active").is(true)), PayPlacementRule.class)) {
                if (o.getId().equals(r.getId())) continue;
                if (Objects.equals(o.getDesignationId(), r.getDesignationId()) && Objects.equals(o.getDepartmentId(), r.getDepartmentId()) && o.getPriority() == r.getPriority() && !o.getGradeId().equals(r.getGradeId()))
                    throw HrException.conflict("RULE_OVERLAP", "\"" + o.getName() + "\" already matches the same people at the same priority with a different grade. Give one of them a different priority or switch it off.");
            }
        }
        mongo.save(r);
        return ruleView(r);
    }

    public Map<String, Object> deletePlacementRule(HrContext.Ctx c, String id) {
        pay.requireAdminAccess(c);
        PayPlacementRule r = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayPlacementRule.class);
        if (r == null) throw HrException.notFound("rule");
        boolean used = mongo.exists(Query.query(org(c.org()).and("placementRuleId").is(id)), PayAssignment.class);
        Map<String, Object> out = new LinkedHashMap<>();
        if (used) { r.setActive(false); mongo.save(r); out.put("result", "ARCHIVED"); } else { mongo.remove(Query.query(org(c.org()).and("_id").is(id)), PayPlacementRule.class); out.put("result", "DELETED"); }
        return out;
    }

    /** What the rules say for this person and month, for the screen. */
    public Map<String, Object> suggestPlacement(HrContext.Ctx c, String employeeId, String month) {
        pay.requireAdminAccess(c);
        com.prowosma.backend.hr.model.HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(employeeId)), com.prowosma.backend.hr.model.HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        String on = (month == null || month.isBlank() ? java.time.YearMonth.now().toString() : month) + "-01";
        PayPlacementRule r = PayPlacement.match(mongo, c.org(), e.getDesignationId(), e.getDepartmentId(), on);
        Map<String, Object> out = new LinkedHashMap<>();
        if (r == null) out.put("result", "NO_RULE");
        else if ("AMBIGUOUS".equals(r.getId())) out.put("result", "AMBIGUOUS");
        else { out.put("result", "MATCH"); out.put("rule", ruleView(r)); }
        return out;
    }
}
