package com.prowosma.backend.crm.web;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.crm.app.*;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;

/**
 * REST API of the native CRM, under /api/crm. The workspace comes from the session; request bodies never carry it. Errors leave as
 * {code, message, ...detail} with a status a client can act on (400 invalid, 403 not allowed, 404 not found, 409 conflict, 422 stage rules).
 */
@RestController
@RequestMapping("/api/crm")
public class CrmController {
    private final CrmContext context;
    private final CrmFeature feature;
    private final WorkspaceContext workspace;
    private final CrmPipelines pipelines;
    private final CrmParties parties;
    private final CrmLeads leads;
    private final CrmDeals deals;
    private final CrmTimeline timeline;
    private final CrmAdmin admin;

    public CrmController(CrmContext context, CrmFeature feature, WorkspaceContext workspace, CrmPipelines pipelines, CrmParties parties, CrmLeads leads, CrmDeals deals, CrmTimeline timeline, CrmAdmin admin) {
        this.context = context; this.feature = feature; this.workspace = workspace; this.pipelines = pipelines; this.parties = parties; this.leads = leads; this.deals = deals; this.timeline = timeline; this.admin = admin;
    }

    private CrmContext.Ctx ctx(Authentication auth) {
        if (auth == null) throw new CrmException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return context.of(auth.getName());
    }

    /** Never 404s, so the app can decide whether to show the CRM menu item. */
    @GetMapping("/status")
    public Map<String, Object> status(Authentication auth) {
        Map<String, Object> out = new LinkedHashMap<>();
        boolean on = feature.isOn(workspace.getWorkspaceId());
        out.put("enabled", on);
        if (on && auth != null) {
            try { CrmContext.Ctx c = context.of(auth.getName()); out.put("role", c.role().name()); out.put("allowed", true); }
            catch (CrmException e) { out.put("allowed", false); out.put("reason", e.getMessage()); }
        }
        return out;
    }

    @GetMapping("/me")
    public Map<String, Object> me(Authentication auth) {
        CrmContext.Ctx c = ctx(auth);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("email", c.email()); out.put("role", c.role().name());
        Map<String, Object> can = new LinkedHashMap<>();
        for (CrmObject o : CrmObject.values()) {
            List<String> acts = new ArrayList<>();
            for (CrmAction a : CrmAction.values()) if (c.can(o, a)) acts.add(a.name());
            if (!acts.isEmpty()) can.put(o.name(), acts);
        }
        out.put("can", can);
        return out;
    }

    // ── pipelines ──
    @GetMapping("/pipelines") public List<CrmPipeline> pipelines(Authentication a) { return pipelines.list(ctx(a)); }
    @PutMapping("/pipelines/{id}") public CrmPipeline updatePipeline(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return pipelines.update(ctx(a), id, b); }

    // ── companies ──
    @GetMapping("/companies")
    public CrmStore.Page<CrmCompany> companies(Authentication a, @RequestParam(required = false) String q, @RequestParam(required = false) String type, @RequestParam(defaultValue = "false") boolean archived,
                                               @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size, @RequestParam(required = false) String sort, @RequestParam(defaultValue = "true") boolean desc) {
        return parties.companies(ctx(a), q, type, archived, page, size, sort, desc);
    }
    @GetMapping("/companies/{id}") public CrmCompany company(Authentication a, @PathVariable String id) { return parties.company(ctx(a), id); }
    @PostMapping("/companies") public ResponseEntity<CrmCompany> createCompany(Authentication a, @RequestBody Map<String, Object> b, @RequestParam(defaultValue = "false") boolean allowDuplicate) { return ResponseEntity.status(HttpStatus.CREATED).body(parties.createCompany(ctx(a), b, allowDuplicate)); }
    @PatchMapping("/companies/{id}") public CrmCompany updateCompany(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return parties.updateCompany(ctx(a), id, b); }
    @PostMapping("/companies/{id}/archive") public CrmCompany archiveCompany(Authentication a, @PathVariable String id) { return parties.setArchived(ctx(a), CrmCompany.class, CrmObject.COMPANY, id, true, "COMPANY"); }
    @PostMapping("/companies/{id}/restore") public CrmCompany restoreCompany(Authentication a, @PathVariable String id) { return parties.setArchived(ctx(a), CrmCompany.class, CrmObject.COMPANY, id, false, "COMPANY"); }

