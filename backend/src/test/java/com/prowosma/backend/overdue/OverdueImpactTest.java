package com.prowosma.backend.overdue;

import com.prowosma.backend.model.Task;
import com.prowosma.backend.overdue.OverdueImpact.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OverdueImpactTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);

    private static Task task(String id, String title, LocalDate due) {
        Task t = new Task();
        t.setId(id); t.setTitle(title); t.setDueDate(due.atTime(10, 0));
        return t;
    }

    private static List<String> kinds(Item i) { return i.facts().stream().map(Fact::kind).toList(); }

    @Test
    void aTaskWithNothingRecordedBeyondLatenessSaysSo_andIsLowImpact() {
        Item i = OverdueImpact.assess(task("a", "Tidy the wiki", TODAY.minusDays(2)), TODAY, null, List.of(), null, null);
        assertThat(kinds(i)).containsExactly("LATE");
        assertThat(i.facts().get(0).text()).isEqualTo("Due 27 Nov, 2 days ago");
        assertThat(i.level()).isEqualTo("LOW");
        assertThat(OverdueImpact.hasImpact(i)).isFalse();
        assertThat(OverdueImpact.explainable(i)).isEmpty();
    }

    @Test
    void workWaitingOnItIsStated_withWhatAndWhen() {
        List<Blocked> waiting = List.of(new Blocked("b", "Edit the video", TODAY.plusDays(3).atStartOfDay()), new Blocked("c", "Publish", null));
        Item i = OverdueImpact.assess(task("a", "Shoot footage", TODAY.minusDays(1)), TODAY, null, waiting, null, null);
        assertThat(i.facts().get(1).text()).isEqualTo("Work is waiting on it: Edit the video and Publish (the earliest is due 2 Dec)");
        assertThat(i.level()).isEqualTo("MEDIUM");
    }

    @Test
    void moreThanThreeWaitingIsSummarised() {
        List<Blocked> waiting = List.of(new Blocked("1", "A", null), new Blocked("2", "B", null), new Blocked("3", "C", null), new Blocked("4", "D", null), new Blocked("5", "E", null));
        Item i = OverdueImpact.assess(task("a", "T", TODAY.minusDays(1)), TODAY, null, waiting, null, null);
        assertThat(i.facts().get(1).text()).isEqualTo("Work is waiting on it: A, B, C and 2 more");
    }

    @Test
    void theProjectsOwnDeadlineMatters_pastOrSoon_butNotWhenFarOffOrFinished() {
        Task t = task("a", "T", TODAY.minusDays(1));
        ProjectInfo soon = new ProjectInfo("p", "Website", TODAY.plusDays(5).atStartOfDay(), 10, 4, false);
        assertThat(OverdueImpact.assess(t, TODAY, soon, List.of(), null, null).facts().get(1).text()).isEqualTo("Its project, Website, is due in 5 days and is 40% done");
        ProjectInfo past = new ProjectInfo("p", "Website", TODAY.minusDays(3).atStartOfDay(), 10, 8, false);
        assertThat(OverdueImpact.assess(t, TODAY, past, List.of(), null, null).facts().get(1).text()).isEqualTo("Its project, Website, was due 3 days ago and is 80% done");
        ProjectInfo far = new ProjectInfo("p", "Website", TODAY.plusDays(60).atStartOfDay(), 10, 4, false);
        assertThat(kinds(OverdueImpact.assess(t, TODAY, far, List.of(), null, null))).doesNotContain("PROJECT");
        ProjectInfo done = new ProjectInfo("p", "Website", TODAY.plusDays(2).atStartOfDay(), 10, 10, true);
        assertThat(kinds(OverdueImpact.assess(t, TODAY, done, List.of(), null, null))).doesNotContain("PROJECT");
    }

    @Test
    void priorityServiceDeadlineGoalMeetingAndWatchersAreStatedOnlyWhenRecorded() {
        Task t = task("a", "Fix login", TODAY.minusDays(10));
        t.setPriority("HIGH"); t.setSeverity("CRITICAL"); t.setSlaStatus("BREACHED"); t.setSlaDeadline(TODAY.minusDays(1).atTime(9, 0));
        t.setSourceMeetingTitle("Weekly sync"); t.setWatcherIds(List.of("x@y.com", "z@y.com"));
        Item i = OverdueImpact.assess(t, TODAY, null, List.of(), "Reduce churn", null);
        assertThat(kinds(i)).containsExactly("LATE", "PRIORITY", "SEVERITY", "SLA", "GOAL", "MEETING", "WATCHERS");
        assertThat(i.level()).isEqualTo("HIGH");
        assertThat(i.facts().get(3).text()).isEqualTo("Its service deadline (28 Nov) has passed");
        assertThat(i.facts().get(5).text()).isEqualTo("It was agreed in “Weekly sync”");
        assertThat(i.facts().get(6).text()).isEqualTo("2 people are following it");
    }

    @Test
    void rankPutsTheMostConsequentialFirst_thenTheLongestOverdue() {
        Item quiet = OverdueImpact.assess(task("q", "Quiet but old", TODAY.minusDays(20)), TODAY, null, List.of(), null, null);
        Item blocking = OverdueImpact.assess(task("b", "Blocking", TODAY.minusDays(1)), TODAY, null, List.of(new Blocked("x", "X", null)), null, null);
        Item quietNewer = OverdueImpact.assess(task("n", "Quiet newer", TODAY.minusDays(2)), TODAY, null, List.of(), null, null);
        assertThat(OverdueImpact.rank(List.of(quietNewer, quiet, blocking)).stream().map(Item::taskId).toList()).containsExactly("b", "q", "n");
    }

    @Test
    void anAiSentenceIsKeptOnlyIfItAddsNoFigureThatWasNotRecorded() {
        List<String> facts = List.of("Work is waiting on it: Edit the video (the earliest is due 2 Dec)", "Its project, Website, is due in 5 days and is 40% done");
        assertThat(OverdueImpact.acceptable("Editing can't start until this is done, and the project is due in 5 days.", facts)).isNotNull();
        assertThat(OverdueImpact.acceptable("This could cost the team 12 hours of rework.", facts)).isNull();
        assertThat(OverdueImpact.acceptable("The project is due in 6 days.", facts)).isNull();
        assertThat(OverdueImpact.acceptable("   ", facts)).isNull();
        assertThat(OverdueImpact.acceptable("x".repeat(400), facts)).isNull();
        assertThat(OverdueImpact.acceptable(null, facts)).isNull();
    }

    @Test
    void carriesTheMeetingToRaiseItIn() {
        MeetingInfo m = new MeetingInfo("m1", "Weekly sync", Instant.parse("2026-11-30T10:00:00Z"));
        assertThat(OverdueImpact.assess(task("a", "T", TODAY.minusDays(1)), TODAY, null, List.of(), null, m).raiseIn()).isEqualTo(m);
    }
}
