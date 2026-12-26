package com.prowosma.backend.hr.payroll;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PayBankMatchTest {
    private static PayBankMatch.Slip slip(String no, String name, String net) { return new PayBankMatch.Slip("id" + no, no, name, new BigDecimal(net)); }
    private static PayBankMatch.Result run(List<PayBankMatch.Slip> slips, String csv, List<String> problems) { return PayBankMatch.match(slips, PayBankMatch.parse(csv, problems), problems); }

    @Test void amountsAreReadStrictlyAndNeverGuessed() {
        assertThat(PayBankMatch.amount("1,23,456.78", false)).isEqualByComparingTo("123456.78");
        assertThat(PayBankMatch.amount("40,280.50", false)).isEqualByComparingTo("40280.50");
        assertThat(PayBankMatch.amount("40280,50", true)).isEqualByComparingTo("40280.50");
        assertThatThrownBy(() -> PayBankMatch.amount("40280,50", false)).isInstanceOf(NumberFormatException.class);
        assertThatThrownBy(() -> PayBankMatch.amount("1e999999999", false)).isInstanceOf(NumberFormatException.class);
        assertThatThrownBy(() -> PayBankMatch.amount("12,34,5", false)).isInstanceOf(NumberFormatException.class);
        assertThat(PayBankMatch.amount("(500.00)", false)).isEqualByComparingTo("-500.00");
        assertThat(PayBankMatch.amount("0.00", false)).isNull();
    }

    @Test void aSemicolonFileWithDecimalCommasMatchesTheRightAmount() {
        var r = run(List.of(slip("E1", "Ann T", "40280.50")), "Date;Narration;Debit\n01-04-2025;Ann T;40280,50\n", new ArrayList<>());
        assertThat(r.matched()).hasSize(1);
    }

    @Test void aSignedAmountColumnOnlyCountsNegativesAsMoneyOutAndFlagsReturnedSalary() {
        var problems = new ArrayList<String>();
        var r = run(List.of(slip("E1", "Ann T", "20000.00")), "Date,Narration,Amount\n1,Salary Ann T,-20000.00\n2,Returned salary,20000.00\n", problems);
        assertThat(r.matched()).hasSize(1);
        assertThat(r.possibleReturns()).hasSize(1);
        var all = PayBankMatch.parse("Date,Narration,Amount\n1,x,500.00\n", new ArrayList<>());
        assertThat(all.notes()).hasSize(1);
    }

    @Test void aNegativeInTheDebitColumnIsAReversalNotAPayment() {
        var problems = new ArrayList<String>();
        var r = run(List.of(slip("E1", "Ann T", "20000.00")), "Date,Narration,Debit,Credit\n1,Salary,-20000.00,\n", problems);
        assertThat(r.matched()).isEmpty(); assertThat(problems).hasSize(1);
    }

    @Test void namesMustMatchWholeWordsAndAmountOnlyNeverStealsALineThatNamesSomeoneElse() {
        var slips = List.of(slip("E1", "Ann T", "100.00"), slip("E2", "Bob T", "100.00"));
        // "Joann Thomas" is not Ann T; the line names nobody in the run and two people share the amount, so nothing is guessed
        var r = run(slips, "Date,Narration,Debit\n1,Joann Thomas,100.00\n", new ArrayList<>());
        assertThat(r.matched()).isEmpty();
        // a line naming Bob is not given to Ann by amount alone
        var r2 = run(List.of(slip("E1", "Ann T", "100.00")), "Date,Narration,Debit\n1,Pay to Bob Roy,100.00\n", new ArrayList<>());
        assertThat(r2.matched()).hasSize(1); // Bob is not in this run, so the line names nobody here
        var r3 = run(List.of(slip("E1", "Ann T", "100.00"), slip("E2", "Bob T", "50.00")), "Date,Narration,Debit\n1,Bob T,100.00\n", new ArrayList<>());
        assertThat(r3.matched()).isEmpty();
        // two people with the same net named on one line: only the employee number settles it
        var r4 = run(slips, "Date,Narration,Debit\n1,Ann T and Bob T E2,100.00\n2,other,100.00\n", new ArrayList<>());
        assertThat(r4.matched()).extracting(m -> m.slip().employeeNumber() + ":" + m.how()).containsExactly("E2:AMOUNT_AND_NAME", "E1:AMOUNT_ONLY");
        var r5 = run(slips, "Date,Narration,Debit\n1,Ann T and Bob T E2,100.00\n", new ArrayList<>());
        assertThat(r5.matched()).extracting(m -> m.slip().employeeNumber()).containsExactly("E2");
    }

    @Test void oneDebitForTheWholeRunIsFlaggedNotMatched() {
        var r = run(List.of(slip("E1", "Ann T", "100.00"), slip("E2", "Bob T", "50.00")), "Date,Narration,Debit\n1,Bulk salary,150.00\n", new ArrayList<>());
        assertThat(r.matched()).isEmpty(); assertThat(r.lumpSum()).hasSize(1); assertThat(r.notFound()).hasSize(2);
    }
}
