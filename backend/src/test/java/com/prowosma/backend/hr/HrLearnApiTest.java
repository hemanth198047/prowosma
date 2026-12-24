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

/** LMS-010: courses, server-graded quizzes without the answer key for learners, attempts, certificates with expiry and restart, mandatory training and tenant isolation. */
class HrLearnApiTest extends TwoWorkspaceTestBase {
    @Autowired com.prowosma.backend.hr.learn.LearnService learnService;
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"lms_courses", "lms_paths", "lms_enrollments", "hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "hr_shifts", "hr_shift_assignments", "hr_attendance", "hr_attendance_fixes", "hr_leave_requests", "workspace_configs"};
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

    static final String L = BASE + "/learn";
    int st(MvcResult r) { return r.getResponse().getStatus(); }
    String me;

    @BeforeEach void clean() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        me = owner(post(BASE + "/employees"), "{\"firstName\":\"Lee\",\"lastName\":\"T\",\"workEmail\":\"" + memberEmail + "\",\"joinDate\":\"2026-01-05\"}", 201).get("id").asText();
    }
    String err(MvcResult r) throws Exception { return json(r).path("code").asText(); }
    String quizCourse(String extra) throws Exception {
        String body = "{\"title\":\"Safety\",\"passMark\":70" + (extra.isEmpty() ? "" : "," + extra) + ",\"lessons\":[{\"id\":\"l1\",\"title\":\"Read\",\"kind\":\"TEXT\",\"content\":\"Wear a hat\"}],"
            + "\"questions\":[{\"id\":\"q1\",\"prompt\":\"Hat?\",\"options\":[\"No\",\"Yes\"],\"correctIndex\":1,\"explanation\":\"Always\"},{\"id\":\"q2\",\"prompt\":\"Gloves?\",\"options\":[\"Yes\",\"No\"],\"correctIndex\":0}]}";
        String id = owner(post(L + "/courses"), body, 201).get("id").asText();
        owner(post(L + "/courses/" + id + "/status"), "{\"status\":\"PUBLISHED\"}", 200);
        return id;
    }
    String answers(int q1, int q2) { return "{\"answers\":{\"q1\":\"" + q1 + "\",\"q2\":\"" + q2 + "\"}}"; }

    @Test void coursesAreValidatedLearnersNeverSeeTheAnswerKeyAndEmptyCoursesCannotBePublished() throws Exception {
        assertThat(err(call(post(L + "/courses"), ownerToken(), workspaceId, "{\"title\":\"\"}"))).isEqualTo("INVALID_TITLE");
        assertThat(err(call(post(L + "/courses"), ownerToken(), workspaceId, "{\"title\":\"X\",\"lessons\":[{\"title\":\"v\",\"kind\":\"VIDEO_LINK\",\"url\":\"http://insecure\"}]}"))).isEqualTo("INVALID_URL");
        assertThat(err(call(post(L + "/courses"), ownerToken(), workspaceId, "{\"title\":\"X\",\"questions\":[{\"prompt\":\"Q\",\"options\":[\"a\",\"b\"],\"correctIndex\":5}]}"))).isEqualTo("INVALID_QUESTION");
        assertThat(err(call(post(L + "/courses"), ownerToken(), workspaceId, "{\"title\":\"X\",\"passMark\":150}"))).isEqualTo("INVALID_PASS_MARK");
        String empty = owner(post(L + "/courses"), "{\"title\":\"Empty\"}", 201).get("id").asText();
        assertThat(err(call(post(L + "/courses/" + empty + "/status"), ownerToken(), workspaceId, "{\"status\":\"PUBLISHED\"}"))).isEqualTo("EMPTY");
        String id = quizCourse("");
        assertThat(owner(get(L + "/courses/" + id), null, 200).get("questions").get(0).has("correctIndex")).as("the owner sees the key").isTrue();
        assertThat(json(call(get(L + "/courses/" + id), memberToken(), workspaceId, null)).get("questions").get(0).has("correctIndex")).as("a learner doesn't").isFalse();
        assertThat(st(call(get(L + "/courses/" + empty), memberToken(), workspaceId, null))).as("drafts are hidden").isEqualTo(404);
        assertThat(st(call(post(L + "/courses/" + id + "/assign"), memberToken(), workspaceId, "{\"everyone\":true}"))).isEqualTo(403);
    }

    @Test void theQuizIsGradedOnTheServerAttemptsAreLimitedAndAPassGivesACertificate() throws Exception {
        String id = quizCourse("\"validityMonths\":6,\"mandatory\":true");
        assertThat(err(call(post(L + "/courses/" + id + "/quiz"), memberToken(), workspaceId, answers(1, 0)))).as("not enrolled").isEqualTo("NOT_FOUND");
        JsonNode a = owner(post(L + "/courses/" + id + "/assign"), "{\"everyone\":true,\"dueDate\":\"2999-01-01\"}", 200);
        assertThat(a.get("assigned").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(owner(post(L + "/courses/" + id + "/assign"), "{\"everyone\":true}", 200).get("assigned").asInt()).as("assigning twice adds nobody").isZero();
        assertThat(err(call(post(L + "/courses/" + id + "/assign"), ownerToken(), workspaceId, "{}"))).isEqualTo("NO_TARGET");
        assertThat(err(call(post(L + "/courses/" + id + "/quiz"), memberToken(), workspaceId, answers(1, 0)))).as("lessons come first").isEqualTo("LESSONS_FIRST");
        assertThat(st(call(post(L + "/courses/" + id + "/lessons/nope/done"), memberToken(), workspaceId, null))).isEqualTo(404);
        call(post(L + "/courses/" + id + "/lessons/l1/done"), memberToken(), workspaceId, null);
        JsonNode fail = json(call(post(L + "/courses/" + id + "/quiz"), memberToken(), workspaceId, answers(1, 1)));
        assertThat(fail.get("score").asInt()).as("1 of 2 right").isEqualTo(50);
        assertThat(fail.get("passed").asBoolean()).isFalse(); assertThat(fail.get("attemptsLeft").asInt()).isEqualTo(4);
        assertThat(fail.get("review").get(0).get("explanation").asText()).isEqualTo("Always");
        JsonNode pass = json(call(post(L + "/courses/" + id + "/quiz"), memberToken(), workspaceId, answers(1, 0)));
        assertThat(pass.get("score").asInt()).isEqualTo(100); assertThat(pass.get("passed").asBoolean()).isTrue();
        assertThat(err(call(post(L + "/courses/" + id + "/quiz"), memberToken(), workspaceId, answers(1, 0)))).isEqualTo("ALREADY_PASSED");
        JsonNode cert = json(call(get(L + "/courses/" + id + "/certificate?employeeId=" + me), memberToken(), workspaceId, null));
        assertThat(cert.get("certificateNo").asText()).startsWith("CERT-");
        assertThat(cert.get("validUntil").asText()).isEqualTo(java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusMonths(6).toString());
        assertThat(owner(get(L + "/compliance"), null, 200).get(0).get("passed").asInt()).isEqualTo(1);
        assertThat(st(call(get(L + "/compliance"), memberToken(), workspaceId, null))).isEqualTo(403);
        assertThat(st(call(get(L + "/courses/" + id + "/certificate?employeeId=" + me), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
    }

    @Test void attemptsRunOutHrCanResetThemAndAnExpiredPassMustBeRestarted() throws Exception {
        String id = quizCourse("\"validityMonths\":1");
        owner(post(L + "/courses/" + id + "/assign"), "{\"employeeIds\":[\"" + me + "\"]}", 200);
        call(post(L + "/courses/" + id + "/lessons/l1/done"), memberToken(), workspaceId, null);
        for (int i = 0; i < 5; i++) assertThat(json(call(post(L + "/courses/" + id + "/quiz"), memberToken(), workspaceId, answers(0, 1))).get("passed").asBoolean()).isFalse();
        assertThat(err(call(post(L + "/courses/" + id + "/quiz"), memberToken(), workspaceId, answers(1, 0)))).isEqualTo("NO_ATTEMPTS");
        assertThat(st(call(post(L + "/courses/" + id + "/reset-attempts"), memberToken(), workspaceId, "{\"employeeId\":\"" + me + "\"}"))).isEqualTo(403);
        owner(post(L + "/courses/" + id + "/reset-attempts"), "{\"employeeId\":\"" + me + "\"}", 200);
        assertThat(json(call(post(L + "/courses/" + id + "/quiz"), memberToken(), workspaceId, answers(1, 0))).get("passed").asBoolean()).isTrue();
        assertThat(err(call(post(L + "/courses/" + id + "/restart"), memberToken(), workspaceId, null))).isEqualTo("NOT_EXPIRED");
        // the nightly job lapses a pass whose date has gone by
        mongoTemplate.getCollection("lms_enrollments").updateOne(new org.bson.Document(), new org.bson.Document("$set", new org.bson.Document("expiresOn", "2020-01-01")));
        learnService.expirePasses();
        assertThat(json(call(get(L + "/mine"), memberToken(), workspaceId, null)).get(0).get("status").asText()).isEqualTo("EXPIRED");
        assertThat(err(call(post(L + "/courses/" + id + "/lessons/l1/done"), memberToken(), workspaceId, null))).isEqualTo("EXPIRED");
        JsonNode again = json(call(post(L + "/courses/" + id + "/restart"), memberToken(), workspaceId, null));
        assertThat(again.get("status").asText()).isEqualTo("ENROLLED");
        assertThat(st(call(get(L + "/courses/" + id + "/certificate?employeeId=" + me), memberToken(), workspaceId, null))).as("the old certificate is gone").isEqualTo(404);
    }

    @Test void aCourseWithoutAQuizEndsWhenTheLessonsAreDoneAndPathsEnrolInPublishedCourses() throws Exception {
        String id = owner(post(L + "/courses"), "{\"title\":\"Welcome\",\"lessons\":[{\"id\":\"a\",\"title\":\"One\",\"kind\":\"TEXT\",\"content\":\"hi\"},{\"id\":\"b\",\"title\":\"Two\",\"kind\":\"VIDEO_LINK\",\"url\":\"https://example.com/v\"}]}", 201).get("id").asText();
        owner(post(L + "/courses/" + id + "/status"), "{\"status\":\"PUBLISHED\"}", 200);
        assertThat(err(call(post(L + "/courses/" + id + "/finish"), memberToken(), workspaceId, null))).as("not enrolled").isEqualTo("NOT_FOUND");
        call(post(L + "/courses/" + id + "/enroll"), memberToken(), workspaceId, null);
        assertThat(err(call(post(L + "/courses/" + id + "/finish"), memberToken(), workspaceId, null))).isEqualTo("LESSONS_FIRST");
        call(post(L + "/courses/" + id + "/lessons/a/done"), memberToken(), workspaceId, null);
        call(post(L + "/courses/" + id + "/lessons/b/done"), memberToken(), workspaceId, null);
        assertThat(json(call(post(L + "/courses/" + id + "/finish"), memberToken(), workspaceId, null)).get("status").asText()).isEqualTo("PASSED");
        String draft = owner(post(L + "/courses"), "{\"title\":\"Draft\"}", 201).get("id").asText();
        assertThat(err(call(post(L + "/paths"), ownerToken(), workspaceId, "{\"title\":\"P\",\"courseIds\":[]}"))).isEqualTo("INVALID_COURSES");
        String path = owner(post(L + "/paths"), "{\"title\":\"Onboarding\",\"courseIds\":[\"" + id + "\",\"" + draft + "\"]}", 201).get("id").asText();
        JsonNode en = json(call(post(L + "/paths/" + path + "/enroll"), memberToken(), workspaceId, null));
        assertThat(en.get("enrolledIn").asInt()).isEqualTo(1); assertThat(en.get("skipped").asInt()).isEqualTo(1);
        assertThat(json(call(get(L + "/courses"), otherOwnerToken(), otherWorkspaceId, null))).isEmpty();
    }
}
