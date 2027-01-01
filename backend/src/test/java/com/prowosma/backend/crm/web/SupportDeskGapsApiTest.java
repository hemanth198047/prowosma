package com.prowosma.backend.crm.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.crm.app.MailGateway;
import com.prowosma.backend.forms.FormScanner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Batch 2 gaps (portal reset, company view, chat hours, change freeze/clash) through the real filter chain. Mail is a fake and no mailbox exists: inbound messages are posted to the intake by the test, as a connector would. */
class SupportDeskGapsApiTest extends ProwosmaTestBase {
    @Autowired ObjectMapper json;
    @MockitoBean MailGateway mail;
    @MockitoBean FormScanner scanner;
    static final String S = "/api/crm/support", PUB = "/api/public/crm/portal/";
    String key;

    @BeforeEach void clean() throws Exception {
        for (String c : new String[]{"crm_support_config", "crm_portal_users", "crm_portal_sessions", "crm_catalog_items", "crm_itsm", "crm_chats", "crm_inbound_msgs", "crm_ticket_files", "crm_tickets", "crm_contacts", "crm_articles", "crm_counters", "crm_audit", "crm_desk_config"}) mongoTemplate.dropCollection(c);
        reset(mail, scanner);
        when(mail.send(anyString(), any(), anyString(), anyString())).thenReturn(true);
        when(scanner.scan(any())).thenReturn(FormScanner.Verdict.CLEAN);
    }

    MvcResult as(String token, MockHttpServletRequestBuilder r, String body) throws Exception {
        r.header("Authorization", authHeader(token)).header("X-Workspace-Id", workspaceId);
        if (body != null) r.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(r).andReturn();
    }
    MvcResult pub(MockHttpServletRequestBuilder r, String portalToken, String body) throws Exception {
        if (portalToken != null) r.header("X-Portal-Token", portalToken);
        if (body != null) r.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(r).andReturn();
    }
    JsonNode j(MvcResult r) throws Exception { return json.readTree(r.getResponse().getContentAsString()); }
    int st(MvcResult r) { return r.getResponse().getStatus(); }
    JsonNode owner(MockHttpServletRequestBuilder r, String body) throws Exception { MvcResult m = as(ownerToken(), r, body); assertThat(st(m)).as(m.getResponse().getContentAsString()).isLessThan(300); return j(m); }

    String contact(String name, String email) throws Exception { return owner(post("/api/crm/contacts?allowDuplicate=true"), "{\"firstName\":\"" + name.split(" ")[0] + "\",\"lastName\":\"" + name.split(" ")[1] + "\",\"emails\":[\"" + email + "\"]}").get("id").asText(); }
    void portalOn() throws Exception { key = owner(put(S + "/config"), "{\"portalEnabled\":true}").get("portalPath").asText().substring("/support-portal/".length()); }
    String signIn(String contactId, String email) throws Exception {
        JsonNode inv = owner(post(S + "/portal/invite"), "{\"contactId\":\"" + contactId + "\"}");
        String invite = inv.get("path").asText().substring(inv.get("path").asText().indexOf("invite=") + 7);
        MvcResult a = pub(post(PUB + key + "/activate"), null, "{\"invite\":\"" + invite + "\",\"password\":\"correct horse battery\"}");
        assertThat(st(a)).as(a.getResponse().getContentAsString()).isEqualTo(200);
        return j(a).get("token").asText();
    }
    JsonNode agentTickets() throws Exception { return owner(get("/api/crm/tickets?size=50"), null).get("items"); }


    String company() throws Exception { return owner(post("/api/crm/companies"), "{\"name\":\"Acme Ltd\"}").get("id").asText(); }
    String contactAt(String name, String email, String companyId) throws Exception { return owner(post("/api/crm/contacts?allowDuplicate=true"), "{\"firstName\":\"" + name.split(" ")[0] + "\",\"lastName\":\"" + name.split(" ")[1] + "\",\"emails\":[\"" + email + "\"],\"companyIds\":[\"" + companyId + "\"]}").get("id").asText(); }
    String tokenOf(String contactId) throws Exception {
        JsonNode inv = owner(post(S + "/portal/invite"), "{\"contactId\":\"" + contactId + "\"}");
        String invite = inv.get("path").asText().substring(inv.get("path").asText().indexOf("invite=") + 7);
        return j(pub(post(PUB + key + "/activate"), null, "{\"invite\":\"" + invite + "\",\"password\":\"correct horse battery\"}")).get("token").asText();
    }
    String lastMailLink() {
        var c = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(mail, atLeastOnce()).send(anyString(), any(), contains("Reset"), c.capture());
        String html = c.getValue(); int i = html.indexOf("reset=") + 6; return html.substring(i, html.indexOf("\"", i));
    }

