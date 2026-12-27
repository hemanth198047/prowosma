package com.prowosma.backend.planning;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Business planning under /api/planning. Read for members, changes for managers. Simulation only: nothing here touches accounting. */
@RestController
@RequestMapping("/api/planning")
public class PlanController {
    private final OpsContext context;
    private final PlanService svc;

    public PlanController(OpsContext context, PlanService svc) { this.context = context; this.svc = svc; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.PLANNING); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/plans") public List<Map<String, Object>> plans(Authentication a) { return svc.plans(ctx(a)); }
    @PostMapping("/plans") public ResponseEntity<Map<String, Object>> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.createPlan(ctx(a), b)); }
    @GetMapping("/plans/{id}") public Map<String, Object> get(Authentication a, @PathVariable String id) { return svc.getPlan(ctx(a), id); }
    @PostMapping("/plans/{id}/scenarios") public Map<String, Object> addScenario(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.addScenario(ctx(a), id, b); }
    @PutMapping("/plans/{id}/scenarios/{name}/drivers") public Map<String, Object> drivers(Authentication a, @PathVariable String id, @PathVariable String name, @RequestBody Map<String, Object> b) { return svc.setDrivers(ctx(a), id, name, b); }
    @PutMapping("/plans/{id}/scenarios/{name}/lines") public Map<String, Object> lines(Authentication a, @PathVariable String id, @PathVariable String name, @RequestBody Map<String, Object> b) { return svc.setLines(ctx(a), id, name, b); }
    @PutMapping("/plans/{id}/scenarios/{name}/team") public Map<String, Object> team(Authentication a, @PathVariable String id, @PathVariable String name, @RequestBody Map<String, Object> b) { return svc.setTeam(ctx(a), id, name, b); }
    @PutMapping("/plans/{id}/scenarios/{name}/break-even") public Map<String, Object> be(Authentication a, @PathVariable String id, @PathVariable String name, @RequestBody Map<String, Object> b) { return svc.setBreakEven(ctx(a), id, name, b); }
    @PutMapping("/plans/{id}/actuals/{month}") public Map<String, Object> actual(Authentication a, @PathVariable String id, @PathVariable int month, @RequestBody Map<String, Object> b) { return svc.setActual(ctx(a), id, month, b); }
    @GetMapping("/plans/{id}/scenarios/{name}/result") public Map<String, Object> result(Authentication a, @PathVariable String id, @PathVariable String name, @RequestParam(defaultValue = "false") boolean forecast) { return svc.result(ctx(a), id, name, forecast); }
    @GetMapping("/plans/{id}/compare") public List<Map<String, Object>> compare(Authentication a, @PathVariable String id) { return svc.compare(ctx(a), id); }
    @GetMapping("/plans/{id}/scenarios/{name}/sensitivity") public List<Map<String, Object>> sens(Authentication a, @PathVariable String id, @PathVariable String name, @RequestParam String driver, @RequestParam(required = false) String steps) { return svc.sensitivity(ctx(a), id, name, driver, steps); }
    @PostMapping("/plans/{id}/actuals/from-accounting") public Map<String, Object> actualsFromAccounting(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return svc.actualsFromAccounting(ctx(a), id, b == null ? Map.of() : b); }
    @PostMapping("/plans/{id}/scenarios/{name}/line-actuals") public Map<String, Object> lineActuals(Authentication a, @PathVariable String id, @PathVariable String name, @RequestBody(required = false) Map<String, Object> b) { return svc.lineActuals(ctx(a), id, name, b); }
    @PostMapping("/plans/{id}/budget/publish") public Map<String, Object> publishBudget(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.publishBudget(ctx(a), id, String.valueOf(b.get("scenario"))); }
    @GetMapping("/plans/{id}/budget/variance") public Map<String, Object> budgetVariance(Authentication a, @PathVariable String id) { return svc.budgetVsActual(ctx(a), id); }
    @PostMapping("/plans/{id}/submit") public Map<String, Object> submit(Authentication a, @PathVariable String id) { return svc.submit(ctx(a), id); }
    @PostMapping("/plans/{id}/approve") public Map<String, Object> approve(Authentication a, @PathVariable String id) { return svc.decide(ctx(a), id, true, null); }
    @PostMapping("/plans/{id}/return") public Map<String, Object> ret(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.decide(ctx(a), id, false, String.valueOf(b.get("note"))); }
    @GetMapping("/items/{kind}") public List<Map<String, Object>> items(Authentication a, @PathVariable String kind) { return svc.items(ctx(a), kind); }
    @PostMapping("/items/{kind}") public ResponseEntity<Map<String, Object>> addItem(Authentication a, @PathVariable String kind, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.saveItem(ctx(a), kind, null, b)); }
    @PutMapping("/items/{kind}/{id}") public Map<String, Object> editItem(Authentication a, @PathVariable String kind, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.saveItem(ctx(a), kind, id, b); }
    @DeleteMapping("/items/{id}") public Map<String, Object> delItem(Authentication a, @PathVariable String id) { return svc.deleteItem(ctx(a), id); }
}
