package com.prowosma.backend.insights;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static com.prowosma.backend.insights.InsightsMetrics.round1;
import static com.prowosma.backend.insights.InsightsMetrics.row;

/**
 * Agile charts for Prowosma's sprints: burndown and velocity. Pure functions, no database.
 *
 * What Prowosma records, and so what these numbers mean:
 *  - A task's size is its story points. A sprint with no estimated tasks is measured in tasks instead (the unit is reported).
 *  - Prowosma doesn't record when a task joined a sprint. A task counts in the scope from the later of the sprint's
 *    first day and the day it was created, so work created after the start shows up as added scope.
 *  - Completion dates come from the activity log. Done tasks with no logged completion are left out (the caller counts them).
 */
public final class SprintMetrics {
    private SprintMetrics() {}

    static final int MAX_DAYS = 120;

    public record Item(String id, int points, LocalDateTime createdAt, LocalDateTime completedAt) {}
    public record SprintFact(String id, String name, String status, LocalDateTime start, LocalDateTime end, String projectId, int capacityPoints) {}

    public static boolean usesPoints(Collection<Item> items) { return items.stream().anyMatch(i -> i.points() > 0); }

    private static double w(Item i, boolean pts) { return pts ? i.points() : 1; }
    private static LocalDate day(LocalDateTime t) { return t.toLocalDate(); }
    private static boolean inScopeBy(Item i, LocalDate d, LocalDate start) {
        LocalDate c = i.createdAt() == null ? start : day(i.createdAt());
        return !c.isAfter(d);
    }
    private static boolean doneBy(Item i, LocalDate d) { return i.completedAt() != null && !day(i.completedAt()).isAfter(d); }

    /** Remaining work per day against the ideal line, with scope added after the start shown separately. */
    public static Map<String, Object> burndown(SprintFact s, List<Item> items, LocalDate today) {
        LocalDate start = day(s.start());
        LocalDate end = day(s.end());
        if (end.isBefore(start)) end = start;
        boolean capped = ChronoUnit.DAYS.between(start, end) + 1 > MAX_DAYS;
        if (capped) end = start.plusDays(MAX_DAYS - 1);
        int n = (int) (ChronoUnit.DAYS.between(start, end) + 1);
        boolean pts = usesPoints(items);
        boolean over = "COMPLETED".equals(s.status()) || "CANCELLED".equals(s.status());
        LocalDate last = over ? end : (today.isBefore(end) ? today : end);   // before the start, last < start: nothing is drawn as actual
        final LocalDate fStart = start;
        double startScope = items.stream().filter(i -> inScopeBy(i, fStart, fStart)).mapToDouble(i -> w(i, pts)).sum();

        List<Map<String, Object>> days = new ArrayList<>();
        Double remainingNow = null, idealNow = null;
        for (int i = 0; i < n; i++) {
            LocalDate d = start.plusDays(i);
            double scope = 0, done = 0;
            for (Item it : items) {
                if (inScopeBy(it, d, start)) scope += w(it, pts);
                if (doneBy(it, d)) done += w(it, pts);
            }
            double ideal = n == 1 ? 0 : startScope * (1 - i / (double) (n - 1));
            Double remaining = d.isAfter(last) ? null : round1(Math.max(0, scope - done));
            days.add(row("date", d, "remaining", remaining, "ideal", round1(ideal), "scope", round1(scope), "completed", d.isAfter(last) ? null : round1(done)));
            if (remaining != null) { remainingNow = remaining; idealNow = round1(ideal); }
        }
        double finalScope = items.stream().mapToDouble(i -> w(i, pts)).sum();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sprint", row("id", s.id(), "name", s.name(), "status", s.status(), "startDate", start, "endDate", end));
        out.put("unit", pts ? "points" : "tasks");
        out.put("days", days);
        out.put("startScope", round1(startScope));
        out.put("addedScope", round1(Math.max(0, finalScope - startScope)));
        out.put("remaining", remainingNow);
        out.put("pace", remainingNow == null ? null : remainingNow <= idealNow + 1e-9 ? "ON_OR_AHEAD" : "BEHIND");
        out.put("unestimatedTasks", pts ? items.stream().filter(i -> i.points() <= 0).count() : 0L);
        out.put("daysCapped", capped);
        return out;
    }

    /** Committed (scope on the first day), added (later), and completed (done by the last day) per sprint, plus an average. */
    public static Map<String, Object> velocity(List<SprintFact> sprints, Map<String, List<Item>> itemsBySprint, int averageOver) {
        boolean pts = itemsBySprint.values().stream().anyMatch(SprintMetrics::usesPoints);
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Double> finished = new ArrayList<>();
        for (SprintFact s : sprints) {
            List<Item> items = itemsBySprint.getOrDefault(s.id(), List.of());
            LocalDate start = day(s.start()), end = day(s.end());
            boolean estimated = !pts || usesPoints(items);
            double committed = 0, added = 0, completed = 0;
            for (Item i : items) {
                double wt = w(i, pts);
                if (inScopeBy(i, start, start)) committed += wt; else added += wt;
                if (doneBy(i, end)) completed += wt;
            }
            boolean over = "COMPLETED".equals(s.status());
            Map<String, Object> r = row("id", s.id(), "name", s.name(), "status", s.status(), "startDate", start, "endDate", end, "estimated", estimated);
            r.put("committed", estimated ? round1(committed) : null);
            r.put("added", estimated ? round1(added) : null);
            r.put("completed", estimated ? round1(completed) : null);
            r.put("completionRate", estimated && committed + added > 0 ? round1(completed * 100 / (committed + added)) : null);
            r.put("capacity", pts && s.capacityPoints() > 0 ? s.capacityPoints() : null);
            r.put("inProgress", !over && !"CANCELLED".equals(s.status()));
            rows.add(r);
            if (over && estimated) finished.add(completed);
        }
        List<Double> recent = finished.size() > averageOver ? finished.subList(finished.size() - averageOver, finished.size()) : finished;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("unit", pts ? "points" : "tasks");
        out.put("sprints", rows);
        out.put("average", recent.isEmpty() ? null : round1(recent.stream().mapToDouble(Double::doubleValue).average().orElse(0)));
        out.put("averagedOver", recent.size());
        return out;
    }
}
