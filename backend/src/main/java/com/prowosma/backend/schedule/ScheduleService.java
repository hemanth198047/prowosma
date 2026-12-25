package com.prowosma.backend.schedule;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Working hours, timesheets with approval and locking, appointment booking with round-robin hosts, room and equipment reservations, and a utilization report.
 * A booking takes five-minute blocks of the host's time; the block's id is unique, so two people can never take the same minutes.
 * Not built: sending any email or reminder, syncing with an outside calendar, group appointments, recurring bookings, leave in capacity,
 * rounding rules, cost and billing rates, invoices from timesheets, suggested times and focus time.
 */
@Service
public class ScheduleService {
    public static final String MODULE = "schedule";
    private static final int UNIT = 5;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final MongoTemplate mongo;
    private final com.prowosma.backend.timeplan.WorkCalendar calendar;
    public ScheduleService(MongoTemplate mongo) { this.mongo = mongo; this.calendar = new com.prowosma.backend.timeplan.WorkCalendar(mongo); }

    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    private static String sha(String s) { try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8))); } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); } }
    private static String token(int bytes) { byte[] b = new byte[bytes]; RANDOM.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    private static LocalDate date(String s, String what) { try { return LocalDate.parse(str(s)); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_DATE", what + " must be a date like 2026-12-24."); } }
    private static LocalTime time(String s) { try { return LocalTime.parse(str(s)); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_TIME", "Times look like 09:00."); } }

    // ───────────── working hours ─────────────
    public SchHours hours(OpsContext.Ctx c, String email) {
        String e = email == null ? c.email() : email.toLowerCase(Locale.ROOT);
        SchHours h = mongo.findOne(Query.query(org(c).and("email").is(e)), SchHours.class);
        if (h == null) { h = new SchHours(); h.setId(c.org() + ":" + e); h.setOrganizationId(c.org()); h.setEmail(e); }
        return h;
    }

    @SuppressWarnings("unchecked")
    public SchHours saveHours(OpsContext.Ctx c, String email, Map<String, Object> b) {
        String who = email == null ? c.email() : email.toLowerCase(Locale.ROOT);
        if (!who.equals(c.email())) c.requireManager();
        SchHours h = hours(c, who);
        if (b.containsKey("timezone")) { try { ZoneId.of(str(b.get("timezone"))); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_TIMEZONE", "Use a time zone name such as Asia/Kolkata."); } h.setTimezone(str(b.get("timezone"))); }
        if (b.get("weekly") instanceof List<?> raw) {
            if (raw.size() > 28) throw OpsException.invalid("INVALID_HOURS", "At most 28 working windows.");
            List<SchHours.Window> out = new ArrayList<>();
            for (Object o : raw) {
                Map<String, Object> m = (Map<String, Object>) o; SchHours.Window w = new SchHours.Window();
                try { w.setDay(Integer.parseInt(str(m.get("day")))); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_HOURS", "Day is 1 (Monday) to 7 (Sunday)."); }
                if (w.getDay() < 1 || w.getDay() > 7) throw OpsException.invalid("INVALID_HOURS", "Day is 1 (Monday) to 7 (Sunday).");
                LocalTime s = time(str(m.get("start"))), e = time(str(m.get("end")));
                if (!e.isAfter(s)) throw OpsException.invalid("INVALID_HOURS", "A window must end after it starts.");
                w.setStart(s.toString()); w.setEnd(e.toString()); out.add(w);
            }
            for (int i = 0; i < out.size(); i++) for (int j = i + 1; j < out.size(); j++) { var a = out.get(i); var d = out.get(j); if (a.getDay() == d.getDay() && a.getStart().compareTo(d.getEnd()) < 0 && d.getStart().compareTo(a.getEnd()) < 0) throw OpsException.invalid("OVERLAP", "Working windows on the same day can't overlap."); }
            h.setWeekly(out);
        }
        if (b.get("daysOff") instanceof List<?> raw) {
            if (raw.size() > 400) throw OpsException.invalid("INVALID_DAYS_OFF", "At most 400 days off.");
            List<String> d = new ArrayList<>(); for (Object o : raw) d.add(date(str(o), "A day off").toString());
            h.setDaysOff(new ArrayList<>(new TreeSet<>(d)));
        }
        mongo.save(h);
        return h;
    }

    private static double weeklyHours(SchHours h) { double t = 0; for (SchHours.Window w : h.getWeekly()) t += Duration.between(LocalTime.parse(w.getStart()), LocalTime.parse(w.getEnd())).toMinutes() / 60.0; return t; }

    // ───────────── timesheets ─────────────
    private Map<String, Object> weekFigures(OpsContext.Ctx c, String email, LocalDate monday) {
        LocalDateTime from = monday.atStartOfDay(), to = monday.plusDays(7).atStartOfDay();
        var agg = Aggregation.newAggregation(Aggregation.match(org(c).and("timeLogs.loggedBy").is(email)), Aggregation.unwind("timeLogs"),
                Aggregation.match(Criteria.where("timeLogs.loggedBy").is(email).and("timeLogs.loggedAt").gte(from).lt(to)),
                Aggregation.project().and("timeLogs.minutes").as("minutes").and("timeLogs.billable").as("billable").and("timeLogs.loggedAt").as("at").and("projectId").as("projectId"));
        long total = 0, billable = 0; Map<String, Long> perDay = new LinkedHashMap<>(); Map<String, Long> perProject = new TreeMap<>();
        for (int i = 0; i < 7; i++) perDay.put(monday.plusDays(i).toString(), 0L);
        for (org.bson.Document d : mongo.aggregate(agg, "tasks", org.bson.Document.class).getMappedResults()) {
            long min = ((Number) d.get("minutes")).longValue(); total += min; if (Boolean.TRUE.equals(d.get("billable"))) billable += min;
            String day = ((Date) d.get("at")).toInstant().atZone(ZoneId.systemDefault()).toLocalDate().toString(); perDay.merge(day, min, Long::sum);
            perProject.merge(d.get("projectId") == null ? "(no project)" : String.valueOf(d.get("projectId")), min, Long::sum);
        }
        Map<String, Object> m = new LinkedHashMap<>(); m.put("weekStart", monday.toString()); m.put("totalMinutes", total); m.put("billableMinutes", billable); m.put("nonBillableMinutes", total - billable); m.put("perDay", perDay); m.put("perProject", perProject);
        return m;
    }

    private Map<String, Object> sheetView(SchSheet s) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("id", s.getId()); m.put("email", s.getEmail()); m.put("weekStart", s.getWeekStart()); m.put("status", s.getStatus()); m.put("totalMinutes", s.getTotalMinutes()); m.put("billableMinutes", s.getBillableMinutes()); m.put("decidedBy", s.getDecidedBy()); m.put("decisionNote", s.getDecisionNote()); m.put("submittedAt", s.getSubmittedAt());
        return m;
    }

    /** The week as it stands now, with the sheet's status (OPEN when nothing has been submitted). */
    public Map<String, Object> timesheet(OpsContext.Ctx c, String weekOf) {
        LocalDate monday = TimesheetGuard.weekStart(weekOf == null || weekOf.isBlank() ? LocalDate.now() : date(weekOf, "The week"));
        Map<String, Object> m = weekFigures(c, c.email(), monday);
        SchSheet s = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + c.email() + ":" + monday)), SchSheet.class);
        m.put("status", s == null ? "OPEN" : s.getStatus()); m.put("decisionNote", s == null ? null : s.getDecisionNote()); m.put("decidedBy", s == null ? null : s.getDecidedBy());
        return m;
    }

    /** Submitting freezes the week's figures. Time can't then be added or removed in that week until the sheet is rejected or reopened. */
    public Map<String, Object> submit(OpsContext.Ctx c, String weekOf) {
        LocalDate monday = TimesheetGuard.weekStart(date(weekOf, "The week"));
        if (monday.isAfter(LocalDate.now())) throw OpsException.invalid("FUTURE_WEEK", "That week hasn't started.");
        String id = c.org() + ":" + c.email() + ":" + monday;
        Map<String, Object> f = weekFigures(c, c.email(), monday);
        if ((long) f.get("totalMinutes") == 0) throw OpsException.invalid("EMPTY_WEEK", "There is no time logged that week.");
        SchSheet s = new SchSheet(); s.setId(id); s.setOrganizationId(c.org()); s.setEmail(c.email()); s.setWeekStart(monday.toString()); s.setStatus("SUBMITTED"); s.setTotalMinutes((long) f.get("totalMinutes")); s.setBillableMinutes((long) f.get("billableMinutes")); @SuppressWarnings("unchecked") Map<String, Long> pd = (Map<String, Long>) f.get("perDay"); s.setPerDay(pd); s.setSubmittedAt(Instant.now());
        SchSheet existing = mongo.findOne(Query.query(Criteria.where("_id").is(id)), SchSheet.class);
        if (existing == null) { try { mongo.insert(s); } catch (DuplicateKeyException d) { throw OpsException.conflict("ALREADY_SUBMITTED", "That week is already submitted."); } }
        else if ("REJECTED".equals(existing.getStatus())) {
            if (mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("REJECTED")), new Update().set("status", "SUBMITTED").set("totalMinutes", s.getTotalMinutes()).set("billableMinutes", s.getBillableMinutes()).set("perDay", s.getPerDay()).set("submittedAt", Instant.now()).unset("decisionNote").unset("decidedBy"), SchSheet.class) == null) throw OpsException.conflict("ALREADY_SUBMITTED", "That week is already submitted.");
            s = mongo.findOne(Query.query(Criteria.where("_id").is(id)), SchSheet.class);
        } else throw OpsException.conflict("ALREADY_SUBMITTED", "That week is already " + existing.getStatus().toLowerCase() + ".");
        return sheetView(s);
    }

    public List<Map<String, Object>> pendingSheets(OpsContext.Ctx c) {
        c.requireManager();
        List<Map<String, Object>> out = new ArrayList<>();
        for (SchSheet s : mongo.find(Query.query(org(c).and("status").is("SUBMITTED")).with(Sort.by("submittedAt")).limit(500), SchSheet.class)) out.add(sheetView(s));
        return out;
    }

    /** A manager other than the submitter decides. */
    public Map<String, Object> decide(OpsContext.Ctx c, String sheetId, boolean approve, String note) {
        c.requireManager();
        SchSheet s = mongo.findOne(Query.query(org(c).and("_id").is(sheetId)), SchSheet.class);
        if (s == null) throw OpsException.notFound("timesheet");
        if (s.getEmail().equalsIgnoreCase(c.email())) throw OpsException.forbidden("You can't approve your own timesheet.");
        String n = str(note); if (!approve && n.isEmpty()) throw OpsException.invalid("INVALID_NOTE", "Say what needs correcting."); if (n.length() > 300) throw OpsException.invalid("INVALID_NOTE", "The note is at most 300 characters.");
        SchSheet got = mongo.findAndModify(Query.query(org(c).and("_id").is(sheetId).and("status").is("SUBMITTED")), new Update().set("status", approve ? "APPROVED" : "REJECTED").set("decidedBy", c.email()).set("decisionNote", n.isEmpty() ? null : n).set("decidedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), SchSheet.class);
        if (got == null) throw OpsException.conflict("WRONG_STATE", "That timesheet isn't waiting for a decision.");
        return sheetView(got);
    }

    public Map<String, Object> lock(OpsContext.Ctx c, String sheetId) {
        c.requireManager();
        SchSheet got = mongo.findAndModify(Query.query(org(c).and("_id").is(sheetId).and("status").is("APPROVED")), new Update().set("status", "LOCKED"), FindAndModifyOptions.options().returnNew(true), SchSheet.class);
        if (got == null) throw OpsException.conflict("WRONG_STATE", "Only an approved timesheet can be locked.");
        return sheetView(got);
    }

    /** Opens a submitted, approved or locked week again so time can be corrected. Keeps who did it and why. */
    public void reopen(OpsContext.Ctx c, String sheetId, String reason) {
        c.requireManager();
        String r = str(reason); if (r.isEmpty() || r.length() > 300) throw OpsException.invalid("INVALID_REASON", "Say why, in up to 300 characters.");
        SchSheet s = mongo.findOne(Query.query(org(c).and("_id").is(sheetId)), SchSheet.class);
        if (s == null) throw OpsException.notFound("timesheet");
        mongo.updateFirst(Query.query(org(c).and("_id").is(sheetId)), new Update().set("status", "REJECTED").set("decidedBy", c.email()).set("decisionNote", "Reopened: " + r).set("decidedAt", Instant.now()), SchSheet.class);
    }

    // ───────────── utilization ─────────────
    public List<Map<String, Object>> utilization(OpsContext.Ctx c, String from, String to) {
        LocalDate a = date(from, "From"), b = date(to, "To");
        if (b.isBefore(a) || ChronoUnit.DAYS.between(a, b) > 92) throw OpsException.invalid("INVALID_RANGE", "Pick a range of up to 93 days.");
        Map<String, double[]> by = new TreeMap<>(); // capacity minutes, logged, billable
        var hol = calendar.holidays(c.org()); var leave = calendar.leave(c.org(), a, b);
        for (SchHours h : mongo.find(Query.query(org(c)), SchHours.class)) {
            if (!c.manager() && !h.getEmail().equals(c.email())) continue;
            double cap = com.prowosma.backend.timeplan.WorkCalendar.workingMinutes(h, leave.getOrDefault(h.getEmail().toLowerCase(Locale.ROOT), Map.of()), a, b, hol, null);
            by.put(h.getEmail(), new double[]{cap, 0, 0});
        }
        var agg = Aggregation.newAggregation(Aggregation.match(org(c)), Aggregation.unwind("timeLogs"), Aggregation.match(Criteria.where("timeLogs.loggedAt").gte(a.atStartOfDay()).lt(b.plusDays(1).atStartOfDay())),
                Aggregation.project().and("timeLogs.minutes").as("minutes").and("timeLogs.billable").as("billable").and("timeLogs.loggedBy").as("who"));
        for (org.bson.Document d : mongo.aggregate(agg, "tasks", org.bson.Document.class).getMappedResults()) {
            String who = d.get("who") == null ? "" : String.valueOf(d.get("who")).toLowerCase(Locale.ROOT);
            if (who.isEmpty() || (!c.manager() && !who.equals(c.email()))) continue;
            double[] r = by.computeIfAbsent(who, k -> new double[]{0, 0, 0}); long min = ((Number) d.get("minutes")).longValue(); r[1] += min; if (Boolean.TRUE.equals(d.get("billable"))) r[2] += min;
        }
        List<Map<String, Object>> out = new ArrayList<>();
        by.forEach((k, r) -> { Map<String, Object> m = new LinkedHashMap<>(); m.put("email", k); m.put("capacityMinutes", Math.round(r[0])); m.put("loggedMinutes", Math.round(r[1])); m.put("billableMinutes", Math.round(r[2])); m.put("utilizationPercent", r[0] > 0 ? Math.round(r[1] * 1000 / r[0]) / 10.0 : null); out.add(m); });
        return out;
    }

    // ───────────── appointment types ─────────────
    private Map<String, Object> typeView(SchType t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId()); m.put("publicId", t.getPublicId()); m.put("path", "/book/" + t.getPublicId()); m.put("name", t.getName()); m.put("description", t.getDescription()); m.put("durationMin", t.getDurationMin()); m.put("bufferMin", t.getBufferMin()); m.put("minNoticeHours", t.getMinNoticeHours()); m.put("maxDaysAhead", t.getMaxDaysAhead()); m.put("hosts", t.getHosts()); m.put("active", t.isActive());
        return m;
    }

    public List<Map<String, Object>> types(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (SchType t : mongo.find(Query.query(org(c)).with(Sort.by("name")), SchType.class)) out.add(typeView(t));
        return out;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> saveType(OpsContext.Ctx c, String id, Map<String, Object> b) {
        SchType t;
        if (id == null) { t = new SchType(); t.setId(UUID.randomUUID().toString()); t.setOrganizationId(c.org()); t.setPublicId(token(9)); t.setCreatedBy(c.email()); t.getHosts().add(c.email()); }
        else { t = mongo.findOne(Query.query(org(c).and("_id").is(id)), SchType.class); if (t == null) throw OpsException.notFound("appointment type"); }
        if (!c.manager() && !c.email().equalsIgnoreCase(t.getCreatedBy())) throw OpsException.forbidden("Only the person who made this, or a workspace admin, can change it.");
        String name = str(b.get("name")); if (name.isEmpty() || name.length() > 100) throw OpsException.invalid("INVALID_NAME", "Give it a name of up to 100 characters."); t.setName(name);
        if (b.containsKey("description")) { String d = str(b.get("description")); if (d.length() > 500) throw OpsException.invalid("INVALID_DESCRIPTION", "At most 500 characters."); t.setDescription(d.isEmpty() ? null : d); }
        t.setDurationMin(units(b.get("durationMin"), t.getDurationMin(), 5, 480, "Length")); t.setBufferMin(units(b.get("bufferMin"), t.getBufferMin(), 0, 120, "Buffer"));
        t.setMinNoticeHours(num(b.get("minNoticeHours"), t.getMinNoticeHours(), 0, 720, "Notice")); t.setMaxDaysAhead(num(b.get("maxDaysAhead"), t.getMaxDaysAhead(), 1, 90, "Days ahead"));
        if (b.get("hosts") instanceof List<?> raw) {
            if (raw.isEmpty() || raw.size() > 20) throw OpsException.invalid("INVALID_HOSTS", "Give 1 to 20 hosts.");
            List<String> hs = new ArrayList<>(); for (Object o : raw) { String e = str(o).toLowerCase(Locale.ROOT); if (!e.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw OpsException.invalid("INVALID_HOSTS", "Hosts are email addresses."); if (!hs.contains(e)) hs.add(e); }
            t.setHosts(hs);
        }
        if (b.get("active") instanceof Boolean a) t.setActive(a);
        mongo.save(t);
        return typeView(t);
    }

    private static int units(Object v, int dflt, int min, int max, String what) { int n = num(v, dflt, min, max, what); if (n % UNIT != 0) throw OpsException.invalid("INVALID_" + what.toUpperCase(Locale.ROOT).replace(' ', '_'), what + " is in steps of 5 minutes."); return n; }
    private static int num(Object v, int dflt, int min, int max, String what) {
        if (v == null || str(v).isEmpty()) return dflt;
        int n; try { n = (int) Math.round(Double.parseDouble(str(v))); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_NUMBER", what + " must be a number."); }
        if (n < min || n > max) throw OpsException.invalid("INVALID_NUMBER", what + " is " + min + " to " + max + "."); return n;
    }

    // ───────────── availability and booking ─────────────
    private static List<String> unitIds(String subject, Instant start, Instant end) {
        List<String> ids = new ArrayList<>(); long u = UNIT * 60L;
        for (long t = start.getEpochSecond() / u * u; t < end.getEpochSecond(); t += u) ids.add(subject + "@" + t);
        return ids;
    }

    private Set<String> taken(String org, String subject, Instant from, Instant to) {
        Set<String> out = new HashSet<>();
        String prefix = org + ":" + subject + "@";
        for (SchLock l : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("_id").gte(prefix + (from.getEpochSecond() - 86400)).lt(prefix + (to.getEpochSecond() + 86400 * 2))), SchLock.class)) out.add(l.getId());
        return out;
    }

    /** Free start times for one host. Times are given in the host's working hours and returned as exact instants. */
    private List<Instant> hostSlots(SchType t, String host, LocalDate from, LocalDate to) {
        SchHours h = mongo.findOne(Query.query(Criteria.where("organizationId").is(t.getOrganizationId()).and("email").is(host)), SchHours.class);
        if (h == null || h.getWeekly().isEmpty()) return List.of();
        ZoneId zone = ZoneId.of(h.getTimezone()); Instant earliest = Instant.now().plus(t.getMinNoticeHours(), ChronoUnit.HOURS), latest = Instant.now().plus(t.getMaxDaysAhead(), ChronoUnit.DAYS);
        var hol = calendar.holidays(t.getOrganizationId()); var leave = calendar.leave(t.getOrganizationId(), from, to).getOrDefault(host.toLowerCase(Locale.ROOT), Map.of());
        Set<String> busy = taken(t.getOrganizationId(), host, from.atStartOfDay(zone).toInstant(), to.plusDays(1).atStartOfDay(zone).toInstant());
        List<Instant> out = new ArrayList<>(); int step = Math.min(t.getDurationMin(), 30);
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (com.prowosma.backend.timeplan.WorkCalendar.awayAllDay(h, leave, d, hol)) continue;
            for (SchHours.Window w : h.getWeekly()) {
                if (w.getDay() != d.getDayOfWeek().getValue()) continue;
                ZonedDateTime s = d.atTime(LocalTime.parse(w.getStart())).atZone(zone), e = d.atTime(LocalTime.parse(w.getEnd())).atZone(zone);
                for (ZonedDateTime x = s; !x.plusMinutes(t.getDurationMin()).isAfter(e); x = x.plusMinutes(step)) {
                    Instant st = x.toInstant();
                    if (st.isBefore(earliest) || st.isAfter(latest)) continue;
                    boolean free = true;
                    for (String id : unitIds(t.getOrganizationId() + ":" + host, st, st.plus(t.getDurationMin() + t.getBufferMin(), ChronoUnit.MINUTES))) if (busy.contains(id)) { free = false; break; }
                    if (free) out.add(st);
                }
            }
        }
        return out;
    }

    private SchType publicType(String publicId) {
        SchType t = publicId == null ? null : mongo.findOne(Query.query(Criteria.where("publicId").is(publicId).and("active").is(true)), SchType.class);
        if (t == null) throw new OpsException(org.springframework.http.HttpStatus.NOT_FOUND, "NOT_FOUND", "This booking page isn't available.");
        com.prowosma.backend.config.TenantGate.require(t.getOrganizationId());
        return t;
    }

    public Map<String, Object> publicPage(String publicId) {
        SchType t = publicType(publicId);
        return Map.of("name", t.getName(), "description", t.getDescription() == null ? "" : t.getDescription(), "durationMin", t.getDurationMin(), "maxDaysAhead", t.getMaxDaysAhead());
    }

    /** Every start time (as UTC instants) at which at least one host is free. */
    public List<String> publicSlots(String publicId, String from, String to) {
        SchType t = publicType(publicId);
        LocalDate a = from == null ? LocalDate.now() : date(from, "From"), b = to == null ? a.plusDays(7) : date(to, "To");
        if (b.isBefore(a) || ChronoUnit.DAYS.between(a, b) > 31) throw OpsException.invalid("INVALID_RANGE", "Ask for up to 31 days at a time.");
        TreeSet<Instant> all = new TreeSet<>();
        for (String host : t.getHosts()) all.addAll(hostSlots(t, host, a.minusDays(1), b.plusDays(1)));
        List<String> out = new ArrayList<>(); Instant lo = a.atStartOfDay(ZoneOffset.UTC).toInstant().minus(14, ChronoUnit.HOURS), hi = b.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().plus(14, ChronoUnit.HOURS);
        for (Instant i : all) if (!i.isBefore(lo) && i.isBefore(hi)) out.add(i.toString());
        return out;
    }

    private long upcoming(String org, String host) { return mongo.count(Query.query(Criteria.where("organizationId").is(org).and("subject").is(host).and("kind").is("APPOINTMENT").and("status").is("CONFIRMED").and("start").gte(Instant.now())), SchBooking.class); }

    /** Takes the five-minute blocks one by one. If any is already taken, the ones taken so far are given back and nothing is booked. */
    private boolean claim(SchBooking bk, Instant blockEnd) {
        List<String> done = new ArrayList<>();
        for (String id : unitIds(bk.getOrganizationId() + ":" + bk.getSubject(), bk.getStart(), blockEnd)) {
            SchLock l = new SchLock(); l.setId(id); l.setOrganizationId(bk.getOrganizationId()); l.setBookingId(bk.getId());
            try { mongo.insert(l); done.add(id); } catch (DuplicateKeyException taken) { mongo.remove(Query.query(Criteria.where("_id").in(done).and("bookingId").is(bk.getId())), SchLock.class); return false; }
        }
        return true;
    }

    private Map<String, Object> bookingView(SchBooking b) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("id", b.getId()); m.put("kind", b.getKind()); m.put("subject", b.getSubject()); m.put("typeId", b.getTypeId()); m.put("start", b.getStart()); m.put("end", b.getEnd()); m.put("status", b.getStatus()); m.put("inviteeName", b.getInviteeName()); m.put("inviteeEmail", b.getInviteeEmail()); m.put("note", b.getNote()); m.put("reservedBy", b.getReservedBy());
        return m;
    }

    /** Books a start time the public page offered. Nothing is emailed: the confirmation page shows the time and a private cancel link. */
    public Map<String, Object> publicBook(String publicId, String startIso, String name, String email, String note) { return publicBook(publicId, startIso, name, email, note, 1); }

    /** As above, repeating every week for up to 12 weeks (same host, same time of day in UTC). All weeks are booked or none: if any week is taken, nothing is kept. One private link cancels the whole series. */
    public Map<String, Object> publicBook(String publicId, String startIso, String name, String email, String note, int repeatWeeks) {
        if (repeatWeeks < 1 || repeatWeeks > 12) throw OpsException.invalid("INVALID_REPEAT", "A booking can repeat for 1 to 12 weeks.");
        SchType t = publicType(publicId);
        Instant start; try { start = Instant.parse(str(startIso)); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_TIME", "Choose one of the times offered."); }
        String n = str(name), em = str(email).toLowerCase(Locale.ROOT), nt = str(note);
        if (n.isEmpty() || n.length() > 100) throw OpsException.invalid("INVALID_NAME", "Enter your name."); if (!em.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") || em.length() > 254) throw OpsException.invalid("INVALID_EMAIL", "Enter a valid email."); if (nt.length() > 500) throw OpsException.invalid("INVALID_NOTE", "The note is at most 500 characters.");
        if (mongo.count(Query.query(Criteria.where("organizationId").is(t.getOrganizationId()).and("typeId").is(t.getId()).and("inviteeEmail").is(em).and("status").is("CONFIRMED").and("start").gte(Instant.now())), SchBooking.class) + repeatWeeks - 1 >= (repeatWeeks > 1 ? 24 : 3)) throw OpsException.conflict("TOO_MANY", repeatWeeks > 1 ? "That would be more than 24 upcoming bookings for this." : "You already have 3 upcoming bookings for this.");
        LocalDate day = start.atZone(ZoneOffset.UTC).toLocalDate();
        List<String> candidates = new ArrayList<>();
        for (String host : t.getHosts()) if (hostSlots(t, host, day.minusDays(1), day.plusDays(1)).contains(start)) candidates.add(host);
        candidates.sort(Comparator.comparingLong(h -> upcoming(t.getOrganizationId(), h)));
        String tok = token(24);
        if (start.plus(7L * (repeatWeeks - 1), ChronoUnit.DAYS).isAfter(Instant.now().plus(t.getMaxDaysAhead(), ChronoUnit.DAYS))) throw OpsException.conflict("OUTSIDE_WINDOW", "This page only takes bookings up to " + t.getMaxDaysAhead() + " days ahead, so it can't repeat that many weeks. Choose fewer weeks.");
        String series = UUID.randomUUID().toString();
        for (String host : candidates) {
            List<SchBooking> made = new ArrayList<>(); boolean ok = true;
            for (int w = 0; w < repeatWeeks && ok; w++) {
                Instant at = start.plus(7L * w, ChronoUnit.DAYS);
                if (w > 0) {
                    LocalDate d = at.atZone(ZoneOffset.UTC).toLocalDate(); if (!hostSlots(t, host, d.minusDays(1), d.plusDays(1)).contains(at)) { ok = false; break; } }
                SchBooking b = new SchBooking(); b.setId(UUID.randomUUID().toString()); b.setOrganizationId(t.getOrganizationId()); b.setKind("APPOINTMENT"); b.setSubject(host); b.setTypeId(t.getId());
                b.setStart(at); b.setEnd(at.plus(t.getDurationMin(), ChronoUnit.MINUTES)); b.setInviteeName(n); b.setInviteeEmail(em); b.setNote(nt.isEmpty() ? null : nt); b.setCancelTokenHash(sha(tok)); b.setCreatedAt(Instant.now());
                if (repeatWeeks > 1) b.setSeriesId(series);
                if (!claim(b, b.getEnd().plus(t.getBufferMin(), ChronoUnit.MINUTES))) { ok = false; break; }
                try { mongo.insert(b); } catch (RuntimeException e) { mongo.remove(Query.query(Criteria.where("bookingId").is(b.getId())), SchLock.class); for (SchBooking m : made) undo(m); throw e; }
                made.add(b);
            }
            if (!ok) { for (SchBooking m : made) undo(m); continue; }
            SchBooking b = made.get(0);
            Map<String, Object> out = new LinkedHashMap<>(); out.put("start", b.getStart()); out.put("end", b.getEnd()); out.put("name", t.getName()); out.put("cancelPath", "/booking/cancel/" + tok); out.put("cancelToken", tok);
            out.put("occurrences", made.stream().map(SchBooking::getStart).toList());
            return out;
        }
        throw OpsException.conflict("SLOT_TAKEN", "That time is no longer available. Please choose another.");
    }

    public Map<String, Object> publicBookingInfo(String cancelToken) {
        List<SchBooking> all = mongo.find(Query.query(Criteria.where("cancelTokenHash").is(sha(str(cancelToken)))).with(Sort.by("start")), SchBooking.class);
        if (all.isEmpty()) throw new OpsException(org.springframework.http.HttpStatus.NOT_FOUND, "NOT_FOUND", "This booking isn't available.");
        SchBooking b = all.get(0);
        com.prowosma.backend.config.TenantGate.require(b.getOrganizationId());
        SchType t = mongo.findOne(Query.query(Criteria.where("_id").is(b.getTypeId())), SchType.class);
        List<Map<String, Object>> occ = new ArrayList<>(); for (SchBooking x : all) occ.add(Map.of("start", x.getStart(), "status", x.getStatus()));
        String status = all.stream().anyMatch(x -> "CONFIRMED".equals(x.getStatus())) ? "CONFIRMED" : "CANCELLED";
        return Map.of("name", t == null ? "Appointment" : t.getName(), "start", b.getStart(), "end", b.getEnd(), "status", status, "publicId", t == null ? "" : t.getPublicId(), "occurrences", occ);
    }

    public void publicCancel(String cancelToken, String reason) {
        List<SchBooking> all = mongo.find(Query.query(Criteria.where("cancelTokenHash").is(sha(str(cancelToken)))), SchBooking.class);
        if (all.isEmpty()) throw new OpsException(org.springframework.http.HttpStatus.NOT_FOUND, "NOT_FOUND", "This booking isn't available.");
        com.prowosma.backend.config.TenantGate.require(all.get(0).getOrganizationId());
        for (SchBooking b : all) if (!b.getEnd().isBefore(Instant.now())) cancelBooking(b, b.getInviteeEmail(), str(reason));
    }

    private void undo(SchBooking b) { mongo.remove(Query.query(Criteria.where("_id").is(b.getId())), SchBooking.class); mongo.remove(Query.query(Criteria.where("bookingId").is(b.getId())), SchLock.class); }

    private void cancelBooking(SchBooking b, String by, String reason) {
        if (mongo.findAndModify(Query.query(Criteria.where("_id").is(b.getId()).and("status").is("CONFIRMED")), new Update().set("status", "CANCELLED").set("cancelledBy", by).set("cancelReason", reason.isEmpty() ? null : reason.substring(0, Math.min(300, reason.length()))), SchBooking.class) == null) throw OpsException.conflict("ALREADY_CANCELLED", "That booking is already cancelled.");
        mongo.remove(Query.query(Criteria.where("bookingId").is(b.getId())), SchLock.class);
    }

    /** A person's own upcoming appointments as a host, and their room and equipment reservations. */
    public List<Map<String, Object>> myBookings(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        Criteria cr = org(c).and("status").is("CONFIRMED").and("end").gte(Instant.now()).orOperator(Criteria.where("subject").is(c.email()), Criteria.where("reservedBy").is(c.email()));
        for (SchBooking b : mongo.find(Query.query(cr).with(Sort.by("start")).limit(500), SchBooking.class)) out.add(bookingView(b));
        return out;
    }

    public void cancelMine(OpsContext.Ctx c, String id, String reason) {
        SchBooking b = mongo.findOne(Query.query(org(c).and("_id").is(id)), SchBooking.class);
        if (b == null) throw OpsException.notFound("booking");
        if (!c.manager() && !c.email().equalsIgnoreCase(b.getSubject()) && !c.email().equalsIgnoreCase(b.getReservedBy())) throw OpsException.notFound("booking");
        cancelBooking(b, c.email(), str(reason));
    }

    // ───────────── rooms and equipment ─────────────
    public List<Map<String, Object>> resources(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (SchResource r : mongo.find(Query.query(org(c)).with(Sort.by("name")), SchResource.class)) out.add(Map.of("id", r.getId(), "name", r.getName(), "kind", r.getKind(), "capacity", r.getCapacity() == null ? 0 : r.getCapacity(), "active", r.isActive()));
        return out;
    }

    public Map<String, Object> saveResource(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        SchResource r = id == null ? new SchResource() : mongo.findOne(Query.query(org(c).and("_id").is(id)), SchResource.class);
        if (r == null) throw OpsException.notFound("resource");
        if (id == null) { r.setId(UUID.randomUUID().toString()); r.setOrganizationId(c.org()); }
        String n = str(b.get("name")); if (n.isEmpty() || n.length() > 100) throw OpsException.invalid("INVALID_NAME", "Give it a name of up to 100 characters.");
        if (mongo.exists(Query.query(org(c).and("name").regex("^" + java.util.regex.Pattern.quote(n) + "$", "i").and("_id").ne(r.getId())), SchResource.class)) throw OpsException.conflict("NAME_EXISTS", "A room or item with that name exists.");
        r.setName(n); String k = str(b.get("kind")).toUpperCase(Locale.ROOT); if (!k.isEmpty()) { if (!Set.of("ROOM", "EQUIPMENT").contains(k)) throw OpsException.invalid("INVALID_KIND", "ROOM or EQUIPMENT."); r.setKind(k); }
        if (b.containsKey("capacity")) r.setCapacity(b.get("capacity") == null || str(b.get("capacity")).isEmpty() ? null : num(b.get("capacity"), 0, 1, 10000, "Capacity"));
        if (b.get("active") instanceof Boolean a) r.setActive(a);
        mongo.save(r);
        return Map.of("id", r.getId(), "name", r.getName(), "kind", r.getKind(), "active", r.isActive());
    }

    public Map<String, Object> reserve(OpsContext.Ctx c, String resourceId, String startIso, String endIso, String purpose) {
        SchResource r = mongo.findOne(Query.query(org(c).and("_id").is(resourceId).and("active").is(true)), SchResource.class);
        if (r == null) throw OpsException.notFound("room or item");
        Instant s, e; try { s = Instant.parse(str(startIso)); e = Instant.parse(str(endIso)); } catch (RuntimeException x) { throw OpsException.invalid("INVALID_TIME", "Use ISO times."); }
        long mins = Duration.between(s, e).toMinutes();
        if (mins < UNIT || mins > 720 || mins % UNIT != 0 || s.getEpochSecond() % (UNIT * 60L) != 0) throw OpsException.invalid("INVALID_TIME", "Reserve 5 minutes to 12 hours, starting on a five-minute mark.");
        if (s.isBefore(Instant.now().minus(5, ChronoUnit.MINUTES)) || s.isAfter(Instant.now().plus(365, ChronoUnit.DAYS))) throw OpsException.invalid("INVALID_TIME", "Pick a time within the next year.");
        String p = str(purpose); if (p.length() > 200) throw OpsException.invalid("INVALID_PURPOSE", "The purpose is at most 200 characters.");
        SchBooking b = new SchBooking(); b.setId(UUID.randomUUID().toString()); b.setOrganizationId(c.org()); b.setKind("RESERVATION"); b.setSubject(r.getId()); b.setStart(s); b.setEnd(e); b.setReservedBy(c.email()); b.setNote(p.isEmpty() ? null : p); b.setCreatedAt(Instant.now());
        if (!claim(b, e)) throw OpsException.conflict("SLOT_TAKEN", r.getName() + " is already reserved at that time.");
        try { mongo.insert(b); } catch (RuntimeException x) { mongo.remove(Query.query(Criteria.where("bookingId").is(b.getId())), SchLock.class); throw x; }
        return bookingView(b);
    }

    public List<Map<String, Object>> reservations(OpsContext.Ctx c, String resourceId, String from, String to) {
        LocalDate a = date(from, "From"), b = date(to, "To");
        if (b.isBefore(a) || ChronoUnit.DAYS.between(a, b) > 62) throw OpsException.invalid("INVALID_RANGE", "Pick up to 62 days.");
        List<Map<String, Object>> out = new ArrayList<>();
        for (SchBooking x : mongo.find(Query.query(org(c).and("subject").is(resourceId).and("kind").is("RESERVATION").and("status").is("CONFIRMED").and("start").lt(b.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()).and("end").gt(a.atStartOfDay(ZoneOffset.UTC).toInstant())).with(Sort.by("start")), SchBooking.class)) out.add(bookingView(x));
        return out;
    }

    // ───────────── calendar file ─────────────
    private static String ics(String s) { return s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r", "").replace("\n", "\\n"); }

    /** A calendar file of the person's upcoming appointments and reservations, to import into any calendar app. */
    public String icsFor(OpsContext.Ctx c) {
        DateTimeFormatter f = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
        StringBuilder sb = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Prowosma//Schedule//EN\r\nCALSCALE:GREGORIAN\r\n");
        for (Map<String, Object> b : myBookings(c)) {
            String title = "APPOINTMENT".equals(b.get("kind")) ? "Appointment" + (b.get("inviteeName") == null ? "" : " with " + b.get("inviteeName")) : "Reservation";
            sb.append("BEGIN:VEVENT\r\nUID:").append(b.get("id")).append("@prowosma\r\nDTSTAMP:").append(f.format(Instant.now())).append("\r\nDTSTART:").append(f.format((Instant) b.get("start"))).append("\r\nDTEND:").append(f.format((Instant) b.get("end"))).append("\r\nSUMMARY:").append(ics(title)).append("\r\n");
            if (b.get("note") != null) sb.append("DESCRIPTION:").append(ics(String.valueOf(b.get("note")))).append("\r\n");
            sb.append("END:VEVENT\r\n");
        }
        return sb.append("END:VCALENDAR\r\n").toString();
    }
}
