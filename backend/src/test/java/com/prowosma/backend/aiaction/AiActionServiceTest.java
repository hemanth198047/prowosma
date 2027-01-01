package com.prowosma.backend.aiaction;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.approvals.ApprovalCase;
import com.prowosma.backend.approvals.ApprovalException;
import com.prowosma.backend.approvals.ApprovalHub;
import com.prowosma.backend.crm.model.CrmDeal;
import com.prowosma.backend.crm.model.CrmLead;
import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.model.User;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/** Risk-based approval of AI-proposed actions on the central approval engine. */
class AiActionServiceTest extends TwoWorkspaceTestBase {
    @Autowired AiActionService ai; @Autowired ApprovalHub hub; @Autowired ObjectMapper om;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.prowosma.backend.service.EmailService email;
    final String rep = "member@test.com", boss = "boss@test.com", other = "other.rep@test.com";

    void member(String em, String role, String managerId) {
        if (userRepository.findByEmail(em).isEmpty()) { User u = new User(); u.setEmail(em); u.setName(em); u.setPassword("x"); u.setRole("USER"); u.setOrganizationId(workspaceId); userRepository.save(u); }
        if (teamMemberRepository.findAllByEmailAndOrganizationId(em, workspaceId).isEmpty()) { TeamMember t = new TeamMember(); t.setOrganizationId(workspaceId); t.setEmail(em); t.setName(em); t.setRole(role); t.setManagerId(managerId); teamMemberRepository.save(t); }
    }

    @BeforeEach void setUp() {
        for (String c : new String[]{"ai_actions", "ai_action_policy", "ap_cases", "crm_deals", "crm_leads", "ap_alternates", "ap_delegations"}) mongoTemplate.dropCollection(c);
        member(boss, "MEMBER", null); member(other, "MEMBER", null);
        String bossId = teamMemberRepository.findAllByEmailAndOrganizationId(boss, workspaceId).get(0).getId();
        TeamMember r = teamMemberRepository.findAllByEmailAndOrganizationId(rep, workspaceId).get(0); r.setManagerId(bossId); teamMemberRepository.save(r);
        org.mockito.Mockito.when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(true);
    }

    CrmDeal deal(String id, String owner, String amount) {
        CrmDeal d = new CrmDeal(); d.setId(id); d.setOrganizationId(workspaceId); d.setName("Deal " + id); d.setOwnerEmail(owner); d.setAmount(new BigDecimal(amount)); d.setCreatedAt(Instant.now()); d.setUpdatedAt(Instant.now());
        return mongoTemplate.save(d);
    }
    Map<String, Object> body(String type, Object params) { Map<String, Object> b = new LinkedHashMap<>(); b.put("type", type); b.put("params", params); b.put("justification", "The customer asked for this change on a call today."); return b; }
    Map<String, Object> nextStep(String text, String... ids) { return Map.of("ids", List.of(ids), "changes", Map.of("nextStep", text)); }
    CrmDeal fresh(String id) { return mongoTemplate.findById(id, CrmDeal.class); }
    AiAction act(String id) { return mongoTemplate.findById(id, AiAction.class); }
    void policy(Map<String, Object> b) { ai.savePolicy(workspaceId, ownerEmail, b); }
    ApprovalCase theCase(AiAction a) { return hub.detail(workspaceId, ownerEmail, a.getApprovalId()); }

    // ── level 1 ──────────────────────────────────────────────────────────────
    @Test void level1ReadOnlyAndDraftingRunAtOnceWithinTheirRights() {
        deal("d1", rep, "100");
        AiAction s = ai.propose(workspaceId, rep, body("crm.deal.read_summary", Map.of("ids", List.of("d1"))));
        assertThat(s.getStatus()).isEqualTo("EXECUTED"); assertThat(s.getLevel()).isEqualTo(1); assertThat(s.getResult()).contains("Deal d1");
        AiAction d = ai.propose(workspaceId, rep, body("crm.draft.text", Map.of("text", "Hello Acme")));
        assertThat(d.getStatus()).isEqualTo("EXECUTED"); assertThat(d.getResult()).isEqualTo("Hello Acme");
        assertThat(mongoTemplate.findAll(ApprovalCase.class, "ap_cases")).isEmpty();
    }

