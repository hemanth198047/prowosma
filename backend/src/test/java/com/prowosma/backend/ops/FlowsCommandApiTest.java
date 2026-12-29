package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.prowosma.backend.model.WorkspaceConfig;
import com.prowosma.backend.repository.WorkspaceConfigRepository;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** FLW-010 and CMD-010: process trackers with a duplicate guard and ordered steps, the incident-to-bug link, rule-based module recommendations that can be undone, the attention feed and its thresholds, decisions and feedback. */
class FlowsCommandApiTest extends OpsApiTestBase {
    @Autowired WorkspaceConfigRepository configs;
    static final String F = "/api/flows", C = "/api/command";

    @BeforeEach void clean() {
        for (var n : mongoTemplate.getDb().listCollectionNames()) if (n.startsWith("fl_") || n.startsWith("cm_") || n.startsWith("dq_") || n.equals("sg_policies") || n.equals("sg_approvals")) mongoTemplate.remove(new Query(), n);
        configs.findByWorkspaceId(workspaceId).ifPresent(w -> { w.setFeatureFlags(new java.util.HashMap<>()); configs.save(w); });
    }

    @Test void processesAreStartedOnceInOrderWithReasonsForSkipsAndAreFinishedByTheirLastStep() throws Exception {
        assertThat(owner(get(F + "/definitions"), null, 200)).hasSize(9);
        owner(post(F + "/instances"), "{\"type\":\"NOT_A_FLOW\",\"anchor\":\"X\"}", 400);
        JsonNode p = owner(post(F + "/instances"), "{\"type\":\"EXPENSE_TO_REIMBURSEMENT\",\"anchor\":\"EXP-100\"}", 201);
        String id = p.get("id").asText(); int steps = p.get("stages").size();
        assertThat(owner(post(F + "/instances"), "{\"type\":\"EXPENSE_TO_REIMBURSEMENT\",\"anchor\":\"  exp-100 \"}", 409).get("code").asText()).as("same anchor, different spelling").isEqualTo("DUPLICATE_PROCESS");
        owner(post(F + "/instances"), "{\"type\":\"EXPENSE_TO_REIMBURSEMENT\",\"anchor\":\"EXP-101\"}", 201);
        assertThat(owner(post(F + "/instances/" + id + "/steps/2"), "{}", 409).get("code").asText()).isEqualTo("OUT_OF_ORDER");
        owner(post(F + "/instances/" + id + "/steps/0"), "{\"link\":\"javascript:alert(1)\"}", 400);
        owner(post(F + "/instances/" + id + "/steps/0"), "{\"link\":\"/expenses\"}", 200);
        assertThat(owner(post(F + "/instances/" + id + "/steps/0"), "{}", 409).get("code").asText()).as("not twice").isEqualTo("OUT_OF_ORDER");
        owner(post(F + "/instances/" + id + "/steps/1"), "{\"skip\":true,\"note\":\"no\"}", 400);
        owner(post(F + "/instances/" + id + "/steps/1"), "{\"skip\":true,\"note\":\"Paper receipt, no scan\"}", 200);
        for (int i = 2; i < steps; i++) owner(post(F + "/instances/" + id + "/steps/" + i), "{}", 200);
        assertThat(owner(get(F + "/instances/" + id), null, 200).get("status").asText()).isEqualTo("COMPLETE");
        owner(post(F + "/instances/" + id + "/steps/0"), "{}", 409);
        String other = owner(get(F + "/instances?status=ACTIVE"), null, 200).get(0).get("id").asText();
        member(post(F + "/instances/" + other + "/cancel"), "{\"reason\":\"not needed here\"}", 403);
        owner(post(F + "/instances/" + other + "/cancel"), "{\"reason\":\"x\"}", 400);
        assertThat(owner(post(F + "/instances/" + other + "/cancel"), "{\"reason\":\"Claim withdrawn\"}", 200).get("status").asText()).isEqualTo("CANCELLED");
        assertThat(as(otherOwnerToken(), otherWorkspaceId, get(F + "/instances/" + id), null, 404)).isNotNull();
    }

