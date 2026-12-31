package com.prowosma.backend.hr.perf;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.perf.PerfModels.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Performance under /api/hr/perf. Who sees what is decided in {@link PerfService}; this class only passes the signed-in person through. */
@RestController
@RequestMapping("/api/hr/perf")
public class PerfController {
    private final HrContext context; private final PerfService perf; private final PerfCareers careers;
    public PerfController(HrContext context, PerfService perf, PerfCareers careers) { this.context = context; this.perf = perf; this.careers = careers; }
    private HrContext.Ctx ctx(Authentication a) { return context.of(a.getName()); }

    @GetMapping("/cycles") public List<Cycle> cycles(Authentication a) { return perf.cycles(ctx(a)); }
    @PostMapping("/cycles") public ResponseEntity<Cycle> createCycle(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(perf.saveCycle(ctx(a), null, b)); }
    @PutMapping("/cycles/{id}") public Cycle updateCycle(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return perf.saveCycle(ctx(a), id, b); }
    @PostMapping("/cycles/{id}/advance") public Cycle advance(Authentication a, @PathVariable String id) { return perf.advance(ctx(a), id); }
    @GetMapping("/cycles/{id}/reviews") public List<Map<String, Object>> reviews(Authentication a, @PathVariable String id, @RequestParam(defaultValue = "MINE") String scope) { return perf.reviews(ctx(a), id, scope); }
    @GetMapping("/cycles/{id}/analytics") public Map<String, Object> analytics(Authentication a, @PathVariable String id) { return perf.analytics(ctx(a), id); }
    @GetMapping("/reviews/{id}") public Map<String, Object> review(Authentication a, @PathVariable String id) { return perf.getReview(ctx(a), id); }
    @PostMapping("/reviews/{id}/self") public Map<String, Object> self(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return perf.submitSelf(ctx(a), id, b); }
    @PostMapping("/reviews/{id}/manager") public Map<String, Object> manager(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return perf.submitManager(ctx(a), id, b); }
    @PostMapping("/reviews/{id}/peers") public Map<String, Object> peers(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { List<String> l = new ArrayList<>(); if (b.get("peerIds") instanceof List<?> x) x.forEach(o -> l.add(String.valueOf(o))); return perf.setPeers(ctx(a), id, l); }
    @PostMapping("/reviews/{id}/peer-feedback") public ResponseEntity<Void> peerFeedback(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { perf.peerFeedback(ctx(a), id, b); return ResponseEntity.status(HttpStatus.CREATED).build(); }
    @GetMapping("/reviews/{id}/peer-summary") public Map<String, Object> peerSummary(Authentication a, @PathVariable String id) { return perf.peerSummary(ctx(a), id); }
    @PutMapping("/reviews/{id}/goals") public Map<String, Object> linkGoals(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return perf.linkGoals(ctx(a), id, b); }
    @PostMapping("/reviews/{id}/calibrate") public Map<String, Object> calibrate(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return perf.calibrate(ctx(a), id, b); }
    @PostMapping("/reviews/{id}/share") public Map<String, Object> share(Authentication a, @PathVariable String id) { return perf.share(ctx(a), id); }
    @PostMapping("/reviews/{id}/acknowledge") public Map<String, Object> acknowledge(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return perf.acknowledge(ctx(a), id, b.get("comment") == null ? null : String.valueOf(b.get("comment"))); }

    @PostMapping("/feedback") public ResponseEntity<Feedback> give(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(perf.give(ctx(a), b)); }
    @GetMapping("/feedback") public List<Map<String, Object>> feedback(Authentication a, @RequestParam(defaultValue = "RECEIVED") String direction) { return perf.feedback(ctx(a), direction); }

    @GetMapping("/one-on-ones") public List<Map<String, Object>> meetings(Authentication a) { return perf.meetings(ctx(a)); }
    @PostMapping("/one-on-ones") public ResponseEntity<Map<String, Object>> schedule(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(perf.scheduleMeeting(ctx(a), b)); }
    @PatchMapping("/one-on-ones/{id}") public Map<String, Object> updateMeeting(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return perf.updateMeeting(ctx(a), id, b); }

    @GetMapping("/plans") public List<Plan> plans(Authentication a, @RequestParam String employeeId) { return perf.plans(ctx(a), employeeId); }
    @PostMapping("/plans") public ResponseEntity<Plan> createPlan(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(perf.createPlan(ctx(a), b)); }
    @PatchMapping("/plans/{id}") public Plan updatePlan(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return perf.updatePlan(ctx(a), id, b); }

    @GetMapping("/roles/{designationId}") public RoleCompetencies role(Authentication a, @PathVariable String designationId) { return perf.role(ctx(a), designationId); }
    @PutMapping("/roles/{designationId}") public RoleCompetencies saveRole(Authentication a, @PathVariable String designationId, @RequestBody Map<String, Object> b) { return perf.saveRole(ctx(a), designationId, b); }
    @GetMapping("/gaps/{employeeId}") public Map<String, Object> gaps(Authentication a, @PathVariable String employeeId) { return perf.gaps(ctx(a), employeeId); }
    @GetMapping("/careers/families") public List<Map<String, Object>> careerFamilies(Authentication a) { return careers.families(ctx(a)); }
    @PostMapping("/careers/families") public ResponseEntity<Map<String, Object>> addFamily(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(careers.saveFamily(ctx(a), null, b)); }
    @PutMapping("/careers/families/{id}") public Map<String, Object> saveFamily(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return careers.saveFamily(ctx(a), id, b); }
    @GetMapping("/careers/levels") public List<Map<String, Object>> careerLevels(Authentication a, @RequestParam(required = false) String familyId) { return careers.levels(ctx(a), familyId); }
    @PostMapping("/careers/levels") public ResponseEntity<Map<String, Object>> addLevel(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(careers.saveLevel(ctx(a), null, b)); }
    @PutMapping("/careers/levels/{id}") public Map<String, Object> saveLevel(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return careers.saveLevel(ctx(a), id, b); }
    @DeleteMapping("/careers/levels/{id}") public Map<String, Object> deleteLevel(Authentication a, @PathVariable String id) { return careers.deleteLevel(ctx(a), id); }
    @GetMapping("/careers/matrix") public Map<String, Object> careerMatrix(Authentication a, @RequestParam(required = false) String familyId) { return careers.matrix(ctx(a), familyId); }
    @GetMapping("/careers/me") public Map<String, Object> careerMe(Authentication a) { return careers.me(ctx(a)); }
    @PutMapping("/careers/me") public Map<String, Object> saveCareerMe(Authentication a, @RequestBody Map<String, Object> b) { return careers.saveMyProfile(ctx(a), b); }
    @GetMapping("/careers/employees/{id}") public Map<String, Object> careerOf(Authentication a, @PathVariable String id) { return careers.employeeView(ctx(a), id); }
    @PutMapping("/careers/employees/{id}/level") public Map<String, Object> setCareerLevel(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return careers.setLevel(ctx(a), id, b); }
    @PostMapping("/careers/growth-plans") public ResponseEntity<Plan> growthPlan(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(careers.growthPlan(ctx(a), b)); }
    @GetMapping("/careers/openings") public List<Map<String, Object>> openings(Authentication a) { return careers.openings(ctx(a)); }
    @PostMapping("/careers/openings/{jobId}/apply") public ResponseEntity<Map<String, Object>> applyInternal(Authentication a, @PathVariable String jobId, @RequestBody(required = false) Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(careers.applyInternal(ctx(a), jobId, b)); }
    @PostMapping("/careers/openings/{jobId}/withdraw") public Map<String, Object> withdrawInternal(Authentication a, @PathVariable String jobId) { return careers.withdrawInternal(ctx(a), jobId); }
    @GetMapping("/careers/my-applications") public List<Map<String, Object>> myApplications(Authentication a) { return careers.myApplications(ctx(a)); }

    @GetMapping("/succession") public List<Map<String, Object>> succession(Authentication a) { return perf.succession(ctx(a)); }
    @PostMapping("/succession") public ResponseEntity<Succession> createSuccession(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(perf.saveSuccession(ctx(a), null, b)); }
    @PutMapping("/succession/{id}") public Succession updateSuccession(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return perf.saveSuccession(ctx(a), id, b); }

    @ExceptionHandler(HrException.class)
    public ResponseEntity<Map<String, Object>> handle(HrException e) {
        Map<String, Object> body = new LinkedHashMap<>(); body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
