package com.prowosma.backend.crm.web;

import com.prowosma.backend.crm.app.*;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.model.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Marketing extras under /api/crm/mkt (signed in) and /api/public/crm/mkt (forms and unsubscribe; the key or token in the path is the credential). */
@RestController
public class CrmMarketingPlusController {
    private final CrmContext context;
    private final CrmMarketingPlus mk;
    private final CrmJourneys journeys;
    private final CompanyDefaults company;
    public CrmMarketingPlusController(CrmContext context, CrmMarketingPlus mk, CrmJourneys journeys, CompanyDefaults company) { this.context = context; this.mk = mk; this.journeys = journeys; this.company = company; }
    private CrmContext.Ctx ctx(Authentication a) { return context.of(a.getName()); }

    @GetMapping("/api/crm/company-defaults") public Map<String, Object> companyDefaults(Authentication a) { return company.view(ctx(a)); }
    @PutMapping("/api/crm/company-defaults") public Map<String, Object> saveCompanyDefaults(Authentication a, @RequestBody Map<String, Object> b) { return company.save(ctx(a), b); }
    @PostMapping("/api/crm/company-defaults/apply") public Map<String, Object> applyCompanyDefaults(Authentication a) { return company.applyStarter(ctx(a)); }

    @GetMapping("/api/crm/mkt/lists") public List<CrmMktList> lists(Authentication a) { return mk.lists(ctx(a)); }
    @PostMapping("/api/crm/mkt/lists") public ResponseEntity<CrmMktList> createList(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(mk.saveList(ctx(a), null, b)); }
    @PutMapping("/api/crm/mkt/lists/{id}") public CrmMktList updateList(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return mk.saveList(ctx(a), id, b); }
    @DeleteMapping("/api/crm/mkt/lists/{id}") public ResponseEntity<Void> deleteList(Authentication a, @PathVariable String id) { mk.deleteList(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/api/crm/mkt/lists/{id}/preview") public Map<String, Object> preview(Authentication a, @PathVariable String id) { return mk.preview(ctx(a), id); }
    @GetMapping("/api/crm/mkt/lists/{id}/export.csv")
    public ResponseEntity<byte[]> export(Authentication a, @PathVariable String id) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"marketing-list.csv\"").body(mk.exportCsv(ctx(a), id).getBytes(StandardCharsets.UTF_8));
    }
    @GetMapping("/api/crm/mkt/suppressions") public List<CrmSuppression> suppressions(Authentication a, @RequestParam(defaultValue = "200") int limit) { return mk.suppressions(ctx(a), limit); }
    @PostMapping("/api/crm/mkt/suppressions") public ResponseEntity<CrmSuppression> suppress(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(mk.suppress(ctx(a), b)); }
    @DeleteMapping("/api/crm/mkt/suppressions") public ResponseEntity<Void> unsuppress(Authentication a, @RequestParam String email) { mk.removeSuppression(ctx(a), email); return ResponseEntity.noContent().build(); }
    @GetMapping("/api/crm/mkt/forms") public List<CrmLeadForm> forms(Authentication a) { return mk.forms(ctx(a)); }
    @PostMapping("/api/crm/mkt/forms") public ResponseEntity<CrmLeadForm> createForm(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(mk.saveForm(ctx(a), null, b)); }
    @PutMapping("/api/crm/mkt/forms/{id}") public CrmLeadForm updateForm(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return mk.saveForm(ctx(a), id, b); }
    @DeleteMapping("/api/crm/mkt/forms/{id}") public ResponseEntity<Void> deleteForm(Authentication a, @PathVariable String id) { mk.deleteForm(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/api/crm/mkt/journeys") public List<Map<String, Object>> journeys(Authentication a) { return journeys.list(ctx(a)); }
    @PostMapping("/api/crm/mkt/journeys") public ResponseEntity<Map<String, Object>> createJourney(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(201).body(journeys.save(ctx(a), null, b)); }
    @PutMapping("/api/crm/mkt/journeys/{id}") public Map<String, Object> updateJourney(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return journeys.save(ctx(a), id, b); }
    @DeleteMapping("/api/crm/mkt/journeys/{id}") public ResponseEntity<Void> deleteJourney(Authentication a, @PathVariable String id) { journeys.delete(ctx(a), id); return ResponseEntity.noContent().build(); }
    @PostMapping("/api/crm/mkt/journeys/{id}/status") public Map<String, Object> journeyStatus(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return journeys.setStatus(ctx(a), id, String.valueOf(b.get("status"))); }
    @PostMapping("/api/crm/mkt/journeys/{id}/run") public Map<String, Object> runJourney(Authentication a, @PathVariable String id) { return journeys.runNow(ctx(a), id); }
    @GetMapping("/api/crm/mkt/journeys/{id}/report") public Map<String, Object> journeyReport(Authentication a, @PathVariable String id) { return journeys.report(ctx(a), id); }
    @GetMapping("/api/crm/mkt/journeys/{id}/people") public List<Map<String, Object>> journeyPeople(Authentication a, @PathVariable String id, @RequestParam(defaultValue = "100") int limit) { return journeys.people(ctx(a), id, limit); }
    @PostMapping("/api/crm/mkt/utm") public Map<String, Object> utm(Authentication a, @RequestBody Map<String, Object> b) { ctx(a); return mk.utmLink(b); }
    @GetMapping("/api/crm/mkt/calendar") public Map<String, Object> calendar(Authentication a, @RequestParam(required = false) String from, @RequestParam(required = false) String to) { return mk.calendar(ctx(a), from, to); }
    @GetMapping("/api/crm/mkt/roi") public Map<String, Object> roi(Authentication a) { return mk.roi(ctx(a)); }

    @GetMapping("/api/public/crm/mkt/form/{key}") public Map<String, Object> formView(@PathVariable String key) { return mk.publicFormView(key); }
    @PostMapping("/api/public/crm/mkt/form/{key}") public ResponseEntity<Map<String, Object>> formSubmit(@PathVariable String key, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(mk.publicSubmit(key, b)); }
    @GetMapping("/api/public/crm/mkt/unsubscribe/{token}") public Map<String, Object> unsubView(@PathVariable String token) { return mk.unsubView(token); }
    @PostMapping("/api/public/crm/mkt/unsubscribe/{token}") public Map<String, Object> unsub(@PathVariable String token) { return mk.unsubscribe(token); }

    @ExceptionHandler(CrmException.class)
    public ResponseEntity<Map<String, Object>> onCrm(CrmException e) {
        Map<String, Object> body = new LinkedHashMap<>(e.getDetail()); body.put("code", e.getCode()); body.put("message", e.getMessage());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
