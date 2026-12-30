package com.prowosma.backend.crm.app;

import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Success plans and playbooks, against the in-memory database. */
class CrmSuccessPlansTest extends ProwosmaTestBase {
    @Autowired CrmSuccessPlans plans;
    @Autowired CrmDeskPlus deskPlus;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.prowosma.backend.service.EmailService email;
    CrmContext.Ctx admin, reader, outsider;
    String companyId;

    @BeforeEach void setUp() {
        for (String c : new String[]{"crm_companies", "crm_success_plans", "crm_audit", "crm_playbooks", "crm_activities", "crm_tickets", "crm_success_settings", "crm_deals", "crm_contacts"}) mongoTemplate.dropCollection(c);
        admin = new CrmContext.Ctx(workspaceId, "boss@a.com", CrmRole.CRM_ADMIN);
        reader = new CrmContext.Ctx(workspaceId, "ro@a.com", CrmRole.READ_ONLY);
        outsider = new CrmContext.Ctx("another-workspace", "boss@b.com", CrmRole.CRM_ADMIN);
        CrmCompany c = new CrmCompany(); c.setOrganizationId(workspaceId); c.setName("Acme"); c.setOwnerEmail("boss@a.com"); c.setType("CUSTOMER");
        companyId = mongoTemplate.save(c).getId();
    }

