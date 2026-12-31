package com.prowosma.backend.automationx.vault;

import com.prowosma.backend.automationx.vault.VaultModels.Destination;
import com.prowosma.backend.config.WorkspaceContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/** Credential vault and approved destinations. The path is on the role filter's admin-only list, so only workspace admins and owners reach it, for reads as well as writes. */
@RestController
@RequestMapping("/api/automation-vault")
public class AutomationVaultController {
    private final AutomationVault vault; private final WorkspaceContext ws;
    public AutomationVaultController(AutomationVault vault, WorkspaceContext ws) { this.vault = vault; this.ws = ws; }
    private String org() { String o = ws.getWorkspaceId(); if (o == null || o.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "X-Workspace-Id header is required"); return o; }

    @GetMapping("/status") public Map<String, Object> status() { return vault.status(); }
    @GetMapping("/secrets") public List<Map<String, Object>> secrets() { return vault.secrets(org()); }
    @PostMapping("/secrets") public ResponseEntity<Map<String, Object>> createSecret(@RequestBody Map<String, Object> b, Authentication a) { return ResponseEntity.status(201).body(vault.createSecret(org(), a.getName(), b)); }
    @PutMapping("/secrets/{id}") public Map<String, Object> updateSecret(@PathVariable String id, @RequestBody Map<String, Object> b, Authentication a) { return vault.updateSecret(org(), a.getName(), id, b); }
    @DeleteMapping("/secrets/{id}") public ResponseEntity<Void> deleteSecret(@PathVariable String id, Authentication a) { vault.deleteSecret(org(), a.getName(), id); return ResponseEntity.noContent().build(); }
    @GetMapping("/destinations") public List<Destination> destinations() { return vault.destinations(org()); }
    @PostMapping("/destinations") public ResponseEntity<Destination> createDestination(@RequestBody Map<String, Object> b, Authentication a) { return ResponseEntity.status(201).body(vault.createDestination(org(), a.getName(), b)); }
    @PutMapping("/destinations/{id}") public Destination updateDestination(@PathVariable String id, @RequestBody Map<String, Object> b, Authentication a) { return vault.updateDestination(org(), a.getName(), id, b); }
    @PostMapping("/destinations/{id}/verify") public Destination verify(@PathVariable String id, Authentication a) { return vault.reverify(org(), a.getName(), id); }
    @DeleteMapping("/destinations/{id}") public ResponseEntity<Void> deleteDestination(@PathVariable String id, Authentication a) { vault.deleteDestination(org(), a.getName(), id); return ResponseEntity.noContent().build(); }
}
