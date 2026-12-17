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

    public CrmToolsController(CrmContext context, CrmCustomFields custom, CrmImportExport io, CrmMerge merge, CrmQuotas quotas, CrmAssistant assistant, CrmWebhooks webhooks) {
        this.context = context; this.custom = custom; this.io = io; this.merge = merge; this.quotas = quotas; this.assistant = assistant; this.webhooks = webhooks;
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
            default -> throw CrmException.invalid("Companies and contacts can be merged.");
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
