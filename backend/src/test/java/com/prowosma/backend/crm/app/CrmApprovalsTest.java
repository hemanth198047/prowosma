package com.prowosma.backend.crm.app;

import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.core.CrmRole;
import com.prowosma.backend.crm.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

/** A rule can ask people to approve, one after the other, and what comes after that step waits for the last yes. */
class CrmApprovalsTest extends ProwosmaTestBase {
    @Autowired CrmAutomation automation;
    @Autowired CrmApprovals approvals;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.prowosma.backend.service.EmailService email;
    CrmContext.Ctx admin, a1, a2, outsider;

    @BeforeEach void setUp() {
        for (String c : new String[]{"crm_leads", "crm_automation_rules", "crm_automation_runs", "crm_approval_requests"}) mongoTemplate.dropCollection(c);
        if (teamMemberRepository.findAllByEmailAndOrganizationId("second@test.com", workspaceId).isEmpty()) {
            com.prowosma.backend.model.TeamMember t = new com.prowosma.backend.model.TeamMember(); t.setName("Second"); t.setEmail("second@test.com"); t.setOrganizationId(workspaceId); teamMemberRepository.save(t);
        }
        admin = new CrmContext.Ctx(workspaceId, ownerEmail, CrmRole.CRM_ADMIN);
        a1 = new CrmContext.Ctx(workspaceId, "second@test.com", CrmRole.SALES_MANAGER);
        a2 = new CrmContext.Ctx(workspaceId, memberEmail, CrmRole.SALES_MANAGER);
        outsider = new CrmContext.Ctx(workspaceId, "someone@else.test", CrmRole.SALES_MANAGER);
        org.mockito.Mockito.when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(true);
    }

    private CrmAutomationRule rule(String approvers) {
        return automation.create(admin, Map.of("name", "Big lead check", "event", "LEAD_CREATED", "enabled", true, "conditions", List.of(),
                "actions", List.of(Map.of("type", "REQUEST_APPROVAL", "params", Map.of("approvers", approvers, "title", "Check this lead")), Map.of("type", "ADD_TAG", "params", Map.of("tag", "approved-lead")))));
    }
    private CrmLead lead() {
        CrmLead l = new CrmLead(); l.setId("lead-1"); l.setOrganizationId(workspaceId); l.setDisplayName("Acme"); l.setStatus("NEW"); l.setCreatedAt(Instant.now()); l.setUpdatedAt(Instant.now());
        return mongoTemplate.save(l);
    }
    private CrmApprovalRequest only() { return mongoTemplate.findAll(CrmApprovalRequest.class).get(0); }

