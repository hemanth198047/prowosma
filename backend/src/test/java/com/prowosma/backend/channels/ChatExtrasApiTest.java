package com.prowosma.backend.channels;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.chat.ChatService;
import com.prowosma.backend.model.Channel;
import com.prowosma.backend.model.ChannelMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** COM-010: pins, saved messages, unread counts, read receipts, scheduled messages, polls, search, message to task and status. All of it respects who can see a channel. */
class ChatExtrasApiTest extends ProwosmaTestBase {
    final ObjectMapper om = new ObjectMapper();
    @Autowired ChatService chat;
    static final String C = "/api/chat";
    String priv, pub;

    @BeforeEach void setUp() throws Exception {
        for (String c : new String[]{"chat_pins", "chat_saved", "chat_reads", "chat_scheduled", "chat_polls", "chat_votes", "chat_status"}) mongoTemplate.remove(new Query(), c);
        mongoTemplate.remove(new Query(), Channel.class); mongoTemplate.remove(new Query(), ChannelMessage.class);
        priv = j(call(post("/api/channels"), adminToken(), "{\"name\":\"#editors\",\"visibility\":\"PRIVATE\",\"type\":\"TEAM\",\"memberEmails\":[\"member@test.com\"]}")).get("id").asText();
        pub = j(call(post("/api/channels"), adminToken(), "{\"name\":\"general\",\"type\":\"TEAM\"}")).get("id").asText();
    }
    MvcResult call(MockHttpServletRequestBuilder b, String token, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", workspaceId).contentType(MediaType.APPLICATION_JSON);
        if (body != null) b.content(body);
        return mvc.perform(b).andReturn();
    }
    JsonNode j(MvcResult r) throws Exception { return om.readTree(r.getResponse().getContentAsString()); }
    int st(MvcResult r) { return r.getResponse().getStatus(); }
    String say(String token, String ch, String text) throws Exception { return j(call(post("/api/channels/" + ch + "/messages"), token, "{\"content\":\"" + text + "\"}")).get("id").asText(); }

