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

import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** HR-020: employee surveys (anonymity, one answer each, results) and reward points (earning, caps, spending, refunds). */
class HrSurveyRewardsApiTest extends TwoWorkspaceTestBase {
    static final String BASE = "/api/hr";
    static final String[] COLLECTIONS = {"hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles", "hr_surveys", "hr_survey_responses", "hr_survey_done", "hr_reward_items", "hr_reward_ledger", "hr_reward_balances", "hr_reward_redemptions", "hr_reward_settings", "hr_recognitions", "hr_leave_types", "hr_leave_requests", "hr_leave_balances", "hr_helpdesk", "hr_checklists", "hr_checklist_tasks", "workspace_configs"};
    @Autowired ObjectMapper om;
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
    JsonNode member(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = asMember(b, body);
        assertThat(status(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    MvcResult asReport(MockHttpServletRequestBuilder b, String body) throws Exception { return call(b, tokenFor("report@corp.test"), workspaceId, body); }
    String tokenFor(String email) { return jwtUtil.generateToken(email); }
    String hire(String first, String email, String extra) throws Exception {
        return owner(post(BASE + "/employees"), "{\"firstName\":\"" + first + "\",\"lastName\":\"T\",\"workEmail\":\"" + email + "\",\"joinDate\":\"2026-01-05\"" + (extra == null ? "" : "," + extra) + "}", 201).get("id").asText();
    }

    @BeforeEach
    void reset() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        me = hire("Me", memberEmail, null);
    }

    static final String QS = "[{\"text\":\"I would recommend working here\",\"type\":\"NPS\"},{\"text\":\"My workload is manageable\",\"type\":\"RATING\"},{\"text\":\"Do you feel heard?\",\"type\":\"YESNO\"},{\"text\":\"Best perk\",\"type\":\"CHOICE\",\"options\":[\"Remote\",\"Meals\"]},{\"text\":\"Anything else?\",\"type\":\"TEXT\",\"required\":false}]";

    String survey(String extra, boolean publish) throws Exception {
        String id = owner(post(BASE + "/surveys"), "{\"title\":\"Pulse\",\"questions\":" + QS + (extra == null ? "" : "," + extra) + "}", 201).get("id").asText();
        if (publish) owner(post(BASE + "/surveys/" + id + "/publish"), "{}", 200);
        return id;
    }
    String answers(String nps, String rating, String yn, String choice, String text) {
        return "{\"answers\":{\"q1\":" + nps + ",\"q2\":" + rating + ",\"q3\":\"" + yn + "\",\"q4\":\"" + choice + "\"" + (text == null ? "" : ",\"q5\":\"" + text + "\"") + "}}";
    }

    @Test void onlyHrAuthorsAndTheQuestionsAreValidated() throws Exception {
        assertThat(status(asMember(post(BASE + "/surveys"), "{\"title\":\"x\",\"questions\":" + QS + "}"))).isEqualTo(403);
        for (String bad : new String[]{"{\"title\":\"\",\"questions\":" + QS + "}", "{\"title\":\"t\"}", "{\"title\":\"t\",\"questions\":[]}",
                "{\"title\":\"t\",\"questions\":[{\"text\":\"q\",\"type\":\"ESSAY\"}]}", "{\"title\":\"t\",\"questions\":[{\"text\":\"q\",\"type\":\"CHOICE\",\"options\":[\"only\"]}]}",
                "{\"title\":\"t\",\"questions\":[{\"text\":\"q\",\"type\":\"CHOICE\",\"options\":[\"a\",\"a\"]}]}", "{\"title\":\"t\",\"questions\":[{\"text\":\"q\",\"type\":\"TEXT\"}],\"opensOn\":\"2026-06-02\",\"closesOn\":\"2026-06-01\"}",
                "{\"title\":\"t\",\"questions\":[{\"text\":\"q\",\"type\":\"TEXT\"}],\"audience\":\"DEPARTMENT\"}"})
            assertThat(status(call(post(BASE + "/surveys"), ownerToken(), workspaceId, bad))).as(bad).isEqualTo(400);
    }

    @Test void aPublishedSurveyCannotBeEditedAndOnlyDraftsPublish() throws Exception {
        String id = survey(null, true);
        assertThat(status(call(put(BASE + "/surveys/" + id), ownerToken(), workspaceId, "{\"title\":\"New\"}"))).isEqualTo(409);
        assertThat(status(call(post(BASE + "/surveys/" + id + "/publish"), ownerToken(), workspaceId, "{}"))).isEqualTo(409);
        assertThat(owner(post(BASE + "/surveys/" + id + "/close"), "{}", 200).get("status").asText()).isEqualTo("CLOSED");
        assertThat(status(call(post(BASE + "/surveys/" + id + "/close"), ownerToken(), workspaceId, "{}"))).isEqualTo(409);
        String draft = survey(null, false);
        assertThat(owner(put(BASE + "/surveys/" + draft), "{\"title\":\"Renamed\"}", 200).get("title").asText()).isEqualTo("Renamed");
    }

    @Test void employeesSeeOnlyOpenSurveysAimedAtThemAndAnswerOnce() throws Exception {
        survey(null, false);                                        // draft: not shown
        String open = survey(null, true);
        String ops = owner(post(BASE + "/departments"), "{\"name\":\"Ops\"}", 201).get("id").asText();
        survey("\"audience\":\"DEPARTMENT\",\"departmentId\":\"" + ops + "\"", true);   // not my department
        JsonNode mine = member(get(BASE + "/surveys"), null, 200);
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).get("id").asText()).isEqualTo(open);
        assertThat(mine.get(0).get("answered").asBoolean()).isFalse();
        member(post(BASE + "/surveys/" + open + "/respond"), answers("9", "4", "YES", "Remote", "Good"), 201);
        assertThat(status(asMember(post(BASE + "/surveys/" + open + "/respond"), answers("9", "4", "YES", "Remote", null)))).isEqualTo(409);
        assertThat(member(get(BASE + "/surveys"), null, 200).get(0).get("answered").asBoolean()).isTrue();
        assertThat(owner(get(BASE + "/surveys"), null, 200)).hasSize(3);
    }

