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

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** The file library under /api/files, and the open share-link routes under /api/public/files. */
@RestController
public class FilesController {
    private final OpsContext context;
    private final FilesService files;

    public FilesController(OpsContext context, FilesService files) { this.context = context; this.files = files; }

    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), FilesService.MODULE); }
    private static String s(Map<String, Object> b, String k) { return b == null || b.get(k) == null ? null : String.valueOf(b.get(k)); }

    private static ResponseEntity<InputStreamResource> send(FilesService.Download d) {
        MediaType type;
        try { type = d.inline() ? MediaType.parseMediaType(d.contentType()) : MediaType.APPLICATION_OCTET_STREAM; } catch (RuntimeException e) { type = MediaType.APPLICATION_OCTET_STREAM; }
        return ResponseEntity.ok().contentType(type).contentLength(d.size())
                .header(HttpHeaders.CONTENT_DISPOSITION, (d.inline() ? ContentDisposition.inline() : ContentDisposition.attachment()).filename(d.name(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff").header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(new InputStreamResource(d.stream()));
    }

    @GetMapping("/api/files/me") public Map<String, Object> me(Authentication a) { var c = ctx(a); return Map.of("manager", c.manager(), "email", c.email()); }
    @GetMapping("/api/files/folders") public List<Map<String, Object>> folders(Authentication a, @RequestParam(required = false) String parentId) { return files.folders(ctx(a), parentId); }
    @PostMapping("/api/files/folders") public ResponseEntity<Map<String, Object>> createFolder(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(files.createFolder(ctx(a), s(b, "parentId"), s(b, "name"), s(b, "visibility"), s(b, "projectId"))); }
    @PutMapping("/api/files/folders/{id}") public Map<String, Object> renameFolder(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return files.renameFolder(ctx(a), id, s(b, "name")); }
    @PostMapping("/api/files/folders/{id}/move") public Map<String, Object> moveFolder(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return files.moveFolder(ctx(a), id, s(b, "parentId")); }
    @SuppressWarnings("unchecked")
    @PutMapping("/api/files/folders/{id}/sharing") public Map<String, Object> shareFolder(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) {
        return files.shareFolder(ctx(a), id, s(b, "visibility"), b.get("acl") instanceof Map<?, ?> m ? (Map<String, String>) m : null, b.get("inherit") instanceof Boolean x ? x : null);
    }
    @DeleteMapping("/api/files/folders/{id}") public ResponseEntity<Void> trashFolder(Authentication a, @PathVariable String id) { files.trashFolder(ctx(a), id); return ResponseEntity.noContent().build(); }

    @GetMapping("/api/files/items") public List<Map<String, Object>> items(Authentication a, @RequestParam(required = false) String folderId) { return files.files(ctx(a), folderId); }
    @GetMapping("/api/files/items/{id}") public Map<String, Object> item(Authentication a, @PathVariable String id) { return files.file(ctx(a), id); }
    @PostMapping(value = "/api/files/items", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> upload(Authentication a, @RequestPart("file") MultipartFile file, @RequestParam(required = false) String folderId, @RequestParam(required = false) String description, @RequestParam(required = false) String category, @RequestParam(required = false) List<String> tags) {
        return ResponseEntity.status(201).body(files.upload(ctx(a), file, folderId, description, category, tags));
    }
    @PostMapping(value = "/api/files/items/{id}/versions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> newVersion(Authentication a, @PathVariable String id, @RequestPart("file") MultipartFile file, @RequestParam(required = false) String note) { return files.newVersion(ctx(a), id, file, note); }
    @PostMapping("/api/files/items/{id}/versions/{n}/restore") public Map<String, Object> restoreVersion(Authentication a, @PathVariable String id, @PathVariable int n) { return files.restoreVersion(ctx(a), id, n); }
    @PutMapping("/api/files/items/{id}") public Map<String, Object> edit(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return files.edit(ctx(a), id, b); }
    @GetMapping("/api/files/items/{id}/download") public ResponseEntity<InputStreamResource> download(Authentication a, @PathVariable String id, @RequestParam(required = false) Integer version, @RequestParam(defaultValue = "false") boolean inline) { return send(files.download(ctx(a), id, version, inline)); }
    @PostMapping("/api/files/items/{id}/checkout") public Map<String, Object> checkOut(Authentication a, @PathVariable String id) { return files.checkOut(ctx(a), id); }
    @PostMapping(value = "/api/files/items/{id}/checkin", consumes = {MediaType.MULTIPART_FORM_DATA_VALUE, MediaType.ALL_VALUE})
    public Map<String, Object> checkIn(Authentication a, @PathVariable String id, @RequestPart(value = "file", required = false) MultipartFile file, @RequestParam(required = false) String note) { return files.checkIn(ctx(a), id, file, note); }
    @DeleteMapping("/api/files/items/{id}") public ResponseEntity<Void> trash(Authentication a, @PathVariable String id) { files.trash(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/api/files/search") public List<Map<String, Object>> search(Authentication a, @RequestParam(required = false) String q, @RequestParam(required = false) String tag, @RequestParam(required = false) String category) { return files.search(ctx(a), q, tag, category); }
    @GetMapping("/api/files/expiring") public List<Map<String, Object>> expiring(Authentication a, @RequestParam(defaultValue = "30") int days) { return files.expiring(ctx(a), days); }
    @GetMapping("/api/files/bin") public List<Map<String, Object>> bin(Authentication a) { return files.bin(ctx(a)); }
    @PostMapping("/api/files/bin/{id}/restore") public Map<String, Object> restore(Authentication a, @PathVariable String id) { return files.restore(ctx(a), id); }
    @DeleteMapping("/api/files/bin/{id}") public ResponseEntity<Void> purge(Authentication a, @PathVariable String id) { files.purge(ctx(a), id); return ResponseEntity.noContent().build(); }
    @PutMapping("/api/files/items/{id}/hold") public Map<String, Object> hold(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return files.setHold(ctx(a), id, Boolean.TRUE.equals(b.get("hold")), s(b, "reason")); }
    @PutMapping("/api/files/items/{id}/retention") public Map<String, Object> retention(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return files.setRetention(ctx(a), id, s(b, "until")); }
    @GetMapping("/api/files/analytics") public Map<String, Object> analytics(Authentication a) { return files.analytics(ctx(a)); }

    @PostMapping("/api/files/items/{id}/shares") public ResponseEntity<Map<String, Object>> share(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) {
        Integer days = b.get("days") instanceof Number n ? n.intValue() : null; Integer max = b.get("maxDownloads") instanceof Number n ? n.intValue() : null;
        return ResponseEntity.status(201).body(files.createShare(ctx(a), id, days, s(b, "password"), max));
    }
    @GetMapping("/api/files/items/{id}/shares") public List<Map<String, Object>> shares(Authentication a, @PathVariable String id) { return files.shares(ctx(a), id); }
    @DeleteMapping("/api/files/shares/{id}") public ResponseEntity<Void> revoke(Authentication a, @PathVariable String id) { files.revokeShare(ctx(a), id); return ResponseEntity.noContent().build(); }

    @GetMapping("/api/public/files/{token}") public Map<String, Object> publicInfo(@PathVariable String token) { return files.publicInfo(token); }
    @PostMapping("/api/public/files/{token}/download") public ResponseEntity<InputStreamResource> publicDownload(@PathVariable String token, @RequestBody(required = false) Map<String, Object> b) { return send(files.publicDownload(token, s(b, "password"))); }
}
