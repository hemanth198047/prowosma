package com.prowosma.backend.forms;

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

/** FRM-010: building and validating forms, logic, calculations, quiz scores, response limits, approval, routing, public access by key, export and tenant isolation. */
class FormsApiTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;
    static final String F = "/api/forms";

    @BeforeEach void clean() throws Exception {
        for (var name : mongoTemplate.getDb().listCollectionNames()) if (name.startsWith("form")) mongoTemplate.remove(new Query(), name);
    }
    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(raw(r)); }
    int st(MvcResult r) { return r.getResponse().getStatus(); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception {
        MvcResult r = call(b, ownerToken(), workspaceId, body);
        assertThat(st(r)).as(raw(r)).isEqualTo(expect);
        return raw(r).isBlank() ? null : json(r);
    }
    MvcResult pub(String key, String answers) throws Exception {
        return mvc.perform(post("/api/public/forms/" + key + "/submit").contentType(MediaType.APPLICATION_JSON).content("{\"answers\":" + answers + "}")).andReturn();
    }
    String code(MvcResult r) throws Exception { return json(r).path("code").asText(); }
    String make(String extra, String pages) throws Exception {
        return owner(post(F), "{\"title\":\"Test\",\"visibility\":\"PUBLIC\"" + (extra.isEmpty() ? "" : "," + extra) + ",\"pages\":" + pages + "}", 201).get("id").asText();
    }
    String publish(String id) throws Exception { return owner(post(F + "/" + id + "/publish"), null, 200).get("key").asText(); }

    @Test void theResponseExportStreamsPastOnePageAndPastTheOldFiveThousandCap() throws Exception {
        String id = make("", "[{\"fields\":[{\"id\":\"q1\",\"type\":\"TEXT\",\"label\":\"Name\"}]}]");
        java.util.List<org.bson.Document> docs = new java.util.ArrayList<>();
        java.util.Date base = new java.util.Date(System.currentTimeMillis() - 100000000L);
        for (int i = 0; i < 5230; i++) docs.add(new org.bson.Document("_id", "r" + i).append("organizationId", workspaceId).append("formId", id).append("respondent", "p" + i)
                .append("status", "NEW").append("createdAt", new java.util.Date(base.getTime() + i)).append("answers", new org.bson.Document("q1", "answer-" + i)));
        mongoTemplate.getCollection("frm_responses").insertMany(docs);
        String csv = raw(call(get(F + "/" + id + "/export.csv"), ownerToken(), workspaceId, null));
        assertThat(csv.lines().filter(l -> l.contains("answer-")).count()).isEqualTo(5230);
        assertThat(csv.lines().filter(l -> l.contains("answer-")).distinct().count()).isEqualTo(5230);
        assertThat(csv).startsWith("submitted_at,respondent,status,assigned_to,score,\"Name\"");
    }

    @Test void definitionsAreValidatedAndOnlyDraftsChange() throws Exception {
        String bad = "[{\"title\":\"P\",\"fields\":[{\"id\":\"a\",\"type\":\"TEXT\",\"label\":\"A\"},{\"id\":\"a\",\"type\":\"TEXT\",\"label\":\"B\"}]}]";
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":" + bad + "}"))).isEqualTo("DUPLICATE_FIELD");
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":[{\"fields\":[{\"id\":\"1x\",\"type\":\"TEXT\",\"label\":\"A\"}]}]}"))).isEqualTo("INVALID_FIELD_ID");
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":[{\"fields\":[{\"id\":\"s\",\"type\":\"SELECT\",\"label\":\"A\",\"options\":[\"x\"]}]}]}"))).isEqualTo("INVALID_OPTIONS");
        assertThat(st(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"visibility\":\"PUBLIC\",\"pages\":[{\"fields\":[{\"id\":\"f\",\"type\":\"FILE\",\"label\":\"A\"}]}]}"))).as("public file questions are allowed now; the files are scanned and quarantined").isEqualTo(201);
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":[{\"fields\":[{\"id\":\"a\",\"type\":\"TEXT\",\"label\":\"A\",\"visibleIf\":{\"field\":\"zz\",\"value\":\"1\"}}]}]}"))).isEqualTo("UNKNOWN_FIELD");
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":[{\"fields\":[{\"id\":\"a\",\"type\":\"TEXT\",\"label\":\"A\"}]},{\"fields\":[{\"id\":\"b\",\"type\":\"TEXT\",\"label\":\"B\"}],\"branches\":[{\"field\":\"a\",\"value\":\"x\",\"goto\":1}]}]}"))).as("branches only jump forward").isEqualTo("INVALID_BRANCH");
        assertThat(st(call(post(F), memberToken(), workspaceId, "{\"title\":\"T\"}"))).as("managers only").isIn(403, 404);
        String id = make("", "[{\"title\":\"P\",\"fields\":[{\"id\":\"a\",\"type\":\"TEXT\",\"label\":\"A\"}]}]");
        assertThat(code(call(post(F + "/" + make("", "[{\"fields\":[]}]") + "/publish"), ownerToken(), workspaceId, null))).isEqualTo("EMPTY_FORM");
        publish(id);
        assertThat(code(call(put(F + "/" + id), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":[{\"fields\":[{\"id\":\"b\",\"type\":\"TEXT\",\"label\":\"B\"}]}]}"))).isEqualTo("LOCKED");
        assertThat(code(call(post(F + "/" + id + "/publish"), ownerToken(), workspaceId, null))).isEqualTo("ALREADY_PUBLISHED");
        owner(post(F + "/" + id + "/copy"), null, 201);
    }

    @Test void answersAreCheckedHiddenQuestionsAreIgnoredAndCalculationsAreWorkedOut() throws Exception {
        String pages = "[{\"title\":\"P\",\"fields\":["
            + "{\"id\":\"name\",\"type\":\"TEXT\",\"label\":\"Name\",\"required\":true},"
            + "{\"id\":\"mail\",\"type\":\"EMAIL\",\"label\":\"Email\"},"
            + "{\"id\":\"qty\",\"type\":\"NUMBER\",\"label\":\"Qty\",\"min\":\"1\",\"max\":\"10\"},"
            + "{\"id\":\"price\",\"type\":\"NUMBER\",\"label\":\"Price\"},"
            + "{\"id\":\"total\",\"type\":\"CALC\",\"label\":\"Total\",\"formula\":\"{qty}*{price}\"},"
            + "{\"id\":\"gift\",\"type\":\"YESNO\",\"label\":\"Gift?\"},"
            + "{\"id\":\"note\",\"type\":\"TEXT\",\"label\":\"Gift note\",\"required\":true,\"visibleIf\":{\"field\":\"gift\",\"value\":\"YES\"}}]}]";
        String key = publish(make("", pages));
        assertThat(code(pub(key, "{\"mail\":\"a@b.test\"}"))).isEqualTo("REQUIRED");
        assertThat(code(pub(key, "{\"name\":\"Ann\",\"mail\":\"nope\"}"))).isEqualTo("BAD_EMAIL");
        assertThat(code(pub(key, "{\"name\":\"Ann\",\"qty\":\"0\"}"))).isEqualTo("TOO_LOW");
        assertThat(code(pub(key, "{\"name\":\"Ann\",\"qty\":\"11\"}"))).isEqualTo("TOO_HIGH");
        assertThat(code(pub(key, "{\"name\":\"Ann\",\"qty\":\"abc\"}"))).isEqualTo("BAD_NUMBER");
        assertThat(code(pub(key, "{\"name\":\"Ann\",\"gift\":\"YES\"}"))).as("the note is required once it is shown").isEqualTo("REQUIRED");
        MvcResult ok = pub(key, "{\"name\":\"Ann\",\"qty\":\"3\",\"price\":\"19.50\",\"gift\":\"NO\",\"note\":\"ignored because hidden\"}");
        assertThat(st(ok)).as(raw(ok)).isEqualTo(200);
        String id = owner(get(F), null, 200).get(0).get("id").asText();
        JsonNode resp = owner(get(F + "/" + id + "/responses"), null, 200).get(0);
        assertThat(new java.math.BigDecimal(resp.get("answers").get("total").asText())).as("3 x 19.50").isEqualByComparingTo("58.5");
        assertThat(resp.get("answers").has("note")).as("a hidden question's answer is dropped").isFalse();
        assertThat(mvc.perform(post("/api/public/forms/" + key + "/submit").contentType(MediaType.APPLICATION_JSON).content("{\"website\":\"http://spam\",\"answers\":{\"name\":\"Bot\"}}")).andReturn().getResponse().getStatus()).as("honeypot answers OK but stores nothing").isEqualTo(200);
        assertThat(owner(get(F + "/" + id + "/responses"), null, 200)).hasSize(1);
        assertThat(st(mvc.perform(get("/api/public/forms/nonexistentkeynonexistentkey")).andReturn())).isEqualTo(404);
    }

    @Test void quizScoresResponseLimitsClosingAndApprovalRoutingAndExportWork() throws Exception {
        String quiz = "[{\"fields\":[{\"id\":\"q1\",\"type\":\"SELECT\",\"label\":\"2+2\",\"options\":[\"3\",\"4\"],\"score\":{\"correct\":[\"4\"],\"points\":\"2\"}},{\"id\":\"q2\",\"type\":\"SELECT\",\"label\":\"Capital\",\"options\":[\"Paris\",\"Rome\"],\"score\":{\"correct\":[\"Paris\"],\"points\":\"3\"}}]}]";
        String qid = make("\"quiz\":true,\"responseLimit\":2", quiz);
        String key = publish(qid);
        JsonNode r1 = json(pub(key, "{\"q1\":\"4\",\"q2\":\"Rome\"}"));
        assertThat(r1.get("score").decimalValue()).isEqualByComparingTo("2"); assertThat(r1.get("maxScore").decimalValue()).isEqualByComparingTo("5");
        assertThat(json(pub(key, "{\"q1\":\"4\",\"q2\":\"Paris\"}")).get("score").decimalValue()).isEqualByComparingTo("5");
        assertThat(code(pub(key, "{\"q1\":\"4\",\"q2\":\"Paris\"}"))).as("the limit holds").isEqualTo("FORM_FULL");
        assertThat(owner(get(F + "/" + qid + "/analytics"), null, 200).get("averageScore").decimalValue()).isEqualByComparingTo("3.5");
        owner(post(F + "/" + qid + "/close"), null, 200);
        assertThat(st(pub(key, "{\"q1\":\"4\"}"))).as("a closed form takes nothing").isGreaterThanOrEqualTo(400);
        String csv = raw(call(get(F + "/" + qid + "/export.csv"), ownerToken(), workspaceId, null));
        assertThat(csv).startsWith("submitted_at,respondent,status,assigned_to,score,\"2+2\",\"Capital\"");
        assertThat(csv.split("\n")).hasSize(3);
        // approval and routing
        String pages = "[{\"fields\":[{\"id\":\"dept\",\"type\":\"SELECT\",\"label\":\"Dept\",\"options\":[\"Sales\",\"Support\"]}]}]";
        String aid = make("\"needsApproval\":true,\"routing\":[{\"field\":\"dept\",\"op\":\"EQ\",\"value\":\"Sales\",\"assignTo\":\"Sales.Lead@Corp.test\"}]", pages);
        String akey = publish(aid);
        pub(akey, "{\"dept\":\"Sales\"}");
        JsonNode resp = owner(get(F + "/" + aid + "/responses"), null, 200).get(0);
        assertThat(resp.get("status").asText()).isEqualTo("PENDING"); assertThat(resp.get("assignedTo").asText()).isEqualTo("sales.lead@corp.test");
        String rid = resp.get("id").asText();
        assertThat(code(call(post(F + "/responses/" + rid + "/convert/TASK"), ownerToken(), workspaceId, null))).as("approve first").isEqualTo("NOT_APPROVED");
        assertThat(code(call(post(F + "/responses/" + rid + "/reject"), ownerToken(), workspaceId, "{\"note\":\"no\"}"))).isEqualTo("REASON_REQUIRED");
        owner(post(F + "/responses/" + rid + "/approve"), null, 200);
        assertThat(code(call(post(F + "/responses/" + rid + "/approve"), ownerToken(), workspaceId, null))).isEqualTo("NOT_PENDING");
        assertThat(code(call(post(F + "/responses/" + rid + "/convert/WIDGET"), ownerToken(), workspaceId, null))).isEqualTo("UNKNOWN_TARGET");
        // tenant isolation
        assertThat(st(call(get(F + "/" + aid + "/responses"), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(json(call(get(F), otherOwnerToken(), otherWorkspaceId, null))).isEmpty();
    }

    String patternField(String pattern, String extra) { return "[{\"title\":\"P\",\"fields\":[{\"id\":\"code\",\"type\":\"TEXT\",\"label\":\"Code\",\"pattern\":\"" + pattern + "\"" + extra + "}]}]"; }

    @Test void aFieldCanHaveACustomPattern_thatIsCheckedOnSave_andEnforcedOnSubmit() throws Exception {
        String id = make("", patternField("[A-Z]{2}-\\\\d{4}", ",\"patternHint\":\"Two capital letters, a dash and four digits, like AB-1234\""));
        String key = publish(id);
        assertThat(st(pub(key, "{\"code\":\"AB-1234\"}"))).isEqualTo(200);
        MvcResult bad = pub(key, "{\"code\":\"ab-12\"}");
        assertThat(st(bad)).isEqualTo(400);
        assertThat(code(bad)).isEqualTo("BAD_FORMAT");
        assertThat(raw(bad)).contains("like AB-1234");
        assertThat(st(pub(key, "{\"code\":\"XAB-1234\"}"))).as("the whole answer must match, not part of it").isEqualTo(400);
    }

    @Test void badOrSlowPatternsAreRefusedWhenTheFormIsSaved() throws Exception {
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":" + patternField("[a-", "") + "}"))).isEqualTo("INVALID_PATTERN");
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":" + patternField("x".repeat(101), "") + "}"))).isEqualTo("INVALID_PATTERN");
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":" + patternField("(.*a){12}", "") + "}"))).as("catastrophic backtracking").isEqualTo("PATTERN_TOO_SLOW");
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":" + patternField("[A-Z]+", ",\"preset\":\"PHONE\"") + "}"))).as("a format and a pattern together").isEqualTo("INVALID_PATTERN");
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":[{\"fields\":[{\"id\":\"n\",\"type\":\"NUMBER\",\"label\":\"N\",\"pattern\":\"\\\\d+\"}]}]}"))).as("text fields only").isEqualTo("INVALID_PATTERN");
    }
}
