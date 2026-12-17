package com.prowosma.backend.controller;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.model.Project;
import com.prowosma.backend.model.Task;
import com.prowosma.backend.repository.ProjectRepository;
import com.prowosma.backend.repository.TaskRepository;
import com.prowosma.backend.service.StatusReportBuilder;
import com.prowosma.backend.service.VisibilityService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Consolidated projects-and-tasks status report (the "Status Overview" tab on the Reports page).
 * Only what the signed-in person may already see is counted; see {@link VisibilityService}.
 */
@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
public class StatusReportController {

    private final VisibilityService visibility;
    private final TaskRepository taskRepository;
    private final ProjectRepository projectRepository;
    private final WorkspaceContext workspaceContext;

    @GetMapping("/status")
    public Map<String, Object> statusReport(
            @RequestParam(required = false) String projectStatus,
            @RequestParam(required = false) String taskStatus,
            @RequestParam(required = false) String priority,
            @RequestParam(required = false) String categoryId,
            @RequestParam(required = false) String assignee,
            @RequestParam(defaultValue = "false") boolean includeArchived) {

        String org = workspaceContext.getWorkspaceId();
        List<Project> projects = visibility.filterProjects(projectRepository.findByOrganizationId(org));
        List<Task> tasks = visibility.filterTasks(taskRepository.findByOrganizationId(org));

        StatusReportBuilder.Filters filters = new StatusReportBuilder.Filters(
                StatusReportBuilder.parseList(projectStatus),
                StatusReportBuilder.parseList(taskStatus),
                StatusReportBuilder.parseList(priority),
                categoryId, assignee, includeArchived);

        return StatusReportBuilder.build(projects, tasks, filters, LocalDateTime.now());
    }
}
