package com.prowosma.backend.insights;

import com.prowosma.backend.insights.SprintMetrics.Item;
import com.prowosma.backend.insights.SprintMetrics.SprintFact;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SprintMetricsTest {
    static final LocalDate START = LocalDate.of(2026, 11, 2);          // Monday
    static final LocalDate END = LocalDate.of(2026, 11, 6);            // Friday: 5 days

    private static LocalDateTime at(LocalDate d) { return d.atTime(12, 0); }
    private static SprintFact sprint(String status) { return new SprintFact("s1", "Sprint 1", status, START.atStartOfDay(), END.atTime(17, 0), "p1", 20); }
    private static Item item(String id, int pts, LocalDate created, LocalDate done) { return new Item(id, pts, at(created), done == null ? null : at(done)); }

    @SuppressWarnings("unchecked") private static List<Map<String, Object>> days(Map<String, Object> m) { return (List<Map<String, Object>>) m.get("days"); }

    @Test
    void remainingFallsAsWorkFinishesAndIdealIsAStraightLine() {
        var items = List.of(item("a", 5, START.minusDays(3), START.plusDays(1)), item("b", 3, START.minusDays(3), START.plusDays(3)), item("c", 2, START.minusDays(3), null));
        var r = SprintMetrics.burndown(sprint("COMPLETED"), items, END.plusDays(5));
        assertThat(r).containsEntry("unit", "points").containsEntry("startScope", 10.0);
        var d = days(r);
        assertThat(d).hasSize(5);
        assertThat(d.stream().map(x -> x.get("remaining")).toList()).containsExactly(10.0, 5.0, 5.0, 2.0, 2.0);
        assertThat(d.stream().map(x -> x.get("ideal")).toList()).containsExactly(10.0, 7.5, 5.0, 2.5, 0.0);
        assertThat(r).containsEntry("remaining", 2.0).containsEntry("pace", "BEHIND");
    }

    @Test
    void anActiveSprintDrawsActualOnlyUpToToday() {
        var items = List.of(item("a", 4, START.minusDays(1), START));
        var r = SprintMetrics.burndown(sprint("ACTIVE"), items, START.plusDays(2));
        var d = days(r);
        assertThat(d.get(2).get("remaining")).isEqualTo(0.0);
        assertThat(d.get(3).get("remaining")).isNull();
        assertThat(d.get(4).get("remaining")).isNull();
        assertThat(d.get(4).get("ideal")).isEqualTo(0.0);
        assertThat(r).containsEntry("pace", "ON_OR_AHEAD");
    }

    @Test
    void aSprintThatHasNotStartedHasNoActualLine() {
        var r = SprintMetrics.burndown(sprint("PLANNING"), List.of(item("a", 4, START.minusDays(2), null)), START.minusDays(1));
        assertThat(days(r)).allSatisfy(x -> assertThat(x.get("remaining")).isNull());
        assertThat(r.get("pace")).isNull();
    }

    @Test
    void workCreatedAfterTheStartIsAddedScopeNotHiddenInTheStartingLine() {
        var items = List.of(item("a", 3, START.minusDays(1), null), item("late", 5, START.plusDays(2), null));
        var r = SprintMetrics.burndown(sprint("COMPLETED"), items, END.plusDays(1));
        assertThat(r).containsEntry("startScope", 3.0).containsEntry("addedScope", 5.0);
        assertThat(days(r).get(1).get("remaining")).isEqualTo(3.0);
        assertThat(days(r).get(2).get("remaining")).isEqualTo(8.0);
    }

    @Test
    void withoutEstimatesTheSprintIsMeasuredInTasksAndSaysSo() {
        var items = List.of(item("a", 0, START.minusDays(1), START), item("b", 0, START.minusDays(1), null));
        var r = SprintMetrics.burndown(sprint("COMPLETED"), items, END.plusDays(1));
        assertThat(r).containsEntry("unit", "tasks").containsEntry("startScope", 2.0).containsEntry("remaining", 1.0);
    }

    @Test
    void unestimatedTasksInAPointsSprintAreCountedForTheCaveat() {
        var items = List.of(item("a", 5, START.minusDays(1), null), item("b", 0, START.minusDays(1), null));
        assertThat(SprintMetrics.burndown(sprint("ACTIVE"), items, START)).containsEntry("unestimatedTasks", 1L);
    }

    @Test
    void velocityCountsOnlyWorkFinishedByTheEndOfTheSprint() {
        var s1 = sprint("COMPLETED");
        var items = List.of(item("a", 5, START.minusDays(1), START.plusDays(1)), item("b", 3, START.minusDays(1), END.plusDays(2)), item("c", 2, START.plusDays(1), END));
        var v = SprintMetrics.velocity(List.of(s1), Map.of("s1", items), 6);
        @SuppressWarnings("unchecked") var row = ((List<Map<String, Object>>) v.get("sprints")).get(0);
        assertThat(row).containsEntry("committed", 8.0).containsEntry("added", 2.0).containsEntry("completed", 7.0).containsEntry("completionRate", 70.0);
        assertThat(row).containsEntry("capacity", 20);
        assertThat(v).containsEntry("average", 7.0).containsEntry("averagedOver", 1);
    }

    @Test
    void averageUsesTheLastFinishedSprintsWithEstimatesAndIgnoresActiveOnes() {
        var done1 = new SprintFact("a", "A", "COMPLETED", START.minusDays(28).atStartOfDay(), START.minusDays(22).atTime(9, 0), null, 0);
        var done2 = new SprintFact("b", "B", "COMPLETED", START.minusDays(14).atStartOfDay(), START.minusDays(8).atTime(9, 0), null, 0);
        var active = new SprintFact("c", "C", "ACTIVE", START.atStartOfDay(), END.atTime(9, 0), null, 0);
        var unestimated = new SprintFact("d", "D", "COMPLETED", START.minusDays(40).atStartOfDay(), START.minusDays(34).atTime(9, 0), null, 0);
        var all = Map.of(
                "a", List.of(item("1", 10, START.minusDays(30), START.minusDays(25))),
                "b", List.of(item("2", 4, START.minusDays(16), START.minusDays(10))),
                "c", List.of(item("3", 99, START.minusDays(1), START)),
                "d", List.of(item("4", 0, START.minusDays(41), START.minusDays(36))));
        var v = SprintMetrics.velocity(List.of(unestimated, done1, done2, active), all, 6);
        assertThat(v).containsEntry("unit", "points").containsEntry("average", 7.0).containsEntry("averagedOver", 2);
        @SuppressWarnings("unchecked") var rows = (List<Map<String, Object>>) v.get("sprints");
        assertThat(rows.get(0)).containsEntry("estimated", false).containsEntry("completed", null);
        assertThat(rows.get(3)).containsEntry("inProgress", true);
    }

    @Test
    void emptySprintDoesNotDivideByZero() {
        var v = SprintMetrics.velocity(List.of(sprint("COMPLETED")), Map.of("s1", List.of()), 6);
        @SuppressWarnings("unchecked") var row = ((List<Map<String, Object>>) v.get("sprints")).get(0);
        assertThat(row).containsEntry("completionRate", null);
        assertThat(SprintMetrics.burndown(sprint("COMPLETED"), List.of(), END)).containsEntry("startScope", 0.0);
    }
}
