package com.prowosma.backend.forms;

import com.prowosma.backend.ops.OpsException;
import org.bson.Document;
import org.bson.types.Binary;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Files sent through a public form. A file is accepted only if its name has an allowed extension, its first bytes match that type and it is under 5 MB. It is then scanned.
 * CLEAN files can be opened by managers; INFECTED files are refused and not kept; with no scanner (NOT_SCANNED) or a scanner error the file stays in quarantine and can't be opened.
 * An upload that is never attached to a submission expires after a day.
 */
@Component
public class FormUploads {
    static final String COLL = "frm_uploads";
    static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final Set<String> EXT = Set.of("pdf", "png", "jpg", "jpeg", "gif", "txt", "csv", "docx", "xlsx");
    private final MongoTemplate mongo; private final FormScanner scanner;
    public FormUploads(MongoTemplate mongo, FormScanner scanner) { this.mongo = mongo; this.scanner = scanner; }

    static String safeName(String raw) {
        String n = raw == null ? "" : raw.replace('\\', '/'); n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        if (n.startsWith(".")) n = "_" + n.substring(1);
        return n.length() > 100 ? n.substring(n.length() - 100) : n;
    }

    private static boolean magicOk(String ext, byte[] b) {
        switch (ext) {
            case "pdf": return b.length > 4 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F';
            case "png": return b.length > 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
            case "jpg": case "jpeg": return b.length > 3 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8 && (b[2] & 0xff) == 0xFF;
            case "gif": return b.length > 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8';
            case "docx": case "xlsx": return b.length > 4 && b[0] == 'P' && b[1] == 'K' && b[2] == 3 && b[3] == 4;
            default: for (byte x : b) if (x == 0) return false; return true;   // txt, csv: no binary bytes
        }
    }

    public Map<String, Object> accept(String org, String formId, String filename, byte[] data) {
        String name = safeName(filename);
        String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        if (data == null || data.length == 0) throw OpsException.invalid("EMPTY_FILE", "That file is empty.");
        if (data.length > MAX_BYTES) throw OpsException.invalid("FILE_TOO_BIG", "Files can be at most 5 MB.");
        if (!EXT.contains(ext)) throw OpsException.invalid("FILE_TYPE", "Allowed file types: " + String.join(", ", new TreeSet<>(EXT)) + ".");
        if (!magicOk(ext, data)) throw OpsException.invalid("FILE_CONTENT", "That file's content doesn't match its type.");
        FormScanner.Verdict v = scanner.scan(data);
        if (v == FormScanner.Verdict.INFECTED) throw OpsException.invalid("FILE_INFECTED", "That file was blocked by the virus scan.");
        String status = v == FormScanner.Verdict.CLEAN ? "CLEAN" : v == FormScanner.Verdict.ERROR ? "SCAN_ERROR" : "QUARANTINED";
        String id = UUID.randomUUID().toString();
        mongo.insert(new Document("_id", id).append("organizationId", org).append("formId", formId).append("name", name).append("size", data.length).append("sha256", sha(data)).append("status", status)
                .append("claimed", false).append("createdAt", new Date()).append("expireAt", new Date(System.currentTimeMillis() + 24 * 3_600_000L)).append("data", new Binary(data)), COLL);
        return Map.of("uploadId", id, "name", name, "size", data.length, "status", status);
    }

    /** Checks that the upload belongs to this form and is free to use, without taking it. */
    public Document peek(String org, String formId, String id) {
        Document d = mongo.findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(org).and("formId").is(formId).and("claimed").is(false)), Document.class, COLL);
        if (d == null) throw OpsException.invalid("FILE_NOT_FOUND", "Upload the file again.");
        return d;
    }

    public boolean claim(String id, String responseId) {
        return mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("claimed").is(false)), new Update().set("claimed", true).set("responseId", responseId).unset("expireAt"), COLL).getModifiedCount() == 1;
    }
    public void release(String id) { mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("claimed", false).unset("responseId").set("expireAt", new Date(System.currentTimeMillis() + 24 * 3_600_000L)), COLL); }

    public Document openClean(String org, String id) {
        Document d = mongo.findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(org)), Document.class, COLL);
        if (d == null) throw OpsException.notFound("file");
        if (!"CLEAN".equals(d.getString("status"))) throw OpsException.conflict("NOT_SCANNED", "This file hasn't passed a virus scan, so it can't be opened.");
        return d;
    }

    private static String sha(byte[] b) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); } catch (Exception e) { throw new IllegalStateException(e); } }
}
