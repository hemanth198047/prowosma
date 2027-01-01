package com.prowosma.backend.crm.app;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** A stand-in provider for trying the flow. It sends nothing anywhere and its "signatures" are not certificate-backed. Completion is simulated by {@link #simulate}. */
@Component
public class TestSignatureProvider implements SignatureProvider {
    private final Map<String, String> state = new ConcurrentHashMap<>();

    @Override public String id() { return "TEST"; }
    @Override public boolean live() { return false; }
    @Override public String request(String organizationId, String subject, String documentHash, List<Signer> signers) {
        String ref = "tsig_" + UUID.randomUUID().toString().substring(0, 12); state.put(ref, "PENDING"); return ref;
    }
    @Override public String status(String reference) { return state.getOrDefault(reference, "PENDING"); }
    /** Lets a test (or a demo) pretend the signers finished. */
    public void simulate(String reference, String outcome) { if (state.containsKey(reference)) state.put(reference, outcome); }
}
