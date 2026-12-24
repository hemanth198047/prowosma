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

/** Exit interviews (HR-008): leavers only, HR only, summary hidden below five interviews. */
class HrExitInterviewApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "hr_exit_interviews", "workspace_configs"};
    @Autowired ObjectMapper om;
    @Autowired com.prowosma.backend.service.FileStorageService storage;
    String me, report;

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
    @org.junit.jupiter.api.AfterEach
    void removeStoredFiles() {
        for (com.prowosma.backend.hr.model.HrDocument d : mongoTemplate.findAll(com.prowosma.backend.hr.model.HrDocument.class)) { try { storage.delete(d.getStoredName()); } catch (Exception ignored) { /* best effort */ } }
    }

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        me = hire("Me", memberEmail, null);
        report = hire("Report", "report@corp.test", "\"managerId\":\"" + me + "\"");
    }

    String leaver(String n) throws Exception {
        String id = hire(n, n.toLowerCase() + "@corp.test", null);
        owner(post(BASE + "/employees/" + id + "/terminate"), "{\"exitDate\":\"2026-12-01\",\"exitReason\":\"Resigned\"}", 200);
        return id;
    }
    String body(String reason) { return "{\"conductedOn\":\"2026-12-01\",\"primaryReason\":\"" + reason + "\",\"wouldRecommend\":\"YES\",\"wouldReturn\":\"MAYBE\",\"whatWorked\":\"Flexible hours\",\"whatToImprove\":\"Career paths\"}"; }

    @Test void onlyPeopleWhoHaveLeftCanHaveOneAndItCanBeReplaced() throws Exception {
        owner(put(BASE + "/employees/" + me + "/exit-interview"), body("PERSONAL"), 409);              // still employed
        String id = leaver("Lena");
        JsonNode saved = owner(put(BASE + "/employees/" + id + "/exit-interview"), body("BETTER_PAY"), 200);
        assertThat(saved.get("primaryReason").asText()).isEqualTo("BETTER_PAY");
        owner(put(BASE + "/employees/" + id + "/exit-interview"), body("MANAGER"), 200);
        assertThat(owner(get(BASE + "/employees/" + id + "/exit-interview"), null, 200).get("primaryReason").asText()).isEqualTo("MANAGER");
        assertThat(mongoTemplate.count(new Query(), "hr_exit_interviews")).isEqualTo(1);              // replaced, not duplicated
    }

    @Test void inputIsCheckedAndNonHrCannotReadOrWrite() throws Exception {
        String id = leaver("Lena");
        owner(put(BASE + "/employees/" + id + "/exit-interview"), body("BORED"), 400);
        owner(put(BASE + "/employees/" + id + "/exit-interview"), body("PERSONAL").replace("\"YES\"", "\"SURE\""), 400);
        owner(put(BASE + "/employees/" + id + "/exit-interview"), body("PERSONAL").replace("2026-12-01", "01/12/2026"), 400);
        assertThat(status(asMember(put(BASE + "/employees/" + id + "/exit-interview"), body("PERSONAL")))).isEqualTo(403);
        assertThat(status(asMember(get(BASE + "/employees/" + id + "/exit-interview"), null))).isEqualTo(403);
        assertThat(status(asMember(get(BASE + "/exit-interviews/summary"), null))).isEqualTo(403);
        assertThat(status(call(put(BASE + "/employees/" + id + "/exit-interview"), ownerToken(), otherWorkspaceId, body("PERSONAL")))).isIn(403, 404);
    }

    @Test void theSummaryStaysHiddenUntilFiveInterviewsThenShowsCountsWithoutNames() throws Exception {
        for (int i = 0; i < 4; i++) owner(put(BASE + "/employees/" + leaver("Leaver" + i) + "/exit-interview"), body(i % 2 == 0 ? "BETTER_PAY" : "MANAGER"), 200);
        JsonNode s = owner(get(BASE + "/exit-interviews/summary"), null, 200);
        assertThat(s.get("hidden").asBoolean()).isTrue();
        assertThat(s.has("reasons")).isFalse();
        owner(put(BASE + "/employees/" + leaver("Leaver4") + "/exit-interview"), body("BETTER_PAY"), 200);
        s = owner(get(BASE + "/exit-interviews/summary"), null, 200);
        assertThat(s.get("hidden").asBoolean()).isFalse();
        assertThat(s.get("reasons").get("BETTER_PAY").asInt()).isEqualTo(3);
        assertThat(s.get("wouldRecommend").get("YES").asInt()).isEqualTo(5);
        assertThat(s.toString()).doesNotContain("Leaver").doesNotContain("corp.test");
    }
}
