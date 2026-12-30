package com.prowosma.backend.timeplan;

import com.prowosma.backend.model.Task;
import com.prowosma.backend.model.TimeLog;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.repository.ProjectRepository;
import com.prowosma.backend.repository.TaskRepository;
import com.prowosma.backend.schedule.SchHours;
import com.prowosma.backend.schedule.TimesheetGuard;
import com.prowosma.backend.service.TaskService;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Part 24 beyond the weekly timesheet: rounding and overtime policy, billing and cost rates, project costing and budgets,
 * planned allocations, capacity forecast (counting days off and approved leave), workload balancing suggestions, time corrections,
 * and personal focus sessions. Everything is scoped to the caller's workspace. Money is BigDecimal.
 * Rates, costing and budgets are manager-only: they show what people cost.
 */
@Service
public class TimePlanService {
    private final MongoTemplate mongo;
    private final ProjectRepository projects;
    private final TaskRepository tasks;
    private final TaskService taskService;
    private final TimesheetGuard guard;

    public TimePlanService(MongoTemplate mongo, ProjectRepository projects, TaskRepository tasks, TaskService taskService, TimesheetGuard guard) {
        this.mongo = mongo; this.calendar = new WorkCalendar(mongo); this.projects = projects; this.tasks = tasks; this.taskService = taskService; this.guard = guard;
    }

    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    private static LocalDate date(Object s, String what) { try { return LocalDate.parse(str(s)); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_DATE", what + " must be a date like 2026-03-30."); } }
    private static BigDecimal money(Object v, String what) {
        try { BigDecimal b = new BigDecimal(str(v).isEmpty() ? "0" : str(v)); if (b.signum() < 0 || b.compareTo(new BigDecimal("10000000")) > 0) throw new NumberFormatException(); return b.setScale(2, RoundingMode.HALF_UP); }
        catch (NumberFormatException e) { throw OpsException.invalid("INVALID_AMOUNT", what + " must be a number of 0 or more."); }
    }
    private static int whole(Object v, String what, int min, int max) {
        try { int n = new BigDecimal(str(v).isEmpty() ? "0" : str(v)).intValueExact(); if (n < min || n > max) throw new ArithmeticException(); return n; }
        catch (RuntimeException e) { throw OpsException.invalid("INVALID_NUMBER", what + " must be a whole number from " + min + " to " + max + "."); }
    }

    // ───────────── policy ─────────────
    public TimePolicy policy(String org) {
        TimePolicy p = mongo.findOne(Query.query(Criteria.where("_id").is(org)), TimePolicy.class);
        if (p == null) { p = new TimePolicy(); p.setId(org); p.setOrganizationId(org); }
        return p;
    }

    public TimePolicy savePolicy(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        TimePolicy p = policy(c.org());
        String mode = str(b.getOrDefault("roundingMode", p.getRoundingMode())).toUpperCase(Locale.ROOT);
        if (!TimeRounding.MODES.contains(mode)) throw OpsException.invalid("INVALID_MODE", "Rounding must be NONE, UP, DOWN or NEAREST.");
        int inc = whole(b.getOrDefault("incrementMin", p.getIncrementMin()), "The rounding step", 1, 60);
        if (!TimeRounding.INCREMENTS.contains(inc)) throw OpsException.invalid("INVALID_STEP", "The rounding step must be 1, 5, 6, 10, 15, 30 or 60 minutes.");
        p.setRoundingMode(mode); p.setIncrementMin(inc);
        p.setMinimumMin(whole(b.getOrDefault("minimumMin", p.getMinimumMin()), "The minimum", 0, 480));
        p.setDailyOvertimeMin(whole(b.getOrDefault("dailyOvertimeMin", p.getDailyOvertimeMin()), "Daily overtime", 0, 1440));
        p.setWeeklyOvertimeMin(whole(b.getOrDefault("weeklyOvertimeMin", p.getWeeklyOvertimeMin()), "Weekly overtime", 0, 10080));
        p.setUpdatedBy(c.email());
        mongo.save(p);
        return p;
    }

    public int billed(TimePolicy p, int minutes) { return TimeRounding.apply(minutes, p.getRoundingMode(), p.getIncrementMin(), p.getMinimumMin()); }

    // ───────────── rates ─────────────
    public Map<String, TimeRate> rates(String org) {
        Map<String, TimeRate> m = new HashMap<>();
        for (TimeRate r : mongo.find(Query.query(Criteria.where("organizationId").is(org)), TimeRate.class)) m.put(r.getEmail(), r);
        return m;
    }

    public List<TimeRate> listRates(OpsContext.Ctx c) { c.requireManager(); List<TimeRate> l = new ArrayList<>(rates(c.org()).values()); l.sort(Comparator.comparing(TimeRate::getEmail)); return l; }

    public TimeRate saveRate(OpsContext.Ctx c, String email, Map<String, Object> b) {
        c.requireManager();
        String e = str(email).toLowerCase(Locale.ROOT);
        if (!e.matches("^[^@\\s]+@[^@\\s]+$")) throw OpsException.invalid("INVALID_EMAIL", "Enter the person's email address.");
        boolean member = mongo.exists(Query.query(Criteria.where("organizationId").is(c.org()).and("email").regex("^" + java.util.regex.Pattern.quote(e) + "$", "i")), "team_members")
                || mongo.exists(Query.query(Criteria.where("ownerEmail").regex("^" + java.util.regex.Pattern.quote(e) + "$", "i").and("_id").is(c.org())), "workspaces");
        if (!member) throw OpsException.invalid("NOT_A_MEMBER", "That person isn't a member of this workspace.");
        TimeRate r = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + e)), TimeRate.class);
        if (r == null) { r = new TimeRate(); r.setId(c.org() + ":" + e); r.setOrganizationId(c.org()); r.setEmail(e); }
        if (b.containsKey("billingRate")) r.setBillingRate(money(b.get("billingRate"), "The billing rate"));
        if (b.containsKey("costRate")) r.setCostRate(money(b.get("costRate"), "The cost rate"));
        r.setUpdatedBy(c.email());
        mongo.save(r);
        return r;
    }

    /** The hourly billing rate for one entry: the rate typed on the entry, else the person's billing rate, else zero (unrated). */
    public static BigDecimal rateFor(double entryRate, String who, Map<String, TimeRate> rates) {
        if (entryRate > 0) return BigDecimal.valueOf(entryRate).setScale(2, RoundingMode.HALF_UP);
        TimeRate r = who == null ? null : rates.get(who.toLowerCase(Locale.ROOT));
        return r == null ? BigDecimal.ZERO : r.getBillingRate();
    }

    public static BigDecimal amount(BigDecimal hourly, int minutes) { return hourly.multiply(BigDecimal.valueOf(minutes)).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP); }

    // ───────────── time entries ─────────────
    private List<Document> logs(OpsContext.Ctx c, String projectId, LocalDateTime from, LocalDateTime to) {
        Criteria top = org(c); if (projectId != null) top = top.and("projectId").is(projectId);
        Criteria inner = Criteria.where("timeLogs.loggedAt").gte(from).lt(to);
        var agg = Aggregation.newAggregation(Aggregation.match(top), Aggregation.unwind("timeLogs"), Aggregation.match(inner),
                Aggregation.project().and("timeLogs.minutes").as("minutes").and("timeLogs.billable").as("billable").and("timeLogs.loggedBy").as("who")
                        .and("timeLogs.loggedAt").as("at").and("timeLogs.hourlyRate").as("rate").and("timeLogs.invoiceId").as("invoiceId").and("projectId").as("projectId"));
        return mongo.aggregate(agg, "tasks", Document.class).getMappedResults();
    }
    private static String who(Document d) { return d.get("who") == null ? "" : String.valueOf(d.get("who")).toLowerCase(Locale.ROOT); }
    private static int mins(Document d) { return d.get("minutes") == null ? 0 : ((Number) d.get("minutes")).intValue(); }
    private static LocalDate day(Document d) { return ((Date) d.get("at")).toInstant().atZone(ZoneId.systemDefault()).toLocalDate(); }

    /** Who can see whose time: managers see everyone; everyone else sees only their own. */
    private String onlyPerson(OpsContext.Ctx c, String email) {
        String e = str(email).toLowerCase(Locale.ROOT);
        if (c.manager()) return e.isEmpty() ? null : e;
        if (!e.isEmpty() && !e.equals(c.email())) throw OpsException.forbidden("You can only see your own time.");
        return c.email();
    }

    /** Days of one month with the person's minutes (billable and total), for the monthly entries view. */
    public Map<String, Object> month(OpsContext.Ctx c, String month, String email) {
        YearMonth ym; try { ym = YearMonth.parse(str(month)); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_MONTH", "The month must look like 2026-03."); }
        String who = onlyPerson(c, email);
        TimePolicy p = policy(c.org());
        Map<String, long[]> perDay = new TreeMap<>(); for (int i = 1; i <= ym.lengthOfMonth(); i++) perDay.put(ym.atDay(i).toString(), new long[]{0, 0});
        long total = 0, bill = 0, billRounded = 0, unassignedMin = 0;
        for (Document d : logs(c, null, ym.atDay(1).atStartOfDay(), ym.plusMonths(1).atDay(1).atStartOfDay())) {
            if (who(d).isEmpty()) { unassignedMin += mins(d); continue; }   // old time with no person is reported apart, never in a month total
            if (who != null && !who.equals(who(d))) continue;
            int m = mins(d); long[] r = perDay.get(day(d).toString()); r[0] += m; total += m;
            if (Boolean.TRUE.equals(d.get("billable"))) { r[1] += m; bill += m; billRounded += billed(p, m); }
        }
        List<Map<String, Object>> days = new ArrayList<>();
        perDay.forEach((k, v) -> days.add(Map.of("date", k, "minutes", v[0], "billableMinutes", v[1])));
        return Map.of("month", ym.toString(), "person", who == null ? "everyone" : who, "totalMinutes", total, "billableMinutes", bill, "billableMinutesAfterRounding", billRounded, "unassignedHistoricalMinutes", unassignedMin, "days", days);
    }

    /** The time entries behind the totals, so they can be checked and corrected. People see their own; managers can pick anyone. */
    public List<Map<String, Object>> entries(OpsContext.Ctx c, String from, String to, String email) {
        LocalDate a = date(from, "From"), b = date(to, "To");
        if (b.isBefore(a) || ChronoUnit.DAYS.between(a, b) > 92) throw OpsException.invalid("INVALID_RANGE", "Pick a range of up to 93 days.");
        String who = onlyPerson(c, email);
        Criteria top = org(c).and("timeLogs").elemMatch(Criteria.where("loggedAt").gte(a.atStartOfDay()).lt(b.plusDays(1).atStartOfDay()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Task t : mongo.find(Query.query(top).limit(2000), Task.class)) {
            if (t.getTimeLogs() == null) continue;
            for (TimeLog l : t.getTimeLogs()) {
                if (l.getLoggedAt() == null || l.getLoggedAt().isBefore(a.atStartOfDay()) || !l.getLoggedAt().isBefore(b.plusDays(1).atStartOfDay())) continue;
                if (who != null && !who.equalsIgnoreCase(l.getLoggedBy())) continue;
                Map<String, Object> m = new LinkedHashMap<>(); m.put("taskId", t.getId()); m.put("taskTitle", t.getTitle()); m.put("projectId", t.getProjectId()); m.put("logId", l.getId()); m.put("loggedBy", l.getLoggedBy());
                m.put("minutes", l.getMinutes()); m.put("billable", l.isBillable()); m.put("description", l.getDescription()); m.put("loggedAt", l.getLoggedAt().toString()); m.put("invoiced", l.getInvoiceId() != null); m.put("corrected", l.getCorrectedBy() != null); m.put("correctionReason", l.getCorrectionReason());
                out.add(m);
            }
        }
        out.sort(Comparator.comparing((Map<String, Object> m) -> (String) m.get("loggedAt")).reversed());
        return out.size() > 500 ? out.subList(0, 500) : out;
    }

    /** Overtime for one week against the workspace policy. Daily and weekly rules are both applied; the larger figure counts, never the sum. */
    public Map<String, Object> overtime(OpsContext.Ctx c, String weekOf) {
        TimePolicy p = policy(c.org());
        LocalDate monday = TimesheetGuard.weekStart(str(weekOf).isEmpty() ? LocalDate.now() : date(weekOf, "The week"));
        Map<String, Map<LocalDate, Long>> by = new TreeMap<>();
        for (Document d : logs(c, null, monday.atStartOfDay(), monday.plusDays(7).atStartOfDay())) {
            String w = who(d); if (w.isEmpty() || (!c.manager() && !w.equals(c.email()))) continue;
            by.computeIfAbsent(w, k -> new TreeMap<>()).merge(day(d), (long) mins(d), Long::sum);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        by.forEach((w, days) -> {
            long total = days.values().stream().mapToLong(Long::longValue).sum();
            long daily = p.getDailyOvertimeMin() > 0 ? days.values().stream().mapToLong(v -> Math.max(0, v - p.getDailyOvertimeMin())).sum() : 0;
            long weekly = p.getWeeklyOvertimeMin() > 0 ? Math.max(0, total - p.getWeeklyOvertimeMin()) : 0;
            Map<String, Object> m = new LinkedHashMap<>(); m.put("email", w); m.put("totalMinutes", total); m.put("dailyOvertimeMinutes", daily); m.put("weeklyOvertimeMinutes", weekly); m.put("overtimeMinutes", Math.max(daily, weekly)); rows.add(m);
        });
        return Map.of("weekStart", monday.toString(), "configured", p.getDailyOvertimeMin() > 0 || p.getWeeklyOvertimeMin() > 0, "dailyLimitMin", p.getDailyOvertimeMin(), "weeklyLimitMin", p.getWeeklyOvertimeMin(), "people", rows);
    }

    /** Fixes an entry. The reason is required; the first original values are kept; invoiced entries and submitted weeks can't be touched. */
    public Map<String, Object> correct(OpsContext.Ctx c, String taskId, String logId, Map<String, Object> b) {
        String reason = str(b.get("reason"));
        if (reason.length() < 3 || reason.length() > 300) throw OpsException.invalid("REASON_REQUIRED", "Say why the entry is being corrected (3 to 300 characters).");
        Task t = tasks.findById(str(taskId)).filter(x -> c.org().equals(x.getOrganizationId())).orElseThrow(() -> OpsException.notFound("task"));
        TimeLog l = t.getTimeLogs() == null ? null : t.getTimeLogs().stream().filter(x -> x.getId().equals(logId)).findFirst().orElse(null);
        if (l == null) throw OpsException.notFound("time entry");
        if (TimeAttribution.blank(l.getLoggedBy())) throw OpsException.conflict("UNASSIGNED_HISTORICAL", "This old entry has no person. Map it to a person first (Unassigned time); it is kept as it is until then.");
        if (!c.manager() && !c.email().equalsIgnoreCase(l.getLoggedBy())) throw OpsException.notFound("time entry");
        if (l.getInvoiceId() != null) throw OpsException.conflict("INVOICED", "This time is on an invoice and can't be changed.");
        guard.requireOpen(c.org(), l.getLoggedBy(), l.getLoggedAt());
        Document before = new Document("minutes", l.getMinutes()).append("description", l.getDescription()).append("billable", l.isBillable());
        if (b.containsKey("minutes")) l.setMinutes(whole(b.get("minutes"), "The minutes", 1, 1440));
        if (b.containsKey("description")) { String d = str(b.get("description")); if (d.length() > 500) throw OpsException.invalid("INVALID_DESCRIPTION", "At most 500 characters."); l.setDescription(d); }
        if (b.containsKey("billable")) l.setBillable(Boolean.parseBoolean(str(b.get("billable"))));
        l.setCorrectedBy(c.email()); l.setCorrectionReason(reason);
        t.setUpdatedAt(LocalDateTime.now()); tasks.save(t);
        mongo.insert(new Document("organizationId", c.org()).append("taskId", t.getId()).append("logId", l.getId()).append("by", c.email()).append("reason", reason)
                .append("before", before).append("after", new Document("minutes", l.getMinutes()).append("description", l.getDescription()).append("billable", l.isBillable())).append("at", Instant.now().toString()), "time_corrections");
        return Map.of("id", l.getId(), "minutes", l.getMinutes(), "billable", l.isBillable(), "correctedBy", c.email(), "reason", reason);
    }

    // ───────────── project costing and budgets ─────────────
    private void requireProject(OpsContext.Ctx c, String projectId) {
        if (projectId == null || projects.findById(projectId).filter(p -> c.org().equals(p.getOrganizationId())).isEmpty()) throw OpsException.notFound("project");
    }

    public Map<String, Object> saveBudget(OpsContext.Ctx c, String projectId, Map<String, Object> b) {
        c.requireManager(); requireProject(c, projectId);
        TimeBudget t = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + projectId)), TimeBudget.class);
        if (t == null) { t = new TimeBudget(); t.setId(c.org() + ":" + projectId); t.setOrganizationId(c.org()); t.setProjectId(projectId); }
        if (b.containsKey("budgetHours")) t.setBudgetMinutes(new BigDecimal(money(b.get("budgetHours"), "The hours").toPlainString()).multiply(BigDecimal.valueOf(60)).setScale(0, RoundingMode.HALF_UP).intValueExact());
        if (b.containsKey("budgetAmount")) t.setBudgetAmount(money(b.get("budgetAmount"), "The amount"));
        if (b.containsKey("alertPercent")) t.setAlertPercent(whole(b.get("alertPercent"), "The warning level", 1, 100));
        t.setUpdatedBy(c.email()); mongo.save(t);
        return costing(c, projectId).get(0);
    }

    /** What each project has used: hours, the value of billable time at billing rates, the cost of all time at cost rates, margin, and position against its budget. */
    public List<Map<String, Object>> costing(OpsContext.Ctx c, String projectId) {
        c.requireManager();
        if (projectId != null) requireProject(c, projectId);
        TimePolicy p = policy(c.org()); Map<String, TimeRate> rates = rates(c.org());
        Map<String, Long> unassigned = new HashMap<>();
        Map<String, Object[]> by = new TreeMap<>(); // minutes, billable minutes (rounded), value, cost, unrated minutes
        for (Document d : logs(c, projectId, LocalDate.of(2000, 1, 1).atStartOfDay(), LocalDate.of(2100, 1, 1).atStartOfDay())) {
            String pid = d.get("projectId") == null ? "(no project)" : String.valueOf(d.get("projectId"));
            Object[] r = by.computeIfAbsent(pid, k -> new Object[]{0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L});
            int m = mins(d); String w = who(d); TimeRate tr = rates.get(w);
            if (w.isEmpty()) { unassigned.merge(pid, (long) m, Long::sum); continue; }   // old time with no person stays out of cost, value and minutes; it is reported apart
            r[0] = (Long) r[0] + m;
            r[3] = ((BigDecimal) r[3]).add(amount(tr == null ? BigDecimal.ZERO : tr.getCostRate(), m));
            if (tr == null || tr.getCostRate().signum() == 0) r[5] = (Long) r[5] + m;
            if (Boolean.TRUE.equals(d.get("billable"))) {
                int bm = billed(p, m); BigDecimal rate = rateFor(d.get("rate") == null ? 0 : ((Number) d.get("rate")).doubleValue(), w, rates);
                r[1] = (Long) r[1] + bm; r[2] = ((BigDecimal) r[2]).add(amount(rate, bm)); if (rate.signum() == 0) r[4] = (Long) r[4] + bm;
            }
        }
        Map<String, TimeBudget> budgets = new HashMap<>();
        for (TimeBudget t : mongo.find(Query.query(org(c)), TimeBudget.class)) budgets.put(t.getProjectId(), t);
        if (projectId == null) for (org.bson.Document pr : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())).limit(500), org.bson.Document.class, "projects")) by.computeIfAbsent(String.valueOf(pr.get("_id")), k -> new Object[]{0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L});
        if (projectId != null) by.computeIfAbsent(projectId, k -> new Object[]{0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L});
        for (String id : budgets.keySet()) if (projectId == null) by.computeIfAbsent(id, k -> new Object[]{0L, 0L, BigDecimal.ZERO, BigDecimal.ZERO, 0L, 0L});
        List<Map<String, Object>> out = new ArrayList<>();
        by.forEach((pid, r) -> {
            BigDecimal value = (BigDecimal) r[2], cost = (BigDecimal) r[3];
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("projectId", pid); m.put("projectName", projects.findById(pid).filter(x -> c.org().equals(x.getOrganizationId())).map(x -> x.getName()).orElse(pid));
            m.put("minutes", r[0]); m.put("billableMinutes", r[1]); m.put("billableValue", value); m.put("cost", cost); m.put("margin", value.subtract(cost)); m.put("unratedBillableMinutes", r[4]); m.put("uncostedMinutes", r[5]); m.put("unassignedHistoricalMinutes", unassigned.getOrDefault(pid, 0L));
            TimeBudget t = budgets.get(pid);
            if (t != null) {
                double pm = t.getBudgetMinutes() > 0 ? 100.0 * (Long) r[0] / t.getBudgetMinutes() : 0, pa = t.getBudgetAmount().signum() > 0 ? value.multiply(BigDecimal.valueOf(100)).divide(t.getBudgetAmount(), 1, RoundingMode.HALF_UP).doubleValue() : 0;
                double worst = Math.max(pm, pa);
                m.put("budgetMinutes", t.getBudgetMinutes()); m.put("budgetAmount", t.getBudgetAmount()); m.put("alertPercent", t.getAlertPercent());
                m.put("percentOfHours", Math.round(pm * 10) / 10.0); m.put("percentOfAmount", Math.round(pa * 10) / 10.0);
                m.put("budgetStatus", worst >= 100 ? "OVER" : worst >= t.getAlertPercent() ? "WARNING" : "OK");
            } else m.put("budgetStatus", "NONE");
            out.add(m);
        });
        return out;
    }

    // ───────────── allocations, capacity forecast, balancing ─────────────
    public List<TimeAlloc> allocations(OpsContext.Ctx c) {
        List<TimeAlloc> l = mongo.find(Query.query(org(c)).limit(2000), TimeAlloc.class);
        if (!c.manager()) l.removeIf(a -> !a.getEmail().equals(c.email()));
        l.sort(Comparator.comparing(TimeAlloc::getFromDate)); return l;
    }

    private TimeAlloc fill(OpsContext.Ctx c, TimeAlloc a, Map<String, Object> b) {
        if (b.containsKey("projectId")) { requireProject(c, str(b.get("projectId"))); a.setProjectId(str(b.get("projectId"))); }
        if (b.containsKey("email")) a.setEmail(str(b.get("email")).toLowerCase(Locale.ROOT));
        if (b.containsKey("hoursPerWeek")) { BigDecimal h = money(b.get("hoursPerWeek"), "The hours per week"); if (h.signum() == 0 || h.compareTo(new BigDecimal("168")) > 0) throw OpsException.invalid("INVALID_HOURS", "Hours per week must be more than 0 and at most 168."); a.setHoursPerWeek(h.doubleValue()); }
        if (b.containsKey("fromDate")) a.setFromDate(date(b.get("fromDate"), "The start").toString());
        if (b.containsKey("toDate")) a.setToDate(date(b.get("toDate"), "The end").toString());
        if (b.containsKey("note")) a.setNote(str(b.get("note")).length() > 300 ? str(b.get("note")).substring(0, 300) : str(b.get("note")));
        if (a.getProjectId() == null || a.getEmail() == null || a.getFromDate() == null || a.getToDate() == null || a.getHoursPerWeek() <= 0) throw OpsException.invalid("INCOMPLETE", "A plan needs a project, a person, hours per week and dates.");
        if (LocalDate.parse(a.getToDate()).isBefore(LocalDate.parse(a.getFromDate())) || ChronoUnit.DAYS.between(LocalDate.parse(a.getFromDate()), LocalDate.parse(a.getToDate())) > 730) throw OpsException.invalid("INVALID_RANGE", "The end must be on or after the start, within two years.");
        if (!mongo.exists(Query.query(Criteria.where("organizationId").is(c.org()).and("email").regex("^" + java.util.regex.Pattern.quote(a.getEmail()) + "$", "i")), "team_members")
                && !mongo.exists(Query.query(Criteria.where("_id").is(c.org()).and("ownerEmail").regex("^" + java.util.regex.Pattern.quote(a.getEmail()) + "$", "i")), "workspaces")) throw OpsException.invalid("NOT_A_MEMBER", "That person isn't a member of this workspace.");
        return a;
    }

    public TimeAlloc addAllocation(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        TimeAlloc a = fill(c, new TimeAlloc(), b); a.setId(UUID.randomUUID().toString()); a.setOrganizationId(c.org()); a.setCreatedBy(c.email());
        if (mongo.count(Query.query(org(c)), TimeAlloc.class) >= 5000) throw OpsException.invalid("TOO_MANY", "That is the most plans a workspace can hold.");
        return mongo.insert(a);
    }

    public TimeAlloc editAllocation(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        TimeAlloc a = mongo.findOne(Query.query(org(c).and("_id").is(id)), TimeAlloc.class);
        if (a == null) throw OpsException.notFound("plan");
        return mongo.save(fill(c, a, b));
    }

    public void deleteAllocation(OpsContext.Ctx c, String id) {
        c.requireManager();
        if (mongo.remove(Query.query(org(c).and("_id").is(id)), TimeAlloc.class).getDeletedCount() == 0) throw OpsException.notFound("plan");
    }

    private final WorkCalendar calendar;
    private double capacity(SchHours h, Map<String, double[]> leaveByDay, LocalDate monday, double[] leaveOut, java.util.function.Predicate<LocalDate> holiday) {
        double[] lost = new double[1]; double cap = WorkCalendar.workingMinutes(h, leaveByDay, monday, monday.plusDays(6), holiday, lost) / 60.0; leaveOut[0] = lost[0] / 60.0; return cap;
    }

    private static double overlapFraction(TimeAlloc a, LocalDate monday) {
        LocalDate f = LocalDate.parse(a.getFromDate()), t = LocalDate.parse(a.getToDate()); int days = 0;
        for (int i = 0; i < 5; i++) { LocalDate d = monday.plusDays(i); if (!d.isBefore(f) && !d.isAfter(t)) days++; }
        return days / 5.0;
    }

    /** Per person and week: capacity (after days off and approved leave), planned hours, free hours and over-booking; plus demand per project. */
    public Map<String, Object> forecast(OpsContext.Ctx c, String from, int weeks) {
        if (weeks < 1 || weeks > 26) throw OpsException.invalid("INVALID_WEEKS", "Look ahead 1 to 26 weeks.");
        LocalDate start = TimesheetGuard.weekStart(str(from).isEmpty() ? LocalDate.now() : date(from, "The start"));
        LocalDate end = start.plusWeeks(weeks).minusDays(1);
        Map<String, SchHours> hours = new TreeMap<>(); for (SchHours h : mongo.find(Query.query(org(c)), SchHours.class)) hours.put(h.getEmail().toLowerCase(Locale.ROOT), h);
        java.util.function.Predicate<LocalDate> hol = calendar.holidays(c.org());
        List<TimeAlloc> allocs = allocations(c); Map<String, Map<String, double[]>> leave = calendar.leave(c.org(), start, end);
        Set<String> people = new TreeSet<>(hours.keySet()); for (TimeAlloc a : allocs) people.add(a.getEmail());
        if (!c.manager()) people.removeIf(e -> !e.equals(c.email()));
        List<Map<String, Object>> rows = new ArrayList<>(); Map<String, Map<String, Double>> demand = new TreeMap<>();
        for (String e : people) {
            List<Map<String, Object>> wk = new ArrayList<>();
            for (int i = 0; i < weeks; i++) {
                LocalDate mon = start.plusWeeks(i); double[] lv = new double[1];
                double cap = hours.containsKey(e) ? capacity(hours.get(e), leave.getOrDefault(e, Map.of()), mon, lv, hol) : 0, planned = 0;
                for (TimeAlloc a : allocs) if (a.getEmail().equals(e)) { double h = a.getHoursPerWeek() * overlapFraction(a, mon); planned += h; if (h > 0) demand.computeIfAbsent(mon.toString(), k -> new TreeMap<>()).merge(a.getProjectId(), h, Double::sum); }
                Map<String, Object> m = new LinkedHashMap<>(); m.put("weekStart", mon.toString()); m.put("capacityHours", r1(cap)); m.put("leaveHours", r1(lv[0])); m.put("plannedHours", r1(planned)); m.put("freeHours", r1(cap - planned));
                m.put("status", planned > cap + 0.05 ? "OVER" : planned == 0 ? "UNPLANNED" : "OK"); wk.add(m);
            }
            Map<String, Object> row = new LinkedHashMap<>(); row.put("email", e); row.put("hasWorkingHours", hours.containsKey(e)); row.put("weeks", wk); rows.add(row);
        }
        List<Map<String, Object>> dem = new ArrayList<>(); demand.forEach((w, pr) -> pr.forEach((pid, h) -> dem.add(Map.of("weekStart", w, "projectId", pid, "plannedHours", r1(h)))));
        return Map.of("from", start.toString(), "weeks", weeks, "people", rows, "demand", dem);
    }

    private static double r1(double v) { return Math.round(v * 10) / 10.0; }

    /** Suggestions only: move part of an over-booked person's plan to someone with free hours that week. Nothing is changed until a manager edits the plan. */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> balance(OpsContext.Ctx c, String from, int weeks) {
        c.requireManager();
        Map<String, Object> f = forecast(c, from, weeks);
        List<Map<String, Object>> people = (List<Map<String, Object>>) f.get("people"); List<TimeAlloc> allocs = allocations(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < weeks; i++) {
            final int wi = i; Map<String, Double> free = new LinkedHashMap<>(); Map<String, Double> over = new LinkedHashMap<>(); String week = null;
            for (Map<String, Object> p : people) {
                Map<String, Object> w = ((List<Map<String, Object>>) p.get("weeks")).get(wi); week = (String) w.get("weekStart");
                double fh = (Double) w.get("freeHours"); if (fh < -0.05) over.put((String) p.get("email"), -fh); else if (fh > 0.05 && (boolean) p.get("hasWorkingHours")) free.put((String) p.get("email"), fh);
            }
            LocalDate mon = LocalDate.parse(week);
            for (var o : over.entrySet()) {
                double excess = o.getValue();
                List<TimeAlloc> mine = new ArrayList<>(); for (TimeAlloc a : allocs) if (a.getEmail().equals(o.getKey()) && overlapFraction(a, mon) > 0) mine.add(a);
                mine.sort(Comparator.comparingDouble(TimeAlloc::getHoursPerWeek).reversed());
                for (TimeAlloc a : mine) {
                    if (excess <= 0.05) break;
                    String best = null; for (var fr : free.entrySet()) if (!fr.getKey().equals(o.getKey()) && fr.getValue() > 0.05 && (best == null || fr.getValue() > free.get(best))) best = fr.getKey();
                    if (best == null) { out.add(Map.of("weekStart", week, "type", "NO_ONE_FREE", "from", o.getKey(), "overByHours", r1(excess), "allocationId", a.getId(), "projectId", a.getProjectId())); break; }
                    double mv = Math.min(Math.min(a.getHoursPerWeek() * overlapFraction(a, mon), excess), free.get(best));
                    out.add(Map.of("weekStart", week, "type", "MOVE", "allocationId", a.getId(), "projectId", a.getProjectId(), "from", o.getKey(), "to", best, "hours", r1(mv)));
                    excess -= mv; free.merge(best, -mv, Double::sum);
                }
            }
        }
        return out;
    }

    // ───────────── productivity trends and personal day plan ─────────────
    /** Week by week for the last N weeks (up to 26): time logged, billable share, days worked and focus minutes. A person sees their own; managers can pick anyone or see everyone together. */
    public Map<String, Object> trends(OpsContext.Ctx c, int weeks, String email) {
        if (weeks < 2 || weeks > 26) throw OpsException.invalid("INVALID_WEEKS", "Look back 2 to 26 weeks.");
        String who = onlyPerson(c, email);
        LocalDate thisMonday = TimesheetGuard.weekStart(LocalDate.now()), start = thisMonday.minusWeeks(weeks - 1L);
        Map<LocalDate, long[]> by = new TreeMap<>(); Map<LocalDate, Set<String>> days = new HashMap<>();
        for (int i = 0; i < weeks; i++) by.put(start.plusWeeks(i), new long[]{0, 0, 0});
        for (Document d : logs(c, null, start.atStartOfDay(), thisMonday.plusDays(7).atStartOfDay())) {
            if (who != null && !who.equals(who(d))) continue;
            LocalDate mon = TimesheetGuard.weekStart(day(d)); long[] r = by.get(mon); if (r == null) continue;
            r[0] += mins(d); if (Boolean.TRUE.equals(d.get("billable"))) r[1] += mins(d); days.computeIfAbsent(mon, k -> new HashSet<>()).add(who(d) + day(d));
        }
        Criteria fc = org(c).and("status").is("DONE").and("startedAt").gte(start.atStartOfDay(ZoneId.systemDefault()).toInstant()); if (who != null) fc = fc.and("email").is(who);
        for (FocusSession f : mongo.find(Query.query(fc), FocusSession.class)) { if (f.getEmail().equals(c.email()) || c.manager()) { long[] r = by.get(TimesheetGuard.weekStart(f.getStartedAt().atZone(ZoneId.systemDefault()).toLocalDate())); if (r != null && f.getEmail().equals(c.email())) r[2] += f.getActualMin(); } }
        List<Map<String, Object>> out = new ArrayList<>(); long prev = -1;
        for (var e : by.entrySet()) {
            long[] r = e.getValue(); Map<String, Object> m = new LinkedHashMap<>();
            m.put("weekStart", e.getKey().toString()); m.put("loggedMinutes", r[0]); m.put("billableMinutes", r[1]); m.put("billablePercent", r[0] == 0 ? 0 : Math.round(1000.0 * r[1] / r[0]) / 10.0);
            m.put("daysWorked", days.getOrDefault(e.getKey(), Set.of()).size()); m.put("focusMinutes", r[2]); m.put("changeFromPreviousWeek", prev < 0 ? null : r[0] - prev); prev = r[0]; out.add(m);
        }
        long total = by.values().stream().mapToLong(r -> r[0]).sum();
        return Map.of("person", who == null ? "everyone" : who, "weeks", out, "averageLoggedMinutes", total / weeks, "note", "Focus minutes are only ever your own.");
    }

    /** A person's own plan for one day: what they intend to do and for how long, set against the time they actually logged that day. Private to them. */
    public Map<String, Object> dayPlan(OpsContext.Ctx c, String dateStr) {
        LocalDate d = str(dateStr).isEmpty() ? LocalDate.now() : date(dateStr, "The day");
        Document p = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + c.email() + ":" + d)), Document.class, "time_dayplans");
        long logged = 0; for (Document l : logs(c, null, d.atStartOfDay(), d.plusDays(1).atStartOfDay())) if (c.email().equals(who(l))) logged += mins(l);
        long planned = 0; List<Object> items = p == null || !(p.get("items") instanceof List<?> l) ? List.of() : new ArrayList<>(l);
        for (Object o : items) if (o instanceof Document i) planned += i.getInteger("plannedMin", 0);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("date", d.toString()); m.put("items", items); m.put("plannedMinutes", planned); m.put("loggedMinutes", logged); return m;
    }

    public Map<String, Object> saveDayPlan(OpsContext.Ctx c, String dateStr, List<Map<String, Object>> items) {
        LocalDate d = date(dateStr, "The day");
        if (items == null || items.size() > 30) throw OpsException.invalid("TOO_MANY", "A day plan holds up to 30 items.");
        List<Document> clean = new ArrayList<>();
        for (Map<String, Object> i : items) {
            String text = str(i.get("text")); if (text.isEmpty() || text.length() > 200) throw OpsException.invalid("INVALID_ITEM", "Each item needs a short description (up to 200 characters).");
            clean.add(new Document("text", text).append("plannedMin", whole(i.getOrDefault("plannedMin", 0), "The planned minutes", 0, 960)).append("done", Boolean.parseBoolean(str(i.get("done")))));
        }
        mongo.upsert(Query.query(Criteria.where("_id").is(c.org() + ":" + c.email() + ":" + d)), new Update().set("organizationId", c.org()).set("email", c.email()).set("items", clean), "time_dayplans");
        return dayPlan(c, d.toString());
    }

    // ───────────── focus sessions ─────────────
    public Map<String, Object> startFocus(OpsContext.Ctx c, Map<String, Object> b) {
        if (mongo.exists(Query.query(org(c).and("email").is(c.email()).and("status").is("ACTIVE")), FocusSession.class)) throw OpsException.conflict("ALREADY_FOCUSING", "You already have a focus session running. Stop it first.");
        FocusSession s = new FocusSession(); s.setId(UUID.randomUUID().toString()); s.setOrganizationId(c.org()); s.setEmail(c.email());
        s.setGoal(str(b.get("goal")).length() > 200 ? str(b.get("goal")).substring(0, 200) : str(b.get("goal")));
        s.setPlannedMin(whole(b.getOrDefault("plannedMin", 25), "The planned minutes", 5, 240));
        String tid = str(b.get("taskId")); if (!tid.isEmpty()) { tasks.findById(tid).filter(t -> c.org().equals(t.getOrganizationId())).orElseThrow(() -> OpsException.notFound("task")); s.setTaskId(tid); }
        s.setStartedAt(Instant.now()); mongo.insert(s); return view(s);
    }

    public Map<String, Object> stopFocus(OpsContext.Ctx c, String id, boolean logTime, boolean billable) {
        FocusSession s = mongo.findOne(Query.query(org(c).and("_id").is(id).and("email").is(c.email())), FocusSession.class);
        if (s == null) throw OpsException.notFound("focus session");
        if (!"ACTIVE".equals(s.getStatus())) throw OpsException.conflict("ALREADY_STOPPED", "That session has already ended.");
        Instant now = Instant.now(); int actual = (int) Math.min(480, Math.max(0, Duration.between(s.getStartedAt(), now).toMinutes()));
        if (logTime) {
            if (s.getTaskId() == null) throw OpsException.invalid("NO_TASK", "Choose a task when starting the session if you want the time recorded on it.");
            if (actual < 1) throw OpsException.invalid("TOO_SHORT", "Less than a minute isn't recorded. Stop without recording instead.");
            TimeLog l = new TimeLog(); l.setMinutes(actual); l.setBillable(billable); l.setLoggedBy(c.email()); l.setDescription("Focus session" + (s.getGoal().isEmpty() ? "" : ": " + s.getGoal())); l.setLoggedAt(LocalDateTime.now());
            taskService.addTimeLog(s.getTaskId(), l); s.setTimeLogId(l.getId());
        }
        s.setStatus("DONE"); s.setEndedAt(now); s.setActualMin(actual); mongo.save(s);
        return view(s);
    }

    public Map<String, Object> setFocusGoal(OpsContext.Ctx c, int minutes) {
        int m = whole(minutes, "The daily goal", 0, 960);
        mongo.upsert(Query.query(Criteria.where("_id").is(c.org() + ":" + c.email())), new Update().set("organizationId", c.org()).set("email", c.email()).set("dailyGoalMin", m), "time_focus_goals");
        return Map.of("dailyGoalMin", m);
    }

    /** The caller's own sessions: the running one, today's total against the daily goal, and the last 30 sessions. Nobody else can see these. */
    public Map<String, Object> myFocus(OpsContext.Ctx c) {
        List<FocusSession> recent = mongo.find(Query.query(org(c).and("email").is(c.email())).with(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "startedAt")).limit(30), FocusSession.class);
        Instant dayStart = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant(); long today = 0; Map<String, Object> active = null; List<Map<String, Object>> list = new ArrayList<>();
        for (FocusSession s : recent) { if ("ACTIVE".equals(s.getStatus())) active = view(s); else if (!s.getStartedAt().isBefore(dayStart)) today += s.getActualMin(); list.add(view(s)); }
        Document g = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + c.email())), Document.class, "time_focus_goals");
        Map<String, Object> m = new LinkedHashMap<>(); m.put("active", active); m.put("todayMinutes", today); m.put("dailyGoalMin", g == null ? 0 : g.getInteger("dailyGoalMin", 0)); m.put("sessions", list); return m;
    }

    private static Map<String, Object> view(FocusSession s) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("id", s.getId()); m.put("goal", s.getGoal()); m.put("plannedMin", s.getPlannedMin()); m.put("taskId", s.getTaskId()); m.put("status", s.getStatus());
        m.put("startedAt", s.getStartedAt()); m.put("endedAt", s.getEndedAt()); m.put("actualMin", s.getActualMin()); m.put("recordedAsTime", s.getTimeLogId() != null); return m;
    }
}
