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

/** HR-008: company assets issued to people and recovered at exit. */
class HrAssetsApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "hr_assets", "workspace_configs"};
    @Autowired ObjectMapper om;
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

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        me = hire("Me", memberEmail, null);
        report = hire("Report", "report@corp.test", "\"managerId\":\"" + me + "\"");
    }


    String asset(String tag) throws Exception {
        return owner(post(BASE + "/assets"), "{\"tag\":\"" + tag + "\",\"name\":\"Laptop\",\"category\":\"LAPTOP\"}", 201).get("id").asText();
    }
    MvcResult issue(String id, String emp) throws Exception { return call(put(BASE + "/assets/" + id + "/issue"), ownerToken(), workspaceId, "{\"employeeId\":\"" + emp + "\"}"); }

    @Test void issueReturnRetireKeepsAHistoryAndRefusesWrongStates() throws Exception {
        String id = asset("lt-001");
        assertThat(owner(get(BASE + "/assets/" + id), null, 200).get("tag").asText()).isEqualTo("LT-001");
        assertThat(raw(call(post(BASE + "/assets"), ownerToken(), workspaceId, "{\"tag\":\"LT-001\",\"name\":\"x\"}"))).contains("TAG_TAKEN");
        assertThat(raw(call(post(BASE + "/assets"), ownerToken(), workspaceId, "{\"tag\":\"A B\",\"name\":\"x\"}"))).contains("INVALID_TAG");
        assertThat(status(issue(id, me))).isEqualTo(200);
        assertThat(raw(issue(id, report))).as("already issued").contains("NOT_AVAILABLE");
        assertThat(raw(call(put(BASE + "/assets/" + id + "/retire"), ownerToken(), workspaceId, "{}"))).as("issued items can't be retired").contains("NOT_AVAILABLE");
        JsonNode held = json(call(get(BASE + "/employees/" + me + "/assets"), memberToken(), workspaceId, null));
        assertThat(held).hasSize(1);
        assertThat(raw(call(get(BASE + "/employees/" + report + "/assets"), memberToken(), workspaceId, null))).as("can't see another person's items").contains("NOT_FOUND");
        JsonNode back = owner(put(BASE + "/assets/" + id + "/return"), "{\"note\":\"ok\"}", 200);
        assertThat(back.get("status").asText()).isEqualTo("AVAILABLE");
        assertThat(raw(call(put(BASE + "/assets/" + id + "/return"), ownerToken(), workspaceId, "{}"))).contains("NOT_ISSUED");
        assertThat(owner(put(BASE + "/assets/" + id + "/retire"), "{}", 200).get("status").asText()).isEqualTo("RETIRED");
        assertThat(raw(issue(id, me))).contains("NOT_AVAILABLE");
        assertThat(owner(get(BASE + "/assets/" + id), null, 200).get("history")).hasSize(3);
    }

    @Test void onlyHrManagesTheRegisterAndOtherWorkspacesSeeNothing() throws Exception {
        String id = asset("PH-1");
        assertThat(status(asMember(get(BASE + "/assets"), null))).isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/assets"), "{\"tag\":\"Z\",\"name\":\"z\"}"))).isEqualTo(403);
        assertThat(status(call(get(BASE + "/assets/" + id), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
    }

    @Test void leaversKeepingItemsAreListedAndCounted() throws Exception {
        String id = asset("LT-9");
        issue(id, report);
        assertThat(owner(get(BASE + "/assets/unreturned"), null, 200)).isEmpty();
        owner(post(BASE + "/employees/" + report + "/terminate"), "{\"exitDate\":\"" + java.time.LocalDate.now() + "\",\"reason\":\"Resigned\"}", 200);
        JsonNode u = owner(get(BASE + "/assets/unreturned"), null, 200);
        assertThat(u).hasSize(1);
        assertThat(u.get(0).get("holderName").asText()).contains("(left)");
        assertThat(raw(issue(asset("LT-10"), report))).as("nothing can go to a leaver").contains("EMPLOYEE_TERMINATED");
        owner(put(BASE + "/assets/" + id + "/return"), "{}", 200);
        assertThat(owner(get(BASE + "/assets/unreturned"), null, 200)).isEmpty();
    }

    @Test void twoSimultaneousIssuesGiveTheItemToExactlyOnePerson() throws Exception {
        String id = asset("LT-77");
        ExecutorService ex = Executors.newFixedThreadPool(2);
        List<Future<Integer>> fs = new ArrayList<>();
        for (String who : new String[]{me, report}) fs.add(ex.submit(() -> status(issue(id, who))));
        int ok = 0; for (Future<Integer> f : fs) if (f.get() == 200) ok++;
        ex.shutdown();
        assertThat(ok).isEqualTo(1);
    }
}
