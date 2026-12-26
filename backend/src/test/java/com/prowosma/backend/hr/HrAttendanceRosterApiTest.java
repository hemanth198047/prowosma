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

/** HR-016: rotating rosters, half-day and early-leave rules, and the unpaid days HR confirms for payroll. */
class HrAttendanceRosterApiTest extends TwoWorkspaceTestBase {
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

    @BeforeEach void clean() { for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c); mongoTemplate.remove(new Query(), "hr_shift_rotations"); mongoTemplate.remove(new Query(), "hr_attendance_lop"); }

    String named(String name, String start, String end, String extra) throws Exception {
        return owner(post(BASE + "/shifts"), "{\"name\":\"" + name + "\",\"startTime\":\"" + start + "\",\"endTime\":\"" + end + "\",\"workdays\":[1,2,3,4,5,6,7],\"timezone\":\"UTC\"" + extra + "}", 201).get("id").asText();
    }

    @Test void aRotationPutsTheRightShiftOnEachDateAndIsValidated() throws Exception {
        String me = hire("Me", memberEmail, null);
        String early = named("Early", "06:00", "14:00", ""), late = named("Late", "14:00", "22:00", "");
        assertThat(raw(call(post(BASE + "/shift-rotations"), ownerToken(), workspaceId, "{\"name\":\"R\",\"anchorDate\":\"2026-03-02\",\"stepDays\":7,\"shiftIds\":[\"" + early + "\"]}"))).as("one step is no rotation").contains("INVALID_STEPS");
        assertThat(raw(call(post(BASE + "/shift-rotations"), ownerToken(), workspaceId, "{\"name\":\"R\",\"anchorDate\":\"2026-03-02\",\"stepDays\":0,\"shiftIds\":[\"" + early + "\",\"" + late + "\"]}"))).contains("INVALID_STEP");
        assertThat(raw(call(post(BASE + "/shift-rotations"), ownerToken(), workspaceId, "{\"name\":\"R\",\"anchorDate\":\"2026-03-02\",\"stepDays\":7,\"shiftIds\":[\"" + early + "\",\"nope\"]}"))).contains("INVALID_SHIFT");
        assertThat(status(asMember(post(BASE + "/shift-rotations"), "{}"))).isEqualTo(403);
        String rot = owner(post(BASE + "/shift-rotations"), "{\"name\":\"Weekly\",\"anchorDate\":\"2026-03-02\",\"stepDays\":7,\"shiftIds\":[\"" + early + "\",\"" + late + "\"]}", 201).get("id").asText();
        assertThat(raw(call(post(BASE + "/shift-rotations"), ownerToken(), workspaceId, "{\"name\":\"weekly\",\"anchorDate\":\"2026-03-02\",\"stepDays\":7,\"shiftIds\":[\"" + early + "\",\"" + late + "\"]}"))).contains("NAME_TAKEN");
        owner(post(BASE + "/employees/" + me + "/shift"), "{\"rotationId\":\"" + rot + "\",\"effectiveFrom\":\"2026-01-05\"}", 201);
        JsonNode days = owner(get(BASE + "/attendance/month?employeeId=" + me + "&month=2026-03"), null, 200).get("days");
        // the pattern counts back from the anchor too: 1 March is the last day of the previous (Late) week
        assertThat(days.get(0).get("shift").asText()).isEqualTo("Late");
        assertThat(days.get(1).get("shift").asText()).isEqualTo("Early");     // 2 March: first day of the anchor week
        assertThat(days.get(7).get("shift").asText()).isEqualTo("Early");     // 8 March: last day of that week
        assertThat(days.get(8).get("shift").asText()).isEqualTo("Late");      // 9 March
        assertThat(days.get(15).get("shift").asText()).isEqualTo("Early");    // 16 March: the cycle starts again
        assertThat(raw(call(post(BASE + "/employees/" + me + "/shift"), ownerToken(), workspaceId, "{\"rotationId\":\"nope\",\"effectiveFrom\":\"2026-02-01\"}"))).contains("INVALID_ROTATION");
    }

    String fix(String date, String in, String out) throws Exception {
        String id = mem(post(BASE + "/attendance/fixes"), "{\"date\":\"" + date + "\",\"inTime\":\"" + in + "\",\"outTime\":\"" + out + "\",\"reason\":\"forgot\"}", 201).get("id").asText();
        owner(post(BASE + "/attendance/fixes/" + id + "/approve"), "{}", 200);
        return date;
    }
    JsonNode dayOf(String me, String date) throws Exception {
        for (JsonNode d : owner(get(BASE + "/attendance/month?employeeId=" + me + "&month=" + date.substring(0, 7)), null, 200).get("days")) if (date.equals(d.get("date").asText())) return d;
        throw new AssertionError("no such day");
    }

    @Test void dayLengthRulesMarkFullHalfAndShortDaysAndEarlyLeave() throws Exception {
        String me = hire("Me", memberEmail, null);
        assertThat(raw(call(post(BASE + "/shifts"), ownerToken(), workspaceId, "{\"name\":\"Bad\",\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"workdays\":[1],\"timezone\":\"UTC\",\"halfDayMinutes\":240}"))).as("half needs full").contains("INVALID_DAY_RULE");
        assertThat(raw(call(post(BASE + "/shifts"), ownerToken(), workspaceId, "{\"name\":\"Bad\",\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"workdays\":[1],\"timezone\":\"UTC\",\"fullDayMinutes\":480,\"halfDayMinutes\":480}"))).contains("INVALID_DAY_RULE");
        String s = named("Office", "09:00", "17:00", ",\"fullDayMinutes\":480,\"halfDayMinutes\":240");
        owner(post(BASE + "/employees/" + me + "/shift"), "{\"shiftId\":\"" + s + "\",\"effectiveFrom\":\"2026-01-05\"}", 201);
        java.time.LocalDate base = java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusDays(6);
        String full = fix(base.toString(), "09:00", "18:00"), half = fix(base.plusDays(1).toString(), "09:00", "13:00"), shrt = fix(base.plusDays(2).toString(), "09:00", "12:00"), early = fix(base.plusDays(3).toString(), "09:00", "16:30");
        assertThat(dayOf(me, full).get("dayType").asText()).isEqualTo("FULL");
        assertThat(dayOf(me, full).get("earlyLeaveMinutes").asLong()).isZero();
        JsonNode h = dayOf(me, half);
        assertThat(h.get("dayType").asText()).isEqualTo("HALF");
        assertThat(h.get("earlyLeaveMinutes").asLong()).isEqualTo(240);
        assertThat(dayOf(me, shrt).get("dayType").asText()).isEqualTo("SHORT");
        JsonNode e = dayOf(me, early);
        assertThat(e.get("dayType").asText()).as("7.5 hours is below the 8 hour day but over half").isEqualTo("HALF");
        assertThat(e.get("earlyLeaveMinutes").asLong()).isEqualTo(30);
        JsonNode sum = owner(get(BASE + "/attendance/month?employeeId=" + me + "&month=" + base.toString().substring(0, 7)), null, 200).get("summary");
        assertThat(sum.get("halfDays").asLong()).isGreaterThanOrEqualTo(2);
        assertThat(sum.get("shortDays").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(sum.get("earlyLeaveDays").asLong()).isGreaterThanOrEqualTo(3);
    }

    @Test void theUnpaidDaysProposalCountsAbsenceShortAndHalfDaysAndHrConfirmsThem() throws Exception {
        String me = hire("Me", memberEmail, null), other = hire("Other", "other@corp.test", null);
        String s = owner(post(BASE + "/shifts"), "{\"name\":\"Mondays\",\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"workdays\":[1],\"timezone\":\"UTC\",\"fullDayMinutes\":480,\"halfDayMinutes\":240}", 201).get("id").asText();
        for (String who : List.of(me, other)) owner(post(BASE + "/employees/" + who + "/shift"), "{\"shiftId\":\"" + s + "\",\"effectiveFrom\":\"2026-01-05\"}", 201);
        // March 2026 has Mondays on 2, 9, 16, 23 and 30. Present on the 2nd (full), half day on the 9th, short on the 16th, nothing on 23rd and 30th
        record(me, "2026-03-02", "FULL"); record(me, "2026-03-09", "HALF"); record(me, "2026-03-16", "SHORT");
        record(other, "2026-03-02", "FULL"); record(other, "2026-03-09", "FULL"); record(other, "2026-03-16", "FULL"); record(other, "2026-03-23", "FULL"); record(other, "2026-03-30", "FULL");
        JsonNode p = owner(get(BASE + "/attendance/unpaid-days?month=2026-03"), null, 200);
        assertThat(p.get("rows")).as("someone with nothing to review is left out").hasSize(1);
        JsonNode r = p.get("rows").get(0);
        assertThat(r.get("absentDays").asLong()).isEqualTo(2);
        assertThat(r.get("halfDays").asLong()).isEqualTo(1);
        assertThat(r.get("shortDays").asLong()).isEqualTo(1);
        assertThat(new java.math.BigDecimal(r.get("suggestedDays").asText())).isEqualByComparingTo("3.5");
        assertThat(r.get("confirmedDays").isNull()).isTrue();
        assertThat(status(asMember(get(BASE + "/attendance/unpaid-days?month=2026-03"), null))).isEqualTo(403);
        assertThat(raw(call(get(BASE + "/attendance/unpaid-days?month=March"), ownerToken(), workspaceId, null))).contains("INVALID_MONTH");
        owner(put(BASE + "/attendance/unpaid-days"), "{\"employeeId\":\"" + me + "\",\"month\":\"2026-03\",\"days\":\"3\",\"reason\":\"Short day excused by the manager\"}", 200);
        assertThat(new java.math.BigDecimal(owner(get(BASE + "/attendance/unpaid-days?month=2026-03"), null, 200).get("rows").get(0).get("confirmedDays").asText())).isEqualByComparingTo("3");
        assertThat(status(call(put(BASE + "/attendance/unpaid-days"), otherOwnerToken(), otherWorkspaceId, "{\"employeeId\":\"" + me + "\",\"month\":\"2026-03\",\"days\":\"1\",\"reason\":\"x\"}"))).as("another workspace can't touch it").isIn(403, 404);
    }

    void leave(String emp, String date, boolean half) {
        var l = new com.prowosma.backend.hr.model.HrLeaveRequest(); l.setOrganizationId(workspaceId); l.setEmployeeId(emp); l.setTypeId("t");
        l.setFromDate(date); l.setToDate(date); l.setHalfDay(half); l.setHalves(half ? 1 : 2); l.setStatus("APPROVED"); mongoTemplate.save(l);
    }
    void holiday(String date) { var h = new com.prowosma.backend.hr.model.HrHoliday(); h.setOrganizationId(workspaceId); h.setDate(date); h.setName("H"); mongoTemplate.save(h); }

    @Test void holidaysAndHalfDayLeaveAreNotCountedAgainstAPerson() throws Exception {
        mongoTemplate.remove(new Query(), "hr_holidays"); mongoTemplate.remove(new Query(), "hr_leave_requests");
        String me = hire("Me", memberEmail, null);
        String s = owner(post(BASE + "/shifts"), "{\"name\":\"Mondays\",\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"workdays\":[1],\"timezone\":\"UTC\",\"fullDayMinutes\":480,\"halfDayMinutes\":240}", 201).get("id").asText();
        owner(post(BASE + "/employees/" + me + "/shift"), "{\"shiftId\":\"" + s + "\",\"effectiveFrom\":\"2026-01-05\"}", 201);
        // Mondays: 2 holiday, worked a half day anyway; 9 half-day leave and a short day (covers one half); 16 half-day leave and nothing else; 23 full leave; 30 nothing
        holiday("2026-03-02"); record(me, "2026-03-02", "HALF");
        leave(me, "2026-03-09", true); record(me, "2026-03-09", "SHORT");
        leave(me, "2026-03-16", true);
        leave(me, "2026-03-23", false);
        JsonNode r = owner(get(BASE + "/attendance/unpaid-days?month=2026-03"), null, 200).get("rows").get(0);
        assertThat(r.get("halfDays").asLong()).as("a holiday is not a half day").isZero();
        assertThat(r.get("absentDays").asLong()).isEqualTo(1);
        // 9th: 0.5 (short day, half covered by leave), 16th: 0.5 (other half not worked), 23rd: 0 (full leave), 30th: 1 (absent)
        assertThat(new java.math.BigDecimal(r.get("suggestedDays").asText())).isEqualByComparingTo("2");
        // leave approved after someone left early covers the whole day: nothing is suggested for it
        record(me, "2026-03-30", "SHORT"); leave(me, "2026-03-30", false);
        assertThat(new java.math.BigDecimal(owner(get(BASE + "/attendance/unpaid-days?month=2026-03"), null, 200).get("rows").get(0).get("suggestedDays").asText())).isEqualByComparingTo("1");
        JsonNode day = dayOf(me, "2026-03-02");
        assertThat(day.get("status").asText()).isEqualTo("PRESENT");
    }

    @Test void checkInIsAllowedOnHalfDayLeaveButNotOnFullDayLeave() throws Exception {
        mongoTemplate.remove(new Query(), "hr_leave_requests");
        String me = hire("Me", memberEmail, null);
        String s = named("All", "00:00", "23:59", "");
        owner(post(BASE + "/employees/" + me + "/shift"), "{\"shiftId\":\"" + s + "\",\"effectiveFrom\":\"2026-01-05\"}", 201);
        String today = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString();
        leave(me, today, false);
        assertThat(raw(asMember(post(BASE + "/attendance/check-in"), null))).contains("ON_LEAVE");
        mongoTemplate.remove(new Query(), "hr_leave_requests");
        leave(me, today, true);
        assertThat(status(asMember(post(BASE + "/attendance/check-in"), null))).isIn(200, 201);
    }

    @Test void aConfirmationNoLongerMatchingAttendanceIsFlaggedAndAZeroConfirmationIsKept() throws Exception {
        mongoTemplate.remove(new Query(), "hr_holidays"); mongoTemplate.remove(new Query(), "hr_leave_requests");
        String me = hire("Me", memberEmail, null);
        String s = owner(post(BASE + "/shifts"), "{\"name\":\"Mondays\",\"startTime\":\"09:00\",\"endTime\":\"17:00\",\"workdays\":[1],\"timezone\":\"UTC\"}", 201).get("id").asText();
        owner(post(BASE + "/employees/" + me + "/shift"), "{\"shiftId\":\"" + s + "\",\"effectiveFrom\":\"2026-01-05\"}", 201);
        owner(put(BASE + "/attendance/unpaid-days"), "{\"employeeId\":\"" + me + "\",\"month\":\"2026-03\",\"days\":\"5\",\"reason\":\"All five Mondays\"}", 200);
        assertThat(owner(get(BASE + "/attendance/unpaid-days?month=2026-03"), null, 200).get("rows").get(0).get("changedSinceConfirmed").asBoolean()).isFalse();
        leave(me, "2026-03-30", false);   // leave approved afterwards: attendance now suggests 4
        JsonNode row = owner(get(BASE + "/attendance/unpaid-days?month=2026-03"), null, 200).get("rows").get(0);
        assertThat(row.get("changedSinceConfirmed").asBoolean()).isTrue();
        owner(put(BASE + "/attendance/unpaid-days"), "{\"employeeId\":\"" + me + "\",\"month\":\"2026-03\",\"days\":\"0\"}", 200);
        assertThat(mongoTemplate.count(new Query(), "hr_attendance_lop")).as("a zero stays on record so payroll can see the change").isEqualTo(1);
        assertThat(owner(get(BASE + "/attendance/unpaid-days?month=2026-03"), null, 200).get("rows").get(0).get("confirmedDays").asText()).isEqualTo("0");
    }

    @Test void aRotationInUseKeepsItsPatternAndShiftEditsKeepDayLengths() throws Exception {
        String me = hire("Me", memberEmail, null);
        String early = named("Early", "06:00", "14:00", ",\"fullDayMinutes\":480,\"halfDayMinutes\":240"), late = named("Late", "14:00", "22:00", "");
        owner(put(BASE + "/shifts/" + late), "{\"name\":\"Late\",\"startTime\":\"14:00\",\"endTime\":\"22:00\",\"workdays\":[1,2,3],\"timezone\":\"UTC\"}", 200);   // unassigned: days may change
        String rot = owner(post(BASE + "/shift-rotations"), "{\"name\":\"Weekly\",\"anchorDate\":\"2026-03-02\",\"stepDays\":7,\"shiftIds\":[\"" + early + "\",\"" + late + "\"]}", 201).get("id").asText();
        String same = "\"anchorDate\":\"2026-03-02\",\"stepDays\":7,\"shiftIds\":[\"" + early + "\",\"" + late + "\"]";
        owner(put(BASE + "/shift-rotations/" + rot), "{\"name\":\"Weekly v2\"," + same + "}", 200);   // not yet assigned: any change is fine
        owner(put(BASE + "/shift-rotations/" + rot), "{\"name\":\"Weekly v2\",\"anchorDate\":\"2026-03-09\",\"stepDays\":7,\"shiftIds\":[\"" + early + "\",\"" + late + "\"]}", 200);
        owner(post(BASE + "/employees/" + me + "/shift"), "{\"rotationId\":\"" + rot + "\",\"effectiveFrom\":\"2026-01-05\"}", 201);
        assertThat(raw(call(put(BASE + "/shift-rotations/" + rot), ownerToken(), workspaceId, "{\"name\":\"Weekly v2\",\"anchorDate\":\"2026-03-02\",\"stepDays\":7,\"shiftIds\":[\"" + early + "\",\"" + late + "\"]}"))).contains("ROTATION_IN_USE");
        owner(put(BASE + "/shift-rotations/" + rot), "{\"name\":\"Renamed\",\"anchorDate\":\"2026-03-09\",\"stepDays\":7,\"shiftIds\":[\"" + early + "\",\"" + late + "\"]}", 200);
        assertThat(raw(call(put(BASE + "/shifts/" + early), ownerToken(), workspaceId, "{\"name\":\"Early\",\"startTime\":\"06:00\",\"endTime\":\"14:00\",\"workdays\":[1,2,3,4,5],\"timezone\":\"UTC\"}"))).as("a shift inside an assigned rotation keeps its days").contains("SHIFT_IN_USE");
        assertThat(raw(call(put(BASE + "/shifts/" + early), ownerToken(), workspaceId, "{\"name\":\"Early\",\"startTime\":\"06:00\",\"endTime\":\"12:00\",\"workdays\":[1,2,3,4,5,6,7],\"timezone\":\"UTC\"}"))).as("times are frozen too, they set what counts as overtime").contains("SHIFT_IN_USE");
        JsonNode e = owner(put(BASE + "/shifts/" + early), "{\"name\":\"Early\",\"startTime\":\"06:00\",\"endTime\":\"14:00\",\"workdays\":[1,2,3,4,5,6,7],\"timezone\":\"UTC\"}", 200);
        assertThat(e.get("fullDayMinutes").asInt()).as("an edit that says nothing about day lengths keeps them").isEqualTo(480);
        assertThat(e.get("halfDayMinutes").asInt()).isEqualTo(240);
        JsonNode cleared = owner(put(BASE + "/shifts/" + early), "{\"name\":\"Early\",\"startTime\":\"06:00\",\"endTime\":\"14:00\",\"workdays\":[1,2,3,4,5,6,7],\"timezone\":\"UTC\",\"fullDayMinutes\":\"\",\"halfDayMinutes\":\"\"}", 200);
        assertThat(cleared.get("fullDayMinutes").asInt()).isZero();
    }

    void record(String emp, String date, String type) {
        var a = new com.prowosma.backend.hr.model.HrAttendance();
        a.setId(workspaceId + ":" + emp + ":" + date); a.setOrganizationId(workspaceId); a.setEmployeeId(emp); a.setDate(date);
        a.setCheckIn(java.time.Instant.parse(date + "T09:00:00Z")); a.setCheckOut(java.time.Instant.parse(date + "T17:00:00Z")); a.setWorkedMinutes(480); a.setDayType(type);
        mongoTemplate.insert(a);
    }
}