    @Test void passwordResetIsUniformSingleUseEndsSessionsAndIsThrottled() throws Exception {
        portalOn(); String cid = contact("Asha Rao", "asha@c.test"); String old = signIn(cid, "asha@c.test");
        // the same answer whether or not the address has a login; nothing is mailed for an unknown address
        JsonNode known = j(pub(post(PUB + key + "/forgot"), null, "{\"email\":\"asha@c.test\"}"));
        JsonNode unknown = j(pub(post(PUB + key + "/forgot"), null, "{\"email\":\"nobody@c.test\"}"));
        assertThat(known.toString()).isEqualTo(unknown.toString());
        verify(mail, times(1)).send(eq("asha@c.test"), any(), contains("Reset"), anyString());
        verify(mail, never()).send(eq("nobody@c.test"), any(), anyString(), anyString());
        // throttled: a second request inside 10 minutes sends nothing more
        pub(post(PUB + key + "/forgot"), null, "{\"email\":\"asha@c.test\"}");
        verify(mail, times(1)).send(eq("asha@c.test"), any(), contains("Reset"), anyString());
        String tok = lastMailLink();
        assertThat(mongoTemplate.getCollection("crm_portal_users").find().first().toJson()).doesNotContain(tok);   // only a hash is kept
        assertThat(st(pub(post(PUB + key + "/reset"), null, "{\"token\":\"" + tok + "\",\"password\":\"short\"}"))).isEqualTo(400);
        MvcResult ok = pub(post(PUB + key + "/reset"), null, "{\"token\":\"" + tok + "\",\"password\":\"a brand new passphrase\"}");
        assertThat(st(ok)).isEqualTo(200); assertThat(j(ok).get("token").asText()).isNotEmpty();
        assertThat(st(pub(get(PUB + key + "/tickets"), old, null))).as("old session ended").isEqualTo(401);
        assertThat(st(pub(post(PUB + key + "/reset"), null, "{\"token\":\"" + tok + "\",\"password\":\"another passphrase ok\"}"))).as("single use").isEqualTo(410);
        assertThat(st(pub(post(PUB + key + "/login"), null, "{\"email\":\"asha@c.test\",\"password\":\"correct horse battery\"}"))).isEqualTo(401);
        assertThat(st(pub(post(PUB + key + "/login"), null, "{\"email\":\"asha@c.test\",\"password\":\"a brand new passphrase\"}"))).isEqualTo(200);
        // an expired link
        pub(post(PUB + key + "/forgot"), null, "{\"email\":\"asha@c.test\"}");   // throttled, so force it
        mongoTemplate.getCollection("crm_portal_users").updateMany(new org.bson.Document(), new org.bson.Document("$set", new org.bson.Document("resetSentAt", java.util.Date.from(java.time.Instant.now().minusSeconds(3600)))));
        pub(post(PUB + key + "/forgot"), null, "{\"email\":\"asha@c.test\"}");
        String t2 = lastMailLink();
        mongoTemplate.getCollection("crm_portal_users").updateMany(new org.bson.Document(), new org.bson.Document("$set", new org.bson.Document("resetExpiresAt", java.util.Date.from(java.time.Instant.now().minusSeconds(5)))));
        assertThat(st(pub(post(PUB + key + "/reset"), null, "{\"token\":\"" + t2 + "\",\"password\":\"yet another passphrase\"}"))).isEqualTo(410);
    }

