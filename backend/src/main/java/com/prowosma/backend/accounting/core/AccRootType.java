package com.prowosma.backend.accounting.core;

/** The five root types of a chart of accounts. Assets and expenses grow with debits; liabilities, equity and income grow with credits. */
public enum AccRootType {
    ASSET(true), LIABILITY(false), EQUITY(false), INCOME(false), EXPENSE(true);

    private final boolean debitNormal;
    AccRootType(boolean debitNormal) { this.debitNormal = debitNormal; }
    public boolean debitNormal() { return debitNormal; }

    public static AccRootType parse(String s) {
        if (s == null) throw AccException.invalid("Choose a type: ASSET, LIABILITY, EQUITY, INCOME or EXPENSE.");
        try { return valueOf(s.trim().toUpperCase(java.util.Locale.ROOT)); }
        catch (IllegalArgumentException e) { throw AccException.invalid("Unknown account type '" + s + "'. Use ASSET, LIABILITY, EQUITY, INCOME or EXPENSE."); }
    }
}
