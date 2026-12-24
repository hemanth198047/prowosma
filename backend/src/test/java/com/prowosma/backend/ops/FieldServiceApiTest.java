package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** FSV-010: scheduling checks (skills, hours, time off, clashes), dispatch steps, checklist-gated completion, technician-only visibility, location only with the technician's own consent. */
class FieldServiceApiTest extends OpsApiTestBase {
    static final String S = "/api/fieldservice";
    static final String DAY = "2027-03-01"; // a Monday

    @BeforeEach void clean() { for (var n : mongoTemplate.getDb().listCollectionNames()) if (n.startsWith("fs_")) mongoTemplate.remove(new Query(), n); }

    String tech(String email, String name, String skills) throws Exception {
        return owner(post(S + "/technicians"), "{\"email\":\"" + email + "\",\"name\":\"" + name + "\",\"skills\":" + skills + ",\"hourlyCost\":\"600\"}", 201).get("id").asText();
    }
    String job(String title, String skills, String checklist) throws Exception {
        return owner(post(S + "/jobs"), "{\"title\":\"" + title + "\",\"customerName\":\"Acme\",\"address\":\"1 Main St\",\"requiredSkills\":" + skills + ",\"estimatedMinutes\":60,\"checklist\":" + checklist + "}", 201).get("id").asText();
    }
    String at(String time) { return DAY + "T" + time; }

    @Test void aJobCanOnlyBeAssignedToAQualifiedFreeTechnicianInsideWorkingHours() throws Exception {
        member(post(S + "/technicians"), "{\"email\":\"x@t.test\",\"name\":\"X\"}", 403);
        String ok = tech("member@test.com", "Meera", "[\"HVAC\",\"Electrical\"]");
        tech("other@test.com", "Omar", "[]");
        owner(post(S + "/technicians"), "{\"email\":\"MEMBER@test.com\",\"name\":\"Dup\"}", 409);
        owner(post(S + "/technicians"), "{\"email\":\"w@test.com\",\"name\":\"W\",\"workStart\":\"9am\"}", 400);
        String j1 = job("Fix AC", "[\"hvac\"]", "[\"Check filter\"]");
        assertThat(owner(post(S + "/jobs"), "{\"title\":\"x\",\"address\":\"y\"}", 400)).isNotNull();
        assertThat(owner(post(S + "/jobs/" + j1 + "/assign"), "{\"technicianEmail\":\"other@test.com\",\"start\":\"" + at("10:00") + "\"}", 409).get("code").asText()).isEqualTo("NOT_QUALIFIED");
        assertThat(owner(post(S + "/jobs/" + j1 + "/assign"), "{\"technicianEmail\":\"member@test.com\",\"start\":\"" + at("07:00") + "\"}", 409).get("code").asText()).as("before work starts").isEqualTo("NOT_AVAILABLE");
        assertThat(owner(post(S + "/jobs/" + j1 + "/assign"), "{\"technicianEmail\":\"member@test.com\",\"start\":\"" + at("16:30") + "\"}", 409).get("code").asText()).as("would end after 17:00").isEqualTo("NOT_AVAILABLE");
        owner(post(S + "/jobs/" + j1 + "/assign"), "{\"technicianEmail\":\"member@test.com\",\"start\":\"nonsense\"}", 400);
        JsonNode sug = owner(get(S + "/jobs/" + j1 + "/suggest?start=" + at("10:00")), null, 200);
        assertThat(sug.get(0).get("email").asText()).as("the qualified free technician comes first").isEqualTo("member@test.com");
        assertThat(sug.get(1).get("reason").asText()).isEqualTo("missing skill");
        assertThat(owner(post(S + "/jobs/" + j1 + "/assign"), "{\"technicianEmail\":\"member@test.com\",\"start\":\"" + at("10:00") + "\"}", 200).get("status").asText()).isEqualTo("SCHEDULED");
        String j2 = job("Second", "[]", "[]");
        assertThat(owner(post(S + "/jobs/" + j2 + "/assign"), "{\"technicianEmail\":\"member@test.com\",\"start\":\"" + at("10:30") + "\"}", 409).get("code").asText()).as("overlaps the first job").isEqualTo("NOT_AVAILABLE");
        owner(post(S + "/jobs/" + j2 + "/assign"), "{\"technicianEmail\":\"member@test.com\",\"start\":\"" + at("11:00") + "\"}", 200);
        owner(post(S + "/technicians/" + ok + "/time-off"), "{\"from\":\"2027-03-02\",\"to\":\"2027-03-01\"}", 400);
        owner(post(S + "/technicians/" + ok + "/time-off"), "{\"from\":\"2027-03-02\",\"to\":\"2027-03-03\"}", 200);
        String j3 = job("On leave", "[]", "[]");
        assertThat(owner(post(S + "/jobs/" + j3 + "/assign"), "{\"technicianEmail\":\"member@test.com\",\"start\":\"2027-03-02T10:00\"}", 409).get("code").asText()).as("on leave").isEqualTo("NOT_AVAILABLE");
    }

