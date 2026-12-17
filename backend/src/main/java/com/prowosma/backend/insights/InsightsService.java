package com.prowosma.backend.insights;

import com.prowosma.backend.attendance.app.AttendanceFeature;
import com.prowosma.backend.attendance.app.AttendanceService;
import com.prowosma.backend.attendance.model.AttendanceRequest;
import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.insights.InsightsMetrics.*;
import com.prowosma.backend.model.*;
import com.prowosma.backend.repository.*;
import com.prowosma.backend.service.GoalService;
import com.prowosma.backend.service.VisibilityService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static com.prowosma.backend.insights.InsightsMetrics.*;

/**
 * Loads what the signed-in person may see (workspace + {@link VisibilityService}), turns it into
 * {@link TaskFact}s and hands the maths to {@link InsightsMetrics}. Every query is scoped to the workspace
 * from {@link WorkspaceContext}; nothing here reads another workspace's data.
 */
@Service
public class InsightsService {

    /** Most tasks one report will read. Beyond it the report says it is partial instead of silently using a sample. */
    static final int MAX_TASKS = 20_000;
    static final int MAX_PROJECTS = 5_000;
    static final int MAX_LOG_ENTRIES = 200_000;
    private static final int PAGE = 500;

    private final WorkspaceContext workspace;
    private final VisibilityService visibility;
    private final TaskRepository tasks;
    private final ProjectRepository projects;
    private final GoalService goals;
    private final RaidRepository raid;
    private final ReleaseRepository releases;
    private final SprintRepository sprints;
    private final TeamMemberRepository members;
    private final UserGroupRepository groups;
    private final MongoTemplate mongo;
    private final AttendanceService attendance;
    private final AttendanceFeature attendanceFeature;
    private final int minGroupSize;

    public InsightsService(WorkspaceContext workspace, VisibilityService visibility, TaskRepository tasks, ProjectRepository projects,
                           GoalService goals, RaidRepository raid, ReleaseRepository releases, SprintRepository sprints,
                           TeamMemberRepository members, UserGroupRepository groups, MongoTemplate mongo,
                           AttendanceService attendance, AttendanceFeature attendanceFeature,
                           @Value("${app.reports.min-group-size:5}") int minGroupSize) {
        this.workspace = workspace; this.visibility = visibility; this.tasks = tasks; this.projects = projects; this.goals = goals;
        this.raid = raid; this.releases = releases; this.sprints = sprints; this.members = members; this.groups = groups;
        this.mongo = mongo; this.attendance = attendance; this.attendanceFeature = attendanceFeature;
        this.minGroupSize = Math.max(2, minGroupSize);
    }

    /** What the person asked for. Blank values mean "all". */
    public record Filters(Window window, String projectId, String teamId, Set<String> priorities, Set<String> statuses) {}

    /** Everything a section needs, loaded once. */
    private record Data(String org, LocalDateTime now, Filters filters, List<TaskFact> facts, List<ProjectFact> projects,
                        Map<String, String> projectNames, Map<String, String> memberNames, Map<String, String> goalByTask,
                        Map<String, Task> taskById, Map<String, Object> quality) {}

    // ── sections ─────────────────────────────────────────────────────────────────

    public Map<String, Object> overview(Filters f) {
        Data d = load(f);
        LocalDate today = d.now().toLocalDate();
        Window w = f.window(), prev = w.previous();
        List<TaskFact> all = d.facts();

        Map<String, Object> kpis = new LinkedHashMap<>();
        kpis.put("openTasks", all.stream().filter(TaskFact::open).count());
        kpis.put("overdueTasks", all.stream().filter(t -> isOverdue(t, today)).count());
        kpis.put("completed", compare(completedIn(all, w), completedIn(all, prev)));
        kpis.put("created", compare(createdIn(all, w), createdIn(all, prev)));
        kpis.put("onTime", onTime(all, w));

        Map<String, Object> out = base(d, "overview");
        out.put("kpis", kpis);
        out.put("projectHealth", projectHealth(d.projects(), all, today));
        out.put("throughput", createdVsCompleted(all, w));
        out.put("upcoming", upcoming(d, today));
        out.put("risks", risks(d, today));
        out.put("openByProject", openByProject(all, d.projectNames()));
        out.put("openByTeam", openByTeam(all));
        out.put("goals", goalSummary(d));
        return out;
    }

    public Map<String, Object> delivery(Filters f) {
        Data d = load(f);
        LocalDate today = d.now().toLocalDate();
        Window w = f.window();
        List<TaskFact> all = d.facts();
        Map<String, Object> out = base(d, "delivery");
        out.put("throughput", createdVsCompleted(all, w));
        out.put("onTime", onTime(all, w));
        out.put("onTimePrevious", onTime(all, w.previous()));
        out.put("overdueAging", overdueAging(all, today));
        out.put("cycleTime", cycleTime(all, w));
        out.put("flow", flowSnapshot(all));
        out.put("reopened", row("count", reopened(all, w), "previous", reopened(all, w.previous())));
        out.put("blocked", row("count", all.stream().filter(t -> t.open() && t.blocked()).count()));
        out.put("priorityOverTime", createdByPriority(all, w));
        out.put("loggedHours", loggedHours(all, w));
        out.put("projectHealth", projectHealth(d.projects(), all, today));
        return out;
    }