    @Test void pinsAndSavedMessagesAreScopedAndSavedOnesDisappearWhenTheChannelIsNoLongerVisible() throws Exception {
        String m1 = say(adminToken(), priv, "Release is Friday");
        assertThat(st(call(put(C + "/channels/" + priv + "/pins/" + m1), memberToken(), null))).isEqualTo(200);
        call(put(C + "/channels/" + priv + "/pins/" + m1), memberToken(), null);
        assertThat(j(call(get(C + "/channels/" + priv + "/pins"), adminToken(), null))).as("pinning twice is one pin").hasSize(1);
        assertThat(st(call(get(C + "/channels/" + priv + "/pins"), ownerToken(), null))).as("not a member of the private channel").isEqualTo(404);
        assertThat(st(call(put(C + "/channels/" + priv + "/pins/" + m1), ownerToken(), null))).isEqualTo(404);
        assertThat(st(call(put(C + "/channels/" + pub + "/pins/" + m1), adminToken(), null))).as("message from another channel").isEqualTo(404);
        call(delete(C + "/channels/" + priv + "/pins/" + m1), adminToken(), null);
        assertThat(j(call(get(C + "/channels/" + priv + "/pins"), adminToken(), null))).isEmpty();

        assertThat(st(call(put(C + "/channels/" + priv + "/saved/" + m1), memberToken(), "{\"note\":\"" + "x".repeat(301) + "\"}"))).isEqualTo(400);
        assertThat(st(call(put(C + "/channels/" + priv + "/saved/" + m1), memberToken(), "{\"note\":\"for the retro\"}"))).isEqualTo(204);
        assertThat(j(call(get(C + "/saved"), memberToken(), null)).get(0).get("note").asText()).isEqualTo("for the retro");
        assertThat(j(call(get(C + "/saved"), adminToken(), null))).as("saved lists are personal").isEmpty();
        call(post("/api/channels/" + priv + "/members"), adminToken(), "{\"emails\":[]}");
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(priv)), new Update().set("memberEmails", java.util.List.of("someone@else.test")), Channel.class);
        assertThat(j(call(get(C + "/saved"), memberToken(), null))).as("no longer in the channel, so the saved message is hidden").isEmpty();
    }

    @Test void unreadCountsOnlyOthersMessagesAndReadReceiptsExistOnlyInPrivateChannels() throws Exception {
        String m1 = say(adminToken(), priv, "one"); say(adminToken(), priv, "two"); say(memberToken(), priv, "mine"); say(adminToken(), pub, "hello all");
        JsonNode un = j(call(get(C + "/unread"), memberToken(), null));
        assertThat(un.get(priv).asLong()).as("own message not counted").isEqualTo(2);
        assertThat(un.get(pub).asLong()).isEqualTo(1);
        assertThat(call(get(C + "/unread"), ownerToken(), null).getResponse().getContentAsString()).as("the owner can't see the private channel's count").doesNotContain(priv);
        assertThat(st(call(post(C + "/channels/" + priv + "/read"), memberToken(), null))).isEqualTo(204);
        assertThat(j(call(get(C + "/unread"), memberToken(), null)).has(priv)).isFalse();
        assertThat(j(call(get(C + "/channels/" + priv + "/messages/" + m1 + "/readers"), adminToken(), null)).toString()).contains("member@test.com");
        String pm = say(adminToken(), pub, "public one");
        assertThat(j(call(get(C + "/channels/" + pub + "/messages/" + pm + "/readers"), adminToken(), null)).get("code").asText()).isEqualTo("NOT_PRIVATE");
    }

    @Test void scheduledMessagesAreValidatedSentOnceAndSkippedWhenTheAuthorLeftAPrivateChannel() throws Exception {
        String soon = Instant.now().plusSeconds(10).toString(), later = Instant.now().plusSeconds(3600).toString();
        assertThat(st(call(post(C + "/channels/" + pub + "/scheduled"), adminToken(), "{\"content\":\"hi\",\"sendAt\":\"" + soon + "\"}"))).as("at least a minute ahead").isEqualTo(400);
        assertThat(st(call(post(C + "/channels/" + pub + "/scheduled"), adminToken(), "{\"content\":\" \",\"sendAt\":\"" + later + "\"}"))).isEqualTo(400);
        assertThat(st(call(post(C + "/channels/" + pub + "/scheduled"), adminToken(), "{\"content\":\"hi\",\"sendAt\":\"" + Instant.now().plusSeconds(86400L * 91) + "\"}"))).isEqualTo(400);
        String s1 = j(call(post(C + "/channels/" + pub + "/scheduled"), adminToken(), "{\"content\":\"Standup moved\",\"sendAt\":\"" + later + "\"}")).get("id").asText();
        String s2 = j(call(post(C + "/channels/" + priv + "/scheduled"), memberToken(), "{\"content\":\"Reminder\",\"sendAt\":\"" + later + "\"}")).get("id").asText();
        assertThat(j(call(get(C + "/scheduled"), adminToken(), null))).as("only my own").hasSize(1);
        assertThat(chat.sendDue()).as("nothing is due yet").isZero();
        for (String id : new String[]{s1, s2}) mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(id)), new Update().set("sendAt", Instant.now().minusSeconds(5)), "chat_scheduled");
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(priv)), new Update().set("memberEmails", java.util.List.of("someone@else.test")), Channel.class);
        assertThat(chat.sendDue()).as("the one whose author left the private channel is not sent").isEqualTo(1);
        assertThat(chat.sendDue()).as("never twice").isZero();
        assertThat(j(call(get("/api/channels/" + pub + "/messages"), adminToken(), null)).path("data").toString()).contains("Standup moved");
        assertThat(j(call(get(C + "/scheduled"), memberToken(), null)).get(0).get("status").asText()).isEqualTo("FAILED");
        assertThat(st(call(delete(C + "/scheduled/" + s1), adminToken(), null))).as("already sent").isEqualTo(409);
    }

    @Test void pollsCountOneVotePerPersonKeepVotersAnonymousByDefaultAndCloseOnlyByTheirMakerOrAnAdmin() throws Exception {
        assertThat(st(call(post(C + "/channels/" + pub + "/polls"), adminToken(), "{\"question\":\"Lunch?\",\"options\":[\"Pizza\"]}"))).isEqualTo(400);
        assertThat(st(call(post(C + "/channels/" + pub + "/polls"), adminToken(), "{\"question\":\"Lunch?\",\"options\":[\"Pizza\",\"pizza\"]}"))).as("duplicate option").isEqualTo(400);
        JsonNode p = j(call(post(C + "/channels/" + pub + "/polls"), adminToken(), "{\"question\":\"Lunch?\",\"options\":[\"Pizza\",\"Salad\"]}"));
        String id = p.get("id").asText(); String o1 = p.get("options").get(0).get("id").asText(), o2 = p.get("options").get(1).get("id").asText();
        assertThat(st(call(post(C + "/polls/" + id + "/vote"), memberToken(), "{\"options\":[\"" + o1 + "\",\"" + o2 + "\"]}"))).as("single choice").isEqualTo(400);
        assertThat(st(call(post(C + "/polls/" + id + "/vote"), memberToken(), "{\"options\":[\"nope\"]}"))).isEqualTo(400);
        call(post(C + "/polls/" + id + "/vote"), memberToken(), "{\"options\":[\"" + o1 + "\"]}");
        JsonNode after = j(call(post(C + "/polls/" + id + "/vote"), memberToken(), "{\"options\":[\"" + o2 + "\"]}"));
        assertThat(after.toString()).as("a changed vote replaces the old one").contains("\"votes\":1");
        assertThat(after.get("options").get(0).get("votes").asInt()).isZero();
        assertThat(after.toString()).as("anonymous").doesNotContain("member@test.com\"]");
        assertThat(st(call(post(C + "/polls/" + id + "/close"), memberToken(), null))).as("not the maker").isEqualTo(403);
        assertThat(st(call(post(C + "/polls/" + id + "/close"), adminToken(), null))).isEqualTo(200);
        assertThat(st(call(post(C + "/polls/" + id + "/vote"), ownerToken(), "{\"options\":[\"" + o1 + "\"]}"))).isEqualTo(409);
        String pp = j(call(post(C + "/channels/" + priv + "/polls"), adminToken(), "{\"question\":\"Secret?\",\"options\":[\"a\",\"b\"]}")).get("id").asText();
        assertThat(st(call(get(C + "/polls/" + pp), ownerToken(), null))).as("a poll in a private channel is hidden from non-members").isEqualTo(404);
    }

    @Test void searchRespectsVisibilityAndFiltersAMessageBecomesOneTaskAndStatusIsValidated() throws Exception {
        String sec = say(adminToken(), priv, "launch codename Falcon"); say(adminToken(), pub, "public Falcon update");
        assertThat(st(call(get(C + "/search?q=F"), ownerToken(), null))).isEqualTo(400);
        JsonNode own = j(call(get(C + "/search?q=falcon"), ownerToken(), null));
        assertThat(own).hasSize(1);
        assertThat(own.get(0).get("content").asText()).startsWith("public");
        assertThat(j(call(get(C + "/search?q=falcon"), memberToken(), null))).hasSize(2);
        assertThat(j(call(get(C + "/search?q=falcon&channelId=" + priv), memberToken(), null))).hasSize(1);
        assertThat(j(call(get(C + "/search?q=falcon&from=nobody@x.test"), memberToken(), null))).isEmpty();
        assertThat(st(call(get(C + "/search?q=falcon&after=yesterday"), memberToken(), null))).isEqualTo(400);

        JsonNode t = j(call(post(C + "/channels/" + priv + "/messages/" + sec + "/task"), memberToken(), "{\"title\":\"Plan the Falcon launch\"}"));
        assertThat(t.get("title").asText()).isEqualTo("Plan the Falcon launch");
        assertThat(st(call(post(C + "/channels/" + priv + "/messages/" + sec + "/task"), memberToken(), "{}"))).as("only once").isEqualTo(409);
        assertThat(st(call(post(C + "/channels/" + priv + "/messages/" + sec + "/task"), ownerToken(), "{}"))).isEqualTo(404);

        assertThat(st(call(put(C + "/status"), memberToken(), "{\"state\":\"SLEEPING\"}"))).isEqualTo(400);
        assertThat(st(call(put(C + "/status"), memberToken(), "{\"state\":\"dnd\",\"text\":\"Deep work\",\"until\":\"" + Instant.now().minusSeconds(60) + "\"}"))).as("until must be in the future").isEqualTo(400);
        call(put(C + "/status"), memberToken(), "{\"state\":\"dnd\",\"text\":\"Deep work\"}");
        assertThat(j(call(get(C + "/status"), ownerToken(), null)).toString()).contains("DND").contains("Deep work");
    }
}
