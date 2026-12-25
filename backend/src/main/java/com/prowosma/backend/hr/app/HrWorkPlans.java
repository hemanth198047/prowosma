package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.*;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Hybrid-work planning: each person says, ahead of time, whether they will be in the office, remote or on location on a given day. A plan is only an
 * intention. It does not clock anyone in and it is not attendance; attendance records what actually happened.
 * People set only their own plan. Everyone sees how many are planned in each mode; names are shown only for people the viewer manages.
 */
@Service
public class HrWorkPlans {
    public static final List<String> MODES = List.of("IN_OFFICE", "REMOTE", "ON_LOCATION");
    static final int MAX_DAYS_AHEAD = 90;
    static final int MAX_RANGE_DAYS = 62;

    private final MongoTemplate mongo;
    private final HrService hr;
    private final HrHierarchyLock lock;
    private final HrLeave leave;

    public HrWorkPlans(MongoTemplate mongo, HrService hr, HrHierarchyLock lock, HrLeave leave) { this.mongo = mongo; this.hr = hr; this.lock = lock; this.leave = leave; }

    private static LocalDate date(String s, String what) {
        try { return LocalDate.parse(s); } catch (DateTimeParseException | NullPointerException e) { throw HrException.invalid("INVALID_DATE", what + " must be a date like 2027-03-15."); }
    }

