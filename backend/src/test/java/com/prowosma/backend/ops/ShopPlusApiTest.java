package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.prowosma.backend.crm.app.MailGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** COM-010: shopper accounts, card payment through the test gateway, hand-off to Accounting and CRM, card reader and ESC/POS at the till. No money moves; mail is a fake. */
class ShopPlusApiTest extends OpsApiTestBase {
    static final String ACC = "/api/accounting", SH = "/api/public/shop/plus-shop", C = "/api/commerce";
    @MockitoBean MailGateway mail;
    String storeId, product, variant, wh;
    Map<String, String> ids = new HashMap<>();

    @BeforeEach
    void seed() throws Exception {
        for (String c : new String[]{"inv_items", "inv_warehouses", "inv_stock", "inv_movements", "cm_stores", "cm_products", "cm_registers", "cm_sessions", "cm_sales", "cm_orders", "cm_returns", "cm_giftcards", "cm_customers", "cm_customer_sessions", "cm_charges", "cm_pages", "cm_coupons", "cm_carts", "cm_credits", "cm_loyalty", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_invoices", "acc_parties", "crm_contacts", "crm_audit"}) mongoTemplate.remove(new Query(), c);
        reset(mail); when(mail.send(anyString(), any(), anyString(), anyString())).thenReturn(true);
        wh = owner(post("/api/inventory/warehouses"), "{\"code\":\"SHOP\",\"name\":\"Shop\"}", 201).get("id").asText();
        storeId = owner(post(C + "/stores"), "{\"slug\":\"plus-shop\",\"name\":\"Plus Shop\",\"currency\":\"INR\",\"warehouseId\":\"" + wh + "\",\"taxPercent\":\"10\",\"status\":\"ACTIVE\",\"shipping\":[{\"code\":\"STD\",\"name\":\"Standard\",\"price\":\"50.00\"}],\"paymentMethods\":[\"CARD\",\"PAY_AT_STORE\"]}", 201).get("id").asText();
        JsonNode p = owner(post(C + "/products"), "{\"title\":\"Gadget\",\"slug\":\"gadget-x\",\"storeId\":\"" + storeId + "\",\"status\":\"ACTIVE\",\"variants\":[{\"sku\":\"G1\",\"price\":\"250.00\"}]}", 201);
        product = p.get("id").asText(); variant = p.get("variants").get(0).get("id").asText();
    }

    JsonNode pub(MockHttpServletRequestBuilder b, String body, String session, int expect) throws Exception {
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        if (session != null) b.header("X-Shop-Session", session);
        MvcResult r = mvc.perform(b).andReturn(); String s = r.getResponse().getContentAsString();
        assertThat(r.getResponse().getStatus()).as(s).isEqualTo(expect);
        return s.isBlank() ? null : om.readTree(s);
    }
    JsonNode register(String email) throws Exception { return pub(post(SH + "/account/register"), "{\"name\":\"Asha Rao\",\"email\":\"" + email + "\",\"password\":\"correct-horse-1\"}", null, 200); }
    JsonNode order(String email, String method, String session) throws Exception {
        return pub(post(SH + "/checkout"), "{\"email\":\"" + email + "\",\"name\":\"Asha Rao\",\"address\":\"1 Main Road\",\"phone\":\"9876543210\",\"shipping\":\"STD\",\"paymentMethod\":\"" + method + "\",\"marketingConsent\":true" + (session == null ? "" : ",\"session\":\"" + session + "\"") + ",\"items\":[{\"productId\":\"" + product + "\",\"variantId\":\"" + variant + "\",\"quantity\":2}]}", null, 200);
    }
    String pay(JsonNode o, String email, String ref) { return "{\"number\":\"" + o.get("number").asText() + "\",\"trackingCode\":\"" + o.get("trackingCode").asText() + "\",\"email\":\"" + email + "\",\"paymentMethodRef\":\"" + ref + "\"}"; }

    @Test void anAccountSignsInKeepsAddressesAWishlistAndItsOwnOrdersOnly() throws Exception {
        String s = register("asha@x.test").get("session").asText();
        assertThat(code(pub(post(SH + "/account/register"), "{\"name\":\"A\",\"email\":\"ASHA@x.test\",\"password\":\"correct-horse-1\"}", null, 409))).isEqualTo("ACCOUNT_EXISTS");
        assertThat(code(pub(post(SH + "/account/register"), "{\"name\":\"A\",\"email\":\"b@x.test\",\"password\":\"short\"}", null, 400))).isEqualTo("WEAK_PASSWORD");
        assertThat(code(pub(get(SH + "/account"), null, null, 401))).isEqualTo("SIGN_IN");
        assertThat(code(pub(get(SH + "/account"), null, "not-a-real-session-token-xx", 401))).isEqualTo("SIGN_IN");
        assertThat(pub(put(SH + "/account"), "{\"addresses\":[{\"label\":\"Home\",\"address\":\"1 Main Road\"}]}", s, 200).get("addresses")).hasSize(1);
        assertThat(pub(post(SH + "/account/wishlist/" + product), null, s, 200).get("wishlist")).hasSize(1);
        assertThat(pub(post(SH + "/account/wishlist/" + product), null, s, 200).get("wishlist")).as("no duplicates").hasSize(1);
        assertThat(code(pub(post(SH + "/account/wishlist/nope"), null, s, 404))).isEqualTo("NOT_FOUND");
        assertThat(pub(delete(SH + "/account/wishlist/" + product), null, s, 200).get("wishlist")).isEmpty();
        order("asha@x.test", "PAY_AT_STORE", s); order("asha@x.test", "PAY_AT_STORE", null);
        JsonNode mine = pub(get(SH + "/account/orders"), null, s, 200);
        assertThat(mine).as("only the order placed while signed in").hasSize(1);
        assertThat(mine.get(0).has("_h_track")).isFalse();
        String other = register("bob@x.test").get("session").asText();
        assertThat(pub(get(SH + "/account/orders"), null, other, 200)).isEmpty();
        pub(post(SH + "/account/logout"), null, s, 200);
        pub(get(SH + "/account"), null, s, 401);
    }

    @Test void wrongPasswordsLockTheAccountAndAResetLinkWorksOnceAndEndsSessions() throws Exception {
        String s = register("asha@x.test").get("session").asText();
        for (int i = 0; i < 5; i++) assertThat(code(pub(post(SH + "/account/login"), "{\"email\":\"asha@x.test\",\"password\":\"wrong-wrong-1\"}", null, 400))).isEqualTo("BAD_LOGIN");
        assertThat(code(pub(post(SH + "/account/login"), "{\"email\":\"asha@x.test\",\"password\":\"correct-horse-1\"}", null, 409))).isEqualTo("LOCKED");
        assertThat(code(pub(post(SH + "/account/login"), "{\"email\":\"nobody@x.test\",\"password\":\"whatever-1234\"}", null, 400))).isEqualTo("BAD_LOGIN");
        String a = pub(post(SH + "/account/forgot"), "{\"email\":\"asha@x.test\"}", null, 200).toString(), b = pub(post(SH + "/account/forgot"), "{\"email\":\"nobody@x.test\"}", null, 200).toString();
        assertThat(a).isEqualTo(b);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(mail, times(1)).send(eq("asha@x.test"), any(), anyString(), html.capture());
        pub(post(SH + "/account/forgot"), "{\"email\":\"asha@x.test\"}", null, 200);
        verify(mail, times(1)).send(anyString(), any(), anyString(), anyString());   // throttled
        String tok = html.getValue().replaceAll("(?s).*reset=([A-Za-z0-9_-]+)\".*", "$1");
        JsonNode r = pub(post(SH + "/account/reset"), "{\"token\":\"" + tok + "\",\"password\":\"brand-new-pass-1\"}", null, 200);
        assertThat(r.get("session").asText()).isNotBlank();
        assertThat(code(pub(post(SH + "/account/reset"), "{\"token\":\"" + tok + "\",\"password\":\"another-pass-123\"}", null, 400))).isEqualTo("BAD_LINK");
        pub(get(SH + "/account"), null, s, 401);
        pub(post(SH + "/account/login"), "{\"email\":\"asha@x.test\",\"password\":\"brand-new-pass-1\"}", null, 200);
    }

    @Test void cardPaymentNeedsTheGatewayOnAndTakesNoCardNumbers() throws Exception {
        JsonNode o = order("asha@x.test", "CARD", null);
        assertThat(code(pub(post(SH + "/pay"), pay(o, "asha@x.test", "test_ok_1"), null, 409))).isEqualTo("CARD_OFF");
        assertThat(code(owner(put(C + "/stores/" + storeId + "/card-gateway"), "{\"gateway\":\"PAYPAL\"}", 400))).isEqualTo("UNKNOWN_GATEWAY");
        owner(put(C + "/stores/" + storeId + "/card-gateway"), "{\"gateway\":\"TEST\"}", 200);
        assertThat(pub(get(SH), null, null, 200).get("cardPayments").asBoolean()).isTrue();
        assertThat(code(pub(post(SH + "/pay"), pay(o, "asha@x.test", "4111 1111 1111 1111"), null, 400))).isEqualTo("CARD_NUMBER");
        assertThat(code(pub(post(SH + "/pay"), pay(o, "wrong@x.test", "test_ok_1"), null, 404))).isEqualTo("NOT_FOUND");
        JsonNode done = pub(post(SH + "/pay"), pay(o, "asha@x.test", "test_ok_1"), null, 200);
        assertThat(done.get("paid").asBoolean()).isTrue();
        assertThat(code(pub(post(SH + "/pay"), pay(o, "asha@x.test", "test_ok_1"), null, 409))).isEqualTo("NOT_PAYABLE");
        JsonNode stored = owner(get(C + "/orders"), null, 200).get(0);
        assertThat(stored.get("paymentStatus").asText()).isEqualTo("PAID"); assertThat(stored.get("paid").decimalValue()).isEqualByComparingTo(stored.get("total").decimalValue());
        assertThat(mongoTemplate.count(new Query(), "cm_charges")).isEqualTo(1);
    }

    @Test void declinesAreCountedAndFiveAttemptsEndIt() throws Exception {
        owner(put(C + "/stores/" + storeId + "/card-gateway"), "{\"gateway\":\"TEST\"}", 200);
        JsonNode o = order("asha@x.test", "CARD", null);
        for (int i = 0; i < 5; i++) assertThat(pub(post(SH + "/pay"), pay(o, "asha@x.test", "test_decline_1"), null, 200).get("paid").asBoolean()).isFalse();
        assertThat(code(pub(post(SH + "/pay"), pay(o, "asha@x.test", "test_ok_1"), null, 409))).isEqualTo("TOO_MANY_ATTEMPTS");
        assertThat(owner(get(C + "/orders"), null, 200).get(0).get("paymentStatus").asText()).isEqualTo("UNPAID");
    }

    @Test void unpaidCardOrdersAreReleasedOnlyWhenOldEnoughAndOnlyCardOnes() throws Exception {
        order("asha@x.test", "CARD", null); order("b@x.test", "PAY_AT_STORE", null);
        assertThat(code(owner(post(C + "/orders/expire-unpaid"), "{\"minutes\":5}", 400))).isEqualTo("INVALID_MINUTES");
        assertThat(owner(post(C + "/orders/expire-unpaid"), "{\"minutes\":60}", 200).get("cancelled").asInt()).as("too new").isZero();
        mongoTemplate.updateMulti(new Query(), new org.springframework.data.mongodb.core.query.Update().set("createdAt", new java.util.Date(System.currentTimeMillis() - 3 * 3600_000L)), "cm_orders");
        assertThat(owner(post(C + "/orders/expire-unpaid"), "{\"minutes\":60}", 200).get("cancelled").asInt()).isEqualTo(1);
        long cancelled = 0; for (JsonNode n : owner(get(C + "/orders"), null, 200)) if (n.get("status").asText().equals("CANCELLED")) cancelled++;
        assertThat(cancelled).isEqualTo(1);
    }

    @Test void anOrderBecomesOneDraftInvoiceWithTheSameTotalAndTheBuyerBecomesACrmContact() throws Exception {
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        int y = LocalDate.now().getYear();
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY\",\"startDate\":\"" + y + "-01-01\",\"endDate\":\"" + y + "-12-31\"}", 201);
        owner(put(ACC + "/settings/receivables-account"), "{\"accountId\":\"" + ids.get("1200") + "\"}", 200);
        String customer = owner(post(ACC + "/customers"), "{\"name\":\"Asha\"}", 201).get("id").asText();
        JsonNode o = order("asha@x.test", "PAY_AT_STORE", null);                                        // 2 x 250 + 10% tax + 50 shipping = 600.00
        String oid = owner(get(C + "/orders"), null, 200).get(0).get("id").asText();
        assertThat(o.get("total").decimalValue()).isEqualByComparingTo("600.00");
        assertThat(code(owner(post(C + "/orders/" + oid + "/draft-sales-invoice"), "{\"customerId\":\"" + customer + "\",\"incomeAccountId\":\"" + ids.get("4100") + "\"}", 400))).isEqualTo("TAX_CODE_REQUIRED");
        String wrong = owner(post(ACC + "/tax-codes"), "{\"name\":\"GST5\",\"kind\":\"SALES\",\"rate\":5,\"accountId\":\"" + ids.get("2100") + "\"}", 201).get("id").asText();
        assertThat(code(owner(post(C + "/orders/" + oid + "/draft-sales-invoice"), "{\"customerId\":\"" + customer + "\",\"incomeAccountId\":\"" + ids.get("4100") + "\",\"taxCodeId\":\"" + wrong + "\"}", 409))).isEqualTo("TOTAL_MISMATCH");
        assertThat(mongoTemplate.count(new Query(), "acc_invoices")).as("the wrong-rate draft was discarded").isZero();
        String right = owner(post(ACC + "/tax-codes"), "{\"name\":\"GST10\",\"kind\":\"SALES\",\"rate\":10,\"accountId\":\"" + ids.get("2100") + "\"}", 201).get("id").asText();
        String body = "{\"customerId\":\"" + customer + "\",\"incomeAccountId\":\"" + ids.get("4100") + "\",\"taxCodeId\":\"" + right + "\"}";
        JsonNode first = owner(post(C + "/orders/" + oid + "/draft-sales-invoice"), body, 200);
        assertThat(first.get("created").asBoolean()).isTrue();
        assertThat(owner(post(C + "/orders/" + oid + "/draft-sales-invoice"), body, 200).get("invoiceId").asText()).isEqualTo(first.get("invoiceId").asText());
        JsonNode draft = owner(get(ACC + "/invoices/" + first.get("invoiceId").asText()), null, 200).get("invoice");
        assertThat(draft.get("status").asText()).isEqualTo("DRAFT"); assertThat(draft.get("total").decimalValue()).isEqualByComparingTo("600.00");
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).as("a draft posts nothing").isZero();
        JsonNode c1 = owner(post(C + "/orders/" + oid + "/to-crm"), null, 200);
        assertThat(c1.get("created").asBoolean()).isTrue();
        assertThat(owner(post(C + "/orders/" + oid + "/to-crm"), null, 200).get("contactId").asText()).isEqualTo(c1.get("contactId").asText());
        assertThat(mongoTemplate.count(new Query(), "crm_contacts")).isEqualTo(1);
        member(post(C + "/orders/" + oid + "/to-crm"), null, 403);
    }

