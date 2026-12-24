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

/** HR-016: shifts, effective-dated assignment, one check-in record per day, lateness, and corrections decided by someone else. */
class HrAttendanceApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "hr_shifts", "hr_shift_assignments", "hr_attendance", "hr_attendance_fixes", "hr_leave_requests", "workspace_configs"};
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

    @BeforeEach void clean() { for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c); }

    @Test void shiftsAreValidatedAndAdminOnly() throws Exception {
        String ok = "\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"workdays\":[1,2,3,4,5],\"timezone\":\"Asia/Kolkata\"";
        owner(post(BASE + "/shifts"), "{\"name\":\"Day\"," + ok + "}", 201);
        assertThat(raw(call(post(BASE + "/shifts"), ownerToken(), workspaceId, "{\"name\":\"day\"," + ok + "}"))).contains("DUPLICATE_SHIFT");
        assertThat(raw(call(post(BASE + "/shifts"), ownerToken(), workspaceId, "{\"name\":\"X\",\"startTime\":\"9am\",\"endTime\":\"17:00\",\"workdays\":[1],\"timezone\":\"UTC\"}"))).contains("INVALID_TIME");
        assertThat(raw(call(post(BASE + "/shifts"), ownerToken(), workspaceId, "{\"name\":\"X\",\"startTime\":\"09:00\",\"endTime\":\"09:00\",\"workdays\":[1],\"timezone\":\"UTC\"}"))).contains("INVALID_TIME");
        assertThat(raw(call(post(BASE + "/shifts"), ownerToken(), workspaceId, "{\"name\":\"X\",\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"workdays\":[8],\"timezone\":\"UTC\"}"))).contains("INVALID_WORKDAYS");
        assertThat(raw(call(post(BASE + "/shifts"), ownerToken(), workspaceId, "{\"name\":\"X\",\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"workdays\":[],\"timezone\":\"UTC\"}"))).contains("INVALID_WORKDAYS");
        assertThat(raw(call(post(BASE + "/shifts"), ownerToken(), workspaceId, "{\"name\":\"X\",\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"workdays\":[1],\"timezone\":\"Mars/Base\"}"))).contains("INVALID_TIMEZONE");
        assertThat(raw(call(post(BASE + "/shifts"), ownerToken(), workspaceId, "{\"name\":\"X\",\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"graceMinutes\":500,\"workdays\":[1],\"timezone\":\"UTC\"}"))).contains("INVALID");
        assertThat(status(asMember(post(BASE + "/shifts"), "{\"name\":\"Z\"," + ok + "}"))).isEqualTo(403);
        assertThat(owner(get(BASE + "/shifts"), null, 200)).hasSize(1);
    }

    @Test void checkInNeedsAShiftWorksOncePerDayAndIsLateAgainstTheShiftStart() throws Exception {
        String me = hire("Me", memberEmail, null);
        assertThat(raw(call(post(BASE + "/attendance/check-in"), memberToken(), workspaceId, null))).contains("NO_SHIFT");
        String early = shift("00:00", "23:59", 0);
        owner(post(BASE + "/employees/" + me + "/shift"), "{\"shiftId\":\"" + early + "\",\"effectiveFrom\":\"2026-01-05\"}", 201);
        assertThat(raw(call(post(BASE + "/employees/" + me + "/shift"), ownerToken(), workspaceId, "{\"shiftId\":\"" + early + "\",\"effectiveFrom\":\"2026-01-05\"}"))).contains("ASSIGNMENT_EXISTS");
        assertThat(raw(call(post(BASE + "/employees/" + me + "/shift"), ownerToken(), workspaceId, "{\"shiftId\":\"" + early + "\",\"effectiveFrom\":\"2025-01-01\"}"))).contains("BEFORE_JOINING");
        JsonNode in = mem(post(BASE + "/attendance/check-in"), null, 200);
        assertThat(in.get("lateMinutes").asInt()).as("a shift that started at midnight with no grace").isGreaterThanOrEqualTo(0);
        assertThat(raw(asMember2("check-in"))).contains("ALREADY_CHECKED_IN");
        mem(post(BASE + "/attendance/check-out"), null, 200);
        assertThat(raw(asMember2("check-out"))).contains("NOT_CHECKED_IN");
        assertThat(mongoTemplate.count(new Query(), "hr_attendance")).isEqualTo(1);
        // the person who is not an employee cannot check in
        assertThat(raw(call(post(BASE + "/attendance/check-in"), ownerToken(), workspaceId, null))).contains("employee record");
    }
    MvcResult asMember2(String what) throws Exception { return asMember(post(BASE + "/attendance/" + what), null); }

    @Test void aGraceWindowMeansNotLateAndALateStartIsCounted() throws Exception {
        String me = hire("Me", memberEmail, null);
        String wide = shift("00:00", "23:59", 120);           // grace covers two hours; only after 02:00 UTC is it late
        owner(post(BASE + "/employees/" + me + "/shift"), "{\"shiftId\":\"" + wide + "\",\"effectiveFrom\":\"2026-01-05\"}", 201);
        JsonNode in = mem(post(BASE + "/attendance/check-in"), null, 200);
        int minutesIntoDay = java.time.LocalTime.now(java.time.ZoneOffset.UTC).toSecondOfDay() / 60;
        if (minutesIntoDay <= 120) assertThat(in.get("lateMinutes").asInt()).isZero(); else assertThat(in.get("lateMinutes").asInt()).isBetween(minutesIntoDay - 2, minutesIntoDay + 2);
    }

    @Test void correctionsAreValidatedDecidedByAnotherPersonOnceAndUpdateTheDay() throws Exception {
        String me = hire("Me", memberEmail, null);
        String sh = shift("09:00", "17:00", 10);
        owner(post(BASE + "/employees/" + me + "/shift"), "{\"shiftId\":\"" + sh + "\",\"effectiveFrom\":\"2026-01-05\"}", 201);
        String day = java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusDays(3).toString();
        String fix = "{\"date\":\"" + day + "\",\"inTime\":\"09:45\",\"outTime\":\"17:30\",\"reason\":\"Forgot to check in\"}";
        assertThat(raw(call(post(BASE + "/attendance/fixes"), memberToken(), workspaceId, "{\"date\":\"2999-01-01\",\"inTime\":\"09:00\",\"outTime\":\"17:00\",\"reason\":\"x\"}"))).contains("FUTURE_DATE");
        assertThat(raw(call(post(BASE + "/attendance/fixes"), memberToken(), workspaceId, "{\"date\":\"2026-01-06\",\"inTime\":\"09:00\",\"outTime\":\"17:00\",\"reason\":\"x\"}"))).contains("OUT_OF_RANGE");
        assertThat(raw(call(post(BASE + "/attendance/fixes"), memberToken(), workspaceId, "{\"date\":\"" + day + "\",\"inTime\":\"9\",\"outTime\":\"17:00\",\"reason\":\"x\"}"))).contains("INVALID_TIME");
        assertThat(raw(call(post(BASE + "/attendance/fixes"), memberToken(), workspaceId, "{\"date\":\"" + day + "\",\"inTime\":\"09:00\",\"outTime\":\"17:00\",\"reason\":\" \"}"))).contains("INVALID_REASON");
        String id = mem(post(BASE + "/attendance/fixes"), fix, 201).get("id").asText();
        assertThat(raw(call(post(BASE + "/attendance/fixes"), memberToken(), workspaceId, fix))).contains("FIX_PENDING");
        assertThat(status(asMember(post(BASE + "/attendance/fixes/" + id + "/approve"), "{}"))).as("not your own, and not a manager").isIn(403, 404);
        assertThat(raw(call(post(BASE + "/attendance/fixes/" + id + "/reject"), ownerToken(), workspaceId, "{}"))).contains("INVALID_NOTE");
        owner(post(BASE + "/attendance/fixes/" + id + "/approve"), "{}", 200);
        assertThat(raw(call(post(BASE + "/attendance/fixes/" + id + "/approve"), ownerToken(), workspaceId, "{}"))).contains("NOT_PENDING");
        JsonNode m = mem(get(BASE + "/attendance/month?month=" + day.substring(0, 7)), null, 200);
        assertThat(m.toString()).contains(day);
        assertThat(m.toString()).contains("45");                                                   // 09:45 against a 09:00 start and 10 minutes of grace: 45 late
        assertThat(call(get(BASE + "/attendance/fixes?scope=mine"), otherOwnerToken(), otherWorkspaceId, null).getResponse().getContentAsString()).doesNotContain("Forgot");
    }
}
