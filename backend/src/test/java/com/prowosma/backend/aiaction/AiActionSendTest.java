package com.prowosma.backend.aiaction;

import com.prowosma.backend.approvals.ApprovalCase;
import com.prowosma.backend.approvals.ApprovalException;
import com.prowosma.backend.approvals.ApprovalHub;
import com.prowosma.backend.crm.app.CrmContext;
import com.prowosma.backend.crm.app.CrmEmailing;
import com.prowosma.backend.crm.app.MailGateway;
import com.prowosma.backend.crm.core.CrmRole;
import com.prowosma.backend.crm.model.CrmLead;
import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.model.User;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** CRM-026: an AI may propose sending one approved template to one lead. Two different humans must approve, it can't be undone, and the normal consent rules still apply. The mail gateway is a fake. */
class AiActionSendTest extends TwoWorkspaceTestBase {
    @Autowired AiActionService ai; @Autowired ApprovalHub hub; @Autowired CrmEmailing emailing;
    @MockitoBean com.prowosma.backend.service.EmailService email;
    @MockitoBean MailGateway mail;
    final String rep = "member@test.com", boss = "boss@test.com";
    CrmContext.Ctx sys;

    void member(String em, String role, String managerId) {
        if (userRepository.findByEmail(em).isEmpty()) { User u = new User(); u.setEmail(em); u.setName(em); u.setPassword("x"); u.setRole("USER"); u.setOrganizationId(workspaceId); userRepository.save(u); }
        if (teamMemberRepository.findAllByEmailAndOrganizationId(em, workspaceId).isEmpty()) { TeamMember t = new TeamMember(); t.setOrganizationId(workspaceId); t.setEmail(em); t.setName(em); t.setRole(role); t.setManagerId(managerId); teamMemberRepository.save(t); }
    }

    @BeforeEach void setUp() {
        for (String c : new String[]{"ai_actions", "ai_action_policy", "ap_cases", "crm_leads", "ap_alternates", "ap_delegations", "crm_email_templates", "crm_email_sends", "crm_email_recipients", "crm_email_settings", "crm_suppressions"}) mongoTemplate.dropCollection(c);
        member(boss, "MEMBER", null);
        String bossId = teamMemberRepository.findAllByEmailAndOrganizationId(boss, workspaceId).get(0).getId();
        TeamMember r = teamMemberRepository.findAllByEmailAndOrganizationId(rep, workspaceId).get(0); r.setManagerId(bossId); teamMemberRepository.save(r);
        when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(true);
        reset(mail); when(mail.send(anyString(), any(), anyString(), anyString())).thenReturn(true);
        sys = new CrmContext.Ctx(workspaceId, ownerEmail, CrmRole.CRM_ADMIN);
        emailing.saveSettings(sys, Map.of("postalAddress", "Acme Ltd, Chennai"));
    }

    CrmLead lead(String id, boolean consent) {
        CrmLead l = new CrmLead(); l.setId(id); l.setOrganizationId(workspaceId); l.setStatus("WORKING"); l.setDisplayName("Lead " + id); l.setEmail(id + "@c.test"); l.setMarketingConsent(consent);
        l.setOwnerEmail(rep); l.setCreatedAt(Instant.now()); l.setUpdatedAt(Instant.now()); return mongoTemplate.save(l);
    }
    String template() { return emailing.saveTemplate(sys, null, Map.of("name", "T" + UUID.randomUUID().toString().substring(0, 6), "subject", "Hi {{firstName}}", "blocks", List.of(Map.of("type", "TEXT", "text", "Hello {{name}}")))).getId(); }
    Map<String, Object> body(String tid, String... ids) { return Map.of("type", "crm.lead.send_email", "justification", "The lead asked for our brochure on today's call.", "params", Map.of("ids", List.of(ids), "templateId", tid)); }
    ApprovalCase theCase(AiAction a) { return hub.detail(workspaceId, ownerEmail, a.getApprovalId()); }
    void approveBoth(AiAction a) {
        ApprovalCase c = theCase(a);
        hub.decide(workspaceId, c.getStages().get(0).getApprovers().get(0).getEmail(), c.getId(), "APPROVE", null, null);
        verifyNoInteractions(mail);
        hub.decide(workspaceId, c.getStages().get(1).getApprovers().get(0).getEmail(), c.getId(), "APPROVE", null, null);
    }