    @Test void answersAreChecked() throws Exception {
        String id = survey(null, true);
        for (String bad : new String[]{answers("11", "4", "YES", "Remote", null), answers("9", "6", "YES", "Remote", null), answers("9", "0", "YES", "Remote", null), answers("9", "4", "MAYBE", "Remote", null),
                answers("9", "4", "YES", "Beach", null), "{\"answers\":{\"q1\":9}}", "{\"answers\":{\"q9\":1}}", "{}", answers("9", "4", "YES", "Remote", "x".repeat(1001)), "{\"answers\":{\"q1\":\"abc\",\"q2\":4,\"q3\":\"YES\",\"q4\":\"Remote\"}}"})
            assertThat(status(asMember(post(BASE + "/surveys/" + id + "/respond"), bad))).as(bad.substring(0, Math.min(60, bad.length()))).isEqualTo(400);
        // none of those used up my one answer
        member(post(BASE + "/surveys/" + id + "/respond"), answers("0", "1", "NO", "Meals", null), 201);
    }

    @Test void closedAndNotYetOpenSurveysTakeNoAnswers() throws Exception {
        String id = survey(null, true);
        owner(post(BASE + "/surveys/" + id + "/close"), "{}", 200);
        assertThat(status(asMember(post(BASE + "/surveys/" + id + "/respond"), answers("9", "4", "YES", "Remote", null)))).isEqualTo(409);
        String later = survey("\"opensOn\":\"" + java.time.LocalDate.now().plusDays(5) + "\"", true);
        assertThat(status(asMember(post(BASE + "/surveys/" + later + "/respond"), answers("9", "4", "YES", "Remote", null)))).isEqualTo(409);
        assertThat(member(get(BASE + "/surveys"), null, 200)).isEmpty();
        // a survey whose closing date has passed reads as closed
        String ended = survey(null, true);
        mongoTemplate.updateFirst(new Query(org.springframework.data.mongodb.core.query.Criteria.where("_id").is(ended)), new org.springframework.data.mongodb.core.query.Update().set("closesOn", java.time.LocalDate.now().minusDays(1).toString()), "hr_surveys");
        assertThat(status(asMember(post(BASE + "/surveys/" + ended + "/respond"), answers("9", "4", "YES", "Remote", null)))).isEqualTo(409);
    }

    void addResponse(String surveyId, int nps, int rating, String yn, String choice, String text) {
        com.prowosma.backend.hr.model.HrSurveyResponse r = new com.prowosma.backend.hr.model.HrSurveyResponse();
        r.setOrganizationId(workspaceId); r.setSurveyId(surveyId); r.setSubmittedOn("2026-12-01");
        Map<String, Object> a = new LinkedHashMap<>(); a.put("q1", nps); a.put("q2", rating); a.put("q3", yn); a.put("q4", choice); if (text != null) a.put("q5", text);
        r.setAnswers(a); mongoTemplate.save(r);
    }

