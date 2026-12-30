package com.prowosma.backend.approvals;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.crm.core.SignatureRules;
import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.model.User;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/** The central approval engine: who may decide, in what order, and what happens when things change underneath. */
class ApprovalHubTest extends TwoWorkspaceTestBase {
    @TestConfiguration
    static class Cfg {
        @Bean TestHandler testHandler() { return new TestHandler(); }
    }
    static class TestHandler implements ApprovalHandler {
        final List<String> approved = new ArrayList<>(), rejected = new ArrayList<>(), closed = new ArrayList<>();
        volatile String version = "v1";
        public String module() { return "TEST"; }
        public String currentVersion(ApprovalCase c) { return version; }
        public void onApproved(ApprovalCase c) { approved.add(c.getId()); }
        public void onRejected(ApprovalCase c) { rejected.add(c.getId()); }
        public void onClosedWithoutDecision(ApprovalCase c, String why) { closed.add(c.getId() + ":" + c.getStatus()); }
    }

    @org.springframework.test.context.bean.override.mockito.MockitoBean com.prowosma.backend.service.EmailService email;
    @Autowired ApprovalHub hub; @Autowired TestHandler handler; @Autowired ObjectMapper om;
    final String viewer = "viewer@test.com", boss = "boss@test.com", asker = "asker@test.com";
    final List<String> sent = new ArrayList<>();

    void member(String em, String role, String managerId) {
        if (userRepository.findByEmail(em).isEmpty()) { User u = new User(); u.setEmail(em); u.setName(em); u.setPassword("x"); u.setRole("USER"); u.setOrganizationId(workspaceId); userRepository.save(u); }
        TeamMember t = new TeamMember(); t.setOrganizationId(workspaceId); t.setEmail(em); t.setName(em); t.setRole(role); t.setManagerId(managerId); teamMemberRepository.save(t);
    }

    @BeforeEach void setUp() {
        mongoTemplate.dropCollection("ap_cases"); mongoTemplate.dropCollection("ap_delegations"); mongoTemplate.dropCollection("ap_alternates");
        handler.approved.clear(); handler.rejected.clear(); handler.closed.clear(); handler.version = "v1"; sent.clear();
        member(viewer, "VIEWER", null); member(boss, "MEMBER", null); member(asker, "MEMBER", null);
        org.mockito.Mockito.when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenAnswer(i -> { sent.add(i.getArgument(1) + "|" + i.getArgument(4)); return true; });
    }

    ApprovalHub.Spec spec(String requestedBy, List<ApprovalHub.StageSpec> stages) {
        ApprovalHub.Spec s = new ApprovalHub.Spec(); s.org = workspaceId; s.module = "TEST"; s.type = "t"; s.sourceId = "r1"; s.version = "v1"; s.title = "Raise discount to 30%"; s.requestedBy = requestedBy;
        s.summary.add(Map.of("label", "Discount", "value", "30%")); s.stages = stages; return s;
    }
    ApprovalHub.StageSpec stage(String mode, String... who) { return new ApprovalHub.StageSpec("Stage", mode, new ArrayList<>(Arrays.asList(who))); }

    // ── module independence ──────────────────────────────────────────────────
    @Test void aViewerWithNoModuleAccessCanDecideOverHttpAndSeesOnlyTheSummary() throws Exception {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        JsonNode inbox = http(get("/api/approvals/inbox"), viewer, 200);
        assertThat(inbox).hasSize(1);
        JsonNode item = inbox.get(0);
        assertThat(item.path("title").asText()).isEqualTo("Raise discount to 30%");
        assertThat(item.has("stages")).isTrue();
        assertThat(item.has("history")).isFalse();      // nothing beyond the minimum
        assertThat(item.has("sourceId")).isFalse();
        JsonNode d = http(post("/api/approvals/" + c.getId() + "/decision"), viewer, "{\"decision\":\"APPROVE\",\"comment\":\"ok\"}", 200);
        assertThat(d.path("status").asText()).isEqualTo("APPROVED");
        assertThat(handler.approved).containsExactly(c.getId());
    }

