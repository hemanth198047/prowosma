package com.prowosma.backend.crm.web;

import com.prowosma.backend.crm.app.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.*;

/** Sending under /api/crm/emailing (signed in) and open/click tracking under /api/public/crm/t (the recipient id is the credential). */
@RestController
public class CrmEmailingController {
    private static final byte[] GIF = Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7");
    private final CrmContext context; private final CrmEmailing em;
    public CrmEmailingController(CrmContext context, CrmEmailing em) { this.context = context; this.em = em; }
    private CrmContext.Ctx ctx(Authentication a) { return context.of(a.getName()); }
    private static final String E = "/api/crm/emailing";

    @GetMapping(E + "/settings") public Map<String, Object> settings(Authentication a) { return em.channelsView(ctx(a)); }
    @PutMapping(E + "/settings") public Map<String, Object> saveSettings(Authentication a, @RequestBody Map<String, Object> b) { return em.saveSettings(ctx(a), b); }

    @GetMapping(E + "/templates") public List<CrmEmailTemplate> templates(Authentication a) { return em.templates(ctx(a)); }
    @PostMapping(E + "/templates") public ResponseEntity<CrmEmailTemplate> createTemplate(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(em.saveTemplate(ctx(a), null, b)); }
    @PutMapping(E + "/templates/{id}") public CrmEmailTemplate updateTemplate(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return em.saveTemplate(ctx(a), id, b); }
    @DeleteMapping(E + "/templates/{id}") public ResponseEntity<Void> deleteTemplate(Authentication a, @PathVariable String id) { em.deleteTemplate(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping(E + "/templates/{id}/preview") public Map<String, Object> preview(Authentication a, @PathVariable String id) { return em.preview(ctx(a), id); }
    @PostMapping(E + "/templates/{id}/test") public Map<String, Object> test(Authentication a, @PathVariable String id) { return em.testSend(ctx(a), id); }

    @GetMapping(E + "/sends") public List<CrmEmailSend> sends(Authentication a) { return em.sends(ctx(a)); }
    @PostMapping(E + "/sends") public ResponseEntity<CrmEmailSend> createSend(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(em.saveSend(ctx(a), null, b)); }
    @PutMapping(E + "/sends/{id}") public CrmEmailSend updateSend(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return em.saveSend(ctx(a), id, b); }
    @DeleteMapping(E + "/sends/{id}") public ResponseEntity<Void> deleteSend(Authentication a, @PathVariable String id) { em.deleteSend(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping(E + "/sends/{id}/audience") public Map<String, Object> audience(Authentication a, @PathVariable String id) { return em.audience(ctx(a), id); }
    @PostMapping(E + "/sends/{id}/start") public CrmEmailSend start(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return em.start(ctx(a), id, b); }
    @PostMapping(E + "/sends/{id}/pause") public CrmEmailSend pause(Authentication a, @PathVariable String id) { return em.pause(ctx(a), id, true); }
    @PostMapping(E + "/sends/{id}/resume") public CrmEmailSend resume(Authentication a, @PathVariable String id) { return em.pause(ctx(a), id, false); }
    @PostMapping(E + "/sends/{id}/cancel") public CrmEmailSend cancel(Authentication a, @PathVariable String id) { return em.cancel(ctx(a), id); }
    @GetMapping(E + "/sends/{id}/results") public Map<String, Object> results(Authentication a, @PathVariable String id) { return em.results(ctx(a), id); }
    @GetMapping(E + "/sends/{id}/recipients") public List<CrmEmailRecipient> recipients(Authentication a, @PathVariable String id, @RequestParam(required = false) String status, @RequestParam(defaultValue = "100") int limit) { return em.recipients(ctx(a), id, status, limit); }

    /** For a provider's feedback or a hand-entered report: the address, HARD/SOFT/COMPLAINT and a reason. */
    @PostMapping(E + "/bounces") public Map<String, Object> bounce(Authentication a, @RequestBody Map<String, Object> b) {
        var c = ctx(a); c.require(com.prowosma.backend.crm.core.CrmObject.CAMPAIGN, com.prowosma.backend.crm.core.CrmAction.UPDATE);
        return em.recordBounce(c.org(), String.valueOf(b.get("email")), String.valueOf(b.get("kind")).toUpperCase(Locale.ROOT), String.valueOf(b.getOrDefault("reason", "")), c.email());
    }

    @GetMapping(value = "/api/public/crm/t/{rid}/o.gif", produces = MediaType.IMAGE_GIF_VALUE)
    public ResponseEntity<byte[]> open(@PathVariable String rid) { em.opened(rid); return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(GIF); }

    @GetMapping("/api/public/crm/t/{rid}/c/{idx}")
    public ResponseEntity<Void> click(@PathVariable String rid, @PathVariable int idx) {
        String url = em.clicked(rid, idx);
        if (url == null) return ResponseEntity.notFound().build();
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(url)).header("Referrer-Policy", "no-referrer").build();
    }
}
