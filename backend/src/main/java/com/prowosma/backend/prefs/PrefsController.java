package com.prowosma.backend.prefs;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/prefs")
public class PrefsController {
    private final OpsContext context;
    private final PrefsService svc;
    public PrefsController(OpsContext context, PrefsService svc) { this.context = context; this.svc = svc; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.PREFS); }
    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/settings") public Map<String, Object> settings(Authentication a) { return svc.settings(ctx(a)); }
    @PutMapping("/settings") public Map<String, Object> save(Authentication a, @RequestBody Map<String, Object> b) { return svc.save(ctx(a), b); }
    @GetMapping("/translations/{lang}") public Map<String, String> bundle(Authentication a, @PathVariable String lang) { return svc.bundle(ctx(a), lang); }
    @PutMapping("/translations/{lang}") public Map<String, Object> set(Authentication a, @PathVariable String lang, @RequestBody Map<String, Object> b) { return svc.setText(ctx(a), lang, String.valueOf(b.get("key")), b.get("value") == null ? null : String.valueOf(b.get("value"))); }
    @DeleteMapping("/translations/{lang}/{key}") public Map<String, Object> clear(Authentication a, @PathVariable String lang, @PathVariable String key) { return svc.clearText(ctx(a), lang, key); }
}
