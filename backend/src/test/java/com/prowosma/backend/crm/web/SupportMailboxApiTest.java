package com.prowosma.backend.crm.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.automationx.vault.OutboundHttp;
import com.prowosma.backend.crm.app.MailGateway;
import com.prowosma.backend.crm.support.*;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** SUP-010 / CRM-013 mailbox connector. The mail server is a fake: no IMAP connection is ever opened and nothing is sent. */
@TestPropertySource(properties = "security.field-encryption-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
class SupportMailboxApiTest extends ProwosmaTestBase {
    @Autowired ObjectMapper json;
    @Autowired SupportMailbox mailbox;
    @MockitoBean MailGateway mail;
    @MockitoBean ImapMailboxProvider imap;
    @MockitoBean OutboundHttp.Dns dns;
    static final String S = "/api/crm/support";

    @BeforeEach void clean() throws Exception {
        for (String c : new String[]{"crm_support_config", "crm_mailbox_conn", "crm_inbound_msgs", "crm_tickets", "crm_contacts", "crm_counters", "crm_audit", "crm_desk_config"}) mongoTemplate.getCollection(c).drop();
        reset(imap, dns);
        when(imap.id()).thenReturn("IMAP");
        when(dns.resolve(anyString())).thenAnswer(i -> i.getArgument(0, String.class).startsWith("internal") ? new InetAddress[]{InetAddress.getByAddress(new byte[]{10, 0, 0, 5})} : new InetAddress[]{InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34})});
    }

    MvcResult as(String token, MockHttpServletRequestBuilder r, String body) throws Exception {
        r.header("Authorization", authHeader(token)).header("X-Workspace-Id", workspaceId);
        if (body != null) r.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(r).andReturn();
    }
    JsonNode owner(MockHttpServletRequestBuilder r, String body) throws Exception { MvcResult m = as(ownerToken(), r, body); assertThat(m.getResponse().getStatus()).as(m.getResponse().getContentAsString()).isLessThan(300); return json.readTree(m.getResponse().getContentAsString()); }

    static final String CFG = "{\"provider\":\"IMAP\",\"host\":\"imap.example.test\",\"port\":993,\"security\":\"SSL\",\"username\":\"help@example.test\",\"password\":\"app-pass-123\",\"folder\":\"INBOX\"}";

    Map<String, Object> mailMap(String id, String from, String subject, List<String> inReplyTo) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("messageId", id); m.put("from", from); m.put("fromName", "Asha"); m.put("to", List.of("support@acme.test")); m.put("subject", subject); m.put("text", "The printer is broken");
        m.put("inReplyTo", inReplyTo); m.put("references", List.of()); m.put("attachments", List.of());
        return m;
    }
    Map<String, Object> auto(Map<String, Object> m) { m.put("autoSubmitted", "auto-replied"); return m; }
    MailboxProvider.Item item(Map<String, Object> mail, List<String> doneLog, String name) {
        return new MailboxProvider.Item() {
            public Map<String, Object> mail() { return mail; }
            public void done() { doneLog.add(name); }
            public String problem() { return mail == null ? "unreadable" : null; }
        };
    }
    MailboxProvider.Batch batch(List<MailboxProvider.Item> items) {
        return new MailboxProvider.Batch() { public List<MailboxProvider.Item> items() { return items; } public int waiting() { return items.size(); } public void close() { } };
    }
    void ready() throws Exception {
        owner(put(S + "/config"), "{\"mailboxAddress\":\"support@acme.test\",\"mailboxProvider\":\"OTHER\"}");
        owner(put(S + "/mailbox"), CFG);
    }

    @Test void settingsAreValidatedEncryptedAndNeverReturned() throws Exception {
        assertThat(as(memberToken(), put(S + "/mailbox"), CFG).getResponse().getStatus()).isEqualTo(403);
        JsonNode v = owner(put(S + "/mailbox"), CFG);
        assertThat(v.get("passwordSet").asBoolean()).isTrue(); assertThat(v.toString()).doesNotContain("app-pass-123");
        assertThat(owner(get(S + "/mailbox"), null).toString()).doesNotContain("app-pass-123").doesNotContain("passwordEnc");
        String stored = mongoTemplate.getCollection("crm_mailbox_conn").find().first().toJson();
        assertThat(stored).doesNotContain("app-pass-123");
        for (String bad : new String[]{"{\"security\":\"NONE\"}", "{\"provider\":\"POP\"}", "{\"port\":0}", "{\"host\":\"bad host!\"}", "{\"intervalMinutes\":1}"})
            assertThat(as(ownerToken(), put(S + "/mailbox"), bad).getResponse().getStatus()).as(bad).isEqualTo(400);
        // can't turn on without the support address, and never against a private address
        assertThat(as(ownerToken(), put(S + "/mailbox"), "{\"enabled\":true}").getResponse().getStatus()).isEqualTo(400);
        owner(put(S + "/config"), "{\"mailboxAddress\":\"support@acme.test\"}");
        assertThat(as(ownerToken(), put(S + "/mailbox"), "{\"host\":\"internal.example.test\",\"enabled\":true}").getResponse().getStatus()).isEqualTo(400);
        assertThat(owner(put(S + "/mailbox"), "{\"host\":\"imap.example.test\",\"enabled\":true}").get("enabled").asBoolean()).isTrue();
        // switching the provider off in one call
        assertThat(owner(put(S + "/mailbox"), "{\"provider\":\"NONE\"}").get("enabled").asBoolean()).isFalse();
    }

    @Test void pollingTurnsMailIntoTicketsThreadsRepliesAndMarksOnlyHandledMailRead() throws Exception {
        ready(); owner(put(S + "/mailbox"), "{\"enabled\":true}");
        List<String> done = new ArrayList<>();
        when(imap.fetch(any(), anyInt())).thenReturn(batch(List.of(
            item(mailMap("<m1@x>", "asha@c.test", "Printer", List.of()), done, "m1"),
            item(mailMap("<m1@x>", "asha@c.test", "Printer", List.of()), done, "dup"),
            item(null, done, "broken"),
            item(auto(mailMap("<m3@x>", "bot@c.test", "Out of office", List.of())), done, "auto"))));
        JsonNode r = owner(post(S + "/mailbox/poll"), null);
        assertThat(r.get("ok").asBoolean()).isTrue(); assertThat(r.get("tickets").asInt()).isEqualTo(1); assertThat(r.get("read").asInt()).isEqualTo(4);
        assertThat(done).containsExactlyInAnyOrder("m1", "dup", "broken", "auto");
        verify(imap).fetch(argThat(c -> c.password().equals("app-pass-123") && c.host().equals("imap.example.test") && c.folder().equals("INBOX")), eq(25));

        // a reply threads onto the same ticket
        when(imap.fetch(any(), anyInt())).thenReturn(batch(List.of(item(mailMap("<m2@x>", "asha@c.test", "Re: Printer", List.of("<m1@x>")), done, "m2"))));
        JsonNode r2 = owner(post(S + "/mailbox/poll"), null);
        assertThat(r2.get("replies").asInt()).isEqualTo(1); assertThat(r2.get("tickets").asInt()).isEqualTo(0);
        assertThat(mongoTemplate.getCollection("crm_tickets").countDocuments()).isEqualTo(1);
        JsonNode v = owner(get(S + "/mailbox"), null);
        assertThat(v.get("totalTickets").asLong()).isEqualTo(1); assertThat(v.get("totalReplies").asLong()).isEqualTo(1); assertThat(v.get("lastError").isNull()).isTrue();
    }

    @Test void aMessageThatFailsStaysUnreadSoItIsTriedAgain() throws Exception {
        ready(); owner(put(S + "/mailbox"), "{\"enabled\":true}");
        List<String> done = new ArrayList<>();
        Map<String, Object> bad = mailMap("<z@x>", "asha@c.test", "Hi", List.of()); bad.put("to", List.of("someone-else@acme.test"));   // not addressed to the mailbox: refused for good
        when(imap.fetch(any(), anyInt())).thenReturn(batch(List.of(item(bad, done, "bcc"))));
        JsonNode r = owner(post(S + "/mailbox/poll"), null);
        assertThat(r.get("skipped").asInt()).isEqualTo(1); assertThat(done).containsExactly("bcc");
    }

    @Test void failuresBackOffThenSwitchOffAndNeverShowThePassword() throws Exception {
        ready(); owner(put(S + "/mailbox"), "{\"enabled\":true}");
        when(imap.fetch(any(), anyInt())).thenThrow(new IOException("The mailbox refused the user name or password."));
        for (int i = 1; i <= 5; i++) {
            JsonNode r = owner(post(S + "/mailbox/poll"), null);
            assertThat(r.get("ok").asBoolean()).isFalse();
            if (i < 5) assertThat(owner(get(S + "/mailbox"), null).get("enabled").asBoolean()).isTrue();
            if (i < 5) mongoTemplate.getCollection("crm_mailbox_conn").updateMany(new org.bson.Document(), new org.bson.Document("$set", new org.bson.Document("enabled", true)));
        }
        JsonNode v = owner(get(S + "/mailbox"), null);
        assertThat(v.get("enabled").asBoolean()).isFalse(); assertThat(v.get("lastError").asText()).contains("Switched off"); assertThat(v.toString()).doesNotContain("app-pass-123");
        assertThat(as(ownerToken(), post(S + "/mailbox/poll"), null).getResponse().getStatus()).isEqualTo(400);
    }

    @Test void testButtonReportsWaitingMailOrTheSafeError() throws Exception {
        ready();
        when(imap.test(any())).thenReturn(7);
        JsonNode ok = owner(post(S + "/mailbox/test"), null); assertThat(ok.get("ok").asBoolean()).isTrue(); assertThat(ok.get("waiting").asInt()).isEqualTo(7);
        when(imap.test(any())).thenThrow(new IOException("Could not connect to the mailbox (MessagingException)."));
        JsonNode no = owner(post(S + "/mailbox/test"), null); assertThat(no.get("ok").asBoolean()).isFalse(); assertThat(no.get("error").asText()).contains("Could not connect");
        assertThat(as(memberToken(), post(S + "/mailbox/test"), null).getResponse().getStatus()).isEqualTo(403);
    }

    @Test void scheduledCheckReadsOnlyDueWorkspacesAndClaimsTheSlot() throws Exception {
        ready(); owner(put(S + "/mailbox"), "{\"enabled\":true,\"intervalMinutes\":10}");
        List<String> done = new ArrayList<>();
        when(imap.fetch(any(), anyInt())).thenReturn(batch(List.of(item(mailMap("<s1@x>", "asha@c.test", "Via schedule", List.of()), done, "s1"))));
        mailbox.pollDue(); mailbox.pollDue();   // the second finds the slot already claimed
        verify(imap, times(1)).fetch(any(), anyInt());
        assertThat(mongoTemplate.getCollection("crm_tickets").countDocuments()).isEqualTo(1);
    }

    @SuppressWarnings("unchecked")
    @Test void realMimeMessageIsReadIntoTheIntakeFormat() throws Exception {
        String raw = "From: Asha Rao <Asha@C.test>\r\nTo: support@acme.test\r\nCc: boss@acme.test\r\nSubject: Re: [T-00012] Printer\r\nMessage-ID: <abc@c.test>\r\nIn-Reply-To: <m1@x>\r\nReferences: <m0@x> <m1@x>\r\nAuto-Submitted: no\r\n"
            + "MIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=B\r\n\r\n--B\r\nContent-Type: text/plain; charset=utf-8\r\n\r\nStill broken\r\n--B\r\nContent-Type: application/pdf; name=\"a.pdf\"\r\nContent-Disposition: attachment; filename=\"a.pdf\"\r\nContent-Transfer-Encoding: base64\r\n\r\nSGVsbG8=\r\n--B--\r\n";
        MimeMessage m = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)));
        java.lang.reflect.Method toMap = ImapMailboxProvider.class.getDeclaredMethod("toMap", MimeMessage.class); toMap.setAccessible(true);
        @SuppressWarnings("unchecked") Map<String, Object> out = (Map<String, Object>) toMap.invoke(null, m);
        assertThat(out.get("messageId")).isEqualTo("<abc@c.test>"); assertThat(out.get("from")).isEqualTo("Asha@C.test"); assertThat(out.get("fromName")).isEqualTo("Asha Rao");
        assertThat((List<Object>) out.get("to")).containsExactly("support@acme.test", "boss@acme.test");
        assertThat((List<Object>) out.get("inReplyTo")).containsExactly("<m1@x>"); assertThat((List<Object>) out.get("references")).containsExactly("<m0@x>", "<m1@x>");
        assertThat(out.get("text").toString()).contains("Still broken");
        List<?> files = (List<?>) out.get("attachments"); assertThat(files).hasSize(1);
        assertThat(new String(Base64.getDecoder().decode(String.valueOf(((Map<?, ?>) files.get(0)).get("base64"))))).isEqualTo("Hello");
    }
}
