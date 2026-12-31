package com.prowosma.backend.hr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.forms.FormScanner;
import com.prowosma.backend.service.EmailService;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.ByteArrayOutputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** REC-001: acknowledgement e-mail, resume upload and reading (suggestions only), and the background-check record. */
class RecHiringApiTest extends TwoWorkspaceTestBase {
    static final String R = "/api/hr/recruiting", PUB = "/api/public/careers";
    static final String[] COLLECTIONS = {"rec_requisitions", "rec_jobs", "rec_candidates", "rec_applications", "rec_costs", "rec_career_sites", "rec_resumes", "rec_emails", "rec_checks", "rec_check_consents", "rec_check_providers", "rec_audit", "rec_offers", "hr_departments", "hr_designations", "hr_employees", "hr_events", "hr_counters", "hr_locks", "hr_member_roles"};
    @Autowired ObjectMapper om;
    @MockitoBean EmailService email; @MockitoBean FormScanner scanner;
    String job, key;
    static final String FORM = "{\"firstName\":\"Asha\",\"lastName\":\"Rao\",\"email\":\"asha@rao.test\",\"phone\":\"98\",\"consent\":\"true\"";

    MvcResult call(MockHttpServletRequestBuilder b, String token, String ws, String body) throws Exception {
        if (token != null) b.header("Authorization", authHeader(token)); if (ws != null) b.header("X-Workspace-Id", ws);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andReturn();
    }
    String raw(MvcResult r) throws Exception { return r.getResponse().getContentAsString(); }
    JsonNode as(MockHttpServletRequestBuilder b, String token, String body, int expect) throws Exception { MvcResult r = call(b, token, workspaceId, body); assertThat(r.getResponse().getStatus()).as(raw(r)).isEqualTo(expect); return raw(r).isBlank() || r.getResponse().getContentType() == null || !r.getResponse().getContentType().contains("json") ? null : om.readTree(raw(r)); }
    JsonNode owner(MockHttpServletRequestBuilder b, String body, int e) throws Exception { return as(b, ownerToken(), body, e); }
    JsonNode second(MockHttpServletRequestBuilder b, String body, int e) throws Exception { return as(b, memberToken(), body, e); }
    JsonNode pub(MockHttpServletRequestBuilder b, String body, int e) throws Exception { MvcResult r = call(b, null, null, body); assertThat(r.getResponse().getStatus()).as(raw(r)).isEqualTo(e); return raw(r).isBlank() ? null : om.readTree(raw(r)); }
    JsonNode file(String url, String token, String ws, String name, byte[] data, int expect) throws Exception {
        var b = multipart(url).file(new MockMultipartFile("file", name, "application/octet-stream", data));
        if (token != null) b.header("Authorization", authHeader(token)); if (ws != null) b.header("X-Workspace-Id", ws);
        MvcResult r = mvc.perform(b).andReturn(); assertThat(r.getResponse().getStatus()).as(raw(r)).isEqualTo(expect); return raw(r).isBlank() ? null : om.readTree(raw(r));
    }

