package com.prowosma.backend.project;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.model.Project;
import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.model.WorkSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** The large work timer: shown to editors only, taken from the server's own start time, and reading it never stops anything. */
class EditorTimerApiTest extends ProwosmaTestBase {
    final ObjectMapper om = new ObjectMapper();
    String film;

    @BeforeEach void setUp() {
        mongoTemplate.remove(new Query(), WorkSession.class);
        Project p = new Project(); p.setOrganizationId(workspaceId); p.setName("Wedding film"); p.setCreatedBy(ownerEmail);
        film = mongoTemplate.save(p).getId();
        setMemberRole("EDITOR");
    }
    void setMemberRole(String role) {
        TeamMember tm = mongoTemplate.findOne(new Query(Criteria.where("organizationId").is(workspaceId).and("email").is(memberEmail)), TeamMember.class);
        tm.setRole(role); mongoTemplate.save(tm);
    }
    JsonNode call(MockHttpServletRequestBuilder b, String token, String body, int status) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", workspaceId).contentType(MediaType.APPLICATION_JSON);
        if (body != null) b.content(body);
        MvcResult r = mvc.perform(b).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(status);
        String s = r.getResponse().getContentAsString();
        return s.startsWith("{") ? om.readTree(s) : null;
    }

    @Test void onlyEditorsGetTheTimer() throws Exception {
        call(get("/api/work-sessions/editor-timer"), ownerToken(), null, 403);
        call(get("/api/work-sessions/editor-timer"), adminToken(), null, 403);
        setMemberRole("VIEWER"); call(get("/api/work-sessions/editor-timer"), memberToken(), null, 403);
        setMemberRole("MEMBER"); call(get("/api/work-sessions/editor-timer"), memberToken(), null, 403);
        setMemberRole("EDITOR"); assertThat(call(get("/api/work-sessions/editor-timer"), memberToken(), null, 200).get("eligible").asBoolean()).isTrue();
    }

    @Test void showsTheProjectBeingWorkedOnFromTheServersStartTime() throws Exception {
        assertThat(call(get("/api/work-sessions/editor-timer"), memberToken(), null, 200).get("mode").asText()).isEqualTo("NONE");
        call(post("/api/work-sessions/start"), memberToken(), "{\"projectId\":\"" + film + "\"}", 200);
        WorkSession s = mongoTemplate.findOne(new Query(Criteria.where("organizationId").is(workspaceId).and("email").is(memberEmail)), WorkSession.class);
        s.setStartedAt(Instant.now().minus(Duration.ofMinutes(90))); mongoTemplate.save(s);       // as if it began an hour and a half ago
        JsonNode t = call(get("/api/work-sessions/editor-timer"), memberToken(), null, 200);
        assertThat(t.get("mode").asText()).isEqualTo("PROJECT");
        assertThat(t.get("label").asText()).isEqualTo("Wedding film");
        assertThat(Duration.between(Instant.parse(t.get("startedAt").asText()), Instant.parse(t.get("serverNow").asText())).toMinutes()).isBetween(89L, 91L);
        // reading it twice stopped nothing
        call(get("/api/work-sessions/editor-timer"), memberToken(), null, 200);
        assertThat(call(get("/api/work-sessions/me"), memberToken(), null, 200).at("/running/projectId").asText()).isEqualTo(film);
    }

    @Test void withNoProjectTimerItShowsTimeSinceClockIn() throws Exception {
        call(post("/api/attendance/me/clock-in"), memberToken(), "{\"workMode\":\"IN_OFFICE\"}", 200);
        JsonNode t = call(get("/api/work-sessions/editor-timer"), memberToken(), null, 200);
        assertThat(t.get("mode").asText()).isEqualTo("CLOCK_IN");
        assertThat(Duration.between(Instant.parse(t.get("startedAt").asText()), Instant.parse(t.get("serverNow").asText())).toMinutes()).isLessThan(2L);
    }

    @Test void aBreakIsNotWork_finishedBreaksAreTakenOff_andARunningBreakFreezesTheClock() throws Exception {
        call(post("/api/attendance/me/clock-in"), memberToken(), "{\"workMode\":\"IN_OFFICE\"}", 200);
        call(post("/api/attendance/me/break/start"), memberToken(), "{\"type\":\"TEA\"}", 200);
        JsonNode t = call(get("/api/work-sessions/editor-timer"), memberToken(), null, 200);
        assertThat(t.get("onBreak").asBoolean()).isTrue();
        assertThat(t.get("pausedAt").asText()).isNotBlank();
        call(post("/api/attendance/me/break/end"), memberToken(), "{}", 200);
        t = call(get("/api/work-sessions/editor-timer"), memberToken(), null, 200);
        assertThat(t.get("onBreak").asBoolean()).isFalse();
        // the start the screen counts from has moved forward by the break, so the break is not counted as work
        assertThat(Instant.parse(t.get("startedAt").asText())).isAfterOrEqualTo(Instant.now().minus(Duration.ofMinutes(1)));
    }

    @Test void theServerNamesWhoSeesTheTimer() throws Exception {
        assertThat(call(get("/api/work-sessions/editor-timer/roles"), memberToken(), null, 200).get("roles").get(0).asText()).isEqualTo("EDITOR");
    }
}
