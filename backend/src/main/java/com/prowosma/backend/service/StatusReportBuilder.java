package com.prowosma.backend.service;

import com.prowosma.backend.model.Project;
import com.prowosma.backend.model.Task;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Builds the consolidated "status overview" report: projects and tasks grouped by status, one row per
 * project with its task counts per status, plus overdue / blocked counts.
 *
 * Pure (no database, no request state): the caller passes in the projects and tasks the person is allowed
 * to see, so the access rules stay in {@link VisibilityService} and this class stays easy to test.
 * "Finished" always means {@link Task#isFinished}, so progress, overdue and the status counts agree.
 */
public final class StatusReportBuilder {

    private StatusReportBuilder() {}

    /** Empty sets mean "no filter". Status values are compared case-insensitively, spaces treated as underscores. */
    public record Filters(Set<String> projectStatuses, Set<String> taskStatuses, Set<String> priorities,
                          String categoryId, String assignee, boolean includeArchived) {
        public static Filters none() {
            return new Filters(Set.of(), Set.of(), Set.of(), null, null, false);
        }
    }

    private static final List<String> TASK_ORDER = List.of("TODO", "IN_PROGRESS", "IN_REVIEW", "REVIEW", "BLOCKED");
    private static final List<String> PROJECT_ORDER = List.of("PLANNING", "ACTIVE", "IN_PROGRESS", "PAUSED", "ON_HOLD");
    private static final int RECENT_DAYS = 7;

    /** "In progress", "IN PROGRESS" and "in_progress" are the same status. Null/blank becomes the given default. */
    public static String normalize(String status, String fallback) {
        if (status == null || status.isBlank()) return fallback;
        return status.trim().toUpperCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
    }

    /** Parses a comma-separated query value into normalised, non-empty statuses. */
    public static Set<String> parseList(String csv) {
        if (csv == null || csv.isBlank()) return Set.of();
        Set<String> out = new LinkedHashSet<>();
        for (String part : csv.split(",")) {
            String v = normalize(part, "");
            if (!v.isEmpty()) out.add(v);
        }
        return out;
    }

    public static Map<String, Object> build(List<Project> projects, List<Task> tasks, Filters f, LocalDateTime now) {
        Filters filters = f == null ? Filters.none() : f;
        LocalDateTime recentCutoff = now.minusDays(RECENT_DAYS);

        // Which projects are in the report.
        Map<String, Project> shown = new LinkedHashMap<>();
        for (Project p : projects) {
            if (p == null || p.getId() == null) continue;
            if (p.isTemplate()) continue;
            if (p.isArchived() && !filters.includeArchived()) continue;
            if (!filters.projectStatuses().isEmpty()
                    && !filters.projectStatuses().contains(normalize(p.getStatus(), "ACTIVE"))) continue;
            if (filters.categoryId() != null && !filters.categoryId().isBlank()
                    && !filters.categoryId().equals(p.getCategoryId())) continue;
            shown.put(p.getId(), p);
        }

        // A task is blocked when something that blocks it is still unfinished.
        Map<String, Task> byId = new HashMap<>();
        for (Task t : tasks) if (t != null && t.getId() != null) byId.put(t.getId(), t);

        // A project can only be late while something in it is still open, whatever filters are applied to the tasks.
        Set<String> hasOpenTask = new HashSet<>();
        for (Task t : tasks) {
            if (t != null && t.getProjectId() != null && shown.containsKey(t.getProjectId())
                    && !Task.isFinished(normalize(t.getStatus(), "TODO"))) hasOpenTask.add(t.getProjectId());
        }

        Map<String, Row> rows = new LinkedHashMap<>();
        for (Project p : shown.values()) rows.put(p.getId(), new Row(p));
        Row noProject = new Row(null);

        Map<String, Long> taskStatusTotals = new HashMap<>();
        long overdueTasks = 0, blockedTasks = 0, recentlyDone = 0, inProgress = 0, totalTasks = 0, doneTasks = 0;

        for (Task t : tasks) {
            if (t == null) continue;
            String pid = t.getProjectId();
            Row row;
            if (pid == null || pid.isBlank()) row = noProject;
            else {
                row = rows.get(pid);
                if (row == null) continue; // project hidden, filtered out or gone
            }
            String status = normalize(t.getStatus(), "TODO");
            if (!filters.taskStatuses().isEmpty() && !filters.taskStatuses().contains(status)) continue;
            if (!filters.priorities().isEmpty() && !filters.priorities().contains(normalize(t.getPriority(), "MEDIUM"))) continue;
            if (filters.assignee() != null && !filters.assignee().isBlank() && !assignedTo(t, filters.assignee())) continue;

            boolean finished = Task.isFinished(status);
            boolean overdue = !finished && t.getDueDate() != null && t.getDueDate().isBefore(now);
            boolean blocked = !finished && isBlocked(t, byId);

            row.total++;
            row.byStatus.merge(status, 1L, Long::sum);
            taskStatusTotals.merge(status, 1L, Long::sum);
            totalTasks++;
            if (finished) {
                row.done++;
                doneTasks++;
                if (t.getUpdatedAt() != null && t.getUpdatedAt().isAfter(recentCutoff)) recentlyDone++;
            }
            if ("IN_PROGRESS".equals(status)) inProgress++;
            if (overdue) { row.overdue++; overdueTasks++; }
            if (blocked) { row.blocked++; blockedTasks++; }
        }

        Map<String, Long> projectStatusTotals = new HashMap<>();
        long overdueProjects = 0;
        List<Map<String, Object>> rowOut = new ArrayList<>();
        for (Row r : rows.values()) {
            String ps = normalize(r.project.getStatus(), "ACTIVE");
            projectStatusTotals.merge(ps, 1L, Long::sum);
            // Same rule as the Projects page: by day, not finished, and (new) not when every task is already done or there are none.
            boolean projectOverdue = !Task.isFinished(ps) && hasOpenTask.contains(r.project.getId())
                    && r.project.getDueDate() != null && r.project.getDueDate().toLocalDate().isBefore(now.toLocalDate());
            if (projectOverdue) overdueProjects++;
            rowOut.add(r.toMap(ps, projectOverdue));
        }
        rowOut.sort(Comparator.comparing(m -> String.valueOf(m.get("name")).toLowerCase(Locale.ROOT)));
        if (noProject.total > 0) rowOut.add(noProject.toMap(null, false));

        List<String> orderedTaskStatuses = orderStatuses(taskStatusTotals.keySet(), TASK_ORDER);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalProjects", rows.size());
        summary.put("totalTasks", totalTasks);
        summary.put("inProgressTasks", inProgress);
        summary.put("overdueTasks", overdueTasks);
        summary.put("blockedTasks", blockedTasks);
        summary.put("overdueProjects", overdueProjects);
        summary.put("recentlyDone", recentlyDone);
        summary.put("completionRate", totalTasks == 0 ? 0 : (int) (doneTasks * 100 / totalTasks));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generatedAt", now);
        out.put("summary", summary);
        out.put("projectsByStatus", counts(projectStatusTotals, orderStatuses(projectStatusTotals.keySet(), PROJECT_ORDER)));
        out.put("tasksByStatus", counts(taskStatusTotals, orderedTaskStatuses));
        out.put("taskStatuses", orderedTaskStatuses);
        out.put("rows", rowOut);
        return out;
    }

    private static boolean assignedTo(Task t, String who) {
        if (t.getAssigneeIds() == null) return false;
        for (String a : t.getAssigneeIds()) if (a != null && a.equalsIgnoreCase(who.trim())) return true;
        return false;
    }

    private static boolean isBlocked(Task t, Map<String, Task> byId) {
        if (t.getBlockedByTaskIds() == null) return false;
        for (String id : t.getBlockedByTaskIds()) {
            Task blocker = byId.get(id);
            if (blocker != null && !Task.isFinished(blocker.getStatus())) return true;
        }
        return false;
    }

    /** Open statuses in their usual order, other open statuses alphabetically, finished statuses last. */
    static List<String> orderStatuses(Collection<String> statuses, List<String> usual) {
        List<String> list = new ArrayList<>(statuses);
        list.sort(Comparator
                .comparingInt((String s) -> Task.isFinished(s) ? 2 : 0)
                .thenComparingInt(s -> { int i = usual.indexOf(s); return i < 0 ? usual.size() : i; })
                .thenComparing(Comparator.naturalOrder()));
        return list;
    }

    private static List<Map<String, Object>> counts(Map<String, Long> totals, List<String> order) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String s : order) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("status", s);
            m.put("count", totals.getOrDefault(s, 0L));
            out.add(m);
        }
        return out;
    }

    private static final class Row {
        final Project project; // null = tasks that belong to no project
        long total, done, overdue, blocked;
        final Map<String, Long> byStatus = new LinkedHashMap<>();

        Row(Project project) { this.project = project; }

        Map<String, Object> toMap(String status, boolean projectOverdue) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("projectId", project == null ? null : project.getId());
            m.put("name", project == null ? "No project" : project.getName());
            m.put("status", status);
            m.put("color", project == null ? null : project.getColor());
            m.put("category", project == null ? null : project.getCategory());
            m.put("dueDate", project == null ? null : project.getDueDate());
            m.put("archived", project != null && project.isArchived());
            m.put("overdue", projectOverdue);
            m.put("totalTasks", total);
            m.put("doneTasks", done);
            m.put("overdueTasks", overdue);
            m.put("blockedTasks", blocked);
            m.put("progress", total == 0 ? 0 : (int) (done * 100 / total));
            m.put("tasksByStatus", byStatus);
            return m;
        }
    }
}
