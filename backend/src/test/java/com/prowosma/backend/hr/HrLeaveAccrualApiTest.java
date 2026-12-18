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
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Monthly accrual and year-end carry-over of leave through the HTTP API with an embedded database (no real MongoDB). */
class HrLeaveAccrualApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_leave_types", "hr_leave_balances", "hr_leave_requests", "hr_holidays", "workspace_configs"};
    @Autowired ObjectMapper om;
    String me;
    LocalDate today = LocalDate.now();
    int year = today.getYear();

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
    String hire(String first, String email, String joinDate) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"" + joinDate + "\"}", 201).get("id").asText();
    }
    String type(String name, String days, String accrual, String carry) throws Exception {
        return owner(post(BASE + "/leave-types"), "{\"name\":\"" + name + "\",\"daysPerYear\":" + days + ",\"accrual\":\"" + accrual + "\",\"carryOverMax\":" + carry + "}", 201).get("id").asText();
    }
    JsonNode balance(String emp, int y, String typeId) throws Exception {
        for (JsonNode b : owner(get(BASE + "/leave/balances?employeeId=" + emp + "&year=" + y), null, 200)) if (typeId.equals(b.get("typeId").asText())) return b;
        throw new AssertionError("no balance");
    }
    String adjust(String emp, String typeId, int y, String days) throws Exception { return raw(call(post(BASE + "/leave/adjust"), ownerToken(), workspaceId, "{\"employeeId\":\"" + emp + "\",\"typeId\":\"" + typeId + "\",\"year\":" + y + ",\"days\":" + days + ",\"note\":\"t\"}")); }

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        me = hire("Me", memberEmail, "2020-01-05");
    }

    @Test void monthlyLeaveIsEarnedMonthByMonthAndTotalsExactlyAtYearEnd() throws Exception {
        String t = type("Casual", "10", "MONTHLY", "0");
        assertThat(balance(me, year - 1, t).get("entitled").decimalValue()).as("a finished year is fully earned").isEqualByComparingTo("10");
        int months = today.getMonthValue();
        long halves = 20L * months / 12;
        JsonNode now = balance(me, year, t);
        assertThat(now.get("entitled").decimalValue()).isEqualByComparingTo(String.valueOf(halves / 2.0));
        assertThat(now.get("available").decimalValue()).isEqualByComparingTo(String.valueOf(halves / 2.0));
        assertThat(balance(me, year, t).get("entitled").decimalValue()).as("reading again credits nothing more").isEqualByComparingTo(String.valueOf(halves / 2.0));
        assertThat(balance(me, year + 1, t).get("entitled").decimalValue()).as("nothing is earned in a future year").isEqualByComparingTo("0");
    }

    @Test void aNewJoinerEarnsFromTheJoinMonthOnlyAndCannotBorrowAhead() throws Exception {
        String t = type("Casual", "12", "MONTHLY", "0");
        String fresh = hire("Fresh", "fresh@corp.test", today.withDayOfMonth(1).toString());
        assertThat(balance(fresh, year, t).get("entitled").decimalValue()).isEqualByComparingTo("1");
        assertThat(balance(fresh, year - 1, t).get("entitled").decimalValue()).as("nothing before joining").isEqualByComparingTo("0");
        String upfront = type("Annual", "10", "UPFRONT", "0");
        assertThat(balance(fresh, year, upfront).get("entitled").decimalValue()).as("upfront types are unchanged").isEqualByComparingTo("10");
        // the member can't request more than has been earned so far (a future year has none)
        MvcResult r = asMember(post(BASE + "/leave/requests"), "{\"typeId\":\"" + t + "\",\"fromDate\":\"" + LocalDate.of(year + 1, 3, 2) + "\",\"toDate\":\"" + LocalDate.of(year + 1, 3, 2) + "\"}");
        assertThat(raw(r)).contains("NOT_ENOUGH_BALANCE");
    }

    @Test void carryOverIsCappedByTheTypeAndAppliedOnlyOnce() throws Exception {
        String t = type("Annual", "10", "UPFRONT", "3");
        String none = type("Sick", "6", "UPFRONT", "0");
        adjust(me, t, year - 1, "-8");                                                   // 2 days left last year
        JsonNode first = owner(post(BASE + "/leave/carry-over"), "{\"year\":" + year + "}", 200);
        assertThat(first.get("daysCarried").decimalValue()).isEqualByComparingTo("2");
        JsonNode b = balance(me, year, t);
        assertThat(b.get("entitled").decimalValue()).isEqualByComparingTo("12"); assertThat(b.get("available").decimalValue()).isEqualByComparingTo("12"); assertThat(b.get("carriedOver").decimalValue()).isEqualByComparingTo("2");
        assertThat(balance(me, year, none).get("entitled").decimalValue()).as("a type without a limit carries nothing").isEqualByComparingTo("6");
        JsonNode again = owner(post(BASE + "/leave/carry-over"), "{\"year\":" + year + "}", 200);
        assertThat(again.get("daysCarried").decimalValue()).isEqualByComparingTo("0"); assertThat(again.get("alreadyDone").asInt()).isGreaterThan(0);
        assertThat(balance(me, year, t).get("entitled").decimalValue()).isEqualByComparingTo("12");
    }

    @Test void aFullyUnusedYearCarriesOnlyTheLimit() throws Exception {
        String t = type("Annual", "10", "UPFRONT", "3");
        owner(post(BASE + "/leave/carry-over"), "{\"year\":" + year + "}", 200);
        assertThat(balance(me, year, t).get("carriedOver").decimalValue()).isEqualByComparingTo("3");
        assertThat(balance(me, year, t).get("entitled").decimalValue()).isEqualByComparingTo("13");
    }

    @Test void simultaneousCarryOversApplyOnce() throws Exception {
        String t = type("Annual", "10", "UPFRONT", "3");
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<Integer>> fs = new ArrayList<>();
        for (int i = 0; i < 4; i++) fs.add(pool.submit(() -> status(call(post(BASE + "/leave/carry-over"), ownerToken(), workspaceId, "{\"year\":" + year + "}"))));
        for (Future<Integer> f : fs) assertThat(f.get(90, TimeUnit.SECONDS)).isEqualTo(200);
        pool.shutdown();
        assertThat(balance(me, year, t).get("entitled").decimalValue()).isEqualByComparingTo("13");
    }

    @Test void carryOverSkipsPeopleWhoJoinedLaterOrLeftAndIsAdminOnly() throws Exception {
        String t = type("Annual", "10", "UPFRONT", "3");
        String newer = hire("Newer", "newer@corp.test", today.toString());
        String leaver = hire("Leaver", "leaver@corp.test", "2020-01-05");
        owner(post(BASE + "/employees/" + leaver + "/terminate"), "{\"exitDate\":\"" + today + "\"}", 200);
        JsonNode r = owner(post(BASE + "/leave/carry-over"), "{\"year\":" + year + "}", 200);
        assertThat(r.get("people").asInt()).isEqualTo(1);                                    // only "me"
        assertThat(balance(newer, year, t).get("carriedOver").decimalValue()).isEqualByComparingTo("0");
        assertThat(balance(leaver, year, t).get("carriedOver").decimalValue()).isEqualByComparingTo("0");
        assertThat(status(asMember(post(BASE + "/leave/carry-over"), "{\"year\":" + year + "}"))).isEqualTo(403);
        owner(post(BASE + "/leave/carry-over"), "{\"year\":" + (year + 1) + "}", 400);
        owner(post(BASE + "/leave/carry-over"), "{\"year\":\"abc\"}", 400);
    }

    @Test void typeSettingsAreValidated() throws Exception {
        owner(post(BASE + "/leave-types"), "{\"name\":\"X\",\"daysPerYear\":5,\"accrual\":\"WEEKLY\"}", 400);
        owner(post(BASE + "/leave-types"), "{\"name\":\"X\",\"daysPerYear\":5,\"carryOverMax\":-1}", 400);
        owner(post(BASE + "/leave-types"), "{\"name\":\"X\",\"daysPerYear\":5,\"carryOverMax\":0.3}", 400);
        JsonNode ok = owner(post(BASE + "/leave-types"), "{\"name\":\"X\",\"daysPerYear\":5}", 201);
        assertThat(ok.get("accrual").asText()).isEqualTo("UPFRONT"); assertThat(ok.get("carryOverMax").decimalValue()).isEqualByComparingTo("0");
    }
}
