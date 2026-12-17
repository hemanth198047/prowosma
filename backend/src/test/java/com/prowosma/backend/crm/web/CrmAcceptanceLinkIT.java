package com.prowosma.backend.crm.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.crm.model.CrmDeal;
import com.prowosma.backend.crm.model.CrmQuote;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * The customer acceptance link through the real servlet filter chain (JWT, workspace, role and plan filters, rate limit) with an in-memory
 * MongoDB-compatible server. Proves the public path really is reachable without a sign-in and that nothing else became public.
 */
class CrmAcceptanceLinkIT extends ProwosmaTestBase {
    @Autowired ObjectMapper json;

    @org.junit.jupiter.api.BeforeEach void cleanCrm() {
        for (String c : new String[]{"crm_deals", "crm_quotes", "crm_signature_requests", "crm_audit", "crm_counters"}) mongoTemplate.dropCollection(c);
    }

    private String sentQuote() {
        CrmDeal d = new CrmDeal(); d.setId("d1"); d.setOrganizationId(workspaceId); d.setName("Big deal"); d.setStatus("OPEN"); d.setCurrency("INR"); d.setAmount(new BigDecimal("1")); d.setStageId("s"); d.setPipelineId("p"); d.setCreatedAt(Instant.now());
        mongoTemplate.save(d);
        CrmQuote q = new CrmQuote(); q.setId("q1"); q.setOrganizationId(workspaceId); q.setNumber("Q-1"); q.setDealId("d1"); q.setStatus("SENT"); q.setCurrency("INR");
        q.setTotal(new BigDecimal("118")); q.setSubtotal(new BigDecimal("100")); q.setTaxTotal(new BigDecimal("18")); q.setValidUntil(LocalDate.now().plusDays(30)); q.setCreatedAt(Instant.now());
        CrmQuote.Line l = new CrmQuote.Line(); l.setDescription("Licence"); l.setQuantity(BigDecimal.ONE); l.setUnitPrice(new BigDecimal("100")); l.setNetAmount(new BigDecimal("100")); q.getLines().add(l);
        mongoTemplate.save(q);
        return "q1";
    }
    private String makeLink(String quoteId) throws Exception {
        String body = mvc.perform(post("/api/crm/quotes/" + quoteId + "/acceptance-link").header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode n = json.readTree(body);
        return n.get("token").asText();
    }

    @Test void theCustomerCanViewAndAcceptWithoutSigningIn() throws Exception {
        String token = makeLink(sentQuote());
        mvc.perform(get("/api/public/crm/sign/" + token)).andExpect(status().isOk()).andExpect(jsonPath("$.number").value("Q-1")).andExpect(jsonPath("$.total").value(118))
                .andExpect(jsonPath("$.id").doesNotExist()).andExpect(jsonPath("$.ownerEmail").doesNotExist());
        mvc.perform(post("/api/public/crm/sign/" + token + "/accept").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Priya Rao\",\"agree\":true}")).andExpect(status().isOk()).andExpect(jsonPath("$.accepted").value(true));
        CrmQuote after = mongoTemplate.findOne(Query.query(Criteria.where("_id").is("q1")), CrmQuote.class);
        assertThat(after.getStatus()).isEqualTo("ACCEPTED");
        mvc.perform(post("/api/public/crm/sign/" + token + "/accept").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Priya Rao\",\"agree\":true}")).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("ALREADY_DECIDED"));
        mvc.perform(get("/api/public/crm/sign/" + token)).andExpect(status().isGone());
    }

    @Test void aWrongTokenIsNotFoundAndNeverReveals() throws Exception {
        sentQuote();
        mvc.perform(get("/api/public/crm/sign/" + "a".repeat(64))).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("LINK_INVALID"));
        mvc.perform(get("/api/public/crm/sign/nope")).andExpect(status().isNotFound());
    }

    @Test void decliningNeedsAReasonAndIsRecorded() throws Exception {
        String token = makeLink(sentQuote());
        mvc.perform(post("/api/public/crm/sign/" + token + "/decline").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"P\",\"reason\":\" \"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/public/crm/sign/" + token + "/decline").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"P\",\"reason\":\"Too dear\"}")).andExpect(status().isOk());
        assertThat(mongoTemplate.findOne(Query.query(Criteria.where("_id").is("q1")), CrmQuote.class).getStatus()).isEqualTo("DECLINED");
    }

    @Test void aChangedQuoteInvalidatesTheLink() throws Exception {
        String token = makeLink(sentQuote());
        CrmQuote q = mongoTemplate.findOne(Query.query(Criteria.where("_id").is("q1")), CrmQuote.class); q.setTotal(new BigDecimal("999")); mongoTemplate.save(q);
        mvc.perform(get("/api/public/crm/sign/" + token)).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("QUOTE_CHANGED"));
    }

    @Test void aNewLinkCancelsTheOldOne() throws Exception {
        String quote = sentQuote();
        String first = makeLink(quote), second = makeLink(quote);
        mvc.perform(get("/api/public/crm/sign/" + first)).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("LINK_CANCELLED"));
        mvc.perform(get("/api/public/crm/sign/" + second)).andExpect(status().isOk());
    }

    @Test void onlyTheSignPathIsPublic() throws Exception {
        sentQuote();
        mvc.perform(get("/api/crm/quotes/q1")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/crm/quotes/q1/acceptance-link").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/crm/calendar.ics")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/public/crm/other")).andExpect(status().is4xxClientError());
    }

    @Test void aSignedInMemberOfAnotherRoleCannotMakeALinkTheyAreNotAllowedTo() throws Exception {
        sentQuote();
        // a plain workspace member is a sales rep: may update quotes they can see, but a stranger without a workspace record may not
        mvc.perform(post("/api/crm/quotes/q1/acceptance-link").header("X-Workspace-Id", workspaceId).header("Authorization", authHeader(jwtUtil.generateToken("stranger@test.com"))).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().is4xxClientError());
    }
}
