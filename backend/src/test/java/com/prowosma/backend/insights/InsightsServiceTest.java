package com.prowosma.backend.insights;

import com.prowosma.backend.attendance.app.AttendanceFeature;
import com.prowosma.backend.attendance.app.AttendanceService;
import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.insights.InsightsMetrics.Window;
import com.prowosma.backend.insights.InsightsService.Filters;
import com.prowosma.backend.model.*;
import com.prowosma.backend.repository.*;
import com.prowosma.backend.service.GoalService;
import com.prowosma.backend.service.VisibilityService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Service-level behaviour with the data layer mocked: workspace scoping, "only what the person may see",
 * filters, the history-derived dates, and the People permission. The maths itself is in InsightsMetricsTest.
 */
class InsightsServiceTest {

    private static final String ORG = "org-1";
    private static final LocalDate TODAY = LocalDate.now();

    WorkspaceContext workspace = mock(WorkspaceContext.class);
    VisibilityService visibility = mock(VisibilityService.class);
    TaskRepository tasks = mock(TaskRepository.class);
    ProjectRepository projects = mock(ProjectRepository.class);
    GoalService goals = mock(GoalService.class);
    RaidRepository raid = mock(RaidRepository.class);
    ReleaseRepository releases = mock(ReleaseRepository.class);
    SprintRepository sprints = mock(SprintRepository.class);
    TeamMemberRepository members = mock(TeamMemberRepository.class);
    UserGroupRepository groups = mock(UserGroupRepository.class);
    MongoTemplate mongo = mock(MongoTemplate.class);
    AttendanceService attendance = mock(AttendanceService.class);
    AttendanceFeature feature = mock(AttendanceFeature.class);
    InsightsService service;

