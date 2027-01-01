package com.prowosma.backend.crm.app;

import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.core.CrmRole;
import com.prowosma.backend.crm.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

/** Journeys: timed internal steps over a marketing list. Uses the in-memory database; nothing is ever mailed to the people in the list. */
class CrmJourneysTest extends ProwosmaTestBase {
    @Autowired CrmJourneys journeys;
    @Autowired CrmMarketingPlus marketing;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.prowosma.backend.service.EmailService email;
    CrmContext.Ctx sys;
    String listId;

    @BeforeEach void clean() {
        for (String c : new String[]{"crm_leads", "crm_mkt_lists", "crm_journeys", "crm_journey_enrolments", "crm_activities", "crm_lead_forms"}) mongoTemplate.dropCollection(c);
        sys = new CrmContext.Ctx(workspaceId, "system", CrmRole.CRM_ADMIN);
        CrmLead a = lead("a", "WORKING"), b = lead("b", "WORKING");
        CrmMktList l = new CrmMktList(); l.setId("list1"); l.setOrganizationId(workspaceId); l.setName("Warm"); l.setKind("LEAD"); l.setMode("STATIC"); l.setMemberIds(List.of(a.getId(), b.getId()));
        mongoTemplate.save(l); listId = "list1";
    }

    private CrmLead lead(String id, String status) {
        CrmLead l = new CrmLead(); l.setId(id); l.setOrganizationId(workspaceId); l.setStatus(status); l.setDisplayName(id); l.setOwnerEmail(ownerEmail);
        l.setCreatedAt(Instant.now()); l.setUpdatedAt(Instant.now());
        return mongoTemplate.save(l);
    }
    private static Map<String, Object> step(String type, Map<String, String> p) { return Map.of("type", type, "params", p); }
    private Map<String, Object> create(Object steps) { return journeys.save(sys, null, Map.of("name", "Nurture", "listId", listId, "steps", steps)); }
    private List<Object> tagWaitFollowUp() {
        return List.of(step("ADD_TAG", Map.of("tag", "in-journey")), step("WAIT", Map.of("days", "3")), step("CREATE_FOLLOW_UP", Map.of("subject", "Call them", "dueInDays", "1")));
    }
    private CrmJourneyEnrolment enrolment(String id, String journeyId) { return mongoTemplate.findById(journeyId + ":" + id, CrmJourneyEnrolment.class); }

