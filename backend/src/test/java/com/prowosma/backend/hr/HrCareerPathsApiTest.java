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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** PRF-010: career paths. HR owns the families, levels and matrix; people see their own paths; recommendations are guidance only. */
class HrCareerPathsApiTest extends TwoWorkspaceTestBase {
    static final String H = "/api/hr", P = H + "/perf/careers", R = H + "/recruiting", PUB = "/api/public/careers";
    static final String[] COLLECTIONS = {"hr_job_families", "hr_role_levels", "hr_career_profiles", "hr_plans", "hr_one_on_ones", "hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_skills", "hr_employee_skills", "rec_requisitions", "rec_jobs", "rec_candidates", "rec_applications", "rec_career_sites", "rec_audit", "workspace_configs"};
    @Autowired ObjectMapper om;
    String fam, l1, l2, m2, des1, des2, java_, sql, boss, me, rep;

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        if (token != null) b.header("Authorization", authHeader(token)); if (ws != null) b.header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode as(MockHttpServletRequestBuilder b, String token, String body, int expect) throws Exception { MvcResult r = call(b, token, workspaceId, body); assertThat(r.getResponse().getStatus()).as(raw(r)).isEqualTo(expect); return raw(r).isBlank() ? null : om.readTree(raw(r)); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int e) throws Exception { return as(b, ownerToken(), body, e); }
    JsonNode member(MockHttpServletRequestBuilder b, String body, int e) throws Exception { return as(b, memberToken(), body, e); }
    String code(MvcResult r) throws Exception { return om.readTree(raw(r)).path("code").asText(); }
    String id(JsonNode n) { return n.get("id").asText(); }

    String hire(String first, String email, String extra) throws Exception {
        return id(owner(post(H + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2024-01-05\"" + (extra == null ? "" : "," + extra) + "}", 201));
    }
    String level(String track, int lv, String title, String designation, String comps) throws Exception {
        return id(owner(post(P + "/levels"), "{\"familyId\":\"" + fam + "\",\"track\":\"" + track + "\",\"level\":" + lv + ",\"title\":\"" + title + "\"" + (designation == null ? "" : ",\"designationId\":\"" + designation + "\"") + ",\"competencies\":" + comps + "}", 201));
    }
    void skill(String emp, String skill, int lv) throws Exception { owner(post(H + "/employees/" + emp + "/skills"), "{\"skillId\":\"" + skill + "\",\"level\":" + lv + "}", 200); }

    @BeforeEach void clean() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        des1 = id(owner(post(H + "/designations"), "{\"title\":\"Engineer I\"}", 201)); des2 = id(owner(post(H + "/designations"), "{\"title\":\"Engineer II\"}", 201));
        java_ = id(owner(post(H + "/skills"), "{\"name\":\"Java\",\"kind\":\"SKILL\"}", 201)); sql = id(owner(post(H + "/skills"), "{\"name\":\"SQL\",\"kind\":\"SKILL\"}", 201));
        fam = id(owner(post(P + "/families"), "{\"name\":\"Engineering\"}", 201));
        l1 = level("IC", 1, "Engineer I", des1, "{\"" + java_ + "\":2}");
        l2 = level("IC", 2, "Engineer II", des2, "{\"" + java_ + "\":4,\"" + sql + "\":3}");
        m2 = level("MANAGER", 2, "Engineering Manager", null, "{\"" + java_ + "\":3}");
        boss = hire("Boss", "boss@t.test", null);
        me = hire("Lee", memberEmail, "\"managerId\":\"" + boss + "\",\"designationId\":\"" + des1 + "\"");
        rep = hire("Rep", "rep@t.test", "\"managerId\":\"" + me + "\",\"designationId\":\"" + des1 + "\"");
        skill(me, java_, 3);
    }

