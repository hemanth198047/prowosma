package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** SUB-010: a subscription invoice becomes one draft sales invoice in accounting, with the same total, and never twice. */
class SubsBillingApiTest extends OpsApiTestBase {
    static final String ACC = "/api/accounting", S = "/api/subscriptions";
    Map<String, String> ids = new HashMap<>();
    String customer, plan;

    @BeforeEach
    void seed() throws Exception {
        for (String c : new String[]{"sb_plans", "sb_subs", "sb_invoices", "sb_usage", "sb_coupons", "sb_events", "sb_config", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts", "acc_parties", "acc_invoices"})
            mongoTemplate.remove(new Query(), c);
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        int y = LocalDate.now().getYear();
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY\",\"startDate\":\"" + y + "-01-01\",\"endDate\":\"" + y + "-12-31\"}", 201);
        owner(put(ACC + "/settings/receivables-account"), "{\"accountId\":\"" + ids.get("1200") + "\"}", 200);
        customer = owner(post(ACC + "/customers"), "{\"name\":\"Acme\"}", 201).get("id").asText();
        plan = owner(post(S + "/plans"), "{\"code\":\"BASIC\",\"name\":\"Basic\",\"currency\":\"INR\",\"model\":\"FLAT\",\"interval\":\"MONTH\",\"price\":\"100.00\"}", 201).get("id").asText();
    }

    String invoice(String coupon) throws Exception {
        owner(post(S + "/subscriptions"), "{\"planId\":\"" + plan + "\",\"customerName\":\"Acme\",\"customerEmail\":\"billing@acme.test\"" + (coupon == null ? "" : ",\"coupon\":\"" + coupon + "\"") + "}", 201);
        owner(post(S + "/run-billing"), "{}", 200);
        return owner(get(S + "/invoices"), null, 200).get(0).get("id").asText();
    }
    String body() { return "{\"customerId\":\"" + customer + "\",\"accountId\":\"" + ids.get("4100") + "\"}"; }

    @Test void anInvoiceBecomesOneDraftWithTheSameTotalAndAskingAgainMakesNoSecond() throws Exception {
        String id = invoice(null);
        JsonNode first = owner(post(S + "/invoices/" + id + "/draft-sales-invoice"), body(), 200);
        assertThat(first.get("created").asBoolean()).isTrue();
        assertThat(owner(post(S + "/invoices/" + id + "/draft-sales-invoice"), body(), 200).get("invoiceId").asText()).isEqualTo(first.get("invoiceId").asText());
        assertThat(mongoTemplate.count(new Query(), "acc_invoices")).isEqualTo(1);
        JsonNode draft = owner(get(ACC + "/invoices/" + first.get("invoiceId").asText()), null, 200).get("invoice");
        assertThat(draft.get("status").asText()).isEqualTo("DRAFT");
        assertThat(draft.get("total").decimalValue()).isEqualByComparingTo(owner(get(S + "/invoices"), null, 200).get(0).get("total").decimalValue());
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).as("a draft posts nothing").isZero();
    }

    @Test void aSentInvoiceCannotBeVoidedWhileItsDraftLivesAndCanBeSentAgainOnceTheDraftIsDiscarded() throws Exception {
        String id = invoice(null);
        String first = owner(post(S + "/invoices/" + id + "/draft-sales-invoice"), body(), 200).get("invoiceId").asText();
        assertThat(code(owner(post(S + "/invoices/" + id + "/void"), "{\"reason\":\"sent by mistake\"}", 409))).isEqualTo("SENT_TO_ACCOUNTING");
        owner(delete(ACC + "/invoices/" + first), null, 204);
        JsonNode again = owner(post(S + "/invoices/" + id + "/draft-sales-invoice"), body(), 200);
        assertThat(again.get("created").asBoolean()).as("the dead link is forgotten, so a new draft is made").isTrue();
        assertThat(again.get("invoiceId").asText()).isNotEqualTo(first);
        assertThat(mongoTemplate.count(new Query(), "acc_invoices")).isEqualTo(1);
        owner(delete(ACC + "/invoices/" + again.get("invoiceId").asText()), null, 204);
        assertThat(owner(post(S + "/invoices/" + id + "/void"), "{\"reason\":\"not needed now\"}", 200).get("status").asText()).isEqualTo("VOID");
    }

    @Test void aDiscountedInvoiceKeepsItsTotalAsOneNetLine() throws Exception {
        owner(post(S + "/coupons"), "{\"code\":\"TEN\",\"type\":\"PERCENT\",\"value\":\"10\"}", 201);
        String id = invoice("TEN");
        JsonNode r = owner(post(S + "/invoices/" + id + "/draft-sales-invoice"), body(), 200);
        JsonNode draft = owner(get(ACC + "/invoices/" + r.get("invoiceId").asText()), null, 200).get("invoice");
        assertThat(draft.get("total").decimalValue()).isEqualByComparingTo("90.00");
        assertThat(draft.get("lines")).hasSize(1);
        assertThat(draft.get("lines").get(0).get("description").asText()).contains("net of");
    }

    @Test void refusalsAreClearAndLeaveTheInvoiceFreeToTryAgain() throws Exception {
        String id = invoice(null);
        assertThat(code(owner(post(S + "/invoices/" + id + "/draft-sales-invoice"), "{}", 400))).isEqualTo("CHOOSE_CUSTOMER_AND_ACCOUNT");
        member(post(S + "/invoices/" + id + "/draft-sales-invoice"), body(), 403);
        outsider(post(S + "/invoices/" + id + "/draft-sales-invoice"), body(), 404);
        owner(post(S + "/invoices/" + id + "/draft-sales-invoice"), "{\"customerId\":\"nope\",\"accountId\":\"" + ids.get("4100") + "\"}", 404);
        assertThat(owner(post(S + "/invoices/" + id + "/draft-sales-invoice"), body(), 200).get("created").asBoolean()).isTrue();
        owner(post(S + "/invoices/" + id + "/pay"), "{\"amount\":\"100.00\",\"reference\":\"R1\"}", 200);
        String second = mongoTemplate.findAll(org.bson.Document.class, "sb_invoices").get(0).getString("_id");
        assertThat(second).isNotBlank();
    }
}
