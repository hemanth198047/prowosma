package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** EXP-010: a paid expense claim is recorded in the books once, from the policy's accounts, and refuses clearly when it can't be. */
class ExpensePostingApiTest extends OpsApiTestBase {
    static final String ACC = "/api/accounting";
    Map<String, String> ids = new HashMap<>();
    final String today = LocalDate.now().toString();

    @BeforeEach
    void clean() throws Exception {
        for (String c : new String[]{"exp_claims", "exp_policy", "exp_advances", "exp_counters", "acc_accounts", "acc_fiscal_years", "acc_settings", "acc_journal_entries", "acc_counters", "acc_audit", "acc_member_roles", "acc_drafts", "acc_idempotency"})
            mongoTemplate.remove(new Query(), c);
        ids.clear();
        owner(post(ACC + "/accounts/seed-default"), null, 201);
        for (JsonNode a : owner(get(ACC + "/accounts"), null, 200)) ids.put(a.get("code").asText(), a.get("id").asText());
        int y = LocalDate.now().getYear();
        owner(post(ACC + "/fiscal-years"), "{\"name\":\"FY " + y + "\",\"startDate\":\"" + y + "-01-01\",\"endDate\":\"" + y + "-12-31\"}", 201);
    }

    void policy(boolean withAccounts) throws Exception {
        String accounts = withAccounts ? ",\"accounts\":{\"expenseAccountId\":\"" + ids.get("5300") + "\",\"paymentAccountId\":\"" + ids.get("1120") + "\",\"advanceAccountId\":\"" + ids.get("1200") + "\"}" : "";
        owner(put("/api/expense/policy"), "{\"currency\":\"INR\",\"categories\":[{\"code\":\"TRAVEL\",\"name\":\"Travel\"}]" + accounts + "}", 200);
    }

    String paidClaim() throws Exception {
        String id = member(post("/api/expense/claims"), "{\"title\":\"Client visit\"}", 201).get("id").asText();
        member(post("/api/expense/claims/" + id + "/lines"), "{\"date\":\"" + today + "\",\"amount\":\"250.00\",\"categoryCode\":\"TRAVEL\",\"merchant\":\"Rail\"}", 200);
        member(post("/api/expense/claims/" + id + "/lines"), "{\"date\":\"" + today + "\",\"amount\":\"99.50\",\"categoryCode\":\"TRAVEL\",\"merchant\":\"Taxi\"}", 200);
        member(post("/api/expense/claims/" + id + "/submit"), null, 200);
        admin(post("/api/expense/claims/" + id + "/approve"), "{}", 200);
        admin(post("/api/expense/claims/" + id + "/paid"), "{\"paymentRef\":\"UTR1\"}", 200);
        return id;
    }

    BigDecimal bal(String code) throws Exception {
        String to = LocalDate.now().getYear() + "-12-31";
        for (JsonNode r : owner(get(ACC + "/reports/trial-balance?asOf=" + to), null, 200).get("rows"))
            if (r.get("code").asText().equals(code)) return r.get("debit").decimalValue().subtract(r.get("credit").decimalValue());
        return BigDecimal.ZERO;
    }

