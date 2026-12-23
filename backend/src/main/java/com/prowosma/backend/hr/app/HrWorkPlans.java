package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrWorkPlan;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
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

    public HrWorkPlans(MongoTemplate mongo, HrService hr) { this.mongo = mongo; this.hr = hr; }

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
        mongo.save(p);
        return Map.of("date", d.toString(), "mode", mode);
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
        return new ArrayList<>(days.values());
    }

    private LocalDate[] range(String from, String to) {
        LocalDate f = from == null || from.isBlank() ? LocalDate.now() : date(from, "The start date");
        LocalDate t = to == null || to.isBlank() ? f.plusDays(13) : date(to, "The end date");
        if (t.isBefore(f)) throw HrException.invalid("INVALID_RANGE", "The end date is before the start date.");
        if (java.time.temporal.ChronoUnit.DAYS.between(f, t) > MAX_RANGE_DAYS) throw HrException.invalid("RANGE_TOO_LONG", "Ask for at most " + MAX_RANGE_DAYS + " days at a time.");
        return new LocalDate[]{f, t};
    }
}
