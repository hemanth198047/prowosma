package com.prowosma.backend.crm.web;

import com.prowosma.backend.crm.app.*;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.model.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Service desk extras under /api/crm/desk, and the customer-facing form and feedback links under /api/public/crm/desk. */
@RestController
public class CrmDeskPlusController {
    private final CrmContext context;
    private final CrmDeskPlus plus;
    public CrmDeskPlusController(CrmContext context, CrmDeskPlus plus) { this.context = context; this.plus = plus; }
    private CrmContext.Ctx ctx(Authentication a) { return context.of(a.getName()); }

    @GetMapping("/api/crm/desk/config") public CrmDeskConfig config(Authentication a) { return plus.config(ctx(a).org()); }
    @PutMapping("/api/crm/desk/config") public CrmDeskConfig saveConfig(Authentication a, @RequestBody Map<String, Object> b) { return plus.saveConfig(ctx(a), b); }
    @GetMapping("/api/crm/desk/canned") public List<CrmCanned> canned(Authentication a) { return plus.canned(ctx(a)); }
    @PostMapping("/api/crm/desk/canned") public ResponseEntity<CrmCanned> createCanned(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(plus.saveCanned(ctx(a), null, b)); }
    @PutMapping("/api/crm/desk/canned/{id}") public CrmCanned updateCanned(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return plus.saveCanned(ctx(a), id, b); }
    @DeleteMapping("/api/crm/desk/canned/{id}") public ResponseEntity<Void> deleteCanned(Authentication a, @PathVariable String id) { plus.deleteCanned(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/api/crm/desk/canned/{id}/render") public Map<String, Object> render(Authentication a, @PathVariable String id, @RequestParam String ticketId) { return plus.renderCanned(ctx(a), id, ticketId); }
    @PostMapping("/api/crm/desk/tickets/{id}/merge") public CrmTicket merge(Authentication a, @PathVariable String id, @RequestBody Map<String, String> b) { return plus.merge(ctx(a), id, b.get("targetId") == null ? "" : b.get("targetId")); }
    @PostMapping("/api/crm/desk/tickets/{id}/split") public ResponseEntity<CrmTicket> split(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(plus.split(ctx(a), id, b)); }
    @GetMapping("/api/crm/desk/tickets/{id}/children") public List<CrmTicket> children(Authentication a, @PathVariable String id) { return plus.children(ctx(a), id); }
    @PostMapping("/api/crm/desk/tickets/{id}/csat-link") public Map<String, Object> csatLink(Authentication a, @PathVariable String id) { return plus.csatLink(ctx(a), id); }
    @GetMapping("/api/crm/desk/analytics") public Map<String, Object> analytics(Authentication a, @RequestParam(defaultValue = "30") int days) { return plus.analytics(ctx(a), days); }

    // ── no sign-in: the key or token in the path is the credential ──
    @GetMapping("/api/public/crm/desk/csat/{token}") public Map<String, Object> csatView(@PathVariable String token) { return plus.csatView(token); }
    @PostMapping("/api/public/crm/desk/csat/{token}") public Map<String, Object> csatAnswer(@PathVariable String token, @RequestBody Map<String, Object> b) { return plus.csatAnswer(token, b); }
    @PostMapping("/api/public/crm/desk/web/{key}") public ResponseEntity<Map<String, Object>> web(@PathVariable String key, @RequestBody Map<String, Object> b, HttpServletRequest req) { return ResponseEntity.status(HttpStatus.CREATED).body(plus.webSubmit(key, b, req.getRemoteAddr())); }

    @ExceptionHandler(CrmException.class)
    public ResponseEntity<Map<String, Object>> onCrm(CrmException e) {
        Map<String, Object> body = new LinkedHashMap<>(e.getDetail());
        body.put("code", e.getCode()); body.put("message", e.getMessage());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
