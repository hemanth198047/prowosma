package com.prowosma.backend.hr.web;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.app.HrOvertimeRequests;
import com.prowosma.backend.hr.core.HrException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Per-day overtime requests, the policy around them and the statutory rule data (PAY-010). */
@RestController
@RequestMapping("/api/hr/overtime")
public class HrOvertimeController {
    private final HrContext context;
    private final HrOvertimeRequests svc;

    public HrOvertimeController(HrContext context, HrOvertimeRequests svc) { this.context = context; this.svc = svc; }

    private HrContext.Ctx ctx(Authentication auth) {
        if (auth == null) throw new HrException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return context.of(auth.getName());
    }

    @GetMapping("/policy") public Map<String, Object> policy(Authentication a) { return svc.policyView(ctx(a)); }
    @PutMapping("/policy") public Map<String, Object> savePolicy(Authentication a, @RequestBody Map<String, Object> b) { return svc.savePolicy(ctx(a), b); }
    @GetMapping("/profiles/{employeeId}") public Map<String, Object> profile(Authentication a, @PathVariable String employeeId) { return svc.profile(ctx(a), employeeId); }
    @PutMapping("/profiles/{employeeId}") public Map<String, Object> saveProfile(Authentication a, @PathVariable String employeeId, @RequestBody Map<String, Object> b) { return svc.saveProfile(ctx(a), employeeId, b); }
    @GetMapping("/rules") public List<Map<String, Object>> rules(Authentication a) { return svc.rules(ctx(a)); }
    @PostMapping("/rules") public ResponseEntity<Map<String, Object>> addRule(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.addRule(ctx(a), b)); }
    @PostMapping("/rules/{id}/end") public Map<String, Object> endRule(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.endRule(ctx(a), id, b); }

    @GetMapping("/requests") public List<Map<String, Object>> list(Authentication a, @RequestParam(defaultValue = "false") boolean mine, @RequestParam(required = false) String status, @RequestParam(required = false) String month) { return svc.list(ctx(a), mine, status, month); }
    @PostMapping("/requests/preview") public Map<String, Object> preview(Authentication a, @RequestBody Map<String, Object> b) { return svc.preview(ctx(a), b); }
    @PostMapping("/requests") public ResponseEntity<Map<String, Object>> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.create(ctx(a), b)); }
    @GetMapping("/requests/{id}") public Map<String, Object> get(Authentication a, @PathVariable String id) { return svc.get(ctx(a), id); }
    @PostMapping("/requests/{id}/cancel") public Map<String, Object> cancel(Authentication a, @PathVariable String id) { return svc.cancel(ctx(a), id); }
    @PostMapping("/requests/{id}/retry") public Map<String, Object> retry(Authentication a, @PathVariable String id) { return svc.retry(ctx(a), id); }
    @PostMapping("/requests/{id}/reverse") public Map<String, Object> reverse(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.reverse(ctx(a), id, b); }
    @GetMapping("/unapproved") public Map<String, Object> unapproved(Authentication a, @RequestParam String month) { return svc.unapproved(ctx(a), month); }
    @GetMapping("/bank/{employeeId}") public Map<String, Object> bank(Authentication a, @PathVariable String employeeId) { return svc.bank(ctx(a), employeeId); }

    @ExceptionHandler(HrException.class)
    public ResponseEntity<Map<String, Object>> handle(HrException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
