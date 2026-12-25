package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.*;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

/** Cross-cutting people features: teams (groups that cut across departments), peer recognition, and headcount plans. */
@Service
public class HrPeopleGroups {
    static final Set<String> BADGES = Set.of("THANKS", "TEAMWORK", "INNOVATION", "CUSTOMER_FIRST", "ABOVE_AND_BEYOND");
    private final MongoTemplate mongo;
    @org.springframework.beans.factory.annotation.Autowired private HrRewards rewards;
    @org.springframework.beans.factory.annotation.Autowired @org.springframework.context.annotation.Lazy private com.prowosma.backend.hr.payroll.HrPayroll pay;
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(HrPeopleGroups.class);

    public HrPeopleGroups(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private HrEmployee activeEmployee(String org, String id) {
        HrEmployee e = id == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(id)), HrEmployee.class);
        if (e == null || "TERMINATED".equals(e.getStatus())) throw HrException.invalid("INVALID_EMPLOYEE", "Choose a current employee.");
        return e;
    }

    private String name(String org, String id) {
        HrEmployee e = id == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(id)), HrEmployee.class);
        return e == null ? null : (e.getFirstName() + " " + e.getLastName()).trim();
    }

    // ───────────── teams ─────────────
    private Map<String, Object> teamView(HrContext.Ctx c, HrTeam t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId()); m.put("name", t.getName()); m.put("description", t.getDescription()); m.put("leadId", t.getLeadId()); m.put("lead", name(c.org(), t.getLeadId())); m.put("active", t.isActive());
        List<Map<String, Object>> mem = new ArrayList<>();
        for (String id : t.getMemberIds()) mem.add(Map.of("id", id, "name", String.valueOf(name(c.org(), id))));
        m.put("members", mem); m.put("mine", c.employeeId() != null && t.getMemberIds().contains(c.employeeId()));
        return m;
    }

    public List<Map<String, Object>> teams(HrContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrTeam t : mongo.find(Query.query(org(c.org())).with(Sort.by("name")), HrTeam.class)) out.add(teamView(c, t));
        return out;
    }

    public Map<String, Object> saveTeam(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        HrTeam t = id == null ? new HrTeam() : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrTeam.class);
        if (t == null) throw HrException.notFound("team");
        String name = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim();
        if (name.isEmpty() || name.length() > 80) throw HrException.invalid("INVALID_NAME", "Give the team a name of at most 80 characters.");
        if (!name.equalsIgnoreCase(t.getName() == null ? "" : t.getName()) && mongo.exists(Query.query(org(c.org()).and("name").regex("^" + java.util.regex.Pattern.quote(name) + "$", "i")), HrTeam.class)) throw HrException.conflict("DUPLICATE_TEAM", "A team with that name already exists.");
        String desc = b.get("description") == null ? null : String.valueOf(b.get("description")).trim();
        if (desc != null && desc.length() > 300) throw HrException.invalid("INVALID_DESCRIPTION", "The description can be at most 300 characters.");
        if (id == null) { t.setId(UUID.randomUUID().toString()); t.setOrganizationId(c.org()); }
        t.setName(name); t.setDescription(desc == null || desc.isEmpty() ? null : desc);
        if (b.containsKey("leadId")) { String lead = b.get("leadId") == null || String.valueOf(b.get("leadId")).isBlank() ? null : String.valueOf(b.get("leadId")); if (lead != null) { activeEmployee(c.org(), lead); if (!t.getMemberIds().contains(lead)) t.getMemberIds().add(lead); } t.setLeadId(lead); }
        if (b.containsKey("active")) t.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
        mongo.save(t);
        return teamView(c, t);
    }

    /** Adds or removes one member with an atomic update, so two admins editing at once don't overwrite each other's list. */
    public Map<String, Object> setMember(HrContext.Ctx c, String teamId, String employeeId, boolean add) {
        c.requireAdmin();
        if (add) activeEmployee(c.org(), employeeId);
        Update u = add ? new Update().addToSet("memberIds", employeeId) : new Update().pull("memberIds", employeeId);
        HrTeam t = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(teamId)), u, FindAndModifyOptions.options().returnNew(true), HrTeam.class);
        if (t == null) throw HrException.notFound("team");
        if (!add && employeeId.equals(t.getLeadId())) { t = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(teamId)), new Update().set("leadId", null), FindAndModifyOptions.options().returnNew(true), HrTeam.class); }
        return teamView(c, t);
    }

    // ───────────── recognition ─────────────
    public Map<String, Object> recognise(HrContext.Ctx c, Map<String, Object> b) {
        if (c.employeeId() == null) throw HrException.forbidden("You don't have an employee record.");
        String to = b.get("toId") == null ? "" : String.valueOf(b.get("toId"));
        if (to.equals(c.employeeId())) throw HrException.invalid("SELF", "You can't recognise yourself.");
        activeEmployee(c.org(), to);
        String badge = b.get("badge") == null ? "THANKS" : String.valueOf(b.get("badge"));
        if (!BADGES.contains(badge)) throw HrException.invalid("INVALID_BADGE", "The badge is one of " + new TreeSet<>(BADGES) + ".");
        String msg = b.get("message") == null ? "" : String.valueOf(b.get("message")).trim();
        if (msg.isEmpty() || msg.length() > 500) throw HrException.invalid("INVALID_MESSAGE", "Say why, in at most 500 characters.");
        Instant dayStart = LocalDate.now(ZoneOffset.UTC).atStartOfDay().toInstant(ZoneOffset.UTC);
        if (mongo.count(Query.query(org(c.org()).and("fromId").is(c.employeeId()).and("at").gte(dayStart)), HrRecognition.class) >= 20) throw HrException.conflict("LIMIT", "You have given 20 recognitions today. Try again tomorrow.");
        HrRecognition r = new HrRecognition(); r.setId(UUID.randomUUID().toString()); r.setOrganizationId(c.org()); r.setFromId(c.employeeId()); r.setToId(to); r.setBadge(badge); r.setMessage(msg); r.setAt(Instant.now());
        mongo.insert(r);
        try { rewards.awardForRecognition(c.org(), to, r.getId()); } catch (RuntimeException e) { LOG.warn("Recognition {} was saved but its reward points could not be awarded", r.getId(), e); /* a points problem must never undo the recognition that was given */ }
        return recView(c, r);
    }

    private Map<String, Object> recView(HrContext.Ctx c, HrRecognition r) {
        return Map.of("id", r.getId(), "from", String.valueOf(name(c.org(), r.getFromId())), "to", String.valueOf(name(c.org(), r.getToId())), "toId", r.getToId(), "badge", r.getBadge(), "message", r.getMessage(), "at", r.getAt().toString());
    }

    public List<Map<String, Object>> feed(HrContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrRecognition r : mongo.find(Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "at")).limit(100), HrRecognition.class)) out.add(recView(c, r));
        return out;
    }

    // ───────────── headcount plans ─────────────
    /** Planned against actual people per department for a year. HR only. Actual counts people employed at year end (or today for the current year). */
    public List<Map<String, Object>> plans(HrContext.Ctx c, int year) {
        c.requireAdmin();
        if (year < 2000 || year > 2200) throw HrException.invalid("INVALID_YEAR", "Enter a year.");
        String asOf = year >= LocalDate.now().getYear() ? LocalDate.now().toString() : year + "-12-31";
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrDepartment d : mongo.find(Query.query(org(c.org()).and("active").is(true)).with(Sort.by("name")), HrDepartment.class)) {
            HrHeadcountPlan p = mongo.findOne(Query.query(org(c.org()).and("departmentId").is(d.getId()).and("year").is(year)), HrHeadcountPlan.class);
            long actual = mongo.count(Query.query(org(c.org()).and("departmentId").is(d.getId()).and("joinDate").lte(asOf).orOperator(Criteria.where("exitDate").is(null), Criteria.where("exitDate").gt(asOf))), HrEmployee.class);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("departmentId", d.getId()); m.put("department", d.getName()); m.put("year", year); m.put("planned", p == null ? null : p.getPlannedHeads()); m.put("actual", actual); m.put("gap", p == null ? null : p.getPlannedHeads() - actual); m.put("note", p == null ? null : p.getNote());
            m.put("annualBudget", p == null ? null : p.getAnnualBudget()); m.put("budgetCurrency", p == null ? null : p.getBudgetCurrency());
            List<String> heads = new ArrayList<>();
            for (HrEmployee e : mongo.find(Query.query(org(c.org()).and("departmentId").is(d.getId()).and("joinDate").lte(asOf).orOperator(Criteria.where("exitDate").is(null), Criteria.where("exitDate").gt(asOf))), HrEmployee.class)) if (!"TERMINATED".equals(e.getStatus()) || year < LocalDate.now().getYear()) heads.add(e.getId());
            Map<String, Object> cost = year >= LocalDate.now().getYear() ? pay.annualBasic(c, heads) : null;
            if (cost != null) {
                m.put("basicRunRate", cost.get("amount")); m.put("runRateCurrency", cost.get("currency")); m.put("unpricedPeople", cost.get("unpriced"));
                if (p != null && p.getAnnualBudget() != null && String.valueOf(cost.get("currency")).equals(p.getBudgetCurrency())) m.put("budgetLeftAfterBasic", p.getAnnualBudget().subtract((java.math.BigDecimal) cost.get("amount")));
            }
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> setPlan(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        int year, heads;
        try { year = Integer.parseInt(String.valueOf(b.get("year")).trim()); heads = Integer.parseInt(String.valueOf(b.get("plannedHeads")).trim()); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_NUMBER", "Enter the year and the planned number of people."); }
        if (year < 2000 || year > 2200 || heads < 0 || heads > 100000) throw HrException.invalid("INVALID_NUMBER", "Enter a sensible year and number of people.");
        String dep = String.valueOf(b.get("departmentId"));
        if (!mongo.exists(Query.query(org(c.org()).and("_id").is(dep)), HrDepartment.class)) throw HrException.invalid("INVALID_DEPARTMENT", "Choose a department.");
        String note = b.get("note") == null ? null : String.valueOf(b.get("note")).trim();
        if (note != null && note.length() > 300) throw HrException.invalid("INVALID_NOTE", "The note can be at most 300 characters.");
        Update u = new Update();
        if (b.containsKey("annualBudget")) {
            Object raw = b.get("annualBudget");
            if (raw == null || String.valueOf(raw).trim().isEmpty()) { u.set("annualBudget", null).set("budgetCurrency", null); }
            else {
                java.math.BigDecimal amt;
                try { amt = new java.math.BigDecimal(String.valueOf(raw).trim()); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_BUDGET", "Enter the budget as a number."); }
                if (amt.signum() < 0 || amt.compareTo(new java.math.BigDecimal("1000000000000")) > 0 || amt.scale() > 2) throw HrException.invalid("INVALID_BUDGET", "The budget must be zero or more, with at most two decimals.");
                String cur = b.get("budgetCurrency") == null ? "" : String.valueOf(b.get("budgetCurrency")).trim().toUpperCase();
                if (!cur.matches("[A-Z]{3}")) throw HrException.invalid("INVALID_CURRENCY", "Give the currency as three letters, for example INR.");
                u.set("annualBudget", amt).set("budgetCurrency", cur);
            }
        }
        if (b.containsKey("note")) u.set("note", note == null || note.isEmpty() ? null : note);
        mongo.findAndModify(Query.query(org(c.org()).and("departmentId").is(dep).and("year").is(year)),
                u.set("plannedHeads", heads).set("updatedBy", c.email()).set("updatedAt", Instant.now()).setOnInsert("organizationId", c.org()).setOnInsert("departmentId", dep).setOnInsert("year", year),
                FindAndModifyOptions.options().upsert(true), HrHeadcountPlan.class);
        return plans(c, year).stream().filter(m -> dep.equals(m.get("departmentId"))).findFirst().orElse(Map.of());
    }
}
