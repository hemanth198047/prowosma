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

/** HR-014: skills and certifications: HR-only catalogue, one row per person and skill, level 1 to 5, certification dates and lapse, who-has search for HR only. */
class HrSkillsApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_documents", "hr_skills", "hr_employee_skills", "workspace_configs"};
    @Autowired ObjectMapper om;
    @Autowired com.prowosma.backend.service.FileStorageService storage;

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

    @BeforeEach void clean() { for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c); }

    @Test void catalogueIsHrOnlyAndSkillsAreOnePerPersonWithValidatedLevelsAndDates() throws Exception {
        String java = owner(post(BASE + "/skills"), "{\"name\":\"Java\"}", 201).get("id").asText();
        String pmp = owner(post(BASE + "/skills"), "{\"name\":\"PMP\",\"kind\":\"CERTIFICATION\"}", 201).get("id").asText();
        assertThat(status(asMember(post(BASE + "/skills"), "{\"name\":\"Sneaky\"}"))).isEqualTo(403);
        assertThat(raw(call(post(BASE + "/skills"), ownerToken(), workspaceId, "{\"name\":\"java\"}"))).contains("DUPLICATE");
        owner(post(BASE + "/skills"), "{\"name\":\"X\",\"kind\":\"HOBBY\"}", 400);
        String e = hire("Asha", "a@corp.test", null);
        String url = BASE + "/employees/" + e + "/skills";
        owner(post(url), "{\"skillId\":\"" + java + "\",\"level\":3}", 200);
        owner(post(url), "{\"skillId\":\"" + java + "\",\"level\":5,\"note\":\"Led the migration\"}", 200);          // same skill again updates the one row
        JsonNode mine = owner(get(url), null, 200);
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).get("level").asInt()).isEqualTo(5);
        assertThat(raw(call(post(url), ownerToken(), workspaceId, "{\"skillId\":\"" + java + "\",\"level\":6}"))).contains("INVALID_LEVEL");
        assertThat(raw(call(post(url), ownerToken(), workspaceId, "{\"skillId\":\"" + java + "\",\"level\":0}"))).contains("INVALID_LEVEL");
        assertThat(raw(call(post(url), ownerToken(), workspaceId, "{\"skillId\":\"nope\",\"level\":2}"))).contains("INVALID_SKILL");
        assertThat(raw(call(post(url), ownerToken(), workspaceId, "{\"skillId\":\"" + pmp + "\",\"level\":2,\"issuedOn\":\"2026-05-01\",\"expiresOn\":\"2026-01-01\"}"))).contains("INVALID_DATE");
        owner(post(url), "{\"skillId\":\"" + pmp + "\",\"level\":2,\"issuedOn\":\"2020-05-01\",\"expiresOn\":\"2021-05-01\"}", 200);
        JsonNode all = owner(get(url), null, 200);
        assertThat(all).hasSize(2);
        for (JsonNode k : all) if (k.get("name").asText().equals("PMP")) assertThat(k.get("expired").asBoolean()).isTrue(); else assertThat(k.get("expired").asBoolean()).isFalse();
        owner(delete(url + "/" + java), null, 200);
        assertThat(owner(get(url), null, 200)).hasSize(1);
    }

    @Test void whoHasIsHrOnlyOrderedByLevelHidesLeaversAndStaysInTheWorkspace() throws Exception {
        String sk = owner(post(BASE + "/skills"), "{\"name\":\"SQL\"}", 201).get("id").asText();
        String a = hire("Asha", "a@corp.test", null), b = hire("Bo", "b@corp.test", null), gone = hire("Gone", "g@corp.test", null);
        for (String[] p : new String[][]{{a, "2"}, {b, "4"}, {gone, "5"}}) owner(post(BASE + "/employees/" + p[0] + "/skills"), "{\"skillId\":\"" + sk + "\",\"level\":" + p[1] + "}", 200);
        owner(post(BASE + "/employees/" + gone + "/terminate"), "{\"exitDate\":\"2026-06-30\"}", 200);
        JsonNode who = owner(get(BASE + "/skills/" + sk + "/people?minLevel=1"), null, 200);
        assertThat(who).hasSize(2);
        assertThat(who.get(0).get("name").asText()).startsWith("Bo");                           // highest level first
        assertThat(owner(get(BASE + "/skills/" + sk + "/people?minLevel=3"), null, 200)).hasSize(1);
        assertThat(status(asMember(get(BASE + "/skills/" + sk + "/people"), null))).isEqualTo(403);
        MvcResult other = call(get(BASE + "/skills/" + sk + "/people"), otherOwnerToken(), otherWorkspaceId, null);
        assertThat(raw(other)).doesNotContain("Asha");
        assertThat(status(call(post(BASE + "/employees/" + a + "/skills"), otherOwnerToken(), otherWorkspaceId, "{\"skillId\":\"" + sk + "\",\"level\":3}"))).isIn(400, 404);
    }

    @Test void expiringCertificationsListsLapsedAndSoonToLapseForHrOnly() throws Exception {
        String pmp = owner(post(BASE + "/skills"), "{\"name\":\"PMP\",\"kind\":\"CERTIFICATION\"}", 201).get("id").asText();
        String sql = owner(post(BASE + "/skills"), "{\"name\":\"SQL\"}", 201).get("id").asText();
        String a = hire("Asha", "a@corp.test", null), b = hire("Bo", "b@corp.test", null), gone = hire("Gone", "g@corp.test", null);
        String soon = java.time.LocalDate.now().plusDays(30).toString(), later = java.time.LocalDate.now().plusDays(200).toString();
        owner(post(BASE + "/employees/" + a + "/skills"), "{\"skillId\":\"" + pmp + "\",\"level\":3,\"issuedOn\":\"2020-01-01\",\"expiresOn\":\"2021-01-01\"}", 200);
        owner(post(BASE + "/employees/" + b + "/skills"), "{\"skillId\":\"" + pmp + "\",\"level\":3,\"expiresOn\":\"" + soon + "\"}", 200);
        owner(post(BASE + "/employees/" + gone + "/skills"), "{\"skillId\":\"" + pmp + "\",\"level\":3,\"expiresOn\":\"" + soon + "\"}", 200);
        owner(post(BASE + "/employees/" + a + "/skills"), "{\"skillId\":\"" + sql + "\",\"level\":3,\"expiresOn\":\"" + soon + "\"}", 200);   // a plain skill has no expiry
        owner(post(BASE + "/employees/" + gone + "/terminate"), "{\"exitDate\":\"2026-06-30\"}", 200);
        JsonNode in90 = owner(get(BASE + "/skills/expiring?days=90"), null, 200);
        assertThat(in90).hasSize(2);
        assertThat(in90.get(0).get("expired").asBoolean()).isTrue();                              // the lapsed one first
        assertThat(owner(get(BASE + "/skills/expiring?days=10"), null, 200)).hasSize(1);          // only the lapsed one
        assertThat(owner(get(BASE + "/skills/expiring?days=365"), null, 200)).hasSize(2);
        owner(get(BASE + "/skills/expiring?days=0"), null, 400);
        assertThat(status(asMember(get(BASE + "/skills/expiring"), null))).isEqualTo(403);
        assertThat(raw(call(get(BASE + "/skills/expiring"), otherOwnerToken(), otherWorkspaceId, null))).doesNotContain("Asha");
    }
}
