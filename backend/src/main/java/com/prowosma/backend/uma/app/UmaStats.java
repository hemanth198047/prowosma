package com.prowosma.backend.uma.app;

import com.prowosma.backend.uma.model.UmaMeeting;
import com.prowosma.backend.uma.model.UmaSegment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Who spoke how much, worked out from the transcript segments alone (no AI). Talk time uses the segment start and end times; if a transcript
 * has no times the shares fall back to word counts and say so. Cost is only calculated when the caller supplies an hourly rate: the platform does not
 * store or guess salaries.
 */
public final class UmaStats {
    private UmaStats() {}

    public record Speaker(String name, long talkMs, double talkShare, int words, int turns, int questions) {}
    public record Cost(BigDecimal hourlyRate, int people, double hours, BigDecimal total, String assumption) {}
    public record Stats(boolean timed, long spokenMs, List<Speaker> speakers, String longestMonologueSpeaker, long longestMonologueMs, List<Integer> questionSegments, Cost cost) {}

    public static Stats of(UmaMeeting m, List<UmaSegment> segs, BigDecimal hourlyRate) {
        Map<String, long[]> acc = new LinkedHashMap<>();       // talkMs, words, turns, questions
        boolean timed = !segs.isEmpty() && segs.stream().allMatch(s -> s.getStartMs() != null && s.getEndMs() != null && s.getEndMs() >= s.getStartMs());
        String prev = null, runSpeaker = null, bestSpeaker = null; long run = 0, best = 0;
        List<Integer> questionSegs = new ArrayList<>();
        long lastEnd = 0;
        for (UmaSegment s : segs) {
            String who = s.getSpeaker() == null || s.getSpeaker().isBlank() ? "Unknown speaker" : s.getSpeaker().trim();
            long[] a = acc.computeIfAbsent(who, k -> new long[4]);
            long ms = timed ? s.getEndMs() - s.getStartMs() : 0;
            int words = s.getText() == null || s.getText().isBlank() ? 0 : s.getText().trim().split("\\s+").length;
            a[0] += ms; a[1] += words;
            if (!who.equals(prev)) { a[2]++; if (run > best) { best = run; bestSpeaker = runSpeaker; } run = 0; runSpeaker = who; }
            run += timed ? ms : words;
            prev = who;
            if (s.getText() != null && s.getText().contains("?")) { a[3]++; questionSegs.add(s.getSeq()); }
            if (s.getEndMs() != null) lastEnd = Math.max(lastEnd, s.getEndMs());
        }
        if (run > best) { best = run; bestSpeaker = runSpeaker; }
        long spoken = acc.values().stream().mapToLong(a -> a[0]).sum();
        long totalWords = acc.values().stream().mapToLong(a -> a[1]).sum();
        List<Speaker> out = new ArrayList<>();
        for (var e : acc.entrySet()) {
            long[] a = e.getValue();
            double share = timed ? (spoken == 0 ? 0 : (double) a[0] / spoken) : (totalWords == 0 ? 0 : (double) a[1] / totalWords);
            out.add(new Speaker(e.getKey(), a[0], Math.round(share * 1000) / 1000.0, (int) a[1], (int) a[2], (int) a[3]));
        }
        out.sort(Comparator.comparingDouble(Speaker::talkShare).reversed());
        Cost cost = null;
        if (hourlyRate != null && hourlyRate.signum() > 0) {
            long durMs = m.getStartedAt() != null && m.getEndedAt() != null ? java.time.Duration.between(m.getStartedAt(), m.getEndedAt()).toMillis() : lastEnd;
            int invited = m.getAttendees() == null ? 0 : m.getAttendees().size();
            boolean organiserListed = m.getCreatedBy() != null && m.getAttendees() != null && m.getAttendees().stream().anyMatch(a -> a != null && a.toLowerCase().contains(m.getCreatedBy().toLowerCase()));
            if (m.getCreatedBy() != null && !organiserListed) invited++;   // the organiser is in the meeting even when not on the invite list
            int people = Math.max(acc.size(), invited);
            double hours = durMs / 3_600_000.0;
            BigDecimal total = hourlyRate.multiply(BigDecimal.valueOf(people)).multiply(BigDecimal.valueOf(hours)).setScale(2, RoundingMode.HALF_UP);
            cost = new Cost(hourlyRate, people, Math.round(hours * 100) / 100.0, total, "Hourly rate you entered x people (the larger of speakers heard and people invited, counting the organiser) x the meeting's length. Not payroll data.");
        }
        return new Stats(timed, spoken, out, bestSpeaker, timed ? best : 0, questionSegs, cost);
    }
}
