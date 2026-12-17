package com.prowosma.backend.uma;

import com.prowosma.backend.uma.core.UmaException;
import com.prowosma.backend.uma.core.UmaRecurrence;
import com.prowosma.backend.uma.core.UmaRecurrence.Spec;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UmaRecurrenceTest {
    private static final String TZ = "Asia/Kolkata";
    private static Instant at(String iso) { return Instant.parse(iso); }
    // Monday 2026-01-05 10:00 IST
    private static final Instant MON = at("2026-01-05T04:30:00Z");

    @Test
    void doesNotRepeatWhenNothingIsChosen() {
        assertThat(UmaRecurrence.parse(null, null, MON, TZ)).isNull();
        assertThat(UmaRecurrence.parse("", 5, MON, TZ)).isNull();
        assertThat(UmaRecurrence.parse("none", 5, MON, TZ)).isNull();
    }

    @Test
    void weeklyMeetingsFallOnTheSameWeekdayAndTime() {
        Spec s = UmaRecurrence.parse("weekly", 4, MON, TZ);
        List<Instant> starts = UmaRecurrence.starts(s, MON, TZ);
        assertThat(starts).containsExactly(MON, at("2026-01-12T04:30:00Z"), at("2026-01-19T04:30:00Z"), at("2026-01-26T04:30:00Z"));
        assertThat(UmaRecurrence.rrule(s)).isEqualTo("RRULE:FREQ=WEEKLY;COUNT=4");
    }

    @Test
    void everyTwoWeeksSkipsAWeek() {
        Spec s = UmaRecurrence.parse("BIWEEKLY", 3, MON, TZ);
        assertThat(UmaRecurrence.starts(s, MON, TZ)).containsExactly(MON, at("2026-01-19T04:30:00Z"), at("2026-02-02T04:30:00Z"));
        assertThat(UmaRecurrence.rrule(s)).isEqualTo("RRULE:FREQ=WEEKLY;INTERVAL=2;COUNT=3");
    }

    @Test
    void weekdaysSkipTheWeekend() {
        Instant fri = at("2026-01-09T04:30:00Z");
        Spec s = UmaRecurrence.parse("WEEKDAYS", 4, fri, TZ);
        assertThat(UmaRecurrence.starts(s, fri, TZ)).containsExactly(fri, at("2026-01-12T04:30:00Z"), at("2026-01-13T04:30:00Z"), at("2026-01-14T04:30:00Z"));
        assertThat(UmaRecurrence.rrule(s)).isEqualTo("RRULE:FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR;COUNT=4");
    }

    @Test
    void aWeekdayMeetingCannotStartOnAWeekend() {
        assertThatThrownBy(() -> UmaRecurrence.parse("WEEKDAYS", 3, at("2026-01-10T04:30:00Z"), TZ))
                .isInstanceOf(UmaException.class).hasMessageContaining("weekday");
    }

    @Test
    void monthlyKeepsTheDayOfTheMonth_andRefusesDaysSomeMonthsLack() {
        Spec s = UmaRecurrence.parse("MONTHLY", 3, MON, TZ);
        List<Instant> starts = UmaRecurrence.starts(s, MON, TZ);
        assertThat(starts.stream().map(i -> i.atZone(ZoneId.of(TZ)).getDayOfMonth()).toList()).containsExactly(5, 5, 5);
        assertThatThrownBy(() -> UmaRecurrence.parse("MONTHLY", 3, at("2026-01-30T04:30:00Z"), TZ)).isInstanceOf(UmaException.class);
    }

    @Test
    void keepsTheSameLocalTimeAcrossDaylightSaving() {
        Instant start = at("2026-03-02T15:00:00Z");   // 10:00 in New York (EST)
        Spec s = UmaRecurrence.parse("WEEKLY", 3, start, "America/New_York");
        List<Instant> starts = UmaRecurrence.starts(s, start, "America/New_York");
        assertThat(starts.stream().map(i -> i.atZone(ZoneId.of("America/New_York")).getHour()).toList()).containsExactly(10, 10, 10);
        assertThat(starts.get(2)).isEqualTo(at("2026-03-16T14:00:00Z"));   // DST began on 8 March: 10:00 is now 14:00 UTC
    }

    @Test
    void checksHowManyMeetingsAreAsked() {
        assertThatThrownBy(() -> UmaRecurrence.parse("WEEKLY", 1, MON, TZ)).isInstanceOf(UmaException.class);
        assertThatThrownBy(() -> UmaRecurrence.parse("WEEKLY", UmaRecurrence.MAX_OCCURRENCES + 1, MON, TZ)).isInstanceOf(UmaException.class);
        assertThat(UmaRecurrence.parse("WEEKLY", null, MON, TZ).occurrences()).isEqualTo(4);
        assertThatThrownBy(() -> UmaRecurrence.parse("DAILY", 3, MON, TZ)).isInstanceOf(UmaException.class);
    }

    @Test
    void namesEachOccurrenceTheWayGoogleDoes() {
        assertThat(UmaRecurrence.instanceId("abc123", MON)).isEqualTo("abc123_20260105T043000Z");
        assertThat(UmaRecurrence.label("BIWEEKLY")).isEqualTo("every two weeks");
        assertThat(UmaRecurrence.label(null)).isNull();
    }
}
