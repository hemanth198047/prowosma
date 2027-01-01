package com.prowosma.backend.crm.web;

import com.prowosma.backend.crm.app.*;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.model.*;
import com.prowosma.backend.crm.support.*;
import com.prowosma.backend.crm.support.SupportModels.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** SUP-010 agent and admin endpoints under /api/crm/support. */
@RestController
@RequestMapping("/api/crm/support")
public class CrmSupportHubController {
    private final CrmContext context; private final SupportAdmin admin; private final SupportItsm itsm; private final SupportChat chat; private final SupportInbound inbound; private final SupportMailbox mailbox;
    public CrmSupportHubController(CrmContext context, SupportAdmin admin, SupportItsm itsm, SupportChat chat, SupportInbound inbound, SupportMailbox mailbox) { this.mailbox = mailbox; this.context = context; this.admin = admin; this.itsm = itsm; this.chat = chat; this.inbound = inbound; }
    private CrmContext.Ctx ctx(Authentication a) { return context.of(a.getName()); }

    @GetMapping("/config") public Map<String, Object> config(Authentication a) { return admin.view(admin.config(ctx(a).org())); }
    @PutMapping("/config") public Map<String, Object> saveConfig(Authentication a, @RequestBody Map<String, Object> b) { return admin.saveConfig(ctx(a), b); }
    @GetMapping("/mailbox") public Map<String, Object> mailbox(Authentication a) { return mailbox.view(ctx(a).org()); }
    @PutMapping("/mailbox") public Map<String, Object> saveMailbox(Authentication a, @RequestBody Map<String, Object> b) { return mailbox.save(ctx(a), b); }
    @PostMapping("/mailbox/test") public Map<String, Object> testMailbox(Authentication a) { return mailbox.test(ctx(a)); }
    @PostMapping("/mailbox/poll") public Map<String, Object> pollMailbox(Authentication a) { return mailbox.pollNow(ctx(a)); }

    @GetMapping("/portal/users") public List<Map<String, Object>> users(Authentication a) { return admin.portalUsers(ctx(a)); }
    @PostMapping("/portal/invite") public Map<String, Object> invite(Authentication a, @RequestBody Map<String, Object> b) { return admin.invite(ctx(a), String.valueOf(b.get("contactId")), b.get("email") == null ? null : String.valueOf(b.get("email"))); }
    @PostMapping("/portal/users/{id}/disable") public Map<String, Object> disable(Authentication a, @PathVariable String id) { return admin.disableUser(ctx(a), id, true); }
    @PostMapping("/portal/users/{id}/company-view") public Map<String, Object> companyView(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return admin.companyView(ctx(a), id, Boolean.TRUE.equals(b.get("on"))); }
    @PostMapping("/portal/users/{id}/enable") public Map<String, Object> enable(Authentication a, @PathVariable String id) { return admin.disableUser(ctx(a), id, false); }

    @GetMapping("/catalog") public List<CatalogItem> catalog(Authentication a) { return admin.catalog(ctx(a)); }
    @PostMapping("/catalog") public ResponseEntity<CatalogItem> createItem(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(admin.createItem(ctx(a), b)); }
    @PutMapping("/catalog/{id}") public CatalogItem updateItem(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return admin.updateItem(ctx(a), id, b); }

    @PostMapping("/tickets/{id}/feedback-email") public Map<String, Object> feedback(Authentication a, @PathVariable String id) { return admin.emailFeedback(ctx(a), id); }
    @GetMapping("/tickets/{id}/files") public List<TicketFile> files(Authentication a, @PathVariable String id) { return inbound.files(ctx(a), id); }
    @GetMapping("/tickets/{id}/files/{fid}/download") public ResponseEntity<byte[]> download(Authentication a, @PathVariable String id, @PathVariable String fid) {
        TicketFile f = inbound.file(ctx(a), id, fid);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.getName()).build().toString()).header("X-Content-Type-Options", "nosniff").contentType(MediaType.APPLICATION_OCTET_STREAM).body(f.getData());
    }

    @GetMapping("/itsm") public CrmStore.Page<Itsm> list(Authentication a, @RequestParam(required = false) String type, @RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) { return itsm.list(ctx(a), type, status, page, size); }
    @PostMapping("/itsm") public ResponseEntity<Itsm> create(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(itsm.create(ctx(a), b)); }
    @GetMapping("/itsm/{id}") public Itsm get(Authentication a, @PathVariable String id) { return itsm.get(ctx(a), id); }
    @PutMapping("/itsm/{id}") public Itsm update(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return itsm.update(ctx(a), id, b); }
    @PostMapping("/itsm/{id}/move") public Itsm move(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return itsm.move(ctx(a), id, String.valueOf(b.get("status"))); }
    @PostMapping("/itsm/{id}/decision") public Itsm decide(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return itsm.decide(ctx(a), id, String.valueOf(b.get("decision")), b.get("note") == null ? null : String.valueOf(b.get("note"))); }
    @PostMapping("/itsm/{id}/link") public Itsm link(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return itsm.link(ctx(a), id, String.valueOf(b.get("ticketId"))); }
    @GetMapping("/itsm/{id}/incidents") public List<Itsm> incidents(Authentication a, @PathVariable String id) { return itsm.incidentsOf(ctx(a), id); }

    @GetMapping("/chats") public List<Map<String, Object>> chats(Authentication a, @RequestParam(required = false) String status) { return chat.list(ctx(a), status); }
    @GetMapping("/chats/{id}") public Map<String, Object> chatRead(Authentication a, @PathVariable String id) { return chat.read(ctx(a), id); }
    @PostMapping("/chats/{id}/claim") public Map<String, Object> claim(Authentication a, @PathVariable String id) { return chat.claim(ctx(a), id); }
    @PostMapping("/chats/{id}/messages") public Map<String, Object> chatReply(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return chat.reply(ctx(a), id, String.valueOf(b.get("body"))); }
    @PostMapping("/chats/{id}/end") public Map<String, Object> chatEnd(Authentication a, @PathVariable String id) { return chat.end(ctx(a), id); }
    @PostMapping("/chats/{id}/ticket") public Map<String, Object> chatTicket(Authentication a, @PathVariable String id) { return chat.toTicket(ctx(a), id); }

    @ExceptionHandler(CrmException.class)
    public ResponseEntity<Map<String, Object>> onCrm(CrmException e) {
        Map<String, Object> body = new LinkedHashMap<>(e.getDetail()); body.put("code", e.getCode()); body.put("message", e.getMessage());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
