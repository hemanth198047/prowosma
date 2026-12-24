package com.prowosma.backend.bi;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** BI-010: headline numbers with definitions, thresholds that flag a breach, per-day history, CSV export, and what each person is allowed to see. */
class BusinessOverviewApiTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;
    static final String B = "/api/bi";

    @BeforeEach void clean() {
        for (String c : new String[]{"bi_snapshots", "bi_thresholds", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_departments", "hr_designations", "hr_member_roles"}) mongoTemplate.remove(new Query(), c);
    }
    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(raw(r)); }
    int st(MvcResult r) { return r.getResponse().getStatus(); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        assertThat(st(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    void hire(String first) throws Exception {
        owner(post("/api/hr/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + first.toLowerCase() + "@t.test\",\"joinDate\":\"2020-01-05\"}", 201);
    }
    JsonNode metric(JsonNode overview, String key) {
        for (JsonNode m : overview) if (key.equals(m.get("key").asText())) return m;
        return null;
    }

    @Test void numbersCarryDefinitionsThresholdsFlagBreachesAndHistoryIsRecordedPerDay() throws Exception {
        hire("Aa"); hire("Bb"); hire("Cc");
        JsonNode o = owner(get(B + "/overview"), null, 200);
        JsonNode hc = metric(o, "hr.headcount");
        assertThat(hc).as("headcount is shown").isNotNull();
        assertThat(hc.get("value").decimalValue()).isEqualByComparingTo("3");
        assertThat(hc.get("definition").asText()).isNotBlank(); assertThat(hc.get("source").asText()).isNotBlank();
        assertThat(hc.has("breached")).as("no limit yet").isFalse();
        // limits: validated, manager only, and an unknown metric is refused
        assertThat(raw(call(put(B + "/thresholds"), ownerToken(), workspaceId, "{\"metric\":\"hr.headcount\",\"op\":\"EQ\",\"value\":2}"))).contains("INVALID_OP");
        assertThat(raw(call(put(B + "/thresholds"), ownerToken(), workspaceId, "{\"metric\":\"hr.headcount\",\"op\":\"GT\",\"value\":\"lots\"}"))).contains("INVALID_VALUE");
        assertThat(st(call(put(B + "/thresholds"), ownerToken(), workspaceId, "{\"metric\":\"no.such\",\"op\":\"GT\",\"value\":1}"))).isEqualTo(404);
        assertThat(st(call(put(B + "/thresholds"), memberToken(), workspaceId, "{\"metric\":\"hr.headcount\",\"op\":\"GT\",\"value\":1}"))).isIn(403, 404);
        owner(put(B + "/thresholds"), "{\"metric\":\"hr.headcount\",\"op\":\"GT\",\"value\":2}", 200);
        assertThat(metric(owner(get(B + "/overview"), null, 200), "hr.headcount").get("breached").asBoolean()).as("3 is above 2").isTrue();
        owner(put(B + "/thresholds"), "{\"metric\":\"hr.headcount\",\"op\":\"GT\",\"value\":3}", 200);
        assertThat(metric(owner(get(B + "/overview"), null, 200), "hr.headcount").get("breached").asBoolean()).as("3 is not above 3").isFalse();
        owner(put(B + "/thresholds"), "{\"metric\":\"hr.headcount\",\"op\":\"LT\",\"value\":4}", 200);
        assertThat(metric(owner(get(B + "/overview"), null, 200), "hr.headcount").get("breached").asBoolean()).isTrue();
        assertThat(st(call(delete(B + "/thresholds?metric=hr.headcount"), ownerToken(), workspaceId, null))).isEqualTo(204);
        assertThat(metric(owner(get(B + "/overview"), null, 200), "hr.headcount").has("breached")).isFalse();
        // one history point per day, the latest value of the day
        hire("Dd");
        owner(get(B + "/overview"), null, 200);
        JsonNode h = owner(get(B + "/history?metric=hr.headcount"), null, 200);
        assertThat(h).hasSize(1);
        assertThat(h.get(0).get("value").decimalValue()).isEqualByComparingTo("4");
        assertThat(st(call(get(B + "/history?metric=no.such"), ownerToken(), workspaceId, null))).isEqualTo(404);
    }

    @Test void theCsvListsEveryNumberWithItsDefinitionAndOtherWorkspacesSeeOnlyTheirOwn() throws Exception {
        hire("Aa");
        MvcResult r = call(get(B + "/overview.csv"), ownerToken(), workspaceId, null);
        assertThat(st(r)).isEqualTo(200);
        assertThat(r.getResponse().getContentType()).contains("text/csv");
        assertThat(raw(r)).startsWith("Metric,Module,Value,Unit,Definition,Source,Breached").contains("Headcount");
        JsonNode other = json(call(get(B + "/overview"), otherOwnerToken(), otherWorkspaceId, null));
        JsonNode hc = metric(other, "hr.headcount");
        if (hc != null) assertThat(hc.get("value").decimalValue()).as("another workspace's people are not counted").isEqualByComparingTo("0");
    }
}
