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

/** Document expiry dates and the expiring-soon list (HR-010), with an embedded database. */
class HrDocumentExpiryApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "workspace_configs"};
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
        me = hire("Me", memberEmail, null);
        report = hire("Report", "report@corp.test", "\"managerId\":\"" + me + "\"");
    }

    static final byte[] PDF = "%PDF-1.4 permit".getBytes();
    String up(String emp, String title, String expires, int expect) throws Exception {
        var b = multipart(BASE + "/employees/" + emp + "/documents").file(new MockMultipartFile("file", "permit.pdf", "application/pdf", PDF)).param("category", "ID_PROOF").param("title", title);
        if (expires != null) b.param("expiresOn", expires);
        b.header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId);
        MvcResult r = mvc.perform(b).andReturn();
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return expect == 201 ? json(r).get("id").asText() : null;
    }
    String date(int plusDays) { return java.time.LocalDate.now().plusDays(plusDays).toString(); }

    @Test void expiringListShowsExpiredAndSoonSortedAndHidesFarAndLeavers() throws Exception {
        up(me, "Passport", date(-5), 201);
        up(me, "Work permit", date(20), 201);
        up(me, "Driving licence", date(200), 201);
        up(me, "No expiry", null, 201);
        String gone = hire("Gone", "gone@corp.test", null);
        up(gone, "Old visa", date(3), 201);
        mongoTemplate.updateFirst(Query.query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(gone)), new org.springframework.data.mongodb.core.query.Update().set("status", "TERMINATED"), "hr_employees");
        JsonNode l = owner(get(BASE + "/documents/expiring?days=60"), null, 200);
        assertThat(l).hasSize(2);
        assertThat(l.get(0).get("title").asText()).isEqualTo("Passport");
        assertThat(l.get(0).get("daysLeft").asLong()).isEqualTo(-5);
        assertThat(l.get(1).get("title").asText()).isEqualTo("Work permit");
        assertThat(l.get(1).get("employeeName").asText()).isEqualTo("Me T");
        assertThat(owner(get(BASE + "/documents/expiring?days=365"), null, 200)).hasSize(3);
    }

    @Test void badDatesAndDaysAreRefusedAndExpiryCanBeSetAndCleared() throws Exception {
        up(me, "Bad", "31/03/2027", 400);
        String id = up(me, "Permit", null, 201);
        owner(put(BASE + "/documents/" + id + "/expiry"), "{\"expiresOn\":\"nonsense\"}", 400);
        assertThat(owner(put(BASE + "/documents/" + id + "/expiry"), "{\"expiresOn\":\"" + date(10) + "\"}", 200).get("expiresOn").asText()).isEqualTo(date(10));
        assertThat(owner(get(BASE + "/documents/expiring?days=30"), null, 200)).hasSize(1);
        owner(put(BASE + "/documents/" + id + "/expiry"), "{\"expiresOn\":\"\"}", 200);
        assertThat(owner(get(BASE + "/documents/expiring?days=30"), null, 200)).isEmpty();
        owner(get(BASE + "/documents/expiring?days=0"), null, 400);
        owner(get(BASE + "/documents/expiring?days=366"), null, 400);
    }

    @Test void onlyHrCanSeeOrChangeExpiryAndOtherWorkspacesSeeNothing() throws Exception {
        String id = up(me, "Permit", date(5), 201);
        assertThat(status(asMember(get(BASE + "/documents/expiring?days=30"), null))).isEqualTo(403);
        assertThat(status(asMember(put(BASE + "/documents/" + id + "/expiry"), "{\"expiresOn\":\"" + date(50) + "\"}"))).isEqualTo(403);
        MvcResult other = call(get(BASE + "/documents/expiring?days=30"), ownerToken(), otherWorkspaceId, null);
        assertThat(status(other) == 200 ? json(other).size() : 0).isZero();
    }

    @Test void aManagersViewOfTheHistoryLeavesOutDocumentEntries() throws Exception {
        String id = up(report, "Secret contract", date(30), 201);
        owner(put(BASE + "/documents/" + id + "/expiry"), "{\"expiresOn\":\"" + date(40) + "\"}", 200);
        MvcResult mgr = asMember(get(BASE + "/employees/" + report + "/history"), null);
        assertThat(status(mgr)).isEqualTo(200);
        assertThat(raw(mgr)).doesNotContain("DOCUMENT_").doesNotContain("Secret contract");
        assertThat(owner(get(BASE + "/employees/" + report + "/history"), null, 200).toString()).contains("DOCUMENT_EXPIRY_SET").contains("Secret contract");
    }
}
