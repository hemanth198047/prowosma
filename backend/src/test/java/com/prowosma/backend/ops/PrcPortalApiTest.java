package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.prowosma.backend.auth.Totp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** PRC-001 supplier portal: invitation only, own records only, a token that works nowhere else, lockout, optional MFA. In-memory Mongo only. */
class PrcPortalApiTest extends OpsApiTestBase {
    static final String P = "/api/procurement", PUB = "/api/public/supplier-portal", PW = "Correct-horse-2026";
    String wh, bolt, acme, bravo, rfq, po;

    @BeforeEach
    void setUp() throws Exception {
        for (String c : new String[]{"inv_items", "inv_warehouses", "prc_suppliers", "prc_orders", "prc_rfqs", "prc_portal_users", "prc_portal_sessions", "prc_portal_settings", "ops_counters", "ops_audit"}) mongoTemplate.remove(new Query(), c);
        wh = owner(post("/api/inventory/warehouses"), "{\"code\":\"MAIN\",\"name\":\"Main\"}", 201).get("id").asText();
        bolt = owner(post("/api/inventory/items"), "{\"sku\":\"BOLT\",\"name\":\"Bolt\"}", 201).get("id").asText();
        acme = owner(post(P + "/suppliers"), "{\"code\":\"ACME\",\"name\":\"Acme\",\"status\":\"APPROVED\"}", 201).get("id").asText();
        bravo = owner(post(P + "/suppliers"), "{\"code\":\"BRAVO\",\"name\":\"Bravo\",\"status\":\"APPROVED\"}", 201).get("id").asText();
        rfq = owner(post(P + "/rfqs"), "{\"title\":\"Bolts\",\"supplierIds\":[\"" + acme + "\",\"" + bravo + "\"],\"lines\":[{\"itemId\":\"" + bolt + "\",\"quantity\":\"100\"}]}", 201).get("id").asText();
        po = owner(post(P + "/orders"), "{\"supplierId\":\"" + acme + "\",\"warehouseId\":\"" + wh + "\",\"currency\":\"INR\",\"department\":\"ops\",\"lines\":[{\"itemId\":\"" + bolt + "\",\"quantity\":\"5\",\"unitPrice\":\"10\"}]}", 201).get("id").asText();
    }

    JsonNode pub(MockHttpServletRequestBuilder b, String token, String body, int expect) throws Exception {
        if (token != null) b.header("X-Supplier-Token", token);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        MvcResult r = mvc.perform(b).andReturn(); String s = r.getResponse().getContentAsString();
        assertThat(r.getResponse().getStatus()).as(s).isEqualTo(expect);
        return s.isBlank() ? null : om.readTree(s);
    }
    String invite(String sid, String email) throws Exception { return owner(post(P + "/suppliers/" + sid + "/portal/invite"), "{\"email\":\"" + email + "\"}", 201).get("invite").get("token").asText(); }
    String signUp(String sid, String email, String org) throws Exception {
        String t = invite(sid, email);
        pub(post(PUB + "/accept"), null, "{\"org\":\"" + org + "\",\"invite\":\"" + t + "\",\"password\":\"" + PW + "\"}", 200);
        return pub(post(PUB + "/login"), null, "{\"org\":\"" + org + "\",\"email\":\"" + email + "\",\"password\":\"" + PW + "\"}", 200).get("token").asText();
    }
    void approveOrder() throws Exception { owner(post(P + "/orders/" + po + "/submit"), null, 200); admin(post(P + "/orders/" + po + "/approve"), null, 200); }

