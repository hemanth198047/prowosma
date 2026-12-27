package com.prowosma.backend.planning;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlanFormulaTest {
    static final Map<String, BigDecimal> V = Map.of("price", new BigDecimal("12.5"), "units", new BigDecimal("40"), "month", new BigDecimal("3"), "rate", BigDecimal.ZERO);
    static BigDecimal e(String f) { return PlanFormula.eval(f, V); }

    @Test void followsTheUsualOrderOfWorkingAndBrackets() {
        assertThat(e("2 + 3 * 4")).isEqualByComparingTo("14");
        assertThat(e("(2 + 3) * 4")).isEqualByComparingTo("20");
        assertThat(e("-2 * -3")).isEqualByComparingTo("6");
        assertThat(e("10 - 4 - 3")).isEqualByComparingTo("3");
        assertThat(e("100 / 8 / 5")).isEqualByComparingTo("2.5");
    }
    @Test void usesDriversAndTheMonthNumber() {
        assertThat(e("price * units")).isEqualByComparingTo("500");
        assertThat(e("Units * (1 + month * 0.1)")).isEqualByComparingTo("52");
    }
    @Test void functionsAndConditions() {
        assertThat(e("min(price, units, 3)")).isEqualByComparingTo("3");
        assertThat(e("max(price, 20)")).isEqualByComparingTo("20");
        assertThat(e("abs(0 - 7)")).isEqualByComparingTo("7");
        assertThat(e("round(10 / 3, 2)")).isEqualByComparingTo("3.33");
        assertThat(e("if(month >= 4, 100, 10)")).isEqualByComparingTo("10");
        assertThat(e("if(month >= 3, units * 2, 0)")).isEqualByComparingTo("80");
        assertThat(e("if(month == 3, 1, 2)")).isEqualByComparingTo("1");
        assertThat(e("if(month == 3, 0, units / (month - 3))")).as("the branch not taken is never worked out").isEqualByComparingTo("0");
        assertThat(e("if(month != 3, units / (month - 3), 7)")).isEqualByComparingTo("7");
        assertThatThrownBy(() -> e("if(month == 3, units / (month - 3), 0)")).hasMessageContaining("divides by zero");
    }
    @Test void reportsProblemsInPlainWords() {
        assertThatThrownBy(() -> e("1 / rate")).hasMessageContaining("divides by zero");
        assertThatThrownBy(() -> e("price *")).hasMessageContaining("ends too soon");
        assertThatThrownBy(() -> e("(1 + 2")).hasMessageContaining("closing bracket");
        assertThatThrownBy(() -> e("nope + 1")).hasMessageContaining("not a driver");
        assertThatThrownBy(() -> e("sqrt(4)")).hasMessageContaining("Unknown function");
        assertThatThrownBy(() -> e("1 + 2 )")).hasMessageContaining("Unexpected");
        assertThatThrownBy(() -> e("1; drop")).hasMessageContaining("Unexpected");
        assertThatThrownBy(() -> e("T(java.lang.Runtime).exec(\"x\")")).isInstanceOf(PlanFormula.FormulaException.class);
        assertThatThrownBy(() -> e("")).hasMessageContaining("empty");
        assertThatThrownBy(() -> e("(".repeat(60) + "1" + ")".repeat(60))).hasMessageContaining("nested");
        assertThatThrownBy(() -> e("1".repeat(301))).hasMessageContaining("300");
        assertThatThrownBy(() -> e("if(1, 2)")).hasMessageContaining("if needs");
        assertThatThrownBy(() -> e("if(1, 2, 3, 4)")).hasMessageContaining("closing bracket");
    }
    @Test void listsTheNamesAFormulaUses() {
        assertThat(PlanFormula.names("price * units + max(month, rate)")).containsExactlyInAnyOrder("price", "units", "month", "rate");
        assertThat(PlanFormula.names("1 / 0")).isEmpty();   // reading it does not work it out
    }
}
