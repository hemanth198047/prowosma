package com.prowosma.backend.approvals;

import com.prowosma.backend.config.WorkspaceContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * My Approvals. Any signed-in member of the workspace may call this; what they can decide is settled by being named as an approver (or covering for one),
 * never by access to the module the request came from.
 */
@RestController
@RequestMapping("/api/approvals")
public class ApprovalController {
    private final ApprovalHub hub; private final WorkspaceContext workspace;
    public ApprovalController(ApprovalHub hub, WorkspaceContext workspace) { this.hub = hub; this.workspace = workspace; }

    private String org() { return workspace.getWorkspaceId(); }
    private String me(Authentication a) { if (a == null) throw new ApprovalException(org.springframework.http.HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again."); return a.getName(); }

    @GetMapping("/inbox") public List<Map<String, Object>> inbox(Authentication a) { return hub.inbox(org(), me(a)); }
    @GetMapping("/requested") public List<Map<String, Object>> requested(Authentication a) { return hub.requested(org(), me(a)); }
    @GetMapping("/decided") public List<Map<String, Object>> decided(Authentication a) { return hub.decidedByMe(org(), me(a)); }
    @org.springframework.beans.factory.annotation.Autowired(required = false) private com.prowosma.backend.crm.app.CrmApprovals crm;

    /** A CRM approval from the inbox: the same decision, open to the named approver whatever their CRM access. */
    @PostMapping("/crm/{id}/decision")
    public Map<String, Object> decideCrm(Authentication a, @PathVariable String id, @RequestBody Map<String, String> b) {
        try { var r = crm.decideAsApprover(org(), me(a), id, b.get("decision"), b.get("comment")); return Map.of("status", r.getStatus(), "id", r.getId()); }
        catch (com.prowosma.backend.crm.core.CrmException e) { throw new ApprovalException(e.getStatus(), e.getCode(), e.getMessage()); }
    }

    @GetMapping("/{id}") public ApprovalCase detail(Authentication a, @PathVariable String id) { return hub.detail(org(), me(a), id); }

    @PostMapping("/{id}/decision")
    public ApprovalCase decide(Authentication a, @PathVariable String id, @RequestBody Map<String, String> b) { return hub.decide(org(), me(a), id, b.get("decision"), b.get("comment"), b.get("expectedVersion")); }
    @PostMapping("/{id}/respond") public ApprovalCase respond(Authentication a, @PathVariable String id, @RequestBody Map<String, String> b) { return hub.respond(org(), me(a), id, b.get("comment")); }
    @PostMapping("/{id}/cancel") public ApprovalCase cancel(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, String> b) { return hub.cancel(org(), me(a), id, b == null ? null : b.get("reason")); }

    @GetMapping("/delegation") public Map<String, Object> delegation(Authentication a) { return hub.myDelegation(org(), me(a)); }
    @PutMapping("/delegation") public Map<String, Object> setDelegation(Authentication a, @RequestBody Map<String, String> b) { return hub.setDelegation(org(), me(a), b.get("delegateEmail"), b.get("from"), b.get("to")); }
    @DeleteMapping("/delegation") public Map<String, Object> clearDelegation(Authentication a) { hub.clearDelegation(org(), me(a)); return hub.myDelegation(org(), me(a)); }
    @PutMapping("/alternate") public Map<String, Object> alternate(Authentication a, @RequestBody Map<String, String> b) { return hub.setAlternate(org(), me(a), b.get("alternateEmail")); }

    @ExceptionHandler(ApprovalException.class)
    public ResponseEntity<Map<String, Object>> onError(ApprovalException e) { return ResponseEntity.status(e.getStatus()).body(Map.of("code", e.getCode(), "message", e.getMessage(), "error", e.getMessage())); }
}
