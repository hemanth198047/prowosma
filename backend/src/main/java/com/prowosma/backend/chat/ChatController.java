package com.prowosma.backend.chat;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.repository.TeamMemberRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Chat extras under /api/chat. The channels themselves stay under /api/channels. */
@RestController
@RequestMapping("/api/chat")
public class ChatController {
    private final OpsContext context;
    private final ChatService chat;
    private final TeamMemberRepository members;

    public ChatController(OpsContext context, ChatService chat, TeamMemberRepository members) { this.context = context; this.chat = chat; this.members = members; }

    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), ChatService.MODULE); }
    private static String s(Map<String, Object> b, String k) { return b == null || b.get(k) == null ? null : String.valueOf(b.get(k)); }
    private String name(OpsContext.Ctx c) { return members.findAllByEmailAndOrganizationId(c.email(), c.org()).stream().findFirst().map(m -> m.getName()).orElse(c.email()); }

    @GetMapping("/channels/{id}/pins") public List<Map<String, Object>> pins(Authentication a, @PathVariable String id) { return chat.pins(ctx(a), id); }
    @PutMapping("/channels/{id}/pins/{messageId}") public Map<String, Object> pin(Authentication a, @PathVariable String id, @PathVariable String messageId) { return chat.pin(ctx(a), id, messageId); }
    @DeleteMapping("/channels/{id}/pins/{messageId}") public ResponseEntity<Void> unpin(Authentication a, @PathVariable String id, @PathVariable String messageId) { chat.unpin(ctx(a), id, messageId); return ResponseEntity.noContent().build(); }

    @GetMapping("/saved") public List<Map<String, Object>> saved(Authentication a) { return chat.saved(ctx(a)); }
    @PutMapping("/channels/{id}/saved/{messageId}") public ResponseEntity<Void> save(Authentication a, @PathVariable String id, @PathVariable String messageId, @RequestBody(required = false) Map<String, Object> b) { chat.save(ctx(a), id, messageId, s(b, "note")); return ResponseEntity.noContent().build(); }
    @DeleteMapping("/saved/{messageId}") public ResponseEntity<Void> unsave(Authentication a, @PathVariable String messageId) { chat.unsave(ctx(a), messageId); return ResponseEntity.noContent().build(); }

    @PostMapping("/channels/{id}/read") public ResponseEntity<Void> read(Authentication a, @PathVariable String id) { chat.markRead(ctx(a), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/unread") public Map<String, Long> unread(Authentication a) { return chat.unread(ctx(a)); }
    @GetMapping("/channels/{id}/messages/{messageId}/readers") public List<String> readers(Authentication a, @PathVariable String id, @PathVariable String messageId) { return chat.readers(ctx(a), id, messageId); }

    @PostMapping("/channels/{id}/scheduled") public ResponseEntity<Map<String, Object>> schedule(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { OpsContext.Ctx c = ctx(a); return ResponseEntity.status(201).body(chat.schedule(c, id, s(b, "content"), s(b, "sendAt"), name(c))); }
    @GetMapping("/scheduled") public List<Map<String, Object>> scheduled(Authentication a) { return chat.scheduled(ctx(a)); }
    @DeleteMapping("/scheduled/{id}") public ResponseEntity<Void> cancel(Authentication a, @PathVariable String id) { chat.cancelScheduled(ctx(a), id); return ResponseEntity.noContent().build(); }

    @PostMapping("/channels/{id}/polls") public ResponseEntity<Map<String, Object>> createPoll(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { OpsContext.Ctx c = ctx(a); return ResponseEntity.status(201).body(chat.createPoll(c, id, b, name(c))); }
    @GetMapping("/polls/{id}") public Map<String, Object> poll(Authentication a, @PathVariable String id) { return chat.poll(ctx(a), id); }
    @SuppressWarnings("unchecked")
    @PostMapping("/polls/{id}/vote") public Map<String, Object> vote(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return chat.vote(ctx(a), id, b.get("options") instanceof List<?> l ? (List<String>) l : null); }
    @PostMapping("/polls/{id}/close") public Map<String, Object> close(Authentication a, @PathVariable String id) { return chat.closePoll(ctx(a), id); }

    @GetMapping("/search") public List<Map<String, Object>> search(Authentication a, @RequestParam String q, @RequestParam(required = false) String channelId, @RequestParam(required = false) String from, @RequestParam(required = false) String after, @RequestParam(required = false) String before) { return chat.search(ctx(a), q, channelId, from, after, before); }
    @PostMapping("/channels/{id}/messages/{messageId}/task") public ResponseEntity<Map<String, Object>> toTask(Authentication a, @PathVariable String id, @PathVariable String messageId, @RequestBody(required = false) Map<String, Object> b) { return ResponseEntity.status(201).body(chat.toTask(ctx(a), id, messageId, s(b, "title"), s(b, "projectId"))); }

    @GetMapping("/status") public List<Map<String, Object>> statuses(Authentication a) { return chat.statuses(ctx(a)); }
    @PutMapping("/status") public Map<String, Object> setStatus(Authentication a, @RequestBody Map<String, Object> b) { return chat.setStatus(ctx(a), s(b, "state"), s(b, "text"), s(b, "until")); }
}
