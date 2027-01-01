package com.prowosma.backend.aiaction;

import java.util.*;

/**
 * Everything an AI assistant may propose, written in code so that a policy screen can only tune it, never invent a way to act.
 * A type that isn't here is blocked. Prohibited types stay blocked whatever anyone approves or configures.
 */
public final class AiActionCatalog {
    private AiActionCatalog() {}

    public record Type(String key, String title, int defaultLevel, boolean readOnly, boolean reversible, String object, List<String> fields) {}

    public static final Map<String, Type> TYPES = new LinkedHashMap<>();
    static {
        add(new Type("crm.draft.text", "Draft a text for a person to review", 1, true, true, null, List.of()));
        add(new Type("crm.deal.read_summary", "Summarise a deal", 1, true, true, "DEAL", List.of()));
        add(new Type("crm.lead.update_fields", "Change details on a lead", 2, false, true, "LEAD", List.of("notes", "jobTitle", "industry")));
        add(new Type("crm.deal.update_fields", "Change details on a deal", 2, false, true, "DEAL", List.of("amount", "expectedCloseDate", "nextStep", "description")));
        add(new Type("crm.lead.send_email", "Send an approved e-mail template to a lead", 4, false, false, "LEAD", List.of()));
        add(new Type("crm.deal.bulk_update", "Change the same detail on several deals", 3, false, true, "DEAL", List.of("expectedCloseDate", "nextStep")));
    }
    private static void add(Type t) { TYPES.put(t.key(), t); }

    /** Never executable, whoever approves and however the policy is set. */
    public static final Set<String> PROHIBITED = Set.of("crm.record.delete", "approval.decide", "ai.policy.update", "user.grant_role", "export.sensitive", "payment.release", "crm.contract.sign");

    public static boolean prohibited(String key) { return key != null && (PROHIBITED.contains(key) || key.startsWith("approval.") || key.startsWith("ai.policy") || key.startsWith("user.") || key.startsWith("payment.")); }
}
