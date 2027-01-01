package com.prowosma.backend.crm.web;

import com.prowosma.backend.crm.app.*;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.model.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Contract wording and signing under /api/crm/contract-docs; the signer's own page is under /api/public/crm/contract-sign (the token is the credential). */
@RestController
public class CrmContractDocsController {
    private final CrmContext context;
    private final CrmContractDocs docs;
    private final CrmSigningExtras extras;
    public CrmContractDocsController(CrmContext context, CrmContractDocs docs, CrmSigningExtras extras) { this.context = context; this.docs = docs; this.extras = extras; }

    @GetMapping("/api/crm/signature-providers") public List<Map<String, Object>> providers(Authentication a) { return extras.providers(ctx(a)); }
    @GetMapping("/api/crm/contract-docs/{id}/pdf")
    public ResponseEntity<byte[]> pdf(Authentication a, @PathVariable String id) {
        CrmContractDoc d = docs.get(ctx(a), id);
        String name = ("Contract-" + (d.getNumber() == null ? id : d.getNumber())).replaceAll("[^A-Za-z0-9._-]", "_") + ".pdf";
        return ResponseEntity.ok().header("Content-Type", "application/pdf").header("Content-Disposition", "attachment; filename=\"" + name + "\"").body(extras.contractPdf(ctx(a), id));
    }
    @PostMapping("/api/crm/contract-docs/{id}/remind-email") public Map<String, Object> remindEmail(Authentication a, @PathVariable String id) { return extras.emailReminders(ctx(a), id); }
    @PostMapping("/api/crm/contract-docs/{id}/send-provider") public Map<String, Object> sendProvider(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return extras.sendViaProvider(ctx(a), id, b); }
    @PostMapping("/api/crm/contract-docs/{id}/provider-sync") public CrmContractDoc providerSync(Authentication a, @PathVariable String id) { return extras.syncContract(ctx(a), id); }
    @PostMapping("/api/crm/quotes/{id}/provider-signature") public Map<String, Object> quoteProvider(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return extras.requestQuoteSignature(ctx(a), id, b); }
    @PostMapping("/api/crm/quotes/{id}/provider-sync") public Map<String, Object> quoteProviderSync(Authentication a, @PathVariable String id) { return extras.syncQuoteSignature(ctx(a), id); }
    private CrmContext.Ctx ctx(Authentication a) { return context.of(a.getName()); }
    private static String str(Map<String, ?> b, String k) { return b.get(k) == null ? null : String.valueOf(b.get(k)); }

    @GetMapping("/api/crm/clauses") public List<CrmClause> clauses(Authentication a) { return docs.clauses(ctx(a)); }
    @PostMapping("/api/crm/clauses") public ResponseEntity<CrmClause> createClause(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(docs.saveClause(ctx(a), null, b)); }
    @PutMapping("/api/crm/clauses/{id}") public CrmClause updateClause(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return docs.saveClause(ctx(a), id, b); }
    @GetMapping("/api/crm/contract-templates") public List<CrmContractTemplate> templates(Authentication a) { return docs.templates(ctx(a)); }
    @PostMapping("/api/crm/contract-templates") public ResponseEntity<CrmContractTemplate> createTemplate(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(docs.saveTemplate(ctx(a), null, b)); }
    @PutMapping("/api/crm/contract-templates/{id}") public CrmContractTemplate updateTemplate(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return docs.saveTemplate(ctx(a), id, b); }

