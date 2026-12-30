package com.prowosma.backend.hr.web;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.payroll.HrCommission;
import com.prowosma.backend.hr.payroll.HrPayroll;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Commission plans, sales credits and statements (PAY-009), and the void confirmation for approved one-offs. */
@RestController
@RequestMapping("/api/hr/payroll")
public class HrPayrollExtrasController {
    private final HrContext context;
    private final HrCommission commission;
    private final HrPayroll pay;

    public HrPayrollExtrasController(HrContext context, HrCommission commission, HrPayroll pay) { this.context = context; this.commission = commission; this.pay = pay; }

    private HrContext.Ctx ctx(Authentication auth) {
        if (auth == null) throw new HrException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return context.of(auth.getName());
    }

    @GetMapping("/commission/plans") public List<Map<String, Object>> plans(Authentication a) { return commission.plans(ctx(a)); }
    @PostMapping("/commission/plans") public ResponseEntity<Map<String, Object>> addPlan(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(commission.savePlan(ctx(a), null, b)); }
    @PutMapping("/commission/plans/{id}") public Map<String, Object> savePlan(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return commission.savePlan(ctx(a), id, b); }
    @GetMapping("/commission/invoices") public List<Map<String, Object>> invoices(Authentication a, @RequestParam(required = false) String q) { return commission.invoices(ctx(a), q); }
    @GetMapping("/commission/credits") public List<Map<String, Object>> credits(Authentication a, @RequestParam(required = false) String invoiceId, @RequestParam(required = false) String employeeId) { return commission.credits(ctx(a), invoiceId, employeeId); }
    @PostMapping("/commission/credits") public ResponseEntity<Map<String, Object>> addCredit(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(commission.addCredit(ctx(a), b)); }
    @PostMapping("/commission/credits/{id}/void") public Map<String, Object> voidCredit(Authentication a, @PathVariable String id) { return commission.voidCredit(ctx(a), id); }
    @GetMapping("/commission/statements") public List<Map<String, Object>> statements(Authentication a, @RequestParam(required = false) String status) { return commission.statements(ctx(a), status); }
    @PostMapping("/commission/statements") public ResponseEntity<Map<String, Object>> calculate(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(commission.calculate(ctx(a), b)); }
    @GetMapping("/commission/statements/{id}") public Map<String, Object> statement(Authentication a, @PathVariable String id) { return commission.statement(ctx(a), id); }
    @PostMapping("/commission/statements/{id}/submit") public Map<String, Object> submit(Authentication a, @PathVariable String id) { return commission.submit(ctx(a), id); }
    @PostMapping("/commission/statements/{id}/cancel") public Map<String, Object> cancel(Authentication a, @PathVariable String id) { return commission.cancel(ctx(a), id); }
    @PostMapping("/commission/statements/{id}/retry-payout") public Map<String, Object> retry(Authentication a, @PathVariable String id) { return commission.retryPayout(ctx(a), id); }
    @PostMapping("/commission/statements/{id}/reverse") public Map<String, Object> reverse(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return commission.requestReversal(ctx(a), id, b.get("reason") == null ? null : String.valueOf(b.get("reason"))); }
    @PostMapping("/commission/statements/{id}/reverse/confirm") public Map<String, Object> confirm(Authentication a, @PathVariable String id) { return commission.confirmReversal(ctx(a), id); }
    @PostMapping("/commission/statements/{id}/reverse/decline") public Map<String, Object> decline(Authentication a, @PathVariable String id) { return commission.declineReversal(ctx(a), id); }

    @PostMapping("/adjustments/{id}/void-request/cancel") public Map<String, Object> cancelVoid(Authentication a, @PathVariable String id) { return pay.cancelVoidRequest(ctx(a), id); }

    @ExceptionHandler(HrException.class)
    public ResponseEntity<Map<String, Object>> handle(HrException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
