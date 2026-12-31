package com.prowosma.backend.hr.web;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.payroll.HrLoanChanges;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Approved changes to loans and advances, and the correction of earlier settlement postings (PAY-011). */
@RestController
@RequestMapping("/api/hr/loan-changes")
public class HrLoanChangeController {
    private final HrContext context;
    private final HrLoanChanges svc;

    public HrLoanChangeController(HrContext context, HrLoanChanges svc) { this.context = context; this.svc = svc; }

    private HrContext.Ctx ctx(Authentication auth) {
        if (auth == null) throw new HrException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return context.of(auth.getName());
    }

    @GetMapping public List<Map<String, Object>> list(Authentication a) { return svc.list(ctx(a)); }
    @PostMapping("/preview") public Map<String, Object> preview(Authentication a, @RequestBody Map<String, Object> b) { return svc.preview(ctx(a), b); }
    @PostMapping public ResponseEntity<Map<String, Object>> request(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.request(ctx(a), b)); }
    @PostMapping("/{id}/cancel") public Map<String, Object> cancel(Authentication a, @PathVariable String id) { return svc.cancel(ctx(a), id); }
    @PostMapping("/{id}/retry") public Map<String, Object> retry(Authentication a, @PathVariable String id) { return svc.retry(ctx(a), id); }
    @GetMapping("/corrections") public List<Map<String, Object>> corrections(Authentication a) { return svc.corrections(ctx(a)); }
    @PostMapping("/correction-sign-off") public Map<String, Object> signOffCorrection(Authentication a, @RequestBody Map<String, Object> b) { return svc.signOffCorrections(ctx(a), b); }
    @PostMapping("/interest-sign-off") public Map<String, Object> signOff(Authentication a, @RequestBody Map<String, Object> b) { return svc.signOff(ctx(a), b); }

    @ExceptionHandler(HrException.class)
    public ResponseEntity<Map<String, Object>> handle(HrException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
