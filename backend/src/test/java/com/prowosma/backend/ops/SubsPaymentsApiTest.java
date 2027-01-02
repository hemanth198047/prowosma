package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.prowosma.backend.crm.app.MailGateway;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** SUB-010: test gateway (moves no money), dunning e-mails, interval and currency switching. The mail gateway is a fake. */
class SubsPaymentsApiTest extends OpsApiTestBase {
    static final String S = "/api/subscriptions";
    @MockitoBean MailGateway mail;
    String monthly, yearly, usd;

    @BeforeEach
    void seed() throws Exception {
        for (String c : new String[]{"sb_plans", "sb_subs", "sb_invoices", "sb_usage", "sb_coupons", "sb_events", "sb_config", "sb_charges", "sb_dunning_mail"}) mongoTemplate.remove(new Query(), c);
        reset(mail); when(mail.send(anyString(), any(), anyString(), anyString())).thenReturn(true);
        monthly = plan("BASIC", "INR", "MONTH", "100.00"); yearly = plan("YEARLY", "INR", "YEAR", "1200.00"); usd = plan("USD", "USD", "MONTH", "2.00");
    }
    String plan(String code, String cur, String interval, String price) throws Exception {
        return owner(post(S + "/plans"), "{\"code\":\"" + code + "\",\"name\":\"" + code + "\",\"currency\":\"" + cur + "\",\"model\":\"FLAT\",\"interval\":\"" + interval + "\",\"price\":\"" + price + "\"}", 201).get("id").asText();
    }
    String sub(String planId) throws Exception {
        return owner(post(S + "/subscriptions"), "{\"planId\":\"" + planId + "\",\"customerName\":\"Acme <b>\",\"customerEmail\":\"billing@acme.test\"}", 201).get("id").asText();
    }
    String firstInvoice(String subId) throws Exception {
        return owner(get(S + "/invoices?subId=" + subId), null, 200).get(0).get("id").asText();
    }
    void gateway(boolean emails) throws Exception { owner(put(S + "/payments/settings"), "{\"gateway\":\"TEST\",\"dunningEmails\":" + emails + "}", 200); }

    @Test void nothingIsCollectedUntilAGatewayIsOnAndOnlyTestOnesExist() throws Exception {
        String id = sub(monthly); String inv = firstInvoice(id);
        assertThat(code(owner(post(S + "/invoices/" + inv + "/charge"), null, 409))).isEqualTo("NO_GATEWAY");
        assertThat(code(owner(put(S + "/payments/settings"), "{\"gateway\":\"PAYPAL\"}", 400))).isEqualTo("UNKNOWN_GATEWAY");
        JsonNode s = owner(get(S + "/payments/settings"), null, 200);
        assertThat(s.get("gateways").get(0).get("live").asBoolean()).isFalse();
    }

    @Test void cardNumbersAreRefusedAndOnlyTokensAreStored() throws Exception {
        String id = sub(monthly); gateway(false);
        assertThat(code(owner(post(S + "/subscriptions/" + id + "/payment-method"), "{\"ref\":\"4111 1111 1111 1111\"}", 400))).isEqualTo("CARD_NUMBER");
        assertThat(code(owner(post(S + "/subscriptions/" + id + "/payment-method"), "{\"ref\":\"4111111111111111\"}", 400))).isEqualTo("CARD_NUMBER");
        assertThat(code(owner(post(S + "/subscriptions/" + id + "/payment-method"), "{\"ref\":\"tok_unknown\"}", 400))).isEqualTo("METHOD_REFUSED");
        assertThat(owner(post(S + "/subscriptions/" + id + "/payment-method"), "{\"ref\":\"test_ok_1\"}", 200).get("paymentMethodRef").asText()).isEqualTo("test_ok_1");
    }

