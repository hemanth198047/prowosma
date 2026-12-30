package com.prowosma.backend.approvals;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Lets a module that already had its own approvals show them in the same inbox and follow the same rules when someone leaves. */
public interface ApprovalBridge {
    /** Items for the inbox, in the same shape as the hub's own. */
    List<Map<String, Object>> pending(String org, String me);
    /** This person can no longer approve; returns how many requests were changed. */
    int reroute(String org, String person, String why);
    /** Escalation and expiry for the module's own approvals; returns how many were escalated. */
    int sweep(Instant now);
}