    @Test void anonymousAnswersCarryNoNameAndResultsStayHiddenUntilFivePeopleAnswered() throws Exception {
        String id = survey(null, true);
        member(post(BASE + "/surveys/" + id + "/respond"), answers("10", "5", "YES", "Remote", "Zeta"), 201);
        com.prowosma.backend.hr.model.HrSurveyResponse stored = mongoTemplate.findAll(com.prowosma.backend.hr.model.HrSurveyResponse.class).get(0);
        assertThat(stored.getEmployeeId()).isNull();
        assertThat(stored.getSubmittedOn()).hasSize(10);
        assertThat(mongoTemplate.getCollection("hr_survey_responses").find().first().toJson()).doesNotContain(me);
        JsonNode hidden = owner(get(BASE + "/surveys/" + id + "/results"), null, 200);
        assertThat(hidden.get("hidden").asBoolean()).isTrue();
        assertThat(hidden.has("questions")).isFalse();
        assertThat(hidden.get("responses").asInt()).isEqualTo(1);
        for (int i = 0; i < 3; i++) addResponse(id, 3, 1, "NO", "Meals", "Alpha");
        assertThat(owner(get(BASE + "/surveys/" + id + "/results"), null, 200).get("hidden").asBoolean()).as("four is still too few").isTrue();
        addResponse(id, 9, 3, "YES", "Meals", null);

        JsonNode r = owner(get(BASE + "/surveys/" + id + "/results"), null, 200);
        assertThat(r.get("hidden").asBoolean()).isFalse();
        assertThat(r.get("responses").asInt()).isEqualTo(5);
        assertThat(r.get("eligible").asInt()).isEqualTo(1);
        JsonNode q = r.get("questions");
        assertThat(q.get(0).get("promoters").asInt()).isEqualTo(2);       // 10 and 9
        assertThat(q.get(0).get("detractors").asInt()).isEqualTo(3);      // three 3s
        assertThat(q.get(0).get("score").asDouble()).isEqualTo(-20.0);    // (2 - 3) / 5
        assertThat(q.get(1).get("average").asDouble()).isEqualTo(2.2);    // (5+1+1+1+3)/5 = 2.2
        assertThat(q.get(1).get("distribution").get("1").asInt()).isEqualTo(3);
        assertThat(q.get(2).get("counts").get("YES").asInt()).isEqualTo(2);
        assertThat(q.get(3).get("counts").get("Meals").asInt()).isEqualTo(4);
        assertThat(q.get(4).get("comments").toString()).isEqualTo("[\"Alpha\",\"Alpha\",\"Alpha\",\"Zeta\"]");   // alphabetical, so arrival order says nothing
        assertThat(status(asMember(get(BASE + "/surveys/" + id + "/results"), null))).isEqualTo(403);
    }

    @Test void aNamedSurveyKeepsWhoAnswered() throws Exception {
        String id = survey("\"anonymous\":false", true);
        member(post(BASE + "/surveys/" + id + "/respond"), answers("8", "4", "YES", "Remote", null), 201);
        assertThat(mongoTemplate.findAll(com.prowosma.backend.hr.model.HrSurveyResponse.class).get(0).getEmployeeId()).isEqualTo(me);
        assertThat(owner(get(BASE + "/surveys/" + id + "/results"), null, 200).get("hidden").asBoolean()).isFalse();
        assertThat(owner(get(BASE + "/surveys/" + id + "/results"), null, 200).get("responseRatePercent").asDouble()).isEqualTo(100.0);
    }

    @Test void otherWorkspacesCannotSeeOrAnswer() throws Exception {
        String id = survey(null, true);
        assertThat(status(call(get(BASE + "/surveys/" + id + "/results"), otherOwnerToken(), otherWorkspaceId, null))).isGreaterThanOrEqualTo(400);
        assertThat(status(call(post(BASE + "/surveys/" + id + "/respond"), otherOwnerToken(), otherWorkspaceId, answers("9", "4", "YES", "Remote", null)))).isGreaterThanOrEqualTo(400);
        assertThat(status(call(post(BASE + "/surveys/" + id + "/close"), otherOwnerToken(), otherWorkspaceId, "{}"))).isGreaterThanOrEqualTo(400);
        assertThat(call(get(BASE + "/surveys"), otherOwnerToken(), otherWorkspaceId, null).getResponse().getContentAsString()).doesNotContain("Pulse");
    }

    // ------------------------------------------------------------------ rewards

    String item(String body) throws Exception { return owner(post(BASE + "/rewards/items"), body, 201).get("id").asText(); }
    void grant(String emp, int pts) throws Exception { owner(post(BASE + "/rewards/grant"), "{\"employeeId\":\"" + emp + "\",\"points\":" + pts + ",\"reason\":\"Great launch\"}", 200); }
    long myBalance() throws Exception { return member(get(BASE + "/rewards/me"), null, 200).get("balance").asLong(); }