    @Test void aPaidClaimIsPostedOnceAndAskingAgainDoesNotPostAgain() throws Exception {
        policy(true);
        String id = paidClaim();
        JsonNode done = admin(post("/api/expense/claims/" + id + "/post"), null, 200);
        assertThat(done.get("entryId").asText()).isNotBlank();
        assertThat(bal("5300")).isEqualByComparingTo("349.50");
        assertThat(bal("1120")).isEqualByComparingTo("-349.50");
        JsonNode again = admin(post("/api/expense/claims/" + id + "/post"), null, 200);
        assertThat(again.get("entryId").asText()).isEqualTo(done.get("entryId").asText());
        assertThat(bal("5300")).isEqualByComparingTo("349.50");
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).isEqualTo(1);
    }

    @Test void anAdvanceAlreadyGivenIsTakenFromTheAdvancesAccountNotPaidAgain() throws Exception {
        policy(true);
        String id = member(post("/api/expense/claims"), "{\"title\":\"With advance\"}", 201).get("id").asText();
        member(post("/api/expense/claims/" + id + "/lines"), "{\"date\":\"" + today + "\",\"amount\":\"300.00\",\"categoryCode\":\"TRAVEL\",\"merchant\":\"Rail\"}", 200);
        member(post("/api/expense/claims/" + id + "/submit"), null, 200);
        String adv = member(post("/api/expense/advances"), "{\"amount\":\"100.00\",\"purpose\":\"Trip\"}", 201).get("id").asText();
        owner(post("/api/expense/advances/" + adv + "/approve"), "{}", 200);
        admin(post("/api/expense/advances/" + adv + "/issue"), "{\"paymentRef\":\"ADV1\"}", 200);
        admin(post("/api/expense/advances/" + adv + "/settle"), "{\"claimId\":\"" + id + "\"}", 200);
        admin(post("/api/expense/claims/" + id + "/approve"), "{}", 200);
        admin(post("/api/expense/claims/" + id + "/paid"), "{\"paymentRef\":\"UTR2\"}", 200);
        admin(post("/api/expense/claims/" + id + "/post"), null, 200);
        assertThat(bal("5300")).isEqualByComparingTo("300.00");
        assertThat(bal("1200")).isEqualByComparingTo("-100.00");        // the advance account (a stand-in asset in this chart) gives up what was advanced
        assertThat(bal("1120")).isEqualByComparingTo("-200.00");        // only the rest leaves the bank
    }

    @Test void refusesWithAReasonWhenItCannotPost() throws Exception {
        policy(false);
        String id = paidClaim();
        assertThat(code(admin(post("/api/expense/claims/" + id + "/post"), null, 409))).isEqualTo("ACCOUNTS_MISSING");
        policy(true);
        member(post("/api/expense/claims/" + id + "/post"), null, 403);                                                  // an ordinary member can't post
        outsider(post("/api/expense/claims/" + id + "/post"), null, 404);                                                // nor can another workspace reach it
        // Not yet paid
        String open = member(post("/api/expense/claims"), "{\"title\":\"Open\"}", 201).get("id").asText();
        assertThat(code(admin(post("/api/expense/claims/" + open + "/post"), null, 409))).isEqualTo("NOT_PAID");
        // A locked period refuses and leaves the claim unposted so it can be tried again after the lock moves.
        owner(put(ACC + "/settings/lock-date"), "{\"lockDate\":\"" + today + "\"}", 200);
        JsonNode r = admin(post("/api/expense/claims/" + id + "/post"), null, 409);
        assertThat(r.get("code").asText()).as(r.toString()).isNotBlank();
        assertThat(admin(get("/api/expense/claims/" + id), null, 200).get("entryId")).isNull();
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).isZero();
        owner(put(ACC + "/settings/lock-date"), "{\"lockDate\":null}", 200);
        admin(post("/api/expense/claims/" + id + "/post"), null, 200);
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).isEqualTo(1);
    }

    @Test void aClaimInAnotherCurrencyIsRefusedNotConverted() throws Exception {
        policy(true);
        owner(put("/api/expense/policy"), "{\"currency\":\"USD\"}", 200);
        String id = paidClaim();
        assertThat(code(admin(post("/api/expense/claims/" + id + "/post"), null, 409))).isEqualTo("CURRENCY_MISMATCH");
    }

    @Test void aPostedClaimCanBeTakenOutOfTheBooksWithAReasonAndPostedAgainAsANewEntry() throws Exception {
        policy(true);
        String id = paidClaim();
        assertThat(admin(post("/api/expense/claims/" + id + "/unpost"), "{\"reason\":\"x\"}", 409).toString()).contains("NOT_POSTED");
        String first = admin(post("/api/expense/claims/" + id + "/post"), null, 200).get("entryId").asText();
        assertThat(admin(post("/api/expense/claims/" + id + "/unpost"), "{}", 400).toString()).contains("MISSING_REASON");
        JsonNode un = admin(post("/api/expense/claims/" + id + "/unpost"), "{\"reason\":\"Wrong category\"}", 200);
        assertThat(un.has("entryId") && !un.get("entryId").isNull()).isFalse();
        assertThat(bal("5300")).isEqualByComparingTo("0.00"); assertThat(bal("1120")).isEqualByComparingTo("0.00");
        String second = admin(post("/api/expense/claims/" + id + "/post"), null, 200).get("entryId").asText();
        assertThat(second).isNotEqualTo(first);
        assertThat(bal("5300")).isEqualByComparingTo("349.50");
        assertThat(mongoTemplate.count(new Query(), "acc_journal_entries")).as("original, mirror, new").isEqualTo(3);
    }

    @Test void whatIsOwedToEachPersonOnApprovedClaimsIsListedForManagersOnly() throws Exception {
        policy(true);
        String id = member(post("/api/expense/claims"), "{\"title\":\"Visit\"}", 201).get("id").asText();
        member(post("/api/expense/claims/" + id + "/lines"), "{\"date\":\"" + today + "\",\"amount\":\"80.00\",\"categoryCode\":\"TRAVEL\",\"merchant\":\"Rail\"}", 200);
        member(post("/api/expense/claims/" + id + "/submit"), null, 200);
        admin(post("/api/expense/claims/" + id + "/approve"), "{}", 200);
        JsonNode rows = admin(get("/api/expense/employee-payables"), null, 200);
        assertThat(rows).hasSize(1); assertThat(rows.get(0).get("payable").decimalValue()).isEqualByComparingTo("80.00");
        member(get("/api/expense/employee-payables"), null, 403);
    }
}
