package com.prowosma.backend.crm.core;

import java.util.*;

/** Picks the territory a lead or company falls in, and the next person in it. Pure. */
public final class TerritoryRules {
    private TerritoryRules() {}

    /** Empty country and industry lists mean "any". A territory with both empty is a catch-all and should have the lowest priority (largest number). */
    public record Territory(String id, String name, int priority, List<String> countries, List<String> industries, List<String> owners, int cursor) {}

    private static String n(String s) { return s == null ? "" : s.trim().toLowerCase(Locale.ROOT); }
    private static boolean has(List<String> l, String v) { if (l == null || l.isEmpty()) return true; String x = n(v); return !x.isEmpty() && l.stream().anyMatch(i -> n(i).equals(x)); }

    /** Lowest priority number wins; ties go to the earlier name so the answer never depends on database order. */
    public static Optional<Territory> match(List<Territory> all, String country, String industry) {
        return all.stream().filter(t -> !t.owners().isEmpty() && has(t.countries(), country) && has(t.industries(), industry))
                .min(Comparator.comparingInt(Territory::priority).thenComparing(t -> n(t.name())));
    }

    /** Round robin through the territory's owners, skipping nobody: cursor 0 → first owner. */
    public static String ownerAt(Territory t) { return t.owners().get(Math.floorMod(t.cursor(), t.owners().size())); }

    public static List<String> problems(String name, int priority, List<String> owners) {
        List<String> p = new ArrayList<>();
        if (name == null || name.isBlank()) p.add("Give the territory a name.");
        if (priority < 1 || priority > 999) p.add("Priority is a number from 1 to 999; 1 is checked first.");
        if (owners == null || owners.isEmpty()) p.add("Add at least one person who owns this territory.");
        return p;
    }
}
