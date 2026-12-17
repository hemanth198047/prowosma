package com.prowosma.backend.crm.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Account health from facts the CRM actually holds: tickets, recent contact, and contract renewals. Every deduction is listed with its
 * reason, so a person can see why an account is amber or red. With no signals at all the answer is UNKNOWN, not a made-up green.
 */
public final class HealthScore {
    private HealthScore() {}

    public enum Band { GREEN, AMBER, RED, UNKNOWN }

    /** {@code daysSinceContact} is null when nothing has ever been logged. {@code contractState} is null when the company has no contract. */
    public record Inputs(int openTickets, int breachedTickets, int urgentOpenTickets, Integer daysSinceContact, String contractState, boolean renewalDealOpen, boolean hasAnyActivity) {}
    public record Reason(String text, int points) {}
    public record Result(Integer score, Band band, List<Reason> reasons) {}

    public static Result compute(Inputs in) {
        boolean anySignal = in.openTickets() > 0 || in.breachedTickets() > 0 || in.contractState() != null || in.hasAnyActivity();
        if (!anySignal) return new Result(null, Band.UNKNOWN, List.of(new Reason("No tickets, activity or contract yet, so there is nothing to judge.", 0)));
        int score = 100;
        List<Reason> why = new ArrayList<>();
        if (in.breachedTickets() > 0) { int p = Math.min(30, 15 * in.breachedTickets()); score -= p; why.add(new Reason(in.breachedTickets() + " ticket(s) missed their response or resolution target", -p)); }
        if (in.urgentOpenTickets() > 0) { score -= 10; why.add(new Reason(in.urgentOpenTickets() + " urgent ticket(s) still open", -10)); }
        if (in.openTickets() > 5) { score -= 10; why.add(new Reason(in.openTickets() + " tickets open at once", -10)); }
        if (in.daysSinceContact() == null) { score -= 15; why.add(new Reason("Nobody has logged contact with this account", -15)); }
        else if (in.daysSinceContact() > 60) { score -= 20; why.add(new Reason("No contact for " + in.daysSinceContact() + " days", -20)); }
        else if (in.daysSinceContact() > 30) { score -= 10; why.add(new Reason("No contact for " + in.daysSinceContact() + " days", -10)); }
        if ("EXPIRED".equals(in.contractState()) && !in.renewalDealOpen()) { score -= 30; why.add(new Reason("Contract has expired and no renewal is open", -30)); }
        else if ("RENEWAL_DUE".equals(in.contractState()) && !in.renewalDealOpen()) { score -= 15; why.add(new Reason("Contract is due for renewal and no renewal is open", -15)); }
        score = Math.max(0, Math.min(100, score));
        if (why.isEmpty()) why.add(new Reason("No problems found in tickets, contact or renewals", 0));
        return new Result(score, score >= 75 ? Band.GREEN : score >= 60 ? Band.AMBER : Band.RED, why);
    }
}
