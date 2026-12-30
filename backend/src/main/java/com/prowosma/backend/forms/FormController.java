package com.prowosma.backend.forms;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Forms under /api/forms (workspace members) and /api/public/forms (anyone with a public form's key). */
@RestController
public class FormController {
    private final OpsContext context;
    private final FormService svc;

    private final com.prowosma.backend.config.ClientIpResolver ips;
    public FormController(OpsContext context, FormService svc, com.prowosma.backend.config.ClientIpResolver ips) { this.context = context; this.svc = svc; this.ips = ips; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.FORMS); }

    @GetMapping("/api/forms/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/api/forms") public List<Map<String, Object>> list(Authentication a) { return svc.list(ctx(a)); }
    @GetMapping("/api/forms/templates") public List<Map<String, Object>> templates(Authentication a) { ctx(a); return svc.templates(); }
    @PostMapping("/api/forms") public ResponseEntity<Map<String, Object>> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.save(ctx(a), null, b)); }
    @PutMapping("/api/forms/{id}") public Map<String, Object> edit(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.save(ctx(a), id, b); }
    @PostMapping("/api/forms/{id}/publish") public Map<String, Object> publish(Authentication a, @PathVariable String id) { return svc.publish(ctx(a), id, true); }
    @PostMapping("/api/forms/{id}/close") public Map<String, Object> close(Authentication a, @PathVariable String id) { return svc.publish(ctx(a), id, false); }
    @PostMapping("/api/forms/{id}/copy") public ResponseEntity<Map<String, Object>> copy(Authentication a, @PathVariable String id) { return ResponseEntity.status(201).body(svc.copy(ctx(a), id)); }
    @GetMapping("/api/forms/{id}/fill") public Map<String, Object> fill(Authentication a, @PathVariable String id) { return svc.fillForm(ctx(a), id); }
    @PostMapping("/api/forms/{id}/submit") public Map<String, Object> submit(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.submitPrivate(ctx(a), id, b); }
    @PostMapping("/api/forms/{id}/draft") public Map<String, Object> draft(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.saveDraftPrivate(ctx(a), id, b); }
    @GetMapping("/api/forms/{id}/draft/{code}") public Map<String, Object> resume(Authentication a, @PathVariable String id, @PathVariable String code) { ctx(a); return svc.resume(id, code); }
    @GetMapping("/api/forms/{id}/responses") public List<Map<String, Object>> responses(Authentication a, @PathVariable String id, @RequestParam(required = false) String status) { return svc.responses(ctx(a), id, status); }
    @PostMapping("/api/forms/responses/{rid}/approve") public Map<String, Object> approve(Authentication a, @PathVariable String rid) { return svc.decide(ctx(a), rid, true, null); }
    @PostMapping("/api/forms/responses/{rid}/reject") public Map<String, Object> reject(Authentication a, @PathVariable String rid, @RequestBody(required = false) Map<String, Object> b) { return svc.decide(ctx(a), rid, false, b == null || b.get("note") == null ? null : String.valueOf(b.get("note"))); }
    @PostMapping("/api/forms/responses/{rid}/convert/{target}") public Map<String, Object> convert(Authentication a, @PathVariable String rid, @PathVariable String target) { return svc.convert(ctx(a), rid, target.toUpperCase()); }
    @GetMapping("/api/forms/{id}/analytics") public Map<String, Object> analytics(Authentication a, @PathVariable String id) { return svc.analytics(ctx(a), id); }
    @GetMapping(value = "/api/forms/{id}/export.csv", produces = MediaType.TEXT_PLAIN_VALUE)
    public void export(Authentication a, @PathVariable String id, jakarta.servlet.http.HttpServletResponse response) throws java.io.IOException {
        response.setContentType("text/plain"); response.setCharacterEncoding("UTF-8");
        java.io.Writer w = response.getWriter(); svc.exportCsv(ctx(a), id, w); w.flush();
    }

    // no sign-in: the random key in the link is the only way in
    @GetMapping("/api/public/forms/{key}") public Map<String, Object> publicForm(@PathVariable String key) { return svc.publicForm(key); }
    @PostMapping("/api/public/forms/{key}/submit") public Map<String, Object> publicSubmit(@PathVariable String key, @RequestBody Map<String, Object> b, jakarta.servlet.http.HttpServletRequest req) { return svc.submitPublic(key, b, ips.of(req)); }
    @GetMapping("/api/public/forms/{key}/challenge") public Map<String, Object> publicChallenge(@PathVariable String key) { return Map.of("challenge", svc.challenge(key)); }
    @PostMapping(value = "/api/public/forms/{key}/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE) public Map<String, Object> publicUpload(@PathVariable String key, @RequestParam("file") org.springframework.web.multipart.MultipartFile file, jakarta.servlet.http.HttpServletRequest req) throws java.io.IOException { return svc.publicUpload(key, file.getOriginalFilename(), file.getBytes(), ips.of(req)); }
    @GetMapping("/api/forms/responses/{rid}/files/{uploadId}") public ResponseEntity<byte[]> openFile(Authentication a, @PathVariable String rid, @PathVariable String uploadId) { org.bson.Document u = svc.openFile(ctx(a), rid, uploadId); return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"" + u.getString("name") + "\"").header("X-Content-Type-Options", "nosniff").contentType(MediaType.APPLICATION_OCTET_STREAM).body(((org.bson.types.Binary) u.get("data")).getData()); }
    @PostMapping("/api/public/forms/{key}/draft") public Map<String, Object> publicDraft(@PathVariable String key, @RequestBody Map<String, Object> b) { return svc.saveDraftPublic(key, b); }
    @GetMapping("/api/public/forms/{key}/draft/{code}") public Map<String, Object> publicResume(@PathVariable String key, @PathVariable String code) { return svc.resume(svc.publicFormId(key), code); }
}