    @Test void somebodyNotNamedCannotSeeOrDecideAndOtherWorkspacesCannotEvenFindIt() throws Exception {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        assertThat(http(get("/api/approvals/inbox"), boss, 200)).isEmpty();
        http(get("/api/approvals/" + c.getId()), boss, 404);
        http(post("/api/approvals/" + c.getId() + "/decision"), boss, "{\"decision\":\"APPROVE\"}", 403);
        // a person from another workspace
        MvcResult r = mvc.perform(post("/api/approvals/" + c.getId() + "/decision").header("Authorization", authHeader(otherOwnerToken())).header("X-Workspace-Id", otherWorkspaceId).contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"APPROVE\"}")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(404);
        assertThat(handler.approved).isEmpty();
    }

    @Test void approversMustBeMembersOfTheWorkspace() {
        assertThatThrownBy(() -> hub.create(spec(asker, List.of(stage("ALL", "stranger@elsewhere.com"))))).isInstanceOf(ApprovalException.class).hasMessageContaining("isn't a member");
    }

    // ── self approval, replay, duplicates ────────────────────────────────────
    @Test void selfApprovalIsBlockedByDefault() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", asker, boss))));
        assertThatThrownBy(() -> hub.decide(workspaceId, asker, c.getId(), "APPROVE", null, null)).isInstanceOf(ApprovalException.class).extracting("code").isEqualTo("SELF_APPROVAL");
        assertThatThrownBy(() -> hub.create(spec(asker, List.of(stage("ALL", asker))))).extracting("code").isEqualTo("NO_INDEPENDENT_APPROVER");
    }

    @Test void aDecisionCanOnlyBeMadeOnce() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        hub.decide(workspaceId, viewer, c.getId(), "APPROVE", null, null);
        assertThatThrownBy(() -> hub.decide(workspaceId, viewer, c.getId(), "APPROVE", null, null)).extracting("code").isEqualTo("NOT_PENDING");
        assertThatThrownBy(() -> hub.decide(workspaceId, viewer, c.getId(), "REJECT", "changed my mind", null)).extracting("code").isEqualTo("NOT_PENDING");
        assertThat(handler.approved).hasSize(1); assertThat(handler.rejected).isEmpty();
    }

    @Test void twoSimultaneousApprovalsRunTheOutcomeOnce() throws Exception {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ANY", viewer, boss))));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2); var go = new java.util.concurrent.CountDownLatch(1);
        List<java.util.concurrent.Future<Boolean>> fs = new ArrayList<>();
        for (String who : new String[]{viewer, boss}) fs.add(pool.submit(() -> { go.await(); try { hub.decide(workspaceId, who, c.getId(), "APPROVE", null, null); return true; } catch (ApprovalException e) { return false; } }));
        go.countDown(); for (var f : fs) f.get(); pool.shutdown();
        assertThat(handler.approved).hasSize(1);
        assertThat(hub.load(workspaceId, c.getId()).getStatus()).isEqualTo("APPROVED");
    }

    @Test void rejectionNeedsAComment() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        assertThatThrownBy(() -> hub.decide(workspaceId, viewer, c.getId(), "REJECT", " ", null)).isInstanceOf(ApprovalException.class);
        ApprovalCase d = hub.decide(workspaceId, viewer, c.getId(), "REJECT", "Too deep a discount", null);
        assertThat(d.getStatus()).isEqualTo("REJECTED"); assertThat(handler.rejected).hasSize(1);
        assertThat(d.getHistory()).extracting(ApprovalCase.Event::getAction).contains("REJECT");
    }

    // ── stages ───────────────────────────────────────────────────────────────
    @Test void stagesRunInOrderAndParallelAllNeedsEveryone() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer, boss), stage("ALL", adminEmail))));
        assertThatThrownBy(() -> hub.decide(workspaceId, adminEmail, c.getId(), "APPROVE", null, null)).extracting("code").isEqualTo("NOT_YOUR_TURN");   // not their stage yet
        hub.decide(workspaceId, viewer, c.getId(), "APPROVE", null, null);
        assertThat(hub.load(workspaceId, c.getId()).getCurrentStage()).isEqualTo(0);
        hub.decide(workspaceId, boss, c.getId(), "APPROVE", null, null);
        assertThat(hub.load(workspaceId, c.getId()).getCurrentStage()).isEqualTo(1);
        assertThat(handler.approved).isEmpty();
        hub.decide(workspaceId, adminEmail, c.getId(), "APPROVE", null, null);
        assertThat(handler.approved).hasSize(1);
    }

    @Test void parallelAnyNeedsOnlyTheFirstYes() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ANY", viewer, boss))));
        hub.decide(workspaceId, boss, c.getId(), "APPROVE", null, null);
        ApprovalCase d = hub.load(workspaceId, c.getId());
        assertThat(d.getStatus()).isEqualTo("APPROVED");
        assertThat(d.getStages().get(0).getApprovers()).extracting(ApprovalCase.Approver::getStatus).containsExactlyInAnyOrder("APPROVED", "SUPERSEDED");
    }

    @Test void oneRejectionInAParallelStageEndsIt() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer, boss))));
        hub.decide(workspaceId, viewer, c.getId(), "APPROVE", null, null);
        hub.decide(workspaceId, boss, c.getId(), "REJECT", "not ok", null);
        assertThat(hub.load(workspaceId, c.getId()).getStatus()).isEqualTo("REJECTED"); assertThat(handler.approved).isEmpty();
    }

    // ── record version ───────────────────────────────────────────────────────
    @Test void ifTheRecordChangedNothingIsApprovedAndTheRequestClosesAsStale() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        handler.version = "v2";
        assertThatThrownBy(() -> hub.decide(workspaceId, viewer, c.getId(), "APPROVE", null, null)).extracting("code").isEqualTo("RECORD_CHANGED");
        assertThat(hub.load(workspaceId, c.getId()).getStatus()).isEqualTo("STALE");
        assertThat(handler.approved).isEmpty(); assertThat(handler.closed).hasSize(1);
    }

    @Test void theVersionTheApproverSawMustStillBeTheOneBeingApproved() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        assertThatThrownBy(() -> hub.decide(workspaceId, viewer, c.getId(), "APPROVE", null, "v0")).extracting("code").isEqualTo("VERSION_MISMATCH");
        assertThat(hub.decide(workspaceId, viewer, c.getId(), "APPROVE", null, "v1").getStatus()).isEqualTo("APPROVED");
    }

    // ── clarification, cancel ────────────────────────────────────────────────
    @Test void clarificationPausesAndTheRequesterAnswers() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        hub.decide(workspaceId, viewer, c.getId(), "CLARIFY", "Which customer is this for?", null);
        assertThat(hub.load(workspaceId, c.getId()).getStatus()).isEqualTo("NEEDS_CLARIFICATION");
        assertThatThrownBy(() -> hub.decide(workspaceId, viewer, c.getId(), "APPROVE", null, null)).extracting("code").isEqualTo("NOT_PENDING");
        assertThatThrownBy(() -> hub.respond(workspaceId, boss, c.getId(), "It is for Acme")).extracting("code").isEqualTo("NOT_REQUESTER");
        hub.respond(workspaceId, asker, c.getId(), "It is for Acme");
        assertThat(hub.load(workspaceId, c.getId()).getStatus()).isEqualTo("PENDING");
    }

    @Test void onlyTheRequesterOrAnAdminCanCancel() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        assertThatThrownBy(() -> hub.cancel(workspaceId, boss, c.getId(), "x")).extracting("code").isEqualTo("NOT_ALLOWED");
        assertThat(hub.cancel(workspaceId, asker, c.getId(), "not needed").getStatus()).isEqualTo("CANCELLED");
        assertThat(handler.closed).hasSize(1);
        assertThatThrownBy(() -> hub.decide(workspaceId, viewer, c.getId(), "APPROVE", null, null)).extracting("code").isEqualTo("NOT_PENDING");
    }

    // ── expiry, reminders, escalation ────────────────────────────────────────
    @Test void expiredRequestsCloseAndCannotBeApproved() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        age(c.getId(), "expiresAt", Instant.now().minus(1, ChronoUnit.HOURS));
        assertThatThrownBy(() -> hub.decide(workspaceId, viewer, c.getId(), "APPROVE", null, null)).extracting("code").isEqualTo("EXPIRED");
        assertThat(hub.load(workspaceId, c.getId()).getStatus()).isEqualTo("EXPIRED");
        ApprovalCase c2 = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        age(c2.getId(), "expiresAt", Instant.now().minus(1, ChronoUnit.HOURS));
        assertThat(hub.sweep(Instant.now()).get("expired")).isEqualTo(1);
        assertThat(hub.load(workspaceId, c2.getId()).getStatus()).isEqualTo("EXPIRED");
    }

    @Test void remindersGoOutOnceAndEscalationAddsTheManagerOrAnAdmin() {
        String bossId = teamMemberRepository.findAllByEmailAndOrganizationId(boss, workspaceId).get(0).getId();
        TeamMember v = teamMemberRepository.findAllByEmailAndOrganizationId(viewer, workspaceId).get(0); v.setManagerId(bossId); teamMemberRepository.save(v);
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        age(c.getId(), "stages.0.askedAt", Instant.now().minus(30, ChronoUnit.HOURS));
        sent.clear();
        Map<String, Integer> r = hub.sweep(Instant.now());
        assertThat(r.get("reminded")).isEqualTo(1); assertThat(r.get("escalated")).isZero();
        assertThat(sent).anyMatch(s -> s.startsWith(viewer));
        assertThat(hub.sweep(Instant.now()).get("reminded")).isZero();            // not again
        age(c.getId(), "stages.0.askedAt", Instant.now().minus(80, ChronoUnit.HOURS));
        assertThat(hub.sweep(Instant.now()).get("escalated")).isEqualTo(1);
        ApprovalCase d = hub.load(workspaceId, c.getId());
        assertThat(d.getStages().get(0).getApprovers()).extracting(ApprovalCase.Approver::getEmail).containsExactly(viewer, boss);
        assertThat(hub.sweep(Instant.now()).get("escalated")).isZero();           // once
        hub.decide(workspaceId, boss, c.getId(), "APPROVE", "covering", null);    // the escalated person is needed too (ALL)
        assertThat(hub.load(workspaceId, c.getId()).getStatus()).isEqualTo("PENDING");
    }

    // ── delegation and alternates ────────────────────────────────────────────
    @Test void aDelegateDecidesForTheApproverWhileTheDelegationLasts() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        assertThatThrownBy(() -> hub.setDelegation(workspaceId, viewer, "stranger@elsewhere.com", LocalDate.now().toString(), LocalDate.now().plusDays(3).toString())).isInstanceOf(ApprovalException.class);
        assertThatThrownBy(() -> hub.setDelegation(workspaceId, viewer, boss, LocalDate.now().toString(), LocalDate.now().plusDays(200).toString())).hasMessageContaining("90 days");
        assertThat(hub.inbox(workspaceId, boss)).isEmpty();
        hub.setDelegation(workspaceId, viewer, boss, LocalDate.now().toString(), LocalDate.now().plusDays(3).toString());
        List<Map<String, Object>> in = hub.inbox(workspaceId, boss);
        assertThat(in).hasSize(1); assertThat(in.get(0).get("onBehalfOf")).isEqualTo(viewer);
        ApprovalCase d = hub.decide(workspaceId, boss, c.getId(), "APPROVE", null, null);
        assertThat(d.getStages().get(0).getApprovers().get(0).getDecidedVia()).isEqualTo("DELEGATE");
        assertThat(d.getStages().get(0).getApprovers().get(0).getDecidedBy()).isEqualTo(boss);
    }

    @Test void aDelegationThatHasEndedGivesNoAuthority() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        org.bson.Document d = new org.bson.Document("_id", workspaceId + ":" + viewer).append("delegateEmail", boss).append("from", LocalDate.now().minusDays(10).toString()).append("to", LocalDate.now().minusDays(1).toString());
        mongoTemplate.save(d, "ap_delegations");
        assertThatThrownBy(() -> hub.decide(workspaceId, boss, c.getId(), "APPROVE", null, null)).extracting("code").isEqualTo("NOT_YOUR_TURN");
    }

    // ── people leaving and changing roles ────────────────────────────────────
    @Test void whenAnApproverLeavesTheirPendingApprovalsGoToTheirAlternateElseAnAdmin() {
        ApprovalCase c1 = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        ApprovalCase c2 = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        hub.setAlternate(workspaceId, viewer, boss);
        assertThat(hub.reroute(workspaceId, viewer, "left")).isEqualTo(2);
        ApprovalCase a = hub.load(workspaceId, c1.getId());
        assertThat(a.getStages().get(0).getApprovers()).extracting(ApprovalCase.Approver::getEmail).containsExactly(viewer, boss);
        assertThat(a.getStages().get(0).getApprovers().get(0).getStatus()).isEqualTo("REVOKED");
        assertThatThrownBy(() -> hub.decide(workspaceId, viewer, c1.getId(), "APPROVE", null, null)).extracting("code").isEqualTo("NOT_YOUR_TURN");
        hub.decide(workspaceId, boss, c1.getId(), "APPROVE", null, null);
        assertThat(handler.approved).containsExactly(c1.getId());
        // no alternate: the workspace owner takes over
        mongoTemplate.remove(Query.query(Criteria.where("_id").is(workspaceId + ":" + viewer)), "ap_alternates");
        ApprovalCase c3 = hub.create(spec(asker, List.of(stage("ALL", boss))));
        hub.reroute(workspaceId, boss, "deactivated");
        assertThat(hub.load(workspaceId, c3.getId()).getStages().get(0).getApprovers()).extracting(ApprovalCase.Approver::getEmail).contains(ownerEmail);
    }

    @Test void nobodyEligibleLeftMeansTheRequestIsClosedNotLeftWaiting() {
        // the only people who could take over are the requester (not allowed) and the leaver
        mongoTemplate.remove(new Query(), "teamMembers");
        for (var t : teamMemberRepository.findAll()) teamMemberRepository.delete(t);
        member(viewer, "VIEWER", null); member(asker, "MEMBER", null);
        com.prowosma.backend.model.Workspace w = workspaceRepository.findById(workspaceId).get(); w.setOwnerEmail(asker); workspaceRepository.save(w);
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        hub.reroute(workspaceId, viewer, "left");
        assertThat(hub.load(workspaceId, c.getId()).getStatus()).isEqualTo("CANCELLED");
        assertThat(handler.closed).hasSize(1);
    }

    @Test void removingTheMemberFromTheTeamReroutesAndADeactivatedLoginCannotDecide() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        User u = userRepository.findByEmail(viewer).get(); u.setRole("DEACTIVATED"); userRepository.save(u);
        assertThatThrownBy(() -> hub.decide(workspaceId, viewer, c.getId(), "APPROVE", null, null)).extracting("code").isEqualTo("NOT_A_MEMBER");
        assertThat(hub.reroute(workspaceId, viewer, "deactivated")).isEqualTo(1);
        assertThat(hub.inbox(workspaceId, ownerEmail)).hasSize(1);
    }

    // ── e-mailed links ───────────────────────────────────────────────────────
    String linkToken(String to) {
        for (String s : sent) if (s.startsWith(to + "|")) { Matcher m = Pattern.compile("/approval/([A-Za-z0-9_-]+)").matcher(s); if (m.find()) return m.group(1); }
        return null;
    }

    @Test void theEmailedLinkWorksOnceAndOnlyTheDecisionPostChangesAnything() throws Exception {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        String tok = linkToken(viewer); assertThat(tok).isNotNull();
        MvcResult v = mvc.perform(MockMvcRequestBuilders.get("/api/public/approvals/link/" + tok)).andReturn();   // opened by a mail scanner: only shows
        assertThat(v.getResponse().getStatus()).isEqualTo(200);
        assertThat(om.readTree(v.getResponse().getContentAsString()).path("title").asText()).isEqualTo("Raise discount to 30%");
        assertThat(handler.approved).isEmpty();
        MvcResult p = mvc.perform(MockMvcRequestBuilders.post("/api/public/approvals/link/" + tok).contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"APPROVE\"}")).andReturn();
        assertThat(p.getResponse().getStatus()).isEqualTo(200);
        assertThat(handler.approved).containsExactly(c.getId());
        MvcResult again = mvc.perform(MockMvcRequestBuilders.post("/api/public/approvals/link/" + tok).contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"APPROVE\"}")).andReturn();
        assertThat(again.getResponse().getStatus()).isEqualTo(404);                  // replay
        assertThat(handler.approved).hasSize(1);
        assertThat(hub.load(workspaceId, c.getId()).getStages().get(0).getApprovers().get(0).getDecidedVia()).isEqualTo("LINK");
    }

    @Test void anExpiredOrGuessedLinkIsRefusedAndALinkCannotDecideForSomeoneElsesRequest() throws Exception {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        String tok = linkToken(viewer);
        mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(c.getId())), new Update().set("stages.0.approvers.0.tokenExpiresAt", Instant.now().minus(1, ChronoUnit.MINUTES)), "ap_cases");
        assertThat(mvc.perform(MockMvcRequestBuilders.get("/api/public/approvals/link/" + tok)).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(MockMvcRequestBuilders.get("/api/public/approvals/link/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA")).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(handler.approved).isEmpty();
    }

    @Test void aLinkStopsWorkingWhenThePersonIsNoLongerAnApprover() throws Exception {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        String tok = linkToken(viewer);
        hub.reroute(workspaceId, viewer, "left");
        MvcResult p = mvc.perform(MockMvcRequestBuilders.post("/api/public/approvals/link/" + tok).contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"APPROVE\"}")).andReturn();
        assertThat(p.getResponse().getStatus()).isEqualTo(404);
        assertThat(handler.approved).isEmpty();
    }

    // ── audit ────────────────────────────────────────────────────────────────
    @Test void everyStepIsInTheHistory() {
        ApprovalCase c = hub.create(spec(asker, List.of(stage("ALL", viewer))));
        hub.decide(workspaceId, viewer, c.getId(), "CLARIFY", "Why?", null);
        hub.respond(workspaceId, asker, c.getId(), "Because");
        hub.decide(workspaceId, viewer, c.getId(), "APPROVE", "ok", null);
        assertThat(hub.load(workspaceId, c.getId()).getHistory()).extracting(ApprovalCase.Event::getAction).containsExactly("REQUESTED", "CLARIFICATION_REQUESTED", "CLARIFIED", "APPROVE");
    }

    // helpers
    void age(String id, String field, Instant to) { mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set(field, to), "ap_cases"); }
    MockHttpServletRequestBuilder get(String u) { return MockMvcRequestBuilders.get(u); }
    MockHttpServletRequestBuilder post(String u) { return MockMvcRequestBuilders.post(u); }
    JsonNode http(MockHttpServletRequestBuilder b, String who, int expect) throws Exception { return http(b, who, null, expect); }
    JsonNode http(MockHttpServletRequestBuilder b, String who, String body, int expect) throws Exception {
        b.header("Authorization", authHeader(jwtUtil.generateToken(who))).header("X-Workspace-Id", workspaceId);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        MvcResult r = mvc.perform(b).andReturn(); String s = r.getResponse().getContentAsString();
        assertThat(r.getResponse().getStatus()).as(s).isEqualTo(expect);
        return s.isBlank() ? null : om.readTree(s);
    }
}
