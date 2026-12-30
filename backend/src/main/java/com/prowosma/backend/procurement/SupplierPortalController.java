package com.prowosma.backend.procurement;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * The supplier portal. Public in the Spring Security sense (suppliers have no staff login) but every call except accept and login needs a portal session token in X-Supplier-Token.
 * Nothing here reads the staff login, so a staff token gets nothing extra, and a portal token is useless on any other endpoint.
 */
@RestController
@RequestMapping("/api/public/supplier-portal")
public class SupplierPortalController {
    private final PrcPortal portal;
    public SupplierPortalController(PrcPortal portal) { this.portal = portal; }
    private static String s(Map<String, Object> b, String k) { return b == null || b.get(k) == null ? "" : String.valueOf(b.get(k)).trim(); }

    @PostMapping("/accept") public Map<String, Object> accept(@RequestBody Map<String, Object> b) { return portal.accept(s(b, "org"), s(b, "invite"), s(b, "password")); }
    @PostMapping("/login") public Map<String, Object> login(@RequestBody Map<String, Object> b) { return portal.login(s(b, "org"), s(b, "email"), s(b, "password"), s(b, "code")); }
    @PostMapping("/logout") public ResponseEntity<Void> logout(@RequestHeader(value = "X-Supplier-Token", required = false) String t) { portal.logout(t); return ResponseEntity.noContent().build(); }
    @GetMapping("/me") public Map<String, Object> me(@RequestHeader(value = "X-Supplier-Token", required = false) String t) { return portal.me(portal.who(t, true)); }
    @PostMapping("/mfa/setup") public Map<String, Object> mfaSetup(@RequestHeader(value = "X-Supplier-Token", required = false) String t) { return portal.mfaSetup(portal.who(t, true)); }
    @PostMapping("/mfa/enable") public Map<String, Object> mfaEnable(@RequestHeader(value = "X-Supplier-Token", required = false) String t, @RequestBody Map<String, Object> b) { return portal.mfaEnable(portal.who(t, true), s(b, "code")); }
    @GetMapping("/rfqs") public List<Map<String, Object>> rfqs(@RequestHeader(value = "X-Supplier-Token", required = false) String t) { return portal.rfqs(portal.who(t, false)); }
    @GetMapping("/rfqs/{id}") public Map<String, Object> rfq(@RequestHeader(value = "X-Supplier-Token", required = false) String t, @PathVariable String id) { return portal.rfq(portal.who(t, false), id); }
    @PostMapping("/rfqs/{id}/quote") public Map<String, Object> quote(@RequestHeader(value = "X-Supplier-Token", required = false) String t, @PathVariable String id, @RequestBody Map<String, Object> b) { return portal.quote(portal.who(t, false), id, b); }
    @GetMapping("/orders") public List<Map<String, Object>> orders(@RequestHeader(value = "X-Supplier-Token", required = false) String t) { return portal.orders(portal.who(t, false)); }
    @GetMapping("/orders/{id}") public Map<String, Object> order(@RequestHeader(value = "X-Supplier-Token", required = false) String t, @PathVariable String id) { return portal.order(portal.who(t, false), id); }
}
