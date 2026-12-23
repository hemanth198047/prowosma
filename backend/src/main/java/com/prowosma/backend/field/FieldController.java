package com.prowosma.backend.field;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Field service under /api/fieldservice. Managers dispatch; technicians see and work only their own jobs. */
@RestController
@RequestMapping("/api/fieldservice")
public class FieldController {
    private final OpsContext context;
    private final FieldService svc;

    public FieldController(OpsContext context, FieldService svc) { this.context = context; this.svc = svc; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.FIELD); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/territories") public List<Map<String, Object>> terr(Authentication a) { return svc.territories(ctx(a)); }
    @PostMapping("/territories") public ResponseEntity<Map<String, Object>> addTerr(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.saveTerritory(ctx(a), null, b)); }
    @GetMapping("/technicians") public List<Map<String, Object>> techs(Authentication a) { return svc.techs(ctx(a)); }
    @PostMapping("/technicians") public ResponseEntity<Map<String, Object>> addTech(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.saveTech(ctx(a), null, b)); }
    @PutMapping("/technicians/{id}") public Map<String, Object> editTech(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.saveTech(ctx(a), id, b); }
    @PostMapping("/technicians/{id}/time-off") public Map<String, Object> off(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.addTimeOff(ctx(a), id, b); }
    @PostMapping("/me/sharing") public Map<String, Object> sharing(Authentication a, @RequestBody Map<String, Object> b) { return svc.setSharing(ctx(a), Boolean.TRUE.equals(b.get("on"))); }
    @PostMapping("/me/location") public Map<String, Object> ping(Authentication a, @RequestBody Map<String, Object> b) { return svc.ping(ctx(a), b); }
    @GetMapping("/locations") public List<Map<String, Object>> locations(Authentication a) { return svc.locations(ctx(a)); }
    @GetMapping("/route") public List<Map<String, Object>> route(Authentication a, @RequestParam String day, @RequestParam(required = false) String email) { return svc.dayRoute(ctx(a), email, day); }
    @GetMapping("/jobs") public List<Map<String, Object>> jobs(Authentication a, @RequestParam(required = false) String status, @RequestParam(required = false) String mine) { return svc.jobs(ctx(a), status, mine); }
    @PostMapping("/jobs") public ResponseEntity<Map<String, Object>> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.createJob(ctx(a), b)); }
    @GetMapping("/jobs/{id}") public Map<String, Object> get(Authentication a, @PathVariable String id) { return svc.getJob(ctx(a), id); }
    @GetMapping("/jobs/{id}/suggest") public List<Map<String, Object>> suggest(Authentication a, @PathVariable String id, @RequestParam String start) { return svc.suggest(ctx(a), id, start); }
    @PostMapping("/jobs/{id}/assign") public Map<String, Object> assign(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.assign(ctx(a), id, b); }
    @PostMapping("/jobs/{id}/{step:dispatch|en-route|on-site}") public Map<String, Object> step(Authentication a, @PathVariable String id, @PathVariable String step) { return svc.advance(ctx(a), id, switch (step) { case "dispatch" -> "DISPATCHED"; case "en-route" -> "EN_ROUTE"; default -> "ON_SITE"; }); }
    @PostMapping("/jobs/{id}/checklist/{index}") public Map<String, Object> tick(Authentication a, @PathVariable String id, @PathVariable int index, @RequestBody Map<String, Object> b) { return svc.tick(ctx(a), id, index, !Boolean.FALSE.equals(b.get("done"))); }
    @PostMapping("/jobs/{id}/parts") public Map<String, Object> part(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.usePart(ctx(a), id, b); }
    @PostMapping("/jobs/{id}/complete") public Map<String, Object> complete(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.complete(ctx(a), id, b); }
    @PostMapping("/jobs/{id}/cancel") public Map<String, Object> cancel(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.cancelJob(ctx(a), id, String.valueOf(b.get("reason"))); }
    @PostMapping("/jobs/{id}/invoice-draft") public Map<String, Object> draft(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.invoiceDraft(ctx(a), id, b); }
    @PostMapping("/jobs/{id}/invoiced") public Map<String, Object> invoiced(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.markInvoiced(ctx(a), id, String.valueOf(b.get("reference"))); }
    @GetMapping("/contracts") public List<Map<String, Object>> contracts(Authentication a) { return svc.contracts(ctx(a)); }
    @PostMapping("/contracts") public ResponseEntity<Map<String, Object>> addContract(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.saveContract(ctx(a), null, b)); }
    @PutMapping("/contracts/{id}") public Map<String, Object> editContract(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.saveContract(ctx(a), id, b); }
    @PostMapping("/contracts/generate") public Map<String, Object> generate(Authentication a, @RequestParam(defaultValue = "14") int days) { return svc.generateDue(ctx(a), days); }
    @GetMapping("/deliveries") public List<Map<String, Object>> deliveries(Authentication a) { return svc.deliveries(ctx(a)); }
    @PostMapping("/deliveries") public ResponseEntity<Map<String, Object>> addDelivery(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.createDelivery(ctx(a), b)); }
    @PostMapping("/deliveries/{id}/{step:out|delivered|failed|retry}") public Map<String, Object> dstep(Authentication a, @PathVariable String id, @PathVariable String step, @RequestBody(required = false) Map<String, Object> b) { return svc.deliveryStep(ctx(a), id, step, b == null ? Map.of() : b); }
    @GetMapping("/analytics") public Map<String, Object> analytics(Authentication a) { return svc.analytics(ctx(a)); }
}
