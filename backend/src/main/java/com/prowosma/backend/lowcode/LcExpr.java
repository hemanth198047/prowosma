package com.prowosma.backend.lowcode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Map;

/**
 * The safe expression language for tenant-built applications. It can only read the record's own fields and do arithmetic, comparison, text and date helpers.
 * It cannot call code, read other data, loop, or reach the network. Length, depth and step counts are capped.
 * A name with dots, such as {customer.creditLimit}, or {$agg0} is a value that LcRelations looked up beforehand; this class never reads anything itself.
 * Values: numbers (BigDecimal), text, true/false, empty. Fields are written {fieldKey}; text in single quotes.
 * Functions: if(c,a,b) len(x) lower(x) upper(x) contains(x,y) isEmpty(x) round(x,n) min(a,b) max(a,b) today() daysBetween(a,b).
 */
public final class LcExpr {
    public static final class ExprException extends RuntimeException { public ExprException(String m) { super(m); } }
    private static final int MAX_LEN = 400, MAX_STEPS = 2000, MAX_DEPTH = 25;
    private final String s; private final Map<String, Object> vars; private int p, steps, depth;

    private LcExpr(String s, Map<String, Object> vars) { this.s = s; this.vars = vars; }

    /** Checks syntax without needing real values. */
    public static void check(String expr) { eval(expr, new java.util.HashMap<>()); }

    public static Object eval(String expr, Map<String, Object> vars) {
        if (expr == null || expr.isBlank()) throw new ExprException("The expression is empty.");
        if (expr.length() > MAX_LEN) throw new ExprException("The expression is longer than " + MAX_LEN + " characters.");
        LcExpr e = new LcExpr(expr, vars); Object v = e.or(); e.ws(); if (e.p != expr.length()) throw new ExprException("Unexpected text at position " + (e.p + 1) + ".");
        return v;
    }
    public static boolean truthy(Object o) { return o instanceof Boolean b ? b : o instanceof BigDecimal n ? n.signum() != 0 : o instanceof String t && !t.isEmpty(); }

    private void ws() { while (p < s.length() && Character.isWhitespace(s.charAt(p))) p++; }
    private boolean eat(String t) { ws(); if (s.startsWith(t, p)) { p += t.length(); return true; } return false; }
    private void tick() { if (++steps > MAX_STEPS) throw new ExprException("The expression is too complex."); }

    private Object or() { Object v = and(); while (eat("||")) { tick(); Object r = and(); v = truthy(v) || truthy(r); } return v; }
    private Object and() { Object v = eq(); while (eat("&&")) { tick(); Object r = eq(); v = truthy(v) && truthy(r); } return v; }
    private Object eq() { Object v = rel(); while (true) { if (eat("==")) { tick(); v = same(v, rel()); } else if (eat("!=")) { tick(); v = !same(v, rel()); } else return v; } }
    private Object rel() {
        Object v = add();
        while (true) {
            String op = eat("<=") ? "<=" : eat(">=") ? ">=" : eat("<") ? "<" : eat(">") ? ">" : null; if (op == null) return v;
            tick(); Object r = add(); if (v == null || r == null) { v = false; continue; } int c = cmp(v, r);
            v = switch (op) { case "<" -> c < 0; case "<=" -> c <= 0; case ">" -> c > 0; default -> c >= 0; };
        }
    }
    private Object add() {
        Object v = mul();
        while (true) {
            ws(); if (p < s.length() && (s.charAt(p) == '+' || s.charAt(p) == '-') ) { char o = s.charAt(p++); tick(); Object r = mul();
                if (o == '+' && (v instanceof String || r instanceof String)) v = (v == null ? "" : text(v)) + (r == null ? "" : text(r)); else if (v == null || r == null) v = null; else v = o == '+' ? num(v).add(num(r)) : num(v).subtract(num(r)); } else return v;
        }
    }
    private Object mul() {
        Object v = unary();
        while (true) {
            ws(); if (p < s.length() && (s.charAt(p) == '*' || s.charAt(p) == '/')) { char o = s.charAt(p++); tick(); Object r = unary(); if (v == null || r == null) { v = null; continue; }
                if (o == '*') v = num(v).multiply(num(r)); else { if (num(r).signum() == 0) v = null; else v = num(v).divide(num(r), 6, RoundingMode.HALF_UP); } } else return v;
        }
    }
    private Object unary() { ws(); if (p < s.length() && s.charAt(p) == '!' && !s.startsWith("!=", p)) { p++; return !truthy(unary()); } if (p < s.length() && s.charAt(p) == '-') { p++; Object v = unary(); return v == null ? null : num(v).negate(); } return primary(); }

