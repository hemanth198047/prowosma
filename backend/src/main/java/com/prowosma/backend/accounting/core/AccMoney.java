package com.prowosma.backend.accounting.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;

/** Money rules for the ledger: BigDecimal only, the currency's own number of decimals, and no silent rounding of what a person typed. */
public final class AccMoney {
    private AccMoney() {}

    public static boolean validCurrency(String code) {
        if (code == null || code.length() != 3) return false;
        try { Currency.getInstance(code.toUpperCase(java.util.Locale.ROOT)); return true; } catch (IllegalArgumentException e) { return false; }
    }

    public static int digits(String currency) {
        return validCurrency(currency) ? Math.max(Currency.getInstance(currency.toUpperCase(java.util.Locale.ROOT)).getDefaultFractionDigits(), 0) : 2;
    }

    /** An amount read back from storage, shown at the currency's own scale (the database may drop trailing zeros: 1000.50 can come back as 1000.5). */
    public static BigDecimal fit(BigDecimal amount, String currency) {
        return amount == null ? null : amount.setScale(digits(currency), RoundingMode.HALF_UP);
    }

    /** The amount at the currency's scale; throws when it has more decimals than the currency allows (never rounds a typed amount). */
    public static BigDecimal exact(BigDecimal amount, String currency) {
        int d = digits(currency);
        if (amount.stripTrailingZeros().scale() > d) throw AccException.invalid("AMOUNT_PRECISION", "Amounts in " + currency + " can have at most " + d + " decimal places.");
        return amount.setScale(d, RoundingMode.UNNECESSARY);
    }
}
