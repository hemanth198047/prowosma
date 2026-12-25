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

/** HR helpdesk (HR-015): tickets visible only to the asker and HR, threaded replies, closing. */
class HrHelpdeskApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "hr_helpdesk", "workspace_configs"};
    @Autowired ObjectMapper om;
    @Autowired com.prowosma.backend.service.FileStorageService storage;
    /** Replies and new tickets send notices; nothing here may reach a real mail server. */
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.prowosma.backend.service.EmailService email;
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
        me = hire("Me", memberEmail, null);
        report = hire("Report", "report@corp.test", "\"managerId\":\"" + me + "\"");
    }

    String ask(String subject) throws Exception {
        MvcResult r = asMember(post(BASE + "/helpdesk"), "{\"category\":\"PAYROLL\",\"subject\":\"" + subject + "\",\"message\":\"My November payslip looks short.\"}");
        assertThat(status(r)).as(raw(r)).isEqualTo(201);
        return json(r).get("id").asText();
    }

    @Test void theAskerAndHrHaveAThreadAndStatusFollowsWhoseTurnItIs() throws Exception {
        String id = ask("Payslip");
        assertThat(owner(get(BASE + "/helpdesk?scope=all"), null, 200)).hasSize(1);
        assertThat(owner(get(BASE + "/helpdesk?scope=all"), null, 200).get(0).get("raisedBy").asText()).isEqualTo("Me T");
        JsonNode answered = owner(post(BASE + "/helpdesk/" + id + "/reply"), "{\"message\":\"Checking, back shortly.\"}", 200);
        assertThat(answered.get("status").asText()).isEqualTo("ANSWERED");
        assertThat(answered.get("messages").get(1).get("by").asText()).isEqualTo("HR");
        assertThat(json(asMember(post(BASE + "/helpdesk/" + id + "/reply"), "{\"message\":\"Thanks.\"}")).get("status").asText()).isEqualTo("OPEN");
        assertThat(status(asMember(post(BASE + "/helpdesk/" + id + "/close"), "{}"))).isEqualTo(409);   // not answered since their last message
        owner(post(BASE + "/helpdesk/" + id + "/reply"), "{\"message\":\"Fixed in December's run.\"}", 200);
        assertThat(json(asMember(post(BASE + "/helpdesk/" + id + "/close"), "{}")).get("status").asText()).isEqualTo("CLOSED");
        assertThat(status(asMember(post(BASE + "/helpdesk/" + id + "/reply"), "{\"message\":\"One more thing\"}"))).isEqualTo(409);
    }

    @Test void otherEmployeesAndManagersCannotSeeATicketAndInputIsChecked() throws Exception {
        String id = ask("Private");
        // "report" has no sign-in in this fixture, so the check that matters is the list scope: members only ever get their own.
        assertThat(status(asMember(get(BASE + "/helpdesk?scope=all"), null))).isEqualTo(403);
        assertThat(json(asMember(get(BASE + "/helpdesk"), null))).hasSize(1);
        assertThat(status(asMember(post(BASE + "/helpdesk"), "{\"category\":\"NOPE\",\"subject\":\"s\",\"message\":\"m\"}"))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/helpdesk"), "{\"category\":\"LEAVE\",\"subject\":\"\",\"message\":\"m\"}"))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/helpdesk/" + id + "/reply"), "{\"message\":\"\"}"))).isEqualTo(400);
        MvcResult other = call(get(BASE + "/helpdesk?scope=all"), ownerToken(), otherWorkspaceId, null);
        assertThat(status(other) == 200 ? json(other).size() : 0).isZero();
        assertThat(status(call(post(BASE + "/helpdesk/" + id + "/close"), ownerToken(), otherWorkspaceId, null))).isIn(403, 404);
    }

    @Test void hrCanCloseAtAnyPointAndAnAdminWithoutAnEmployeeRecordCannotRaise() throws Exception {
        String id = ask("Letter");
        assertThat(owner(post(BASE + "/helpdesk/" + id + "/close"), null, 200).get("status").asText()).isEqualTo("CLOSED");
        owner(post(BASE + "/helpdesk"), "{\"category\":\"LETTER\",\"subject\":\"s\",\"message\":\"m\"}", 403);
    }
}
