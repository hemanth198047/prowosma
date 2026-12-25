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

import java.time.LocalDate;
import java.time.DayOfWeek;
import com.prowosma.backend.hr.model.HrWorkPlan;
import com.prowosma.backend.hr.model.HrAttendance;
import com.prowosma.backend.hr.model.HrHoliday;
import com.prowosma.backend.hr.model.HrLeaveRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** HR-018: office capacity, department limits, required office days and the plan-against-actual report. */
class HrWorkPlanLimitsApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    @Autowired ObjectMapper om;

    @BeforeEach void reset() { for (String c : new String[]{"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_work_plans", "hr_workplan_settings", "hr_attendance", "hr_holidays", "hr_leave_requests", "workspace_configs"}) mongoTemplate.remove(new Query(), c); }

    MvcResult call(MockHttpServletRequestBuilder b, String token, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", workspaceId);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(r.getResponse().getContentAsString()); }
    String hire(String first, String email) throws Exception { return hire(first, email, ""); }
    String hire(String first, String email, String extra) throws Exception {
        MvcResult r = call(post(BASE + "/employees"), ownerToken(), "{\"firstName\":\"" + first + "\",\"lastName\":\"Test\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2026-01-05\"" + extra + "}");
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        return json(r).get("id").asText();
    }

    int put_(String token, String day, String mode) throws Exception { return call(put(BASE + "/work-plan/mine/" + day), token, "{\"mode\":\"" + mode + "\"}").getResponse().getStatus(); }
    String day(int n) { return LocalDate.now().plusDays(n).toString(); }
    void settings(String json) throws Exception { MvcResult r = call(put(BASE + "/work-plan/settings"), ownerToken(), json); assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200); }
    JsonNode row(JsonNode rep, String name) { for (JsonNode r : rep.get("people")) if (r.get("name").asText().startsWith(name)) return r; return null; }
    LocalDate nextMonday() { return LocalDate.now().with(DayOfWeek.MONDAY).plusWeeks(1); }
    void plan(String empId, LocalDate d, String mode) { HrWorkPlan p = new HrWorkPlan(); p.setId(workspaceId + ":" + empId + ":" + d); p.setOrganizationId(workspaceId); p.setEmployeeId(empId); p.setDate(d.toString()); p.setMode(mode); mongoTemplate.save(p); }
    void attend(String empId, LocalDate d) { HrAttendance a = new HrAttendance(); a.setId(workspaceId + ":" + empId + ":" + d); a.setOrganizationId(workspaceId); a.setEmployeeId(empId); a.setDate(d.toString()); a.setCheckIn(java.time.Instant.now()); mongoTemplate.save(a); }

    @Test void theOfficeHasALimitAndTheLastPlaceCannotBeTakenTwice() throws Exception {
        hire("Owner", ownerEmail); hire("Mem", memberEmail);
        settings("{\"officeCapacity\":1}");
        String d = day(3);
        assertThat(put_(ownerToken(), d, "IN_OFFICE")).isEqualTo(200);
        MvcResult r = call(put(BASE + "/work-plan/mine/" + d), memberToken(), "{\"mode\":\"IN_OFFICE\"}");
        assertThat(r.getResponse().getStatus()).isEqualTo(409);
        assertThat(r.getResponse().getContentAsString()).contains("OFFICE_FULL");
        assertThat(put_(memberToken(), d, "REMOTE")).as("remote is never limited").isEqualTo(200);
        assertThat(put_(ownerToken(), d, "IN_OFFICE")).as("choosing the place you already hold is fine").isEqualTo(200);
        assertThat(put_(ownerToken(), d, "REMOTE")).isEqualTo(200);
        assertThat(put_(memberToken(), d, "IN_OFFICE")).as("the place is free again").isEqualTo(200);
        assertThat(put_(ownerToken(), day(4), "IN_OFFICE")).as("another day has its own places").isEqualTo(200);
        assertThat(json(call(get(BASE + "/work-plan/team"), memberToken(), null)).get(0).get("officeCapacity").asInt()).isEqualTo(1);
    }

    @Test void aLeaversPlanDoesNotUseUpAPlace() throws Exception {
        String o = hire("Owner", ownerEmail); hire("Mem", memberEmail);
        settings("{\"officeCapacity\":1}");
        String d = day(3);
        assertThat(put_(ownerToken(), d, "IN_OFFICE")).isEqualTo(200);
        MvcResult t = call(post(BASE + "/employees/" + o + "/terminate"), ownerToken(), "{\"exitDate\":\"" + LocalDate.now() + "\",\"reason\":\"left\"}");
        assertThat(t.getResponse().getStatus()).as(t.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(put_(memberToken(), d, "IN_OFFICE")).isEqualTo(200);
    }

    @Test void aDepartmentCanHaveItsOwnLimit() throws Exception {
        MvcResult dm = call(post(BASE + "/departments"), ownerToken(), "{\"name\":\"Eng\"}");
        String dep = json(dm).get("id").asText();
        hire("Owner", ownerEmail); hire("Mem", memberEmail, ",\"departmentId\":\"" + dep + "\"");
        String eng2 = hire("Eng2", "eng2@corp.test", ",\"departmentId\":\"" + dep + "\"");
        settings("{\"departmentCapacity\":{\"" + dep + "\":1}}");
        String d = day(3);
        plan(eng2, LocalDate.parse(d), "IN_OFFICE");
        MvcResult r = call(put(BASE + "/work-plan/mine/" + d), memberToken(), "{\"mode\":\"IN_OFFICE\"}");
        assertThat(r.getResponse().getStatus()).isEqualTo(409);
        assertThat(r.getResponse().getContentAsString()).contains("TEAM_FULL");
        assertThat(put_(ownerToken(), d, "IN_OFFICE")).as("someone outside the department").isEqualTo(200);
    }


    @Test void onlyHrChangesTheLimitsAndTheyAreChecked() throws Exception {
        hire("Owner", ownerEmail); hire("Mem", memberEmail);
        assertThat(call(put(BASE + "/work-plan/settings"), memberToken(), "{\"officeCapacity\":5}").getResponse().getStatus()).isEqualTo(403);
        for (String bad : new String[]{"{\"officeCapacity\":-1}", "{\"officeCapacity\":\"x\"}", "{\"requiredOfficeDays\":6}", "{\"departmentCapacity\":{\"nope\":3}}"})
            assertThat(call(put(BASE + "/work-plan/settings"), ownerToken(), bad).getResponse().getStatus()).as(bad).isEqualTo(400);
        settings("{\"officeCapacity\":10,\"requiredOfficeDays\":3}");
        JsonNode s = json(call(get(BASE + "/work-plan/settings"), memberToken(), null));
        assertThat(s.get("officeCapacity").asInt()).isEqualTo(10);
        assertThat(s.get("requiredOfficeDays").asInt()).isEqualTo(3);
        settings("{}");
        assertThat(json(call(get(BASE + "/work-plan/settings"), memberToken(), null)).get("officeCapacity").asInt()).as("blank means no limit").isEqualTo(0);
    }

    @Test void theReportShowsWhoIsShortOfTheRequiredOfficeDaysAllowingForHolidaysAndLeave() throws Exception {
        String o = hire("Owner", ownerEmail); String m = hire("Mem", memberEmail);
        settings("{\"requiredOfficeDays\":2}");
        LocalDate mon = nextMonday();
        plan(m, mon, "IN_OFFICE"); plan(m, mon.plusDays(1), "IN_OFFICE"); plan(m, mon.plusDays(2), "REMOTE");
        plan(o, mon, "IN_OFFICE"); plan(o, mon.plusDays(1), "REMOTE");
        JsonNode rep = json(call(get(BASE + "/work-plan/report?from=" + mon + "&to=" + mon.plusDays(4)), ownerToken(), null));
        assertThat(rep.get("from").asText()).isEqualTo(mon.toString());
        assertThat(row(rep, "Mem").get("shortOfRequired").asInt()).isZero();
        assertThat(row(rep, "Owner").get("shortOfRequired").asInt()).isEqualTo(1);
        assertThat(rep.get("peopleShort").asInt()).isEqualTo(1);
        // three of the five days are holidays and a fourth is approved leave: only one working day is left, so one office day is enough
        for (int i = 2; i <= 4; i++) { HrHoliday h = new HrHoliday(); h.setOrganizationId(workspaceId); h.setDate(mon.plusDays(i).toString()); h.setName("H" + i); mongoTemplate.save(h); }
        HrLeaveRequest lv = new HrLeaveRequest(); lv.setOrganizationId(workspaceId); lv.setEmployeeId(o); lv.setTypeId("t"); lv.setFromDate(mon.plusDays(1).toString()); lv.setToDate(mon.plusDays(1).toString()); lv.setHalves(2); lv.setStatus("APPROVED"); mongoTemplate.save(lv);
        JsonNode rep2 = json(call(get(BASE + "/work-plan/report?from=" + mon + "&to=" + mon.plusDays(4)), ownerToken(), null));
        assertThat(row(rep2, "Owner").get("weeks").get(0).get("required").asInt()).isEqualTo(1);
        assertThat(row(rep2, "Owner").get("shortOfRequired").asInt()).as("one office day planned and one needed").isZero();
    }

    @Test void theReportComparesPlansWithCheckInsForDaysThatHaveHappened() throws Exception {
        String m = hire("Mem", memberEmail);
        LocalDate mon = LocalDate.now().with(DayOfWeek.MONDAY).minusWeeks(1);
        plan(m, mon, "IN_OFFICE"); plan(m, mon.plusDays(1), "REMOTE");
        attend(m, mon.plusDays(1)); attend(m, mon.plusDays(2));
        JsonNode rep = json(call(get(BASE + "/work-plan/report?from=" + mon + "&to=" + mon.plusDays(6)), memberToken(), null));
        JsonNode me = row(rep, "Mem");
        assertThat(me.get("planned").asInt()).isEqualTo(2);
        assertThat(me.get("attended").asInt()).isEqualTo(2);
        assertThat(me.get("plannedButNoCheckIn").asInt()).as("planned the Monday, never checked in").isEqualTo(1);
        assertThat(me.get("attendedWithoutPlan").asInt()).as("the Wednesday").isEqualTo(1);
    }

    @Test void whoAppearsInTheReport() throws Exception {
        String o = hire("Owner", ownerEmail); String m = hire("Mem", memberEmail);
        JsonNode asMember = json(call(get(BASE + "/work-plan/report"), memberToken(), null));
        assertThat(asMember.get("people")).as("a person sees only themselves").hasSize(1);
        assertThat(json(call(get(BASE + "/work-plan/report"), ownerToken(), null)).get("people")).hasSize(2);
        assertThat(json(call(get(BASE + "/work-plan/report"), otherOwnerToken(), otherWorkspaceId, null)).get("people")).isEmpty();
        assertThat(call(get(BASE + "/work-plan/report?from=2027-01-01&to=2027-12-31"), ownerToken(), null).getResponse().getStatus()).isEqualTo(400);
        assertThat(call(get(BASE + "/work-plan/report?from=2027-02-01&to=2027-01-01"), ownerToken(), null).getResponse().getStatus()).isEqualTo(400);
        assertThat(o + m).isNotBlank();
    }
}