    @Test void aSuccessfulChargePaysTheInvoiceOnceAndADeclineIsRecorded() throws Exception {
        gateway(false);
        String a = sub(monthly), inv = firstInvoice(a);
        assertThat(code(owner(post(S + "/invoices/" + inv + "/charge"), null, 409))).isEqualTo("NO_PAYMENT_METHOD");
        owner(post(S + "/subscriptions/" + a + "/payment-method"), "{\"ref\":\"test_ok_1\"}", 200);
        JsonNode paid = owner(post(S + "/invoices/" + inv + "/charge"), null, 200);
        assertThat(paid.get("status").asText()).isEqualTo("PAID"); assertThat(paid.get("payments").get(0).get("reference").asText()).startsWith("test-");
        assertThat(code(owner(post(S + "/invoices/" + inv + "/charge"), null, 409))).isEqualTo("NOT_OPEN");
        assertThat(mongoTemplate.count(new Query(), "sb_charges")).isEqualTo(1);

        String b = sub(monthly), inv2 = firstInvoice(b);
        owner(post(S + "/subscriptions/" + b + "/payment-method"), "{\"ref\":\"test_decline_1\"}", 200);
        JsonNode bad = owner(post(S + "/invoices/" + inv2 + "/charge"), null, 200);
        assertThat(bad.get("status").asText()).isEqualTo("OPEN"); assertThat(bad.get("attempts")).hasSize(1); assertThat(bad.get("charge").get("status").asText()).isEqualTo("FAILED");
        assertThat(owner(get(S + "/subscriptions"), null, 200).toString()).contains("PAST_DUE");
        owner(post(S + "/invoices/" + inv2 + "/charge"), null, 200);
        assertThat(mongoTemplate.count(new Query(), "sb_charges")).as("each attempt is its own record").isEqualTo(3);
    }

    @Test void dunningCollectsRemindsAndCancelsAndEmailsEachStepOnlyOnce() throws Exception {
        gateway(false);
        String id = sub(monthly); owner(post(S + "/subscriptions/" + id + "/payment-method"), "{\"ref\":\"test_decline_1\"}", 200);
        String t = LocalDate.now().toString();
        JsonNode r0 = owner(post(S + "/dunning/run?asOf=" + LocalDate.now().plusDays(3)), null, 200);
        assertThat(r0.get("declined").asInt()).isEqualTo(1); assertThat(r0.get("emailed").asInt()).isZero(); verifyNoInteractions(mail);
        gateway(true);
        owner(post(S + "/dunning/run?asOf=" + LocalDate.now().plusDays(5)), null, 200);
        ArgumentCaptor<String> subj = ArgumentCaptor.forClass(String.class), html = ArgumentCaptor.forClass(String.class);
        verify(mail, times(1)).send(eq("billing@acme.test"), any(), subj.capture(), html.capture());
        assertThat(subj.getValue()).contains("couldn't take your payment"); assertThat(html.getValue()).contains("Acme &lt;b&gt;").doesNotContain("<b>");
        owner(post(S + "/dunning/run?asOf=" + LocalDate.now().plusDays(5)), null, 200);
        verify(mail, times(1)).send(anyString(), any(), anyString(), anyString());
        owner(post(S + "/dunning/run?asOf=" + LocalDate.now().plusDays(8)), null, 200);   // third and last retry
        JsonNode end = owner(post(S + "/dunning/run?asOf=" + LocalDate.now().plusDays(9)), null, 200);
        assertThat(end.get("cancelled").asInt()).isEqualTo(1);
        assertThat(owner(get(S + "/subscriptions"), null, 200).get(0).get("status").asText()).isEqualTo("CANCELLED");
        verify(mail, atLeastOnce()).send(anyString(), any(), eq("Your subscription has been cancelled"), anyString());
    }

