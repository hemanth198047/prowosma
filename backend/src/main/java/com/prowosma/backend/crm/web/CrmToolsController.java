package com.prowosma.backend.crm.web;

import com.prowosma.backend.crm.app.*;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.model.*;
import com.prowosma.backend.service.AiProblem;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;

/** Custom fields, CSV import/export, duplicate merge, sales targets, the AI assistant and webhooks, under /api/crm. */
@RestController
@RequestMapping("/api/crm")
public class CrmToolsController {
    private static final int MAX_CSV_CHARS = 3_000_000;
    private final CrmContext context;
    private final CrmCustomFields custom;
    private final CrmImportExport io;
    private final CrmMerge merge;
    private final CrmQuotas quotas;
    private final CrmAssistant assistant;
    private final CrmWebhooks webhooks;
    private final CrmSavedReports reports;
    private final CrmPriceBooks priceBooks;
    private final CrmTerritories territories;
    private final CrmPartners partners;
    private final CrmMailer mailer;
    private final CrmSignatures signatures;
    private final CrmCalendarAccounting files;
    private final CrmGoogleCalendar google;

    public CrmToolsController(CrmContext context, CrmCustomFields custom, CrmImportExport io, CrmMerge merge, CrmQuotas quotas, CrmAssistant assistant, CrmWebhooks webhooks, CrmSavedReports reports, CrmPriceBooks priceBooks, CrmTerritories territories, CrmPartners partners, CrmMailer mailer, CrmSignatures signatures, CrmCalendarAccounting files, CrmGoogleCalendar google) {
        this.context = context; this.custom = custom; this.io = io; this.merge = merge; this.quotas = quotas; this.assistant = assistant; this.webhooks = webhooks; this.reports = reports; this.priceBooks = priceBooks; this.territories = territories; this.partners = partners; this.mailer = mailer; this.signatures = signatures; this.files = files; this.google = google;
    }

    private CrmContext.Ctx ctx(Authentication auth) {
        if (auth == null) throw new CrmException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return context.of(auth.getName());
    }

    private static String csv(Map<String, String> b) {
        String c = b == null ? null : b.get("csv");
        if (c == null || c.isBlank()) throw CrmException.invalid("Choose a CSV file first.");
        if (c.length() > MAX_CSV_CHARS) throw CrmException.invalid("That file is too large. Split it into smaller files.");
        return c;
    }

    // custom fields
    @GetMapping("/custom-fields") public Map<String, List<CrmFieldDefs.Def>> fields(Authentication a) { return custom.all(ctx(a)); }
    @PutMapping("/custom-fields/{kind}") public List<CrmFieldDefs.Def> saveFields(Authentication a, @PathVariable String kind, @RequestBody List<Map<String, Object>> b) { return custom.save(ctx(a), kind.toUpperCase(Locale.ROOT), b); }