    @Test void theTechnicianWorksTheJobStepByStepAndCannotFinishWithAnOpenChecklist() throws Exception {
        tech("member@test.com", "Meera", "[\"hvac\"]");
        String j = job("Fix AC", "[\"hvac\"]", "[\"Check filter\",\"Test unit\"]"), stranger = job("Not mine", "[]", "[]");
        owner(post(S + "/jobs/" + j + "/assign"), "{\"technicianEmail\":\"member@test.com\",\"start\":\"" + at("10:00") + "\"}", 200);
        assertThat(member(get(S + "/jobs"), null, 200)).as("a technician sees only their own jobs").hasSize(1);
        member(get(S + "/jobs/" + stranger), null, 403);
        assertThat(owner(get(S + "/jobs"), null, 200)).hasSize(2);
        assertThat(member(post(S + "/jobs/" + j + "/en-route"), null, 409).get("code").asText()).as("dispatch comes first").isEqualTo("WRONG_STEP");
        member(post(S + "/jobs/" + j + "/dispatch"), null, 403);
        owner(post(S + "/jobs/" + j + "/dispatch"), null, 200);
        assertThat(member(post(S + "/jobs/" + j + "/checklist/0"), "{\"done\":true}", 409).get("code").asText()).isEqualTo("NOT_ON_SITE");
        member(post(S + "/jobs/" + j + "/en-route"), null, 200);
        member(post(S + "/jobs/" + j + "/on-site"), null, 200);
        assertThat(member(post(S + "/jobs/" + j + "/complete"), "{\"laborMinutes\":90,\"report\":\"Replaced filter\",\"customerName\":\"Mr Rao\"}", 409).get("code").asText()).isEqualTo("CHECKLIST_OPEN");
        member(post(S + "/jobs/" + j + "/checklist/0"), "{\"done\":true}", 200);
        member(post(S + "/jobs/" + j + "/checklist/5"), "{\"done\":true}", 404);
        member(post(S + "/jobs/" + j + "/checklist/1"), "{\"done\":true}", 200);
        assertThat(member(post(S + "/jobs/" + j + "/complete"), "{\"laborMinutes\":90,\"report\":\"\",\"customerName\":\"Mr Rao\"}", 400)).isNotNull();
        assertThat(member(post(S + "/jobs/" + j + "/complete"), "{\"laborMinutes\":90}", 400)).as("customer sign-off by typed name is required").isNotNull();
        JsonNode done = member(post(S + "/jobs/" + j + "/complete"), "{\"laborMinutes\":90,\"report\":\"Replaced filter\",\"customerName\":\"Mr Rao\"}", 200);
        assertThat(done.get("status").asText()).isEqualTo("DONE");
        assertThat(done.get("acknowledgedBy").asText()).isEqualTo("Mr Rao");
        assertThat(done.get("invoiceStatus").asText()).isEqualTo("READY");
        owner(post(S + "/jobs/" + j + "/cancel"), "{\"reason\":\"too late now\"}", 409);
        owner(post(S + "/jobs/" + stranger + "/cancel"), "{\"reason\":\"x\"}", 400);
        assertThat(owner(post(S + "/jobs/" + stranger + "/cancel"), "{\"reason\":\"Customer cancelled\"}", 200).get("status").asText()).isEqualTo("CANCELLED");
        assertThat(as(otherOwnerToken(), otherWorkspaceId, get(S + "/jobs/" + j), null, 404)).isNotNull();
    }

    @Test void locationIsStoredOnlyWhenTheTechnicianHasSwitchedSharingOnAndIsOnAJob() throws Exception {
        tech("member@test.com", "Meera", "[]");
        owner(post(S + "/me/sharing"), "{\"on\":true}", 403);
        assertThat(member(post(S + "/me/location"), "{\"lat\":12.9,\"lng\":77.5}", 409).get("code").asText()).isEqualTo("SHARING_OFF");
        member(post(S + "/me/sharing"), "{\"on\":true}", 200);
        member(post(S + "/me/location"), "{\"lat\":12.9,\"lng\":77.5}", 409);
        String j = job("Visit", "[]", "[]");
        owner(post(S + "/jobs/" + j + "/assign"), "{\"technicianEmail\":\"member@test.com\",\"start\":\"" + at("10:00") + "\"}", 200);
        owner(post(S + "/jobs/" + j + "/dispatch"), null, 200);
        member(post(S + "/me/location"), "{\"lat\":95,\"lng\":77.5}", 400);
        member(post(S + "/me/location"), "{\"lat\":12.9,\"lng\":77.5}", 200);
        member(get(S + "/locations"), null, 403);
        assertThat(owner(get(S + "/locations"), null, 200)).hasSize(1);
        member(post(S + "/me/sharing"), "{\"on\":false}", 200);
        assertThat(owner(get(S + "/locations"), null, 200)).as("switching sharing off hides the last position at once").isEmpty();
    }
}
