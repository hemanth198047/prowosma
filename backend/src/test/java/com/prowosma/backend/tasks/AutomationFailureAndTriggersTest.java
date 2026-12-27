package com.prowosma.backend.tasks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.model.AutomationRetry;
import com.prowosma.backend.service.AutomationRetryJob;
import com.prowosma.backend.service.EmailService;
import com.prowosma.backend.service.NotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** AUT-010: goal, sprint and project triggers, retries that resume after the actions that already worked, and failure e-mails (mocked). */
class AutomationFailureAndTriggersTest extends ProwosmaTestBase {
    final ObjectMapper om = new ObjectMapper();
    @Autowired AutomationRetryJob retries;
    @MockitoBean EmailService email;
    @MockitoSpyBean NotificationService notifications;

    JsonNode call(MockHttpServletRequestBuilder b, String body) throws Exception {
        MvcResult r = mvc.perform(b.header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId).contentType(MediaType.APPLICATION_JSON).content(body == null ? "" : body)).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isIn(200, 201);
        return om.readTree(r.getResponse().getContentAsString());
    }
    int status(MockHttpServletRequestBuilder b, String body) throws Exception {
        return mvc.perform(b.header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus();
    }
    long followUps(String title) { return mongoTemplate.count(Query.query(Criteria.where("title").is(title).and("organizationId").is(workspaceId)), "tasks"); }
    JsonNode rule(String id) throws Exception { for (JsonNode a : call(get("/api/automations"), null)) if (a.get("id").asText().equals(id)) return a; throw new AssertionError("no rule"); }

    @BeforeEach void clean() {
        mongoTemplate.remove(new Query(), "automations"); mongoTemplate.remove(new Query(), "automation_retries"); mongoTemplate.remove(new Query(), "tasks");
        reset(email); when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(true);
    }
    static String actions(String followUp) { return "[{\"id\":\"1\",\"type\":\"CREATE_TASK\",\"config\":{\"title\":\"" + followUp + "\"}},{\"id\":\"2\",\"type\":\"SEND_NOTIFICATION\",\"config\":{\"title\":\"Rule note\",\"message\":\"Done\"}}]"; }

    @Test void aGoalBeingAchievedFiresTheRuleOnceAndNotAgainOnLaterSaves() throws Exception {
        call(post("/api/automations"), "{\"name\":\"Goal rule\",\"triggerType\":\"GOAL_ACHIEVED\",\"enabled\":true,\"actions\":" + actions("Celebrate goal") + "}");
        String gid = call(post("/api/goals"), "{\"title\":\"Grow\",\"progress\":0}").get("id").asText();
        call(patch("/api/goals/" + gid + "/progress"), "{\"progress\":50}");
        assertThat(followUps("Celebrate goal")).isZero();
        call(patch("/api/goals/" + gid + "/progress"), "{\"progress\":100}");
        assertThat(followUps("Celebrate goal")).isEqualTo(1);
        call(patch("/api/goals/" + gid + "/progress"), "{\"progress\":100}");
        assertThat(followUps("Celebrate goal")).as("already achieved: not again").isEqualTo(1);
    }

    @Test void sprintStartAndCompletionAndProjectStatusChangesFireTheirRules() throws Exception {
        call(post("/api/automations"), "{\"name\":\"Sprint start\",\"triggerType\":\"SPRINT_STARTED\",\"enabled\":true,\"actions\":" + actions("Sprint started") + "}");
        call(post("/api/automations"), "{\"name\":\"Sprint end\",\"triggerType\":\"SPRINT_COMPLETED\",\"enabled\":true,\"actions\":" + actions("Sprint ended") + "}");
        call(post("/api/automations"), "{\"name\":\"Project done\",\"triggerType\":\"PROJECT_STATUS_CHANGED\",\"triggerConfig\":{\"status\":\"DONE\"},\"enabled\":true,\"actions\":" + actions("Project closed") + "}");
        String sid = call(post("/api/sprints"), "{\"name\":\"S1\"}").get("id").asText();
        call(put("/api/sprints/" + sid), "{\"status\":\"ACTIVE\"}");
        call(put("/api/sprints/" + sid), "{\"name\":\"S1b\"}");
        assertThat(followUps("Sprint started")).as("only when it starts").isEqualTo(1);
        assertThat(followUps("Sprint ended")).isZero();
        call(put("/api/sprints/" + sid), "{\"status\":\"COMPLETED\"}");
        assertThat(followUps("Sprint ended")).isEqualTo(1);
        JsonNode p = call(post("/api/projects"), "{\"name\":\"Site\",\"status\":\"ACTIVE\"}");
        String pid = p.get("id").asText();
        call(put("/api/projects/" + pid), "{\"name\":\"Site\",\"status\":\"IN PROGRESS\"}");
        assertThat(followUps("Project closed")).as("the rule is narrowed to DONE").isZero();
        call(put("/api/projects/" + pid), "{\"name\":\"Site\",\"status\":\"DONE\"}");
        assertThat(followUps("Project closed")).isEqualTo(1);
        call(put("/api/projects/" + pid), "{\"name\":\"Renamed\",\"status\":\"DONE\"}");
        assertThat(followUps("Project closed")).as("no status change, no run").isEqualTo(1);
    }

    @Test void aFailedRunIsRetriedFromTheFailedActionWithoutRepeatingTheOnesThatWorked() throws Exception {
        String rid = call(post("/api/automations"), "{\"name\":\"Flaky\",\"triggerType\":\"GOAL_ACHIEVED\",\"enabled\":true,\"retryMax\":2,\"retryDelayMinutes\":5,\"actions\":" + actions("Once only") + "}").get("id").asText();
        doThrow(new RuntimeException("notification service down")).doCallRealMethod().when(notifications).create(eq("Rule note"), any(), any(), any(), any());
        String gid = call(post("/api/goals"), "{\"title\":\"Grow\",\"progress\":0}").get("id").asText();
        call(patch("/api/goals/" + gid + "/progress"), "{\"progress\":100}");
        assertThat(followUps("Once only")).isEqualTo(1);
        assertThat(mongoTemplate.findAll(AutomationRetry.class)).hasSize(1);
        assertThat(mongoTemplate.findAll(AutomationRetry.class).get(0).getDoneActions()).as("resumes at the second action").isEqualTo(1);
        verifyNoInteractions(email);
        assertThat(retries.sweepAt(LocalDateTime.now())).as("not due yet").isZero();
        assertThat(retries.sweepAt(LocalDateTime.now().plusMinutes(6))).isEqualTo(1);
        assertThat(followUps("Once only")).as("the first action is not repeated").isEqualTo(1);
        assertThat(mongoTemplate.findAll(AutomationRetry.class)).isEmpty();
        JsonNode r = rule(rid);
        assertThat(r.get("recentLogs").get(0).get("message").asText()).startsWith("OK after");
        assertThat(r.get("failCount").asInt()).isEqualTo(1);
        verifyNoInteractions(email);
    }

    @Test void whenTheRetriesAreUsedUpTheOwnerGetsOneEmailAndNotAnotherWithinTheHour() throws Exception {
        String rid = call(post("/api/automations"), "{\"name\":\"Broken\",\"triggerType\":\"GOAL_ACHIEVED\",\"enabled\":true,\"retryMax\":1,\"retryDelayMinutes\":1,\"actions\":" + actions("Broken follow-up") + "}").get("id").asText();
        doThrow(new RuntimeException("always <down>")).when(notifications).create(eq("Rule note"), any(), any(), any(), any());
        String gid = call(post("/api/goals"), "{\"title\":\"Grow\",\"progress\":0}").get("id").asText();
        call(patch("/api/goals/" + gid + "/progress"), "{\"progress\":100}");
        verifyNoInteractions(email);
        assertThat(retries.sweepAt(LocalDateTime.now().plusMinutes(2))).isEqualTo(1);
        org.mockito.ArgumentCaptor<String> html = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(email, times(1)).sendHtmlEmailForWorkspace(eq(workspaceId), eq(ownerEmail), isNull(), contains("Automation failed: Broken"), html.capture());
        assertThat(html.getValue()).contains("always &lt;down&gt;").contains("after 1 retries");
        assertThat(mongoTemplate.findAll(AutomationRetry.class)).isEmpty();
        assertThat(rule(rid).get("recentLogs").get(0).get("message").asText()).startsWith("Gave up after 1 retries");
        // a second goal fails again within the hour: logged, but no second e-mail
        String g2 = call(post("/api/goals"), "{\"title\":\"Again\",\"progress\":0}").get("id").asText();
        call(patch("/api/goals/" + g2 + "/progress"), "{\"progress\":100}");
        retries.sweepAt(LocalDateTime.now().plusMinutes(4));
        verify(email, times(1)).sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString());
    }

    @Test void aRuleWithNoRetriesFailsOnceAndMailsTheOwnerAtOnce() throws Exception {
        call(post("/api/automations"), "{\"name\":\"No retry\",\"triggerType\":\"GOAL_ACHIEVED\",\"enabled\":true,\"actions\":" + actions("No retry task") + "}");
        doThrow(new RuntimeException("down")).when(notifications).create(eq("Rule note"), any(), any(), any(), any());
        String gid = call(post("/api/goals"), "{\"title\":\"Grow\",\"progress\":0}").get("id").asText();
        call(patch("/api/goals/" + gid + "/progress"), "{\"progress\":100}");
        assertThat(mongoTemplate.findAll(AutomationRetry.class)).isEmpty();
        verify(email, times(1)).sendHtmlEmailForWorkspace(eq(workspaceId), eq(ownerEmail), isNull(), contains("Automation failed"), anyString());
    }

    @Test void aSwitchedOffRuleDropsItsQueuedRetryAndBadRetrySettingsAreRefused() throws Exception {
        String rid = call(post("/api/automations"), "{\"name\":\"Off soon\",\"triggerType\":\"GOAL_ACHIEVED\",\"enabled\":true,\"retryMax\":2,\"actions\":" + actions("Off task") + "}").get("id").asText();
        doThrow(new RuntimeException("down")).when(notifications).create(eq("Rule note"), any(), any(), any(), any());
        String gid = call(post("/api/goals"), "{\"title\":\"Grow\",\"progress\":0}").get("id").asText();
        call(patch("/api/goals/" + gid + "/progress"), "{\"progress\":100}");
        assertThat(mongoTemplate.findAll(AutomationRetry.class)).hasSize(1);
        call(patch("/api/automations/" + rid + "/toggle"), null);
        assertThat(retries.sweepAt(LocalDateTime.now().plusHours(1))).isZero();
        assertThat(mongoTemplate.findAll(AutomationRetry.class)).as("dropped, not run").isEmpty();
        assertThat(status(post("/api/automations"), "{\"name\":\"Bad\",\"triggerType\":\"GOAL_ACHIEVED\",\"retryMax\":9,\"actions\":[]}")).isEqualTo(400);
        assertThat(status(post("/api/automations"), "{\"name\":\"Bad\",\"triggerType\":\"GOAL_ACHIEVED\",\"retryDelayMinutes\":0,\"actions\":[]}")).isEqualTo(400);
    }
}