    @Test void stepsAreValidatedBeforeAJourneyIsSaved() {
        assertThatThrownBy(() -> create(List.of())).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> create(List.of(step("WAIT", Map.of("days", "5"))))).hasMessageContaining("only waits");
        assertThatThrownBy(() -> create(List.of(step("WAIT", Map.of("days", "0")), step("ADD_TAG", Map.of("tag", "x"))))).hasMessageContaining("1 to 90");
        assertThatThrownBy(() -> create(List.of(step("WAIT", Map.of("days", "91")), step("ADD_TAG", Map.of("tag", "x"))))).hasMessageContaining("1 to 90");
        assertThatThrownBy(() -> create(List.of(step("SEND_SMS", Map.of())))).hasMessageContaining("isn't a journey step");
        assertThatThrownBy(() -> create(List.of(step("ADD_TAG", Map.of())))).hasMessageContaining("tag");
        assertThatThrownBy(() -> journeys.save(sys, null, Map.of("name", "X", "listId", "no-such-list", "steps", tagWaitFollowUp()))).isInstanceOf(CrmException.class);
    }

    @Test void startingEnrolsEveryoneAndTheFirstStepsRunImmediately_thenItWaits() {
        String id = (String) create(tagWaitFollowUp()).get("id");
        journeys.setStatus(sys, id, "ACTIVE");
        assertThat(enrolment("a", id)).isNotNull();
        assertThat(journeys.runDue(sys, Instant.now())).isEqualTo(2);
        assertThat(mongoTemplate.findById("a", CrmLead.class).getTags()).contains("in-journey");
        CrmJourneyEnrolment e = enrolment("a", id);
        assertThat(e.getStatus()).isEqualTo("ACTIVE");
        assertThat(e.getStep()).isEqualTo(2);
        assertThat(e.getNextRunAt()).isAfter(Instant.now().plus(2, ChronoUnit.DAYS));
        // nothing is due yet
        assertThat(journeys.runDue(sys, Instant.now().plus(1, ChronoUnit.DAYS))).isZero();
        assertThat(mongoTemplate.count(new Query(), CrmActivity.class)).isZero();
        // three days later the follow-up is created and the journey is finished
        assertThat(journeys.runDue(sys, Instant.now().plus(4, ChronoUnit.DAYS))).isEqualTo(2);
        assertThat(mongoTemplate.count(Query.query(Criteria.where("subject").is("Call them")), CrmActivity.class)).isEqualTo(2);
        assertThat(enrolment("a", id).getStatus()).isEqualTo("DONE");
        verifyNoInteractions(email);
    }

    @Test void pausingAndRestartingNeverEnrolsAnyoneTwiceOrRepeatsAStep() {
        String id = (String) create(tagWaitFollowUp()).get("id");
        journeys.setStatus(sys, id, "ACTIVE"); journeys.runDue(sys, Instant.now());
        journeys.setStatus(sys, id, "PAUSED");
        assertThat(journeys.runDue(sys, Instant.now().plus(10, ChronoUnit.DAYS))).isZero();       // paused: nobody moves
        journeys.setStatus(sys, id, "ACTIVE");
        assertThat(mongoTemplate.count(Query.query(Criteria.where("journeyId").is(id)), CrmJourneyEnrolment.class)).isEqualTo(2);
        journeys.runDue(sys, Instant.now().plus(10, ChronoUnit.DAYS));
        assertThat(mongoTemplate.count(Query.query(Criteria.where("subject").is("Call them")), CrmActivity.class)).isEqualTo(2);
        journeys.runDue(sys, Instant.now().plus(20, ChronoUnit.DAYS));
        assertThat(mongoTemplate.count(Query.query(Criteria.where("subject").is("Call them")), CrmActivity.class)).isEqualTo(2);   // finished people are not run again
    }

    @Test void aPersonWhoConvertsLeavesTheJourney() {
        String id = (String) create(tagWaitFollowUp()).get("id");
        journeys.setStatus(sys, id, "ACTIVE"); journeys.runDue(sys, Instant.now());
        CrmLead a = mongoTemplate.findById("a", CrmLead.class); a.setStatus("CONVERTED"); mongoTemplate.save(a);
        journeys.runDue(sys, Instant.now().plus(4, ChronoUnit.DAYS));
        CrmJourneyEnrolment e = enrolment("a", id);
        assertThat(e.getStatus()).isEqualTo("EXITED");
        assertThat(e.getExitReason()).contains("converted");
        assertThat(enrolment("b", id).getStatus()).isEqualTo("DONE");
        assertThat(mongoTemplate.count(Query.query(Criteria.where("subject").is("Call them")), CrmActivity.class)).isEqualTo(1);
    }

    @Test void anActiveJourneyCantBeEditedOrDeleted_untilPaused() {
        String id = (String) create(tagWaitFollowUp()).get("id");
        journeys.setStatus(sys, id, "ACTIVE");
        assertThatThrownBy(() -> journeys.save(sys, id, Map.of("steps", tagWaitFollowUp()))).hasMessageContaining("Pause");
        assertThatThrownBy(() -> journeys.delete(sys, id)).hasMessageContaining("Pause");
        journeys.setStatus(sys, id, "PAUSED");
        journeys.delete(sys, id);
        assertThat(mongoTemplate.count(new Query(), CrmJourneyEnrolment.class)).isZero();
    }

    @Test void aFailingStepIsRecordedAndSkipped_soTheRestStillRuns() {
        // e-mailing someone who is not a member of the workspace must fail, and must not stop the follow-up after it
        String id = (String) create(List.of(step("SEND_EMAIL", Map.of("to", "stranger@elsewhere.com", "subject", "Hi", "body", "x")), step("ADD_TAG", Map.of("tag", "after")))).get("id");
        journeys.setStatus(sys, id, "ACTIVE"); journeys.runDue(sys, Instant.now());
        CrmJourneyEnrolment e = enrolment("a", id);
        assertThat(e.getStatus()).isEqualTo("DONE");
        assertThat(e.getLog().toString()).contains("failed").contains("isn't a member");
        assertThat(mongoTemplate.findById("a", CrmLead.class).getTags()).contains("after");
        verifyNoInteractions(email);
    }

    @Test void journeysStayInsideTheirWorkspace() {
        String id = (String) create(tagWaitFollowUp()).get("id");
        CrmContext.Ctx other = new CrmContext.Ctx("some-other-workspace", "system", CrmRole.CRM_ADMIN);
        assertThat(journeys.list(other)).isEmpty();
        assertThatThrownBy(() -> journeys.setStatus(other, id, "ACTIVE")).isInstanceOf(CrmException.class);
        assertThat(journeys.runDue(other, Instant.now())).isZero();
    }

    @Test void aLandingPageIsAFormWithPlainTextContent_andCountsViews() {
        CrmLeadForm f = marketing.saveForm(sys, null, Map.of("name", "Spring offer", "ownerEmail", ownerEmail, "source", "LANDING_PAGE", "pageHeadline", "Get a free demo", "pageBody", "<script>alert(1)</script>\n\nSecond paragraph", "buttonText", "Book now"));
        Map<String, Object> v = marketing.publicFormView(f.getId());
        assertThat(v.get("pageHeadline")).isEqualTo("Get a free demo");
        assertThat(v.get("buttonText")).isEqualTo("Book now");
        assertThat(v.get("pageBody").toString()).contains("<script>");   // stored as text; the page shows it as text and never as HTML
        marketing.publicFormView(f.getId());
        assertThat(mongoTemplate.findById(f.getId(), CrmLeadForm.class).getViews()).isEqualTo(2);
        assertThatThrownBy(() -> marketing.saveForm(sys, f.getId(), Map.of("pageHeadline", "x".repeat(121)))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> marketing.saveForm(sys, f.getId(), Map.of("pageBody", "x".repeat(3001)))).isInstanceOf(CrmException.class);
        marketing.saveForm(sys, f.getId(), Map.of("enabled", false));
        assertThatThrownBy(() -> marketing.publicFormView(f.getId())).isInstanceOf(CrmException.class);   // unpublished: not visible
    }

    @Test void entryConditionsEnrolOnlyMatchingPeople_andPeopleWhoMatchLaterJoinAtTheNextRun() {
        Map<String, Object> body = Map.of("name", "Qualified only", "listId", listId, "steps", tagWaitFollowUp(), "entry", List.of(Map.of("field", "status", "op", "EQUALS", "value", "QUALIFIED")));
        String id = (String) journeys.save(sys, null, body).get("id");
        journeys.setStatus(sys, id, "ACTIVE");
        assertThat(enrolment("a", id)).isNull();
        assertThat(enrolment("b", id)).isNull();
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is("b")), new org.springframework.data.mongodb.core.query.Update().set("status", "QUALIFIED"), CrmLead.class);
        journeys.runDue(sys, Instant.now());
        assertThat(enrolment("b", id)).isNotNull();
        assertThat(enrolment("a", id)).isNull();
        assertThatThrownBy(() -> journeys.save(sys, null, Map.of("name", "Bad", "listId", listId, "steps", tagWaitFollowUp(), "entry", List.of(Map.of("field", "status", "op", "LIKE", "value", "x"))))).isInstanceOf(CrmException.class);
    }

    @Test void theReportCountsPeoplePerStep() {
        String id = (String) create(tagWaitFollowUp()).get("id");
        journeys.setStatus(sys, id, "ACTIVE");
        journeys.runDue(sys, Instant.now());
        Map<String, Object> r = journeys.report(sys, id);
        assertThat(r.get("enrolled")).isEqualTo(2L);
        @SuppressWarnings("unchecked") List<Map<String, Object>> steps = (List<Map<String, Object>>) r.get("steps");
        assertThat(steps).hasSize(3);
        assertThat(steps.get(0).get("reached")).isEqualTo(2L);
        assertThat(steps.get(2).get("reached")).isEqualTo(0L);
        journeys.runDue(sys, Instant.now().plus(4, ChronoUnit.DAYS));
        @SuppressWarnings("unchecked") List<Map<String, Object>> after = (List<Map<String, Object>>) journeys.report(sys, id).get("steps");
        assertThat(after.get(2).get("reached")).isEqualTo(2L);
    }
}
