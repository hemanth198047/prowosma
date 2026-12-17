package com.prowosma.backend.accounting;

import com.prowosma.backend.accounting.app.AccJournals;
import com.prowosma.backend.accounting.core.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The accounting rules with no database: every rule is checked on its own. */
class AccountingCoreTest {

    static JournalRules.LineIn dr(String acc, String amt) { return new JournalRules.LineIn(acc, new BigDecimal(amt), null, null); }
    static JournalRules.LineIn cr(String acc, String amt) { return new JournalRules.LineIn(acc, null, new BigDecimal(amt), null); }
    static String codeOf(Throwable t) { return ((AccException) t).getCode(); }

    @Test void balancedEntryIsAccepted() {
        JournalRules.Checked c = JournalRules.check(List.of(dr("a", "100.50"), cr("b", "100.5")), "INR");
        assertThat(c.total()).isEqualByComparingTo("100.50");
        assertThat(c.lines().get(1).credit().scale()).isEqualTo(2);
    }

    @Test void manyLinesThatBalanceAreAccepted() {
        JournalRules.Checked c = JournalRules.check(List.of(dr("a", "10.00"), dr("b", "20.00"), cr("c", "5.00"), cr("d", "25.00")), "USD");
        assertThat(c.total()).isEqualByComparingTo("30.00");
    }

    @Test void unbalancedEntryIsRefusedWithBothTotals() {
        assertThatThrownBy(() -> JournalRules.check(List.of(dr("a", "100.00"), cr("b", "99.99")), "INR"))
                .isInstanceOf(AccException.class).satisfies(t -> assertThat(codeOf(t)).isEqualTo("UNBALANCED"))
                .satisfies(t -> assertThat(((AccException) t).getDetail()).containsKeys("debits", "credits"));
    }

    @Test void aSingleLineOrNoLinesIsRefused() {
        assertThatThrownBy(() -> JournalRules.check(List.of(dr("a", "1")), "INR")).satisfies(t -> assertThat(codeOf(t)).isEqualTo("TOO_FEW_LINES"));
        assertThatThrownBy(() -> JournalRules.check(null, "INR")).satisfies(t -> assertThat(codeOf(t)).isEqualTo("TOO_FEW_LINES"));
    }

    @Test void negativeBothSidesAndEmptyLinesAreRefused() {
        assertThatThrownBy(() -> JournalRules.check(List.of(dr("a", "-5"), cr("b", "-5")), "INR")).satisfies(t -> assertThat(codeOf(t)).isEqualTo("NEGATIVE_AMOUNT"));
        assertThatThrownBy(() -> JournalRules.check(List.of(new JournalRules.LineIn("a", BigDecimal.ONE, BigDecimal.ONE, null), cr("b", "1")), "INR")).satisfies(t -> assertThat(codeOf(t)).isEqualTo("BOTH_SIDES"));
        assertThatThrownBy(() -> JournalRules.check(List.of(new JournalRules.LineIn("a", BigDecimal.ZERO, BigDecimal.ZERO, null), cr("b", "1")), "INR")).satisfies(t -> assertThat(codeOf(t)).isEqualTo("EMPTY_LINE"));
        assertThatThrownBy(() -> JournalRules.check(List.of(dr(" ", "1"), cr("b", "1")), "INR")).satisfies(t -> assertThat(codeOf(t)).isEqualTo("LINE_ACCOUNT"));
    }

    @Test void amountsAreNeverRoundedSilently() {
        assertThatThrownBy(() -> JournalRules.check(List.of(dr("a", "10.005"), cr("b", "10.005")), "INR")).satisfies(t -> assertThat(codeOf(t)).isEqualTo("AMOUNT_PRECISION"));
        // a currency with no minor unit
        assertThatThrownBy(() -> JournalRules.check(List.of(dr("a", "10.5"), cr("b", "10.5")), "JPY")).satisfies(t -> assertThat(codeOf(t)).isEqualTo("AMOUNT_PRECISION"));
        assertThat(JournalRules.check(List.of(dr("a", "10"), cr("b", "10")), "JPY").total()).isEqualByComparingTo("10");
        assertThat(JournalRules.check(List.of(dr("a", "1.123"), cr("b", "1.123")), "KWD").total()).isEqualByComparingTo("1.123");
    }

