package com.prowosma.backend.aiaction;

import com.prowosma.backend.approvals.ApprovalCase;
import com.prowosma.backend.approvals.ApprovalHandler;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/** What the central approval engine calls for AI actions. All the logic is in {@link AiActionService}. */
@Component
public class AiActionHandler implements ApprovalHandler {
    private final AiActionService service;
    public AiActionHandler(@Lazy AiActionService service) { this.service = service; }
    @Override public String module() { return "AI_ACTION"; }
    @Override public String currentVersion(ApprovalCase c) { return service.currentHash(c.getOrganizationId(), c.getSourceId()); }
    @Override public void onApproved(ApprovalCase c) { service.execute(c.getOrganizationId(), c.getSourceId()); }
    @Override public void onRejected(ApprovalCase c) { service.closed(c, "REJECTED", rejectionReason(c)); }
    @Override public void onClosedWithoutDecision(ApprovalCase c, String why) {
        String st = switch (c.getStatus()) { case "EXPIRED" -> "EXPIRED"; case "STALE" -> "BLOCKED_CHANGED"; default -> "CANCELLED"; };
        service.closed(c, st, why);
    }
    private static String rejectionReason(ApprovalCase c) {
        for (ApprovalCase.Stage s : c.getStages()) for (ApprovalCase.Approver a : s.getApprovers()) if ("REJECTED".equals(a.getStatus())) return (a.getDecidedBy() == null ? "" : a.getDecidedBy() + ": ") + (a.getComment() == null ? "" : a.getComment());
        return "Rejected";
    }
}
