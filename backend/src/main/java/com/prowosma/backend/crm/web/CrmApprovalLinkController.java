package com.prowosma.backend.crm.web;

import com.prowosma.backend.crm.app.CrmApprovals;
import com.prowosma.backend.crm.core.CrmException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Deciding an approval from the e-mailed link: no sign-in, the one-time token in the path is the credential. A GET only shows the request; only the POST decides, so a mail scanner opening the link can't approve anything. */
@RestController
public class CrmApprovalLinkController {
    private final CrmApprovals approvals;
    public CrmApprovalLinkController(CrmApprovals approvals) { this.approvals = approvals; }

    @GetMapping("/api/public/crm/approval/{token}") public Map<String, Object> view(@PathVariable String token) { return approvals.linkView(token); }
    @PostMapping("/api/public/crm/approval/{token}") public Map<String, Object> decide(@PathVariable String token, @RequestBody Map<String, String> b) { return approvals.linkDecide(token, b.get("decision"), b.get("comment")); }

    @ExceptionHandler(CrmException.class)
    public ResponseEntity<Map<String, Object>> onCrm(CrmException e) {
        Map<String, Object> body = new LinkedHashMap<>(e.getDetail());
        body.put("code", e.getCode()); body.put("message", e.getMessage());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