    @Test void aMailThatIsNotAcceptedIsTriedAgainNextTime() throws Exception {
        gateway(true); sub(monthly);
        when(mail.send(anyString(), any(), anyString(), anyString())).thenReturn(false);
        assertThat(owner(post(S + "/dunning/run?asOf=" + LocalDate.now()), null, 200).get("emailsSkipped").asInt()).isEqualTo(1);
        when(mail.send(anyString(), any(), anyString(), anyString())).thenReturn(true);
        assertThat(owner(post(S + "/dunning/run?asOf=" + LocalDate.now()), null, 200).get("emailed").asInt()).isEqualTo(1);
    }

    @Test void switchingToYearlyCreditsTheUnusedPaidPartAndBillsTheNewPlanOnce() throws Exception {
        String id = sub(monthly); String inv = firstInvoice(id);
        owner(post(S + "/invoices/" + inv + "/pay"), "{\"amount\":\"100.00\",\"reference\":\"cash\"}", 200);
        assertThat(code(owner(post(S + "/subscriptions/" + id + "/change"), "{\"planId\":\"" + yearly + "\"}", 400))).isEqualTo("INTERVAL_MISMATCH");
        assertThat(code(owner(post(S + "/subscriptions/" + id + "/switch"), "{\"planId\":\"" + monthly + "\"}", 400))).isEqualTo("NOTHING_TO_SWITCH");
        JsonNode r = owner(post(S + "/subscriptions/" + id + "/switch"), "{\"planId\":\"" + yearly + "\"}", 200);
        assertThat(r.get("currentPeriodEnd").asText()).isEqualTo(LocalDate.now().plusYears(1).toString());
        assertThat(r.get("switchInvoice").get("total").decimalValue()).isEqualByComparingTo("1100.00");
        assertThat(r.get("creditCarried").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(owner(get(S + "/invoices?subId=" + id), null, 200)).hasSize(2);
        assertThat(code(owner(post(S + "/subscriptions/" + id + "/switch"), "{\"planId\":\"" + yearly + "\"}", 400))).isEqualTo("NOTHING_TO_SWITCH");
    }

    @Test void aCurrencySwitchNeedsAStatedRateAndConvertsTheCredit() throws Exception {
        String id = sub(monthly); String inv = firstInvoice(id);
        owner(post(S + "/invoices/" + inv + "/pay"), "{\"amount\":\"100.00\",\"reference\":\"cash\"}", 200);
        assertThat(code(owner(post(S + "/subscriptions/" + id + "/switch"), "{\"planId\":\"" + usd + "\"}", 400))).isIn("MISSING_NUMBER", "RATE_REQUIRED");
        JsonNode r = owner(post(S + "/subscriptions/" + id + "/switch"), "{\"planId\":\"" + usd + "\",\"exchangeRate\":\"0.012\"}", 200);
        assertThat(r.get("creditCarried").decimalValue()).isEqualByComparingTo("1.20");
        assertThat(r.get("switchInvoice").get("currency").asText()).isEqualTo("USD");
        assertThat(r.get("switchInvoice").get("total").decimalValue()).isEqualByComparingTo("0.80");
    }

    @Test void meteredAndInactiveSubscriptionsCannotBeSwitched() throws Exception {
        String m = owner(post(S + "/plans"), "{\"code\":\"MET\",\"name\":\"Met\",\"currency\":\"INR\",\"model\":\"METERED\",\"interval\":\"MONTH\",\"price\":\"0\",\"meterUnit\":\"call\",\"unitPrice\":\"1\"}", 201).get("id").asText();
        String id = sub(m);
        assertThat(code(owner(post(S + "/subscriptions/" + id + "/switch"), "{\"planId\":\"" + yearly + "\"}", 409))).isEqualTo("METERED_SWITCH");
        String b = sub(monthly); owner(post(S + "/subscriptions/" + b + "/pause"), null, 200);
        assertThat(code(owner(post(S + "/subscriptions/" + b + "/switch"), "{\"planId\":\"" + yearly + "\"}", 409))).isEqualTo("NOT_ACTIVE");
    }
}
