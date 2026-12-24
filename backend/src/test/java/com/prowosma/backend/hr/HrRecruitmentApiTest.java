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

/** REC-001: requisition to hire through the HTTP API: separate approvers, stage rules, panel-only scorecards, one offer at a time, conversion once. */
class HrRecruitmentApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"rec_requisitions", "rec_jobs", "rec_candidates", "rec_applications", "rec_interviews", "rec_scorecards", "rec_offers", "hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "hr_shifts", "hr_shift_assignments", "hr_attendance", "hr_attendance_fixes", "hr_leave_requests", "workspace_configs"};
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

    static final String R = BASE + "/recruiting";

    @BeforeEach void clean() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        owner(post(BASE + "/employees"), "{\"firstName\":\"Panel\",\"lastName\":\"T\",\"workEmail\":\"" + memberEmail + "\",\"joinDate\":\"2026-01-05\"}", 201);
    }
    JsonNode asAdmin2(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = asMember(b, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    void memberIsAdmin(boolean on) throws Exception { owner(put(BASE + "/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":" + on + "}", 200); }
    String err(MvcResult r) throws Exception { return json(r).path("code").asText(); }
    String employeeIdOf(String email) throws Exception {
        for (JsonNode e : owner(get(BASE + "/employees"), null, 200).path("items").isMissingNode() ? owner(get(BASE + "/employees"), null, 200) : owner(get(BASE + "/employees"), null, 200).path("items"))
            if (email.equalsIgnoreCase(e.path("workEmail").asText())) return e.get("id").asText();
        throw new AssertionError("employee not found");
    }

    @Test void aRequisitionNeedsAnotherAdministratorBeforeAJobCanBeOpened() throws Exception {
        assertThat(err(call(post(R + "/requisitions"), ownerToken(), workspaceId, "{\"title\":\"Engineer\",\"headcount\":0,\"justification\":\"Growth\"}"))).isEqualTo("INVALID_HEADCOUNT");
        assertThat(err(call(post(R + "/requisitions"), ownerToken(), workspaceId, "{\"title\":\"\",\"headcount\":1,\"justification\":\"Growth\"}"))).isEqualTo("INVALID_TITLE");
        String req = owner(post(R + "/requisitions"), "{\"title\":\"Engineer\",\"headcount\":1,\"justification\":\"Growth\"}", 201).get("id").asText();
        assertThat(status(asMember(get(R + "/requisitions"), null))).as("HR only").isEqualTo(403);
        assertThat(err(call(post(R + "/jobs"), ownerToken(), workspaceId, "{\"requisitionId\":\"" + req + "\",\"description\":\"Build\"}"))).isEqualTo("REQUISITION_NOT_APPROVED");
        assertThat(err(call(post(R + "/requisitions/" + req + "/approve"), ownerToken(), workspaceId, "{}"))).as("the requester is refused first").isEqualTo("FORBIDDEN");
        owner(post(R + "/requisitions/" + req + "/submit"), null, 200);
        assertThat(status(call(post(R + "/requisitions/" + req + "/approve"), ownerToken(), workspaceId, "{}"))).as("not your own").isEqualTo(403);
        memberIsAdmin(true);
        assertThat(err(asMember(post(R + "/requisitions/" + req + "/reject"), "{}"))).isEqualTo("INVALID_NOTE");
        asAdmin2(post(R + "/requisitions/" + req + "/approve"), "{}", 200);
        assertThat(err(asMember(post(R + "/requisitions/" + req + "/approve"), "{}"))).as("decided once").isEqualTo("WRONG_STATE");
        assertThat(owner(post(R + "/jobs"), "{\"requisitionId\":\"" + req + "\",\"description\":\"Build\",\"employmentType\":\"FULL_TIME\"}", 201).get("status").asText()).isEqualTo("OPEN");
        assertThat(err(call(post(R + "/jobs"), ownerToken(), workspaceId, "{\"requisitionId\":\"" + req + "\",\"description\":\"Build\",\"employmentType\":\"WEIRD\"}"))).isEqualTo("INVALID_EMPLOYMENTTYPE");
        assertThat(json(call(get(R + "/requisitions"), otherOwnerToken(), otherWorkspaceId, null))).isEmpty();
    }

    @Test void theWholePathFromCandidateToEmployeeWorksOnceAndEveryStepIsGuarded() throws Exception {
        String req = owner(post(R + "/requisitions"), "{\"title\":\"Engineer\",\"headcount\":1,\"justification\":\"Growth\"}", 201).get("id").asText();
        owner(post(R + "/requisitions/" + req + "/submit"), null, 200);
        memberIsAdmin(true);
        asAdmin2(post(R + "/requisitions/" + req + "/approve"), "{}", 200);
        String job = owner(post(R + "/jobs"), "{\"requisitionId\":\"" + req + "\",\"description\":\"Build\"}", 201).get("id").asText();
        // candidates
        assertThat(err(call(post(R + "/candidates"), ownerToken(), workspaceId, "{\"firstName\":\"Zed\",\"lastName\":\"Q\",\"email\":\"nope\"}"))).isEqualTo("INVALID_EMAIL");
        assertThat(err(call(post(R + "/candidates"), ownerToken(), workspaceId, "{\"firstName\":\"Zed\",\"lastName\":\"Q\",\"email\":\"z@q.test\",\"source\":\"REFERRAL\",\"referrerId\":\"ghost\"}"))).isEqualTo("INVALID_REFERRER");
        String cand = owner(post(R + "/candidates"), "{\"firstName\":\"Zed\",\"lastName\":\"Q\",\"email\":\"Z@Q.test\",\"tags\":[\"Java\",\"java\"]}", 201).get("id").asText();
        assertThat(err(call(post(R + "/candidates"), ownerToken(), workspaceId, "{\"firstName\":\"Zed\",\"lastName\":\"Q\",\"email\":\"z@q.test\"}"))).isEqualTo("CANDIDATE_EXISTS");
        String app = owner(post(R + "/applications"), "{\"candidateId\":\"" + cand + "\",\"jobId\":\"" + job + "\"}", 201).get("id").asText();
        assertThat(err(call(post(R + "/applications"), ownerToken(), workspaceId, "{\"candidateId\":\"" + cand + "\",\"jobId\":\"" + job + "\"}"))).isEqualTo("ALREADY_APPLIED");
        // stages: hired only by converting; a rejection needs a reason; too early for an offer
        assertThat(err(call(post(R + "/applications/" + app + "/stage"), ownerToken(), workspaceId, "{\"stage\":\"HIRED\"}"))).isEqualTo("INVALID_STAGE");
        assertThat(err(call(post(R + "/applications/" + app + "/stage"), ownerToken(), workspaceId, "{\"stage\":\"REJECTED\"}"))).isEqualTo("REASON_REQUIRED");
        assertThat(err(call(post(R + "/applications/" + app + "/stage"), ownerToken(), workspaceId, "{\"stage\":\"OFFER\"}"))).isEqualTo("TOO_EARLY");
        // interview with the member on the panel
        String panelist = employeeIdOf(memberEmail);
        String when = java.time.Instant.now().plusSeconds(30).toString();
        assertThat(err(call(post(R + "/applications/" + app + "/interviews"), ownerToken(), workspaceId, "{\"round\":\"Tech\",\"scheduledAt\":\"" + when + "\",\"panel\":[]}"))).isEqualTo("INVALID_PANEL");
        assertThat(err(call(post(R + "/applications/" + app + "/interviews"), ownerToken(), workspaceId, "{\"round\":\"Tech\",\"scheduledAt\":\"yesterday\",\"panel\":[\"" + panelist + "\"]}"))).isEqualTo("INVALID_TIME");
        String iv = owner(post(R + "/applications/" + app + "/interviews"), "{\"round\":\"Tech\",\"scheduledAt\":\"" + when + "\",\"panel\":[\"" + panelist + "\"]}", 201).get("id").asText();
        assertThat(owner(get(R + "/applications?jobId=" + job), null, 200).get(0).get("stage").asText()).as("scheduling moves it to interview").isEqualTo("INTERVIEW");
        memberIsAdmin(false);
        // scorecards: the panel member only, once, within 1 to 5
        assertThat(status(call(post(R + "/interviews/" + iv + "/scorecards"), ownerToken(), workspaceId, "{\"rating\":4,\"recommendation\":\"YES\",\"comments\":\"x\"}"))).as("not on the panel").isEqualTo(404);
        assertThat(err(asMember(post(R + "/interviews/" + iv + "/scorecards"), "{\"rating\":6,\"recommendation\":\"YES\",\"comments\":\"x\"}"))).isEqualTo("INVALID_RATING");
        assertThat(err(asMember(post(R + "/interviews/" + iv + "/scorecards"), "{\"rating\":4,\"recommendation\":\"MAYBE\",\"comments\":\"x\"}"))).isEqualTo("INVALID_RECOMMENDATION");
        asAdmin2(post(R + "/interviews/" + iv + "/scorecards"), "{\"rating\":4,\"recommendation\":\"YES\",\"comments\":\"Solid\"}", 201);
        assertThat(err(asMember(post(R + "/interviews/" + iv + "/scorecards"), "{\"rating\":5,\"recommendation\":\"STRONG_YES\",\"comments\":\"again\"}"))).isEqualTo("ALREADY_SUBMITTED");
        assertThat(owner(get(R + "/interviews/" + iv + "/scorecards"), null, 200)).hasSize(1);
        // offer
        owner(post(R + "/applications/" + app + "/stage"), "{\"stage\":\"OFFER\"}", 200);
        String start = java.time.LocalDate.now().plusDays(30).toString();
        String ob = "{\"startDate\":\"" + start + "\",\"currency\":\"inr\",\"monthlyAmount\":\"50000.00\"}";
        assertThat(err(call(post(R + "/applications/" + app + "/offers"), ownerToken(), workspaceId, ob.replace(start, "2020-01-01")))).isEqualTo("INVALID_DATE");
        assertThat(err(call(post(R + "/applications/" + app + "/offers"), ownerToken(), workspaceId, ob.replace("50000.00", "-1")))).isEqualTo("INVALID_AMOUNT");
        String offer = owner(post(R + "/applications/" + app + "/offers"), ob, 201).get("id").asText();
        assertThat(err(call(post(R + "/applications/" + app + "/offers"), ownerToken(), workspaceId, ob))).isEqualTo("OFFER_OPEN");
        assertThat(err(call(post(R + "/offers/" + offer + "/sent"), ownerToken(), workspaceId, null))).as("not approved").isEqualTo("WRONG_STATE");
        owner(post(R + "/offers/" + offer + "/submit"), null, 200);
        assertThat(status(call(post(R + "/offers/" + offer + "/approve"), ownerToken(), workspaceId, null))).as("not your own offer").isEqualTo(403);
        memberIsAdmin(true);
        asAdmin2(post(R + "/offers/" + offer + "/approve"), null, 200);
        assertThat(err(call(post(R + "/offers/" + offer + "/convert"), ownerToken(), workspaceId, "{}"))).as("not accepted").isEqualTo("WRONG_STATE");
        owner(post(R + "/offers/" + offer + "/sent"), null, 200);
        owner(post(R + "/offers/" + offer + "/accepted"), "{\"notes\":\"Wants a later start\"}", 200);
        JsonNode done = owner(post(R + "/offers/" + offer + "/convert"), "{}", 200);
        assertThat(done.get("employee").get("firstName").asText()).isEqualTo("Zed");
        assertThat(err(call(post(R + "/offers/" + offer + "/convert"), ownerToken(), workspaceId, "{}"))).as("only once").isEqualTo("WRONG_STATE");
        assertThat(mongoTemplate.count(new Query(), "hr_employees")).as("the panel member and the new hire").isEqualTo(2);
        assertThat(owner(get(R + "/applications?jobId=" + job), null, 200).get(0).get("stage").asText()).isEqualTo("HIRED");
        assertThat(err(call(post(R + "/applications/" + app + "/stage"), ownerToken(), workspaceId, "{\"stage\":\"SCREEN\"}"))).isEqualTo("FINAL");
        JsonNode an = owner(get(R + "/analytics"), null, 200);
        assertThat(an.get("hires").asInt()).isEqualTo(1);
        assertThat(an.get("openJobs").asInt()).as("the only position is filled, so the job closed").isZero();
        assertThat(err(call(post(R + "/applications"), ownerToken(), workspaceId, "{\"candidateId\":\"" + cand + "\",\"jobId\":\"" + job + "\"}"))).isEqualTo("JOB_CLOSED");
        assertThat(json(call(get(R + "/candidates"), otherOwnerToken(), otherWorkspaceId, null))).isEmpty();
    }
}
