package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Platform owners can add and remove other owners in the console; nobody else can, and the server-setting owner can't be removed from the console. */
@TestPropertySource(properties = "app.platform.owners=owner@test.com")
class PlatformOwnersApiTest extends OpsApiTestBase {
    @AfterEach void clean() { mongoTemplate.remove(new Query(), "platform_owners"); mongoTemplate.remove(new Query(), "platform_audit"); }

    @Test void onlyAnOwnerCanSeeOrChangeTheList() throws Exception {
        admin(get("/api/platform/owners"), null, 403);
        admin(post("/api/platform/owners"), "{\"email\":\"admin@test.com\"}", 403);      // a workspace admin can't make themselves an owner
        member(delete("/api/platform/owners?email=owner@test.com"), null, 403);
    }

    @Test void anAddedOwnerGetsPlatformAccess_andLosesItWhenRemoved() throws Exception {
        owner(post("/api/platform/owners"), "{\"email\":\"Admin@Test.com\"}", 200);
        assertThat(owner(get("/api/platform/owners"), null, 200).toString()).contains("admin@test.com").contains("SERVER_SETTING").contains("ADDED");
        admin(get("/api/platform/tenants"), null, 200);
        owner(delete("/api/platform/owners?email=admin@test.com"), null, 200);
        admin(get("/api/platform/tenants"), null, 403);
    }

    @Test void checksAreEnforced() throws Exception {
        assertThat(code(owner(post("/api/platform/owners"), "{\"email\":\"not-an-email\"}", 400))).isEqualTo("INVALID_EMAIL");
        assertThat(code(owner(post("/api/platform/owners"), "{\"email\":\"owner@test.com\"}", 400))).isEqualTo("ALREADY_OWNER");
        assertThat(code(owner(delete("/api/platform/owners?email=owner@test.com"), null, 400))).isEqualTo("SERVER_OWNER");
        owner(delete("/api/platform/owners?email=nobody@test.com"), null, 404);
    }

    @Test void additionsAreAudited() throws Exception {
        owner(post("/api/platform/owners"), "{\"email\":\"admin@test.com\"}", 200);
        assertThat(owner(get("/api/platform/audit"), null, 200).toString()).contains("ADD_OWNER").contains("admin@test.com");
    }
}
