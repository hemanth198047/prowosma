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
    private final PrcSourcing sourcing;
    private final PrcBudgets budgets;
    private final PrcPortal portal;

    public ProcurementController(OpsContext context, ProcurementService prc, PrcBilling billing, PrcSourcing sourcing, PrcBudgets budgets, PrcPortal portal) { this.portal = portal; this.budgets = budgets; this.context = context; this.prc = prc; this.billing = billing; this.sourcing = sourcing; }

    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.PROCUREMENT); }
    private static String note(Map<String, Object> b) { return b == null || b.get("note") == null ? null : String.valueOf(b.get("note")); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/suppliers") public List<Map<String, Object>> suppliers(Authentication a) { return prc.suppliers(ctx(a)); }
    @PostMapping("/suppliers") public ResponseEntity<Map<String, Object>> addSupplier(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(prc.saveSupplier(ctx(a), null, b)); }
    @PutMapping("/suppliers/{id}") public Map<String, Object> editSupplier(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return prc.saveSupplier(ctx(a), id, b); }
    @GetMapping("/orders") public List<Map<String, Object>> orders(Authentication a, @RequestParam(required = false) String status) { return prc.orders(ctx(a), status); }
    @PostMapping("/orders") public ResponseEntity<Map<String, Object>> createOrder(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(prc.createOrder(ctx(a), b)); }
    @PostMapping("/orders/{id}/submit") public Map<String, Object> submit(Authentication a, @PathVariable String id) { return prc.submit(ctx(a), id); }
    @PostMapping("/orders/{id}/approve") public Map<String, Object> approve(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return prc.decide(ctx(a), id, true, note(b), b == null || b.get("overBudgetReason") == null ? null : String.valueOf(b.get("overBudgetReason"))); }
    @PostMapping("/orders/{id}/reject") public Map<String, Object> reject(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return prc.decide(ctx(a), id, false, note(b)); }
    @PostMapping("/orders/{id}/close-short") public Map<String, Object> closeShort(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return prc.closeShort(ctx(a), id, b.get("reason") == null ? null : String.valueOf(b.get("reason"))); }
    @GetMapping("/budgets") public List<Map<String, Object>> budgetLines(Authentication a) { return budgets.lines(ctx(a)); }
    @PostMapping("/budgets") public ResponseEntity<Map<String, Object>> addBudgetLine(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(budgets.addLine(ctx(a), b)); }
    @PostMapping("/budgets/{id}/void") public Map<String, Object> voidBudgetLine(Authentication a, @PathVariable String id) { return budgets.voidLine(ctx(a), id); }
    @GetMapping("/budgets/ledger") public List<Map<String, Object>> budgetLedger(Authentication a, @RequestParam(required = false) String orderId, @RequestParam(required = false) String lineId) { return budgets.ledger(ctx(a), orderId, lineId); }
    @GetMapping("/budgets/settings") public Map<String, Object> budgetSettings(Authentication a) { return Map.of("consumeOn", budgets.consumeOn(ctx(a))); }
    @PutMapping("/budgets/settings") public Map<String, Object> saveBudgetSettings(Authentication a, @RequestBody Map<String, Object> b) { return budgets.saveSettings(ctx(a), b); }
    @PostMapping("/suppliers/{id}/portal/invite") public ResponseEntity<Map<String, Object>> portalInvite(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(portal.invite(ctx(a), id, b)); }
    @GetMapping("/suppliers/{id}/portal/users") public List<Map<String, Object>> portalUsers(Authentication a, @PathVariable String id) { return portal.users(ctx(a), id); }
    @PostMapping("/suppliers/{id}/portal/users/{uid}/disable") public Map<String, Object> portalDisable(Authentication a, @PathVariable String id, @PathVariable String uid) { return portal.disable(ctx(a), id, uid); }
    @GetMapping("/portal-settings") public Map<String, Object> portalSettings(Authentication a) { return Map.of("requireMfa", portal.requireMfa(ctx(a).org())); }
    @PutMapping("/portal-settings") public Map<String, Object> savePortalSettings(Authentication a, @RequestBody Map<String, Object> b) { return portal.saveSettings(ctx(a), b); }
    @PostMapping("/orders/{id}/cancel") public Map<String, Object> cancel(Authentication a, @PathVariable String id) { return prc.cancel(ctx(a), id); }
    @PostMapping("/orders/{id}/receive") public Map<String, Object> receive(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return prc.receive(ctx(a), id, b); }
    @GetMapping("/orders/{id}/receipts") public List<Map<String, Object>> receipts(Authentication a, @PathVariable String id) { return billing.receipts(ctx(a), id); }
    @PostMapping("/receipts/{id}/draft-bill") public Map<String, Object> draftBill(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return billing.draftBill(ctx(a), id, b); }
    @GetMapping("/orders/{id}/match") public Map<String, Object> match(Authentication a, @PathVariable String id) { return billing.match(ctx(a), id); }
    @GetMapping("/settings") public Map<String, Object> settings(Authentication a) { return billing.settings(ctx(a)); }
    @PutMapping("/settings") public Map<String, Object> saveSettings(Authentication a, @RequestBody Map<String, Object> b) { return billing.saveSettings(ctx(a), b); }
    @PostMapping("/orders/{id}/pay") public Map<String, Object> pay(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return billing.pay(ctx(a), id, b); }
    @GetMapping("/orders/{id}/payments") public List<Map<String, Object>> payments(Authentication a, @PathVariable String id) { return billing.payments(ctx(a), id); }
    @PostMapping(value = "/receipts/{id}/invoice", consumes = "multipart/form-data") public Map<String, Object> attachInvoice(Authentication a, @PathVariable String id, @RequestParam("file") org.springframework.web.multipart.MultipartFile file) { return billing.attachInvoice(ctx(a), id, file); }
    @GetMapping("/receipts/{id}/invoice") public ResponseEntity<org.springframework.core.io.InputStreamResource> invoice(Authentication a, @PathVariable String id) {
        PrcBilling.InvoiceFile f = billing.invoice(ctx(a), id);
        String safe = f.name().replaceAll("[^A-Za-z0-9._ -]", "_");
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"" + safe + "\"").header("X-Content-Type-Options", "nosniff").contentType(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM).body(new org.springframework.core.io.InputStreamResource(f.stream()));
    }
    @GetMapping("/requisitions") public List<Map<String, Object>> requisitions(Authentication a, @RequestParam(required = false) String status) { return sourcing.requisitions(ctx(a), status); }
    @PostMapping("/requisitions") public ResponseEntity<Map<String, Object>> createRequisition(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(sourcing.createRequisition(ctx(a), b)); }
    @PostMapping("/requisitions/{id}/submit") public Map<String, Object> submitRequisition(Authentication a, @PathVariable String id) { return sourcing.submitRequisition(ctx(a), id); }
    @PostMapping("/requisitions/{id}/approve") public Map<String, Object> approveRequisition(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return sourcing.decideRequisition(ctx(a), id, true, b); }
    @PostMapping("/requisitions/{id}/reject") public Map<String, Object> rejectRequisition(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return sourcing.decideRequisition(ctx(a), id, false, b); }
    @PostMapping("/requisitions/{id}/cancel") public Map<String, Object> cancelRequisition(Authentication a, @PathVariable String id) { return sourcing.cancelRequisition(ctx(a), id); }
    @GetMapping("/rfqs") public List<Map<String, Object>> rfqs(Authentication a) { return sourcing.rfqs(ctx(a)); }
    @PostMapping("/rfqs") public ResponseEntity<Map<String, Object>> createRfq(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(sourcing.createRfq(ctx(a), b)); }
    @PostMapping("/rfqs/{id}/quotes") public Map<String, Object> recordQuote(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return sourcing.recordQuote(ctx(a), id, b); }
    @GetMapping("/rfqs/{id}/comparison") public Map<String, Object> comparison(Authentication a, @PathVariable String id) { return sourcing.comparison(ctx(a), id); }
    @PostMapping("/rfqs/{id}/award") public Map<String, Object> award(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return sourcing.award(ctx(a), id, b); }
    @GetMapping("/supplier-performance") public List<Map<String, Object>> performance(Authentication a) { return prc.performance(ctx(a)); }
}
