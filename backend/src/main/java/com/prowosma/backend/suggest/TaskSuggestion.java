package com.prowosma.backend.suggest;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Turns what the AI said about a new task into values the form may safely offer. The AI proposes; this keeps only what can be checked:
 * a project or person must exist in the lists we gave it, a person must also be named in what the user wrote, a date must be a real
 * date that is not in the past, and every other value must be one the form knows. Anything else is dropped, so a wrong guess shows up
 * as an empty field and never as a made-up one.
 */
public final class TaskSuggestion {
    private TaskSuggestion() {}

    public record Option(String id, String name) {}

    public static final List<String> PRIORITIES = List.of("LOW", "MEDIUM", "HIGH");
    public static final List<String> TYPES = List.of("TASK", "BUG", "STORY", "FEATURE", "IMPROVEMENT");
    public static final List<String> SEVERITIES = List.of("LOW", "MEDIUM", "HIGH", "CRITICAL");
    static final int MAX_TAGS = 5, MAX_TAG = 24, MAX_DESCRIPTION = 800, MAX_TITLE = 160;

    /** Fields (in form terms) that were kept, with their values. Only non-empty, checked values are present. */
    public static Map<String, Object> validate(Map<String, Object> raw, String input, List<Option> projects, List<Option> members, LocalDate today) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (raw == null) return out;
        String said = norm(input);

        String title = text(raw.get("title"));
        if (!title.isBlank() && title.length() <= MAX_TITLE) out.put("title", title);

        String description = text(raw.get("description"));
        if (!description.isBlank()) out.put("description", description.length() > MAX_DESCRIPTION ? description.substring(0, MAX_DESCRIPTION).trim() : description);

        String projectId = text(raw.get("projectId"));
        if (!projectId.isBlank() && projects.stream().anyMatch((p) -> p.id().equals(projectId))) out.put("projectId", projectId);

        // A person is only assigned if the user wrote their name (or first name): the AI must not pick who does the work.
        List<String> assignees = new ArrayList<>();
        if (raw.get("assigneeIds") instanceof Collection<?> c) {
            for (Object o : c) {
                String id = o == null ? "" : String.valueOf(o);
                members.stream().filter((m) -> m.id().equals(id)).findFirst()
                        .filter((m) -> named(said, m.name())).ifPresent((m) -> { if (!assignees.contains(m.id())) assignees.add(m.id()); });
            }
        }
        if (!assignees.isEmpty()) out.put("assigneeIds", assignees);

        String priority = text(raw.get("priority")).toUpperCase(Locale.ROOT);
        if (PRIORITIES.contains(priority)) out.put("priority", priority);

        String type = text(raw.get("type")).toUpperCase(Locale.ROOT);
        if (TYPES.contains(type) && !"TASK".equals(type)) out.put("type", type);

        String severity = text(raw.get("severity")).toUpperCase(Locale.ROOT);
        if (SEVERITIES.contains(severity) && out.get("type") != null && "BUG".equals(out.get("type"))) out.put("severity", severity);

        String due = text(raw.get("dueDate"));
        if (!due.isBlank() && !"null".equalsIgnoreCase(due)) {
            try {
                LocalDate d = LocalDate.parse(due.length() > 10 ? due.substring(0, 10) : due);
                if (!d.isBefore(today)) out.put("dueDate", d.toString());
            } catch (DateTimeParseException ignored) { /* not a date: left empty */ }
        }

        List<String> tags = new ArrayList<>();
        if (raw.get("tags") instanceof Collection<?> c) {
            for (Object o : c) {
                String t = text(o).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 _-]", "").trim();
                if (!t.isEmpty() && t.length() <= MAX_TAG && !tags.contains(t) && tags.size() < MAX_TAGS) tags.add(t);
            }
        }
        if (!tags.isEmpty()) out.put("tags", tags);
        return out;
    }

    /** Is this person named in what the user wrote? Matches the full name, or a first name of at least three letters, as whole words. */
    static boolean named(String said, String name) {
        String n = norm(name);
        if (n.isBlank() || said.isBlank()) return false;
        String padded = " " + said + " ";
        if (padded.contains(" " + n + " ")) return true;
        String first = n.split(" ")[0];
        return first.length() >= 3 && padded.contains(" " + first + " ");
    }

    static String norm(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}@. ]+", " ").replaceAll("\\.(?=\\s|$)", " ").replaceAll("\\s+", " ").trim(); }

    private static String text(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
}