    @Test void decimalArithmeticIsExact() {
        // 0.1 + 0.2 must equal 0.3 (it does not with double)
        assertThat(JournalRules.check(List.of(dr("a", "0.10"), dr("b", "0.20"), cr("c", "0.30")), "INR").total()).isEqualByComparingTo("0.30");
    }

    @Test void moreThanMaxLinesIsRefused() {
        java.util.ArrayList<JournalRules.LineIn> l = new java.util.ArrayList<>();
        for (int i = 0; i < JournalRules.MAX_LINES + 1; i++) l.add(i % 2 == 0 ? dr("a", "1") : cr("b", "1"));
        assertThatThrownBy(() -> JournalRules.check(l, "INR")).satisfies(t -> assertThat(codeOf(t)).isEqualTo("TOO_MANY_LINES"));
    }

    @Test void swappingTurnsDebitsIntoCreditsAndStillBalances() {
        JournalRules.Checked c = JournalRules.check(List.of(dr("a", "75.00"), cr("b", "75.00")), "INR");
        List<JournalRules.LineIn> s = JournalRules.swapped(c.lines());
        assertThat(s.get(0).credit()).isEqualByComparingTo("75.00");
        assertThat(s.get(1).debit()).isEqualByComparingTo("75.00");
        assertThat(JournalRules.check(s, "INR").total()).isEqualByComparingTo("75.00");
    }

    // ── posting dates ──
    static final List<PostingGate.Year> YEARS = List.of(
            new PostingGate.Year("FY25", "2025-04-01", "2026-03-31", false),
            new PostingGate.Year("FY26", "2026-04-01", "2027-03-31", true));

    @Test void aDateInAnOpenYearAfterTheLockIsAllowed() {
        PostingGate.check("2026-04-01", YEARS, "2026-03-31");
        PostingGate.check("2027-03-31", YEARS, null);
    }

    @Test void lockDateIsInclusive() {
        assertThatThrownBy(() -> PostingGate.check("2026-05-10", YEARS, "2026-05-10")).satisfies(t -> assertThat(codeOf(t)).isEqualTo("PERIOD_LOCKED"));
        assertThatThrownBy(() -> PostingGate.check("2026-05-09", YEARS, "2026-05-10")).satisfies(t -> assertThat(codeOf(t)).isEqualTo("PERIOD_LOCKED"));
        PostingGate.check("2026-05-11", YEARS, "2026-05-10");
    }

    @Test void closedYearsAndUncoveredDatesAreRefused() {
        assertThatThrownBy(() -> PostingGate.check("2025-12-01", YEARS, null)).satisfies(t -> assertThat(codeOf(t)).isEqualTo("FISCAL_YEAR_CLOSED"));
        assertThatThrownBy(() -> PostingGate.check("2028-01-01", YEARS, null)).satisfies(t -> assertThat(codeOf(t)).isEqualTo("NO_FISCAL_YEAR"));
        assertThatThrownBy(() -> PostingGate.check("2024-01-01", List.of(), null)).satisfies(t -> assertThat(codeOf(t)).isEqualTo("NO_FISCAL_YEAR"));
    }

    @Test void badDatesAreRefused() {
        assertThatThrownBy(() -> PostingGate.parse("10/04/2026", "date")).satisfies(t -> assertThat(codeOf(t)).isEqualTo("DATE_FORMAT"));
        assertThatThrownBy(() -> PostingGate.parse("", "date")).satisfies(t -> assertThat(codeOf(t)).isEqualTo("DATE_REQUIRED"));
        assertThatThrownBy(() -> PostingGate.parse("2026-02-30", "date")).satisfies(t -> assertThat(codeOf(t)).isEqualTo("DATE_FORMAT"));
    }

