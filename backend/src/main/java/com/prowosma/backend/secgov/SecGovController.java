package com.prowosma.backend.secgov;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Security governance under /api/secgov. Managers run most of it; any member can read published policies, acknowledge them, report incidents and ask for approval. */
@RestController
@RequestMapping("/api/secgov")
public class SecGovController {
    private final OpsContext context;
    private final SecGovService svc;
    public SecGovController(OpsContext context, SecGovService svc) { this.context = context; this.svc = svc; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.SECGOV); }
    private static <T> ResponseEntity<T> created(T b) { return ResponseEntity.status(201).body(b); }
    private static String note(Map<String, Object> b) { return b == null || b.get("note") == null ? null : String.valueOf(b.get("note")); }

    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/sod") public List<Map<String, Object>> sod(Authentication a) { return svc.sodRules(ctx(a)); }
    @PostMapping("/sod") public ResponseEntity<Map<String, Object>> addSod(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.saveSodRule(ctx(a), b)); }
    @DeleteMapping("/sod/{id}") public Map<String, Object> delSod(Authentication a, @PathVariable String id) { return svc.deleteSod(ctx(a), id); }
    @GetMapping("/grants") public List<Map<String, Object>> grants(Authentication a) { return svc.grants(ctx(a)); }
    @PostMapping("/grants") public ResponseEntity<Map<String, Object>> grant(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.requestGrant(ctx(a), b)); }
    @PostMapping("/grants/{id}/approve") public Map<String, Object> approveGrant(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return svc.decideGrant(ctx(a), id, true, note(b)); }
    @PostMapping("/grants/{id}/reject") public Map<String, Object> rejectGrant(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.decideGrant(ctx(a), id, false, note(b)); }
    @PostMapping("/grants/{id}/revoke") public Map<String, Object> revokeGrant(Authentication a, @PathVariable String id) { return svc.revokeGrant(ctx(a), id); }
    @GetMapping("/reviews") public List<Map<String, Object>> reviews(Authentication a) { return svc.reviews(ctx(a)); }
    @PostMapping("/reviews") public ResponseEntity<Map<String, Object>> review(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.startReview(ctx(a), b)); }
    @PostMapping("/reviews/{id}/items/{index}") public Map<String, Object> decideItem(Authentication a, @PathVariable String id, @PathVariable int index, @RequestBody Map<String, Object> b) { return svc.decideItem(ctx(a), id, index, String.valueOf(b.get("decision")), note(b)); }
    @PostMapping("/reviews/{id}/items/{index}/actioned") public Map<String, Object> actioned(Authentication a, @PathVariable String id, @PathVariable int index) { return svc.markRevoked(ctx(a), id, index); }
    @PostMapping("/reviews/{id}/close") public Map<String, Object> closeReview(Authentication a, @PathVariable String id) { return svc.closeReview(ctx(a), id); }
    @GetMapping("/approvals") public List<Map<String, Object>> approvals(Authentication a) { return svc.approvals(ctx(a)); }
    @PostMapping("/approvals") public ResponseEntity<Map<String, Object>> reqApproval(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.requestApproval(ctx(a), b)); }
    @PostMapping("/approvals/{id}/approve") public Map<String, Object> approve(Authentication a, @PathVariable String id) { return svc.decideApproval(ctx(a), id, true, null); }
    @PostMapping("/approvals/{id}/reject") public Map<String, Object> reject(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.decideApproval(ctx(a), id, false, note(b)); }
    @GetMapping("/policies") public List<Map<String, Object>> policies(Authentication a) { return svc.policies(ctx(a)); }
    @PostMapping("/policies") public ResponseEntity<Map<String, Object>> addPolicy(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.savePolicy(ctx(a), null, b)); }
    @PutMapping("/policies/{id}") public Map<String, Object> editPolicy(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.savePolicy(ctx(a), id, b); }
    @PostMapping("/policies/{id}/publish") public Map<String, Object> publish(Authentication a, @PathVariable String id) { return svc.publishPolicy(ctx(a), id); }
    @PostMapping("/policies/{id}/acknowledge") public Map<String, Object> ack(Authentication a, @PathVariable String id) { return svc.acknowledge(ctx(a), id); }
    @GetMapping("/policies/{id}/pending") public List<String> pending(Authentication a, @PathVariable String id) { return svc.notAcknowledged(ctx(a), id); }
    @GetMapping("/data-register") public List<Map<String, Object>> data(Authentication a) { return svc.data(ctx(a)); }
    @PostMapping("/data-register") public ResponseEntity<Map<String, Object>> addData(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.saveData(ctx(a), null, b)); }
    @PutMapping("/data-register/{id}") public Map<String, Object> editData(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.saveData(ctx(a), id, b); }
    @PutMapping("/privacy-days") public Map<String, Object> days(Authentication a, @RequestBody Map<String, Object> b) { return svc.setPrivacyDays(ctx(a), Integer.parseInt(String.valueOf(b.get("days")))); }
    @GetMapping("/privacy") public List<Map<String, Object>> privacy(Authentication a) { return svc.privacy(ctx(a)); }
    @PostMapping("/privacy") public ResponseEntity<Map<String, Object>> openPrivacy(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.openPrivacy(ctx(a), b)); }
    @PostMapping("/privacy/{id}/step") public Map<String, Object> privacyStep(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.privacyStep(ctx(a), id, String.valueOf(b.get("to")), note(b)); }
    @GetMapping("/incidents") public List<Map<String, Object>> incidents(Authentication a) { return svc.incidents(ctx(a)); }
    @PostMapping("/incidents") public ResponseEntity<Map<String, Object>> report(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.reportIncident(ctx(a), b)); }
    @PostMapping("/incidents/{id}/step") public Map<String, Object> incStep(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.incidentStep(ctx(a), id, String.valueOf(b.get("to")), b); }
    @PutMapping("/incidents/{id}/facts") public Map<String, Object> incFacts(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.incidentFacts(ctx(a), id, b); }
    @GetMapping("/risks") public List<Map<String, Object>> risks(Authentication a) { return svc.risks(ctx(a)); }
    @PostMapping("/risks") public ResponseEntity<Map<String, Object>> addRisk(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.saveRisk(ctx(a), null, b)); }
    @PutMapping("/risks/{id}") public Map<String, Object> editRisk(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.saveRisk(ctx(a), id, b); }
    @GetMapping("/backups") public Map<String, Object> backups(Authentication a, @RequestParam(defaultValue = "90") int restoreTestEveryDays) { return svc.backups(ctx(a), restoreTestEveryDays); }
    @PostMapping("/backups") public ResponseEntity<Map<String, Object>> addBackup(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.recordBackup(ctx(a), b)); }
    @GetMapping("/frameworks") public List<Map<String, Object>> frameworks(Authentication a) { return svc.frameworks(ctx(a)); }
    @PostMapping("/frameworks") public ResponseEntity<Map<String, Object>> addFramework(Authentication a, @RequestBody Map<String, Object> b) { return created(svc.saveFramework(ctx(a), b)); }
    @PostMapping("/frameworks/{id}/controls") public Map<String, Object> control(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return svc.saveControl(ctx(a), id, b); }
    @PostMapping("/frameworks/{id}/controls/{code}/evidence") public Map<String, Object> evidence(Authentication a, @PathVariable String id, @PathVariable String code, @RequestBody Map<String, Object> b) { return svc.addEvidence(ctx(a), id, code, b); }
    @PostMapping("/audit/seal") public Map<String, Object> seal(Authentication a) { return svc.seal(ctx(a)); }
    @GetMapping("/audit/verify") public Map<String, Object> verify(Authentication a) { return svc.verifySeals(ctx(a)); }
    @GetMapping("/audit/latest-seal") public Map<String, Object> latest(Authentication a) { return svc.latestSeal(ctx(a)); }
    @GetMapping("/audit") public List<Map<String, Object>> audit(Authentication a, @RequestParam(required = false) String module, @RequestParam(defaultValue = "200") int limit) { return svc.auditTrail(ctx(a), module, limit); }
}