    static byte[] pdf(String... lines) throws Exception {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream o = new ByteArrayOutputStream()) {
            PDPage p = new PDPage(); d.addPage(p);
            try (PDPageContentStream s = new PDPageContentStream(d, p)) { s.beginText(); s.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12); s.newLineAtOffset(50, 700); for (String l : lines) { s.showText(l); s.newLineAtOffset(0, -18); } s.endText(); }
            d.save(o); return o.toByteArray();
        }
    }
    static byte[] docx(String... lines) throws Exception { try (XWPFDocument d = new XWPFDocument(); ByteArrayOutputStream o = new ByteArrayOutputStream()) { for (String l : lines) d.createParagraph().createRun().setText(l); d.write(o); return o.toByteArray(); } }
    static final String[] CV = {"Asha Rao", "asha.rao@example.com", "+91 98765 43210", "https://github.com/asharao", "Date of birth 1990, married, born in Pune"};

    @BeforeEach void clean() throws Exception {
        for (String c : COLLECTIONS) mongoTemplate.remove(new Query(), c);
        reset(email, scanner); when(scanner.scan(any())).thenReturn(FormScanner.Verdict.CLEAN); when(email.sendHtmlEmailForWorkspace(any(), any(), any(), any(), any())).thenReturn(true);
        owner(post("/api/hr/employees"), "{\"firstName\":\"Panel\",\"lastName\":\"T\",\"workEmail\":\"" + memberEmail + "\",\"joinDate\":\"2026-01-05\"}", 201);
        String req = owner(post(R + "/requisitions"), "{\"title\":\"Engineer\",\"headcount\":2,\"justification\":\"Growth\"}", 201).get("id").asText();
        owner(post(R + "/requisitions/" + req + "/submit"), null, 200);
        owner(put("/api/hr/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":true}", 200);
        second(post(R + "/requisitions/" + req + "/approve"), "{}", 200);
        job = owner(post(R + "/jobs"), "{\"requisitionId\":\"" + req + "\",\"description\":\"Build things\",\"location\":\"Pune\"}", 201).get("id").asText();
        key = owner(put(R + "/career-site"), "{\"enabled\":true,\"companyName\":\"Acme\"}", 200).get("key").asText();
    }

    JsonNode apply(String extra) throws Exception { return pub(post(PUB + "/" + key + "/jobs/" + job + "/apply"), FORM + extra + "}", 201); }
    String appId() { return mongoTemplate.getCollection("rec_applications").find().first().getString("_id"); }
    String candId() { return mongoTemplate.getCollection("rec_candidates").find().first().getString("_id"); }

    // ── acknowledgement ────────────────────────────────────────────────
    @Test void oneAcknowledgementWithReferenceAndPrivacyNoticeAndNothingElse() throws Exception {
        owner(put(R + "/career-site"), "{\"privacyNotice\":\"We keep your CV for 12 months.\"}", 200);
        JsonNode r = apply("");
        assertThat(r.get("reference").asText()).matches("APP-[A-Z2-9]{8}");
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class), subject = ArgumentCaptor.forClass(String.class);
        verify(email, times(1)).sendHtmlEmailForWorkspace(eq(workspaceId), eq("asha@rao.test"), eq("Asha"), subject.capture(), html.capture());
        assertThat(subject.getValue()).contains(r.get("reference").asText());
        assertThat(html.getValue()).contains(r.get("reference").asText(), "Engineer", "Acme", "We keep your CV for 12 months.", "not receive marketing");
        assertThat(mongoTemplate.getCollection("rec_applications").find().first().getString("trackingRef")).isEqualTo(r.get("reference").asText());
        // applying again sends nothing more
        pub(post(PUB + "/" + key + "/jobs/" + job + "/apply"), FORM + "}", 409); verify(email, times(1)).sendHtmlEmailForWorkspace(any(), any(), any(), any(), any());
        assertThat(owner(get(R + "/acknowledgements"), null, 200).get(0).get("status").asText()).isEqualTo("SENT");
    }

    @Test void aFailedMailNeverLosesTheApplication_andTheSwitchTurnsItOff() throws Exception {
        when(email.sendHtmlEmailForWorkspace(any(), any(), any(), any(), any())).thenReturn(false);
        apply(""); assertThat(owner(get(R + "/acknowledgements"), null, 200).get(0).get("status").asText()).isEqualTo("FAILED");
        assertThat(owner(get(R + "/applications"), null, 200)).hasSize(1);
        mongoTemplate.remove(new Query(), "rec_applications"); mongoTemplate.remove(new Query(), "rec_candidates"); mongoTemplate.remove(new Query(), "rec_emails"); reset(email);
        owner(put(R + "/career-site"), "{\"acknowledge\":false}", 200);
        apply(""); verifyNoInteractions(email); assertThat(owner(get(R + "/acknowledgements"), null, 200).get(0).get("status").asText()).isEqualTo("SKIPPED");
    }

    @Test void noMoreThanThreeAcknowledgementsADayToOneAddress() throws Exception {
        for (int i = 0; i < 3; i++) mongoTemplate.getCollection("rec_emails").insertOne(new Document("_id", "x" + i).append("organizationId", workspaceId).append("to", "asha@rao.test").append("status", "SENT").append("at", new java.util.Date()));
        apply(""); verify(email, never()).sendHtmlEmailForWorkspace(any(), any(), any(), any(), any());
    }

    // ── resumes ──────────────────────────────────────────────────────────
    @Test void aResumeIsScannedThenReadForSuggestionsOnly_andNothingChangesUntilHrVerifies() throws Exception {
        JsonNode up = file(PUB + "/" + key + "/resume", null, null, "cv.pdf", pdf(CV), 201);
        JsonNode r = apply(",\"resumeId\":\"" + up.get("resumeId").asText() + "\"");
        assertThat(r.get("resumeAttached").asBoolean()).isTrue();
        JsonNode list = owner(get(R + "/candidates/" + candId() + "/resumes"), null, 200);
        JsonNode parse = list.get(0).get("parse"); assertThat(parse.get("state").asText()).isEqualTo("SUGGESTED");
        JsonNode sg = parse.get("suggestions");
        assertThat(sg.get("email").asText()).isEqualTo("asha.rao@example.com"); assertThat(sg.get("phone").asText()).contains("98765 43210"); assertThat(sg.get("firstName").asText()).isEqualTo("Asha"); assertThat(sg.get("links").get(0).asText()).contains("github.com/asharao");
        List<String> keys = new java.util.ArrayList<>(); sg.fieldNames().forEachRemaining(keys::add);
        assertThat(keys).as("contact details and links only: nothing about age, marital status or birthplace").isSubsetOf("email", "phone", "firstName", "lastName", "links");
        assertThat(om.writeValueAsString(sg)).doesNotContain("1990", "married", "Pune");
        // the candidate is unchanged until HR applies chosen fields
        assertThat(mongoTemplate.getCollection("rec_candidates").find().first().getString("email")).isEqualTo("asha@rao.test");
        second(post(R + "/resumes/" + list.get(0).get("id").asText() + "/verify"), "{}", 400);
        JsonNode v = owner(post(R + "/resumes/" + list.get(0).get("id").asText() + "/verify"), "{\"phone\":\"+91 98765 43210\"}", 200);
        assertThat(v.get("applied")).hasSize(1);
        Document c = mongoTemplate.getCollection("rec_candidates").find().first(); assertThat(c.getString("phone")).isEqualTo("+91 98765 43210"); assertThat(c.getString("email")).as("not applied: HR didn't pick it").isEqualTo("asha@rao.test");
        owner(post(R + "/resumes/" + list.get(0).get("id").asText() + "/verify"), "{\"phone\":\"1\"}", 409);
        // HR can open a clean file; it is audited
        MvcResult f = call(get(R + "/resumes/" + list.get(0).get("id").asText() + "/file"), ownerToken(), workspaceId, null);
        assertThat(f.getResponse().getStatus()).isEqualTo(200); assertThat(f.getResponse().getContentAsByteArray()).startsWith('%', 'P', 'D', 'F');
        assertThat(mongoTemplate.getCollection("rec_audit").countDocuments(new Document("action", "RESUME_OPENED"))).isEqualTo(1);
    }

    @Test void docxAndTextAreReadToo_andTheEmailInUseIsRefused() throws Exception {
        JsonNode up = file(PUB + "/" + key + "/resume", null, null, "cv.docx", docx(CV), 201); apply(",\"resumeId\":\"" + up.get("resumeId").asText() + "\"");
        String rid = owner(get(R + "/candidates/" + candId() + "/resumes"), null, 200).get(0).get("id").asText();
        assertThat(mongoTemplate.getCollection("rec_resumes").find(new Document("_id", rid)).first().get("parse", Document.class).get("suggestions", Document.class).getString("email")).isEqualTo("asha.rao@example.com");
        JsonNode txt = file(R + "/candidates/" + candId() + "/resumes", ownerToken(), workspaceId, "cv2.txt", String.join("\n", CV).getBytes(), 201); assertThat(txt.get("status").asText()).isEqualTo("CLEAN");
        mongoTemplate.getCollection("rec_candidates").insertOne(new Document("_id", "other").append("organizationId", workspaceId).append("firstName", "B").append("lastName", "C").append("email", "asha.rao@example.com"));
        assertThat(owner(post(R + "/resumes/" + rid + "/verify"), "{\"email\":\"asha.rao@example.com\"}", 409).get("code").asText()).isEqualTo("EMAIL_IN_USE");
    }

    @Test void unscannedFilesStayQuarantinedAndUnread_infectedAndOddFilesAreRefused_andUploadsAreOneUse() throws Exception {
        when(scanner.scan(any())).thenReturn(FormScanner.Verdict.NOT_SCANNED);
        JsonNode up = file(PUB + "/" + key + "/resume", null, null, "cv.pdf", pdf(CV), 201); apply(",\"resumeId\":\"" + up.get("resumeId").asText() + "\"");
        JsonNode l = owner(get(R + "/candidates/" + candId() + "/resumes"), null, 200).get(0);
        assertThat(l.get("status").asText()).isEqualTo("QUARANTINED"); assertThat(l.get("parse").get("state").asText()).isEqualTo("NOT_READ"); assertThat(l.get("preview").isNull()).isTrue();
        assertThat(owner(get(R + "/resumes/" + l.get("id").asText() + "/file"), null, 409).get("code").asText()).isEqualTo("NOT_SCANNED");
        owner(post(R + "/resumes/" + l.get("id").asText() + "/verify"), "{\"phone\":\"1\"}", 409);
        when(scanner.scan(any())).thenReturn(FormScanner.Verdict.INFECTED); file(PUB + "/" + key + "/resume", null, null, "cv.pdf", pdf(CV), 400);
        when(scanner.scan(any())).thenReturn(FormScanner.Verdict.CLEAN);
        file(PUB + "/" + key + "/resume", null, null, "cv.exe", "MZ".getBytes(), 400);
        file(PUB + "/" + key + "/resume", null, null, "cv.pdf", "not a pdf at all".getBytes(), 400);
        file(PUB + "/" + key + "/resume", null, null, "cv.pdf", new byte[0], 400);
        file(PUB + "/" + key + "/resume", null, null, "cv.pdf", new byte[5 * 1024 * 1024 + 1], 400);
        file(PUB + "/nokeyatall-123456789/resume", null, null, "cv.txt", "x".getBytes(), 404);
        // the same upload can't be attached to a second application
        JsonNode u2 = file(PUB + "/" + key + "/resume", null, null, "cv.txt", "Asha\nasha@x.com".getBytes(), 201);
        pub(post(PUB + "/" + key + "/jobs/" + job + "/apply"), FORM.replace("asha@rao.test", "b@rao.test") + ",\"resumeId\":\"" + u2.get("resumeId").asText() + "\"}", 201);
        JsonNode again = pub(post(PUB + "/" + key + "/jobs/" + job + "/apply"), FORM.replace("asha@rao.test", "c@rao.test") + ",\"resumeId\":\"" + u2.get("resumeId").asText() + "\"}", 201);
        assertThat(again.get("resumeAttached").asBoolean()).isFalse(); assertThat(again.get("received").asBoolean()).isTrue();
        // an unreadable file is kept, marked, and breaks nothing
        byte[] bad = "%PDF-1.4 this is not really a pdf".getBytes(); JsonNode u3 = file(PUB + "/" + key + "/resume", null, null, "bad.pdf", bad, 201); 
        assertThat(mongoTemplate.getCollection("rec_resumes").find(new Document("_id", u3.get("resumeId").asText())).first().get("parse", Document.class).getString("state")).isEqualTo("UNREADABLE");
    }

    @Test void onlyHrAdministratorsAndOnlyTheirOwnWorkspace() throws Exception {
        JsonNode up = file(PUB + "/" + key + "/resume", null, null, "cv.txt", String.join("\n", CV).getBytes(), 201); apply(",\"resumeId\":\"" + up.get("resumeId").asText() + "\"");
        String rid = owner(get(R + "/candidates/" + candId() + "/resumes"), null, 200).get(0).get("id").asText();
        owner(put("/api/hr/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":false}", 200);
        second(get(R + "/candidates/" + candId() + "/resumes"), null, 403); second(get(R + "/resumes/" + rid + "/file"), null, 403);
        assertThat(call(get(R + "/resumes/" + rid + "/file"), otherOwnerToken(), otherWorkspaceId, null).getResponse().getStatus()).isEqualTo(404);
        file(R + "/candidates/" + candId() + "/resumes", otherOwnerToken(), otherWorkspaceId, "cv.txt", "x".getBytes(), 404);
    }

    // ── background checks ─────────────────────────────────────────────────
    String provider() throws Exception { return owner(post(R + "/check-providers"), "{\"name\":\"SafeHire\",\"vettingNote\":\"DPA signed 2026-12-01, ISO 27001 report seen\"}", 201).get("id").asText(); }
    String approvedProvider() throws Exception { String p = provider(); second(post(R + "/check-providers/" + p + "/approve-commitment"), "{\"approvalReference\":\"PO-1001\"}", 200); return p; }
    String consent(String app, String scopes) throws Exception { return owner(post(R + "/applications/" + app + "/check-consents"), "{\"scopes\":" + scopes + ",\"method\":\"SIGNED_FORM\",\"evidenceRef\":\"HR drive/consents/asha.pdf\"}", 201).get("id").asText(); }

    @Test void aCheckNeedsConsentAnApprovedProviderAndTwoPeople() throws Exception {
        apply(""); String app = appId();
        owner(post(R + "/applications/" + app + "/stage"), "{\"stage\":\"INTERVIEW\"}", 200);
        String p = provider();
        // no consent yet; consent without evidence or method is refused
        owner(post(R + "/applications/" + app + "/check-consents"), "{\"scopes\":[\"IDENTITY\"],\"method\":\"SIGNED_FORM\"}", 400);
        owner(post(R + "/applications/" + app + "/check-consents"), "{\"scopes\":[\"IDENTITY\"],\"method\":\"TELEPATHY\",\"evidenceRef\":\"abc\"}", 400);
        owner(post(R + "/applications/" + app + "/check-consents"), "{\"scopes\":[\"HOROSCOPE\"],\"method\":\"SIGNED_FORM\",\"evidenceRef\":\"abc\"}", 400);
        String con = consent(app, "[\"IDENTITY\",\"EMPLOYMENT\"]");
        assertThat(owner(post(R + "/applications/" + app + "/checks"), "{\"providerId\":\"" + p + "\",\"consentId\":\"" + con + "\",\"scopes\":[\"IDENTITY\"]}", 409).get("code").asText()).as("spending on the provider isn't approved").isEqualTo("PROVIDER_NOT_APPROVED");
        owner(post(R + "/check-providers/" + p + "/approve-commitment"), "{\"approvalReference\":\"PO-1001\"}", 409);   // the same administrator who added it can't approve the spending
        second(post(R + "/check-providers/" + p + "/approve-commitment"), "{}", 400);
        second(post(R + "/check-providers/" + p + "/approve-commitment"), "{\"approvalReference\":\"PO-1001\"}", 200);
        assertThat(owner(post(R + "/applications/" + app + "/checks"), "{\"providerId\":\"" + p + "\",\"consentId\":\"" + con + "\",\"scopes\":[\"CRIMINAL\"]}", 409).get("code").asText()).isEqualTo("OUTSIDE_CONSENT");
        String chk = owner(post(R + "/applications/" + app + "/checks"), "{\"providerId\":\"" + p + "\",\"consentId\":\"" + con + "\",\"scopes\":[\"IDENTITY\"]}", 201).get("id").asText();
        // result, then review by someone else
        owner(post(R + "/checks/" + chk + "/review"), "{\"decision\":\"CLEARED\"}", 409);
        owner(post(R + "/checks/" + chk + "/result"), "{\"outcome\":\"MAYBE\",\"providerReference\":\"R-1\",\"summary\":\"ok\"}", 400);
        owner(post(R + "/checks/" + chk + "/result"), "{\"outcome\":\"CLEAR\",\"providerReference\":\"R-77\",\"summary\":\"Identity confirmed by the provider\"}", 200);
        assertThat(owner(post(R + "/checks/" + chk + "/review"), "{\"decision\":\"CLEARED\"}", 409).get("code").asText()).isEqualTo("SECOND_PERSON");
        second(post(R + "/checks/" + chk + "/review"), "{\"decision\":\"NOT_CLEARED\",\"note\":\"Name did not match records\"}", 409);   // needs the chance-to-respond confirmation
        second(post(R + "/checks/" + chk + "/review"), "{\"decision\":\"NEEDS_FOLLOW_UP\"}", 400);
        JsonNode rev = second(post(R + "/checks/" + chk + "/review"), "{\"decision\":\"CLEARED\"}", 200); assertThat(rev.get("status").asText()).isEqualTo("REVIEWED");
        JsonNode all = owner(get(R + "/applications/" + app + "/checks"), null, 200); assertThat(all.get("checks")).hasSize(1); assertThat(all.get("consents")).hasSize(1);
        assertThat(mongoTemplate.getCollection("rec_audit").countDocuments(new Document("action", new Document("$regex", "^CHECK_")))).isGreaterThanOrEqualTo(6);
    }

    @Test void consentRulesStageAndWithdrawal() throws Exception {
        apply(""); String app = appId(); String p = approvedProvider(); String con = consent(app, "[\"IDENTITY\"]");
        assertThat(owner(post(R + "/applications/" + app + "/checks"), "{\"providerId\":\"" + p + "\",\"consentId\":\"" + con + "\",\"scopes\":[\"IDENTITY\"]}", 409).get("code").asText()).as("still just applied").isEqualTo("STAGE");
        owner(post(R + "/applications/" + app + "/stage"), "{\"stage\":\"SCREEN\"}", 200);
        owner(post(R + "/applications/" + app + "/checks"), "{\"providerId\":\"" + p + "\",\"consentId\":\"nope\",\"scopes\":[\"IDENTITY\"]}", 409);
        String chk = owner(post(R + "/applications/" + app + "/checks"), "{\"providerId\":\"" + p + "\",\"consentId\":\"" + con + "\",\"scopes\":[\"IDENTITY\"]}", 201).get("id").asText();
        owner(post(R + "/check-consents/" + con + "/withdraw"), "{}", 400);
        owner(post(R + "/check-consents/" + con + "/withdraw"), "{\"reason\":\"Candidate wrote to withdraw\"}", 200);
        assertThat(mongoTemplate.getCollection("rec_checks").find(new Document("_id", chk)).first().getString("status")).as("a waiting check is cancelled").isEqualTo("CANCELLED");
        assertThat(owner(post(R + "/applications/" + app + "/checks"), "{\"providerId\":\"" + p + "\",\"consentId\":\"" + con + "\",\"scopes\":[\"IDENTITY\"]}", 409).get("code").asText()).isEqualTo("CONSENT_WITHDRAWN");
        String con2 = consent(app, "[\"IDENTITY\"]");
        mongoTemplate.getCollection("rec_check_consents").updateOne(new Document("_id", con2), new Document("$set", new Document("validUntil", new java.util.Date(System.currentTimeMillis() - 1000))));
        assertThat(owner(post(R + "/applications/" + app + "/checks"), "{\"providerId\":\"" + p + "\",\"consentId\":\"" + con2 + "\",\"scopes\":[\"IDENTITY\"]}", 409).get("code").asText()).isEqualTo("CONSENT_EXPIRED");
        owner(post(R + "/check-providers/" + p + "/deactivate"), null, 200);
        String con3 = consent(app, "[\"IDENTITY\"]");
        assertThat(owner(post(R + "/applications/" + app + "/checks"), "{\"providerId\":\"" + p + "\",\"consentId\":\"" + con3 + "\",\"scopes\":[\"IDENTITY\"]}", 409).get("code").asText()).isEqualTo("PROVIDER_NOT_APPROVED");
    }

    @Test void checksAreAdminOnlyAndPrivateToTheWorkspace_andBlockHiringUntilClearedAndReviewed() throws Exception {
        apply(""); String app = appId(); owner(post(R + "/applications/" + app + "/stage"), "{\"stage\":\"SCREEN\"}", 200);
        String p = approvedProvider(), con = consent(app, "[\"IDENTITY\"]");
        String chk = owner(post(R + "/applications/" + app + "/checks"), "{\"providerId\":\"" + p + "\",\"consentId\":\"" + con + "\",\"scopes\":[\"IDENTITY\"]}", 201).get("id").asText();
        assertThat(call(get(R + "/applications/" + app + "/checks"), otherOwnerToken(), otherWorkspaceId, null).getResponse().getStatus()).isEqualTo(404);
        assertThat(call(post(R + "/checks/" + chk + "/result"), otherOwnerToken(), otherWorkspaceId, "{\"outcome\":\"CLEAR\",\"providerReference\":\"R\",\"summary\":\"abc\"}").getResponse().getStatus()).isEqualTo(404);
        assertThat(owner(get(R + "/applications"), null, 200).toString()).as("results never appear in application lists").doesNotContain("providerReference", "SafeHire");
        // the offer can't be converted while the check is open, or if it was not cleared
        mongoTemplate.getCollection("rec_offers").insertOne(new Document("_id", "off1").append("organizationId", workspaceId).append("applicationId", app).append("status", "ACCEPTED").append("startDate", "2027-02-01"));
        assertThat(owner(post(R + "/offers/off1/convert"), "{}", 409).get("code").asText()).isEqualTo("BACKGROUND_CHECK_PENDING");
        owner(post(R + "/checks/" + chk + "/result"), "{\"outcome\":\"DISCREPANCY\",\"providerReference\":\"R-9\",\"summary\":\"Employment dates differ\"}", 200);
        second(post(R + "/checks/" + chk + "/review"), "{\"decision\":\"NEEDS_FOLLOW_UP\",\"note\":\"Ask the candidate to explain\"}", 200);
        assertThat(owner(post(R + "/offers/off1/convert"), "{}", 409).get("code").asText()).isEqualTo("BACKGROUND_CHECK_NOT_CLEARED");
        owner(put("/api/hr/admins"), "{\"email\":\"" + memberEmail + "\",\"admin\":false}", 200);
        second(get(R + "/check-providers"), null, 403); second(get(R + "/applications/" + app + "/checks"), null, 403);
    }
}
