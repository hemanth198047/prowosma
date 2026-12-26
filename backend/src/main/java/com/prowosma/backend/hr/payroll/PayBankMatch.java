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
    public record Result(List<Match> matched, List<Slip> notFound, List<Line> unexplained, List<String> problems, List<Line> possibleReturns, List<Line> lumpSum) {}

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

    private static final java.util.regex.Pattern PLAIN = java.util.regex.Pattern.compile("\\d{1,12}(\\.\\d{1,4})?");
    private static final java.util.regex.Pattern GROUPED = java.util.regex.Pattern.compile("\\d{1,3}(,\\d{2,3})+(\\.\\d{1,4})?");
    private static final java.util.regex.Pattern COMMA_DECIMAL = java.util.regex.Pattern.compile("\\d{1,12},\\d{1,2}");

    /** Strict amount reading: 1234.56, 1,234.56, 1,23,456.78, and (only in a semicolon file) 1234,56. Returns a signed value, null for blank or zero, and throws for anything else; it never guesses. */
    static BigDecimal amount(String raw, boolean commaDecimalAllowed) {
        String s = raw.replace(" ", "").replace("\u20B9", "").replace("INR", "").replace("Rs.", "");
        if (s.isEmpty()) return null;
        boolean neg = s.startsWith("-") || s.startsWith("(") && s.endsWith(")") || s.endsWith("-");
        s = s.replace("(", "").replace(")", "").replace("-", "");
        BigDecimal v;
        if (PLAIN.matcher(s).matches()) v = new BigDecimal(s);
        else if (GROUPED.matcher(s).matches()) v = new BigDecimal(s.replace(",", ""));
        else if (commaDecimalAllowed && COMMA_DECIMAL.matcher(s).matches()) v = new BigDecimal(s.replace(',', '.'));
        else throw new NumberFormatException(raw);
        if (v.signum() == 0) return null;
        v = v.setScale(Math.max(2, v.scale()), java.math.RoundingMode.UNNECESSARY);
        return neg ? v.negate() : v;
    }

    public record Statement(List<Line> debits, List<Line> credits, List<String> notes) {}

    /** Reads the statement. Needs a header row with a debit/withdrawal column, or one "amount" column (negative = money out when it has any negatives). Text comes from description, narration, reference, remark or particulars columns. */
    public static Statement parse(String csv, List<String> problems) {
        String[] rows = csv.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        if (rows.length < 2) throw new BadStatement("The statement needs a header row and at least one line.");
        if (rows.length > 5001) throw new BadStatement("The statement has more than 5,000 lines. Split it by month.");
        String head = rows[0];
        char d = head.chars().filter(x -> x == ';').count() > head.chars().filter(x -> x == ',').count() ? ';' : head.indexOf('\t') >= 0 && head.indexOf(',') < 0 ? '\t' : ',';
        List<String> h = fields(head, d).stream().map(x -> x.toLowerCase(Locale.ROOT)).toList();
        int di = -1, ci = -1, ai = -1, dateI = -1; List<Integer> ti = new ArrayList<>();
        for (int i = 0; i < h.size(); i++) {
            String x = h.get(i);
            if (di < 0 && (x.contains("debit") || x.contains("withdraw"))) di = i;
            else if (ci < 0 && (x.contains("credit") || x.contains("deposit"))) ci = i;
            else if (x.equals("date") || x.endsWith(" date")) { if (dateI < 0) dateI = i; }
            else if (x.contains("description") || x.contains("narration") || x.contains("reference") || x.contains("remark") || x.contains("particulars")) ti.add(i);
            else if (x.equals("amount")) ai = i;
        }
        if (di < 0 && ai < 0) throw new BadStatement("The header needs a debit, withdrawal or amount column.");
        List<Line> debits = new ArrayList<>(), credits = new ArrayList<>(); List<String> notes = new ArrayList<>();
        List<Object[]> single = new ArrayList<>();
        for (int r = 1; r < rows.length; r++) {
            if (rows[r].isBlank()) continue;
            List<String> f = fields(rows[r], d);
            StringBuilder t = new StringBuilder(); for (int i : ti) if (i < f.size()) t.append(f.get(i)).append(' ');
            String date = dateI >= 0 && dateI < f.size() ? f.get(dateI) : "", text = t.toString().trim().replaceAll("\\s+", " ");
            try {
                if (di >= 0) {
                    BigDecimal v = di < f.size() ? amount(f.get(di), d == ';') : null;
                    if (v != null) { if (v.signum() < 0) problems.add("Line " + (r + 1) + " has a negative amount in the debit column, treated as a reversal and left out."); else debits.add(new Line(r + 1, date, text, v)); }
                    BigDecimal c = ci >= 0 && ci < f.size() ? amount(f.get(ci), d == ';') : null;
                    if (c != null) credits.add(new Line(r + 1, date, text, c.abs()));
                } else {
                    BigDecimal v = ai < f.size() ? amount(f.get(ai), d == ';') : null;
                    if (v != null) single.add(new Object[]{r + 1, date, text, v});
                }
            } catch (NumberFormatException ex) { problems.add("Line " + (r + 1) + ": an amount could not be read, so the line was left out."); }
        }
        if (di < 0) {
            boolean anyNeg = single.stream().anyMatch(x -> ((BigDecimal) x[3]).signum() < 0);
            if (!anyNeg) notes.add("The statement has one amount column and no negative amounts, so every line was treated as money out. If it also lists money in, remove those lines first.");
            for (Object[] x : single) { BigDecimal v = (BigDecimal) x[3]; Line l = new Line((Integer) x[0], (String) x[1], (String) x[2], v.abs()); if (!anyNeg || v.signum() < 0) debits.add(l); else credits.add(l); }
        }
        return new Statement(debits, credits, notes);
    }

    public static Result match(List<Slip> slips, Statement st, List<String> problems) {
        List<Match> matched = new ArrayList<>(); List<Slip> open = new ArrayList<>(slips); List<Line> free = new ArrayList<>(st.debits());
        // pass 1: same amount and the text names the person (employee number, or name on word boundaries). A line naming two people of the same net needs the number.
        for (Slip s : new ArrayList<>(open)) {
            Line hit = null; int n = 0;
            for (Line l : free) {
                if (l.amount().compareTo(s.net()) != 0) continue;
                boolean num = namesNumber(l.text(), s), nm = namesName(l.text(), s);
                if (!num && !nm) continue;
                if (!num && open.stream().anyMatch(o -> o != s && o.net().compareTo(s.net()) == 0 && (namesName(l.text(), o) || namesNumber(l.text(), o)))) continue;
                if (hit == null) hit = l; n++;
            }
            if (hit != null) { matched.add(new Match(s, hit, n > 1 ? "AMOUNT_AND_NAME_FIRST_OF_" + n : "AMOUNT_AND_NAME")); open.remove(s); free.remove(hit); }
        }
        // pass 2: the amount alone, only when the line names nobody in this run and nothing else could be meant
        for (Slip s : new ArrayList<>(open)) {
            long slipsSame = open.stream().filter(x -> x.net().compareTo(s.net()) == 0).count();
            List<Line> same = free.stream().filter(l -> l.amount().compareTo(s.net()) == 0 && slips.stream().noneMatch(o -> namesNumber(l.text(), o) || namesName(l.text(), o))).toList();
            if (slipsSame == 1 && same.size() == 1) { matched.add(new Match(s, same.get(0), "AMOUNT_ONLY")); open.remove(s); free.remove(same.get(0)); }
        }
        // credits that look like a salary coming back
        List<Line> returns = st.credits().stream().filter(c -> slips.stream().anyMatch(s -> s.net().compareTo(c.amount()) == 0)).toList();
        BigDecimal total = slips.stream().map(Slip::net).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<Line> lump = slips.size() > 1 ? free.stream().filter(l -> l.amount().compareTo(total) == 0).toList() : List.of();
        return new Result(matched, open, free, problems, returns, lump);
    }

    private static boolean namesNumber(String text, Slip s) {
        return s.employeeNumber() != null && !s.employeeNumber().isBlank() && word(text, s.employeeNumber());
    }
    private static boolean namesName(String text, Slip s) { return s.name() != null && s.name().length() >= 3 && word(text, s.name()); }
    private static boolean word(String text, String what) {
        String t = " " + text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ") + " ";
        String w = " " + what.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim() + " ";
        return t.contains(w);
    }
}