    @Test void onlyHrManagesTheCatalogueAndGrants() throws Exception {
        assertThat(status(asMember(post(BASE + "/rewards/items"), "{\"name\":\"Mug\",\"pointsCost\":10}"))).isEqualTo(403);
        assertThat(status(asMember(post(BASE + "/rewards/grant"), "{\"employeeId\":\"" + me + "\",\"points\":10,\"reason\":\"x\"}"))).isEqualTo(403);
        assertThat(status(asMember(put(BASE + "/rewards/settings"), "{\"pointsPerRecognition\":5}"))).isEqualTo(403);
        for (String bad : new String[]{"{\"name\":\"\",\"pointsCost\":10}", "{\"name\":\"x\",\"pointsCost\":0}", "{\"name\":\"x\",\"pointsCost\":1.5}", "{\"name\":\"x\",\"pointsCost\":10,\"stock\":-1}"})
            assertThat(status(call(post(BASE + "/rewards/items"), ownerToken(), workspaceId, bad))).as(bad).isEqualTo(400);
        for (String bad : new String[]{"{\"employeeId\":\"" + me + "\",\"points\":0,\"reason\":\"x\"}", "{\"employeeId\":\"" + me + "\",\"points\":10001,\"reason\":\"x\"}", "{\"employeeId\":\"" + me + "\",\"points\":5}", "{\"employeeId\":\"nobody\",\"points\":5,\"reason\":\"x\"}"})
            assertThat(status(call(post(BASE + "/rewards/grant"), ownerToken(), workspaceId, bad))).as(bad).isGreaterThanOrEqualTo(400);
        item("{\"name\":\"Mug\",\"pointsCost\":10,\"active\":false}");
        assertThat(member(get(BASE + "/rewards/items"), null, 200)).as("inactive items are hidden from employees").isEmpty();
        assertThat(owner(get(BASE + "/rewards/items"), null, 200)).hasSize(1);
    }

    @Test void spendingNeedsPointsAndStockAndRejectionGivesBoth() throws Exception {
        String mug = item("{\"name\":\"Mug\",\"pointsCost\":40,\"stock\":1}");
        assertThat(status(asMember(post(BASE + "/rewards/items/" + mug + "/redeem"), "{}"))).as("no points yet").isEqualTo(409);
        grant(me, 100);
        assertThat(myBalance()).isEqualTo(100);
        JsonNode red = member(post(BASE + "/rewards/items/" + mug + "/redeem"), "{}", 201);
        assertThat(myBalance()).isEqualTo(60);
        assertThat(red.get("status").asText()).isEqualTo("PENDING");
        assertThat(status(asMember(post(BASE + "/rewards/items/" + mug + "/redeem"), "{}"))).as("out of stock").isEqualTo(409);
        assertThat(myBalance()).as("a refused redemption takes nothing").isEqualTo(60);
        // HR rejects: points and stock come back
        String id = red.get("id").asText();
        assertThat(status(call(post(BASE + "/rewards/redemptions/" + id + "/reject"), ownerToken(), workspaceId, "{}"))).as("reason needed").isEqualTo(400);
        owner(post(BASE + "/rewards/redemptions/" + id + "/reject"), "{\"note\":\"Discontinued\"}", 200);
        assertThat(myBalance()).isEqualTo(100);
        assertThat(owner(get(BASE + "/rewards/items"), null, 200).get(0).get("stock").asInt()).isEqualTo(1);
        assertThat(status(call(post(BASE + "/rewards/redemptions/" + id + "/fulfil"), ownerToken(), workspaceId, "{}"))).as("decided once").isEqualTo(409);
        assertThat(status(call(post(BASE + "/rewards/redemptions/" + id + "/reject"), ownerToken(), workspaceId, "{\"note\":\"again\"}"))).as("no second refund").isEqualTo(409);
        assertThat(myBalance()).isEqualTo(100);
        // a fulfilled one stays spent
        String again = member(post(BASE + "/rewards/items/" + mug + "/redeem"), "{}", 201).get("id").asText();
        assertThat(owner(post(BASE + "/rewards/redemptions/" + again + "/fulfil"), "{}", 200).get("status").asText()).isEqualTo("FULFILLED");
        assertThat(myBalance()).isEqualTo(60);
        JsonNode ledger = member(get(BASE + "/rewards/me"), null, 200).get("ledger");
        long sum = 0; for (JsonNode e : ledger) sum += e.get("points").asLong();
        assertThat(sum).as("the ledger adds up to the balance").isEqualTo(60);
        assertThat(member(get(BASE + "/rewards/redemptions"), null, 200)).hasSize(2);
        assertThat(status(asMember(get(BASE + "/rewards/redemptions?scope=all"), null))).isEqualTo(403);
    }

