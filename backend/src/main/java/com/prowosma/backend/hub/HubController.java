package com.prowosma.backend.hub;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/hub")
public class HubController {
    private final OpsContext context;
    private final HubService svc;
    public HubController(OpsContext context, HubService svc) { this.context = context; this.svc = svc; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.HUB); }
    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/providers") public List<Map<String, Object>> providers(Authentication a) { return svc.catalogue(ctx(a)); }
    @GetMapping("/providers/{key}/guide") public Map<String, Object> guide(Authentication a, @PathVariable String key) { ctx(a); return svc.guide(key); }
    @PutMapping("/providers/{key}") public Map<String, Object> configure(Authentication a, @PathVariable String key, @RequestBody Map<String, Object> b) { return svc.configure(ctx(a), key, b); }
    @PostMapping("/providers/{key}/test") public Map<String, Object> test(Authentication a, @PathVariable String key) { return svc.test(ctx(a), key); }
    @PostMapping("/providers/{key}/disconnect") public Map<String, Object> disconnect(Authentication a, @PathVariable String key) { return svc.disconnect(ctx(a), key); }
    @GetMapping("/logs") public List<Map<String, Object>> logs(Authentication a, @RequestParam(required = false) String provider) { return svc.logs(ctx(a), provider); }
}
