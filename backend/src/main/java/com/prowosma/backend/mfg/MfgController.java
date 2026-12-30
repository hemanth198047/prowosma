package com.prowosma.backend.mfg;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Manufacturing under /api/manufacturing. Members can read; managers of the module make changes. */
@RestController
@RequestMapping("/api/manufacturing")
public class MfgController {
    private final OpsContext context;
    private final MfgService svc;
    private final MfgPosting posting;
    private final MfgOperators operators;
    private final MfgSubcontract sub;
    private final MfgRates rates;

    public MfgController(OpsContext context, MfgService svc, MfgPosting posting, MfgOperators operators, MfgSubcontract sub, MfgRates rates) { this.operators = operators; this.sub = sub; this.rates = rates; this.context = context; this.svc = svc; this.posting = posting; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.MFG); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/work-centers") public List<Map<String, Object>> wcs(Authentication a) { return svc.workCenters(ctx(a)); }
    @PostMapping("/work-centers") public ResponseEntity<Map<String, Object>> addWc(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.saveWorkCenter(ctx(a), null, b)); }
    @PutMapping("/work-centers/{id}") public Map<String, Object> editWc(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.saveWorkCenter(ctx(a), id, b); }
    @PostMapping("/work-centers/{id}/maintenance") public Map<String, Object> pm(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return svc.doMaintenance(ctx(a), id, b == null ? Map.of() : b); }
    @GetMapping("/maintenance-due") public List<Map<String, Object>> due(Authentication a) { return svc.maintenanceDue(ctx(a)); }
    @GetMapping("/boms") public List<Map<String, Object>> boms(Authentication a) { return svc.boms(ctx(a)); }
    @PostMapping("/boms") public ResponseEntity<Map<String, Object>> addBom(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.saveBom(ctx(a), b)); }
    @PostMapping("/boms/{id}/activate") public Map<String, Object> activate(Authentication a, @PathVariable String id) { return svc.activateBom(ctx(a), id); }
    @GetMapping("/mrp") public List<Map<String, Object>> mrp(Authentication a, @RequestParam String productItemId, @RequestParam String quantity, @RequestParam(required = false) String warehouseId, @RequestParam(defaultValue = "true") boolean expand) { return svc.mrp(ctx(a), productItemId, quantity, warehouseId, expand); }
    @GetMapping("/orders") public List<Map<String, Object>> orders(Authentication a, @RequestParam(required = false) String status) { return svc.orders(ctx(a), status); }
    @PostMapping("/orders") public ResponseEntity<Map<String, Object>> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.createOrder(ctx(a), b)); }
    @GetMapping("/orders/{id}") public Map<String, Object> get(Authentication a, @PathVariable String id) { return svc.getOrder(ctx(a), id); }
    @PostMapping("/orders/{id}/post") public Map<String, Object> post(Authentication a, @PathVariable String id) { return posting.postConversion(ctx(a), id); }
    @PostMapping("/orders/{id}/release") public Map<String, Object> release(Authentication a, @PathVariable String id) { return svc.release(ctx(a), id); }
    @PostMapping("/orders/{id}/cancel") public Map<String, Object> cancel(Authentication a, @PathVariable String id) { return svc.cancel(ctx(a), id); }
    @PostMapping("/orders/{id}/consume") public Map<String, Object> consume(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.consume(ctx(a), id, b); }
    @PostMapping("/orders/{id}/operations/{seq}/schedule") public Map<String, Object> schedule(Authentication a, @PathVariable String id, @PathVariable int seq, @RequestBody Map<String, Object> b) { return svc.schedule(ctx(a), id, seq, b); }
    @PostMapping("/orders/{id}/operations/{seq}/start") public Map<String, Object> start(Authentication a, @PathVariable String id, @PathVariable int seq) { return svc.startOp(ctx(a), id, seq); }
    @PostMapping("/orders/{id}/operations/{seq}/finish") public Map<String, Object> finish(Authentication a, @PathVariable String id, @PathVariable int seq, @RequestBody Map<String, Object> b) { return svc.finishOp(ctx(a), id, seq, b); }
    @PostMapping("/orders/{id}/inspections") public Map<String, Object> inspect(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.inspect(ctx(a), id, b); }
    @PostMapping("/orders/{id}/costs") public Map<String, Object> cost(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.addCost(ctx(a), id, b); }
    @PostMapping("/orders/{id}/complete") public Map<String, Object> complete(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return svc.complete(ctx(a), id, b == null ? Map.of() : b); }
    @GetMapping("/capacity") public List<Map<String, Object>> capacity(Authentication a, @RequestParam String from, @RequestParam String to) { return svc.capacity(ctx(a), from, to); }
    @GetMapping("/analytics") public Map<String, Object> analytics(Authentication a) { return svc.analytics(ctx(a)); }

    // shop-floor terminal, subcontracting and rate help
    @GetMapping("/terminal/queue") public List<Map<String, Object>> terminalQueue(Authentication a, @RequestParam String workCenterId) { return svc.terminalQueue(ctx(a), workCenterId); }
    @PostMapping("/terminal/orders/{id}/operations/{seq}/start") public Map<String, Object> terminalStart(Authentication a, @PathVariable String id, @PathVariable int seq, @RequestHeader(value = "X-Operator-Session", required = false) String opSession) { return svc.terminalStart(ctx(a), id, seq, operators.resolve(ctx(a), opSession)); }
    @PostMapping("/terminal/orders/{id}/operations/{seq}/finish") public Map<String, Object> terminalFinish(Authentication a, @PathVariable String id, @PathVariable int seq, @RequestBody(required = false) Map<String, Object> b, @RequestHeader(value = "X-Operator-Session", required = false) String opSession) { return svc.terminalFinish(ctx(a), id, seq, b, operators.resolve(ctx(a), opSession)); }
    @PostMapping("/orders/{id}/operations/{seq}/send-out") public Map<String, Object> sendOut(Authentication a, @PathVariable String id, @PathVariable int seq, @RequestBody Map<String, Object> b) { return svc.sendOut(ctx(a), id, seq, b); }
    @PostMapping("/orders/{id}/operations/{seq}/receive-back") public Map<String, Object> receiveBack(Authentication a, @PathVariable String id, @PathVariable int seq, @RequestBody Map<String, Object> b) { return svc.receiveBack(ctx(a), id, seq, b); }
    @GetMapping("/at-suppliers") public List<Map<String, Object>> atSuppliers(Authentication a) { return svc.atSuppliers(ctx(a)); }
    @PostMapping("/rate-help") public Map<String, Object> rateHelp(Authentication a, @RequestBody Map<String, Object> b) { return svc.rateHelp(ctx(a), b); }

    // operators (badge + PIN), subcontract materials, rate snapshots
    private static String s(Map<String, Object> b, String k) { return b == null || b.get(k) == null ? "" : String.valueOf(b.get(k)); }
    @GetMapping("/operators") public List<Map<String, Object>> operators(Authentication a) { return operators.list(ctx(a)); }
    @PostMapping("/operators") public ResponseEntity<Map<String, Object>> addOperator(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(operators.create(ctx(a), b)); }
    @PostMapping("/operators/{id}/reissue-badge") public Map<String, Object> reissue(Authentication a, @PathVariable String id) { return operators.reissue(ctx(a), id); }
    @PostMapping("/operators/{id}/disable") public Map<String, Object> disableOp(Authentication a, @PathVariable String id) { return operators.setActive(ctx(a), id, false); }
    @PostMapping("/operators/{id}/enable") public Map<String, Object> enableOp(Authentication a, @PathVariable String id) { return operators.setActive(ctx(a), id, true); }
    @GetMapping("/operator-settings") public Map<String, Object> opSettings(Authentication a) { return Map.of("requireOperator", operators.required(ctx(a))); }
    @PutMapping("/operator-settings") public Map<String, Object> saveOpSettings(Authentication a, @RequestBody Map<String, Object> b) { return operators.saveSetting(ctx(a), b); }
    @PostMapping("/terminal/operator-pin") public Map<String, Object> setPin(Authentication a, @RequestBody Map<String, Object> b) { return operators.setPin(ctx(a), s(b, "badge"), s(b, "newPin"), s(b, "currentPin")); }
    @PostMapping("/terminal/operator-session") public Map<String, Object> openSession(Authentication a, @RequestBody Map<String, Object> b) { return operators.openSession(ctx(a), s(b, "badge"), s(b, "pin")); }
    @PostMapping("/terminal/operator-session/end") public ResponseEntity<Void> endSession(Authentication a, @RequestHeader(value = "X-Operator-Session", required = false) String t) { operators.end(ctx(a), t); return ResponseEntity.noContent().build(); }
    @PostMapping("/orders/{id}/operations/{seq}/materials/{type}") public Map<String, Object> material(Authentication a, @PathVariable String id, @PathVariable int seq, @PathVariable String type, @RequestBody Map<String, Object> b) { return sub.material(ctx(a), id, seq, type.toUpperCase(java.util.Locale.ROOT), b); }
    @GetMapping("/orders/{id}/operations/{seq}/reconciliation") public Map<String, Object> reconciliation(Authentication a, @PathVariable String id, @PathVariable int seq) { return sub.reconciliation(ctx(a), id, seq); }
    @PostMapping("/rate-snapshots") public ResponseEntity<Map<String, Object>> releaseRates(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(rates.release(ctx(a), b)); }
    @GetMapping("/rate-snapshots") public List<Map<String, Object>> rateSnapshots(Authentication a) { return rates.snapshots(ctx(a)); }
    @PostMapping("/rate-snapshots/{id}/apply") public Map<String, Object> applyRates(Authentication a, @PathVariable String id) { return rates.apply(ctx(a), id); }
}
