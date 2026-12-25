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

/** HR-010: versions of a document, documents added by the employee, and expiry reminder emails (mail is mocked: nothing is sent). */
class HrDocumentVersionsApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "workspace_configs"};
    @Autowired ObjectMapper om;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.prowosma.backend.service.EmailService email;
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

    static final byte[] V1 = "%PDF-1.4 first".getBytes(), V2 = "%PDF-1.4 second".getBytes();
    MvcResult mp(String url, String token, byte[] bytes, String name, String... params) throws Exception {
        var b = multipart(url).file(new MockMultipartFile("file", name, "application/pdf", bytes));
        for (int i = 0; i < params.length; i += 2) b.param(params[i], params[i + 1]);
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", workspaceId);
        return mvc.perform(b).andReturn();
    }
    String hrUp(String emp, String title, String expires) throws Exception {
        MvcResult r = expires == null ? mp(BASE + "/employees/" + emp + "/documents", ownerToken(), V1, "a.pdf", "category", "CONTRACT", "title", title) : mp(BASE + "/employees/" + emp + "/documents", ownerToken(), V1, "a.pdf", "category", "ID_PROOF", "title", title, "expiresOn", expires);
        assertThat(status(r)).as(raw(r)).isEqualTo(201);
        return json(r).get("id").asText();
    }
    byte[] bytes(MvcResult r) { return r.getResponse().getContentAsByteArray(); }
    String date(int plusDays) { return java.time.LocalDate.now().plusDays(plusDays).toString(); }

    @Test void aNewVersionKeepsTheOldOneAndBothCanBeDownloadedByTheOwnerOfTheRecord() throws Exception {
        String id = hrUp(me, "Contract", null);
        assertThat(status(mp(BASE + "/documents/" + id + "/versions", memberToken(), V2, "b.pdf"))).as("not HR").isEqualTo(403);
        MvcResult r = mp(BASE + "/documents/" + id + "/versions", ownerToken(), V2, "b.pdf");
        assertThat(status(r)).as(raw(r)).isEqualTo(201);
        assertThat(json(r).get("version").asInt()).isEqualTo(2);
        assertThat(json(r).get("earlierVersions").asInt()).isEqualTo(1);
        JsonNode versions = json(asMember(get(BASE + "/documents/" + id + "/versions"), null));
        assertThat(versions).hasSize(2);
        assertThat(versions.get(0).get("version").asInt()).isEqualTo(2);
        assertThat(versions.get(0).get("current").asBoolean()).isTrue();
        assertThat(versions.get(1).get("fileName").asText()).isEqualTo("a.pdf");
        assertThat(bytes(asMember(get(BASE + "/documents/" + id + "/download"), null))).isEqualTo(V2);
        assertThat(bytes(asMember(get(BASE + "/documents/" + id + "/download?version=1"), null))).isEqualTo(V1);
        assertThat(status(asMember(get(BASE + "/documents/" + id + "/download?version=9"), null))).isEqualTo(404);
        // another workspace
        assertThat(status(call(get(BASE + "/documents/" + id + "/versions"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        // a file of a refused type changes nothing
        MvcResult bad = mvc.perform(multipart(BASE + "/documents/" + id + "/versions").file(new MockMultipartFile("file", "x.exe", "application/octet-stream", V2)).header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId)).andReturn();
        assertThat(status(bad)).isEqualTo(400);
        assertThat(owner(get(BASE + "/employees/" + me + "/documents"), null, 200).get(0).get("version").asInt()).isEqualTo(2);
    }

    @Test void removingADocumentRemovesEveryVersionsFile() throws Exception {
        String id = hrUp(me, "Contract", null);
        mp(BASE + "/documents/" + id + "/versions", ownerToken(), V2, "b.pdf");
        com.prowosma.backend.hr.model.HrDocument d = mongoTemplate.findById(id, com.prowosma.backend.hr.model.HrDocument.class);
        String current = d.getStoredName(), earlier = d.getHistory().get(0).getStoredName();
        assertThat(storage.openStream(current)).isNotNull();
        assertThat(storage.openStream(earlier)).isNotNull();
        owner(delete(BASE + "/documents/" + id), null, 200);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> storage.openStream(current)).isInstanceOf(java.io.IOException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> storage.openStream(earlier)).isInstanceOf(java.io.IOException.class);
    }

    @Test void anEmployeeAddsTheirOwnPaperWhichStaysUnverifiedUntilHrChecksIt() throws Exception {
        MvcResult bad = mp(BASE + "/documents/mine", memberToken(), V1, "c.pdf", "category", "CONTRACT");
        assertThat(status(bad)).isEqualTo(400);
        MvcResult r = mp(BASE + "/documents/mine", memberToken(), V1, "c.pdf", "category", "CERTIFICATE", "title", "Degree");
        assertThat(status(r)).as(raw(r)).isEqualTo(201);
        JsonNode d = json(r);
        String id = d.get("id").asText();
        assertThat(d.get("source").asText()).isEqualTo("EMPLOYEE");
        assertThat(d.get("verified").asBoolean()).isFalse();
        assertThat(owner(get(BASE + "/employees/" + me + "/documents"), null, 200).get(0).get("verified").asBoolean()).isFalse();
        assertThat(status(asMember(post(BASE + "/documents/" + id + "/verify"), null))).as("the employee can't verify").isEqualTo(403);
        assertThat(status(call(post(BASE + "/documents/" + id + "/verify"), otherOwnerToken(), otherWorkspaceId, null))).isGreaterThanOrEqualTo(400);
        // taking it back while unverified
        String second = json(mp(BASE + "/documents/mine", memberToken(), V1, "d.pdf", "category", "OTHER")).get("id").asText();
        assertThat(status(asMember(delete(BASE + "/documents/" + second), null))).isEqualTo(200);
        JsonNode v = owner(post(BASE + "/documents/" + id + "/verify"), null, 200);
        assertThat(v.get("verified").asBoolean()).isTrue();
        assertThat(status(asMember(delete(BASE + "/documents/" + id), null))).as("verified: only HR removes it").isEqualTo(403);
        // someone else's document cannot be removed by an employee
        String hrDoc = hrUp(report, "Contract", null);
        assertThat(status(asMember(delete(BASE + "/documents/" + hrDoc), null))).isEqualTo(404);
        // HR-added documents count as verified
        assertThat(owner(get(BASE + "/employees/" + report + "/documents"), null, 200).get(0).get("verified").asBoolean()).isTrue();
    }

    @Test void expiryRemindersGoOutOnceAndCanBeRetriedWhenTheMailFails() throws Exception {
        hrUp(me, "Passport", date(10));
        hrUp(report, "Permit", date(-3));
        hrUp(me, "Far", date(200));
        String gone = hire("Gone", "gone@corp.test", null);
        hrUp(gone, "Old visa", date(3));
        mongoTemplate.updateFirst(Query.query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(gone)), new org.springframework.data.mongodb.core.query.Update().set("status", "TERMINATED"), "hr_employees");
        assertThat(status(asMember(post(BASE + "/documents/expiring/remind?days=30"), null))).isEqualTo(403);
        assertThat(status(call(post(BASE + "/documents/expiring/remind?days=0"), ownerToken(), workspaceId, null))).isEqualTo(400);
        org.mockito.Mockito.when(email.sendHtmlEmailForWorkspace(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        JsonNode r = owner(post(BASE + "/documents/expiring/remind?days=30"), null, 200);
        assertThat(r.get("sent").asInt()).isEqualTo(2);
        org.mockito.Mockito.verify(email, org.mockito.Mockito.times(2)).sendHtmlEmailForWorkspace(org.mockito.ArgumentMatchers.eq(workspaceId), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
        org.mockito.Mockito.verify(email).sendHtmlEmailForWorkspace(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq("report@corp.test"), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.contains("expired"), org.mockito.ArgumentMatchers.anyString());
        JsonNode again = owner(post(BASE + "/documents/expiring/remind?days=30"), null, 200);
        assertThat(again.get("sent").asInt()).isEqualTo(0);
        assertThat(again.get("skippedRecentlyReminded").asInt()).isEqualTo(2);
        org.mockito.Mockito.verifyNoMoreInteractions(email);
    }

    @Test void aFailedMailLeavesTheDocumentDueForTheNextRun() throws Exception {
        hrUp(me, "Passport", date(10));
        org.mockito.Mockito.when(email.sendHtmlEmailForWorkspace(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString())).thenReturn(false);
        JsonNode first = owner(post(BASE + "/documents/expiring/remind?days=30"), null, 200);
        assertThat(first.get("failed").asInt()).isEqualTo(1);
        assertThat(first.get("sent").asInt()).isEqualTo(0);
        org.mockito.Mockito.when(email.sendHtmlEmailForWorkspace(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        assertThat(owner(post(BASE + "/documents/expiring/remind?days=30"), null, 200).get("sent").asInt()).isEqualTo(1);
    }
}
