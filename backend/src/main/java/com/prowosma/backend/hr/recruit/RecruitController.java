package com.prowosma.backend.hr.recruit;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Recruitment under /api/hr/recruiting. Same session, workspace and feature switch as the rest of HR. */
@RestController
@RequestMapping("/api/hr/recruiting")
public class RecruitController {
    private final HrContext context;
    private final HrRecruitment rec;

    private final RecCareers careers; private final RecResumes resumes; private final RecChecks checks;

    public RecruitController(HrContext context, HrRecruitment rec, RecCareers careers, RecResumes resumes, RecChecks checks) { this.context = context; this.rec = rec; this.careers = careers; this.resumes = resumes; this.checks = checks; }

    private HrContext.Ctx ctx(Authentication a) { return context.of(a.getName()); }
    private static String note(Map<String, Object> b) { return b == null || b.get("note") == null ? null : String.valueOf(b.get("note")); }

    @GetMapping("/requisitions") public List<Map<String, Object>> requisitions(Authentication a) { return rec.requisitions(ctx(a)); }
    @PostMapping("/requisitions") public ResponseEntity<Map<String, Object>> addRequisition(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(rec.saveRequisition(ctx(a), b)); }
    @PostMapping("/requisitions/{id}/submit") public Map<String, Object> submitRequisition(Authentication a, @PathVariable String id) { return rec.submitRequisition(ctx(a), id); }
    @PostMapping("/requisitions/{id}/approve") public Map<String, Object> approveRequisition(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return rec.decideRequisition(ctx(a), id, true, note(b)); }
    @PostMapping("/requisitions/{id}/reject") public Map<String, Object> rejectRequisition(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return rec.decideRequisition(ctx(a), id, false, note(b)); }

    @GetMapping("/jobs") public List<Map<String, Object>> jobs(Authentication a) { return rec.jobs(ctx(a)); }
    @PostMapping("/jobs") public ResponseEntity<Map<String, Object>> openJob(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(rec.openJob(ctx(a), b)); }
    @PostMapping("/jobs/{id}/close") public Map<String, Object> closeJob(Authentication a, @PathVariable String id) { return rec.closeJob(ctx(a), id); }

    @GetMapping("/candidates") public List<Map<String, Object>> candidates(Authentication a, @RequestParam(required = false) String q, @RequestParam(defaultValue = "false") boolean talentPool) { return rec.candidates(ctx(a), q, talentPool); }
    @PostMapping("/candidates") public ResponseEntity<Map<String, Object>> addCandidate(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(rec.addCandidate(ctx(a), b)); }
    @PutMapping("/candidates/{id}") public Map<String, Object> editCandidate(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return rec.editCandidate(ctx(a), id, b); }

    @GetMapping("/applications") public List<Map<String, Object>> applications(Authentication a, @RequestParam(required = false) String jobId, @RequestParam(required = false) String stage) { return rec.applications(ctx(a), jobId, stage); }
    @PostMapping("/applications") public ResponseEntity<Map<String, Object>> apply(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(rec.apply(ctx(a), b)); }
    @PostMapping("/applications/{id}/stage") public Map<String, Object> stage(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return rec.moveStage(ctx(a), id, b); }
    @PostMapping("/applications/{id}/interviews") public ResponseEntity<Map<String, Object>> schedule(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(rec.schedule(ctx(a), id, b)); }
    @PostMapping("/applications/{id}/offers") public ResponseEntity<Map<String, Object>> prepareOffer(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(rec.prepareOffer(ctx(a), id, b)); }

    @GetMapping("/interviews") public List<Map<String, Object>> interviews(Authentication a, @RequestParam(required = false) String applicationId) { return rec.interviews(ctx(a), applicationId); }
    @PostMapping("/interviews/{id}/cancel") public Map<String, Object> cancelInterview(Authentication a, @PathVariable String id) { return rec.cancelInterview(ctx(a), id); }
    @GetMapping("/interviews/{id}/scorecards") public List<Map<String, Object>> scorecards(Authentication a, @PathVariable String id) { return rec.scorecards(ctx(a), id); }
    @PostMapping("/interviews/{id}/scorecards") public ResponseEntity<Map<String, Object>> scorecard(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(rec.submitScorecard(ctx(a), id, b)); }

