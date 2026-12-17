package com.prowosma.backend.service;

import com.prowosma.backend.model.Project;
import com.prowosma.backend.model.Task;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class StatusReportBuilderTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 10, 0);

    private static Project project(String id, String name, String status) {
        Project p = new Project();
        p.setId(id);
        p.setName(name);
        p.setStatus(status);
        return p;
    }

    private static Task task(String id, String projectId, String status) {
        Task t = new Task();
        t.setId(id);
        t.setProjectId(projectId);
        t.setStatus(status);
        return t;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> row(Map<String, Object> report, String projectId) {
        return ((List<Map<String, Object>>) report.get("rows")).stream()
                .filter(r -> java.util.Objects.equals(projectId, r.get("projectId"))).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> summary(Map<String, Object> report) {
        return (Map<String, Object>) report.get("summary");
    }

    @Test
    void countsTasksPerStatusPerProjectAndInTotal() {
        List<Project> ps = List.of(project("p1", "Alpha", "ACTIVE"), project("p2", "Beta", "PAUSED"));
        List<Task> ts = List.of(task("1", "p1", "TODO"), task("2", "p1", "IN_PROGRESS"),
                task("3", "p1", "DONE"), task("4", "p2", "todo"));

        Map<String, Object> r = StatusReportBuilder.build(ps, ts, StatusReportBuilder.Filters.none(), NOW);

        assertThat(summary(r)).containsEntry("totalProjects", 2).containsEntry("totalTasks", 4L)
                .containsEntry("inProgressTasks", 1L).containsEntry("completionRate", 25);
        Map<String, Object> alpha = row(r, "p1");
        assertThat(alpha).containsEntry("totalTasks", 3L).containsEntry("doneTasks", 1L).containsEntry("progress", 33);
        assertThat((Map<String, Long>) alpha.get("tasksByStatus"))
                .containsEntry("TODO", 1L).containsEntry("IN_PROGRESS", 1L).containsEntry("DONE", 1L);
        assertThat(r.get("taskStatuses")).isEqualTo(List.of("TODO", "IN_PROGRESS", "DONE"));
    }

    @Test
    void statusSpellingDoesNotSplitGroups() {
        List<Project> ps = List.of(project("p1", "A", "IN PROGRESS"), project("p2", "B", "in_progress"), project("p3", "C", null));
        Map<String, Object> r = StatusReportBuilder.build(ps, List.of(), StatusReportBuilder.Filters.none(), NOW);
        assertThat(r.get("projectsByStatus")).isEqualTo(List.of(
                Map.of("status", "ACTIVE", "count", 1L), Map.of("status", "IN_PROGRESS", "count", 2L)));
    }

    @Test
    void overdueSkipsFinishedWorkWhateverFinishedIsCalled() {
        Task late = task("1", "p1", "IN_PROGRESS");
        late.setDueDate(NOW.minusDays(2));
        Task closedLate = task("2", "p1", "CLOSED");
        closedLate.setDueDate(NOW.minusDays(2));
        Task future = task("3", "p1", "TODO");
        future.setDueDate(NOW.plusDays(2));
        Project p = project("p1", "A", "ACTIVE");
        p.setDueDate(NOW.minusDays(1));
        Project doneProject = project("p2", "B", "DONE");
        doneProject.setDueDate(NOW.minusDays(10));

        Map<String, Object> r = StatusReportBuilder.build(List.of(p, doneProject), List.of(late, closedLate, future),
                StatusReportBuilder.Filters.none(), NOW);

        assertThat(summary(r)).containsEntry("overdueTasks", 1L).containsEntry("overdueProjects", 1L);
        assertThat(row(r, "p1")).containsEntry("overdue", true).containsEntry("overdueTasks", 1L).containsEntry("doneTasks", 1L);
        assertThat(row(r, "p2")).containsEntry("overdue", false);
    }

    @Test
    void projectWithEveryTaskDoneIsNotOverdueEvenIfItsStatusIsStillActive() {
        Project finishedWork = project("p1", "Kabbe Holidays", "ACTIVE");
        finishedWork.setDueDate(NOW.minusDays(9));
        Project empty = project("p2", "Empty", "ACTIVE");
        empty.setDueDate(NOW.minusDays(9));
        Project stillOpen = project("p3", "Open", "ACTIVE");
        stillOpen.setDueDate(NOW.minusDays(9));
        Project dueToday = project("p4", "Today", "ACTIVE");
        dueToday.setDueDate(NOW.minusHours(5));
        List<Task> ts = List.of(task("1", "p1", "DONE"), task("2", "p1", "CLOSED"),
                task("3", "p3", "DONE"), task("4", "p3", "TODO"), task("5", "p4", "TODO"));

        Map<String, Object> r = StatusReportBuilder.build(List.of(finishedWork, empty, stillOpen, dueToday), ts,
                StatusReportBuilder.Filters.none(), NOW);

        assertThat(row(r, "p1")).containsEntry("overdue", false);
        assertThat(row(r, "p2")).containsEntry("overdue", false);
        assertThat(row(r, "p3")).containsEntry("overdue", true);
        assertThat(row(r, "p4")).containsEntry("overdue", false);
        assertThat(summary(r)).containsEntry("overdueProjects", 1L);

        // Filtering the tasks must not make a project look finished (or late).
        Map<String, Object> onlyDone = StatusReportBuilder.build(List.of(stillOpen), ts,
                new StatusReportBuilder.Filters(Set.of(), Set.of("DONE"), Set.of(), null, null, false), NOW);
        assertThat(row(onlyDone, "p3")).containsEntry("overdue", true);
    }

    @Test
    void taskIsBlockedOnlyWhileItsBlockerIsUnfinished() {
        Task blocker = task("b", "p1", "IN_PROGRESS");
        Task waiting = task("w", "p1", "TODO");
        waiting.setBlockedByTaskIds(List.of("b"));
        Task freed = task("f", "p1", "TODO");
        freed.setBlockedByTaskIds(List.of("d"));
        Task doneBlocker = task("d", "p1", "DONE");
        Task unknownBlocker = task("u", "p1", "TODO");
        unknownBlocker.setBlockedByTaskIds(List.of("not-visible"));

        Map<String, Object> r = StatusReportBuilder.build(List.of(project("p1", "A", "ACTIVE")),
                List.of(blocker, waiting, freed, doneBlocker, unknownBlocker), StatusReportBuilder.Filters.none(), NOW);

        assertThat(summary(r)).containsEntry("blockedTasks", 1L);
    }

    @Test
    void filtersNarrowProjectsAndTasks() {
        Project a = project("p1", "A", "ACTIVE");
        a.setCategoryId("c1");
        Project b = project("p2", "B", "PAUSED");
        Task t1 = task("1", "p1", "TODO");
        t1.setPriority("HIGH");
        t1.setAssigneeIds(List.of("Sam@Example.com"));
        Task t2 = task("2", "p1", "TODO");
        t2.setPriority("LOW");
        Task t3 = task("3", "p2", "TODO");

        Map<String, Object> byProjectStatus = StatusReportBuilder.build(List.of(a, b), List.of(t1, t2, t3),
                new StatusReportBuilder.Filters(Set.of("PAUSED"), Set.of(), Set.of(), null, null, false), NOW);
        assertThat(summary(byProjectStatus)).containsEntry("totalProjects", 1).containsEntry("totalTasks", 1L);

        Map<String, Object> byPriorityAndAssignee = StatusReportBuilder.build(List.of(a, b), List.of(t1, t2, t3),
                new StatusReportBuilder.Filters(Set.of(), Set.of(), Set.of("HIGH"), null, "sam@example.com", false), NOW);
        assertThat(summary(byPriorityAndAssignee)).containsEntry("totalTasks", 1L);

        Map<String, Object> byCategory = StatusReportBuilder.build(List.of(a, b), List.of(t1, t2, t3),
                new StatusReportBuilder.Filters(Set.of(), Set.of(), Set.of(), "c1", null, false), NOW);
        assertThat(summary(byCategory)).containsEntry("totalProjects", 1).containsEntry("totalTasks", 2L);
    }

    @Test
    void archivedAndTemplateProjectsAreLeftOutUnlessAsked() {
        Project archived = project("p1", "Old", "DONE");
        archived.setArchived(true);
        Project template = project("p2", "Template", "ACTIVE");
        template.setTemplate(true);
        Project live = project("p3", "Live", "ACTIVE");

        Map<String, Object> hidden = StatusReportBuilder.build(List.of(archived, template, live), List.of(), StatusReportBuilder.Filters.none(), NOW);
        assertThat(summary(hidden)).containsEntry("totalProjects", 1);

        Map<String, Object> shown = StatusReportBuilder.build(List.of(archived, template, live), List.of(),
                new StatusReportBuilder.Filters(Set.of(), Set.of(), Set.of(), null, null, true), NOW);
        assertThat(summary(shown)).containsEntry("totalProjects", 2);
    }

    @Test
    void tasksOfHiddenProjectsAreNotCountedButProjectlessTasksAre() {
        Task orphan = task("1", null, "TODO");
        Task hidden = task("2", "not-visible", "TODO");

        Map<String, Object> r = StatusReportBuilder.build(List.of(project("p1", "A", "ACTIVE")), List.of(orphan, hidden),
                StatusReportBuilder.Filters.none(), NOW);

        assertThat(summary(r)).containsEntry("totalTasks", 1L);
        assertThat(row(r, null)).containsEntry("name", "No project").containsEntry("totalTasks", 1L);
    }

    @Test
    void recentlyDoneCountsOnlyFinishedWorkTouchedInTheLastWeek() {
        Task fresh = task("1", "p1", "DONE");
        fresh.setUpdatedAt(NOW.minusDays(2));
        Task stale = task("2", "p1", "DONE");
        stale.setUpdatedAt(NOW.minusDays(30));
        Task open = task("3", "p1", "TODO");
        open.setUpdatedAt(NOW.minusDays(1));

        Map<String, Object> r = StatusReportBuilder.build(List.of(project("p1", "A", "ACTIVE")), List.of(fresh, stale, open),
                StatusReportBuilder.Filters.none(), NOW);

        assertThat(summary(r)).containsEntry("recentlyDone", 1L);
    }

    @Test
    void parseListNormalisesAndDropsBlanks() {
        assertThat(StatusReportBuilder.parseList("todo, In Progress,,done ")).containsExactly("TODO", "IN_PROGRESS", "DONE");
        assertThat(StatusReportBuilder.parseList(null)).isEmpty();
    }
}
