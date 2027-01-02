package com.prowosma.backend.ops;

import com.prowosma.backend.automationx.vault.OutboundHttp;
import com.prowosma.backend.subs.PaymentGateway;
import com.prowosma.backend.subs.StripeTestGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.net.InetAddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Stripe TEST-mode adapter. DNS and the network are fakes: nothing leaves the machine and no Stripe account is contacted. */
@TestPropertySource(properties = "security.field-encryption-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
class StripeTestGatewayTest extends OpsApiTestBase {
    static final String V = "/api/automation-vault";
    @MockitoBean OutboundHttp.Dns dns;
    @MockitoBean OutboundHttp.Transport transport;
    @Autowired StripeTestGateway stripe;

    @BeforeEach void clean() throws Exception {
        for (var n : mongoTemplate.getDb().listCollectionNames()) if (n.startsWith("automation_") || n.equals(StripeTestGateway.SETTINGS)) mongoTemplate.remove(new Query(), n);
        reset(dns, transport);
        when(dns.resolve("api.stripe.com")).thenReturn(new InetAddress[]{InetAddress.getByAddress("api.stripe.com", new byte[]{(byte) 54, (byte) 187, (byte) 174, (byte) 169})});
        when(dns.resolve("api.github.com")).thenReturn(new InetAddress[]{InetAddress.getByAddress("api.github.com", new byte[]{(byte) 140, (byte) 82, 112, 5})});
    }

    String destination(String host, String method, String secret) throws Exception {
        String d = owner(post(V + "/destinations"), "{\"name\":\"" + host + "\",\"url\":\"https://" + host + "/v1\",\"methods\":[\"" + method + "\"]}", 201).get("id").asText();
        if (secret != null) {
            String s = owner(post(V + "/secrets"), "{\"name\":\"key\",\"value\":\"" + secret + "\",\"allowedDestinationIds\":[\"" + d + "\"]}", 201).get("id").asText();
            owner(put(V + "/destinations/" + d), "{\"secretId\":\"" + s + "\",\"authType\":\"BEARER\"}", 200);
        }
        return d;
    }
    PaymentGateway.Result charge(String pm, String amount, String cur, String key) { return stripe.charge(workspaceId, pm, new BigDecimal(amount), cur, key); }
    static OutboundHttp.Reply reply(int status, String body) { return new OutboundHttp.Reply(status, body); }

    @Test void itIsNeverLiveAndSaysSo() { assertThat(stripe.live()).isFalse(); assertThat(stripe.note()).contains("TEST mode").contains("Live keys are refused"); }

    @Test void itNeedsAnApprovedStripeDestinationWithAKeyAndOnlyCardTokens() throws Exception {
        assertThat(charge("pm_card_visa", "10.00", "INR", "k1").reason()).contains("isn't connected");
        assertThat(stripe.setDestination(workspaceId, "nope")).contains("isn't registered");
        assertThat(stripe.setDestination(workspaceId, destination("api.github.com", "POST", "x_fake_token_1234567"))).contains("api.stripe.com");
        mongoTemplate.remove(new Query(), "automation_destinations"); mongoTemplate.remove(new Query(), "automation_secrets");
        assertThat(stripe.setDestination(workspaceId, destination("api.stripe.com", "POST", null))).contains("key");
        mongoTemplate.remove(new Query(), "automation_destinations"); mongoTemplate.remove(new Query(), "automation_secrets");
        String ok = destination("api.stripe.com", "POST", "sk_test_fake_key_123456");
        assertThat(stripe.setDestination(workspaceId, ok)).isNull();
        assertThat(stripe.candidates(workspaceId)).extracting(m -> m.get("id")).contains(ok);
        assertThat(stripe.checkMethod("4242424242424242")).contains("Card numbers are never accepted");
        assertThat(stripe.checkMethod("pm_card_visa")).isNull();
        verifyNoInteractions(transport);
    }

    @Test void aTestCardIsChargedOnceWithAnIdempotencyKeyAndTheKeyStaysInTheHeaderOnly() throws Exception {
        assertThat(stripe.setDestination(workspaceId, destination("api.stripe.com", "POST", "sk_test_fake_key_123456"))).isNull();
        when(transport.post(any())).thenReturn(reply(200, "{\"id\":\"pi_3abcDEF123\",\"status\":\"succeeded\",\"livemode\":false}"));
        PaymentGateway.Result r = charge("pm_card_visa", "123.45", "INR", "inv-1-try-1");
        assertThat(r.ok()).isTrue(); assertThat(r.reference()).isEqualTo("pi_3abcDEF123");
        ArgumentCaptor<OutboundHttp.Request> c = ArgumentCaptor.forClass(OutboundHttp.Request.class);
        verify(transport).post(c.capture());
        OutboundHttp.Request q = c.getValue();
        String body = new String(q.body(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(q.method()).isEqualTo("POST"); assertThat(q.path()).isEqualTo("/v1/payment_intents"); assertThat(q.host()).isEqualTo("api.stripe.com");
        assertThat(body).contains("amount=12345").contains("currency=inr").contains("payment_method=pm_card_visa").contains("confirm=true").doesNotContain("sk_test");
        assertThat(q.headers().get("Authorization")).isEqualTo("Bearer sk_test_fake_key_123456");
        assertThat(q.headers().get("Idempotency-Key")).startsWith("prowosma-");
        charge("pm_card_visa", "123.45", "INR", "inv-1-try-1");
        verify(transport, times(2)).post(c.capture());
        assertThat(c.getAllValues().get(1).headers().get("Idempotency-Key")).as("a retry sends the same key so Stripe never charges twice").isEqualTo(q.headers().get("Idempotency-Key"));
    }

    @Test void aDeclineIsReportedWithoutStripeText() throws Exception {
        stripe.setDestination(workspaceId, destination("api.stripe.com", "POST", "sk_test_fake_key_123456"));
        when(transport.post(any())).thenReturn(reply(402, "{\"error\":{\"code\":\"card_declined\",\"decline_code\":\"generic_decline\",\"message\":\"Your card was declined. <script>\"}}"));
        PaymentGateway.Result r = charge("pm_card_chargeDeclined", "10.00", "INR", "k2");
        assertThat(r.ok()).isFalse(); assertThat(r.reason()).isEqualTo("Payment declined (generic_decline).");
    }

    @Test void aLiveKeyIsRefusedBeforeAnythingIsSent() throws Exception {
        stripe.setDestination(workspaceId, destination("api.stripe.com", "POST", "sk_live_fake_key_123456"));
        PaymentGateway.Result r = charge("pm_card_visa", "10.00", "INR", "k3");
        assertThat(r.ok()).isFalse(); assertThat(r.reason()).contains("not a test-mode key").doesNotContain("sk_live");
        verify(transport, never()).post(any());
    }

    @Test void aLiveModeAnswerOrExtraAuthenticationOrServerErrorIsNotASuccess() throws Exception {
        stripe.setDestination(workspaceId, destination("api.stripe.com", "POST", "sk_test_fake_key_123456"));
        when(transport.post(any())).thenReturn(reply(200, "{\"id\":\"pi_3abcDEF123\",\"status\":\"succeeded\",\"livemode\":true}"));
        assertThat(charge("pm_card_visa", "10.00", "INR", "k4").ok()).isFalse();
        when(transport.post(any())).thenReturn(reply(200, "{\"id\":\"pi_3abcDEF123\",\"status\":\"requires_action\",\"livemode\":false}"));
        assertThat(charge("pm_card_visa", "10.00", "INR", "k5").reason()).contains("extra customer authentication");
        when(transport.post(any())).thenReturn(reply(503, "unavailable"));
        assertThat(charge("pm_card_visa", "10.00", "INR", "k6").reason()).contains("returned status 503").doesNotContain("sk_test");
        when(transport.post(any())).thenReturn(reply(200, "not json"));
        assertThat(charge("pm_card_visa", "10.00", "INR", "k7").ok()).isFalse();
    }

    @Test void amountsUseTheSmallestUnitAndOddCurrenciesAreRefused() {
        assertThat(StripeTestGateway.minor(new BigDecimal("10"), "inr")).isEqualTo(1000);
        assertThat(StripeTestGateway.minor(new BigDecimal("500"), "JPY")).isEqualTo(500);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> StripeTestGateway.minor(new BigDecimal("1.234"), "INR"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> StripeTestGateway.minor(new BigDecimal("1.000"), "KWD"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> StripeTestGateway.minor(BigDecimal.ZERO, "INR"));
    }
}
