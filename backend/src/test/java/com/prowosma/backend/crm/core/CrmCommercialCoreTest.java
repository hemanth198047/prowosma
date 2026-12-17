package com.prowosma.backend.crm.core;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

class CrmCommercialCoreTest {
    private static QuoteMath.Line line(String d, String q, String p, String disc, String tax) {
        return new QuoteMath.Line(d, new BigDecimal(q), new BigDecimal(p), disc == null ? null : new BigDecimal(disc), tax == null ? null : new BigDecimal(tax));
    }

    @Test void quoteAddsUpWithTax() {
        // ABC Technologies: 15 lakh licence + 18% GST
        var t = QuoteMath.price(List.of(line("Annual licence", "1", "1500000", null, "18")), "INR");
        assertThat(t.subtotal()).isEqualByComparingTo("1500000");
        assertThat(t.tax()).isEqualByComparingTo("270000");
        assertThat(t.total()).isEqualByComparingTo("1770000");
        assertThat(t.needsApproval()).isFalse();
    }
    @Test void discountReducesNetAndTaxIsOnNet() {
        var t = QuoteMath.price(List.of(line("Seats", "10", "1000", "10", "18")), "INR");
        assertThat(t.list()).isEqualByComparingTo("10000");
        assertThat(t.discount()).isEqualByComparingTo("1000");
        assertThat(t.subtotal()).isEqualByComparingTo("9000");
        assertThat(t.tax()).isEqualByComparingTo("1620");
        assertThat(t.total()).isEqualByComparingTo("10620");
    }
    @Test void bigDiscountNeedsApprovalButExactlyTheLimitDoesNot() {
        assertThat(QuoteMath.price(List.of(line("a", "1", "100", "15", null)), "INR").needsApproval()).isFalse();
        assertThat(QuoteMath.price(List.of(line("a", "1", "100", "15.5", null)), "INR").needsApproval()).isTrue();
    }
    @Test void linesAlwaysSumToTheTotal() {
        var t = QuoteMath.price(List.of(line("a", "3", "33.33", "7", "5"), line("b", "7", "19.99", "0", "12")), "USD");
        BigDecimal sum = t.lines().stream().map(QuoteMath.LineTotal::gross).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(sum).isEqualByComparingTo(t.total());
    }
    @Test void badLinesAreExplained() {
        assertThat(QuoteMath.validate(List.of(), "INR")).anyMatch(s -> s.contains("at least one line"));
        assertThat(QuoteMath.validate(List.of(line("", "0", "-1", "120", "-5")), "INR")).hasSize(5);
        assertThat(QuoteMath.validate(List.of(line("a", "1", "1", null, null)), "XXQ")).anyMatch(s -> s.contains("currency"));
        assertThatThrownBy(() -> QuoteMath.price(List.of(), "INR")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void currencyWithNoDecimalsRoundsToWholeUnits() {
        var t = QuoteMath.price(List.of(line("a", "1", "999.5", null, "10")), "JPY");
        assertThat(t.subtotal().scale()).isZero();
    }

    private static final Instant T0 = Instant.parse("2027-01-04T09:00:00Z");
    @Test void slaTargetsGetLongerWithLowerPriority() {
        assertThat(SlaPolicy.targets("URGENT").resolution()).isLessThan(SlaPolicy.targets("HIGH").resolution());
        assertThat(SlaPolicy.targets("HIGH").resolution()).isLessThan(SlaPolicy.targets("LOW").resolution());
        assertThat(SlaPolicy.targets(null)).isEqualTo(SlaPolicy.targets("MEDIUM"));
    }
    @Test void slaStates() {
        Instant due = SlaPolicy.due(T0, SlaPolicy.targets("HIGH").resolution(), 0);
        assertThat(SlaPolicy.state(T0, due, null, T0.plusSeconds(3600))).isEqualTo(SlaPolicy.State.ON_TRACK);
        assertThat(SlaPolicy.state(T0, due, null, due.minusSeconds(600))).isEqualTo(SlaPolicy.State.AT_RISK);
        assertThat(SlaPolicy.state(T0, due, null, due.plusSeconds(1))).isEqualTo(SlaPolicy.State.BREACHED);
        assertThat(SlaPolicy.state(T0, due, due.minusSeconds(5), due.plusSeconds(999))).isEqualTo(SlaPolicy.State.MET);
        assertThat(SlaPolicy.state(T0, due, due.plusSeconds(5), due.plusSeconds(999))).isEqualTo(SlaPolicy.State.BREACHED);
    }
    @Test void timeWaitingOnTheCustomerExtendsTheTarget() {
        Instant due = SlaPolicy.due(T0, SlaPolicy.targets("URGENT").resolution(), 7200);
        assertThat(due).isEqualTo(T0.plusSeconds(4 * 3600 + 7200));
    }

    @Test void contractTermAndRenewal() {
        LocalDate start = LocalDate.of(2027, 4, 1);
        LocalDate end = ContractDates.endFromTerm(start, 12);
        assertThat(end).isEqualTo(LocalDate.of(2028, 3, 31));
        assertThat(ContractDates.renewalReminder(end, 60)).isEqualTo(LocalDate.of(2028, 1, 31));
        assertThat(ContractDates.state(start, end, 60, LocalDate.of(2027, 3, 1))).isEqualTo(ContractDates.State.UPCOMING);
        assertThat(ContractDates.state(start, end, 60, LocalDate.of(2027, 8, 1))).isEqualTo(ContractDates.State.ACTIVE);
        assertThat(ContractDates.state(start, end, 60, LocalDate.of(2028, 2, 10))).isEqualTo(ContractDates.State.RENEWAL_DUE);
        assertThat(ContractDates.state(start, end, 60, LocalDate.of(2028, 4, 1))).isEqualTo(ContractDates.State.EXPIRED);
        assertThat(ContractDates.state(null, end, 60, LocalDate.now())).isEqualTo(ContractDates.State.DRAFT_DATES);
        assertThatThrownBy(() -> ContractDates.endFromTerm(start, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
