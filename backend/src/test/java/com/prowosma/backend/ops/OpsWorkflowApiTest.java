package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Expense claims, assets, access grants and subscriptions through the HTTP API: a hand-checked path, a refused repeat, an ordinary member refused, and another workspace unable to reach the record by id. */
class OpsWorkflowApiTest extends OpsApiTestBase {
    static final String ME = "member@test.com";

    @BeforeEach
    void clean() {
        for (String c : new String[]{"exp_claims", "exp_policy", "exp_advances", "exp_trips", "exp_budgets", "exp_card_lines", "ast_assets", "ast_assignments", "ast_maintenance", "ast_audits", "ast_requests", "sg_grants", "sg_sod", "sb_plans", "sb_subs", "sb_invoices", "sb_usage", "sb_coupons", "sb_events", "sb_config", "px_settings", "ops_roles", "sg_sod"}) mongoTemplate.remove(new Query(), c);
    }

    // ───── expense ─────
    String claim(String lineAmount) throws Exception {
        owner(put("/api/expense/policy"), "{\"level2Threshold\":\"100000\",\"categories\":[{\"code\":\"TRAVEL\",\"name\":\"Travel\"}]}", 200);
        String id = member(post("/api/expense/claims"), "{\"title\":\"Client visit\"}", 201).get("id").asText();
        String today = LocalDate.now().toString();
        member(post("/api/expense/claims/" + id + "/lines"), "{\"date\":\"" + today + "\",\"amount\":\"" + lineAmount + "\",\"categoryCode\":\"TRAVEL\",\"merchant\":\"Rail\"}", 200);
        member(post("/api/expense/claims/" + id + "/lines"), "{\"date\":\"" + today + "\",\"amount\":\"99.50\",\"categoryCode\":\"TRAVEL\",\"merchant\":\"Taxi\"}", 200);
        return id;
    }

    @Test void expenseClaimTotalApprovalPaymentAndRefusedRepeats() throws Exception {
        String id = claim("250.00");
        assertThat(member(get("/api/expense/claims/" + id), null, 200).get("total").decimalValue()).isEqualByComparingTo("349.50");
        member(post("/api/expense/claims/" + id + "/submit"), null, 200);
        member(post("/api/expense/claims/" + id + "/approve"), null, 403);             // not a manager
        admin(post("/api/expense/claims/" + id + "/approve"), "{}", 200);
        assertThat(code(admin(post("/api/expense/claims/" + id + "/approve"), "{}", 409))).isEqualTo("NOT_WAITING");
        admin(post("/api/expense/claims/" + id + "/paid"), "{\"paymentRef\":\"UTR123\"}", 200);
        assertThat(code(admin(post("/api/expense/claims/" + id + "/paid"), "{\"paymentRef\":\"UTR124\"}", 409))).isEqualTo("NOT_PAYABLE");
        assertThat(member(get("/api/expense/claims/" + id), null, 200).get("status").asText()).isEqualTo("PAID");
    }

    @Test void aManagerCannotDecideOnTheirOwnClaimAndMembersCannotChangePolicy() throws Exception {
        owner(put("/api/expense/policy"), "{\"categories\":[{\"code\":\"TRAVEL\",\"name\":\"Travel\"}]}", 200);
        member(put("/api/expense/policy"), "{\"mileageRate\":\"9\"}", 403);
        String id = owner(post("/api/expense/claims"), "{\"title\":\"Mine\"}", 201).get("id").asText();
        owner(post("/api/expense/claims/" + id + "/lines"), "{\"date\":\"" + LocalDate.now() + "\",\"amount\":\"10.00\",\"categoryCode\":\"TRAVEL\",\"merchant\":\"Bus\"}", 200);
        owner(post("/api/expense/claims/" + id + "/submit"), null, 200);
        owner(post("/api/expense/claims/" + id + "/approve"), "{}", 403);
    }

    @Test void expenseClaimsAreUnreachableFromAnotherWorkspace() throws Exception {
        String id = claim("10.00");
        member(post("/api/expense/claims/" + id + "/submit"), null, 200);
        outsider(get("/api/expense/claims/" + id), null, 404);
        outsider(post("/api/expense/claims/" + id + "/approve"), "{}", 404);
        assertThat(member(get("/api/expense/claims/" + id), null, 200).get("status").asText()).isEqualTo("SUBMITTED");
    }

    // ───── assets ─────
    String asset() throws Exception { return owner(post("/api/assets/items"), "{\"type\":\"HARDWARE\",\"name\":\"Laptop\",\"tag\":\"LAP-1\"}", 201).get("id").asText(); }

