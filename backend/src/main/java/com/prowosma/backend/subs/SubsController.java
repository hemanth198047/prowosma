package com.prowosma.backend.subs;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Customer subscriptions your business sells, under /api/subscriptions. Separate from Prowosma's own billing. */
@RestController
@RequestMapping("/api/subscriptions")
public class SubsController {
    private final OpsContext context;
    private final SubsService svc;
    private final SubsBilling billing;
    private final SubsPayments pay;
    public SubsController(OpsContext context, SubsService svc, SubsBilling billing, SubsPayments pay) { this.context = context; this.svc = svc; this.billing = billing; this.pay = pay; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.SUBS); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/plans") public List<Map<String, Object>> plans(Authentication a) { return svc.plans(ctx(a)); }
    @PostMapping("/plans") public ResponseEntity<Map<String, Object>> addPlan(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.savePlan(ctx(a), null, b)); }
    @PutMapping("/plans/{id}") public Map<String, Object> editPlan(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.savePlan(ctx(a), id, b); }
    @GetMapping("/coupons") public List<Map<String, Object>> coupons(Authentication a) { return svc.coupons(ctx(a)); }
    @PostMapping("/coupons") public ResponseEntity<Map<String, Object>> addCoupon(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.saveCoupon(ctx(a), b)); }
    @PutMapping("/dunning-config") public Map<String, Object> dunningConfig(Authentication a, @RequestBody Map<String, Object> b) { return svc.setDunning(ctx(a), b); }
    @GetMapping("/subscriptions") public List<Map<String, Object>> subs(Authentication a, @RequestParam(required = false) String status) { return svc.subs(ctx(a), status); }
    @PostMapping("/subscriptions") public ResponseEntity<Map<String, Object>> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.create(ctx(a), b)); }
    @PostMapping("/subscriptions/{id}/change") public Map<String, Object> change(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.change(ctx(a), id, b); }
    @PostMapping("/subscriptions/{id}/pause") public Map<String, Object> pause(Authentication a, @PathVariable String id) { return svc.pause(ctx(a), id); }
    @PostMapping("/subscriptions/{id}/resume") public Map<String, Object> resume(Authentication a, @PathVariable String id) { return svc.resume(ctx(a), id); }
    @PostMapping("/subscriptions/{id}/cancel") public Map<String, Object> cancel(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.cancel(ctx(a), id, Boolean.TRUE.equals(b.get("atPeriodEnd")), String.valueOf(b.get("reason"))); }
    @PostMapping("/subscriptions/{id}/usage") public Map<String, Object> usage(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.recordUsage(ctx(a), id, b); }
    @PostMapping("/run-billing") public Map<String, Object> run(Authentication a, @RequestParam(required = false) String asOf) { return svc.runBilling(ctx(a), asOf); }
    @GetMapping("/invoices") public List<Map<String, Object>> invoices(Authentication a, @RequestParam(required = false) String status, @RequestParam(required = false) String subId) { return svc.invoices(ctx(a), status, subId); }
    @PostMapping("/invoices/{id}/pay") public Map<String, Object> pay(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.pay(ctx(a), id, b); }
    @PostMapping("/invoices/{id}/draft-sales-invoice") public Map<String, Object> draftSalesInvoice(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return billing.draftInvoice(ctx(a), id, b); }
    @PostMapping("/invoices/{id}/failed-attempt") public Map<String, Object> failed(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return svc.failAttempt(ctx(a), id, b == null ? null : String.valueOf(b.get("reason"))); }
    @PostMapping("/invoices/{id}/void") public Map<String, Object> voidIt(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.voidInvoice(ctx(a), id, String.valueOf(b.get("reason"))); }
    @GetMapping("/dunning") public List<Map<String, Object>> dunning(Authentication a, @RequestParam(required = false) String asOf) { return svc.dunning(ctx(a), asOf, false); }
    @PostMapping("/dunning/apply") public List<Map<String, Object>> applyDunning(Authentication a, @RequestParam(required = false) String asOf) { return svc.dunning(ctx(a), asOf, true); }
    @GetMapping("/revenue") public Map<String, Object> revenue(Authentication a, @RequestParam(required = false) String asOf) { return svc.revenue(ctx(a), asOf); }
    @GetMapping("/report") public Map<String, Object> report(Authentication a) { return svc.report(ctx(a)); }

    @PostMapping("/subscriptions/{id}/switch") public Map<String, Object> switchTerms(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.switchTerms(ctx(a), id, b); }
    @GetMapping("/payments/settings") public Map<String, Object> paySettings(Authentication a) { return pay.settings(ctx(a)); }
    @PutMapping("/payments/settings") public Map<String, Object> savePaySettings(Authentication a, @RequestBody Map<String, Object> b) { return pay.saveSettings(ctx(a), b); }
    @PostMapping("/subscriptions/{id}/payment-method") public Map<String, Object> payMethod(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pay.setPaymentMethod(ctx(a), id, String.valueOf(b.get("ref"))); }
    @PostMapping("/invoices/{id}/charge") public Map<String, Object> charge(Authentication a, @PathVariable String id) { return pay.charge(ctx(a), id); }
    @PostMapping("/dunning/run") public Map<String, Object> runDunning(Authentication a, @RequestParam(required = false) String asOf) { return pay.runDunning(ctx(a), asOf); }
}
