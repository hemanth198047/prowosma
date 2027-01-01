package com.prowosma.backend.crm.web;

import com.prowosma.backend.crm.app.*;
import com.prowosma.backend.crm.app.CrmStore;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.model.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Products, quotes, contracts, campaigns, tickets and the knowledge base, under /api/crm. Same session rules and error shape as {@link CrmController}. */
@RestController
@RequestMapping("/api/crm")
public class CrmCommercialController {
    private final CrmContext context;
    private final CrmCommercial commercial;
    private final CrmMarketing marketing;
    private final CrmServiceDesk desk;
    private final CrmSuccess success;
    private final CrmAutomation automation;
    private final CrmApprovals approvals;
    private final CrmReports reports;
    private final CrmQuotePdf quotePdf;
    private final CrmSuccessPlans plans;

    public CrmCommercialController(CrmContext context, CrmCommercial commercial, CrmMarketing marketing, CrmServiceDesk desk, CrmSuccess success, CrmAutomation automation, CrmReports reports, CrmQuotePdf quotePdf, CrmSuccessPlans plans, CrmApprovals approvals) {
        this.approvals = approvals;
        this.quotePdf = quotePdf; this.plans = plans;
        this.context = context; this.commercial = commercial; this.marketing = marketing; this.desk = desk; this.success = success; this.automation = automation; this.reports = reports;
    }

    private CrmContext.Ctx ctx(Authentication auth) {
        if (auth == null) throw new CrmException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return context.of(auth.getName());
    }

    private static String s(Map<String, ?> b, String k) { Object v = b == null ? null : b.get(k); return v == null ? null : String.valueOf(v); }

    // ── products ──
    @GetMapping("/products") public CrmStore.Page<CrmProduct> products(Authentication a, @RequestParam(required = false) String q, @RequestParam(defaultValue = "false") boolean activeOnly, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) { return commercial.products(ctx(a), q, activeOnly, page, size); }
    @PostMapping("/products") public ResponseEntity<CrmProduct> createProduct(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(commercial.createProduct(ctx(a), b)); }
    @PatchMapping("/products/{id}") public CrmProduct updateProduct(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return commercial.updateProduct(ctx(a), id, b); }

    // ── quotes ──
    @GetMapping("/quotes") public CrmStore.Page<CrmQuote> quotes(Authentication a, @RequestParam(required = false) String dealId, @RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) { return commercial.quotes(ctx(a), dealId, status, page, size); }
    @GetMapping("/quotes/{id}") public CrmQuote quote(Authentication a, @PathVariable String id) { return commercial.quote(ctx(a), id); }
    @GetMapping("/quote-settings")
    public Map<String, Object> quoteSettings(Authentication a) { return commercial.quoteSettings(ctx(a)); }

    /** Body {"secondApprovalDiscountPct": 30} sets the threshold; null or blank clears it (one approval is then enough). */
    @PutMapping("/quote-settings")
    public Map<String, Object> setQuoteSettings(Authentication a, @RequestBody Map<String, Object> b) {
        String v = s(b, "secondApprovalDiscountPct");
        java.math.BigDecimal pct;
        try { pct = v == null || v.isBlank() ? null : new java.math.BigDecimal(v.trim()); } catch (NumberFormatException e) { throw CrmException.invalid("Enter the discount percentage as a number, for example 30."); }
        return commercial.setSecondApproval(ctx(a), pct);
    }

    /** Named approvers per step: {"firstApprovers":[...],"levels":[{"name":"...","fromDiscountPct":30,"approvers":[...]}]}. */
    @PutMapping("/quote-chain")
    public Map<String, Object> setQuoteChain(Authentication a, @RequestBody Map<String, Object> b) { return commercial.setQuoteChain(ctx(a), b); }

