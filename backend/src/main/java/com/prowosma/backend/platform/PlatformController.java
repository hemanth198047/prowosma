package com.prowosma.backend.platform;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** /api/platform: platform owners only (except notices, which every signed-in user can read). */
@RestController
@RequestMapping("/api/platform")
public class PlatformController {
    private final PlatformService svc;
    public PlatformController(PlatformService svc) { this.svc = svc; }
    private static String s(Map<String, Object> b, String k) { return b == null || b.get(k) == null ? "" : String.valueOf(b.get(k)).trim(); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return svc.me(a.getName()); }
    @GetMapping("/owners") public List<Map<String, Object>> owners(Authentication a) { return svc.owners(a.getName()); }
    @PostMapping("/owners") public Map<String, Object> addOwner(Authentication a, @RequestBody Map<String, Object> b) { return svc.addOwner(a.getName(), String.valueOf(b.get("email"))); }
    @DeleteMapping("/owners") public void removeOwner(Authentication a, @RequestParam String email) { svc.removeOwner(a.getName(), email); }
    @GetMapping("/notices") public List<Map<String, Object>> notices() { return svc.activeNotices(); }
    @GetMapping("/tenants") public List<Map<String, Object>> tenants(Authentication a, @RequestParam(defaultValue = "") String q) { return svc.tenants(a.getName(), q); }
    @PostMapping("/tenants/{id}/status") public Map<String, Object> status(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.setStatus(a.getName(), id, s(b, "status"), s(b, "reason")); }
    @PostMapping("/tenants/{id}/plan") public Map<String, Object> plan(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.assignPlan(a.getName(), id, s(b, "planKey"), s(b, "trialDays").isEmpty() ? null : Integer.valueOf(s(b, "trialDays")), s(b, "coupon")); }
    @PostMapping("/tenants/{id}/deletion-request") public Map<String, Object> del(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.requestDeletion(a.getName(), id, s(b, "reason")); }
    @GetMapping("/deletions") public List<Map<String, Object>> deletions(Authentication a) { return svc.deletions(a.getName()); }
    @PostMapping("/deletions/{id}/approve") public Map<String, Object> approve(Authentication a, @PathVariable String id) { return svc.decideDeletion(a.getName(), id, true); }
    @PostMapping("/deletions/{id}/reject") public Map<String, Object> reject(Authentication a, @PathVariable String id) { return svc.decideDeletion(a.getName(), id, false); }
    @GetMapping("/deletions/{id}/preview") public Map<String, Object> preview(Authentication a, @PathVariable String id) { return svc.deletionPreview(a.getName(), id); }
    @PostMapping("/deletions/{id}/execute") public Map<String, Object> execute(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.executeDeletion(a.getName(), id, s(b, "confirm")); }
    @GetMapping("/plans") public List<Map<String, Object>> plans(Authentication a) { return svc.plans(a.getName()); }
    @PostMapping("/plans") public Map<String, Object> savePlan(Authentication a, @RequestBody Map<String, Object> b) { return svc.savePlan(a.getName(), b); }
    @GetMapping("/rollouts") public List<Map<String, Object>> rollouts(Authentication a) { return svc.rollouts(a.getName()); }
    @PostMapping("/rollouts") public Map<String, Object> setRollout(Authentication a, @RequestBody Map<String, Object> b) { return svc.setRollout(a.getName(), s(b, "module"), b.get("percent")); }
    @GetMapping("/coupons") public List<Map<String, Object>> coupons(Authentication a) { return svc.coupons(a.getName()); }
    @PostMapping("/coupons") public Map<String, Object> saveCoupon(Authentication a, @RequestBody Map<String, Object> b) { return svc.saveCoupon(a.getName(), b); }
    @GetMapping("/metrics") public Map<String, Object> metrics(Authentication a) { return svc.metrics(a.getName()); }
    @PostMapping("/notices") public Map<String, Object> addNotice(Authentication a, @RequestBody Map<String, Object> b) { return svc.saveNotice(a.getName(), b); }
    @PostMapping("/notices/{id}/end") public Map<String, Object> endNotice(Authentication a, @PathVariable String id) { return svc.endNotice(a.getName(), id); }
    @GetMapping("/audit") public List<Map<String, Object>> audit(Authentication a) { return svc.audit(a.getName()); }
    @GetMapping("/health") public Map<String, Object> health(Authentication a) { return svc.health(a.getName()); }
    @GetMapping("/performance") public Map<String, Object> performance(Authentication a) { return svc.performance(a.getName()); }
    @PostMapping("/benchmark") public Map<String, Object> benchmark(Authentication a) { return svc.benchmark(a.getName()); }
    @GetMapping("/limits") public List<Map<String, String>> limits(Authentication a) { svc.me(a.getName()); return svc.limits(); }
}