    @Test void colleaguesSeeEachOthersRequestsOnlyWhenTheAdminAllowsIt() throws Exception {
        portalOn(); String co = company();
        String a = contactAt("Asha Rao", "asha@c.test", co), b = contactAt("Ben Kar", "ben@c.test", co), other = contact("Zed Lee", "zed@other.test");
        String ta = tokenOf(a), tb = tokenOf(b), tz = tokenOf(other);
        JsonNode t = j(pub(post(PUB + key + "/tickets"), ta, "{\"subject\":\"Printer\",\"description\":\"broken\"}"));
        String id = t.get("id").asText();
        assertThat(st(pub(get(PUB + key + "/tickets/" + id), tb, null))).as("off by default").isEqualTo(404);
        assertThat(j(pub(get(PUB + key + "/tickets"), tb, null)).size()).isZero();
        String benPortalId = null; for (JsonNode u : owner(get(S + "/portal/users"), null)) if (u.get("email").asText().equals("ben@c.test")) benPortalId = u.get("id").asText();
        assertThat(st(as(memberToken(), post(S + "/portal/users/" + benPortalId + "/company-view"), "{\"on\":true}"))).isIn(403, 404);
        owner(post(S + "/portal/users/" + benPortalId + "/company-view"), "{\"on\":true}");
        assertThat(j(pub(get(PUB + key + "/tickets"), tb, null)).size()).isEqualTo(1);
        JsonNode reply = j(pub(post(PUB + key + "/tickets/" + id + "/reply"), tb, "{\"body\":\"Same here\"}"));
        assertThat(reply.get("comments").get(reply.get("comments").size() - 1).get("from").asText()).isEqualTo("YOU");
        JsonNode seenByAsha = j(pub(get(PUB + key + "/tickets/" + id), ta, null));
        assertThat(seenByAsha.get("comments").get(seenByAsha.get("comments").size() - 1).get("from").asText()).as("a colleague's message is labelled").isEqualTo("COLLEAGUE");
        assertThat(st(pub(get(PUB + key + "/tickets/" + id), tz, null))).as("another company never sees it").isEqualTo(404);
        assertThat(j(pub(get(PUB + key + "/tickets"), ta, null)).size()).as("Asha herself did not gain company view").isEqualTo(1);
    }

    @Test void chatOutsideHoursSaysSoAndStillQueuesTheMessage() throws Exception {
        portalOn(); String ta = tokenOf(contact("Asha Rao", "asha@c.test"));
        owner(put(S + "/config"), "{\"chatEnabled\":true}");
        for (String bad : new String[]{"{\"chatHours\":{\"days\":[8],\"from\":\"09:00\",\"to\":\"17:00\",\"zone\":\"Asia/Kolkata\"}}", "{\"chatHours\":{\"days\":[1],\"from\":\"17:00\",\"to\":\"09:00\",\"zone\":\"Asia/Kolkata\"}}", "{\"chatHours\":{\"days\":[1],\"from\":\"09:00\",\"to\":\"17:00\",\"zone\":\"Mars/Base\"}}"})
            assertThat(st(as(ownerToken(), put(S + "/config"), bad))).as(bad).isEqualTo(400);
        // every day, one minute window that is certainly not now
        String zone = "Asia/Kolkata"; java.time.LocalTime now = java.time.LocalTime.now(java.time.ZoneId.of(zone));
        String from = now.isBefore(java.time.LocalTime.of(12, 0)) ? "20:00" : "01:00", to = now.isBefore(java.time.LocalTime.of(12, 0)) ? "21:00" : "02:00";
        owner(put(S + "/config"), "{\"chatHours\":{\"days\":[1,2,3,4,5,6,7],\"from\":\"" + from + "\",\"to\":\"" + to + "\",\"zone\":\"" + zone + "\"}}");
        assertThat(j(pub(get(PUB + key), null, null)).get("chatOpen").asBoolean()).isFalse();
        JsonNode c = j(pub(post(PUB + key + "/chat"), ta, "{\"first\":\"Hello\"}"));
        assertThat(c.get("messages").get(0).get("body").asText()).contains("outside chat hours");
        assertThat(c.get("status").asText()).isEqualTo("WAITING");
        owner(put(S + "/config"), "{\"chatHours\":{}}");
        assertThat(j(pub(get(PUB + key), null, null)).get("chatOpen").asBoolean()).isTrue();
    }

