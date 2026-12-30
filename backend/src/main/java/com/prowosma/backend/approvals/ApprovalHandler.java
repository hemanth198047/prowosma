package com.prowosma.backend.approvals;

/**
 * What a module does around its approvals. The hub decides who may decide and when; the module decides what the decision means.
 * Handlers are called outside the hub's write, and {@link #onApproved} runs at most once per request.
 */
public interface ApprovalHandler {
    String module();

    /** The thing's current version, or null if it can't be checked. A different value from the request's version means it has changed since approval was asked for. */
    default String currentVersion(ApprovalCase c) { return null; }

    void onApproved(ApprovalCase c);

    void onRejected(ApprovalCase c);

    /** Cancelled, expired, found stale, or left with nobody able to decide. */
    default void onClosedWithoutDecision(ApprovalCase c, String why) {}
}
