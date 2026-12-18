package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.repository.WorkspaceConfigRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** The {@code hr} feature flag: ON unless an admin turns it off for the workspace (Admin Centre → Feature flags) or {@code app.hr.enabled=false} turns it off everywhere. */
@Component
public class HrFeature {
    public static final String FLAG = "hr";
    private final WorkspaceConfigRepository configs;

    @Value("${app.hr.enabled:true}")
    private boolean serverEnabled = true;

    public HrFeature(WorkspaceConfigRepository configs) { this.configs = configs; }

    public boolean isOn(String workspaceId) {
        if (!serverEnabled || workspaceId == null) return false;
        return configs.findByWorkspaceId(workspaceId).map(c -> c.getFeatureFlags() == null || !Boolean.FALSE.equals(c.getFeatureFlags().get(FLAG))).orElse(true);
    }

    /** Payroll has its own switch (Feature flags: payroll) on top of hr, so salary data can stay off while the rest of HR is on. */
    public boolean payrollOn(String workspaceId) {
        if (!isOn(workspaceId)) return false;
        return configs.findByWorkspaceId(workspaceId).map(c -> c.getFeatureFlags() == null || !Boolean.FALSE.equals(c.getFeatureFlags().get("payroll"))).orElse(true);
    }

    public void require(String workspaceId) {
        if (!isOn(workspaceId)) throw new HrException(HttpStatus.NOT_FOUND, "FEATURE_DISABLED", "HR isn't turned on for this workspace. An admin can turn it on under Admin Centre → Feature flags (" + FLAG + ").");
    }
}
