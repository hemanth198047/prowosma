package com.prowosma.backend.meetings;

import com.prowosma.backend.service.MeetingRecurrence;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MeetingRecurrenceTest {
    @Test void weeklyKeepsTheSameWallClockTimeAcrossAClockChange() {
        // 10:30 in New York on Fri 2027-03-05 is 15:30 UTC (EST); the clocks go forward on 2027-03-14, so 10:30 is then 14:30 UTC (EDT)
        List<LocalDateTime> d = MeetingRecurrence.occurrences(LocalDateTime.parse("2027-03-05T15:30"), "America/New_York", "WEEKLY", 3);
        assertThat(d).containsExactly(LocalDateTime.parse("2027-03-05T15:30"), LocalDateTime.parse("2027-03-12T15:30"), LocalDateTime.parse("2027-03-19T14:30"));
    }

    @Test void indianTimeHasNoClockChangeAndBiweeklySkipsAWeek() {
        List<LocalDateTime> d = MeetingRecurrence.occurrences(LocalDateTime.parse("2026-12-30T05:00"), "Asia/Calcutta", "BIWEEKLY", 3);
        assertThat(d).containsExactly(LocalDateTime.parse("2026-12-30T05:00"), LocalDateTime.parse("2027-01-13T05:00"), LocalDateTime.parse("2027-01-27T05:00"));
    }

    @Test void monthlyStaysOnTheDayOrTheLastDayOfAShorterMonth() {
        List<LocalDateTime> d = MeetingRecurrence.occurrences(LocalDateTime.parse("2027-01-31T09:00"), "UTC", "MONTHLY", 4);
        assertThat(d).containsExactly(LocalDateTime.parse("2027-01-31T09:00"), LocalDateTime.parse("2027-02-28T09:00"), LocalDateTime.parse("2027-03-31T09:00"), LocalDateTime.parse("2027-04-30T09:00"));
    }

    @Test void weekdaysSkipTheWeekend() {
        List<LocalDateTime> d = MeetingRecurrence.occurrences(LocalDateTime.parse("2026-12-31T09:00"), "UTC", "WEEKDAYS", 4);      // Thursday
        assertThat(d).containsExactly(LocalDateTime.parse("2026-12-31T09:00"), LocalDateTime.parse("2027-01-01T09:00"), LocalDateTime.parse("2027-01-04T09:00"), LocalDateTime.parse("2027-01-05T09:00"));
    }

    @Test void aLocalDayChangeIsRespected() {
        // 23:30 UTC on Monday is already Tuesday 05:00 in India: a daily meeting follows the Indian day
        List<LocalDateTime> d = MeetingRecurrence.occurrences(LocalDateTime.parse("2026-12-28T23:30"), "Asia/Calcutta", "DAILY", 2);
        assertThat(d).containsExactly(LocalDateTime.parse("2026-12-28T23:30"), LocalDateTime.parse("2026-12-29T23:30"));
    }

    @Test void refusesBadInput() {
        assertThatThrownBy(() -> MeetingRecurrence.occurrences(LocalDateTime.now(), "UTC", "YEARLY", 3)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MeetingRecurrence.occurrences(LocalDateTime.now(), "UTC", "WEEKLY", 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MeetingRecurrence.occurrences(LocalDateTime.now(), "UTC", "WEEKLY", 27)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void shiftMovesAnOccurrenceByTheSameDaysAndTimeOfDay() {
        LocalDateTime moved = MeetingRecurrence.shift(LocalDateTime.parse("2027-01-13T05:00"), LocalDateTime.parse("2027-01-06T05:00"), LocalDateTime.parse("2027-01-07T06:30"), "Asia/Calcutta");
        assertThat(moved).isEqualTo(LocalDateTime.parse("2027-01-14T06:30"));
    }
}
