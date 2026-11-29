package com.prowosma.backend.insights;

import com.prowosma.backend.insights.InsightsMetrics.*;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class InsightsMetricsTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);   // a Sunday
    private static final Window NOV = new Window(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 29));

    /** Builder with sensible defaults so each test only states what matters. */
    private static final class T {
        String id = UUID.randomUUID().toString(), status = "TODO", priority = "MEDIUM", project = "p1";
        LocalDateTime due, created = LocalDateTime.of(2026, 10, 1, 9, 0), completed, started;
        List<String> who = new ArrayList<>(); boolean blocked; List<LocalDateTime> reopened = new ArrayList<>();
        List<LoggedTime> logs = new ArrayList<>();
        T id(String v) { id = v; return this; }
        T status(String v) { status = v; return this; }
        T priority(String v) { priority = v; return this; }
        T project(String v) { project = v; return this; }
        T due(int y, int m, int d) { due = LocalDateTime.of(y, m, d, 17, 0); return this; }
        T created(int y, int m, int d) { created = LocalDateTime.of(y, m, d, 9, 0); return this; }
        T done(int y, int m, int d) { status = "DONE"; completed = LocalDateTime.of(y, m, d, 12, 0); return this; }
        T started(int y, int m, int d) { started = LocalDateTime.of(y, m, d, 12, 0); return this; }
        T who(String... a) { who = new ArrayList<>(List.of(a)); return this; }
        T blocked() { blocked = true; return this; }
        T reopened(int y, int m, int d) { reopened.add(LocalDateTime.of(y, m, d, 12, 0)); return this; }
        T log(int y, int m, int d, int minutes) { logs.add(new LoggedTime(LocalDateTime.of(y, m, d, 10, 0), minutes)); return this; }
        TaskFact build() { return new TaskFact(id, id, project, status, priority, due, created, who, blocked, completed, started, reopened,
                logs.stream().mapToLong(LoggedTime::minutes).sum(), logs); }
    }

    private static List<TaskFact> facts(T... ts) { return Arrays.stream(ts).map(T::build).toList(); }

    @SuppressWarnings("unchecked")
    private static Object get(Map<String, Object> m, String... path) {
        Object cur = m;
        for (String k : path) cur = ((Map<String, Object>) cur).get(k);
        return cur;
    }

    // ── windows and buckets ────────────────────────────────────────────────────

    @Test
    void windowIsWholeDaysInclusiveOfBothEnds() {
        assertThat(NOV.contains(LocalDateTime.of(2026, 11, 1, 0, 0))).isTrue();
        assertThat(NOV.contains(LocalDateTime.of(2026, 11, 29, 23, 59))).isTrue();
        assertThat(NOV.contains(LocalDateTime.of(2026, 11, 30, 0, 0))).isFalse();
        assertThat(NOV.contains(LocalDateTime.of(2026, 10, 31, 23, 59))).isFalse();
        assertThat(NOV.days()).isEqualTo(29);
        assertThat(NOV.previous()).isEqualTo(new Window(LocalDate.of(2026, 10, 3), LocalDate.of(2026, 10, 31)));
    }

    @Test
    void reversedRangeIsSwapped() {
        Window w = new Window(LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 1));
        assertThat(w.from()).isEqualTo(LocalDate.of(2026, 11, 1));
    }

    @Test
    void shortRangesUseMondayWeeksAndLongOnesUseMonths() {
        assertThat(InsightsMetrics.buckets(NOV).get(0)).isEqualTo(LocalDate.of(2026, 10, 26)); // Monday on/before 1 Nov
        assertThat(InsightsMetrics.buckets(NOV)).hasSize(5);
        Window year = new Window(LocalDate.of(2026, 1, 15), LocalDate.of(2026, 11, 29));
        assertThat(InsightsMetrics.weeklyBuckets(year)).isFalse();
        assertThat(InsightsMetrics.buckets(year)).hasSize(11).first().isEqualTo(LocalDate.of(2026, 1, 1));
    }

    @Test
    void createdVsCompletedCountsQuietWeeksAsZeroAndIgnoresUnloggedCompletions() {
        TaskFact noLoggedCompletion = new T().status("DONE").created(2026, 11, 3).build(); // done, but the log never saw it
        List<Map<String, Object>> s = InsightsMetrics.createdVsCompleted(
                List.of(new T().created(2026, 11, 3).done(2026, 11, 10).build(), new T().created(2026, 11, 4).build(), noLoggedCompletion), NOV);
        assertThat(s).hasSize(5);
        assertThat(s.get(1)).containsEntry("created", 3L).containsEntry("completed", 0L);   // week of 2 Nov
        assertThat(s.get(2)).containsEntry("created", 0L).containsEntry("completed", 1L);   // week of 9 Nov
        assertThat(s.get(4)).containsEntry("created", 0L).containsEntry("completed", 0L);
    }

    @Test
    void cancelledWorkIsNotDelivered() {
        TaskFact cancelled = new T().status("CANCELLED").build();
        assertThat(cancelled.completed()).isFalse();
        assertThat(cancelled.open()).isFalse();
        assertThat(InsightsMetrics.isCompleted("Done")).isTrue();
        assertThat(InsightsMetrics.isCompleted("in progress")).isFalse();
    }

    // ── on-time, overdue, cycle time ───────────────────────────────────────────

    @Test
    void onTimeUsesDaysNotHoursAndOnlyCountsCompletedTasksWithADueDate() {
        List<TaskFact> ts = facts(
                new T().due(2026, 11, 10).done(2026, 11, 10),            // same day, after 17:00 doesn't matter: on time
                new T().due(2026, 11, 10).done(2026, 11, 9),             // early
                new T().due(2026, 11, 10).done(2026, 11, 11),            // a day late
                new T().done(2026, 11, 12),                              // no due date: not in the denominator
                new T().due(2026, 11, 10).done(2026, 10, 20),            // completed before the range
                new T().due(2026, 11, 10).status("CANCELLED"));          // cancelled: not delivered
        Map<String, Object> r = InsightsMetrics.onTime(ts, NOV);
        assertThat(r).containsEntry("completedWithDueDate", 3L).containsEntry("onTime", 2L).containsEntry("late", 1L).containsEntry("rate", 66.7);
    }

    @Test
    void onTimeRateIsNullNotZeroWhenNothingQualifies() {
        assertThat(InsightsMetrics.onTime(List.of(), NOV)).containsEntry("rate", null);
    }

    @Test
    void overdueAgingBucketsOpenTasksOnlyAndSkipsToday() {
        List<TaskFact> ts = facts(
                new T().due(2026, 11, 29),                    // due today: not late
                new T().due(2026, 11, 28),                    // 1 day
                new T().due(2026, 11, 22),                    // 7 days
                new T().due(2026, 11, 21),                    // 8 days
                new T().due(2026, 10, 20),                    // 40 days
                new T().due(2026, 8, 1),                      // 120 days
                new T().due(2026, 8, 1).done(2026, 11, 2),    // finished: not counted
                new T());                                     // no due date
        List<Map<String, Object>> a = InsightsMetrics.overdueAging(ts, TODAY);
        assertThat(a.stream().map(m -> m.get("count")).toList()).containsExactly(2L, 1L, 0L, 1L, 1L);
        assertThat(a.stream().map(m -> m.get("bucket")).toList()).isEqualTo(InsightsMetrics.AGING);
    }

    @Test
    void cycleAndLeadTimeUseOnlyTasksWithTheLogEntriesTheyNeed() {
        List<TaskFact> ts = facts(
                new T().created(2026, 11, 1).started(2026, 11, 3).done(2026, 11, 5),    // cycle 2d, lead 4d
                new T().created(2026, 11, 1).started(2026, 11, 2).done(2026, 11, 12),   // cycle 10d, lead 11d
                new T().created(2026, 11, 1).done(2026, 11, 6),                          // never logged as started: lead only (5d)
                new T().created(2026, 11, 1).started(2026, 11, 20).done(2026, 11, 5));   // start after finish: bad data, no cycle
        Map<String, Object> r = InsightsMetrics.cycleTime(ts, NOV);
        assertThat(get(r, "cycle")).isEqualTo(Map.of("n", 2, "medianDays", 2.0, "p85Days", 10.0));
        assertThat(get(r, "lead", "n")).isEqualTo(4);
        assertThat(get(r, "lead", "medianDays")).isEqualTo(4.1);   // 4 days 3 hours, rounded to one decimal
        assertThat(InsightsMetrics.cycleTime(List.of(), NOV).get("cycle")).isEqualTo(new LinkedHashMap<>(Map.of("n", 0)) {{ put("medianDays", null); put("p85Days", null); }});
    }

    @Test
    void percentileIsNearestRank() {
        List<Double> v = List.of(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0);
        assertThat(InsightsMetrics.percentile(v, 50)).isEqualTo(5.0);
        assertThat(InsightsMetrics.percentile(v, 85)).isEqualTo(9.0);
        assertThat(InsightsMetrics.percentile(List.of(7.0), 85)).isEqualTo(7.0);
    }

    @Test
    void flowSnapshotOrdersOpenStatusesBeforeFinished() {
        List<Map<String, Object>> f = InsightsMetrics.flowSnapshot(facts(
                new T().status("DONE"), new T().status("in progress"), new T(), new T().status("TODO"), new T().status("REVIEW")));
        assertThat(f.stream().map(m -> m.get("status")).toList()).containsExactly("TODO", "IN_PROGRESS", "REVIEW", "DONE");
        assertThat(f.get(0)).containsEntry("count", 2L);
    }

    @Test
    void reopenedCountsEventsInsideTheRange() {
        assertThat(InsightsMetrics.reopened(facts(
                new T().reopened(2026, 11, 5).reopened(2026, 11, 20), new T().reopened(2026, 10, 5)), NOV)).isEqualTo(2);
    }

    // ── workload ───────────────────────────────────────────────────────────────

    @Test
    void workloadCountsAMultiAssigneeTaskOncePerPersonButOnceInTheDistinctTotal() {
        List<TaskFact> ts = facts(
                new T().id("a").who("m1", "m2").due(2026, 11, 1),            // overdue, shared
                new T().id("b").who("m1"),
                new T().id("c").who("m2").done(2026, 11, 8),
                new T().id("d").who("m2").done(2026, 9, 8),                  // completed outside the range: ignored
                new T().id("e"));                                            // unassigned: nobody's
        Map<String, Object> r = InsightsMetrics.workload(ts, NOV, TODAY, Map.of("m1", "Asha", "m2", "Ben"));
        @SuppressWarnings("unchecked") List<Map<String, Object>> people = (List<Map<String, Object>>) r.get("people");
        assertThat(people).hasSize(2);
        assertThat(people.get(0)).containsEntry("name", "Asha").containsEntry("open", 2L).containsEntry("overdue", 1L).containsEntry("completed", 0L);
        assertThat(people.get(1)).containsEntry("name", "Ben").containsEntry("open", 1L).containsEntry("overdue", 1L).containsEntry("completed", 1L);
        assertThat(r.get("distinctTasks")).isEqualTo(3);                      // a, b, c — not 4
        assertThat(people.get(0).get("openShare")).isEqualTo(66.7);          // 2 of 3 assigned open slots
    }

    @Test
    void unassignedWorkIsGroupedByProjectPriorityAndAge() {
        Map<String, Object> r = InsightsMetrics.unassigned(facts(
                new T().project("p1").priority("HIGH").created(2026, 11, 27),
                new T().project("p1").priority("LOW").created(2026, 11, 10),
                new T().project("p2").priority("LOW").created(2026, 9, 1),
                new T().project(null).priority("MEDIUM").created(2026, 11, 28),
                new T().who("m1"),                                                 // assigned: not here
                new T().done(2026, 11, 2))                                         // finished: not here
                , TODAY, Map.of("p1", "Alpha", "p2", "Beta"));
        assertThat(r.get("total")).isEqualTo(4L);
        assertThat(r.get("byProject")).isEqualTo(List.of(Map.of("project", "Alpha", "count", 2L), Map.of("project", "Beta", "count", 1L), Map.of("project", "No project", "count", 1L)));
        assertThat(r.get("byPriority")).isEqualTo(List.of(Map.of("priority", "HIGH", "count", 1L), Map.of("priority", "MEDIUM", "count", 1L), Map.of("priority", "LOW", "count", 2L)));
        assertThat(r.get("byAge")).isEqualTo(List.of(Map.of("age", "Under 7 days", "count", 2L), Map.of("age", "7-30 days", "count", 1L), Map.of("age", "Over 30 days", "count", 1L)));
    }

    // ── project health ─────────────────────────────────────────────────────────

    private static ProjectFact project(String id, String status, LocalDate due) {
        return new ProjectFact(id, "Project " + id, status, due == null ? null : due.atTime(9, 0));
    }

    private static String healthOf(Map<String, Object> r, String id) {
        @SuppressWarnings("unchecked") List<Map<String, Object>> rows = (List<Map<String, Object>>) r.get("projects");
        return (String) rows.stream().filter(p -> id.equals(p.get("id"))).findFirst().orElseThrow().get("health");
    }

    @Test
    void projectHealthFollowsTheDocumentedRules() {
        List<ProjectFact> ps = List.of(
                project("late", "ACTIVE", TODAY.minusDays(3)),
                project("blocked", "ACTIVE", TODAY.plusDays(60)),
                project("soon", "ACTIVE", TODAY.plusDays(5)),
                project("slipping", "ACTIVE", TODAY.plusDays(60)),
                project("fine", "ACTIVE", TODAY.plusDays(60)),
                project("paused", "PAUSED", TODAY.minusDays(10)),
                project("done", "ACTIVE", TODAY.minusDays(10)),
                project("flagged-done", "DONE", TODAY.minusDays(10)),
                project("empty", "ACTIVE", TODAY.minusDays(10)));
        List<TaskFact> ts = facts(
                new T().project("late"),
                new T().project("blocked").blocked(), new T().project("blocked").blocked(), new T().project("blocked"),
                new T().project("soon"), new T().project("soon"), new T().project("soon").done(2026, 11, 20),   // 1 of 3 done
                new T().project("slipping").due(2026, 11, 1), new T().project("slipping"), new T().project("slipping"), new T().project("slipping"),
                new T().project("fine").due(2026, 12, 20), new T().project("fine").done(2026, 11, 20),
                new T().project("paused").due(2026, 11, 1),
                new T().project("done").done(2026, 11, 20), new T().project("done").status("CLOSED"));
        Map<String, Object> r = InsightsMetrics.projectHealth(ps, ts, TODAY);
        assertThat(healthOf(r, "late")).isEqualTo("DELAYED");
        assertThat(healthOf(r, "blocked")).isEqualTo("BLOCKED");
        assertThat(healthOf(r, "soon")).isEqualTo("AT_RISK");            // due in 5 days with 33% done
        assertThat(healthOf(r, "slipping")).isEqualTo("AT_RISK");        // 1 of 4 open tasks overdue
        assertThat(healthOf(r, "fine")).isEqualTo("ON_TRACK");
        assertThat(healthOf(r, "paused")).isEqualTo("PAUSED");
        assertThat(healthOf(r, "done")).isEqualTo("COMPLETE");           // status still Active but every task finished
        assertThat(healthOf(r, "flagged-done")).isEqualTo("COMPLETE");
        assertThat(healthOf(r, "empty")).isEqualTo("ON_TRACK");          // nothing in it can be late
    }

    @Test
    void projectsAreListedWorstFirstAndCountsCoverEveryHealthValue() {
        Map<String, Object> r = InsightsMetrics.projectHealth(
                List.of(project("fine", "ACTIVE", null), project("late", "ACTIVE", TODAY.minusDays(1))), facts(new T().project("late"), new T().project("fine")), TODAY);
        @SuppressWarnings("unchecked") List<Map<String, Object>> rows = (List<Map<String, Object>>) r.get("projects");
        assertThat(rows.get(0)).containsEntry("id", "late");
        @SuppressWarnings("unchecked") List<Map<String, Object>> counts = (List<Map<String, Object>>) r.get("counts");
        assertThat(counts.stream().map(c -> c.get("health")).toList()).isEqualTo(InsightsMetrics.HEALTH);
    }

    // ── trends, comparison, privacy ────────────────────────────────────────────

    @Test
    void priorityOverTimeAndLoggedHoursFillEmptyBuckets() {
        List<TaskFact> ts = facts(new T().priority("HIGH").created(2026, 11, 3).log(2026, 11, 4, 90).log(2026, 11, 5, 30),
                new T().priority("low").created(2026, 11, 20).log(2026, 10, 1, 600));
        List<Map<String, Object>> p = InsightsMetrics.createdByPriority(ts, NOV);
        assertThat(p).hasSize(5);
        assertThat(p.get(1)).containsEntry("HIGH", 1L).containsEntry("LOW", 0L);
        assertThat(p.get(3)).containsEntry("LOW", 1L);
        List<Map<String, Object>> h = InsightsMetrics.loggedHours(ts, NOV);
        assertThat(h.get(1)).containsEntry("hours", 2.0);
        assertThat(h.stream().mapToDouble(m -> (Double) m.get("hours")).sum()).isEqualTo(2.0);   // the October log is outside the range
    }

    @Test
    void comparisonHasNoPercentageWhenThereIsNothingToCompareTo() {
        assertThat(InsightsMetrics.compare(12, 8)).containsEntry("changePct", 50.0);
        assertThat(InsightsMetrics.compare(3, 0)).containsEntry("changePct", null);
        assertThat(InsightsMetrics.compare(0, 4)).containsEntry("changePct", -100.0);
    }

    @Test
    void smallGroupsAreSuppressedNotJustHidden() {
        List<Map<String, Object>> rows = new ArrayList<>(List.of(
                new LinkedHashMap<>(Map.of("people", 3L, "days", 12.0)),
                new LinkedHashMap<>(Map.of("people", 5L, "days", 20.0)),
                new LinkedHashMap<>(Map.of("people", 0L, "days", 0.0))));
        int hidden = InsightsMetrics.suppressSmall(rows, "people", 5, "days");
        assertThat(hidden).isEqualTo(1);
        assertThat(rows.get(0)).containsEntry("days", null).containsEntry("people", null).containsEntry("suppressed", true);
        assertThat(rows.get(1)).containsEntry("days", 20.0).doesNotContainKey("suppressed");
        assertThat(rows.get(2)).containsEntry("days", 0.0);
    }

    @Test
    void emptyInputsGiveEmptyResultsNotErrors() {
        assertThat(InsightsMetrics.createdVsCompleted(List.of(), NOV)).hasSize(5);
        assertThat(InsightsMetrics.flowSnapshot(List.of())).isEmpty();
        assertThat(InsightsMetrics.workload(List.of(), NOV, TODAY, Map.of()).get("distinctTasks")).isEqualTo(0);
        assertThat(InsightsMetrics.unassigned(List.of(), TODAY, Map.of()).get("total")).isEqualTo(0L);
        assertThat(InsightsMetrics.projectHealth(List.of(), List.of(), TODAY).get("projects")).isEqualTo(List.of());
    }
}
