package com.prowosma.backend.controller;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.repository.WorkspaceConfigRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Which modules an admin has switched on or off for this workspace, readable by any member so the menu can hide modules that are off.
 * Only the on/off switches are returned. A module with no entry is on (that is how every module's own check works).
 */
@RestController
@RequestMapping("/api/features")
@RequiredArgsConstructor
public class FeatureSwitchController {
    private final WorkspaceConfigRepository configs;
    private final WorkspaceContext workspaceContext;

    @GetMapping("/switches")
    public Map<String, Object> switches() {
        String org = workspaceContext.getWorkspaceId();
        Map<String, Boolean> out = new LinkedHashMap<>();
        if (org != null) configs.findByWorkspaceId(org).ifPresent(c -> { if (c.getFeatureFlags() != null) out.putAll(c.getFeatureFlags()); });
        return Map.of("flags", out);
    }
}
