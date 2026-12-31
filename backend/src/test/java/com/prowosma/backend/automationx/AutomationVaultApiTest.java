package com.prowosma.backend.automationx;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.automationx.vault.OutboundHttp;
import com.prowosma.backend.service.EmailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.InetAddress;
import java.net.UnknownHostException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** AUT-010: credential vault, approved destinations and the HTTP request action. DNS and the network are fakes: nothing leaves the machine. */
@TestPropertySource(properties = "security.field-encryption-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
class AutomationVaultApiTest extends ProwosmaTestBase {
    final ObjectMapper om = new ObjectMapper();
    @MockitoBean OutboundHttp.Dns dns;
    @MockitoBean OutboundHttp.Transport transport;
    @MockitoBean EmailService email;
    static final String V = "/api/automation-vault", SECRET = "sk-live-very-secret-123";

    @BeforeEach void setUp() throws Exception {
        for (String c : new String[]{"automation_secrets", "automation_destinations", "automations", "automation_retries", "goals", "tasks", "activity_logs"}) mongoTemplate.remove(new Query(), c);
        reset(dns, transport, email);
        when(dns.resolve("api.partner.test")).thenReturn(new InetAddress[]{InetAddress.getByAddress("api.partner.test", new byte[]{93, (byte) 184, (byte) 216, 34})});
        when(transport.send(any())).thenReturn(200);
        when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(true);
    }

    MvcResult as(String token, MockHttpServletRequestBuilder r, String body) throws Exception {
        r.header("Authorization", authHeader(token)).header("X-Workspace-Id", workspaceId);
        if (body != null) r.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(r).andReturn();
    }
    JsonNode ok(MockHttpServletRequestBuilder r, String body) throws Exception { MvcResult m = as(ownerToken(), r, body); assertThat(m.getResponse().getStatus()).as(m.getResponse().getContentAsString()).isLessThan(300); String s = m.getResponse().getContentAsString(); return s.isEmpty() ? null : om.readTree(s); }
    int st(MockHttpServletRequestBuilder r, String body) throws Exception { return as(ownerToken(), r, body).getResponse().getStatus(); }

    String destination(String extra) throws Exception { return ok(post(V + "/destinations"), "{\"name\":\"Partner API\",\"url\":\"https://api.partner.test/hooks\",\"methods\":[\"POST\"]" + extra + "}").get("id").asText(); }
    String secret(String destId) throws Exception { return ok(post(V + "/secrets"), "{\"name\":\"Partner token\",\"value\":\"" + SECRET + "\",\"allowedDestinationIds\":[\"" + destId + "\"]}").get("id").asText(); }
    String rule(String destId, String path, String method) throws Exception {
        return ok(post("/api/automations"), "{\"name\":\"Call partner\",\"triggerType\":\"GOAL_ACHIEVED\",\"enabled\":true,\"actions\":[{\"id\":\"1\",\"type\":\"HTTP_REQUEST\",\"config\":{\"destinationId\":\"" + destId + "\",\"method\":\"" + method + "\",\"path\":\"" + path + "\",\"body\":\"{\\\"goal\\\":\\\"{{title}}\\\"}\"}}]}").get("id").asText();
    }
    void achieveGoal(String title) throws Exception { String gid = ok(post("/api/goals"), "{\"title\":\"" + title + "\",\"progress\":0}").get("id").asText(); ok(patch("/api/goals/" + gid + "/progress"), "{\"progress\":100}"); }
    JsonNode ruleView(String id) throws Exception { for (JsonNode a : ok(get("/api/automations"), null)) if (a.get("id").asText().equals(id)) return a; throw new AssertionError(); }

    @Test void secretsAreEncryptedMaskedRotatedAndAdminOnly() throws Exception {
        assertThat(st(get(V + "/secrets"), null)).isEqualTo(200);
        assertThat(as(memberToken(), get(V + "/secrets"), null).getResponse().getStatus()).as("a member can't even read it").isEqualTo(403);
        assertThat(as(memberToken(), post(V + "/secrets"), "{\"name\":\"x\",\"value\":\"12345678\"}").getResponse().getStatus()).isEqualTo(403);
        String d = destination(""); String id = secret(d);
        String list = as(ownerToken(), get(V + "/secrets"), null).getResponse().getContentAsString();
        assertThat(list).doesNotContain(SECRET).doesNotContain("encryptedValue").contains("••••••••");
        String stored = mongoTemplate.findOne(Query.query(Criteria.where("_id").is(id)), org.bson.Document.class, "automation_secrets").getString("encryptedValue");
        assertThat(stored).startsWith("enc:v1:").doesNotContain(SECRET);
        assertThat(st(post(V + "/secrets"), "{\"name\":\"partner TOKEN\",\"value\":\"" + SECRET + "\"}")).as("names are unique").isEqualTo(409);
        assertThat(st(post(V + "/secrets"), "{\"name\":\"short\",\"value\":\"abc\"}")).isEqualTo(400);
        assertThat(st(post(V + "/secrets"), "{\"name\":\"nl\",\"value\":\"line1\\nline2xx\"}")).as("no line breaks").isEqualTo(400);
        JsonNode rotated = ok(put(V + "/secrets/" + id), "{\"value\":\"sk-live-the-new-one-456\",\"rotateEveryDays\":30}");
        assertThat(rotated.get("version").asInt()).isEqualTo(2); assertThat(rotated.get("rotationDue").asBoolean()).isFalse();
        assertThat(mongoTemplate.findOne(Query.query(Criteria.where("_id").is(id)), org.bson.Document.class, "automation_secrets").getString("encryptedValue")).isNotEqualTo(stored);
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("rotatedAt", java.time.Instant.now().minusSeconds(40L * 86400)), "automation_secrets");
        assertThat(ok(get(V + "/secrets"), null).get(0).get("rotationDue").asBoolean()).isTrue();
        long audited = mongoTemplate.count(Query.query(Criteria.where("entityType").is("AUTOMATION_SECRET")), "activity_logs");
        assertThat(audited).as("created and rotated are recorded").isGreaterThanOrEqualTo(2);
        assertThat(mongoTemplate.findAll(org.bson.Document.class, "activity_logs").toString()).doesNotContain(SECRET).doesNotContain("sk-live-the-new-one");
    }

    @Test void onlyExactPublicHttpsHostsCanBeRegistered() throws Exception {
        for (String bad : new String[]{"http://api.partner.test/x", "https://10.0.0.5/x", "https://localhost/x", "https://db.internal/x", "https://user:pw@api.partner.test/x", "https://api.partner.test/x?token=1", "https://api.partner.test:22/x", "https://nodots/x", "https://api.partner.test/../x"})
            assertThat(st(post(V + "/destinations"), "{\"name\":\"Bad\",\"url\":\"" + bad + "\"}")).as(bad).isEqualTo(400);
        when(dns.resolve("sneaky.partner.test")).thenReturn(new InetAddress[]{InetAddress.getByName("10.1.2.3")});
        assertThat(st(post(V + "/destinations"), "{\"name\":\"Sneaky\",\"url\":\"https://sneaky.partner.test/x\"}")).as("resolves inward").isEqualTo(400);
        when(dns.resolve("meta.partner.test")).thenReturn(new InetAddress[]{InetAddress.getByName("169.254.169.254")});
        assertThat(st(post(V + "/destinations"), "{\"name\":\"Meta\",\"url\":\"https://meta.partner.test/x\"}")).as("metadata address").isEqualTo(400);
        when(dns.resolve("mixed.partner.test")).thenReturn(new InetAddress[]{InetAddress.getByName("93.184.216.34"), InetAddress.getByName("192.168.1.9")});
        assertThat(st(post(V + "/destinations"), "{\"name\":\"Mixed\",\"url\":\"https://mixed.partner.test/x\"}")).as("any private answer blocks it").isEqualTo(400);
        when(dns.resolve("gone.partner.test")).thenThrow(new UnknownHostException("gone"));
        assertThat(st(post(V + "/destinations"), "{\"name\":\"Gone\",\"url\":\"https://gone.partner.test/x\"}")).isEqualTo(400);
        JsonNode d = ok(post(V + "/destinations"), "{\"name\":\"Partner API\",\"url\":\"https://API.Partner.test/hooks/\"}");
        assertThat(d.get("host").asText()).isEqualTo("api.partner.test"); assertThat(d.get("pathPrefix").asText()).isEqualTo("/hooks"); assertThat(d.get("verifiedAt").isNull()).isFalse();
        assertThat(st(post(V + "/destinations"), "{\"name\":\"Again\",\"url\":\"https://api.partner.test/hooks\"}")).isEqualTo(409);
    }

    @Test void aRuleCanOnlyUseAnApprovedDestinationWithoutHeadersOrQueries() throws Exception {
        String d = destination("");
        String base = "{\"name\":\"R\",\"triggerType\":\"GOAL_ACHIEVED\",\"enabled\":true,\"actions\":[{\"id\":\"1\",\"type\":\"HTTP_REQUEST\",\"config\":";
        assertThat(st(post("/api/automations"), base + "{\"destinationId\":\"nope\",\"method\":\"POST\",\"path\":\"/hooks/a\"}}]}")).as("unregistered").isEqualTo(400);
        assertThat(st(post("/api/automations"), base + "{\"destinationId\":\"" + d + "\",\"method\":\"POST\",\"path\":\"/hooks/a\",\"headers\":{\"Authorization\":\"Bearer abc\"}}}]}")).as("no headers of its own").isEqualTo(400);
        assertThat(st(post("/api/automations"), base + "{\"destinationId\":\"" + d + "\",\"method\":\"POST\",\"path\":\"/hooks/a?key=abc\"}}]}")).as("no secrets in the address").isEqualTo(400);
        assertThat(st(post("/api/automations"), base + "{\"destinationId\":\"" + d + "\",\"method\":\"POST\",\"path\":\"/other/a\"}}]}")).as("outside the approved path").isEqualTo(400);
        assertThat(st(post("/api/automations"), base + "{\"destinationId\":\"" + d + "\",\"method\":\"DELETE\",\"path\":\"/hooks/a\"}}]}")).isEqualTo(400);
        assertThat(st(post("/api/automations"), base + "{\"destinationId\":\"" + d + "\",\"method\":\"GET\",\"path\":\"/hooks/a\"}}]}")).as("the destination only allows POST").isEqualTo(400);
        assertThat(st(post("/api/automations"), base + "{\"destinationId\":\"" + d + "\",\"method\":\"POST\",\"path\":\"/hooks/a\"}}]}")).isEqualTo(200);
        assertThat(as(memberToken(), post("/api/automations"), base + "{\"destinationId\":\"" + d + "\",\"method\":\"POST\",\"path\":\"/hooks/a\"}}]}").getResponse().getStatus()).as("another workspace's id never works").isNotEqualTo(500);
    }

    @Test void theCallGoesToTheCheckedAddressWithTheSecretAndNothingLeaksIntoTheLog() throws Exception {
        String d = destination(""); String s = secret(d);
        ok(put(V + "/destinations/" + d), "{\"secretId\":\"" + s + "\",\"authType\":\"BEARER\"}");
        String r = rule(d, "/hooks/goal", "POST");
        achieveGoal("Grow \\\"fast\\\"");
        ArgumentCaptor<OutboundHttp.Request> cap = ArgumentCaptor.forClass(OutboundHttp.Request.class);
        verify(transport).send(cap.capture());
        OutboundHttp.Request q = cap.getValue();
        assertThat(q.address().getHostAddress()).isEqualTo("93.184.216.34"); assertThat(q.host()).isEqualTo("api.partner.test"); assertThat(q.port()).isEqualTo(443);
        assertThat(q.method()).isEqualTo("POST"); assertThat(q.path()).isEqualTo("/hooks/goal");
        assertThat(q.headers().get("Authorization")).isEqualTo("Bearer " + SECRET);
        assertThat(new String(q.body())).as("quotes in values are escaped so the JSON stays valid").isEqualTo("{\"goal\":\"Grow \\\"fast\\\"\"}");
        JsonNode v = ruleView(r);
        assertThat(v.toString()).doesNotContain(SECRET); assertThat(v.get("runCount").asInt()).isEqualTo(1);
        assertThat(mongoTemplate.findAll(org.bson.Document.class, "automations").toString()).doesNotContain(SECRET);
        assertThat(ok(get(V + "/secrets"), null).get(0).get("lastUsedAt").isNull()).isFalse();
        // a custom header style
        ok(put(V + "/destinations/" + d), "{\"secretId\":\"" + s + "\",\"authType\":\"HEADER\",\"headerName\":\"X-Api-Key\"}");
        assertThat(st(put(V + "/destinations/" + d), "{\"secretId\":\"" + s + "\",\"authType\":\"HEADER\",\"headerName\":\"Host\"}")).as("no reserved headers").isEqualTo(400);
        reset(transport); when(transport.send(any())).thenReturn(204); achieveGoal("Second");
        verify(transport).send(cap.capture());
        assertThat(cap.getValue().headers().get("X-Api-Key")).isEqualTo(SECRET); assertThat(cap.getValue().headers()).doesNotContainKey("Authorization");
    }

    @Test void blockedCallsFailTheRunWithoutRevealingAddressesOrSecrets() throws Exception {
        String d = destination(""); String s = secret(d);
        ok(put(V + "/destinations/" + d), "{\"secretId\":\"" + s + "\",\"authType\":\"BEARER\"}");
        String r = rule(d, "/hooks/goal", "POST");
        // DNS rebinding: the host answered with a public address when approved and now answers with an internal one
        when(dns.resolve("api.partner.test")).thenReturn(new InetAddress[]{InetAddress.getByName("127.0.0.1")});
        achieveGoal("A");
        verify(transport, never()).send(any());
        JsonNode v = ruleView(r); assertThat(v.get("failCount").asInt()).isEqualTo(1);
        String logs = v.get("recentLogs").toString();
        assertThat(logs).contains("private or internal").doesNotContain("127.0.0.1").doesNotContain(SECRET);
        when(dns.resolve("api.partner.test")).thenReturn(new InetAddress[]{InetAddress.getByName("93.184.216.34")});
        when(transport.send(any())).thenReturn(302); achieveGoal("B");
        assertThat(ruleView(r).get("recentLogs").toString()).contains("redirect");
        when(transport.send(any())).thenReturn(500); achieveGoal("C");
        assertThat(ruleView(r).get("recentLogs").toString()).contains("status 500");
        doThrow(new java.io.IOException("connect to 93.184.216.34 timed out")).when(transport).send(any()); achieveGoal("D");
        assertThat(ruleView(r).get("recentLogs").toString()).contains("could not connect").doesNotContain("93.184.216.34");
        doReturn(200).when(transport).send(any());
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(s)), new Update().set("allowedDestinationIds", java.util.List.of()), "automation_secrets");
        achieveGoal("E"); assertThat(ruleView(r).get("recentLogs").toString()).contains("isn't allowed for this destination");
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(s)), new Update().set("allowedDestinationIds", java.util.List.of(d)), "automation_secrets");
        ok(put(V + "/destinations/" + d), "{\"enabled\":false}"); achieveGoal("F"); assertThat(ruleView(r).get("recentLogs").toString()).contains("switched off");
        ok(put(V + "/destinations/" + d), "{\"enabled\":true}");
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(d)), new Update().set("callsThisHour", 60).set("windowStart", java.time.Instant.now()), "automation_destinations");
        achieveGoal("G"); assertThat(ruleView(r).get("recentLogs").toString()).contains("limit of 60 calls");
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(d)), new Update().unset("verifiedAt"), "automation_destinations");
        achieveGoal("H"); assertThat(ruleView(r).get("recentLogs").toString()).contains("hasn't been verified");
    }

    @Test void thingsInUseCannotBeDeletedAndTheKeyIsRequiredToStoreSecrets() throws Exception {
        String d = destination(""); String s = secret(d);
        ok(put(V + "/destinations/" + d), "{\"secretId\":\"" + s + "\",\"authType\":\"BEARER\"}");
        assertThat(st(delete(V + "/secrets/" + s), null)).as("bound to a destination").isEqualTo(409);
        assertThat(st(put(V + "/secrets/" + s), "{\"allowedDestinationIds\":[]}")).as("scope can't drop a destination that uses it").isEqualTo(409);
        String r = rule(d, "/hooks/goal", "POST");
        assertThat(st(delete(V + "/destinations/" + d), null)).as("used by a rule").isEqualTo(409);
        ok(delete("/api/automations/" + r), null);
        ok(delete(V + "/destinations/" + d), null);
        assertThat(ok(get(V + "/secrets"), null).get(0).get("allowedDestinationIds")).isEmpty();
        ok(delete(V + "/secrets/" + s), null);
        assertThat(ok(get(V + "/status"), null).get("encryptionActive").asBoolean()).isTrue();
    }
}
