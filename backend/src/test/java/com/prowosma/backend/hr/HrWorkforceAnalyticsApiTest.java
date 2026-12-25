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

/** HR-023: monthly headcount, joiners, leavers, attrition and exit reasons, HR only, tenant-isolated. */
class HrWorkforceAnalyticsApiTest extends TwoWorkspaceTestBase {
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

    String hireOn(String first, String join, String extra) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + first.toLowerCase() + "@t.com\",\"joinDate\":\"" + join + "\"" + (extra == null ? "" : "," + extra) + "}", 201).get("id").asText();
    }

    @BeforeEach void clean() { for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c); }

    @Test void monthlyHeadcountJoinersLeaversAttritionAndReasonsAddUp() throws Exception {
        java.time.YearMonth now = java.time.YearMonth.now();
        String longAgo = now.minusMonths(6).atDay(10).toString();
        String lastMonth = now.minusMonths(1).atDay(3).toString();
        String a = hireOn("Aa", longAgo, null), b = hireOn("Bb", longAgo, null);
        hireOn("Cc", longAgo, null);
        hireOn("Dd", lastMonth, null);                                   // joined last month
        owner(post(BASE + "/employees/" + b + "/terminate"), "{\"exitDate\":\"" + java.time.LocalDate.now() + "\",\"reason\":\"Resigned\"}", 200);
        JsonNode r = owner(get(BASE + "/workforce?months=3"), null, 200);
        JsonNode m = r.get("months");
        assertThat(m).hasSize(3);
        JsonNode cur = m.get(2), prev = m.get(1);
        assertThat(prev.get("month").asText()).isEqualTo(now.minusMonths(1).toString());
        assertThat(prev.get("joiners").asInt()).isEqualTo(1);
        assertThat(prev.get("openingHeadcount").asInt()).isEqualTo(3);
        assertThat(prev.get("closingHeadcount").asInt()).isEqualTo(4);
        assertThat(cur.get("leavers").asInt()).isEqualTo(1);
        assertThat(cur.get("openingHeadcount").asInt()).isEqualTo(4);
        assertThat(cur.get("closingHeadcount").asInt()).as("leaving today still counts until the day after").isGreaterThanOrEqualTo(3);
        // attrition = leavers over the average of opening and closing headcount
        double avg = (cur.get("openingHeadcount").asInt() + cur.get("closingHeadcount").asInt()) / 2.0;
        assertThat(cur.get("attritionPercent").asDouble()).isEqualTo(Math.round(1 * 10000.0 / avg) / 100.0);
        assertThat(r.get("exitReasons").get("Resigned").asInt()).isEqualTo(1);
        assertThat(r.get("currentByType").toString()).doesNotContain("null");
        int current = 0; for (JsonNode v : r.get("currentByDepartment")) current += v.asInt();
        assertThat(current).as("people who have left are not in the current split").isEqualTo(3);
    }

    @Test void onlyHrSeesItMonthsAreClampedAndWorkspacesAreSeparate() throws Exception {
        hireOn("Aa", "2026-01-05", null);
        assertThat(status(asMember(get(BASE + "/workforce"), null))).isEqualTo(403);
        assertThat(owner(get(BASE + "/workforce?months=999"), null, 200).get("months")).hasSize(36);
        assertThat(owner(get(BASE + "/workforce?months=0"), null, 200).get("months")).hasSize(1);
        JsonNode other = json(call(get(BASE + "/workforce?months=1"), otherOwnerToken(), otherWorkspaceId, null));
        assertThat(other.get("months").get(0).get("closingHeadcount").asInt()).isZero();
    }

    @Test void attritionIsBrokenDownByDepartmentManagerTenureAndJoinYear() throws Exception {
        java.time.LocalDate t = java.time.LocalDate.now();
        String sales = owner(post(BASE + "/departments"), "{\"name\":\"Sales\"}", 201).get("id").asText();
        String ops = owner(post(BASE + "/departments"), "{\"name\":\"Ops\"}", 201).get("id").asText();
        String m = hireOn("Mgr", t.minusYears(3).toString(), "\"departmentId\":\"" + sales + "\"");
        String x = hireOn("Xx", t.minusYears(3).toString(), "\"departmentId\":\"" + sales + "\",\"managerId\":\"" + m + "\"");
        String y = hireOn("Yy", t.minusMonths(6).toString(), "\"departmentId\":\"" + sales + "\",\"managerId\":\"" + m + "\"");
        hireOn("Zz", t.minusYears(3).toString(), "\"departmentId\":\"" + ops + "\"");
        owner(post(BASE + "/employees/" + x + "/terminate"), "{\"exitDate\":\"" + t.minusDays(10) + "\",\"reason\":\"Resigned\"}", 200);
        owner(post(BASE + "/employees/" + y + "/terminate"), "{\"exitDate\":\"" + t.minusDays(2) + "\",\"reason\":\"Resigned\"}", 200);

        JsonNode r = owner(get(BASE + "/workforce?months=12"), null, 200);
        JsonNode sa = null, op = null;
        for (JsonNode d : r.get("attritionByDepartment")) { if (d.get("name").asText().equals("Sales")) sa = d; if (d.get("name").asText().equals("Ops")) op = d; }
        assertThat(sa.get("leavers").asInt()).isEqualTo(2);
        assertThat(sa.get("startHeadcount").asInt()).isEqualTo(2);     // Mgr and Xx a year ago (Yy joined later)
        assertThat(sa.get("endHeadcount").asInt()).isEqualTo(1);       // only Mgr remains
        assertThat(sa.get("attritionPercent").asDouble()).isEqualTo(Math.round(2 * 10000.0 / 1.5) / 100.0);
        assertThat(op.get("leavers").asInt()).isZero();
        assertThat(op.get("attritionPercent").asDouble()).isZero();

        JsonNode mg = r.get("attritionByManager");
        assertThat(mg).hasSize(1);
        assertThat(mg.get(0).get("name").asText()).isEqualTo("Mgr T");
        assertThat(mg.get(0).get("leavers").asInt()).isEqualTo(2);

        assertThat(r.get("leaversByTenure").get("2 to 5 years").asInt()).isEqualTo(1);
        assertThat(r.get("leaversByTenure").get("Under 1 year").asInt()).isEqualTo(1);
        assertThat(r.get("currentByTenure").get("2 to 5 years").asInt()).isEqualTo(2);   // Mgr and Zz
        assertThat(r.get("earlyLeavers").asInt()).isEqualTo(1);
        assertThat(r.get("earlyAttritionPercent").asDouble()).isEqualTo(50.0);
        assertThat(r.get("averageTenureAtExitMonths").asDouble()).isBetween(18.0, 22.0);

        JsonNode old = null;
        for (JsonNode c : r.get("cohorts")) if (c.get("year").asInt() == t.minusYears(3).getYear()) old = c;
        assertThat(old.get("hired").asInt()).isEqualTo(3);        // Mgr, Xx and Zz
        assertThat(old.get("stillHere").asInt()).isEqualTo(2);    // Xx left
        assertThat(old.get("retentionPercent").asDouble()).isEqualTo(66.67);
    }
}
