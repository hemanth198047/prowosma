package com.prowosma.backend.automationx;

import com.prowosma.backend.model.Automation;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/automation-hub")
public class AutomationHubController {
    private final AutomationHub hub;
    public AutomationHubController(AutomationHub hub) { this.hub = hub; }

    @GetMapping("/templates") public List<AutomationHub.Template> templates() { return AutomationHub.templates(); }
    @PostMapping("/templates/{key}/create") public ResponseEntity<Automation> create(@PathVariable String key, Authentication a) { return ResponseEntity.status(201).body(hub.fromTemplate(key, a.getName())); }
    @PostMapping("/{id}/duplicate") public ResponseEntity<Automation> duplicate(@PathVariable String id, Authentication a) { return ResponseEntity.status(201).body(hub.duplicate(id, a.getName())); }
    @PutMapping("/{id}/limit") public Automation limit(@PathVariable String id, @RequestBody Map<String, Object> b) { return hub.setLimit(id, b.get("maxRunsPerHour") instanceof Number n ? n.intValue() : 0); }
    @GetMapping("/analytics") public Map<String, Object> analytics() { return hub.analytics(); }
}
