package com.prowosma.backend.suggest;

import com.prowosma.backend.suggest.TaskSuggestion.Option;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Checks what the AI proposed for a new goal. The owner is only filled with a person the user named; the quarter must be one the form offers. */
public final class GoalSuggestion {
    private GoalSuggestion() {}

    public static final List<String> LEVELS = List.of("COMPANY", "TEAM", "INDIVIDUAL");
    public static final List<String> QUARTERS = List.of("Q1 2025", "Q2 2025", "Q3 2025", "Q4 2025", "Q1 2026", "Q2 2026", "Q3 2026", "Q4 2026");
    static final int MAX_DESCRIPTION = 600, MAX_TITLE = 160;

    public static Map<String, Object> validate(Map<String, Object> raw, String input, List<Option> parents, List<Option> members, LocalDate today) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (raw == null) return out;
        String said = TaskSuggestion.norm(input);

        String title = TaskSuggestion.text(raw.get("title"));
        if (!title.isBlank() && title.length() <= MAX_TITLE) out.put("title", title);
        String description = TaskSuggestion.text(raw.get("description"));
        if (!description.isBlank()) out.put("description", description.length() > MAX_DESCRIPTION ? description.substring(0, MAX_DESCRIPTION).trim() : description);

        String level = TaskSuggestion.text(raw.get("level")).toUpperCase(Locale.ROOT);
        if (LEVELS.contains(level)) out.put("level", level);
        String quarter = TaskSuggestion.text(raw.get("quarter")).toUpperCase(Locale.ROOT);
        if (QUARTERS.contains(quarter)) out.put("quarter", quarter);

        String owner = TaskSuggestion.text(raw.get("owner"));
        if (!owner.isBlank()) members.stream().filter((m) -> m.name().equalsIgnoreCase(owner)).findFirst().filter((m) -> TaskSuggestion.named(said, m.name()))
                .ifPresent((m) -> out.put("owner", m.name()));

        String parent = TaskSuggestion.text(raw.get("parentGoalId"));
        if (!parent.isBlank() && parents.stream().anyMatch((o) -> o.id().equals(parent))) out.put("parentGoalId", parent);

        String due = TaskSuggestion.text(raw.get("targetDate"));
        if (!due.isBlank() && !"null".equalsIgnoreCase(due)) {
            try {
                LocalDate d = LocalDate.parse(due.length() > 10 ? due.substring(0, 10) : due);
                if (!d.isBefore(today)) out.put("targetDate", d.toString());
            } catch (DateTimeParseException ignored) { /* not a date */ }
        }
        return out;
    }
}
