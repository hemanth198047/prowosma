package com.prowosma.backend.hr.payroll;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure matching of a bank statement (CSV text) against what a payroll run says should have been paid. It reports; it never marks anybody as paid.
 * Statement lines are debits (money out). A line matches a payslip when the amount is the same and the line's text names the employee number or the employee's name;
 * a line whose amount is the same but whose text names nobody is only matched when exactly one payslip and exactly one line share that amount.
 */
public final class PayBankMatch {
    private PayBankMatch() {}

    public record Slip(String employeeId, String employeeNumber, String name, BigDecimal net) {}
    public record Line(int row, String date, String text, BigDecimal amount) {}
    public record Match(Slip slip, Line line, String how) {}
    public record Result(List<Match> matched, List<Slip> notFound, List<Line> unexplained, List<String> problems) {}

    public static final class BadStatement extends RuntimeException { public BadStatement(String m) { super(m); } }

    /** Splits one CSV record, honouring double quotes. */
    static List<String> fields(String line, char d) {
        List<String> out = new ArrayList<>(); StringBuilder cur = new StringBuilder(); boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (q) { if (ch == '"') { if (i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; } else q = false; } else cur.append(ch); }
            else if (ch == '"') q = true;
            else if (ch == d) { out.add(cur.toString().trim()); cur.setLength(0); }
            else cur.append(ch);
        }
        out.add(cur.toString().trim());
        return out;
    }

    static BigDecimal amount(String raw) {
        String s = raw.replace(",", "").replace(" ", "").replace("\u20B9", "");
        if (s.isEmpty()) return null;
        boolean neg = s.startsWith("(") && s.endsWith(")") || s.startsWith("-");
        s = s.replace("(", "").replace(")", "").replace("-", "");
        try { BigDecimal v = new BigDecimal(s); return v.signum() == 0 ? null : v.abs().setScale(Math.max(2, v.scale()), java.math.RoundingMode.UNNECESSARY); }
        catch (ArithmeticException | NumberFormatException ex) { return null; }
    }

    /** Reads the statement. Needs a header row with an amount column ("debit", "withdrawal" or "amount"); text comes from "description", "narration", "reference" or "remarks" columns. */
    public static List<Line> parse(String csv, List<String> problems) {
        String[] rows = csv.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        if (rows.length < 2) throw new BadStatement("The statement needs a header row and at least one line.");
        if (rows.length > 5001) throw new BadStatement("The statement has more than 5,000 lines. Split it by month.");
        String head = rows[0];
        char d = head.chars().filter(x -> x == ';').count() > head.chars().filter(x -> x == ',').count() ? ';' : head.indexOf('\t') >= 0 && head.indexOf(',') < 0 ? '\t' : ',';
        List<String> h = fields(head, d).stream().map(x -> x.toLowerCase(Locale.ROOT)).toList();
        int ai = -1, di = -1; List<Integer> ti = new ArrayList<>();
        for (int i = 0; i < h.size(); i++) {
            String x = h.get(i);
            if (ai < 0 && (x.contains("debit") || x.contains("withdraw"))) ai = i;
            else if (x.equals("date") || x.endsWith(" date") || x.equals("value date") || x.equals("txn date")) { if (di < 0) di = i; }
            else if (x.contains("description") || x.contains("narration") || x.contains("reference") || x.contains("remark") || x.contains("particulars")) ti.add(i);
        }
        if (ai < 0) for (int i = 0; i < h.size(); i++) if (h.get(i).equals("amount")) ai = i;
        if (ai < 0) throw new BadStatement("The header needs a debit, withdrawal or amount column.");
        List<Line> out = new ArrayList<>();
        for (int r = 1; r < rows.length; r++) {
            if (rows[r].isBlank()) continue;
            List<String> f = fields(rows[r], d);
            if (ai >= f.size()) { problems.add("Line " + (r + 1) + " has no amount column."); continue; }
            String a = f.get(ai);
            if (a.isEmpty()) continue;      // a credit-only line
            BigDecimal v = amount(a);
            if (v == null) { if (!a.matches("[0\\.,\\s-]*")) problems.add("Line " + (r + 1) + ": \"" + (a.length() > 20 ? a.substring(0, 20) : a) + "\" is not an amount."); continue; }
            StringBuilder t = new StringBuilder(); for (int i : ti) if (i < f.size()) t.append(f.get(i)).append(' ');
            out.add(new Line(r + 1, di >= 0 && di < f.size() ? f.get(di) : "", t.toString().trim(), v));
        }
        return out;
    }

    public static Result match(List<Slip> slips, List<Line> lines, List<String> problems) {
        List<Match> matched = new ArrayList<>(); List<Slip> open = new ArrayList<>(slips); List<Line> free = new ArrayList<>(lines);
        // pass 1: same amount and the text names the person
        for (Slip s : new ArrayList<>(open)) {
            Line hit = null; int n = 0;
            for (Line l : free) if (l.amount().compareTo(s.net()) == 0 && names(l.text(), s)) { if (hit == null) hit = l; n++; }
            if (hit != null) { matched.add(new Match(s, hit, n > 1 ? "AMOUNT_AND_NAME_FIRST_OF_" + n : "AMOUNT_AND_NAME")); open.remove(s); free.remove(hit); }
        }
        // pass 2: the amount alone, only when nothing else could be meant
        for (Slip s : new ArrayList<>(open)) {
            long slipsSame = open.stream().filter(x -> x.net().compareTo(s.net()) == 0).count();
            List<Line> same = free.stream().filter(l -> l.amount().compareTo(s.net()) == 0).toList();
            if (slipsSame == 1 && same.size() == 1) { matched.add(new Match(s, same.get(0), "AMOUNT_ONLY")); open.remove(s); free.remove(same.get(0)); }
        }
        return new Result(matched, open, free, problems);
    }

    private static boolean names(String text, Slip s) {
        String t = text.toLowerCase(Locale.ROOT);
        if (s.employeeNumber() != null && !s.employeeNumber().isBlank() && t.matches(".*(^|[^a-z0-9])" + java.util.regex.Pattern.quote(s.employeeNumber().toLowerCase(Locale.ROOT)) + "($|[^a-z0-9]).*")) return true;
        return s.name() != null && s.name().length() >= 3 && t.contains(s.name().toLowerCase(Locale.ROOT));
    }
}