    List<Task> allTasks = new ArrayList<>();
    List<Project> allProjects = new ArrayList<>();
    List<ActivityLog> logs = new ArrayList<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        service = new InsightsService(workspace, visibility, tasks, projects, goals, raid, releases, sprints, members, groups, mongo, attendance, feature, 5);
        when(workspace.getWorkspaceId()).thenReturn(ORG);
        when(tasks.findByOrganizationId(eq(ORG), any(Pageable.class))).thenAnswer(i -> new PageImpl<>(allTasks));
        when(projects.findByOrganizationId(eq(ORG), any(Pageable.class))).thenAnswer(i -> new PageImpl<>(allProjects));
        when(visibility.filterTasks(anyList())).thenAnswer(i -> i.getArgument(0));
        when(visibility.filterProjects(anyList())).thenAnswer(i -> i.getArgument(0));
        when(visibility.filterLinked(anyList(), any(), any())).thenAnswer(i -> i.getArgument(0));
        when(goals.getAll()).thenReturn(List.of());
        when(members.findByOrganizationId(ORG)).thenReturn(List.of());
        when(groups.findByOrganizationId(ORG)).thenReturn(List.of());
        when(raid.findByOrganizationId(ORG)).thenReturn(List.of());
        when(releases.findByOrganizationId(ORG)).thenReturn(List.of());
        when(sprints.findByOrganizationId(ORG)).thenReturn(List.of());
        when(mongo.find(any(Query.class), eq(ActivityLog.class))).thenAnswer(i -> logs);
    }

    private Filters last30() { return new Filters(new Window(TODAY.minusDays(29), TODAY), null, null, Set.of(), Set.of()); }

    private Project project(String id) { Project p = new Project(); p.setId(id); p.setName("Project " + id); p.setStatus("ACTIVE"); return p; }

    private Task task(String id, String projectId, String status) {
        Task t = new Task(); t.setId(id); t.setTitle("Task " + id); t.setProjectId(projectId); t.setStatus(status);
        t.setCreatedAt(LocalDateTime.now().minusDays(20)); return t;
    }

    private void log(String taskId, String from, String to, LocalDateTime at) {
        ActivityLog l = new ActivityLog(); l.setEntityId(taskId); l.setEntityType("TASK"); l.setAction("DONE".equals(to) ? "TASK_COMPLETED" : "TASK_STATUS_CHANGED");
        l.setOldValue(from); l.setNewValue(to); l.setCreatedAt(at); logs.add(l);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) { return (Map<String, Object>) o; }

    // ── tenant isolation ───────────────────────────────────────────────────────

    @Test
    void everyQueryIsScopedToTheWorkspaceFromTheRequestContext() {
        service.overview(last30());

        verify(tasks, atLeastOnce()).findByOrganizationId(eq(ORG), any(Pageable.class));
        verify(projects, atLeastOnce()).findByOrganizationId(eq(ORG), any(Pageable.class));
        verify(raid).findByOrganizationId(ORG);
        verify(releases).findByOrganizationId(ORG);
        verify(sprints).findByOrganizationId(ORG);
        verify(members, atLeastOnce()).findByOrganizationId(ORG);
        verify(groups, atLeastOnce()).findByOrganizationId(ORG);
        verify(tasks, never()).findByOrganizationId(org.mockito.AdditionalMatchers.not(eq(ORG)), any(Pageable.class));

        ArgumentCaptor<Query> q = ArgumentCaptor.forClass(Query.class);
        verify(mongo).find(q.capture(), eq(ActivityLog.class));
        assertThat(q.getValue().getQueryObject().get("organizationId")).isEqualTo(ORG);   // the history lookup is workspace-scoped too
        assertThat(q.getValue().getQueryObject().get("entityType")).isEqualTo("TASK");
    }

    @Test
    void noWorkspaceMeansNoReport() {
        when(workspace.getWorkspaceId()).thenReturn(null);
        assertThatThrownBy(() -> service.overview(last30())).isInstanceOf(SecurityException.class);
        verifyNoInteractions(tasks, projects, mongo);
    }

    // ── visibility ─────────────────────────────────────────────────────────────

    @Test
    void onlyTasksAndProjectsThePersonMaySeeAreCounted() {
        allProjects.add(project("seen")); allProjects.add(project("hidden"));
        allTasks.add(task("1", "seen", "TODO")); allTasks.add(task("2", "hidden", "TODO")); allTasks.add(task("3", "seen", "TODO"));
        when(visibility.filterProjects(anyList())).thenAnswer(i -> ((List<Project>) i.getArgument(0)).stream().filter(p -> p.getId().equals("seen")).toList());
        when(visibility.filterTasks(anyList())).thenAnswer(i -> ((List<Task>) i.getArgument(0)).stream().filter(t -> !t.getId().equals("3")).toList());

        Map<String, Object> r = service.overview(last30());

        assertThat(map(r.get("kpis")).get("openTasks")).isEqualTo(1L);   // task 2 hidden with its project, task 3 hidden by visibility
        assertThat(map(r.get("dataQuality")).get("tasksConsidered")).isEqualTo(1);
    }

    @Test
    void templateAndArchivedProjectsAreNotDeliveryWork() {
        Project tpl = project("tpl"); tpl.setTemplate(true);
        Project old = project("old"); old.setArchived(true);
        allProjects.addAll(List.of(project("live"), tpl, old));
        allTasks.add(task("1", "tpl", "TODO")); allTasks.add(task("2", "old", "TODO")); allTasks.add(task("3", "live", "TODO"));

        Map<String, Object> r = service.overview(last30());

        assertThat(map(r.get("kpis")).get("openTasks")).isEqualTo(1L);
    }

    // ── filters ────────────────────────────────────────────────────────────────

    @Test
    void projectPriorityAndStatusFiltersApplyToEveryNumber() {
        allProjects.addAll(List.of(project("a"), project("b")));
        Task t1 = task("1", "a", "TODO"); t1.setPriority("HIGH");
        Task t2 = task("2", "a", "TODO"); t2.setPriority("LOW");
        Task t3 = task("3", "b", "TODO"); t3.setPriority("HIGH");
        Task t4 = task("4", "a", "IN_PROGRESS"); t4.setPriority("HIGH");
        allTasks.addAll(List.of(t1, t2, t3, t4));
        Window w = last30().window();

        assertThat(map(service.overview(new Filters(w, "a", null, Set.of(), Set.of())).get("kpis")).get("openTasks")).isEqualTo(3L);
        assertThat(map(service.overview(new Filters(w, "a", null, Set.of("HIGH"), Set.of())).get("kpis")).get("openTasks")).isEqualTo(2L);
        assertThat(map(service.overview(new Filters(w, "a", null, Set.of("HIGH"), Set.of("IN_PROGRESS"))).get("kpis")).get("openTasks")).isEqualTo(1L);
    }

    @Test
    void teamFilterKeepsTasksAssignedToAnyTeamMember() {
        allProjects.add(project("a"));
        TeamMember asha = new TeamMember(); asha.setId("m1"); asha.setEmail("asha@x.com"); asha.setName("Asha");
        TeamMember ben = new TeamMember(); ben.setId("m2"); ben.setEmail("ben@x.com"); ben.setName("Ben");
        when(members.findByOrganizationId(ORG)).thenReturn(List.of(asha, ben));
        UserGroup team = new UserGroup(); team.setId("g1"); team.setName("Design"); team.setMemberEmails(List.of("ASHA@x.com"));
        when(groups.findByOrganizationId(ORG)).thenReturn(List.of(team));
        Task shared = task("1", "a", "TODO"); shared.setAssigneeIds(List.of("m1", "m2"));
        Task other = task("2", "a", "TODO"); other.setAssigneeIds(List.of("m2"));
        Task nobody = task("3", "a", "TODO");
        allTasks.addAll(List.of(shared, other, nobody));

        Map<String, Object> r = service.overview(new Filters(last30().window(), null, "g1", Set.of(), Set.of()));

        assertThat(map(r.get("kpis")).get("openTasks")).isEqualTo(1L);   // only the shared task has someone from the team
    }

    // ── history-derived dates ──────────────────────────────────────────────────

    @Test
    void completionStartAndReopenDatesComeFromTheActivityLog() {
        allProjects.add(project("a"));
        Task done = task("1", "a", "DONE"); done.setDueDate(LocalDateTime.now().plusDays(1)); done.setCreatedAt(LocalDateTime.now().minusDays(10));
        Task reopenedNow = task("2", "a", "TODO");
        Task noHistory = task("3", "a", "DONE");
        allTasks.addAll(List.of(done, reopenedNow, noHistory));
        log("1", "TODO", "IN_PROGRESS", LocalDateTime.now().minusDays(5));
        log("1", "IN_PROGRESS", "DONE", LocalDateTime.now().minusDays(3));
        log("2", "TODO", "DONE", LocalDateTime.now().minusDays(4));
        log("2", "DONE", "TODO", LocalDateTime.now().minusDays(2));

        Map<String, Object> r = service.delivery(last30());

        assertThat(map(r.get("onTime")).get("completedWithDueDate")).isEqualTo(1L);
        assertThat(map(r.get("onTime")).get("rate")).isEqualTo(100.0);
        assertThat(map(map(r.get("cycleTime")).get("cycle")).get("n")).isEqualTo(1);
        assertThat(map(r.get("reopened")).get("count")).isEqualTo(1L);
        Map<String, Object> q = map(r.get("dataQuality"));
        assertThat(q.get("completedTasks")).isEqualTo(2L);
        assertThat(q.get("completedWithoutLoggedDate")).isEqualTo(1L);
        assertThat(String.valueOf(q.get("notes"))).contains("1 of 2 completed tasks have no completion date");
    }

    // ── drill-down ─────────────────────────────────────────────────────────────

    @Test
    void recordsAreTheTasksBehindTheNumberAndOnlyVisibleOnes() {
        allProjects.add(project("a"));
        Task late = task("1", "a", "TODO"); late.setDueDate(LocalDateTime.now().minusDays(3));
        Task fine = task("2", "a", "TODO"); fine.setDueDate(LocalDateTime.now().plusDays(3));
        Task hidden = task("3", "a", "TODO"); hidden.setDueDate(LocalDateTime.now().minusDays(9));
        allTasks.addAll(List.of(late, fine, hidden));
        when(visibility.filterTasks(anyList())).thenAnswer(i -> ((List<Task>) i.getArgument(0)).stream().filter(t -> !t.getId().equals("3")).toList());

        Map<String, Object> r = service.records(last30(), "overdue", 0, 25);

        assertThat(r.get("total")).isEqualTo(1);
        assertThat(((List<Map<String, Object>>) r.get("rows")).get(0)).containsEntry("id", "1").containsEntry("project", "Project a");
    }

    @Test
    void recordsRejectUnknownMetricsAndCapThePageSize() {
        assertThatThrownBy(() -> service.records(last30(), "salary", 0, 25)).isInstanceOf(IllegalArgumentException.class);
        allProjects.add(project("a"));
        for (int i = 0; i < 150; i++) allTasks.add(task("t" + i, "a", "TODO"));
        assertThat(((List<?>) service.records(last30(), "open", 0, 10_000).get("rows"))).hasSize(100);
    }

    // ── People: permission and privacy ─────────────────────────────────────────

    private void callerIs(boolean admin) {
        when(attendance.caller(eq(ORG), anyString())).thenReturn(new AttendanceService.Caller(ORG, "me@x.com", "Me", admin ? "ADMIN" : "MEMBER", "m0", admin));
    }

    @Test
    void peopleReportsAreRefusedForAnyoneWhoIsNotAdminOrHr() {
        callerIs(false);
        assertThatThrownBy(() -> service.people(last30(), "me@x.com")).isInstanceOf(SecurityException.class);
        verifyNoInteractions(mongo);
        verify(members, never()).findByOrganizationId(any());
    }

    @Test
    void aTinyWorkspaceGetsNoHeadcountAtAll() {
        callerIs(true);
        when(feature.isOn(ORG)).thenReturn(false);
        TeamMember a = new TeamMember(); a.setCreatedAt(LocalDateTime.now());
        TeamMember b = new TeamMember(); b.setCreatedAt(LocalDateTime.now());
        when(members.findByOrganizationId(ORG)).thenReturn(List.of(a, b));

        Map<String, Object> r = service.people(last30(), "me@x.com");

        assertThat(map(r.get("members"))).containsEntry("suppressed", true).doesNotContainKey("total");
        assertThat(map(r.get("leave"))).containsEntry("available", false);
        assertThat(((List<?>) r.get("unavailable"))).isNotEmpty();
    }

    // ── sprints (burndown / velocity) ───────────────────────────────────────────

    private Sprint sprint(String id, String projectId, int startDaysAgo, int endDaysAhead, String status, String... taskIds) {
        Sprint sp = new Sprint(); sp.setId(id); sp.setName("Sprint " + id); sp.setProjectId(projectId); sp.setStatus(status);
        sp.setStartDate(LocalDate.now().minusDays(startDaysAgo).atStartOfDay()); sp.setEndDate(LocalDate.now().plusDays(endDaysAhead).atTime(17, 0));
        sp.setTaskIds(new ArrayList<>(List.of(taskIds))); return sp;
    }

    @Test
    @SuppressWarnings("unchecked")
    void sprintChartsUseOnlyTasksAndProjectsThePersonMaySee() {
        allProjects.add(project("p1"));
        Task seen = task("t1", "p1", "DONE"); seen.setStoryPoints(5);
        Task hidden = task("t2", "p1", "TODO"); hidden.setStoryPoints(8);
        allTasks.addAll(List.of(seen, hidden));
        when(visibility.filterTasks(anyList())).thenAnswer(i -> ((List<Task>) i.getArgument(0)).stream().filter(t -> !"t2".equals(t.getId())).toList());
        log("t1", "TODO", "DONE", LocalDateTime.now().minusDays(1));
        when(sprints.findByOrganizationId(ORG)).thenReturn(List.of(
                sprint("s1", "p1", 6, 4, "ACTIVE", "t1", "t2"),
                sprint("other", "not-visible-project", 6, 4, "ACTIVE", "t1")));

        Map<String, Object> out = service.sprintsSection(last30(), null);

        assertThat(((List<?>) out.get("sprints"))).hasSize(1);
        Map<String, Object> burn = map(out.get("burndown"));
        assertThat(burn).containsEntry("startScope", 5.0);          // the hidden 8-point task is not counted
        verify(sprints).findByOrganizationId(ORG);
    }

    @Test
    @SuppressWarnings("unchecked")
    void finishedSprintTasksWithNoLoggedCompletionAreLeftOutAndSaid() {
        allProjects.add(project("p1"));
        Task t = task("t1", "p1", "DONE"); t.setStoryPoints(3); allTasks.add(t);   // done, but no history
        when(sprints.findByOrganizationId(ORG)).thenReturn(List.of(sprint("s1", "p1", 6, 4, "ACTIVE", "t1")));
        Map<String, Object> out = service.sprintsSection(last30(), "s1");
        assertThat(map(out.get("burndown"))).containsEntry("startScope", 0.0);
        assertThat(((List<String>) map(out.get("dataQuality")).get("notes")).toString()).contains("no completion date");
    }

    @Test
    void noSprintsGivesAnEmptyButWellFormedAnswer() {
        Map<String, Object> out = service.sprintsSection(last30(), null);
        assertThat(out).containsEntry("section", "sprints").containsEntry("selected", null).containsEntry("burndown", null);
        assertThat((List<?>) out.get("sprints")).isEmpty();
    }
}