    @Test void inviteIsSingleUseExpiresAndCantBeUsedByASecondPerson() throws Exception {
        member(post(P + "/suppliers/" + acme + "/portal/invite"), "{\"email\":\"a@acme.test\"}", 403);
        outsider(post(P + "/suppliers/" + acme + "/portal/invite"), "{\"email\":\"a@acme.test\"}", 404);
        assertThat(code(owner(post(P + "/suppliers/" + acme + "/portal/invite"), "{\"email\":\"nope\"}", 400))).isEqualTo("INVALID_EMAIL");
        String t = invite(acme, "a@acme.test");
        assertThat(mongoTemplate.findAll(org.bson.Document.class, "prc_portal_users").toString()).as("only a hash is stored").doesNotContain(t);
        assertThat(code(pub(post(PUB + "/accept"), null, "{\"org\":\"" + workspaceId + "\",\"invite\":\"" + t + "\",\"password\":\"short\"}", 400))).isEqualTo("WEAK_PASSWORD");
        assertThat(code(pub(post(PUB + "/accept"), null, "{\"org\":\"" + otherWorkspaceId + "\",\"invite\":\"" + t + "\",\"password\":\"" + PW + "\"}", 400))).as("another workspace can't redeem it").isEqualTo("INVALID_INVITE");
        pub(post(PUB + "/accept"), null, "{\"org\":\"" + workspaceId + "\",\"invite\":\"" + t + "\",\"password\":\"" + PW + "\"}", 200);
        assertThat(code(pub(post(PUB + "/accept"), null, "{\"org\":\"" + workspaceId + "\",\"invite\":\"" + t + "\",\"password\":\"Another-pass-2026\"}", 400))).as("single use").isEqualTo("INVALID_INVITE");
        // expiry
        String t2 = invite(bravo, "b@bravo.test");
        mongoTemplate.updateFirst(Query.query(Criteria.where("email").is("b@bravo.test")), new Update().set("inviteExpires", new Date(System.currentTimeMillis() - 1000)), "prc_portal_users");
        assertThat(code(pub(post(PUB + "/accept"), null, "{\"org\":\"" + workspaceId + "\",\"invite\":\"" + t2 + "\",\"password\":\"" + PW + "\"}", 400))).isEqualTo("INVALID_INVITE");
        // a suspended/unapproved supplier can't be invited
        String draft = owner(post(P + "/suppliers"), "{\"code\":\"NEW\",\"name\":\"New\"}", 201).get("id").asText();
        assertThat(code(owner(post(P + "/suppliers/" + draft + "/portal/invite"), "{\"email\":\"x@new.test\"}", 409))).isEqualTo("SUPPLIER_NOT_APPROVED");
    }

    @Test void aSupplierSeesOnlyItsOwnRfqsQuotesAndSentOrdersAndNothingInternal() throws Exception {
        String ta = signUp(acme, "a@acme.test", workspaceId), tb = signUp(bravo, "b@bravo.test", workspaceId);
        String carol = owner(post(P + "/suppliers"), "{\"code\":\"CAROL\",\"name\":\"Carol\",\"status\":\"APPROVED\"}", 201).get("id").asText();
        String tc = signUp(carol, "c@carol.test", workspaceId);
        pub(post(PUB + "/rfqs/" + rfq + "/quote"), ta, "{\"currency\":\"INR\",\"validUntil\":\"" + LocalDate.now().plusDays(30) + "\",\"lines\":[{\"itemId\":\"" + bolt + "\",\"unitPrice\":\"9.5\"}]}", 200);
        pub(post(PUB + "/rfqs/" + rfq + "/quote"), tb, "{\"currency\":\"INR\",\"validUntil\":\"" + LocalDate.now().plusDays(30) + "\",\"lines\":[{\"itemId\":\"" + bolt + "\",\"unitPrice\":\"8.1\"}]}", 200);
        JsonNode mine = pub(get(PUB + "/rfqs/" + rfq), ta, null, 200);
        String text = mine.toString();
        assertThat(text).contains("9.5").doesNotContain("8.1").doesNotContain("Bravo").doesNotContain(bravo).doesNotContain("supplierIds").doesNotContain("requisition");
        assertThat(pub(get(PUB + "/rfqs"), tc, null, 200)).as("not invited").isEmpty();
        pub(get(PUB + "/rfqs/" + rfq), tc, null, 404);
        pub(post(PUB + "/rfqs/" + rfq + "/quote"), tc, "{\"currency\":\"INR\",\"validUntil\":\"" + LocalDate.now().plusDays(3) + "\",\"lines\":[{\"itemId\":\"" + bolt + "\",\"unitPrice\":\"1\"}]}", 404);
        // a quote can't be placed for someone else: the supplier comes from the session
        pub(post(PUB + "/rfqs/" + rfq + "/quote"), ta, "{\"supplierId\":\"" + bravo + "\",\"currency\":\"INR\",\"validUntil\":\"" + LocalDate.now().plusDays(30) + "\",\"lines\":[{\"itemId\":\"" + bolt + "\",\"unitPrice\":\"7\"}]}", 200);
        assertThat(pub(get(PUB + "/rfqs/" + rfq), tb, null, 200).toString()).contains("8.1").doesNotContain("\"7\"");
        // orders: a draft isn't visible, an approved one is, without budget, department or approver fields
        assertThat(pub(get(PUB + "/orders"), ta, null, 200)).isEmpty();
        pub(get(PUB + "/orders/" + po), ta, null, 404);
        approveOrder();
        JsonNode o = pub(get(PUB + "/orders/" + po), ta, null, 200);
        assertThat(o.toString()).contains("5").doesNotContain("dimensions").doesNotContain("department").doesNotContain("approvedBy").doesNotContain("createdBy").doesNotContain("budget").doesNotContain("organizationId");
        pub(get(PUB + "/orders/" + po), tb, null, 404);
        assertThat(pub(get(PUB + "/orders"), tb, null, 200)).isEmpty();
        assertThat(mongoTemplate.count(new Query(Criteria.where("action").is("PORTAL_QUOTE")), "ops_audit")).isGreaterThanOrEqualTo(3);
    }