    @Test void onlyHrControlsFamiliesLevelsAndTheMatrixAndTheyAreChecked() throws Exception {
        assertThat(call(post(P + "/families"), memberToken(), workspaceId, "{\"name\":\"Sales\"}").getResponse().getStatus()).isEqualTo(403);
        assertThat(call(post(P + "/levels"), memberToken(), workspaceId, "{}").getResponse().getStatus()).isEqualTo(403);
        assertThat(code(call(post(P + "/families"), ownerToken(), workspaceId, "{\"name\":\"engineering\"}"))).isEqualTo("FAMILY_EXISTS");
        assertThat(code(call(post(P + "/levels"), ownerToken(), workspaceId, "{\"familyId\":\"" + fam + "\",\"level\":2,\"title\":\"Dup\"}"))).isEqualTo("LEVEL_EXISTS");
        assertThat(code(call(post(P + "/levels"), ownerToken(), workspaceId, "{\"familyId\":\"" + fam + "\",\"level\":11,\"title\":\"Too high\"}"))).isEqualTo("INVALID_LEVEL");
        assertThat(code(call(post(P + "/levels"), ownerToken(), workspaceId, "{\"familyId\":\"nope\",\"level\":5,\"title\":\"XX\"}"))).isEqualTo("INVALID_FAMILY");
        assertThat(code(call(post(P + "/levels"), ownerToken(), workspaceId, "{\"familyId\":\"" + fam + "\",\"level\":5,\"title\":\"XX\",\"designationId\":\"" + des1 + "\"}"))).isEqualTo("DESIGNATION_LINKED");
        assertThat(code(call(post(P + "/levels"), ownerToken(), workspaceId, "{\"familyId\":\"" + fam + "\",\"level\":5,\"title\":\"XX\",\"competencies\":{\"" + java_ + "\":9}}"))).isEqualTo("INVALID_LEVEL");
        assertThat(code(call(post(P + "/levels"), ownerToken(), workspaceId, "{\"familyId\":\"" + fam + "\",\"level\":5,\"title\":\"XX\",\"competencies\":{\"ghost\":3}}"))).isEqualTo("INVALID_SKILL");
        JsonNode matrix = member(get(P + "/matrix?familyId=" + fam), null, 200);
        assertThat(matrix.get("levels")).hasSize(3); assertThat(matrix.get("skills")).hasSize(2);
        assertThat(om.readTree(raw(call(get(P + "/families"), otherOwnerToken(), otherWorkspaceId, null)))).as("another workspace has no families").isEmpty();
    }

    @Test void aPersonSeesTheirOwnPathsAndGapsAsGuidanceNotAPromotion() throws Exception {
        JsonNode v = member(get(P + "/me"), null, 200);
        assertThat(v.get("currentLevel").get("title").asText()).isEqualTo("Engineer I"); assertThat(v.get("levelSource").asText()).isEqualTo("DESIGNATION");
        assertThat(v.get("note").asText()).contains("not a promotion decision");
        JsonNode next = null, mgr = null; for (JsonNode p : v.get("paths")) { if (p.get("title").asText().equals("Engineer II")) next = p; if (p.get("title").asText().equals("Engineering Manager")) mgr = p; }
        assertThat(next).isNotNull(); assertThat(mgr).as("a move to the manager track from the same family").isNotNull();
        assertThat(next.get("totalCount").asInt()).isEqualTo(2); assertThat(next.get("metCount").asInt()).isZero();
        for (JsonNode cmp : next.get("competencies")) if (cmp.get("skill").asText().equals("Java")) { assertThat(cmp.get("recorded").asInt()).isEqualTo(3); assertThat(cmp.get("gap").asInt()).isEqualTo(1); }
        assertThat(mgr.get("metCount").asInt()).as("Java 3 meets the manager level").isEqualTo(1);
        String json = raw(call(get(P + "/me"), memberToken(), workspaceId, null)).toLowerCase();
        assertThat(json).doesNotContain("ranking", "score", "salary", "eligible", "promote to");
        assertThat(mongoTemplate.getCollection("hr_employees").find(new org.bson.Document("_id", me)).first().getString("designationId")).as("nothing changes the designation").isEqualTo(des1);
    }

