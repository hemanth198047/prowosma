package com.prowosma.backend.aiaction;

import com.prowosma.backend.approvals.ApprovalException;
import com.prowosma.backend.crm.app.CrmContext;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.config.WorkspaceContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** AI action proposals and the policy that governs them. Approving or rejecting happens in My Approvals, through the central approval engine. */
@RestController
@RequestMapping("/api/crm/ai-actions")
public class AiActionController {
    private final AiActionService service; private final WorkspaceContext workspace; private final CrmContext context;
    public AiActionController(AiActionService service, WorkspaceContext workspace, CrmContext context) { this.service = service; this.workspace = workspace; this.context = context; }

    private String org() { return workspace.getWorkspaceId(); }
    private String me(Authentication a) { if (a == null) throw new ApprovalException(org.springframework.http.HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again."); return a.getName(); }

    @GetMapping public List<AiAction> list(Authentication a) { context.of(me(a)); return service.list(org(), me(a)); }
    @GetMapping("/{id}") public AiAction get(Authentication a, @PathVariable String id) { context.of(me(a)); return service.get(org(), me(a), id); }
    /** The proposal always belongs to the signed-in person: a body can't name another one. */
    @PostMapping public AiAction propose(Authentication a, @RequestBody Map<String, Object> b) { context.of(me(a)); return service.propose(org(), me(a), b); }
    @PostMapping("/{id}/modify") public AiAction modify(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) {
        context.of(me(a)); @SuppressWarnings("unchecked") Map<String, Object> p = b.get("params") instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
        return service.modify(org(), me(a), id, p, b.get("note") == null ? null : String.valueOf(b.get("note")));
    }
    @PostMapping("/{id}/cancel") public AiAction cancel(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, String> b) { context.of(me(a)); return service.cancel(org(), me(a), id, b == null ? null : b.get("reason")); }
    @PostMapping("/{id}/rollback") public AiAction rollback(Authentication a, @PathVariable String id) { context.of(me(a)); return service.rollback(org(), me(a), id); }

    @GetMapping("/policy") public Map<String, Object> policy(Authentication a) { context.of(me(a)); return service.policyView(org()); }
    @PutMapping("/policy") public Map<String, Object> savePolicy(Authentication a, @RequestBody Map<String, Object> b) { context.of(me(a)); service.savePolicy(org(), me(a), b); return service.policyView(org()); }

    @ExceptionHandler(ApprovalException.class)
    public ResponseEntity<Map<String, Object>> onError(ApprovalException e) { return ResponseEntity.status(e.getStatus()).body(Map.of("code", e.getCode(), "message", e.getMessage(), "error", e.getMessage())); }
    @ExceptionHandler(CrmException.class)
    public ResponseEntity<Map<String, Object>> onCrm(CrmException e) { return ResponseEntity.status(e.getStatus()).body(Map.of("code", e.getCode(), "message", e.getMessage(), "error", e.getMessage())); }
}