    @Test void theTillCollectsByCardReaderDeclinesCleanlyAndPrintsEscPos() throws Exception {
        String reg = owner(post(C + "/pos/registers"), "{\"name\":\"Till\",\"storeId\":\"" + storeId + "\",\"warehouseId\":\"" + wh + "\"}", 201).get("id").asText();
        String shift = owner(post(C + "/pos/registers/" + reg + "/open"), "{\"openingFloat\":\"100.00\"}", 200).get("id").asText();
        String sale = "{\"sessionId\":\"" + shift + "\",\"clientId\":\"%s\",\"lines\":[{\"productId\":\"" + product + "\",\"variantId\":\"" + variant + "\",\"quantity\":\"%s\"}],\"payments\":[{\"method\":\"CARD\",\"amount\":\"%s\",\"terminal\":true}]}";
        assertThat(code(owner(post(C + "/pos/sales"), sale.formatted("c-0", "1", "275.00"), 409))).isEqualTo("NO_TERMINAL");
        assertThat(code(owner(put(C + "/pos/registers/" + reg + "/terminal"), "{\"terminal\":\"PAX\"}", 400))).isEqualTo("UNKNOWN_TERMINAL");
        owner(put(C + "/pos/registers/" + reg + "/terminal"), "{\"terminal\":\"TEST\"}", 200);
        assertThat(code(owner(post(C + "/pos/sales"), sale.replace("\"method\":\"CARD\"", "\"method\":\"CASH\"").formatted("c-x", "1", "275.00"), 400))).isEqualTo("TERMINAL_CARD_ONLY");
        JsonNode ok = owner(post(C + "/pos/sales"), sale.formatted("c-1", "1", "275.00"), 200);        // 250 + 10% tax
        assertThat(ok.get("status").asText()).isEqualTo("COMPLETED"); assertThat(ok.get("payments").get(0).get("reference").asText()).startsWith("term-");
        assertThat(owner(post(C + "/pos/sales"), sale.formatted("c-1", "1", "275.00"), 200).get("duplicate").asBoolean()).as("same sale twice is one sale").isTrue();
        JsonNode p2 = owner(post(C + "/products"), "{\"title\":\"Odd\",\"slug\":\"odd-x\",\"storeId\":\"" + storeId + "\",\"status\":\"ACTIVE\",\"variants\":[{\"sku\":\"O1\",\"price\":\"250.12\"}]}", 201);   // 250.12 + 10% = 275.13
        String declined = sale.replace(product, p2.get("id").asText()).replace(variant, p2.get("variants").get(0).get("id").asText());
        assertThat(code(owner(post(C + "/pos/sales"), declined.formatted("c-2", "1", "275.13"), 409))).as("declined by the test reader").isEqualTo("CARD_DECLINED");
        assertThat(mongoTemplate.count(new Query(), "cm_sales")).isEqualTo(1);
        byte[] bytes = mvc.perform(get(C + "/pos/sales/" + ok.get("id").asText() + "/receipt.escpos").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId)).andReturn().getResponse().getContentAsByteArray();
        assertThat(bytes[0]).isEqualTo((byte) 0x1B); assertThat(bytes[1]).isEqualTo((byte) 0x40);
        assertThat(new String(bytes, java.nio.charset.StandardCharsets.US_ASCII)).contains("POS-").contains("TOTAL");
        assertThat(bytes[bytes.length - 4]).isEqualTo((byte) 0x1D);
    }
}
