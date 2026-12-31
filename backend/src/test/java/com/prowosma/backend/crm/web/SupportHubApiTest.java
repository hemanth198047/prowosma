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

/** SUP-010 through the real filter chain. Mail is a fake and no mailbox exists: inbound messages are posted to the intake by the test, as a connector would. */
class SupportHubApiTest extends ProwosmaTestBase {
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

    // ── portal ───────────────────────────────────────────────────────────────
    @Test void settingsAreAdminOnlyAndPortalNeedsAnInvitedContact() throws Exception {
        assertThat(st(as(memberToken(), put(S + "/config"), "{\"portalEnabled\":true}"))).isIn(403, 404);
        String cid = contact("Asha Rao", "asha@c.test");
        assertThat(st(as(ownerToken(), post(S + "/portal/invite"), "{\"contactId\":\"" + cid + "\"}"))).as("portal is off").isEqualTo(409);
        portalOn();
        assertThat(st(as(ownerToken(), put(S + "/config"), "{\"chatEnabled\":true,\"portalEnabled\":false}"))).as("chat needs the portal").isEqualTo(400);
        JsonNode inv = owner(post(S + "/portal/invite"), "{\"contactId\":\"" + cid + "\"}");
        assertThat(inv.get("emailed").asBoolean()).isTrue();
        verify(mail).send(eq("asha@c.test"), any(), contains("invitation"), contains("Set your password"));
        assertThat(st(as(ownerToken(), post(S + "/portal/invite"), "{\"contactId\":\"" + cid + "\",\"email\":\"someone@else.test\"}"))).as("only the contact's own address").isEqualTo(400);
        String invite = inv.get("path").asText().substring(inv.get("path").asText().indexOf("invite=") + 7);
        assertThat(st(pub(post(PUB + key + "/activate"), null, "{\"invite\":\"" + invite + "\",\"password\":\"short\"}"))).isEqualTo(400);
        assertThat(st(pub(post(PUB + key + "/activate"), null, "{\"invite\":\"wrong-wrong-wrong-wrong-wrong\",\"password\":\"correct horse battery\"}"))).isEqualTo(410);
        assertThat(st(pub(post(PUB + key + "/activate"), null, "{\"invite\":\"" + invite + "\",\"password\":\"correct horse battery\"}"))).isEqualTo(200);
        assertThat(st(pub(post(PUB + key + "/activate"), null, "{\"invite\":\"" + invite + "\",\"password\":\"correct horse battery\"}"))).as("an invitation works once").isEqualTo(410);
        String stored = mongoTemplate.findOne(Query.query(Criteria.where("email").is("asha@c.test")), org.bson.Document.class, "crm_portal_users").getString("passwordHash");
        assertThat(stored).startsWith("$2").doesNotContain("correct horse");
        assertThat(st(pub(get(PUB + "not-a-real-portal-key-123"), null, null))).isEqualTo(404);
    }

    @Test void loginLocksAfterFiveWrongPasswordsAndADisabledPersonIsSignedOut() throws Exception {
        portalOn(); String cid = contact("Asha Rao", "asha@c.test"); String tok = signIn(cid, "asha@c.test");
        assertThat(st(pub(get(PUB + key + "/me"), tok, null))).isEqualTo(200);
        assertThat(st(pub(get(PUB + key + "/tickets"), null, null))).as("no token").isEqualTo(401);
        for (int i = 0; i < 5; i++) assertThat(st(pub(post(PUB + key + "/login"), null, "{\"email\":\"asha@c.test\",\"password\":\"wrong wrong wrong\"}"))).isEqualTo(401);
        assertThat(st(pub(post(PUB + key + "/login"), null, "{\"email\":\"asha@c.test\",\"password\":\"correct horse battery\"}"))).as("locked even with the right password").isEqualTo(429);
        mongoTemplate.updateFirst(Query.query(Criteria.where("email").is("asha@c.test")), new Update().unset("lockedUntil"), "crm_portal_users");
        MvcResult ok = pub(post(PUB + key + "/login"), null, "{\"email\":\"ASHA@c.test\",\"password\":\"correct horse battery\"}");
        assertThat(st(ok)).isEqualTo(200);
        String id = owner(get(S + "/portal/users"), null).get(0).get("id").asText();
        owner(post(S + "/portal/users/" + id + "/disable"), null);
        assertThat(st(pub(get(PUB + key + "/me"), j(ok).get("token").asText(), null))).as("disabling ends sessions").isEqualTo(401);
        assertThat(st(pub(post(PUB + key + "/login"), null, "{\"email\":\"asha@c.test\",\"password\":\"correct horse battery\"}"))).isEqualTo(401);
    }

