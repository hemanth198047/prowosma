package com.prowosma.backend.forms;

import com.prowosma.backend.ops.OpsException;
import org.bson.Document;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

import static com.prowosma.backend.ops.OpsStore.str;

/** The pure rules of a form: which fields are visible, which pages are visited, how calculated fields and quiz scores come out. No database access. */
final class FormLogic {
    private FormLogic() {}

    @SuppressWarnings("unchecked") static List<Document> list(Object v) { return v == null ? List.of() : (List<Document>) v; }

    /** A condition like {field, op, value}. An empty condition is true. A missing answer only satisfies NE and EMPTY. */
    static boolean test(Document cond, Map<String, Object> answers) {
        if (cond == null || cond.getString("field") == null) return true;
        Object a = answers.get(cond.getString("field"));
        String op = str(cond.get("op")).isEmpty() ? "EQ" : cond.getString("op");
        String want = str(cond.get("value"));
        List<String> have = new ArrayList<>();
        if (a instanceof Collection<?> c) for (Object o : c) have.add(str(o)); else if (a != null && !str(a).isEmpty()) have.add(str(a));
        switch (op) {
            case "EMPTY": return have.isEmpty();
            case "NOT_EMPTY": return !have.isEmpty();
            case "EQ": return have.contains(want);
            case "NE": return !have.contains(want);
            case "CONTAINS": for (String h : have) if (h.toLowerCase(Locale.ROOT).contains(want.toLowerCase(Locale.ROOT))) return true; return false;
            case "GT": case "LT": case "GTE": case "LTE":
                if (have.isEmpty()) return false;
                try {
                    int cmp = new BigDecimal(have.get(0)).compareTo(new BigDecimal(want));
                    return op.equals("GT") ? cmp > 0 : op.equals("LT") ? cmp < 0 : op.equals("GTE") ? cmp >= 0 : cmp <= 0;
                } catch (NumberFormatException e) { return false; }
            default: return false;
        }
    }

    static boolean visible(Document field, Map<String, Object> answers) {
        Document c = field.get("visibleIf", Document.class);
        return c == null || test(c, answers);
    }

    /** Pages the person goes through, following branches. Branches only jump forward (checked when the form is saved), so this always ends. */
    static List<Integer> path(List<Document> pages, Map<String, Object> answers) {
        List<Integer> out = new ArrayList<>();
        int i = 0;
        while (i >= 0 && i < pages.size()) {
            out.add(i);
            int next = i + 1;
            for (Document br : list(pages.get(i).get("branches"))) if (test(br, answers)) { next = br.getInteger("goto", i + 1); break; }
            if (next <= i) break;
            i = next;
        }
        return out;
    }

    /** A small arithmetic evaluator for calculated fields: numbers, {fieldId}, + - * / and brackets. Returns null if any part is missing or it divides by zero. */
    static BigDecimal calc(String expr, Map<String, Object> answers) {
        try { return new Calc(expr, answers).run(); } catch (RuntimeException e) { return null; }
    }

    private static final class Calc {
        private final String s; private int p; private final Map<String, Object> answers;
        Calc(String s, Map<String, Object> a) { this.s = s.replace(" ", ""); this.answers = a; }
        BigDecimal run() { BigDecimal v = expr(); if (p != s.length()) throw new IllegalStateException(); return v.setScale(4, RoundingMode.HALF_UP); }
        private BigDecimal expr() { BigDecimal v = term(); while (p < s.length() && (s.charAt(p) == '+' || s.charAt(p) == '-')) { char o = s.charAt(p++); BigDecimal r = term(); v = o == '+' ? v.add(r) : v.subtract(r); } return v; }
        private BigDecimal term() { BigDecimal v = atom(); while (p < s.length() && (s.charAt(p) == '*' || s.charAt(p) == '/')) { char o = s.charAt(p++); BigDecimal r = atom(); if (o == '*') v = v.multiply(r); else { if (r.signum() == 0) throw new ArithmeticException(); v = v.divide(r, 10, RoundingMode.HALF_UP); } } return v; }
        private BigDecimal atom() {
            if (p >= s.length()) throw new IllegalStateException();
            char ch = s.charAt(p);
            if (ch == '(') { p++; BigDecimal v = expr(); if (p >= s.length() || s.charAt(p) != ')') throw new IllegalStateException(); p++; return v; }
            if (ch == '-') { p++; return atom().negate(); }
            if (ch == '{') { int e = s.indexOf('}', p); if (e < 0) throw new IllegalStateException(); String id = s.substring(p + 1, e); p = e + 1; return new BigDecimal(str(answers.get(id))); }
            int st = p; while (p < s.length() && (Character.isDigit(s.charAt(p)) || s.charAt(p) == '.')) p++;
            if (st == p) throw new IllegalStateException();
            return new BigDecimal(s.substring(st, p));
        }
    }

