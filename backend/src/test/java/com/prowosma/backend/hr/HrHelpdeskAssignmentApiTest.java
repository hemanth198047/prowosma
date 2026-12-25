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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify; import static org.mockito.Mockito.verifyNoMoreInteractions; import static org.mockito.Mockito.verifyNoInteractions; import static org.mockito.Mockito.when;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** HR helpdesk (HR-015): assignment to a named HR person, first-reply targets, email notices (mail mocked). */
class HrHelpdeskAssignmentApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "hr_helpdesk", "hr_helpdesk_sla", "workspace_configs"};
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

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        me = hire("Me", memberEmail, null);
        report = hire("Report", "report@corp.test", "\"managerId\":\"" + me + "\"");
        owner(post(BASE + "/employees"), "{\"firstName\":\"Olive\",\"lastName\":\"Owner\",\"workEmail\":\"" + ownerEmail + "\",\"joinDate\":\"2026-01-05\"}", 201);
        org.mockito.Mockito.reset(email);
    }

    String ask(String category) throws Exception {
        MvcResult r = asMember(post(BASE + "/helpdesk"), "{\"category\":\"" + category + "\",\"subject\":\"Question\",\"message\":\"My November payslip looks short.\"}");
        assertThat(status(r)).as(raw(r)).isEqualTo(201);
        return json(r).get("id").asText();
    }
    JsonNode ticket(String id) throws Exception {
        for (JsonNode t : owner(get(BASE + "/helpdesk?scope=all"), null, 200)) if (id.equals(t.get("id").asText())) return t;
        throw new AssertionError("ticket not listed");
    }

    @Test void targetsSetADueTimeAndALateFirstReplyShowsAsOverdue() throws Exception {
        assertThat(raw(call(put(BASE + "/helpdesk-sla"), ownerToken(), workspaceId, "{\"hoursByCategory\":{\"PAYROLL\":0}}"))).contains("INVALID_HOURS");
        assertThat(raw(call(put(BASE + "/helpdesk-sla"), ownerToken(), workspaceId, "{\"hoursByCategory\":{\"NOPE\":4}}"))).contains("INVALID_CATEGORY");
        assertThat(status(asMember(put(BASE + "/helpdesk-sla"), "{\"hoursByCategory\":{\"PAYROLL\":4}}"))).isEqualTo(403);
        assertThat(status(asMember(get(BASE + "/helpdesk-sla"), null))).isEqualTo(403);
        owner(put(BASE + "/helpdesk-sla"), "{\"hoursByCategory\":{\"PAYROLL\":4,\"LEAVE\":\"\"}}", 200);
        String id = ask("PAYROLL"), noTarget = ask("LEAVE");
        JsonNode t = ticket(id);
        assertThat(t.get("dueAt").isNull()).isFalse();
        assertThat(t.get("overdue").asBoolean()).isFalse();
        assertThat(ticket(noTarget).get("dueAt").isNull()).isTrue();
        // push the due time into the past: unanswered means overdue
        mongoTemplate.getCollection("hr_helpdesk").updateOne(new org.bson.Document("_id", id), new org.bson.Document("$set", new org.bson.Document("dueAt", java.util.Date.from(java.time.Instant.now().minusSeconds(3600)))));
        assertThat(ticket(id).get("overdue").asBoolean()).isTrue();
        owner(post(BASE + "/helpdesk/" + id + "/reply"), "{\"message\":\"Looking into it.\"}", 200);
        JsonNode after = ticket(id);
        assertThat(after.get("firstResponseAt").isNull()).isFalse();
        assertThat(after.get("overdue").asBoolean()).as("a reply ends the overdue state").isFalse();
        assertThat(after.get("repliedLate").asBoolean()).isTrue();
        // the asker never sees the due time or the flag
        JsonNode mine = json(asMember(get(BASE + "/helpdesk?scope=mine"), null)).get(0);
        assertThat(mine.has("dueAt")).isFalse();
        assertThat(mine.has("overdue")).isFalse();
    }

    @Test void aTicketIsHandedToAnHrPersonOnlyByHrAndOnlyToHr() throws Exception {
        String id = ask("PAYROLL");
        assertThat(status(asMember(put(BASE + "/helpdesk/" + id + "/assign"), "{\"assigneeEmail\":\"" + ownerEmail + "\"}"))).isEqualTo(403);
        assertThat(raw(call(put(BASE + "/helpdesk/" + id + "/assign"), ownerToken(), workspaceId, "{\"assigneeEmail\":\"report@corp.test\"}"))).contains("NOT_HR");
        owner(put(BASE + "/helpdesk/" + id + "/assign"), "{\"assigneeEmail\":\"" + ownerEmail.toUpperCase() + "\"}", 200);
        assertThat(ticket(id).get("assigneeEmail").asText()).isEqualTo(ownerEmail);
        assertThat(json(asMember(get(BASE + "/helpdesk?scope=mine"), null)).get(0).get("assignee").asText()).contains("Olive");
        owner(put(BASE + "/helpdesk/" + id + "/assign"), "{\"assigneeEmail\":\"\"}", 200);
        assertThat(ticket(id).get("assigneeEmail").isNull()).isTrue();
        owner(post(BASE + "/helpdesk/" + id + "/close"), "{}", 200);
        assertThat(raw(call(put(BASE + "/helpdesk/" + id + "/assign"), ownerToken(), workspaceId, "{\"assigneeEmail\":\"" + ownerEmail + "\"}"))).contains("CLOSED");
        assertThat(status(call(put(BASE + "/helpdesk/" + id + "/assign"), otherOwnerToken(), otherWorkspaceId, "{\"assigneeEmail\":\"x@y.test\"}"))).isEqualTo(404);
    }

    @Test void repliesNotifyTheOtherSideWithoutTheTicketText() throws Exception {
        String id = ask("PAYROLL");
        verify(email).sendHtmlEmailForWorkspace(eq(workspaceId), eq(ownerEmail), anyString(), anyString(), anyString());   // a new ticket tells HR (the owner, as no HR administrators are named)
        verifyNoMoreInteractions(email);
        org.mockito.Mockito.reset(email);
        owner(post(BASE + "/helpdesk/" + id + "/reply"), "{\"message\":\"Secret answer text\"}", 200);
        org.mockito.ArgumentCaptor<String> html = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(email).sendHtmlEmailForWorkspace(eq(workspaceId), eq(memberEmail), anyString(), anyString(), html.capture());
        assertThat(html.getValue()).doesNotContain("Secret").doesNotContain("payslip");
        org.mockito.Mockito.reset(email);
        owner(put(BASE + "/helpdesk/" + id + "/assign"), "{\"assigneeEmail\":\"" + ownerEmail + "\"}", 200);
        verifyNoInteractions(email);           // assigning to yourself sends nothing
        assertThat(status(asMember(post(BASE + "/helpdesk/" + id + "/reply"), "{\"message\":\"Thanks, one more thing\"}"))).isEqualTo(200);
        verify(email).sendHtmlEmailForWorkspace(eq(workspaceId), eq(ownerEmail), anyString(), anyString(), anyString());
    }

    @Test void aMailFailureNeverFailsTheReply() throws Exception {
        String id = ask("PAYROLL");
        when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), anyString(), anyString(), anyString())).thenThrow(new RuntimeException("smtp down"));
        owner(post(BASE + "/helpdesk/" + id + "/reply"), "{\"message\":\"Done\"}", 200);
        assertThat(ticket(id).get("status").asText()).isEqualTo("ANSWERED");
    }

    @Test void anAskersFileReopensAnAnsweredTicketAndTellsTheAssigneeOrHr() throws Exception {
        String id = ask("PAYROLL");
        owner(put(BASE + "/helpdesk/" + id + "/assign"), "{\"assigneeEmail\":\"" + ownerEmail + "\"}", 200);
        owner(post(BASE + "/helpdesk/" + id + "/reply"), "{\"message\":\"Please attach your payslip\"}", 200);
        assertThat(ticket(id).get("status").asText()).isEqualTo("ANSWERED");
        org.mockito.Mockito.reset(email);
        assertThat(status(attach(id, memberToken(), "payslip.pdf", "%PDF-1.4 x".getBytes()))).isEqualTo(200);
        assertThat(ticket(id).get("status").asText()).as("the asker has answered").isEqualTo("OPEN");
        verify(email).sendHtmlEmailForWorkspace(eq(workspaceId), eq(ownerEmail), anyString(), anyString(), anyString());
        // HR's own file changes nothing
        owner(post(BASE + "/helpdesk/" + id + "/reply"), "{\"message\":\"Thanks\"}", 200);
        org.mockito.Mockito.reset(email);
        attach(id, ownerToken(), "note.txt", "x".getBytes());
        assertThat(ticket(id).get("status").asText()).isEqualTo("ANSWERED");
        verifyNoInteractions(email);
    }

    @Test void unassignedTicketsTellNamedHrAdministersWhoAreStillMembersElseTheOwner() throws Exception {
        // a named HR administrator who is a member gets the notice instead of the owner; one who isn't a member is ignored
        mongoTemplate.getCollection("hr_member_roles").insertOne(new org.bson.Document("_id", "r1").append("organizationId", workspaceId).append("email", "admin@test.com").append("role", "HR_ADMIN"));
        mongoTemplate.getCollection("hr_member_roles").insertOne(new org.bson.Document("_id", "r2").append("organizationId", workspaceId).append("email", "gone@corp.test").append("role", "HR_ADMIN"));
        org.mockito.Mockito.reset(email);
        String id = ask("LEAVE");
        verify(email).sendHtmlEmailForWorkspace(eq(workspaceId), eq("admin@test.com"), anyString(), anyString(), anyString());
        verify(email, org.mockito.Mockito.never()).sendHtmlEmailForWorkspace(anyString(), eq("gone@corp.test"), anyString(), anyString(), anyString());
        verify(email, org.mockito.Mockito.never()).sendHtmlEmailForWorkspace(anyString(), eq(ownerEmail), anyString(), anyString(), anyString());
        org.mockito.Mockito.reset(email);
        asMember(post(BASE + "/helpdesk/" + id + "/reply"), "{\"message\":\"Any news?\"}");
        verify(email).sendHtmlEmailForWorkspace(eq(workspaceId), eq("admin@test.com"), anyString(), anyString(), anyString());
    }

    @Test void aTicketCantBeHandedToItsAskerOrToSomeoneWhoIsNoLongerAMember() throws Exception {
        String id = ask("PAYROLL");
        mongoTemplate.getCollection("hr_member_roles").insertOne(new org.bson.Document("_id", "r1").append("organizationId", workspaceId).append("email", memberEmail).append("role", "HR_ADMIN"));
        mongoTemplate.getCollection("hr_member_roles").insertOne(new org.bson.Document("_id", "r2").append("organizationId", workspaceId).append("email", "gone@corp.test").append("role", "HR_ADMIN"));
        assertThat(raw(call(put(BASE + "/helpdesk/" + id + "/assign"), ownerToken(), workspaceId, "{\"assigneeEmail\":\"" + memberEmail + "\"}"))).contains("SELF_ASSIGN");
        assertThat(raw(call(put(BASE + "/helpdesk/" + id + "/assign"), ownerToken(), workspaceId, "{\"assigneeEmail\":\"gone@corp.test\"}"))).contains("NOT_HR");
    }

    @org.junit.jupiter.api.AfterEach
    void removeStoredFiles() {
        for (com.prowosma.backend.hr.model.HrHelpdeskTicket t : mongoTemplate.findAll(com.prowosma.backend.hr.model.HrHelpdeskTicket.class))
            for (com.prowosma.backend.hr.model.HrHelpdeskTicket.Attachment a : t.getAttachments()) { try { storage.delete(a.getStoredName()); } catch (Exception ignored) { /* best effort */ } }
    }

    MvcResult attach(String id, String token, String name, byte[] bytes) throws Exception {
        return mvc.perform(multipart(BASE + "/helpdesk/" + id + "/attachments").file(new org.springframework.mock.web.MockMultipartFile("file", name, "application/octet-stream", bytes))
                .header("Authorization", authHeader(token)).header("X-Workspace-Id", workspaceId)).andReturn();
    }

    @Test void bothSidesCanAttachFilesButNobodyElseCanReadThemOrExceedTheLimit() throws Exception {
        String id = ask("PAYROLL");
        MvcResult ok = attach(id, memberToken(), "payslip.pdf", "%PDF-1.4 x".getBytes());
        assertThat(status(ok)).as(raw(ok)).isEqualTo(200);
        JsonNode a = json(ok).get("attachments").get(0);
        assertThat(a.get("name").asText()).isEqualTo("payslip.pdf");
        assertThat(a.has("storedName")).isFalse();
        assertThat(raw(attach(id, memberToken(), "run.exe", "MZ".getBytes()))).as("only the document allow-list").contains("FILE_TYPE");
        MvcResult hrFile = attach(id, ownerToken(), "answer.txt", "see attached".getBytes());
        assertThat(json(hrFile).get("attachments").get(1).get("by").asText()).isEqualTo("HR");
        MvcResult dl = call(get(BASE + "/helpdesk/" + id + "/attachments/" + a.get("id").asText()), ownerToken(), workspaceId, null);
        assertThat(status(dl)).isEqualTo(200);
        assertThat(dl.getResponse().getContentAsString()).startsWith("%PDF");
        assertThat(dl.getResponse().getHeader("Content-Disposition")).contains("payslip.pdf");
        assertThat(status(call(get(BASE + "/helpdesk/" + id + "/attachments/nope"), memberToken(), workspaceId, null))).isEqualTo(404);
        assertThat(status(call(get(BASE + "/helpdesk/" + id + "/attachments/" + a.get("id").asText()), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        for (int i = 0; i < 3; i++) assertThat(status(attach(id, memberToken(), "f" + i + ".txt", "x".getBytes()))).isEqualTo(200);
        assertThat(raw(attach(id, memberToken(), "six.txt", "x".getBytes()))).contains("TOO_MANY");
        owner(post(BASE + "/helpdesk/" + id + "/close"), "{}", 200);
        assertThat(raw(attach(id, memberToken(), "late.txt", "x".getBytes()))).contains("CLOSED");
        assertThat(status(attach(ask("LEAVE"), memberToken(), "empty.txt", new byte[0]))).isEqualTo(400);
    }
}
