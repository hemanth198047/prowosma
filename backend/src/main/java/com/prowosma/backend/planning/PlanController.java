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

    private final PlnBudgets budgets;
    public PlanController(OpsContext context, PlanService svc, PlnBudgets budgets) { this.context = context; this.svc = svc; this.budgets = budgets; }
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
    @GetMapping("/budgets") public List<Map<String, Object>> budgetList(Authentication a) { return budgets.list(ctx(a)); }
    @PostMapping("/budgets") public ResponseEntity<Map<String, Object>> budgetCreate(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(budgets.create(ctx(a), b)); }
    @GetMapping("/budgets/{id}") public Map<String, Object> budgetGet(Authentication a, @PathVariable String id) { return budgets.get(ctx(a), id); }
    @PutMapping("/budgets/{id}/settings") public Map<String, Object> budgetSettings(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return budgets.settings(ctx(a), id, b); }
    @PostMapping("/budgets/{id}/versions") public ResponseEntity<Map<String, Object>> budgetNewVersion(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(budgets.newVersion(ctx(a), id, b)); }
    @GetMapping("/budgets/{id}/versions/{vid}") public Map<String, Object> budgetVersion(Authentication a, @PathVariable String id, @PathVariable String vid) { return budgets.getVersion(ctx(a), id, vid); }
    @PutMapping("/budgets/{id}/versions/{vid}/lines") public Map<String, Object> budgetLines(Authentication a, @PathVariable String id, @PathVariable String vid, @RequestBody Map<String, Object> b) { return budgets.putLines(ctx(a), id, vid, b); }
    @PostMapping("/budgets/{id}/versions/{vid}/refresh-drivers") public Map<String, Object> budgetDrivers(Authentication a, @PathVariable String id, @PathVariable String vid) { return budgets.refreshDrivers(ctx(a), id, vid); }
    @PostMapping("/budgets/{id}/versions/{vid}/roll") public ResponseEntity<Map<String, Object>> budgetRoll(Authentication a, @PathVariable String id, @PathVariable String vid) { return ResponseEntity.status(201).body(budgets.roll(ctx(a), id, vid)); }
    @PostMapping("/budgets/{id}/versions/{vid}/submit") public Map<String, Object> budgetSubmit(Authentication a, @PathVariable String id, @PathVariable String vid) { return budgets.submit(ctx(a), id, vid); }
    @PostMapping("/budgets/{id}/versions/{vid}/validate") public Map<String, Object> budgetValidate(Authentication a, @PathVariable String id, @PathVariable String vid) { return budgets.validate(ctx(a), id, vid); }
    @PostMapping("/budgets/{id}/versions/{vid}/return") public Map<String, Object> budgetReturn(Authentication a, @PathVariable String id, @PathVariable String vid, @RequestBody Map<String, Object> b) { return budgets.returnVersion(ctx(a), id, vid, b); }
    @PostMapping("/budgets/{id}/versions/{vid}/approve") public Map<String, Object> budgetApprove(Authentication a, @PathVariable String id, @PathVariable String vid) { return budgets.approve(ctx(a), id, vid); }
    @GetMapping("/budgets/{id}/compare") public Map<String, Object> budgetCompare(Authentication a, @PathVariable String id, @RequestParam String from, @RequestParam String to) { return budgets.compare(ctx(a), id, from, to); }
    @GetMapping("/budgets/{id}/variance") public Map<String, Object> budgetVariance2(Authentication a, @PathVariable String id, @RequestParam(required = false) String version) { return budgets.variance(ctx(a), id, version); }
    @GetMapping("/items/{kind}") public List<Map<String, Object>> items(Authentication a, @PathVariable String kind) { return svc.items(ctx(a), kind); }
    @PostMapping("/items/{kind}") public ResponseEntity<Map<String, Object>> addItem(Authentication a, @PathVariable String kind, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.saveItem(ctx(a), kind, null, b)); }
    @PutMapping("/items/{kind}/{id}") public Map<String, Object> editItem(Authentication a, @PathVariable String kind, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.saveItem(ctx(a), kind, id, b); }
    @DeleteMapping("/items/{id}") public Map<String, Object> delItem(Authentication a, @PathVariable String id) { return svc.deleteItem(ctx(a), id); }
}
