package com.prowosma.backend.planning;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A small formula language for plan lines, written by hand (never handed to a script engine): numbers, driver names, the word {@code month} (1 to 12),
 * {@code + - * /}, brackets, a leading minus, and the functions {@code min}, {@code max}, {@code abs}, {@code round} and {@code if(test, then, else)} where the
 * test is a number (non-zero is true) or a comparison written with {@code < <= > >= == !=}. Division by zero is an error, not a silent zero.
 */
final class PlanFormula {
    static final int MAX_LENGTH = 300, MAX_DEPTH = 25;
    private static final MathContext MC = new MathContext(20, RoundingMode.HALF_UP);
    private static final Set<String> FUNCTIONS = Set.of("min", "max", "abs", "round", "if");

    /** A formula that cannot be read or worked out; the message is meant for the person who typed it. */
    static final class FormulaException extends RuntimeException { FormulaException(String m) { super(m); } }

    private final String src; private int pos; private int depth;
    private final Map<String, BigDecimal> vars;
    private final Set<String> used = new java.util.LinkedHashSet<>();

    private PlanFormula(String src, Map<String, BigDecimal> vars) { this.src = src; this.vars = vars; }

    /** Works the formula out with the given names (lower case). */
    static BigDecimal eval(String formula, Map<String, BigDecimal> vars) {
        PlanFormula p = new PlanFormula(check(formula), vars);
        BigDecimal v = p.parseComparison();
        p.skip();
        if (p.pos < p.src.length()) throw new FormulaException("Unexpected \"" + p.src.charAt(p.pos) + "\" at position " + (p.pos + 1) + ".");
        return v;
    }

    /** The names a formula uses, so the caller can check that each is a driver. Reads the formula without working it out. */
    static Set<String> names(String formula) {
        PlanFormula p = new PlanFormula(check(formula), null);
        p.parseComparison(); p.skip();
        if (p.pos < p.src.length()) throw new FormulaException("Unexpected \"" + p.src.charAt(p.pos) + "\" at position " + (p.pos + 1) + ".");
        return p.used;
    }

    private static String check(String f) {
        if (f == null || f.isBlank()) throw new FormulaException("The formula is empty.");
        if (f.length() > MAX_LENGTH) throw new FormulaException("A formula can be up to " + MAX_LENGTH + " characters.");
        return f;
    }

    private int skipping;   // above zero while reading the branch of an if() that is not taken: read it, never work it out
    private boolean eval() { return vars != null && skipping == 0; }
    private void skip() { while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++; }
    private boolean eat(String s) { skip(); if (src.startsWith(s, pos)) { pos += s.length(); return true; } return false; }

    private BigDecimal parseComparison() {
        BigDecimal l = parseSum();
        skip();
        for (String op : new String[]{"<=", ">=", "==", "!=", "<", ">"}) {
            if (eat(op)) {
                BigDecimal r = parseSum();
                if (!eval()) return BigDecimal.ZERO;
                int c = l.compareTo(r);
                boolean t = switch (op) { case "<=" -> c <= 0; case ">=" -> c >= 0; case "==" -> c == 0; case "!=" -> c != 0; case "<" -> c < 0; default -> c > 0; };
                return t ? BigDecimal.ONE : BigDecimal.ZERO;
            }
        }
        return l;
    }

    private BigDecimal parseSum() {
        BigDecimal v = parseProduct();
        while (true) {
            if (eat("+")) { BigDecimal r = parseProduct(); if (eval()) v = v.add(r, MC); }
            else if (eat("-")) { BigDecimal r = parseProduct(); if (eval()) v = v.subtract(r, MC); }
            else return v;
        }
    }

    private BigDecimal parseProduct() {
        BigDecimal v = parseUnary();
        while (true) {
            if (eat("*")) { BigDecimal r = parseUnary(); if (eval()) v = v.multiply(r, MC); }
            else if (eat("/")) { BigDecimal r = parseUnary(); if (eval()) { if (r.signum() == 0) throw new FormulaException("The formula divides by zero."); v = v.divide(r, MC); } }
            else return v;
        }
    }

