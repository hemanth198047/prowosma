package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Every operations module (B6 to B31): it answers its owner, refuses a missing sign-in, and gives another workspace's owner nothing. Plus inventory costing and platform-console access. */
class OpsModulesApiTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;
    static final String[] PATHS = {"/api/assets/me", "/api/automation-hub/templates", "/api/bi/overview", "/api/board/boards", "/api/command/me", "/api/commerce/me", "/api/devqa/me", "/api/expense/me",
        "/api/fieldservice/me", "/api/files/me", "/api/flows/me", "/api/forms/me", "/api/hub/me", "/api/inventory/me", "/api/lowcode/me", "/api/manufacturing/me", "/api/planning/me",
        "/api/prefs/me", "/api/procurement/me", "/api/schedule/me", "/api/secgov/me", "/api/subscriptions/me"};

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        if (token != null) b.header("Authorization", authHeader(token));
        if (ws != null) b.header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    JsonNode ok(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(expect);
        String s = r.getResponse().getContentAsString();
        return s.isBlank() ? null : om.readTree(s);
    }

    @Test void everyModuleAnswersItsOwnerAndNobodyElse() throws Exception {
        for (String p : PATHS) {
            MvcResult mine = call(get(p), ownerToken(), workspaceId, null);
            assertThat(mine.getResponse().getStatus()).as(p + " for the owner: " + mine.getResponse().getContentAsString()).isEqualTo(200);
            MvcResult anon = call(get(p), null, workspaceId, null);
            assertThat(anon.getResponse().getStatus()).as(p + " without sign-in").isIn(401, 403);
            MvcResult other = call(get(p), otherOwnerToken(), workspaceId, null);   // another workspace's owner naming this workspace
            assertThat(other.getResponse().getStatus()).as(p + " for an outsider").isIn(401, 403, 404);
        }
    }

    @Test void platformConsoleRefusesEveryoneWhenNoOwnersAreConfigured() throws Exception {
        MvcResult r = call(get("/api/platform/me"), ownerToken(), workspaceId, null);
        JsonNode n = om.readTree(r.getResponse().getContentAsString());
        assertThat(r.getResponse().getStatus() == 403 || (r.getResponse().getStatus() == 200 && !n.path("owner").asBoolean(false))).as(r.getResponse().getContentAsString()).isTrue();
        MvcResult tenants = call(get("/api/platform/tenants"), ownerToken(), workspaceId, null);
        assertThat(tenants.getResponse().getStatus()).isIn(401, 403);
    }

    @Test void inventoryUsesWeightedAverageCostAndRefusesToGoNegative() throws Exception {
        String item = ok(post("/api/inventory/items"), "{\"sku\":\"W-1\",\"name\":\"Widget\",\"uom\":\"pcs\"}", 201).get("id").asText();
        String wh = ok(post("/api/inventory/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        ok(post("/api/inventory/receive"), "{\"itemId\":\"" + item + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"10\",\"unitCost\":\"10\"}", 200);
        ok(post("/api/inventory/receive"), "{\"itemId\":\"" + item + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"10\",\"unitCost\":\"20\"}", 200);
        JsonNode stock = ok(get("/api/inventory/stock?itemId=" + item), null, 200).get(0);
        assertThat(stock.get("onHand").decimalValue()).isEqualByComparingTo("20");
        assertThat(stock.get("avgCost").decimalValue()).isEqualByComparingTo("15");
        MvcResult tooMuch = call(post("/api/inventory/issue"), ownerToken(), workspaceId, "{\"itemId\":\"" + item + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"21\"}");
        assertThat(tooMuch.getResponse().getStatus()).isIn(400, 409);
        JsonNode after = ok(get("/api/inventory/stock?itemId=" + item), null, 200).get(0);
        assertThat(after.get("onHand").decimalValue()).isEqualByComparingTo("20");
    }

    @Test void inventoryIsPerWorkspace() throws Exception {
        ok(post("/api/inventory/items"), "{\"sku\":\"ONLY-A\",\"name\":\"Only in A\",\"uom\":\"pcs\"}", 201);
        MvcResult other = call(get("/api/inventory/items"), otherOwnerToken(), otherWorkspaceId, null);
        assertThat(other.getResponse().getStatus()).isEqualTo(200);
        assertThat(other.getResponse().getContentAsString()).doesNotContain("ONLY-A");
    }
}
