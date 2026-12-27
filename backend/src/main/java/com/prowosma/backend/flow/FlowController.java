package com.prowosma.backend.flow;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/flows")
public class FlowController {
    private final OpsContext context;
    private final FlowService svc;
    public FlowController(OpsContext context, FlowService svc) { this.context = context; this.svc = svc; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.FLOWS); }
    private static String s(Map<String, Object> b, String k) { return b == null || b.get(k) == null ? null : String.valueOf(b.get(k)); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/definitions") public List<Map<String, Object>> defs(Authentication a) { ctx(a); return svc.definitions(); }
    @GetMapping("/limits") public List<Map<String, String>> limits(Authentication a) { ctx(a); return svc.limits(); }
    @GetMapping("/instances") public List<Map<String, Object>> list(Authentication a, @RequestParam(required = false) String type, @RequestParam(required = false) String status) { return svc.list(ctx(a), type, status); }
    @PostMapping("/instances") public ResponseEntity<Map<String, Object>> start(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.start(ctx(a), b)); }
    @GetMapping("/instances/{id}") public Map<String, Object> get(Authentication a, @PathVariable String id) { return svc.get(ctx(a), id); }
    @PostMapping("/instances/{id}/steps/{index}") public Map<String, Object> step(Authentication a, @PathVariable String id, @PathVariable int index, @RequestBody(required = false) Map<String, Object> b) { return svc.step(ctx(a), id, index, b != null && Boolean.TRUE.equals(b.get("skip")), s(b, "note"), s(b, "link"), b != null && Boolean.TRUE.equals(b.get("override"))); }
    @PutMapping("/instances/{id}/refs") public Map<String, Object> refs(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.setRefs(ctx(a), id, b); }
    @GetMapping("/instances/{id}/checks") public Map<String, Object> checks(Authentication a, @PathVariable String id) { return svc.checks(ctx(a), id); }
    @PostMapping("/instances/{id}/sync") public Map<String, Object> sync(Authentication a, @PathVariable String id) { return svc.sync(ctx(a), id); }
    @GetMapping("/records") public List<FlowLinks.Option> records(Authentication a, @RequestParam String kind, @RequestParam(required = false) String q) { return svc.options(ctx(a), kind, q); }
    @PostMapping("/instances/{id}/cancel") public Map<String, Object> cancel(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.cancel(ctx(a), id, s(b, "reason")); }
    @PostMapping("/bridges/order-to-delivery/{orderId}") public Map<String, Object> o2d(Authentication a, @PathVariable String orderId, @RequestBody Map<String, Object> b) { return svc.orderToDelivery(ctx(a), orderId, b); }
    @PostMapping("/bridges/incident-to-bug/{incidentId}") public Map<String, Object> i2b(Authentication a, @PathVariable String incidentId, @RequestBody Map<String, Object> b) { return svc.incidentToBug(ctx(a), incidentId, s(b, "projectId")); }
    @GetMapping("/bridges") public List<Map<String, Object>> bridges(Authentication a) { return svc.bridges(ctx(a)); }
}
