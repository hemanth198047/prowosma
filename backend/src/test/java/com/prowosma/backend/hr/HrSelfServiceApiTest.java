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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** HR-013: the "my HR" home, the manager's team dashboard and change requests to protected details, decided by HR. */
class HrSelfServiceApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_change_requests", "hr_leave_types", "hr_leave_requests", "hr_leave_balances", "hr_helpdesk", "hr_checklists", "hr_checklist_tasks", "workspace_configs"};
    @Autowired ObjectMapper om;
    String me, report;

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
    JsonNode member(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = asMember(b, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    MvcResult asReport(MockHttpServletRequestBuilder b, String body) throws Exception { return call(b, tokenFor("report@corp.test"), workspaceId, body); }
    String tokenFor(String email) { return jwtUtil.generateToken(email); }
    String hire(String first, String email, String extra) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2026-01-05\"" + (extra == null ? "" : "," + extra) + "}", 201).get("id").asText();
    }

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        me = hire("Me", memberEmail, null);
    }

    @Test void homeShowsMyOwnThingsAndNeedsAnEmployeeRecord() throws Exception {
        JsonNode h = member(get(BASE + "/self/home"), null, 200);
        assertThat(h.get("name").asText()).isEqualTo("Me T");
        assertThat(h.get("employeeId").asText()).isEqualTo(me);
        assertThat(h.get("isManager").asBoolean()).isFalse();
        assertThat(h.get("openHelpdesk").asInt()).isZero();
        assertThat(h.get("pendingChangeRequests").asInt()).isZero();
        // the owner has no employee record in this workspace: nothing to show, and no one else's data leaks
        assertThat(status(call(get(BASE + "/self/home"), ownerToken(), workspaceId, null))).isEqualTo(404);
        // a person who asked a helpdesk question sees it counted
        member(post(BASE + "/helpdesk"), "{\"category\":\"PAYROLL\",\"subject\":\"Slip\",\"message\":\"Short\"}", 201);
        assertThat(member(get(BASE + "/self/home"), null, 200).get("openHelpdesk").asInt()).isEqualTo(1);
        // another workspace's owner can't use this workspace
        assertThat(status(call(get(BASE + "/self/home"), otherOwnerToken(), workspaceId, null))).isGreaterThanOrEqualTo(400);
    }

    @Test void homeListsMyDocumentsThatExpireSoonAndOnlyMine() throws Exception {
        String soon = LocalDate.now().plusDays(5).toString();
        com.prowosma.backend.hr.model.HrDocument mine = new com.prowosma.backend.hr.model.HrDocument();
        mine.setOrganizationId(workspaceId); mine.setEmployeeId(me); mine.setTitle("Visa"); mine.setExpiresOn(soon);
        mongoTemplate.save(mine);
        String other = hire("Other", "other@corp.test", null);
        com.prowosma.backend.hr.model.HrDocument theirs = new com.prowosma.backend.hr.model.HrDocument();
        theirs.setOrganizationId(workspaceId); theirs.setEmployeeId(other); theirs.setTitle("Passport"); theirs.setExpiresOn(soon);
        mongoTemplate.save(theirs);
        JsonNode docs = member(get(BASE + "/self/home"), null, 200).get("expiringDocuments");
        assertThat(docs).hasSize(1);
        assertThat(docs.get(0).get("title").asText()).isEqualTo("Visa");
    }

    @Test void teamDashboardShowsOnlyMyPeopleAndNoPay() throws Exception {
        LocalDate today = LocalDate.now();
        String ann = today.minusYears(2).plusDays(5).toString();
        report = owner(post(BASE + "/employees"), "{\"firstName\":\"Rita\",\"lastName\":\"R\",\"workEmail\":\"report@corp.test\",\"joinDate\":\"" + ann + "\",\"managerId\":\"" + me + "\",\"probationEndDate\":\"" + today.plusDays(10) + "\"}", 201).get("id").asText();
        String stranger = hire("Stranger", "stranger@corp.test", "\"probationEndDate\":\"" + today.plusDays(3) + "\"");
        String grand = owner(post(BASE + "/employees"), "{\"firstName\":\"Gus\",\"lastName\":\"G\",\"workEmail\":\"gus@corp.test\",\"joinDate\":\"" + today.minusYears(1).plusDays(11) + "\",\"managerId\":\"" + report + "\"}", 201).get("id").asText();

        JsonNode t = member(get(BASE + "/self/team"), null, 200);
        assertThat(t.get("manages").asBoolean()).isTrue();
        assertThat(t.get("people").asInt()).isEqualTo(2);                       // Rita and, below her, Gus; never the stranger
        assertThat(t.toString()).doesNotContain("Stranger").doesNotContain("stranger@corp.test");
        assertThat(t.get("probationEnding")).hasSize(1);
        assertThat(t.get("probationEnding").get(0).get("employee").asText()).isEqualTo("Rita R");
        // Rita's second anniversary and Gus's first, which can fall after New Year, are both found
        assertThat(t.get("anniversaries")).hasSize(2);
        assertThat(t.get("anniversaries").get(0).get("years").asInt()).isEqualTo(2);
        assertThat(t.get("anniversaries").get(1).get("years").asInt()).isEqualTo(1);
        assertThat(t.toString()).doesNotContain("salary").doesNotContain("nationalId").doesNotContain("dateOfBirth");
        assertThat(member(get(BASE + "/self/team?view=direct"), null, 200).get("people").asInt()).isEqualTo(1);
        // HR sees everyone
        assertThat(owner(get(BASE + "/self/team"), null, 200).get("people").asInt()).isEqualTo(4);
        assertThat(stranger).isNotBlank(); assertThat(grand).isNotBlank();
    }

    @Test void aPersonWithNoReportsHasNoTeamView() throws Exception {
        String rid = owner(post(BASE + "/employees"), "{\"firstName\":\"Rita\",\"lastName\":\"R\",\"workEmail\":\"report@corp.test\",\"joinDate\":\"2026-01-05\",\"managerId\":\"" + me + "\"}", 201).get("id").asText();
        assertThat(rid).isNotBlank();
        // Rita is a workspace member in no way (not in the team), so she can't open HR at all
        assertThat(status(asReport(get(BASE + "/self/team"), null))).isEqualTo(403);
    }

    @Test void teamDashboardCountsLeaveAndAttendanceWaitingForMeAndHidesReasons() throws Exception {
        report = owner(post(BASE + "/employees"), "{\"firstName\":\"Rita\",\"lastName\":\"R\",\"workEmail\":\"report@corp.test\",\"joinDate\":\"2026-01-05\",\"managerId\":\"" + me + "\"}", 201).get("id").asText();
        String today = LocalDate.now().toString();
        mongoTemplate.save(leave(report, "APPROVED", today, today, "Private surgery"));
        mongoTemplate.save(leave(report, "PENDING", LocalDate.now().plusDays(3).toString(), LocalDate.now().plusDays(4).toString(), "Trip"));
        JsonNode t = member(get(BASE + "/self/team"), null, 200);
        assertThat(t.get("awayToday").asInt()).isEqualTo(1);
        assertThat(t.get("pendingLeave").asInt()).isEqualTo(1);
        mongoTemplate.save(leave(report, "PENDING", LocalDate.now().plusDays(40).toString(), LocalDate.now().plusDays(41).toString(), "Later"));
        mongoTemplate.save(leave(report, "PENDING", LocalDate.now().minusDays(20).toString(), LocalDate.now().minusDays(19).toString(), "Earlier"));
        assertThat(member(get(BASE + "/self/team"), null, 200).get("pendingLeave").asInt()).isEqualTo(3);   // not limited to the next two weeks
        assertThat(t.get("away")).hasSize(1);
        assertThat(t.toString()).doesNotContain("Private surgery");
    }

    @Test void homeCountsOnlyTasksOnMyTasksPageAndListsNearestLeaveFirst() throws Exception {
        com.prowosma.backend.hr.model.HrChecklist cl = new com.prowosma.backend.hr.model.HrChecklist();
        cl.setOrganizationId(workspaceId); cl.setEmployeeId(me); cl.setName("Onboarding"); cl.setKind("ONBOARDING"); cl.setStartDate("2026-01-05");
        cl = mongoTemplate.save(cl);
        com.prowosma.backend.hr.model.HrChecklistTask k = new com.prowosma.backend.hr.model.HrChecklistTask();
        k.setOrganizationId(workspaceId); k.setChecklistId(cl.getId()); k.setEmployeeId(me); k.setTitle("Sign handbook"); k.setAssignee("EMPLOYEE"); k.setDueDate("2026-02-01");
        mongoTemplate.save(k);
        assertThat(member(get(BASE + "/self/home"), null, 200).get("openTasks").asInt()).isEqualTo(1);
        cl.setCancelled(true); mongoTemplate.save(cl);
        assertThat(member(get(BASE + "/self/home"), null, 200).get("openTasks").asInt()).isZero();
        assertThat(member(get(BASE + "/tasks"), null, 200)).isEmpty();   // the page agrees with the number

        for (int d : new int[]{50, 10, 30, 20, 40, 60, 5}) mongoTemplate.save(leave(me, "APPROVED", LocalDate.now().plusDays(d).toString(), LocalDate.now().plusDays(d).toString(), "x"));
        JsonNode up = member(get(BASE + "/self/home"), null, 200).get("upcomingLeave");
        assertThat(up).hasSize(5);
        assertThat(up.get(0).get("fromDate").asText()).isEqualTo(LocalDate.now().plusDays(5).toString());
        assertThat(up.get(4).get("fromDate").asText()).isEqualTo(LocalDate.now().plusDays(40).toString());
    }

    @Test void aDecidedRequestKeepsOnlyTheLastFourOfANationalId() throws Exception {
        String id = ask("{\"nationalId\":\"ABCDE1234F\"}");
        owner(post(BASE + "/self/change-requests/" + id + "/approve"), "{}", 200);
        com.prowosma.backend.hr.model.HrChangeRequest saved = mongoTemplate.findById(id, com.prowosma.backend.hr.model.HrChangeRequest.class);
        assertThat(saved.getRequested().get("nationalId")).isEqualTo("****234F");
        // the record itself still holds the real value
        assertThat(mongoTemplate.findById(me, com.prowosma.backend.hr.model.HrEmployee.class).getNationalId()).isEqualTo("ABCDE1234F");
    }

    com.prowosma.backend.hr.model.HrLeaveRequest leave(String emp, String st, String from, String to, String reason) {
        com.prowosma.backend.hr.model.HrLeaveRequest r = new com.prowosma.backend.hr.model.HrLeaveRequest();
        r.setOrganizationId(workspaceId); r.setEmployeeId(emp); r.setStatus(st); r.setFromDate(from); r.setToDate(to); r.setReason(reason); r.setTypeId("t"); r.setHalves(2);
        return r;
    }

    // ------------------------------------------------------------------ change requests

    String ask(String changes) throws Exception {
        return member(post(BASE + "/self/change-requests"), "{\"changes\":" + changes + ",\"reason\":\"Marriage name change\"}", 201).get("id").asText();
    }

    @Test void changeRequestIsAppliedOnlyAfterHrApproves() throws Exception {
        String id = ask("{\"lastName\":\"Rao\",\"dateOfBirth\":\"1990-04-02\"}");
        assertThat(owner(get(BASE + "/employees/" + me), null, 200).get("lastName").asText()).isEqualTo("T");   // nothing changed yet
        assertThat(member(get(BASE + "/self/home"), null, 200).get("pendingChangeRequests").asInt()).isEqualTo(1);
        JsonNode queue = owner(get(BASE + "/self/change-requests?scope=all&status=PENDING"), null, 200);
        assertThat(queue).hasSize(1);
        assertThat(queue.get(0).get("current").get("lastName").asText()).isEqualTo("T");
        assertThat(queue.get(0).get("requested").get("lastName").asText()).isEqualTo("Rao");

        JsonNode done = owner(post(BASE + "/self/change-requests/" + id + "/approve"), "{\"note\":\"Checked the certificate\"}", 200);
        assertThat(done.get("status").asText()).isEqualTo("APPROVED");
        JsonNode emp = owner(get(BASE + "/employees/" + me), null, 200);
        assertThat(emp.get("lastName").asText()).isEqualTo("Rao");
        assertThat(emp.get("dateOfBirth").asText()).isEqualTo("1990-04-02");
        // a second decision on the same request is refused
        assertThat(status(call(post(BASE + "/self/change-requests/" + id + "/reject"), ownerToken(), workspaceId, "{\"note\":\"x\"}"))).isEqualTo(409);
        assertThat(member(get(BASE + "/self/change-requests"), null, 200).get(0).get("status").asText()).isEqualTo("APPROVED");
    }

    @Test void onlyRequestableFieldsAndOnlyWithAReasonAndNoDuplicatePending() throws Exception {
        assertThat(status(asMember(post(BASE + "/self/change-requests"), "{\"changes\":{\"workEmail\":\"x@corp.test\"},\"reason\":\"r\"}"))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/self/change-requests"), "{\"changes\":{\"managerId\":\"abc\"},\"reason\":\"r\"}"))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/self/change-requests"), "{\"changes\":{\"lastName\":\"Rao\"}}"))).isEqualTo(400);        // no reason
        assertThat(status(asMember(post(BASE + "/self/change-requests"), "{\"changes\":{\"lastName\":\"T\"},\"reason\":\"r\"}"))).isEqualTo(400);  // already what is on record
        assertThat(status(asMember(post(BASE + "/self/change-requests"), "{\"changes\":{\"dateOfBirth\":\"2999-01-01\"},\"reason\":\"r\"}"))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/self/change-requests"), "{\"changes\":{},\"reason\":\"r\"}"))).isEqualTo(400);
        ask("{\"lastName\":\"Rao\"}");
        assertThat(status(asMember(post(BASE + "/self/change-requests"), "{\"changes\":{\"lastName\":\"Nair\"},\"reason\":\"r\"}"))).isEqualTo(409);
    }

    @Test void rejectionNeedsAReasonAndChangesNothing() throws Exception {
        String id = ask("{\"nationalId\":\"ABCDE1234F\"}");
        assertThat(status(call(post(BASE + "/self/change-requests/" + id + "/reject"), ownerToken(), workspaceId, "{}"))).isEqualTo(400);
        JsonNode r = owner(post(BASE + "/self/change-requests/" + id + "/reject"), "{\"note\":\"Please attach proof\"}", 200);
        assertThat(r.get("status").asText()).isEqualTo("REJECTED");
        assertThat(owner(get(BASE + "/employees/" + me), null, 200).has("nationalId") && !owner(get(BASE + "/employees/" + me), null, 200).get("nationalId").isNull()
                && "ABCDE1234F".equals(owner(get(BASE + "/employees/" + me), null, 200).get("nationalId").asText())).isFalse();
        ask("{\"lastName\":\"Rao\"}");   // a new one is allowed once the old one is decided
    }

    @Test void onlyHrDecidesAndNobodyDecidesTheirOwn() throws Exception {
        String id = ask("{\"lastName\":\"Rao\"}");
        assertThat(status(asMember(post(BASE + "/self/change-requests/" + id + "/approve"), "{}"))).isEqualTo(403);
        assertThat(status(asMember(get(BASE + "/self/change-requests?scope=all"), null))).isEqualTo(403);
        // the owner has an employee record of their own and asks for a change: another administrator must decide it
        owner(post(BASE + "/employees"), "{\"firstName\":\"Olive\",\"lastName\":\"O\",\"workEmail\":\"" + ownerEmail + "\",\"joinDate\":\"2026-01-05\"}", 201);
        MvcResult mine = call(post(BASE + "/self/change-requests"), ownerToken(), workspaceId, "{\"changes\":{\"lastName\":\"Ola\"},\"reason\":\"r\"}");
        assertThat(status(mine)).as(raw(mine)).isEqualTo(201);
        String ownId = json(mine).get("id").asText();
        assertThat(status(call(post(BASE + "/self/change-requests/" + ownId + "/approve"), ownerToken(), workspaceId, "{}"))).isEqualTo(403);
        assertThat(owner(get(BASE + "/self/change-requests?scope=all"), null, 200)).hasSize(1);   // their own never appears in their approval queue
    }

    @Test void staleRequestAndCancelAndCrossWorkspace() throws Exception {
        String id = ask("{\"lastName\":\"Rao\"}");
        owner(put(BASE + "/employees/" + me), "{\"lastName\":\"Changed\"}", 200);   // record moved on after the request was made
        assertThat(status(call(post(BASE + "/self/change-requests/" + id + "/approve"), ownerToken(), workspaceId, "{}"))).isEqualTo(409);
        assertThat(member(get(BASE + "/self/change-requests"), null, 200).get(0).get("status").asText()).isEqualTo("PENDING");
        // the other workspace's owner cannot decide or see it
        assertThat(status(call(post(BASE + "/self/change-requests/" + id + "/approve"), otherOwnerToken(), otherWorkspaceId, "{}"))).isGreaterThanOrEqualTo(400);
        // the person can take it back, once
        assertThat(member(post(BASE + "/self/change-requests/" + id + "/cancel"), "{}", 200).get("status").asText()).isEqualTo("CANCELLED");
        assertThat(status(asMember(post(BASE + "/self/change-requests/" + id + "/cancel"), "{}"))).isEqualTo(409);
    }
}