    public Map<String, Object> workload(Filters f) {
        Data d = load(f);
        LocalDate today = d.now().toLocalDate();
        Map<String, Object> out = base(d, "workload");
        out.putAll(InsightsMetrics.workload(d.facts(), f.window(), today, d.memberNames()));
        out.put("unassigned", unassigned(d.facts(), today, d.projectNames()));
        out.put("waitingOnOthers", row("count", d.facts().stream().filter(t -> t.open() && t.blocked()).count()));
        return out;
    }

    public Map<String, Object> goalsSection(Filters f) {
        Data d = load(f);
        Map<String, Object> out = base(d, "goals");
        out.put("summary", goalSummary(d));
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, long[]> linked = new HashMap<>();   // done, total
        for (TaskFact t : d.facts()) {
            String g = d.goalByTask().get(t.id());
            if (g == null) continue;
            long[] c = linked.computeIfAbsent(g, k -> new long[2]);
            c[1]++;
            if (t.completed()) c[0]++;
        }
        for (Goal g : visibleGoals()) {
            Map<String, Object> r = row("id", g.getId(), "title", g.getTitle(), "status", norm(g.getStatus(), "ACTIVE"), "level", g.getLevel(),
                    "owner", g.getOwner(), "quarter", g.getQuarter(), "progress", g.getProgress(), "confidence", g.getConfidence());
            r.put("targetDate", g.getTargetDate());
            long[] c = linked.getOrDefault(g.getId(), new long[2]);
            r.put("linkedTasks", c[1]);
            r.put("linkedTasksDone", c[0]);
            List<Goal.ConfidenceEntry> hist = g.getConfidenceHistory() == null ? List.of() : g.getConfidenceHistory();
            r.put("confidenceTrend", hist.stream().filter(e -> e.getRecordedAt() != null)
                    .sorted(Comparator.comparing(Goal.ConfidenceEntry::getRecordedAt))
                    .skip(Math.max(0, hist.size() - 8))
                    .map(e -> row("at", e.getRecordedAt(), "value", e.getValue())).toList());
            LocalDateTime last = g.getCheckIns() == null ? null : g.getCheckIns().stream().map(Goal.CheckIn::getCreatedAt).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
            r.put("lastCheckIn", last);
            r.put("daysSinceCheckIn", last == null ? null : ChronoUnit.DAYS.between(last.toLocalDate(), d.now().toLocalDate()));
            rows.add(r);
        }
        rows.sort(Comparator.comparing((Map<String, Object> r) -> "ACTIVE".equals(r.get("status")) ? 0 : 1)
                .thenComparing(r -> String.valueOf(r.get("title")).toLowerCase(Locale.ROOT)));
        out.put("goals", rows);
        return out;
    }

