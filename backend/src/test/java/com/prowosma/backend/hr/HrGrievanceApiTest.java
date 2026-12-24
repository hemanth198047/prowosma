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

/** HR grievances: visible only to the person who raised them and HR; HR cannot handle a case about its own raising; resolution required; closed cases are final. */
class HrGrievanceApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "hr_grievances", "workspace_configs"};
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

    String raise(String subject) throws Exception {
        MvcResult r = asMember(post(BASE + "/grievances"), "{\"category\":\"CONDUCT\",\"subject\":\"" + subject + "\",\"description\":\"Something happened.\"}");
        assertThat(status(r)).as(raw(r)).isEqualTo(201);
        return json(r).get("id").asText();
    }

    @Test void onlyTheRaiserAndHrSeeACaseAndEveryFieldIsChecked() throws Exception {
        String id = raise("Treatment");
        assertThat(json(asMember(get(BASE + "/grievances?scope=mine"), null))).hasSize(1);
        JsonNode all = owner(get(BASE + "/grievances?scope=all"), null, 200);
        assertThat(all).hasSize(1);
        assertThat(all.get(0).get("raisedBy").asText()).isEqualTo("Me T");
        assertThat(json(asMember(get(BASE + "/grievances/" + id), null)).has("raisedBy")).isFalse();
        assertThat(status(asMember(get(BASE + "/grievances?scope=all"), null))).isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/grievances"), "{\"category\":\"\",\"subject\":\"x\",\"description\":\"y\"}"))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/grievances"), "{\"category\":\"C\",\"subject\":\"" + "x".repeat(121) + "\",\"description\":\"y\"}"))).isEqualTo(400);
        assertThat(status(asMember(post(BASE + "/grievances"), "{\"category\":\"C\",\"subject\":\"s\",\"description\":\"\"}"))).isEqualTo(400);
    }

    private String insertCase(String raisedById, String subject) {
        com.prowosma.backend.hr.model.HrGrievance g = new com.prowosma.backend.hr.model.HrGrievance();
        g.setId(java.util.UUID.randomUUID().toString()); g.setOrganizationId(workspaceId); g.setRaisedById(raisedById);
        g.setCategory("CONDUCT"); g.setSubject(subject); g.setDescription("Private."); g.setCreatedAt(java.time.Instant.now()); g.setUpdatedAt(java.time.Instant.now());
        mongoTemplate.insert(g);
        return g.getId();
    }

    @Test void theRaisersManagerCannotReadOrAddToTheCaseAndAnotherWorkspaceSeesNothing() throws Exception {
        String id = insertCase(report, "About my manager");                     // `me` is the report's manager and is not an HR administrator
        assertThat(status(asMember(get(BASE + "/grievances/" + id), null))).isEqualTo(404);
        assertThat(status(asMember(post(BASE + "/grievances/" + id + "/notes"), "{\"text\":\"peek\"}"))).isEqualTo(404);
        assertThat(status(asMember(post(BASE + "/grievances/" + id + "/status"), "{\"status\":\"RESOLVED\",\"resolution\":\"x\"}"))).isIn(403, 404);
        assertThat(json(asMember(get(BASE + "/grievances?scope=mine"), null))).isEmpty();
        assertThat(owner(get(BASE + "/grievances/" + id), null, 200).get("subject").asText()).isEqualTo("About my manager");
        MvcResult other = call(get(BASE + "/grievances/" + id), ownerToken(), otherWorkspaceId, null);
        assertThat(status(other)).isIn(403, 404);
        assertThat(raw(other)).doesNotContain("About my manager");
    }

    @Test void anHrAdministratorCannotSeeOrHandleACaseTheyRaisedThemselves() throws Exception {
        String hr = hire("Boss", ownerEmail, null);                             // the owner now has an employee record
        String id = insertCase(hr, "HR's own case");
        assertThat(owner(get(BASE + "/grievances?scope=all"), null, 200)).isEmpty();
        assertThat(status(call(post(BASE + "/grievances/" + id + "/status"), ownerToken(), workspaceId, "{\"status\":\"RESOLVED\",\"resolution\":\"self\"}"))).isEqualTo(404);
        assertThat(owner(get(BASE + "/grievances?scope=mine"), null, 200)).hasSize(1);       // they still see it as theirs
        assertThat(status(call(get(BASE + "/grievances/" + id), ownerToken(), workspaceId, null))).isEqualTo(200);
    }

    @Test void resolvingNeedsAReasonAndAClosedCaseIsFinal() throws Exception {
        String id = raise("Pay");
        assertThat(status(asMember(post(BASE + "/grievances/" + id + "/status"), "{\"status\":\"CLOSED\",\"resolution\":\"nope\"}"))).isIn(403, 404);   // the raiser cannot close their own case
        owner(post(BASE + "/grievances/" + id + "/status"), "{\"status\":\"BOGUS\"}", 400);
        owner(post(BASE + "/grievances/" + id + "/status"), "{\"status\":\"RESOLVED\"}", 400);                 // no resolution
        JsonNode r = owner(post(BASE + "/grievances/" + id + "/status"), "{\"status\":\"RESOLVED\",\"resolution\":\"Paid the difference.\"}", 200);
        assertThat(r.get("resolution").asText()).isEqualTo("Paid the difference.");
        assertThat(json(asMember(post(BASE + "/grievances/" + id + "/notes"), "{\"text\":\"Thank you\"}")).get("notes")).hasSize(1);
        owner(post(BASE + "/grievances/" + id + "/status"), "{\"status\":\"CLOSED\"}", 200);                    // resolution already recorded
        owner(post(BASE + "/grievances/" + id + "/status"), "{\"status\":\"OPEN\"}", 409);
        assertThat(status(asMember(post(BASE + "/grievances/" + id + "/notes"), "{\"text\":\"more\"}"))).isEqualTo(409);
        assertThat(status(asMember(post(BASE + "/grievances/" + id + "/notes"), "{\"text\":\"\"}"))).isEqualTo(400);
    }
}
