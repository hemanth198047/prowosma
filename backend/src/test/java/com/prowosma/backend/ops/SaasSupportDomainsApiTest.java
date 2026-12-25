package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.prowosma.backend.platform.DnsTxtResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** SAAS-010: support tickets between a workspace and the platform team, custom-domain claims, and billing access while suspended. DNS is answered by a stand-in. */
@TestPropertySource(properties = "app.platform.owners=owner@test.com,other-owner@test.com")
class SaasSupportDomainsApiTest extends OpsApiTestBase {
    @MockitoBean DnsTxtResolver dns;
    @AfterEach void clean() { for (String c : List.of("platform_support", "custom_domains", "platform_tenants", "frm_forms")) mongoTemplate.remove(new Query(), c); }

    JsonNode staff(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b, String body, int expect) throws Exception { return as(otherOwnerToken(), otherWorkspaceId, b, body, expect); }

    @Test void aWorkspaceSeesOnlyItsOwnTicketsAndNeverTheInternalNotes() throws Exception {
        String id = member(post("/api/support/tickets"), "{\"subject\":\"Cannot export\",\"message\":\"The export button does nothing\",\"category\":\"technical\"}", 200).get("id").asText();
        assertThat(code(member(post("/api/support/tickets"), "{\"subject\":\"x\",\"message\":\"y\"}", 400))).isEqualTo("INVALID_SUBJECT");
        assertThat(member(get("/api/support/tickets"), null, 200)).hasSize(1);
        assertThat(owner(get("/api/support/tickets"), null, 200)).as("the workspace owner sees all of the workspace's tickets").hasSize(1);
        assertThat(admin(get("/api/support/tickets"), null, 200)).as("another member sees only their own").isEmpty();
        admin(get("/api/support/tickets/" + id), null, 404);
        outsider(get("/api/support/tickets/" + id), null, 404);
        outsider(post("/api/support/tickets/" + id + "/reply"), "{\"message\":\"let me in\"}", 404);
        assertThat(outsider(get("/api/support/tickets"), null, 200)).isEmpty();

        member(get("/api/platform/support"), null, 403);
        assertThat(staff(get("/api/platform/support"), null, 200)).hasSize(1);
        staff(post("/api/platform/support/" + id + "/reply"), "{\"message\":\"Looks like a permissions issue; checking logs\",\"internal\":true}", 200);
        staff(post("/api/platform/support/" + id + "/reply"), "{\"message\":\"Thanks, we are looking into it.\"}", 200);
        JsonNode seen = member(get("/api/support/tickets/" + id), null, 200);
        assertThat(seen.toString()).contains("we are looking into it").doesNotContain("permissions issue").doesNotContain("internal").doesNotContain("assignee");
        assertThat(seen.get("status").asText()).isEqualTo("WAITING_ON_CUSTOMER");
        assertThat(staff(get("/api/platform/support/" + id), null, 200).toString()).contains("permissions issue");
        assertThat(member(post("/api/support/tickets/" + id + "/reply"), "{\"message\":\"Still broken on my side\"}", 200).get("status").asText()).as("a customer reply reopens it").isEqualTo("OPEN");

        assertThat(code(staff(post("/api/platform/support/" + id + "/assign"), "{\"assignee\":\"nobody@x.com\"}", 400))).isEqualTo("NOT_A_PLATFORM_OWNER");
        staff(post("/api/platform/support/" + id + "/assign"), "{\"assignee\":\"owner@test.com\"}", 200);
        assertThat(code(staff(post("/api/platform/support/" + id + "/priority"), "{\"priority\":\"MEGA\"}", 400))).isEqualTo("INVALID_PRIORITY");
        assertThat(staff(post("/api/platform/support/" + id + "/priority"), "{\"priority\":\"urgent\"}", 200).get("priority").asText()).isEqualTo("URGENT");
        staff(post("/api/platform/support/" + id + "/status"), "{\"status\":\"CLOSED\"}", 200);
        assertThat(code(member(post("/api/support/tickets/" + id + "/reply"), "{\"message\":\"One more thing\"}", 409))).isEqualTo("CLOSED");
        assertThat(staff(get("/api/platform/audit"), null, 200).toString()).contains("SUPPORT_REPLY").contains("SUPPORT_ASSIGNED");
    }