    // ── roles, chart, money ──
    @Test void rolesAreLeastPrivilege() {
        assertThat(AccRole.VIEWER.can(AccAction.READ)).isTrue();
        assertThat(AccRole.VIEWER.can(AccAction.POST_JOURNAL)).isFalse();
        assertThat(AccRole.ACCOUNTANT.can(AccAction.POST_JOURNAL)).isTrue();
        assertThat(AccRole.ACCOUNTANT.can(AccAction.MANAGE_PERIODS)).isFalse();
        assertThat(AccRole.ACCOUNTANT.can(AccAction.MANAGE_MEMBERS)).isFalse();
        assertThat(AccRole.ACCOUNTANT.can(AccAction.APPROVE_JOURNAL)).isFalse();   // maker-checker: preparing is not approving
        assertThat(AccRole.VIEWER.can(AccAction.APPROVE_JOURNAL)).isFalse();
        assertThat(AccRole.ACC_ADMIN.actions()).containsExactlyInAnyOrder(AccAction.values());
        assertThat(AccRole.parse("accountant")).isEqualTo(AccRole.ACCOUNTANT);
        assertThat(AccRole.parse("nonsense")).isNull();
    }

    @Test void rootTypesKnowTheirNormalSide() {
        assertThat(AccRootType.ASSET.debitNormal()).isTrue();
        assertThat(AccRootType.EXPENSE.debitNormal()).isTrue();
        assertThat(AccRootType.LIABILITY.debitNormal()).isFalse();
        assertThat(AccRootType.EQUITY.debitNormal()).isFalse();
        assertThat(AccRootType.INCOME.debitNormal()).isFalse();
        assertThatThrownBy(() -> AccRootType.parse("PROFIT")).isInstanceOf(AccException.class);
    }

    @Test void theStarterChartIsConsistent() {
        java.util.Set<String> codes = new java.util.HashSet<>();
        java.util.Map<String, DefaultChart.Row> by = new java.util.HashMap<>();
        for (DefaultChart.Row r : DefaultChart.ROWS) {
            assertThat(codes.add(r.code())).as("unique code " + r.code()).isTrue();
            if (r.parent() != null) {
                DefaultChart.Row p = by.get(r.parent());
                assertThat(p).as("parent of " + r.code() + " is listed first").isNotNull();
                assertThat(p.group()).as("parent of " + r.code() + " is a group").isTrue();
                assertThat(p.type()).isEqualTo(r.type());
            }
            by.put(r.code(), r);
        }
        assertThat(DefaultChart.ROWS.stream().map(DefaultChart.Row::type).distinct().count()).isEqualTo(5);
    }

    @Test void fingerprintIgnoresNothingThatMatters() {
        List<JournalRules.LineIn> a = JournalRules.check(List.of(dr("a", "5.00"), cr("b", "5.00")), "INR").lines();
        String base = AccJournals.fingerprint("2026-04-01", "INR", "m", "r", a);
        assertThat(AccJournals.fingerprint("2026-04-01", "INR", "m", "r", a)).isEqualTo(base);
        assertThat(AccJournals.fingerprint("2026-04-02", "INR", "m", "r", a)).isNotEqualTo(base);
        assertThat(AccJournals.fingerprint("2026-04-01", "INR", "m2", "r", a)).isNotEqualTo(base);
        assertThat(AccJournals.fingerprint("2026-04-01", "INR", "m", "r", JournalRules.check(List.of(dr("a", "5.01"), cr("b", "5.01")), "INR").lines())).isNotEqualTo(base);
        assertThat(AccJournals.fingerprint("2026-04-01", "INR", "m", "r", JournalRules.check(List.of(dr("b", "5.00"), cr("a", "5.00")), "INR").lines())).isNotEqualTo(base);
    }

    @Test void postedEntriesCanNotBeUpdatedOrDeletedThroughTheService() {
        for (Method m : AccJournals.class.getDeclaredMethods()) {
            String n = m.getName().toLowerCase(Locale.ROOT);
            assertThat(n).as("AccJournals." + m.getName()).doesNotStartWith("update").doesNotStartWith("delete").doesNotStartWith("remove").doesNotStartWith("edit");
        }
    }
}