    @Test void tokensDoNotCrossOverAndOtherWorkspacesGetNothing() throws Exception {
        String ta = signUp(acme, "a@acme.test", workspaceId);
        // the portal token on the staff API and on the other workspace's staff API: no login at all
        for (String path : new String[]{P + "/orders", P + "/suppliers", P + "/budgets", "/api/inventory/items", "/api/accounting/accounts", "/api/crm/leads"}) {
            MvcResult r = mvc.perform(get(path).header("Authorization", "Bearer " + ta).header("X-Workspace-Id", workspaceId)).andReturn();
            assertThat(r.getResponse().getStatus()).as(path).isIn(401, 403);
            MvcResult r2 = mvc.perform(get(path).header("X-Supplier-Token", ta).header("X-Workspace-Id", workspaceId)).andReturn();
            assertThat(r2.getResponse().getStatus()).as(path + " with header").isIn(401, 403);
        }
        // the staff login on the portal: nothing
        MvcResult r = mvc.perform(get(PUB + "/orders").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId)).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        pub(get(PUB + "/orders"), null, null, 401);
        pub(get(PUB + "/orders"), "x".repeat(43), null, 401);
        // a supplier of the other workspace has no access to ours
        String otherSup = outsider(post(P + "/suppliers"), "{\"code\":\"ZED\",\"name\":\"Zed\",\"status\":\"APPROVED\"}", 201).get("id").asText();
        String zt = outsider(post(P + "/suppliers/" + otherSup + "/portal/invite"), "{\"email\":\"z@zed.test\"}", 201).get("invite").get("token").asText();
        pub(post(PUB + "/accept"), null, "{\"org\":\"" + otherWorkspaceId + "\",\"invite\":\"" + zt + "\",\"password\":\"" + PW + "\"}", 200);
        String tz = pub(post(PUB + "/login"), null, "{\"org\":\"" + otherWorkspaceId + "\",\"email\":\"z@zed.test\",\"password\":\"" + PW + "\"}", 200).get("token").asText();
        pub(get(PUB + "/rfqs/" + rfq), tz, null, 404);
        assertThat(pub(get(PUB + "/rfqs"), tz, null, 200)).isEmpty();
        // logging out ends the session
        pub(post(PUB + "/logout"), ta, null, 204);
        pub(get(PUB + "/me"), ta, null, 401);
    }

    @Test void lockoutDisablingAndSupplierSuspensionCutAccessImmediately() throws Exception {
        String ta = signUp(acme, "a@acme.test", workspaceId);
        for (int i = 0; i < 5; i++) assertThat(code(pub(post(PUB + "/login"), null, "{\"org\":\"" + workspaceId + "\",\"email\":\"a@acme.test\",\"password\":\"wrong-password-1\"}", 401))).isEqualTo("LOGIN_FAILED");
        assertThat(code(pub(post(PUB + "/login"), null, "{\"org\":\"" + workspaceId + "\",\"email\":\"a@acme.test\",\"password\":\"" + PW + "\"}", 401))).as("locked even with the right password").isEqualTo("LOGIN_FAILED");
        assertThat(code(pub(post(PUB + "/login"), null, "{\"org\":\"" + workspaceId + "\",\"email\":\"nobody@acme.test\",\"password\":\"" + PW + "\"}", 401))).as("same answer for an unknown e-mail").isEqualTo("LOGIN_FAILED");
        mongoTemplate.updateFirst(new Query(), new Update().unset("lockedUntil"), "prc_portal_users");
        String again = pub(post(PUB + "/login"), null, "{\"org\":\"" + workspaceId + "\",\"email\":\"a@acme.test\",\"password\":\"" + PW + "\"}", 200).get("token").asText();
        String uid = owner(get(P + "/suppliers/" + acme + "/portal/users"), null, 200).get(0).get("id").asText();
        outsider(post(P + "/suppliers/" + acme + "/portal/users/" + uid + "/disable"), null, 404);
        owner(post(P + "/suppliers/" + acme + "/portal/users/" + uid + "/disable"), null, 200);
        pub(get(PUB + "/me"), again, null, 401); pub(get(PUB + "/me"), ta, null, 401);
        pub(post(PUB + "/login"), null, "{\"org\":\"" + workspaceId + "\",\"email\":\"a@acme.test\",\"password\":\"" + PW + "\"}", 401);
        // a suspended supplier loses the portal for all its people
        String tb = signUp(bravo, "b@bravo.test", workspaceId);
        pub(get(PUB + "/me"), tb, null, 200);
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(bravo)), new Update().set("status", "SUSPENDED"), "prc_suppliers");
        pub(get(PUB + "/me"), tb, null, 401);
        assertThat(mongoTemplate.count(new Query(Criteria.where("action").is("PORTAL_LOCKED")), "ops_audit")).isEqualTo(1);
    }

    @Test void mfaIsOptionalOrRequiredAndACodeCantBeUsedTwice() throws Exception {
        String ta = signUp(acme, "a@acme.test", workspaceId);
        String secret = pub(post(PUB + "/mfa/setup"), ta, null, 200).get("secret").asText();
        assertThat(code(pub(post(PUB + "/mfa/enable"), ta, "{\"code\":\"000000\"}", 400))).isEqualTo("INVALID_CODE");
        long step = Totp.stepAt(System.currentTimeMillis());
        pub(post(PUB + "/mfa/enable"), ta, "{\"code\":\"" + Totp.codeAt(secret, step) + "\"}", 200);
        // now a password alone isn't enough, a wrong code isn't enough, and the code used to enable can't be replayed
        assertThat(code(pub(post(PUB + "/login"), null, "{\"org\":\"" + workspaceId + "\",\"email\":\"a@acme.test\",\"password\":\"" + PW + "\"}", 401))).isEqualTo("LOGIN_FAILED");
        assertThat(code(pub(post(PUB + "/login"), null, "{\"org\":\"" + workspaceId + "\",\"email\":\"a@acme.test\",\"password\":\"" + PW + "\",\"code\":\"" + Totp.codeAt(secret, step) + "\"}", 401))).as("replay").isEqualTo("LOGIN_FAILED");
        mongoTemplate.updateFirst(new Query(), new Update().set("failed", 0), "prc_portal_users");
        pub(post(PUB + "/login"), null, "{\"org\":\"" + workspaceId + "\",\"email\":\"a@acme.test\",\"password\":\"" + PW + "\",\"code\":\"" + Totp.codeAt(secret, step + 1) + "\"}", 200);
        // a buyer who requires MFA: a supplier without it can only set it up
        owner(put(P + "/portal-settings"), "{\"requireMfa\":true}", 200);
        member(put(P + "/portal-settings"), "{\"requireMfa\":false}", 403);
        String tb = signUp(bravo, "b@bravo.test", workspaceId);
        assertThat(pub(get(PUB + "/me"), tb, null, 200).get("mfaSetupRequired").asBoolean()).isTrue();
        assertThat(code(pub(get(PUB + "/rfqs"), tb, null, 403))).isEqualTo("MFA_REQUIRED");
        assertThat(code(pub(get(PUB + "/orders"), tb, null, 403))).isEqualTo("MFA_REQUIRED");
        String s2 = pub(post(PUB + "/mfa/setup"), tb, null, 200).get("secret").asText();
        pub(post(PUB + "/mfa/enable"), tb, "{\"code\":\"" + Totp.codeAt(s2, Totp.stepAt(System.currentTimeMillis())) + "\"}", 200);
        pub(get(PUB + "/rfqs"), tb, null, 200);
    }
}