    @Test void oneIncidentRaisesAtMostOneBug() throws Exception {
        String pid = owner(post("/api/devqa/projects"), "{\"key\":\"FB\",\"name\":\"Bridge\"}", 201).get("id").asText();
        String inc = owner(post("/api/devqa/incidents"), "{\"title\":\"Login outage\",\"severity\":\"SEV2\",\"summary\":\"Users cannot sign in\"}", 201).get("id").asText();
        member(post(F + "/bridges/incident-to-bug/" + inc), "{\"projectId\":\"" + pid + "\"}", 403);
        owner(post(F + "/bridges/incident-to-bug/nope"), "{\"projectId\":\"" + pid + "\"}", 404);
        JsonNode r = owner(post(F + "/bridges/incident-to-bug/" + inc), "{\"projectId\":\"" + pid + "\"}", 200);
        assertThat(r.toString()).contains("FB-1");
        assertThat(owner(post(F + "/bridges/incident-to-bug/" + inc), "{\"projectId\":\"" + pid + "\"}", 409).get("code").asText()).isEqualTo("ALREADY_LINKED");
        assertThat(owner(get("/api/devqa/issues?projectId=" + pid), null, 200)).as("a single bug").hasSize(1);
        assertThat(owner(get("/api/devqa/issues?projectId=" + pid), null, 200).get(0).get("title").asText()).contains("Login outage");
        assertThat(owner(get(F + "/bridges"), null, 200)).hasSize(1);
        owner(post(F + "/bridges/incident-to-bug/" + inc), "{\"projectId\":\"missing\"}", 409);
    }

    @Test void recommendationsComeFromFixedRulesAreAppliedOnlyByManagersAndCanBeUndone() throws Exception {
        JsonNode rec = owner(post(C + "/setup/recommend"), "{\"industry\":\"RETAIL\",\"teamSize\":30,\"handlesPersonalData\":true}", 200);
        assertThat(rec.get("basis").asText()).contains("Nothing here is generated by AI");
        java.util.Set<String> on = new java.util.TreeSet<>();
        for (JsonNode m : rec.get("modules")) if (m.get("recommended").asBoolean()) on.add(m.get("key").asText());
        assertThat(on).contains("inventory", "commerce", "secgov");
        owner(post(C + "/setup/recommend"), "{\"industry\":\"WIZARDS\"}", 400);
        member(post(C + "/setup/apply"), "{\"enable\":[\"inventory\"]}", 403);
        owner(post(C + "/setup/apply"), "{\"enable\":[\"ghost\"]}", 400);
        owner(post(C + "/setup/apply"), "{\"enable\":[\"inventory\"],\"disable\":[\"inventory\"]}", 400);
        assertThat(owner(post(C + "/setup/apply"), "{\"disable\":[\"secgov\"]}", 409).get("code").asText()).isEqualTo("CONFIRM_REQUIRED");
        JsonNode applied = owner(post(C + "/setup/apply"), "{\"enable\":[\"inventory\"],\"disable\":[\"assets\",\"secgov\"],\"confirmSecGovOff\":true}", 200);
        var flags = configs.findByWorkspaceId(workspaceId).get().getFeatureFlags();
        assertThat(flags.get("assets")).isFalse(); assertThat(flags.get("secgov")).isFalse(); assertThat(flags.get("inventory")).isTrue();
        String sid = applied.get("id").asText();
        owner(post(C + "/setup/" + sid + "/undo"), null, 200);
        assertThat(configs.findByWorkspaceId(workspaceId).get().getFeatureFlags().get("assets")).as("back to on").isEqualTo(true);
        assertThat(owner(post(C + "/setup/" + sid + "/undo"), null, 409)).isNotNull();
    }

