package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.*;
import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.repository.TeamMemberRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageRequest;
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
import java.util.regex.Pattern;

/** HR core: departments, designations, employees, reporting lines, lifecycle history and the org chart. */
@Service
public class HrService {
    static final Set<String> TYPES = Set.of("FULL_TIME", "PART_TIME", "CONTRACT", "INTERN");
    static final Pattern EMAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]{1,255}\\.[^@\\s.]{2,}$");
    static final int CHART_CAP = 5000;
    /** What an employee may change on their own record. Everything else is HR's. */
    static final Set<String> SELF_FIELDS = Set.of("personalPhone", "address", "emergencyContactName", "emergencyContactPhone");

    @org.springframework.beans.factory.annotation.Autowired(required = false) private com.prowosma.backend.approvals.ApprovalHub approvals;
    private final MongoTemplate mongo;
    private final HrHierarchyLock lock;
    private final TeamMemberRepository members;

    public HrService(MongoTemplate mongo, HrHierarchyLock lock, TeamMemberRepository members) { this.mongo = mongo; this.lock = lock; this.members = members; }

    // ───────────────────────── helpers ─────────────────────────
    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private static String text(Object o, String field, int max, boolean required) {
        String s = o == null ? null : String.valueOf(o).trim();
        if (s == null || s.isEmpty()) { if (required) throw HrException.invalid("INVALID_" + field.toUpperCase(Locale.ROOT), "Enter " + field + "."); return null; }
        if (s.length() > max) throw HrException.invalid("INVALID_" + field.toUpperCase(Locale.ROOT), field + " can be at most " + max + " characters.");
        if (s.chars().anyMatch(Character::isISOControl)) throw HrException.invalid("INVALID_" + field.toUpperCase(Locale.ROOT), field + " contains characters that aren't allowed.");
        return s;
    }

    private static String date(Object o, String field, boolean required) {
        String s = text(o, field, 10, required);
        if (s == null) return null;
        try { return LocalDate.parse(s).toString(); }
        catch (DateTimeParseException e) { throw HrException.invalid("INVALID_DATE", field + " must be a date like 2026-01-31."); }
    }

    private HrEmployee employee(String org, String id) {
        if (id == null) throw HrException.notFound("employee");
        HrEmployee e = mongo.findOne(Query.query(org(org).and("_id").is(id)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        return e;
    }

    private long next(String org) {
        HrCounter c = mongo.findAndModify(Query.query(Criteria.where("_id").is(org + ":employee")), new Update().inc("value", 1).setOnInsert("organizationId", org),
                FindAndModifyOptions.options().upsert(true).returnNew(true), HrCounter.class);
        return c.getValue();
    }

    /** Resolves ids to names with a per-request cache so a list of 100 people costs a handful of reads. */
    HrViews.Names names(String org) {
        Map<String, String> dep = new HashMap<>(), des = new HashMap<>(), emp = new HashMap<>();
        return new HrViews.Names() {
            public String department(String id) { return id == null ? null : dep.computeIfAbsent(id, k -> { HrDepartment d = mongo.findOne(Query.query(org(org).and("_id").is(k)), HrDepartment.class); return d == null ? "" : d.getName(); }); }
            public String designation(String id) { return id == null ? null : des.computeIfAbsent(id, k -> { HrDesignation d = mongo.findOne(Query.query(org(org).and("_id").is(k)), HrDesignation.class); return d == null ? "" : d.getTitle(); }); }
            public String employee(String id) { return id == null ? null : emp.computeIfAbsent(id, k -> { HrEmployee e = mongo.findOne(Query.query(org(org).and("_id").is(k)), HrEmployee.class); return e == null ? "" : (e.getFirstName() + " " + e.getLastName()).trim(); }); }
        };
    }

    private void event(HrContext.Ctx c, String employeeId, String type, String effective, String from, String to, String note, List<String> fields) {
        HrEvent v = new HrEvent();
        v.setOrganizationId(c.org()); v.setEmployeeId(employeeId); v.setType(type); v.setEffectiveDate(effective);
        v.setFromValue(from); v.setToValue(to); v.setNote(note); v.setBy(c.email()); v.setAt(Instant.now());
        if (fields != null) v.setFields(fields);
        mongo.insert(v);
    }

    private HrViews.Tier tier(HrContext.Ctx c, HrEmployee target) {
        if (c.admin() || target.getId().equals(c.employeeId())) return HrViews.Tier.FULL;
        if (c.employeeId() != null && isAbove(c.org(), c.employeeId(), target)) return HrViews.Tier.PERSONAL;
        return HrViews.Tier.DIRECTORY;
    }

    /** True for HR administrators and for anyone above the person in the reporting line. */
    public boolean canManage(HrContext.Ctx c, HrEmployee target) { return c.admin() || (c.employeeId() != null && isAbove(c.org(), c.employeeId(), target)); }

    /** True when {@code boss} is anywhere above {@code target} in the reporting line. The walk is bounded, so bad data can't loop it. */
    private boolean isAbove(String org, String boss, HrEmployee target) {
        String cur = target.getManagerId();
        for (int i = 0; cur != null && i < 200; i++) {
            if (cur.equals(boss)) return true;
            HrEmployee m = mongo.findOne(Query.query(org(org).and("_id").is(cur)), HrEmployee.class);
            cur = m == null ? null : m.getManagerId();
        }
        return false;
    }

    // ───────────────────────── departments ─────────────────────────
    public List<Map<String, Object>> departments(HrContext.Ctx c) {
        HrViews.Names n = names(c.org());
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrDepartment d : mongo.find(Query.query(org(c.org())).with(Sort.by("name")), HrDepartment.class)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", d.getId()); m.put("name", d.getName()); m.put("parentId", d.getParentId()); m.put("active", d.isActive());
            m.put("headEmployeeId", d.getHeadEmployeeId()); m.put("head", n.employee(d.getHeadEmployeeId()));
            m.put("employeeCount", mongo.count(Query.query(org(c.org()).and("departmentId").is(d.getId()).and("status").ne("TERMINATED")), HrEmployee.class));
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> saveDepartment(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        return lock.run(c.org(), () -> {
            HrDepartment d;
            if (id == null) { d = new HrDepartment(); d.setOrganizationId(c.org()); d.setCreatedAt(Instant.now()); }
            else { d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrDepartment.class); if (d == null) throw HrException.notFound("department"); }
            if (id == null || b.containsKey("name")) d.setName(text(b.get("name"), "name", 120, true));
            if (b.containsKey("parentId")) {
                String p = text(b.get("parentId"), "parentId", 64, false);
                if (p != null) {
                    if (p.equals(d.getId())) throw HrException.invalid("DEPARTMENT_LOOP", "A department can't sit under itself.");
                    HrDepartment cur = mongo.findOne(Query.query(org(c.org()).and("_id").is(p)), HrDepartment.class);
                    if (cur == null) throw HrException.invalid("PARENT_NOT_FOUND", "That parent department doesn't exist.");
                    for (int i = 0; cur != null && i < 100; i++) {
                        if (cur.getId().equals(d.getId())) throw HrException.invalid("DEPARTMENT_LOOP", "That would put the department under one of its own sub-departments.");
                        cur = cur.getParentId() == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(cur.getParentId())), HrDepartment.class);
                    }
                }
                d.setParentId(p);
            }
            if (b.containsKey("headEmployeeId")) {
                String h = text(b.get("headEmployeeId"), "headEmployeeId", 64, false);
                if (h != null && "TERMINATED".equals(employee(c.org(), h).getStatus())) throw HrException.invalid("HEAD_TERMINATED", "A former employee can't head a department.");
                d.setHeadEmployeeId(h);
            }
            if (b.containsKey("active")) {
                boolean on = Boolean.parseBoolean(String.valueOf(b.get("active")));
                if (!on && d.getId() != null && mongo.exists(Query.query(org(c.org()).and("departmentId").is(d.getId()).and("status").ne("TERMINATED")), HrEmployee.class))
                    throw HrException.conflict("DEPARTMENT_IN_USE", "Move the people in this department elsewhere before deactivating it.");
                d.setActive(on);
            }
            d.setUpdatedAt(Instant.now());
            try { mongo.save(d); } catch (DuplicateKeyException e) { throw HrException.conflict("NAME_TAKEN", "A department with that name already exists."); }
            return Map.<String, Object>of("id", d.getId(), "name", d.getName(), "active", d.isActive());
        });
    }

    // ───────────────────────── designations ─────────────────────────
    public List<Map<String, Object>> designations(HrContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrDesignation d : mongo.find(Query.query(org(c.org())).with(Sort.by("title")), HrDesignation.class)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", d.getId()); m.put("title", d.getTitle()); m.put("grade", d.getGrade()); m.put("active", d.isActive());
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> saveDesignation(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        HrDesignation d;
        if (id == null) { d = new HrDesignation(); d.setOrganizationId(c.org()); d.setCreatedAt(Instant.now()); }
        else { d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrDesignation.class); if (d == null) throw HrException.notFound("designation"); }
        if (id == null || b.containsKey("title")) d.setTitle(text(b.get("title"), "title", 120, true));
        if (b.containsKey("grade")) d.setGrade(text(b.get("grade"), "grade", 40, false));
        if (b.containsKey("active")) {
            boolean on = Boolean.parseBoolean(String.valueOf(b.get("active")));
            if (!on && d.getId() != null && mongo.exists(Query.query(org(c.org()).and("designationId").is(d.getId()).and("status").ne("TERMINATED")), HrEmployee.class))
                throw HrException.conflict("DESIGNATION_IN_USE", "Move the people with this designation elsewhere before deactivating it.");
            d.setActive(on);
        }
        try { mongo.save(d); } catch (DuplicateKeyException e) { throw HrException.conflict("TITLE_TAKEN", "A designation with that title already exists."); }
        return Map.of("id", d.getId(), "title", d.getTitle(), "active", d.isActive());
    }

    private void checkDepartment(String org, String id) {
        if (id == null) return;
        HrDepartment d = mongo.findOne(Query.query(org(org).and("_id").is(id)), HrDepartment.class);
        if (d == null) throw HrException.invalid("DEPARTMENT_NOT_FOUND", "That department doesn't exist.");
        if (!d.isActive()) throw HrException.invalid("DEPARTMENT_INACTIVE", "That department is inactive.");
    }

    private void checkDesignation(String org, String id) {
        if (id == null) return;
        HrDesignation d = mongo.findOne(Query.query(org(org).and("_id").is(id)), HrDesignation.class);
        if (d == null) throw HrException.invalid("DESIGNATION_NOT_FOUND", "That designation doesn't exist.");
        if (!d.isActive()) throw HrException.invalid("DESIGNATION_INACTIVE", "That designation is inactive.");
    }

    /** Throws unless {@code managerId} may manage {@code self} ({@code self} null = a new hire). Must run inside the hierarchy lock. */
    private void checkManager(String org, String self, String managerId) {
        if (managerId == null) return;
        if (managerId.equals(self)) throw HrException.invalid("SELF_MANAGER", "Nobody can manage themselves.");
        HrEmployee m = mongo.findOne(Query.query(org(org).and("_id").is(managerId)), HrEmployee.class);
        if (m == null) throw HrException.invalid("MANAGER_NOT_FOUND", "That manager doesn't exist in this workspace.");
        if ("TERMINATED".equals(m.getStatus())) throw HrException.invalid("MANAGER_TERMINATED", "A former employee can't be a manager.");
        String cur = m.getManagerId();
        for (int i = 0; cur != null && i < 1000; i++) {
            if (cur.equals(self)) throw HrException.invalid("REPORTING_LOOP", "That would make a loop: the new manager already reports (directly or indirectly) to this person.");
            HrEmployee up = mongo.findOne(Query.query(org(org).and("_id").is(cur)), HrEmployee.class);
            cur = up == null ? null : up.getManagerId();
        }
    }

    // ───────────────────────── employees ─────────────────────────
    public Map<String, Object> create(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        HrEmployee e = new HrEmployee();
        e.setOrganizationId(c.org());
        e.setFirstName(text(b.get("firstName"), "firstName", 80, true));
        e.setLastName(text(b.get("lastName"), "lastName", 80, true));
        String email = text(b.get("workEmail"), "workEmail", 254, true).toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(email).matches()) throw HrException.invalid("INVALID_WORKEMAIL", "Enter a valid work email.");
        e.setWorkEmail(email);
        e.setJoinDate(date(b.get("joinDate"), "joinDate", true));
        e.setProbationEndDate(date(b.get("probationEndDate"), "probationEndDate", false));
        if (e.getProbationEndDate() != null && e.getProbationEndDate().compareTo(e.getJoinDate()) < 0) throw HrException.invalid("INVALID_PROBATION", "Probation can't end before the join date.");
        e.setStatus(e.getProbationEndDate() != null ? "PROBATION" : "ACTIVE");
        String type = b.get("employmentType") == null ? "FULL_TIME" : String.valueOf(b.get("employmentType"));
        if (!TYPES.contains(type)) throw HrException.invalid("INVALID_EMPLOYMENTTYPE", "Employment type must be one of " + new TreeSet<>(TYPES) + ".");
        e.setEmploymentType(type);
        e.setLocation(text(b.get("location"), "location", 120, false));
        e.setCountry(text(b.get("country"), "country", 60, false));
        e.setDepartmentId(text(b.get("departmentId"), "departmentId", 64, false));
        e.setDesignationId(text(b.get("designationId"), "designationId", 64, false));
        e.setManagerId(text(b.get("managerId"), "managerId", 64, false));
        applyPersonal(e, b, null);
        checkDepartment(c.org(), e.getDepartmentId());
        checkDesignation(c.org(), e.getDesignationId());
        e.setCreatedBy(c.email()); e.setCreatedAt(Instant.now()); e.setUpdatedAt(e.getCreatedAt());
        e.setId(UUID.randomUUID().toString());
        HrEmployee saved = lock.run(c.org(), () -> {
            checkManager(c.org(), null, e.getManagerId());
            e.setEmployeeNumber(String.format("EMP-%04d", next(c.org())));
            try { return mongo.insert(e); } catch (DuplicateKeyException d) { throw HrException.conflict("EMAIL_TAKEN", "Someone with that work email is already on record."); }
        });
        event(c, saved.getId(), "JOINED", saved.getJoinDate(), null, saved.getStatus(), null, null);
        linkMember(saved);
        return view(c, saved);
    }

    private void applyPersonal(HrEmployee e, Map<String, Object> b, List<String> changed) {
        if (b.containsKey("dateOfBirth")) { String v = date(b.get("dateOfBirth"), "dateOfBirth", false); if (v != null && v.compareTo(LocalDate.now().toString()) >= 0) throw HrException.invalid("INVALID_DATEOFBIRTH", "Date of birth must be in the past."); if (!Objects.equals(v, e.getDateOfBirth())) { e.setDateOfBirth(v); mark(changed, "dateOfBirth"); } }
        if (b.containsKey("personalPhone")) { String v = text(b.get("personalPhone"), "personalPhone", 40, false); if (v != null && !v.matches("[0-9 +().-]+")) throw HrException.invalid("INVALID_PERSONALPHONE", "Phone numbers may use digits, spaces and + ( ) - . only."); if (!Objects.equals(v, e.getPersonalPhone())) { e.setPersonalPhone(v); mark(changed, "personalPhone"); } }
        if (b.containsKey("address")) { String v = text(b.get("address"), "address", 500, false); if (!Objects.equals(v, e.getAddress())) { e.setAddress(v); mark(changed, "address"); } }
        if (b.containsKey("emergencyContactName")) { String v = text(b.get("emergencyContactName"), "emergencyContactName", 120, false); if (!Objects.equals(v, e.getEmergencyContactName())) { e.setEmergencyContactName(v); mark(changed, "emergencyContactName"); } }
        if (b.containsKey("emergencyContactPhone")) { String v = text(b.get("emergencyContactPhone"), "emergencyContactPhone", 40, false); if (v != null && !v.matches("[0-9 +().-]+")) throw HrException.invalid("INVALID_EMERGENCYCONTACTPHONE", "Phone numbers may use digits, spaces and + ( ) - . only."); if (!Objects.equals(v, e.getEmergencyContactPhone())) { e.setEmergencyContactPhone(v); mark(changed, "emergencyContactPhone"); } }
        if (b.containsKey("nationalId")) { String v = text(b.get("nationalId"), "nationalId", 40, false); if (!Objects.equals(v, e.getNationalId())) { e.setNationalId(v); mark(changed, "nationalId"); } }
    }

    private static void mark(List<String> changed, String f) { if (changed != null) changed.add(f); }

    public Map<String, Object> get(HrContext.Ctx c, String id) { return view(c, employee(c.org(), id)); }

    public Map<String, Object> me(HrContext.Ctx c) {
        if (c.employeeId() == null) throw HrException.notFound("employee record");
        return get(c, c.employeeId());
    }

    private Map<String, Object> view(HrContext.Ctx c, HrEmployee e) { return HrViews.employee(e, tier(c, e), names(c.org())); }

    /** Admins may change anything but status; an employee may change only {@link #SELF_FIELDS} on their own record. */
    public Map<String, Object> update(HrContext.Ctx c, String id, Map<String, Object> b) {
        HrEmployee before = employee(c.org(), id);
        boolean self = id.equals(c.employeeId());
        if (!c.admin()) {
            if (!self) throw HrException.notFound("employee");
            for (String k : b.keySet()) if (!SELF_FIELDS.contains(k)) throw HrException.forbidden("You can change only your own contact details: " + new TreeSet<>(SELF_FIELDS) + ". Ask HR to change \"" + k + "\".");
        }
        if ("TERMINATED".equals(before.getStatus())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This person has left; their record can no longer be changed.");
        for (String k : b.keySet()) if (Set.of("status", "employeeNumber", "id", "organizationId", "exitDate", "confirmedOn", "teamMemberId").contains(k))
            throw HrException.invalid("READ_ONLY_FIELD", "\"" + k + "\" can't be set directly. Use the confirm or terminate action.");

        Map<String, Object> done = lock.run(c.org(), () -> {
            HrEmployee e = employee(c.org(), id);
            List<String> changedPersonal = new ArrayList<>();
            List<Runnable> events = new ArrayList<>();
            String today = LocalDate.now().toString();
            String eff = b.get("effectiveDate") == null ? today : date(b.get("effectiveDate"), "effectiveDate", true);
            HrViews.Names n = names(c.org());
            if (b.containsKey("firstName")) e.setFirstName(text(b.get("firstName"), "firstName", 80, true));
            if (b.containsKey("lastName")) e.setLastName(text(b.get("lastName"), "lastName", 80, true));
            if (b.containsKey("location")) e.setLocation(text(b.get("location"), "location", 120, false));
            if (b.containsKey("country")) e.setCountry(text(b.get("country"), "country", 60, false));
            if (b.containsKey("workEmail")) {
                String email = text(b.get("workEmail"), "workEmail", 254, true).toLowerCase(Locale.ROOT);
                if (!EMAIL.matcher(email).matches()) throw HrException.invalid("INVALID_WORKEMAIL", "Enter a valid work email.");
                e.setWorkEmail(email);
            }
            if (b.containsKey("employmentType")) {
                String t = String.valueOf(b.get("employmentType"));
                if (!TYPES.contains(t)) throw HrException.invalid("INVALID_EMPLOYMENTTYPE", "Employment type must be one of " + new TreeSet<>(TYPES) + ".");
                if (!t.equals(e.getEmploymentType())) { String from = e.getEmploymentType(); e.setEmploymentType(t); events.add(() -> event(c, id, "TYPE_CHANGED", eff, from, t, null, null)); }
            }
            if (b.containsKey("departmentId")) {
                String d = text(b.get("departmentId"), "departmentId", 64, false);
                if (!Objects.equals(d, e.getDepartmentId())) { checkDepartment(c.org(), d); String from = n.department(e.getDepartmentId()), to = n.department(d); e.setDepartmentId(d); events.add(() -> event(c, id, "DEPARTMENT_CHANGED", eff, from, to, null, null)); }
            }
            if (b.containsKey("designationId")) {
                String d = text(b.get("designationId"), "designationId", 64, false);
                if (!Objects.equals(d, e.getDesignationId())) { checkDesignation(c.org(), d); String from = n.designation(e.getDesignationId()), to = n.designation(d); e.setDesignationId(d); events.add(() -> event(c, id, "DESIGNATION_CHANGED", eff, from, to, null, null)); }
            }
            if (b.containsKey("managerId")) {
                String m = text(b.get("managerId"), "managerId", 64, false);
                if (!Objects.equals(m, e.getManagerId())) { checkManager(c.org(), id, m); String from = n.employee(e.getManagerId()), to = n.employee(m); e.setManagerId(m); events.add(() -> event(c, id, "MANAGER_CHANGED", eff, from, to, null, null)); }
            }
            if (b.containsKey("probationEndDate")) {
                String p = date(b.get("probationEndDate"), "probationEndDate", false);
                if (p != null && p.compareTo(e.getJoinDate()) < 0) throw HrException.invalid("INVALID_PROBATION", "Probation can't end before the join date.");
                if (p == null && "PROBATION".equals(e.getStatus())) throw HrException.invalid("INVALID_PROBATION", "Use confirm to end probation.");
                e.setProbationEndDate(p);
            }
            applyPersonal(e, b, changedPersonal);
            if (!changedPersonal.isEmpty()) events.add(() -> event(c, id, "PROFILE_UPDATED", today, null, null, null, changedPersonal));
            e.setUpdatedAt(Instant.now());
            try { mongo.save(e); }
            catch (DuplicateKeyException d) { throw HrException.conflict("EMAIL_TAKEN", "Someone with that work email is already on record."); }
            catch (org.springframework.dao.OptimisticLockingFailureException o) { throw HrException.conflict("STALE", "This record was changed by someone else. Reload and try again."); }
            events.forEach(Runnable::run);
            linkMember(e);
            return view(c, e);
        });
        return done;
    }

    public Map<String, Object> confirm(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        HrEmployee e = employee(c.org(), id);
        if (!"PROBATION".equals(e.getStatus())) throw HrException.conflict("NOT_ON_PROBATION", "Only someone on probation can be confirmed.");
        String on = b.get("date") == null ? LocalDate.now().toString() : date(b.get("date"), "date", true);
        if (on.compareTo(e.getJoinDate()) < 0) throw HrException.invalid("INVALID_DATE", "Confirmation can't be before the join date.");
        // Conditional update: two simultaneous confirms can't both succeed.
        HrEmployee won = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").is("PROBATION")),
                new Update().set("status", "ACTIVE").set("confirmedOn", on).set("updatedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), HrEmployee.class);
        if (won == null) throw HrException.conflict("NOT_ON_PROBATION", "Only someone on probation can be confirmed.");
        event(c, id, "CONFIRMED", on, "PROBATION", "ACTIVE", text(b.get("note"), "note", 500, false), null);
        return view(c, won);
    }

    public Map<String, Object> terminate(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        String exit = date(b.get("exitDate"), "exitDate", true);
        String reason = text(b.get("reason"), "reason", 500, false);
        return lock.run(c.org(), () -> {
            HrEmployee e = employee(c.org(), id);
            if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This person has already left.");
            if (exit.compareTo(e.getJoinDate()) < 0) throw HrException.invalid("INVALID_DATE", "The exit date can't be before the join date.");
            long reports = mongo.count(Query.query(org(c.org()).and("managerId").is(id).and("status").ne("TERMINATED")), HrEmployee.class);
            if (reports > 0) throw HrException.conflict("REPORTS_EXIST", "This person still has " + reports + " direct report(s). Give them a new manager first.").with("reports", reports);
            if (mongo.exists(Query.query(org(c.org()).and("headEmployeeId").is(id).and("active").is(true)), HrDepartment.class))
                throw HrException.conflict("HEADS_DEPARTMENT", "This person heads a department. Name a new head first.");
            String from = e.getStatus();
            e.setStatus("TERMINATED"); e.setExitDate(exit); e.setExitReason(reason); e.setExitManagerId(e.getManagerId()); e.setManagerId(null); e.setUpdatedAt(Instant.now());
            try { mongo.save(e); } catch (org.springframework.dao.OptimisticLockingFailureException o) { throw HrException.conflict("STALE", "This record was changed by someone else. Reload and try again."); }
            event(c, id, "TERMINATED", exit, from, "TERMINATED", reason, null);
            if (approvals != null && e.getWorkEmail() != null) try { approvals.reroute(c.org(), e.getWorkEmail(), "left the company"); } catch (RuntimeException ignored) { }
            return view(c, e);
        });
    }

    public Map<String, Object> list(HrContext.Ctx c, String q, String departmentId, String status, String managerId, int page, int size) {
        Criteria cr = org(c.org());
        if (status != null && !status.isBlank()) cr = cr.and("status").is(status); else cr = cr.and("status").ne("TERMINATED");
        if (departmentId != null && !departmentId.isBlank()) cr = cr.and("departmentId").is(departmentId);
        if (managerId != null && !managerId.isBlank()) cr = cr.and("managerId").is(managerId);
        if (q != null && !q.isBlank()) {
            String re = ".*" + Pattern.quote(q.trim().length() > 80 ? q.trim().substring(0, 80) : q.trim()) + ".*";
            cr = cr.andOperator(new Criteria().orOperator(Criteria.where("firstName").regex(re, "i"), Criteria.where("lastName").regex(re, "i"),
                    Criteria.where("workEmail").regex(re, "i"), Criteria.where("employeeNumber").regex(re, "i")));
        }
        int sz = Math.max(1, Math.min(size, 100)), pg = Math.max(0, page);
        long total = mongo.count(Query.query(cr), HrEmployee.class);
        List<HrEmployee> rows = mongo.find(Query.query(cr).with(Sort.by("lastName", "firstName")).with(PageRequest.of(pg, sz)), HrEmployee.class);
        HrViews.Names n = names(c.org());
        List<Map<String, Object>> items = new ArrayList<>();
        // The list is a directory: it never carries more than the directory tier, whoever asks.
        for (HrEmployee e : rows) items.add(HrViews.employee(e, HrViews.Tier.DIRECTORY, n));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items); out.put("total", total); out.put("page", pg); out.put("size", sz);
        return out;
    }

    public List<Map<String, Object>> history(HrContext.Ctx c, String id) {
        HrEmployee e = employee(c.org(), id);
        if (tier(c, e) == HrViews.Tier.DIRECTORY) throw HrException.forbidden("You can't see this person's employment history.");
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrEvent v : mongo.find(Query.query(org(c.org()).and("employeeId").is(id)).with(Sort.by(Sort.Order.asc("effectiveDate"), Sort.Order.asc("at"))), HrEvent.class)) {
            // Document titles and dates are for HR and the person only; a manager's view of the history leaves those entries out.
            if (v.getType() != null && v.getType().startsWith("DOCUMENT_") && !c.admin() && !id.equals(c.employeeId())) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", v.getId()); m.put("type", v.getType()); m.put("effectiveDate", v.getEffectiveDate()); m.put("from", v.getFromValue()); m.put("to", v.getToValue());
            m.put("note", v.getNote()); m.put("fields", v.getFields()); m.put("by", v.getBy()); m.put("at", v.getAt() == null ? null : v.getAt().toString());
            out.add(m);
        }
        return out;
    }

    /** A flat list of nodes with their manager id; the client builds the tree. Names and titles only, no contact details. */
    public Map<String, Object> orgChart(HrContext.Ctx c) {
        HrViews.Names n = names(c.org());
        List<Map<String, Object>> nodes = new ArrayList<>();
        List<HrEmployee> all = mongo.find(Query.query(org(c.org()).and("status").ne("TERMINATED")).with(Sort.by("lastName", "firstName")).limit(CHART_CAP + 1), HrEmployee.class);
        for (HrEmployee e : all.subList(0, Math.min(all.size(), CHART_CAP))) {
            Map<String, Object> m = HrViews.chartNode(e, n);
            m.put("managerId", e.getManagerId());
            nodes.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("nodes", nodes); out.put("truncated", all.size() > CHART_CAP);
        return out;
    }

    // ───────────────────────── HR role records ─────────────────────────
    public List<String> hrAdmins(HrContext.Ctx c) {
        c.requireAdmin();
        List<String> out = new ArrayList<>();
        for (HrMemberRole r : mongo.find(Query.query(org(c.org())).with(Sort.by("email")), HrMemberRole.class)) out.add(r.getEmail());
        return out;
    }

    public void grantHrAdmin(HrContext.Ctx c, String email, boolean on) {
        c.requireAdmin();
        String e = text(email, "email", 254, true).toLowerCase(Locale.ROOT);
        if (!members.findAllByEmailAndOrganizationId(e, c.org()).stream().findAny().isPresent()) throw HrException.invalid("NOT_A_MEMBER", "That person isn't a member of this workspace.");
        if (on) {
            HrMemberRole r = new HrMemberRole(); r.setId(c.org() + ":" + e); r.setOrganizationId(c.org()); r.setEmail(e); r.setRole("HR_ADMIN");
            try { mongo.insert(r); } catch (DuplicateKeyException already) { /* idempotent */ }
        } else mongo.remove(Query.query(org(c.org()).and("email").is(e)), HrMemberRole.class);
    }

    // ───────────────────────── link to workspace member ─────────────────────────
    /**
     * HR is the source of truth for the HR record; the existing people directory (TeamMember, used by the org chart page and the profile cards)
     * is kept in step, one way, for the person with the same work email: manager, title, department. That way there is one answer to "who reports to whom".
     */
    private void linkMember(HrEmployee e) {
        try {
            TeamMember tm = members.findByEmailAndOrganizationId(e.getWorkEmail(), e.getOrganizationId()).orElse(null);
            if (tm == null) return;
            HrViews.Names n = names(e.getOrganizationId());
            String managerMember = null;
            if (e.getManagerId() != null) { HrEmployee m = mongo.findOne(Query.query(org(e.getOrganizationId()).and("_id").is(e.getManagerId())), HrEmployee.class); if (m != null) managerMember = members.findByEmailAndOrganizationId(m.getWorkEmail(), e.getOrganizationId()).map(TeamMember::getId).orElse(null); }
            tm.setManagerId(managerMember);
            if (e.getDesignationId() != null) tm.setTitle(n.designation(e.getDesignationId()));
            if (e.getDepartmentId() != null) tm.setDepartment(n.department(e.getDepartmentId()));
            members.save(tm);
            mongo.updateFirst(Query.query(org(e.getOrganizationId()).and("_id").is(e.getId())), new Update().set("teamMemberId", tm.getId()), HrEmployee.class);
        } catch (RuntimeException ignored) { /* the HR record is already saved; a directory sync problem must not undo it */ }
    }
}
