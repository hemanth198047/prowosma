package com.prowosma.backend.crm.core;

import com.prowosma.backend.repository.WorkspaceConfigRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** The {@code crm} feature flag: ON unless an admin turns it off for the workspace (Admin Centre → Feature flags) or {@code app.crm.enabled=false} turns it off everywhere. */
@Component
public class CrmFeature {
    public static final String FLAG = "crm";
    private final WorkspaceConfigRepository configs;

    @Value("${app.crm.enabled:true}")
    private boolean serverEnabled = true;

    public CrmFeature(WorkspaceConfigRepository configs) { this.configs = configs; }

    public boolean isOn(String workspaceId) {
        if (!serverEnabled || workspaceId == null) return false;
        return configs.findByWorkspaceId(workspaceId).map(c -> c.getFeatureFlags() == null || !Boolean.FALSE.equals(c.getFeatureFlags().get(FLAG))).orElse(true);
    }

    public void require(String workspaceId) {
        com.prowosma.backend.config.TenantGate.require(workspaceId);
        if (!isOn(workspaceId)) throw new CrmException(HttpStatus.NOT_FOUND, "FEATURE_DISABLED", "The CRM isn't turned on for this workspace. An admin can turn it on under Admin Centre → Feature flags (" + FLAG + ").");
    }
}
