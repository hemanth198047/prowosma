package com.prowosma.backend.ops;

import com.prowosma.backend.model.TeamMember;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** SAAS-010: the seat and storage limits on a plan stop NEW additions only; a workspace over its limit keeps what it has; no limit means unlimited. */
@TestPropertySource(properties = "app.platform.owners=owner@test.com")
class PlanQuotasApiTest extends OpsApiTestBase {
    @AfterEach void reopen() { mongoTemplate.remove(new Query(), "platform_tenants"); mongoTemplate.remove(new Query(), "platform_plans"); }

    void plan(String key, int seats, int storageMb) throws Exception {
        owner(post("/api/platform/plans"), "{\"key\":\"" + key + "\",\"name\":\"" + key + "\",\"monthlyPrice\":\"0\",\"annualPrice\":\"0\",\"seatQuota\":" + seats + ",\"storageMb\":" + storageMb + "}", 200);
        owner(post("/api/platform/tenants/" + workspaceId + "/plan"), "{\"planKey\":\"" + key + "\"}", 200);
    }
    long members() { return com.prowosma.backend.config.TenantGate.peopleIn(workspaceId); }
    int addMember(String email) throws Exception { return mvc.perform(post("/api/team").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId).contentType("application/json").content("{\"name\":\"N\",\"email\":\"" + email + "\",\"role\":\"MEMBER\"}")).andReturn().getResponse().getStatus(); }

    @Test void theSeatLimitStopsNewPeopleButNeverRemovesExistingOnes() throws Exception {
        long have = members();
        plan("seats-full", (int) have, 0);
        assertThat(addMember("new1@test.com")).as("workspace is exactly at its limit").isEqualTo(402);
        assertThat(members()).isEqualTo(have);
        plan("seats-one-more", (int) have + 1, 0);
        assertThat(addMember("new1@test.com")).isEqualTo(200);
        assertThat(addMember("new2@test.com")).isEqualTo(402);
        plan("seats-below", 1, 0);                                                    // limit now lower than the people already in
        owner(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/team"), null, 200);
        assertThat(members()).as("nobody is removed or locked out").isEqualTo(have + 1);
        assertThat(addMember("new3@test.com")).isEqualTo(402);
        plan("seats-none", 0, 0);
        assertThat(addMember("new4@test.com")).as("0 means no limit from the plan").isEqualTo(200);
    }

    @Test void theStorageLimitStopsNewUploadsOnly() throws Exception {
        plan("storage-1mb", 0, 1);
        var small = multipart("/api/files/items").file(new MockMultipartFile("file", "a.txt", "text/plain", "hello".getBytes())).header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId);
        assertThat(mvc.perform(small).andReturn().getResponse().getStatus()).isEqualTo(201);
        var big = multipart("/api/files/items").file(new MockMultipartFile("file", "b.bin", "application/octet-stream", new byte[2 * 1024 * 1024])).header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId);
        var r = mvc.perform(big).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(409);
        assertThat(r.getContentAsString()).contains("QUOTA_EXCEEDED");
        plan("storage-none", 0, 0);
        big = multipart("/api/files/items").file(new MockMultipartFile("file", "b.bin", "application/octet-stream", new byte[2 * 1024 * 1024])).header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId);
        assertThat(mvc.perform(big).andReturn().getResponse().getStatus()).as("no plan limit: the workspace-wide setting applies").isEqualTo(201);
    }
}
