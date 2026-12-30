package com.prowosma.backend.timeplan;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.schedule.ScheduleService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Time policy, rates, costing, budgets, capacity planning and focus sessions under /api/timeplan. Uses the Schedule module's feature switch and managers. */
@RestController
@RequestMapping("/api/timeplan")
public class TimePlanController {
    private final OpsContext context;
    private final TimePlanService svc;

    private final TimeAttribution attribution;

    public TimePlanController(OpsContext context, TimePlanService svc, TimeAttribution attribution) { this.context = context; this.svc = svc; this.attribution = attribution; }

    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), ScheduleService.MODULE); }

    @GetMapping("/policy") public TimePolicy policy(Authentication a) { return svc.policy(ctx(a).org()); }
    @PutMapping("/policy") public TimePolicy savePolicy(Authentication a, @RequestBody Map<String, Object> b) { return svc.savePolicy(ctx(a), b); }

    @GetMapping("/rates") public List<TimeRate> rates(Authentication a) { return svc.listRates(ctx(a)); }
    @PutMapping("/rates/{email}") public TimeRate saveRate(Authentication a, @PathVariable String email, @RequestBody Map<String, Object> b) { return svc.saveRate(ctx(a), email, b); }

    @GetMapping("/costing") public List<Map<String, Object>> costing(Authentication a, @RequestParam(required = false) String projectId) { return svc.costing(ctx(a), projectId); }
    @PutMapping("/budgets/{projectId}") public Map<String, Object> budget(Authentication a, @PathVariable String projectId, @RequestBody Map<String, Object> b) { return svc.saveBudget(ctx(a), projectId, b); }

    @GetMapping("/month") public Map<String, Object> month(Authentication a, @RequestParam String month, @RequestParam(required = false) String email) { return svc.month(ctx(a), month, email); }
    @GetMapping("/entries") public List<Map<String, Object>> entries(Authentication a, @RequestParam String from, @RequestParam String to, @RequestParam(required = false) String email) { return svc.entries(ctx(a), from, to, email); }
    @GetMapping("/overtime") public Map<String, Object> overtime(Authentication a, @RequestParam(required = false) String week) { return svc.overtime(ctx(a), week); }
    @PutMapping("/tasks/{taskId}/logs/{logId}") public Map<String, Object> correct(Authentication a, @PathVariable String taskId, @PathVariable String logId, @RequestBody Map<String, Object> b) { return svc.correct(ctx(a), taskId, logId, b); }

    @GetMapping("/unassigned") public Map<String, Object> unassigned(Authentication a, @RequestParam(required = false) String projectId) { return attribution.list(ctx(a), projectId); }
    @GetMapping("/unassigned/report") public Map<String, Object> unassignedReport(Authentication a) { return attribution.report(ctx(a)); }
    @GetMapping("/unassigned/history") public List<Map<String, Object>> attributionHistory(Authentication a) { return attribution.history(ctx(a)); }
    @PostMapping("/unassigned/preview") public Map<String, Object> previewMapping(Authentication a, @RequestBody Map<String, Object> b) { return attribution.preview(ctx(a), b); }
    @PostMapping("/unassigned/apply") public Map<String, Object> applyMapping(Authentication a, @RequestBody Map<String, Object> b) { return attribution.apply(ctx(a), b); }
    @PostMapping("/unassigned/undo/{batch}") public Map<String, Object> undoMapping(Authentication a, @PathVariable String batch, @RequestBody Map<String, Object> b) { return attribution.undo(ctx(a), batch, String.valueOf(b.getOrDefault("reason", ""))); }

    @GetMapping("/allocations") public List<TimeAlloc> allocations(Authentication a) { return svc.allocations(ctx(a)); }
    @PostMapping("/allocations") public ResponseEntity<TimeAlloc> addAllocation(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.addAllocation(ctx(a), b)); }
    @PutMapping("/allocations/{id}") public TimeAlloc editAllocation(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.editAllocation(ctx(a), id, b); }
    @DeleteMapping("/allocations/{id}") public ResponseEntity<Void> deleteAllocation(Authentication a, @PathVariable String id) { svc.deleteAllocation(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/forecast") public Map<String, Object> forecast(Authentication a, @RequestParam(required = false) String from, @RequestParam(defaultValue = "8") int weeks) { return svc.forecast(ctx(a), from, weeks); }
    @GetMapping("/balance") public List<Map<String, Object>> balance(Authentication a, @RequestParam(required = false) String from, @RequestParam(defaultValue = "8") int weeks) { return svc.balance(ctx(a), from, weeks); }

    @GetMapping("/trends") public Map<String, Object> trends(Authentication a, @RequestParam(defaultValue = "8") int weeks, @RequestParam(required = false) String email) { return svc.trends(ctx(a), weeks, email); }
    @GetMapping("/day-plan") public Map<String, Object> dayPlan(Authentication a, @RequestParam(required = false) String date) { return svc.dayPlan(ctx(a), date); }
    @PutMapping("/day-plan") @SuppressWarnings("unchecked") public Map<String, Object> saveDayPlan(Authentication a, @RequestParam String date, @RequestBody Map<String, Object> b) { return svc.saveDayPlan(ctx(a), date, (List<Map<String, Object>>) b.get("items")); }

    @GetMapping("/focus") public Map<String, Object> focus(Authentication a) { return svc.myFocus(ctx(a)); }
    @PostMapping("/focus") public ResponseEntity<Map<String, Object>> startFocus(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(svc.startFocus(ctx(a), b)); }
    @PostMapping("/focus/{id}/stop") public Map<String, Object> stopFocus(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) {
        boolean log = b != null && Boolean.parseBoolean(String.valueOf(b.get("logTime"))), bill = b == null || b.get("billable") == null || Boolean.parseBoolean(String.valueOf(b.get("billable")));
        return svc.stopFocus(ctx(a), id, log, bill);
    }
    @PutMapping("/focus-goal") public Map<String, Object> focusGoal(Authentication a, @RequestBody Map<String, Object> b) { return svc.setFocusGoal(ctx(a), Integer.parseInt(String.valueOf(b.getOrDefault("dailyGoalMin", 0)))); }
}
