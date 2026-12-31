package com.prowosma.backend.board;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Whiteboards under /api/board. Any workspace member can open a board; who may change it is set per board. */
@RestController
@RequestMapping("/api/board")
public class BoardController {
    private final OpsContext context;
    private final BoardService svc;

    private final BoardLive live;

    public BoardController(OpsContext context, BoardService svc, BoardLive live) { this.context = context; this.svc = svc; this.live = live; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.BOARD); }

    @GetMapping("/boards/{id}/elements/{eid}/image") public ResponseEntity<org.springframework.core.io.InputStreamResource> image(Authentication a, @PathVariable String id, @PathVariable String eid) {
        var d = svc.image(ctx(a), id, eid);
        return ResponseEntity.ok().contentType(org.springframework.http.MediaType.parseMediaType(d.contentType())).contentLength(d.size())
                .header("X-Content-Type-Options", "nosniff").header("Cache-Control", "private, max-age=60").header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(new org.springframework.core.io.InputStreamResource(d.stream()));
    }
    @GetMapping("/live") public Map<String, Object> liveSettings(Authentication a) { return live.settings(ctx(a)); }
    @PutMapping("/live") public Map<String, Object> setLive(Authentication a, @RequestBody Map<String, Object> b) { return live.setEnabled(ctx(a), Boolean.TRUE.equals(b.get("enabled"))); }
    @GetMapping("/boards") public List<Map<String, Object>> list(Authentication a) { return svc.list(ctx(a)); }
    @GetMapping("/templates") public List<Map<String, String>> templates(Authentication a) { ctx(a); return svc.templates().stream().map(t -> Map.of("id", t[0], "name", t[1])).toList(); }
    @PostMapping("/boards") public ResponseEntity<Map<String, Object>> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.create(ctx(a), b)); }
    @GetMapping("/boards/{id}") public Map<String, Object> open(Authentication a, @PathVariable String id) { return svc.open(ctx(a), id); }
    @PutMapping("/boards/{id}") public Map<String, Object> settings(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.settings(ctx(a), id, b); }
    @GetMapping("/boards/{id}/changes") public Map<String, Object> changes(Authentication a, @PathVariable String id, @RequestParam(defaultValue = "0") long since) { return svc.changes(ctx(a), id, since); }
    @PostMapping("/boards/{id}/elements") public ResponseEntity<Map<String, Object>> add(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.addElement(ctx(a), id, b)); }
    @PatchMapping("/boards/{id}/elements/{eid}") public Map<String, Object> change(Authentication a, @PathVariable String id, @PathVariable String eid, @RequestBody Map<String, Object> b) { return svc.changeElement(ctx(a), id, eid, b); }
    @DeleteMapping("/boards/{id}/elements/{eid}") public Map<String, Object> remove(Authentication a, @PathVariable String id, @PathVariable String eid) { return svc.removeElement(ctx(a), id, eid); }
    @PostMapping("/boards/{id}/elements/{eid}/comments") public Map<String, Object> comment(Authentication a, @PathVariable String id, @PathVariable String eid, @RequestBody Map<String, Object> b) { return svc.comment(ctx(a), id, eid, b); }
    @GetMapping("/boards/{id}/comments") public List<Map<String, Object>> comments(Authentication a, @PathVariable String id) { return svc.comments(ctx(a), id); }
    @PostMapping("/comments/{cid}/resolve") public Map<String, Object> resolve(Authentication a, @PathVariable String cid) { return svc.resolveComment(ctx(a), cid); }
    @PostMapping("/boards/{id}/voting") public Map<String, Object> voting(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.votingControl(ctx(a), id, b); }
    @PostMapping("/boards/{id}/vote") public Map<String, Object> vote(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.vote(ctx(a), id, String.valueOf(b.get("elementId"))); }
    @PostMapping("/boards/{id}/timer") public Map<String, Object> timer(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return svc.startTimer(ctx(a), id, b == null ? Map.of() : b); }
    @GetMapping("/boards/{id}/versions") public List<Map<String, Object>> versions(Authentication a, @PathVariable String id) { return svc.snapshots(ctx(a), id); }
    @PostMapping("/boards/{id}/versions") public Map<String, Object> saveVersion(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return svc.snapshot(ctx(a), id, b == null || b.get("label") == null ? null : String.valueOf(b.get("label"))); }
    @PostMapping("/boards/{id}/versions/{sid}/restore") public Map<String, Object> restore(Authentication a, @PathVariable String id, @PathVariable String sid) { return svc.restore(ctx(a), id, sid); }
    @PostMapping("/boards/{id}/elements/{eid}/task") public Map<String, Object> task(Authentication a, @PathVariable String id, @PathVariable String eid) { return svc.toTask(ctx(a), id, eid); }
    @GetMapping("/boards/{id}/export") public Map<String, Object> export(Authentication a, @PathVariable String id) { return svc.export(ctx(a), id); }
}
