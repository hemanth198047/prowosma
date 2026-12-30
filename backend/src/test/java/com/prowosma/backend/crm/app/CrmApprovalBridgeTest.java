package com.prowosma.backend.crm.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.ProwosmaTestBase;
import com.prowosma.backend.approvals.ApprovalHub;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.core.CrmRole;
import com.prowosma.backend.crm.model.*;
import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/** CRM approvals in the central inbox: an approver with no CRM access can decide, and the central rules (own request, version, expiry, leaving, lateness) apply. */
class CrmApprovalBridgeTest extends ProwosmaTestBase {
    @Autowired CrmAutomation automation; @Autowired CrmApprovals approvals; @Autowired ApprovalHub hub; @Autowired ObjectMapper om;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.prowosma.backend.service.EmailService email;
    final String viewer = "viewer@test.com";
    CrmContext.Ctx admin, memberCtx;

    @BeforeEach void setUp() {
        for (String c : new String[]{"crm_leads", "crm_automation_rules", "crm_automation_runs", "crm_approval_requests", "ap_alternates", "ap_cases"}) mongoTemplate.dropCollection(c);
        if (userRepository.findByEmail(viewer).isEmpty()) { User u = new User(); u.setEmail(viewer); u.setName("V"); u.setPassword("x"); u.setRole("USER"); userRepository.save(u); }
        TeamMember t = new TeamMember(); t.setOrganizationId(workspaceId); t.setEmail(viewer); t.setName("V"); t.setRole("VIEWER"); teamMemberRepository.save(t);
        admin = new CrmContext.Ctx(workspaceId, ownerEmail, CrmRole.CRM_ADMIN); memberCtx = new CrmContext.Ctx(workspaceId, memberEmail, CrmRole.SALES_MANAGER);
        org.mockito.Mockito.when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(true);
    }

    CrmApprovalRequest ask(CrmContext.Ctx by, String approvers) {
        automation.create(admin, Map.of("name", "Big lead check", "event", "LEAD_CREATED", "enabled", true, "conditions", List.of(),
                "actions", List.of(Map.of("type", "REQUEST_APPROVAL", "params", Map.of("approvers", approvers, "title", "Check this lead", "deadlineHours", "10")), Map.of("type", "ADD_TAG", "params", Map.of("tag", "approved-lead")))));
        CrmLead l = new CrmLead(); l.setId("lead-1"); l.setOrganizationId(workspaceId); l.setDisplayName("Acme"); l.setStatus("NEW"); l.setCreatedAt(Instant.now()); l.setUpdatedAt(Instant.now());
        mongoTemplate.save(l);
        automation.fire(by, "LEAD_CREATED", "LEAD", "lead-1", l);
        return mongoTemplate.findAll(CrmApprovalRequest.class).get(0);
    }
    JsonNode http(String method, String url, String who, String body, int expect) throws Exception {
        var b = "GET".equals(method) ? MockMvcRequestBuilders.get(url) : MockMvcRequestBuilders.post(url);
        b.header("Authorization", authHeader(jwtUtil.generateToken(who))).header("X-Workspace-Id", workspaceId);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        MvcResult r = mvc.perform(b).andReturn(); String s = r.getResponse().getContentAsString();
        assertThat(r.getResponse().getStatus()).as(s).isEqualTo(expect);
        return s.isBlank() ? null : om.readTree(s);
    }

    @Test void anApproverWithNoCrmAccessSeesItInMyApprovalsAndDecidesIt() throws Exception {
        CrmApprovalRequest r = ask(memberCtx, viewer);
        JsonNode in = http("GET", "/api/approvals/inbox", viewer, null, 200);
        assertThat(in).hasSize(1); assertThat(in.get(0).path("source").asText()).isEqualTo("CRM");
        assertThat(in.get(0).path("summary").toString()).contains("Acme").doesNotContain("NEW");      // the name, not the record
        assertThat(in.get(0).has("facts")).isFalse();
        JsonNode d = http("POST", "/api/approvals/crm/" + r.getId() + "/decision", viewer, "{\"decision\":\"APPROVE\"}", 200);
        assertThat(d.path("status").asText()).isEqualTo("APPROVED");
        assertThat(mongoTemplate.findById("lead-1", CrmLead.class).getTags()).contains("approved-lead");
    }

