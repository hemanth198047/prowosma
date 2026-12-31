package com.prowosma.backend.files;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.service.FileStorageService;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * The queue that reads files for search. A file is queued when it is uploaded (or a version is restored); a background job and a manager's "run now" take them in small
 * batches. Old files with no status are queued by the manager. Only the current version of a file is searched, so older versions are never read. Search itself stays
 * permission-aware: it only ever returns files the person can open.
 */
@Service
public class FileIndexing {
    private final MongoTemplate mongo; private final FileStorageService storage; private final FileText text; private final FilesService files;
    public FileIndexing(MongoTemplate mongo, FileStorageService storage, FileText text, FilesService files) { this.mongo = mongo; this.storage = storage; this.text = text; this.files = files; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    public Map<String, Object> capabilities() {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("pdf", true); m.put("word", true); m.put("sheet", true); m.put("slides", true); m.put("ocr", text.ocrAvailable()); m.put("officeConversion", FileConvert.officeAvailable());
        m.put("notes", "Word, Excel and PowerPoint are read in their newer formats (docx, xlsx, pptx). Older doc, xls and ppt files are not read. Images and scanned PDFs need OCR on the server.");
        return m;
    }

    /** How many current versions are in each state, for this workspace. */
    public Map<String, Object> status(OpsContext.Ctx c) {
        c.requireManager();
        Map<String, Integer> counts = new TreeMap<>(); int total = 0;
        for (FileItem it : mongo.find(Query.query(org(c.org()).and("deleted").is(false)).limit(50_000), FileItem.class)) { FileItem.Ver v = it.current(); if (v == null) continue; total++; counts.merge(v.getTextStatus() == null ? "NOT_INDEXED" : v.getTextStatus(), 1, Integer::sum); }
        Map<String, Object> m = new LinkedHashMap<>(); m.put("total", total); m.put("byStatus", counts); m.put("capabilities", capabilities()); return m;
    }

    /** Puts current versions back in the queue. scope: MISSING (no status yet), FAILED (failed, or needed OCR that is now available), ALL (everything readable, again). */
    public Map<String, Object> queue(OpsContext.Ctx c, String scope) {
        c.requireManager();
        String sc = scope == null ? "MISSING" : scope.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("MISSING", "FAILED", "ALL").contains(sc)) throw OpsException.invalid("INVALID_SCOPE", "Choose MISSING, FAILED or ALL.");
        int n = 0;
        for (FileItem it : mongo.find(Query.query(org(c.org()).and("deleted").is(false)).limit(50_000), FileItem.class)) {
            FileItem.Ver v = it.current(); if (v == null) continue; int idx = it.getVersions().size() - 1;
            if (!FileText.supported(it.getName(), v.getContentType())) { if (v.getTextStatus() == null) mongo.updateFirst(Query.query(Criteria.where("_id").is(it.getId())), new Update().set("versions." + idx + ".textStatus", "UNSUPPORTED"), FileItem.class); continue; }
            String s = v.getTextStatus();
            boolean take = switch (sc) { case "MISSING" -> s == null; case "FAILED" -> "FAILED".equals(s) || "OCR_UNAVAILABLE".equals(s) && text.ocrAvailable() || "TOO_LARGE".equals(s); default -> !"PROCESSING".equals(s); };
            if (take) { mongo.updateFirst(Query.query(Criteria.where("_id").is(it.getId())), new Update().set("versions." + idx + ".textStatus", "PENDING").unset("versions." + idx + ".textAt"), FileItem.class); n++; }
        }
        FileAudit.log(mongo, c, null, "INDEX_QUEUED", sc + ": " + n + " file(s)");
        return Map.of("queued", n, "scope", sc);
    }

    /** Reads up to {@code max} queued files in this workspace now. */
    public Map<String, Object> runNow(OpsContext.Ctx c, int max) { c.requireManager(); return Map.of("processed", process(c.org(), Math.max(1, Math.min(max, 100)))); }

    /** Reads up to {@code max} queued files. org null means every workspace (the background job). Returns how many were read. */
    public int process(String org, int max) {
        Instant stale = Instant.now().minus(10, ChronoUnit.MINUTES);
        Criteria base = Criteria.where("deleted").is(false); if (org != null) base = base.and("organizationId").is(org);
        for (FileItem it : mongo.find(Query.query(base.and("versions.textStatus").is("PROCESSING")).limit(50), FileItem.class))      // a crashed run left these behind
            for (int i = 0; i < it.getVersions().size(); i++) { FileItem.Ver v = it.getVersions().get(i); if ("PROCESSING".equals(v.getTextStatus()) && (v.getTextAt() == null || v.getTextAt().isBefore(stale))) mongo.updateFirst(Query.query(Criteria.where("_id").is(it.getId()).and("versions." + i + ".textStatus").is("PROCESSING")), new Update().set("versions." + i + ".textStatus", "PENDING"), FileItem.class); }
        int done = 0;
        Criteria pend = Criteria.where("deleted").is(false).and("versions.textStatus").is("PENDING"); if (org != null) pend = pend.and("organizationId").is(org);
        for (FileItem it : mongo.find(Query.query(pend).limit(max), FileItem.class)) {
            for (int i = 0; i < it.getVersions().size(); i++) {
                FileItem.Ver v = it.getVersions().get(i); if (!"PENDING".equals(v.getTextStatus())) continue;
                if (i != it.getVersions().size() - 1) { mongo.updateFirst(Query.query(Criteria.where("_id").is(it.getId()).and("versions." + i + ".textStatus").is("PENDING")), new Update().set("versions." + i + ".textStatus", "SUPERSEDED"), FileItem.class); continue; }
                String p = "versions." + i + ".";
                if (mongo.updateFirst(Query.query(Criteria.where("_id").is(it.getId()).and(p + "textStatus").is("PENDING")), new Update().set(p + "textStatus", "PROCESSING").set(p + "textAt", Instant.now()), FileItem.class).getModifiedCount() == 0) continue;   // another instance took it
                FileText.Result r;
                try (InputStream in = storage.openStream(v.getStoredName())) { r = text.extract(in.readNBytes(FileText.MAX_BYTES + 1), it.getName(), v.getContentType()); }
                catch (IOException e) { r = new FileText.Result("FAILED", null, null); }
                Update u = new Update().set(p + "textStatus", r.status()).set(p + "textAt", Instant.now());
                if (r.method() != null) u.set(p + "textMethod", r.method()); else u.unset(p + "textMethod");
                if (r.text() != null) u.set(p + "text", r.text()); else u.unset(p + "text");
                mongo.updateFirst(Query.query(Criteria.where("_id").is(it.getId()).and(p + "storedName").is(v.getStoredName())), u, FileItem.class);
                done++;
            }
        }
        return done;
    }
}
