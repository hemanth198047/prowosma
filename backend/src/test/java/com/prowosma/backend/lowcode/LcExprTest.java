package com.prowosma.backend.lowcode;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** The tenant expression language must compute exactly, and must refuse anything that could run code or run away. */
class LcExprTest {
    private static Object ev(String e, Map<String, Object> v) { return LcExpr.eval(e, v); }
    private static BigDecimal n(String s) { return new BigDecimal(s); }

    @Test void arithmeticIsExactDecimalNotFloating() {
        assertEquals(0, n("0.3").compareTo((BigDecimal) ev("0.1 + 0.2", Map.of())));
        assertEquals(0, n("14").compareTo((BigDecimal) ev("2 + 3 * 4", Map.of())));
        assertEquals(0, n("20").compareTo((BigDecimal) ev("(2 + 3) * 4", Map.of())));
    }
    @Test void fieldsAndFunctions() {
        Map<String, Object> v = Map.of("qty", n("3"), "price", n("19.99"), "name", "Widget");
        assertEquals(0, n("59.97").compareTo((BigDecimal) ev("{qty} * {price}", v)));
        assertEquals(0, n("60.0").compareTo((BigDecimal) ev("round({qty} * {price}, 1)", v)));
        assertEquals("WIDGET", ev("upper({name})", v));
        assertEquals(Boolean.TRUE, ev("contains({name}, 'idg')", v));
        assertEquals("big", ev("if({qty} > 2, 'big', 'small')", v));
        assertEquals(0, n("3").compareTo((BigDecimal) ev("min({qty}, 10)", v)));
    }
    @Test void divisionByZeroAndBadInputAreRefusedNotCrashes() {
        assertNull(ev("1 / 0", Map.of()));   // by design: dividing by zero gives empty, never a crash
        assertThrows(LcExpr.ExprException.class, () -> ev("", Map.of()));
        assertThrows(LcExpr.ExprException.class, () -> ev("1 +", Map.of()));
        assertThrows(LcExpr.ExprException.class, () -> ev("1 2", Map.of()));
    }
    @Test void cannotCallCodeOrReachOutside() {
        for (String bad : new String[]{"System.exit(0)", "Runtime.getRuntime()", "exec('ls')", "open('/etc/passwd')", "{a}.getClass()", "eval('1')", "T(java.lang.Runtime)", "new java.io.File('x')"})
            assertThrows(LcExpr.ExprException.class, () -> ev(bad, Map.of("a", "x")), bad);
    }
    @Test void lengthAndDepthAreCapped() {
        assertThrows(LcExpr.ExprException.class, () -> ev("1+".repeat(300) + "1", Map.of()));
        assertThrows(LcExpr.ExprException.class, () -> ev("(".repeat(60) + "1" + ")".repeat(60), Map.of()));
    }
    @Test void missingFieldIsEmptyNotAnError() {
        assertEquals(Boolean.TRUE, ev("isEmpty({nothing})", Map.of()));
    }
}