    /** Sets (or, with a blank mode, clears) the caller's own plan for a day. Past days can't be planned: attendance records those. */
    public Map<String, Object> setMine(HrContext.Ctx c, String dateStr, String mode) {
        if (c.employeeId() == null) throw HrException.invalid("NO_EMPLOYEE_RECORD", "You don't have an employee record in this workspace yet.");
        LocalDate d = date(dateStr, "The day");
        LocalDate today = LocalDate.now();
        if (d.isBefore(today)) throw HrException.invalid("PAST_DAY", "That day has passed. Attendance records where you actually worked.");
        if (d.isAfter(today.plusDays(MAX_DAYS_AHEAD))) throw HrException.invalid("TOO_FAR", "You can plan up to " + MAX_DAYS_AHEAD + " days ahead.");
        String id = c.org() + ":" + c.employeeId() + ":" + d;
        if (mode == null || mode.isBlank()) {
            mongo.remove(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org())), HrWorkPlan.class);
            return Map.of("date", d.toString(), "mode", "");
        }
        if (!MODES.contains(mode)) throw HrException.invalid("INVALID_MODE", "Choose in the office, remote or on location.");
        HrWorkPlan p = new HrWorkPlan(); p.setId(id); p.setOrganizationId(c.org()); p.setEmployeeId(c.employeeId()); p.setDate(d.toString()); p.setMode(mode);
        if (!"IN_OFFICE".equals(mode)) { mongo.save(p); return Map.of("date", d.toString(), "mode", mode); }
        // the capacity check and the save happen under one lock per day, so two people can't both take the last place
        return lock.run(c.org() + ":workplan:" + d, () -> {
            HrWorkPlan already = mongo.findOne(Query.query(Criteria.where("_id").is(id)), HrWorkPlan.class);
            if (already == null || !"IN_OFFICE".equals(already.getMode())) {
                Map<String, Object> st = settings(c.org());
                int cap = ((Number) st.get("officeCapacity")).intValue();
                HrEmployee me = mongo.findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(c.employeeId())), HrEmployee.class);
                @SuppressWarnings("unchecked") Map<String, Integer> depMap = (Map<String, Integer>) st.get("departmentCapacity");
                int depCap = me == null || me.getDepartmentId() == null ? 0 : depMap.getOrDefault(me.getDepartmentId(), 0);
                if (cap > 0 && officeCount(c.org(), d.toString(), null) >= cap) throw HrException.conflict("OFFICE_FULL", "The office is full on " + d + " (" + cap + " places). Choose remote or another day.");
                if (depCap > 0 && officeCount(c.org(), d.toString(), me.getDepartmentId()) >= depCap) throw HrException.conflict("TEAM_FULL", "Your department's office places are taken on " + d + " (" + depCap + "). Choose remote or another day.");
            }
            mongo.save(p);
            return Map.of("date", d.toString(), "mode", mode);
        });
    }

    public List<Map<String, Object>> mine(HrContext.Ctx c, String from, String to) {
        if (c.employeeId() == null) return List.of();
        LocalDate[] r = range(from, to);
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrWorkPlan p : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("employeeId").is(c.employeeId()).and("date").gte(r[0].toString()).lte(r[1].toString())), HrWorkPlan.class))
            out.add(Map.of("date", p.getDate(), "mode", p.getMode()));
        out.sort(Comparator.comparing(m -> String.valueOf(m.get("date"))));
        return out;
    }

    /** Per day: how many people are planned in each mode, and the names of those the caller manages. */
    public List<Map<String, Object>> team(HrContext.Ctx c, String from, String to) {
        LocalDate[] r = range(from, to);
        List<HrWorkPlan> plans = mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("date").gte(r[0].toString()).lte(r[1].toString())), HrWorkPlan.class);
        Map<String, HrEmployee> managed = new HashMap<>();
        Set<String> active = new HashSet<>();
        Set<String> ids = new HashSet<>();
        for (HrWorkPlan p : plans) ids.add(p.getEmployeeId());
        if (!ids.isEmpty()) for (HrEmployee e : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").in(ids)), HrEmployee.class)) {
            if ("TERMINATED".equals(e.getStatus())) continue;   // plans of people who have left are not counted
            active.add(e.getId());
            if (hr.canManage(c, e)) managed.put(e.getId(), e);
        }
        TreeMap<String, Map<String, Object>> days = new TreeMap<>();
        for (HrWorkPlan p : plans) {
            if (!active.contains(p.getEmployeeId())) continue;
            Map<String, Object> day = days.computeIfAbsent(p.getDate(), k -> { Map<String, Object> m = new LinkedHashMap<>(); m.put("date", k); for (String mode : MODES) m.put(mode, 0); m.put("people", new ArrayList<Map<String, Object>>()); return m; });
            day.merge(p.getMode(), 1, (a, b) -> (Integer) a + 1);
            HrEmployee e = managed.get(p.getEmployeeId());
            if (e != null) { @SuppressWarnings("unchecked") List<Map<String, Object>> people = (List<Map<String, Object>>) day.get("people"); people.add(Map.of("employeeId", e.getId(), "name", ((e.getFirstName() == null ? "" : e.getFirstName()) + " " + (e.getLastName() == null ? "" : e.getLastName())).trim(), "mode", p.getMode())); }
        }
        Map<String, Object> st = settings(c.org());
        for (Map<String, Object> day : days.values()) { day.put("officeCapacity", st.get("officeCapacity")); }
        return new ArrayList<>(days.values());
    }

    private LocalDate[] range(String from, String to) {
        LocalDate f = from == null || from.isBlank() ? LocalDate.now() : date(from, "The start date");
        LocalDate t = to == null || to.isBlank() ? f.plusDays(13) : date(to, "The end date");
        if (t.isBefore(f)) throw HrException.invalid("INVALID_RANGE", "The end date is before the start date.");
        if (java.time.temporal.ChronoUnit.DAYS.between(f, t) > MAX_RANGE_DAYS) throw HrException.invalid("RANGE_TOO_LONG", "Ask for at most " + MAX_RANGE_DAYS + " days at a time.");
        return new LocalDate[]{f, t};
    }

    // ───────────────────────── limits and required days ─────────────────────────
    /** People planned in the office on a day, leavers excluded, optionally only one department. */
    private int officeCount(String org, String date, String departmentId) {
        Set<String> ids = new HashSet<>();
        for (HrWorkPlan p : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("date").is(date).and("mode").is("IN_OFFICE")), HrWorkPlan.class)) ids.add(p.getEmployeeId());
        if (ids.isEmpty()) return 0;
        Criteria cr = Criteria.where("organizationId").is(org).and("_id").in(ids).and("status").ne("TERMINATED");
        if (departmentId != null) cr = cr.and("departmentId").is(departmentId);
        return (int) mongo.count(Query.query(cr), HrEmployee.class);
    }

    public Map<String, Object> settings(String org) {
        org.bson.Document d = mongo.findOne(Query.query(Criteria.where("organizationId").is(org)), org.bson.Document.class, "hr_workplan_settings");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("officeCapacity", d == null || d.get("officeCapacity") == null ? 0 : ((Number) d.get("officeCapacity")).intValue());
        out.put("requiredOfficeDays", d == null || d.get("requiredOfficeDays") == null ? 0 : ((Number) d.get("requiredOfficeDays")).intValue());
        Map<String, Integer> dep = new TreeMap<>();
        if (d != null && d.get("departmentCapacity") instanceof org.bson.Document dd) for (String k : dd.keySet()) dep.put(k, ((Number) dd.get(k)).intValue());
        out.put("departmentCapacity", dep);
        return out;
    }

    public Map<String, Object> saveSettings(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        int cap = whole(b.get("officeCapacity"), 0, 100000, "The office capacity", 0), req = whole(b.get("requiredOfficeDays"), 0, 5, "Required office days", 0);
        org.bson.Document dep = new org.bson.Document();
        if (b.get("departmentCapacity") instanceof Map<?, ?> m) {
            if (m.size() > 200) throw HrException.invalid("INVALID_CAPACITY", "Too many departments.");
            for (Map.Entry<?, ?> e : m.entrySet()) {
                String id = String.valueOf(e.getKey());
                int v = whole(e.getValue(), 0, 100000, "A department's capacity", 0);
                if (v == 0) continue;
                if (!mongo.exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(id)), HrDepartment.class)) throw HrException.invalid("INVALID_DEPARTMENT", "A department in the limits doesn't exist.");
                dep.append(id, v);
            }
        }
        mongo.upsert(Query.query(Criteria.where("organizationId").is(c.org())), new Update().set("officeCapacity", cap).set("requiredOfficeDays", req).set("departmentCapacity", dep).set("updatedBy", c.email()), "hr_workplan_settings");
        return settings(c.org());
    }

    private static int whole(Object o, int min, int max, String what, int dflt) {
        if (o == null || String.valueOf(o).isBlank()) return dflt;
        int v;
        try { v = Integer.parseInt(String.valueOf(o).trim()); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_NUMBER", what + " must be a whole number."); }
        if (v < min || v > max) throw HrException.invalid("INVALID_NUMBER", what + " must be between " + min + " and " + max + ".");
        return v;
    }

    /**
     * Plan against requirement and against what happened, by person and by week (Monday to Sunday, whole weeks). The requirement for a week is the required office days,
     * but never more than the working days the person has that week once weekends, holidays and approved leave are taken out. "Attended" means a check-in was recorded:
     * attendance does not say where the person worked, so office against remote can only be compared as planned. HR sees everyone, a manager their reports, others themselves.
     */
    public Map<String, Object> report(HrContext.Ctx c, String from, String to) {
        LocalDate f0 = from == null || from.isBlank() ? LocalDate.now() : date(from, "The start date");
        LocalDate t0 = to == null || to.isBlank() ? f0.plusDays(13) : date(to, "The end date");
        if (t0.isBefore(f0)) throw HrException.invalid("INVALID_RANGE", "The end date is before the start date.");
        LocalDate f = f0.with(java.time.DayOfWeek.MONDAY), t = t0.with(java.time.DayOfWeek.SUNDAY);
        if (java.time.temporal.ChronoUnit.DAYS.between(f, t) > 62) throw HrException.invalid("RANGE_TOO_LONG", "Ask for at most nine weeks at a time.");
        Map<String, Object> st = settings(c.org());
        int required = ((Number) st.get("requiredOfficeDays")).intValue();
        Set<Integer> weekend = leave.weekend(c.org());
        Set<String> holidays = new HashSet<>();
        for (HrHoliday h : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("date").gte(f.toString()).lte(t.toString())), HrHoliday.class)) holidays.add(h.getDate());
        List<HrEmployee> people = new ArrayList<>();
        for (HrEmployee e : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("status").ne("TERMINATED")).limit(5000), HrEmployee.class))
            if (e.getId().equals(c.employeeId()) || hr.canManage(c, e)) people.add(e);
        Set<String> ids = new HashSet<>(); for (HrEmployee e : people) ids.add(e.getId());
        Map<String, Map<String, String>> plan = new HashMap<>();
        for (HrWorkPlan p : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("employeeId").in(ids).and("date").gte(f.toString()).lte(t.toString())), HrWorkPlan.class)) plan.computeIfAbsent(p.getEmployeeId(), k -> new HashMap<>()).put(p.getDate(), p.getMode());
        Map<String, Set<String>> attended = new HashMap<>();
        for (HrAttendance a : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("employeeId").in(ids).and("date").gte(f.toString()).lte(t.toString()).and("checkIn").ne(null)), HrAttendance.class)) attended.computeIfAbsent(a.getEmployeeId(), k -> new HashSet<>()).add(a.getDate());
        Map<String, Set<String>> away = new HashMap<>();
        for (HrLeaveRequest r : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("employeeId").in(ids).and("status").is("APPROVED").and("fromDate").lte(t.toString()).and("toDate").gte(f.toString())), HrLeaveRequest.class))
            for (LocalDate d = LocalDate.parse(r.getFromDate()); !d.isAfter(LocalDate.parse(r.getToDate())); d = d.plusDays(1)) away.computeIfAbsent(r.getEmployeeId(), k -> new HashSet<>()).add(d.toString());
        String today = LocalDate.now().toString();
        List<Map<String, Object>> rows = new ArrayList<>();
        people.sort(Comparator.comparing((HrEmployee e) -> String.valueOf(e.getLastName())).thenComparing(e -> String.valueOf(e.getFirstName())));
        for (HrEmployee e : people) {
            Map<String, String> pl = plan.getOrDefault(e.getId(), Map.of());
            Set<String> at = attended.getOrDefault(e.getId(), Set.of()), gone = away.getOrDefault(e.getId(), Set.of());
            List<Map<String, Object>> weeks = new ArrayList<>();
            int office = 0, remote = 0, onLoc = 0, shortTotal = 0, planned = 0, noShow = 0, unplanned = 0, attendedDays = 0;
            for (LocalDate w = f; !w.isAfter(t); w = w.plusDays(7)) {
                int avail = 0, wo = 0;
                for (int i = 0; i < 7; i++) {
                    LocalDate d = w.plusDays(i); String ds = d.toString();
                    boolean workday = !weekend.contains(d.getDayOfWeek().getValue()) && !holidays.contains(ds) && !gone.contains(ds) && ds.compareTo(e.getJoinDate()) >= 0;
                    if (workday) avail++;
                    String m = pl.get(ds);
                    if (m != null) { planned++; switch (m) { case "IN_OFFICE" -> { office++; wo++; } case "REMOTE" -> remote++; default -> onLoc++; } }
                    if (ds.compareTo(today) <= 0 && workday) {   // days that have happened
                        boolean was = at.contains(ds);
                        if (was) attendedDays++;
                        if (m != null && !was) noShow++;
                        if (m == null && was) unplanned++;
                    }
                }
                int need = Math.min(required, avail), lack = Math.max(0, need - wo);
                shortTotal += lack;
                weeks.add(Map.of("weekStart", w.toString(), "office", wo, "required", need, "short", lack));
            }
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("employeeId", e.getId()); r.put("name", ((e.getFirstName() == null ? "" : e.getFirstName()) + " " + (e.getLastName() == null ? "" : e.getLastName())).trim());
            r.put("office", office); r.put("remote", remote); r.put("onLocation", onLoc); r.put("planned", planned); r.put("attended", attendedDays); r.put("plannedButNoCheckIn", noShow); r.put("attendedWithoutPlan", unplanned);
            r.put("shortOfRequired", shortTotal); r.put("weeks", weeks);
            rows.add(r);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", f.toString()); out.put("to", t.toString()); out.put("requiredOfficeDays", required); out.put("people", rows);
        out.put("peopleShort", rows.stream().filter(r -> ((Number) r.get("shortOfRequired")).intValue() > 0).count());
        return out;
    }
}