    @Test void twoDifferentHumansApproveThenExactlyOneMailGoesAndItCannotBeUndone() {
        lead("a", true); String t = template();
        policy(Map.of("actions", Map.of("crm.lead.send_email", Map.of("level", 2))));     // an administrator tries to lower it: the floor stays at 4
        AiAction a = ai.propose(workspaceId, rep, body(t, "a"));
        assertThat(a.getLevel()).isEqualTo(4); assertThat(a.getStatus()).isEqualTo("AWAITING_APPROVAL");
        assertThat(theCase(a).getStages()).hasSize(2);
        verifyNoInteractions(mail);
        approveBoth(a);
        verify(mail, times(1)).send(eq("a@c.test"), any(), eq("Hi Lead"), anyString());
        AiAction done = mongoTemplate.findById(a.getId(), AiAction.class);
        assertThat(done.getStatus()).isEqualTo("EXECUTED"); assertThat(done.getResult()).contains("a@c.test");
        assertThatThrownBy(() -> ai.rollback(workspaceId, rep, a.getId())).extracting("code").isEqualTo("NOT_UNDOABLE");
    }
    void policy(Map<String, Object> b) { ai.savePolicy(workspaceId, ownerEmail, b); }

    @Test void aLeadWhoHasNotAgreedIsNeverMailedEvenIfEveryoneApproves() {
        lead("b", false); String t = template();
        AiAction a = ai.propose(workspaceId, rep, body(t, "b"));
        approveBoth(a);
        verify(mail, never()).send(anyString(), any(), anyString(), anyString());
        AiAction done = mongoTemplate.findById(a.getId(), AiAction.class);
        assertThat(done.getStatus()).isEqualTo("BLOCKED_POLICY"); assertThat(done.getStatusDetail()).contains("Nothing was sent");
    }

    @Test void aTemplateEditedAfterApprovalIsNotSent() {
        lead("c", true); String t = template();
        AiAction a = ai.propose(workspaceId, rep, body(t, "c"));
        emailing.saveTemplate(sys, t, Map.of("name", "Renamed", "subject", "Different subject", "blocks", List.of(Map.of("type", "TEXT", "text", "New words"))));
        approveBoth(a);
        verify(mail, never()).send(anyString(), any(), anyString(), anyString());
        assertThat(mongoTemplate.findById(a.getId(), AiAction.class).getStatus()).isEqualTo("BLOCKED_CHANGED");
    }

    @Test void onlyOneLeadAndARealTemplateCanBeProposed() {
        lead("d", true); lead("e", true); String t = template();
        assertThatThrownBy(() -> ai.propose(workspaceId, rep, body(t, "d", "e"))).isInstanceOf(ApprovalException.class).hasMessageContaining("one lead at a time");
        assertThatThrownBy(() -> ai.propose(workspaceId, rep, body("no-such-template", "d"))).isInstanceOf(ApprovalException.class).hasMessageContaining("template");
        assertThat(mongoTemplate.findAll(AiAction.class, "ai_actions")).isEmpty();
    }

    @Test void rejectionSendsNothing() {
        lead("f", true); String t = template();
        AiAction a = ai.propose(workspaceId, rep, body(t, "f"));
        ApprovalCase c = theCase(a);
        hub.decide(workspaceId, c.getStages().get(0).getApprovers().get(0).getEmail(), c.getId(), "REJECT", "Not now", null);
        verifyNoInteractions(mail);
        assertThat(mongoTemplate.findById(a.getId(), AiAction.class).getStatus()).isEqualTo("REJECTED");
    }
}