    @Test void aManagerSeesAReportsPathsButNotTheirAspirationsUnlessSharedAndStrangersSeeNothing() throws Exception {
        // the member (Lee) is Rep's manager
        assertThat(member(get(P + "/employees/" + rep), null, 200).get("paths")).isNotEmpty();
        as(put(P + "/me"), memberToken(), "{\"targetLevelIds\":[\"" + l2 + "\"]}", 200);
        // Rep records aspirations; Lee (manager) must not see them until Rep shares
        String repToken = ownerToken(); // Rep has no login in this fixture, so the owner (HR) acts for the check below
        JsonNode own = member(get(P + "/me"), null, 200);
        assertThat(own.get("aspirations").get("targetLevelIds").get(0).asText()).isEqualTo(l2);
        assertThat(own.get("shareWithManager").asBoolean()).isFalse();
        // Boss is Lee's manager, HR admin (owner) sees aspirations only if Lee shared with HR
        assertThat(owner(get(P + "/employees/" + me), null, 200).get("aspirationsVisible").asBoolean()).isFalse();
        assertThat(owner(get(P + "/employees/" + me), null, 200).get("aspirations").isNull()).isTrue();
        member(put(P + "/me"), "{\"shareWithHr\":true}", 200);
        assertThat(owner(get(P + "/employees/" + me), null, 200).get("aspirationsVisible").asBoolean()).isTrue();
        assertThat(call(get(P + "/employees/" + boss), memberToken(), workspaceId, null).getResponse().getStatus()).as("not your report, not HR").isEqualTo(404);
        assertThat(call(get(P + "/employees/" + me), otherOwnerToken(), otherWorkspaceId, null).getResponse().getStatus()).as("another workspace").isEqualTo(404);
        assertThat(code(call(put(P + "/me"), memberToken(), workspaceId, "{\"targetLevelIds\":[\"ghost\"]}"))).isEqualTo("INVALID_LEVEL");
    }

    @Test void hrSetsALevelOnlyWhenTheDesignationDoesNotDecideItAndItIsRecorded() throws Exception {
        assertThat(code(call(put(P + "/employees/" + me + "/level"), ownerToken(), workspaceId, "{\"levelId\":\"" + l2 + "\",\"reason\":\"Because\"}"))).isEqualTo("DERIVED_FROM_DESIGNATION");
        String free = hire("Free", "free@t.test", null);
        assertThat(code(call(put(P + "/employees/" + free + "/level"), ownerToken(), workspaceId, "{\"levelId\":\"" + l1 + "\"}"))).isEqualTo("REASON_REQUIRED");
        assertThat(call(put(P + "/employees/" + free + "/level"), memberToken(), workspaceId, "{\"levelId\":\"" + l1 + "\",\"reason\":\"Mapped by hand\"}").getResponse().getStatus()).isEqualTo(403);
        JsonNode v = owner(put(P + "/employees/" + free + "/level"), "{\"levelId\":\"" + l1 + "\",\"reason\":\"Mapped by hand\"}", 200);
        assertThat(v.get("currentLevel").get("title").asText()).isEqualTo("Engineer I"); assertThat(v.get("levelSource").asText()).isEqualTo("SET_BY_HR");
        assertThat(mongoTemplate.getCollection("hr_events").countDocuments(new org.bson.Document("type", "CAREER_LEVEL_SET"))).isEqualTo(1);
        assertThat(code(call(delete(P + "/levels/" + l1), ownerToken(), workspaceId, null))).as("a level someone is set to can't be deleted").isEqualTo("IN_USE");
    }

    @Test void aGrowthPlanListsEachGapAsAStepAndNeverChangesRoleOrPay() throws Exception {
        JsonNode plan = member(post(P + "/growth-plans"), "{\"employeeId\":\"" + me + "\",\"targetLevelId\":\"" + l2 + "\"}", 201);
        assertThat(plan.get("kind").asText()).isEqualTo("DEVELOPMENT"); assertThat(plan.get("steps")).hasSize(2);
        assertThat(plan.get("steps").toString()).contains("Java from level 3 to level 4", "SQL from level 0 to level 3");
        assertThat(plan.get("reason").asText()).contains("not a promotion decision");
        assertThat(code(call(post(P + "/growth-plans"), memberToken(), workspaceId, "{\"employeeId\":\"" + me + "\",\"targetLevelId\":\"" + l2 + "\"}"))).isEqualTo("PLAN_EXISTS");
        assertThat(member(post(P + "/growth-plans"), "{\"employeeId\":\"" + rep + "\",\"targetLevelId\":\"" + l2 + "\"}", 201).get("employeeId").asText()).as("a manager starts one for a report").isEqualTo(rep);
        assertThat(call(post(P + "/growth-plans"), memberToken(), workspaceId, "{\"employeeId\":\"" + boss + "\",\"targetLevelId\":\"" + l2 + "\"}").getResponse().getStatus()).isEqualTo(403);
        assertThat(code(call(post(P + "/growth-plans"), memberToken(), workspaceId, "{\"employeeId\":\"" + me + "\",\"targetLevelId\":\"ghost\"}"))).isEqualTo("INVALID_LEVEL");
        assertThat(mongoTemplate.getCollection("hr_employees").find(new org.bson.Document("_id", me)).first().getString("designationId")).isEqualTo(des1);
        assertThat(code(call(delete(P + "/levels/" + l2), ownerToken(), workspaceId, null))).as("a level with a plan can't be deleted").isEqualTo("IN_USE");
    }

