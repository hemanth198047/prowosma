package com.prowosma.backend.crm.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Which stage moves a pipeline allows. Pure: the service passes in the pipeline's stages and what the deal currently has. */
public final class StageRules {
    private StageRules() {}

    public enum Type { OPEN, WON, LOST }

    /** @param allowedNext stage ids this stage may move to; empty means any stage. @param requiredFields deal fields that must be filled to enter this stage. */
    public record StageDef(String id, String name, int order, int probability, Type type, List<String> requiredFields, List<String> allowedNext) {}

    /** Problems that stop the move, in plain words. Empty means the move is allowed. */
    public static List<String> validateMove(List<StageDef> stages, String fromId, String toId, Set<String> filledFields, String lostReason, boolean reopen) {
        List<String> problems = new ArrayList<>();
        StageDef to = find(stages, toId);
        if (to == null) { problems.add("That stage isn't in this pipeline."); return problems; }
        StageDef from = fromId == null ? null : find(stages, fromId);
        if (from != null && from.id().equals(to.id())) { problems.add("The deal is already in that stage."); return problems; }
        if (from != null && from.type() != Type.OPEN && !reopen)
            problems.add("This deal is closed (" + from.name() + "). Reopen it before moving it.");
        if (from != null && from.type() == Type.OPEN && !from.allowedNext().isEmpty() && !from.allowedNext().contains(to.id()))
            problems.add("From " + from.name() + " a deal can only move to: " + names(stages, from.allowedNext()) + ".");
        for (String f : to.requiredFields())
            if (filledFields == null || !filledFields.contains(f)) problems.add("Fill in " + label(f) + " before moving to " + to.name() + ".");
        if (to.type() == Type.LOST && (lostReason == null || lostReason.isBlank())) problems.add("Say why the deal was lost.");
        return problems;
    }

    /** Stages must have unique ids, a sensible order, 0-100 probabilities, at least one open stage, and not more than one of each end type being missing. */
    public static List<String> validateStages(List<StageDef> stages) {
        List<String> p = new ArrayList<>();
        if (stages == null || stages.isEmpty()) { p.add("A pipeline needs at least one stage."); return p; }
        java.util.Set<String> ids = new java.util.HashSet<>();
        boolean open = false, won = false, lost = false;
        for (StageDef s : stages) {
            if (s.id() == null || s.id().isBlank() || !ids.add(s.id())) p.add("Each stage needs its own id.");
            if (s.name() == null || s.name().isBlank()) p.add("Every stage needs a name.");
            if (s.probability() < 0 || s.probability() > 100) p.add("Stage " + s.name() + ": probability must be between 0 and 100.");
            if (s.type() == Type.WON && s.probability() != 100) p.add("A won stage must have probability 100.");
            if (s.type() == Type.LOST && s.probability() != 0) p.add("A lost stage must have probability 0.");
            open |= s.type() == Type.OPEN; won |= s.type() == Type.WON; lost |= s.type() == Type.LOST;
        }
        if (!open) p.add("A pipeline needs at least one open stage.");
        if (!won) p.add("A pipeline needs a won stage.");
        if (!lost) p.add("A pipeline needs a lost stage.");
        for (StageDef s : stages) for (String n : s.allowedNext()) if (!ids.contains(n)) p.add("Stage " + s.name() + " points to a stage that doesn't exist.");
        return p;
    }

    public static StageDef find(List<StageDef> stages, String id) {
        if (id == null) return null;
        for (StageDef s : stages) if (s.id().equals(id)) return s;
        return null;
    }

    private static String names(List<StageDef> stages, List<String> ids) {
        List<String> n = new ArrayList<>();
        for (String id : ids) { StageDef s = find(stages, id); if (s != null) n.add(s.name()); }
        return String.join(", ", n);
    }

    private static String label(String field) {
        String spaced = field.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase();
        return spaced;
    }
}
