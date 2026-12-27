package com.prowosma.backend.assets;

import org.bson.Document;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** AST-010: declining-balance depreciation worked as a running total. */
class AssetDecliningBalanceTest {
    private static Document asset(String method, String rate) { return new Document("depreciationMethod", method).append("decliningRatePct", rate == null ? null : new BigDecimal(rate)); }

    @Test void theFirstMonthsTakeTheRateOfWhatIsLeftAndTheTotalNeverPassesCostLessSalvage() {
        Document a = asset("DECLINING_BALANCE", "60");
        BigDecimal cost = new BigDecimal("1200.00"), base = new BigDecimal("1100.00");      // salvage 100
        assertThat(AssetService.cumulativeFor(a, cost, base, 0, 24)).isEqualByComparingTo("0");
        assertThat(AssetService.cumulativeFor(a, cost, base, 1, 24)).isEqualByComparingTo("60.00");      // 1200 x 5%
        assertThat(AssetService.cumulativeFor(a, cost, base, 2, 24)).isEqualByComparingTo("117.00");     // + 1140 x 5%
        assertThat(AssetService.cumulativeFor(a, cost, base, 3, 24)).isEqualByComparingTo("171.15");     // + 1083 x 5%
        BigDecimal previous = BigDecimal.ZERO;
        for (int k = 1; k <= 24; k++) {
            BigDecimal c = AssetService.cumulativeFor(a, cost, base, k, 24);
            assertThat(c.subtract(previous)).as("month " + k).isPositive();
            assertThat(c).isLessThanOrEqualTo(base);
            previous = c;
        }
        assertThat(AssetService.cumulativeFor(a, cost, base, 24, 24)).as("ends exactly at salvage").isEqualByComparingTo("1100.00");
        assertThat(AssetService.cumulativeFor(a, cost, base, 40, 24)).as("nothing after the life").isEqualByComparingTo("1100.00");
    }

    @Test void itSwitchesToStraightLineWhenThatTakesMoreSoThereIsNoLumpAtTheEnd() {
        Document a = asset("DECLINING_BALANCE", "20");
        BigDecimal cost = new BigDecimal("5000.00"), base = new BigDecimal("5000.00");
        BigDecimal prev = BigDecimal.ZERO, last = BigDecimal.ZERO;
        for (int k = 1; k <= 60; k++) { BigDecimal c = AssetService.cumulativeFor(a, cost, base, k, 60); last = c.subtract(prev); prev = c; }
        assertThat(prev).isEqualByComparingTo("5000.00");
        assertThat(last).as("the last month is an ordinary month, not the whole remainder").isLessThan(new BigDecimal("100.00"));
    }

    @Test void straightLineAssetsAndAssetsWithoutARateAreUnchanged() {
        BigDecimal cost = new BigDecimal("100.00");
        assertThat(AssetService.cumulativeFor(new Document(), cost, cost, 1, 3)).isEqualByComparingTo("33.33");
        assertThat(AssetService.cumulativeFor(asset("STRAIGHT_LINE", null), cost, cost, 2, 3)).isEqualByComparingTo("66.67");
        assertThat(AssetService.cumulativeFor(asset("DECLINING_BALANCE", null), cost, cost, 2, 3)).isEqualByComparingTo("66.67");
    }
}
