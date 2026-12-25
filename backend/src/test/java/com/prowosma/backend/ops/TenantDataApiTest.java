package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.prowosma.backend.platform.TenantData;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** SAAS-010: tenant data export (workspace owner only, credentials left out, only that workspace's records) and the guarded deletion (enabled, grace period over, suspended, id typed back). */
@TestPropertySource(properties = {"app.platform.owners=owner@test.com,other-owner@test.com", "app.platform.deletion-enabled=true", "app.platform.deletion-grace-days=0"})
class TenantDataApiTest extends OpsApiTestBase {
    @Autowired TenantData data;
    @AfterEach void reset() { mongoTemplate.remove(new Query(), "platform_tenants"); mongoTemplate.remove(new Query(), "platform_deletions"); mongoTemplate.remove(new Query(), "seed_things"); mongoTemplate.remove(new Query(), "file_items"); }

    void seed() {
        mongoTemplate.getCollection("seed_things").insertOne(new Document("_id", "mine").append("organizationId", workspaceId).append("title", "Mine").append("apiKey", "k-123").append("nested", new Document("accessToken", "t-1").append("visible", "yes")));
        mongoTemplate.getCollection("seed_things").insertOne(new Document("_id", "theirs").append("organizationId", otherWorkspaceId).append("title", "Theirs"));
        mongoTemplate.getCollection("seed_things").insertOne(new Document("_id", "legacy").append("workspaceId", workspaceId).append("title", "Legacy key"));
    }
    Map<String, String> unzip(byte[] zip) throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) { ZipEntry e; while ((e = z.getNextEntry()) != null) out.put(e.getName(), new String(z.readAllBytes(), StandardCharsets.UTF_8)); }
        return out;
    }

    @Test void theExportHoldsOnlyThisWorkspacesRecordsAndNoCredentials() throws Exception {
        seed();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); data.export(workspaceId, bytes);
        Map<String, String> files = unzip(bytes.toByteArray());
        String things = files.get("data/seed_things.jsonl");
        assertThat(things).contains("Mine").contains("Legacy key").contains("\"visible\"").doesNotContain("Theirs").doesNotContain("k-123").doesNotContain("t-1\"").doesNotContain("apiKey").doesNotContain("accessToken");
        String all = String.join("\n", files.values());
        assertThat(all).as("no password hashes anywhere").doesNotContainIgnoringCase("passwordHash").doesNotContainIgnoringCase("\"password\"");
        assertThat(all).doesNotContain(otherWorkspaceId);
        assertThat(files.get("manifest.json")).contains("seed_things").contains(workspaceId);
        assertThat(files).doesNotContainKeys("data/platform_tenants.jsonl");
    }

    @Test void onlyTheWorkspaceOwnerCanExportAndEachExportIsRecorded() throws Exception {
        member(get("/api/workspace-data/export/preview"), null, 403);
        admin(get("/api/workspace-data/export/preview"), null, 403);
        assertThat(owner(get("/api/workspace-data/export/preview"), null, 200).get("records").size()).isGreaterThan(0);
        MvcResult done = mvc.perform(get("/api/workspace-data/export").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId)).andReturn();
        assertThat(done.getResponse().getStatus()).isEqualTo(200);
        assertThat(done.getResponse().getContentType()).isEqualTo("application/zip");
        assertThat(unzip(done.getResponse().getContentAsByteArray())).containsKey("manifest.json");
        assertThat(mongoTemplate.getCollection("workspace_exports").countDocuments(new Document("organizationId", workspaceId))).isEqualTo(1);
        mvc.perform(get("/api/workspace-data/export").header("Authorization", authHeader(memberToken())).header("X-Workspace-Id", workspaceId)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }

    @Test void deletionRemovesOnlyTheTargetWorkspaceAndOnlyAfterEverySafeguard() throws Exception {
        seed();
        String target = otherWorkspaceId;
        long mineBefore = mongoTemplate.getCollection("seed_things").countDocuments(new Document("organizationId", workspaceId));
        String req = owner(post("/api/platform/tenants/" + target + "/deletion-request"), "{\"reason\":\"Customer asked us to close the account\"}", 200).get("id").asText();
        assertThat(code(owner(post("/api/platform/deletions/" + req + "/execute"), "{\"confirm\":\"" + target + "\"}", 409))).as("not approved yet").isEqualTo("NOT_APPROVED");
        outsiderAsPlatformOwner(post("/api/platform/deletions/" + req + "/approve"), null, 200);
        member(get("/api/platform/deletions/" + req + "/preview"), null, 403);
        JsonNode pv = owner(get("/api/platform/deletions/" + req + "/preview"), null, 200);
        assertThat(pv.get("records").has("seed_things")).isTrue();
        assertThat(pv.get("suspended").asBoolean()).isFalse();
        assertThat(mongoTemplate.getCollection("seed_things").countDocuments(new Document("organizationId", target))).as("preview deletes nothing").isEqualTo(1);
        assertThat(code(owner(post("/api/platform/deletions/" + req + "/execute"), "{\"confirm\":\"" + target + "\"}", 409))).as("the requester cannot carry it out").isEqualTo("OWN_REQUEST");
        assertThat(code(outsiderAsPlatformOwner(post("/api/platform/deletions/" + req + "/execute"), "{\"confirm\":\"" + target + "\"}", 409))).isEqualTo("NOT_SUSPENDED");
        owner(post("/api/platform/tenants/" + target + "/status"), "{\"status\":\"SUSPENDED\",\"reason\":\"Closing the account\"}", 200);
        assertThat(code(outsiderAsPlatformOwner(post("/api/platform/deletions/" + req + "/execute"), "{\"confirm\":\"wrong\"}", 400))).isEqualTo("CONFIRM_MISMATCH");
        JsonNode res = outsiderAsPlatformOwner(post("/api/platform/deletions/" + req + "/execute"), "{\"confirm\":\"" + target + "\"}", 200);
        assertThat(res.get("removed").has("seed_things")).isTrue();
        assertThat(mongoTemplate.getCollection("seed_things").countDocuments(new Document("organizationId", target))).isZero();
        assertThat(mongoTemplate.getCollection("workspaces").countDocuments(new Document("_id", target))).isZero();
        assertThat(mongoTemplate.getCollection("seed_things").countDocuments(new Document("organizationId", workspaceId))).as("the other workspace is untouched").isEqualTo(mineBefore);
        assertThat(mongoTemplate.getCollection("workspaces").countDocuments(new Document("_id", workspaceId))).isEqualTo(1);
        assertThat(code(as(ownerToken(), workspaceId, post("/api/platform/deletions/" + req + "/execute"), "{\"confirm\":\"" + target + "\"}", 409))).as("cannot run twice").isEqualTo("NOT_APPROVED");
        assertThat(owner(get("/api/platform/audit"), null, 200).toString()).contains("DELETION_EXECUTED");
    }

    JsonNode outsiderAsPlatformOwner(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b, String body, int expect) throws Exception { return as(otherOwnerToken(), otherWorkspaceId, b, body, expect); }

    String approvedRequest(String target) throws Exception {
        String req = owner(post("/api/platform/tenants/" + target + "/deletion-request"), "{\"reason\":\"Customer asked us to close the account\"}", 200).get("id").asText();
        outsiderAsPlatformOwner(post("/api/platform/deletions/" + req + "/approve"), null, 200);
        owner(post("/api/platform/tenants/" + target + "/status"), "{\"status\":\"SUSPENDED\",\"reason\":\"Closing the account\"}", 200);
        return req;
    }

    @Test void aPersonWhoAlsoBelongsToAnotherWorkspaceKeepsTheirAccountAndRecordsKeyedByIdAreRemoved() throws Exception {
        String target = otherWorkspaceId;
        mongoTemplate.getCollection("seed_things").insertOne(new Document("_id", target).append("title", "Settings keyed by workspace id"));
        Document sharedUser = mongoTemplate.getCollection("users").find(new Document("email", memberEmail)).first();   // signed in under the target workspace, still a team member of the first one
        mongoTemplate.getCollection("users").updateOne(new Document("_id", sharedUser.get("_id")), new Document("$set", new Document("organizationId", target)));
        mongoTemplate.getCollection("users").insertOne(new Document("_id", "only-here").append("email", "only-here@test.com").append("organizationId", target).append("name", "Only"));
        String req = approvedRequest(target);
        outsiderAsPlatformOwner(post("/api/platform/deletions/" + req + "/execute"), "{\"confirm\":\"" + target + "\"}", 200);
        Document kept = mongoTemplate.getCollection("users").find(new Document("_id", sharedUser.get("_id"))).first();
        assertThat(kept).as("their account survives").isNotNull();
        assertThat(kept.getString("organizationId")).as("and now belongs to the workspace they are still a member of").isEqualTo(workspaceId);
        assertThat(mongoTemplate.getCollection("users").countDocuments(new Document("_id", "only-here"))).isZero();
        assertThat(mongoTemplate.getCollection("seed_things").countDocuments(new Document("_id", target))).isZero();
    }

    @Test void legalHoldBlocksDeletionAndTheExportListsNoSecretLookingFields() throws Exception {
        String target = otherWorkspaceId;
        mongoTemplate.getCollection("file_items").insertOne(new Document("_id", "held").append("organizationId", target).append("name", "contract.pdf").append("legalHold", true).append("versions", new java.util.ArrayList<>()));
        String req = approvedRequest(target);
        assertThat(code(outsiderAsPlatformOwner(post("/api/platform/deletions/" + req + "/execute"), "{\"confirm\":\"" + target + "\"}", 409))).isEqualTo("LEGAL_HOLD");
        assertThat(mongoTemplate.getCollection("workspaces").countDocuments(new Document("_id", target))).isEqualTo(1);
        assertThat(outsiderAsPlatformOwner(get("/api/platform/deletions/" + req + "/preview"), null, 200).get("blockers").toString()).contains("LEGAL_HOLD");
        mongoTemplate.getCollection("file_items").deleteOne(new Document("_id", "held"));
        mongoTemplate.getCollection("seed_things").insertOne(new Document("_id", "secrets").append("organizationId", workspaceId).append("keyHash", "h1").append("refreshTokenEnc", "e1").append("clientKey", "c1").append("recoveryCodes", java.util.List.of("r1")).append("webhookUrl", "https://x/hook").append("totpSecret", "t1").append("fine", "ok"));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); data.export(workspaceId, bytes);
        String things = unzip(bytes.toByteArray()).get("data/seed_things.jsonl");
        assertThat(things).contains("\"fine\"").doesNotContain("keyHash").doesNotContain("refreshTokenEnc").doesNotContain("clientKey").doesNotContain("recoveryCodes").doesNotContain("webhookUrl").doesNotContain("totpSecret");
    }
}