    @Test void aDomainBelongsToOneWorkspaceAndOnlyServesPublicPagesOnceVerified() throws Exception {
        member(post("/api/domains"), "{\"domain\":\"help.acme-test.org\"}", 403);
        assertThat(code(owner(post("/api/domains"), "{\"domain\":\"not a domain\"}", 400))).isEqualTo("INVALID_DOMAIN");
        assertThat(code(owner(post("/api/domains"), "{\"domain\":\"10.0.0.1\"}", 400))).isEqualTo("INVALID_DOMAIN");
        assertThat(code(owner(post("/api/domains"), "{\"domain\":\"app.prowosma.com\"}", 400))).isEqualTo("RESERVED_DOMAIN");
        JsonNode c = owner(post("/api/domains"), "{\"domain\":\"Help.Acme-Test.org\"}", 200);
        assertThat(c.get("domain").asText()).isEqualTo("help.acme-test.org");
        assertThat(c.get("status").asText()).isEqualTo("PENDING");
        String value = c.get("dnsRecordValue").asText(); assertThat(value).startsWith("prowosma-verify=");
        assertThat(c.get("dnsRecordName").asText()).isEqualTo("_prowosma-challenge.help.acme-test.org");
        assertThat(code(outsider(post("/api/domains"), "{\"domain\":\"help.acme-test.org\"}", 409))).isEqualTo("DOMAIN_TAKEN");

        when(dns.txt(anyString())).thenReturn(List.of());
        assertThat(owner(post("/api/domains/verify"), "{\"domain\":\"help.acme-test.org\"}", 200).get("status").asText()).isEqualTo("PENDING");
        mvc.perform(get("/api/public/domain-lookup?host=help.acme-test.org")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());

        when(dns.txt("_prowosma-challenge.help.acme-test.org")).thenReturn(List.of(value));
        outsider(post("/api/domains/verify"), "{\"domain\":\"help.acme-test.org\"}", 404);
        JsonNode v = owner(post("/api/domains/verify"), "{\"domain\":\"help.acme-test.org\"}", 200);
        assertThat(v.get("status").asText()).isEqualTo("VERIFIED");
        assertThat(v.get("certificate").asText()).as("never claims to be live").isEqualTo("PENDING");
        assertThat(v.get("note").asText()).contains("not live");
        assertThat(v.has("dnsRecordValue")).as("the token is not shown again once verified").isFalse();
        assertThat(code(owner(post("/api/domains/landing"), "{\"domain\":\"help.acme-test.org\",\"kind\":\"form\",\"key\":\"nope-nope-nope-nope\"}", 400))).isEqualTo("LANDING_NOT_FOUND");
        mvc.perform(get("/api/public/domain-lookup?host=help.acme-test.org")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());

        String fid = owner(post("/api/forms"), "{\"title\":\"Contact\",\"visibility\":\"PUBLIC\",\"pages\":[{\"fields\":[{\"id\":\"n\",\"type\":\"TEXT\",\"label\":\"Name\"}]}]}", 201).get("id").asText();
        String key = owner(post("/api/forms/" + fid + "/publish"), null, 200).get("key").asText();
        owner(post("/api/domains/landing"), "{\"domain\":\"help.acme-test.org\",\"kind\":\"form\",\"key\":\"" + key + "\"}", 200);
        String body = mvc.perform(get("/api/public/domain-lookup?host=HELP.acme-test.org")).andReturn().getResponse().getContentAsString();
        assertThat(body).contains(key).contains("form").doesNotContain(workspaceId);

        when(dns.txt(anyString())).thenReturn(List.of());
        assertThat(owner(post("/api/domains/verify"), "{\"domain\":\"help.acme-test.org\"}", 200).get("status").asText()).as("a lapsed record puts it back to pending").isEqualTo("PENDING");
        mvc.perform(get("/api/public/domain-lookup?host=help.acme-test.org")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
        owner(delete("/api/domains?domain=help.acme-test.org"), null, 200);
        assertThat(owner(get("/api/domains"), null, 200)).isEmpty();
    }

    @Test void aSuspendedOwnerCanStillReachBillingAndSupportButNothingElse() throws Exception {
        owner(post("/api/platform/tenants/" + workspaceId + "/status"), "{\"status\":\"SUSPENDED\",\"reason\":\"Payment overdue\"}", 200);
        owner(get("/api/billing"), null, 200);
        owner(post("/api/support/tickets"), "{\"subject\":\"Payment sent\",\"message\":\"We paid the overdue invoice today\"}", 200);
        owner(get("/api/inventory/items"), null, 423);
        member(get("/api/billing"), null, 423);
        member(get("/api/support/tickets"), null, 423);
        owner(post("/api/platform/tenants/" + workspaceId + "/status"), "{\"status\":\"ACTIVE\",\"reason\":\"\"}", 200);
        owner(get("/api/inventory/items"), null, 200);
    }

    @Test void aPlanChangeIsPreviewedWithoutRemovingAnything() throws Exception {
        JsonNode p = owner(get("/api/billing/change-preview?planId=free"), null, 200);
        assertThat(p.get("dataRemoved").asBoolean()).isFalse();
        assertThat(p.has("limitsExceeded")).isTrue();
        assertThat(p.has("featuresLost")).isTrue();
        owner(get("/api/billing/change-preview?planId=nonsense"), null, 400);
    }
}
