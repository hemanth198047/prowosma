package com.prowosma.backend.ops;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** SAAS-010: even when switched on, an approval must age for the grace period before anything is deleted. */
@TestPropertySource(properties = {"app.platform.owners=owner@test.com,other-owner@test.com", "app.platform.deletion-enabled=true", "app.platform.deletion-grace-days=7"})
class TenantDeletionGraceApiTest extends OpsApiTestBase {
    @AfterEach void reset() { mongoTemplate.remove(new Query(), "platform_tenants"); mongoTemplate.remove(new Query(), "platform_deletions"); }

    @Test void nothingIsDeletedInsideTheGracePeriod() throws Exception {
        owner(post("/api/platform/tenants/" + otherWorkspaceId + "/status"), "{\"status\":\"SUSPENDED\",\"reason\":\"Closing the account\"}", 200);
        String req = owner(post("/api/platform/tenants/" + otherWorkspaceId + "/deletion-request"), "{\"reason\":\"Customer asked us to close\"}", 200).get("id").asText();
        as(otherOwnerToken(), otherWorkspaceId, post("/api/platform/deletions/" + req + "/approve"), null, 200);
        assertThat(code(as(otherOwnerToken(), otherWorkspaceId, post("/api/platform/deletions/" + req + "/execute"), "{\"confirm\":\"" + otherWorkspaceId + "\"}", 409))).isEqualTo("GRACE_PERIOD");
        assertThat(mongoTemplate.getCollection("workspaces").countDocuments(new org.bson.Document("_id", otherWorkspaceId))).isEqualTo(1);
    }
}