    @Test void customersSeeOnlyTheirOwnRequestsAndNeverInternalNotes() throws Exception {
        portalOn(); String a = contact("Asha Rao", "asha@c.test"), b = contact("Ben Cole", "ben@c.test");
        String ta = signIn(a, "asha@c.test"), tb = signIn(b, "ben@c.test");
        MvcResult made = pub(post(PUB + key + "/tickets"), ta, "{\"subject\":\"Printer jammed\",\"description\":\"It keeps jamming\",\"priority\":\"URGENT\"}");
        assertThat(st(made)).as("urgent is for the team to set").isEqualTo(400);
        made = pub(post(PUB + key + "/tickets"), ta, "{\"subject\":\"Printer jammed\",\"description\":\"It keeps jamming\",\"priority\":\"HIGH\"}");
        assertThat(st(made)).isEqualTo(201);
        String tid = j(made).get("id").asText();
        assertThat(j(pub(get(PUB + key + "/tickets"), ta, null))).hasSize(1);
        assertThat(j(pub(get(PUB + key + "/tickets"), tb, null))).as("Ben sees none of Asha's").isEmpty();
        assertThat(st(pub(get(PUB + key + "/tickets/" + tid), tb, null))).isEqualTo(404);
        assertThat(st(pub(post(PUB + key + "/tickets/" + tid + "/reply"), tb, "{\"body\":\"hi\"}"))).isEqualTo(404);
        JsonNode t = agentTickets().get(0);
        assertThat(t.get("channel").asText()).isEqualTo("PORTAL"); assertThat(t.get("contactId").asText()).isEqualTo(a);
        owner(post("/api/crm/tickets/" + tid + "/comments"), "{\"body\":\"Private: customer is difficult\",\"internal\":true}");
        owner(post("/api/crm/tickets/" + tid + "/comments"), "{\"body\":\"Which model is it?\",\"internal\":false}");
        owner(post("/api/crm/tickets/" + tid + "/status"), "{\"status\":\"WAITING_CUSTOMER\"}");
        String view = pub(get(PUB + key + "/tickets/" + tid), ta, null).getResponse().getContentAsString();
        assertThat(view).contains("Which model is it?").doesNotContain("Private:").doesNotContain("owner@test.com");
        JsonNode after = j(pub(post(PUB + key + "/tickets/" + tid + "/reply"), ta, "{\"body\":\"It's a LaserJet\"}"));
        assertThat(after.get("status").asText()).as("a customer reply reopens a waiting ticket").isEqualTo("OPEN");
        assertThat(after.get("comments").get(after.get("comments").size() - 1).get("from").asText()).isEqualTo("YOU");
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(tid)), new Update().set("status", "CLOSED"), "crm_tickets");
        assertThat(st(pub(post(PUB + key + "/tickets/" + tid + "/reply"), ta, "{\"body\":\"more\"}"))).isEqualTo(409);
    }

    // ── catalog ──────────────────────────────────────────────────────────────
    @Test void catalogItemsAskTheirQuestionsAndOpenARequest() throws Exception {
        portalOn(); String ta = signIn(contact("Asha Rao", "asha@c.test"), "asha@c.test");
        assertThat(st(as(memberToken(), post(S + "/catalog"), "{\"name\":\"x\"}"))).isIn(403, 404);
        String item = owner(post(S + "/catalog"), "{\"name\":\"New laptop\",\"category\":\"hardware\",\"defaultPriority\":\"LOW\",\"fields\":[{\"label\":\"Model\",\"type\":\"CHOICE\",\"options\":[\"Air\",\"Pro\"],\"required\":true},{\"label\":\"Quantity\",\"type\":\"NUMBER\",\"required\":true},{\"label\":\"Notes\"}]}").get("id").asText();
        assertThat(st(as(ownerToken(), post(S + "/catalog"), "{\"name\":\"Bad\",\"fields\":[{\"label\":\"Pick\",\"type\":\"CHOICE\",\"options\":[\"one\"]}]}"))).isEqualTo(400);
        assertThat(j(pub(get(PUB + key + "/catalog"), ta, null))).hasSize(1);
        String R = PUB + key + "/catalog/" + item + "/request";
        assertThat(st(pub(post(R), ta, "{\"answers\":{\"quantity\":\"2\"}}"))).as("model is required").isEqualTo(400);
        assertThat(st(pub(post(R), ta, "{\"answers\":{\"model\":\"Max\",\"quantity\":\"2\"}}"))).as("not an offered option").isEqualTo(400);
        assertThat(st(pub(post(R), ta, "{\"answers\":{\"model\":\"Pro\",\"quantity\":\"two\"}}"))).isEqualTo(400);
        MvcResult ok = pub(post(R), ta, "{\"answers\":{\"model\":\"Pro\",\"quantity\":\"2\",\"notes\":\"Blue\"}}");
        assertThat(st(ok)).isEqualTo(201);
        JsonNode t = agentTickets().get(0);
        assertThat(t.get("subject").asText()).isEqualTo("Request: New laptop"); assertThat(t.get("priority").asText()).isEqualTo("LOW"); assertThat(t.get("description").asText()).contains("Model: Pro").contains("Quantity: 2");
        owner(put(S + "/catalog/" + item), "{\"status\":\"RETIRED\"}");
        assertThat(j(pub(get(PUB + key + "/catalog"), ta, null))).as("retired items are hidden").isEmpty();
        assertThat(st(pub(post(R), ta, "{\"answers\":{\"model\":\"Pro\",\"quantity\":\"2\"}}"))).isEqualTo(404);
    }

    // ── incident / problem / change ──────────────────────────────────────────
    @Test void incidentsAndProblemsFollowTheirWorkflows() throws Exception {
        JsonNode prb = owner(post(S + "/itsm"), "{\"type\":\"PROBLEM\",\"title\":\"VPN drops hourly\"}");
        assertThat(prb.get("number").asText()).isEqualTo("PRB-00001"); assertThat(prb.get("status").asText()).isEqualTo("NEW");
        JsonNode inc = owner(post(S + "/itsm"), "{\"type\":\"INCIDENT\",\"title\":\"VPN down\",\"priority\":\"HIGH\",\"problemId\":\"" + prb.get("id").asText() + "\"}");
        assertThat(inc.get("number").asText()).isEqualTo("INC-00001");
        String id = inc.get("id").asText();
        assertThat(st(as(ownerToken(), post(S + "/itsm"), "{\"type\":\"INCIDENT\",\"title\":\"x\",\"problemId\":\"nope\"}"))).isEqualTo(400);
        assertThat(st(as(ownerToken(), post(S + "/itsm/" + id + "/move"), "{\"status\":\"CLOSED\"}"))).as("can't skip").isEqualTo(409);
        assertThat(st(as(ownerToken(), post(S + "/itsm/" + id + "/move"), "{\"status\":\"RESOLVED\"}"))).as("needs a resolution").isEqualTo(400);
        owner(put(S + "/itsm/" + id), "{\"resolution\":\"Restarted the gateway\"}");
        owner(post(S + "/itsm/" + id + "/move"), "{\"status\":\"RESOLVED\"}"); owner(post(S + "/itsm/" + id + "/move"), "{\"status\":\"CLOSED\"}");
        assertThat(st(as(ownerToken(), put(S + "/itsm/" + id), "{\"title\":\"changed\"}"))).as("closed is final").isEqualTo(409);
        assertThat(owner(get(S + "/itsm/" + prb.get("id").asText() + "/incidents"), null)).hasSize(1);
        String p = prb.get("id").asText();
        owner(post(S + "/itsm/" + p + "/move"), "{\"status\":\"ANALYSIS\"}");
        assertThat(st(as(ownerToken(), post(S + "/itsm/" + p + "/move"), "{\"status\":\"KNOWN_ERROR\"}"))).as("known error needs a workaround").isEqualTo(400);
        owner(put(S + "/itsm/" + p), "{\"workaround\":\"Reconnect manually\"}");
        owner(post(S + "/itsm/" + p + "/move"), "{\"status\":\"KNOWN_ERROR\"}");
        assertThat(st(as(ownerToken(), post(S + "/itsm/" + p + "/move"), "{\"status\":\"RESOLVED\"}"))).as("root cause and resolution needed").isEqualTo(400);
        owner(put(S + "/itsm/" + p), "{\"rootCause\":\"Idle timeout\",\"resolution\":\"Raised the timeout\"}");
        assertThat(owner(post(S + "/itsm/" + p + "/move"), "{\"status\":\"RESOLVED\"}").get("history")).hasSize(3);
        String tid = owner(post("/api/crm/tickets"), "{\"subject\":\"VPN broke\",\"priority\":\"HIGH\"}").get("id").asText();
        assertThat(owner(post(S + "/itsm/" + p + "/link"), "{\"ticketId\":\"" + tid + "\"}").get("linkedTicketIds")).hasSize(1);
        assertThat(st(as(ownerToken(), post(S + "/itsm/" + p + "/link"), "{\"ticketId\":\"nope\"}"))).isEqualTo(404);
    }

    @Test void aChangeCannotProceedWithoutTheRightApprovals() throws Exception {
        owner(put(S + "/config"), "{\"changeApprovers\":[\"admin@test.com\",\"member@test.com\"],\"highRiskApprovalsRequired\":2}");
        String id = owner(post(S + "/itsm"), "{\"type\":\"CHANGE\",\"title\":\"Upgrade database\",\"risk\":\"HIGH\"}").get("id").asText();
        assertThat(st(as(ownerToken(), post(S + "/itsm/" + id + "/move"), "{\"status\":\"SUBMITTED\"}"))).as("rollback plan first").isEqualTo(400);
        owner(put(S + "/itsm/" + id), "{\"rollbackPlan\":\"Restore snapshot\",\"plannedStart\":\"2027-02-01T22:00:00Z\",\"plannedEnd\":\"2027-02-01T20:00:00Z\"}");
        assertThat(st(as(ownerToken(), post(S + "/itsm/" + id + "/move"), "{\"status\":\"SUBMITTED\"}"))).as("end before start").isEqualTo(400);
        owner(put(S + "/itsm/" + id), "{\"plannedEnd\":\"2027-02-02T02:00:00Z\"}");
        assertThat(st(as(ownerToken(), post(S + "/itsm/" + id + "/move"), "{\"status\":\"APPROVED\"}"))).as("approval can't be skipped by moving it").isEqualTo(409);
        owner(post(S + "/itsm/" + id + "/move"), "{\"status\":\"SUBMITTED\"}");
        assertThat(st(as(ownerToken(), put(S + "/itsm/" + id), "{\"rollbackPlan\":\"Changed after submit\"}"))).as("locked once submitted").isEqualTo(409);
        assertThat(st(as(ownerToken(), post(S + "/itsm/" + id + "/decision"), "{\"decision\":\"APPROVE\"}"))).as("the requester can't approve").isEqualTo(403);
        assertThat(st(as(otherToken(), post(S + "/itsm/" + id + "/decision"), "{\"decision\":\"APPROVE\"}"))).as("not an approver").isIn(403, 404);
        assertThat(owner(post(S + "/itsm/" + id + "/move"), "{\"status\":\"DRAFT\"}").get("approvals")).isEmpty();
        owner(post(S + "/itsm/" + id + "/move"), "{\"status\":\"SUBMITTED\"}");
        assertThat(as(adminToken(), post(S + "/itsm/" + id + "/decision"), "{\"decision\":\"APPROVE\"}").getResponse().getContentAsString()).contains("\"status\":\"SUBMITTED\"");
        assertThat(st(as(adminToken(), post(S + "/itsm/" + id + "/decision"), "{\"decision\":\"APPROVE\"}"))).as("one vote each").isEqualTo(409);
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("createdBy", "someone@else.test"), "crm_itsm");
        MvcResult second = as(ownerToken(), post(S + "/itsm/" + id + "/decision"), "{\"decision\":\"APPROVE\"}");
        assertThat(st(second)).as("owner isn't a listed approver").isEqualTo(403);
        owner(put(S + "/config"), "{\"changeApprovers\":[\"admin@test.com\",\"owner@test.com\"]}");
        assertThat(j(as(ownerToken(), post(S + "/itsm/" + id + "/decision"), "{\"decision\":\"APPROVE\"}")).get("status").asText()).as("two approvals for a high-risk change").isEqualTo("APPROVED");
        owner(post(S + "/itsm/" + id + "/move"), "{\"status\":\"SCHEDULED\"}"); owner(post(S + "/itsm/" + id + "/move"), "{\"status\":\"IMPLEMENTING\"}");
        assertThat(owner(post(S + "/itsm/" + id + "/move"), "{\"status\":\"COMPLETED\"}").get("status").asText()).isEqualTo("COMPLETED");
        String low = owner(post(S + "/itsm"), "{\"type\":\"CHANGE\",\"title\":\"Rotate logs\",\"risk\":\"LOW\",\"rollbackPlan\":\"Undo\",\"plannedStart\":\"2027-02-01T10:00:00Z\",\"plannedEnd\":\"2027-02-01T11:00:00Z\"}").get("id").asText();
        owner(post(S + "/itsm/" + low + "/move"), "{\"status\":\"SUBMITTED\"}");
        assertThat(st(as(adminToken(), post(S + "/itsm/" + low + "/decision"), "{\"decision\":\"REJECT\"}"))).as("a rejection needs a reason").isEqualTo(400);
        assertThat(j(as(adminToken(), post(S + "/itsm/" + low + "/decision"), "{\"decision\":\"REJECT\",\"note\":\"Not during month end\"}")).get("status").asText()).isEqualTo("REJECTED");
    }
    String otherToken() { return memberToken(); }

    // ── e-mailed feedback links ──────────────────────────────────────────────
    @Test void feedbackLinkIsEmailedOnlyWhenTheTicketIsResolvedAndTheMailGoes() throws Exception {
        String cid = contact("Asha Rao", "asha@c.test");
        String tid = owner(post("/api/crm/tickets"), "{\"subject\":\"Login problem\",\"priority\":\"LOW\",\"contactId\":\"" + cid + "\"}").get("id").asText();
        assertThat(st(as(ownerToken(), post(S + "/tickets/" + tid + "/feedback-email"), null))).as("not resolved yet").isEqualTo(409);
        owner(post("/api/crm/tickets/" + tid + "/status"), "{\"status\":\"RESOLVED\",\"resolution\":\"Reset the password\"}");
        when(mail.send(anyString(), any(), anyString(), anyString())).thenReturn(false);
        assertThat(st(as(ownerToken(), post(S + "/tickets/" + tid + "/feedback-email"), null))).isEqualTo(502);
        assertThat(owner(get("/api/crm/tickets/" + tid), null).toString()).as("nothing noted when the mail failed").doesNotContain("Feedback link e-mailed");
        when(mail.send(anyString(), any(), anyString(), anyString())).thenReturn(true); clearInvocations(mail);
        assertThat(owner(post(S + "/tickets/" + tid + "/feedback-email"), null).get("to").asText()).isEqualTo("asha@c.test");
        verify(mail).send(eq("asha@c.test"), any(), contains("How did we do"), contains("/csat/"));
        assertThat(owner(get("/api/crm/tickets/" + tid), null).toString()).contains("Feedback link e-mailed to asha@c.test");
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(cid)), new Update().set("unsubscribed", true), "crm_contacts");
        assertThat(st(as(ownerToken(), post(S + "/tickets/" + tid + "/feedback-email"), null))).as("unsubscribed").isEqualTo(409);
    }

    // ── chat and bot ─────────────────────────────────────────────────────────
    @Test void chatBotIsOptInAnswersFromPublishedArticlesOnlyAndHandsOffToAnAgent() throws Exception {
        portalOn(); String ta = signIn(contact("Asha Rao", "asha@c.test"), "asha@c.test");
        assertThat(st(pub(post(PUB + key + "/chat"), ta, "{\"botOptIn\":false}"))).as("chat is off").isEqualTo(409);
        assertThat(st(as(ownerToken(), put(S + "/config"), "{\"chatbotEnabled\":true}"))).as("bot needs chat").isEqualTo(400);
        owner(put(S + "/config"), "{\"chatEnabled\":true}");
        JsonNode plain = j(pub(post(PUB + key + "/chat"), ta, "{\"botOptIn\":true}"));
        assertThat(plain.get("status").asText()).as("the workspace hasn't turned the bot on").isEqualTo("WAITING");
        String cid1 = plain.get("id").asText();
        assertThat(j(pub(post(PUB + key + "/chat"), ta, "{}")).get("id").asText()).as("one open chat per person").isEqualTo(cid1);
        pub(post(PUB + key + "/chat/" + cid1 + "/close"), ta, null);
        owner(put(S + "/config"), "{\"chatbotEnabled\":true}");
        String art = owner(post("/api/crm/articles"), "{\"title\":\"Reset your password\",\"body\":\"Open Settings, choose Security and press Reset password. A link is e-mailed to you.\",\"visibility\":\"PORTAL\"}").get("id").asText();
        String hidden = owner(post("/api/crm/articles"), "{\"title\":\"Refund approval limits\",\"body\":\"Refunds above 500 need the finance director to approve them first.\"}").get("id").asText();
        owner(post("/api/crm/articles/" + art + "/publish"), null); owner(post("/api/crm/articles/" + hidden + "/publish"), null);
        assertThat(st(as(ownerToken(), post("/api/crm/articles"), "{\"title\":\"x\",\"visibility\":\"EVERYONE\"}"))).isEqualTo(400);
        JsonNode optedOut = j(pub(post(PUB + key + "/chat"), ta, "{\"botOptIn\":false,\"message\":\"how do I reset my password\"}"));
        assertThat(optedOut.toString()).as("no bot unless the customer chose it").doesNotContain("Helper"); assertThat(optedOut.get("status").asText()).isEqualTo("WAITING");
        pub(post(PUB + key + "/chat/" + optedOut.get("id").asText() + "/close"), ta, null);
        JsonNode bot = j(pub(post(PUB + key + "/chat"), ta, "{\"botOptIn\":true,\"message\":\"how do I reset my password\"}"));
        assertThat(bot.get("status").asText()).isEqualTo("BOT"); assertThat(bot.toString()).contains("Reset your password").contains("Security");
        String id = bot.get("id").asText();
        JsonNode miss = j(pub(post(PUB + key + "/chat/" + id + "/messages"), ta, "{\"body\":\"what are the refund approval limits\"}"));
        assertThat(miss.get("status").asText()).as("the internal article is never used, so the bot hands over").isEqualTo("WAITING"); assertThat(miss.toString()).doesNotContain("finance director");
        assertThat(owner(get(S + "/chats"), null)).hasSize(1);
        assertThat(st(as(ownerToken(), post(S + "/chats/" + id + "/messages"), "{\"body\":\"hello\"}"))).as("take it first").isEqualTo(409);
        assertThat(owner(post(S + "/chats/" + id + "/claim"), null).get("status").asText()).isEqualTo("ACTIVE");
        assertThat(st(as(adminToken(), post(S + "/chats/" + id + "/claim"), null))).as("only one agent can take it").isEqualTo(409);
        owner(post(S + "/chats/" + id + "/messages"), "{\"body\":\"Hi Asha, refund limits are 500 per ticket.\"}");
        JsonNode seen = j(pub(get(PUB + key + "/chat/" + id + "?after=0"), ta, null));
        assertThat(seen.toString()).contains("refund limits are 500").contains("\"author\":\"Support\"").doesNotContain("owner@test.com");
        assertThat(j(pub(get(PUB + key + "/chat/" + id + "?after=" + (seen.get("messages").size() - 1)), ta, null)).get("messages")).hasSize(1);
        String num = owner(post(S + "/chats/" + id + "/ticket"), null).get("number").asText();
        assertThat(num).startsWith("T-"); assertThat(st(as(ownerToken(), post(S + "/chats/" + id + "/ticket"), null))).isEqualTo(409);
        owner(post(S + "/chats/" + id + "/end"), null);
        assertThat(st(pub(post(PUB + key + "/chat/" + id + "/messages"), ta, "{\"body\":\"still there?\"}"))).isEqualTo(409);
        String other = signIn(contact("Ben Cole", "ben@c.test"), "ben@c.test");
        assertThat(st(pub(get(PUB + key + "/chat/" + id), other, null))).as("someone else's chat").isEqualTo(404);
        JsonNode askBot = j(pub(post(PUB + key + "/chat"), ta, "{\"botOptIn\":true,\"message\":\"reset password\"}"));
        assertThat(j(pub(post(PUB + key + "/chat/" + askBot.get("id").asText() + "/messages"), ta, "{\"body\":\"let me talk to an agent\"}")).get("status").asText()).isEqualTo("WAITING");
    }

    // ── e-mail-to-ticket ─────────────────────────────────────────────────────
    String intake() throws Exception {
        assertThat(st(as(ownerToken(), put(S + "/config"), "{\"inboundEnabled\":true}"))).as("no address, nothing is created for you").isEqualTo(400);
        JsonNode c = owner(put(S + "/config"), "{\"mailboxAddress\":\"Support@Acme.test\",\"mailboxProvider\":\"GOOGLE\",\"allowedSendAs\":[\"noreply@acme.test\"],\"inboundEnabled\":true}");
        assertThat(c.get("connectorStatus").asText()).isEqualTo("NOT_CONNECTED");
        assertThat(c.get("inboundSecret").asText()).isNotBlank();
        return c.get("inboundPath").asText() + "|" + c.get("inboundSecret").asText();
    }
    MvcResult inbox(String path, String secret, String body) throws Exception {
        MockHttpServletRequestBuilder r = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path); if (secret != null) r.header("X-Inbound-Secret", secret);
        return mvc.perform(r.contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }
    String msg(String id, String from, String subject, String extra) { return "{\"messageId\":\"" + id + "\",\"from\":\"" + from + "\",\"fromName\":\"Asha\",\"to\":[\"support@acme.test\"],\"subject\":\"" + subject + "\",\"text\":\"The printer is broken\"" + extra + "}"; }

    @Test void inboundMailMakesTicketsDedupesThreadsAndIgnoresMachines() throws Exception {
        String cid = contact("Asha Rao", "asha@c.test");
        String[] in = intake().split("\\|"); String path = in[0], secret = in[1];
        assertThat(path).startsWith("/api/public/crm/inbound/");
        assertThat(st(inbox(path, "wrong-secret", msg("<1@x>", "asha@c.test", "Printer", "")))).isEqualTo(404);
        assertThat(st(inbox(path, null, msg("<1@x>", "asha@c.test", "Printer", "")))).isEqualTo(404);
        assertThat(st(inbox(path, secret, msg("<1@x>", "asha@c.test", "Printer", "").replace("support@acme.test", "other@acme.test")))).as("addressed to another mailbox").isEqualTo(400);
        JsonNode first = j(inbox(path, secret, msg("<1@x>", "asha@c.test", "Printer broken", "")));
        assertThat(first.get("result").asText()).isEqualTo("TICKET_CREATED");
        JsonNode t = agentTickets().get(0);
        assertThat(t.get("channel").asText()).isEqualTo("EMAIL"); assertThat(t.get("contactId").asText()).isEqualTo(cid);
        JsonNode dup = j(inbox(path, secret, msg("<1@x>", "asha@c.test", "Printer broken", "")));
        assertThat(dup.get("result").asText()).isEqualTo("DUPLICATE"); assertThat(agentTickets()).hasSize(1);
        JsonNode reply = j(inbox(path, secret, msg("<2@x>", "asha@c.test", "Re: Printer broken", ",\"inReplyTo\":[\"<1@x>\"]")));
        assertThat(reply.get("result").asText()).isEqualTo("REPLY_ADDED"); assertThat(reply.get("number").asText()).isEqualTo(first.get("number").asText()); assertThat(agentTickets()).hasSize(1);
        JsonNode byNumber = j(inbox(path, secret, msg("<3@x>", "asha@c.test", "Re: [" + first.get("number").asText() + "] Printer", "")));
        assertThat(byNumber.get("result").asText()).isEqualTo("REPLY_ADDED");
        JsonNode full = owner(get("/api/crm/tickets/" + first.get("ticketId").asText()), null);
        assertThat(full.get("comments")).hasSize(2); assertThat(full.get("firstResponseAt").isNull()).as("a customer mail isn't an agent response").isTrue();
        JsonNode stranger = j(inbox(path, secret, msg("<4@x>", "mallory@evil.test", "Re: [" + first.get("number").asText() + "] Printer", "")));
        assertThat(stranger.get("result").asText()).as("someone else can't write onto this ticket").isEqualTo("TICKET_CREATED"); assertThat(stranger.get("ticketId").asText()).isNotEqualTo(first.get("ticketId").asText());
        assertThat(j(inbox(path, secret, msg("<5@x>", "robot@c.test", "Out of office", ",\"autoSubmitted\":\"auto-replied\""))).get("result").asText()).isEqualTo("IGNORED");
        assertThat(j(inbox(path, secret, msg("<6@x>", "robot@c.test", "Newsletter", ",\"precedence\":\"bulk\""))).get("result").asText()).isEqualTo("IGNORED");
        assertThat(j(inbox(path, secret, msg("<7@x>", "noreply@acme.test", "Our own reply", ""))).get("reason").asText()).as("our own addresses never open tickets").isEqualTo("OWN_ADDRESS");
        assertThat(j(inbox(path, secret, msg("<8@x>", "support@acme.test", "Loop", ""))).get("reason").asText()).isEqualTo("OWN_ADDRESS");
        assertThat(agentTickets()).hasSize(2);
        owner(put(S + "/config"), "{\"mailboxAddress\":\"help@acme.test\"}");
        assertThat(st(inbox(path, secret, msg("<9@x>", "asha@c.test", "After change", "")))).as("a new address needs intake switched on again").isEqualTo(404);
    }

    @Test void inboundAttachmentsAreScannedAndOnlyCleanOnesCanBeOpened() throws Exception {
        String[] in = intake().split("\\|");
        String ok = Base64.getEncoder().encodeToString("hello".getBytes()), bad = Base64.getEncoder().encodeToString("virus".getBytes()), unk = Base64.getEncoder().encodeToString("unknown".getBytes());
        when(scanner.scan(any())).thenAnswer(i -> new String((byte[]) i.getArgument(0)).equals("virus") ? FormScanner.Verdict.INFECTED : new String((byte[]) i.getArgument(0)).equals("unknown") ? FormScanner.Verdict.NOT_SCANNED : FormScanner.Verdict.CLEAN);
        String atts = ",\"attachments\":[{\"name\":\"../../log.txt\",\"contentType\":\"text/plain\",\"base64\":\"" + ok + "\"},{\"name\":\"setup.exe\",\"base64\":\"" + ok + "\"},{\"name\":\"bad.pdf\",\"base64\":\"" + bad + "\"},{\"name\":\"odd.bin\",\"base64\":\"" + unk + "\"},{\"name\":\"broken.txt\",\"base64\":\"!!!\"}]";
        JsonNode r = j(inbox(in[0], in[1], msg("<a@x>", "asha@c.test", "With files", atts)));
        String tid = r.get("ticketId").asText();
        assertThat(r.get("attachments").toString()).contains("log.txt: scanned clean").contains("setup.exe: refused (file type not allowed)").contains("bad.pdf: refused (malware found, not stored)").contains("odd.bin: kept in quarantine").contains("broken.txt: refused (unreadable)");
        JsonNode files = owner(get(S + "/tickets/" + tid + "/files"), null);
        assertThat(files).hasSize(2); assertThat(files.toString()).doesNotContain("base64").doesNotContain("\"data\"").doesNotContain("../");
        String clean = null, quarantined = null;
        for (JsonNode f : files) { if (f.get("state").asText().equals("CLEAN")) clean = f.get("id").asText(); else quarantined = f.get("id").asText(); }
        MvcResult dl = as(ownerToken(), get(S + "/tickets/" + tid + "/files/" + clean + "/download"), null);
        assertThat(st(dl)).isEqualTo(200); assertThat(dl.getResponse().getContentAsString()).isEqualTo("hello"); assertThat(dl.getResponse().getHeader("Content-Disposition")).contains("log.txt");
        assertThat(st(as(ownerToken(), get(S + "/tickets/" + tid + "/files/" + quarantined + "/download"), null))).as("never opened without a clean scan").isEqualTo(409);
    }
}
