package com.prowosma.backend.hr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import org.springframework.mock.web.MockMultipartFile;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** PRF-010: review cycles with weighted criteria, self and manager appraisal, 360 anonymity threshold, calibration with a reason, sharing, acknowledgement, and who sees what. */
class HrPerformanceApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"goals", "hr_review_cycles", "hr_reviews", "hr_feedback", "hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "hr_shifts", "hr_shift_assignments", "hr_attendance", "hr_attendance_fixes", "hr_leave_requests", "workspace_configs"};
    @Autowired ObjectMapper om;
    @Autowired com.prowosma.backend.service.FileStorageService storage;

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(raw(r)); }
    int status(MvcResult r) { return r.getResponse().getStatus(); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    MvcResult asMember(MockHttpServletRequestBuilder b, String body) throws Exception { return call(b, memberToken(), workspaceId, body); }
    String hire(String first, String email, String extra) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2026-01-05\"" + (extra == null ? "" : "," + extra) + "}", 201).get("id").asText();
    }

    String shift(String start, String end, int grace) throws Exception {
        return owner(post(BASE + "/shifts"), "{\"name\":\"S" + start + grace + "\",\"startTime\":\"" + start + "\",\"endTime\":\"" + end + "\",\"graceMinutes\":" + grace + ",\"workdays\":[1,2,3,4,5,6,7],\"timezone\":\"UTC\"}", 201).get("id").asText();
    }
    JsonNode mem(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = asMember(b, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }

    static final String P = BASE + "/perf";
    int st(MvcResult r) { return r.getResponse().getStatus(); }
    String me, boss;

    @BeforeEach void clean() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        boss = owner(post(BASE + "/employees"), "{\"firstName\":\"Boss\",\"lastName\":\"T\",\"workEmail\":\"boss@t.test\",\"joinDate\":\"2020-01-05\"}", 201).get("id").asText();
        me = owner(post(BASE + "/employees"), "{\"firstName\":\"Lee\",\"lastName\":\"T\",\"workEmail\":\"" + memberEmail + "\",\"joinDate\":\"2024-01-05\",\"managerId\":\"" + boss + "\"}", 201).get("id").asText();
    }
    String err(MvcResult r) throws Exception { return json(r).path("code").asText(); }
    static final String CRIT = "[{\"id\":\"a\",\"name\":\"Delivery\",\"weight\":60},{\"id\":\"b\",\"name\":\"Teamwork\",\"weight\":40}]";
    String cycle() throws Exception { return owner(post(P + "/cycles"), "{\"name\":\"2026 H1\",\"startDate\":\"2026-01-01\",\"endDate\":\"2026-06-30\",\"criteria\":" + CRIT + "}", 201).get("id").asText(); }
    String ratings(int a, int b) { return "{\"summary\":\"ok\",\"ratings\":{\"a\":" + a + ",\"b\":" + b + "}}"; }

    @Test void cyclesNeedWeightsThatAddToOneHundredAndAreLockedOnceOpen() throws Exception {
        assertThat(err(call(post(P + "/cycles"), ownerToken(), workspaceId, "{\"name\":\"X\",\"startDate\":\"2026-01-01\",\"endDate\":\"2026-06-30\",\"criteria\":[{\"id\":\"a\",\"name\":\"A\",\"weight\":50}]}"))).isEqualTo("WEIGHTS");
        assertThat(err(call(post(P + "/cycles"), ownerToken(), workspaceId, "{\"name\":\"X\",\"startDate\":\"2026-07-01\",\"endDate\":\"2026-06-30\",\"criteria\":" + CRIT + "}"))).isEqualTo("INVALID_DATES");
        assertThat(err(call(post(P + "/cycles"), ownerToken(), workspaceId, "{\"name\":\"X\",\"startDate\":\"2026-01-01\",\"endDate\":\"2026-06-30\",\"criteria\":[]}"))).isEqualTo("INVALID_CRITERIA");
        assertThat(st(call(post(P + "/cycles"), memberToken(), workspaceId, "{}"))).isEqualTo(403);
        String id = cycle();
        owner(post(P + "/cycles/" + id + "/advance"), null, 200);
        assertThat(err(call(put(P + "/cycles/" + id), ownerToken(), workspaceId, "{\"name\":\"Changed\",\"startDate\":\"2026-01-01\",\"endDate\":\"2026-06-30\",\"criteria\":" + CRIT + "}"))).as("criteria must not change mid-cycle").isEqualTo("LOCKED");
        assertThat(owner(get(P + "/cycles/" + id + "/reviews?scope=ALL"), null, 200)).as("one review for every active employee").hasSize(2);
    }

    @Test void theWholeReviewFromSelfAppraisalToAcknowledgementHidesWhatItShouldAndNeedsAReasonForABigDifference() throws Exception {
        String id = cycle();
        assertThat(err(call(post(P + "/cycles/" + id + "/advance"), memberToken(), workspaceId, null))).isNotBlank();
        owner(post(P + "/cycles/" + id + "/advance"), null, 200);
        String rid = json(call(get(P + "/cycles/" + id + "/reviews?scope=MINE"), memberToken(), workspaceId, null)).get(0).get("id").asText();
        assertThat(err(call(post(P + "/reviews/" + rid + "/self"), memberToken(), workspaceId, "{\"ratings\":{\"a\":4}}"))).isEqualTo("MISSING_RATING");
        assertThat(err(call(post(P + "/reviews/" + rid + "/self"), memberToken(), workspaceId, ratings(6, 3)))).isEqualTo("INVALID_RATING");
        assertThat(st(call(post(P + "/reviews/" + rid + "/self"), memberToken(), workspaceId, ratings(5, 5)))).isEqualTo(200);
        assertThat(err(call(post(P + "/reviews/" + rid + "/self"), memberToken(), workspaceId, ratings(5, 5)))).isEqualTo("ALREADY_SUBMITTED");
        assertThat(st(call(post(P + "/reviews/" + rid + "/manager"), memberToken(), workspaceId, ratings(5, 5)))).as("you can't write your own manager appraisal").isEqualTo(403);
        JsonNode mgr = owner(post(P + "/reviews/" + rid + "/manager"), ratings(4, 3), 200);
        assertThat(mgr.get("manager").get("weighted").decimalValue()).as("4 x 60% + 3 x 40%").isEqualByComparingTo("3.6");
        JsonNode seen = json(call(get(P + "/reviews/" + rid), memberToken(), workspaceId, null));
        assertThat(seen.get("manager").get("hidden").asBoolean()).as("the employee can't see the manager's appraisal before sharing").isTrue();
        assertThat(seen.get("finalRating").isNull()).isTrue();
        assertThat(err(call(post(P + "/reviews/" + rid + "/calibrate"), ownerToken(), workspaceId, "{\"finalRating\":3.6}"))).isEqualTo("NOT_CALIBRATION");
        owner(post(P + "/cycles/" + id + "/advance"), null, 200);
        assertThat(err(call(post(P + "/reviews/" + rid + "/calibrate"), ownerToken(), workspaceId, "{\"finalRating\":5}"))).as("far from 3.6 with no reason").isEqualTo("REASON_REQUIRED");
        assertThat(err(call(post(P + "/reviews/" + rid + "/calibrate"), ownerToken(), workspaceId, "{\"finalRating\":9}"))).isEqualTo("INVALID_RATING");
        assertThat(err(call(post(P + "/reviews/" + rid + "/share"), ownerToken(), workspaceId, null))).isEqualTo("NOT_CALIBRATED");
        owner(post(P + "/reviews/" + rid + "/calibrate"), "{\"finalRating\":4.4,\"note\":\"Led the migration, discussed with the panel\"}", 200);
        assertThat(err(call(post(P + "/reviews/" + rid + "/acknowledge"), memberToken(), workspaceId, "{}"))).isEqualTo("NOT_SHARED");
        owner(post(P + "/reviews/" + rid + "/share"), null, 200);
        JsonNode after = json(call(get(P + "/reviews/" + rid), memberToken(), workspaceId, null));
        assertThat(after.get("finalRating").decimalValue()).isEqualByComparingTo("4.4");
        assertThat(after.get("manager").get("weighted").decimalValue()).isEqualByComparingTo("3.6");
        assertThat(after.get("calibrationNote").isNull()).as("the employee never sees calibration notes").isTrue();
        assertThat(st(call(post(P + "/reviews/" + rid + "/acknowledge"), memberToken(), workspaceId, "{\"comment\":\"I see it differently on teamwork\"}"))).isEqualTo(200);
        JsonNode an = owner(get(P + "/cycles/" + id + "/analytics"), null, 200);
        assertThat(an.get("byStatus").get("ACKNOWLEDGED").asInt()).isEqualTo(1);
        assertThat(an.get("note").asText()).contains("Descriptive only");
        assertThat(st(call(get(P + "/reviews/" + rid), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
    }

    @Test void threeSixtyResultsAppearOnlyOnceThreePeopleHaveAnsweredAndNeverNameAnyone() throws Exception {
        String id = cycle();
        owner(post(P + "/cycles/" + id + "/advance"), null, 200);
        String rid = id + ":" + me;
        assertThat(err(call(post(P + "/reviews/" + rid + "/peers"), ownerToken(), workspaceId, "{\"peerIds\":[\"" + me + "\"]}"))).as("not yourself").isEqualTo("INVALID_PEERS");
        owner(post(P + "/reviews/" + rid + "/peers"), "{\"peerIds\":[\"" + boss + "\"]}", 200);
        assertThat(json(call(get(P + "/reviews/" + rid), memberToken(), workspaceId, null)).has("peerIds")).as("the person reviewed doesn't see who was asked").isFalse();
        for (int i = 1; i <= 3; i++) {
            mongoTemplate.getCollection("hr_feedback").insertOne(new org.bson.Document("organizationId", workspaceId).append("fromId", "peer" + i).append("toId", me).append("kind", "PEER_360").append("cycleId", id)
                .append("ratings", new org.bson.Document("a", 3 + (i % 2)).append("b", 4)).append("text", "comment " + i));
            JsonNode sum = owner(get(P + "/reviews/" + rid + "/peer-summary"), null, 200);
            if (i < 3) assertThat(sum.get("hidden").asBoolean()).as("only " + i + " answered").isTrue();
            else { assertThat(sum.has("hidden")).isFalse(); assertThat(sum.get("averages").get("Teamwork").decimalValue()).isEqualByComparingTo("4.0"); assertThat(sum.toString()).doesNotContain("peer1").doesNotContain("fromId"); }
        }
    }

    @Test void goalsCanBeLinkedToAReviewByTheManagerOrHr_onlyFromThisCompany_andShowOnTheReview() throws Exception {
        String id = cycle();
        owner(post(P + "/cycles/" + id + "/advance"), null, 200);
        String rid = json(call(get(P + "/cycles/" + id + "/reviews?scope=MINE"), memberToken(), workspaceId, null)).get(0).get("id").asText();
        com.prowosma.backend.model.Goal g1 = new com.prowosma.backend.model.Goal(); g1.setOrganizationId(workspaceId); g1.setTitle("Ship v2"); g1.setProgress(40);
        com.prowosma.backend.model.Goal g2 = new com.prowosma.backend.model.Goal(); g2.setOrganizationId(otherWorkspaceId); g2.setTitle("Other company goal");
        mongoTemplate.insert(g1); mongoTemplate.insert(g2);
        String body = "{\"goalIds\":[\"" + g1.getId() + "\"]}";
        assertThat(st(call(put(P + "/reviews/" + rid + "/goals"), memberToken(), workspaceId, body))).as("not your own review").isEqualTo(403);
        assertThat(err(call(put(P + "/reviews/" + rid + "/goals"), ownerToken(), workspaceId, "{\"goalIds\":[\"" + g2.getId() + "\"]}"))).isEqualTo("INVALID_GOAL");
        assertThat(err(call(put(P + "/reviews/" + rid + "/goals"), ownerToken(), workspaceId, "{\"goalIds\":\"x\"}"))).isEqualTo("INVALID_GOALS");
        JsonNode v = owner(put(P + "/reviews/" + rid + "/goals"), body, 200);
        assertThat(v.get("goals")).hasSize(1);
        assertThat(v.get("goals").get(0).get("title").asText()).isEqualTo("Ship v2");
        assertThat(v.get("goals").get(0).get("progress").asInt()).isEqualTo(40);
        // the person reviewed sees the linked goal on their own review; the rating is untouched
        JsonNode mine = json(call(get(P + "/reviews/" + rid), memberToken(), workspaceId, null));
        assertThat(mine.get("goals")).hasSize(1);
        assertThat(mine.get("finalRating").isNull()).isTrue();
        // a goal that is later deleted drops out of the list instead of breaking it
        mongoTemplate.remove(Query.query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(g1.getId())), "goals");
        assertThat(json(call(get(P + "/reviews/" + rid), memberToken(), workspaceId, null)).get("goals")).isEmpty();
        // another company cannot reach the review
        assertThat(st(call(put(P + "/reviews/" + rid + "/goals"), otherOwnerToken(), otherWorkspaceId, body))).isEqualTo(404);
    }
}
