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

import org.springframework.mock.web.MockMultipartFile;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** HR-002: teams that cut across departments: admin-only changes, unique names, current employees only, an atomic member list, and a lead who leaves the team stops being lead. */
class HrTeamsApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "hr_teams", "workspace_configs"};
    @Autowired ObjectMapper om;
    @Autowired com.prowosma.backend.service.FileStorageService storage;

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(raw(r)); }
    int status(MvcResult r) { return r.getResponse().getStatus(); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    MvcResult asMember(MockHttpServletRequestBuilder b, String body) throws Exception { return call(b, memberToken(), workspaceId, body); }
    String hire(String first, String email, String extra) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2026-01-05\"" + (extra == null ? "" : "," + extra) + "}", 201).get("id").asText();
    }

    @BeforeEach void clean() { for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c); }

    @Test void teamsAreAdminOnlyUniqueAndTakeCurrentEmployeesOnly() throws Exception {
        String a = hire("Asha", "a@corp.test", null), b = hire("Bo", "b@corp.test", null);
        String team = owner(post(BASE + "/teams"), "{\"name\":\"Launch squad\",\"description\":\"Cross-department\"}", 201).get("id").asText();
        assertThat(status(asMember(post(BASE + "/teams"), "{\"name\":\"Sneaky\"}"))).isEqualTo(403);
        assertThat(raw(call(post(BASE + "/teams"), ownerToken(), workspaceId, "{\"name\":\"launch SQUAD\"}"))).contains("DUPLICATE");
        owner(post(BASE + "/teams"), "{\"name\":\" \"}", 400);
        owner(put(BASE + "/teams/" + team + "/members/" + a), null, 200);
        owner(put(BASE + "/teams/" + team + "/members/" + a), null, 200);                    // adding twice changes nothing
        JsonNode t = owner(put(BASE + "/teams/" + team + "/members/" + b), null, 200);
        assertThat(t.get("members")).hasSize(2);
        owner(put(BASE + "/teams/" + team + "/members/nobody"), null, 400);
        // the lead must be on the team, and removing the lead clears the lead
        owner(put(BASE + "/teams/" + team), "{\"name\":\"Launch squad\",\"leadId\":\"" + a + "\"}", 200);
        JsonNode after = owner(delete(BASE + "/teams/" + team + "/members/" + a), null, 200);
        assertThat(after.get("members")).hasSize(1);
        assertThat(after.get("leadId").isNull()).isTrue();
        // a terminated person cannot be added
        String gone = hire("Gone", "g@corp.test", null);
        owner(post(BASE + "/employees/" + gone + "/terminate"), "{\"exitDate\":\"2026-06-30\"}", 200);
        owner(put(BASE + "/teams/" + team + "/members/" + gone), null, 400);
    }

    @Test void anotherWorkspaceCannotSeeOrChangeTheTeam() throws Exception {
        String team = owner(post(BASE + "/teams"), "{\"name\":\"Private\"}", 201).get("id").asText();
        MvcResult list = call(get(BASE + "/teams"), otherOwnerToken(), otherWorkspaceId, null);
        assertThat(raw(list)).doesNotContain("Private");
        assertThat(status(call(put(BASE + "/teams/" + team), otherOwnerToken(), otherWorkspaceId, "{\"name\":\"Hijack\"}"))).isEqualTo(404);
        assertThat(owner(get(BASE + "/teams"), null, 200).get(0).get("name").asText()).isEqualTo("Private");
    }
}
