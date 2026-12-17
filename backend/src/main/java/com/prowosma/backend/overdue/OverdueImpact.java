package com.prowosma.backend.overdue;

import com.prowosma.backend.model.Task;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What is at stake when a task is late, worked out only from what Prowosma has recorded: what is waiting on it, the project's own deadline,
 * its priority, a service deadline, the goal it counts toward, and the meeting it was agreed in. Every fact is a plain statement that can be
 * checked against the task. When nothing is recorded beyond lateness, it says so; it never invents a consequence.
 *
 * <p>The score only orders the list, so the most consequential late work comes first. It is not shown as a number.
 */
public final class OverdueImpact {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    public record Fact(String kind, String text) {}
    public record Blocked(String id, String title, LocalDateTime dueDate) {}
    public record ProjectInfo(String id, String name, LocalDateTime dueDate, int total, int done, boolean finished) {
        int percent() { return total == 0 ? 0 : (int) Math.round(100.0 * done / total); }
    }
    public record MeetingInfo(String id, String title, Instant at) {}
    public record Item(String taskId, String title, String projectId, String projectName, List<String> assigneeIds, long daysLate,
                       String dueDate, int score, String level, List<Fact> facts, MeetingInfo raiseIn) {}

    private OverdueImpact() {}

    public static Item assess(Task t, LocalDate today, ProjectInfo project, List<Blocked> waiting, String goalTitle, MeetingInfo raiseIn) {
        LocalDate due = t.getDueDate().toLocalDate();
        long late = java.time.temporal.ChronoUnit.DAYS.between(due, today);
        List<Fact> facts = new ArrayList<>();
        int score = (int) Math.min(late, 30) / 5;

        facts.add(new Fact("LATE", "Due " + DAY.format(due) + ", " + late + (late == 1 ? " day" : " days") + " ago"));

        if (waiting != null && !waiting.isEmpty()) {
            List<String> names = waiting.stream().map(Blocked::title).limit(3).toList();
            String list = names.size() == 1 ? names.get(0) : String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
            String more = waiting.size() > 3 ? " and " + (waiting.size() - 3) + " more" : "";
            LocalDate earliest = waiting.stream().map(Blocked::dueDate).filter(d -> d != null).map(LocalDateTime::toLocalDate).min(Comparator.naturalOrder()).orElse(null);
            facts.add(new Fact("BLOCKS", "Work is waiting on it: " + (more.isEmpty() ? list : String.join(", ", names) + more)
                    + (earliest == null ? "" : " (the earliest is due " + DAY.format(earliest) + ")")));
            score += 4 + Math.min(waiting.size(), 3);
        }

        if (project != null && !project.finished() && project.dueDate() != null) {
            long left = java.time.temporal.ChronoUnit.DAYS.between(today, project.dueDate().toLocalDate());
            if (left < 0) {
                facts.add(new Fact("PROJECT", "Its project, " + project.name() + ", was due " + (-left) + (left == -1 ? " day" : " days") + " ago and is " + project.percent() + "% done"));
                score += 4;
            } else if (left <= 14) {
                facts.add(new Fact("PROJECT", "Its project, " + project.name() + ", is due " + (left == 0 ? "today" : "in " + left + (left == 1 ? " day" : " days")) + " and is " + project.percent() + "% done"));
                score += left <= 7 ? 3 : 1;
            }
        }

        if ("HIGH".equalsIgnoreCase(t.getPriority())) { facts.add(new Fact("PRIORITY", "It is marked high priority")); score += 2; }
        String sev = t.getSeverity() == null ? "NONE" : t.getSeverity().toUpperCase(Locale.ROOT);
        if (sev.equals("CRITICAL") || sev.equals("HIGH")) { facts.add(new Fact("SEVERITY", "Its severity is " + sev.toLowerCase(Locale.ROOT))); score += sev.equals("CRITICAL") ? 3 : 2; }

        String sla = t.getSlaStatus() == null ? "NONE" : t.getSlaStatus().toUpperCase(Locale.ROOT);
        if (t.getSlaDeadline() != null && (sla.equals("BREACHED") || sla.equals("AT_RISK"))) {
            facts.add(new Fact("SLA", "Its service deadline (" + DAY.format(t.getSlaDeadline().toLocalDate()) + ") " + (sla.equals("BREACHED") ? "has passed" : "is at risk")));
            score += sla.equals("BREACHED") ? 3 : 2;
        }
        if (goalTitle != null && !goalTitle.isBlank()) { facts.add(new Fact("GOAL", "It counts toward the goal “" + goalTitle + "”")); score += 1; }
        if (t.getSourceMeetingTitle() != null && !t.getSourceMeetingTitle().isBlank())
            facts.add(new Fact("MEETING", "It was agreed in “" + t.getSourceMeetingTitle() + "”"));
        int watchers = t.getWatcherIds() == null ? 0 : t.getWatcherIds().size();
        if (watchers > 0) { facts.add(new Fact("WATCHERS", watchers + (watchers == 1 ? " person is" : " people are") + " following it")); score += 1; }

        String level = score >= 9 ? "HIGH" : score >= 5 ? "MEDIUM" : "LOW";
        return new Item(t.getId(), t.getTitle(), t.getProjectId(), project == null ? null : project.name(),
                t.getAssigneeIds() == null ? List.of() : t.getAssigneeIds(), late, due.toString(), score, level, facts, raiseIn);
    }

    /** Most consequential first; among equals, the longest overdue. */
    public static List<Item> rank(List<Item> items) {
        return items.stream().sorted(Comparator.comparingInt(Item::score).reversed().thenComparing(Comparator.comparingLong(Item::daysLate).reversed())
                .thenComparing(Item::title, Comparator.nullsLast(Comparator.naturalOrder()))).toList();
    }

    /** True when there is something recorded beyond "it is late". */
    public static boolean hasImpact(Item i) { return i.facts().stream().anyMatch(f -> !"LATE".equals(f.kind())); }

    /** What the AI may be told: every fact except lateness, which the screen already shows. */
    public static List<String> explainable(Item i) { return i.facts().stream().filter(f -> !"LATE".equals(f.kind())).map(Fact::text).toList(); }

    private static final Pattern NUMBER = Pattern.compile("\\d+");

    /**
     * Keeps an AI sentence only if it adds no number that isn't in the facts it was given, and stays short. A sentence that states a figure
     * nobody recorded is dropped, and the facts are shown on their own.
     */
    public static String acceptable(String text, List<String> facts) {
        if (text == null) return null;
        String t = text.strip();
        if (t.isEmpty() || t.length() > 320) return null;
        String all = String.join(" ", facts);
        Matcher m = NUMBER.matcher(t);
        while (m.find()) {
            Matcher f = NUMBER.matcher(all);
            boolean found = false;
            while (f.find()) if (f.group().equals(m.group())) { found = true; break; }
            if (!found) return null;
        }
        return t;
    }
}