    /** The quote as a PDF to download. Same access as reading the quote; it prints what is stored and signs nothing. */
    @GetMapping("/quotes/{id}/pdf")
    public ResponseEntity<byte[]> quotePdf(Authentication a, @PathVariable String id) {
        CrmContext.Ctx c = ctx(a);
        CrmQuote q = commercial.quote(c, id);
        byte[] pdf = quotePdf.render(q, null);
        String name = ("Quote-" + (q.getNumber() == null ? id : q.getNumber())).replaceAll("[^A-Za-z0-9._-]", "_") + ".pdf";
        return ResponseEntity.ok().header("Content-Type", "application/pdf").header("Content-Disposition", "attachment; filename=\"" + name + "\"").body(pdf);
    }
    @PostMapping("/quotes") public ResponseEntity<CrmQuote> createQuote(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(commercial.createQuote(ctx(a), b)); }
    @PatchMapping("/quotes/{id}") public CrmQuote updateQuote(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return commercial.updateQuote(ctx(a), id, b); }
    @PostMapping("/quotes/{id}/submit") public CrmQuote submit(Authentication a, @PathVariable String id) { return commercial.submit(ctx(a), id); }
    @PostMapping("/quotes/{id}/approve") public CrmQuote approve(Authentication a, @PathVariable String id) { return commercial.approve(ctx(a), id); }
    @PostMapping("/quotes/{id}/reject") public CrmQuote reject(Authentication a, @PathVariable String id, @RequestBody Map<String, String> b) { return commercial.reject(ctx(a), id, b.get("reason")); }
    @PostMapping("/quotes/{id}/reopen") public CrmQuote reopen(Authentication a, @PathVariable String id) { return commercial.reopen(ctx(a), id); }
    @PostMapping("/quotes/{id}/sent") public CrmQuote sent(Authentication a, @PathVariable String id) { return commercial.markSent(ctx(a), id); }
    @PostMapping("/quotes/{id}/accept") public CrmQuote accept(Authentication a, @PathVariable String id) { return commercial.decide(ctx(a), id, true, null); }
    @PostMapping("/quotes/{id}/decline") public CrmQuote decline(Authentication a, @PathVariable String id, @RequestBody Map<String, String> b) { return commercial.decide(ctx(a), id, false, b.get("reason")); }
    @PostMapping("/quotes/{id}/contract") public ResponseEntity<CrmContract> contractFromQuote(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(commercial.createFromQuote(ctx(a), id, b)); }

    // ── contracts ──
    @GetMapping("/contracts") public CrmStore.Page<CrmContract> contracts(Authentication a, @RequestParam(required = false) String companyId, @RequestParam(required = false) String state, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) { return commercial.contracts(ctx(a), companyId, state, page, size); }
    @GetMapping("/contracts/{id}") public CrmContract contract(Authentication a, @PathVariable String id) { return commercial.contract(ctx(a), id); }
    @PatchMapping("/contracts/{id}") public CrmContract updateContract(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return commercial.updateContract(ctx(a), id, b); }
    @PostMapping("/contracts/{id}/terminate") public CrmContract terminate(Authentication a, @PathVariable String id, @RequestBody Map<String, String> b) { return commercial.terminate(ctx(a), id, b.get("reason")); }
    @PostMapping("/contracts/{id}/renewal") public ResponseEntity<CrmDeal> renewal(Authentication a, @PathVariable String id) { return ResponseEntity.status(HttpStatus.CREATED).body(commercial.startRenewal(ctx(a), id)); }

    // ── campaigns ──
    @GetMapping("/campaigns") public CrmStore.Page<CrmCampaign> campaigns(Authentication a, @RequestParam(required = false) String q, @RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) { return marketing.list(ctx(a), q, status, page, size); }
    @GetMapping("/campaigns/{id}") public CrmCampaign campaign(Authentication a, @PathVariable String id) { return marketing.get(ctx(a), id); }
    @GetMapping("/campaigns/{id}/performance") public Map<String, Object> performance(Authentication a, @PathVariable String id) { return marketing.performance(ctx(a), id); }
    @PostMapping("/campaigns") public ResponseEntity<CrmCampaign> createCampaign(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(marketing.create(ctx(a), b)); }
    @PatchMapping("/campaigns/{id}") public CrmCampaign updateCampaign(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return marketing.update(ctx(a), id, b); }