    @Test void approversDecideInOrderAndTheWaitingActionRunsOnceAtTheEnd() {
        rule("second@test.com, " + memberEmail);
        CrmLead l = lead();
        automation.fire(admin, "LEAD_CREATED", "LEAD", l.getId(), l);
        CrmApprovalRequest r = only();
        assertThat(r.getStatus()).isEqualTo("PENDING");
        assertThat(mongoTemplate.findById("lead-1", CrmLead.class).getTags()).as("nothing waiting has run yet").doesNotContain("approved-lead");
        assertThat(approvals.list(a1, true)).hasSize(1);
        assertThat(approvals.list(a2, true)).as("not the second person's turn yet").isEmpty();
        assertThatThrownBy(() -> approvals.decide(a2, r.getId(), "APPROVE", null)).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> approvals.decide(outsider, r.getId(), "APPROVE", null)).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> approvals.decide(admin.equals(a1) ? a1 : a1, r.getId(), "MAYBE", null)).isInstanceOf(CrmException.class);
        approvals.decide(a1, r.getId(), "APPROVE", "fine by me");
        assertThat(only().getCurrentStep()).isEqualTo(1);
        assertThat(mongoTemplate.findById("lead-1", CrmLead.class).getTags()).doesNotContain("approved-lead");
        assertThat(approvals.list(a2, true)).hasSize(1);
        assertThatThrownBy(() -> approvals.decide(a1, r.getId(), "APPROVE", null)).as("the first person cannot decide again").isInstanceOf(CrmException.class);
        CrmApprovalRequest done = approvals.decide(a2, r.getId(), "APPROVE", null);
        assertThat(done.getStatus()).isEqualTo("APPROVED");
        assertThat(mongoTemplate.findById("lead-1", CrmLead.class).getTags()).contains("approved-lead");
        assertThat(done.getOutcome()).contains("added tag");
        assertThatThrownBy(() -> approvals.decide(a2, r.getId(), "APPROVE", null)).as("a finished approval cannot be decided again").isInstanceOf(CrmException.class);
        verify(email, atLeastOnce()).sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString());
        assertThat(mongoTemplate.find(new Query(), CrmAutomationRun.class)).extracting(CrmAutomationRun::getMessage).anyMatch(m -> m.contains("to approve"));
    }

    @Test void aRejectionEndsItAndTheWaitingActionNeverRuns() {
        rule("second@test.com," + memberEmail);
        CrmLead l = lead();
        automation.fire(admin, "LEAD_CREATED", "LEAD", l.getId(), l);
        CrmApprovalRequest r = only();
        CrmApprovalRequest res = approvals.decide(a1, r.getId(), "REJECT", "no");
        assertThat(res.getStatus()).isEqualTo("REJECTED");
        assertThat(mongoTemplate.findById("lead-1", CrmLead.class).getTags()).doesNotContain("approved-lead");
        assertThatThrownBy(() -> approvals.decide(a2, r.getId(), "APPROVE", null)).isInstanceOf(CrmException.class);
    }

    @Test void anAdministratorCanCancelButNeverDecideForSomeoneAndRulesNeedRealMembers() {
        rule(memberEmail);
        CrmLead l = lead();
        automation.fire(admin, "LEAD_CREATED", "LEAD", l.getId(), l);
        CrmApprovalRequest r = only();
        assertThatThrownBy(() -> approvals.decide(admin, r.getId(), "APPROVE", null)).as("owner is not the approver").isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> approvals.cancel(a2, r.getId())).isInstanceOf(CrmException.class);
        assertThat(approvals.cancel(admin, r.getId()).getStatus()).isEqualTo("CANCELLED");
        assertThatThrownBy(() -> approvals.decide(a2, r.getId(), "APPROVE", null)).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> rule("nobody@nowhere.test")).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> rule("not-an-email")).isInstanceOf(CrmException.class);
        assertThat(approvals.list(a1, false)).as("a person who is not an approver and not an admin sees nothing").isEmpty();
        assertThat(approvals.list(admin, false)).hasSize(1);
    }

    @Test void aRuleFiringAgainOnTheSameRecordDoesNotAskTwiceWhileOneIsWaiting() {
        rule("second@test.com");
        CrmLead l = lead();
        automation.fire(admin, "LEAD_CREATED", "LEAD", l.getId(), l);
        automation.fire(admin, "LEAD_CREATED", "LEAD", l.getId(), l);
        assertThat(mongoTemplate.findAll(CrmApprovalRequest.class)).hasSize(1);
        approvals.decide(a1, only().getId(), "APPROVE", null);
        automation.fire(admin, "LEAD_CREATED", "LEAD", l.getId(), l);
        assertThat(mongoTemplate.findAll(CrmApprovalRequest.class)).as("once decided, a new event may ask again").hasSize(2);
    }

    @Test void ifTheRecordIsGoneByTheFinalYesTheOutcomeSaysSoAndIsNotLeftRunning() {
        rule("second@test.com");
        CrmLead l = lead();
        automation.fire(admin, "LEAD_CREATED", "LEAD", l.getId(), l);
        mongoTemplate.remove(l);
        CrmApprovalRequest done = approvals.decide(a1, only().getId(), "APPROVE", null);
        assertThat(done.getStatus()).isEqualTo("APPROVED");
        assertThat(done.getOutcome()).contains("failed").doesNotContain("RUNNING");
        assertThat(mongoTemplate.findAll(CrmApprovalRequest.class).get(0).getOutcome()).contains("failed");
    }

    @Test void aPersonWhoOnlyApprovesReachesTheirApprovalOverHttpAndStrangersSeeNothing() throws Exception {
        rule(memberEmail);
        CrmLead l = lead();
        automation.fire(admin, "LEAD_CREATED", "LEAD", l.getId(), l);
        String id = only().getId();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/crm/approvals?mine=true").header("Authorization", authHeader(memberToken())).header("X-Workspace-Id", workspaceId))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].id").value(id))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].recordName").value("Acme"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].facts").doesNotExist());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/crm/approvals/" + id + "/decision").header("Authorization", authHeader(memberToken())).header("X-Workspace-Id", workspaceId).contentType("application/json").content("{\"decision\":\"APPROVE\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status").value("APPROVED"));
        assertThat(approvals.list(outsider, false)).isEmpty();
    }

    private CrmAutomationRule ruleWith(Map<String, String> params) {
        return automation.create(admin, Map.of("name", "Timed check", "event", "LEAD_CREATED", "enabled", true, "conditions", List.of(), "actions", List.of(Map.of("type", "REQUEST_APPROVAL", "params", params), Map.of("type", "ADD_TAG", "params", Map.of("tag", "approved-lead")))));
    }
    private String lastLinkTokenTo(String to) {
        org.mockito.ArgumentCaptor<String> body = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(email, atLeastOnce()).sendHtmlEmailForWorkspace(anyString(), org.mockito.ArgumentMatchers.eq(to), any(), anyString(), body.capture());
        String found = null;
        for (String b : body.getAllValues()) { var m = java.util.regex.Pattern.compile("/approve/([A-Za-z0-9_-]+)").matcher(b); while (m.find()) found = m.group(1); }
        return found;
    }

    @Test void anApprovalWithADeadlineRemindsTheApproverOnceWhenItRunsPastAndShowsItAsOverdue() {
        assertThatThrownBy(() -> ruleWith(Map.of("approvers", "second@test.com", "deadlineHours", "0"))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> ruleWith(Map.of("approvers", "second@test.com", "deadlineHours", "9999"))).isInstanceOf(CrmException.class);
        ruleWith(Map.of("approvers", "second@test.com", "title", "Timed", "deadlineHours", "24"));
        CrmLead l = lead(); automation.fire(admin, "LEAD_CREATED", "LEAD", l.getId(), l);
        CrmApprovalRequest r = only();
        assertThat(r.getDeadlineHours()).isEqualTo(24); assertThat(r.getSteps().get(0).getAskedAt()).isNotNull();
        assertThat(approvals.list(a1, true).get(0).isOverdue()).isFalse(); assertThat(approvals.list(a1, true).get(0).getDueAt()).isNotNull();
        assertThat(approvals.remindOverdue(Instant.now())).isZero();
        assertThat(approvals.remindOverdue(Instant.now().plusSeconds(25 * 3600))).isEqualTo(1);
        verify(email, atLeastOnce()).sendHtmlEmailForWorkspace(anyString(), org.mockito.ArgumentMatchers.eq("second@test.com"), any(), org.mockito.ArgumentMatchers.startsWith("Reminder, approval needed"), anyString());
        assertThat(approvals.remindOverdue(Instant.now().plusSeconds(50 * 3600))).as("reminded once").isZero();
        mongoTemplate.updateFirst(org.springframework.data.mongodb.core.query.Query.query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(r.getId())), new org.springframework.data.mongodb.core.query.Update().set("steps.0.askedAt", Instant.now().minusSeconds(30 * 3600)), CrmApprovalRequest.class);
        assertThat(approvals.list(a1, true).get(0).isOverdue()).isTrue();
        approvals.decide(a1, r.getId(), "APPROVE", null);
        assertThat(approvals.remindOverdue(Instant.now().plusSeconds(99 * 3600))).as("nothing is waiting any more").isZero();
    }

    @Test void anApproverCanHandTheirApprovalsToAColleagueForAWhileAndTheDecisionRecordsWhoMadeIt() {
        rule("second@test.com");
        CrmLead l = lead(); automation.fire(admin, "LEAD_CREATED", "LEAD", l.getId(), l);
        String id = only().getId();
        String today = java.time.LocalDate.now().toString(), later = java.time.LocalDate.now().plusDays(3).toString();
        assertThatThrownBy(() -> approvals.setCover(a1, Map.of("coverEmail", "stranger@else.test", "from", today, "to", later))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> approvals.setCover(a1, Map.of("coverEmail", "second@test.com", "from", today, "to", later))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> approvals.setCover(a1, Map.of("coverEmail", memberEmail, "from", today, "to", java.time.LocalDate.now().plusDays(200).toString()))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> approvals.setCover(a1, Map.of("coverEmail", memberEmail, "from", "soon", "to", later))).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> approvals.decide(a2, id, "APPROVE", null)).as("not covering yet").isInstanceOf(CrmException.class);
        approvals.setCover(a1, Map.of("coverEmail", memberEmail, "from", today, "to", later));
        assertThat(approvals.myCover(a1).get("coverEmail")).isEqualTo(memberEmail);
        assertThat(approvals.list(a2, true)).hasSize(1); assertThat(approvals.list(a2, true).get(0).getCoveredBy()).isEqualTo(memberEmail);
        assertThatThrownBy(() -> approvals.decide(outsider, id, "APPROVE", null)).isInstanceOf(CrmException.class);
        CrmApprovalRequest done = approvals.decide(a2, id, "APPROVE", "covering");
        assertThat(done.getStatus()).isEqualTo("APPROVED");
        assertThat(done.getSteps().get(0).getDecidedBy()).isEqualTo(memberEmail); assertThat(done.getSteps().get(0).getDecidedVia()).isEqualTo("COVER");
        assertThat(mongoTemplate.findAll(com.prowosma.backend.crm.model.CrmAuditEvent.class).stream().anyMatch(e -> String.valueOf(e.getChanges()).contains("onBehalfOf"))).isTrue();
    }

    @Test void coverEndsWhenClearedOrWhenItsLastDayHasPassed() {
        rule("second@test.com");
        CrmLead l = lead(); automation.fire(admin, "LEAD_CREATED", "LEAD", l.getId(), l);
        String id = only().getId();
        approvals.setCover(a1, Map.of("coverEmail", memberEmail, "from", java.time.LocalDate.now().toString(), "to", java.time.LocalDate.now().plusDays(1).toString()));
        approvals.clearCover(a1);
        assertThatThrownBy(() -> approvals.decide(a2, id, "APPROVE", null)).isInstanceOf(CrmException.class);
        mongoTemplate.save(new org.bson.Document("_id", workspaceId + ":second@test.com").append("organizationId", workspaceId).append("email", "second@test.com").append("coverEmail", memberEmail).append("from", java.time.LocalDate.now().minusDays(9).toString()).append("to", java.time.LocalDate.now().minusDays(2).toString()), "crm_approval_cover");
        assertThat(approvals.list(a2, true)).isEmpty();
        assertThatThrownBy(() -> approvals.decide(a2, id, "APPROVE", null)).isInstanceOf(CrmException.class);
    }

    @Test void anApproverCanDecideFromTheEmailedLinkOnceAndOnlyForTheirOwnStep() {
        rule("second@test.com, " + memberEmail);
        CrmLead l = lead(); automation.fire(admin, "LEAD_CREATED", "LEAD", l.getId(), l);
        String id = only().getId();
        String tok = lastLinkTokenTo("second@test.com");
        assertThat(tok).isNotBlank();
        assertThat(mongoTemplate.findAll(CrmApprovalRequest.class).get(0).getSteps().get(0).getTokenHash()).as("only a fingerprint is stored").isNotEqualTo(tok).hasSize(64);
        Map<String, Object> view = approvals.linkView(tok);
        assertThat(view.get("title")).isEqualTo("Check this lead"); assertThat(view.get("record")).isEqualTo("Acme"); assertThat(view.get("approver")).isEqualTo("second@test.com"); assertThat(view.get("step")).isEqualTo(1);
        assertThat(only().getStatus()).as("looking at the link decides nothing").isEqualTo("PENDING");
        assertThatThrownBy(() -> approvals.linkView("not-a-real-token-at-all-xxxxxxxxxxxx")).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> approvals.linkDecide(tok, "MAYBE", null)).isInstanceOf(CrmException.class);
        assertThat(approvals.linkDecide(tok, "APPROVE", "ok from my phone").get("status")).isEqualTo("PENDING");      // the next person is still to decide
        CrmApprovalRequest r = only();
        assertThat(r.getCurrentStep()).isEqualTo(1); assertThat(r.getSteps().get(0).getDecidedVia()).isEqualTo("LINK"); assertThat(r.getSteps().get(0).getDecidedBy()).isEqualTo("second@test.com"); assertThat(r.getSteps().get(0).getTokenHash()).isNull();
        assertThatThrownBy(() -> approvals.linkDecide(tok, "REJECT", null)).as("the link is used up").isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> approvals.linkView(tok)).isInstanceOf(CrmException.class);
        String second = lastLinkTokenTo(memberEmail);
        assertThat(second).isNotBlank().isNotEqualTo(tok);
        assertThat(approvals.linkDecide(second, "APPROVE", null).get("status")).isEqualTo("APPROVED");
        assertThat(mongoTemplate.findById("lead-1", CrmLead.class).getTags()).contains("approved-lead");
    }

    @Test void aLinkThatHasExpiredOrWasReplacedByAReminderDoesNothing() {
        ruleWith(Map.of("approvers", "second@test.com", "deadlineHours", "1"));
        CrmLead l = lead(); automation.fire(admin, "LEAD_CREATED", "LEAD", l.getId(), l);
        String first = lastLinkTokenTo("second@test.com");
        assertThat(approvals.remindOverdue(Instant.now().plusSeconds(2 * 3600))).isEqualTo(1);
        String fresh = lastLinkTokenTo("second@test.com");
        assertThat(fresh).isNotEqualTo(first);
        assertThatThrownBy(() -> approvals.linkView(first)).as("the reminder's link replaces the first").isInstanceOf(CrmException.class);
        mongoTemplate.updateFirst(org.springframework.data.mongodb.core.query.Query.query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(only().getId())), new org.springframework.data.mongodb.core.query.Update().set("steps.0.tokenExpiresAt", Instant.now().minusSeconds(60)), CrmApprovalRequest.class);
        assertThatThrownBy(() -> approvals.linkDecide(fresh, "APPROVE", null)).isInstanceOf(CrmException.class);
        assertThat(only().getStatus()).isEqualTo("PENDING");
    }

    @Test void aLinkStopsWorkingOnceItsPersonHasLeftTheWorkspaceAndTheCoverIsNeverGivenOne() {
        rule("second@test.com, " + memberEmail);
        CrmLead l = lead(); automation.fire(admin, "LEAD_CREATED", "LEAD", l.getId(), l);
        String tok = lastLinkTokenTo("second@test.com");
        assertThat(approvals.linkView(tok).get("approver")).isEqualTo("second@test.com");
        teamMemberRepository.deleteAll(teamMemberRepository.findAllByEmailAndOrganizationId("second@test.com", workspaceId));
        assertThatThrownBy(() -> approvals.linkView(tok)).isInstanceOf(CrmException.class);
        assertThatThrownBy(() -> approvals.linkDecide(tok, "APPROVE", null)).isInstanceOf(CrmException.class);
        assertThat(only().getStatus()).isEqualTo("PENDING"); assertThat(only().getCurrentStep()).isZero();
    }

    @Test void theWorkspaceOwnerNeedsNoMemberRowToHaveALinkOrBeChosenAsCover() {
        teamMemberRepository.deleteAll(teamMemberRepository.findAllByEmailAndOrganizationId(ownerEmail, workspaceId));
        rule(ownerEmail);
        CrmLead l = lead(); automation.fire(a2, "LEAD_CREATED", "LEAD", l.getId(), l);      // asked by someone else: nobody approves their own request
        String tok = lastLinkTokenTo(ownerEmail);
        assertThat(tok).isNotBlank();
        assertThat(approvals.linkView(tok).get("approver")).isEqualTo(ownerEmail);
        String today = java.time.LocalDate.now().toString(), later = java.time.LocalDate.now().plusDays(5).toString();
        assertThat(approvals.setCover(a1, Map.of("coverEmail", ownerEmail, "from", today, "to", later)).get("coverEmail")).isEqualTo(ownerEmail);
        assertThat(approvals.linkDecide(tok, "APPROVE", null).get("status")).isEqualTo("APPROVED");
    }
}
