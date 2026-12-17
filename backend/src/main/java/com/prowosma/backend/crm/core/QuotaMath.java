package com.prowosma.backend.crm.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Optional;

/** Sales target periods and attainment. Pure. A period is a month ("2027-03") or a quarter ("2027-Q1"). */
public final class QuotaMath {
    private QuotaMath() {}

    public record Range(LocalDate start, LocalDate end) {}

    public static Optional<Range> range(String period) {
        if (period == null) return Optional.empty();
        try {
            if (period.matches("\\d{4}-Q[1-4]")) {
                int y = Integer.parseInt(period.substring(0, 4)), q = Integer.parseInt(period.substring(6));
                LocalDate s = LocalDate.of(y, (q - 1) * 3 + 1, 1);
                return Optional.of(new Range(s, s.plusMonths(3).minusDays(1)));
            }
            if (period.matches("\\d{4}-(0[1-9]|1[0-2])")) { YearMonth m = YearMonth.parse(period); return Optional.of(new Range(m.atDay(1), m.atEndOfMonth())); }
        } catch (RuntimeException ignored) { }
        return Optional.empty();
    }

    /** Won amount as a percentage of the target with one decimal. Null when the target is zero, so nobody divides by it. */
    public static BigDecimal attainmentPct(BigDecimal won, BigDecimal target) {
        if (target == null || target.signum() <= 0) return null;
        return (won == null ? BigDecimal.ZERO : won).multiply(BigDecimal.valueOf(100)).divide(target, 1, RoundingMode.HALF_UP);
    }

    /** Share of the period already gone, 0-100, so attainment can be read against pace. */
    public static int elapsedPct(Range r, LocalDate today) {
        if (today.isBefore(r.start())) return 0;
        if (today.isAfter(r.end())) return 100;
        long total = r.end().toEpochDay() - r.start().toEpochDay() + 1, gone = today.toEpochDay() - r.start().toEpochDay() + 1;
        return (int) (gone * 100 / total);
    }
}