    /** Agile view: burndown for one sprint and velocity across recent sprints. Only the project filter applies (a status or priority filter would hollow out a sprint). */
    public Map<String, Object> sprintsSection(Filters f, String sprintId) {
        Data d = load(new Filters(f.window(), f.projectId(), null, Set.of(), Set.of()));
        LocalDate today = d.now().toLocalDate();
        Map<String, Object> out = base(d, "sprints");
        out.remove("window");
        String pid = f.projectId();
        List<Sprint> all = new ArrayList<>();
        long undated = 0;
        for (Sprint sp : sprints.findByOrganizationId(d.org())) {
            if (pid != null && !pid.isBlank() && !pid.equals(sp.getProjectId())) continue;
            if (sp.getProjectId() != null && !d.projectNames().containsKey(sp.getProjectId())) continue;   // a project the person can't see
            if (sp.getStartDate() == null || sp.getEndDate() == null) { undated++; continue; }
            all.add(sp);
        }
        all.sort(Comparator.comparing(Sprint::getEndDate));
        Map<String, List<SprintMetrics.Item>> items = new HashMap<>();
        Map<String, TaskFact> factById = new HashMap<>();
        d.facts().forEach(t -> factById.put(t.id(), t));
        long doneNoDate = 0;
        for (Sprint sp : all) {
            Set<String> ids = new LinkedHashSet<>(sp.getTaskIds() == null ? List.of() : sp.getTaskIds());
            d.taskById().values().stream().filter(t -> sp.getId() != null && sp.getId().equals(t.getSprintId())).forEach(t -> ids.add(t.getId()));
            List<SprintMetrics.Item> list = new ArrayList<>();
            for (String id : ids) {
                Task t = d.taskById().get(id);           // only tasks the person may see
                if (t == null) continue;
                TaskFact fact = factById.get(id);
                boolean done = isCompleted(t.getStatus());
                if (fact == null) continue;
                if (done && fact.completedAt() == null) { doneNoDate++; continue; }
                list.add(new SprintMetrics.Item(id, t.getStoryPoints() == null ? 0 : Math.max(0, t.getStoryPoints()), t.getCreatedAt(), done ? fact.completedAt() : null));
            }
            items.put(sp.getId(), list);
        }
        List<SprintMetrics.SprintFact> facts = all.stream().map(sp -> new SprintMetrics.SprintFact(sp.getId(), sp.getName(), norm(sp.getStatus(), "PLANNING"),
                sp.getStartDate(), sp.getEndDate(), sp.getProjectId(), sp.getCapacityPoints())).toList();
        List<SprintMetrics.SprintFact> recent = facts.stream().filter(x -> !x.start().toLocalDate().isAfter(today)).toList();
        recent = recent.size() > VELOCITY_SPRINTS ? recent.subList(recent.size() - VELOCITY_SPRINTS, recent.size()) : recent;

        SprintMetrics.SprintFact chosen = null;
        if (sprintId != null && !sprintId.isBlank()) chosen = facts.stream().filter(x -> sprintId.equals(x.id())).findFirst().orElse(null);
        if (chosen == null) chosen = facts.stream().filter(x -> "ACTIVE".equals(x.status())).max(Comparator.comparing(SprintMetrics.SprintFact::start)).orElse(null);
        if (chosen == null) chosen = facts.stream().filter(x -> !x.start().toLocalDate().isAfter(today)).reduce((a, b) -> b).orElse(null);
        if (chosen == null && !facts.isEmpty()) chosen = facts.get(0);

        List<Map<String, Object>> list = new ArrayList<>();
        for (int i = facts.size() - 1; i >= 0; i--) {
            SprintMetrics.SprintFact x = facts.get(i);
            list.add(row("id", x.id(), "name", x.name(), "status", x.status(), "startDate", x.start().toLocalDate(), "endDate", x.end().toLocalDate()));
        }
        out.put("sprints", list);
        out.put("selected", chosen == null ? null : chosen.id());
        out.put("burndown", chosen == null ? null : SprintMetrics.burndown(chosen, items.getOrDefault(chosen.id(), List.of()), today));
        out.put("velocity", SprintMetrics.velocity(recent, items, 6));
        @SuppressWarnings("unchecked") Map<String, Object> quality = (Map<String, Object>) out.get("dataQuality");
        @SuppressWarnings("unchecked") List<String> notes = new ArrayList<>((List<String>) quality.get("notes"));
        if (undated > 0) notes.add(undated + " sprint(s) have no start or end date and are left out.");
        if (doneNoDate > 0) notes.add(doneNoDate + " finished sprint task(s) have no completion date in the activity log and are left out of the sprint charts.");
        Map<String, Object> q = new LinkedHashMap<>(quality);
        q.put("notes", notes);
        out.put("dataQuality", q);
        return out;
    }

    static final int VELOCITY_SPRINTS = 8;

    /** Admin / HR only (the attendance module's own rule). Aggregates only, with small groups suppressed. */
    public Map<String, Object> people(Filters f, String callerEmail) {
        String org = workspace.getWorkspaceId();
        AttendanceService.Caller caller = attendance.caller(org, callerEmail);
        if (!caller.admin()) throw new SecurityException("People reports are limited to workspace admins and HR.");

        Window w = f.window();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("section", "people");
        out.put("asOf", LocalDateTime.now());
        out.put("window", row("from", w.from(), "to", w.to(), "bucket", weeklyBuckets(w) ? "week" : "month"));
        out.put("definitions", PEOPLE_DEFINITIONS);
        out.put("minGroupSize", minGroupSize);

        List<TeamMember> all = members.findByOrganizationId(org);
        Map<String, Object> headcount = new LinkedHashMap<>();
        if (all.size() < minGroupSize) {
            headcount.put("suppressed", true);
            headcount.put("reason", "The workspace has fewer than " + minGroupSize + " members, so counts could point at individuals.");
        } else {
            List<Map<String, Object>> added = new ArrayList<>();
            boolean weekly = weeklyBuckets(w);
            Map<LocalDate, Long> m = new LinkedHashMap<>();
            for (LocalDate b : buckets(w)) m.put(b, 0L);
            for (TeamMember t : all) if (w.contains(t.getCreatedAt())) m.merge(bucketStart(t.getCreatedAt().toLocalDate(), weekly), 1L, Long::sum);
            m.forEach((b, c) -> added.add(row("bucket", b, "count", c)));
            headcount.put("total", all.size());
            headcount.put("added", added);
        }
        out.put("members", headcount);

        Map<String, Object> leave = new LinkedHashMap<>();
        if (!attendanceFeature.isOn(org)) {
            leave.put("available", false);
            leave.put("reason", "Attendance and leave tracking is switched off for this workspace.");
        } else {
            leave.putAll(leave(org, w));
        }
        out.put("leave", leave);
        out.put("unavailable", PEOPLE_UNAVAILABLE);
        return out;
    }