    // import / export
    @PostMapping("/import/{kind}/preview") public Map<String, Object> preview(Authentication a, @PathVariable String kind, @RequestBody Map<String, String> b) { return io.preview(ctx(a), kind, csv(b)); }
    @PostMapping("/import/{kind}") public Map<String, Object> importCsv(Authentication a, @PathVariable String kind, @RequestBody Map<String, String> b) { return io.commit(ctx(a), kind, csv(b)); }
    @GetMapping("/export/{kind}")
    public ResponseEntity<byte[]> export(Authentication a, @PathVariable String kind) {
        CrmImportExport.Export e = io.export(ctx(a), kind);
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"crm-" + kind.replaceAll("[^a-z]", "") + ".csv\"")
                .header("X-Row-Count", String.valueOf(e.rows())).header("X-Partial", String.valueOf(e.partial()))
                .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "X-Row-Count, X-Partial, Content-Disposition")
                .body(("\uFEFF" + e.csv()).getBytes(StandardCharsets.UTF_8));
    }

    // duplicates
    @GetMapping("/duplicates/{kind}") public List<List<Map<String, Object>>> duplicates(Authentication a, @PathVariable String kind) { return merge.duplicates(ctx(a), kind); }
    @PostMapping("/merge/{kind}")
    public Map<String, Object> merge(Authentication a, @PathVariable String kind, @RequestBody Map<String, String> b) {
        CrmContext.Ctx c = ctx(a);
        return switch (kind) {
            case "companies" -> merge.mergeCompanies(c, b.get("survivorId"), b.get("duplicateId"));
            case "contacts" -> merge.mergeContacts(c, b.get("survivorId"), b.get("duplicateId"));
            case "leads" -> merge.mergeLeads(c, b.get("survivorId"), b.get("duplicateId"));
            case "deals" -> merge.mergeDeals(c, b.get("survivorId"), b.get("duplicateId"));
            default -> throw CrmException.invalid("Companies, contacts, leads and deals can be merged.");
        };
    }

    // targets
    @GetMapping("/targets") public Map<String, Object> targets(Authentication a, @RequestParam String period) { return quotas.attainment(ctx(a), period, LocalDate.now()); }
    @PutMapping("/targets") public CrmQuota setTarget(Authentication a, @RequestBody Map<String, Object> b) { return quotas.set(ctx(a), b); }
    @DeleteMapping("/targets/{id}") public ResponseEntity<Void> deleteTarget(Authentication a, @PathVariable String id) { quotas.remove(ctx(a), id); return ResponseEntity.noContent().build(); }

    // AI assistant
    @PostMapping("/assistant/deals/{id}/brief") public Map<String, Object> brief(Authentication a, @PathVariable String id) { return assistant.dealBrief(ctx(a), id); }
    @PostMapping("/assistant/leads/{id}/email") public Map<String, Object> leadEmail(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, String> b) { return assistant.leadEmail(ctx(a), id, b == null ? null : b.get("goal")); }

    // webhooks
    @GetMapping("/webhooks") public List<Map<String, Object>> hooks(Authentication a) { return webhooks.list(ctx(a)); }
    @PostMapping("/webhooks") public ResponseEntity<Map<String, Object>> createHook(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(webhooks.create(ctx(a), b)); }
    @PatchMapping("/webhooks/{id}") public Map<String, Object> updateHook(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return webhooks.update(ctx(a), id, b); }
    @PostMapping("/webhooks/{id}/rotate-secret") public Map<String, Object> rotate(Authentication a, @PathVariable String id) { return webhooks.rotateSecret(ctx(a), id); }
    @PostMapping("/webhooks/{id}/test") public CrmWebhookDelivery testHook(Authentication a, @PathVariable String id) { return webhooks.test(ctx(a), id); }
    @DeleteMapping("/webhooks/{id}") public ResponseEntity<Void> deleteHook(Authentication a, @PathVariable String id) { webhooks.remove(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/webhooks/deliveries") public List<CrmWebhookDelivery> deliveries(Authentication a, @RequestParam(required = false) String webhookId) { return webhooks.deliveries(ctx(a), webhookId); }

    // price books
    @GetMapping("/price-books") public List<CrmPriceBook> priceBooks(Authentication a, @RequestParam(defaultValue = "false") boolean activeOnly) { return priceBooks.list(ctx(a), activeOnly); }
    @GetMapping("/price-books/{id}") public CrmPriceBook priceBook(Authentication a, @PathVariable String id) { return priceBooks.get(ctx(a), id); }
    @PostMapping("/price-books") public ResponseEntity<CrmPriceBook> createPriceBook(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(priceBooks.create(ctx(a), b)); }
    @PatchMapping("/price-books/{id}") public CrmPriceBook updatePriceBook(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return priceBooks.update(ctx(a), id, b); }

    // territories
    @GetMapping("/territories") public List<CrmTerritory> territories(Authentication a) { return territories.list(ctx(a)); }
    @PostMapping("/territories") public ResponseEntity<CrmTerritory> createTerritory(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(territories.create(ctx(a), b)); }
    @PatchMapping("/territories/{id}") public CrmTerritory updateTerritory(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return territories.update(ctx(a), id, b); }
    @DeleteMapping("/territories/{id}") public ResponseEntity<Void> deleteTerritory(Authentication a, @PathVariable String id) { territories.remove(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/territories/preview") public Map<String, Object> territoryPreview(Authentication a, @RequestParam(required = false) String country, @RequestParam(required = false) String industry) { return territories.preview(ctx(a), country, industry); }

    // partners
    @GetMapping("/partners") public CrmStore.Page<CrmPartner> partners(Authentication a, @RequestParam(required = false) String q, @RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) { return partners.list(ctx(a), q, status, page, size); }
    @GetMapping("/partners/{id}") public CrmPartner partner(Authentication a, @PathVariable String id) { return partners.get(ctx(a), id); }
    @GetMapping("/partners/{id}/performance") public Map<String, Object> partnerPerformance(Authentication a, @PathVariable String id) { return partners.performance(ctx(a), id); }
    @PostMapping("/partners") public ResponseEntity<CrmPartner> createPartner(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(partners.create(ctx(a), b)); }
    @PatchMapping("/partners/{id}") public CrmPartner updatePartner(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return partners.update(ctx(a), id, b); }

    // e-mail
    @PostMapping("/quotes/{id}/email") public CrmQuote emailQuote(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, String> b) { return mailer.sendQuote(ctx(a), id, b == null ? null : b.get("message")); }
    @PostMapping("/tickets/{id}/email-reply") public CrmTicket emailReply(Authentication a, @PathVariable String id, @RequestBody Map<String, String> b) { return mailer.replyByEmail(ctx(a), id, b.get("body")); }

    // acceptance links, calendar file, accounting export
    @PostMapping("/quotes/{id}/acceptance-link") public Map<String, Object> acceptanceLink(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return signatures.request(ctx(a), id, b != null && b.get("days") instanceof Number n ? n.intValue() : null); }
    @GetMapping("/quotes/{id}/acceptance-links") public List<Map<String, Object>> acceptanceLinks(Authentication a, @PathVariable String id) { return signatures.forQuote(ctx(a), id); }
    @DeleteMapping("/quotes/{id}/acceptance-links/{requestId}") public ResponseEntity<Void> cancelLink(Authentication a, @PathVariable String id, @PathVariable String requestId) { signatures.cancel(ctx(a), id, requestId); return ResponseEntity.noContent().build(); }
    @GetMapping("/calendar.ics")
    public ResponseEntity<byte[]> calendar(Authentication a) {
        return ResponseEntity.ok().contentType(new MediaType("text", "calendar", StandardCharsets.UTF_8)).header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"prowosma-crm.ics\"")
                .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "Content-Disposition").body(files.calendar(ctx(a), java.time.Instant.now()).getBytes(StandardCharsets.UTF_8));
    }
    @GetMapping("/calendar/google/status") public Map<String, Object> googleStatus(Authentication a) { return google.status(ctx(a)); }
    @PostMapping("/activities/{id}/google-event") public Map<String, Object> googleAdd(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return google.add(ctx(a), id, b == null ? null : (String) b.get("timezone")); }
    @PostMapping("/calendar/google/add-all") public Map<String, Object> googleAddAll(Authentication a, @RequestBody(required = false) Map<String, Object> b) { return google.addAll(ctx(a), b == null ? null : (String) b.get("timezone")); }
    @GetMapping("/export/accounting") public ResponseEntity<byte[]> accounting(Authentication a) { return csvResponse(files.accountingCsv(ctx(a)), "crm-accepted-quotes"); }

    // reports: tables, CSV export and saved definitions
    private static Map<String, String> filters(String owner, String from, String to) { Map<String, String> f = new LinkedHashMap<>(); if (owner != null) f.put("owner", owner); if (from != null) f.put("from", from); if (to != null) f.put("to", to); return f; }
    @GetMapping("/reports/table/{section}") public CrmReportTables.Table reportTable(Authentication a, @PathVariable String section, @RequestParam(required = false) String owner, @RequestParam(required = false) String from, @RequestParam(required = false) String to) { return reports.adHoc(ctx(a), section, filters(owner, from, to)); }
    @GetMapping("/reports/table/{section}/csv")
    public ResponseEntity<byte[]> reportCsv(Authentication a, @PathVariable String section, @RequestParam(required = false) String owner, @RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        CrmContext.Ctx c = ctx(a);
        return csvResponse(reports.csv(c, reports.adHoc(c, section, filters(owner, from, to))), "report-" + section.replaceAll("[^A-Za-z]", ""));
    }
    @GetMapping("/reports/table/{section}/pdf")
    public ResponseEntity<byte[]> reportPdf(Authentication a, @PathVariable String section, @RequestParam(required = false) String owner, @RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        CrmContext.Ctx c = ctx(a);
        return pdfResponse(reports.pdf(c, reports.adHoc(c, section, filters(owner, from, to)), "Report: " + section), "report-" + section.replaceAll("[^A-Za-z]", ""));
    }
    @GetMapping("/reports/saved/{id}/pdf") public ResponseEntity<byte[]> savedPdf(Authentication a, @PathVariable String id) { CrmContext.Ctx c = ctx(a); CrmReportTables.Table t = reports.run(c, id); return pdfResponse(reports.pdf(c, t, "Report: " + t.section()), "report-" + t.section().replaceAll("[^A-Za-z]", "")); }
    @GetMapping("/reports/saved") public List<CrmSavedReport> saved(Authentication a) { return reports.list(ctx(a)); }
    @PostMapping("/reports/saved") public ResponseEntity<CrmSavedReport> createSaved(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(reports.create(ctx(a), b)); }
    @PatchMapping("/reports/saved/{id}") public CrmSavedReport updateSaved(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return reports.update(ctx(a), id, b); }
    @DeleteMapping("/reports/saved/{id}") public ResponseEntity<Void> deleteSaved(Authentication a, @PathVariable String id) { reports.remove(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/reports/saved/{id}/run") public CrmReportTables.Table runSaved(Authentication a, @PathVariable String id) { return reports.run(ctx(a), id); }
    @GetMapping("/reports/saved/{id}/csv") public ResponseEntity<byte[]> savedCsv(Authentication a, @PathVariable String id) { CrmContext.Ctx c = ctx(a); CrmReportTables.Table t = reports.run(c, id); return csvResponse(reports.csv(c, t), "report-" + t.section()); }

    static ResponseEntity<byte[]> pdfResponse(byte[] pdf, String name) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + ".pdf\"")
                .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "Content-Disposition").header("X-Content-Type-Options", "nosniff").body(pdf);
    }

    static ResponseEntity<byte[]> csvResponse(String csv, String name) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + ".csv\"")
                .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "Content-Disposition")
                .body(("\uFEFF" + csv).getBytes(StandardCharsets.UTF_8));
    }

    @ExceptionHandler(CrmException.class)
    public ResponseEntity<Map<String, Object>> onCrm(CrmException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }

    @ExceptionHandler(AiProblem.class)
    public ResponseEntity<Map<String, Object>> onAi(AiProblem e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("code", "AI_" + e.getKind(), "message", e.getMessage(), "hint", e.getHint() == null ? "" : e.getHint()));
    }
}