    @Test void assetCheckoutCheckinAndRefusedRepeats() throws Exception {
        String id = asset();
        owner(post("/api/assets/items/" + id + "/checkout"), "{\"to\":\"" + ME + "\"}", 200);
        assertThat(owner(get("/api/assets/items/" + id), null, 200).get("status").asText()).isEqualTo("ASSIGNED");
        assertThat(code(owner(post("/api/assets/items/" + id + "/checkout"), "{\"to\":\"" + ME + "\"}", 409))).isEqualTo("NOT_AVAILABLE");
        owner(post("/api/assets/items/" + id + "/checkin"), "{}", 200);
        assertThat(code(owner(post("/api/assets/items/" + id + "/checkin"), "{}", 409))).isEqualTo("NOT_OUT");
        owner(post("/api/assets/items"), "{\"type\":\"HARDWARE\",\"name\":\"Dup\",\"tag\":\"LAP-1\"}", 409);   // tag already used
    }

    @Test void assetDisposalNeedsADifferentManagerAndMembersCannotRegisterAssets() throws Exception {
        String id = asset();
        member(post("/api/assets/items"), "{\"type\":\"HARDWARE\",\"name\":\"X\"}", 403);
        owner(post("/api/assets/items/" + id + "/dispose"), "{\"method\":\"SOLD\",\"reason\":\"Broken\",\"proceeds\":\"50.00\"}", 200);
        owner(post("/api/assets/items/" + id + "/dispose/approve"), "{}", 403);
        admin(post("/api/assets/items/" + id + "/dispose/approve"), "{}", 200);
        assertThat(code(admin(post("/api/assets/items/" + id + "/dispose/approve"), "{}", 409))).isEqualTo("NOT_PENDING");
    }

    @Test void assetsAreUnreachableFromAnotherWorkspace() throws Exception {
        String id = asset();
        outsider(get("/api/assets/items/" + id), null, 404);
        outsider(post("/api/assets/items/" + id + "/checkout"), "{\"to\":\"x@y.test\"}", 404);
        outsider(put("/api/assets/items/" + id), "{\"name\":\"Hijacked\"}", 404);
        JsonNode a = owner(get("/api/assets/items/" + id), null, 200);
        assertThat(a.get("status").asText()).isEqualTo("IN_STOCK"); assertThat(a.get("name").asText()).isEqualTo("Laptop");
    }

    // ───── access grants ─────
    String grant() throws Exception {
        return owner(post("/api/secgov/grants"), "{\"email\":\"" + ME + "\",\"module\":\"inventory\",\"expiresOn\":\"" + LocalDate.now().plusDays(10) + "\",\"reason\":\"Cover stock take\"}", 201).get("id").asText();
    }

    @Test void accessGrantNeedsSomeoneElseToApproveAndCannotBeApprovedTwice() throws Exception {
        String id = grant();
        assertThat(code(owner(post("/api/secgov/grants/" + id + "/approve"), "{}", 409))).isEqualTo("OWN_REQUEST");
        assertThat(admin(post("/api/secgov/grants/" + id + "/approve"), "{}", 200).get("status").asText()).isEqualTo("ACTIVE");
        assertThat(code(admin(post("/api/secgov/grants/" + id + "/approve"), "{}", 409))).isEqualTo("NOT_PENDING");
        owner(post("/api/secgov/grants"), "{\"email\":\"" + ME + "\",\"module\":\"inventory\",\"expiresOn\":\"" + LocalDate.now().plusDays(120) + "\",\"reason\":\"Too long\"}", 400);   // more than 90 days
    }

    @Test void membersCannotRequestOrDecideGrantsAndOtherWorkspacesCannotTouchThem() throws Exception {
        String id = grant();
        member(post("/api/secgov/grants"), "{\"email\":\"" + ME + "\",\"module\":\"assets\",\"expiresOn\":\"" + LocalDate.now().plusDays(5) + "\",\"reason\":\"me\"}", 403);
        member(post("/api/secgov/grants/" + id + "/approve"), "{}", 403);
        outsider(post("/api/secgov/grants/" + id + "/approve"), "{}", 404);
        outsider(post("/api/secgov/grants/" + id + "/revoke"), null, 404);
        assertThat(owner(get("/api/secgov/grants"), null, 200).get(0).get("status").asText()).isEqualTo("REQUESTED");
    }

