package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import com.prowosma.backend.crm.model.*;
import com.prowosma.backend.hr.model.*;
import com.prowosma.backend.hr.payroll.*;
import com.prowosma.backend.hr.perf.PerfModels;
import com.prowosma.backend.hr.recruit.*;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** FLW-010: steps of a business process proven by records in the recruitment, payroll, performance, service desk and quote/contract modules. */
class FlowLinksApiTest extends OpsApiTestBase {
    static final String F = "/api/flows";
    static final String[] COLLECTIONS = {"rec_requisitions", "rec_jobs", "rec_applications", "rec_interviews", "rec_offers", "hr_employees", "pay_slips", "hr_reviews", "hr_promotions", "pay_settlements", "crm_tickets", "crm_quotes", "crm_contracts", "prc_orders", "exp_claims", "prc_receipts", "prc_payments", "cm_orders", "fs_deliveries"};

    @BeforeEach void clean() {
        for (var n : mongoTemplate.getDb().listCollectionNames()) if (n.startsWith("fl_")) mongoTemplate.remove(new Query(), n);
        for (String n : COLLECTIONS) mongoTemplate.remove(new Query(), n);
    }
    /** Records are saved through the real entities with no id set, so they get database-generated ids exactly as in production. */
    private <T> T save(T entity) { return mongoTemplate.save(entity); }
    private JsonNode start(String type, String anchor) throws Exception { return owner(post(F + "/instances"), "{\"type\":\"" + type + "\",\"anchor\":\"" + anchor + "\"}", 201); }
    private static String names(JsonNode steps) { StringBuilder b = new StringBuilder(); steps.forEach(s -> b.append(s.asText()).append('|')); return b.toString(); }

    String rq, jb, ap, iv, of, e1;
    private void hiringRecords() {
        RecRequisition r = new RecRequisition(); r.setOrganizationId(workspaceId); r.setTitle("Engineer"); r.setStatus("APPROVED"); rq = save(r).getId();
        RecJob j = new RecJob(); j.setOrganizationId(workspaceId); j.setRequisitionId(rq); j.setTitle("Engineer"); j.setStatus("OPEN"); jb = save(j).getId();
        RecCandidate cd = new RecCandidate(); cd.setOrganizationId(workspaceId); cd.setFirstName("Asha"); cd.setLastName("Rao"); String cid = save(cd).getId();
        RecApplication a = new RecApplication(); a.setOrganizationId(workspaceId); a.setCandidateId(cid); a.setJobId(jb); a.setStage("HIRED"); ap = save(a).getId();
        RecInterview i = new RecInterview(); i.setOrganizationId(workspaceId); i.setApplicationId(ap); i.setRound("Technical"); i.setStatus("SCHEDULED"); iv = save(i).getId();
        HrEmployee e = new HrEmployee(); e.setOrganizationId(workspaceId); e.setFirstName("Asha"); e.setLastName("Rao"); e.setWorkEmail("asha@test.com"); e.setEmployeeNumber("E-1"); e.setStatus("ACTIVE"); e1 = save(e).getId();
        RecOffer o = new RecOffer(); o.setOrganizationId(workspaceId); o.setApplicationId(ap); o.setStatus("CONVERTED"); o.setEmployeeId(e1); of = save(o).getId();
    }
    private String refsJson(String... kv) { StringBuilder b = new StringBuilder("{"); for (int i = 0; i < kv.length; i += 2) b.append(i > 0 ? "," : "").append('"').append(kv[i]).append("\":\"").append(kv[i + 1]).append('"'); return b.append('}').toString(); }

