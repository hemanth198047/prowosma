package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** FLW-010: steps of a business process proven by records in the recruitment, payroll, performance, service desk and quote/contract modules. */
class FlowLinksApiTest extends OpsApiTestBase {
    static final String F = "/api/flows";
    static final String[] COLLECTIONS = {"rec_requisitions", "rec_jobs", "rec_applications", "rec_interviews", "rec_offers", "hr_employees", "pay_slips", "hr_reviews", "hr_promotions", "pay_settlements", "crm_tickets", "crm_quotes", "crm_contracts"};

    @BeforeEach void clean() {
        for (var n : mongoTemplate.getDb().listCollectionNames()) if (n.startsWith("fl_")) mongoTemplate.remove(new Query(), n);
        for (String n : COLLECTIONS) mongoTemplate.remove(new Query(), n);
    }
    private void rec(String coll, String org, String id, Document extra) { Document d = new Document("_id", id).append("organizationId", org); d.putAll(extra); mongoTemplate.insert(d, coll); }
    private JsonNode start(String type, String anchor) throws Exception { return owner(post(F + "/instances"), "{\"type\":\"" + type + "\",\"anchor\":\"" + anchor + "\"}", 201); }
    private static String names(JsonNode steps) { StringBuilder b = new StringBuilder(); steps.forEach(s -> b.append(s.asText()).append('|')); return b.toString(); }

    private void hiringRecords() {
        rec("rec_requisitions", workspaceId, "rq1", new Document("title", "Engineer").append("status", "APPROVED"));
        rec("rec_jobs", workspaceId, "j1", new Document("requisitionId", "rq1").append("title", "Engineer").append("status", "OPEN"));
        rec("rec_applications", workspaceId, "ap1", new Document("jobId", "j1").append("stage", "HIRED"));
        rec("rec_interviews", workspaceId, "iv1", new Document("applicationId", "ap1").append("round", "Technical").append("status", "SCHEDULED"));
        rec("rec_offers", workspaceId, "of1", new Document("applicationId", "ap1").append("status", "CONVERTED").append("employeeId", "e1"));
        rec("hr_employees", workspaceId, "e1", new Document("status", "ACTIVE"));
    }

