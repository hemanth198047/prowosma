package com.prowosma.backend.uma.app;

import com.prowosma.backend.uma.model.UmaInsights;
import com.prowosma.backend.uma.model.UmaMeeting;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class UmaBriefingTest {
    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");

    private static UmaMeeting meeting(String id, String title, Instant at) {
        UmaMeeting m = new UmaMeeting();
        m.setId(id); m.setTitle(title); m.setMeetingAt(at);
        return m;
    }

    private static UmaInsights.ActionItem action(String title, String owner, LocalDate due) {
        UmaInsights.ActionItem a = new UmaInsights.ActionItem();
        a.setTitle(title); a.setOwnerSpoken(owner); a.setDueDate(due);
        return a;
    }

    private static Map<String, Object> row(UmaInsights.ActionItem a, String state, boolean overdue, String meetingId, String meetingTitle) {
        Map<String, Object> r = new java.util.LinkedHashMap<>();
        r.put("action", a); r.put("state", state); r.put("overdue", overdue); r.put("meetingId", meetingId); r.put("meetingTitle", meetingTitle);
        if (a.getDueDate() != null) r.put("taskDueDate", a.getDueDate().atStartOfDay());
        return r;
    }

    private static UmaBriefing.Input input(UmaMeeting next, boolean ctx, UmaMeeting last, UmaInsights ins, List<Map<String, Object>> actions,
                                           List<Map<String, Object>> blockers, List<Map<String, Object>> decisions) {
        return new UmaBriefing.Input(NOW, next, next == null ? List.of() : List.of(next), ctx, last, ins, actions, blockers, List.of(), decisions);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> points(Map<String, Object> b) { return (List<Map<String, Object>>) b.get("points"); }

    @Test
    void overdueWorkComesFirst_withWhoAndHowLate() {
        UmaMeeting next = meeting("n", "Weekly sync", NOW.plusSeconds(3600));
        UmaMeeting last = meeting("l", "Weekly sync", NOW.minusSeconds(7 * 86400L));
        List<Map<String, Object>> actions = new ArrayList<>();
        actions.add(row(action("Send the revised quote", "Priya", LocalDate.of(2026, 11, 26)), "IN_TASKS", true, "l", "Weekly sync"));
        actions.add(row(action("Book the venue", "Ravi", LocalDate.of(2026, 12, 4)), "IN_TASKS", false, "l", "Weekly sync"));
        Map<String, Object> b = UmaBriefing.build(input(next, true, last, new UmaInsights(), actions, List.of(), List.of()));
        assertThat(points(b).get(0)).containsEntry("kind", "OVERDUE").containsEntry("text", "Send the revised quote").containsEntry("meta", "Priya · 3 days late");
        assertThat(points(b).get(1)).containsEntry("kind", "ACTION").containsEntry("meta", "Ravi · due 2026-12-04");
        assertThat(b.get("headline")).isEqualTo("1 thing needs attention before Weekly sync");
        assertThat(b.get("reason")).isEqualTo("ATTENTION");
    }

    @Test
    void anActionNobodyOwnsSaysSo_andNoDeadlineSaysSo() {
        UmaMeeting next = meeting("n", "Sync", NOW.plusSeconds(60));
        Map<String, Object> b = UmaBriefing.build(input(next, true, meeting("l", "Sync", NOW.minusSeconds(86400)), null,
                List.of(row(action("Draft the plan", null, null), "IN_TASKS", false, "l", "Sync")), List.of(), List.of()));
        assertThat(points(b).get(0)).containsEntry("meta", "Nobody named · no deadline");
    }

    @Test
    void unconfirmedFollowUpsAreOnePoint_notOnePerItem() {
        UmaMeeting next = meeting("n", "Sync", NOW.plusSeconds(60));
        List<Map<String, Object>> actions = List.of(
                row(action("A", null, null), "NEEDS_REVIEW", false, "l", "Kickoff"),
                row(action("B", null, null), "NEEDS_REVIEW", false, "l", "Kickoff"));
        Map<String, Object> b = UmaBriefing.build(input(next, true, meeting("l", "Kickoff", NOW.minusSeconds(86400)), null, actions, List.of(), List.of()));
        assertThat(points(b)).hasSize(1);
        assertThat(points(b).get(0)).containsEntry("kind", "REVIEW");
        assertThat((String) points(b).get(0).get("text")).startsWith("2 follow-ups from Kickoff were never confirmed");
    }

    @Test
    void blockersAndOpenDecisionsCountAsNeedingAttention() {
        UmaMeeting next = meeting("n", "Sync", NOW.plusSeconds(60));
        Map<String, Object> b = UmaBriefing.build(input(next, true, meeting("l", "Sync", NOW.minusSeconds(86400)), null, List.of(),
                List.of(Map.of("title", "Vendor hasn't replied")), List.of(Map.of("title", "Pick the CMS"))));
        assertThat(points(b)).extracting(p -> p.get("kind")).containsExactly("BLOCKER", "DECISION");
        assertThat(b.get("headline")).isEqualTo("2 things need attention before Sync");
    }

    @Test
    void questionsFromLastTimeAreCarriedOver_withTheLastMeetingsSummary() {
        UmaInsights ins = new UmaInsights();
        ins.setSummary("We agreed to move the launch to March.");
        UmaInsights.Finding q = new UmaInsights.Finding(); q.setText("Who signs off the budget?");
        ins.getQuestions().add(q);
        UmaInsights.Decision d = new UmaInsights.Decision(); d.setText("Launch moves to March");
        ins.getDecisions().add(d);
        UmaMeeting last = meeting("l", "Planning", NOW.minusSeconds(86400));
        Map<String, Object> b = UmaBriefing.build(input(meeting("n", "Planning", NOW.plusSeconds(60)), true, last, ins, List.of(), List.of(), List.of()));
        assertThat(points(b).get(0)).containsEntry("kind", "QUESTION").containsEntry("text", "Who signs off the budget?");
        @SuppressWarnings("unchecked") Map<String, Object> lastRow = (Map<String, Object>) b.get("last");
        assertThat(lastRow.get("summary")).isEqualTo("We agreed to move the launch to March.");
        assertThat(lastRow.get("decisions")).isEqualTo(List.of("Launch moves to March"));
        assertThat(b.get("headline")).isEqualTo("Nothing urgent before Planning. A few follow-ups are in progress.");
    }

    @Test
    void whenNothingIsCarriedOver_itSaysYoureClear() {
        Map<String, Object> b = UmaBriefing.build(input(meeting("n", "Sync", NOW.plusSeconds(60)), true, meeting("l", "Sync", NOW.minusSeconds(86400)), new UmaInsights(), List.of(), List.of(), List.of()));
        assertThat(b.get("reason")).isEqualTo("CLEAR");
        assertThat(b.get("headline")).isEqualTo("You're clear for Sync. Nothing is carried over.");
        assertThat(points(b)).isEmpty();
    }

    @Test
    void aMeetingWithNoProjectOrSeriesHasNoHistory_andSaysWhy() {
        Map<String, Object> b = UmaBriefing.build(input(meeting("n", "One-off", NOW.plusSeconds(60)), false, null, null, List.of(), List.of(), List.of()));
        assertThat(b.get("reason")).isEqualTo("NO_CONTEXT");
    }

    @Test
    void theFirstMeetingOfAKindHasNothingToCarryOver() {
        Map<String, Object> b = UmaBriefing.build(input(meeting("n", "Kickoff", NOW.plusSeconds(60)), true, null, null, List.of(), List.of(), List.of()));
        assertThat(b.get("reason")).isEqualTo("FIRST_MEETING");
        assertThat((String) b.get("headline")).contains("first meeting");
    }

    @Test
    void withNoUpcomingMeeting_itStillShowsWhatIsWaiting() {
        Map<String, Object> b = UmaBriefing.build(input(null, true, null, null,
                List.of(row(action("Late thing", "Ana", LocalDate.of(2026, 11, 20)), "IN_TASKS", true, "l", "Old")), List.of(), List.of()));
        assertThat(b.get("reason")).isEqualTo("NO_UPCOMING");
        assertThat(b.get("headline")).isEqualTo("1 thing needs attention across your meetings");
        assertThat(b).doesNotContainKey("next");
    }

    @Test
    void capsTheListAndSaysHowManyMore() {
        List<Map<String, Object>> actions = new ArrayList<>();
        for (int i = 0; i < 12; i++) actions.add(row(action("Late " + i, "X", LocalDate.of(2026, 11, 1).plusDays(i)), "IN_TASKS", true, "l", "S"));
        Map<String, Object> b = UmaBriefing.build(input(meeting("n", "S", NOW.plusSeconds(60)), true, meeting("l", "S", NOW.minusSeconds(86400)), null, actions, List.of(), List.of()));
        assertThat(points(b)).hasSize(UmaBriefing.MAX_POINTS);
        assertThat(b.get("morePoints")).isEqualTo(4);
        assertThat(points(b).get(0)).containsEntry("text", "Late 0");   // most overdue first
    }
}
