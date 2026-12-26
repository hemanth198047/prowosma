package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

/**
 * Shifts and attendance. A shift carries its own time zone, so "today" and "late" are judged where the person works, not where the server runs.
 * One attendance record per person and day (deterministic id), so a double tap can't create two. Corrections go through approval by the manager or HR, never by the person themselves.
 */
@Service
public class HrAttendanceService {
    private final MongoTemplate mongo;
    private final HrService hr;

    public HrAttendanceService(MongoTemplate mongo, HrService hr) { this.mongo = mongo; this.hr = hr; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    // ───────────────── shifts ─────────────────
    private Map<String, Object> shiftView(HrShift s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId()); m.put("name", s.getName()); m.put("startTime", s.getStartTime()); m.put("endTime", s.getEndTime()); m.put("graceMinutes", s.getGraceMinutes());
        m.put("workdays", s.getWorkdays()); m.put("fullDayMinutes", s.getFullDayMinutes()); m.put("halfDayMinutes", s.getHalfDayMinutes()); m.put("timezone", s.getTimezone()); m.put("active", s.isActive());
        return m;
    }

    public List<Map<String, Object>> shifts(HrContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrShift s : mongo.find(Query.query(org(c.org())).with(Sort.by("name")), HrShift.class)) out.add(shiftView(s));
        return out;
    }

    private static LocalTime time(Object v, String what) {
        try { return LocalTime.parse(String.valueOf(v).trim()); } catch (RuntimeException e) { throw HrException.invalid("INVALID_TIME", what + " must be a time such as 09:30."); }
    }

    public Map<String, Object> saveShift(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        HrShift s = id == null ? new HrShift() : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrShift.class);
        if (s == null) throw HrException.notFound("shift");
        if (id == null) { s.setId(UUID.randomUUID().toString()); s.setOrganizationId(c.org()); }
        String name = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim();
        if (name.isEmpty() || name.length() > 60) throw HrException.invalid("INVALID_NAME", "Give the shift a name of at most 60 characters.");
        if (!name.equalsIgnoreCase(s.getName() == null ? "" : s.getName()) && mongo.exists(Query.query(org(c.org()).and("name").regex("^" + java.util.regex.Pattern.quote(name) + "$", "i")), HrShift.class)) throw HrException.conflict("DUPLICATE_SHIFT", "A shift with that name already exists.");
        LocalTime st = time(b.get("startTime"), "The start"), en = time(b.get("endTime"), "The end");
        if (st.equals(en)) throw HrException.invalid("INVALID_TIME", "A shift can't start and end at the same time.");
        int grace;
        try { grace = b.get("graceMinutes") == null ? 0 : Integer.parseInt(String.valueOf(b.get("graceMinutes")).trim()); if (grace < 0 || grace > 120) throw new NumberFormatException(); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_GRACE", "The grace period is 0 to 120 minutes."); }
        List<Integer> days = new ArrayList<>();
        if (!(b.get("workdays") instanceof List<?> l) || l.isEmpty()) throw HrException.invalid("INVALID_WORKDAYS", "Choose the days worked.");
        for (Object o : l) { try { int d = Integer.parseInt(String.valueOf(o)); if (d < 1 || d > 7) throw new NumberFormatException(); if (!days.contains(d)) days.add(d); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_WORKDAYS", "Days are 1 (Monday) to 7 (Sunday)."); } }
        Collections.sort(days);
        String tz = b.get("timezone") == null ? "UTC" : String.valueOf(b.get("timezone")).trim();
        try { ZoneId.of(tz); } catch (RuntimeException e) { throw HrException.invalid("INVALID_TIMEZONE", "Use a time zone name such as Asia/Kolkata."); }
        int full = s.getFullDayMinutes(), half = s.getHalfDayMinutes();   // an edit that doesn't mention the lengths keeps them
        try {
            if (b.containsKey("fullDayMinutes")) full = b.get("fullDayMinutes") == null || String.valueOf(b.get("fullDayMinutes")).isBlank() ? 0 : Integer.parseInt(String.valueOf(b.get("fullDayMinutes")).trim());
            if (b.containsKey("halfDayMinutes")) half = b.get("halfDayMinutes") == null || String.valueOf(b.get("halfDayMinutes")).isBlank() ? 0 : Integer.parseInt(String.valueOf(b.get("halfDayMinutes")).trim());
        } catch (NumberFormatException e) { throw HrException.invalid("INVALID_DAY_RULE", "Day lengths are whole numbers of minutes."); }
        if (full != 0 && (full < 60 || full > 1440)) throw HrException.invalid("INVALID_DAY_RULE", "A full day is between 60 and 1440 minutes, or leave it empty for no rule.");
        if (half != 0 && (full == 0 || half < 30 || half >= full)) throw HrException.invalid("INVALID_DAY_RULE", "A half day needs a full-day length, and is at least 30 minutes and shorter than the full day.");
        if (id != null && s.getWorkdays() != null && (!days.equals(s.getWorkdays()) || !st.toString().equals(s.getStartTime()) || !en.toString().equals(s.getEndTime())) && shiftInUse(c.org(), id))
            throw HrException.conflict("SHIFT_IN_USE", "This shift is already assigned, so changing the days worked or the start and end times would rewrite past days and past overtime. Make a new shift and assign it from a date. You can still change the name, grace and day lengths.");
        s.setFullDayMinutes(full); s.setHalfDayMinutes(half);
        s.setName(name); s.setStartTime(st.toString()); s.setEndTime(en.toString()); s.setGraceMinutes(grace); s.setWorkdays(days); s.setTimezone(tz);
        if (b.containsKey("active")) s.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
        mongo.save(s);
        return shiftView(s);
    }

    // ───────────────── rotations ─────────────────
    private Map<String, Object> rotationView(HrShiftRotation r, Map<String, String> names) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId()); m.put("name", r.getName()); m.put("anchorDate", r.getAnchorDate()); m.put("stepDays", r.getStepDays()); m.put("shiftIds", r.getShiftIds()); m.put("active", r.isActive());
        List<String> steps = new ArrayList<>(); for (String id : r.getShiftIds()) steps.add(names.getOrDefault(id, "?")); m.put("steps", steps);
        return m;
    }

    public List<Map<String, Object>> rotations(HrContext.Ctx c) {
        c.requireAdmin();
        Map<String, String> names = new HashMap<>();
        for (HrShift s : mongo.find(Query.query(org(c.org())), HrShift.class)) names.put(s.getId(), s.getName());
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrShiftRotation r : mongo.find(Query.query(org(c.org())).with(Sort.by("name")), HrShiftRotation.class)) out.add(rotationView(r, names));
        return out;
    }

    public Map<String, Object> saveRotation(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        HrShiftRotation r = id == null ? new HrShiftRotation() : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrShiftRotation.class);
        if (r == null) throw HrException.notFound("rotation");
        if (id == null) { r.setId(UUID.randomUUID().toString()); r.setOrganizationId(c.org()); }
        String name = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim();
        if (name.isEmpty() || name.length() > 60) throw HrException.invalid("INVALID_NAME", "Give the rotation a name of at most 60 characters.");
        if (!name.equalsIgnoreCase(r.getName() == null ? "" : r.getName()) && mongo.exists(Query.query(org(c.org()).and("name").regex("^" + java.util.regex.Pattern.quote(name) + "$", "i")), HrShiftRotation.class)) throw HrException.conflict("NAME_TAKEN", "There is already a rotation with that name.");
        LocalDate anchor;
        try { anchor = LocalDate.parse(String.valueOf(b.get("anchorDate")).trim()); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", "Enter the date the pattern starts from."); }
        int step;
        try { step = Integer.parseInt(String.valueOf(b.get("stepDays")).trim()); if (step < 1 || step > 28) throw new NumberFormatException(); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_STEP", "Each step lasts a whole number of days from 1 to 28."); }
        if (!(b.get("shiftIds") instanceof List<?> l) || l.size() < 2 || l.size() > 12) throw HrException.invalid("INVALID_STEPS", "Choose between 2 and 12 shifts, in the order they follow each other.");
        List<String> ids = new ArrayList<>();
        for (Object o : l) {
            String sid = String.valueOf(o);
            if (!mongo.exists(Query.query(org(c.org()).and("_id").is(sid).and("active").is(true)), HrShift.class)) throw HrException.invalid("INVALID_SHIFT", "Every step must be an active shift.");
            ids.add(sid);
        }
        boolean patternChanged = r.getAnchorDate() != null && (!anchor.toString().equals(r.getAnchorDate()) || step != r.getStepDays() || !ids.equals(r.getShiftIds()));
        if (id != null && patternChanged && mongo.exists(Query.query(org(c.org()).and("rotationId").is(id)), HrShiftAssignment.class))
            throw HrException.conflict("ROTATION_IN_USE", "This rotation is already assigned, so changing its pattern would rewrite past days. Make a new rotation and assign it from a date. You can still rename or deactivate this one.");
        r.setName(name); r.setAnchorDate(anchor.toString()); r.setStepDays(step); r.setShiftIds(ids);
        if (b.containsKey("active")) r.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
        mongo.save(r);
        Map<String, String> names = new HashMap<>();
        for (HrShift s : mongo.find(Query.query(org(c.org())), HrShift.class)) names.put(s.getId(), s.getName());
        return rotationView(r, names);
    }

    /** Assigns a shift from a date. Earlier assignments stay, so history is kept and past attendance is judged by the shift that applied then. */
    public Map<String, Object> assignShift(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        c.requireAdmin();
        HrEmployee e = employee(c, employeeId);
        boolean rota = b.get("rotationId") != null && !String.valueOf(b.get("rotationId")).isBlank();
        HrShift s = null; HrShiftRotation rot = null;
        if (rota) {
            rot = mongo.findOne(Query.query(org(c.org()).and("_id").is(String.valueOf(b.get("rotationId"))).and("active").is(true)), HrShiftRotation.class);
            if (rot == null) throw HrException.invalid("INVALID_ROTATION", "Choose an active rotation.");
        } else {
            s = mongo.findOne(Query.query(org(c.org()).and("_id").is(String.valueOf(b.get("shiftId"))).and("active").is(true)), HrShift.class);
            if (s == null) throw HrException.invalid("INVALID_SHIFT", "Choose an active shift.");
        }
        LocalDate from;
        try { from = LocalDate.parse(String.valueOf(b.get("effectiveFrom")).trim()); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_DATE", "Enter the date it starts."); }
        if (from.toString().compareTo(e.getJoinDate()) < 0) throw HrException.invalid("BEFORE_JOINING", "That is before this person joined.");
        if (mongo.exists(Query.query(org(c.org()).and("employeeId").is(employeeId).and("effectiveFrom").is(from.toString())), HrShiftAssignment.class)) throw HrException.conflict("ASSIGNMENT_EXISTS", "A shift already starts on that date. Choose a later date.");
        HrShiftAssignment a = new HrShiftAssignment(); a.setId(UUID.randomUUID().toString()); a.setOrganizationId(c.org()); a.setEmployeeId(employeeId); a.setShiftId(s == null ? null : s.getId()); a.setRotationId(rot == null ? null : rot.getId()); a.setEffectiveFrom(from.toString()); a.setBy(c.email()); a.setAt(java.time.Instant.now());
        mongo.insert(a);
        return Map.of("id", a.getId(), "employeeId", employeeId, "shift", s == null ? rot.getName() : s.getName(), "effectiveFrom", a.getEffectiveFrom());
    }

    private HrShift shiftOn(String org, String employeeId, LocalDate date) {
        HrShiftAssignment a = mongo.findOne(Query.query(org(org).and("employeeId").is(employeeId).and("effectiveFrom").lte(date.toString())).with(Sort.by(Sort.Direction.DESC, "effectiveFrom")).limit(1), HrShiftAssignment.class);
        if (a == null) return null;
        String shiftId = a.getShiftId();
        if (a.getRotationId() != null) {
            HrShiftRotation r = mongo.findOne(Query.query(org(org).and("_id").is(a.getRotationId())), HrShiftRotation.class);
            if (r == null || r.getShiftIds().isEmpty()) return null;
            shiftId = rotationShiftId(r, date);
        }
        return mongo.findOne(Query.query(org(org).and("_id").is(shiftId)), HrShift.class);
    }

    private HrEmployee employee(HrContext.Ctx c, String id) {
        HrEmployee e = id == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        return e;
    }

    // ───────────────── check in and out ─────────────────
    private static String recId(String org, String emp, LocalDate d) { return org + ":" + emp + ":" + d; }

    private Map<String, Object> view(com.prowosma.backend.hr.model.HrAttendance a, ZoneId z) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("date", a.getDate()); m.put("checkIn", a.getCheckIn() == null ? null : a.getCheckIn().toString()); m.put("checkOut", a.getCheckOut() == null ? null : a.getCheckOut().toString());
        m.put("checkInLocal", a.getCheckIn() == null ? null : a.getCheckIn().atZone(z).toLocalTime().withSecond(0).withNano(0).toString());
        m.put("checkOutLocal", a.getCheckOut() == null ? null : a.getCheckOut().atZone(z).toLocalTime().withSecond(0).withNano(0).toString());
        m.put("workedMinutes", a.getWorkedMinutes()); m.put("lateMinutes", a.getLateMinutes()); m.put("earlyLeaveMinutes", a.getEarlyLeaveMinutes()); m.put("dayType", a.getDayType()); m.put("source", a.getSource());
        return m;
    }

    /** Applies the shift's day-length rule and early-leave rule to a finished day: {dayType, earlyLeaveMinutes}. */
    private record Rated(String dayType, long early) {}
    private Rated rate(HrShift s, LocalDate date, Instant in, Instant out, long worked) {
        if (s == null || !s.getWorkdays().contains(date.getDayOfWeek().getValue())) return new Rated(null, 0);
        ZoneId z = zone(s);
        LocalTime start = LocalTime.parse(s.getStartTime()), end = LocalTime.parse(s.getEndTime());
        Instant due = (end.isAfter(start) ? date : date.plusDays(1)).atTime(end).atZone(z).toInstant();
        long early = out.isBefore(due) ? Duration.between(out, due).toMinutes() : 0;
        String type = null;
        if (s.getFullDayMinutes() > 0) type = worked >= s.getFullDayMinutes() ? "FULL" : s.getHalfDayMinutes() > 0 && worked >= s.getHalfDayMinutes() ? "HALF" : "SHORT";
        return new Rated(type, early);
    }

    private ZoneId zone(HrShift s) { return ZoneId.of(s.getTimezone()); }

    public Map<String, Object> checkIn(HrContext.Ctx c) {
        if (c.employeeId() == null) throw HrException.forbidden("You don't have an employee record.");
        HrEmployee e = employee(c, c.employeeId());
        if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("TERMINATED", "This employee has left.");
        Instant now = Instant.now();
        HrShift first = shiftOn(c.org(), e.getId(), LocalDate.now(ZoneOffset.UTC).plusDays(1));
        if (first == null) throw HrException.conflict("NO_SHIFT", "You haven't been assigned a shift. Ask HR.");
        ZoneId z = zone(first);
        LocalDate today = now.atZone(z).toLocalDate();
        HrShift s = shiftOn(c.org(), e.getId(), today);
        if (s == null) throw HrException.conflict("NO_SHIFT", "You haven't been assigned a shift yet for today. Ask HR.");
        if (!s.getTimezone().equals(first.getTimezone())) { z = zone(s); today = now.atZone(z).toLocalDate(); }
        if (mongo.exists(Query.query(org(c.org()).and("employeeId").is(e.getId()).and("status").is("APPROVED").and("halfDay").ne(true).and("fromDate").lte(today.toString()).and("toDate").gte(today.toString())), HrLeaveRequest.class))
            throw HrException.conflict("ON_LEAVE", "You are on approved leave today. Cancel the leave first if you are working.");
        com.prowosma.backend.hr.model.HrAttendance a = new com.prowosma.backend.hr.model.HrAttendance();
        a.setId(recId(c.org(), e.getId(), today)); a.setOrganizationId(c.org()); a.setEmployeeId(e.getId()); a.setDate(today.toString()); a.setShiftId(s.getId()); a.setCheckIn(now);
        LocalTime start = LocalTime.parse(s.getStartTime());
        long late = 0;
        if (s.getWorkdays().contains(today.getDayOfWeek().getValue())) {
            ZonedDateTime due = today.atTime(start).plusMinutes(s.getGraceMinutes()).atZone(z);
            if (now.isAfter(due.toInstant()) && !LocalTime.parse(s.getEndTime()).isBefore(start)) late = Duration.between(today.atTime(start).atZone(z).toInstant(), now).toMinutes();
        }
        a.setLateMinutes(late);
        try { mongo.insert(a); } catch (DuplicateKeyException dup) { throw HrException.conflict("ALREADY_CHECKED_IN", "You have already checked in today."); }
        return view(a, z);
    }

    public Map<String, Object> checkOut(HrContext.Ctx c) {
        if (c.employeeId() == null) throw HrException.forbidden("You don't have an employee record.");
        Instant now = Instant.now();
        // the open record is the latest one with a check-in and no check-out (an overnight shift is still open after midnight)
        com.prowosma.backend.hr.model.HrAttendance open = mongo.findOne(Query.query(org(c.org()).and("employeeId").is(c.employeeId()).and("checkIn").ne(null).and("checkOut").is(null)).with(Sort.by(Sort.Direction.DESC, "date")).limit(1), com.prowosma.backend.hr.model.HrAttendance.class);
        if (open == null) throw HrException.conflict("NOT_CHECKED_IN", "You haven't checked in.");
        if (Duration.between(open.getCheckIn(), now).toHours() > 24) throw HrException.conflict("STALE_CHECK_IN", "Your last check-in is over a day old. Ask your manager to correct the day.");
        long worked = Math.max(0, Duration.between(open.getCheckIn(), now).toMinutes());
        com.prowosma.backend.hr.model.HrAttendance done = mongo.findAndModify(Query.query(Criteria.where("_id").is(open.getId()).and("checkOut").is(null)), new Update().set("checkOut", now).set("workedMinutes", worked),
                FindAndModifyOptions.options().returnNew(true), com.prowosma.backend.hr.model.HrAttendance.class);
        if (done == null) throw HrException.conflict("ALREADY_CHECKED_OUT", "You have already checked out.");
        HrShift s = mongo.findOne(Query.query(org(c.org()).and("_id").is(done.getShiftId())), HrShift.class);
        Rated r = rate(s, LocalDate.parse(done.getDate()), done.getCheckIn(), now, done.getWorkedMinutes());
        done.setEarlyLeaveMinutes(r.early()); done.setDayType(r.dayType());
        mongo.updateFirst(Query.query(Criteria.where("_id").is(done.getId())), new Update().set("earlyLeaveMinutes", r.early()).set("dayType", r.dayType()), com.prowosma.backend.hr.model.HrAttendance.class);
        return view(done, s == null ? ZoneOffset.UTC : zone(s));
    }

    // ───────────────── corrections ─────────────────
    private Map<String, Object> fixView(HrAttendanceFix f, HrEmployee e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", f.getId()); m.put("employeeId", f.getEmployeeId()); m.put("employee", (e.getFirstName() + " " + e.getLastName()).trim()); m.put("date", f.getDate()); m.put("inTime", f.getInTime()); m.put("outTime", f.getOutTime());
        m.put("reason", f.getReason()); m.put("status", f.getStatus()); m.put("decisionNote", f.getDecisionNote());
        return m;
    }

    public Map<String, Object> requestFix(HrContext.Ctx c, Map<String, Object> b) {
        if (c.employeeId() == null) throw HrException.forbidden("You don't have an employee record.");
        HrEmployee e = employee(c, c.employeeId());
        LocalDate d;
        try { d = LocalDate.parse(String.valueOf(b.get("date")).trim()); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_DATE", "Enter the date to correct."); }
        if (d.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1))) throw HrException.invalid("FUTURE_DATE", "You can't correct a day that hasn't happened.");
        if (d.isBefore(LocalDate.now(ZoneOffset.UTC).minusDays(62)) || d.toString().compareTo(e.getJoinDate()) < 0) throw HrException.invalid("OUT_OF_RANGE", "Corrections can go back at most about two months, and not before you joined.");
        LocalTime in = time(b.get("inTime"), "The in time"), out = time(b.get("outTime"), "The out time");
        String reason = b.get("reason") == null ? "" : String.valueOf(b.get("reason")).trim();
        if (reason.isEmpty() || reason.length() > 300) throw HrException.invalid("INVALID_REASON", "Say why, in at most 300 characters.");
        if (shiftOn(c.org(), e.getId(), d) == null) throw HrException.conflict("NO_SHIFT", "You had no shift on that day.");
        if (mongo.exists(Query.query(org(c.org()).and("employeeId").is(e.getId()).and("date").is(d.toString()).and("status").is("PENDING")), HrAttendanceFix.class)) throw HrException.conflict("FIX_PENDING", "A correction for that day is already waiting.");
        HrAttendanceFix f = new HrAttendanceFix(); f.setId(UUID.randomUUID().toString()); f.setOrganizationId(c.org()); f.setEmployeeId(e.getId()); f.setDate(d.toString()); f.setInTime(in.toString()); f.setOutTime(out.toString()); f.setReason(reason); f.setCreatedAt(java.time.Instant.now());
        mongo.insert(f);
        return fixView(f, e);
    }

    /** scope "mine": my own; "team": waiting for me to decide (everyone's, for HR). */
    public List<Map<String, Object>> fixes(HrContext.Ctx c, String scope) {
        Query q = Query.query(org(c.org()));
        boolean team = "team".equals(scope);
        if (team) q.addCriteria(Criteria.where("status").is("PENDING")); else { if (c.employeeId() == null) return List.of(); q.addCriteria(Criteria.where("employeeId").is(c.employeeId())); }
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, HrEmployee> cache = new HashMap<>();
        for (HrAttendanceFix f : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(300), HrAttendanceFix.class)) {
            HrEmployee e = cache.computeIfAbsent(f.getEmployeeId(), k -> mongo.findOne(Query.query(org(c.org()).and("_id").is(k)), HrEmployee.class));
            if (e == null) continue;
            if (team && (e.getId().equals(c.employeeId()) || !hr.canManage(c, e))) continue;
            out.add(fixView(f, e));
        }
        return out;
    }

    public Map<String, Object> decideFix(HrContext.Ctx c, String id, boolean approve, String note) {
        HrAttendanceFix f = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrAttendanceFix.class);
        HrEmployee e = f == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(f.getEmployeeId())), HrEmployee.class);
        if (f == null || e == null) throw HrException.notFound("correction");
        if (e.getId().equals(c.employeeId()) || c.email().equalsIgnoreCase(e.getWorkEmail())) throw HrException.forbidden("You can't decide your own correction.");
        if (!hr.canManage(c, e)) throw HrException.notFound("correction");
        String n = note == null ? "" : note.trim();
        if (n.length() > 300 || (!approve && n.isEmpty())) throw HrException.invalid("INVALID_NOTE", approve ? "The note can be at most 300 characters." : "Say why it is rejected, in at most 300 characters.");
        HrAttendanceFix done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("PENDING")), new Update().set("status", approve ? "APPROVED" : "REJECTED").set("decidedBy", c.email()).set("decidedAt", java.time.Instant.now()).set("decisionNote", n.isEmpty() ? null : n),
                FindAndModifyOptions.options().returnNew(true), HrAttendanceFix.class);
        if (done == null) throw HrException.conflict("NOT_PENDING", "This correction has already been decided.");
        if (approve) {
            LocalDate d = LocalDate.parse(f.getDate());
            HrShift s = shiftOn(c.org(), e.getId(), d);
            ZoneId z = s == null ? ZoneOffset.UTC : zone(s);
            LocalTime in = LocalTime.parse(f.getInTime()), out = LocalTime.parse(f.getOutTime());
            Instant ci = d.atTime(in).atZone(z).toInstant(), co = (out.isAfter(in) ? d : d.plusDays(1)).atTime(out).atZone(z).toInstant();
            long late = 0;
            if (s != null && s.getWorkdays().contains(d.getDayOfWeek().getValue())) {
                LocalTime start = LocalTime.parse(s.getStartTime());
                if (in.isAfter(start.plusMinutes(s.getGraceMinutes())) && !LocalTime.parse(s.getEndTime()).isBefore(start)) late = Duration.between(start, in).toMinutes();
            }
            Update u = new Update().set("organizationId", c.org()).set("employeeId", e.getId()).set("date", f.getDate()).set("shiftId", s == null ? null : s.getId()).set("checkIn", ci).set("checkOut", co).set("workedMinutes", Duration.between(ci, co).toMinutes()).set("lateMinutes", late).set("earlyLeaveMinutes", rate(s, d, ci, co, Duration.between(ci, co).toMinutes()).early()).set("dayType", rate(s, d, ci, co, Duration.between(ci, co).toMinutes()).dayType()).set("source", "CORRECTED");
            mongo.findAndModify(Query.query(Criteria.where("_id").is(recId(c.org(), e.getId(), d))), u, FindAndModifyOptions.options().upsert(true), com.prowosma.backend.hr.model.HrAttendance.class);
        }
        return fixView(done, e);
    }

    // ───────────────── reading ─────────────────
    public Map<String, Object> today(HrContext.Ctx c) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (c.employeeId() == null) { m.put("hasShift", false); return m; }
        Instant now = Instant.now();
        HrShift probe = shiftOn(c.org(), c.employeeId(), LocalDate.now(ZoneOffset.UTC).plusDays(1));
        m.put("hasShift", probe != null);
        if (probe == null) return m;
        ZoneId z = zone(probe); LocalDate today = now.atZone(z).toLocalDate();
        HrShift s = shiftOn(c.org(), c.employeeId(), today);
        m.put("shift", s == null ? null : shiftView(s)); m.put("date", today.toString());
        com.prowosma.backend.hr.model.HrAttendance a = mongo.findOne(Query.query(Criteria.where("_id").is(recId(c.org(), c.employeeId(), today))), com.prowosma.backend.hr.model.HrAttendance.class);
        m.put("record", a == null ? null : view(a, z));
        return m;
    }

    private boolean shiftInUse(String org, String shiftId) {
        if (mongo.exists(Query.query(org(org).and("shiftId").is(shiftId)), HrShiftAssignment.class)) return true;
        List<String> rots = new ArrayList<>();
        for (HrShiftRotation r : mongo.find(Query.query(org(org).and("shiftIds").is(shiftId)), HrShiftRotation.class)) rots.add(r.getId());
        return !rots.isEmpty() && mongo.exists(Query.query(org(org).and("rotationId").in(rots)), HrShiftAssignment.class);
    }

    /** Everything needed to judge a month for a set of people, loaded once: shifts, rotations, assignments, holidays, approved leave and attendance records. */
    final class Bulk {
        final Map<String, HrShift> shifts = new HashMap<>();
        final Map<String, HrShiftRotation> rotations = new HashMap<>();
        final Map<String, List<HrShiftAssignment>> assignments = new HashMap<>();
        final Set<String> holidays = new HashSet<>();
        final Map<String, List<HrLeaveRequest>> leaves = new HashMap<>();
        final Map<String, Map<String, com.prowosma.backend.hr.model.HrAttendance>> recs = new HashMap<>();

        Bulk(String org, YearMonth m, Collection<String> ids) {
            String from = m.atDay(1).toString(), to = m.atEndOfMonth().toString();
            for (HrShift x : mongo.find(Query.query(org(org)), HrShift.class)) shifts.put(x.getId(), x);
            for (HrShiftRotation r : mongo.find(Query.query(org(org)), HrShiftRotation.class)) rotations.put(r.getId(), r);
            for (HrShiftAssignment a : mongo.find(Query.query(org(org).and("employeeId").in(ids).and("effectiveFrom").lte(to)).with(Sort.by("effectiveFrom")), HrShiftAssignment.class)) assignments.computeIfAbsent(a.getEmployeeId(), k -> new ArrayList<>()).add(a);
            for (HrHoliday h : mongo.find(Query.query(org(org).and("date").gte(from).lte(to)), HrHoliday.class)) holidays.add(h.getDate());
            for (HrLeaveRequest l : mongo.find(Query.query(org(org).and("employeeId").in(ids).and("status").is("APPROVED").and("fromDate").lte(to).and("toDate").gte(from)), HrLeaveRequest.class)) leaves.computeIfAbsent(l.getEmployeeId(), k -> new ArrayList<>()).add(l);
            for (com.prowosma.backend.hr.model.HrAttendance a : mongo.find(Query.query(org(org).and("employeeId").in(ids).and("date").gte(from).lte(to)), com.prowosma.backend.hr.model.HrAttendance.class)) recs.computeIfAbsent(a.getEmployeeId(), k -> new HashMap<>()).put(a.getDate(), a);
        }

        HrShift shiftOn(String emp, LocalDate date) {
            HrShiftAssignment cur = null;
            for (HrShiftAssignment a : assignments.getOrDefault(emp, List.of())) { if (a.getEffectiveFrom().compareTo(date.toString()) <= 0) cur = a; else break; }
            if (cur == null) return null;
            if (cur.getRotationId() == null) return shifts.get(cur.getShiftId());
            HrShiftRotation r = rotations.get(cur.getRotationId());
            return r == null || r.getShiftIds().isEmpty() ? null : shifts.get(rotationShiftId(r, date));
        }

        HrLeaveRequest leaveOn(String emp, LocalDate d) {
            for (HrLeaveRequest l : leaves.getOrDefault(emp, List.of())) if (l.getFromDate().compareTo(d.toString()) <= 0 && l.getToDate().compareTo(d.toString()) >= 0) return l;
            return null;
        }
    }

    /** The shift's own length in minutes; an end at or before the start means it runs past midnight. */
    static long scheduledMinutes(HrShift s) {
        long a = LocalTime.parse(s.getStartTime()).toSecondOfDay() / 60, b = LocalTime.parse(s.getEndTime()).toSecondOfDay() / 60;
        return b > a ? b - a : b + 1440 - a;
    }

    private static String rotationShiftId(HrShiftRotation r, LocalDate date) {
        long days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(r.getAnchorDate()), date);
        return r.getShiftIds().get((int) Math.floorMod(Math.floorDiv(days, (long) r.getStepDays()), (long) r.getShiftIds().size()));
    }

    /**
     * One person's month, day by day, judged from preloaded data. "suggestedUnpaidDays" is what attendance suggests HR consider: a working day with nothing
     * recorded counts 1, a short day 1, a half day one half; approved half-day leave covers one half of a day, so it takes half off. A public holiday
     * and a day off never count against anyone, however little was worked.
     */
    Map<String, Object> computeMonth(HrEmployee e, YearMonth m, Bulk b) {
        Map<String, com.prowosma.backend.hr.model.HrAttendance> recs = b.recs.getOrDefault(e.getId(), Map.of());
        LocalDate todayUtc = LocalDate.now(ZoneOffset.UTC);
        List<Map<String, Object>> days = new ArrayList<>();
        long present = 0, late = 0, absent = 0, leaveDays = 0, worked = 0, halfDays = 0, shortDays = 0, earlyDays = 0;
        long overtimeMin = 0, restDayMin = 0;
        java.math.BigDecimal unpaid = java.math.BigDecimal.ZERO;
        java.math.BigDecimal half = new java.math.BigDecimal("0.5");
        for (int i = 1; i <= m.lengthOfMonth(); i++) {
            LocalDate d = m.atDay(i);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("date", d.toString());
            if (d.toString().compareTo(e.getJoinDate()) < 0 || (e.getExitDate() != null && d.toString().compareTo(e.getExitDate()) > 0)) { row.put("status", "NOT_EMPLOYED"); days.add(row); continue; }
            HrShift s = b.shiftOn(e.getId(), d);
            com.prowosma.backend.hr.model.HrAttendance a = recs.get(d.toString());
            HrLeaveRequest leave = b.leaveOn(e.getId(), d);
            boolean holiday = b.holidays.contains(d.toString()), halfLeave = leave != null && leave.isHalfDay();
            boolean working = s != null && s.getWorkdays().contains(d.getDayOfWeek().getValue()) && !holiday;
            String st;
            if (a != null && a.getCheckIn() != null) {
                st = a.getLateMinutes() > 0 && working ? "LATE" : "PRESENT"; present++; if (a.getLateMinutes() > 0 && working) late++; worked += a.getWorkedMinutes();
                // time beyond the shift's own length counts as overtime on a working day; all time on a holiday or day off is rest-day time. Breaks are not taken off.
                long over = working ? Math.max(0, a.getWorkedMinutes() - scheduledMinutes(s)) : 0, rest = working || s == null ? 0 : a.getWorkedMinutes();   // no shift on that date: not overtime of any kind
                if (over > 0) { overtimeMin += over; row.put("overtimeMinutes", over); }
                if (rest > 0) { restDayMin += rest; row.put("restDayMinutes", rest); }
                row.put("workedMinutes", a.getWorkedMinutes()); row.put("lateMinutes", a.getLateMinutes()); row.put("open", a.getCheckOut() == null && d.isBefore(todayUtc.minusDays(1)));
                if (working) {
                    row.put("dayType", a.getDayType()); row.put("earlyLeaveMinutes", a.getEarlyLeaveMinutes());
                    if (a.getEarlyLeaveMinutes() > 0) earlyDays++;
                    boolean fullLeave = leave != null && !halfLeave;   // leave approved after someone left early covers the day: nothing to suggest
                    if ("HALF".equals(a.getDayType())) { halfDays++; if (!halfLeave && !fullLeave) unpaid = unpaid.add(half); }
                    if ("SHORT".equals(a.getDayType())) { shortDays++; if (!fullLeave) unpaid = unpaid.add(halfLeave ? half : java.math.BigDecimal.ONE); }
                }
            }
            else if (holiday) st = "HOLIDAY";
            else if (s == null) st = "NO_SHIFT";
            else if (!s.getWorkdays().contains(d.getDayOfWeek().getValue())) st = "WEEK_OFF";
            else if (leave != null) { st = "LEAVE"; leaveDays++; if (halfLeave && d.isBefore(todayUtc)) unpaid = unpaid.add(half); }
            else if (d.isBefore(todayUtc)) { st = "ABSENT"; absent++; unpaid = unpaid.add(java.math.BigDecimal.ONE); }
            else st = "UPCOMING";
            row.put("status", st); row.put("shift", s == null ? null : s.getName());
            days.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("month", m.toString()); out.put("employeeId", e.getId()); out.put("days", days);
        out.put("summary", Map.ofEntries(Map.entry("daysPresent", present), Map.entry("lateDays", late), Map.entry("absentDays", absent), Map.entry("leaveDays", leaveDays), Map.entry("workedMinutes", worked), Map.entry("halfDays", halfDays), Map.entry("shortDays", shortDays), Map.entry("earlyLeaveDays", earlyDays), Map.entry("suggestedUnpaidDays", unpaid.stripTrailingZeros().toPlainString()), Map.entry("overtimeMinutes", overtimeMin), Map.entry("restDayMinutes", restDayMin)));
        return out;
    }

    /** One person's month, day by day. Only the person, their managers and HR may read it. */
    public Map<String, Object> month(HrContext.Ctx c, String employeeId, String ym) {
        HrEmployee e = employee(c, employeeId);
        if (!e.getId().equals(c.employeeId()) && !hr.canManage(c, e)) throw HrException.notFound("employee");
        YearMonth m;
        try { m = YearMonth.parse(ym); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_MONTH", "Enter a month such as 2026-03."); }
        return computeMonth(e, m, new Bulk(c.org(), m, List.of(employeeId)));
    }

    /** Who is in right now across the workspace. HR only. */
    public Map<String, Object> dayBoard(HrContext.Ctx c, String date) {
        c.requireAdmin();
        LocalDate d;
        try { d = date == null || date.isBlank() ? LocalDate.now(ZoneOffset.UTC) : LocalDate.parse(date); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_DATE", "Enter a date."); }
        List<Map<String, Object>> rows = new ArrayList<>();
        long in = 0, absent = 0, leave = 0;
        Map<String, com.prowosma.backend.hr.model.HrAttendance> recs = new HashMap<>();
        for (com.prowosma.backend.hr.model.HrAttendance a : mongo.find(Query.query(org(c.org()).and("date").is(d.toString())), com.prowosma.backend.hr.model.HrAttendance.class)) recs.put(a.getEmployeeId(), a);
        boolean holiday = mongo.exists(Query.query(org(c.org()).and("date").is(d.toString())), HrHoliday.class);
        for (HrEmployee e : mongo.find(Query.query(org(c.org()).and("status").ne("TERMINATED").and("joinDate").lte(d.toString())).with(Sort.by("lastName")).limit(2000), HrEmployee.class)) {
            HrShift s = shiftOn(c.org(), e.getId(), d);
            if (s == null) continue;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("employeeId", e.getId()); r.put("name", (e.getFirstName() + " " + e.getLastName()).trim());
            com.prowosma.backend.hr.model.HrAttendance a = recs.get(e.getId());
            String st;
            if (a != null) { st = a.getCheckOut() == null ? "IN" : "DONE"; in++; r.put("lateMinutes", a.getLateMinutes()); }
            else if (holiday || !s.getWorkdays().contains(d.getDayOfWeek().getValue())) continue;
            else if (mongo.exists(Query.query(org(c.org()).and("employeeId").is(e.getId()).and("status").is("APPROVED").and("fromDate").lte(d.toString()).and("toDate").gte(d.toString())), HrLeaveRequest.class)) { st = "LEAVE"; leave++; }
            else { st = "NOT_IN"; absent++; }
            r.put("status", st);
            rows.add(r);
        }
        return Map.of("date", d.toString(), "rows", rows, "counts", Map.of("in", in, "notIn", absent, "onLeave", leave));
    }
}
