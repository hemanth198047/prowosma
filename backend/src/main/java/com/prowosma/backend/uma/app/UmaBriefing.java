package com.prowosma.backend.uma.app;

import com.prowosma.backend.uma.model.UmaInsights;
import com.prowosma.backend.uma.model.UmaMeeting;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The ready-made brief for the next meeting: what was said last time, what is still open, and a short list of what to raise, most urgent first.
 * Built only from records that exist (the previous meetings' findings, their tasks, the RAID log and the decision log). Nothing is guessed:
 * when there is no history, it says so and says why.
 */
final class UmaBriefing {
    static final int MAX_POINTS = 8;

    /** Everything the brief is built from. Rows are the shapes {@code UmaFollowThrough} already produces. */
    record Input(Instant now, UmaMeeting next, List<UmaMeeting> upcoming, boolean hasContext,
                 UmaMeeting last, UmaInsights lastInsights,
                 List<Map<String, Object>> actions, List<Map<String, Object>> blockers,
                 List<Map<String, Object>> risks, List<Map<String, Object>> decisions) {}

    private UmaBriefing() {}

    static Map<String, Object> build(Input in) {
        Map<String, Object> out = new LinkedHashMap<>();
        UmaMeeting next = in.next();
        if (next != null) out.put("next", meetingRow(next, in.now()));
        out.put("upcoming", in.upcoming().stream().filter(m -> next == null || !m.getId().equals(next.getId())).limit(8).map(m -> meetingRow(m, in.now())).toList());
        if (in.last() != null) out.put("last", lastRow(in.last(), in.lastInsights()));

        List<Map<String, Object>> overdue = new ArrayList<>(), progressing = new ArrayList<>(), review = new ArrayList<>();
        for (Map<String, Object> r : in.actions()) {
            if ("NEEDS_REVIEW".equals(r.get("state"))) review.add(r);
            else if (Boolean.TRUE.equals(r.get("overdue"))) overdue.add(r);
            else progressing.add(r);
        }
        overdue.sort(Comparator.comparing(UmaBriefing::due, Comparator.nullsLast(Comparator.naturalOrder())));
        progressing.sort(Comparator.comparing(UmaBriefing::due, Comparator.nullsLast(Comparator.naturalOrder())));

        List<Map<String, Object>> points = new ArrayList<>();
        for (Map<String, Object> r : overdue) points.add(point("OVERDUE", title(r), actionMeta(r, in.now()), (String) r.get("meetingId")));
        for (Map<String, Object> b : in.blockers()) points.add(point("BLOCKER", str(b.get("title")), null, null));
        if (!review.isEmpty()) {
            String from = review.stream().map(r -> str(r.get("meetingTitle"))).distinct().limit(2).reduce((a, b) -> a + " and " + b).orElse("a past meeting");
            points.add(point("REVIEW", review.size() + (review.size() == 1 ? " follow-up" : " follow-ups") + " from " + from + " " + (review.size() == 1 ? "was" : "were")
                    + " never confirmed as tasks", "Decide whether they are real", (String) review.get(0).get("meetingId")));
        }
        for (Map<String, Object> d : in.decisions()) points.add(point("DECISION", str(d.get("title")), "Still waiting for a decision", null));
        for (Map<String, Object> r : progressing.stream().limit(3).toList()) points.add(point("ACTION", title(r), actionMeta(r, in.now()), (String) r.get("meetingId")));
        if (in.lastInsights() != null) {
            List<UmaInsights.Finding> asked = new ArrayList<>();
            if (in.lastInsights().getQuestions() != null) asked.addAll(in.lastInsights().getQuestions());
            if (in.lastInsights().getFollowUps() != null) asked.addAll(in.lastInsights().getFollowUps());
            for (UmaInsights.Finding f : asked.stream().limit(3).toList())
                points.add(point("QUESTION", str(f.getText()), "Raised in the last meeting", in.last().getId()));
        }
        for (Map<String, Object> r : in.risks().stream().limit(2).toList()) points.add(point("RISK", str(r.get("title")), null, null));

        int attention = overdue.size() + in.blockers().size() + (review.isEmpty() ? 0 : 1) + in.decisions().size();
        out.put("points", points.stream().limit(MAX_POINTS).toList());
        out.put("morePoints", Math.max(0, points.size() - MAX_POINTS));
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("overdue", overdue.size()); counts.put("inProgress", progressing.size()); counts.put("needsReview", review.size());
        counts.put("blockers", in.blockers().size()); counts.put("risks", in.risks().size()); counts.put("decisions", in.decisions().size());
        counts.put("attention", attention);
        out.put("counts", counts);

        String name = next == null ? null : next.getTitle();
        String reason;
        String headline;
        if (next == null) {
            reason = "NO_UPCOMING";
            headline = attention > 0 ? attention + (attention == 1 ? " thing needs" : " things need") + " attention across your meetings"
                    : "No meeting coming up, and nothing is waiting on you";
        } else if (!in.hasContext()) {
            reason = "NO_CONTEXT";
            headline = "No history to show for " + name;
        } else if (in.last() == null && points.isEmpty()) {
            reason = "FIRST_MEETING";
            headline = "This looks like the first meeting of its kind. Nothing is carried over.";
        } else if (attention > 0) {
            reason = "ATTENTION";
            headline = attention + (attention == 1 ? " thing needs" : " things need") + " attention before " + name;
        } else if (!points.isEmpty()) {
            reason = "IN_PROGRESS";
            headline = "Nothing urgent before " + name + ". A few follow-ups are in progress.";
        } else {
            reason = "CLEAR";
            headline = "You're clear for " + name + ". Nothing is carried over.";
        }
        out.put("reason", reason);
        out.put("headline", headline);
        return out;
    }

    private static Map<String, Object> point(String kind, String text, String meta, String meetingId) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("kind", kind); p.put("text", text); p.put("meta", meta); p.put("meetingId", meetingId);
        return p;
    }

    private static Map<String, Object> meetingRow(UmaMeeting m, Instant now) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", m.getId()); r.put("title", m.getTitle()); r.put("meetingAt", m.getMeetingAt()); r.put("projectId", m.getProjectId());
        r.put("seriesId", m.getSeriesId());
        r.put("attendees", m.getAttendees() == null ? List.of() : m.getAttendees());
        r.put("repeats", com.prowosma.backend.uma.core.UmaRecurrence.label(m.getSeriesFrequency()));
        if (m.getMeetingAt() != null) r.put("minutesAway", Duration.between(now, m.getMeetingAt()).toMinutes());
        return r;
    }

    private static Map<String, Object> lastRow(UmaMeeting m, UmaInsights ins) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", m.getId()); r.put("title", m.getTitle()); r.put("meetingAt", m.getMeetingAt() != null ? m.getMeetingAt() : m.getCreatedAt());
        if (ins != null) {
            r.put("summary", shorten(ins.getSummary(), 320));
            r.put("decisions", ins.getDecisions() == null ? List.of() : ins.getDecisions().stream().map(UmaInsights.Decision::getText).limit(4).toList());
        }
        return r;
    }

    private static String title(Map<String, Object> row) {
        return row.get("action") instanceof UmaInsights.ActionItem a ? str(a.getTitle()) : "";
    }

    private static LocalDate due(Map<String, Object> row) {
        if (row.get("taskDueDate") instanceof LocalDateTime t) return t.toLocalDate();
        return row.get("action") instanceof UmaInsights.ActionItem a ? a.getDueDate() : null;
    }

    private static String actionMeta(Map<String, Object> row, Instant now) {
        UmaInsights.ActionItem a = row.get("action") instanceof UmaInsights.ActionItem x ? x : null;
        String who = a != null && a.getOwnerSpoken() != null && !a.getOwnerSpoken().isBlank() ? a.getOwnerSpoken() : "Nobody named";
        LocalDate d = due(row);
        String when;
        if (d == null) when = "no deadline";
        else {
            long late = java.time.temporal.ChronoUnit.DAYS.between(d, now.atZone(ZoneOffset.UTC).toLocalDate());
            when = late > 0 ? late + (late == 1 ? " day late" : " days late") : late == 0 ? "due today" : "due " + d;
        }
        return who + " · " + when;
    }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o); }

    private static String shorten(String s, int max) {
        if (s == null) return "";
        String t = s.strip();
        if (t.length() <= max) return t;
        int cut = t.lastIndexOf(' ', max);
        return t.substring(0, cut > 40 ? cut : max) + "…";
    }
}