    @GetMapping("/support-hours") public CrmSlaHours supportHours(Authentication a) { return desk.hours(ctx(a)); }
    @PutMapping("/support-hours") public CrmSlaHours saveSupportHours(Authentication a, @RequestBody Map<String, Object> b) { return desk.saveHours(ctx(a), b); }

    @GetMapping("/sla-tiers") public CrmSlaTiers slaTiers(Authentication a) { return desk.tiers(ctx(a)); }
    @PutMapping("/sla-tiers") public CrmSlaTiers saveSlaTiers(Authentication a, @RequestBody Map<String, Object> b) { return desk.saveTiers(ctx(a), b); }

    // ── tickets ──
    @GetMapping("/tickets") public CrmStore.Page<CrmTicket> tickets(Authentication a, @RequestParam(required = false) String q, @RequestParam(required = false) String status, @RequestParam(required = false) String priority, @RequestParam(required = false) String companyId, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) { return desk.tickets(ctx(a), q, status, priority, companyId, page, size); }
    @GetMapping("/tickets/{id}") public CrmTicket ticket(Authentication a, @PathVariable String id) { return desk.ticket(ctx(a), id); }
    @PostMapping("/tickets") public ResponseEntity<CrmTicket> createTicket(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(desk.create(ctx(a), b)); }
    @PatchMapping("/tickets/{id}") public CrmTicket updateTicket(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return desk.update(ctx(a), id, b); }
    @PostMapping("/tickets/{id}/status") public CrmTicket ticketStatus(Authentication a, @PathVariable String id, @RequestBody Map<String, String> b) { return desk.setStatus(ctx(a), id, b.get("status"), b.get("resolution")); }
    @PostMapping("/tickets/{id}/comments") public CrmTicket ticketComment(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return desk.comment(ctx(a), id, s(b, "body"), Boolean.TRUE.equals(b.get("internal"))); }

    // ── knowledge base ──
    @GetMapping("/articles") public CrmStore.Page<CrmArticle> articles(Authentication a, @RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) { return desk.articles(ctx(a), q, page, size); }
    @GetMapping("/articles/{id}") public CrmArticle article(Authentication a, @PathVariable String id) { return desk.article(ctx(a), id); }
    @PostMapping("/articles") public ResponseEntity<CrmArticle> createArticle(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(desk.createArticle(ctx(a), b)); }
    @PatchMapping("/articles/{id}") public CrmArticle updateArticle(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return desk.updateArticle(ctx(a), id, b); }
    @PostMapping("/articles/{id}/publish") public CrmArticle publish(Authentication a, @PathVariable String id) { return desk.setPublished(ctx(a), id, true); }
    @PostMapping("/articles/{id}/unpublish") public CrmArticle unpublish(Authentication a, @PathVariable String id) { return desk.setPublished(ctx(a), id, false); }