    private BigDecimal parseUnary() {
        if (eat("-")) { BigDecimal v = parseUnary(); return eval() ? v.negate() : v; }
        if (eat("+")) return parseUnary();
        return parseAtom();
    }

    private BigDecimal parseAtom() {
        skip();
        if (++depth > MAX_DEPTH) throw new FormulaException("The formula is nested too deeply.");
        try {
            if (pos >= src.length()) throw new FormulaException("The formula ends too soon.");
            char ch = src.charAt(pos);
            if (ch == '(') { pos++; BigDecimal v = parseComparison(); if (!eat(")")) throw new FormulaException("A closing bracket is missing."); return v; }
            if (Character.isDigit(ch) || ch == '.') {
                int s = pos; while (pos < src.length() && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '.')) pos++;
                try { return new BigDecimal(src.substring(s, pos)); } catch (NumberFormatException e) { throw new FormulaException("\"" + src.substring(s, pos) + "\" is not a number."); }
            }
            if (Character.isLetter(ch) || ch == '_') {
                int s = pos; while (pos < src.length() && (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '_')) pos++;
                String name = src.substring(s, pos).toLowerCase(Locale.ROOT);
                skip();
                if (pos < src.length() && src.charAt(pos) == '(') {
                    if (!FUNCTIONS.contains(name)) throw new FormulaException("Unknown function \"" + name + "\". Use min, max, abs, round or if.");
                    pos++;
                    if (name.equals("if")) return ifCall();
                    List<BigDecimal> args = new ArrayList<>();
                    if (!eat(")")) { do args.add(parseComparison()); while (eat(",")); if (!eat(")")) throw new FormulaException("A closing bracket is missing."); }
                    return call(name, args);
                }
                used.add(name);
                if (!eval()) return BigDecimal.ZERO;
                BigDecimal v = vars.get(name);
                if (v == null) throw new FormulaException("\"" + name + "\" is not a driver.");
                return v;
            }
            throw new FormulaException("Unexpected \"" + ch + "\" at position " + (pos + 1) + ".");
        } finally { depth--; }
    }

    /** if(test, then, else): only the branch that is taken is worked out, so if(month == 3, 0, 100 / (month - 3)) is fine in March. */
    private BigDecimal ifCall() {
        BigDecimal test = parseComparison();
        if (!eat(",")) throw new FormulaException("if needs a test, a value when true and a value when false.");
        boolean yes = eval() && test.signum() != 0;
        boolean live = eval();
        if (live && !yes) skipping++;
        BigDecimal a = parseComparison();
        if (live && !yes) skipping--;
        if (!eat(",")) throw new FormulaException("if needs a test, a value when true and a value when false.");
        if (live && yes) skipping++;
        BigDecimal b = parseComparison();
        if (live && yes) skipping--;
        if (!eat(")")) throw new FormulaException("A closing bracket is missing or if has too many values.");
        return !live ? BigDecimal.ZERO : yes ? a : b;
    }

    private BigDecimal call(String f, List<BigDecimal> a) {
        int n = a.size();
        switch (f) {
            case "min", "max" -> { if (n < 2) throw new FormulaException(f + " needs at least two values."); if (!eval()) return BigDecimal.ZERO; BigDecimal r = a.get(0); for (BigDecimal x : a) r = f.equals("min") ? r.min(x) : r.max(x); return r; }
            case "abs" -> { if (n != 1) throw new FormulaException("abs takes one value."); return eval() ? a.get(0).abs() : BigDecimal.ZERO; }
            case "round" -> { if (n != 1 && n != 2) throw new FormulaException("round takes a value and, if you like, the number of decimals."); if (!eval()) return BigDecimal.ZERO; int d = n == 2 ? a.get(1).intValue() : 0; if (d < 0 || d > 8) throw new FormulaException("round keeps 0 to 8 decimals."); return a.get(0).setScale(d, RoundingMode.HALF_UP); }
            default -> { if (n != 3) throw new FormulaException("if needs a test, a value when true and a value when false."); return eval() ? (a.get(0).signum() != 0 ? a.get(1) : a.get(2)) : BigDecimal.ZERO; }
        }
    }
}
