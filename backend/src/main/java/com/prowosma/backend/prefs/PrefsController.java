package com.prowosma.backend.prefs;

import com.prowosma.backend.ops.OpsContext;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/prefs")
public class PrefsController {
    private final OpsContext context;
    private final PrefsService svc;
    private final PrefsReview review;
    public PrefsController(OpsContext context, PrefsService svc, PrefsReview review) { this.context = context; this.svc = svc; this.review = review; }
    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), OpsContext.PREFS); }
    @GetMapping("/me") public Map<String, Object> me(Authentication a) { return Map.of("manager", ctx(a).manager()); }
    @GetMapping("/settings") public Map<String, Object> settings(Authentication a) { return svc.settings(ctx(a)); }
    @PutMapping("/settings") public Map<String, Object> save(Authentication a, @RequestBody Map<String, Object> b) { return svc.save(ctx(a), b); }
    @GetMapping("/translations/{lang}") public Map<String, String> bundle(Authentication a, @PathVariable String lang) { return svc.bundle(ctx(a), lang); }
    @PutMapping("/translations/{lang}") public Map<String, Object> set(Authentication a, @PathVariable String lang, @RequestBody Map<String, Object> b) { return svc.setText(ctx(a), lang, String.valueOf(b.get("key")), b.get("value") == null ? null : String.valueOf(b.get("value"))); }
    @DeleteMapping("/translations/{lang}/{key}") public Map<String, Object> clear(Authentication a, @PathVariable String lang, @PathVariable String key) { return svc.clearText(ctx(a), lang, key); }
    @GetMapping("/i18n/status") public Map<String, Object> i18nStatus(Authentication a) { return review.status(ctx(a)); }
    @GetMapping("/i18n/{lang}/items") public Map<String, Object> i18nItems(Authentication a, @PathVariable String lang, @RequestParam(required = false) String status) { return review.items(ctx(a), lang, status); }
    @PostMapping("/i18n/{lang}/submit") public Map<String, Object> i18nSubmit(Authentication a, @PathVariable String lang, @RequestBody Map<String, Object> b) { return review.submit(ctx(a), lang, b); }
    @PostMapping("/i18n/{lang}/decision") public Map<String, Object> i18nDecide(Authentication a, @PathVariable String lang, @RequestBody Map<String, Object> b) { return review.decide(ctx(a), lang, b); }
    @PostMapping("/i18n/{lang}/certify") public Map<String, Object> i18nCertify(Authentication a, @PathVariable String lang, @RequestBody Map<String, Object> b) { return review.certify(ctx(a), lang, b); }
    @GetMapping("/i18n/{lang}/reviewers") public java.util.List<Map<String, Object>> i18nReviewers(Authentication a, @PathVariable String lang) { return review.reviewers(ctx(a), lang); }
    @PostMapping("/i18n/{lang}/reviewers") public Map<String, Object> i18nAddReviewer(Authentication a, @PathVariable String lang, @RequestBody Map<String, Object> b) { return review.addReviewer(ctx(a), lang, b); }
    @DeleteMapping("/i18n/{lang}/reviewers") public Map<String, Object> i18nRemoveReviewer(Authentication a, @PathVariable String lang, @RequestParam String email) { return review.removeReviewer(ctx(a), lang, email); }
    @GetMapping("/i18n/{lang}/glossary") public java.util.List<Map<String, Object>> i18nGlossary(Authentication a, @PathVariable String lang) { return review.glossary(ctx(a), lang); }
    @PostMapping("/i18n/{lang}/glossary") public Map<String, Object> i18nSaveTerm(Authentication a, @PathVariable String lang, @RequestBody Map<String, Object> b) { return review.saveTerm(ctx(a), lang, b); }
    @DeleteMapping("/i18n/{lang}/glossary") public Map<String, Object> i18nRemoveTerm(Authentication a, @PathVariable String lang, @RequestParam String term) { return review.removeTerm(ctx(a), lang, term); }
}
