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
        for (String c : new String[]{"crm_companies", "crm_success_plans", "crm_audit", "crm_playbooks", "crm_activities", "crm_tickets", "crm_success_settings"}) mongoTemplate.dropCollection(c);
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
}