    private Map<String, Object> leave(String org, Window w) {
        Query q = new Query(Criteria.where("organizationId").is(org).and("kind").is("LEAVE").and("status").is("APPROVED")
                .and("fromDate").gte(w.from().toString()).lte(w.to().toString()));
        List<AttendanceRequest> reqs = mongo.find(q, AttendanceRequest.class);
        boolean weekly = weeklyBuckets(w);
        Map<LocalDate, Set<String>> peopleByBucket = new TreeMap<>(); Map<LocalDate, Double> daysByBucket = new TreeMap<>();
        Map<String, Set<String>> peopleByType = new TreeMap<>(); Map<String, Double> daysByType = new TreeMap<>();
        for (LocalDate b : buckets(w)) { peopleByBucket.put(b, new HashSet<>()); daysByBucket.put(b, 0.0); }
        for (AttendanceRequest r : reqs) {
            LocalDate from;
            try { from = LocalDate.parse(r.getFromDate()); } catch (RuntimeException e) { continue; }
            LocalDate b = bucketStart(from, weekly);
            String who = r.getEmail() == null ? "" : r.getEmail().toLowerCase(Locale.ROOT);
            String type = r.getLeaveType() == null || r.getLeaveType().isBlank() ? "Other" : r.getLeaveType();
            peopleByBucket.computeIfAbsent(b, k -> new HashSet<>()).add(who);
            daysByBucket.merge(b, r.getDays(), Double::sum);
            peopleByType.computeIfAbsent(type, k -> new HashSet<>()).add(who);
            daysByType.merge(type, r.getDays(), Double::sum);
        }
        List<Map<String, Object>> byBucket = new ArrayList<>(), byType = new ArrayList<>();
        peopleByBucket.forEach((b, p) -> byBucket.add(row("bucket", b, "people", (long) p.size(), "days", round1(daysByBucket.getOrDefault(b, 0.0)))));
        peopleByType.forEach((t, p) -> byType.add(row("type", t, "people", (long) p.size(), "days", round1(daysByType.getOrDefault(t, 0.0)))));
        int hidden = suppressSmall(byBucket, "people", minGroupSize, "days") + suppressSmall(byType, "people", minGroupSize, "days");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", true);
        out.put("byPeriod", byBucket);
        out.put("byType", byType);
        out.put("suppressedGroups", hidden);
        out.put("requests", reqs.size());
        return out;
    }

    // ── drill-down ───────────────────────────────────────────────────────────────

    public static final Set<String> RECORD_METRICS = Set.of("open", "overdue", "completed", "created", "unassigned", "blocked",
            "ontime", "late", "reopened");

    /** The tasks behind a number, for the same filters, newest first. Only tasks the person may see. */
    public Map<String, Object> records(Filters f, String metric, int page, int size) {
        if (!RECORD_METRICS.contains(metric)) throw new IllegalArgumentException("Unknown metric: " + metric);
        Data d = load(f);
        LocalDate today = d.now().toLocalDate();
        Window w = f.window();
        Predicate<TaskFact> p = switch (metric) {
            case "open" -> TaskFact::open;
            case "overdue" -> t -> isOverdue(t, today);
            case "completed" -> t -> t.completed() && t.completedAt() != null && w.contains(t.completedAt());
            case "created" -> t -> w.contains(t.createdAt());
            case "unassigned" -> t -> t.open() && t.assignees().isEmpty();
            case "blocked" -> t -> t.open() && t.blocked();
            case "ontime" -> t -> t.completed() && t.completedAt() != null && t.dueDate() != null && w.contains(t.completedAt())
                    && !t.completedAt().toLocalDate().isAfter(t.dueDate().toLocalDate());
            case "late" -> t -> t.completed() && t.completedAt() != null && t.dueDate() != null && w.contains(t.completedAt())
                    && t.completedAt().toLocalDate().isAfter(t.dueDate().toLocalDate());
            default -> t -> t.reopenedAt().stream().anyMatch(w::contains);
        };
        List<TaskFact> hits = d.facts().stream().filter(p)
                .sorted(Comparator.comparing((TaskFact t) -> Optional.ofNullable(t.completedAt()).orElse(t.createdAt() == null ? LocalDateTime.MIN : t.createdAt())).reversed())
                .toList();
        int s = Math.max(1, Math.min(size, 100)), pg = Math.max(0, page);
        List<Map<String, Object>> rows = hits.stream().skip((long) pg * s).limit(s).map(t -> {
            Map<String, Object> r = row("id", t.id(), "title", t.title(), "status", norm(t.status(), "TODO"), "priority", norm(t.priority(), "MEDIUM"),
                    "project", t.projectId() == null ? null : d.projectNames().get(t.projectId()), "projectId", t.projectId());
            r.put("dueDate", t.dueDate());
            r.put("completedAt", t.completedAt());
            r.put("assignees", t.assignees().stream().map(a -> d.memberNames().getOrDefault(a, "Unknown member")).toList());
            return r;
        }).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("metric", metric);
        out.put("total", hits.size());
        out.put("page", pg);
        out.put("size", s);
        out.put("rows", rows);
        out.put("asOf", d.now());
        return out;
    }