    @GetMapping("/api/crm/contract-docs") public List<Map<String, Object>> list(Authentication a, @RequestParam(required = false) String status) { return docs.list(ctx(a), status); }
    @PostMapping("/api/crm/contract-docs") public ResponseEntity<CrmContractDoc> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(docs.create(ctx(a), b)); }
    @GetMapping("/api/crm/contract-docs/analytics") public Map<String, Object> analytics(Authentication a) { return docs.analytics(ctx(a)); }
    @GetMapping("/api/crm/contract-docs/upcoming") public Map<String, Object> upcoming(Authentication a, @RequestParam(defaultValue = "30") int days) { return docs.upcoming(ctx(a), days); }
    @GetMapping("/api/crm/contract-docs/{id}") public CrmContractDoc get(Authentication a, @PathVariable String id) { return docs.get(ctx(a), id); }
    @PostMapping("/api/crm/contract-docs/{id}/revise") public CrmContractDoc revise(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return docs.revise(ctx(a), id, str(b, "body"), str(b, "note")); }
    @GetMapping("/api/crm/contract-docs/{id}/redline") public List<Map<String, Object>> redline(Authentication a, @PathVariable String id, @RequestParam int from, @RequestParam int to) { return docs.redline(ctx(a), id, from, to); }
    @PostMapping("/api/crm/contract-docs/{id}/remarks") public CrmContractDoc remark(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return docs.remark(ctx(a), id, b); }
    @PostMapping("/api/crm/contract-docs/{id}/remarks/{rid}/resolve") public CrmContractDoc resolve(Authentication a, @PathVariable String id, @PathVariable String rid, @RequestBody Map<String, Object> b) { return docs.resolveRemark(ctx(a), id, rid, !Boolean.FALSE.equals(b.get("resolved"))); }
    @SuppressWarnings("unchecked")
    @PostMapping("/api/crm/contract-docs/{id}/request-approval") public CrmContractDoc requestApproval(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { List<String> l = new ArrayList<>(); if (b.get("approvers") instanceof List<?> x) x.forEach(o -> l.add(String.valueOf(o))); return docs.requestApproval(ctx(a), id, l); }
    @PostMapping("/api/crm/contract-docs/{id}/decision") public CrmContractDoc decide(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return docs.decide(ctx(a), id, Boolean.TRUE.equals(b.get("approve")), str(b, "comment")); }
    @GetMapping("/api/crm/contract-docs/{id}/risk") public Map<String, Object> risk(Authentication a, @PathVariable String id) { return docs.risk(ctx(a), id); }
    @PostMapping("/api/crm/contract-docs/{id}/send") public Map<String, Object> send(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return docs.sendForSignature(ctx(a), id, b); }
    @PostMapping("/api/crm/contract-docs/{id}/signers/{sid}/remind") public Map<String, Object> remind(Authentication a, @PathVariable String id, @PathVariable String sid) { return docs.remind(ctx(a), id, sid); }
    @PostMapping("/api/crm/contract-docs/{id}/void") public CrmContractDoc voidDoc(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return docs.voidDoc(ctx(a), id, str(b, "reason")); }
    @GetMapping("/api/crm/contract-docs/{id}/verify") public Map<String, Object> verify(Authentication a, @PathVariable String id) { return docs.verify(ctx(a), id); }
    @PostMapping("/api/crm/contract-docs/{id}/obligations") public CrmContractDoc addObligation(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return docs.addObligation(ctx(a), id, b); }
    @PostMapping("/api/crm/contract-docs/{id}/obligations/{oid}") public CrmContractDoc obligation(Authentication a, @PathVariable String id, @PathVariable String oid, @RequestBody Map<String, Object> b) { return docs.completeObligation(ctx(a), id, oid, !Boolean.FALSE.equals(b.get("done"))); }

    @GetMapping("/api/public/crm/contract-sign/{token}") public Map<String, Object> signView(@PathVariable String token) { return docs.signView(token); }
    @PostMapping("/api/public/crm/contract-sign/{token}/sign") public Map<String, Object> sign(@PathVariable String token, @RequestBody Map<String, Object> b, HttpServletRequest req) { return docs.sign(token, str(b, "name"), str(b, "initials"), Boolean.TRUE.equals(b.get("agree")), req.getRemoteAddr(), req.getHeader("User-Agent")); }
    @PostMapping("/api/public/crm/contract-sign/{token}/decline") public Map<String, Object> decline(@PathVariable String token, @RequestBody Map<String, Object> b, HttpServletRequest req) { return docs.declineSign(token, str(b, "reason"), req.getRemoteAddr(), req.getHeader("User-Agent")); }

    @ExceptionHandler(CrmException.class)
    public ResponseEntity<Map<String, Object>> onCrm(CrmException e) {
        Map<String, Object> body = new LinkedHashMap<>(e.getDetail()); body.put("code", e.getCode()); body.put("message", e.getMessage());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
