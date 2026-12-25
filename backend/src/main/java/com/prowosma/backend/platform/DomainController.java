package com.prowosma.backend.platform;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** /api/domains: the workspace owner's custom domains. /api/public/domain-lookup: what a visitor on a verified domain is shown. */
@RestController
public class DomainController {
    private final DomainService svc;
    public DomainController(DomainService svc) { this.svc = svc; }
    private static String s(Map<String, Object> b, String k) { return b == null || b.get(k) == null ? "" : String.valueOf(b.get(k)); }

    @GetMapping("/api/domains") public List<Map<String, Object>> list(Authentication a) { return svc.list(a.getName()); }
    @PostMapping("/api/domains") public Map<String, Object> claim(Authentication a, @RequestBody Map<String, Object> b) { return svc.claim(a.getName(), s(b, "domain")); }
    @PostMapping("/api/domains/verify") public Map<String, Object> verify(Authentication a, @RequestBody Map<String, Object> b) { return svc.verify(a.getName(), s(b, "domain")); }
    @PostMapping("/api/domains/landing") public Map<String, Object> landing(Authentication a, @RequestBody Map<String, Object> b) { return svc.setLanding(a.getName(), s(b, "domain"), s(b, "kind"), s(b, "key")); }
    @DeleteMapping("/api/domains") public void remove(Authentication a, @RequestParam String domain) { svc.remove(a.getName(), domain); }
    @GetMapping("/api/public/domain-lookup") public Map<String, Object> lookup(@RequestParam String host) { return svc.lookup(host); }
}
