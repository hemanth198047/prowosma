package com.prowosma.backend.uma.app;

import com.prowosma.backend.uma.model.UmaMeeting;
import com.prowosma.backend.uma.model.UmaSegment;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class UmaStatsTest {
    private static UmaSegment seg(int seq, String who, Long from, Long to, String text) {
        UmaSegment s = new UmaSegment(); s.setSeq(seq); s.setSpeaker(who); s.setStartMs(from); s.setEndMs(to); s.setText(text); return s;
    }

    @Test void talkTimeComesFromSegmentTimes() {
        List<UmaSegment> segs = List.of(seg(1, "Asha", 0L, 60_000L, "Let us begin. Any blockers?"), seg(2, "Ravi", 60_000L, 80_000L, "None."), seg(3, "Asha", 80_000L, 100_000L, "Good."));
        UmaStats.Stats st = UmaStats.of(new UmaMeeting(), segs, null);
        assertThat(st.timed()).isTrue();
        assertThat(st.spokenMs()).isEqualTo(100_000L);
        assertThat(st.speakers().get(0).name()).isEqualTo("Asha");
        assertThat(st.speakers().get(0).talkShare()).isEqualTo(0.8);
        assertThat(st.speakers().get(0).turns()).isEqualTo(2);
        assertThat(st.speakers().get(0).questions()).isEqualTo(1);
        assertThat(st.questionSegments()).containsExactly(1);
        assertThat(st.longestMonologueSpeaker()).isEqualTo("Asha");
        assertThat(st.longestMonologueMs()).isEqualTo(60_000L);
        assertThat(st.cost()).isNull();
    }

    @Test void withoutTimesTheSharesFallBackToWords_andSaySo() {
        UmaStats.Stats st = UmaStats.of(new UmaMeeting(), List.of(seg(1, "A", null, null, "one two three"), seg(2, "B", null, null, "four")), null);
        assertThat(st.timed()).isFalse();
        assertThat(st.speakers().get(0).talkShare()).isEqualTo(0.75);
        assertThat(st.longestMonologueMs()).isZero();
    }

    @Test void costIsOnlyCalculatedFromARateThePersonGives() {
        UmaMeeting m = new UmaMeeting(); m.setStartedAt(Instant.parse("2027-01-05T10:00:00Z")); m.setEndedAt(Instant.parse("2027-01-05T11:30:00Z"));
        m.setAttendees(new ArrayList<>(List.of("a@x.com", "b@x.com", "c@x.com")));
        UmaStats.Stats st = UmaStats.of(m, List.of(seg(1, "A", 0L, 1000L, "hi"), seg(2, "B", 1000L, 2000L, "hi")), new BigDecimal("500"));
        assertThat(st.cost().people()).isEqualTo(3);
        assertThat(st.cost().hours()).isEqualTo(1.5);
        assertThat(st.cost().total()).isEqualByComparingTo("2250.00");
    }

    @Test void theOrganiserIsCountedEvenWhenNotOnTheInviteList() {
        UmaMeeting m = new UmaMeeting(); m.setCreatedBy("boss@x.com"); m.setStartedAt(Instant.parse("2027-01-05T10:00:00Z")); m.setEndedAt(Instant.parse("2027-01-05T11:00:00Z"));
        m.setAttendees(new ArrayList<>(List.of("a@x.com", "b@x.com")));
        assertThat(UmaStats.of(m, List.of(seg(1, "A", 0L, 1000L, "hi")), new BigDecimal("100")).cost().people()).isEqualTo(3);
        m.setAttendees(new ArrayList<>(List.of("boss@x.com", "b@x.com")));
        assertThat(UmaStats.of(m, List.of(seg(1, "A", 0L, 1000L, "hi")), new BigDecimal("100")).cost().people()).isEqualTo(2);
    }

    @Test void anEmptyTranscriptGivesEmptyStats() {
        UmaStats.Stats st = UmaStats.of(new UmaMeeting(), List.of(), null);
        assertThat(st.speakers()).isEmpty();
        assertThat(st.spokenMs()).isZero();
    }
}
