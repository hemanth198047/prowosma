package com.prowosma.backend.crm.core;

import java.time.*;
import java.util.List;

/**
 * Response and resolution targets by priority. Targets run on the calendar clock (no business-hours calendar yet - recorded in the status
 * file), and time spent waiting on the customer doesn't count against the target.
 */
public final class SlaPolicy {
    private SlaPolicy() {}

    public enum State { MET, ON_TRACK, AT_RISK, BREACHED }

    public record Targets(Duration response, Duration resolution) {}

    public static Targets targets(String priority) {
        return switch (priority == null ? "MEDIUM" : priority) {
            case "URGENT" -> new Targets(Duration.ofHours(1), Duration.ofHours(4));
            case "HIGH" -> new Targets(Duration.ofHours(4), Duration.ofHours(24));
            case "LOW" -> new Targets(Duration.ofHours(24), Duration.ofDays(7));
            default -> new Targets(Duration.ofHours(8), Duration.ofDays(3));
        };
    }

    public static Instant due(Instant start, Duration target, long pausedSeconds) {
        return start.plus(target).plusSeconds(Math.max(0, pausedSeconds));
    }

    /**
     * The due time when only support hours count: the target is spent inside the daily window on the listed days, in the workspace's time zone.
     * Time spent waiting on the customer is added afterwards as plain clock time, as in {@link #due}.
     */
    public static Instant dueInHours(Instant start, Duration target, long pausedSeconds, LocalTime open, LocalTime close, List<Integer> workdays, ZoneId zone) {
        if (workdays == null || workdays.isEmpty() || !close.isAfter(open)) return due(start, target, pausedSeconds);
        ZonedDateTime cur = start.atZone(zone);
        long left = target.getSeconds();
        for (int i = 0; i < 800; i++) {
            LocalDate d = cur.toLocalDate();
            boolean workday = workdays.contains(d.getDayOfWeek().getValue());
            ZonedDateTime from = d.atTime(open).atZone(zone), to = d.atTime(close).atZone(zone);
            if (!workday || !cur.isBefore(to)) { cur = d.plusDays(1).atTime(open).atZone(zone); continue; }
            if (cur.isBefore(from)) cur = from;
            long avail = Duration.between(cur, to).getSeconds();
            if (left <= avail) return cur.plusSeconds(left).toInstant().plusSeconds(Math.max(0, pausedSeconds));
            left -= avail;
            cur = d.plusDays(1).atTime(open).atZone(zone);
        }
        return due(start, target, pausedSeconds);
    }

    /** MET when it was done in time, BREACHED when the due time passed without it, AT_RISK in the last quarter of the time, otherwise ON_TRACK. */
    public static State state(Instant start, Instant due, Instant doneAt, Instant now) {
        if (doneAt != null) return doneAt.isAfter(due) ? State.BREACHED : State.MET;
        if (now.isAfter(due)) return State.BREACHED;
        long total = Duration.between(start, due).getSeconds();
        long left = Duration.between(now, due).getSeconds();
        return total > 0 && left * 4 <= total ? State.AT_RISK : State.ON_TRACK;
    }
}