    @Test void twoSpendsAtOnceCannotOverdrawThePoints() throws Exception {
        String a = item("{\"name\":\"A\",\"pointsCost\":60}"), b = item("{\"name\":\"B\",\"pointsCost\":60}");
        grant(me, 100);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> r = new ArrayList<>();
            for (String item : new String[]{a, b}) r.add(pool.submit(() -> status(asMember(post(BASE + "/rewards/items/" + item + "/redeem"), "{}"))));
            int ok = 0; for (Future<Integer> f : r) if (f.get() == 201) ok++;
            assertThat(ok).isEqualTo(1);
        } finally { pool.shutdown(); }
        assertThat(myBalance()).isEqualTo(40);
    }

    @Test void recognitionEarnsPointsUpToAMonthlyCapAndOnlyWhenHrTurnsItOn() throws Exception {
        owner(post(BASE + "/employees"), "{\"firstName\":\"Olive\",\"lastName\":\"O\",\"workEmail\":\"" + ownerEmail + "\",\"joinDate\":\"2026-01-05\"}", 201);
        String thanks = "{\"toId\":\"" + me + "\",\"badge\":\"THANKS\",\"message\":\"Thanks for the help\"}";
        owner(post(BASE + "/recognitions"), thanks, 201);
        assertThat(myBalance()).as("off until HR sets points").isZero();
        assertThat(owner(put(BASE + "/rewards/settings"), "{\"pointsPerRecognition\":30,\"monthlyRecognitionCap\":70}", 200).get("monthlyRecognitionCap").asInt()).isEqualTo(70);
        owner(post(BASE + "/recognitions"), thanks, 201);
        owner(post(BASE + "/recognitions"), thanks, 201);
        owner(post(BASE + "/recognitions"), thanks, 201);
        assertThat(myBalance()).as("30 + 30 + 10 (capped at 70), then nothing more").isEqualTo(70);
        assertThat(status(call(put(BASE + "/rewards/settings"), ownerToken(), workspaceId, "{\"pointsPerRecognition\":-1}"))).isEqualTo(400);
        // an HR grant isn't limited by the recognition cap
        grant(me, 500);
        assertThat(myBalance()).isEqualTo(570);
    }

    @Test void nobodyGrantsOrDecidesForThemselves() throws Exception {
        owner(post(BASE + "/employees"), "{\"firstName\":\"Olive\",\"lastName\":\"O\",\"workEmail\":\"" + ownerEmail + "\",\"joinDate\":\"2026-01-05\"}", 201);
        String ownerEmp = owner(get(BASE + "/self/home"), null, 200).get("employeeId").asText();
        assertThat(status(call(post(BASE + "/rewards/grant"), ownerToken(), workspaceId, "{\"employeeId\":\"" + ownerEmp + "\",\"points\":50,\"reason\":\"me\"}"))).isEqualTo(403);
        mongoTemplate.save(new org.bson.Document("_id", workspaceId + ":" + ownerEmp).append("organizationId", workspaceId).append("employeeId", ownerEmp).append("points", 100L), "hr_reward_balances");
        String mug = item("{\"name\":\"Mug\",\"pointsCost\":10}");
        String id = owner(post(BASE + "/rewards/items/" + mug + "/redeem"), "{}", 201).get("id").asText();
        assertThat(status(call(post(BASE + "/rewards/redemptions/" + id + "/fulfil"), ownerToken(), workspaceId, "{}"))).isEqualTo(403);
        assertThat(owner(get(BASE + "/rewards/redemptions?scope=all"), null, 200)).hasSize(1);
    }

    @Test void otherWorkspacesHaveTheirOwnCatalogueAndPoints() throws Exception {
        String mug = item("{\"name\":\"Mug\",\"pointsCost\":10}");
        grant(me, 50);
        assertThat(status(call(post(BASE + "/rewards/items/" + mug + "/redeem"), otherOwnerToken(), otherWorkspaceId, "{}"))).isGreaterThanOrEqualTo(400);
        assertThat(call(get(BASE + "/rewards/items"), otherOwnerToken(), otherWorkspaceId, null).getResponse().getContentAsString()).doesNotContain("Mug");
        assertThat(status(call(put(BASE + "/rewards/items/" + mug), otherOwnerToken(), otherWorkspaceId, "{\"name\":\"Hacked\"}"))).isGreaterThanOrEqualTo(400);
    }
}
