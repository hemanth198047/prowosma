package com.prowosma.backend.files;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.tenant.TwoWorkspaceTestBase;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** DOC-010: reading PDF, Word, Excel, PowerPoint and pictures for search, the indexing queue, conversion, backup and restore, and approvals and acceptances. */
class FilesContentApiTest extends TwoWorkspaceTestBase {
    @Autowired ObjectMapper om;
    static final String F = "/api/files";
    String shared;   // a workspace-visible folder owned by the owner

    @BeforeEach void clean() throws Exception {
        for (String c : new String[]{"file_items", "file_folders", "file_shares", "file_approvals", "file_audit", "file_backups"}) mongoTemplate.remove(new Query(), c);
        shared = json(call(post(F + "/folders"), ownerToken(), workspaceId, "{\"name\":\"Shared\",\"visibility\":\"WORKSPACE\"}")).get("id").asText();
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
    JsonNode ok(MvcResult r, int expect) throws Exception { assertThat(st(r)).as(raw(r)).isEqualTo(expect); return raw(r).isBlank() ? null : json(r); }
    MvcResult owner(MockHttpServletRequestBuilder b, String body) throws Exception { return call(b, ownerToken(), workspaceId, body); }
    MvcResult member(MockHttpServletRequestBuilder b, String body) throws Exception { return call(b, memberToken(), workspaceId, body); }

    String up(String name, String type, byte[] data, String folder) throws Exception {
        var b = multipart(F + "/items").file(new MockMultipartFile("file", name, type, data)); if (folder != null) b.param("folderId", folder);
        b.header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId);
        MvcResult r = mvc.perform(b).andReturn(); assertThat(st(r)).as(raw(r)).isEqualTo(201); return json(r).get("id").asText();
    }
    void newVersion(String id, String name, String type, byte[] data) throws Exception {
        var b = multipart(F + "/items/" + id + "/versions").file(new MockMultipartFile("file", name, type, data)); b.header("Authorization", authHeader(ownerToken())).header("X-Workspace-Id", workspaceId);
        assertThat(st(mvc.perform(b).andReturn())).isEqualTo(200);
    }
    JsonNode search(String token, String q) throws Exception { return ok(call(get(F + "/search?q=" + q), token, workspaceId, null), 200); }
    String ids(JsonNode arr) { StringBuilder s = new StringBuilder(); arr.forEach(n -> s.append(n.get("id").asText()).append(',')); return s.toString(); }
    int run() throws Exception { return ok(owner(post(F + "/index/run"), "{}"), 200).get("processed").asInt(); }
    String indexStatus(String id) throws Exception { return ok(owner(get(F + "/items/" + id), null), 200).get("indexStatus").asText(); }

