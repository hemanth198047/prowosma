package com.prowosma.backend.lowcode;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Low-code apps under /api/lowcode. Managers build and publish; members use published apps within each object's permissions. */
@RestController
@RequestMapping("/api/lowcode")
public class LowCodeController {
    private final OpsContext context;
    private final LowCodeService svc;
    public LowCodeController(OpsContext context, LowCodeService svc) { this.context = context; this.svc = svc; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.LOWCODE); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/apps") public List<Map<String, Object>> apps(Authentication a) { return svc.apps(ctx(a)); }
    @PostMapping("/apps") public ResponseEntity<Map<String, Object>> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.createApp(ctx(a), b)); }
    @PostMapping("/apps/import") public ResponseEntity<Map<String, Object>> imp(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.importApp(ctx(a), b)); }
    @GetMapping("/apps/{id}") public Map<String, Object> get(Authentication a, @PathVariable String id) { return svc.getApp(ctx(a), id); }
    @PutMapping("/apps/{id}/draft") public Map<String, Object> draft(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.saveDraft(ctx(a), id, b); }
    @GetMapping("/apps/{id}/definition") public Map<String, Object> def(Authentication a, @PathVariable String id, @RequestParam(defaultValue = "LIVE") String env) { return svc.definition(ctx(a), id, env); }
    @GetMapping("/apps/{id}/export") public Map<String, Object> export(Authentication a, @PathVariable String id, @RequestParam(defaultValue = "draft") String which) { return svc.export(ctx(a), id, which); }
    @PostMapping("/apps/{id}/publish-request") public Map<String, Object> req(Authentication a, @PathVariable String id) { return svc.requestPublish(ctx(a), id); }
    @PostMapping("/apps/{id}/publish-approve") public Map<String, Object> approve(Authentication a, @PathVariable String id) { return svc.approvePublish(ctx(a), id); }
    @PostMapping("/apps/{id}/publish-reject") public Map<String, Object> reject(Authentication a, @PathVariable String id) { return svc.rejectPublish(ctx(a), id); }
    @GetMapping("/apps/{id}/versions") public List<Map<String, Object>> versions(Authentication a, @PathVariable String id) { return svc.versions(ctx(a), id); }
    @PostMapping("/apps/{id}/rollback/{version}") public Map<String, Object> rollback(Authentication a, @PathVariable String id, @PathVariable int version) { return svc.rollback(ctx(a), id, version); }
    @PostMapping("/apps/{id}/restore/{version}") public Map<String, Object> restore(Authentication a, @PathVariable String id, @PathVariable int version) { return svc.restoreDraft(ctx(a), id, version); }
    @GetMapping("/apps/{id}/records/{object}") public List<Map<String, Object>> list(Authentication a, @PathVariable String id, @PathVariable String object, @RequestParam(defaultValue = "LIVE") String env, @RequestParam(required = false) String view, @RequestParam(required = false) String q) { return svc.list(ctx(a), id, env, object, view, q); }
    @PostMapping("/apps/{id}/records/{object}") public ResponseEntity<Map<String, Object>> add(Authentication a, @PathVariable String id, @PathVariable String object, @RequestParam(defaultValue = "LIVE") String env, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.create(ctx(a), id, env, object, b)); }
    @PutMapping("/apps/{id}/record/{rid}") public Map<String, Object> edit(Authentication a, @PathVariable String id, @PathVariable String rid, @RequestParam(defaultValue = "LIVE") String env, @RequestBody Map<String, Object> b) { return svc.update(ctx(a), id, env, rid, b); }
    @DeleteMapping("/apps/{id}/record/{rid}") public Map<String, Object> del(Authentication a, @PathVariable String id, @PathVariable String rid, @RequestParam(defaultValue = "LIVE") String env) { return svc.delete(ctx(a), id, env, rid); }
    @PostMapping("/apps/{id}/record/{rid}/{action:submit|approve|reject}") public Map<String, Object> approval(Authentication a, @PathVariable String id, @PathVariable String rid, @PathVariable String action, @RequestParam(defaultValue = "LIVE") String env, @RequestBody(required = false) Map<String, Object> b) { return svc.approval(ctx(a), id, env, rid, action, b == null ? null : String.valueOf(b.get("note"))); }
    @GetMapping("/apps/{id}/dashboards/{name}") public List<Map<String, Object>> dash(Authentication a, @PathVariable String id, @PathVariable String name, @RequestParam(defaultValue = "LIVE") String env) { return svc.dashboard(ctx(a), id, env, name); }
    @GetMapping("/notifications") public List<Map<String, Object>> notes(Authentication a) { return svc.myNotifications(ctx(a)); }
    @PostMapping("/apps/{id}/preview-formula") public Map<String, Object> preview(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.previewFormula(ctx(a), id, b); }
    @PostMapping("/try-expression") public Map<String, Object> tryIt(Authentication a, @RequestBody Map<String, Object> b) { ctx(a); return svc.tryExpression(b); }
}