    // ── contacts ──
    @GetMapping("/contacts")
    public CrmStore.Page<CrmContact> contacts(Authentication a, @RequestParam(required = false) String q, @RequestParam(required = false) String companyId, @RequestParam(defaultValue = "false") boolean archived,
                                              @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size, @RequestParam(required = false) String sort, @RequestParam(defaultValue = "true") boolean desc) {
        return parties.contacts(ctx(a), q, companyId, archived, page, size, sort, desc);
    }
    @GetMapping("/contacts/{id}") public CrmContact contact(Authentication a, @PathVariable String id) { return parties.contact(ctx(a), id); }
    @PostMapping("/contacts") public ResponseEntity<CrmContact> createContact(Authentication a, @RequestBody Map<String, Object> b, @RequestParam(defaultValue = "false") boolean allowDuplicate) { return ResponseEntity.status(HttpStatus.CREATED).body(parties.createContact(ctx(a), b, allowDuplicate)); }
    @PatchMapping("/contacts/{id}") public CrmContact updateContact(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return parties.updateContact(ctx(a), id, b); }
    @PostMapping("/contacts/{id}/archive") public CrmContact archiveContact(Authentication a, @PathVariable String id) { return parties.setArchived(ctx(a), CrmContact.class, CrmObject.CONTACT, id, true, "CONTACT"); }
    @PostMapping("/contacts/{id}/restore") public CrmContact restoreContact(Authentication a, @PathVariable String id) { return parties.setArchived(ctx(a), CrmContact.class, CrmObject.CONTACT, id, false, "CONTACT"); }

    // ── leads ──
    @GetMapping("/leads")
    public CrmStore.Page<CrmLead> leads(Authentication a, @RequestParam(required = false) String q, @RequestParam(required = false) String status, @RequestParam(required = false) String category, @RequestParam(defaultValue = "false") boolean archived,
                                        @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size, @RequestParam(required = false) String sort, @RequestParam(defaultValue = "true") boolean desc) {
        return leads.list(ctx(a), q, status, category, archived, page, size, sort, desc);
    }
    @GetMapping("/leads/{id}") public CrmLead lead(Authentication a, @PathVariable String id) { return leads.get(ctx(a), id); }
    @PostMapping("/leads") public ResponseEntity<CrmLead> createLead(Authentication a, @RequestBody Map<String, Object> b, @RequestParam(defaultValue = "false") boolean allowDuplicate) { return ResponseEntity.status(HttpStatus.CREATED).body(leads.create(ctx(a), b, allowDuplicate)); }
    @PatchMapping("/leads/{id}") public CrmLead updateLead(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return leads.update(ctx(a), id, b); }
    @PostMapping("/leads/{id}/status") public CrmLead leadStatus(Authentication a, @PathVariable String id, @RequestBody Map<String, String> b) { return leads.setStatus(ctx(a), id, b.get("status"), b.get("reason")); }
    @PostMapping("/leads/{id}/assign") public CrmLead assignLead(Authentication a, @PathVariable String id, @RequestBody Map<String, String> b) { return leads.assign(ctx(a), id, b.get("ownerEmail")); }
    @PostMapping("/leads/{id}/convert") public Map<String, Object> convertLead(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return leads.convert(ctx(a), id, b == null ? Map.of() : b); }
    @PostMapping("/leads/{id}/archive") public CrmLead archiveLead(Authentication a, @PathVariable String id) { return parties.setArchived(ctx(a), CrmLead.class, CrmObject.LEAD, id, true, "LEAD"); }
    @PostMapping("/leads/{id}/restore") public CrmLead restoreLead(Authentication a, @PathVariable String id) { return parties.setArchived(ctx(a), CrmLead.class, CrmObject.LEAD, id, false, "LEAD"); }

