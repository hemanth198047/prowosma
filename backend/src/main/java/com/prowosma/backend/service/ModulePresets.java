package com.prowosma.backend.service;

import com.prowosma.backend.model.WorkspaceConfig;
import com.prowosma.backend.repository.WorkspaceConfigRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Module presets: PROJECTS switches the business modules off (project management only); ALL switches every one of them on.
 * Only the business-module switches are touched; AI, collaboration and other flags stay as they are.
 */
@Service
public class ModulePresets {
    public static final List<String> BUSINESS_MODULES = List.of("crm", "accounting", "hr", "payroll", "bi", "schedule", "chat", "aigov", "files", "inventory", "procurement",
            "expense", "assets", "forms", "board", "commerce", "manufacturing", "fieldservice", "planning", "devqa", "subscriptions", "lowcode", "secgov", "command", "flows", "hub", "prefs");
    private final WorkspaceConfigRepository configs;

    public ModulePresets(WorkspaceConfigRepository configs) { this.configs = configs; }

    public static boolean known(String preset) { return "PROJECTS".equals(preset) || "ALL".equals(preset); }

    public WorkspaceConfig apply(String workspaceId, String preset) {
        if (!known(preset)) throw new IllegalArgumentException("Preset must be PROJECTS or ALL.");
        WorkspaceConfig cfg = configs.findByWorkspaceId(workspaceId).orElseGet(() -> { WorkspaceConfig c = new WorkspaceConfig(); c.setWorkspaceId(workspaceId); return c; });
        boolean on = "ALL".equals(preset);
        for (String m : BUSINESS_MODULES) cfg.getFeatureFlags().put(m, on);
        cfg.setUpdatedAt(LocalDateTime.now());
        return configs.save(cfg);
    }
}
