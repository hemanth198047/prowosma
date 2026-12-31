package com.prowosma.backend.hr.recruit;

import com.prowosma.backend.forms.FormScanner;
import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.bson.Document;
import org.bson.types.Binary;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resumes. A file is accepted only as pdf, docx or txt, under 5 MB, with matching content, and is scanned for malware. Only a CLEAN file is read, on this server, with open-source
 * libraries (PDFBox, Apache POI); without a scanner it stays quarantined and is not read or opened. Reading produces SUGGESTIONS only: a name, e-mail, phone number and links.
 * Nothing scores, ranks or filters a candidate and nothing looks for age, sex, nationality, photo, family or any other protected trait. Suggestions change the candidate only when an
 * HR administrator checks them and applies them. Only HR administrators can list or open resumes.
 */
@Service
public class RecResumes {
    static final String COLL = "rec_resumes";
    static final int MAX_BYTES = 5 * 1024 * 1024, MAX_TEXT = 200_000, MAX_PAGES = 30;
    private static final Set<String> EXT = Set.of("pdf", "docx", "txt");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), PHONE = Pattern.compile("(?<![\\d])(\\+?\\d[\\d\\s().-]{7,17}\\d)(?![\\d])"),
            LINK = Pattern.compile("https?://[A-Za-z0-9./_%?=&#-]{4,200}"), NAME = Pattern.compile("^\\p{L}[\\p{L}.'-]*( \\p{L}[\\p{L}.'-]*){1,3}$");
    private final MongoTemplate mongo; private final FormScanner scanner;
    public RecResumes(MongoTemplate mongo, FormScanner scanner) { this.mongo = mongo; this.scanner = scanner; }

    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    static String safeName(String raw) {
        String n = raw == null ? "" : raw.replace('\\', '/'); n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        if (n.startsWith(".")) n = "_" + n.substring(1);
        return n.length() > 100 ? n.substring(n.length() - 100) : n;
    }
    private static boolean magicOk(String ext, byte[] b) {
        if (ext.equals("pdf")) return b.length > 4 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F';
        if (ext.equals("docx")) return b.length > 4 && b[0] == 'P' && b[1] == 'K' && b[2] == 3 && b[3] == 4;
        for (byte x : b) if (x == 0) return false; return true;
    }
    private static String sha(byte[] d) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(d)); } catch (Exception e) { return ""; } }

    /** Stores and scans a file. candidateId is null for a public upload that has not yet been attached to an application. */
    public Map<String, Object> accept(String org, String candidateId, String by, String filename, byte[] data) {
        String name = safeName(filename), ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        if (data == null || data.length == 0) throw HrException.invalid("EMPTY_FILE", "That file is empty.");
        if (data.length > MAX_BYTES) throw HrException.invalid("FILE_TOO_BIG", "A resume can be at most 5 MB.");
        if (!EXT.contains(ext)) throw HrException.invalid("FILE_TYPE", "Send a PDF, DOCX or TXT file.");
        if (!magicOk(ext, data)) throw HrException.invalid("FILE_CONTENT", "That file's content doesn't match its type.");
        FormScanner.Verdict v = scanner.scan(data);
        if (v == FormScanner.Verdict.INFECTED) throw HrException.invalid("FILE_INFECTED", "That file was blocked by the virus scan.");
        String status = v == FormScanner.Verdict.CLEAN ? "CLEAN" : v == FormScanner.Verdict.ERROR ? "SCAN_ERROR" : "QUARANTINED";
        Document parse = new Document("state", "NOT_READ");
        String text = null;
        if (v == FormScanner.Verdict.CLEAN) {
            try { text = extract(ext, data); parse = suggestions(text); }
            catch (RuntimeException | java.io.IOException e) { parse = new Document("state", "UNREADABLE"); text = null; }
        } else parse.append("reason", "The file has not been virus-scanned, so it is not read.");
        String id = UUID.randomUUID().toString(); Date now = new Date();
        Document d = new Document("_id", id).append("organizationId", org).append("candidateId", candidateId).append("name", name).append("size", data.length).append("sha256", sha(data)).append("status", status)
                .append("parse", parse).append("text", text).append("uploadedBy", by).append("createdAt", now).append("data", new Binary(data));
        if (candidateId == null) d.append("expireAt", new Date(now.getTime() + 24 * 3_600_000L));      // an upload that is never attached to an application goes after a day
        mongo.insert(d, COLL);
        return Map.of("resumeId", id, "name", name, "size", data.length, "status", status);
    }

    static String extract(String ext, byte[] data) throws java.io.IOException {
        String t;
        if (ext.equals("pdf")) {
            try (var doc = Loader.loadPDF(data)) {
                if (doc.isEncrypted()) throw new IllegalStateException("encrypted");
                PDFTextStripper st = new PDFTextStripper(); st.setEndPage(Math.min(doc.getNumberOfPages(), MAX_PAGES)); t = st.getText(doc);
            }
        } else if (ext.equals("docx")) {
            try (var doc = new XWPFDocument(new ByteArrayInputStream(data)); var ex = new XWPFWordExtractor(doc)) { t = ex.getText(); }
        } else t = new String(data, java.nio.charset.StandardCharsets.UTF_8);
        t = t.replace("\r", "");
        return t.length() > MAX_TEXT ? t.substring(0, MAX_TEXT) : t;
    }

    /** Contact details and links only. Nothing about the person beyond how to reach them. */
    static Document suggestions(String text) {
        Document s = new Document();
        Matcher m = EMAIL.matcher(text); if (m.find()) s.append("email", m.group().toLowerCase(Locale.ROOT));
        m = PHONE.matcher(text); if (m.find()) s.append("phone", m.group(1).trim());
        for (String line : text.split("\n")) { String l = line.trim(); if (l.isEmpty()) continue; if (l.length() <= 60 && NAME.matcher(l).matches() && !l.toLowerCase(Locale.ROOT).contains("resume") && !l.toLowerCase(Locale.ROOT).contains("curriculum")) { String[] p = l.split(" "); s.append("firstName", p[0]).append("lastName", String.join(" ", Arrays.copyOfRange(p, 1, p.length))); } break; }
        List<String> links = new ArrayList<>(); m = LINK.matcher(text); while (m.find() && links.size() < 5) { String u = m.group(); if (!links.contains(u)) links.add(u); } if (!links.isEmpty()) s.append("links", links);
        return new Document("state", "SUGGESTED").append("suggestions", s).append("textChars", text.length());
    }

    /** Attaches an uploaded resume to a candidate once, only if it was uploaded for this workspace and nobody has claimed it. */
    public void claim(String org, String resumeId, String candidateId) {
        if (resumeId == null || resumeId.isBlank()) return;
        var r = mongo.updateFirst(Query.query(org(org).and("_id").is(resumeId).and("candidateId").is(null)), new Update().set("candidateId", candidateId).unset("expireAt"), COLL);
        if (r.getModifiedCount() == 0) throw HrException.invalid("RESUME_NOT_FOUND", "That resume upload has expired or was already used. Please upload it again.");
    }

    // ── HR administrators ────────────────────────────────────────────────
    public Map<String, Object> upload(HrContext.Ctx c, String candidateId, String filename, byte[] data) {
        c.requireAdmin();
        if (!mongo.exists(Query.query(org(c.org()).and("_id").is(candidateId)), RecCandidate.class)) throw HrException.notFound("candidate");
        Map<String, Object> out = accept(c.org(), candidateId, c.email(), filename, data);
        audit(c.org(), c.email(), "RESUME_UPLOADED", (String) out.get("resumeId"), candidateId);
        return out;
    }

    public List<Map<String, Object>> list(HrContext.Ctx c, String candidateId) {
        c.requireAdmin(); List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : mongo.find(Query.query(org(c.org()).and("candidateId").is(candidateId)).with(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt")).limit(50), Document.class, COLL)) out.add(view(d));
        return out;
    }

    private static Map<String, Object> view(Document d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", d.getString("_id")); m.put("candidateId", d.getString("candidateId")); m.put("name", d.getString("name")); m.put("size", d.get("size")); m.put("status", d.getString("status"));
        Document p = d.get("parse", Document.class); m.put("parse", p == null ? null : new LinkedHashMap<>(p)); m.put("uploadedBy", d.getString("uploadedBy")); m.put("createdAt", String.valueOf(d.get("createdAt")));
        String t = d.getString("text"); m.put("preview", t == null ? null : t.substring(0, Math.min(t.length(), 2000)));
        return m;
    }

    public Document open(HrContext.Ctx c, String id) {
        c.requireAdmin();
        Document d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), Document.class, COLL);
        if (d == null) throw HrException.notFound("resume");
        if (!"CLEAN".equals(d.getString("status"))) throw HrException.conflict("NOT_SCANNED", "This file has not passed a virus scan, so it can't be opened.");
        audit(c.org(), c.email(), "RESUME_OPENED", id, d.getString("candidateId"));
        return d;
    }

    /** HR checks the suggested details (and may change them) and applies only the fields it names. Names the candidate's e-mail only if nobody else has it. */
    public Map<String, Object> verify(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        Document d = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), Document.class, COLL);
        if (d == null || d.getString("candidateId") == null) throw HrException.notFound("resume");
        Document parse = d.get("parse", Document.class);
        if (parse == null || !"SUGGESTED".equals(parse.getString("state"))) throw HrException.conflict("NOTHING_TO_VERIFY", "There is nothing suggested to verify for this file.");
        Update u = new Update(); List<String> applied = new ArrayList<>();
        for (String f : new String[]{"firstName", "lastName", "email", "phone"}) {
            if (!b.containsKey(f)) continue; String v = str(b.get(f));
            if (f.equals("email")) { v = v.toLowerCase(Locale.ROOT); if (!v.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") || v.length() > 254) throw HrException.invalid("INVALID_EMAIL", "Enter a valid email address.");
                if (mongo.exists(Query.query(org(c.org()).and("email").is(v).and("_id").ne(d.getString("candidateId"))), RecCandidate.class)) throw HrException.conflict("EMAIL_IN_USE", "Another candidate already has that e-mail address."); }
            else if (f.equals("phone")) { if (v.length() > 30) throw HrException.invalid("INVALID_PHONE", "That phone number is too long."); }
            else if (v.isEmpty() || v.length() > 80) throw HrException.invalid("INVALID_NAME", "Names must be 1 to 80 characters.");
            u.set(f, v.isEmpty() ? null : v); applied.add(f);
        }
        if (applied.isEmpty()) throw HrException.invalid("NOTHING_APPLIED", "Choose which details to apply.");
        try { mongo.updateFirst(Query.query(org(c.org()).and("_id").is(d.getString("candidateId"))), u, RecCandidate.class); } catch (DuplicateKeyException e) { throw HrException.conflict("EMAIL_IN_USE", "Another candidate already has that e-mail address."); }
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("parse.state", "VERIFIED").set("parse.verifiedBy", c.email()).set("parse.verifiedAt", new Date()).set("parse.applied", applied), COLL);
        audit(c.org(), c.email(), "RESUME_VERIFIED", id, "applied " + applied);
        return Map.of("applied", applied, "state", "VERIFIED");
    }

    static void auditTo(MongoTemplate mongo, String org, String by, String action, String ref, String note) {
        mongo.insert(new Document("_id", UUID.randomUUID().toString()).append("organizationId", org).append("by", by).append("action", action).append("ref", ref).append("note", note).append("at", Instant.now().toString()), "rec_audit");
    }
    private void audit(String org, String by, String action, String ref, String note) { auditTo(mongo, org, by, action, ref, note); }
}
