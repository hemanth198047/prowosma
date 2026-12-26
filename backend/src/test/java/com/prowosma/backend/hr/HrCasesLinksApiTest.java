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

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** HR-021: anonymous reports that store nothing about the reporter, drafter and issuer kept apart, and the link from a record to someone leaving. */
class HrCasesLinksApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_disciplinary", "hr_disciplinary_settings", "hr_anonymous_reports", "hr_shifts", "hr_shift_assignments", "hr_attendance_lop", "hr_leave_requests"};
    @Autowired ObjectMapper om;
    @Autowired com.prowosma.backend.hr.app.HrAttendanceLopService lop;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.prowosma.backend.service.EmailService email;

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
    JsonNode mem(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = asMember(b, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    String hire(String first, String email) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2026-01-05\"}", 201).get("id").asText();
    }
    @BeforeEach void clean() { for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c); }

    /** How many times each marker appears in every collection of the database, as text. */
    Map<String, Integer> occurrences(List<String> markers) {
        Map<String, Integer> out = new TreeMap<>();
        for (String coll : mongoTemplate.getCollectionNames()) {
            for (org.bson.Document d : mongoTemplate.getCollection(coll).find()) {
                String text = d.toJson().toLowerCase(Locale.ROOT);
                for (String m : markers) { int i = 0, n = 0; while ((i = text.indexOf(m.toLowerCase(Locale.ROOT), i)) >= 0) { n++; i += m.length(); } if (n > 0) out.merge(coll + ":" + m, n, Integer::sum); }
            }
        }
        return out;
    }

    @Test void anAnonymousReportStoresNothingAboutWhoFiledItAndTheCodeLetsThemFollowUp() throws Exception {
        String me = hire("Me", memberEmail);
        List<String> markers = List.of(memberEmail, me);
        Map<String, Integer> before = occurrences(markers);
        JsonNode filed = mem(post(BASE + "/anonymous-reports"), "{\"category\":\"Conduct\",\"subject\":\"Pressure to falsify hours\",\"description\":\"My manager asks us to log hours we did not work.\"}", 201);
        String code = filed.get("code").asText();
        assertThat(code).matches("[A-Z2-9]{4}(-[A-Z2-9]{4}){3}");
        assertThat(filed.get("notice").asText()).contains("server, proxy and access logs may show that your account used the anonymous reporting page");
        // nothing in the database says who filed it, and the code itself is not stored anywhere
        Map<String, Integer> after = occurrences(markers);
        // the platform's per-account request counter exists for every API call alike: a minute, a count and no path or content
        after.keySet().removeIf(k -> k.startsWith("rate_limit_windows:")); before.keySet().removeIf(k -> k.startsWith("rate_limit_windows:"));
        assertThat(after).as("every other collection, before and after").isEqualTo(before);
        for (org.bson.Document w : mongoTemplate.getCollection("rate_limit_windows").find()) assertThat(w.keySet()).as("the counter records no path").containsExactlyInAnyOrder("_id", "clientKey", "epochMinute", "count", "createdAt");
        assertThat(occurrences(List.of(code, code.replace("-", "")))).isEmpty();
        org.bson.Document stored = mongoTemplate.getCollection("hr_anonymous_reports").find().first();
        assertThat(stored.keySet()).containsExactlyInAnyOrder("_id", "organizationId", "codeHash", "category", "subject", "description", "status", "thread", "actions", "filedOn", "updatedOn", "_class");
        assertThat(stored.getString("filedOn")).hasSize(10);
        assertThat(stored.getString("codeHash")).hasSize(64).isNotEqualTo(code);
        org.mockito.Mockito.verifyNoInteractions(email);                        // no email at filing: it would give HR the minute
        // the reporter follows up with the code; HR answers; no id or name appears on the reporter's side
        JsonNode seen = mem(post(BASE + "/anonymous-reports/lookup"), "{\"code\":\"" + code.toLowerCase() + "\"}", 200);
        assertThat(seen.get("subject").asText()).isEqualTo("Pressure to falsify hours");
        assertThat(seen.has("id")).isFalse();
        String id = owner(get(BASE + "/anonymous-reports"), null, 200).get(0).get("id").asText();
        assertThat(status(asMember(get(BASE + "/anonymous-reports"), null))).as("only HR lists them").isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/anonymous-reports/" + id + "/status"), "{\"status\":\"INVESTIGATING\"}"))).isEqualTo(403);
        owner(post(BASE + "/anonymous-reports/" + id + "/reply"), "{\"text\":\"Thank you. Can you say which team?\"}", 200);
        assertThat(owner(get(BASE + "/anonymous-reports"), null, 200).get(0).get("actions").get(0).get("by").asText()).as("HR sees who answered").isEqualTo(ownerEmail);
        assertThat(mem(post(BASE + "/anonymous-reports/lookup"), "{\"code\":\"" + code + "\"}", 200).toString()).as("the reporter doesn't").doesNotContain(ownerEmail).doesNotContain("actions");
        mem(post(BASE + "/anonymous-reports/reply"), "{\"code\":\"" + code + "\",\"text\":\"The warehouse team.\"}", 200);
        JsonNode thread = mem(post(BASE + "/anonymous-reports/lookup"), "{\"code\":\"" + code + "\"}", 200).get("thread");
        assertThat(thread).hasSize(2);
        assertThat(thread.get(0).get("from").asText()).isEqualTo("HR");
        assertThat(thread.get(1).get("from").asText()).isEqualTo("REPORTER");
        assertThat(raw(call(post(BASE + "/anonymous-reports/" + id + "/status"), ownerToken(), workspaceId, "{\"status\":\"RESOLVED\"}"))).contains("RESOLUTION_REQUIRED");
        owner(post(BASE + "/anonymous-reports/" + id + "/status"), "{\"status\":\"CLOSED\",\"resolution\":\"Hours audit done, manager coached\"}", 200);
        assertThat(raw(asMember(post(BASE + "/anonymous-reports/reply"), "{\"code\":\"" + code + "\",\"text\":\"more\"}"))).contains("CLOSED");
        org.mockito.Mockito.verifyNoInteractions(email);                        // nor for replies
        assertThat(mem(post(BASE + "/anonymous-reports/lookup"), "{\"code\":\"" + code + "\"}", 200).get("resolution").asText()).contains("Hours audit");
        // another workspace can't read it with the code; a wrong code finds nothing; input is checked
        assertThat(status(call(post(BASE + "/anonymous-reports/lookup"), otherOwnerToken(), otherWorkspaceId, "{\"code\":\"" + code + "\"}"))).isEqualTo(404);
        assertThat(status(asMember(post(BASE + "/anonymous-reports/lookup"), "{\"code\":\"AAAA-BBBB-CCCC-DDDD\"}"))).isEqualTo(404);
        assertThat(raw(call(post(BASE + "/anonymous-reports"), ownerToken(), workspaceId, "{\"category\":\"\",\"subject\":\"s\",\"description\":\"d\"}"))).contains("INVALID_CATEGORY");
    }

    @Test void guessingCodesAndFilingInBulkAreLimitedPerAccount() throws Exception {
        for (int i = 0; i < 10; i++) assertThat(status(call(post(BASE + "/anonymous-reports/lookup"), otherOwnerToken(), otherWorkspaceId, "{\"code\":\"AAAA-BBBB-CCCC-DDDD\"}"))).isEqualTo(404);
        assertThat(raw(call(post(BASE + "/anonymous-reports/lookup"), otherOwnerToken(), otherWorkspaceId, "{\"code\":\"AAAA-BBBB-CCCC-DDDD\"}"))).contains("TOO_MANY_TRIES");
        String body = "{\"category\":\"c\",\"subject\":\"s\",\"description\":\"d\"}";
        for (int i = 0; i < 5; i++) assertThat(status(call(post(BASE + "/anonymous-reports"), otherOwnerToken(), otherWorkspaceId, body))).isEqualTo(201);
        assertThat(raw(call(post(BASE + "/anonymous-reports"), otherOwnerToken(), otherWorkspaceId, body))).contains("TOO_MANY_TRIES");
    }

    String draft(String emp, String type, String extra) throws Exception {
        return owner(post(BASE + "/disciplinary"), "{\"employeeId\":\"" + emp + "\",\"type\":\"" + type + "\",\"incidentDate\":\"2026-03-10\",\"summary\":\"Repeated late deliveries\",\"action\":\"As agreed\"" + extra + "}", 201).get("id").asText();
    }
    void makeMemberHrAdmin() { mongoTemplate.save(new org.bson.Document("_id", UUID.randomUUID().toString()).append("organizationId", workspaceId).append("email", memberEmail).append("role", "HR_ADMIN"), "hr_member_roles"); }

    @Test void theAdministratorWhoDraftedARecordCannotIssueItUnlessTheRuleIsTurnedOff() throws Exception {
        String worker = hire("Worker", "worker@corp.test");
        makeMemberHrAdmin();
        String id = draft(worker, "WRITTEN_WARNING", "");
        assertThat(owner(get(BASE + "/disciplinary-settings"), null, 200).get("requireSeparateIssuer").asBoolean()).isTrue();
        assertThat(raw(call(post(BASE + "/disciplinary/" + id + "/issue"), ownerToken(), workspaceId, null))).contains("SAME_ISSUER");
        assertThat(status(asMember(put(BASE + "/disciplinary-settings"), "{\"requireSeparateIssuer\":false}"))).as("an HR administrator who is not workspace admin can't loosen it").isEqualTo(403);
        mem(post(BASE + "/disciplinary/" + id + "/issue"), null, 200);                                      // someone else issues it
        String second = draft(worker, "VERBAL_WARNING", "");
        owner(put(BASE + "/disciplinary-settings"), "{\"requireSeparateIssuer\":false}", 200);             // a one-person HR team turns it off
        owner(post(BASE + "/disciplinary/" + second + "/issue"), null, 200);
    }

    @Test void aRecordCanBeNamedAsTheGroundForLeavingOnlyWhenItStandsAndIsAboutThatPerson() throws Exception {
        owner(put(BASE + "/disciplinary-settings"), "{\"requireSeparateIssuer\":false}", 200);
        String worker = hire("Worker", "worker@corp.test"), other = hire("Other", "other@corp.test");
        String d = draft(worker, "FINAL_WARNING", ""), theirs = draft(other, "FINAL_WARNING", "");
        owner(post(BASE + "/disciplinary/" + theirs + "/issue"), null, 200);
        String leave = "\"exitDate\":\"2026-12-20\",\"reason\":\"Misconduct\",\"disciplinaryId\":\"";
        assertThat(raw(call(post(BASE + "/employees/" + worker + "/terminate"), ownerToken(), workspaceId, "{" + leave + d + "\"}"))).as("a draft doesn't stand").contains("RECORD_NOT_STANDING");
        assertThat(raw(call(post(BASE + "/employees/" + worker + "/terminate"), ownerToken(), workspaceId, "{" + leave + theirs + "\"}"))).as("someone else's record").contains("INVALID_DISCIPLINARY");
        assertThat(raw(call(post(BASE + "/employees/" + worker + "/terminate"), ownerToken(), workspaceId, "{" + leave + "nope\"}"))).contains("INVALID_DISCIPLINARY");
        assertThat(owner(get(BASE + "/employees/" + worker), null, 200).get("status").asText()).as("a refused link leaves the person in place").isNotEqualTo("TERMINATED");
        owner(post(BASE + "/disciplinary/" + d + "/issue"), null, 200);
        owner(post(BASE + "/disciplinary/" + d + "/decision"), "{\"decision\":\"WITHDRAWN\",\"reason\":\"Mistaken\"}", 200);
        assertThat(raw(call(post(BASE + "/employees/" + worker + "/terminate"), ownerToken(), workspaceId, "{" + leave + d + "\"}"))).as("withdrawn").contains("RECORD_NOT_STANDING");
        String live = draft(worker, "FINAL_WARNING", "");
        owner(post(BASE + "/disciplinary/" + live + "/issue"), null, 200);
        owner(post(BASE + "/employees/" + worker + "/terminate"), "{" + leave + live + "\"}", 200);
        assertThat(owner(get(BASE + "/employees/" + worker), null, 200).get("exitDisciplinaryId").asText()).isEqualTo(live);
        assertThat(owner(get(BASE + "/disciplinary?employeeId=" + worker), null, 200).toString()).contains("Named as a ground for the person leaving");
    }

    @Test void aSuspensionIsShownOnlyForTheMonthsItCoversNotForHowLongTheRecordCounts() throws Exception {
        owner(put(BASE + "/disciplinary-settings"), "{\"requireSeparateIssuer\":false}", 200);
        String worker = hire("Worker", "worker@corp.test");
        assertThat(raw(call(post(BASE + "/disciplinary"), ownerToken(), workspaceId, "{\"employeeId\":\"" + worker + "\",\"type\":\"SUSPENSION\",\"incidentDate\":\"2026-03-09\",\"summary\":\"s\",\"action\":\"a\"}"))).as("a suspension needs its days").contains("INVALID_DATE");
        assertThat(raw(call(post(BASE + "/disciplinary"), ownerToken(), workspaceId, "{\"employeeId\":\"" + worker + "\",\"type\":\"SUSPENSION\",\"incidentDate\":\"2026-03-09\",\"summary\":\"s\",\"action\":\"a\",\"suspendedFrom\":\"2026-03-12\",\"suspendedTo\":\"2026-03-10\"}"))).contains("INVALID_DATE");
        String id = draft(worker, "SUSPENSION", ",\"validUntil\":\"2027-03-09\",\"suspendedFrom\":\"2026-03-10\",\"suspendedTo\":\"2026-03-12\"");
        assertThat(owner(get(BASE + "/attendance/unpaid-days?month=2026-03"), null, 200).get("rows")).as("a draft is not shown").isEmpty();
        owner(post(BASE + "/disciplinary/" + id + "/issue"), null, 200);
        JsonNode row = owner(get(BASE + "/attendance/unpaid-days?month=2026-03"), null, 200).get("rows").get(0);
        assertThat(row.get("suspensions").get(0).asText()).isEqualTo("2026-03-10 to 2026-03-12");
        assertThat(row.get("suggestedDays").asText()).isEqualTo("0");
        assertThat(row.get("confirmedDays").isNull()).isTrue();
        assertThat(owner(get(BASE + "/attendance/unpaid-days?month=2026-04"), null, 200).get("rows")).as("the record still counts, the suspension is over").isEmpty();
        assertThat(owner(get(BASE + "/attendance/unpaid-days?month=2026-02"), null, 200).get("rows")).isEmpty();
    }

    @Test void forSomeoneWithNoShiftUnpaidLeaveApprovedAfterHrConfirmedDaysStopsPayrollApproval() throws Exception {
        mongoTemplate.remove(new Query(), "hr_leave_requests"); mongoTemplate.remove(new Query(), "hr_leave_types");
        String worker = hire("Worker", "worker@corp.test");
        String type = owner(post(BASE + "/leave-types"), "{\"name\":\"Unpaid\",\"daysPerYear\":0,\"paid\":false}", 201).get("id").asText();
        owner(put(BASE + "/disciplinary-settings"), "{\"requireSeparateIssuer\":false}", 200);
        String id = draft(worker, "SUSPENSION", ",\"suspendedFrom\":\"2026-03-10\",\"suspendedTo\":\"2026-03-11\"");
        owner(post(BASE + "/disciplinary/" + id + "/issue"), null, 200);
        owner(put(BASE + "/attendance/unpaid-days"), "{\"employeeId\":\"" + worker + "\",\"month\":\"2026-03\",\"days\":\"2\",\"reason\":\"Unpaid suspension\"}", 200);
        assertThat(lop.staleConfirmations(workspaceId, java.time.YearMonth.parse("2026-03"))).isEmpty();
        var lr = new com.prowosma.backend.hr.model.HrLeaveRequest(); lr.setOrganizationId(workspaceId); lr.setEmployeeId(worker); lr.setTypeId(type); lr.setFromDate("2026-03-10"); lr.setToDate("2026-03-10"); lr.setHalves(2); lr.setStatus("APPROVED");
        mongoTemplate.save(lr);   // the same day, taken as unpaid leave too: it would be deducted twice
        assertThat(lop.staleConfirmations(workspaceId, java.time.YearMonth.parse("2026-03"))).containsExactly(worker);
        owner(put(BASE + "/attendance/unpaid-days"), "{\"employeeId\":\"" + worker + "\",\"month\":\"2026-03\",\"days\":\"1\",\"reason\":\"One day left after the leave\"}", 200);
        assertThat(lop.staleConfirmations(workspaceId, java.time.YearMonth.parse("2026-03"))).as("confirming again clears it").isEmpty();
    }

    @Test void recordingAnExitReturnsTheLinkAtOnce() throws Exception {
        owner(put(BASE + "/disciplinary-settings"), "{\"requireSeparateIssuer\":false}", 200);
        String worker = hire("Worker", "worker@corp.test");
        String live = draft(worker, "FINAL_WARNING", "");
        owner(post(BASE + "/disciplinary/" + live + "/issue"), null, 200);
        assertThat(owner(post(BASE + "/employees/" + worker + "/terminate"), "{\"exitDate\":\"2026-12-20\",\"reason\":\"Misconduct\",\"disciplinaryId\":\"" + live + "\"}", 200).get("exitDisciplinaryId").asText()).isEqualTo(live);
    }
}
