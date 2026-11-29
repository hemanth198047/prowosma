package com.prowosma.backend.suggest;

import com.prowosma.backend.suggest.TaskSuggestion.Option;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Checks what the AI proposed for a new project, the same way {@link TaskSuggestion} does for a task: only values that exist or can be verified survive. */
public final class ProjectSuggestion {
    private ProjectSuggestion() {}

    public static final List<String> TYPES = List.of("SCRUM", "KANBAN", "WATERFALL");
    static final int MAX_DESCRIPTION = 800, MAX_NAME = 120;

    /** {@code members} carry the email as id: the form stores the team as emails. A person joins the team only if the user named them. */
    public static Map<String, Object> validate(Map<String, Object> raw, String input, List<Option> categories, List<Option> parents, List<Option> goals,
                                               List<Option> members, LocalDate today) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (raw == null) return out;
        String said = TaskSuggestion.norm(input);

        String name = TaskSuggestion.text(raw.get("name"));
        if (!name.isBlank() && name.length() <= MAX_NAME) out.put("name", name);
        String description = TaskSuggestion.text(raw.get("description"));
        if (!description.isBlank()) out.put("description", description.length() > MAX_DESCRIPTION ? description.substring(0, MAX_DESCRIPTION).trim() : description);

        pick(out, "categoryId", raw.get("categoryId"), categories);
        pick(out, "parentProjectId", raw.get("parentProjectId"), parents);
        pick(out, "linkedGoalId", raw.get("linkedGoalId"), goals);

        List<String> team = new ArrayList<>();
        if (raw.get("team") instanceof Collection<?> c) {
            for (Object o : c) {
                String id = o == null ? "" : String.valueOf(o).trim().toLowerCase(Locale.ROOT);
                members.stream().filter((m) -> m.id().equalsIgnoreCase(id)).findFirst().filter((m) -> TaskSuggestion.named(said, m.name()))
                        .ifPresent((m) -> { String e = m.id().toLowerCase(Locale.ROOT); if (!team.contains(e)) team.add(e); });
            }
        }
        if (!team.isEmpty()) out.put("team", team);

        String due = TaskSuggestion.text(raw.get("dueDate"));
        if (!due.isBlank() && !"null".equalsIgnoreCase(due)) {
            try {
                LocalDate d = LocalDate.parse(due.length() > 10 ? due.substring(0, 10) : due);
                if (!d.isBefore(today)) out.put("dueDate", d.toString());
            } catch (DateTimeParseException ignored) { /* not a date */ }
        }
        String type = TaskSuggestion.text(raw.get("projectType")).toUpperCase(Locale.ROOT);
        if (TYPES.contains(type)) out.put("projectType", type);
        return out;
    }

    private static void pick(Map<String, Object> out, String key, Object v, List<Option> allowed) {
        String id = TaskSuggestion.text(v);
        if (!id.isBlank() && allowed.stream().anyMatch((o) -> o.id().equals(id))) out.put(key, id);
    }
}
