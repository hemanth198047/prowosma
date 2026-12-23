package com.prowosma.backend.command;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/command")
public class CommandController {
    private final OpsContext context;
    private final CommandService svc;
    public CommandController(OpsContext context, CommandService svc) { this.context = context; this.svc = svc; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.COMMAND); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @PostMapping("/setup/recommend") public Map<String, Object> recommend(Authentication a, @RequestBody Map<String, Object> b) { return svc.recommend(ctx(a), b); }
    @PostMapping("/setup/apply") public Map<String, Object> apply(Authentication a, @RequestBody Map<String, Object> b) { return svc.apply(ctx(a), b); }
    @PostMapping("/setup/{id}/undo") public Map<String, Object> undo(Authentication a, @PathVariable String id) { return svc.undo(ctx(a), id); }
    @GetMapping("/setup") public List<Map<String, Object>> setups(Authentication a) { return svc.setups(ctx(a)); }
    @GetMapping("/attention") public Map<String, Object> attention(Authentication a) { return svc.attention(ctx(a)); }
    @GetMapping("/health") public Map<String, Object> health(Authentication a) { return svc.health(ctx(a)); }
    @GetMapping("/briefing") public Map<String, Object> briefing(Authentication a) { return svc.briefing(ctx(a)); }
    @GetMapping("/decisions") public List<Map<String, Object>> decisions(Authentication a, @RequestParam(required = false) String q) { return svc.decisions(ctx(a), q); }
    @PostMapping("/decisions") public ResponseEntity<Map<String, Object>> addDecision(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.addDecision(ctx(a), b)); }
    @GetMapping("/feedback") public List<Map<String, Object>> feedback(Authentication a) { return svc.feedback(ctx(a)); }
    @PostMapping("/feedback") public ResponseEntity<Map<String, Object>> addFeedback(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.addFeedback(ctx(a), b)); }
    @PostMapping("/feedback/{id}/triage") public Map<String, Object> triage(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.triage(ctx(a), id, String.valueOf(b.get("status")), b.get("reply") == null ? null : String.valueOf(b.get("reply"))); }
    @GetMapping("/timeline") public List<Map<String, Object>> timeline(Authentication a, @RequestParam String type, @RequestParam String id) { return svc.timeline(ctx(a), type, id); }
    @GetMapping("/activity") public List<Map<String, Object>> activity(Authentication a, @RequestParam(defaultValue = "100") int limit) { return svc.recentActivity(ctx(a), limit); }
    @GetMapping("/explain") public Map<String, Object> explain(@RequestParam(required = false) String term) { return svc.explain(term); }
    @GetMapping("/not-built") public List<Map<String, String>> notBuilt() { return svc.notBuilt(); }
}
