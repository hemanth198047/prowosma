package com.prowosma.backend.uma.core;


import org.springframework.http.HttpStatus;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * How a scheduled meeting repeats: a few common patterns and a number of meetings, nothing open-ended. The same spec builds the calendar's
 * RRULE and the list of start times Prowosma tracks, so the two always agree. Times repeat at the same local time in the meeting's time zone
 * (they follow daylight saving, as the calendar does).
 */
public final class UmaRecurrence {
    public static final int MAX_OCCURRENCES = 26;

    public record Spec(String frequency, int occurrences) {}

    private UmaRecurrence() {}

    /** Reads and checks what the person asked for; null when the meeting doesn't repeat. */
    public static Spec parse(String frequency, Integer occurrences, Instant start, String timezone) {
        String f = frequency == null ? "" : frequency.trim().toUpperCase(Locale.ROOT);
        if (f.isEmpty() || f.equals("NONE")) return null;
        if (!List.of("WEEKDAYS", "WEEKLY", "BIWEEKLY", "MONTHLY").contains(f))
            throw new UmaException(HttpStatus.BAD_REQUEST, "BAD_REPEAT", "Choose how the meeting repeats: every weekday, weekly, every two weeks or monthly.");
        int n = occurrences == null ? 4 : occurrences;
        if (n < 2 || n > MAX_OCCURRENCES)
            throw new UmaException(HttpStatus.BAD_REQUEST, "BAD_REPEAT_COUNT", "A repeating meeting needs 2 to " + MAX_OCCURRENCES + " meetings in total, counting the first.");
        ZonedDateTime first = start.atZone(zone(timezone));
        if (f.equals("WEEKDAYS") && (first.getDayOfWeek() == DayOfWeek.SATURDAY || first.getDayOfWeek() == DayOfWeek.SUNDAY))
            throw new UmaException(HttpStatus.BAD_REQUEST, "WEEKDAY_START", "A weekday meeting has to start on a weekday. Pick a Monday to Friday for the first one.");
        if (f.equals("MONTHLY") && first.getDayOfMonth() > 28)
            throw new UmaException(HttpStatus.BAD_REQUEST, "MONTHLY_DAY", "A monthly meeting can't start after the 28th, because not every month has that day.");
        return new Spec(f, n);
    }

    /** The calendar rule, e.g. RRULE:FREQ=WEEKLY;COUNT=4. */
    public static String rrule(Spec s) {
        return "RRULE:" + switch (s.frequency()) {
            case "WEEKDAYS" -> "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR";
            case "WEEKLY" -> "FREQ=WEEKLY";
            case "BIWEEKLY" -> "FREQ=WEEKLY;INTERVAL=2";
            default -> "FREQ=MONTHLY";
        } + ";COUNT=" + s.occurrences();
    }

    /** Every start time of the series, the first one included. */
    public static List<Instant> starts(Spec s, Instant first, String timezone) {
        ZonedDateTime t = first.atZone(zone(timezone));
        List<Instant> out = new ArrayList<>();
        int k = 0;
        while (out.size() < s.occurrences()) {
            ZonedDateTime n = switch (s.frequency()) {
                case "WEEKLY" -> t.plusWeeks(k);
                case "BIWEEKLY" -> t.plusWeeks(2L * k);
                case "MONTHLY" -> t.plusMonths(k);
                default -> t.plusDays(k);
            };
            k++;
            if (s.frequency().equals("WEEKDAYS") && (n.getDayOfWeek() == DayOfWeek.SATURDAY || n.getDayOfWeek() == DayOfWeek.SUNDAY)) continue;
            out.add(n.toInstant());
        }
        return out;
    }

    /** Google names each occurrence of a repeating event {eventId}_{start in UTC}, e.g. abc123_20260105T103000Z. */
    public static String instanceId(String seriesEventId, Instant start) {
        return seriesEventId + "_" + DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneId.of("UTC")).format(start);
    }

    /** "weekly", "every weekday"... for the screen. */
    public static String label(String frequency) {
        if (frequency == null) return null;
        return switch (frequency) {
            case "WEEKDAYS" -> "every weekday";
            case "WEEKLY" -> "weekly";
            case "BIWEEKLY" -> "every two weeks";
            case "MONTHLY" -> "monthly";
            default -> null;
        };
    }

    private static ZoneId zone(String tz) {
        try { return tz == null || tz.isBlank() ? ZoneId.of("UTC") : ZoneId.of(tz); } catch (RuntimeException e) { return ZoneId.of("UTC"); }
    }
}
