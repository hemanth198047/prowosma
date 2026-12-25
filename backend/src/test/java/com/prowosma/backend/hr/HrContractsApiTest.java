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

/** HR-009: employment contract terms with history. */
class HrContractsApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "hr_contracts", "workspace_configs"};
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

    static final byte[] PDF = "%PDF-1.4 x".getBytes();
    String date(int plusDays) { return java.time.LocalDate.now().plusDays(plusDays).toString(); }
    String doc(String emp, String category) throws Exception {
        MvcResult r = mvc.perform(multipart(BASE + "/employees/" + emp + "/documents").file(new MockMultipartFile("file", "a.pdf", "application/pdf", PDF)).param("category", category).header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId)).andReturn();
        return json(r).get("id").asText();
    }
    MvcResult rec(String emp, String body) throws Exception { return call(post(BASE + "/employees/" + emp + "/contracts"), ownerToken(), workspaceId, body); }
    static String c(String type, String start, String end, String extra) { return "{\"type\":\"" + type + "\",\"startDate\":\"" + start + "\"" + (end == null ? "" : ",\"endDate\":\"" + end + "\"") + ",\"noticeDays\":30,\"weeklyHours\":40" + extra + "}"; }

    @Test void firstContractThenAmendmentsKeepTheHistoryAndOnlyOneIsCurrent() throws Exception {
        String d = doc(me, "CONTRACT");
        MvcResult first = rec(me, c("FIXED_TERM", "2025-01-01", "2025-12-31", ",\"jobTitle\":\"Analyst\",\"documentId\":\"" + d + "\""));
        assertThat(status(first)).as(raw(first)).isEqualTo(201);
        assertThat(json(first).get("status").asText()).isEqualTo("ACTIVE");
        assertThat(status(rec(me, c("PERMANENT", "2026-01-01", null, "")))).as("a replacement needs a reason").isEqualTo(400);
        assertThat(raw(rec(me, c("PERMANENT", "2026-01-01", null, "")))).contains("REASON_REQUIRED");
        assertThat(raw(rec(me, c("PERMANENT", "2024-06-01", null, ",\"reason\":\"x\"")))).as("must start after the current one").contains("INVALID_DATE");
        MvcResult second = rec(me, c("PERMANENT", "2026-01-01", null, ",\"reason\":\"Made permanent\""));
        assertThat(status(second)).as(raw(second)).isEqualTo(201);
        JsonNode h = owner(get(BASE + "/employees/" + me + "/contracts"), null, 200);
        assertThat(h).hasSize(2);
        assertThat(h.get(0).get("type").asText()).isEqualTo("PERMANENT");
        assertThat(h.get(0).get("status").asText()).isEqualTo("ACTIVE");
        assertThat(h.get(1).get("status").asText()).isEqualTo("SUPERSEDED");
        assertThat(h.get(1).get("supersededOn").asText()).isEqualTo("2026-01-01");
        assertThat(h.get(1).get("jobTitle").asText()).isEqualTo("Analyst");
        assertThat(mongoTemplate.getCollection("hr_events").countDocuments(new org.bson.Document("type", "CONTRACT_AMENDED"))).isEqualTo(1);
    }

    @Test void termsAreChecked() throws Exception {
        String idProof = doc(me, "ID_PROOF"), otherDoc = doc(report, "CONTRACT");
        for (String bad : new String[]{
                c("TEMP", "2025-01-01", null, ""), c("PERMANENT", "2025-01-01", "2026-01-01", ""), c("FIXED_TERM", "2025-01-01", null, ""), c("FIXED_TERM", "2025-01-01", "2025-01-01", ""),
                c("PERMANENT", "tomorrow", null, ""), "{\"type\":\"PERMANENT\",\"startDate\":\"2025-01-01\",\"noticeDays\":400,\"weeklyHours\":40}", "{\"type\":\"PERMANENT\",\"startDate\":\"2025-01-01\",\"noticeDays\":30,\"weeklyHours\":0}",
                c("PERMANENT", "2025-01-01", null, ",\"documentId\":\"" + idProof + "\""), c("PERMANENT", "2025-01-01", null, ",\"documentId\":\"" + otherDoc + "\""), c("PERMANENT", "2025-01-01", null, ",\"jobTitle\":\"" + "x".repeat(101) + "\"")})
            assertThat(status(rec(me, bad))).as(bad).isEqualTo(400);
        assertThat(owner(get(BASE + "/employees/" + me + "/contracts"), null, 200)).isEmpty();
    }

    @Test void onlyHrRecordsAndOnlyHrAndThePersonRead() throws Exception {
        assertThat(status(asMember(post(BASE + "/employees/" + me + "/contracts"), c("PERMANENT", "2025-01-01", null, "")))).isEqualTo(403);
        rec(report, c("PERMANENT", "2025-01-01", null, ""));
        assertThat(status(asMember(get(BASE + "/employees/" + report + "/contracts"), null))).as("someone else's").isEqualTo(404);
        rec(me, c("PERMANENT", "2025-01-01", null, ""));
        assertThat(json(asMember(get(BASE + "/employees/" + me + "/contracts"), null))).hasSize(1);
        assertThat(status(asMember(get(BASE + "/contracts/ending?days=60"), null))).isEqualTo(403);
        assertThat(status(call(post(BASE + "/employees/" + me + "/contracts"), otherOwnerToken(), otherWorkspaceId, c("PERMANENT", "2025-01-01", null, "")))).isGreaterThanOrEqualTo(400);
        assertThat(raw(call(get(BASE + "/employees/" + me + "/contracts"), otherOwnerToken(), otherWorkspaceId, null))).doesNotContain("PERMANENT");
    }

    @Test void endingContractsListSoonOrOverdueOnesAndSkipLeaversAndPermanentStaff() throws Exception {
        String soon = hire("Soon", "soon@corp.test", null), far = hire("Far", "far@corp.test", null), late = hire("Late", "late@corp.test", null), gone = hire("Gone", "gone@corp.test", null);
        rec(soon, c("FIXED_TERM", "2025-01-01", date(20), ""));
        rec(far, c("FIXED_TERM", "2025-01-01", date(300), ""));
        rec(late, c("INTERN", "2025-01-01", date(-5), ""));
        rec(gone, c("FIXED_TERM", "2025-01-01", date(10), ""));
        rec(me, c("PERMANENT", "2025-01-01", null, ""));
        owner(post(BASE + "/employees/" + gone + "/terminate"), "{\"exitDate\":\"2026-02-01\",\"reason\":\"x\"}", 200);
        JsonNode r = owner(get(BASE + "/contracts/ending?days=60"), null, 200);
        assertThat(r).hasSize(2);
        assertThat(r.get(0).get("employeeName").asText()).startsWith("Late");
        assertThat(r.get(0).get("daysLeft").asInt()).isEqualTo(-5);
        assertThat(r.get(1).get("employeeName").asText()).startsWith("Soon");
        assertThat(status(call(get(BASE + "/contracts/ending?days=0"), ownerToken(), workspaceId, null))).isEqualTo(400);
        // a renewal takes the person off the list
        rec(soon, c("FIXED_TERM", "2026-01-01", date(400), ",\"reason\":\"Renewed\""));
        assertThat(owner(get(BASE + "/contracts/ending?days=60"), null, 200)).hasSize(1);
    }

    @Test void twoPeopleRecordingAtOnceLeaveExactlyOneCurrentContract() throws Exception {
        rec(me, c("FIXED_TERM", "2024-01-01", "2024-12-31", ""));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var go = new java.util.concurrent.CountDownLatch(1);
        var a = pool.submit(() -> { go.await(); return status(rec(me, c("PERMANENT", "2025-01-01", null, ",\"reason\":\"a\""))); });
        var b = pool.submit(() -> { go.await(); return status(rec(me, c("PERMANENT", "2025-02-01", null, ",\"reason\":\"b\""))); });
        go.countDown();
        int sa = a.get(), sb = b.get();
        pool.shutdown();
        assertThat(java.util.List.of(sa, sb)).contains(201);
        long active = mongoTemplate.getCollection("hr_contracts").countDocuments(new org.bson.Document("employeeId", me).append("status", "ACTIVE"));
        assertThat(active).isEqualTo(1);
    }
}