    @Test void theAttentionFeedCountsWhatIsWaitingHonoursOffSwitchesAndAppliesFixedThresholds() throws Exception {
        for (int i = 0; i < 3; i++) mongoTemplate.getCollection("dq_issues").insertOne(new Document("_id", "b" + i).append("organizationId", workspaceId).append("key", "FX-" + i).append("type", "BUG").append("status", "NEW").append("title", "Bug " + i));
        JsonNode a = owner(get(C + "/attention"), null, 200);
        assertThat(a.get("total").asInt()).isEqualTo(3);
        assertThat(a.toString()).contains("New bugs to triage");
        assertThat(member(get(C + "/attention"), null, 200).get("total").asInt()).as("members don't see manager queues").isZero();
        JsonNode h = owner(get(C + "/health"), null, 200);
        assertThat(h.get("areas").get(0).get("status").asText()).as("3 items is amber").isEqualTo("AMBER");
        member(get(C + "/health"), null, 403);
        owner(post(C + "/setup/apply"), "{\"disable\":[\"devqa\"]}", 200);
        assertThat(owner(get(C + "/attention"), null, 200).get("total").asInt()).as("a module switched off is not nagged about").isZero();
        assertThat(owner(get(C + "/briefing"), null, 200).get("note").asText()).contains("Nothing is emailed");
    }

    @Test void theAttentionFeedAlsoCountsPurchaseApprovalsLeaveRequestsAndDetailChanges() throws Exception {
        mongoTemplate.getCollection("prc_orders").insertOne(new Document("_id", "po1").append("organizationId", workspaceId).append("status", "PENDING_APPROVAL"));
        mongoTemplate.getCollection("hr_leave_requests").insertOne(new Document("_id", "lv1").append("organizationId", workspaceId).append("status", "PENDING"));
        mongoTemplate.getCollection("hr_leave_requests").insertOne(new Document("_id", "lv2").append("organizationId", workspaceId).append("status", "APPROVED"));
        mongoTemplate.getCollection("hr_change_requests").insertOne(new Document("_id", "ch1").append("organizationId", otherWorkspaceId).append("status", "PENDING"));
        JsonNode a = owner(get(C + "/attention"), null, 200);
        assertThat(a.get("total").asInt()).as("one order and one pending leave; another workspace's change and the approved leave are not counted").isEqualTo(2);
        assertThat(a.toString()).contains("Purchase orders waiting for approval", "Leave requests waiting for a decision");
        assertThat(member(get(C + "/attention"), null, 200).get("total").asInt()).isZero();
    }

    @Test void decisionsSupersedeEachOtherFeedbackIsTriagedByManagersAndExplanationsAreFixed() throws Exception {
        String d1 = owner(post(C + "/decisions"), "{\"title\":\"Use vendor A\",\"decision\":\"Vendor A for hosting\"}", 201).get("id").asText();
        owner(post(C + "/decisions"), "{\"title\":\"Use vendor B\",\"decision\":\"Move to vendor B\",\"supersedes\":\"" + d1 + "\"}", 201);
        assertThat(owner(get(C + "/decisions?q=vendor"), null, 200)).hasSize(2);
        assertThat(owner(get(C + "/decisions?q=vendor"), null, 200).toString()).contains("SUPERSEDED");
        owner(post(C + "/decisions"), "{\"title\":\"x\"}", 400);
        String fb = member(post(C + "/feedback"), "{\"kind\":\"PROBLEM\",\"area\":\"Tasks\",\"text\":\"Filter resets\"}", 201).get("id").asText();
        assertThat(member(get(C + "/feedback"), null, 200)).hasSize(1);
        assertThat(owner(get(C + "/feedback"), null, 200)).hasSize(1);
        member(post(C + "/feedback/" + fb + "/triage"), "{\"status\":\"DONE\"}", 403);
        owner(post(C + "/feedback/" + fb + "/triage"), "{\"status\":\"ALMOST\"}", 400);
        assertThat(owner(post(C + "/feedback/" + fb + "/triage"), "{\"status\":\"PLANNED\",\"reply\":\"Next sprint\"}", 200).get("status").asText()).isEqualTo("PLANNED");
        assertThat(member(get(C + "/explain?term=break even"), null, 200).get("meaning").asText()).contains("fixed costs");
        assertThat(member(get(C + "/explain?term=blockchain"), null, 200).toString()).contains("known");
        assertThat(member(get(C + "/not-built"), null, 200).toString()).contains("Self-repair assistant");
    }
}