    static byte[] pdf(String... lines) throws Exception {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream o = new ByteArrayOutputStream()) {
            PDPage p = new PDPage(); d.addPage(p);
            try (PDPageContentStream s = new PDPageContentStream(d, p)) { s.beginText(); s.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12); s.newLineAtOffset(50, 700); for (String l : lines) { s.showText(l); s.newLineAtOffset(0, -18); } s.endText(); }
            d.save(o); return o.toByteArray();
        }
    }
    static byte[] docx(String text) throws Exception { try (XWPFDocument d = new XWPFDocument(); ByteArrayOutputStream o = new ByteArrayOutputStream()) { d.createParagraph().createRun().setText(text); d.write(o); return o.toByteArray(); } }
    static byte[] xlsx(String text) throws Exception { try (XSSFWorkbook w = new XSSFWorkbook(); ByteArrayOutputStream o = new ByteArrayOutputStream()) { w.createSheet("Budget").createRow(0).createCell(0).setCellValue(text); w.write(o); return o.toByteArray(); } }
    static byte[] pptx(String text) throws Exception { try (XMLSlideShow s = new XMLSlideShow(); ByteArrayOutputStream o = new ByteArrayOutputStream()) { XSLFSlide sl = s.createSlide(); XSLFTextBox tb = sl.createTextBox(); tb.setAnchor(new java.awt.Rectangle(50, 50, 400, 100)); tb.setText(text); s.write(o); return o.toByteArray(); } }
    static BufferedImage textImage(String text) { BufferedImage img = new BufferedImage(1400, 300, BufferedImage.TYPE_INT_RGB); Graphics2D g = img.createGraphics(); g.setColor(Color.WHITE); g.fillRect(0, 0, 1400, 300); g.setColor(Color.BLACK); g.setFont(new Font("SansSerif", Font.BOLD, 90)); g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON); g.drawString(text, 40, 180); g.dispose(); return img; }
    static byte[] png(BufferedImage i) throws Exception { ByteArrayOutputStream o = new ByteArrayOutputStream(); ImageIO.write(i, "png", o); return o.toByteArray(); }
    static byte[] scannedPdf(BufferedImage i) throws Exception { try (PDDocument d = new PDDocument(); ByteArrayOutputStream o = new ByteArrayOutputStream()) { PDPage p = new PDPage(new org.apache.pdfbox.pdmodel.common.PDRectangle(i.getWidth(), i.getHeight())); d.addPage(p); try (PDPageContentStream s = new PDPageContentStream(d, p)) { s.drawImage(LosslessFactory.createFromImage(d, i), 0, 0); } d.save(o); return o.toByteArray(); } }

    @Test void pdfWordSheetAndSlideWordsAreSearchableOnceTheQueueRunsAndOnlyForPeopleWhoCanOpenTheFile() throws Exception {
        String a = up("minutes.pdf", "application/pdf", pdf("Zanzibar logistics review"), shared), b = up("offer.docx", "application/octet-stream", docx("Quokka onboarding policy"), shared);
        String c = up("budget.xlsx", "application/octet-stream", xlsx("Narwhal procurement total"), shared), d = up("deck.pptx", "application/octet-stream", pptx("Pangolin roadmap"), shared);
        String secret = up("private.pdf", "application/pdf", pdf("Zanzibar secret payroll"), null);
        assertThat(indexStatus(a)).isEqualTo("PENDING");
        assertThat(search(ownerToken(), "Zanzibar")).as("not read yet").isEmpty();
        assertThat(run()).isEqualTo(5);
        for (String id : new String[]{a, b, c, d}) assertThat(indexStatus(id)).isEqualTo("INDEXED");
        JsonNode hit = search(ownerToken(), "quokka"); assertThat(hit).hasSize(1); assertThat(hit.get(0).get("matchedIn").asText()).isEqualTo("content"); assertThat(hit.get(0).get("matchedVia").asText()).isEqualTo("WORD");
        assertThat(search(ownerToken(), "narwhal").get(0).get("matchedVia").asText()).isEqualTo("SHEET");
        assertThat(search(ownerToken(), "pangolin").get(0).get("matchedVia").asText()).isEqualTo("SLIDES");
        assertThat(ids(search(memberToken(), "Zanzibar"))).as("the member sees the shared file but never the owner's private one").contains(a).doesNotContain(secret);
        assertThat(ids(search(ownerToken(), "Zanzibar"))).contains(a, secret);
        assertThat(raw(owner(get(F + "/items/" + a), null))).as("the extracted words are never sent to the browser").doesNotContain("Zanzibar logistics");
        assertThat(json(call(get(F + "/search?q=Zanzibar"), otherOwnerToken(), otherWorkspaceId, null))).as("another workspace").isEmpty();
        assertThat(st(member(get(F + "/index"), null))).as("only managers see the queue").isEqualTo(403);
        assertThat(st(member(post(F + "/index/run"), "{}"))).isEqualTo(403);
    }

    @Test void oldFilesWithNoStatusAreQueuedOnceAndOnlyTheCurrentVersionIsSearched() throws Exception {
        String a = up("old.pdf", "application/pdf", pdf("Walrus archive"), shared); run();
        mongoTemplate.getCollection("file_items").updateOne(new org.bson.Document("_id", a), new org.bson.Document("$unset", new org.bson.Document("versions.0.textStatus", "").append("versions.0.text", "")));
        assertThat(indexStatus(a)).isEqualTo("NOT_INDEXED"); assertThat(search(ownerToken(), "Walrus")).isEmpty();
        assertThat(ok(owner(get(F + "/index"), null), 200).get("byStatus").get("NOT_INDEXED").asInt()).isEqualTo(1);
        assertThat(ok(owner(post(F + "/index/queue"), "{\"scope\":\"MISSING\"}"), 200).get("queued").asInt()).isEqualTo(1);
        assertThat(code(owner(post(F + "/index/queue"), "{\"scope\":\"WHATEVER\"}"))).isEqualTo("INVALID_SCOPE");
        run(); assertThat(search(ownerToken(), "Walrus")).hasSize(1);
        newVersion(a, "old.pdf", "application/pdf", pdf("Ferret replacement")); run();
        assertThat(search(ownerToken(), "Walrus")).as("the old version's words are gone").isEmpty(); assertThat(search(ownerToken(), "Ferret")).hasSize(1);
        assertThat(ok(owner(post(F + "/items/" + a + "/versions/1/restore"), null), 200).get("indexStatus").asText()).as("restoring queues the restored content").isEqualTo("PENDING");
        run(); assertThat(search(ownerToken(), "Walrus")).hasSize(1);
    }

    @Test void filesThatCannotBeReadSaySoInsteadOfPretending() throws Exception {
        String junk = up("broken.pdf", "application/pdf", "not a pdf".getBytes(), shared), blank = up("blank.docx", "application/octet-stream", docx(""), shared), exe = up("notes.bin", "application/octet-stream", "abc".getBytes(), shared), old = up("legacy.doc", "application/msword", "x".getBytes(), shared);
        PDDocument d = new PDDocument(); d.addPage(new PDPage()); AccessPermission ap = new AccessPermission(); StandardProtectionPolicy pol = new StandardProtectionPolicy("owner", "user", ap); pol.setEncryptionKeyLength(128); d.protect(pol); ByteArrayOutputStream o = new ByteArrayOutputStream(); d.save(o); d.close();
        String enc = up("locked.pdf", "application/pdf", o.toByteArray(), shared);
        run();
        assertThat(indexStatus(junk)).isEqualTo("FAILED"); assertThat(indexStatus(blank)).isEqualTo("EMPTY"); assertThat(indexStatus(exe)).isEqualTo("UNSUPPORTED"); assertThat(indexStatus(old)).isEqualTo("UNSUPPORTED"); assertThat(indexStatus(enc)).isEqualTo("ENCRYPTED");
        assertThat(ok(owner(get(F + "/capabilities"), null), 200).get("notes").asText()).contains("Older doc, xls and ppt files are not read");
    }

    @Test void picturesAndScannedPdfsAreReadWithOcrWhenTheServerHasIt() throws Exception {
        boolean ocr = ok(owner(get(F + "/capabilities"), null), 200).get("ocr").asBoolean(); assumeTrue(ocr, "OCR (Tesseract) isn't installed here");
        String img = up("scan.png", "image/png", png(textImage("Invoice 4471")), shared), pdf = up("scanned.pdf", "application/pdf", scannedPdf(textImage("Contract Heron")), shared);
        run();
        assertThat(indexStatus(img)).isEqualTo("INDEXED"); assertThat(indexStatus(pdf)).isEqualTo("INDEXED");
        assertThat(search(ownerToken(), "4471").get(0).get("matchedVia").asText()).isEqualTo("OCR"); assertThat(search(ownerToken(), "Heron")).hasSize(1);
    }

    @Test void conversionMakesANewFileAndNeverTouchesTheOriginal() throws Exception {
        String img = up("photo.png", "image/png", png(textImage("Hello")), shared), txt = up("notes.txt", "text/plain", "line one\nline two".getBytes(), shared), p = up("report.pdf", "application/pdf", pdf("Capybara findings"), shared);
        JsonNode conv = ok(owner(post(F + "/items/" + img + "/convert"), "{\"to\":\"pdf\"}"), 201);
        assertThat(conv.get("name").asText()).isEqualTo("photo.pdf"); assertThat(conv.get("convertedFrom").get("fileId").asText()).isEqualTo(img); assertThat(conv.get("folderId").asText()).isEqualTo(shared);
        assertThat(ok(owner(get(F + "/items/" + img), null), 200).get("version").asInt()).as("the original is unchanged").isEqualTo(1);
        assertThat(ok(owner(post(F + "/items/" + img + "/convert"), "{\"to\":\"pdf\"}"), 201).get("name").asText()).as("a second conversion gets a free name").isEqualTo("photo (converted).pdf");
        assertThat(ok(owner(post(F + "/items/" + img + "/convert"), "{\"to\":\"jpg\"}"), 201).get("contentType").asText()).isEqualTo("image/jpeg");
        assertThat(ok(owner(post(F + "/items/" + txt + "/convert"), "{\"to\":\"pdf\"}"), 201).get("contentType").asText()).isEqualTo("application/pdf");
        String t = ok(owner(post(F + "/items/" + p + "/convert"), "{\"to\":\"txt\"}"), 201).get("id").asText();
        assertThat(owner(get(F + "/items/" + t + "/download"), null).getResponse().getContentAsString()).contains("Capybara findings");
        assertThat(code(owner(post(F + "/items/" + txt + "/convert"), "{\"to\":\"docx\"}"))).isEqualTo("UNSUPPORTED_CONVERSION");
        assertThat(ok(owner(get(F + "/items/" + p + "/conversions"), null), 200).get("targets").toString()).contains("txt");
        assertThat(st(member(post(F + "/items/" + img + "/convert"), "{\"to\":\"pdf\"}"))).as("a viewer can't add files to the owner's folder").isEqualTo(404);
        assertThat(st(call(post(F + "/items/" + img + "/convert"), otherOwnerToken(), otherWorkspaceId, "{\"to\":\"pdf\"}"))).isEqualTo(404);
        assertThat(ok(owner(get(F + "/audit"), null), 200).toString()).contains("CONVERTED");
    }

    @Test void anOfficeFileBecomesAPdfWhenLibreOfficeIsInstalled() throws Exception {
        assumeTrue(ok(owner(get(F + "/items/" + up("probe.docx", "application/octet-stream", docx("Hello Okapi"), shared) + "/conversions"), null), 200).get("officeAvailable").asBoolean(), "LibreOffice isn't installed here");
        String id = up("letter.docx", "application/octet-stream", docx("Hello Okapi"), shared);
        JsonNode c = ok(owner(post(F + "/items/" + id + "/convert"), "{\"to\":\"pdf\"}"), 201);
        assertThat(c.get("name").asText()).isEqualTo("letter.pdf"); assertThat(c.get("size").asInt()).isGreaterThan(500);
    }

    byte[] backupZip() throws Exception { MvcResult r = owner(get(F + "/backup"), null); assertThat(st(r)).as(raw(r)).isEqualTo(200); return r.getResponse().getContentAsByteArray(); }
    JsonNode restore(byte[] zip, String token, String ws, int expect) throws Exception {
        var b = multipart(F + "/restore").file(new MockMultipartFile("file", "b.zip", "application/zip", zip)); b.header("Authorization", authHeader(token)).header("X-Workspace-Id", ws);
        MvcResult r = mvc.perform(b).andReturn(); assertThat(st(r)).as(raw(r)).isEqualTo(expect); return json(r);
    }

    @Test void aBackupRestoresIntoANewFolderKeepsVersionsAndHoldsAndNeverIncludesShareLinks() throws Exception {
        String a = up("plan.txt", "text/plain", "version one".getBytes(), shared); newVersion(a, "plan.txt", "text/plain", "version two".getBytes());
        owner(put(F + "/items/" + a + "/hold"), "{\"hold\":true,\"reason\":\"Dispute\"}");
        String b = up("report.pdf", "application/pdf", pdf("Backup me"), shared);
        owner(post(F + "/items/" + a + "/shares"), "{\"days\":5,\"password\":\"hunter22\"}");
        assertThat(st(member(get(F + "/backup"), null))).as("only managers").isEqualTo(403);
        byte[] zip = backupZip();
        java.util.List<String> names = new ArrayList<>(); String manifest = null; try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) { ZipEntry e; while ((e = z.getNextEntry()) != null) { names.add(e.getName()); if (e.getName().equals("manifest.json")) manifest = new String(z.readAllBytes()); } }
        assertThat(names).contains("manifest.json"); assertThat(names.stream().filter(n -> n.startsWith("blobs/"))).hasSize(3);
        assertThat(manifest).doesNotContain("hunter22").doesNotContain("tokenHash").contains("prowosma-files-backup/1");
        JsonNode r = restore(zip, ownerToken(), workspaceId, 201);
        assertThat(r.get("files").asInt()).isEqualTo(2); assertThat(r.get("versions").asInt()).isEqualTo(3); assertThat(r.get("folderName").asText()).startsWith("Restored ");
        JsonNode inRoot = ok(owner(get(F + "/folders?parentId=" + r.get("folderId").asText()), null), 200);
        String sub = null; for (JsonNode f : inRoot) if (f.get("name").asText().equals("Shared")) sub = f.get("id").asText(); assertThat(sub).isNotNull();
        JsonNode items = ok(owner(get(F + "/items?folderId=" + sub), null), 200); assertThat(items).hasSize(2);
        String plan = null; for (JsonNode i : items) if (i.get("name").asText().equals("plan.txt")) plan = i.get("id").asText();
        JsonNode d = ok(owner(get(F + "/items/" + plan), null), 200); assertThat(d.get("versions")).hasSize(2); assertThat(d.get("legalHold").asBoolean()).isTrue();
        assertThat(owner(get(F + "/items/" + plan + "/download?version=1"), null).getResponse().getContentAsString()).isEqualTo("version one");
        assertThat(st(member(get(F + "/folders?parentId=" + r.get("folderId").asText()), null))).as("restored content is for managers until shared").isIn(404, 403);
        assertThat(ok(owner(get(F + "/backups"), null), 200).get(0).get("kind").asText()).isEqualTo("RESTORE");
        assertThat(restore(zip, ownerToken(), workspaceId, 201).get("folderName").asText()).as("restoring twice never overwrites").isNotEqualTo(r.get("folderName").asText());
        JsonNode other = restore(zip, otherOwnerToken(), otherWorkspaceId, 201); assertThat(other.get("files").asInt()).as("a manager of another workspace can restore a backup they hold into their own").isEqualTo(2);
        assertThat(st(call(get(F + "/search?q=plan"), otherOwnerToken(), workspaceId, null))).as("but their token still has no access to this workspace").isEqualTo(403);
        assertThat(st(member(post(F + "/index/run"), "{}"))).isEqualTo(403);
    }

    @Test void aDamagedOrUnsafeBackupIsRefusedBeforeAnythingIsCreated() throws Exception {
        up("plan.txt", "text/plain", "keep".getBytes(), shared);
        byte[] zip = backupZip(); int folders = (int) mongoTemplate.getCollection("file_folders").countDocuments();
        // flip a byte inside the stored blob
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip)); ZipOutputStream out = new ZipOutputStream(o)) { ZipEntry e; while ((e = in.getNextEntry()) != null) { byte[] b = in.readAllBytes(); if (e.getName().startsWith("blobs/")) b[0] ^= 1; out.putNextEntry(new ZipEntry(e.getName())); out.write(b); out.closeEntry(); } }
        assertThat(restore(o.toByteArray(), ownerToken(), workspaceId, 400).get("code").asText()).isEqualTo("CHECKSUM_MISMATCH");
        assertThat(restore("garbage".getBytes(), ownerToken(), workspaceId, 400).get("code").asText()).isEqualTo("INVALID_BACKUP");
        ByteArrayOutputStream evil = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(evil)) { out.putNextEntry(new ZipEntry("manifest.json")); out.write(("{\"format\":\"prowosma-files-backup/1\",\"folders\":[],\"files\":[{\"name\":\"x\",\"versions\":[{\"sha256\":\"../../etc/passwd\",\"size\":1}]}]}").getBytes()); out.closeEntry(); }
        assertThat(restore(evil.toByteArray(), ownerToken(), workspaceId, 400).get("code").asText()).isEqualTo("INVALID_BACKUP");
        assertThat(mongoTemplate.getCollection("file_folders").countDocuments()).as("nothing was created").isEqualTo(folders);
        restore(zip, memberToken(), workspaceId, 403);
    }

    JsonNode req(String file, String kind, String emails, int expect) throws Exception { return ok(owner(post(F + "/items/" + file + "/approvals"), "{\"kind\":\"" + kind + "\",\"emails\":" + emails + ",\"title\":\"Please look\"}"), expect); }

    @Test void anApprovalNeedsEveryoneAskedAndIsTiedToTheVersionAndASingleNoClosesIt() throws Exception {
        String f = up("contract.txt", "text/plain", "terms v1".getBytes(), shared);
        assertThat(code(owner(post(F + "/items/" + f + "/approvals"), "{\"kind\":\"APPROVAL\",\"emails\":[\"" + "owner@x.test" + "\"]}"))).as("a stranger").isEqualTo("NOT_A_MEMBER");
        assertThat(code(owner(post(F + "/items/" + f + "/approvals"), "{\"kind\":\"APPROVAL\",\"emails\":[]}"))).isEqualTo("INVALID_PEOPLE");
        assertThat(code(owner(post(F + "/items/" + f + "/approvals"), "{\"kind\":\"NOPE\",\"emails\":[\"" + memberEmail + "\"]}"))).isEqualTo("INVALID_KIND");
        assertThat(st(member(post(F + "/items/" + f + "/approvals"), "{\"kind\":\"APPROVAL\",\"emails\":[\"" + memberEmail + "\"]}"))).as("a viewer can't start one").isEqualTo(404);
        JsonNode a = req(f, "APPROVAL", "[\"" + memberEmail + "\"]", 201); String id = a.get("id").asText();
        assertThat(code(owner(post(F + "/items/" + f + "/approvals"), "{\"kind\":\"APPROVAL\",\"emails\":[\"" + memberEmail + "\"]}"))).isEqualTo("ALREADY_OPEN");
        assertThat(ok(member(get(F + "/approvals/mine"), null), 200)).hasSize(1);
        assertThat(st(owner(post(F + "/approvals/" + id + "/respond"), "{\"decision\":\"APPROVED\"}"))).as("the requester is not on the list").isEqualTo(404);
        assertThat(code(member(post(F + "/approvals/" + id + "/respond"), "{\"decision\":\"REJECTED\"}"))).isEqualTo("COMMENT_REQUIRED");
        assertThat(code(member(post(F + "/approvals/" + id + "/respond"), "{\"decision\":\"MAYBE\"}"))).isEqualTo("INVALID_DECISION");
        JsonNode done = ok(member(post(F + "/approvals/" + id + "/respond"), "{\"decision\":\"APPROVED\",\"comment\":\"Looks right\"}"), 200);
        assertThat(done.get("status").asText()).isEqualTo("APPROVED"); assertThat(done.get("responders").get(0).get("at").isNull()).isFalse();
        assertThat(code(member(post(F + "/approvals/" + id + "/respond"), "{\"decision\":\"APPROVED\"}"))).as("closed").isEqualTo("CLOSED");
        JsonNode list = ok(owner(get(F + "/items/" + f + "/approvals"), null), 200); assertThat(list.get(0).get("matchesCurrentVersion").asBoolean()).isTrue();
        newVersion(f, "contract.txt", "text/plain", "terms v2".getBytes());
        assertThat(ok(owner(get(F + "/items/" + f + "/approvals"), null), 200).get(0).get("matchesCurrentVersion").asBoolean()).as("a new version doesn't inherit the old approval").isFalse();
        // reject path: one no closes it
        String g = up("other.txt", "text/plain", "x".getBytes(), shared); JsonNode b = req(g, "APPROVAL", "[\"" + memberEmail + "\"]", 201);
        assertThat(ok(member(post(F + "/approvals/" + b.get("id").asText() + "/respond"), "{\"decision\":\"REJECTED\",\"comment\":\"Clause 4 is wrong\"}"), 200).get("status").asText()).isEqualTo("REJECTED");
        // a new version supersedes an open request
        String h = up("third.txt", "text/plain", "x".getBytes(), shared); JsonNode c = req(h, "APPROVAL", "[\"" + memberEmail + "\"]", 201); newVersion(h, "third.txt", "text/plain", "y".getBytes());
        assertThat(code(member(post(F + "/approvals/" + c.get("id").asText() + "/respond"), "{\"decision\":\"APPROVED\"}"))).isEqualTo("CLOSED");
        assertThat(ok(owner(get(F + "/items/" + h + "/approvals"), null), 200).get(0).get("status").asText()).isEqualTo("SUPERSEDED");
        JsonNode cancelled = req(h, "APPROVAL", "[\"" + memberEmail + "\"]", 201);
        assertThat(st(member(post(F + "/approvals/" + cancelled.get("id").asText() + "/cancel"), null))).as("only the requester or a manager").isEqualTo(404);
        assertThat(ok(owner(post(F + "/approvals/" + cancelled.get("id").asText() + "/cancel"), null), 200).get("status").asText()).isEqualTo("CANCELLED");
        assertThat(st(call(post(F + "/approvals/" + id + "/respond"), otherOwnerToken(), otherWorkspaceId, "{\"decision\":\"APPROVED\"}"))).isEqualTo(404);
    }

    @Test void anAcceptanceKeepsWhoReadWhatAndTheExactWordsTheyAgreedTo() throws Exception {
        String f = up("policy.txt", "text/plain", "policy v1".getBytes(), shared); JsonNode a = req(f, "ACCEPTANCE", "[\"" + memberEmail + "\"]", 201);
        assertThat(a.get("statement").asText()).contains("version 1", "policy.txt", "I accept it");
        String id = a.get("id").asText();
        assertThat(code(member(post(F + "/approvals/" + id + "/respond"), "{\"decision\":\"ACCEPTED\",\"typedName\":\"Mia Member\"}"))).isEqualTo("CONFIRM_REQUIRED");
        assertThat(code(member(post(F + "/approvals/" + id + "/respond"), "{\"decision\":\"ACCEPTED\",\"confirm\":true}"))).isEqualTo("NAME_REQUIRED");
        assertThat(code(member(post(F + "/approvals/" + id + "/respond"), "{\"decision\":\"APPROVED\",\"confirm\":true}"))).as("wrong kind of answer").isEqualTo("INVALID_DECISION");
        JsonNode done = ok(member(post(F + "/approvals/" + id + "/respond"), "{\"decision\":\"ACCEPTED\",\"confirm\":true,\"typedName\":\"Mia Member\"}"), 200);
        assertThat(done.get("status").asText()).isEqualTo("ACCEPTED"); JsonNode r = done.get("responders").get(0);
        assertThat(r.get("typedName").asText()).isEqualTo("Mia Member"); assertThat(r.get("statement").asText()).contains("version 1"); assertThat(r.get("email").asText()).isEqualToIgnoringCase(memberEmail);
        assertThat(ok(owner(get(F + "/audit?fileId=" + f), null), 200).toString()).contains("ACCEPTANCE_REQUESTED", "REQUEST_ACCEPTED");
    }

    @Test void peopleWhoCannotOpenTheFileCannotAnswerAndOtherViewersSeeOnlyTheOutcome() throws Exception {
        String priv = up("hr-only.txt", "text/plain", "x".getBytes(), null);
        JsonNode a = req(priv, "APPROVAL", "[\"" + memberEmail + "\"]", 201);
        assertThat(st(member(post(F + "/approvals/" + a.get("id").asText() + "/respond"), "{\"decision\":\"APPROVED\"}"))).as("the member can't open the owner's private file").isEqualTo(404);
        assertThat(ok(member(get(F + "/approvals/mine"), null), 200)).isEmpty();
        String f = up("shared.txt", "text/plain", "x".getBytes(), shared); req(f, "APPROVAL", "[\"" + memberEmail + "\"]", 201);
        assertThat(ok(member(get(F + "/items/" + f + "/approvals"), null), 200).get(0).has("responders")).as("the person asked sees the detail").isTrue();
    }
}
