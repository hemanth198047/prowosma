package com.prowosma.backend.crm.app;

import java.util.List;

/**
 * An e-signature provider adapter. Only the TEST stand-in exists: no certified or real provider is connected, and a "live" one can't be chosen
 * until one is built, configured with the customer's own account and signed off.
 */
public interface SignatureProvider {
    record Signer(String name, String email) {}

    String id();
    /** True only for a real provider that produces certificate-backed signatures. */
    boolean live();
    /** Sends the document fingerprint to the provider and returns its reference. */
    String request(String organizationId, String subject, String documentHash, List<Signer> signers);
    /** PENDING | COMPLETED | DECLINED */
    String status(String reference);
}
