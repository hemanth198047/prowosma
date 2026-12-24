package com.prowosma.backend.procurement;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Procurement under /api/procurement. */
@RestController
@RequestMapping("/api/procurement")
public class ProcurementController {
    private final OpsContext context;
    private final ProcurementService prc;

    private final PrcBilling billing;

    public ProcurementController(OpsContext context, ProcurementService prc, PrcBilling billing) { this.context = context; this.prc = prc; this.billing = billing; }

    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.PROCUREMENT); }
    private static String note(Map<String, Object> b) { return b == null || b.get("note") == null ? null : String.valueOf(b.get("note")); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/suppliers") public List<Map<String, Object>> suppliers(Authentication a) { return prc.suppliers(ctx(a)); }
    @PostMapping("/suppliers") public ResponseEntity<Map<String, Object>> addSupplier(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(prc.saveSupplier(ctx(a), null, b)); }
    @PutMapping("/suppliers/{id}") public Map<String, Object> editSupplier(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return prc.saveSupplier(ctx(a), id, b); }
    @GetMapping("/orders") public List<Map<String, Object>> orders(Authentication a, @RequestParam(required = false) String status) { return prc.orders(ctx(a), status); }
    @PostMapping("/orders") public ResponseEntity<Map<String, Object>> createOrder(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(prc.createOrder(ctx(a), b)); }
    @PostMapping("/orders/{id}/submit") public Map<String, Object> submit(Authentication a, @PathVariable String id) { return prc.submit(ctx(a), id); }
    @PostMapping("/orders/{id}/approve") public Map<String, Object> approve(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return prc.decide(ctx(a), id, true, note(b)); }
    @PostMapping("/orders/{id}/reject") public Map<String, Object> reject(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return prc.decide(ctx(a), id, false, note(b)); }
    @PostMapping("/orders/{id}/cancel") public Map<String, Object> cancel(Authentication a, @PathVariable String id) { return prc.cancel(ctx(a), id); }
    @PostMapping("/orders/{id}/receive") public Map<String, Object> receive(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return prc.receive(ctx(a), id, b); }
    @GetMapping("/orders/{id}/receipts") public List<Map<String, Object>> receipts(Authentication a, @PathVariable String id) { return billing.receipts(ctx(a), id); }
    @PostMapping("/receipts/{id}/draft-bill") public Map<String, Object> draftBill(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return billing.draftBill(ctx(a), id, b); }
    @GetMapping("/orders/{id}/match") public Map<String, Object> match(Authentication a, @PathVariable String id) { return billing.match(ctx(a), id); }
    @GetMapping("/supplier-performance") public List<Map<String, Object>> performance(Authentication a) { return prc.performance(ctx(a)); }
}