    // ── deals ──
    @GetMapping("/deals")
    public CrmStore.Page<CrmDeal> deals(Authentication a, @RequestParam(required = false) String q, @RequestParam(required = false) String pipelineId, @RequestParam(required = false) String stageId, @RequestParam(required = false) String status,
                                        @RequestParam(required = false) String companyId, @RequestParam(defaultValue = "false") boolean archived, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size,
                                        @RequestParam(required = false) String sort, @RequestParam(defaultValue = "true") boolean desc) {
        return deals.list(ctx(a), q, pipelineId, stageId, status, companyId, archived, page, size, sort, desc);
    }
    @GetMapping("/deals/board") public List<Map<String, Object>> board(Authentication a, @RequestParam(required = false) String pipelineId) { return deals.board(ctx(a), pipelineId); }
    @GetMapping("/deals/{id}") public CrmDeal deal(Authentication a, @PathVariable String id) { return deals.get(ctx(a), id); }
    @GetMapping("/deals/{id}/history") public List<CrmStageHistory> dealHistory(Authentication a, @PathVariable String id) { return deals.history(ctx(a), id); }
    @PostMapping("/deals") public ResponseEntity<CrmDeal> createDeal(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(deals.create(ctx(a), b)); }
    @PatchMapping("/deals/{id}") public CrmDeal updateDeal(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return deals.update(ctx(a), id, b); }
    @PostMapping("/deals/{id}/stage")
    public CrmDeal moveDeal(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) {
        return deals.moveStage(ctx(a), id, (String) b.get("stageId"), (String) b.get("lostReason"), (String) b.get("note"), Boolean.TRUE.equals(b.get("reopen")));
    }
    @PostMapping("/deals/{id}/archive") public CrmDeal archiveDeal(Authentication a, @PathVariable String id) { return parties.setArchived(ctx(a), CrmDeal.class, CrmObject.DEAL, id, true, "DEAL"); }
    @PostMapping("/deals/{id}/restore") public CrmDeal restoreDeal(Authentication a, @PathVariable String id) { return parties.setArchived(ctx(a), CrmDeal.class, CrmObject.DEAL, id, false, "DEAL"); }

    // ── activities / timeline ──
    @PostMapping("/activities") public ResponseEntity<CrmActivity> createActivity(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(timeline.create(ctx(a), b)); }
    @PostMapping("/activities/{id}/complete") public CrmActivity completeActivity(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, String> b) { return timeline.complete(ctx(a), id, b == null ? null : b.get("outcome")); }
    @PostMapping("/activities/{id}/cancel") public CrmActivity cancelActivity(Authentication a, @PathVariable String id) { return timeline.cancel(ctx(a), id); }
    @GetMapping("/activities/due") public List<CrmActivity> due(Authentication a) { return timeline.dueSoon(ctx(a), Instant.now().plusSeconds(7 * 86400)); }
    @GetMapping("/timeline/{type}/{id}")
    public CrmStore.Page<CrmActivity> timeline(Authentication a, @PathVariable String type, @PathVariable String id, @RequestParam(required = false) String activityType, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return timeline.forRecord(ctx(a), type.toUpperCase(Locale.ROOT), id, activityType, page, size);
    }

    // ── administration ──
    @GetMapping("/admin/members") public List<Map<String, Object>> members(Authentication a) { return admin.members(ctx(a)); }
    @PutMapping("/admin/members/{email}/role") public Map<String, Object> setRole(Authentication a, @PathVariable String email, @RequestBody Map<String, String> b) { return admin.setRole(ctx(a), email, b.get("role")); }
    @GetMapping("/audit/{type}/{id}") public List<CrmAuditEvent> audit(Authentication a, @PathVariable String type, @PathVariable String id) { return admin.auditFor(ctx(a), type.toUpperCase(Locale.ROOT), id); }
    @GetMapping("/summary") public Map<String, Object> summary(Authentication a) { return admin.summary(ctx(a)); }

    @ExceptionHandler(CrmException.class)
    public ResponseEntity<Map<String, Object>> onCrm(CrmException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode());
        body.put("message", e.getMessage());
        body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
