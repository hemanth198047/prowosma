package com.prowosma.backend.crm.core;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

public final class ContractDates {
    private ContractDates() {}

    public enum State { DRAFT_DATES, UPCOMING, ACTIVE, RENEWAL_DUE, EXPIRED }

    /** A 12-month term starting 1 April ends on 31 March. */
    public static LocalDate endFromTerm(LocalDate start, int months) {
        if (start == null || months <= 0) throw new IllegalArgumentException("A contract term is at least one month.");
        return start.plusMonths(months).minusDays(1);
    }

    public static LocalDate renewalReminder(LocalDate end, int noticeDays) { return end.minusDays(Math.max(0, noticeDays)); }

    public static State state(LocalDate start, LocalDate end, int noticeDays, LocalDate today) {
        if (start == null || end == null) return State.DRAFT_DATES;
        if (today.isBefore(start)) return State.UPCOMING;
        if (today.isAfter(end)) return State.EXPIRED;
        return !today.isBefore(renewalReminder(end, noticeDays)) ? State.RENEWAL_DUE : State.ACTIVE;
    }

    public static long daysLeft(LocalDate end, LocalDate today) { return ChronoUnit.DAYS.between(today, end); }
}
