package com.prowosma.backend.hr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.hr.recruit.RecApplication;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** REC-001: the public careers page, applying through it, and the cost of hiring. */
class RecCareersApiTest extends TwoWorkspaceTestBase {
    static final String R = "/api/hr/recruiting", PUB = "/api/public/careers";
    static final String[] COLLECTIONS = {"rec_requisitions", "rec_jobs", "rec_candidates", "rec_applications", "rec_costs", "rec_career_sites", "hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles"};
    @Autowired ObjectMapper om;
    String job;

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        if (token != null) b.header("Authorization", authHeader(token));
        if (ws != null) b.header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(raw(r)); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        assertThat(r.getResponse().getStatus()).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    JsonNode pub(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, null, null, body);
        assertThat(r.getResponse().getStatus()).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }

    @BeforeEach void clean() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        owner(post("/api/hr/employees"), "{\"firstName\":\"Panel\",\"lastName\":\"T\",\"workEmail\":\"" + memberEmail + "\",\"joinDate\":\"2026-01-05\"}", 201);
        String req = owner(post(R + "/requisitions"), "{\"title\":\"Engineer\",\"headcount\":2,\"justification\":\"Growth\"}", 201).get("id").asText();
        owner(post(R + "/requisitions/" + req + "/submit"), null, 200);
        owner(put("/api/hr/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        assertThat(call(post(R + "/requisitions/" + req + "/approve"), memberToken(), workspaceId, "{}").getResponse().getStatus()).isEqualTo(200);
        job = owner(post(R + "/jobs"), "{\"requisitionId\":\"" + req + "\",\"description\":\"Build things\",\"location\":\"Pune\"}", 201).get("id").asText();
    }

    String turnOn() throws Exception { return owner(put(R + "/career-site"), "{\"enabled\":true,\"companyName\":\"Acme\"}", 200).get("key").asText(); }
    static final String FORM = "{\"firstName\":\"Asha\",\"lastName\":\"Rao\",\"email\":\"Asha@Rao.test\",\"phone\":\"98\",\"note\":\"Hello\",\"consent\":\"true\"}";

    @Test void thePageIsOffUntilSwitchedOn_showsOnlyOpenJobsAndNothingInternal() throws Exception {
        assertThat(owner(get(R + "/career-site"), null, 200).get("enabled").asBoolean()).isFalse();
        pub(get(PUB + "/anything-at-all-123456"), null, 404);
        String key = turnOn();
        JsonNode page = pub(get(PUB + "/" + key), null, 200);
        assertThat(page.get("companyName").asText()).isEqualTo("Acme");
        assertThat(page.get("jobs")).hasSize(1);
        JsonNode j = page.get("jobs").get(0);
        assertThat(j.get("title").asText()).isEqualTo("Engineer");
        assertThat(j.has("requisitionId")).isFalse(); assertThat(j.has("applications")).isFalse();
        // closing the job takes it off the page
        owner(post(R + "/jobs/" + job + "/close"), null, 200);
        assertThat(pub(get(PUB + "/" + key), null, 200).get("jobs")).isEmpty();
        // a member who is not an HR admin cannot manage the page; switching off and rotating the key closes the old link
        owner(put("/api/hr/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":false}", 200);
        assertThat(call(put(R + "/career-site"), memberToken(), workspaceId, "{\"enabled\":false}").getResponse().getStatus()).isEqualTo(403);
        String key2 = owner(put(R + "/career-site"), "{\"rotateKey\":true}", 200).get("key").asText();
        assertThat(key2).isNotEqualTo(key);
        pub(get(PUB + "/" + key), null, 404);
        owner(put(R + "/career-site"), "{\"enabled\":false}", 200);
        pub(get(PUB + "/" + key2), null, 404);
    }

    @Test void applyingCreatesACandidateAndAnApplicationAtApplied_validatesAndStopsDoubleApplications() throws Exception {
        String key = turnOn();
        pub(post(PUB + "/" + key + "/jobs/" + job + "/apply"), FORM.replace("\"consent\":\"true\"", "\"consent\":\"false\""), 400);
        pub(post(PUB + "/" + key + "/jobs/" + job + "/apply"), FORM.replace("Asha@Rao.test", "nope"), 400);
        pub(post(PUB + "/" + key + "/jobs/" + job + "/apply"), FORM.replace("\"firstName\":\"Asha\"", "\"firstName\":\"\""), 400);
        pub(post(PUB + "/" + key + "/jobs/nosuchjob/apply"), FORM, 409);
        pub(post(PUB + "/" + key + "/jobs/" + job + "/apply"), FORM, 201);
        JsonNode cands = owner(get(R + "/candidates"), null, 200);
        assertThat(cands).hasSize(1);
        assertThat(cands.get(0).get("email").asText()).isEqualTo("asha@rao.test");
        assertThat(cands.get(0).get("source").asText()).isEqualTo("DIRECT");
        JsonNode apps = owner(get(R + "/applications"), null, 200);
        assertThat(apps).hasSize(1); assertThat(apps.get(0).get("stage").asText()).isEqualTo("APPLIED");
        JsonNode again = pub(post(PUB + "/" + key + "/jobs/" + job + "/apply"), FORM, 409);
        assertThat(again.get("code").asText()).isEqualTo("ALREADY_APPLIED");
        assertThat(owner(get(R + "/candidates"), null, 200)).hasSize(1);
        // the hidden "website" field is only filled in by bots: nothing is saved
        pub(post(PUB + "/" + key + "/jobs/" + job + "/apply"), FORM.replace("Asha@Rao.test", "bot@x.test").replace("}", ",\"website\":\"http://spam\"}"), 201);
        assertThat(owner(get(R + "/candidates"), null, 200)).hasSize(1);
        // another company cannot see this applicant
        assertThat(json(call(get(R + "/candidates"), otherOwnerToken(), otherWorkspaceId, null))).isEmpty();
    }

    @Test void costsAreExactDecimals_perCurrency_andCostPerHireWaitsForAHire() throws Exception {
        String bad = "{\"amount\":\"-5\",\"category\":\"ADVERTISING\",\"currency\":\"INR\"}";
        assertThat(call(post(R + "/costs"), ownerToken(), workspaceId, bad).getResponse().getStatus()).isEqualTo(400);
        assertThat(call(post(R + "/costs"), ownerToken(), workspaceId, "{\"amount\":\"10.123\",\"category\":\"ADVERTISING\",\"currency\":\"INR\"}").getResponse().getStatus()).isEqualTo(400);
        assertThat(call(post(R + "/costs"), ownerToken(), workspaceId, "{\"amount\":\"10\",\"category\":\"MAGIC\",\"currency\":\"INR\"}").getResponse().getStatus()).isEqualTo(400);
        assertThat(call(post(R + "/costs"), ownerToken(), workspaceId, "{\"amount\":\"10\",\"category\":\"AGENCY\",\"currency\":\"INR\",\"jobId\":\"ghost\"}").getResponse().getStatus()).isEqualTo(400);
        owner(post(R + "/costs"), "{\"amount\":\"10000.10\",\"category\":\"ADVERTISING\",\"currency\":\"inr\",\"jobId\":\"" + job + "\"}", 201);
        owner(post(R + "/costs"), "{\"amount\":\"20000.20\",\"category\":\"AGENCY\",\"currency\":\"INR\"}", 201);
        owner(post(R + "/costs"), "{\"amount\":\"500\",\"category\":\"TOOLS\",\"currency\":\"USD\"}", 201);
        JsonNode a = owner(get(R + "/analytics"), null, 200).get("costPerHire");
        assertThat(a.get("INR").get("totalCost").asText()).isEqualTo("30000.30");
        assertThat(a.get("INR").get("costPerHire").isNull()).isTrue();
        assertThat(a.get("USD").get("totalCost").asText()).isEqualTo("500");
        // two people hired: the INR total is shared out, the USD one is its own figure, never mixed
        for (int i = 0; i < 2; i++) {
            RecApplication h = new RecApplication(); h.setId("org:c" + i + ":" + job); h.setOrganizationId(orgOf()); h.setCandidateId("c" + i); h.setJobId(job); h.setStage("HIRED"); h.setCreatedAt(Instant.now().minusSeconds(86400)); h.setHiredAt(Instant.now());
            mongoTemplate.insert(h);
        }
        JsonNode b = owner(get(R + "/analytics"), null, 200).get("costPerHire");
        assertThat(b.get("INR").get("costPerHire").asText()).isEqualTo("15000.15");
        assertThat(b.get("USD").get("costPerHire").asText()).isEqualTo("250.00");
        // HR only, and workspace-private
        owner(put("/api/hr/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":false}", 200);
        assertThat(call(get(R + "/costs"), memberToken(), workspaceId, null).getResponse().getStatus()).isEqualTo(403);
        assertThat(call(post(R + "/costs"), memberToken(), workspaceId, "{\"amount\":\"1\",\"category\":\"OTHER\",\"currency\":\"INR\"}").getResponse().getStatus()).isEqualTo(403);
        assertThat(json(call(get(R + "/costs"), otherOwnerToken(), otherWorkspaceId, null))).isEmpty();
        String id = owner(get(R + "/costs"), null, 200).get(0).get("id").asText();
        assertThat(call(delete(R + "/costs/" + id), otherOwnerToken(), otherWorkspaceId, null).getResponse().getStatus()).isEqualTo(404);
        owner(delete(R + "/costs/" + id), null, 200);
        assertThat(owner(get(R + "/costs"), null, 200)).hasSize(2);
    }

    String orgOf() throws Exception { return workspaceId; }
}
