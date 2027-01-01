package com.prowosma.backend.crm.web;

import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.support.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** SUP-010 pages with no staff login: the customer portal (its own session token in X-Portal-Token) and the mail intake (its own secret in X-Inbound-Secret). */
@RestController
public class CrmSupportPublicController {
    private final SupportPortal portal; private final SupportChat chat; private final SupportInbound inbound;
    public CrmSupportPublicController(SupportPortal portal, SupportChat chat, SupportInbound inbound) { this.portal = portal; this.chat = chat; this.inbound = inbound; }
    private static final String P = "/api/public/crm/portal/{key}";
    private SupportPortal.Who who(String key, String token) { return portal.who(key, token); }
    private static String s(Object o) { return o == null ? "" : String.valueOf(o); }

    @GetMapping(P) public Map<String, Object> info(@PathVariable String key) { return portal.info(key); }
    @PostMapping(P + "/activate") public Map<String, Object> activate(@PathVariable String key, @RequestBody Map<String, Object> b) { return portal.activate(key, s(b.get("invite")), s(b.get("password"))); }
    @PostMapping(P + "/forgot") public Map<String, Object> forgot(@PathVariable String key, @RequestBody Map<String, Object> b) { return portal.forgot(key, s(b.get("email"))); }
    @PostMapping(P + "/reset") public Map<String, Object> reset(@PathVariable String key, @RequestBody Map<String, Object> b) { return portal.reset(key, s(b.get("token")), s(b.get("password"))); }
    @PostMapping(P + "/login") public Map<String, Object> login(@PathVariable String key, @RequestBody Map<String, Object> b) { return portal.login(key, s(b.get("email")), s(b.get("password"))); }
    @PostMapping(P + "/logout") public ResponseEntity<Void> logout(@PathVariable String key, @RequestHeader(value = "X-Portal-Token", required = false) String t) { portal.logout(t); return ResponseEntity.noContent().build(); }
    @GetMapping(P + "/me") public Map<String, Object> me(@PathVariable String key, @RequestHeader(value = "X-Portal-Token", required = false) String t) { var w = who(key, t); return Map.of("email", w.user().getEmail(), "chatEnabled", w.config().isChatEnabled(), "chatbotEnabled", w.config().isChatbotEnabled()); }

    @GetMapping(P + "/tickets") public List<Map<String, Object>> tickets(@PathVariable String key, @RequestHeader(value = "X-Portal-Token", required = false) String t) { return portal.tickets(who(key, t)); }
    @PostMapping(P + "/tickets") public ResponseEntity<Map<String, Object>> raise(@PathVariable String key, @RequestHeader(value = "X-Portal-Token", required = false) String t, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(portal.raise(who(key, t), b)); }
    @GetMapping(P + "/tickets/{id}") public Map<String, Object> ticket(@PathVariable String key, @PathVariable String id, @RequestHeader(value = "X-Portal-Token", required = false) String t) { return portal.ticket(who(key, t), id); }
    @PostMapping(P + "/tickets/{id}/reply") public Map<String, Object> reply(@PathVariable String key, @PathVariable String id, @RequestHeader(value = "X-Portal-Token", required = false) String t, @RequestBody Map<String, Object> b) { return portal.reply(who(key, t), id, s(b.get("body"))); }
    @GetMapping(P + "/catalog") public List<Map<String, Object>> catalog(@PathVariable String key, @RequestHeader(value = "X-Portal-Token", required = false) String t) { return portal.catalog(who(key, t)); }
    @SuppressWarnings("unchecked")
    @PostMapping(P + "/catalog/{id}/request") public ResponseEntity<Map<String, Object>> request(@PathVariable String key, @PathVariable String id, @RequestHeader(value = "X-Portal-Token", required = false) String t, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(portal.request(who(key, t), id, b.get("answers") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of())); }
    @GetMapping(P + "/articles") public List<Map<String, Object>> articles(@PathVariable String key, @RequestHeader(value = "X-Portal-Token", required = false) String t, @RequestParam(required = false) String q) { return portal.articles(who(key, t), q); }

    @PostMapping(P + "/chat") public Map<String, Object> chatStart(@PathVariable String key, @RequestHeader(value = "X-Portal-Token", required = false) String t, @RequestBody Map<String, Object> b) { return chat.start(who(key, t), Boolean.TRUE.equals(b.get("botOptIn")), s(b.get("message"))); }
    @GetMapping(P + "/chat/{id}") public Map<String, Object> chatPoll(@PathVariable String key, @PathVariable String id, @RequestHeader(value = "X-Portal-Token", required = false) String t, @RequestParam(defaultValue = "0") int after) { return chat.poll(who(key, t), id, after); }
    @PostMapping(P + "/chat/{id}/messages") public Map<String, Object> chatSend(@PathVariable String key, @PathVariable String id, @RequestHeader(value = "X-Portal-Token", required = false) String t, @RequestBody Map<String, Object> b) { return chat.send(who(key, t), id, s(b.get("body"))); }
    @PostMapping(P + "/chat/{id}/agent") public Map<String, Object> chatAgent(@PathVariable String key, @PathVariable String id, @RequestHeader(value = "X-Portal-Token", required = false) String t) { return chat.askAgent(who(key, t), id); }
    @PostMapping(P + "/chat/{id}/close") public Map<String, Object> chatClose(@PathVariable String key, @PathVariable String id, @RequestHeader(value = "X-Portal-Token", required = false) String t) { return chat.close(who(key, t), id); }

    @PostMapping("/api/public/crm/inbound/{key}/messages")
    public Map<String, Object> inbound(@PathVariable String key, @RequestHeader(value = "X-Inbound-Secret", required = false) String secret, @RequestBody Map<String, Object> b) { return inbound.receive(key, secret, b); }

    @ExceptionHandler(CrmException.class)
    public ResponseEntity<Map<String, Object>> onCrm(CrmException e) {
        Map<String, Object> body = new LinkedHashMap<>(e.getDetail()); body.put("code", e.getCode()); body.put("message", e.getMessage());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