    /** Quiz points: a field with correct values gives its points when the answer matches exactly (any order for multiple choice). */
    static BigDecimal[] score(List<Document> fields, Map<String, Object> answers) {
        BigDecimal got = BigDecimal.ZERO, max = BigDecimal.ZERO;
        for (Document f : fields) {
            Document sc = f.get("score", Document.class);
            if (sc == null || !visible(f, answers)) continue;
            BigDecimal pts = new BigDecimal(String.valueOf(sc.get("points")));
            max = max.add(pts);
            Set<String> correct = new HashSet<>(); for (Object o : (List<?>) sc.get("correct")) correct.add(str(o));
            Set<String> given = new HashSet<>(); Object a = answers.get(f.getString("id"));
            if (a instanceof Collection<?> c) for (Object o : c) given.add(str(o)); else if (a != null) given.add(str(a));
            if (!correct.isEmpty() && correct.equals(given)) got = got.add(pts);
        }
        return new BigDecimal[]{got, max};
    }

    static OpsException bad(String code, String msg) { return OpsException.invalid(code, msg); }

    /** Longest custom pattern a form builder may write. */
    public static final int PATTERN_MAX = 100;
    private static final int PATTERN_STEPS = 200_000;

    /** A string that gives up (throws) after too many character reads, so a badly written pattern cannot hang the server. */
    private static final class Budgeted implements CharSequence {
        private final CharSequence s; private int steps;
        Budgeted(CharSequence s) { this.s = s; }
        public int length() { return s.length(); }
        public char charAt(int i) { if (++steps > PATTERN_STEPS) throw new IllegalStateException("pattern too slow"); return s.charAt(i); }
        public CharSequence subSequence(int a, int b) { return new Budgeted(s.subSequence(a, b)); }
        @Override public String toString() { return s.toString(); }
    }

    /** True if the whole text matches the pattern. Throws IllegalStateException if the pattern takes too long on this text. */
    public static boolean fullMatch(java.util.regex.Pattern p, String text) { return p.matcher(new Budgeted(text)).matches(); }

    /**
     * Checks a pattern a form builder wrote: short, valid, and fast on hard inputs (long runs of one character, near-matches). Anything that backtracks badly is refused when the form is saved.
     * Returns the compiled pattern.
     */
    public static java.util.regex.Pattern customPattern(String raw) {
        if (raw.length() > PATTERN_MAX) throw bad("INVALID_PATTERN", "A pattern can be at most " + PATTERN_MAX + " characters.");
        java.util.regex.Pattern p;
        try { p = java.util.regex.Pattern.compile(raw); } catch (java.util.regex.PatternSyntaxException e) { throw bad("INVALID_PATTERN", "That pattern can't be read: " + e.getDescription() + "."); }
        for (String probe : new String[]{"a".repeat(300) + "!", "1".repeat(300) + "x", "ab".repeat(150) + "!", " ".repeat(300) + "-", "a@".repeat(150) + "!"}) {
            try { fullMatch(p, probe); } catch (IllegalStateException e) { throw bad("PATTERN_TOO_SLOW", "That pattern is too slow on long input. Make it simpler (avoid repeating a repeated group)."); }
        }
        return p;
    }
}
