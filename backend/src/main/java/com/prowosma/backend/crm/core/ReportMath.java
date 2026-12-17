package com.prowosma.backend.crm.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** The numbers behind CRM reports. Pure, so every figure can be checked by hand. Money is never added across currencies. */
public final class ReportMath {
    private ReportMath() {}

    public record DealFact(BigDecimal amount, String currency, int probability, LocalDate expectedClose) {}
    public record Bucket(int count, BigDecimal total, BigDecimal weighted) {}

    /** Won / (won + lost) as a percentage with one decimal; null when nothing has closed yet. */
    public static BigDecimal winRate(long won, long lost) {
        long closed = won + lost;
        return closed == 0 ? null : BigDecimal.valueOf(won * 100.0 / closed).setScale(1, RoundingMode.HALF_UP);
    }

    /** Average days from creation to close, or null when there are no closed deals. */
    public static Double avgCycleDays(List<LocalDate[]> createdAndClosed) {
        if (createdAndClosed.isEmpty()) return null;
        double sum = 0;
        for (LocalDate[] p : createdAndClosed) sum += Math.max(0, ChronoUnit.DAYS.between(p[0], p[1]));
        return Math.round(sum / createdAndClosed.size() * 10) / 10.0;
    }

    /**
     * Open deals grouped by currency, then by expected-close month ("2027-03"). Deals with no expected close date go in "none" so they are
     * visible instead of silently left out of the forecast. Weighted = amount x probability.
     */
    public static Map<String, Map<String, Bucket>> forecastByMonth(List<DealFact> deals) {
        Map<String, Map<String, Bucket>> out = new TreeMap<>();
        for (DealFact d : deals) {
            if (d.amount() == null) continue;
            String month = d.expectedClose() == null ? "none" : YearMonth.from(d.expectedClose()).toString();
            Map<String, Bucket> perCur = out.computeIfAbsent(d.currency(), k -> new TreeMap<>());
            Bucket b = perCur.getOrDefault(month, new Bucket(0, BigDecimal.ZERO, BigDecimal.ZERO));
            perCur.put(month, new Bucket(b.count() + 1, b.total().add(d.amount()), b.weighted().add(CrmMoney.weighted(d.amount(), d.probability(), d.currency()))));
        }
        return out;
    }

    /** Share of leads that were converted, as a percentage with one decimal; null with no leads. */
    public static BigDecimal conversionRate(long leads, long converted) {
        return leads == 0 ? null : BigDecimal.valueOf(converted * 100.0 / leads).setScale(1, RoundingMode.HALF_UP);
    }
}
