package com.prowosma.backend.hr.web;

import com.prowosma.backend.hr.app.HrBenefitChanges;
import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Back-dated benefit changes and the dated tax rules for the company's share of a benefit (PAY-012). */
@RestController
@RequestMapping("/api/hr/benefit-changes")
public class HrBenefitChangeController {
    private final HrContext context;
    private final HrBenefitChanges svc;

    public HrBenefitChangeController(HrContext context, HrBenefitChanges svc) { this.context = context; this.svc = svc; }

    private HrContext.Ctx ctx(Authentication auth) {
        if (auth == null) throw new HrException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return context.of(auth.getName());
    }

    @GetMapping public List<Map<String, Object>> list(Authentication a, @RequestParam(required = false) String status) { return svc.list(ctx(a), status); }
    @PostMapping("/preview") public Map<String, Object> preview(Authentication a, @RequestBody Map<String, Object> b) { return svc.preview(ctx(a), b); }
    @PostMapping public ResponseEntity<Map<String, Object>> request(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.request(ctx(a), b)); }
    @GetMapping("/{id}") public Map<String, Object> get(Authentication a, @PathVariable String id) { return svc.get(ctx(a), id); }
    @PostMapping("/{id}/cancel") public Map<String, Object> cancel(Authentication a, @PathVariable String id) { return svc.cancel(ctx(a), id); }
    @PostMapping("/{id}/retry") public Map<String, Object> retry(Authentication a, @PathVariable String id) { return svc.retry(ctx(a), id); }

    @GetMapping("/tax-rules") public List<Map<String, Object>> rules(Authentication a) { return svc.taxRules(ctx(a)); }
    @PostMapping("/tax-rules") public ResponseEntity<Map<String, Object>> addRule(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.addTaxRule(ctx(a), b)); }
    @PostMapping("/tax-rules/{id}/end") public Map<String, Object> endRule(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.endTaxRule(ctx(a), id, b); }

    @ExceptionHandler(HrException.class)
    public ResponseEntity<Map<String, Object>> handle(HrException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
