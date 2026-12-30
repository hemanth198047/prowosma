package com.prowosma.backend.hr.web;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.payroll.HrBonusSurplus;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** The allocable-surplus schedule behind a bonus run (PAY-025). */
@RestController
@RequestMapping("/api/hr/payroll/bonus-surplus")
public class HrBonusSurplusController {
    private final HrContext context;
    private final HrBonusSurplus svc;

    public HrBonusSurplusController(HrContext context, HrBonusSurplus svc) { this.context = context; this.svc = svc; }

    private HrContext.Ctx ctx(Authentication auth) {
        if (auth == null) throw new HrException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return context.of(auth.getName());
    }

    @GetMapping public List<Map<String, Object>> list(Authentication a) { return svc.list(ctx(a)); }
    @GetMapping("/{id}") public Map<String, Object> get(Authentication a, @PathVariable String id) { return svc.get(ctx(a), id); }
    @PostMapping("/preview") public Map<String, Object> preview(Authentication a, @RequestBody Map<String, Object> b) { return svc.preview(ctx(a), b); }
    @PostMapping public ResponseEntity<Map<String, Object>> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.create(ctx(a), b)); }
    @PostMapping("/{id}/sign-off") public Map<String, Object> signOff(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.signOff(ctx(a), id, b); }
    @PostMapping("/{id}/void") public Map<String, Object> voidIt(Authentication a, @PathVariable String id) { return svc.voidIt(ctx(a), id); }

    @ExceptionHandler(HrException.class)
    public ResponseEntity<Map<String, Object>> handle(HrException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