    // ── customer success plans and playbooks ──
    @GetMapping("/success/playbooks") public Map<String, List<Object[]>> playbooks(Authentication a) { return plans.playbooks(ctx(a)); }
    @GetMapping("/success/survey-trigger") public Map<String, Object> surveyTrigger(Authentication a) { return plans.surveyTrigger(ctx(a)); }
    @PutMapping("/success/survey-trigger") public Map<String, Object> saveSurveyTrigger(Authentication a, @RequestBody Map<String, Object> b) { return plans.saveSurveyTrigger(ctx(a), b); }
    @GetMapping("/success/custom-playbooks") public List<Map<String, Object>> customPlaybooks(Authentication a) { return plans.customPlaybooks(ctx(a)); }
    @PostMapping("/success/custom-playbooks") public ResponseEntity<Map<String, Object>> addPlaybook(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(plans.saveCustomPlaybook(ctx(a), null, b)); }
    @PutMapping("/success/custom-playbooks/{id}") public Map<String, Object> editPlaybook(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return plans.saveCustomPlaybook(ctx(a), id, b); }
    @DeleteMapping("/success/custom-playbooks/{id}") public ResponseEntity<Void> deletePlaybook(Authentication a, @PathVariable String id) { plans.removeCustomPlaybook(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/success/plan-report") public Map<String, Object> planReport(Authentication a) { return plans.report(ctx(a)); }
    @GetMapping("/success/companies/{companyId}/plans") public List<CrmSuccessPlan> companyPlans(Authentication a, @PathVariable String companyId) { return plans.forCompany(ctx(a), companyId); }
    @PostMapping("/success/companies/{companyId}/plans") public ResponseEntity<CrmSuccessPlan> createPlan(Authentication a, @PathVariable String companyId, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(plans.create(ctx(a), companyId, b)); }
    @PatchMapping("/success/plans/{id}") public CrmSuccessPlan updatePlan(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return plans.update(ctx(a), id, b); }
    @PostMapping("/success/plans/{id}/steps/{stepId}") public CrmSuccessPlan tickStep(Authentication a, @PathVariable String id, @PathVariable String stepId, @RequestBody Map<String, Object> b) { return plans.setStepDone(ctx(a), id, stepId, Boolean.TRUE.equals(b.get("done"))); }
    @DeleteMapping("/success/plans/{id}") public ResponseEntity<Void> deletePlan(Authentication a, @PathVariable String id) { plans.remove(ctx(a), id); return ResponseEntity.noContent().build(); }

    // ── customer success ──
    @GetMapping("/success/accounts") public Map<String, Object> accounts(Authentication a, @RequestParam(required = false) String band) { return success.overview(ctx(a), band); }
    @GetMapping("/success/accounts/{companyId}") public Map<String, Object> account(Authentication a, @PathVariable String companyId) { return success.forCompany(ctx(a), companyId); }

    // ── automation (admins) ──
    @GetMapping("/automation/rules") public List<CrmAutomationRule> rules(Authentication a) { return automation.rules(ctx(a)); }
    @PostMapping("/automation/rules") public ResponseEntity<CrmAutomationRule> createRule(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(automation.create(ctx(a), b)); }
    @PatchMapping("/automation/rules/{id}") public CrmAutomationRule updateRule(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return automation.update(ctx(a), id, b); }
    @DeleteMapping("/automation/rules/{id}") public ResponseEntity<Void> deleteRule(Authentication a, @PathVariable String id) { automation.remove(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/automation/runs") public List<CrmAutomationRun> runs(Authentication a, @RequestParam(required = false) String ruleId) { return automation.runs(ctx(a), ruleId); }

    // ── approvals asked for by rules ──
    @GetMapping("/approvals") public List<CrmApprovalRequest> approvals(Authentication a, @RequestParam(defaultValue = "false") boolean mine) { return approvals.list(ctx(a), mine); }
    @PostMapping("/approvals/{id}/decision") public CrmApprovalRequest decide(Authentication a, @PathVariable String id, @RequestBody Map<String, String> b) { return approvals.decide(ctx(a), id, b.get("decision"), b.get("comment")); }
    @GetMapping("/approvals/cover") public Map<String, Object> myCover(Authentication a) { return approvals.myCover(ctx(a)); }
    @PutMapping("/approvals/cover") public Map<String, Object> setCover(Authentication a, @RequestBody Map<String, Object> b) { return approvals.setCover(ctx(a), b); }
    @DeleteMapping("/approvals/cover") public ResponseEntity<Void> clearCover(Authentication a) { approvals.clearCover(ctx(a)); return ResponseEntity.noContent().build(); }
    @PostMapping("/approvals/{id}/cancel") public CrmApprovalRequest cancelApproval(Authentication a, @PathVariable String id) { return approvals.cancel(ctx(a), id); }

    // ── reports ──
    @GetMapping("/reports/summary") public Map<String, Object> reportSummary(Authentication a) { return reports.summary(ctx(a)); }

    @ExceptionHandler(CrmException.class)
    public ResponseEntity<Map<String, Object>> onCrm(CrmException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
