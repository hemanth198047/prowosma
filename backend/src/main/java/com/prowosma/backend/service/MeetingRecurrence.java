package com.prowosma.backend.service;

import java.time.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The dates of a repeating meeting. Dates are worked out on the wall clock of the meeting's own time zone, so a 10:30 meeting stays at 10:30 across a clock change,
 * then stored as UTC like every other meeting. A monthly meeting stays on the same day of the month, or the last day of a shorter month.
 */
public final class MeetingRecurrence {
    public static final Set<String> FREQUENCIES = Set.of("DAILY", "WEEKDAYS", "WEEKLY", "BIWEEKLY", "MONTHLY");
    public static final int MAX_OCCURRENCES = 26;
    /** The most meetings one series may hold, however it was made (an end date, or "add more" later): two years of weekly meetings. */
    public static final int MAX_SERIES = 104;

    private MeetingRecurrence() {}

    public static List<LocalDateTime> occurrences(LocalDateTime startUtc, String timezone, String frequency, int count) {
        if (count < 2 || count > MAX_OCCURRENCES) throw new IllegalArgumentException("A repeating meeting has 2 to " + MAX_OCCURRENCES + " occurrences.");
        return generate(startUtc, timezone, frequency, count);
    }

    /** Every occurrence from the start up to and including the end date (a date in the meeting's own time zone), at least 2, at most {@link #MAX_SERIES}. */
    public static List<LocalDateTime> occurrencesUntil(LocalDateTime startUtc, String timezone, String frequency, LocalDate until) {
        ZoneId zone = zone(timezone);
        List<LocalDateTime> all = generate(startUtc, timezone, frequency, MAX_SERIES + 1), out = new ArrayList<>();
        for (LocalDateTime d : all) if (!d.atZone(ZoneOffset.UTC).withZoneSameInstant(zone).toLocalDate().isAfter(until)) out.add(d);
        if (out.size() < 2) throw new IllegalArgumentException("The end date must leave room for at least two meetings.");
        if (out.size() > MAX_SERIES) throw new IllegalArgumentException("A series can hold at most " + MAX_SERIES + " meetings. Pick an earlier end date.");
        return out;
    }

    /** The occurrences with numbers from..to-1 (0-based) of the pattern that starts at {@code startUtc}. */
    public static List<LocalDateTime> range(LocalDateTime startUtc, String timezone, String frequency, int from, int to) {
        return generate(startUtc, timezone, frequency, to).subList(from, to);
    }

    private static List<LocalDateTime> generate(LocalDateTime startUtc, String timezone, String frequency, int count) {
        if (!FREQUENCIES.contains(frequency)) throw new IllegalArgumentException("Repeat must be one of " + FREQUENCIES + ".");
        ZoneId zone = zone(timezone);
        LocalDateTime first = startUtc.atZone(ZoneOffset.UTC).withZoneSameInstant(zone).toLocalDateTime();
        List<LocalDateTime> out = new ArrayList<>();
        LocalDateTime cur = first;
        for (int i = 0; i < count; i++) {
            LocalDateTime local = switch (frequency) {
                case "MONTHLY" -> monthly(first, i);
                case "WEEKLY" -> first.plusWeeks(i);
                case "BIWEEKLY" -> first.plusWeeks(2L * i);
                case "DAILY" -> first.plusDays(i);
                default -> { // WEEKDAYS: the next count-1 Monday-to-Friday days after the first
                    if (i > 0) { do { cur = cur.plusDays(1); } while (cur.getDayOfWeek() == DayOfWeek.SATURDAY || cur.getDayOfWeek() == DayOfWeek.SUNDAY); }
                    yield cur;
                }
            };
            out.add(toUtc(local, zone));
        }
        return out;
    }

    static LocalDateTime monthly(LocalDateTime first, int i) {
        YearMonth ym = YearMonth.from(first).plusMonths(i);
        return ym.atDay(Math.min(first.getDayOfMonth(), ym.lengthOfMonth())).atTime(first.toLocalTime());
    }

    public static ZoneId zone(String tz) {
        try { return tz == null || tz.isBlank() ? ZoneOffset.UTC : ZoneId.of(tz); } catch (DateTimeException e) { return ZoneOffset.UTC; }
    }

    private static LocalDateTime toUtc(LocalDateTime local, ZoneId zone) {
        return local.atZone(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    /** The same wall-clock move (days and time of day) the edited meeting went through, applied to another occurrence. */
    public static LocalDateTime shift(LocalDateTime occurrenceUtc, LocalDateTime oldUtc, LocalDateTime newUtc, String timezone) {
        ZoneId zone = zone(timezone);
        LocalDateTime o = oldUtc.atZone(ZoneOffset.UTC).withZoneSameInstant(zone).toLocalDateTime(), n = newUtc.atZone(ZoneOffset.UTC).withZoneSameInstant(zone).toLocalDateTime();
        LocalDateTime local = occurrenceUtc.atZone(ZoneOffset.UTC).withZoneSameInstant(zone).toLocalDateTime();
        long days = java.time.temporal.ChronoUnit.DAYS.between(o.toLocalDate(), n.toLocalDate());
        return toUtc(local.plusDays(days).with(n.toLocalTime()), zone);
    }
}