    private Object primary() {
        ws(); if (p >= s.length()) throw new ExprException("The expression ends too soon.");
        if (++depth > MAX_DEPTH) throw new ExprException("Too many nested brackets.");
        try {
            char ch = s.charAt(p);
            if (ch == '(') { p++; Object v = or(); if (!eat(")")) throw new ExprException("A bracket isn't closed."); return v; }
            if (ch == '{') { int e = s.indexOf('}', p); if (e < 0) throw new ExprException("A { isn't closed."); String k = s.substring(p + 1, e).trim(); p = e + 1; if (!k.matches("[A-Za-z][A-Za-z0-9_]{0,39}(\\.[A-Za-z][A-Za-z0-9_]{0,39}){0,3}|\\$agg[0-9]{1,2}")) throw new ExprException("Bad field name {" + k + "}."); return norm(vars.get(k)); }
            if (ch == '\'') { int e = s.indexOf('\'', p + 1); if (e < 0) throw new ExprException("A text value isn't closed."); String t = s.substring(p + 1, e); p = e + 1; return t; }
            if (Character.isDigit(ch) || ch == '.') { int st = p; while (p < s.length() && (Character.isDigit(s.charAt(p)) || s.charAt(p) == '.')) p++; try { return new BigDecimal(s.substring(st, p)); } catch (NumberFormatException e) { throw new ExprException("Bad number."); } }
            if (Character.isLetter(ch)) {
                int st = p; while (p < s.length() && Character.isLetterOrDigit(s.charAt(p))) p++; String name = s.substring(st, p).toLowerCase(Locale.ROOT);
                if (name.equals("true")) return true; if (name.equals("false")) return false; if (name.equals("null") || name.equals("empty")) return null;
                if (!eat("(")) throw new ExprException("Unknown word '" + name + "'.");
                java.util.List<Object> args = new java.util.ArrayList<>(); ws();
                if (!eat(")")) { do { args.add(or()); } while (eat(",")); if (!eat(")")) throw new ExprException("A function call isn't closed."); }
                tick(); return call(name, args);
            }
            throw new ExprException("Unexpected '" + ch + "' at position " + (p + 1) + ".");
        } finally { depth--; }
    }

    private Object call(String f, java.util.List<Object> a) {
        return switch (f) {
            case "if" -> { need(f, a, 3); yield truthy(a.get(0)) ? a.get(1) : a.get(2); }
            case "len" -> { need(f, a, 1); yield a.get(0) == null ? BigDecimal.ZERO : BigDecimal.valueOf(text(a.get(0)).length()); }
            case "lower" -> { need(f, a, 1); yield a.get(0) == null ? null : text(a.get(0)).toLowerCase(Locale.ROOT); }
            case "upper" -> { need(f, a, 1); yield a.get(0) == null ? null : text(a.get(0)).toUpperCase(Locale.ROOT); }
            case "contains" -> { need(f, a, 2); yield a.get(0) != null && a.get(1) != null && text(a.get(0)).toLowerCase(Locale.ROOT).contains(text(a.get(1)).toLowerCase(Locale.ROOT)); }
            case "isempty" -> { need(f, a, 1); yield a.get(0) == null || (a.get(0) instanceof String t && t.isBlank()); }
            case "round" -> { need(f, a, 2); yield a.get(0) == null ? null : num(a.get(0)).setScale(Math.max(0, Math.min(6, num(a.get(1)).intValue())), RoundingMode.HALF_UP); }
            case "min" -> { need(f, a, 2); yield a.get(0) == null || a.get(1) == null ? null : num(a.get(0)).min(num(a.get(1))); }
            case "max" -> { need(f, a, 2); yield a.get(0) == null || a.get(1) == null ? null : num(a.get(0)).max(num(a.get(1))); }
            case "today" -> { need(f, a, 0); yield LocalDate.now().toString(); }
            case "daysbetween" -> { need(f, a, 2); if (a.get(0) == null || a.get(1) == null) yield null; try { yield BigDecimal.valueOf(ChronoUnit.DAYS.between(LocalDate.parse(text(a.get(0))), LocalDate.parse(text(a.get(1))))); } catch (RuntimeException e) { yield null; } }
            default -> throw new ExprException("Unknown function " + f + ".");
        };
    }
    private static void need(String f, java.util.List<Object> a, int n) { if (a.size() != n) throw new ExprException(f + " needs " + n + " value(s)."); }
    private static Object norm(Object o) { if (o instanceof Number n && !(o instanceof BigDecimal)) return new BigDecimal(n.toString()); if (o instanceof org.bson.types.Decimal128 d) return d.bigDecimalValue(); return o instanceof Boolean || o instanceof BigDecimal || o instanceof String ? o : o == null ? null : String.valueOf(o); }
    private static BigDecimal num(Object o) { if (o instanceof BigDecimal b) return b; if (o instanceof String t) { try { return new BigDecimal(t.trim()); } catch (NumberFormatException e) { throw new ExprException("'" + t + "' isn't a number."); } } throw new ExprException("A number was expected."); }
    private static String text(Object o) { return o instanceof BigDecimal b ? b.stripTrailingZeros().toPlainString() : String.valueOf(o); }
    private static boolean same(Object a, Object b) { if (a == null || b == null) return a == b; if (a instanceof BigDecimal x && b instanceof BigDecimal y) return x.compareTo(y) == 0; return text(a).equals(text(b)); }
    private static int cmp(Object a, Object b) { if (a instanceof BigDecimal || b instanceof BigDecimal) { try { return num(a).compareTo(num(b)); } catch (ExprException e) { return text(a).compareTo(text(b)); } } return text(a).compareTo(text(b)); }
}
