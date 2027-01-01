package com.prowosma.backend.crm.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.crm.app.MailGateway;
import com.prowosma.backend.crm.app.TestSignatureProvider;
import com.prowosma.backend.crm.model.CrmDeal;
import com.prowosma.backend.crm.model.CrmQuote;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** CTR-010 / CRM-009: contract PDF, e-mailed signing reminders and the TEST signature provider. In-memory Mongo and a mocked mailbox: nothing is sent. */
class CrmSigningExtrasIT extends ProwosmaTestBase {
    @Autowired ObjectMapper json;
    @Autowired TestSignatureProvider testProvider;
    @MockitoBean MailGateway mail;
    static final String D = "/api/crm/contract-docs";

    @BeforeEach void clean() {
        for (String c : new String[]{"crm_contract_docs", "crm_counters", "crm_audit", "crm_quotes", "crm_deals"}) mongoTemplate.dropCollection(c);
        reset(mail); when(mail.send(any(), any(), any(), any())).thenReturn(true);
    }
    MvcResult as(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder r, String body) throws Exception {
        r.header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId);
        if (body != null) r.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(r).andReturn();
    }
    JsonNode j(MvcResult r) throws Exception { return json.readTree(r.getResponse().getContentAsString()); }
    String create() throws Exception { return j(as(post(D), "{\"title\":\"Services agreement\",\"body\":\"The supplier delivers the work. Payment within 30 days.\"}")).get("id").asText(); }
    static final String SIGNERS = "\"signers\":[{\"name\":\"Asha Rao\",\"email\":\"asha@c.test\"},{\"name\":\"Ben Cole\",\"email\":\"ben@c.test\"}]";

    @Test void theContractDownloadsAsAPdfThatStatesItsAssurance() throws Exception {
        String id = create();
        MvcResult r = as(get(D + "/" + id + "/pdf"), null);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(r.getResponse().getContentType()).isEqualTo("application/pdf");
        byte[] b = r.getResponse().getContentAsByteArray();
        assertThat(new String(b, 0, 5, java.nio.charset.StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
        try (var doc = org.apache.pdfbox.Loader.loadPDF(b)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
            assertThat(text).contains("Services agreement").contains("Payment within 30 days").contains("not a certificate-backed signature");
        }
    }

    @Test void remindersGoToTheSignerWhoseTurnItIs_andAreThrottled() throws Exception {
        String id = create();
        assertThat(as(post(D + "/" + id + "/remind-email"), "{}").getResponse().getStatus()).as("not out for signature yet").isEqualTo(409);
        as(post(D + "/" + id + "/send"), "{\"mode\":\"SEQUENTIAL\"," + SIGNERS + "}");
        JsonNode out = j(as(post(D + "/" + id + "/remind-email"), "{}"));
        assertThat(out.get("emailed")).hasSize(1);
        assertThat(out.get("emailed").get(0).asText()).isEqualTo("asha@c.test");
        verify(mail).send(eq("asha@c.test"), any(), contains("Services agreement"), contains("/contract-sign/"));
        verify(mail, never()).send(eq("ben@c.test"), any(), any(), any());
        assertThat(as(post(D + "/" + id + "/remind-email"), "{}").getResponse().getStatus()).as("too soon").isEqualTo(409);
    }

    @Test void aRefusedMailIsReportedNotHidden() throws Exception {
        when(mail.send(any(), any(), any(), any())).thenReturn(false);
        String id = create();
        as(post(D + "/" + id + "/send"), "{\"mode\":\"PARALLEL\"," + SIGNERS + "}");
        JsonNode out = j(as(post(D + "/" + id + "/remind-email"), "{}"));
        assertThat(out.get("emailed")).isEmpty();
        assertThat(out.get("notSent")).hasSize(2);
    }

    @Test void theProviderPathRecordsAReferenceAndCompletesOnlyWhenTheProviderSaysSo() throws Exception {
        String id = create();
        assertThat(as(post(D + "/" + id + "/send-provider"), "{\"provider\":\"DOCUSIGN\"," + SIGNERS + "}").getResponse().getStatus()).as("unknown provider").isEqualTo(400);
        JsonNode sent = j(as(post(D + "/" + id + "/send-provider"), "{\"provider\":\"TEST\"," + SIGNERS + "}"));
        String ref = sent.get("reference").asText();
        assertThat(sent.get("assurance").asText()).isEqualTo("PROVIDER_TEST");
        assertThat(j(as(get(D + "/" + id), null)).get("status").asText()).isEqualTo("OUT_FOR_SIGNATURE");
        assertThat(j(as(post(D + "/" + id + "/provider-sync"), "{}")).get("status").asText()).as("still waiting").isEqualTo("OUT_FOR_SIGNATURE");
        assertThat(as(post(D + "/" + id + "/remind-email"), "{}").getResponse().getStatus()).as("no links on the provider path").isEqualTo(409);
        testProvider.simulate(ref, "COMPLETED");
        JsonNode done = j(as(post(D + "/" + id + "/provider-sync"), "{}"));
        assertThat(done.get("status").asText()).isEqualTo("SIGNED");
        assertThat(done.get("signers").get(0).get("status").asText()).isEqualTo("SIGNED");
        assertThat(as(post(D + "/" + id + "/provider-sync"), "{}").getResponse().getStatus()).isEqualTo(409);
    }

    @Test void providersAreListedAndNoneIsLive() throws Exception {
        JsonNode l = j(as(get("/api/crm/signature-providers"), null));
        assertThat(l).hasSize(2);
        for (JsonNode p : l) assertThat(p.get("live").asBoolean()).isFalse();
    }

    private void sentQuote() {
        CrmDeal d = new CrmDeal(); d.setId("d1"); d.setOrganizationId(workspaceId); d.setName("Big deal"); d.setStatus("OPEN"); d.setCurrency("INR"); d.setAmount(new BigDecimal("1")); d.setStageId("s"); d.setPipelineId("p"); d.setCreatedAt(Instant.now());
        mongoTemplate.save(d);
        CrmQuote q = new CrmQuote(); q.setId("q1"); q.setOrganizationId(workspaceId); q.setNumber("Q-1"); q.setDealId("d1"); q.setStatus("SENT"); q.setCurrency("INR");
        q.setTotal(new BigDecimal("118")); q.setSubtotal(new BigDecimal("100")); q.setTaxTotal(new BigDecimal("18")); q.setValidUntil(LocalDate.now().plusDays(30)); q.setCreatedAt(Instant.now());
        CrmQuote.Line l = new CrmQuote.Line(); l.setDescription("Licence"); l.setQuantity(BigDecimal.ONE); l.setUnitPrice(new BigDecimal("100")); l.setNetAmount(new BigDecimal("100")); q.getLines().add(l);
        mongoTemplate.save(q);
    }

    @Test void aQuoteIsAcceptedOnlyWhenTheProviderCompletesAnUnchangedQuote() throws Exception {
        sentQuote();
        String body = "{\"provider\":\"TEST\",\"name\":\"Priya Rao\",\"email\":\"priya@c.test\"}";
        assertThat(as(post("/api/crm/quotes/q1/provider-sync"), "{}").getResponse().getStatus()).as("nothing requested").isEqualTo(409);
        String ref = j(as(post("/api/crm/quotes/q1/provider-signature"), body)).get("reference").asText();
        as(post("/api/crm/quotes/q1/provider-sync"), "{}");
        assertThat(mongoTemplate.findOne(Query.query(Criteria.where("_id").is("q1")), CrmQuote.class).getStatus()).isEqualTo("SENT");
        // the quote changes after the request: a completed signature must not accept it
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is("q1")), new org.springframework.data.mongodb.core.query.Update().set("total", new BigDecimal("999")), CrmQuote.class);
        testProvider.simulate(ref, "COMPLETED");
        assertThat(as(post("/api/crm/quotes/q1/provider-sync"), "{}").getResponse().getStatus()).isEqualTo(409);
        assertThat(mongoTemplate.findOne(Query.query(Criteria.where("_id").is("q1")), CrmQuote.class).getStatus()).isEqualTo("SENT");
        // a fresh request on the changed quote completes
        String ref2 = j(as(post("/api/crm/quotes/q1/provider-signature"), body)).get("reference").asText();
        testProvider.simulate(ref2, "COMPLETED");
        assertThat(as(post("/api/crm/quotes/q1/provider-sync"), "{}").getResponse().getStatus()).isEqualTo(200);
        assertThat(mongoTemplate.findOne(Query.query(Criteria.where("_id").is("q1")), CrmQuote.class).getStatus()).isEqualTo("ACCEPTED");
    }
}
