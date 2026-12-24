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

/** HR-012: promotions, transfers and title changes: HR only, reason required, applied through the normal update, append-only history, never touches pay. */
class HrPromotionsApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "hr_promotions", "workspace_configs"};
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

    @Test void aPromotionChangesTheEmployeeAndLeavesAnAppendOnlyRecord() throws Exception {
        String jr = owner(post(BASE + "/designations"), "{\"title\":\"Engineer\"}", 201).get("id").asText();
        String sr = owner(post(BASE + "/designations"), "{\"title\":\"Senior engineer\"}", 201).get("id").asText();
        String eng = owner(post(BASE + "/departments"), "{\"name\":\"Eng\"}", 201).get("id").asText();
        String ops = owner(post(BASE + "/departments"), "{\"name\":\"Ops\"}", 201).get("id").asText();
        String boss = hire("Boss", "boss@corp.test", null);
        String e = hire("Asha", "a@corp.test", "\"designationId\":\"" + jr + "\",\"departmentId\":\"" + eng + "\"");
        String url = BASE + "/employees/" + e + "/promotions";
        JsonNode p = owner(post(url), "{\"kind\":\"PROMOTION\",\"designationId\":\"" + sr + "\",\"managerId\":\"" + boss + "\",\"effectiveDate\":\"2026-03-01\",\"reason\":\"Strong year\"}", 201);
        assertThat(p.get("fromDesignation").asText()).isEqualTo("Engineer");
        assertThat(p.get("toDesignation").asText()).isEqualTo("Senior engineer");
        JsonNode emp = owner(get(BASE + "/employees/" + e), null, 200);
        assertThat(emp.get("designationId").asText()).isEqualTo(sr);
        assertThat(emp.get("managerId").asText()).isEqualTo(boss);
        assertThat(emp.get("departmentId").asText()).as("not named, so unchanged").isEqualTo(eng);
        owner(post(url), "{\"kind\":\"TRANSFER\",\"departmentId\":\"" + ops + "\",\"effectiveDate\":\"2026-04-01\",\"reason\":\"Moved to ops\"}", 201);
        JsonNode list = owner(get(url), null, 200);
        assertThat(list).hasSize(2);
        assertThat(list.get(0).get("effectiveDate").asText()).as("newest first").isEqualTo("2026-04-01");
        assertThat(list.toString()).doesNotContain("salary").doesNotContain("Salary");
        assertThat(mongoTemplate.count(new Query(), "hr_promotions")).isEqualTo(2);
    }

    @Test void refusalsLeaveNothingBehind() throws Exception {
        String d = owner(post(BASE + "/designations"), "{\"title\":\"Lead\"}", 201).get("id").asText();
        String e = hire("Asha", "a@corp.test", null);
        String url = BASE + "/employees/" + e + "/promotions";
        String ok = "\"designationId\":\"" + d + "\",\"effectiveDate\":\"2026-03-01\",\"reason\":\"r\"";
        assertThat(raw(call(post(url), ownerToken(), workspaceId, "{\"designationId\":\"" + d + "\",\"reason\":\" \"}"))).contains("INVALID_REASON");
        assertThat(raw(call(post(url), ownerToken(), workspaceId, "{\"kind\":\"DEMOTION\"," + ok + "}"))).contains("INVALID_KIND");
        assertThat(raw(call(post(url), ownerToken(), workspaceId, "{\"designationId\":\"" + d + "\",\"effectiveDate\":\"2999-01-01\",\"reason\":\"r\"}"))).contains("FUTURE_DATE");
        assertThat(raw(call(post(url), ownerToken(), workspaceId, "{\"designationId\":\"" + d + "\",\"effectiveDate\":\"2025-01-01\",\"reason\":\"r\"}"))).contains("BEFORE_JOINING");
        assertThat(raw(call(post(url), ownerToken(), workspaceId, "{\"effectiveDate\":\"2026-03-01\",\"reason\":\"r\"}"))).contains("NO_CHANGE");
        owner(post(url), "{\"designationId\":\"nope\",\"effectiveDate\":\"2026-03-01\",\"reason\":\"r\"}", 400);          // unknown designation: nothing recorded
        owner(post(url), "{\"managerId\":\"" + e + "\",\"effectiveDate\":\"2026-03-01\",\"reason\":\"r\"}", 400);          // cannot report to yourself
        assertThat(status(asMember(post(url), "{" + ok + "}"))).isEqualTo(403);
        assertThat(status(call(post(url), otherOwnerToken(), otherWorkspaceId, "{" + ok + "}"))).isEqualTo(404);
        assertThat(mongoTemplate.count(new Query(), "hr_promotions")).isZero();
        assertThat(owner(get(BASE + "/employees/" + e), null, 200).path("designationId").isMissingNode() || owner(get(BASE + "/employees/" + e), null, 200).path("designationId").isNull()).isTrue();
        // a leaver cannot be promoted
        owner(post(BASE + "/employees/" + e + "/terminate"), "{\"exitDate\":\"2026-06-30\"}", 200);
        assertThat(raw(call(post(url), ownerToken(), workspaceId, "{" + ok + "}"))).contains("TERMINATED");
    }
}
