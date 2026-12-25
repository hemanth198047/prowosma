package com.prowosma.backend.hr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import java.util.*;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** HR-024: policies and announcements aimed by country, branch, department and category, alone or combined. */
class HrPolicyAudienceApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_announcements", "hr_acknowledgments", "hr_leave_types", "hr_leave_requests", "hr_leave_balances", "hr_helpdesk", "hr_checklists", "hr_checklist_tasks", "workspace_configs"};
    @Autowired ObjectMapper om;
    String me, dep, desig;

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

    String post_(String json) throws Exception { return owner(post(BASE + "/announcements"), json, 201).get("id").asText(); }
    Set<String> seen() throws Exception { Set<String> t = new TreeSet<>(); for (JsonNode a : member(get(BASE + "/announcements"), null, 200)) t.add(a.get("title").asText()); return t; }

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        dep = owner(post(BASE + "/departments"), "{\"name\":\"Eng\"}", 201).get("id").asText();
        desig = owner(post(BASE + "/designations"), "{\"title\":\"Engineer\"}", 201).get("id").asText();
        me = hire("Me", memberEmail, "\"country\":\"India\",\"location\":\"Pune\",\"departmentId\":\"" + dep + "\"");
    }

    @Test void aPolicyCanBeAimedAtACountryIgnoringCase() throws Exception {
        post_("{\"title\":\"India leave rules\",\"body\":\"x\",\"kind\":\"POLICY\",\"scope\":\"COUNTRY\",\"scopeValue\":\"india\"}");
        post_("{\"title\":\"US holidays\",\"body\":\"x\",\"kind\":\"POLICY\",\"scope\":\"COUNTRY\",\"scopeValue\":\"United States\"}");
        assertThat(seen()).containsExactly("India leave rules");
        assertThat(owner(get(BASE + "/announcements"), null, 200)).as("HR sees both").hasSize(2);
    }

    @Test void theCountryIsPartOfTheEmployeeRecordAndCanBeChanged() throws Exception {
        assertThat(owner(get(BASE + "/employees/" + me), null, 200).get("country").asText()).isEqualTo("India");
        owner(put(BASE + "/employees/" + me), "{\"country\":\"Germany\"}", 200);
        assertThat(owner(get(BASE + "/employees/" + me), null, 200).get("country").asText()).isEqualTo("Germany");
        assertThat(status(call(put(BASE + "/employees/" + me), ownerToken(), workspaceId, "{\"country\":\"" + "x".repeat(61) + "\"}"))).isEqualTo(400);
        post_("{\"title\":\"DE rules\",\"body\":\"x\",\"scope\":\"COUNTRY\",\"scopeValue\":\"Germany\"}");
        assertThat(seen()).containsExactly("DE rules");
    }

    @Test void conditionsCombineWithAllOrAny() throws Exception {
        post_("{\"title\":\"Pune engineers\",\"body\":\"x\",\"match\":\"ALL\",\"rules\":[{\"scope\":\"LOCATION\",\"value\":\"Pune\"},{\"scope\":\"DEPARTMENT\",\"value\":\"" + dep + "\"}]}");
        post_("{\"title\":\"Pune and sales\",\"body\":\"x\",\"match\":\"ALL\",\"rules\":[{\"scope\":\"LOCATION\",\"value\":\"Pune\"},{\"scope\":\"EMPLOYMENT_TYPE\",\"value\":\"CONTRACT\"}]}");
        post_("{\"title\":\"Pune or Delhi\",\"body\":\"x\",\"match\":\"ANY\",\"rules\":[{\"scope\":\"LOCATION\",\"value\":\"Delhi\"},{\"scope\":\"LOCATION\",\"value\":\"Pune\"}]}");
        post_("{\"title\":\"Neither\",\"body\":\"x\",\"match\":\"ANY\",\"rules\":[{\"scope\":\"LOCATION\",\"value\":\"Delhi\"},{\"scope\":\"COUNTRY\",\"value\":\"France\"}]}");
        assertThat(seen()).containsExactly("Pune engineers", "Pune or Delhi");
    }

    @Test void conditionsAreValidated() throws Exception {
        String[] bad = {
            "\"rules\":[{\"scope\":\"ALL\",\"value\":\"x\"}]", "\"rules\":[{\"scope\":\"PLANET\",\"value\":\"x\"}]", "\"rules\":[{\"scope\":\"COUNTRY\",\"value\":\"\"}]",
            "\"rules\":[{\"scope\":\"DEPARTMENT\",\"value\":\"nope\"}]", "\"rules\":[{\"scope\":\"DESIGNATION\",\"value\":\"nope\"}]",
            "\"rules\":[" + "{\"scope\":\"COUNTRY\",\"value\":\"A\"},".repeat(5) + "{\"scope\":\"COUNTRY\",\"value\":\"B\"}]", "\"match\":\"SOME\",\"rules\":[]", "\"category\":\"" + "c".repeat(41) + "\"" };
        for (String b : bad) assertThat(status(call(post(BASE + "/announcements"), ownerToken(), workspaceId, "{\"title\":\"t\",\"body\":\"b\"," + b + "}"))).as(b).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/announcements"), "{\"title\":\"t\",\"body\":\"b\"}"))).isEqualTo(403);
    }

    @Test void repeatedConditionsCollapseAndTheFirstKeepsTheLegacyScopeFields() throws Exception {
        JsonNode a = owner(post(BASE + "/announcements"), "{\"title\":\"t\",\"body\":\"b\",\"category\":\" Conduct \",\"rules\":[{\"scope\":\"COUNTRY\",\"value\":\"India\"},{\"scope\":\"COUNTRY\",\"value\":\"INDIA\"}]}", 201);
        assertThat(a.get("rules")).hasSize(1);
        assertThat(a.get("scope").asText()).isEqualTo("COUNTRY");
        assertThat(a.get("scopeValue").asText()).isEqualTo("India");
        assertThat(a.get("category").asText()).isEqualTo("Conduct");
    }

    @Test void theSingleScopeStillWorksAndEditingTheAudienceTakesEffect() throws Exception {
        String id = post_("{\"title\":\"Old style\",\"body\":\"b\",\"kind\":\"POLICY\",\"scope\":\"LOCATION\",\"scopeValue\":\"Pune\"}");
        assertThat(seen()).contains("Old style");
        owner(put(BASE + "/announcements/" + id), "{\"title\":\"Old style\",\"body\":\"b\",\"scope\":\"LOCATION\",\"scopeValue\":\"Delhi\"}", 200);
        assertThat(seen()).doesNotContain("Old style");
        owner(put(BASE + "/announcements/" + id), "{\"title\":\"Old style\",\"body\":\"b\",\"match\":\"ANY\",\"rules\":[{\"scope\":\"COUNTRY\",\"value\":\"India\"}]}", 200);
        assertThat(seen()).contains("Old style");
    }

    @Test void whoMustAcknowledgeFollowsTheConditions() throws Exception {
        hire("Other", "other@corp.test", "\"country\":\"India\",\"location\":\"Delhi\"");
        hire("Abroad", "abroad@corp.test", "\"country\":\"France\",\"location\":\"Pune\"");
        String id = post_("{\"title\":\"P\",\"body\":\"b\",\"kind\":\"POLICY\",\"match\":\"ALL\",\"rules\":[{\"scope\":\"COUNTRY\",\"value\":\"India\"},{\"scope\":\"LOCATION\",\"value\":\"Pune\"}]}");
        JsonNode s = owner(get(BASE + "/announcements/" + id + "/acknowledgments"), null, 200);
        assertThat(s.get("audience").asInt()).isEqualTo(1);
        member(post(BASE + "/announcements/" + id + "/acknowledge"), null, 200);
        assertThat(owner(get(BASE + "/announcements/" + id + "/acknowledgments"), null, 200).get("acknowledged").asInt()).isEqualTo(1);
        String other = post_("{\"title\":\"Q\",\"body\":\"b\",\"kind\":\"POLICY\",\"scope\":\"COUNTRY\",\"scopeValue\":\"France\"}");
        assertThat(status(asMember(post(BASE + "/announcements/" + other + "/acknowledge"), null))).as("not in the audience").isEqualTo(404);
    }

    @Test void otherWorkspacesSeeNothingOfThem() throws Exception {
        post_("{\"title\":\"Mine\",\"body\":\"b\",\"scope\":\"COUNTRY\",\"scopeValue\":\"India\"}");
        assertThat(raw(call(get(BASE + "/announcements"), otherOwnerToken(), otherWorkspaceId, null))).doesNotContain("Mine");
    }
}