    String change(String title, String start, String end, String assets, String extra) throws Exception {
        JsonNode c = owner(post(S + "/itsm"), "{\"type\":\"CHANGE\",\"title\":\"" + title + "\",\"risk\":\"LOW\",\"rollbackPlan\":\"undo\",\"plannedStart\":\"" + start + "\",\"plannedEnd\":\"" + end + "\",\"affectedAssets\":" + assets + extra + "}");
        return c.get("id").asText();
    }
    int move(String id, String to) throws Exception { return st(as(ownerToken(), post(S + "/itsm/" + id + "/move"), "{\"status\":\"" + to + "\"}")); }

    @Test void changesRespectFreezeWindowsEmergencyRulesAndAssetClashes() throws Exception {
        owner(put(S + "/config"), "{\"changeApprovers\":[\"admin@test.com\"],\"highRiskApprovalsRequired\":2}");
        assertThat(st(as(ownerToken(), put(S + "/config"), "{\"freezeWindows\":[{\"start\":\"2027-03-05T00:00:00Z\",\"end\":\"2027-03-01T00:00:00Z\",\"reason\":\"x\"}]}"))).isEqualTo(400);
        owner(put(S + "/config"), "{\"freezeWindows\":[{\"start\":\"2027-03-28T00:00:00Z\",\"end\":\"2027-04-02T00:00:00Z\",\"reason\":\"Year-end close\"}]}");
        String inFreeze = change("Patch ERP", "2027-03-30T09:00:00Z", "2027-03-30T11:00:00Z", "[\"erp-prod\"]", "");
        assertThat(move(inFreeze, "SUBMITTED")).as("inside the freeze").isEqualTo(409);
        assertThat(st(as(ownerToken(), put(S + "/itsm/" + inFreeze), "{\"emergency\":true}"))).as("emergency needs a reason").isEqualTo(400);
        owner(put(S + "/itsm/" + inFreeze), "{\"emergency\":true,\"emergencyReason\":\"Security fix\"}");
        assertThat(move(inFreeze, "SUBMITTED")).isEqualTo(200);
        // an emergency change needs the high-risk number of approvals even though its risk is LOW
        assertThat(owner(get(S + "/itsm/" + inFreeze), null).get("emergency").asBoolean()).isTrue();
        assertThat(as(adminToken(), post(S + "/itsm/" + inFreeze + "/decision"), "{\"decision\":\"APPROVE\"}").getResponse().getContentAsString()).as("one approval isn't enough for an emergency change").contains("\"status\":\"SUBMITTED\"");
        // clash: another change on the same asset at an overlapping time
        String a = change("DB upgrade", "2027-05-10T09:00:00Z", "2027-05-10T12:00:00Z", "[\"db-1\",\"erp-prod\"]", "");
        String b = change("DB index", "2027-05-10T11:00:00Z", "2027-05-10T13:00:00Z", "[\"DB-1\"]", "");
        String c = change("Other box", "2027-05-10T11:00:00Z", "2027-05-10T13:00:00Z", "[\"web-1\"]", "");
        assertThat(move(a, "SUBMITTED")).isEqualTo(200);
        assertThat(move(b, "SUBMITTED")).as("submitting with a clash is allowed but flagged").isEqualTo(200);
        assertThat(owner(get(S + "/itsm/" + b), null).get("conflicts").toString()).contains("db-1");
        assertThat(owner(get(S + "/itsm/" + c), null).get("conflicts").size()).isZero();
        // scheduling is blocked while a scheduled change holds the same asset at that time
        for (String id : new String[]{a, b}) { assertThat(st(as(adminToken(), post(S + "/itsm/" + id + "/decision"), "{\"decision\":\"APPROVE\"}"))).isEqualTo(200); }
        assertThat(owner(get(S + "/itsm/" + a), null).get("status").asText()).isEqualTo("APPROVED");
        assertThat(move(a, "SCHEDULED")).isEqualTo(200);
        assertThat(move(b, "SCHEDULED")).as("clash with a scheduled change").isEqualTo(409);
    }
}
