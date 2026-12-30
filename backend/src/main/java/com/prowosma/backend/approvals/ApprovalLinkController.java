package com.prowosma.backend.approvals;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Deciding from the e-mailed link: no sign-in, the one-use token is the credential. A GET only shows the request, so a mail scanner opening the link can't approve anything. */
@RestController
public class ApprovalLinkController {
    private final ApprovalHub hub;
    public ApprovalLinkController(ApprovalHub hub) { this.hub = hub; }

    @GetMapping("/api/public/approvals/link/{token}") public Map<String, Object> view(@PathVariable String token) { return hub.linkView(token); }
    @PostMapping("/api/public/approvals/link/{token}") public Map<String, Object> decide(@PathVariable String token, @RequestBody Map<String, String> b) { return hub.linkDecide(token, b.get("decision"), b.get("comment")); }

    @ExceptionHandler(ApprovalException.class)
    public ResponseEntity<Map<String, Object>> onError(ApprovalException e) { return ResponseEntity.status(e.getStatus()).body(Map.of("code", e.getCode(), "message", e.getMessage(), "error", e.getMessage())); }
}
