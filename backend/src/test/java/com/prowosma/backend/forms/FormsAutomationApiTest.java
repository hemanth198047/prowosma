package com.prowosma.backend.forms;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.service.EmailService;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** FRM-010: automatic conversion with triage for public submissions, consent, abuse limits, public file upload with scan states, receipt e-mail. */
@TestPropertySource(properties = {"app.forms.min-fill-ms=0", "app.forms.rate.per-ip-10min=12"})
class FormsAutomationApiTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;
    @MockitoBean EmailService email;
    @MockitoBean FormScanner scanner;
    static final String F = "/api/forms";

    @BeforeEach void clean() {
        for (String c : new String[]{"frm_forms", "frm_responses", "frm_drafts", "frm_uploads", "frm_rate", "frm_challenges", "frm_receipts", "ops_audit"}) mongoTemplate.remove(new Query(), c);
        when(scanner.scan(any())).thenReturn(FormScanner.Verdict.CLEAN);
        when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(true);
    }
    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode json(MvcResult r) throws Exception { return om.readTree(raw(r)); }
    int st(MvcResult r) { return r.getResponse().getStatus(); }
    String code(MvcResult r) throws Exception { return json(r).path("code").asText(); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int expect) throws Exception { MvcResult r = call(b, ownerToken(), workspaceId, body); assertThat(st(r)).as(raw(r)).isEqualTo(expect); return raw(r).isBlank() ? null : json(r); }
    MvcResult pub(String key, String answers, String extra) throws Exception {
        return mvc.perform(post("/api/public/forms/" + key + "/submit").contentType(MediaType.APPLICATION_JSON).content("{\"answers\":" + answers + (extra == null ? "" : "," + extra) + "}")).andReturn();
    }
    String make(String vis, String extra, String fields) throws Exception {
        return owner(post(F), "{\"title\":\"T\",\"visibility\":\"" + vis + "\"" + (extra.isEmpty() ? "" : "," + extra) + ",\"pages\":[{\"fields\":" + fields + "}]}", 201).get("id").asText();
    }
    String publish(String id) throws Exception { return owner(post(F + "/" + id + "/publish"), null, 200).get("key").asText(); }
    static final String CONTACT = "[{\"id\":\"name\",\"type\":\"TEXT\",\"label\":\"Name\",\"required\":true,\"mapTo\":\"NAME\"},{\"id\":\"mail\",\"type\":\"EMAIL\",\"label\":\"Email\",\"required\":true,\"mapTo\":\"EMAIL\"},{\"id\":\"msg\",\"type\":\"LONGTEXT\",\"label\":\"Message\",\"mapTo\":\"DESCRIPTION\"}]";
    static final String RULES = "\"autoConvert\":{\"enabled\":true,\"rules\":[{\"target\":\"TASK\"}]}";
    JsonNode responses(String id) throws Exception { return owner(get(F + "/" + id + "/responses"), null, 200); }

    @Test void autoConversionIsConfiguredPerFormByManagersAndChecked() throws Exception {
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":[{\"fields\":" + CONTACT + "}],\"autoConvert\":{\"enabled\":true,\"rules\":[]}}"))).isEqualTo("NO_RULES");
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":[{\"fields\":" + CONTACT + "}],\"autoConvert\":{\"enabled\":true,\"rules\":[{\"target\":\"TASK\"},{\"target\":\"TASK\"}]}}"))).isEqualTo("DUPLICATE_RULE");
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":[{\"fields\":" + CONTACT + "}],\"autoConvert\":{\"enabled\":true,\"rules\":[{\"target\":\"TASK\",\"field\":\"zz\",\"value\":\"1\"}]}}"))).isEqualTo("UNKNOWN_FIELD");
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":[{\"fields\":[{\"id\":\"a\",\"type\":\"TEXT\",\"label\":\"A\"}]}],\"autoConvert\":{\"enabled\":true,\"rules\":[{\"target\":\"LEAD\"}]}}"))).isEqualTo("NO_CONTACT");
        assertThat(st(call(post(F), memberToken(), workspaceId, "{\"title\":\"T\",\"autoConvert\":{\"enabled\":false}}"))).isIn(403, 404);
        String id = make("PUBLIC", RULES, CONTACT);
        assertThat(owner(get(F), null, 200).get(0).get("autoConvert").get("configuredBy").asText()).isNotBlank();
        assertThat(mongoTemplate.getCollection("ops_audit").countDocuments(new org.bson.Document("action", "AUTOCONVERT_CONFIGURED"))).isEqualTo(1);
        assertThat(id).isNotBlank();
    }

    @Test void aPublicSubmissionWaitsInTriageAndNothingIsCreatedUntilAPersonApproves_thenDuplicatesAreLinked() throws Exception {
        String id = make("PUBLIC", RULES, CONTACT); String key = publish(id);
        assertThat(st(pub(key, "{\"name\":\"Ann\",\"mail\":\"Ann@Example.test\",\"msg\":\"Hello\"}", null))).isEqualTo(200);
        JsonNode r = responses(id).get(0);
        assertThat(r.get("status").asText()).isEqualTo("TRIAGE");
        assertThat(r.has("converted")).as("nothing is created by an anonymous submission").isFalse();
        assertThat(code(call(post(F + "/responses/" + r.get("id").asText() + "/convert/TASK"), ownerToken(), workspaceId, null))).isEqualTo("NOT_APPROVED");
        assertThat(mongoTemplate.getCollection("ops_audit").countDocuments(new org.bson.Document("action", "PUBLIC_SUBMISSION"))).isEqualTo(1);
        JsonNode done = owner(post(F + "/responses/" + r.get("id").asText() + "/approve"), null, 200);
        assertThat(done.get("status").asText()).isEqualTo("APPROVED");
        assertThat(done.get("converted")).hasSize(1);
        String taskId = done.get("converted").get(0).get("id").asText();
        assertThat(done.get("converted").get(0).get("how").asText()).isEqualTo("auto");
        // the same person writes again: the task is linked, not duplicated
        pub(key, "{\"name\":\"Ann\",\"mail\":\"ann@example.test\",\"msg\":\"Again\"}", null);
        JsonNode second = null; for (JsonNode x : responses(id)) if ("TRIAGE".equals(x.get("status").asText())) second = x;
        JsonNode linked = owner(post(F + "/responses/" + second.get("id").asText() + "/approve"), null, 200);
        assertThat(linked.get("converted").get(0).get("id").asText()).isEqualTo(taskId);
        assertThat(linked.get("converted").get(0).get("duplicate").asBoolean()).isTrue();
        // rejecting from triage converts nothing
        pub(key, "{\"name\":\"Bob\",\"mail\":\"bob@example.test\"}", null);
        JsonNode third = null; for (JsonNode x : responses(id)) if ("TRIAGE".equals(x.get("status").asText())) third = x;
        owner(post(F + "/responses/" + third.get("id").asText() + "/reject"), "{\"note\":\"spam looking\"}", 200);
        assertThat(owner(get(F + "/" + id + "/responses?status=REJECTED"), null, 200).get(0).has("converted")).isFalse();
    }

    @Test void aMemberSubmissionOnAPrivateFormConvertsAtOnce_andRuleConditionsApply() throws Exception {
        String rules = "\"autoConvert\":{\"enabled\":true,\"rules\":[{\"target\":\"TASK\",\"field\":\"msg\",\"op\":\"CONTAINS\",\"value\":\"urgent\"}]}";
        String id = make("PRIVATE", rules, CONTACT); publish(id);
        assertThat(st(call(post(F + "/" + id + "/submit"), ownerToken(), workspaceId, "{\"answers\":{\"name\":\"A\",\"mail\":\"a@x.test\",\"msg\":\"just saying hi\"}}"))).isEqualTo(200);
        assertThat(st(call(post(F + "/" + id + "/submit"), ownerToken(), workspaceId, "{\"answers\":{\"name\":\"B\",\"mail\":\"b@x.test\",\"msg\":\"this is urgent\"}}"))).isEqualTo(200);
        int converted = 0; for (JsonNode x : responses(id)) if (x.has("converted")) converted++;
        assertThat(converted).as("only the matching message").isEqualTo(1);
    }

    @Test void leadsAreCreatedOnApproval_aSecondSubmissionWithTheSameEmailIsLinkedAsADuplicate() throws Exception {
        String id = make("PUBLIC", "\"autoConvert\":{\"enabled\":true,\"rules\":[{\"target\":\"LEAD\"}]}", CONTACT); String key = publish(id);
        pub(key, "{\"name\":\"Lena Lead\",\"mail\":\"lena@example.test\"}", null);
        String r1 = responses(id).get(0).get("id").asText();
        JsonNode a = owner(post(F + "/responses/" + r1 + "/approve"), null, 200);
        assertThat(a.has("autoErrors") ? a.get("autoErrors").toString() : "").isEmpty();
        assertThat(a.get("converted").get(0).get("type").asText()).isEqualTo("LEAD");
        assertThat(a.get("converted").get(0).get("id").asText()).isNotBlank();
        pub(key, "{\"name\":\"Lena Lead\",\"mail\":\"lena@example.test\"}", null);
        String r2 = null; for (JsonNode x : responses(id)) if ("TRIAGE".equals(x.get("status").asText())) r2 = x.get("id").asText();
        JsonNode b = owner(post(F + "/responses/" + r2 + "/approve"), null, 200);
        assertThat(b.get("converted").get(0).get("duplicate").asBoolean()).isTrue();
        assertThat(b.get("converted").get(0).get("id").asText()).isEqualTo(a.get("converted").get(0).get("id").asText());
    }

    @Test void consentIsRequiredAndKept_andReceiptsGoOutOnlyWhenAsked() throws Exception {
        String id = make("PUBLIC", "\"consent\":{\"required\":true,\"text\":\"I agree to be contacted.\"},\"receipt\":{\"enabled\":true,\"emailField\":\"mail\",\"subject\":\"Thanks\"}", CONTACT); String key = publish(id);
        assertThat(code(pub(key, "{\"name\":\"Ann\",\"mail\":\"ann@example.test\"}", null))).isEqualTo("CONSENT_REQUIRED");
        assertThat(mvc.perform(get("/api/public/forms/" + key)).andReturn().getResponse().getContentAsString()).contains("I agree to be contacted.");
        assertThat(st(pub(key, "{\"name\":\"Ann\",\"mail\":\"ann@example.test\"}", "\"consent\":true"))).isEqualTo(200);
        assertThat(responses(id).get(0).get("consent").get("text").asText()).isEqualTo("I agree to be contacted.");
        verify(email).sendHtmlEmailForWorkspace(eq(workspaceId), eq("ann@example.test"), any(), eq("Thanks"), anyString());
        assertThat(mongoTemplate.getCollection("frm_receipts").countDocuments(new org.bson.Document("status", "SENT"))).isEqualTo(1);
        when(email.sendHtmlEmailForWorkspace(anyString(), anyString(), any(), anyString(), anyString())).thenReturn(false);
        pub(key, "{\"name\":\"Bo\",\"mail\":\"bo@example.test\"}", "\"consent\":true");
        assertThat(mongoTemplate.getCollection("frm_receipts").countDocuments(new org.bson.Document("status", "FAILED"))).as("a failed send is recorded, the submission still counts").isEqualTo(1);
        assertThat(responses(id)).hasSize(2);
        assertThat(code(call(post(F), ownerToken(), workspaceId, "{\"title\":\"T\",\"pages\":[{\"fields\":[{\"id\":\"a\",\"type\":\"TEXT\",\"label\":\"A\"}]}],\"receipt\":{\"enabled\":true,\"emailField\":\"a\"}}"))).isEqualTo("INVALID_RECEIPT");
        String plain = make("PUBLIC", "", CONTACT); pub(publish(plain), "{\"name\":\"C\",\"mail\":\"c@example.test\"}", null);
        verify(email, never()).sendHtmlEmailForWorkspace(anyString(), eq("c@example.test"), any(), anyString(), anyString());
    }

    @Test void protectedFormsNeedASingleUseChallenge_andTooManyAttemptsAreRefused() throws Exception {
        String id = make("PUBLIC", "\"protect\":true", "[{\"id\":\"a\",\"type\":\"TEXT\",\"label\":\"A\"}]"); String key = publish(id);
        assertThat(mvc.perform(get("/api/public/forms/" + key)).andReturn().getResponse().getContentAsString()).contains("\"protect\":true");
        assertThat(code(pub(key, "{\"a\":\"x\"}", null))).isEqualTo("CHALLENGE_REQUIRED");
        assertThat(code(pub(key, "{\"a\":\"x\"}", "\"challenge\":\"nope\""))).isEqualTo("CHALLENGE_INVALID");
        String ch = om.readTree(mvc.perform(get("/api/public/forms/" + key + "/challenge")).andReturn().getResponse().getContentAsString()).get("challenge").asText();
        assertThat(st(pub(key, "{\"a\":\"x\"}", "\"challenge\":\"" + ch + "\""))).isEqualTo(200);
        assertThat(code(pub(key, "{\"a\":\"x\"}", "\"challenge\":\"" + ch + "\""))).as("a challenge works once").isEqualTo("CHALLENGE_INVALID");
        String other = publish(make("PUBLIC", "\"protect\":true", "[{\"id\":\"a\",\"type\":\"TEXT\",\"label\":\"A\"}]"));
        String ch2 = om.readTree(mvc.perform(get("/api/public/forms/" + key + "/challenge")).andReturn().getResponse().getContentAsString()).get("challenge").asText();
        assertThat(code(pub(other, "{\"a\":\"x\"}", "\"challenge\":\"" + ch2 + "\""))).as("another form's challenge").isEqualTo("CHALLENGE_INVALID");
        // a mistake in the answers doesn't use the challenge up
        String req = publish(make("PUBLIC", "\"protect\":true", "[{\"id\":\"a\",\"type\":\"TEXT\",\"label\":\"A\",\"required\":true}]"));
        String ch3 = om.readTree(mvc.perform(get("/api/public/forms/" + req + "/challenge")).andReturn().getResponse().getContentAsString()).get("challenge").asText();
        assertThat(code(pub(req, "{}", "\"challenge\":\"" + ch3 + "\""))).isEqualTo("REQUIRED");
        assertThat(st(pub(req, "{\"a\":\"fixed\"}", "\"challenge\":\"" + ch3 + "\""))).isEqualTo(200);
        // rate limit: 12 per 10 minutes per client and form (set for this test class)
        String open = publish(make("PUBLIC", "", "[{\"id\":\"a\",\"type\":\"TEXT\",\"label\":\"A\"}]"));
        for (int i = 0; i < 12; i++) assertThat(st(pub(open, "{\"a\":\"" + i + "\"}", null))).isEqualTo(200);
        MvcResult limited = pub(open, "{\"a\":\"7\"}", null);
        assertThat(st(limited)).isEqualTo(429); assertThat(code(limited)).isEqualTo("RATE_LIMITED");
    }

    static final String FILE_FORM = "[{\"id\":\"cv\",\"type\":\"FILE\",\"label\":\"CV\"},{\"id\":\"n\",\"type\":\"TEXT\",\"label\":\"N\"}]";
    MvcResult upload(String key, String name, byte[] data) throws Exception {
        return mvc.perform(multipart("/api/public/forms/" + key + "/upload").file(new MockMultipartFile("file", name, "application/octet-stream", data))).andReturn();
    }
    static final byte[] PDF = "%PDF-1.4\nhello".getBytes(StandardCharsets.US_ASCII);

    @Test void publicUploadsAreCheckedScannedAndOnlyCleanFilesOpen() throws Exception {
        String id = make("PUBLIC", "", FILE_FORM); String key = publish(id);
        assertThat(code(upload(key, "cv.exe", PDF))).isEqualTo("FILE_TYPE");
        assertThat(code(upload(key, "cv.pdf", "not a pdf".getBytes()))).isEqualTo("FILE_CONTENT");
        assertThat(code(upload(key, "cv.pdf", new byte[0]))).isEqualTo("EMPTY_FILE");
        assertThat(code(upload(key, "cv.pdf", new byte[6 * 1024 * 1024]))).isIn("FILE_TOO_BIG", "FILE_CONTENT");
        when(scanner.scan(any())).thenReturn(FormScanner.Verdict.INFECTED);
        assertThat(code(upload(key, "cv.pdf", PDF))).isEqualTo("FILE_INFECTED");
        assertThat(mongoTemplate.getCollection("frm_uploads").countDocuments()).as("an infected file isn't kept").isZero();
        when(scanner.scan(any())).thenReturn(FormScanner.Verdict.CLEAN);
        JsonNode up = json(upload(key, "../../my cv.pdf", PDF));
        assertThat(up.get("name").asText()).doesNotContain("/").doesNotContain("..");
        assertThat(up.get("status").asText()).isEqualTo("CLEAN");
        String uid = up.get("uploadId").asText();
        assertThat(code(pub(key, "{\"cv\":\"unknown\"}", null))).isEqualTo("FILE_NOT_FOUND");
        assertThat(st(pub(key, "{\"cv\":\"" + uid + "\",\"n\":\"x\"}", null))).isEqualTo(200);
        assertThat(code(pub(key, "{\"cv\":\"" + uid + "\"}", null))).as("a file is used once").isEqualTo("FILE_NOT_FOUND");
        JsonNode r = responses(id).get(0);
        assertThat(r.get("answers").get("cv").get("uploadId").asText()).isEqualTo(uid);
        MvcResult dl = call(get(F + "/responses/" + r.get("id").asText() + "/files/" + uid), ownerToken(), workspaceId, null);
        assertThat(st(dl)).isEqualTo(200); assertThat(dl.getResponse().getContentAsByteArray()).isEqualTo(PDF);
        assertThat(st(call(get(F + "/responses/" + r.get("id").asText() + "/files/" + uid), otherOwnerToken(), otherWorkspaceId, null))).isEqualTo(404);
        assertThat(st(call(get(F + "/responses/" + r.get("id").asText() + "/files/" + uid), memberToken(), workspaceId, null))).isIn(403, 404);
        // CSV shows the file name
        assertThat(raw(call(get(F + "/" + id + "/export.csv"), ownerToken(), workspaceId, null))).contains("my cv.pdf");
        // no scanner set up: the file is kept in quarantine and can't be opened
        when(scanner.scan(any())).thenReturn(FormScanner.Verdict.NOT_SCANNED);
        String q = json(upload(key, "b.pdf", PDF)).get("uploadId").asText();
        assertThat(mongoTemplate.getCollection("frm_uploads").find(new org.bson.Document("_id", q)).first().getString("status")).isEqualTo("QUARANTINED");
        pub(key, "{\"cv\":\"" + q + "\"}", null);
        String rid2 = null; for (JsonNode x : responses(id)) if (x.get("answers").has("cv") && q.equals(x.get("answers").get("cv").get("uploadId").asText())) rid2 = x.get("id").asText();
        MvcResult blocked = call(get(F + "/responses/" + rid2 + "/files/" + q), ownerToken(), workspaceId, null);
        assertThat(st(blocked)).isEqualTo(409); assertThat(code(blocked)).isEqualTo("NOT_SCANNED");
        // a form with no file question takes no uploads
        String plain = publish(make("PUBLIC", "", "[{\"id\":\"a\",\"type\":\"TEXT\",\"label\":\"A\"}]"));
        assertThat(st(upload(plain, "cv.pdf", PDF))).isEqualTo(404);
        // another form can't use this form's upload
        String id2 = make("PUBLIC", "", FILE_FORM); String key2 = publish(id2);
        String fresh = json(upload(key, "c.pdf", PDF)).get("uploadId").asText();
        assertThat(code(pub(key2, "{\"cv\":\"" + fresh + "\"}", null))).isEqualTo("FILE_NOT_FOUND");
    }
}