    @Test void level1WaitsForApprovalIfAdministratorsTurnAutoRunOff() {
        policy(Map.of("autoExecuteReadOnly", false));
        AiAction d = ai.propose(workspaceId, rep, body("crm.draft.text", Map.of("text", "Hello")));
        assertThat(d.getStatus()).isEqualTo("AWAITING_APPROVAL");
    }

    // ── blocked ──────────────────────────────────────────────────────────────
    @Test void unknownAndProhibitedActionsNeverRunAndAreRecorded() {
        for (String type : new String[]{"crm.something.new", "crm.record.delete", "approval.decide", "ai.policy.update", "user.grant_role", "payment.release"})
            assertThatThrownBy(() -> ai.propose(workspaceId, rep, body(type, Map.of("ids", List.of("d1"))))).isInstanceOf(ApprovalException.class).extracting("code").isEqualTo("ACTION_BLOCKED");
        assertThat(mongoTemplate.findAll(AiAction.class, "ai_actions")).hasSize(6).allSatisfy(a -> assertThat(a.getStatus()).isEqualTo("BLOCKED"));
        assertThatThrownBy(() -> policy(Map.of("actions", Map.of("crm.record.delete", Map.of("enabled", true, "level", 2))))).hasMessageContaining("prohibited");
        assertThatThrownBy(() -> policy(Map.of("actions", Map.of("made.up", Map.of("level", 1))))).hasMessageContaining("Unknown");
    }

