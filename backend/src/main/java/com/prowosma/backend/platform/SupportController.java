package com.prowosma.backend.platform;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** /api/support: a workspace's own tickets. /api/platform/support: the platform team's view of every ticket. */
@RestController
public class SupportController {
    private final SupportService svc;
    public SupportController(SupportService svc) { this.svc = svc; }
    private static String s(Map<String, Object> b, String k) { return b == null || b.get(k) == null ? "" : String.valueOf(b.get(k)); }

    @PostMapping("/api/support/tickets") public Map<String, Object> raise(Authentication a, @RequestBody Map<String, Object> b) { return svc.raise(a.getName(), b); }
    @GetMapping("/api/support/tickets") public List<Map<String, Object>> mine(Authentication a) { return svc.mine(a.getName()); }
    @GetMapping("/api/support/tickets/{id}") public Map<String, Object> mineGet(Authentication a, @PathVariable String id) { return svc.mineGet(a.getName(), id); }
    @PostMapping("/api/support/tickets/{id}/reply") public Map<String, Object> reply(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.customerReply(a.getName(), id, s(b, "message")); }
    @PostMapping("/api/support/tickets/{id}/close") public Map<String, Object> close(Authentication a, @PathVariable String id) { return svc.customerClose(a.getName(), id); }

    @GetMapping("/api/platform/support") public List<Map<String, Object>> all(Authentication a, @RequestParam(defaultValue = "") String status) { return svc.all(a.getName(), status); }
    @GetMapping("/api/platform/support/{id}") public Map<String, Object> get(Authentication a, @PathVariable String id) { return svc.get(a.getName(), id); }
    @PostMapping("/api/platform/support/{id}/reply") public Map<String, Object> staffReply(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.staffReply(a.getName(), id, s(b, "message"), Boolean.TRUE.equals(b.get("internal"))); }
    @PostMapping("/api/platform/support/{id}/assign") public Map<String, Object> assign(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.assign(a.getName(), id, s(b, "assignee")); }
    @PostMapping("/api/platform/support/{id}/priority") public Map<String, Object> priority(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.setPriority(a.getName(), id, s(b, "priority")); }
    @PostMapping("/api/platform/support/{id}/status") public Map<String, Object> status(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.setStatus(a.getName(), id, s(b, "status")); }
}
