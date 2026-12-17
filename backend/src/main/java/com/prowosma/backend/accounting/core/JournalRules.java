package com.prowosma.backend.accounting.core;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** The rules every journal entry must satisfy before it is posted. Pure: no database, so every rule is tested directly. */
public final class JournalRules {
    private JournalRules() {}

    public static final int MAX_LINES = 500;

    public record LineIn(String accountId, BigDecimal debit, BigDecimal credit, String description) {}
    public record Checked(List<LineIn> lines, BigDecimal total) {}

    /** Validates shape and balance. Returns the lines with exact amounts at the currency's scale. */
    public static Checked check(List<LineIn> in, String currency) {
        if (in == null || in.size() < 2) throw AccException.invalid("TOO_FEW_LINES", "A journal entry needs at least two lines.");
        if (in.size() > MAX_LINES) throw AccException.invalid("TOO_MANY_LINES", "A journal entry can have at most " + MAX_LINES + " lines.");
        List<LineIn> out = new ArrayList<>();
        BigDecimal debits = BigDecimal.ZERO, credits = BigDecimal.ZERO;
        int n = 0;
        for (LineIn l : in) {
            n++;
            if (l == null || l.accountId() == null || l.accountId().isBlank()) throw AccException.invalid("LINE_ACCOUNT", "Line " + n + ": choose an account.");
            BigDecimal d = l.debit() == null ? BigDecimal.ZERO : l.debit();
            BigDecimal c = l.credit() == null ? BigDecimal.ZERO : l.credit();
            if (d.signum() < 0 || c.signum() < 0) throw AccException.invalid("NEGATIVE_AMOUNT", "Line " + n + ": amounts can't be negative. Use the other side (debit or credit) instead.");
            if (d.signum() > 0 && c.signum() > 0) throw AccException.invalid("BOTH_SIDES", "Line " + n + ": a line is either a debit or a credit, not both.");
            if (d.signum() == 0 && c.signum() == 0) throw AccException.invalid("EMPTY_LINE", "Line " + n + ": enter a debit or a credit amount.");
            BigDecimal dd = AccMoney.exact(d, currency), cc = AccMoney.exact(c, currency);
            debits = debits.add(dd); credits = credits.add(cc);
            String desc = l.description() == null ? null : l.description().trim();
            if (desc != null && desc.length() > 300) throw AccException.invalid("LINE_DESCRIPTION", "Line " + n + ": the description is limited to 300 characters.");
            out.add(new LineIn(l.accountId().trim(), dd, cc, desc == null || desc.isEmpty() ? null : desc));
        }
        if (debits.compareTo(credits) != 0)
            throw AccException.invalid("UNBALANCED", "The entry doesn't balance: debits are " + debits.toPlainString() + " and credits are " + credits.toPlainString() + ".")
                    .with("debits", debits).with("credits", credits);
        return new Checked(out, debits);
    }

    /** The same entry with every debit and credit swapped: what a reversal posts. */
    public static List<LineIn> swapped(List<LineIn> lines) {
        List<LineIn> out = new ArrayList<>();
        for (LineIn l : lines) out.add(new LineIn(l.accountId(), l.credit(), l.debit(), l.description()));
        return out;
    }
}
