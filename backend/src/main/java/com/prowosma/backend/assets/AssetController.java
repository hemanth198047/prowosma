package com.prowosma.backend.assets;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Assets and IT service requests under /api/assets. Members can read the register and raise requests; managers change things. */
@RestController
@RequestMapping("/api/assets")
public class AssetController {
    private final OpsContext context;
    private final AssetService svc;
    private final AssetLinks links;

    public AssetController(OpsContext context, AssetService svc, AssetLinks links) { this.context = context; this.svc = svc; this.links = links; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.ASSETS); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/items") public List<Map<String, Object>> list(Authentication a, @RequestParam(required = false) String type, @RequestParam(required = false) String status, @RequestParam(required = false) String q) { return svc.list(ctx(a), type, status, q); }
    @PostMapping("/items") public ResponseEntity<Map<String, Object>> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.save(ctx(a), null, b)); }
    @GetMapping("/items/{id}") public Map<String, Object> get(Authentication a, @PathVariable String id) { return svc.get(ctx(a), id); }
    @PutMapping("/items/{id}") public Map<String, Object> edit(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.save(ctx(a), id, b); }
    @GetMapping("/items/{id}/label") public Map<String, Object> label(Authentication a, @PathVariable String id) { return svc.label(ctx(a), id); }
    @PostMapping("/items/{id}/checkout") public Map<String, Object> checkout(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.checkout(ctx(a), id, b); }
    @PostMapping("/items/{id}/checkin") public Map<String, Object> checkin(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return svc.checkin(ctx(a), id, b == null ? Map.of() : b); }
    @PostMapping("/items/{id}/stock") public Map<String, Object> stock(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.addStock(ctx(a), id, b); }
    @PostMapping("/items/{id}/status") public Map<String, Object> status(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.setStatus(ctx(a), id, b); }
    @PostMapping("/items/{id}/maintenance") public Map<String, Object> maint(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.openMaintenance(ctx(a), id, b); }
    @PostMapping("/maintenance/{mid}/close") public Map<String, Object> closeMaint(Authentication a, @PathVariable String mid, @RequestBody(required = false) Map<String, Object> b) { return svc.closeMaintenance(ctx(a), mid, b == null ? Map.of() : b); }
    @GetMapping("/maintenance-due") public List<Map<String, Object>> due(Authentication a) { return svc.maintenanceDue(ctx(a)); }
    @PostMapping("/items/{id}/dispose") public Map<String, Object> dispose(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.requestDisposal(ctx(a), id, b); }
    @PostMapping("/items/{id}/dispose/approve") public Map<String, Object> approveDisposal(Authentication a, @PathVariable String id) { return svc.decideDisposal(ctx(a), id, true); }
    @PostMapping("/items/{id}/dispose/refuse") public Map<String, Object> refuseDisposal(Authentication a, @PathVariable String id) { return svc.decideDisposal(ctx(a), id, false); }

    @GetMapping("/depreciation/accounts") public Map<String, Object> depAccounts(Authentication a) { return svc.depreciationAccounts(ctx(a)); }
    @PutMapping("/depreciation/accounts") public Map<String, Object> saveDepAccounts(Authentication a, @RequestBody Map<String, Object> b) { return svc.saveDepreciationAccounts(ctx(a), b); }
    @GetMapping("/depreciation/class-accounts") public List<Map<String, Object>> classAccounts(Authentication a) { return svc.classAccounts(ctx(a)); }
    @PutMapping("/depreciation/class-accounts") public Map<String, Object> saveClassAccounts(Authentication a, @RequestBody Map<String, Object> b) { return svc.saveClassAccounts(ctx(a), b); }
    @DeleteMapping("/depreciation/class-accounts") public ResponseEntity<Void> deleteClassAccounts(Authentication a, @RequestParam String category) { svc.deleteClassAccounts(ctx(a), category); return ResponseEntity.noContent().build(); }
    @PostMapping("/items/{id}/acquisition/approve") public Map<String, Object> approveAcquisition(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return links.approveAcquisition(ctx(a), id, b == null ? Map.of() : b); }
    @PostMapping("/items/{id}/acquisition/post") public Map<String, Object> postAcquisition(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return links.postAcquisition(ctx(a), id, b); }
    @GetMapping("/depreciation") public List<Map<String, Object>> depreciation(Authentication a, @RequestParam String month) { return svc.depreciationFor(ctx(a), month); }
    @PostMapping("/depreciation/run") public Map<String, Object> runDepreciation(Authentication a, @RequestBody Map<String, Object> b) { return svc.postDepreciation(ctx(a), String.valueOf(b.get("month"))); }
    @GetMapping("/audits") public List<Map<String, Object>> audits(Authentication a) { return svc.audits(ctx(a)); }
    @PostMapping("/audits") public ResponseEntity<Map<String, Object>> startAudit(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.startAudit(ctx(a), b)); }
    @PostMapping("/audits/{id}/scan") public Map<String, Object> scan(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.scan(ctx(a), id, String.valueOf(b.get("tag"))); }
    @PostMapping("/audits/{id}/close") public Map<String, Object> closeAudit(Authentication a, @PathVariable String id) { return svc.closeAudit(ctx(a), id); }

    @GetMapping("/requests") public List<Map<String, Object>> requests(Authentication a, @RequestParam(defaultValue = "mine") String scope) { return svc.requests(ctx(a), scope); }
    @PostMapping("/requests") public ResponseEntity<Map<String, Object>> request(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.request(ctx(a), b)); }
    @PutMapping("/requests/{id}") public Map<String, Object> updateRequest(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.updateRequest(ctx(a), id, b); }

    @GetMapping("/report") public Map<String, Object> report(Authentication a) { return svc.report(ctx(a)); }
    @GetMapping(value = "/register.csv", produces = MediaType.TEXT_PLAIN_VALUE) public void csv(Authentication a, jakarta.servlet.http.HttpServletResponse response) throws java.io.IOException { response.setContentType("text/plain"); response.setCharacterEncoding("UTF-8"); java.io.Writer w = response.getWriter(); svc.registerCsv(ctx(a), w); w.flush(); }

    // relationships, discovery, disposal journal and purchase orders
    @GetMapping("/items/{id}/relations") public Map<String, Object> relations(Authentication a, @PathVariable String id) { return links.relations(ctx(a), id); }
    @PostMapping("/items/{id}/relations") public Map<String, Object> addRelation(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return links.addRelation(ctx(a), id, b); }
    @DeleteMapping("/relations/{rid}") public ResponseEntity<Void> removeRelation(Authentication a, @PathVariable String rid) { links.removeRelation(ctx(a), rid); return ResponseEntity.noContent().build(); }
    @GetMapping("/items/{id}/impact") public Map<String, Object> impact(Authentication a, @PathVariable String id) { return links.impact(ctx(a), id); }
    @PostMapping("/discovery/import") public Map<String, Object> importDiscovered(Authentication a, @RequestBody Map<String, Object> b) { return links.importDiscovered(ctx(a), b); }
    @GetMapping("/discovery") public List<Map<String, Object>> inbox(Authentication a, @RequestParam(required = false) String status) { return links.inbox(ctx(a), status); }
    @PostMapping("/discovery/{id}/register") public Map<String, Object> registerDiscovered(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return links.registerDiscovered(ctx(a), id, b); }
    @PostMapping("/discovery/{id}/dismiss") public ResponseEntity<Void> dismissDiscovered(Authentication a, @PathVariable String id) { links.dismissDiscovered(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/discovery/not-seen") public List<Map<String, Object>> notSeen(Authentication a, @RequestParam(defaultValue = "30") int days) { return links.notSeenLately(ctx(a), days); }
    @PostMapping("/items/{id}/dispose/post") public Map<String, Object> postDisposal(Authentication a, @PathVariable String id) { return links.postDisposal(ctx(a), id); }
    @GetMapping("/purchase-orders/{number}") public Map<String, Object> purchaseOrder(Authentication a, @PathVariable String number) { return links.purchaseOrder(ctx(a), number); }
    @PostMapping("/purchase-orders/register") public ResponseEntity<Map<String, Object>> fromPo(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(links.createFromPurchaseOrder(ctx(a), b)); }
}
