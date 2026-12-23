package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;

/** Shared helpers for HTTP-level tests of the operations modules: one call as a given person in a given workspace, with the expected status checked. */
abstract class OpsApiTestBase extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;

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
    JsonNode admin(MockHttpServletRequestBuilder b, String body, int expect) throws Exception { return as(adminToken(), workspaceId, b, body, expect); }
    JsonNode member(MockHttpServletRequestBuilder b, String body, int expect) throws Exception { return as(memberToken(), workspaceId, b, body, expect); }
    JsonNode outsider(MockHttpServletRequestBuilder b, String body, int expect) throws Exception { return as(otherOwnerToken(), otherWorkspaceId, b, body, expect); }
    static String code(JsonNode n) { return n == null ? "" : n.path("code").asText(); }
}
