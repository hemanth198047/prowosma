package com.prowosma.backend.aigov;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.integration.LlmClient;
import com.prowosma.backend.integration.LlmException;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** AI-010: masking, the monthly token cap, usage records (counts only), admin-entered prices, ratings and tenant isolation. */
class AiGovernanceApiTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;
    @Autowired AiGovernance gov;
    static final String G = "/api/ai-governance";

    @BeforeEach void clean() { for (String c : new String[]{"ai_usage", "ai_limits", "ai_feedback"}) mongoTemplate.remove(new Query(), c); }

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(raw(r)); }
    int st(MvcResult r) { return r.getResponse().getStatus(); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        assertThat(st(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    static LlmClient.Result result(int in, int out) { return new LlmClient.Result("ok", in, out, "test-provider", "test-model", false); }

    @Test void maskingRemovesEmailsPhonesCardsAndIdNumbersAndLeavesOrdinaryTextAlone() {
        String masked = AiGovernance.redact("Mail ann@corp.test or call +91 98765 43210, card 4111 1111 1111 1111, PAN ABCDE1234F, Aadhaar 1234 5678 9012.");
        assertThat(masked).doesNotContain("ann@corp.test").doesNotContain("98765").doesNotContain("4111").doesNotContain("ABCDE1234F").doesNotContain("5678 9012");
        assertThat(AiGovernance.redact("Summarise the Q3 plan in 5 bullet points")).isEqualTo("Summarise the Q3 plan in 5 bullet points");
        assertThat(AiGovernance.redact(null)).isNull();
    }

    @Test void theCapRefusesCallsOnceUsedUpAndRedactionAppliesOnlyWhenSwitchedOn() throws Exception {
        String org = workspaceId;
        assertThat(gov.prepare(org, "ann@corp.test")).as("no limits set: text untouched").isEqualTo("ann@corp.test");
        owner(put(G + "/limits"), "{\"redact\":true}", 200);
        assertThat(gov.prepare(org, "ann@corp.test")).isEqualTo("[email]");
        owner(put(G + "/limits"), "{\"monthlyTokenCap\":1000}", 200);
        gov.record(org, "summary", result(400, 300));
        assertThat(gov.prepare(org, "still fine")).isEqualTo("still fine");
        gov.record(org, "summary", result(200, 200));
        assertThatThrownBy(() -> gov.prepare(org, "over")).isInstanceOf(LlmException.class).extracting(e -> ((LlmException) e).getKind()).isEqualTo(LlmException.Kind.RATE_LIMITED);
        assertThat(owner(get(G + "/limits"), null, 200).get("usedThisMonth").asLong()).isEqualTo(1100);
        // another workspace is not held to this workspace's cap
        assertThat(gov.prepare(otherWorkspaceId, "fine")).isEqualTo("fine");
        // raising the cap lets calls through again
        owner(put(G + "/limits"), "{\"monthlyTokenCap\":0}", 200);
        assertThat(gov.prepare(org, "again")).isEqualTo("again");
    }

    @Test void usageIsCountedByFeatureAndModelCostComesOnlyFromPricesAnAdminTypedIn() throws Exception {
        gov.record(workspaceId, "summary", result(1_000_000, 500_000));
        gov.record(workspaceId, "reply", result(1_000_000, 0));
        gov.recordFailure(workspaceId, "summary", "RATE_LIMITED");
        gov.record(otherWorkspaceId, "summary", result(5, 5));
        JsonNode u = owner(get(G + "/usage"), null, 200);
        assertThat(u.get("calls").asInt()).isEqualTo(3); assertThat(u.get("failedCalls").asInt()).isEqualTo(1);
        assertThat(u.get("inputTokens").asLong()).isEqualTo(2_000_000); assertThat(u.get("outputTokens").asLong()).isEqualTo(500_000);
        assertThat(u.has("estimatedCost")).as("no prices entered").isFalse();
        owner(put(G + "/limits"), "{\"priceInPerMillion\":\"2.00\",\"priceOutPerMillion\":\"10.00\",\"currency\":\"usd\"}", 200);
        JsonNode priced = owner(get(G + "/usage"), null, 200);
        assertThat(priced.get("estimatedCost").decimalValue()).as("2M in at 2 plus 0.5M out at 10").isEqualByComparingTo("9.00");
        assertThat(priced.get("currency").asText()).isEqualTo("USD");
        assertThat(priced.get("byFeature")).hasSize(2);
        assertThat(mongoTemplate.getCollection("ai_usage").find().first().keySet()).as("counts only, never the text").doesNotContain("prompt", "text", "response");
    }

    @Test void limitsAreValidatedManagerOnlyAndFeedbackIsRatedSummarisedAndCapped() throws Exception {
        for (String bad : new String[]{"{\"monthlyTokenCap\":-1}", "{\"monthlyTokenCap\":\"lots\"}", "{\"retentionDays\":5}", "{\"priceInPerMillion\":\"-1\"}", "{\"currency\":\"dollars\"}"})
            assertThat(st(call(put(G + "/limits"), ownerToken(), workspaceId, bad))).as(bad).isEqualTo(400);
        assertThat(st(call(put(G + "/limits"), memberToken(), workspaceId, "{\"redact\":true}"))).isIn(403, 404);
        assertThat(st(call(get(G + "/usage"), memberToken(), workspaceId, null))).isIn(403, 404);
        assertThat(st(call(post(G + "/feedback"), memberToken(), workspaceId, "{\"rating\":\"MEH\"}"))).isEqualTo(400);
        assertThat(st(call(post(G + "/feedback"), memberToken(), workspaceId, "{\"rating\":\"UP\",\"feature\":\"summary\"}"))).isEqualTo(201);
        assertThat(st(call(post(G + "/feedback"), memberToken(), workspaceId, "{\"rating\":\"DOWN\",\"feature\":\"summary\",\"comment\":\"Wrong figures\"}"))).isEqualTo(201);
        JsonNode s = owner(get(G + "/feedback"), null, 200);
        assertThat(s.get("byFeature").get(0).get("up").asInt()).isEqualTo(1); assertThat(s.get("byFeature").get(0).get("down").asInt()).isEqualTo(1);
        assertThat(s.get("recentComplaints").get(0).get("comment").asText()).isEqualTo("Wrong figures");
        assertThat(json(call(get(G + "/feedback"), otherOwnerToken(), otherWorkspaceId, null)).get("byFeature")).isEmpty();
    }

    void signedInAs(String email) {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(email, "n/a", java.util.List.of()));
    }
    @org.junit.jupiter.api.AfterEach void signOut() { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }

    @Test void aPerPersonLimitStopsOnePersonWithoutStoppingTheRestOfTheWorkspace() throws Exception {
        String ws = workspaceId;
        assertThat(owner(put(G + "/limits"), "{\"perUserMonthlyTokenCap\":500}", 200).get("perUserMonthlyTokenCap").asLong()).isEqualTo(500);
        signedInAs("Ann@Corp.test");
        assertThat(gov.prepare(ws, "first")).isEqualTo("first");
        gov.record(ws, "summary", result(200, 100));
        assertThat(gov.prepare(ws, "second")).as("300 of 500 used").isEqualTo("second");
        gov.record(ws, "summary", result(200, 100));
        assertThatThrownBy(() -> gov.prepare(ws, "third")).isInstanceOf(LlmException.class).hasMessageContaining("your own monthly AI allowance");
        // someone else in the same workspace is unaffected, and so is background work with nobody signed in
        signedInAs("bob@corp.test");
        assertThat(gov.prepare(ws, "bob is fine")).isEqualTo("bob is fine");
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        assertThat(gov.prepare(ws, "background")).isEqualTo("background");
        // the usage rows carry who made the call, and it is lower-case
        assertThat(mongoTemplate.find(new Query(org.springframework.data.mongodb.core.query.Criteria.where("userEmail").is("ann@corp.test")), org.bson.Document.class, "ai_usage")).hasSize(2);
        // another workspace is never counted against this person
        signedInAs("ann@corp.test");
        assertThat(gov.prepare(otherWorkspaceId, "other workspace")).isEqualTo("other workspace");
        // bad values are refused; zero switches the limit off again
        assertThat(st(call(put(G + "/limits"), ownerToken(), workspaceId, "{\"perUserMonthlyTokenCap\":-1}"))).isEqualTo(400);
        assertThat(st(call(put(G + "/limits"), ownerToken(), workspaceId, "{\"perUserMonthlyTokenCap\":\"lots\"}"))).isEqualTo(400);
        assertThat(st(call(put(G + "/limits"), memberToken(), workspaceId, "{\"perUserMonthlyTokenCap\":1}"))).as("managers only").isIn(403, 404);
        owner(put(G + "/limits"), "{\"perUserMonthlyTokenCap\":0}", 200);
        assertThat(gov.prepare(ws, "off again")).isEqualTo("off again");
    }
}
