package com.prowosma.backend.insights;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Report maths for Reports & Analytics. Pure: no database, no request state, no clock (the caller passes
 * "now"), so every definition below is unit-tested and the access rules stay in the service.
 *
 * Date rules (one place, used everywhere):
 *  - All times are the server's local date-time, the same clock the rest of Prowosma stamps records with.
 *  - A date range is whole days, inclusive of both ends: from 00:00 on the first day up to, not including,
 *    00:00 the day after the last.
 *  - "Due on time" compares dates, not times: finished on or before the due day is on time.
 *  - Trend buckets are ISO weeks (Monday start) for ranges up to 120 days, calendar months beyond that.
 */
public final class InsightsMetrics {

    private InsightsMetrics() {}

    // ── inputs ───────────────────────────────────────────────────────────────────

    /** Inclusive whole-day range. */
    public record Window(LocalDate from, LocalDate to) {
        public Window {
            if (from == null || to == null) throw new IllegalArgumentException("A date range needs both ends");
            if (to.isBefore(from)) { LocalDate t = from; from = to; to = t; }
        }
        public LocalDateTime start() { return from.atStartOfDay(); }
        public LocalDateTime endExclusive() { return to.plusDays(1).atStartOfDay(); }
        public boolean contains(LocalDateTime t) { return t != null && !t.isBefore(start()) && t.isBefore(endExclusive()); }
        public long days() { return ChronoUnit.DAYS.between(from, to) + 1; }
        /** The range of the same length straight before this one. */
        public Window previous() { return new Window(from.minusDays(days()), from.minusDays(1)); }
    }

    /**
     * One task, reduced to what reports need. completedAt/startedAt come from the activity log (null when the
     * log has no entry; we never guess a date). Assignees are listed once each.
     */
    public record TaskFact(String id, String title, String projectId, String status, String priority,
                           LocalDateTime dueDate, LocalDateTime createdAt, List<String> assignees,
                           boolean blocked, LocalDateTime completedAt, LocalDateTime startedAt,
                           List<LocalDateTime> reopenedAt, long loggedMinutes, List<LoggedTime> timeLogs) {
        public boolean completed() { return isCompleted(status); }
        public boolean open() { return !isFinishedStatus(status); }
    }

    public record LoggedTime(LocalDateTime at, int minutes) {}

    // ── status rules ─────────────────────────────────────────────────────────────

    private static final Set<String> FINISHED = Set.of("DONE", "COMPLETED", "COMPLETE", "CLOSED", "CANCELLED", "CANCELED", "RESOLVED");
    private static final Set<String> CANCELLED = Set.of("CANCELLED", "CANCELED");

    public static String norm(String s, String fallback) {
        if (s == null || s.isBlank()) return fallback;
        return s.trim().toUpperCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
    }

    /** No more work expected: done, closed or cancelled. */
    public static boolean isFinishedStatus(String status) { return FINISHED.contains(norm(status, "TODO")); }

    /** Delivered work: finished and not cancelled. Cancelled tasks are neither late nor delivered. */
    public static boolean isCompleted(String status) {
        String s = norm(status, "TODO");
        return FINISHED.contains(s) && !CANCELLED.contains(s);
    }

    // ── time series ──────────────────────────────────────────────────────────────

    public static boolean weeklyBuckets(Window w) { return w.days() <= 120; }

