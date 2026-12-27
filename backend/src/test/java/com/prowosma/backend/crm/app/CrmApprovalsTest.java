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
}