    @Test void nobodyApprovesTheirOwnRequestAndSomeoneElseCannotDecideForThem() {
        CrmApprovalRequest r = ask(memberCtx, memberEmail + "," + viewer);
        assertThatThrownBy(() -> approvals.decideAsApprover(workspaceId, memberEmail, r.getId(), "APPROVE", null)).isInstanceOf(CrmException.class).hasMessageContaining("yourself");
        assertThatThrownBy(() -> approvals.decideAsApprover(workspaceId, viewer, r.getId(), "APPROVE", null)).as("not their turn").isInstanceOf(CrmException.class);
    }

    @Test void ifTheRecordChangedBeforeApprovalNothingRunsAndTheRequestCloses() {
        CrmApprovalRequest r = ask(memberCtx, viewer);
        CrmLead l = mongoTemplate.findById("lead-1", CrmLead.class); l.setStatus("CONTACTED"); mongoTemplate.save(l);   // version moves on
        assertThatThrownBy(() -> approvals.decideAsApprover(workspaceId, viewer, r.getId(), "APPROVE", null)).isInstanceOf(CrmException.class).extracting("code").isEqualTo("RECORD_CHANGED");
        assertThat(mongoTemplate.findById(r.getId(), CrmApprovalRequest.class).getStatus()).isEqualTo("CANCELLED");
        assertThat(mongoTemplate.findById("lead-1", CrmLead.class).getTags()).doesNotContain("approved-lead");
    }

    @Test void anExpiredRequestCannotBeApprovedAndTheSweepClosesIt() {
        CrmApprovalRequest r = ask(memberCtx, viewer);
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("expiresAt", Instant.now().minus(1, ChronoUnit.HOURS)), CrmApprovalRequest.class);
        assertThatThrownBy(() -> approvals.decideAsApprover(workspaceId, viewer, r.getId(), "APPROVE", null)).extracting("code").isEqualTo("EXPIRED");
        assertThat(mongoTemplate.findById(r.getId(), CrmApprovalRequest.class).getStatus()).isEqualTo("EXPIRED");
    }

    @Test void whenTheApproverLeavesTheStepGoesToAnAdministratorAndTheOldLinkDies() {
        CrmApprovalRequest r = ask(memberCtx, viewer);
        hub.reroute(workspaceId, viewer, "left the company");
        CrmApprovalRequest now = mongoTemplate.findById(r.getId(), CrmApprovalRequest.class);
        assertThat(now.getStatus()).isEqualTo("PENDING");
        assertThat(now.getSteps().get(0).getApproverEmail()).isEqualTo(ownerEmail);
        assertThatThrownBy(() -> approvals.decideAsApprover(workspaceId, viewer, r.getId(), "APPROVE", null)).isInstanceOf(CrmException.class);
        assertThat(approvals.decideAsApprover(workspaceId, ownerEmail, r.getId(), "APPROVE", null).getStatus()).isEqualTo("APPROVED");
    }

    @Test void aRequestThatWaitsTwiceItsDeadlineIsAlsoOfferedToSomeoneElse() {
        CrmApprovalRequest r = ask(memberCtx, viewer);
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("steps.0.askedAt", Instant.now().minus(30, ChronoUnit.HOURS)), CrmApprovalRequest.class);
        assertThat(hub.sweep(Instant.now()).get("escalated")).isEqualTo(1);
        assertThat(hub.inbox(workspaceId, ownerEmail)).hasSize(1);
        assertThat(approvals.decideAsApprover(workspaceId, ownerEmail, r.getId(), "APPROVE", null).getStatus()).isEqualTo("APPROVED");
    }
}
