package com.prowosma.backend.ops;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** SAAS-010: with the default configuration (switch off) nothing can be deleted; with the switch on, the grace period still applies. */
@TestPropertySource(properties = "app.platform.owners=owner@test.com,other-owner@test.com")
class TenantDeletionSwitchApiTest extends OpsApiTestBase {
    @AfterEach void reset() { mongoTemplate.remove(new Query(), "platform_tenants"); mongoTemplate.remove(new Query(), "platform_deletions"); }

    @Test void deletionIsOffUnlessConfigurationTurnsItOn() throws Exception {
        String req = owner(post("/api/platform/tenants/" + otherWorkspaceId + "/deletion-request"), "{\"reason\":\"Customer asked us to close\"}", 200).get("id").asText();
        as(otherOwnerToken(), otherWorkspaceId, post("/api/platform/deletions/" + req + "/approve"), null, 200);
        assertThat(code(as(otherOwnerToken(), otherWorkspaceId, post("/api/platform/deletions/" + req + "/execute"), "{\"confirm\":\"" + otherWorkspaceId + "\"}", 409))).isEqualTo("DELETION_DISABLED");
        assertThat(mongoTemplate.getCollection("workspaces").countDocuments(new org.bson.Document("_id", otherWorkspaceId))).isEqualTo(1);
    }
}