    // ── loading ──────────────────────────────────────────────────────────────────

    private Data load(Filters f) {
        String org = workspace.getWorkspaceId();
        if (org == null || org.isBlank()) throw new SecurityException("No workspace");
        LocalDateTime now = LocalDateTime.now();

        // Projects the person can see (templates and archived ones are not delivery work).
        List<Project> visibleProjects = new ArrayList<>();
        for (int i = 0; visibleProjects.size() < MAX_PROJECTS; i++) {
            Page<Project> page = projects.findByOrganizationId(org, PageRequest.of(i, PAGE));
            visibleProjects.addAll(visibility.filterProjects(page.getContent()));
            if (!page.hasNext()) break;
        }
        visibleProjects.removeIf(p -> p.isTemplate() || p.isArchived());
        Set<String> projectIds = visibleProjects.stream().map(Project::getId).collect(Collectors.toSet());
        Map<String, String> projectNames = new LinkedHashMap<>();
        visibleProjects.forEach(p -> projectNames.put(p.getId(), p.getName()));

        // Tasks the person can see, in pages, up to a cap. The cap is reported, never hidden.
        List<Task> visibleTasks = new ArrayList<>();
        boolean truncated = false;
        for (int i = 0; ; i++) {
            Page<Task> page = tasks.findByOrganizationId(org, PageRequest.of(i, PAGE));
            visibleTasks.addAll(visibility.filterTasks(page.getContent()));
            if (!page.hasNext()) break;
            if (visibleTasks.size() >= MAX_TASKS) { truncated = true; break; }
        }
        visibleTasks.removeIf(t -> t.getProjectId() != null && !projectIds.contains(t.getProjectId()));
        Map<String, Task> byId = new HashMap<>();
        visibleTasks.forEach(t -> { if (t.getId() != null) byId.put(t.getId(), t); });

        Map<String, String> memberNames = new HashMap<>();
        Map<String, String> idByEmail = new HashMap<>();
        for (TeamMember m : members.findByOrganizationId(org)) {
            memberNames.put(m.getId(), m.getName() != null && !m.getName().isBlank() ? m.getName() : m.getEmail());
            if (m.getEmail() != null) idByEmail.put(m.getEmail().toLowerCase(Locale.ROOT), m.getId());
        }

        // Status history from the activity log: when work finished, started, or was reopened.
        LocalDateTime since = f.window().previous().start().minusDays(120);
        Query q = new Query(Criteria.where("organizationId").is(org).and("entityType").is("TASK")
                .and("action").in("TASK_COMPLETED", "TASK_STATUS_CHANGED").and("createdAt").gte(since))
                .with(Sort.by(Sort.Direction.ASC, "createdAt")).limit(MAX_LOG_ENTRIES);
        q.fields().include("entityId", "action", "oldValue", "newValue", "createdAt");
        List<ActivityLog> logs = mongo.find(q, ActivityLog.class);
        boolean logsTruncated = logs.size() >= MAX_LOG_ENTRIES;
        Map<String, List<ActivityLog>> logsByTask = new HashMap<>();
        for (ActivityLog l : logs) if (l.getEntityId() != null) logsByTask.computeIfAbsent(l.getEntityId(), k -> new ArrayList<>()).add(l);

        Set<String> teamMemberIds = null;
        if (f.teamId() != null && !f.teamId().isBlank()) {
            teamMemberIds = new HashSet<>();
            for (UserGroup g : groups.findByOrganizationId(org)) {
                if (!f.teamId().equals(g.getId()) || g.getMemberEmails() == null) continue;
                for (String e : g.getMemberEmails()) { String id = idByEmail.get(e == null ? "" : e.toLowerCase(Locale.ROOT)); if (id != null) teamMemberIds.add(id); }
            }
        }

        List<TaskFact> facts = new ArrayList<>();
        Map<String, String> goalByTask = new HashMap<>();
        long doneNoDate = 0, doneTotal = 0;
        for (Task t : visibleTasks) {
            if (f.projectId() != null && !f.projectId().isBlank() && !f.projectId().equals(t.getProjectId())) continue;
            String st = norm(t.getStatus(), "TODO");
            if (!f.statuses().isEmpty() && !f.statuses().contains(st)) continue;
            if (!f.priorities().isEmpty() && !f.priorities().contains(norm(t.getPriority(), "MEDIUM"))) continue;
            List<String> assignees = t.getAssigneeIds() == null ? List.of() : t.getAssigneeIds().stream().filter(Objects::nonNull).distinct().toList();
            if (teamMemberIds != null && assignees.stream().noneMatch(teamMemberIds::contains)) continue;

            LocalDateTime completedAt = null, startedAt = null;
            List<LocalDateTime> reopened = new ArrayList<>();
            for (ActivityLog l : logsByTask.getOrDefault(t.getId(), List.of())) {
                if (isCompleted(l.getNewValue())) completedAt = l.getCreatedAt();
                if (startedAt == null && "IN_PROGRESS".equals(norm(l.getNewValue(), ""))) startedAt = l.getCreatedAt();
                if (isCompleted(l.getOldValue()) && !isFinishedStatus(l.getNewValue())) reopened.add(l.getCreatedAt());
            }
            boolean done = isCompleted(st);
            if (done) { doneTotal++; if (completedAt == null) doneNoDate++; }
            if (!done) completedAt = null;   // a task that is open again is not "completed" any more

            boolean blocked = t.getBlockedByTaskIds() != null && t.getBlockedByTaskIds().stream().map(byId::get)
                    .anyMatch(b -> b != null && !isFinishedStatus(b.getStatus()));
            List<LoggedTime> tl = t.getTimeLogs() == null ? List.of() : t.getTimeLogs().stream().filter(x -> x.getLoggedAt() != null)
                    .map(x -> new LoggedTime(x.getLoggedAt(), x.getMinutes())).toList();
            facts.add(new TaskFact(t.getId(), t.getTitle(), t.getProjectId(), st, norm(t.getPriority(), "MEDIUM"), t.getDueDate(), t.getCreatedAt(),
                    assignees, blocked, completedAt, startedAt, reopened, tl.stream().mapToLong(LoggedTime::minutes).sum(), tl));
            if (t.getLinkedGoalId() != null) goalByTask.put(t.getId(), t.getLinkedGoalId());
        }

        List<ProjectFact> pf = visibleProjects.stream()
                .filter(p -> f.projectId() == null || f.projectId().isBlank() || f.projectId().equals(p.getId()))
                .map(p -> new ProjectFact(p.getId(), p.getName(), p.getStatus(), p.getDueDate())).toList();

        Map<String, Object> quality = new LinkedHashMap<>();
        quality.put("tasksConsidered", facts.size());
        quality.put("partial", truncated || logsTruncated);
        quality.put("completedTasks", doneTotal);
        quality.put("completedWithoutLoggedDate", doneNoDate);
        List<String> notes = new ArrayList<>();
        if (truncated) notes.add("This workspace has more than " + MAX_TASKS + " visible tasks; the report reads the first " + MAX_TASKS + ".");
        if (logsTruncated) notes.add("The status history was cut off at " + MAX_LOG_ENTRIES + " entries, so some completion dates may be missing.");
        if (doneNoDate > 0) notes.add(doneNoDate + " of " + doneTotal + " completed tasks have no completion date in the activity log (for example, finished before history was recorded, or changed through a path that doesn't log). They are left out of completion trends, on-time rate and cycle time, not guessed.");
        quality.put("notes", notes);
        return new Data(org, now, f, facts, pf, projectNames, memberNames, goalByTask, byId, quality);
    }

