package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.model.WorkspaceConfig;
import com.prowosma.backend.repository.WorkspaceConfigRepository;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Purchase orders end to end (hand-computed), refused repeats and invalid transitions, manager-only actions, access by id across workspaces, and a module switched off. */
class ProcurementAndIsolationApiTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;
    @Autowired WorkspaceConfigRepository configs;
    String item, wh, supplier;

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    JsonNode as(String token, String ws, MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, token, ws, body);
        String s = r.getResponse().getContentAsString();
        assertThat(r.getResponse().getStatus()).as(s).isEqualTo(expect);
        return s.isBlank() ? null : om.readTree(s);
    }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception { return as(ownerToken(), workspaceId, b, body, expect); }

    @BeforeEach
    void seed() throws Exception {
        for (String c : new String[]{"inv_items", "inv_warehouses", "inv_stock", "inv_movements", "prc_suppliers", "prc_orders", "prc_receipts"}) mongoTemplate.remove(new Query(), c);
        item = owner(post("/api/inventory/items"), "{\"sku\":\"P-1\",\"name\":\"Part\",\"uom\":\"pcs\"}", 201).get("id").asText();
        wh = owner(post("/api/inventory/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        supplier = owner(post("/api/procurement/suppliers"), "{\"code\":\"ACME\",\"name\":\"Acme\",\"status\":\"APPROVED\"}", 201).get("id").asText();
    }
    JsonNode find(String id) throws Exception {
        for (JsonNode o : owner(get("/api/procurement/orders"), null, 200)) if (id.equals(o.get("id").asText())) return o;
        throw new AssertionError("order not listed: " + id);
    }
    String order() throws Exception {
        return owner(post("/api/procurement/orders"), "{\"supplierId\":\"" + supplier + "\",\"warehouseId\":\"" + wh + "\",\"currency\":\"INR\",\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"10\",\"unitPrice\":\"12.50\"}]}", 201).get("id").asText();
    }

    @Test void orderTotalReceiptStockAndRefusedRepeats() throws Exception {
        String id = order();
        assertThat(find(id).get("total").decimalValue()).isEqualByComparingTo("125.00");
        owner(post("/api/procurement/orders/" + id + "/receive"), "{\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"4\"}]}", 409);   // not approved yet
        owner(post("/api/procurement/orders/" + id + "/submit"), null, 200);
        owner(post("/api/procurement/orders/" + id + "/approve"), null, 403);                     // the preparer can't approve their own order
        as(adminToken(), workspaceId, post("/api/procurement/orders/" + id + "/approve"), null, 200);
        as(adminToken(), workspaceId, post("/api/procurement/orders/" + id + "/approve"), null, 409);   // double approval refused
        owner(post("/api/procurement/orders/" + id + "/receive"), "{\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"4\"}]}", 200);
        owner(post("/api/procurement/orders/" + id + "/receive"), "{\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"7\"}]}", 409);   // 4 + 7 > 10
        JsonNode stock = owner(get("/api/inventory/stock?itemId=" + item), null, 200).get(0);
        assertThat(stock.get("onHand").decimalValue()).isEqualByComparingTo("4");
        assertThat(stock.get("avgCost").decimalValue()).isEqualByComparingTo("12.5");
        owner(post("/api/procurement/orders/" + id + "/receive"), "{\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"6\"}]}", 200);
        assertThat(find(id).get("status").asText()).isEqualTo("RECEIVED");
        owner(post("/api/procurement/orders/" + id + "/cancel"), null, 409);                      // goods were received
    }

    @Test void anOrdinaryMemberCannotManage() throws Exception {
        String id = order();
        as(memberToken(), workspaceId, get("/api/procurement/me"), null, 200);
        as(memberToken(), workspaceId, post("/api/procurement/suppliers"), "{\"code\":\"X\",\"name\":\"X\"}", 403);
        as(memberToken(), workspaceId, post("/api/procurement/orders/" + id + "/submit"), null, 403);
        as(memberToken(), workspaceId, post("/api/inventory/receive"), "{\"itemId\":\"" + item + "\",\"warehouseId\":\"" + wh + "\",\"quantity\":\"1\",\"unitCost\":\"1\"}", 403);
    }

    @Test void orderToAnUnapprovedSupplierIsRefused() throws Exception {
        String s2 = owner(post("/api/procurement/suppliers"), "{\"code\":\"NEW\",\"name\":\"New\"}", 201).get("id").asText();
        owner(post("/api/procurement/orders"), "{\"supplierId\":\"" + s2 + "\",\"warehouseId\":\"" + wh + "\",\"currency\":\"INR\",\"lines\":[{\"itemId\":\"" + item + "\",\"quantity\":\"1\",\"unitPrice\":\"1\"}]}", 409);
    }

    @Test void recordsAreUnreachableByIdFromAnotherWorkspace() throws Exception {
        String id = order();
        // The other workspace's owner, using their OWN workspace, asks for and changes workspace A's records by id.
        // the other workspace can't see it in its list, and acting on it by id is refused without touching it
        assertThat(as(otherOwnerToken(), otherWorkspaceId, get("/api/procurement/orders"), null, 200).size()).isZero();
        as(otherOwnerToken(), otherWorkspaceId, post("/api/procurement/orders/" + id + "/submit"), null, 409);
        as(otherOwnerToken(), otherWorkspaceId, post("/api/procurement/orders/" + id + "/cancel"), null, 404);
        as(otherOwnerToken(), otherWorkspaceId, put("/api/procurement/suppliers/" + supplier), "{\"name\":\"Hijacked\"}", 404);
        as(otherOwnerToken(), otherWorkspaceId, put("/api/inventory/items/" + item), "{\"name\":\"Hijacked\"}", 404);
        assertThat(find(id).get("status").asText()).isEqualTo("DRAFT");
    }

    @Test void aModuleSwitchedOffAnswersFeatureDisabled() throws Exception {
        WorkspaceConfig c = configs.findByWorkspaceId(workspaceId).orElseGet(() -> { WorkspaceConfig n = new WorkspaceConfig(); n.setWorkspaceId(workspaceId); return n; });
        c.getFeatureFlags().put(OpsContext.PROCUREMENT, false); configs.save(c);
        JsonNode n = owner(get("/api/procurement/suppliers"), null, 404);
        assertThat(n.get("code").asText()).isEqualTo("FEATURE_DISABLED");
        owner(get("/api/inventory/items"), null, 200);   // other modules unaffected
    }
}
