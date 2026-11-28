package com.prowosma.backend.project;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.model.Project;
import com.prowosma.backend.model.Task;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** Projects carry a task count so a project with nothing in it is never shown as overdue. */
class ProjectTaskCountTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;

    String project(String name, String parent) {
        Project p = new Project();
        p.setOrganizationId(workspaceId); p.setName(name); p.setCreatedBy(ownerEmail); p.setParentProjectId(parent);
        p.setDueDate(java.time.LocalDateTime.now().minusDays(5));
        return mongoTemplate.save(p).getId();
    }

    void task(String projectId) {
        Task t = new Task();
        t.setOrganizationId(workspaceId); t.setTitle("t"); t.setProjectId(projectId); t.setStatus("TODO");
        mongoTemplate.save(t);
    }

    JsonNode json(String path) throws Exception {
        return om.readTree(mvc.perform(get(path).header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId))
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void listAndDetailReportTaskCounts_includingSubProjects() throws Exception {
        String empty = project("Empty", null), parent = project("Parent", null), sub = project("Sub", parent);
        task(sub); task(sub); task(parent);

        JsonNode list = json("/api/projects?size=50").get("data");
        int emptyCount = -1, parentCount = -1;
        for (JsonNode p : list) {
            if (empty.equals(p.get("id").asText())) emptyCount = p.get("taskCount").asInt();
            if (parent.equals(p.get("id").asText())) parentCount = p.get("taskCount").asInt();
        }
        assertThat(emptyCount).isZero();
        assertThat(parentCount).isEqualTo(3);
        assertThat(json("/api/projects/" + empty).get("taskCount").asInt()).isZero();
        assertThat(json("/api/projects/" + parent + "/subprojects").get(0).get("taskCount").asInt()).isEqualTo(2);
        assertThat(mongoTemplate.findById(empty, Project.class)).isNotNull();       // computed, never stored
    }
}
