package com.prowosma.backend.crm.core;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class CrmInsightCoreTest {
    // ── health ──
    @Test void noSignalsMeansUnknownNotGreen() {
        var r = HealthScore.compute(new HealthScore.Inputs(0, 0, 0, null, null, false, false));
        assertThat(r.band()).isEqualTo(HealthScore.Band.UNKNOWN);
        assertThat(r.score()).isNull();
    }
    @Test void aQuietHealthyAccountIsGreenWithAReason() {
        var r = HealthScore.compute(new HealthScore.Inputs(0, 0, 0, 5, "ACTIVE", false, true));
        assertThat(r.score()).isEqualTo(100);
        assertThat(r.band()).isEqualTo(HealthScore.Band.GREEN);
        assertThat(r.reasons()).isNotEmpty();
    }
    @Test void breachedTicketsAndSilenceDragItDownWithListedReasons() {
        var r = HealthScore.compute(new HealthScore.Inputs(2, 2, 1, 70, "ACTIVE", false, true));
        assertThat(r.score()).isEqualTo(100 - 30 - 10 - 20);
        assertThat(r.band()).isEqualTo(HealthScore.Band.RED);
        assertThat(r.reasons().stream().mapToInt(HealthScore.Reason::points).sum()).isEqualTo(-60);
    }
    @Test void anExpiredContractWithNoRenewalIsRed_butAnOpenRenewalSpareIt() {
        assertThat(HealthScore.compute(new HealthScore.Inputs(0, 0, 0, 90, "EXPIRED", false, true)).band()).isEqualTo(HealthScore.Band.RED);
        assertThat(HealthScore.compute(new HealthScore.Inputs(0, 0, 0, 3, "EXPIRED", true, true)).score()).isEqualTo(100);
    }
    @Test void bandsFollowTheScore() {
        assertThat(HealthScore.compute(new HealthScore.Inputs(0, 0, 0, 45, "ACTIVE", false, true)).score()).isEqualTo(90);
        assertThat(HealthScore.compute(new HealthScore.Inputs(0, 1, 0, 45, "ACTIVE", false, true)).band()).isEqualTo(HealthScore.Band.GREEN);   // 75
        assertThat(HealthScore.compute(new HealthScore.Inputs(0, 1, 0, 70, "ACTIVE", false, true)).band()).isEqualTo(HealthScore.Band.AMBER);   // 65
        assertThat(HealthScore.compute(new HealthScore.Inputs(0, 1, 1, 70, "ACTIVE", false, true)).band()).isEqualTo(HealthScore.Band.RED);     // 55
    }
    @Test void scoreStaysInRange() {
        var r = HealthScore.compute(new HealthScore.Inputs(20, 20, 20, 400, "EXPIRED", false, true));
        assertThat(r.score()).isBetween(0, 100);
    }
    @Test void neverContactedIsAFinding() {
        var r = HealthScore.compute(new HealthScore.Inputs(1, 0, 0, null, "ACTIVE", false, false));
        assertThat(r.reasons()).anyMatch(x -> x.text().contains("Nobody has logged contact"));
    }

    // ── rules ──
    private static final RuleEngine.Condition STAGE = new RuleEngine.Condition("stageId", "EQUALS", "proposal");
    @Test void conditionsAreAnded_andEmptyMatchesAll() {
        assertThat(RuleEngine.matches(List.of(), Map.of())).isTrue();
        assertThat(RuleEngine.matches(null, Map.of())).isTrue();
        assertThat(RuleEngine.matches(List.of(STAGE, new RuleEngine.Condition("amount", "GT", "1000000")), Map.of("stageId", "Proposal", "amount", 1500000))).isTrue();
        assertThat(RuleEngine.matches(List.of(STAGE, new RuleEngine.Condition("amount", "GT", "1000000")), Map.of("stageId", "proposal", "amount", 500))).isFalse();
    }
    @Test void operators() {
        assertThat(RuleEngine.matches(List.of(new RuleEngine.Condition("priority", "IN", "HIGH|URGENT")), Map.of("priority", "urgent"))).isTrue();
        assertThat(RuleEngine.matches(List.of(new RuleEngine.Condition("source", "NOT_EQUALS", "REFERRAL")), Map.of())).isTrue();
        assertThat(RuleEngine.matches(List.of(new RuleEngine.Condition("jobTitle", "CONTAINS", "chief")), Map.of("jobTitle", "Chief Executive"))).isTrue();
        assertThat(RuleEngine.matches(List.of(new RuleEngine.Condition("phone", "EXISTS", "")), Map.of("phone", " "))).isFalse();
        assertThat(RuleEngine.matches(List.of(new RuleEngine.Condition("amount", "GT", "abc")), Map.of("amount", 5))).isFalse();
    }
    @Test void validationExplainsEachProblem() {
        var ok = new RuleEngine.Action("CREATE_FOLLOW_UP", Map.of("subject", "Call", "dueInDays", "2"));
        assertThat(RuleEngine.validate("R", "LEAD_CREATED", List.of(), List.of(ok))).isEmpty();
        assertThat(RuleEngine.validate("", "NOPE", List.of(), List.of())).hasSize(3);
        assertThat(RuleEngine.validate("R", "LEAD_CREATED", List.of(new RuleEngine.Condition("x", "GT", "")), List.of(ok))).anyMatch(s -> s.contains("needs a value"));
        assertThat(RuleEngine.validate("R", "LEAD_CREATED", null, List.of(new RuleEngine.Action("CREATE_FOLLOW_UP", Map.of("subject", "x", "dueInDays", "999"))))).anyMatch(s -> s.contains("0 to 365"));
        assertThat(RuleEngine.validate("R", "LEAD_CREATED", null, List.of(new RuleEngine.Action("ASSIGN_OWNER", Map.of("ownerEmail", "nope"))))).anyMatch(s -> s.contains("e-mail"));
        assertThat(RuleEngine.validate("R", "LEAD_CREATED", null, List.of(new RuleEngine.Action("DELETE_EVERYTHING", Map.of())))).anyMatch(s -> s.contains("isn't something"));
    }

    // ── report maths ──
    @Test void winRateAndConversion() {
        assertThat(ReportMath.winRate(3, 1)).isEqualByComparingTo("75.0");
        assertThat(ReportMath.winRate(0, 0)).isNull();
        assertThat(ReportMath.conversionRate(8, 2)).isEqualByComparingTo("25.0");
        assertThat(ReportMath.conversionRate(0, 0)).isNull();
    }
    @Test void averageCycle() {
        assertThat(ReportMath.avgCycleDays(List.of())).isNull();
        assertThat(ReportMath.avgCycleDays(List.of(new LocalDate[]{LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 11)}, new LocalDate[]{LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 21)}))).isEqualTo(15.0);
    }
    @Test void forecastGroupsByCurrencyAndMonth_andKeepsUndatedDealsVisible() {
        var f = ReportMath.forecastByMonth(List.of(
                new ReportMath.DealFact(new BigDecimal("1000000"), "INR", 50, LocalDate.of(2027, 3, 10)),
                new ReportMath.DealFact(new BigDecimal("500000"), "INR", 20, LocalDate.of(2027, 3, 28)),
                new ReportMath.DealFact(new BigDecimal("2000"), "USD", 100, LocalDate.of(2027, 4, 1)),
                new ReportMath.DealFact(new BigDecimal("300000"), "INR", 10, null),
                new ReportMath.DealFact(null, "INR", 10, null)));
        assertThat(f.keySet()).containsExactly("INR", "USD");
        assertThat(f.get("INR").get("2027-03").count()).isEqualTo(2);
        assertThat(f.get("INR").get("2027-03").total()).isEqualByComparingTo("1500000");
        assertThat(f.get("INR").get("2027-03").weighted()).isEqualByComparingTo("600000");
        assertThat(f.get("INR").get("none").count()).isEqualTo(1);
        assertThat(f.get("USD").get("2027-04").weighted()).isEqualByComparingTo("2000");
    }
}