    @Test void anApprovedGrantGivesRealAccessAndRevokingItTakesItAway() throws Exception {
        String item = "{\"sku\":\"G-1\",\"name\":\"Grant test\",\"uom\":\"pcs\"}";
        member(post("/api/inventory/items"), item, 403);
        String id = grant();
        member(post("/api/inventory/items"), item, 403);                              // requested is not approved
        admin(post("/api/secgov/grants/" + id + "/approve"), "{}", 200);
        member(post("/api/inventory/items"), item, 201);                              // now a manager of inventory only
        member(post("/api/procurement/suppliers"), "{\"code\":\"S1\",\"name\":\"S\"}", 403);
        admin(post("/api/secgov/grants/" + id + "/revoke"), null, 200);
        member(post("/api/inventory/items"), "{\"sku\":\"G-2\",\"name\":\"Again\",\"uom\":\"pcs\"}", 403);
    }

    @Test void separationOfDutiesBlocksAConflictingGrantUnlessAReasonIsRecorded() throws Exception {
        owner(post("/api/secgov/sod"), "{\"moduleA\":\"inventory\",\"moduleB\":\"procurement\",\"reason\":\"Whoever buys must not also receive stock\"}", 201);
        admin(post("/api/secgov/grants/" + grant() + "/approve"), "{}", 200);        // inventory first: no conflict yet
        String second = owner(post("/api/secgov/grants"), "{\"email\":\"" + ME + "\",\"module\":\"procurement\",\"expiresOn\":\"" + LocalDate.now().plusDays(10) + "\",\"reason\":\"Cover buyer\"}", 201).get("id").asText();
        assertThat(code(admin(post("/api/secgov/grants/" + second + "/approve"), "{}", 409))).isEqualTo("SOD_CONFLICT");
        admin(post("/api/secgov/grants/" + second + "/approve"), "{\"note\":\"Approved by the finance head for the audit month\"}", 200);
    }

    // ───── settings ─────
    @Test void aDefaultLanguageCanActuallyBeChosen() throws Exception {
        owner(put("/api/prefs/settings"), "{\"defaultLocale\":\"hi\",\"currency\":\"INR\",\"timezone\":\"Asia/Kolkata\",\"fyStartMonth\":4}", 200);
        assertThat(owner(get("/api/prefs/settings"), null, 200).get("defaultLocale").asText()).isEqualTo("hi");
        assertThat(code(owner(put("/api/prefs/settings"), "{\"defaultLocale\":\"xx\",\"currency\":\"INR\",\"timezone\":\"Asia/Kolkata\",\"fyStartMonth\":4}", 400))).isEqualTo("INVALID_DEFAULTLOCALE");
        member(put("/api/prefs/settings"), "{\"defaultLocale\":\"te\"}", 403);
    }

    // ───── subscriptions ─────
    // An invoice id is organisation:subscription:date:kind (94 characters). The store once refused any id over 80 characters, so no recurring invoice could be paid, voided or failed.
    @Test void subscriptionInvoiceIsPaidInPartsAndNeverOverpaid() throws Exception {
        String plan = owner(post("/api/subscriptions/plans"), "{\"code\":\"BASIC\",\"name\":\"Basic\",\"currency\":\"INR\",\"model\":\"FLAT\",\"interval\":\"MONTH\",\"price\":\"100.00\"}", 201).get("id").asText();
        owner(post("/api/subscriptions/subscriptions"), "{\"planId\":\"" + plan + "\",\"customerName\":\"Acme\",\"customerEmail\":\"billing@acme.test\"}", 201);
        owner(post("/api/subscriptions/run-billing"), "{}", 200);
        JsonNode inv = owner(get("/api/subscriptions/invoices"), null, 200).get(0);
        String id = inv.get("id").asText();
        assertThat(inv.get("total").decimalValue()).isEqualByComparingTo("100.00");
        owner(post("/api/subscriptions/invoices/" + id + "/pay"), "{\"amount\":\"40.00\",\"reference\":\"R1\"}", 200);
        assertThat(code(owner(post("/api/subscriptions/invoices/" + id + "/pay"), "{\"amount\":\"70.00\",\"reference\":\"R2\"}", 409))).isEqualTo("OVERPAYMENT");   // only 60.00 is owed
        owner(post("/api/subscriptions/invoices/" + id + "/pay"), "{\"amount\":\"60.00\",\"reference\":\"R3\"}", 200);
        JsonNode done = owner(get("/api/subscriptions/invoices"), null, 200).get(0);
        assertThat(done.get("status").asText()).isEqualTo("PAID");
        assertThat(code(owner(post("/api/subscriptions/invoices/" + id + "/void"), "{\"reason\":\"Mistake entry\"}", 409))).isNotEmpty();
        member(post("/api/subscriptions/invoices/" + id + "/pay"), "{\"amount\":\"1.00\",\"reference\":\"X\"}", 403);
        outsider(post("/api/subscriptions/invoices/" + id + "/pay"), "{\"amount\":\"1.00\",\"reference\":\"X\"}", 404);
    }
}
