package com.prowosma.backend.tasks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.model.TeamMember;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** The "Task Assigned" trigger fires when someone is put on a task (at creation or later), and only then. */
class TaskAssignedAutomationTest extends ProwosmaTestBase {
    final ObjectMapper om = new ObjectMapper();
    @org.springframework.beans.factory.annotation.Autowired com.prowosma.backend.service.TaskOverdueJob job;

    JsonNode call(MockHttpServletRequestBuilder b, String body) throws Exception {
        MvcResult r = mvc.perform(b.header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId).contentType(MediaType.APPLICATION_JSON).content(body == null ? "" : body)).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isIn(200, 201);
        return om.readTree(r.getResponse().getContentAsString());
    }
    boolean tagged(String id) throws Exception { return call(get("/api/tasks/" + id), null).get("tags").toString().contains("assigned-rule"); }

    @Test void assigningSomeoneFiresTheRuleOnceAndNotWhenNothingChanges() throws Exception {
        mongoTemplate.remove(new Query(), "automations");
        String memberId = teamMemberRepository.findByOrganizationId(workspaceId).stream().filter(t -> memberEmail.equals(t.getEmail())).map(TeamMember::getId).findFirst().orElseThrow();
        call(post("/api/automations"), "{\"name\":\"Tag assigned\",\"triggerType\":\"TASK_ASSIGNED\",\"enabled\":true,\"actions\":[{\"id\":\"1\",\"type\":\"ADD_TAG\",\"config\":{\"tag\":\"assigned-rule\"}}]}");
        String plain = call(post("/api/tasks"), "{\"title\":\"No owner yet\",\"status\":\"TODO\",\"priority\":\"LOW\"}").get("id").asText();
        assertThat(tagged(plain)).isFalse();
        call(patch("/api/tasks/" + plain), "{\"title\":\"Renamed\"}");
        assertThat(tagged(plain)).as("a change that assigns nobody fires nothing").isFalse();
        call(patch("/api/tasks/" + plain), "{\"assigneeIds\":[\"" + memberId + "\"]}");
        assertThat(tagged(plain)).isTrue();
        String born = call(post("/api/tasks"), "{\"title\":\"Born assigned\",\"status\":\"TODO\",\"priority\":\"LOW\",\"assigneeIds\":[\"" + memberId + "\"]}").get("id").asText();
        assertThat(tagged(born)).isTrue();
    }

    boolean has(String id, String tag) throws Exception { return call(get("/api/tasks/" + id), null).get("tags").toString().contains(tag); }

    @Test void overdueRulesRunOnceForOpenLateTasksOfTheWorkspaceThatHasTheRule() throws Exception {
        mongoTemplate.remove(new Query(), "automations");
        call(post("/api/automations"), "{\"name\":\"Tag late\",\"triggerType\":\"TASK_OVERDUE\",\"enabled\":true,\"actions\":[{\"id\":\"1\",\"type\":\"ADD_TAG\",\"config\":{\"tag\":\"late-rule\"}}]}");
        String late = call(post("/api/tasks"), "{\"title\":\"Late\",\"status\":\"TODO\",\"priority\":\"LOW\",\"dueDate\":\"2020-01-01T10:00:00\"}").get("id").asText();
        String later = call(post("/api/tasks"), "{\"title\":\"Not yet\",\"status\":\"TODO\",\"priority\":\"LOW\",\"dueDate\":\"2999-01-01T10:00:00\"}").get("id").asText();
        String done = call(post("/api/tasks"), "{\"title\":\"Done late\",\"status\":\"DONE\",\"priority\":\"LOW\",\"dueDate\":\"2020-01-01T10:00:00\"}").get("id").asText();
        // a task in a workspace with no overdue rule is left alone
        String foreignId = "foreign-" + java.util.UUID.randomUUID();
        mongoTemplate.getCollection("tasks").insertOne(new org.bson.Document("_id", foreignId).append("organizationId", "some-other-workspace").append("title", "Theirs").append("status", "TODO").append("dueDate", new java.util.Date(0L)).append("tags", new java.util.ArrayList<>()));
        assertThat(job.sweepAt(java.time.LocalDateTime.now())).isEqualTo(1);
        assertThat(has(late, "late-rule")).isTrue();
        assertThat(has(later, "late-rule")).isFalse();
        assertThat(has(done, "late-rule")).isFalse();
        assertThat(mongoTemplate.getCollection("tasks").find(new org.bson.Document("_id", foreignId)).first().get("tags").toString()).doesNotContain("late-rule");
        assertThat(job.sweepAt(java.time.LocalDateTime.now())).as("once per due date").isZero();
        // a new due date makes it eligible again
        call(patch("/api/tasks/" + late), "{\"dueDate\":\"2020-02-01T10:00:00\"}");
        assertThat(job.sweepAt(java.time.LocalDateTime.now())).isEqualTo(1);
    }
}