    /** First day of the bucket a date falls in. */
    public static LocalDate bucketStart(LocalDate d, boolean weekly) {
        return weekly ? d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) : d.withDayOfMonth(1);
    }

    /** Every bucket start from the window's first day to its last, so quiet periods show as zero, not as gaps. */
    public static List<LocalDate> buckets(Window w) {
        boolean weekly = weeklyBuckets(w);
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate d = bucketStart(w.from(), weekly); !d.isAfter(w.to()); d = weekly ? d.plusWeeks(1) : d.plusMonths(1)) out.add(d);
        return out;
    }

    private static Map<LocalDate, Long> countByBucket(Collection<LocalDateTime> times, Window w) {
        boolean weekly = weeklyBuckets(w);
        Map<LocalDate, Long> m = new LinkedHashMap<>();
        for (LocalDate b : buckets(w)) m.put(b, 0L);
        for (LocalDateTime t : times) if (w.contains(t)) m.merge(bucketStart(t.toLocalDate(), weekly), 1L, Long::sum);
        return m;
    }

    /** Tasks created and tasks completed per bucket. Completed uses logged completions only. */
    public static List<Map<String, Object>> createdVsCompleted(List<TaskFact> tasks, Window w) {
        Map<LocalDate, Long> created = countByBucket(tasks.stream().map(TaskFact::createdAt).filter(Objects::nonNull).toList(), w);
        Map<LocalDate, Long> done = countByBucket(tasks.stream().filter(TaskFact::completed).map(TaskFact::completedAt).filter(Objects::nonNull).toList(), w);
        List<Map<String, Object>> out = new ArrayList<>();
        for (LocalDate b : created.keySet()) out.add(row("bucket", b, "created", created.get(b), "completed", done.getOrDefault(b, 0L)));
        return out;
    }

    /** Tasks created per bucket, split by priority. */
    public static List<Map<String, Object>> createdByPriority(List<TaskFact> tasks, Window w) {
        boolean weekly = weeklyBuckets(w);
        Map<LocalDate, Map<String, Long>> m = new LinkedHashMap<>();
        for (LocalDate b : buckets(w)) m.put(b, new LinkedHashMap<>(Map.of("LOW", 0L, "MEDIUM", 0L, "HIGH", 0L)));
        for (TaskFact t : tasks) {
            if (!w.contains(t.createdAt())) continue;
            m.get(bucketStart(t.createdAt().toLocalDate(), weekly)).merge(norm(t.priority(), "MEDIUM"), 1L, Long::sum);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        m.forEach((b, byP) -> { Map<String, Object> r = row("bucket", b); r.putAll(byP); out.add(r); });
        return out;
    }

    /** Hours logged per bucket, from time logs. */
    public static List<Map<String, Object>> loggedHours(List<TaskFact> tasks, Window w) {
        boolean weekly = weeklyBuckets(w);
        Map<LocalDate, Long> mins = new LinkedHashMap<>();
        for (LocalDate b : buckets(w)) mins.put(b, 0L);
        for (TaskFact t : tasks) for (LoggedTime l : t.timeLogs()) {
            if (w.contains(l.at())) mins.merge(bucketStart(l.at().toLocalDate(), weekly), (long) l.minutes(), Long::sum);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        mins.forEach((b, m) -> out.add(row("bucket", b, "hours", round1(m / 60.0))));
        return out;
    }

    // ── delivery ─────────────────────────────────────────────────────────────────

    /**
     * On-time completion. Denominator: tasks completed (not cancelled) inside the range that have a logged
     * completion time AND a due date. On time = finished on or before the due day.
     */
    public static Map<String, Object> onTime(List<TaskFact> tasks, Window w) {
        long total = 0, onTime = 0;
        for (TaskFact t : tasks) {
            if (!t.completed() || t.completedAt() == null || t.dueDate() == null || !w.contains(t.completedAt())) continue;
            total++;
            if (!t.completedAt().toLocalDate().isAfter(t.dueDate().toLocalDate())) onTime++;
        }
        Map<String, Object> m = row("completedWithDueDate", total, "onTime", onTime, "late", total - onTime);
        m.put("rate", total == 0 ? null : round1(onTime * 100.0 / total));
        return m;
    }

    public static final List<String> AGING = List.of("1-7 days", "8-14 days", "15-30 days", "31-60 days", "Over 60 days");

    static String agingBucket(long daysLate) {
        if (daysLate <= 7) return AGING.get(0);
        if (daysLate <= 14) return AGING.get(1);
        if (daysLate <= 30) return AGING.get(2);
        if (daysLate <= 60) return AGING.get(3);
        return AGING.get(4);
    }

    /** Open tasks past their due day, grouped by how many days late they are today. */
    public static List<Map<String, Object>> overdueAging(List<TaskFact> tasks, LocalDate today) {
        Map<String, Long> m = new LinkedHashMap<>();
        AGING.forEach(b -> m.put(b, 0L));
        for (TaskFact t : tasks) {
            if (!t.open() || t.dueDate() == null) continue;
            long late = ChronoUnit.DAYS.between(t.dueDate().toLocalDate(), today);
            if (late >= 1) m.merge(agingBucket(late), 1L, Long::sum);
        }
        return m.entrySet().stream().map(e -> row("bucket", e.getKey(), "count", e.getValue())).collect(Collectors.toList());
    }

    public static boolean isOverdue(TaskFact t, LocalDate today) {
        return t.open() && t.dueDate() != null && t.dueDate().toLocalDate().isBefore(today);
    }

    /**
     * Cycle time = first move to In progress → completion. Lead time = created → completion. Both only for
     * tasks completed in the range with the needed log entries; n says how many that was.
     */
    public static Map<String, Object> cycleTime(List<TaskFact> tasks, Window w) {
        List<Double> cycle = new ArrayList<>(), lead = new ArrayList<>();
        for (TaskFact t : tasks) {
            if (!t.completed() || t.completedAt() == null || !w.contains(t.completedAt())) continue;
            if (t.startedAt() != null && !t.startedAt().isAfter(t.completedAt())) cycle.add(days(t.startedAt(), t.completedAt()));
            if (t.createdAt() != null && !t.createdAt().isAfter(t.completedAt())) lead.add(days(t.createdAt(), t.completedAt()));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("cycle", stats(cycle));
        m.put("lead", stats(lead));
        return m;
    }

    private static Map<String, Object> stats(List<Double> v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("n", v.size());
        m.put("medianDays", v.isEmpty() ? null : round1(percentile(v, 50)));
        m.put("p85Days", v.isEmpty() ? null : round1(percentile(v, 85)));
        return m;
    }

    /** Nearest-rank percentile. */
    static double percentile(List<Double> values, double p) {
        List<Double> s = new ArrayList<>(values);
        Collections.sort(s);
        int rank = (int) Math.ceil(p / 100.0 * s.size());
        return s.get(Math.max(1, Math.min(s.size(), rank)) - 1);
    }

    /** Where open work sits right now (a snapshot, not a history). */
    public static List<Map<String, Object>> flowSnapshot(List<TaskFact> tasks) {
        Map<String, Long> m = new LinkedHashMap<>();
        for (TaskFact t : tasks) m.merge(norm(t.status(), "TODO"), 1L, Long::sum);
        List<String> order = m.keySet().stream().sorted(Comparator
                .comparingInt((String s) -> isFinishedStatus(s) ? 2 : 0)
                .thenComparingInt(s -> s.equals("TODO") ? 0 : s.equals("IN_PROGRESS") ? 1 : 2)
                .thenComparing(Comparator.naturalOrder())).toList();
        return order.stream().map(s -> row("status", s, "count", m.get(s))).collect(Collectors.toList());
    }

    /** Times a finished task was moved back to an open status inside the range. */
    public static long reopened(List<TaskFact> tasks, Window w) {
        long n = 0;
        for (TaskFact t : tasks) for (LocalDateTime r : t.reopenedAt()) if (w.contains(r)) n++;
        return n;
    }

    // ── workload ─────────────────────────────────────────────────────────────────

    /**
     * Per person: open, overdue and completed-in-range. A task with several assignees counts once for each
     * of them (so person rows can add up to more than the number of tasks); `distinctTasks` is the true total.
     * Tasks with no assignee are reported separately, never folded into anyone.
     */
    public static Map<String, Object> workload(List<TaskFact> tasks, Window w, LocalDate today, Map<String, String> names) {
        Map<String, long[]> by = new TreeMap<>();   // open, overdue, completed
        Set<String> distinct = new HashSet<>();
        for (TaskFact t : tasks) {
            boolean doneInRange = t.completed() && t.completedAt() != null && w.contains(t.completedAt());
            if (!t.open() && !doneInRange) continue;
            if (t.assignees().isEmpty()) continue;
            distinct.add(t.id());
            for (String a : t.assignees()) {
                long[] c = by.computeIfAbsent(a, k -> new long[3]);
                if (t.open()) { c[0]++; if (isOverdue(t, today)) c[1]++; }
                if (doneInRange) c[2]++;
            }
        }
        long totalOpen = by.values().stream().mapToLong(c -> c[0]).sum();
        List<Map<String, Object>> people = new ArrayList<>();
        by.forEach((id, c) -> {
            Map<String, Object> r = row("id", id, "name", names.getOrDefault(id, "Unknown member"), "open", c[0], "overdue", c[1], "completed", c[2]);
            r.put("openShare", totalOpen == 0 ? 0.0 : round1(c[0] * 100.0 / totalOpen));
            people.add(r);
        });
        people.sort(Comparator.comparingLong((Map<String, Object> r) -> -(Long) r.get("open")).thenComparing(r -> String.valueOf(r.get("name"))));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("people", people);
        out.put("distinctTasks", distinct.size());
        return out;
    }

    public static final List<String> UNASSIGNED_AGE = List.of("Under 7 days", "7-30 days", "Over 30 days");

    /** Open tasks with no assignee, by project, by priority and by age since creation. */
    public static Map<String, Object> unassigned(List<TaskFact> tasks, LocalDate today, Map<String, String> projectNames) {
        Map<String, Long> byProject = new LinkedHashMap<>(), byPriority = new LinkedHashMap<>(), byAge = new LinkedHashMap<>();
        UNASSIGNED_AGE.forEach(a -> byAge.put(a, 0L));
        for (String p : List.of("HIGH", "MEDIUM", "LOW")) byPriority.put(p, 0L);
        long total = 0;
        for (TaskFact t : tasks) {
            if (!t.open() || !t.assignees().isEmpty()) continue;
            total++;
            byProject.merge(t.projectId() == null ? "No project" : projectNames.getOrDefault(t.projectId(), "Other project"), 1L, Long::sum);
            byPriority.merge(norm(t.priority(), "MEDIUM"), 1L, Long::sum);
            long age = t.createdAt() == null ? 0 : ChronoUnit.DAYS.between(t.createdAt().toLocalDate(), today);
            byAge.merge(age < 7 ? UNASSIGNED_AGE.get(0) : age <= 30 ? UNASSIGNED_AGE.get(1) : UNASSIGNED_AGE.get(2), 1L, Long::sum);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("byProject", entries(byProject, "project"));
        out.put("byPriority", entries(byPriority, "priority"));
        out.put("byAge", entries(byAge, "age"));
        return out;
    }

    // ── projects ─────────────────────────────────────────────────────────────────

    public record ProjectFact(String id, String name, String status, LocalDateTime dueDate) {}

    public static final List<String> HEALTH = List.of("ON_TRACK", "AT_RISK", "DELAYED", "BLOCKED", "PAUSED", "COMPLETE");

    /**
     * Project health, worst first. COMPLETE/PAUSED follow the project's own status. Otherwise:
     * DELAYED = past its due day and still has open tasks; BLOCKED = at least half of its open tasks are
     * waiting on unfinished work; AT_RISK = due within 14 days with under half the work done, or a quarter of
     * open tasks overdue; ON_TRACK otherwise. A project with no tasks is ON_TRACK (nothing is late).
     */
    public static Map<String, Object> projectHealth(List<ProjectFact> projects, List<TaskFact> tasks, LocalDate today) {
        Map<String, List<TaskFact>> by = tasks.stream().filter(t -> t.projectId() != null).collect(Collectors.groupingBy(TaskFact::projectId));
        Map<String, Long> counts = new LinkedHashMap<>();
        HEALTH.forEach(h -> counts.put(h, 0L));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ProjectFact p : projects) {
            List<TaskFact> ts = by.getOrDefault(p.id(), List.of());
            long open = ts.stream().filter(TaskFact::open).count();
            long done = ts.stream().filter(t -> isFinishedStatus(t.status())).count();
            long overdue = ts.stream().filter(t -> isOverdue(t, today)).count();
            long blocked = ts.stream().filter(t -> t.open() && t.blocked()).count();
            int progress = ts.isEmpty() ? 0 : (int) (done * 100 / ts.size());
            String status = norm(p.status(), "ACTIVE");
            String health; String reason;
            LocalDate due = p.dueDate() == null ? null : p.dueDate().toLocalDate();
            if (isFinishedStatus(status) || (!ts.isEmpty() && open == 0)) { health = "COMPLETE"; reason = "All work is finished"; }
            else if (Set.of("PAUSED", "ON_HOLD").contains(status)) { health = "PAUSED"; reason = "Project is paused"; }
            else if (due != null && due.isBefore(today) && open > 0) { health = "DELAYED"; reason = "Due " + ChronoUnit.DAYS.between(due, today) + " day(s) ago, " + open + " task(s) still open"; }
            else if (open > 0 && blocked * 2 >= open) { health = "BLOCKED"; reason = blocked + " of " + open + " open tasks wait on unfinished work"; }
            else if (open > 0 && due != null && !due.isAfter(today.plusDays(14)) && progress < 50) { health = "AT_RISK"; reason = "Due within 14 days with " + progress + "% done"; }
            else if (open > 0 && overdue * 4 >= open) { health = "AT_RISK"; reason = overdue + " of " + open + " open tasks are overdue"; }
            else { health = "ON_TRACK"; reason = "No delay, blocker or deadline pressure found"; }
            counts.merge(health, 1L, Long::sum);
            Map<String, Object> r = row("id", p.id(), "name", p.name(), "health", health, "reason", reason, "progress", progress,
                    "openTasks", open, "overdueTasks", overdue, "blockedTasks", blocked);
            r.put("dueDate", p.dueDate());
            rows.add(r);
        }
        rows.sort(Comparator.comparingInt((Map<String, Object> r) -> severityRank((String) r.get("health"))).thenComparing(r -> String.valueOf(r.get("name")).toLowerCase(Locale.ROOT)));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("counts", entries(counts, "health"));
        out.put("projects", rows);
        return out;
    }

    private static int severityRank(String health) {
        return switch (health) { case "DELAYED" -> 0; case "BLOCKED" -> 1; case "AT_RISK" -> 2; case "PAUSED" -> 3; case "ON_TRACK" -> 4; default -> 5; };
    }

    // ── comparisons ──────────────────────────────────────────────────────────────

    /** This period against the one before it, for a count. Change is null when there is nothing to compare to. */
    public static Map<String, Object> compare(long current, long previous) {
        Map<String, Object> m = row("current", current, "previous", previous);
        m.put("changePct", previous == 0 ? null : round1((current - previous) * 100.0 / previous));
        return m;
    }

    public static long completedIn(List<TaskFact> tasks, Window w) {
        return tasks.stream().filter(t -> t.completed() && t.completedAt() != null && w.contains(t.completedAt())).count();
    }

    public static long createdIn(List<TaskFact> tasks, Window w) {
        return tasks.stream().filter(t -> t.createdAt() != null && w.contains(t.createdAt())).count();
    }

    // ── privacy ──────────────────────────────────────────────────────────────────

    /**
     * Small-group suppression for sensitive aggregates: a bucket built from fewer than {@code minGroup}
     * distinct people is replaced by null so it can't point at an individual. Returns the number suppressed.
     */
    public static int suppressSmall(List<Map<String, Object>> rows, String peopleKey, int minGroup, String... valueKeys) {
        int hidden = 0;
        for (Map<String, Object> r : rows) {
            Object p = r.get(peopleKey);
            long people = p instanceof Number n ? n.longValue() : 0;
            if (people > 0 && people < minGroup) {
                for (String k : valueKeys) r.put(k, null);
                r.put(peopleKey, null);   // the head-count itself would point at individuals
                r.put("suppressed", true);
                hidden++;
            }
        }
        return hidden;
    }

    // ── helpers ──────────────────────────────────────────────────────────────────

    static double days(LocalDateTime a, LocalDateTime b) { return ChronoUnit.MINUTES.between(a, b) / 1440.0; }
    static double round1(double v) { return Math.round(v * 10.0) / 10.0; }

    static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static List<Map<String, Object>> entries(Map<String, Long> m, String key) {
        return m.entrySet().stream().map(e -> row(key, e.getKey(), "count", e.getValue())).collect(Collectors.toList());
    }
}
