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

/** Employee documents through the HTTP API with an embedded database (no real MongoDB). */
class HrDocumentApiTest extends TwoWorkspaceTestBase {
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

    static final byte[] PDF = "%PDF-1.4 salary 123456 confidential".getBytes();
    MvcResult upload(String emp, String token, String ws, String name, String claimed, byte[] bytes, String category) throws Exception {
        var b = multipart(BASE + "/employees/" + emp + "/documents").file(new MockMultipartFile("file", name, claimed, bytes));
        if (category != null) b.param("category", category);
        b.param("title", "Employment contract");
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        return mvc.perform(b).andReturn();
    }
    String docId() throws Exception { MvcResult r = upload(me, ownerToken(), workspaceId, "contract.pdf", "text/html", PDF, "CONTRACT"); assertThat(status(r)).as(raw(r)).isEqualTo(201); return json(r).get("id").asText(); }

    @Test void hrUploadsAndTheFileComesBackIntactAsTheRightTypeAndNeverInline() throws Exception {
        MvcResult up = upload(me, ownerToken(), workspaceId, "contract.pdf", "text/html", PDF, "CONTRACT");
        assertThat(status(up)).as(raw(up)).isEqualTo(201);
        assertThat(raw(up)).doesNotContain("storedName").contains("contract.pdf").doesNotContainPattern("[0-9a-f]{8}-[0-9a-f]{4}-");
        String id = json(up).get("id").asText();
        MvcResult dl = call(get(BASE + "/documents/" + id + "/download"), ownerToken(), workspaceId, null);
        assertThat(status(dl)).isEqualTo(200);
        assertThat(dl.getResponse().getContentAsByteArray()).isEqualTo(PDF);
        assertThat(dl.getResponse().getContentType()).isEqualTo("application/pdf");          // not the text/html the client claimed
        assertThat(dl.getResponse().getHeader("Content-Disposition")).startsWith("attachment");
        assertThat(dl.getResponse().getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(owner(get(BASE + "/employees/" + me + "/documents"), null, 200).size()).isEqualTo(1);
        assertThat(raw(call(get(BASE + "/employees/" + me + "/history"), ownerToken(), workspaceId, null))).contains("DOCUMENT_ADDED").doesNotContain("salary");
    }

    @Test void onlyHrAndTheEmployeeThemselvesCanSeeTheirDocuments() throws Exception {
        String mine = docId();
        String others = upload(report, ownerToken(), workspaceId, "offer.pdf", "application/pdf", PDF, "OFFER_LETTER").getResponse().getContentAsString();
        String otherId = om.readTree(others).get("id").asText();
        assertThat(status(asMember(get(BASE + "/employees/" + me + "/documents"), null))).isEqualTo(200);
        assertThat(status(asMember(get(BASE + "/documents/" + mine + "/download"), null))).isEqualTo(200);
        // the member manages the report, and still can't see the report's documents
        assertThat(status(asMember(get(BASE + "/employees/" + report + "/documents"), null))).isEqualTo(404);
        assertThat(status(asMember(get(BASE + "/documents/" + otherId + "/download"), null))).isEqualTo(404);
        assertThat(status(upload(me, memberToken(), workspaceId, "mine.pdf", "application/pdf", PDF, null))).as("employees can't upload").isEqualTo(403);
        assertThat(status(asMember(delete(BASE + "/documents/" + mine), null))).isEqualTo(403);
    }

    @Test void riskyOrInvalidUploadsAreRefused() throws Exception {
        assertThat(raw(upload(me, ownerToken(), workspaceId, "run.exe", "application/octet-stream", PDF, null))).contains("FILE_TYPE");
        assertThat(raw(upload(me, ownerToken(), workspaceId, "page.html", "text/html", PDF, null))).contains("FILE_TYPE");
        assertThat(raw(upload(me, ownerToken(), workspaceId, "noext", "application/pdf", PDF, null))).contains("FILE_TYPE");
        assertThat(raw(upload(me, ownerToken(), workspaceId, "a.pdf", "application/pdf", PDF, "SECRET"))).contains("INVALID_CATEGORY");
        assertThat(raw(upload(me, ownerToken(), workspaceId, "a.pdf", "application/pdf", new byte[0], null))).contains("NO_FILE");
        assertThat(status(upload("nobody", ownerToken(), workspaceId, "a.pdf", "application/pdf", PDF, null))).isEqualTo(404);
        MvcResult trav = upload(me, ownerToken(), workspaceId, "../../etc/passwd.pdf", "application/pdf", PDF, null);
        assertThat(status(trav)).isEqualTo(201);
        assertThat(json(trav).get("fileName").asText()).isEqualTo("passwd.pdf");
    }

    @Test void removingDeletesTheRecordAndTheFile() throws Exception {
        String id = docId();
        owner(delete(BASE + "/documents/" + id), null, 200);
        assertThat(status(call(get(BASE + "/documents/" + id + "/download"), ownerToken(), workspaceId, null))).isEqualTo(404);
        assertThat(owner(get(BASE + "/employees/" + me + "/documents"), null, 200).size()).isZero();
        assertThat(raw(call(get(BASE + "/employees/" + me + "/history"), ownerToken(), workspaceId, null))).contains("DOCUMENT_REMOVED");
        owner(delete(BASE + "/documents/" + id), null, 404);
    }

    @Test void workspacesAreIsolated() throws Exception {
        String id = docId();
        assertThat(status(call(get(BASE + "/documents/" + id + "/download"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(status(call(get(BASE + "/employees/" + me + "/documents"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(status(call(delete(BASE + "/documents/" + id), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(status(upload(me, otherOwnerToken(), otherWorkspaceId, "a.pdf", "application/pdf", PDF, null))).isEqualTo(404);
    }
}
