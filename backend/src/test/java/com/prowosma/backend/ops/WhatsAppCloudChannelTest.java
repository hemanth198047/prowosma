package com.prowosma.backend.ops;

import com.prowosma.backend.automationx.vault.OutboundHttp;
import com.prowosma.backend.crm.app.WhatsAppCloudChannel;
import com.prowosma.backend.crm.core.CrmException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.InetAddress;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** WhatsApp Cloud API channel. DNS and the network are fakes: nothing leaves the machine and no Meta account is contacted. */
@TestPropertySource(properties = "security.field-encryption-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
class WhatsAppCloudChannelTest extends OpsApiTestBase {
    static final String V = "/api/automation-vault";
    @MockitoBean OutboundHttp.Dns dns;
    @MockitoBean OutboundHttp.Transport transport;
    @Autowired WhatsAppCloudChannel wa;

    @BeforeEach void clean() throws Exception {
        for (var n : mongoTemplate.getDb().listCollectionNames()) if (n.startsWith("automation_") || n.equals(WhatsAppCloudChannel.SETTINGS)) mongoTemplate.remove(new Query(), n);
        reset(dns, transport);
        when(dns.resolve("graph.facebook.com")).thenReturn(new InetAddress[]{InetAddress.getByAddress("graph.facebook.com", new byte[]{(byte) 157, (byte) 240, 1, 35})});
        when(dns.resolve("api.github.com")).thenReturn(new InetAddress[]{InetAddress.getByAddress("api.github.com", new byte[]{(byte) 140, (byte) 82, 112, 5})});
    }

    String destination(String host, String secret) throws Exception {
        String d = owner(post(V + "/destinations"), "{\"name\":\"" + host + "\",\"url\":\"https://" + host + "/v21.0\",\"methods\":[\"POST\"]}", 201).get("id").asText();
        if (secret != null) {
            String s = owner(post(V + "/secrets"), "{\"name\":\"wa\",\"value\":\"" + secret + "\",\"allowedDestinationIds\":[\"" + d + "\"]}", 201).get("id").asText();
            owner(put(V + "/destinations/" + d), "{\"secretId\":\"" + s + "\",\"authType\":\"BEARER\"}", 200);
        }
        return d;
    }
    void connect(String d) { wa.save(workspaceId, "boss@x.test", Map.of("destinationId", d, "phoneNumberId", "1029384756", "templateName", "promo_update", "languageCode", "en", "enabled", true, "confirmOptIn", true)); }
    static OutboundHttp.Reply reply(int s, String b) { return new OutboundHttp.Reply(s, b); }

    @Test void untilItIsSwitchedOnMessagesAreOnlyRecordedAndNothingIsSent() throws Exception {
        assertThat(wa.live(workspaceId)).isFalse();
        assertThat(wa.send(workspaceId, "+919812345678", "Asha", null, "Hello")).as("record-only still reports handled").isTrue();
        wa.save(workspaceId, "boss@x.test", Map.of("destinationId", destination("graph.facebook.com", "EAAfaketoken123456"), "phoneNumberId", "1029384756", "templateName", "promo_update"));
        assertThat(wa.live(workspaceId)).as("linked but not switched on").isFalse();
        wa.send(workspaceId, "+919812345678", "Asha", null, "Hello");
        verifyNoInteractions(transport);
    }

    @Test void switchingOnNeedsAValidDestinationEveryFieldAndTheOptInConfirmation() throws Exception {
        assertThatThrownBy(() -> wa.save(workspaceId, "boss@x.test", Map.of("enabled", true))).isInstanceOf(CrmException.class).hasMessageContaining("choose the destination");
        assertThatThrownBy(() -> wa.save(workspaceId, "boss@x.test", Map.of("destinationId", "nope"))).hasMessageContaining("isn't registered");
        String gh = destination("api.github.com", "x_fake_token_1234567");
        assertThatThrownBy(() -> wa.save(workspaceId, "boss@x.test", Map.of("destinationId", gh))).hasMessageContaining("graph.facebook.com");
        mongoTemplate.remove(new Query(), "automation_destinations"); mongoTemplate.remove(new Query(), "automation_secrets");
        String d = destination("graph.facebook.com", "EAAfaketoken123456");
        assertThatThrownBy(() -> wa.save(workspaceId, "boss@x.test", Map.of("destinationId", d, "phoneNumberId", "abc"))).hasMessageContaining("digits only");
        assertThatThrownBy(() -> wa.save(workspaceId, "boss@x.test", Map.of("destinationId", d, "phoneNumberId", "1029384756", "templateName", "Promo Update"))).hasMessageContaining("lower-case");
        assertThatThrownBy(() -> wa.save(workspaceId, "boss@x.test", Map.of("destinationId", d, "phoneNumberId", "1029384756", "templateName", "promo_update", "enabled", true))).hasMessageContaining("opted in");
        connect(d);
        assertThat(wa.live(workspaceId)).isTrue();
        assertThat(wa.view(workspaceId).get("optInConfirmedBy")).isEqualTo("boss@x.test");
    }

    @Test void anApprovedTemplateMessageIsSentToTheRightPathWithTheTokenInTheHeaderOnly() throws Exception {
        connect(destination("graph.facebook.com", "EAAfaketoken123456"));
        when(transport.post(any())).thenReturn(reply(200, "{\"messaging_product\":\"whatsapp\",\"messages\":[{\"id\":\"wamid.ABC\"}]}"));
        assertThat(wa.send(workspaceId, "+91 98123-45678", "Asha", null, "Big sale\nthis week   only")).isTrue();
        ArgumentCaptor<OutboundHttp.Request> c = ArgumentCaptor.forClass(OutboundHttp.Request.class);
        verify(transport).post(c.capture());
        OutboundHttp.Request q = c.getValue(); String body = new String(q.body(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(q.path()).isEqualTo("/v21.0/1029384756/messages"); assertThat(q.host()).isEqualTo("graph.facebook.com");
        assertThat(q.headers().get("Authorization")).isEqualTo("Bearer EAAfaketoken123456"); assertThat(q.headers().get("Content-Type")).isEqualTo("application/json");
        assertThat(body).contains("\"to\":\"919812345678\"").contains("\"type\":\"template\"").contains("\"name\":\"promo_update\"").contains("Big sale this week only").doesNotContain("EAAfake");
        assertThat(wa.live(workspaceId)).isTrue();
    }

    @Test void badPhonesAndRefusalsAreReportedAsNotSent() throws Exception {
        connect(destination("graph.facebook.com", "EAAfaketoken123456"));
        assertThat(wa.send(workspaceId, "9812345678", "A", null, "x")).as("no country code").isFalse();
        assertThat(wa.send(workspaceId, "+12", "A", null, "x")).isFalse();
        verifyNoInteractions(transport);
        when(transport.post(any())).thenReturn(reply(400, "{\"error\":{\"message\":\"Template not approved\"}}"));
        assertThat(wa.send(workspaceId, "+919812345678", "A", null, "x")).isFalse();
        when(transport.post(any())).thenReturn(reply(200, "{}"));
        assertThat(wa.send(workspaceId, "+919812345678", "A", null, "x")).isFalse();
        when(transport.post(any())).thenReturn(reply(503, "down"));
        assertThat(wa.send(workspaceId, "+919812345678", "A", null, "x")).isFalse();
    }

    @Test void oneWorkspaceIsNeverSentThroughAnothersConnection() throws Exception {
        connect(destination("graph.facebook.com", "EAAfaketoken123456"));
        assertThat(wa.live("some-other-workspace")).isFalse();
        assertThat(wa.send("some-other-workspace", "+919812345678", "A", null, "x")).isTrue();
        verifyNoInteractions(transport);
    }
}
