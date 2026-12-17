package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.AccException;
import com.prowosma.backend.repository.WorkspaceConfigRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** The {@code accounting} feature flag: ON unless an admin turns it off for the workspace (Admin Centre → Feature flags) or {@code app.accounting.enabled=false} turns it off everywhere. */
@Component
public class AccFeature {
    public static final String FLAG = "accounting";
    private final WorkspaceConfigRepository configs;

    @Value("${app.accounting.enabled:true}")
    private boolean serverEnabled = true;

    public AccFeature(WorkspaceConfigRepository configs) { this.configs = configs; }

    public boolean isOn(String workspaceId) {
        if (!serverEnabled || workspaceId == null) return false;
        return configs.findByWorkspaceId(workspaceId).map(c -> c.getFeatureFlags() == null || !Boolean.FALSE.equals(c.getFeatureFlags().get(FLAG))).orElse(true);
    }

    public void require(String workspaceId) {
        if (!isOn(workspaceId)) throw new AccException(HttpStatus.NOT_FOUND, "FEATURE_DISABLED", "Accounting isn't turned on for this workspace. An admin can turn it on under Admin Centre → Feature flags (" + FLAG + ").");
    }
}