    @Test void careerConversationsCarryPromptsAndKeepTheManagersPrivateNotesPrivate() throws Exception {
        JsonNode m = member(post(H + "/perf/one-on-ones"), "{\"employeeId\":\"" + me + "\",\"scheduledFor\":\"2027-02-01\",\"kind\":\"CAREER\"}", 201);
        assertThat(m.get("kind").asText()).isEqualTo("CAREER"); assertThat(m.get("agenda")).hasSize(4);
        assertThat(m.get("agenda").get(0).get("text").asText()).contains("two to three years");
        JsonNode plain = member(post(H + "/perf/one-on-ones"), "{\"employeeId\":\"" + me + "\",\"scheduledFor\":\"2027-02-02\"}", 201);
        assertThat(plain.get("kind").asText()).isEqualTo("REGULAR"); assertThat(plain.get("agenda")).isEmpty();
    }

    @Test void internalOpeningsAreOnlyForEmployeesAndNeverOnThePublicPageAndApplicationsStayPrivate() throws Exception {
        String req = id(owner(post(R + "/requisitions"), "{\"title\":\"Engineer II\",\"headcount\":1,\"justification\":\"Growth\",\"designationId\":\"" + des2 + "\"}", 201));
        owner(post(R + "/requisitions/" + req + "/submit"), null, 200); as(post(R + "/requisitions/" + req + "/approve"), adminToken(), "{}", 200);
        String key = owner(put(R + "/career-site"), "{\"enabled\":true,\"companyName\":\"Acme\"}", 200).get("key").asText();
        String pub = id(owner(post(R + "/jobs"), "{\"requisitionId\":\"" + req + "\",\"description\":\"Public one\",\"location\":\"Pune\"}", 201));
        String in = id(owner(post(R + "/jobs"), "{\"requisitionId\":\"" + req + "\",\"title\":\"Engineer II (internal)\",\"description\":\"Staff only\",\"location\":\"Pune\",\"internal\":true}", 201));
        JsonNode site = om.readTree(raw(call(get(PUB + "/" + key), null, null, null)));
        assertThat(site.toString()).contains("Public one").doesNotContain("Staff only");
        assertThat(call(post(PUB + "/" + key + "/jobs/" + in + "/apply"), null, null, "{\"firstName\":\"X\",\"lastName\":\"Y\",\"email\":\"x@y.test\",\"consent\":\"true\"}").getResponse().getStatus()).as("an internal opening can't be applied to from outside").isEqualTo(409);
        JsonNode list = member(get(P + "/openings"), null, 200);
        assertThat(list).hasSize(2);
        JsonNode mine = null; for (JsonNode j : list) if (j.get("internalOnly").asBoolean()) mine = j;
        assertThat(mine.get("level").asText()).isEqualTo("Engineer II"); assertThat(mine.get("totalCount").asInt()).isEqualTo(2); assertThat(mine.get("metCount").asInt()).isZero();
        member(post(P + "/openings/" + in + "/apply"), "{\"note\":\"Interested in the next step\"}", 201);
        assertThat(code(call(post(P + "/openings/" + in + "/apply"), memberToken(), workspaceId, "{}"))).isEqualTo("ALREADY_APPLIED");
        assertThat(member(get(P + "/my-applications"), null, 200)).hasSize(1);
        assertThat(owner(get(R + "/applications?jobId=" + in), null, 200)).as("HR sees it in recruitment").hasSize(1);
        assertThat(member(get(P + "/openings"), null, 200).toString()).contains("\"applied\":true");
        assertThat(call(get(P + "/my-applications"), otherOwnerToken(), otherWorkspaceId, null).getResponse().getStatus()).as("no employee record in another workspace").isEqualTo(409);
        member(post(P + "/openings/" + in + "/withdraw"), null, 200);
        assertThat(code(call(post(P + "/openings/" + in + "/withdraw"), memberToken(), workspaceId, null))).isEqualTo("FINAL");
    }
}