    @Test void aSwitchedOffTypeIsBlocked() {
        deal("d1", rep, "100");
        policy(Map.of("actions", Map.of("crm.deal.update_fields", Map.of("enabled", false))));
        assertThatThrownBy(() -> ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("x", "d1")))).extracting("code").isEqualTo("ACTION_BLOCKED");
    }

    // ── level 2 ──────────────────────────────────────────────────────────────
    @Test void level2ChangeShowsTheExactDiffAndTheRequesterCanConfirmItThenUndoIt() {
        CrmDeal d = deal("d1", rep, "100"); d.setNextStep("Call"); mongoTemplate.save(d);
        AiAction a = ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("Send the revised quote", "d1")));
        assertThat(a.getLevel()).isEqualTo(2); assertThat(a.getStatus()).isEqualTo("AWAITING_APPROVAL");
        assertThat(a.getPreview().toString()).contains("Call").contains("Send the revised quote").contains("reversible=true");
        ApprovalCase c = theCase(a);
        assertThat(c.isProposedByAi()).isTrue(); assertThat(c.isSelfApprovalAllowed()).isTrue();
        assertThat(c.getSummary().toString()).contains("Why").contains("Send the revised quote");
        assertThat(fresh("d1").getNextStep()).as("nothing changes before approval").isEqualTo("Call");
        hub.decide(workspaceId, rep, c.getId(), "APPROVE", null, null);
        AiAction done = act(a.getId());
        assertThat(done.getStatus()).isEqualTo("EXECUTED"); assertThat(fresh("d1").getNextStep()).isEqualTo("Send the revised quote");
        assertThat(done.getApplied().get(0).get("previous").toString()).contains("Call");
        ai.rollback(workspaceId, rep, a.getId());
        assertThat(fresh("d1").getNextStep()).isEqualTo("Call"); assertThat(act(a.getId()).getStatus()).isEqualTo("ROLLED_BACK");
        assertThatThrownBy(() -> ai.rollback(workspaceId, rep, a.getId())).extracting("code").isEqualTo("NOT_UNDOABLE");
    }

    @Test void theRecordOwnerCanConfirmALevel2ChangeAndSomeoneElseCannot() {
        deal("d1", other, "100");
        AiAction a = ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("Follow up", "d1")));
        assertThatThrownBy(() -> hub.decide(workspaceId, boss, theCase(a).getId(), "APPROVE", null, null)).extracting("code").isEqualTo("NOT_YOUR_TURN");
        hub.decide(workspaceId, other, theCase(a).getId(), "APPROVE", null, null);
        assertThat(act(a.getId()).getStatus()).isEqualTo("EXECUTED");
    }

    @Test void undoIsRefusedWhenSomebodyChangedTheRecordSince() {
        deal("d1", rep, "100");
        AiAction a = ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("Follow up", "d1")));
        hub.decide(workspaceId, rep, theCase(a).getId(), "APPROVE", null, null);
        CrmDeal d = fresh("d1"); d.setDescription("edited by a person"); mongoTemplate.save(d);
        assertThatThrownBy(() -> ai.rollback(workspaceId, rep, a.getId())).extracting("code").isEqualTo("CHANGED_SINCE");
        assertThat(fresh("d1").getNextStep()).isEqualTo("Follow up");
    }

    // ── level 3 ──
    @Test void theSizeOfTheChangeCountsNotOnlyTheNewAmount() {
        deal("d1", rep, "5000");
        policy(Map.of("actions", Map.of("crm.deal.update_fields", Map.of("monetaryThreshold", 1000))));
        AiAction drop = ai.propose(workspaceId, rep, body("crm.deal.update_fields", Map.of("ids", List.of("d1"), "changes", Map.of("amount", 200))));   // below the threshold, but it moves the value by 4,800
        assertThat(drop.getLevel()).isEqualTo(3);
        AiAction nudge = ai.propose(workspaceId, rep, body("crm.deal.update_fields", Map.of("ids", List.of("d1"), "changes", Map.of("amount", 5400))));   // above the threshold but a small move
        assertThat(nudge.getLevel()).isEqualTo(3);   // still caught by the absolute rule
    }
    @Test void aLargeAmountRaisesItToLevel3AndOnlyTheManagerCanApprove() {
        deal("d1", rep, "100");
        policy(Map.of("actions", Map.of("crm.deal.update_fields", Map.of("monetaryThreshold", 1000))));
        AiAction small = ai.propose(workspaceId, rep, body("crm.deal.update_fields", Map.of("ids", List.of("d1"), "changes", Map.of("amount", 500))));
        assertThat(small.getLevel()).isEqualTo(2);
        AiAction big = ai.propose(workspaceId, rep, body("crm.deal.update_fields", Map.of("ids", List.of("d1"), "changes", Map.of("amount", 5000))));
        assertThat(big.getLevel()).isEqualTo(3);
        ApprovalCase c = theCase(big); assertThat(c.isSelfApprovalAllowed()).isFalse();
        assertThat(c.getStages().get(0).getApprovers()).extracting(ApprovalCase.Approver::getEmail).containsExactly(boss);
        assertThatThrownBy(() -> hub.decide(workspaceId, rep, c.getId(), "APPROVE", null, null)).isInstanceOf(ApprovalException.class);      // the person it's for can't approve level 3
        hub.decide(workspaceId, boss, c.getId(), "APPROVE", "ok", null);
        assertThat(fresh("d1").getAmount()).isEqualByComparingTo("5000");
    }

    @Test void bulkChangesAboveTheLimitNeedAManagerAndHugeOnesAreNeverProposed() {
        List<String> ids = new ArrayList<>(); for (int i = 0; i < 30; i++) { deal("b" + i, rep, "10"); ids.add("b" + i); }
        AiAction a = ai.propose(workspaceId, rep, body("crm.deal.bulk_update", Map.of("ids", ids.subList(0, 3), "changes", Map.of("nextStep", "x"))));
        assertThat(a.getLevel()).isEqualTo(3);
        AiAction b = ai.propose(workspaceId, rep, body("crm.deal.bulk_update", Map.of("ids", ids, "changes", Map.of("nextStep", "y"))));
        assertThat(b.getLevel()).isEqualTo(3);
        policy(Map.of("bulkLimit", 2, "actions", Map.of("crm.deal.bulk_update", Map.of("level", 3))));
        List<String> many = new ArrayList<>(); for (int i = 0; i < 201; i++) many.add("m" + i);
        assertThatThrownBy(() -> ai.propose(workspaceId, rep, body("crm.deal.bulk_update", Map.of("ids", many, "changes", Map.of("nextStep", "z"))))).extracting("code").isEqualTo("ACTION_BLOCKED");
    }

    // ── level 4 ──────────────────────────────────────────────────────────────
    @Test void level4NeedsTwoDifferentHumansInOrder() {
        deal("d1", rep, "100");
        policy(Map.of("actions", Map.of("crm.deal.update_fields", Map.of("level", 4))));
        AiAction a = ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("Renegotiate", "d1")));
        ApprovalCase c = theCase(a);
        assertThat(c.getStages()).hasSize(2);
        String first = c.getStages().get(0).getApprovers().get(0).getEmail(), second = c.getStages().get(1).getApprovers().get(0).getEmail();
        assertThat(first).isNotEqualTo(second);
        assertThatThrownBy(() -> hub.decide(workspaceId, second, c.getId(), "APPROVE", null, null)).extracting("code").isEqualTo("NOT_YOUR_TURN");
        hub.decide(workspaceId, first, c.getId(), "APPROVE", null, null);
        assertThat(fresh("d1").getNextStep()).as("one approval is not enough").isNull();
        hub.decide(workspaceId, second, c.getId(), "APPROVE", null, null);
        assertThat(fresh("d1").getNextStep()).isEqualTo("Renegotiate");
    }

    // ── bound to the exact action and record version ─────────────────────────
    @Test void ifTheRecordChangesBeforeApprovalNothingRunsAndANewProposalIsNeeded() {
        deal("d1", rep, "100");
        AiAction a = ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("Follow up", "d1")));
        CrmDeal d = fresh("d1"); d.setDescription("someone edited"); mongoTemplate.save(d);
        assertThatThrownBy(() -> hub.decide(workspaceId, rep, theCase(a).getId(), "APPROVE", null, null)).extracting("code").isEqualTo("RECORD_CHANGED");
        assertThat(act(a.getId()).getStatus()).isEqualTo("BLOCKED_CHANGED"); assertThat(fresh("d1").getNextStep()).isNull();
    }

    @Test void thePolicyAndThePersonsRightsAreCheckedAgainJustBeforeItRuns() {
        deal("d1", rep, "100"); deal("d2", rep, "100");
        AiAction a = ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("A", "d1")));
        AiAction b = ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("B", "d2")));
        policy(Map.of("actions", Map.of("crm.deal.update_fields", Map.of("enabled", false))));
        hub.decide(workspaceId, rep, theCase(a).getId(), "APPROVE", null, null);
        assertThat(act(a.getId()).getStatus()).isEqualTo("BLOCKED_POLICY"); assertThat(fresh("d1").getNextStep()).isNull();
        policy(Map.of("actions", Map.of("crm.deal.update_fields", Map.of("enabled", true))));
        TeamMember t = teamMemberRepository.findAllByEmailAndOrganizationId(rep, workspaceId).get(0); t.setRole("VIEWER"); teamMemberRepository.save(t);      // lost the right to change deals
        hub.decide(workspaceId, rep, theCase(b).getId(), "APPROVE", null, null);
        assertThat(act(b.getId()).getStatus()).isEqualTo("BLOCKED_PERMISSION"); assertThat(fresh("d2").getNextStep()).isNull();
    }

    @Test void executionHappensOnceEvenIfAskedTwice() {
        deal("d1", rep, "100");
        AiAction a = ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("Once", "d1")));
        hub.decide(workspaceId, rep, theCase(a).getId(), "APPROVE", null, null);
        long v = fresh("d1").getVersion();
        ai.execute(workspaceId, a.getId()); ai.execute(workspaceId, a.getId());
        assertThat(fresh("d1").getVersion()).isEqualTo(v);
    }

    // ── people, not the AI ───────────────────────────────────────────────────
    @Test void theAiCannotDecideAnythingAndTheRequesterIsAlwaysTheSignedInPerson() {
        deal("d1", rep, "100");
        policy(Map.of("actions", Map.of("crm.deal.update_fields", Map.of("level", 3))));
        Map<String, Object> b = body("crm.deal.update_fields", nextStep("x", "d1")); b.put("requestedBy", boss);
        AiAction a = ai.propose(workspaceId, rep, b);
        assertThat(a.getRequestedBy()).isEqualTo(rep);
        for (String who : new String[]{"ai-assistant", "system", "ai:crm"}) assertThatThrownBy(() -> hub.decide(workspaceId, who, theCase(a).getId(), "APPROVE", null, null)).extracting("code").isEqualTo("NOT_A_MEMBER");
        assertThatThrownBy(() -> ai.savePolicy(workspaceId, rep, Map.of("bulkLimit", 100))).extracting("code").isEqualTo("ADMIN_ONLY");
        assertThatThrownBy(() -> ai.savePolicy(workspaceId, "ai-assistant", Map.of("bulkLimit", 100))).extracting("code").isEqualTo("ADMIN_ONLY");
    }

    @Test void someoneWhoCannotChangeDealsCannotEvenPropose() {
        deal("d1", rep, "100");
        member("viewer2@test.com", "VIEWER", null);
        assertThatThrownBy(() -> ai.propose(workspaceId, "viewer2@test.com", body("crm.deal.update_fields", nextStep("x", "d1")))).extracting("code").isEqualTo("NO_PERMISSION");
    }

    // ── lifecycle ────────────────────────────────────────────────────────────
    @Test void aRejectionIsRecordedAndNothingChanges() {
        deal("d1", rep, "100"); policy(Map.of("actions", Map.of("crm.deal.update_fields", Map.of("level", 3))));
        AiAction a = ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("x", "d1")));
        hub.decide(workspaceId, boss, theCase(a).getId(), "REJECT", "Not now", null);
        assertThat(act(a.getId()).getStatus()).isEqualTo("REJECTED"); assertThat(act(a.getId()).getStatusDetail()).contains("Not now"); assertThat(fresh("d1").getNextStep()).isNull();
    }

    @Test void cancelAndExpiryCloseTheProposal() {
        deal("d1", rep, "100"); deal("d2", rep, "100");
        AiAction a = ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("x", "d1")));
        ai.cancel(workspaceId, rep, a.getId(), "changed my mind");
        assertThat(act(a.getId()).getStatus()).isEqualTo("CANCELLED");
        AiAction b = ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("y", "d2")));
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(b.getApprovalId())), new Update().set("expiresAt", Instant.now().minus(1, ChronoUnit.HOURS)), "ap_cases");
        hub.sweep(Instant.now());
        assertThat(act(b.getId()).getStatus()).isEqualTo("EXPIRED");
    }

    @Test void clarificationCanBeAskedAndAnswered() {
        deal("d1", rep, "100"); policy(Map.of("actions", Map.of("crm.deal.update_fields", Map.of("level", 3))));
        AiAction a = ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("x", "d1")));
        hub.decide(workspaceId, boss, theCase(a).getId(), "CLARIFY", "Why this customer?", null);
        assertThat(theCase(a).getStatus()).isEqualTo("NEEDS_CLARIFICATION");
        hub.respond(workspaceId, rep, theCase(a).getId(), "They asked on a call");
        hub.decide(workspaceId, boss, theCase(a).getId(), "APPROVE", null, null);
        assertThat(act(a.getId()).getStatus()).isEqualTo("EXECUTED");
    }

    @Test void changingWhatIsProposedClosesTheOldApprovalAndAsksAgain() {
        deal("d1", rep, "100"); policy(Map.of("actions", Map.of("crm.deal.update_fields", Map.of("level", 3))));
        AiAction a = ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("Original", "d1")));
        String oldCase = a.getApprovalId();
        AiAction n = ai.modify(workspaceId, boss, a.getId(), Map.of("changes", Map.of("nextStep", "Adjusted by the manager")), "Softer wording");
        assertThat(act(a.getId()).getStatus()).isEqualTo("SUPERSEDED"); assertThat(n.getSupersedes()).isEqualTo(a.getId());
        assertThat(hub.detail(workspaceId, ownerEmail, oldCase).getStatus()).isEqualTo("CANCELLED");
        assertThatThrownBy(() -> hub.decide(workspaceId, boss, oldCase, "APPROVE", null, null)).extracting("code").isEqualTo("NOT_PENDING");
        ApprovalCase c = theCase(n);
        assertThat(c.getStages().get(0).getApprovers()).extracting(ApprovalCase.Approver::getEmail).as("the person who changed it can't also approve the change").doesNotContain(boss);
        hub.decide(workspaceId, ownerEmail, c.getId(), "APPROVE", null, null);
        assertThat(fresh("d1").getNextStep()).isEqualTo("Adjusted by the manager");
    }

    @Test void theSameProposalSentTwiceIsOneProposal() {
        deal("d1", rep, "100");
        Map<String, Object> b = body("crm.deal.update_fields", nextStep("x", "d1")); b.put("idempotencyKey", "k-1");
        AiAction a = ai.propose(workspaceId, rep, b), again = ai.propose(workspaceId, rep, new LinkedHashMap<>(b));
        assertThat(again.getId()).isEqualTo(a.getId());
        assertThat(mongoTemplate.findAll(ApprovalCase.class, "ap_cases")).hasSize(1);
    }

    @Test void badInputIsRefused() {
        deal("d1", rep, "100");
        assertThatThrownBy(() -> ai.propose(workspaceId, rep, body("crm.deal.update_fields", Map.of("ids", List.of("d1"), "changes", Map.of("stageId", "won"))))).hasMessageContaining("can't be changed");
        assertThatThrownBy(() -> ai.propose(workspaceId, rep, body("crm.deal.update_fields", Map.of("ids", List.of("d1"), "changes", Map.of("amount", "lots"))))).hasMessageContaining("isn't acceptable");
        Map<String, Object> noWhy = body("crm.deal.update_fields", nextStep("x", "d1")); noWhy.put("justification", "ok");
        assertThatThrownBy(() -> ai.propose(workspaceId, rep, noWhy)).hasMessageContaining("Say why");
    }

    // ── tenant isolation and HTTP ────────────────────────────────────────────
    @Test void anotherWorkspaceCannotSeeOrTouchProposalsOrRecords() {
        deal("d1", rep, "100");
        AiAction a = ai.propose(workspaceId, rep, body("crm.deal.update_fields", nextStep("x", "d1")));
        assertThatThrownBy(() -> ai.get(otherWorkspaceId, otherOwnerEmail, a.getId())).extracting("code").isEqualTo("NOT_FOUND");
        assertThatThrownBy(() -> ai.propose(otherWorkspaceId, otherOwnerEmail, body("crm.deal.update_fields", nextStep("x", "d1")))).isInstanceOf(RuntimeException.class);   // d1 isn't theirs
        assertThat(ai.list(otherWorkspaceId, otherOwnerEmail)).isEmpty();
        assertThat(fresh("d1").getNextStep()).isNull();
    }

    @Test void overHttpAnApproverWithNoCrmRightsApprovesAndOnlyAdminsEditThePolicy() throws Exception {
        deal("d1", rep, "100");
        member("approver@test.com", "VIEWER", null);
        policy(Map.of("actions", Map.of("crm.deal.update_fields", Map.of("level", 3, "authorityEmails", List.of("approver@test.com")))));
        JsonNode a = http("POST", "/api/crm/ai-actions", rep, om.writeValueAsString(body("crm.deal.update_fields", nextStep("Via HTTP", "d1"))), 200);
        assertThat(a.path("status").asText()).isEqualTo("AWAITING_APPROVAL");
        JsonNode inbox = http("GET", "/api/approvals/inbox", "approver@test.com", null, 200);
        assertThat(inbox).hasSize(1); assertThat(inbox.get(0).path("proposedByAi").asBoolean()).isTrue();
        http("POST", "/api/approvals/" + inbox.get(0).path("id").asText() + "/decision", "approver@test.com", "{\"decision\":\"APPROVE\"}", 200);
        assertThat(fresh("d1").getNextStep()).isEqualTo("Via HTTP");
        http("PUT", "/api/crm/ai-actions/policy", rep, "{\"bulkLimit\":5}", 403);
        assertThat(http("PUT", "/api/crm/ai-actions/policy", adminEmail, "{\"bulkLimit\":5}", 200).path("bulkLimit").asInt()).isEqualTo(5);
        assertThat(http("GET", "/api/crm/ai-actions/policy", rep, null, 200).path("prohibited").toString()).contains("crm.record.delete");
    }

    JsonNode http(String method, String url, String who, String body, int expect) throws Exception {
        var b = switch (method) { case "GET" -> MockMvcRequestBuilders.get(url); case "PUT" -> MockMvcRequestBuilders.put(url); default -> MockMvcRequestBuilders.post(url); };
        b.header("Authorization", authHeader(jwtUtil.generateToken(who))).header("X-Workspace-Id", workspaceId);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        MvcResult r = mvc.perform(b).andReturn(); String s = r.getResponse().getContentAsString();
        assertThat(r.getResponse().getStatus()).as(s).isEqualTo(expect);
        return s.isBlank() ? null : om.readTree(s);
    }
}