    @Test void aHiringProcessIsTickedFromTheRecruitmentRecordsAndStopsAtTheFirstStepDoneByHand() throws Exception {
        hiringRecords();
        String id = start("HIRE_TO_RETIRE", "Engineer hire").get("id").asText();
        assertThat(owner(get(F + "/definitions"), null, 200).toString()).contains("\"checked\":true");
        assertThat(owner(get(F + "/instances/" + id + "/checks"), null, 200).get("checks").get(0).get("result").asText()).isEqualTo("NEEDS_REF");
        assertThat(owner(put(F + "/instances/" + id + "/refs"), refsJson("requisitionId", "nope"), 400).get("code").asText()).isEqualTo("BAD_LINK");
        assertThat(owner(put(F + "/instances/" + id + "/refs"), "{}", 400).get("code").asText()).isEqualTo("NOTHING_TO_LINK");
        owner(put(F + "/instances/" + id + "/refs"), refsJson("requisitionId", rq, "applicationId", ap, "employeeId", e1), 200);
        JsonNode r = owner(post(F + "/instances/" + id + "/sync"), null, 200);
        assertThat(names(r.get("ticked"))).isEqualTo("Hiring request|Job posting|Candidate|Interview|Offer|Employee onboarding|");
        assertThat(r.get("stoppedAt").asText()).isEqualTo("Asset assignment");
        assertThat(r.get("reason").asText()).contains("person");
        JsonNode st = owner(get(F + "/instances/" + id), null, 200).get("stages");
        assertThat(st.get(3).get("evidence").asText()).contains("Technical");
        assertThat(st.get(5).get("evidenceRef").asText()).isEqualTo(e1);
        assertThat(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked")).as("a second sync ticks nothing more").isEmpty();
        assertThat(owner(put(F + "/instances/" + id + "/refs"), "{\"employeeId\":\"\"}", 409).get("code").asText()).as("the record a step relied on can't be swapped").isEqualTo("REF_IN_USE");
    }

    @Test void aCheckedStepIsRefusedWithoutItsRecordAndOnlyAManagerCanOverrideWithAReason() throws Exception {
        hiringRecords();
        String id = start("HIRE_TO_RETIRE", "Override").get("id").asText();
        owner(put(F + "/instances/" + id + "/refs"), refsJson("requisitionId", rq, "applicationId", ap, "employeeId", e1), 200);
        owner(post(F + "/instances/" + id + "/sync"), null, 200);
        for (int i = 6; i <= 8; i++) owner(post(F + "/instances/" + id + "/steps/" + i), "{}", 200);   // asset assignment, training, attendance: by hand
        assertThat(owner(post(F + "/instances/" + id + "/steps/9"), "{}", 409).get("code").asText()).isEqualTo("EVIDENCE_MISSING");
        // a payslip that belongs to a draft run proves nothing
        PayrollRun draft = new PayrollRun(); draft.setOrganizationId(workspaceId); draft.setStatus("DRAFT"); draft = save(draft);
        Payslip slip = new Payslip(); slip.setOrganizationId(workspaceId); slip.setEmployeeId(e1); slip.setRunId(draft.getId()); slip.setMonth("2026-11"); save(slip);
        assertThat(owner(post(F + "/instances/" + id + "/steps/9"), "{}", 409).get("message").asText()).contains("approved or posted");
        member(post(F + "/instances/" + id + "/steps/9"), "{\"override\":true,\"note\":\"Run happens outside\"}", 403);
        assertThat(owner(post(F + "/instances/" + id + "/steps/9"), "{\"override\":true,\"note\":\"no\"}", 400).get("code").asText()).isEqualTo("REASON_REQUIRED");
        JsonNode done = owner(post(F + "/instances/" + id + "/steps/9"), "{\"override\":true,\"note\":\"Paid by the outsourced bureau\"}", 200);
        assertThat(done.get("stages").get(9).get("overridden").asBoolean()).isTrue();
        assertThat(done.get("stages").get(9).get("evidence").asText()).contains("Ticked without its record");
        // performance: a draft review is not enough, a shared one is
        PerfModels.Review rv = new PerfModels.Review(); rv.setOrganizationId(workspaceId); rv.setEmployeeId(e1); rv.setStatus("PENDING"); rv = save(rv);
        assertThat(owner(post(F + "/instances/" + id + "/steps/10"), "{}", 409).get("message").asText()).contains("No calibrated review");
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(rv.getId())), new org.springframework.data.mongodb.core.query.Update().set("status", "SHARED"), PerfModels.Review.class);
        assertThat(owner(post(F + "/instances/" + id + "/steps/10"), "{}", 200).get("stages").get(10).get("evidence").asText()).contains("shared");
        // promotion: a transfer is not a promotion
        HrPromotion tr = new HrPromotion(); tr.setOrganizationId(workspaceId); tr.setEmployeeId(e1); tr.setKind("TRANSFER"); tr.setEffectiveDate("2026-12-01"); save(tr);
        assertThat(owner(post(F + "/instances/" + id + "/steps/11"), "{}", 409).get("code").asText()).isEqualTo("EVIDENCE_MISSING");
    }

    @Test void aProcessWithNothingLinkedStillWorksByHandAsBefore() throws Exception {
        String id = start("HIRE_TO_RETIRE", "Old style").get("id").asText();
        for (int i = 0; i < 3; i++) owner(post(F + "/instances/" + id + "/steps/" + i), "{}", 200);
        assertThat(owner(get(F + "/instances/" + id), null, 200).get("stages").get(2).get("state").asText()).isEqualTo("DONE");
        assertThat(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked")).isEmpty();
    }

    @Test void aSupportProcessFollowsTheTicketAndAnArchivedOrForeignTicketIsRefused() throws Exception {
        CrmTicket t = new CrmTicket(); t.setOrganizationId(workspaceId); t.setNumber("TK-1"); t.setSubject("Billing"); t.setStatus("OPEN"); t = save(t);
        CrmTicket foreign = new CrmTicket(); foreign.setOrganizationId(otherWorkspaceId); foreign.setNumber("TK-9"); foreign = save(foreign);
        CrmTicket old = new CrmTicket(); old.setOrganizationId(workspaceId); old.setNumber("TK-0"); old.setArchived(true); old = save(old);
        String id = start("SUPPORT_TO_RESOLUTION", "Billing complaint").get("id").asText();
        assertThat(owner(put(F + "/instances/" + id + "/refs"), refsJson("ticketId", foreign.getId()), 400).get("code").asText()).as("another workspace's ticket").isEqualTo("BAD_LINK");
        assertThat(owner(put(F + "/instances/" + id + "/refs"), refsJson("ticketId", old.getId()), 400).get("code").asText()).as("archived").isEqualTo("BAD_LINK");
        owner(put(F + "/instances/" + id + "/refs"), refsJson("ticketId", t.getId()), 200);
        owner(post(F + "/instances/" + id + "/steps/0"), "{}", 200);                       // Customer issue: by hand
        JsonNode r = owner(post(F + "/instances/" + id + "/sync"), null, 200);
        assertThat(names(r.get("ticked"))).isEqualTo("Ticket|");
        assertThat(r.get("reason").asText()).contains("no category");
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(t.getId())), new org.springframework.data.mongodb.core.query.Update().set("category", "Billing").set("ownerEmail", "agent@test.com"), CrmTicket.class);
        assertThat(names(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked"))).isEqualTo("Classification|Assignment|");
        // an internal note does not set the first response, so it is not a reply to the customer
        CrmTicket.Comment note = new CrmTicket.Comment(); note.setBody("internal"); note.setInternal(true); t = mongoTemplate.findById(t.getId(), CrmTicket.class); t.getComments().add(note); save(t);
        boolean saw = false;
        for (JsonNode c : owner(get(F + "/instances/" + id + "/checks"), null, 200).get("checks")) if (c.get("name").asText().equals("Customer communication")) { saw = true; assertThat(c.get("result").asText()).isEqualTo("NOT_FOUND"); }
        assertThat(saw).isTrue();
    }

    @Test void aPurchaseProcessFollowsTheOrderAndAnExpenseProcessFollowsTheClaim() throws Exception {
        com.prowosma.backend.procurement.PrcOrder po = new com.prowosma.backend.procurement.PrcOrder(); po.setOrganizationId(workspaceId); po.setNumber("PO-1"); po.setStatus("PENDING_APPROVAL"); po = save(po);
        com.prowosma.backend.procurement.PrcOrder foreign = new com.prowosma.backend.procurement.PrcOrder(); foreign.setOrganizationId(otherWorkspaceId); foreign.setNumber("PO-9"); foreign = save(foreign);
        String id = start("PROCURE_TO_PAY", "Laptops").get("id").asText();
        assertThat(owner(put(F + "/instances/" + id + "/refs"), refsJson("purchaseOrderId", foreign.getId()), 400).get("code").asText()).isEqualTo("BAD_LINK");
        member(put(F + "/instances/" + id + "/refs"), refsJson("purchaseOrderId", po.getId()), 403);
        owner(put(F + "/instances/" + id + "/refs"), refsJson("purchaseOrderId", po.getId()), 200);
        owner(post(F + "/instances/" + id + "/steps/0"), "{}", 200); owner(post(F + "/instances/" + id + "/steps/1"), "{}", 200);
        JsonNode r = owner(post(F + "/instances/" + id + "/sync"), null, 200);
        assertThat(r.get("ticked")).isEmpty(); assertThat(r.get("reason").asText()).contains("not approved");
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(po.getId())), new org.springframework.data.mongodb.core.query.Update().set("status", "PARTIALLY_RECEIVED"), "prc_orders");
        assertThat(names(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked"))).as("stops at the supplier quotation, done by hand").isEqualTo("Approval|");
        owner(post(F + "/instances/" + id + "/steps/3"), "{}", 200);
        assertThat(names(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked"))).isEqualTo("Purchase order|");
        assertThat(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("reason").asText()).contains("only part of it");
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(po.getId())), new org.springframework.data.mongodb.core.query.Update().set("status", "RECEIVED"), "prc_orders");
        assertThat(names(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked"))).isEqualTo("Goods receipt|");
        owner(post(F + "/instances/" + id + "/steps/6"), "{}", 200);   // quality inspection by hand
        assertThat(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("reason").asText()).contains("No supplier bill");
        mongoTemplate.getCollection("prc_receipts").insertOne(new org.bson.Document("organizationId", workspaceId).append("orderId", po.getId()).append("billId", "b1"));
        assertThat(names(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked"))).isEqualTo("Supplier bill|");
        assertThat(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("reason").asText()).contains("No payment");
        mongoTemplate.getCollection("prc_payments").insertOne(new org.bson.Document("_id", workspaceId + ":k1").append("organizationId", workspaceId).append("orderId", po.getId()).append("amount", "100.00").append("by", "a@x.test").append("overridden", false));
        assertThat(names(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked"))).isEqualTo("Payment authorization|");
        assertThat(member(get(F + "/instances/" + id), null, 200).toString()).doesNotContain(po.getId());

        org.bson.Document claim = new org.bson.Document("organizationId", workspaceId).append("number", "EXP-00001").append("title", "Trip").append("status", "SUBMITTED")
                .append("lines", List.of(new org.bson.Document("receiptRef", "R-1")));
        mongoTemplate.getCollection("exp_claims").insertOne(claim);
        String cid = claim.get("_id").toString();
        String x = start("EXPENSE_TO_REIMBURSEMENT", "Trip claim").get("id").asText();
        owner(put(F + "/instances/" + x + "/refs"), refsJson("expenseClaimId", cid), 200);
        assertThat(names(owner(post(F + "/instances/" + x + "/sync"), null, 200).get("ticked"))).as("receipt proven, OCR is by hand").isEqualTo("Receipt|");
        owner(post(F + "/instances/" + x + "/steps/1"), "{}", 200);
        JsonNode r2 = owner(post(F + "/instances/" + x + "/sync"), null, 200);
        assertThat(names(r2.get("ticked"))).isEqualTo("Expense claim|");
        owner(post(F + "/instances/" + x + "/steps/3"), "{}", 200);   // policy check by hand
        assertThat(owner(post(F + "/instances/" + x + "/sync"), null, 200).get("reason").asText()).contains("not fully approved");
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(claim.get("_id"))), new org.springframework.data.mongodb.core.query.Update().set("status", "PAID").set("paymentRef", "UTR-77"), "exp_claims");
        assertThat(names(owner(post(F + "/instances/" + x + "/sync"), null, 200).get("ticked"))).isEqualTo("Approval|");
        owner(post(F + "/instances/" + x + "/steps/5"), "{}", 200);
        JsonNode r3 = owner(post(F + "/instances/" + x + "/sync"), null, 200);
        assertThat(names(r3.get("ticked"))).isEqualTo("Reimbursement|");
        assertThat(r3.get("reason").asText()).contains("not been posted");
        assertThat(owner(get(F + "/records?kind=expense_claim"), null, 200).toString()).contains("EXP-00001");
    }

    @Test void anOrderProcessFollowsTheShopOrderItsDeliveryAndItsPayment() throws Exception {
        org.bson.Document o = new org.bson.Document("organizationId", workspaceId).append("number", "ORD-1").append("status", "PLACED").append("paymentStatus", "UNPAID");
        mongoTemplate.getCollection("cm_orders").insertOne(o);
        String oid = o.get("_id").toString();
        org.bson.Document other = new org.bson.Document("organizationId", otherWorkspaceId).append("number", "ORD-9").append("status", "PLACED");
        mongoTemplate.getCollection("cm_orders").insertOne(other);
        String id = start("ORDER_TO_DELIVERY", "ORD-1").get("id").asText();
        assertThat(owner(put(F + "/instances/" + id + "/refs"), refsJson("salesOrderId", other.get("_id").toString()), 400).get("code").asText()).isEqualTo("BAD_LINK");
        member(put(F + "/instances/" + id + "/refs"), refsJson("salesOrderId", oid), 403);
        owner(put(F + "/instances/" + id + "/refs"), refsJson("salesOrderId", oid), 200);
        assertThat(names(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked"))).isEqualTo("Customer order|");
        for (int i = 1; i <= 4; i++) owner(post(F + "/instances/" + id + "/steps/" + i), "{}", 200);   // stock, reservation, picking, packing by hand
        assertThat(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("reason").asText()).contains("not fulfilled");
        var up = new org.springframework.data.mongodb.core.query.Update();
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(o.get("_id"))), up.set("status", "FULFILLED").set("trackingNumber", "TRK1"), "cm_orders");
        assertThat(names(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked"))).isEqualTo("Shipment|");
        owner(post(F + "/instances/" + id + "/steps/6"), "{}", 200);   // invoice by hand
        mongoTemplate.getCollection("fs_deliveries").insertOne(new org.bson.Document("organizationId", workspaceId).append("reference", "ORD-1").append("number", "DL-1").append("status", "OUT_FOR_DELIVERY"));
        assertThat(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("reason").asText()).contains("marked delivered");
        mongoTemplate.updateFirst(Query.query(Criteria.where("reference").is("ORD-1")), new org.springframework.data.mongodb.core.query.Update().set("status", "DELIVERED").set("receivedBy", "Sam"), "fs_deliveries");
        assertThat(names(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked"))).isEqualTo("Delivery confirmation|");
        assertThat(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("reason").asText()).contains("unpaid");
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(o.get("_id"))), new org.springframework.data.mongodb.core.query.Update().set("paymentStatus", "PAID"), "cm_orders");
        assertThat(names(owner(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked"))).isEqualTo("Payment|");
    }

    @Test void whatWasLinkedAndProvedIsHiddenFromSomeoneWithoutAccessToThatModule() throws Exception {
        hiringRecords();
        String id = owner(post(F + "/instances"), "{\"type\":\"HIRE_TO_RETIRE\",\"anchor\":\"Visible to all\"}", 201).get("id").asText();
        owner(put(F + "/instances/" + id + "/refs"), refsJson("requisitionId", rq, "applicationId", ap, "employeeId", e1), 200);
        owner(post(F + "/instances/" + id + "/sync"), null, 200);
        JsonNode seen = member(get(F + "/instances/" + id), null, 200);
        assertThat(seen.toString()).as("no ids, details or names leak").doesNotContain(rq).doesNotContain(e1).doesNotContain(ap).doesNotContain("Technical");
        assertThat(seen.get("stages").get(3).get("evidenceHidden").asBoolean()).isTrue();
        assertThat(seen.get("stages").get(3).get("state").asText()).as("the step itself is still visible as done").isEqualTo("DONE");
        assertThat(member(get(F + "/instances?status=ACTIVE"), null, 200).toString()).doesNotContain(e1).doesNotContain("Technical");
        JsonNode checks = member(get(F + "/instances/" + id + "/checks"), null, 200);
        assertThat(checks.get("refs").size()).isZero();
        for (JsonNode c : checks.get("checks")) { assertThat(c.get("result").asText()).isEqualTo("NO_ACCESS"); assertThat(c.get("detail").asText()).doesNotContain("Technical"); }
        assertThat(member(post(F + "/instances/" + id + "/sync"), null, 200).get("ticked")).isEmpty();
        member(put(F + "/instances/" + id + "/refs"), refsJson("employeeId", e1), 403);
        member(get(F + "/records?kind=employee"), null, 403);
        as(otherOwnerToken(), otherWorkspaceId, get(F + "/instances/" + id), null, 404);
    }

    @Test void thePickerListsOnlyRecordsOfThisWorkspaceThatTheCallerMayRead() throws Exception {
        hiringRecords();
        HrEmployee other = new HrEmployee(); other.setOrganizationId(otherWorkspaceId); other.setFirstName("Zed"); other.setLastName("Other"); other.setWorkEmail("zed@test.com"); other.setEmployeeNumber("E-9"); save(other);
        JsonNode emps = owner(get(F + "/records?kind=employee"), null, 200);
        assertThat(emps.toString()).contains("Asha Rao").doesNotContain("Zed");
        assertThat(owner(get(F + "/records?kind=application&q=asha"), null, 200).get(0).get("label").asText()).contains("Asha Rao for Engineer");
        assertThat(owner(get(F + "/records?kind=employee&q=nobody"), null, 200)).isEmpty();
        owner(get(F + "/records?kind=bogus"), null, 400);
    }

    @Test void anApplicationAndEmployeeMustBeTheSamePerson() throws Exception {
        hiringRecords();
        HrEmployee other = new HrEmployee(); other.setOrganizationId(workspaceId); other.setFirstName("Someone"); other.setLastName("Else"); other.setWorkEmail("else@test.com"); other.setEmployeeNumber("E-2"); other.setStatus("ACTIVE"); other = save(other);
        String id = start("HIRE_TO_RETIRE", "Mixed").get("id").asText();
        assertThat(owner(put(F + "/instances/" + id + "/refs"), refsJson("applicationId", ap, "employeeId", other.getId()), 400).get("code").asText()).isEqualTo("BAD_LINK");
        owner(put(F + "/instances/" + id + "/refs"), refsJson("applicationId", ap, "employeeId", e1), 200);
    }

    @Test void aQuoteAndItsContractMustBelongTogetherAndSigningIsReportedHonestly() throws Exception {
        CrmQuote q1 = new CrmQuote(); q1.setOrganizationId(workspaceId); q1.setNumber("Q-1"); q1.setStatus("ACCEPTED"); q1 = save(q1);
        CrmQuote q2 = new CrmQuote(); q2.setOrganizationId(workspaceId); q2.setNumber("Q-2"); q2.setStatus("SENT"); q2 = save(q2);
        CrmContract c1 = new CrmContract(); c1.setOrganizationId(workspaceId); c1.setNumber("C-1"); c1.setStatus("ACTIVE"); c1.setQuoteId(q1.getId()); c1 = save(c1);
        String id = start("LEAD_TO_CASH", "Acme").get("id").asText();
        assertThat(owner(put(F + "/instances/" + id + "/refs"), refsJson("quoteId", q2.getId(), "contractId", c1.getId()), 400).get("code").asText()).isEqualTo("BAD_LINK");
        owner(put(F + "/instances/" + id + "/refs"), refsJson("quoteId", q1.getId(), "contractId", c1.getId()), 200);
        for (int i = 0; i < 4; i++) owner(post(F + "/instances/" + id + "/steps/" + i), "{}", 200);   // lead to quotation by hand
        JsonNode r = owner(post(F + "/instances/" + id + "/sync"), null, 200);
        assertThat(names(r.get("ticked"))).isEqualTo("Customer acceptance|Contract|");
        assertThat(r.get("process").get("stages").get(5).get("evidence").asText()).contains("signing is not checked");
    }
}
