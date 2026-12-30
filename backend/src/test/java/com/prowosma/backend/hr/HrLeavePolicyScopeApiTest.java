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

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** HR-024: leave amounts that differ by country, location, department and employment type. */
class HrLeavePolicyScopeApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_leave_types", "hr_leave_balances", "hr_leave_requests", "hr_holidays", "pay_components", "pay_assignments", "pay_settings", "pay_admins", "pay_runs", "pay_slips", "pay_adjustments", "pay_loans", "pay_loan_instalments", "pay_settlements", "pay_claims", "pay_leave_encashments", "workspace_configs"};
    @Autowired ObjectMapper om;
    String me, annual, other;
    static final String M = "2025-03";
    final int year = java.time.LocalDate.now().getYear();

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
    String dep, typ;
    String hireWith(String first, String email, String extra) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2020-01-05\"" + extra + "}", 201).get("id").asText();
    }
    JsonNode balOf(String emp, int y) throws Exception { for (JsonNode b : owner(get(BASE + "/leave/balances?employeeId=" + emp + "&year=" + y), null, 200)) if (b.get("typeId").asText().equals(typ)) return b; throw new AssertionError("no balance"); }
    JsonNode saveType(String body, int expect) throws Exception { return owner(put(BASE + "/leave-types/" + typ), body, expect); }

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        owner(put(BASE + "/payroll/settings"), "{\"currency\":\"INR\",\"requireExceptionApproval\":false}", 200);
        dep = owner(post(BASE + "/departments"), "{\"name\":\"Sales\"}", 201).get("id").asText();
        typ = owner(post(BASE + "/leave-types"), "{\"name\":\"Annual\",\"daysPerYear\":20,\"paid\":true}", 201).get("id").asText();
    }

    @Test void eachAmountComesFromTheMostSpecificMatchingOverrideElseTheType() throws Exception {
        String india = hireWith("In", "in@corp.test", ",\"country\":\"India\"");
        String de = hireWith("De", "de@corp.test", ",\"country\":\"Germany\"");
        String salesIn = hireWith("Si", "si@corp.test", ",\"country\":\"India\",\"departmentId\":\"" + dep + "\"");
        String intern = hireWith("It", "it@corp.test", ",\"employmentType\":\"INTERN\",\"location\":\"Pune\"");
        saveType("{\"overrides\":[{\"scope\":\"COUNTRY\",\"value\":\"india\",\"daysPerYear\":24},{\"scope\":\"DEPARTMENT\",\"value\":\"" + dep + "\",\"daysPerYear\":28},{\"scope\":\"EMPLOYMENT_TYPE\",\"value\":\"INTERN\",\"daysPerYear\":10},{\"scope\":\"LOCATION\",\"value\":\"Pune\",\"daysPerYear\":12}]}", 200);
        assertThat(balOf(india, year).get("entitled").decimalValue()).isEqualByComparingTo("24");
        assertThat(balOf(de, year).get("entitled").decimalValue()).as("no match: the type's own amount").isEqualByComparingTo("20");
        assertThat(balOf(salesIn, year).get("entitled").decimalValue()).as("department beats country").isEqualByComparingTo("28");
        assertThat(balOf(intern, year).get("entitled").decimalValue()).as("location beats employment type").isEqualByComparingTo("12");
        JsonNode view = owner(get(BASE + "/leave-types"), null, 200);
        JsonNode t = null; for (JsonNode x : view) if (x.get("id").asText().equals(typ)) t = x;
        assertThat(t.get("overrides")).hasSize(4);
        assertThat(t.get("daysPerYear").decimalValue()).isEqualByComparingTo("20");
    }

    @Test void aMonthlyTypeEarnsAtTheOverriddenRate() throws Exception {
        String india = hireWith("In", "in@corp.test", ",\"country\":\"India\"");
        saveType("{\"accrual\":\"MONTHLY\",\"overrides\":[{\"scope\":\"COUNTRY\",\"value\":\"India\",\"daysPerYear\":36}]}", 200);
        int months = java.time.LocalDate.now().getMonthValue();
        assertThat(balOf(india, year).get("entitled").decimalValue()).isEqualByComparingTo(java.math.BigDecimal.valueOf(36L * months / 12).setScale(1));
    }

    @Test void carryOverFollowsTheOverrideEvenWhenTheTypeAllowsNone() throws Exception {
        String india = hireWith("In", "in@corp.test", ",\"country\":\"India\"");
        String de = hireWith("De", "de@corp.test", ",\"country\":\"Germany\"");
        saveType("{\"overrides\":[{\"scope\":\"COUNTRY\",\"value\":\"India\",\"carryOverMax\":5}]}", 200);
        owner(post(BASE + "/leave/carry-over"), "{\"year\":" + year + "}", 200);
        assertThat(balOf(india, year).get("carriedOver").decimalValue()).isEqualByComparingTo("5");
        assertThat(balOf(de, year).get("carriedOver").decimalValue()).isEqualByComparingTo("0");
    }

    @Test void payOutLimitsFollowTheOverride() throws Exception {
        String me = hireWith("Me", memberEmail, ",\"country\":\"India\"");
        owner(post(BASE + "/payroll/employees/" + me + "/assignments"), "{\"effectiveMonth\":\"2025-03\",\"monthlyBasic\":\"31000.00\",\"items\":[]}", 201);
        String body = "{\"typeId\":\"" + typ + "\",\"days\":\"3\"}";
        assertThat(raw(asMember(post(BASE + "/payroll/leave-encashments"), body))).contains("TYPE_NOT_ENCASHABLE");
        saveType("{\"overrides\":[{\"scope\":\"COUNTRY\",\"value\":\"India\",\"encashMax\":4,\"encashKeep\":10}]}", 200);
        assertThat(status(asMember(post(BASE + "/payroll/leave-encashments"), body))).isEqualTo(201);
        assertThat(raw(asMember(post(BASE + "/payroll/leave-encashments"), "{\"typeId\":\"" + typ + "\",\"days\":\"2\"}"))).as("limit 4 per year, 3 already asked").contains("OVER_LIMIT");
    }

    @Test void badOverridesAreRefusedWithoutChangingTheType() throws Exception {
        saveType("{\"overrides\":[{\"scope\":\"PLANET\",\"value\":\"Mars\",\"daysPerYear\":1}]}", 400);
        saveType("{\"overrides\":[{\"scope\":\"DEPARTMENT\",\"value\":\"nope\",\"daysPerYear\":1}]}", 400);
        saveType("{\"overrides\":[{\"scope\":\"COUNTRY\",\"value\":\"India\"}]}", 400);
        saveType("{\"overrides\":[{\"scope\":\"COUNTRY\",\"value\":\"India\",\"daysPerYear\":-1}]}", 400);
        saveType("{\"overrides\":[{\"scope\":\"COUNTRY\",\"value\":\"India\",\"daysPerYear\":1},{\"scope\":\"COUNTRY\",\"value\":\"INDIA\",\"daysPerYear\":2}]}", 400);
        saveType("{\"overrides\":[{\"scope\":\"EMPLOYMENT_TYPE\",\"value\":\"GOD\",\"daysPerYear\":1}]}", 400);
        StringBuilder many = new StringBuilder("{\"overrides\":[");
        for (int i = 0; i < 21; i++) many.append(i > 0 ? "," : "").append("{\"scope\":\"COUNTRY\",\"value\":\"C").append(i).append("\",\"daysPerYear\":1}");
        saveType(many.append("]}").toString(), 400);
        for (JsonNode x : owner(get(BASE + "/leave-types"), null, 200)) if (x.get("id").asText().equals(typ)) assertThat(x.get("overrides")).isEmpty();
        // clearing works
        saveType("{\"overrides\":[{\"scope\":\"COUNTRY\",\"value\":\"India\",\"daysPerYear\":1}]}", 200);
        saveType("{\"overrides\":[]}", 200);
        for (JsonNode x : owner(get(BASE + "/leave-types"), null, 200)) if (x.get("id").asText().equals(typ)) assertThat(x.get("overrides")).isEmpty();
    }

    @Test void onlyHrSetsThemAndOtherWorkspacesAreUntouched() throws Exception {
        assertThat(status(asMember(put(BASE + "/leave-types/" + typ), "{\"overrides\":[{\"scope\":\"COUNTRY\",\"value\":\"India\",\"daysPerYear\":30}]}"))).isEqualTo(403);
        assertThat(status(call(put(BASE + "/leave-types/" + typ), otherOwnerToken(), otherWorkspaceId, "{\"overrides\":[{\"scope\":\"COUNTRY\",\"value\":\"India\",\"daysPerYear\":30}]}"))).isGreaterThanOrEqualTo(400);
        for (JsonNode x : owner(get(BASE + "/leave-types"), null, 200)) if (x.get("id").asText().equals(typ)) assertThat(x.get("overrides")).isEmpty();
    }

    @Test void thePayOutScreenIsOfferedOnlyTheTypesThatCanBePaidOutForThisPerson() throws Exception {
        hireWith("Me", memberEmail, ",\"country\":\"India\"");
        assertThat(json(asMember(get(BASE + "/payroll/leave-encashments/options"), null))).isEmpty();
        saveType("{\"overrides\":[{\"scope\":\"COUNTRY\",\"value\":\"India\",\"encashMax\":4,\"encashKeep\":2}]}", 200);
        JsonNode o = json(asMember(get(BASE + "/payroll/leave-encashments/options"), null));
        assertThat(o).hasSize(1);
        assertThat(o.get(0).get("name").asText()).isEqualTo("Annual");
        assertThat(o.get(0).get("encashMax").decimalValue()).isEqualByComparingTo("4");
        assertThat(o.get(0).get("encashKeep").decimalValue()).isEqualByComparingTo("2");
        saveType("{\"overrides\":[{\"scope\":\"COUNTRY\",\"value\":\"Germany\",\"encashMax\":4}]}", 200);
        assertThat(json(asMember(get(BASE + "/payroll/leave-encashments/options"), null))).as("a rule for another country does not apply").isEmpty();
    }
}
