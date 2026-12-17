package com.prowosma.backend.crm.web;

import com.prowosma.backend.crm.app.CrmSignatures;
import com.prowosma.backend.crm.core.CrmException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** The customer-facing quote link. No sign-in: the unguessable token in the path is the credential. Never returns internal ids. */
@RestController
@RequestMapping("/api/public/crm/sign")
public class CrmPublicController {
    private final CrmSignatures signatures;
    public CrmPublicController(CrmSignatures signatures) { this.signatures = signatures; }

    @GetMapping("/{token}") public Map<String, Object> view(@PathVariable String token) { return signatures.view(token); }

    @PostMapping("/{token}/accept")
    public Map<String, Object> accept(@PathVariable String token, @RequestBody Map<String, Object> b, HttpServletRequest req) {
        return signatures.accept(token, b.get("name") == null ? null : String.valueOf(b.get("name")), Boolean.TRUE.equals(b.get("agree")), req.getRemoteAddr(), req.getHeader("User-Agent"));
    }

    @PostMapping("/{token}/decline")
    public Map<String, Object> decline(@PathVariable String token, @RequestBody Map<String, Object> b, HttpServletRequest req) {
        return signatures.decline(token, b.get("name") == null ? null : String.valueOf(b.get("name")), b.get("reason") == null ? null : String.valueOf(b.get("reason")), req.getRemoteAddr(), req.getHeader("User-Agent"));
    }

    @ExceptionHandler(CrmException.class)
    public ResponseEntity<Map<String, Object>> onCrm(CrmException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
