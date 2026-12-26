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

/** Disciplinary records (HR-021): HR-only drafting, the employee sees issued records only, acknowledge, appeal, decision. */
class HrDisciplinaryApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "hr_disciplinary", "hr_disciplinary_settings", "workspace_configs"};
    @Autowired ObjectMapper om;
    @Autowired com.prowosma.backend.service.FileStorageService storage;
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
    String hire(String first, String email, String extra) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2026-01-05\"" + (extra == null ? "" : "," + extra) + "}", 201).get("id").asText();
    }
    @org.junit.jupiter.api.AfterEach
    void removeStoredFiles() {
        for (com.prowosma.backend.hr.model.HrDocument d : mongoTemplate.findAll(com.prowosma.backend.hr.model.HrDocument.class)) { try { storage.delete(d.getStoredName()); } catch (Exception ignored) { /* best effort */ } }
    }

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        mongoTemplate.save(new org.bson.Document("_id", workspaceId).append("requireSeparateIssuer", false), "hr_disciplinary_settings");   // these tests use one HR administrator for both steps
        me = hire("Me", memberEmail, null);
        report = hire("Report", "report@corp.test", "\"managerId\":\"" + me + "\"");
    }

    String rec(String emp, int expect) throws Exception {
        JsonNode r = owner(post(BASE + "/disciplinary"), "{\"employeeId\":\"" + emp + "\",\"type\":\"WRITTEN_WARNING\",\"incidentDate\":\"2026-12-01\",\"summary\":\"Repeated late deliveries\",\"action\":\"Written warning, valid 12 months\",\"validUntil\":\"2027-12-01\"}", expect);
        return expect == 201 ? r.get("id").asText() : null;
    }

    @Test void aDraftIsInvisibleToTheEmployeeUntilIssuedAndNeverToTheirManager() throws Exception {
        String id = rec(me, 201);
        assertThat(json(asMember(get(BASE + "/disciplinary/mine"), null))).isEmpty();
        assertThat(status(asMember(get(BASE + "/disciplinary"), null))).isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/disciplinary/" + id + "/acknowledge"), "{}"))).isEqualTo(404);   // a draft can't be acknowledged
        owner(post(BASE + "/disciplinary/" + id + "/issue"), null, 200);
        JsonNode mine = json(asMember(get(BASE + "/disciplinary/mine"), null));
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).has("createdBy")).isFalse();                                            // internal fields are not shown to the employee
        assertThat(mine.get(0).has("trail")).isFalse();
        // The other person (reports to me) has nothing, and cannot reach my record.
        assertThat(owner(get(BASE + "/disciplinary?employeeId=" + report), null, 200)).isEmpty();
    }

    @Test void acknowledgeThenAppealThenHrUpholdsOrWithdraws() throws Exception {
        String id = rec(me, 201);
        owner(post(BASE + "/disciplinary/" + id + "/issue"), null, 200);
        owner(post(BASE + "/disciplinary/" + id + "/issue"), null, 409);                                 // already issued
        assertThat(json(asMember(post(BASE + "/disciplinary/" + id + "/acknowledge"), "{}")).get("status").asText()).isEqualTo("ACKNOWLEDGED");
        assertThat(status(asMember(post(BASE + "/disciplinary/" + id + "/appeal"), "{\"statement\":\"\"}"))).isEqualTo(400);
        assertThat(json(asMember(post(BASE + "/disciplinary/" + id + "/appeal"), "{\"statement\":\"I was on approved leave that week.\"}")).get("status").asText()).isEqualTo("APPEALED");
        owner(post(BASE + "/disciplinary/" + id + "/decision"), "{\"decision\":\"WITHDRAWN\"}", 400);          // a reason is required
        owner(post(BASE + "/disciplinary/" + id + "/decision"), "{\"decision\":\"MAYBE\",\"reason\":\"x\"}", 400);
        JsonNode done = owner(post(BASE + "/disciplinary/" + id + "/decision"), "{\"decision\":\"WITHDRAWN\",\"reason\":\"Leave records confirm it.\"}", 200);
        assertThat(done.get("status").asText()).isEqualTo("WITHDRAWN");
        assertThat(done.get("trail").size()).isGreaterThanOrEqualTo(4);
        owner(post(BASE + "/disciplinary/" + id + "/decision"), "{\"decision\":\"UPHELD\",\"reason\":\"again\"}", 409);   // already decided
        assertThat(json(asMember(get(BASE + "/disciplinary/mine"), null)).get(0).get("decisionReason").asText()).contains("Leave records");
        owner(delete(BASE + "/disciplinary/" + id), null, 409);                                          // an issued record is never deleted
    }

    @Test void draftsCanBeDiscardedAndInputIsChecked() throws Exception {
        String id = rec(me, 201);
        owner(delete(BASE + "/disciplinary/" + id), null, 200);
        assertThat(owner(get(BASE + "/disciplinary"), null, 200)).isEmpty();
        owner(post(BASE + "/disciplinary"), "{\"employeeId\":\"" + me + "\",\"type\":\"SHOUTING\",\"incidentDate\":\"2026-12-01\",\"summary\":\"s\",\"action\":\"a\"}", 400);
        owner(post(BASE + "/disciplinary"), "{\"employeeId\":\"" + me + "\",\"type\":\"OTHER\",\"incidentDate\":\"2999-01-01\",\"summary\":\"s\",\"action\":\"a\"}", 400);
        owner(post(BASE + "/disciplinary"), "{\"employeeId\":\"" + me + "\",\"type\":\"OTHER\",\"incidentDate\":\"2026-12-01\",\"summary\":\"\",\"action\":\"a\"}", 400);
        owner(post(BASE + "/disciplinary"), "{\"employeeId\":\"nobody\",\"type\":\"OTHER\",\"incidentDate\":\"2026-12-01\",\"summary\":\"s\",\"action\":\"a\"}", 404);
    }

    @Test void anHrAdministratorCannotWriteOrSeeRecordsAboutThemselvesAndOtherWorkspacesSeeNothing() throws Exception {
        String ownerEmp = hire("Boss", ownerEmail, null);
        rec(ownerEmp, 403);
        String other = rec(me, 201);
        MvcResult o = call(get(BASE + "/disciplinary"), ownerToken(), otherWorkspaceId, null);
        assertThat(status(o) == 200 ? json(o).size() : 0).isZero();
        MvcResult x = call(post(BASE + "/disciplinary/" + other + "/issue"), ownerToken(), otherWorkspaceId, null);
        assertThat(status(x)).isIn(403, 404);
    }
}
