package com.prowosma.backend.hr.web;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.payroll.HrDeclRules;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Declaration rules from official text, their acceptance, and the declaration-to-payroll reconciliation (PAY-017). */
@RestController
@RequestMapping("/api/hr/payroll/declaration-rules")
public class HrDeclRuleController {
    private final HrContext context;
    private final HrDeclRules svc;

    public HrDeclRuleController(HrContext context, HrDeclRules svc) { this.context = context; this.svc = svc; }

    private HrContext.Ctx ctx(Authentication auth) {
        if (auth == null) throw new HrException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return context.of(auth.getName());
    }

    @GetMapping public List<Map<String, Object>> list(Authentication a) { return svc.list(ctx(a)); }
    @PostMapping public ResponseEntity<Map<String, Object>> add(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.add(ctx(a), b)); }
    @PostMapping("/{id}/accept") public Map<String, Object> accept(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.accept(ctx(a), id, b); }
    @PostMapping("/{id}/void") public Map<String, Object> voidIt(Authentication a, @PathVariable String id) { return svc.voidIt(ctx(a), id); }
    @GetMapping("/reconciliation") public Map<String, Object> reconcile(Authentication a, @RequestParam String employeeId, @RequestParam int taxYear) { return svc.reconcile(ctx(a), employeeId, taxYear); }

    @ExceptionHandler(HrException.class)
    public ResponseEntity<Map<String, Object>> handle(HrException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
