package com.prowosma.backend.crm.core;

import java.time.LocalDate;
import java.util.*;

/** Checks custom field definitions and the values records carry for them. Pure. */
public final class CustomFieldRules {
    private CustomFieldRules() {}

    public static final Set<String> TYPES = Set.of("TEXT", "NUMBER", "DATE", "BOOLEAN", "SELECT");
    public static final int MAX_FIELDS = 30;

    public record Def(String key, String label, String type, boolean required, List<String> options) {}

    public static List<String> validateDefs(List<Def> defs) {
        List<String> p = new ArrayList<>();
        if (defs.size() > MAX_FIELDS) p.add("An object can have at most " + MAX_FIELDS + " custom fields.");
        Set<String> seen = new HashSet<>();
        for (Def d : defs) {
            if (d.key() == null || !d.key().matches("[a-z][a-z0-9_]{0,29}")) p.add("\"" + d.key() + "\" isn't a valid field key (lower-case letters, digits and underscores, starting with a letter).");
            else if (!seen.add(d.key())) p.add("The key \"" + d.key() + "\" is used twice.");
            if (d.label() == null || d.label().isBlank()) p.add("Give field \"" + d.key() + "\" a label.");
            if (d.type() == null || !TYPES.contains(d.type())) p.add("Field \"" + d.key() + "\" needs a type: TEXT, NUMBER, DATE, BOOLEAN or SELECT.");
            else if ("SELECT".equals(d.type()) && (d.options() == null || d.options().stream().filter(o -> o != null && !o.isBlank()).count() < 2)) p.add("Field \"" + d.key() + "\" needs at least two options.");
        }
        return p;
    }

    /** Problems with a record's custom values: unknown keys, wrong types, values outside a SELECT's options, missing required fields. */
    public static List<String> validateValues(List<Def> defs, Map<String, Object> values) {
        List<String> p = new ArrayList<>();
        Map<String, Def> byKey = new HashMap<>();
        defs.forEach(d -> byKey.put(d.key(), d));
        Map<String, Object> v = values == null ? Map.of() : values;
        for (var e : v.entrySet()) {
            Def d = byKey.get(e.getKey());
            if (d == null) { p.add("\"" + e.getKey() + "\" isn't a custom field in this workspace."); continue; }
            Object val = e.getValue();
            if (val == null || (val instanceof String s && s.isBlank())) continue;
            switch (d.type()) {
                case "NUMBER" -> { if (!(val instanceof Number) && !numeric(val)) p.add(d.label() + " must be a number."); }
                case "BOOLEAN" -> { if (!(val instanceof Boolean)) p.add(d.label() + " must be yes or no."); }
                case "DATE" -> { try { LocalDate.parse(String.valueOf(val)); } catch (Exception ex) { p.add(d.label() + " must be a date (YYYY-MM-DD)."); } }
                case "SELECT" -> { if (d.options() == null || !d.options().contains(String.valueOf(val))) p.add(d.label() + " must be one of: " + String.join(", ", d.options() == null ? List.of() : d.options()) + "."); }
                default -> { if (String.valueOf(val).length() > 2000) p.add(d.label() + " is too long (2,000 characters at most)."); }
            }
        }
        for (Def d : defs) if (d.required()) {
            Object val = v.get(d.key());
            if (val == null || (val instanceof String s && s.isBlank())) p.add(d.label() + " is required.");
        }
        return p;
    }

    private static boolean numeric(Object o) { try { Double.parseDouble(String.valueOf(o)); return true; } catch (NumberFormatException e) { return false; } }
}
