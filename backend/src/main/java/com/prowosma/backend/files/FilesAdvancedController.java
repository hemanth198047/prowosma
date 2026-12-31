package com.prowosma.backend.files;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

/** Content search status, conversion, backup and restore, and approvals and acceptances for the file library. */
@RestController
public class FilesAdvancedController {
    private final OpsContext context; private final FileIndexing indexing; private final FileConvert convert; private final FileBackup backup; private final FileApprovals approvals; private final org.springframework.data.mongodb.core.MongoTemplate mongo; private final FilesService files;
    public FilesAdvancedController(OpsContext context, FileIndexing indexing, FileConvert convert, FileBackup backup, FileApprovals approvals, org.springframework.data.mongodb.core.MongoTemplate mongo, FilesService files) { this.context = context; this.indexing = indexing; this.convert = convert; this.backup = backup; this.approvals = approvals; this.mongo = mongo; this.files = files; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), FilesService.MODULE); }
    private static String s(Map<String, Object> b, String k) { return b == null || b.get(k) == null ? null : String.valueOf(b.get(k)); }

    @GetMapping("/api/files/capabilities") public Map<String, Object> capabilities(Authentication a) { ctx(a); return indexing.capabilities(); }
    @GetMapping("/api/files/index") public Map<String, Object> indexStatus(Authentication a) { return indexing.status(ctx(a)); }
    @PostMapping("/api/files/index/queue") public Map<String, Object> indexQueue(Authentication a, @RequestBody(required = false) Map<String, Object> b) { return indexing.queue(ctx(a), s(b, "scope")); }
    @PostMapping("/api/files/index/run") public Map<String, Object> indexRun(Authentication a, @RequestBody(required = false) Map<String, Object> b) { int n = 25; try { if (s(b, "max") != null) n = Integer.parseInt(s(b, "max")); } catch (NumberFormatException ignored) { /* default */ } return indexing.runNow(ctx(a), n); }

    @GetMapping("/api/files/items/{id}/conversions") public Map<String, Object> targets(Authentication a, @PathVariable String id) { var c = ctx(a); return Map.of("targets", FileConvert.targets(files.requireItem(c, id, 1).getName()), "officeAvailable", FileConvert.officeAvailable()); }
    @PostMapping("/api/files/items/{id}/convert") public ResponseEntity<Map<String, Object>> convert(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) {
        Integer v = null; try { if (s(b, "version") != null) v = Integer.parseInt(s(b, "version")); } catch (NumberFormatException ignored) { /* current */ }
        return ResponseEntity.status(201).body(convert.convert(ctx(a), id, s(b, "to"), v)); }

    @GetMapping("/api/files/backup") public ResponseEntity<InputStreamResource> export(Authentication a) throws IOException {
        FileBackup.Archive z = backup.export(ctx(a));
        InputStream in = new FilterInputStream(Files.newInputStream(z.path())) { @Override public void close() throws IOException { try { super.close(); } finally { Files.deleteIfExists(z.path()); } } };
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip")).contentLength(z.size()).header("X-Backup-Sha256", z.sha256())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("files-backup-" + java.time.LocalDate.now() + ".zip").build().toString())
                .header("X-Content-Type-Options", "nosniff").header(HttpHeaders.CACHE_CONTROL, "private, no-store").body(new InputStreamResource(in));
    }
    @PostMapping(value = "/api/files/restore", consumes = MediaType.MULTIPART_FORM_DATA_VALUE) public ResponseEntity<Map<String, Object>> restore(Authentication a, @RequestPart("file") MultipartFile file) { return ResponseEntity.status(201).body(backup.restore(ctx(a), file)); }
    @GetMapping("/api/files/backups") public List<Map<String, Object>> backups(Authentication a) { return backup.history(ctx(a)); }

    @PostMapping("/api/files/items/{id}/approvals") public ResponseEntity<Map<String, Object>> request(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(approvals.request(ctx(a), id, b)); }
    @GetMapping("/api/files/items/{id}/approvals") public List<Map<String, Object>> forFile(Authentication a, @PathVariable String id) { return approvals.forFile(ctx(a), id); }
    @GetMapping("/api/files/approvals/mine") public List<Map<String, Object>> mine(Authentication a) { return approvals.mine(ctx(a)); }
    @PostMapping("/api/files/approvals/{id}/respond") public Map<String, Object> respond(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return approvals.respond(ctx(a), id, b); }
    @PostMapping("/api/files/approvals/{id}/cancel") public Map<String, Object> cancel(Authentication a, @PathVariable String id) { return approvals.cancel(ctx(a), id); }

    @GetMapping("/api/files/audit") public List<Map<String, Object>> audit(Authentication a, @RequestParam(required = false) String fileId) { var c = ctx(a); c.requireManager(); return FileAudit.list(mongo, c, fileId); }

}