    @Test void aHiringProcessIsTickedFromTheRecruitmentRecordsAndStopsAtTheFirstStepDoneByHand() throws Exception {
        hiringRecords();
        String id = start("HIRE_TO_RETIRE", "Engineer hire").get("id").asText();
        assertThat(owner(get(F + "/definitions"), null, 200).toString()).contains("\"checked\":true");
        assertThat(owner(get(F + "/instances/" + id + "/checks"), null, 200).get("checks").get(0).get("result").asText()).isEqualTo("NEEDS_REF");
        assertThat(owner(put(F + "/instances/" + id + "/refs"), "{\"requisitionId\":\"nope\"}", 400).get("code").asText()).isEqualTo("BAD_LINK");
        assertThat(owner(put(F + "/instances/" + id + "/refs"), "{}", 400).get("code").asText()).isEqualTo("NOTHING_TO_LINK");
        owner(put(F + "/instances/" + id + "/refs"), "{\"requisitionId\":\"rq1\",\"applicationId\":\"ap1\",\"employeeId\":\"e1\"}", 200);
        JsonNode r = owner(post(F + "/instances/" + id + "/sync"), null, 200);
        assertThat(names(r.get("ticked"))).isEqualTo("Hiring request|Job posting|Candidate|Interview|Offer|Employee onboarding|");
        assertThat(r.get("stoppedAt").asText()).isEqualTo("Asset assignment");
        assertThat(r.get("reason").asText()).contains("person");
        JsonNode st = owner(get(F + "/instances/" + id), null, 200).get("stages");
        assertThat(st.get(3).get("evidence").asText()).contains("Technical");
        assertThat(st.get(5).get("evidenceRef").asText()).isEqualTo("e1");
        assertThat(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked")).as("a second sync ticks nothing more").isEmpty();
        assertThat(owner(put(F + "/instances/" + id + "/refs"), "{\"employeeId\":\"\"}", 409).get("code").asText()).as("the record a step relied on can't be swapped").isEqualTo("REF_IN_USE");
    }

    @Test void aCheckedStepIsRefusedWithoutItsRecordAndOnlyAManagerCanOverrideWithAReason() throws Exception {
        hiringRecords();
        String id = start("HIRE_TO_RETIRE", "Override").get("id").asText();
        owner(put(F + "/instances/" + id + "/refs"), "{\"requisitionId\":\"rq1\",\"applicationId\":\"ap1\",\"employeeId\":\"e1\"}", 200);
        owner(post(F + "/instances/" + id + "/sync"), null, 200);
        for (int i = 6; i <= 8; i++) owner(post(F + "/instances/" + id + "/steps/" + i), "{}", 200);   // asset assignment, training, attendance: by hand
        assertThat(owner(post(F + "/instances/" + id + "/steps/9"), "{}", 409).get("code").asText()).isEqualTo("EVIDENCE_MISSING");
        member(post(F + "/instances/" + id + "/steps/9"), "{\"override\":true,\"note\":\"Run happens outside\"}", 403);
        assertThat(owner(post(F + "/instances/" + id + "/steps/9"), "{\"override\":true,\"note\":\"no\"}", 400).get("code").asText()).isEqualTo("REASON_REQUIRED");
        JsonNode done = owner(post(F + "/instances/" + id + "/steps/9"), "{\"override\":true,\"note\":\"Paid by the outsourced bureau\"}", 200);
        assertThat(done.get("stages").get(9).get("overridden").asBoolean()).isTrue();
        assertThat(done.get("stages").get(9).get("evidence").asText()).contains("Ticked without its record");
        // the record turns up later: the next checked step (performance) needs its own proof, and a skip with a reason is still allowed
        assertThat(owner(post(F + "/instances/" + id + "/steps/10"), "{}", 409).get("code").asText()).isEqualTo("EVIDENCE_MISSING");
        rec("pay_slips", workspaceId, "ps1", new Document("employeeId", "e1").append("month", "2026-11"));
        rec("hr_reviews", workspaceId, "rv1", new Document("employeeId", "e1").append("status", "DRAFT"));
        assertThat(owner(post(F + "/instances/" + id + "/steps/10"), "{}", 409).get("message").asText()).as("a draft review is not enough").contains("No calibrated review");
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is("rv1")), new org.springframework.data.mongodb.core.query.Update().set("status", "SHARED"), "hr_reviews");
        assertThat(owner(post(F + "/instances/" + id + "/steps/10"), "{}", 200).get("stages").get(10).get("evidence").asText()).contains("shared");
    }

    @Test void aSupportProcessFollowsTheTicketAndMixedUpRecordsAreRefused() throws Exception {
        rec("crm_tickets", workspaceId, "t1", new Document("number", "TK-1").append("status", "OPEN").append("comments", List.of(new Document("internal", true).append("body", "note"))));
        rec("crm_tickets", otherWorkspaceId, "tx", new Document("number", "TK-9").append("status", "OPEN"));
        String id = start("SUPPORT_TO_RESOLUTION", "Billing complaint").get("id").asText();
        assertThat(owner(put(F + "/instances/" + id + "/refs"), "{\"ticketId\":\"tx\"}", 400).get("code").asText()).as("another workspace's ticket").isEqualTo("BAD_LINK");
        owner(put(F + "/instances/" + id + "/refs"), "{\"ticketId\":\"t1\"}", 200);
        owner(post(F + "/instances/" + id + "/steps/0"), "{}", 200);                       // Customer issue: by hand
        JsonNode r = owner(post(F + "/instances/" + id + "/sync"), null, 200);
        assertThat(names(r.get("ticked"))).isEqualTo("Ticket|");
        assertThat(r.get("reason").asText()).contains("no category");
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is("t1")), new org.springframework.data.mongodb.core.query.Update().set("category", "Billing").set("ownerEmail", "agent@test.com"), "crm_tickets");
        assertThat(names(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked"))).isEqualTo("Classification|Assignment|");
        // an internal note is not a reply to the customer
        JsonNode checks = owner(get(F + "/instances/" + id + "/checks"), null, 200).get("checks");
        boolean sawCommunication = false;
        for (JsonNode c : checks) if (c.get("name").asText().equals("Customer communication")) { sawCommunication = true; assertThat(c.get("result").asText()).isEqualTo("NOT_FOUND"); }
        assertThat(sawCommunication).isTrue();
    }

    @Test void aMemberWithoutAccessToTheModuleCannotLinkOrLearnAnything() throws Exception {
        hiringRecords();
        String id = member(post(F + "/instances"), "{\"type\":\"HIRE_TO_RETIRE\",\"anchor\":\"Member started\"}", 201).get("id").asText();
        member(put(F + "/instances/" + id + "/refs"), "{\"employeeId\":\"e1\"}", 403);
        assertThat(owner(get(F + "/instances/" + id + "/checks"), null, 200).get("refs").size()).isZero();
        owner(put(F + "/instances/" + id + "/refs"), "{\"applicationId\":\"ap1\"}", 200);
        JsonNode memberView = member(get(F + "/instances/" + id + "/checks"), null, 200);
        for (JsonNode c : memberView.get("checks")) if (c.get("name").asText().equals("Candidate")) assertThat(c.get("result").asText()).isEqualTo("NO_ACCESS");
        assertThat(member(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked")).isEmpty();
        as(otherOwnerToken(), otherWorkspaceId, put(F + "/instances/" + id + "/refs"), "{\"applicationId\":\"ap1\"}", 404);
    }

    @Test void aQuoteAndItsContractMustBelongTogether() throws Exception {
        rec("crm_quotes", workspaceId, "q1", new Document("number", "Q-1").append("status", "ACCEPTED"));
        rec("crm_quotes", workspaceId, "q2", new Document("number", "Q-2").append("status", "SENT"));
        rec("crm_contracts", workspaceId, "c1", new Document("number", "C-1").append("status", "ACTIVE").append("quoteId", "q1"));
        String id = start("LEAD_TO_CASH", "Acme").get("id").asText();
        assertThat(owner(put(F + "/instances/" + id + "/refs"), "{\"quoteId\":\"q2\",\"contractId\":\"c1\"}", 400).get("code").asText()).isEqualTo("BAD_LINK");
        owner(put(F + "/instances/" + id + "/refs"), "{\"quoteId\":\"q1\",\"contractId\":\"c1\"}", 200);
        for (int i = 0; i < 4; i++) owner(post(F + "/instances/" + id + "/steps/" + i), "{}", 200);   // lead to quotation by hand
        assertThat(names(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked"))).isEqualTo("Customer acceptance|Contract|");
    }
}
