package com.prowosma.backend.devqa;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Software development and QA under /api/devqa. Members raise and work issues and record test results; managers run projects, sprints and releases. */
@RestController
@RequestMapping("/api/devqa")
public class DevQaController {
    private final OpsContext context;
    private final DevQaService svc;

    private final DevQaIntegrations integ;
    public DevQaController(OpsContext context, DevQaService svc, DevQaIntegrations integ) { this.context = context; this.svc = svc; this.integ = integ; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.DEVQA); }
    private static <T> ResponseEntity<T> created(T b) { return ResponseEntity.status(201).body(b); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/projects") public List<Map<String, Object>> projects(Authentication a) { return svc.projects(ctx(a)); }
    @PostMapping("/projects") public ResponseEntity<Map<String, Object>> project(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.createProject(ctx(a), b)); }
    @GetMapping("/issues") public List<Map<String, Object>> issues(Authentication a, @RequestParam String projectId, @RequestParam(required = false) String type, @RequestParam(required = false) String status, @RequestParam(required = false) String sprintId, @RequestParam(required = false) String q) { return svc.issues(ctx(a), projectId, type, status, sprintId, q); }
    @PostMapping("/issues") public ResponseEntity<Map<String, Object>> issue(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.createIssue(ctx(a), b)); }
    @GetMapping("/issues/{id}") public Map<String, Object> getIssue(Authentication a, @PathVariable String id) { return svc.getIssue(ctx(a), id); }
    @PutMapping("/issues/{id}") public Map<String, Object> editIssue(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.editIssue(ctx(a), id, b); }
    @PostMapping("/issues/{id}/transition") public Map<String, Object> transition(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.transition(ctx(a), id, String.valueOf(b.get("to")), b.get("note") == null ? null : String.valueOf(b.get("note"))); }
    @GetMapping("/sprints") public List<Map<String, Object>> sprints(Authentication a, @RequestParam String projectId) { return svc.sprints(ctx(a), projectId); }
    @PostMapping("/sprints") public ResponseEntity<Map<String, Object>> sprint(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.createSprint(ctx(a), b)); }
    @PostMapping("/sprints/{id}/start") public Map<String, Object> start(Authentication a, @PathVariable String id) { return svc.startSprint(ctx(a), id); }
    @PostMapping("/sprints/{id}/close") public Map<String, Object> close(Authentication a, @PathVariable String id) { return svc.closeSprint(ctx(a), id); }
    @GetMapping("/releases") public List<Map<String, Object>> releases(Authentication a, @RequestParam String projectId) { return svc.releases(ctx(a), projectId); }
    @PostMapping("/releases") public ResponseEntity<Map<String, Object>> release(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.createRelease(ctx(a), b)); }
    @GetMapping("/releases/{id}/readiness") public Map<String, Object> readiness(Authentication a, @PathVariable String id) { return svc.readiness(ctx(a), id); }
    @PostMapping("/releases/{id}/ship") public Map<String, Object> ship(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { Map<String, Object> x = b == null ? Map.of() : b; return svc.ship(ctx(a), id, Boolean.TRUE.equals(x.get("override")), x.get("reason") == null ? null : String.valueOf(x.get("reason"))); }
    @GetMapping("/environments") public List<Map<String, Object>> envs(Authentication a) { return svc.envs(ctx(a)); }
    @PostMapping("/environments") public ResponseEntity<Map<String, Object>> env(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.saveEnv(ctx(a), b)); }
    @GetMapping("/test-data") public List<Map<String, Object>> data(Authentication a) { return svc.data(ctx(a)); }
    @PostMapping("/test-data") public ResponseEntity<Map<String, Object>> addData(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.saveData(ctx(a), b)); }
    @GetMapping("/cases") public List<Map<String, Object>> cases(Authentication a, @RequestParam String projectId) { return svc.cases(ctx(a), projectId); }
    @PostMapping("/cases") public ResponseEntity<Map<String, Object>> addCase(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.saveCase(ctx(a), null, b)); }
    @PutMapping("/cases/{id}") public Map<String, Object> editCase(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.saveCase(ctx(a), id, b); }
    @GetMapping("/runs") public List<Map<String, Object>> runs(Authentication a, @RequestParam String projectId) { return svc.runs(ctx(a), projectId); }
    @PostMapping("/runs") public ResponseEntity<Map<String, Object>> startRun(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.startRun(ctx(a), b)); }
    @PostMapping("/runs/{id}/results/{caseId}") public Map<String, Object> result(Authentication a, @PathVariable String id, @PathVariable String caseId, @RequestBody Map<String, Object> b) { return svc.recordResult(ctx(a), id, caseId, b); }
    @PostMapping("/runs/{id}/finish") public Map<String, Object> finish(Authentication a, @PathVariable String id) { return svc.finishRun(ctx(a), id); }
    @GetMapping("/traceability") public List<Map<String, Object>> trace(Authentication a, @RequestParam String projectId) { return svc.traceability(ctx(a), projectId); }
    @GetMapping("/builds") public List<Map<String, Object>> builds(Authentication a, @RequestParam String projectId) { return svc.builds(ctx(a), projectId); }
    @PostMapping("/builds") public ResponseEntity<Map<String, Object>> build(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.recordBuild(ctx(a), b)); }
    @GetMapping("/deployments") public List<Map<String, Object>> deploys(Authentication a, @RequestParam String projectId) { return svc.deploys(ctx(a), projectId); }
    @PostMapping("/deployments") public ResponseEntity<Map<String, Object>> deploy(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.recordDeploy(ctx(a), b)); }
    @GetMapping("/incidents") public List<Map<String, Object>> incidents(Authentication a) { return svc.incidents(ctx(a)); }
    @PostMapping("/incidents") public ResponseEntity<Map<String, Object>> incident(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.openIncident(ctx(a), b)); }
    @PostMapping("/incidents/{id}/{action:note|mitigate|resolve|rca|postmortem|close}") public Map<String, Object> incidentAct(Authentication a, @PathVariable String id, @PathVariable String action, @RequestBody(required = false) Map<String, Object> b) { return svc.incidentUpdate(ctx(a), id, action, b == null ? Map.of() : b); }
    @GetMapping("/metrics") public Map<String, Object> metrics(Authentication a, @RequestParam String projectId) { return svc.metrics(ctx(a), projectId); }
    @GetMapping("/projects/{id}/ci") public Map<String, Object> ci(Authentication a, @PathVariable String id) { return integ.link(ctx(a), id); }
    @PutMapping("/ci") public Map<String, Object> saveCi(Authentication a, @RequestBody Map<String, Object> b) { return integ.saveLink(ctx(a), b); }
    @DeleteMapping("/projects/{id}/ci") public ResponseEntity<Void> unlinkCi(Authentication a, @PathVariable String id) { integ.unlink(ctx(a), id); return ResponseEntity.noContent().build(); }
    @PostMapping("/projects/{id}/ci/sync") public Map<String, Object> syncCi(Authentication a, @PathVariable String id) { return integ.syncBuilds(ctx(a), id); }
    @PostMapping("/runs/{id}/import/playwright") public Map<String, Object> playwright(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return integ.importPlaywright(ctx(a), id, b); }
}
