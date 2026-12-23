package com.prowosma.backend.hr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Hybrid-day planning through the API: own plan only, aggregate counts for everyone, names only for people the viewer manages. */
class HrWorkPlanApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    @Autowired ObjectMapper om;

    @BeforeEach void reset() { for (String c : new String[]{"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_work_plans", "workspace_configs"}) mongoTemplate.remove(new Query(), c); }

    MvcResult call(MockHttpServletRequestBuilder b, String token, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", workspaceId);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(r.getResponse().getContentAsString()); }
    void hire(String first, String email) throws Exception {
        MvcResult r = call(post(BASE + "/employees"), ownerToken(), "{\"firstName\":\"" + first + "\",\"lastName\":\"Test\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2026-01-05\"}");
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
    }

    @Test void planningIsPerPersonAndPerDay_andCountsAreVisibleToEveryone() throws Exception {
        hire("Owner", ownerEmail); hire("Mem", memberEmail);
        String day = LocalDate.now().plusDays(3).toString();
        assertThat(call(put(BASE + "/work-plan/mine/" + day), ownerToken(), "{\"mode\":\"IN_OFFICE\"}").getResponse().getStatus()).isEqualTo(200);
        assertThat(call(put(BASE + "/work-plan/mine/" + day), memberToken(), "{\"mode\":\"REMOTE\"}").getResponse().getStatus()).isEqualTo(200);
        // changing the plan replaces it; it does not add a second one
        call(put(BASE + "/work-plan/mine/" + day), memberToken(), "{\"mode\":\"IN_OFFICE\"}");
        JsonNode mine = json(call(get(BASE + "/work-plan/mine"), memberToken(), null));
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).get("mode").asText()).isEqualTo("IN_OFFICE");

        JsonNode asMember = json(call(get(BASE + "/work-plan/team"), memberToken(), null));
        assertThat(asMember.get(0).get("IN_OFFICE").asInt()).isEqualTo(2);
        assertThat(asMember.get(0).get("REMOTE").asInt()).isZero();
        assertThat(asMember.get(0).get("people")).isEmpty(); // a plain member manages nobody: counts only, no names

        JsonNode asOwner = json(call(get(BASE + "/work-plan/team"), ownerToken(), null));
        assertThat(asOwner.get(0).get("people")).hasSize(2);
    }

    @Test void badDaysAndModesAreRefused() throws Exception {
        hire("Mem", memberEmail);
        String yesterday = LocalDate.now().minusDays(1).toString();
        assertThat(call(put(BASE + "/work-plan/mine/" + yesterday), memberToken(), "{\"mode\":\"REMOTE\"}").getResponse().getStatus()).isEqualTo(400);
        assertThat(call(put(BASE + "/work-plan/mine/" + LocalDate.now().plusDays(200)), memberToken(), "{\"mode\":\"REMOTE\"}").getResponse().getStatus()).isEqualTo(400);
        assertThat(call(put(BASE + "/work-plan/mine/" + LocalDate.now().plusDays(2)), memberToken(), "{\"mode\":\"BEACH\"}").getResponse().getStatus()).isEqualTo(400);
        assertThat(call(put(BASE + "/work-plan/mine/not-a-date"), memberToken(), "{\"mode\":\"REMOTE\"}").getResponse().getStatus()).isEqualTo(400);
        assertThat(call(get(BASE + "/work-plan/team?from=2027-01-01&to=2027-06-01"), memberToken(), null).getResponse().getStatus()).isEqualTo(400);
    }

    @Test void plansOfPeopleWhoHaveLeftAreNotCounted() throws Exception {
        hire("Owner", ownerEmail); hire("Mem", memberEmail);
        String day = LocalDate.now().plusDays(3).toString();
        call(put(BASE + "/work-plan/mine/" + day), ownerToken(), "{\"mode\":\"IN_OFFICE\"}");
        call(put(BASE + "/work-plan/mine/" + day), memberToken(), "{\"mode\":\"IN_OFFICE\"}");
        mongoTemplate.updateFirst(Query.query(org.springframework.data.mongodb.core.query.Criteria.where("workEmail").is(memberEmail.toLowerCase())), new org.springframework.data.mongodb.core.query.Update().set("status", "TERMINATED"), "hr_employees");
        JsonNode t = json(call(get(BASE + "/work-plan/team"), ownerToken(), null));
        assertThat(t.get(0).get("IN_OFFICE").asInt()).isEqualTo(1);
    }

    @Test void aBlankModeClearsThePlan() throws Exception {
        hire("Mem", memberEmail);
        String day = LocalDate.now().plusDays(1).toString();
        call(put(BASE + "/work-plan/mine/" + day), memberToken(), "{\"mode\":\"REMOTE\"}");
        call(put(BASE + "/work-plan/mine/" + day), memberToken(), "{\"mode\":\"\"}");
        assertThat(json(call(get(BASE + "/work-plan/mine"), memberToken(), null))).isEmpty();
    }

    @Test void plansStayInsideTheirWorkspace() throws Exception {
        hire("Mem", memberEmail);
        String day = LocalDate.now().plusDays(1).toString();
        call(put(BASE + "/work-plan/mine/" + day), memberToken(), "{\"mode\":\"REMOTE\"}");
        MvcResult r = mvc.perform(get(BASE + "/work-plan/team").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", otherWorkspaceId)).andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContain(day);
    }
}
