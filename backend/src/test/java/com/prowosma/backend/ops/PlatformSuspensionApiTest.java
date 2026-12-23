package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** The platform console with one platform owner configured: only that person can suspend a workspace, a reason is required, and the choice of status is checked. */
@TestPropertySource(properties = "app.platform.owners=owner@test.com")
class PlatformSuspensionApiTest extends OpsApiTestBase {
    @AfterEach void reopen() { mongoTemplate.remove(new Query(), "platform_tenants"); }

    @Test void onlyAConfiguredPlatformOwnerCanSuspendAndAReasonIsRequired() throws Exception {
        admin(get("/api/platform/tenants"), null, 403);
        member(post("/api/platform/tenants/" + workspaceId + "/status"), "{\"status\":\"SUSPENDED\",\"reason\":\"Unpaid invoices\"}", 403);
        assertThat(code(owner(post("/api/platform/tenants/" + workspaceId + "/status"), "{\"status\":\"SUSPENDED\",\"reason\":\"no\"}", 400))).isEqualTo("REASON_REQUIRED");
        assertThat(code(owner(post("/api/platform/tenants/" + workspaceId + "/status"), "{\"status\":\"DELETED\",\"reason\":\"Because I said so\"}", 400))).isEqualTo("INVALID_STATUS");
        owner(post("/api/platform/tenants/no-such-workspace/status"), "{\"status\":\"SUSPENDED\",\"reason\":\"Unpaid invoices\"}", 404);
    }

    @Test void suspendedThenReactivatedIsRecordedInTheAuditTrail() throws Exception {
        // use the other workspace so the owner's own session is unaffected
        JsonNode r = owner(post("/api/platform/tenants/" + otherWorkspaceId + "/status"), "{\"status\":\"SUSPENDED\",\"reason\":\"Unpaid invoices\"}", 200);
        assertThat(r.get("status").asText()).isEqualTo("SUSPENDED");
        owner(post("/api/platform/tenants/" + otherWorkspaceId + "/status"), "{\"status\":\"ACTIVE\",\"reason\":\"\"}", 200);
        assertThat(owner(get("/api/platform/audit"), null, 200).toString()).contains("SUSPEND").contains("REACTIVATE").contains(otherWorkspaceId);
    }

    @Test void aSuspendedWorkspaceIsActuallyClosedToItsUsersAndOpensAgain() throws Exception {
        outsider(get("/api/inventory/items"), null, 200);
        owner(post("/api/platform/tenants/" + otherWorkspaceId + "/status"), "{\"status\":\"SUSPENDED\",\"reason\":\"Unpaid invoices\"}", 200);
        Thread.sleep(16_000);                                                       // the filter caches the answer for 15 seconds
        outsider(get("/api/inventory/items"), null, 423);
        owner(get("/api/inventory/items"), null, 200);                              // other workspaces are unaffected
        owner(post("/api/platform/tenants/" + otherWorkspaceId + "/status"), "{\"status\":\"ACTIVE\",\"reason\":\"\"}", 200);
        Thread.sleep(16_000);
        outsider(get("/api/inventory/items"), null, 200);
    }
}