    private Map<String, Object> base(Data d, String section) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("section", section);
        m.put("asOf", d.now());
        m.put("window", row("from", d.filters().window().from(), "to", d.filters().window().to(),
                "bucket", weeklyBuckets(d.filters().window()) ? "week" : "month"));
        m.put("dataQuality", d.quality());
        m.put("definitions", DEFINITIONS);
        return m;
    }

    // ── overview pieces ──────────────────────────────────────────────────────────

    private List<Goal> visibleGoals() {
        try { return goals.getAll(); } catch (RuntimeException e) { return List.of(); }
    }

    private Map<String, Object> goalSummary(Data d) {
        List<Goal> gs = visibleGoals();
        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (Goal g : gs) byStatus.merge(norm(g.getStatus(), "ACTIVE"), 1L, Long::sum);
        List<Goal> active = gs.stream().filter(g -> "ACTIVE".equals(norm(g.getStatus(), "ACTIVE"))).toList();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", gs.size());
        m.put("byStatus", byStatus.entrySet().stream().map(e -> row("status", e.getKey(), "count", e.getValue())).toList());
        m.put("activeAverageProgress", active.isEmpty() ? null : round1(active.stream().mapToInt(Goal::getProgress).average().orElse(0)));
        m.put("lowConfidence", active.stream().filter(g -> g.getConfidence() < 40).count());
        return m;
    }

    private List<Map<String, Object>> upcoming(Data d, LocalDate today) {
        LocalDate end = today.plusDays(30);
        List<Map<String, Object>> out = new ArrayList<>();
        Predicate<LocalDateTime> soon = t -> t != null && !t.toLocalDate().isBefore(today) && !t.toLocalDate().isAfter(end);
        String org = d.org();
        String pid = d.filters().projectId();
        for (ProjectFact p : d.projects()) if (soon.test(p.dueDate()) && !isFinishedStatus(p.status())) out.add(row("kind", "Project due", "title", p.name(), "date", p.dueDate()));
        for (Goal g : visibleGoals()) if (soon.test(g.getTargetDate()) && "ACTIVE".equals(norm(g.getStatus(), "ACTIVE"))) out.add(row("kind", "Goal target", "title", g.getTitle(), "date", g.getTargetDate()));
        for (Release r : releases.findByOrganizationId(org)) {
            if (pid != null && !pid.isBlank() && !pid.equals(r.getProjectId())) continue;
            if (r.getProjectId() != null && !d.projectNames().containsKey(r.getProjectId())) continue;
            if (soon.test(r.getReleaseDate()) && Set.of("PLANNED", "IN_PROGRESS").contains(norm(r.getStatus(), "PLANNED"))) out.add(row("kind", "Release", "title", (r.getName() != null ? r.getName() : r.getVersion()), "date", r.getReleaseDate()));
        }
        for (Sprint s : sprints.findByOrganizationId(org)) {
            if (pid != null && !pid.isBlank() && !pid.equals(s.getProjectId())) continue;
            if (s.getProjectId() != null && !d.projectNames().containsKey(s.getProjectId())) continue;
            if (soon.test(s.getEndDate()) && "ACTIVE".equals(norm(s.getStatus(), "PLANNING"))) out.add(row("kind", "Sprint ends", "title", s.getName(), "date", s.getEndDate()));
        }
        out.sort(Comparator.comparing(r -> (LocalDateTime) r.get("date")));
        return out.size() > 25 ? new ArrayList<>(out.subList(0, 25)) : out;
    }

    private Map<String, Object> risks(Data d, LocalDate today) {
        List<RaidEntry> all = raid.findByOrganizationId(d.org());
        all = visibility.filterLinked(all, x -> VisibilityService.people(x.getCreatedBy(), x.getOwner()), x -> VisibilityService.projectsOf(x.getProjectId()));
        String pid = d.filters().projectId();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (RaidEntry r : all) {
            String type = norm(r.getType(), ""), st = norm(r.getStatus(), "OPEN");
            if (!(type.equals("RISK") || type.equals("ISSUE"))) continue;
            if (!(st.equals("OPEN") || st.equals("IN_PROGRESS"))) continue;
            if (pid != null && !pid.isBlank() && !pid.equals(r.getProjectId())) continue;
            int impact = level(r.getImpact()), prob = type.equals("ISSUE") ? 3 : level(r.getProbability());
            int score = impact * prob;
            String severity = score >= 6 ? "HIGH" : score >= 3 ? "MEDIUM" : "LOW";
            long age = r.getCreatedAt() == null ? 0 : ChronoUnit.DAYS.between(r.getCreatedAt().toLocalDate(), today);
            rows.add(row("id", r.getId(), "title", r.getTitle(), "type", type, "severity", severity, "score", score, "ageDays", age,
                    "project", r.getProjectId() == null ? null : d.projectNames().get(r.getProjectId())));
        }
        rows.sort(Comparator.comparingInt((Map<String, Object> m) -> -(Integer) m.get("score")).thenComparingLong(m -> -(Long) m.get("ageDays")));
        Map<String, Long> bySeverity = new LinkedHashMap<>();
        for (String s : List.of("HIGH", "MEDIUM", "LOW")) bySeverity.put(s, 0L);
        rows.forEach(r -> bySeverity.merge((String) r.get("severity"), 1L, Long::sum));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("open", rows.size());
        out.put("bySeverity", bySeverity.entrySet().stream().map(e -> row("severity", e.getKey(), "count", e.getValue())).toList());
        out.put("top", rows.size() > 10 ? rows.subList(0, 10) : rows);
        return out;
    }

    private static int level(String v) {
        return switch (norm(v, "")) { case "HIGH" -> 3; case "MEDIUM" -> 2; case "LOW" -> 1; default -> 2; };
    }

    private List<Map<String, Object>> openByProject(List<TaskFact> facts, Map<String, String> names) {
        Map<String, Long> m = new HashMap<>();
        for (TaskFact t : facts) if (t.open()) m.merge(t.projectId() == null ? "No project" : names.getOrDefault(t.projectId(), "Other project"), 1L, Long::sum);
        return m.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(10).map(e -> row("project", e.getKey(), "count", e.getValue())).toList();
    }

    /** Open tasks per team; a task counts once per team it touches (so teams can overlap and add up to more than the total). */
    private List<Map<String, Object>> openByTeam(List<TaskFact> facts) {
        String org = workspace.getWorkspaceId();
        Map<String, String> idByEmail = new HashMap<>();
        for (TeamMember m : members.findByOrganizationId(org)) if (m.getEmail() != null) idByEmail.put(m.getEmail().toLowerCase(Locale.ROOT), m.getId());
        List<Map<String, Object>> out = new ArrayList<>();
        for (UserGroup g : groups.findByOrganizationId(org)) {
            if (g.getMemberEmails() == null) continue;
            Set<String> ids = g.getMemberEmails().stream().map(e -> idByEmail.get(e == null ? "" : e.toLowerCase(Locale.ROOT))).filter(Objects::nonNull).collect(Collectors.toSet());
            long n = facts.stream().filter(t -> t.open() && t.assignees().stream().anyMatch(ids::contains)).count();
            if (n > 0) out.add(row("team", g.getName(), "count", n));
        }
        out.sort(Comparator.comparingLong((Map<String, Object> r) -> -(Long) r.get("count")));
        return out;
    }

    // ── definitions shown in the UI (one source of truth) ────────────────────────

    static final Map<String, String> DEFINITIONS;
    static {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("dates", "Dates are whole days in the server's local time, including both the first and last day of the range. Trends use weeks (Monday start) up to 120 days and calendar months beyond that.");
        m.put("completed", "Tasks whose status became Done (or Completed/Closed/Resolved; cancelled work doesn't count) inside the range. The date comes from the activity log. Tasks with no logged completion are left out and counted in the data-quality note.");
        m.put("created", "Tasks created inside the range, by creation date.");
        m.put("onTime", "Of tasks completed in the range that have a due date, the share finished on or before the due day. Tasks without a due date, and cancelled tasks, are not counted.");
        m.put("overdue", "Open tasks (not done, closed or cancelled) whose due day is before today.");
        m.put("aging", "Open overdue tasks grouped by how many days past their due day they are today.");
        m.put("cycleTime", "Cycle time runs from the first move to In progress to completion. Lead time runs from creation to completion. Both use tasks completed in the range with the dates needed, and show the median and the 85th percentile (85% of tasks finished within that many days).");
        m.put("flow", "How many tasks sit in each status right now. This is a snapshot, not a history, so it can't show how work moved over time.");
        m.put("reopened", "Times a completed task was moved back to an open status inside the range.");
        m.put("health", "Project health, worst first. Delayed: past its due day with open tasks. Blocked: at least half of its open tasks wait on unfinished work. At risk: due within 14 days with under half the work done, or a quarter of open tasks overdue. Complete: every task finished or the project is marked done. Paused follows the project's own status.");
        m.put("workload", "Open, overdue and completed tasks per person. A task with several assignees counts once for each of them, so person rows can add up to more than the number of tasks. These are counts of assigned work, not a measure of anyone's performance or value.");
        m.put("unassigned", "Open tasks nobody is assigned to, by project, priority and age since creation.");
        m.put("hours", "Hours from time logs entered in the range. There are no hour estimates in Prowosma (only story points), so estimated-versus-actual effort can't be reported.");
        m.put("risks", "Open risks and issues from the RAID log. Severity = impact × probability (issues count as certain): High 6-9, Medium 3-4, Low 1-2.");
        m.put("burndown", "Remaining work in the sprint, day by day, against an ideal straight line from the scope on day one to zero on the last day. Work is measured in story points, or in tasks when the sprint has no estimates. Prowosma doesn't record when a task joined a sprint, so a task counts from the later of the sprint's first day and the day it was created; anything created after the start shows as added scope. Completion days come from the activity log.");
        m.put("velocity", "Per sprint: committed = work in scope on the first day; added = work that came in later; completed = work finished by the last day. Velocity is the completed amount. The average covers up to the last 6 finished sprints that had estimates. Work finished after a sprint ended doesn't count for it.");
        m.put("goals", "Progress and confidence are the values owners enter on each goal. Confidence trend shows its last 8 updates.");
        DEFINITIONS = Collections.unmodifiableMap(m);
    }

    static final Map<String, String> PEOPLE_DEFINITIONS = Map.of(
            "members", "Team members added to this workspace in the range, by the date their record was created. This is when someone was added to Prowosma, not their employment start date.",
            "leave", "Approved leave requests whose first day falls in the range. A request is counted in the period it starts. Groups of fewer people than the minimum group size are hidden.",
            "privacy", "People reports are shown to workspace admins and HR only, as totals. Nothing here lists individuals, and small groups are suppressed so a number can't point at one person.");

    static final List<Map<String, String>> PEOPLE_UNAVAILABLE = List.of(
            Map.of("report", "Departures, retention and turnover", "needs", "A leave-date or employment-status field on team members"),
            Map.of("report", "Hiring funnel and time to hire", "needs", "A recruiting module (candidates, stages)"),
            Map.of("report", "Training participation and completion", "needs", "A training or learning module"),
            Map.of("report", "Engagement and check-in surveys", "needs", "A survey module with responses"),
            Map.of("report", "Recognition and feedback activity", "needs", "A recognition or feedback module"));
}
