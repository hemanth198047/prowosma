package com.prowosma.backend.bi;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Simple, explainable statistics over a metric's recorded daily values (oldest first): a least-squares straight line through the days, carried forward, and
 * a check of the latest value against the days before it. This is arithmetic on what was recorded, not a prediction of the business; fewer days than the
 * minimums gives no figure instead of a guess.
 */
public final class BiTrend {
    public static final int MIN_TREND_DAYS = 7, MIN_ANOMALY_DAYS = 10, ANOMALY_WINDOW = 30;
    private BiTrend() {}

    public static Map<String, Object> analyse(List<BigDecimal> oldestFirst, int projectDays) {
        Map<String, Object> out = new LinkedHashMap<>();
        int n = oldestFirst.size();
        out.put("days", n);
        // trend: value = a + b * index over the recorded days (a day with no record is simply not a point)
        if (n >= MIN_TREND_DAYS) {
            BigDecimal sx = BigDecimal.ZERO, sy = BigDecimal.ZERO, sxy = BigDecimal.ZERO, sxx = BigDecimal.ZERO;
            for (int i = 0; i < n; i++) { BigDecimal x = BigDecimal.valueOf(i), y = oldestFirst.get(i); sx = sx.add(x); sy = sy.add(y); sxy = sxy.add(x.multiply(y)); sxx = sxx.add(x.multiply(x)); }
            BigDecimal nn = BigDecimal.valueOf(n), den = nn.multiply(sxx).subtract(sx.multiply(sx));
            BigDecimal slope = den.signum() == 0 ? BigDecimal.ZERO : nn.multiply(sxy).subtract(sx.multiply(sy)).divide(den, MathContext.DECIMAL64);
            BigDecimal intercept = sy.subtract(slope.multiply(sx)).divide(nn, MathContext.DECIMAL64);
            out.put("slopePerRecordedDay", slope.setScale(4, RoundingMode.HALF_UP));
            out.put("direction", slope.abs().compareTo(new BigDecimal("0.0001")) < 0 ? "FLAT" : slope.signum() > 0 ? "UP" : "DOWN");
            if (projectDays > 0) out.put("projectedAfter", Map.of("recordedDays", projectDays, "value", intercept.add(slope.multiply(BigDecimal.valueOf((long) n - 1 + projectDays))).setScale(2, RoundingMode.HALF_UP)));
            out.put("trendNote", "A straight line through the " + n + " recorded days, carried forward. It is arithmetic on past figures, not a forecast of the business.");
        } else out.put("trendNote", "Needs at least " + MIN_TREND_DAYS + " recorded days for a trend; there are " + n + ".");
        // anomaly: the latest value against the mean and spread of the days before it (up to the last 30)
        if (n >= MIN_ANOMALY_DAYS) {
            List<BigDecimal> prior = new ArrayList<>(oldestFirst.subList(Math.max(0, n - 1 - ANOMALY_WINDOW), n - 1));
            BigDecimal mean = prior.stream().reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(prior.size()), MathContext.DECIMAL64);
            BigDecimal var = prior.stream().map(v -> v.subtract(mean).pow(2)).reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(prior.size()), MathContext.DECIMAL64);
            BigDecimal sd = var.sqrt(MathContext.DECIMAL64), latest = oldestFirst.get(n - 1);
            out.put("average", mean.setScale(2, RoundingMode.HALF_UP)); out.put("spread", sd.setScale(2, RoundingMode.HALF_UP));
            if (sd.signum() == 0) { boolean moved = latest.compareTo(mean) != 0; out.put("unusual", moved); out.put("anomalyNote", moved ? "The value never changed over the previous days and has now moved." : "No change."); }
            else {
                BigDecimal z = latest.subtract(mean).divide(sd, MathContext.DECIMAL64);
                out.put("deviations", z.setScale(2, RoundingMode.HALF_UP)); out.put("unusual", z.abs().compareTo(BigDecimal.valueOf(3)) >= 0);
                out.put("anomalyNote", "Flagged when the latest value is 3 or more standard deviations from the average of the previous " + prior.size() + " recorded days.");
            }
        } else out.put("anomalyNote", "Needs at least " + MIN_ANOMALY_DAYS + " recorded days to judge what is unusual; there are " + n + ".");
        return out;
    }
}
