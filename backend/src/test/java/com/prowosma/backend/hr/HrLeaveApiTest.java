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

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Leave types, holidays, balances and requests through the HTTP API with an embedded database (no real MongoDB). */
class HrLeaveApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_leave_types", "hr_holidays", "hr_leave_balances", "hr_leave_requests", "hr_leave_settings", "workspace_configs"};
    @Autowired ObjectMapper om;
    int year;
    LocalDate monday;           // a Monday in the next calendar year, so every date is in the future
    String annual, me, boss;

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        year = LocalDate.now().getYear() + 1;
        monday = LocalDate.of(year, 3, 1).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
        annual = owner(post(BASE + "/leave-types"), "{\"name\":\"Annual\",\"code\":\"AL\",\"daysPerYear\":10}", 201).get("id").asText();
        me = hire("Me", memberEmail, null);
    }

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
    String d(int plusDays) { return monday.plusDays(plusDays).toString(); }
    String body(int from, int to, String extra) { return "{\"typeId\":\"" + annual + "\",\"fromDate\":\"" + d(from) + "\",\"toDate\":\"" + d(to) + "\"" + (extra == null ? "" : "," + extra) + "}"; }
    JsonNode myBalance() throws Exception { MvcResult r = asMember(get(BASE + "/leave/balances?year=" + year), null); assertThat(status(r)).isEqualTo(200); return json(r).get(0); }

    @Test void aRequestReservesDaysAndApprovalSpendsThem() throws Exception {
        MvcResult r = asMember(post(BASE + "/leave/requests"), body(0, 2, "\"reason\":\"Family trip\""));
        assertThat(status(r)).as(raw(r)).isEqualTo(201);
        String id = json(r).get("id").asText();
        assertThat(json(r).get("days").decimalValue()).isEqualByComparingTo("3");
        JsonNode b = myBalance();
        assertThat(b.get("available").decimalValue()).isEqualByComparingTo("7"); assertThat(b.get("pending").decimalValue()).isEqualByComparingTo("3");
        assertThat(asMember(post(BASE + "/leave/requests/" + id + "/approve"), "{}").getResponse().getStatus()).as("own leave").isEqualTo(403);
        owner(post(BASE + "/leave/requests/" + id + "/approve"), "{\"note\":\"Enjoy\"}", 200);
        b = myBalance();
        assertThat(b.get("used").decimalValue()).isEqualByComparingTo("3"); assertThat(b.get("pending").decimalValue()).isEqualByComparingTo("0"); assertThat(b.get("available").decimalValue()).isEqualByComparingTo("7");
        owner(post(BASE + "/leave/requests/" + id + "/approve"), "{}", 409);       // decided once
        owner(post(BASE + "/leave/requests/" + id + "/reject"), "{}", 409);
    }

    @Test void weeklyDaysOffAreConfigurableByHrOnly() throws Exception {
        assertThat(owner(get(BASE + "/leave/settings"), null, 200).get("weekendDays").toString()).isEqualTo("[6,7]");
        assertThat(status(asMember(put(BASE + "/leave/settings"), "{\"weekendDays\":[5,6]}"))).isEqualTo(403);
        assertThat(raw(call(put(BASE + "/leave/settings"), ownerToken(), workspaceId, "{\"weekendDays\":[0]}"))).contains("INVALID_WEEKEND");
        assertThat(raw(call(put(BASE + "/leave/settings"), ownerToken(), workspaceId, "{\"weekendDays\":[1,2,3,4,5,6,7]}"))).contains("INVALID_WEEKEND");
        owner(put(BASE + "/leave/settings"), "{\"weekendDays\":[5,6]}", 200);           // Friday and Saturday off
        // Friday to Monday: Sunday and Monday are now working days, Friday and Saturday are not
        MvcResult r = asMember(post(BASE + "/leave/requests"), body(4, 7, null));
        assertThat(json(r).get("days").decimalValue()).as(raw(r)).isEqualByComparingTo("2");
        assertThat(call(get(BASE + "/leave/settings"), otherOwnerToken(), otherWorkspaceId, null).getResponse().getContentAsString()).contains("[6,7]");
    }

    @Test void weekendsAndHolidaysAreNotCharged() throws Exception {
        owner(post(BASE + "/holidays"), "{\"date\":\"" + d(7) + "\",\"name\":\"Founders day\"}", 201);       // the next Monday
        owner(post(BASE + "/holidays"), "{\"date\":\"" + d(7) + "\",\"name\":\"Again\"}", 409);
        // Friday to the Tuesday after: Fri + Tue are charged, the weekend and the holiday Monday aren't
        MvcResult r = asMember(post(BASE + "/leave/requests"), body(4, 8, null));
        assertThat(json(r).get("days").decimalValue()).as(raw(r)).isEqualByComparingTo("2");
        assertThat(raw(asMember(post(BASE + "/leave/requests"), body(5, 6, null)))).contains("NO_WORKING_DAYS");
        assertThat(owner(get(BASE + "/holidays?year=" + year), null, 200).size()).isEqualTo(1);
    }

    @Test void halfDaysBalancesAndOverlapsAreEnforced() throws Exception {
        assertThat(json(asMember(post(BASE + "/leave/requests"), body(0, 0, "\"halfDay\":true"))).get("days").decimalValue()).isEqualByComparingTo("0.5");
        assertThat(raw(asMember(post(BASE + "/leave/requests"), body(0, 0, null)))).contains("OVERLAP");
        assertThat(raw(asMember(post(BASE + "/leave/requests"), body(1, 2, "\"halfDay\":true")))).contains("INVALID_HALF_DAY");
        assertThat(raw(asMember(post(BASE + "/leave/requests"), body(3, 1, null)))).contains("INVALID_RANGE");
        assertThat(raw(asMember(post(BASE + "/leave/requests"), "{\"typeId\":\"" + annual + "\",\"fromDate\":\"" + year + "-12-29\",\"toDate\":\"" + (year + 1) + "-01-02\"}"))).contains("SPANS_YEARS");
        assertThat(raw(asMember(post(BASE + "/leave/requests"), body(14, 40, null)))).contains("NOT_ENOUGH_BALANCE");   // ~19 working days against 9.5 left
        assertThat(asMember(post(BASE + "/leave/requests"), "{\"typeId\":\"nope\",\"fromDate\":\"" + d(0) + "\"}").getResponse().getStatus()).isEqualTo(400);
    }

    @Test void rejectingAndCancellingGiveTheDaysBack() throws Exception {
        String a = json(asMember(post(BASE + "/leave/requests"), body(0, 1, null))).get("id").asText();
        owner(post(BASE + "/leave/requests/" + a + "/reject"), "{\"note\":\"Release week\"}", 200);
        assertThat(myBalance().get("available").decimalValue()).isEqualByComparingTo("10");
        String b = json(asMember(post(BASE + "/leave/requests"), body(7, 8, null))).get("id").asText();
        assertThat(status(asMember(post(BASE + "/leave/requests/" + b + "/cancel"), null))).isEqualTo(200);
        assertThat(myBalance().get("available").decimalValue()).isEqualByComparingTo("10");
        String c = json(asMember(post(BASE + "/leave/requests"), body(14, 15, null))).get("id").asText();
        owner(post(BASE + "/leave/requests/" + c + "/approve"), "{}", 200);
        assertThat(myBalance().get("used").decimalValue()).isEqualByComparingTo("2");
        assertThat(status(asMember(post(BASE + "/leave/requests/" + c + "/cancel"), null))).isEqualTo(200);   // not started yet
        JsonNode bal = myBalance();
        assertThat(bal.get("used").decimalValue()).isEqualByComparingTo("0"); assertThat(bal.get("available").decimalValue()).isEqualByComparingTo("10");
        assertThat(status(asMember(post(BASE + "/leave/requests/" + c + "/cancel"), null))).isEqualTo(409);
        // a rejected or cancelled day can be asked for again
        assertThat(status(asMember(post(BASE + "/leave/requests"), body(0, 1, null)))).isEqualTo(201);
    }

    @Test void onlyAManagerAboveOrHrDecidesAndReasonsStayPrivate() throws Exception {
        String ownerEmp = hire("Owner", ownerEmail, null);
        String id = json(call(post(BASE + "/leave/requests"), ownerToken(), workspaceId, body(0, 0, "\"reason\":\"Medical procedure\""))).get("id").asText();
        // the member is a colleague, not the manager: sees nothing of it and can't decide it
        assertThat(raw(asMember(get(BASE + "/leave/requests?scope=team"), null))).isEqualTo("[]");
        assertThat(status(asMember(post(BASE + "/leave/requests/" + id + "/approve"), "{}"))).isEqualTo(404);
        assertThat(raw(asMember(get(BASE + "/leave/balances?employeeId=" + ownerEmp), null))).doesNotContain("entitled");
        // once the member is above the owner in the reporting line, they see the reason and may decide
        owner(put(BASE + "/employees/" + ownerEmp), "{\"managerId\":\"" + me + "\"}", 200);
        String team = raw(asMember(get(BASE + "/leave/requests?scope=team&status=PENDING"), null));
        assertThat(team).contains("Medical procedure").contains(id);
        assertThat(status(asMember(post(BASE + "/leave/requests/" + id + "/approve"), "{}"))).isEqualTo(200);
        // the member's own cancel of someone else's leave is not allowed
        assertThat(status(asMember(post(BASE + "/leave/requests/" + id + "/cancel"), null))).isEqualTo(404);
    }

    @Test void simultaneousRequestsCannotSpendMoreThanTheBalance() throws Exception {
        owner(put(BASE + "/leave-types/" + annual), "{\"daysPerYear\":3}", 200);
        ExecutorService pool = Executors.newFixedThreadPool(6);
        List<Future<Integer>> fs = new ArrayList<>();
        for (int i = 0; i < 6; i++) { final int k = i; fs.add(pool.submit(() -> status(asMember(post(BASE + "/leave/requests"), body(7 * k, 7 * k, null))))); }
        int ok = 0; for (Future<Integer> f : fs) { int s = f.get(60, TimeUnit.SECONDS); assertThat(s).isIn(201, 409); if (s == 201) ok++; }
        pool.shutdown();
        assertThat(ok).isEqualTo(3);
        JsonNode b = myBalance();
        assertThat(b.get("available").decimalValue()).isEqualByComparingTo("0"); assertThat(b.get("pending").decimalValue()).isEqualByComparingTo("3");
    }

    @Test void twoSimultaneousRequestsForTheSameDayLeaveOne() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<Integer>> fs = new ArrayList<>();
        for (int i = 0; i < 4; i++) fs.add(pool.submit(() -> status(asMember(post(BASE + "/leave/requests"), body(0, 0, null)))));
        int ok = 0; for (Future<Integer> f : fs) if (f.get(60, TimeUnit.SECONDS) == 201) ok++;
        pool.shutdown();
        assertThat(ok).isEqualTo(1);
        assertThat(myBalance().get("pending").decimalValue()).isEqualByComparingTo("1");
    }

    @Test void hrAdjustsBalancesWithAReasonAndCannotTakeAwaySpentDays() throws Exception {
        asMember(post(BASE + "/leave/requests"), body(0, 3, null));       // 4 pending, 6 available
        owner(post(BASE + "/leave/adjust"), "{\"employeeId\":\"" + me + "\",\"typeId\":\"" + annual + "\",\"year\":" + year + ",\"days\":2.5,\"note\":\"Carry-over\"}", 200);
        assertThat(myBalance().get("available").decimalValue()).isEqualByComparingTo("8.5");
        assertThat(raw(call(post(BASE + "/leave/adjust"), ownerToken(), workspaceId, "{\"employeeId\":\"" + me + "\",\"typeId\":\"" + annual + "\",\"year\":" + year + ",\"days\":-9,\"note\":\"x\"}"))).contains("NOT_ENOUGH_BALANCE");
        owner(post(BASE + "/leave/adjust"), "{\"employeeId\":\"" + me + "\",\"typeId\":\"" + annual + "\",\"year\":" + year + ",\"days\":1}", 400);      // no reason
        owner(post(BASE + "/leave/adjust"), "{\"employeeId\":\"" + me + "\",\"typeId\":\"" + annual + "\",\"year\":" + year + ",\"days\":0.3,\"note\":\"x\"}", 400);
        assertThat(status(asMember(post(BASE + "/leave/adjust"), "{\"employeeId\":\"" + me + "\",\"typeId\":\"" + annual + "\",\"year\":" + year + ",\"days\":50,\"note\":\"mine\"}"))).isEqualTo(403);
        assertThat(raw(call(get(BASE + "/employees/" + me + "/history"), ownerToken(), workspaceId, null))).contains("LEAVE_ADJUSTED").contains("Carry-over");
    }

    @Test void setupIsAdminOnlyAndWorkspacesAreIsolated() throws Exception {
        assertThat(status(asMember(post(BASE + "/leave-types"), "{\"name\":\"Hax\",\"daysPerYear\":99}"))).isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/holidays"), "{\"date\":\"" + d(0) + "\",\"name\":\"x\"}"))).isEqualTo(403);
        owner(post(BASE + "/leave-types"), "{\"name\":\"Annual\",\"daysPerYear\":1}", 409);
        owner(post(BASE + "/leave-types"), "{\"name\":\"Odd\",\"daysPerYear\":1.3}", 400);
        assertThat(json(call(get(BASE + "/leave-types"), otherOwnerToken(), otherWorkspaceId, null)).size()).isZero();
        assertThat(status(call(put(BASE + "/leave-types/" + annual), otherOwnerToken(), otherWorkspaceId, "{\"daysPerYear\":99}"))).isEqualTo(404);
        String hid = owner(post(BASE + "/holidays"), "{\"date\":\"" + d(0) + "\",\"name\":\"H\"}", 201).get("id").asText();
        assertThat(status(call(delete(BASE + "/holidays/" + hid), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(status(call(delete(BASE + "/holidays/" + hid), ownerToken(), workspaceId, null))).isEqualTo(200);
    }

    @Test void somebodyWithoutAnEmployeeRecordCannotRequestLeave() throws Exception {
        MvcResult r = call(post(BASE + "/leave/requests"), ownerToken(), workspaceId, body(0, 0, null));
        assertThat(status(r)).isEqualTo(403);
    }
}