    @Test void aPlaybookStartsAPlanWithDatedSteps() {
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("playbook", "onboarding"));
        assertThat(p.getTitle()).isEqualTo("Onboarding plan");
        assertThat(p.getSteps()).hasSize(4);
        assertThat(p.getSteps().get(0).getDueDate()).isEqualTo(LocalDate.now().plusDays(3));
        assertThat(p.getSteps()).allSatisfy(s -> assertThat(s.getId()).isNotBlank());
    }

    @Test void tickingAStepRecordsWho_andUntickingClearsIt() {
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("playbook", "RENEWAL"));
        String step = p.getSteps().get(0).getId();
        assertThat(plans.setStepDone(admin, p.getId(), step, true).getSteps().get(0).getDoneBy()).isEqualTo("boss@a.com");
        assertThat(plans.setStepDone(admin, p.getId(), step, false).getSteps().get(0).getDoneBy()).isNull();
        assertThatThrownBy(() -> plans.setStepDone(admin, p.getId(), "nope", true)).isInstanceOf(CrmException.class);
    }

    @Test void readersCanReadButNotChange_andOtherWorkspacesSeeNothing() {
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("title", "Grow account"));
        assertThat(plans.forCompany(reader, companyId)).hasSize(1);
        assertThatThrownBy(() -> plans.create(reader, companyId, Map.of("title", "x"))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.update(reader, p.getId(), Map.of("status", "DONE"))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.forCompany(outsider, companyId)).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.update(outsider, p.getId(), Map.of("status", "DONE"))).isInstanceOf(CrmException.class);
    }

    @Test void badInputIsRefused() {
        assertThatThrownBy(() -> plans.create(admin, companyId, Map.of("playbook", "SECRET"))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.create(admin, companyId, Map.of("title", " "))).isInstanceOf(CrmException.class);
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("title", "ok"));
        assertThatThrownBy(() -> plans.update(admin, p.getId(), Map.of("status", "PAUSED"))).isInstanceOf(CrmException.class);
    }

    @Test void aWorkspaceCanDefineItsOwnPlaybookAndStartPlansFromIt() {
        Map<String, Object> pb = plans.saveCustomPlaybook(admin, null, Map.of("name", "Upsell", "steps", java.util.List.of(Map.of("text", "Review usage", "days", 0), Map.of("text", "Propose add-on", "days", 14))));
        String key = "CUSTOM:" + pb.get("id");
        assertThat(plans.playbooks(admin)).containsKeys("ONBOARDING", key);
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("playbook", key));
        assertThat(p.getTitle()).isEqualTo("Upsell plan");
        assertThat(p.getPlaybook()).isEqualTo(key);
        assertThat(p.getSteps()).hasSize(2);
        assertThat(p.getSteps().get(1).getDueDate()).isEqualTo(LocalDate.now().plusDays(14));
        // editing the playbook later does not change plans already started
        plans.saveCustomPlaybook(admin, (String) pb.get("id"), Map.of("name", "Upsell v2", "steps", java.util.List.of(Map.of("text", "Only one", "days", 1))));
        assertThat(plans.forCompany(admin, companyId).get(0).getSteps()).hasSize(2);
        assertThat(plans.customPlaybooks(admin)).hasSize(1);
        plans.removeCustomPlaybook(admin, (String) pb.get("id"));
        assertThat(plans.playbooks(admin)).doesNotContainKey(key);
        assertThatThrownBy(() -> plans.create(admin, companyId, Map.of("playbook", key))).isInstanceOf(CrmException.class);
        assertThat(plans.forCompany(admin, companyId)).hasSize(1);
    }

    @Test void customPlaybooksAreAdminOnlyValidatedAndPrivateToTheWorkspace() {
        Map<String, Object> ok = Map.of("name", "A", "steps", java.util.List.of(Map.of("text", "x", "days", 1)));
        assertThatThrownBy(() -> plans.saveCustomPlaybook(reader, null, ok)).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.saveCustomPlaybook(admin, null, Map.of("name", " ", "steps", java.util.List.of(Map.of("text", "x"))))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.saveCustomPlaybook(admin, null, Map.of("name", "B", "steps", java.util.List.of()))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.saveCustomPlaybook(admin, null, Map.of("name", "B", "steps", java.util.List.of(Map.of("text", "x", "days", 9999))))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.saveCustomPlaybook(admin, null, Map.of("name", "B", "steps", java.util.List.of(Map.of("text", "x", "days", "soon"))))).isInstanceOf(CrmException.class);
        Map<String, Object> made = plans.saveCustomPlaybook(admin, null, ok);
        assertThatThrownBy(() -> plans.saveCustomPlaybook(admin, null, Map.of("name", "a", "steps", java.util.List.of(Map.of("text", "x"))))).as("duplicate name").isInstanceOf(CrmException.class);
        assertThat(plans.playbooks(outsider)).doesNotContainKey("CUSTOM:" + made.get("id"));
        assertThatThrownBy(() -> plans.saveCustomPlaybook(outsider, (String) made.get("id"), ok)).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.removeCustomPlaybook(outsider, (String) made.get("id"))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.removeCustomPlaybook(reader, (String) made.get("id"))).isInstanceOf(CrmException.class);
    }

    @Test void theReportCountsPlansAndListsOverdueOpenStepsForAdminsOnly() {
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("playbook", "AT_RISK"));
        plans.create(admin, companyId, Map.of("title", "Blank"));
        plans.update(admin, p.getId(), Map.of("steps", java.util.List.of(Map.of("text", "Late", "dueDate", LocalDate.now().minusDays(2).toString()), Map.of("text", "Fine", "dueDate", LocalDate.now().plusDays(2).toString(), "done", true))));
        Map<String, Object> r = plans.report(admin);
        assertThat(((Map<?, ?>) r.get("plansByStatus")).get("ACTIVE")).isEqualTo(2);
        assertThat(r.get("openSteps")).isEqualTo(1);
        assertThat(r.get("doneSteps")).isEqualTo(1);
        assertThat((java.util.List<?>) r.get("overdueSteps")).hasSize(1);
        assertThatThrownBy(() -> plans.report(reader)).isInstanceOf(CrmException.class);
        assertThat(((Map<?, ?>) plans.report(outsider).get("plansByStatus")).get("ACTIVE")).isEqualTo(0);
    }

    private String customWithAuto() {
        Map<String, Object> pb = plans.saveCustomPlaybook(admin, null, Map.of("name", "Quarterly care " + System.nanoTime(), "steps", java.util.List.of(
                Map.of("text", "Call the sponsor", "days", 0, "auto", "FOLLOW_UP"), Map.of("text", "Send usage summary", "days", 5, "auto", "EMAIL_OWNER"), Map.of("text", "Hand-made step", "days", 0))));
        return "CUSTOM:" + pb.get("id");
    }

    @Test void stepsWithAnAutomaticActionRunOnceWhenDueAndOnlyIfNotDone() {
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("playbook", customWithAuto()));
        assertThat(p.getSteps()).extracting(CrmSuccessPlan.Step::getAuto).containsExactly("FOLLOW_UP", "EMAIL_OWNER", null);
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now())).isEqualTo(1);       // only the first is due today
        java.util.List<CrmActivity> acts = mongoTemplate.findAll(CrmActivity.class);
        assertThat(acts).hasSize(1);
        assertThat(acts.get(0).getSubject()).isEqualTo("Call the sponsor"); assertThat(acts.get(0).getOwnerEmail()).isEqualTo("boss@a.com"); assertThat(acts.get(0).getLinks()).contains("COMPANY:" + companyId);
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now())).as("it ran once").isZero();
        assertThat(mongoTemplate.findAll(CrmActivity.class)).hasSize(1);
        // a step that was ticked before it came due is not run; one that is due later runs then
        CrmSuccessPlan q = mongoTemplate.findById(p.getId(), CrmSuccessPlan.class);
        plans.setStepDone(admin, q.getId(), q.getSteps().get(1).getId(), true);
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now().plusDays(10))).isZero();
        assertThat(mongoTemplate.findById(p.getId(), CrmSuccessPlan.class).getSteps().get(1).getAutoRanAt()).isNull();
        assertThat(plans.runDueSteps("another-workspace", LocalDate.now().plusDays(10))).isZero();
        assertThatThrownBy(() -> plans.saveCustomPlaybook(admin, null, Map.of("name", "Bad", "steps", java.util.List.of(Map.of("text", "x", "days", 0, "auto", "DELETE_EVERYTHING"))))).isInstanceOf(CrmException.class);
    }

    @Test void aPoorSurveyAnswerStartsTheChosenPlaybookOnceAndAGoodOneDoesNot() {
        assertThat(plans.surveyTrigger(admin).get("playbook")).isNull();
        assertThatThrownBy(() -> plans.saveSurveyTrigger(reader, Map.of("playbook", "AT_RISK"))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> plans.saveSurveyTrigger(admin, Map.of("playbook", "NOPE"))).isInstanceOf(CrmException.class);
        plans.saveSurveyTrigger(admin, Map.of("playbook", "at_risk", "csatAtMost", 2, "npsAtMost", 6));
        deskPlus.csatAnswer(ticketWithToken("tok-good-aaaaaaaaaaaaaaaaaaaa"), Map.of("score", 5, "nps", 10));
        assertThat(plans.forCompany(admin, companyId)).isEmpty();
        deskPlus.csatAnswer(ticketWithToken("tok-poor-bbbbbbbbbbbbbbbbbbbb"), Map.of("score", 1));
        java.util.List<CrmSuccessPlan> started = plans.forCompany(admin, companyId);
        assertThat(started).hasSize(1); assertThat(started.get(0).getPlaybook()).isEqualTo("AT_RISK"); assertThat(started.get(0).getSteps()).hasSize(3);
        deskPlus.csatAnswer(ticketWithToken("tok-poor-cccccccccccccccccccc"), Map.of("score", 2));
        assertThat(plans.forCompany(admin, companyId)).as("one active plan from that playbook is enough").hasSize(1);
        deskPlus.csatAnswer(ticketWithToken("tok-nps-dddddddddddddddddddd"), Map.of("score", 4, "nps", 3));
        assertThat(plans.forCompany(admin, companyId)).hasSize(1);
        plans.saveSurveyTrigger(admin, Map.of("playbook", ""));
        mongoTemplate.dropCollection("crm_success_plans");
        deskPlus.csatAnswer(ticketWithToken("tok-poor-eeeeeeeeeeeeeeeeeeee"), Map.of("score", 1));
        assertThat(plans.forCompany(admin, companyId)).as("switched off").isEmpty();
    }

    @Test void aWaitingStepInAPlanWithADatedAutomaticStepStillWaitsForItsEvent() {
        String key = playbookWith(java.util.List.of(Map.of("text", "Tag on the date", "days", 0, "auto", "ADD_TAG", "autoArg", "dated"), Map.of("text", "Tag on the event", "days", 0, "auto", "ADD_TAG", "autoArg", "evented", "waitFor", "DEAL_WON")));
        plans.create(admin, companyId, Map.of("playbook", key));
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now().plusDays(5))).isEqualTo(1);
        assertThat(mongoTemplate.findById(companyId, CrmCompany.class).getTags()).containsExactly("dated");
        assertThat(mongoTemplate.findAll(CrmSuccessPlan.class).get(0).getSteps().get(1).getAutoRanAt()).isNull();
    }

    @Test void aStaleEditCannotClearWhatTheSystemDidSoTheActionNeverRunsTwice() {
        String key = playbookWith(java.util.List.of(Map.of("text", "Open a ticket", "days", 0, "auto", "CREATE_TICKET", "autoArg", "LOW")));
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("playbook", key));
        java.util.List<Map<String, Object>> stale = new java.util.ArrayList<>();
        stale.add(new java.util.LinkedHashMap<>(Map.of("id", p.getSteps().get(0).getId(), "text", "Open a ticket", "auto", "CREATE_TICKET", "autoArg", "LOW", "done", false)));    // what the screen held before the job ran
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now())).isEqualTo(1);
        plans.update(admin, p.getId(), Map.of("steps", stale, "goal", "edited"));
        CrmSuccessPlan after = mongoTemplate.findById(p.getId(), CrmSuccessPlan.class);
        assertThat(after.getSteps().get(0).getAutoRanAt()).isNotNull(); assertThat(after.getSteps().get(0).getAutoResult()).isEqualTo("DONE");
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now().plusDays(3))).isZero();
        assertThat(mongoTemplate.findAll(CrmTicket.class)).hasSize(1);
        Map<String, Object> forged = new java.util.LinkedHashMap<>(Map.of("id", p.getSteps().get(0).getId(), "text", "Open a ticket", "auto", "CREATE_TICKET", "autoArg", "LOW", "done", false, "autoResult", "SKIPPED: forged"));
        plans.update(admin, p.getId(), Map.of("steps", java.util.List.of(forged)));
        assertThat(mongoTemplate.findById(p.getId(), CrmSuccessPlan.class).getSteps().get(0).getAutoResult()).isEqualTo("DONE");
    }

    @Test void addingATicketStepToAPlanNeedsTheRightToCreateTickets() {
        CrmContext.Ctx success = new CrmContext.Ctx(workspaceId, "cs@a.com", CrmRole.CUSTOMER_SUCCESS);
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("title", "Grow"));
        java.util.List<Map<String, Object>> steps = java.util.List.of(Map.of("text", "Open a ticket", "auto", "CREATE_TICKET", "autoArg", "URGENT"));
        assertThatThrownBy(() -> plans.update(success, p.getId(), Map.of("steps", steps))).isInstanceOf(CrmException.class);
        assertThat(mongoTemplate.findById(p.getId(), CrmSuccessPlan.class).getSteps()).isEmpty();
        java.util.List<Map<String, Object>> tag = java.util.List.of(Map.of("text", "Tag it", "auto", "ADD_TAG", "autoArg", "vip"));
        assertThat(plans.update(success, p.getId(), Map.of("steps", tag)).getSteps()).hasSize(1);        // a tag only needs the right to change the company
        assertThat(plans.update(admin, p.getId(), Map.of("steps", steps)).getSteps().get(0).getAuto()).isEqualTo("CREATE_TICKET");
    }

    private String playbookWith(java.util.List<Map<String, Object>> steps) {
        return "CUSTOM:" + plans.saveCustomPlaybook(admin, null, Map.of("name", "Auto " + java.util.UUID.randomUUID().toString().substring(0, 6), "steps", steps)).get("id");
    }

    @Test void tagStageAndTicketActionsRunOnceWhenDueAndAreValidated() {
        String key = playbookWith(java.util.List.of(
                Map.of("text", "Flag the account", "days", 0, "auto", "ADD_TAG", "autoArg", "at-risk"),
                Map.of("text", "Mark at risk", "days", 0, "auto", "SET_LIFECYCLE_STAGE", "autoArg", "at risk"),
                Map.of("text", "Open a health-check ticket", "days", 0, "auto", "CREATE_TICKET", "autoArg", "high")));
        plans.create(admin, companyId, Map.of("playbook", key));
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now())).isEqualTo(3);
        CrmCompany c = mongoTemplate.findById(companyId, CrmCompany.class);
        assertThat(c.getTags()).contains("at-risk"); assertThat(c.getLifecycleStage()).isEqualTo("AT_RISK");
        java.util.List<CrmTicket> ts = mongoTemplate.findAll(CrmTicket.class);
        assertThat(ts).hasSize(1);
        assertThat(ts.get(0).getSubject()).isEqualTo("Open a health-check ticket"); assertThat(ts.get(0).getPriority()).isEqualTo("HIGH"); assertThat(ts.get(0).getCompanyId()).isEqualTo(companyId); assertThat(ts.get(0).getOwnerEmail()).isEqualTo("boss@a.com"); assertThat(ts.get(0).getNumber()).startsWith("T-");
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now())).isZero();
        assertThat(mongoTemplate.findAll(CrmTicket.class)).hasSize(1);
        assertThat(mongoTemplate.findAll(CrmSuccessPlan.class).get(0).getSteps()).extracting(CrmSuccessPlan.Step::getAutoResult).containsOnly("DONE");
        for (Map<String, Object> bad : java.util.List.<Map<String, Object>>of(Map.of("text", "x", "days", 0, "auto", "ADD_TAG"), Map.of("text", "x", "days", 0, "auto", "ADD_TAG", "autoArg", "a,b"),
                Map.of("text", "x", "days", 0, "auto", "SET_LIFECYCLE_STAGE", "autoArg", "9 lives"), Map.of("text", "x", "days", 0, "auto", "CREATE_TICKET", "autoArg", "SOON"), Map.of("text", "x", "days", 0, "waitFor", "FULL_MOON")))
            assertThatThrownBy(() -> plans.saveCustomPlaybook(admin, null, Map.of("name", "Bad", "steps", java.util.List.of(bad)))).isInstanceOf(CrmException.class);
    }

    @Test void aStepThatWaitsForAnEventTicksItselfAndRunsItsActionOnlyWhenItHappensAfterThePlanStarted() {
        String key = playbookWith(java.util.List.of(
                Map.of("text", "Customer's first ticket resolved", "days", 0, "waitFor", "TICKET_RESOLVED", "auto", "ADD_TAG", "autoArg", "supported"),
                Map.of("text", "Upsell won", "days", 30, "waitFor", "DEAL_WON"),
                Map.of("text", "Customer rated us", "days", 0, "waitFor", "SURVEY_ANSWERED", "auto", "ADD_TAG", "autoArg", "rated")));
        CrmTicket old = new CrmTicket(); old.setOrganizationId(workspaceId); old.setCompanyId(companyId); old.setSubject("Before"); old.setNumber("T-0001"); old.setResolvedAt(java.time.Instant.now().minusSeconds(86400)); mongoTemplate.save(old);
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("playbook", key));
        assertThat(p.getSteps()).allSatisfy(st -> assertThat(st.getDueDate()).as("a waiting step has no date to be overdue by").isNull());
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now().plusDays(60))).as("waiting steps never run on a date").isZero();
        assertThat(plans.runEventSteps(workspaceId)).as("a ticket resolved before the plan started does not count").isZero();
        CrmTicket fresh = new CrmTicket(); fresh.setOrganizationId(workspaceId); fresh.setCompanyId(companyId); fresh.setSubject("After"); fresh.setNumber("T-0002"); fresh.setResolvedAt(java.time.Instant.now().plusSeconds(5)); mongoTemplate.save(fresh);
        CrmCompany other = new CrmCompany(); other.setOrganizationId(workspaceId); other.setName("Other"); String otherId = mongoTemplate.save(other).getId();
        CrmDeal wrong = new CrmDeal(); wrong.setOrganizationId(workspaceId); wrong.setName("Not ours"); wrong.setCompanyId(otherId); wrong.setStatus("WON"); wrong.setStageEnteredAt(java.time.Instant.now().plusSeconds(5)); mongoTemplate.save(wrong);
        assertThat(plans.runEventSteps(workspaceId)).isEqualTo(1);
        CrmSuccessPlan q = mongoTemplate.findById(p.getId(), CrmSuccessPlan.class);
        assertThat(q.getSteps().get(0).isDone()).isTrue(); assertThat(q.getSteps().get(0).getDoneBy()).isEqualTo("automation"); assertThat(q.getSteps().get(0).getAutoResult()).isEqualTo("DONE");
        assertThat(q.getSteps().get(1).isDone()).isFalse();
        assertThat(mongoTemplate.findById(companyId, CrmCompany.class).getTags()).containsExactly("supported");
        assertThat(plans.runEventSteps(workspaceId)).as("ticked once").isZero();
        CrmDeal won = new CrmDeal(); won.setOrganizationId(workspaceId); won.setName("Add-on"); won.setCompanyId(companyId); won.setStatus("WON"); won.setStageEnteredAt(java.time.Instant.now().minusSeconds(86400)); won.setUpdatedAt(java.time.Instant.now().plusSeconds(5)); mongoTemplate.save(won);      // won long ago, only edited now
        assertThat(plans.runEventSteps(workspaceId)).as("editing an old won deal is not winning one").isZero();
        won.setStageEnteredAt(java.time.Instant.now().plusSeconds(6)); mongoTemplate.save(won);
        assertThat(plans.runEventSteps(workspaceId)).isEqualTo(1);
        assertThat(plans.runEventSteps("another-workspace")).isZero();
        // a survey answered on a ticket that has no company of its own counts through the ticket's contact
        deskPlus.csatAnswer(contactOnlyTicket("tok-cont-ffffffffffffffffffff"), Map.of("score", 5));
        assertThat(plans.runEventSteps(workspaceId)).isEqualTo(1);
        assertThat(mongoTemplate.findById(companyId, CrmCompany.class).getTags()).containsExactlyInAnyOrder("supported", "rated");
        assertThat(mongoTemplate.findById(p.getId(), CrmSuccessPlan.class).getSteps()).allSatisfy(st -> assertThat(st.isDone()).isTrue());
    }

    @Test void aPoorAnswerOnATicketWithNoCompanyStartsThePlanForTheContactsCompanyOrTheDealsCompany() {
        plans.saveSurveyTrigger(admin, Map.of("playbook", "AT_RISK", "csatAtMost", 2, "npsAtMost", 6));
        deskPlus.csatAnswer(contactOnlyTicket("tok-poor-gggggggggggggggggggg"), Map.of("score", 1));
        assertThat(plans.forCompany(admin, companyId)).hasSize(1);
        mongoTemplate.dropCollection("crm_success_plans");
        CrmDeal d = new CrmDeal(); d.setOrganizationId(workspaceId); d.setName("D"); d.setCompanyId(companyId); String dealId = mongoTemplate.save(d).getId();
        CrmTicket t = new CrmTicket(); t.setOrganizationId(workspaceId); t.setDealId(dealId); t.setSubject("Deal help"); t.setNumber("T-9"); t.setCsatTokenHash(SignatureRules.sha256("tok-deal-hhhhhhhhhhhhhhhhhhhh")); t.setCsatExpiresAt(java.time.Instant.now().plusSeconds(3600)); mongoTemplate.save(t);
        deskPlus.csatAnswer("tok-deal-hhhhhhhhhhhhhhhhhhhh", Map.of("score", 1));
        assertThat(plans.forCompany(admin, companyId)).hasSize(1);
        CrmTicket nowhere = new CrmTicket(); nowhere.setOrganizationId(workspaceId); nowhere.setSubject("Nobody"); nowhere.setNumber("T-10"); nowhere.setCsatTokenHash(SignatureRules.sha256("tok-none-iiiiiiiiiiiiiiiiiiii")); nowhere.setCsatExpiresAt(java.time.Instant.now().plusSeconds(3600)); mongoTemplate.save(nowhere);
        mongoTemplate.dropCollection("crm_success_plans");
        deskPlus.csatAnswer("tok-none-iiiiiiiiiiiiiiiiiiii", Map.of("score", 1));
        assertThat(plans.forCompany(admin, companyId)).as("a ticket tied to no company starts nothing").isEmpty();
    }

    private String contactOnlyTicket(String tok) {
        CrmContact c = new CrmContact(); c.setOrganizationId(workspaceId); c.setFirstName("Pat"); c.setPrimaryCompanyId(companyId); String cid = mongoTemplate.save(c).getId();
        CrmTicket t = new CrmTicket(); t.setOrganizationId(workspaceId); t.setContactId(cid); t.setSubject("Help"); t.setNumber("T-" + tok.substring(4, 8));
        t.setCsatTokenHash(SignatureRules.sha256(tok)); t.setCsatExpiresAt(java.time.Instant.now().plusSeconds(3600));
        mongoTemplate.save(t);
        return tok;
    }

    private String ticketWithToken(String tok) {
        CrmTicket t = new CrmTicket(); t.setOrganizationId(workspaceId); t.setCompanyId(companyId); t.setSubject("Help"); t.setNumber("T-" + tok.substring(4, 8));
        t.setCsatTokenHash(SignatureRules.sha256(tok)); t.setCsatExpiresAt(java.time.Instant.now().plusSeconds(3600));
        mongoTemplate.save(t);
        return tok;
    }

    @org.junit.jupiter.api.BeforeEach void mailWorks() {
        org.mockito.Mockito.when(email.sendHtmlEmailForWorkspace(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(true);
    }

    @Test void anEmailThatTheMailServiceReportsAsNotSentIsFailedNotDone() {
        CrmCompany c = mongoTemplate.findById(companyId, CrmCompany.class); c.setOwnerEmail(memberEmail); mongoTemplate.save(c);
        org.mockito.Mockito.when(email.sendHtmlEmailForWorkspace(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(false);
        plans.create(admin, companyId, Map.of("playbook", customWithAuto()));
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now().plusDays(10))).as("only the follow-up counts").isEqualTo(1);
        assertThat(plans.forCompany(admin, companyId).get(0).getSteps().get(1).getAutoResult()).startsWith("FAILED");
    }

    @Test void anEmailStepGoesToAMemberOwnerOnceAndIsSkippedForAnyoneElse() {
        plans.create(admin, companyId, Map.of("playbook", customWithAuto()));
        // company owned by someone who is not a workspace member: the e-mail step is skipped and says so
        plans.runDueSteps(workspaceId, LocalDate.now().plusDays(10));
        org.mockito.Mockito.verify(email, org.mockito.Mockito.never()).sendHtmlEmailForWorkspace(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        CrmSuccessPlan after = plans.forCompany(admin, companyId).get(0);
        assertThat(after.getSteps().get(1).getAutoResult()).startsWith("SKIPPED");
        assertThat(after.getSteps().get(0).getAutoResult()).isEqualTo("DONE");
        // a member owner gets exactly one e-mail
        mongoTemplate.dropCollection("crm_success_plans");
        CrmCompany c = mongoTemplate.findById(companyId, CrmCompany.class); c.setOwnerEmail(memberEmail); mongoTemplate.save(c);
        plans.create(admin, companyId, Map.of("playbook", customWithAuto()));
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now().plusDays(10))).isEqualTo(2);
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now().plusDays(10))).isZero();
        org.mockito.Mockito.verify(email, org.mockito.Mockito.times(1)).sendHtmlEmailForWorkspace(org.mockito.ArgumentMatchers.eq(workspaceId), org.mockito.ArgumentMatchers.eq(memberEmail), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.contains("Send usage summary"), org.mockito.ArgumentMatchers.any());
    }

    @Test void aFailedEmailIsRecordedAsFailedNotDone() {
        CrmCompany c = mongoTemplate.findById(companyId, CrmCompany.class); c.setOwnerEmail(memberEmail); mongoTemplate.save(c);
        org.mockito.Mockito.doThrow(new RuntimeException("smtp down")).when(email).sendHtmlEmailForWorkspace(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        plans.create(admin, companyId, Map.of("playbook", customWithAuto()));
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now().plusDays(10))).isEqualTo(1);   // only the follow-up counts
        assertThat(plans.forCompany(admin, companyId).get(0).getSteps().get(1).getAutoResult()).startsWith("FAILED");
    }

    @Test void aCompanyWithoutAnOwnerGetsNoFollowUpAddressedToNobody() {
        CrmCompany c = mongoTemplate.findById(companyId, CrmCompany.class); c.setOwnerEmail(null); mongoTemplate.save(c);
        plans.create(admin, companyId, Map.of("playbook", customWithAuto()));
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now())).isZero();
        assertThat(mongoTemplate.findAll(CrmActivity.class)).isEmpty();
        assertThat(plans.forCompany(admin, companyId).get(0).getSteps().get(0).getAutoResult()).startsWith("SKIPPED");
    }

    @Test void theRecommendationScoreAloneStartsACustomPlaybookOnceAndDeletingItSwitchesTheSettingOff() {
        String key = customWithAuto();
        plans.saveSurveyTrigger(admin, Map.of("playbook", key, "csatAtMost", 2, "npsAtMost", 6));
        deskPlus.csatAnswer(ticketWithToken("tok-nps-ffffffffffffffffffff"), Map.of("score", 5, "nps", 2));   // satisfied, but unlikely to recommend
        assertThat(plans.forCompany(admin, companyId)).hasSize(1);
        assertThat(plans.forCompany(admin, companyId).get(0).getPlaybook()).isEqualTo(key);
        deskPlus.csatAnswer(ticketWithToken("tok-nps-gggggggggggggggggggg"), Map.of("score", 1, "nps", 0));
        assertThat(plans.forCompany(admin, companyId)).as("a second poor answer does not start a second plan").hasSize(1);
        plans.removeCustomPlaybook(admin, key.substring("CUSTOM:".length()));
        assertThat(plans.surveyTrigger(admin).get("playbook")).isNull();
    }

    @Test void manyPoorAnswersAtTheSameMomentStartExactlyOnePlan() throws Exception {
        plans.saveSurveyTrigger(admin, Map.of("playbook", "at_risk", "csatAtMost", 2, "npsAtMost", 6));
        CrmTicket t = new CrmTicket(); t.setOrganizationId(workspaceId); t.setCompanyId(companyId); t.setSubject("x"); t = mongoTemplate.save(t);
        final CrmTicket tk = t;
        var pool = java.util.concurrent.Executors.newFixedThreadPool(8); var go = new java.util.concurrent.CountDownLatch(1);
        java.util.List<java.util.concurrent.Future<?>> fs = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) fs.add(pool.submit(() -> { go.await(); plans.onSurveyAnswer(tk, 1, -1); return null; }));
        go.countDown(); for (var f : fs) f.get(); pool.shutdown();
        assertThat(plans.forCompany(admin, companyId)).hasSize(1);
        assertThat(mongoTemplate.findAll(org.bson.Document.class, "crm_survey_plan_claims")).as("no claim left behind").isEmpty();
    }

    @Test void editsCanClearEditableFieldsAndAStepSentWithoutItsIdKeepsWhatTheSystemRecorded() {
        String key = playbookWith(java.util.List.of(Map.of("text", "Open a ticket", "days", 0, "auto", "CREATE_TICKET", "autoArg", "LOW")));
        CrmSuccessPlan p = plans.create(admin, companyId, Map.of("playbook", key, "goal", "Keep them", "targetDate", LocalDate.now().plusDays(30).toString()));
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now())).isEqualTo(1);
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("goal", null); body.put("targetDate", null);
        body.put("steps", java.util.List.of(new java.util.LinkedHashMap<>(Map.of("text", "Open a ticket", "auto", "CREATE_TICKET", "autoArg", "LOW", "done", false))));   // no id, as a script might send it
        plans.update(admin, p.getId(), body);
        CrmSuccessPlan after = mongoTemplate.findById(p.getId(), CrmSuccessPlan.class);
        assertThat(after.getGoal()).isNull(); assertThat(after.getTargetDate()).isNull();
        assertThat(after.getSteps().get(0).getAutoRanAt()).isNotNull();
        assertThat(plans.runDueSteps(workspaceId, LocalDate.now().plusDays(3))).isZero();
        assertThat(mongoTemplate.findAll(CrmTicket.class)).hasSize(1);
    }
}