    @GetMapping("/offers") public List<Map<String, Object>> offers(Authentication a, @RequestParam(required = false) String applicationId) { return rec.offers(ctx(a), applicationId); }
    @PostMapping("/offers/{id}/submit") public Map<String, Object> submitOffer(Authentication a, @PathVariable String id) { return rec.submitOffer(ctx(a), id); }
    @PostMapping("/offers/{id}/approve") public Map<String, Object> approveOffer(Authentication a, @PathVariable String id) { return rec.approveOffer(ctx(a), id); }
    @PostMapping("/offers/{id}/sent") public Map<String, Object> sentOffer(Authentication a, @PathVariable String id) { return rec.markOfferSent(ctx(a), id); }
    @PostMapping("/offers/{id}/accepted") public Map<String, Object> acceptedOffer(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return rec.recordOfferAnswer(ctx(a), id, true, note(b)); }
    @PostMapping("/offers/{id}/declined") public Map<String, Object> declinedOffer(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return rec.recordOfferAnswer(ctx(a), id, false, note(b)); }
    @PostMapping("/offers/{id}/withdraw") public Map<String, Object> withdrawOffer(Authentication a, @PathVariable String id) { return rec.withdrawOffer(ctx(a), id); }
    @PostMapping("/offers/{id}/convert") public Map<String, Object> convert(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return rec.convertToEmployee(ctx(a), id, b == null ? Map.of() : b); }

    @GetMapping("/career-site") public Map<String, Object> careerSite(Authentication a) { return careers.site(ctx(a)); }
    @PutMapping("/career-site") public Map<String, Object> saveCareerSite(Authentication a, @RequestBody Map<String, Object> b) { return careers.saveSite(ctx(a), b); }
    @GetMapping("/costs") public List<Map<String, Object>> costs(Authentication a) { return careers.costs(ctx(a)); }
    @PostMapping("/costs") public ResponseEntity<Map<String, Object>> addCost(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(careers.addCost(ctx(a), b)); }
    @DeleteMapping("/costs/{id}") public Map<String, Object> deleteCost(Authentication a, @PathVariable String id) { return careers.deleteCost(ctx(a), id); }

    @GetMapping("/acknowledgements") public List<Map<String, Object>> acknowledgements(Authentication a) { return careers.acknowledgements(ctx(a)); }

    @PostMapping(value = "/candidates/{id}/resumes", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> uploadResume(Authentication a, @PathVariable String id, @RequestPart("file") org.springframework.web.multipart.MultipartFile file) throws java.io.IOException { return ResponseEntity.status(201).body(resumes.upload(ctx(a), id, file.getOriginalFilename(), file.getBytes())); }
    @GetMapping("/candidates/{id}/resumes") public List<Map<String, Object>> resumeList(Authentication a, @PathVariable String id) { return resumes.list(ctx(a), id); }
    @PostMapping("/resumes/{id}/verify") public Map<String, Object> verifyResume(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return resumes.verify(ctx(a), id, b); }
    @GetMapping("/resumes/{id}/file")
    public ResponseEntity<byte[]> resumeFile(Authentication a, @PathVariable String id) {
        org.bson.Document d = resumes.open(ctx(a), id);
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"" + d.getString("name") + "\"").header("X-Content-Type-Options", "nosniff").contentType(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM)
                .body(((org.bson.types.Binary) d.get("data")).getData());
    }

    @GetMapping("/check-providers") public List<Map<String, Object>> checkProviders(Authentication a) { return checks.providers(ctx(a)); }
    @PostMapping("/check-providers") public ResponseEntity<Map<String, Object>> addCheckProvider(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(checks.addProvider(ctx(a), b)); }
    @PostMapping("/check-providers/{id}/approve-commitment") public Map<String, Object> approveCheckProvider(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return checks.approveCommitment(ctx(a), id, b); }
    @PostMapping("/check-providers/{id}/deactivate") public Map<String, Object> deactivateCheckProvider(Authentication a, @PathVariable String id) { return checks.deactivateProvider(ctx(a), id); }
    @GetMapping("/applications/{id}/checks") public Map<String, Object> checksFor(Authentication a, @PathVariable String id) { return checks.forApplication(ctx(a), id); }
    @PostMapping("/applications/{id}/check-consents") public ResponseEntity<Map<String, Object>> recordCheckConsent(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(checks.recordConsent(ctx(a), id, b)); }
    @PostMapping("/check-consents/{id}/withdraw") public Map<String, Object> withdrawCheckConsent(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return checks.withdrawConsent(ctx(a), id, b); }
    @PostMapping("/applications/{id}/checks") public ResponseEntity<Map<String, Object>> requestCheck(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(checks.request(ctx(a), id, b)); }
    @PostMapping("/checks/{id}/result") public Map<String, Object> checkResult(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return checks.recordResult(ctx(a), id, b); }
    @PostMapping("/checks/{id}/review") public Map<String, Object> reviewCheck(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return checks.review(ctx(a), id, b); }

    @GetMapping("/analytics") public Map<String, Object> analytics(Authentication a) { return rec.analytics(ctx(a)); }

    @ExceptionHandler(HrException.class)
    public ResponseEntity<Map<String, Object>> handle(HrException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
