package com.prowosma.backend.crm.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;

/** Money rules: BigDecimal only, rounded HALF_UP to the currency's own minor unit, and never added across currencies. */
public final class CrmMoney {
    private CrmMoney() {}

    public static boolean validCurrency(String code) {
        if (code == null || code.length() != 3) return false;
        try { Currency.getInstance(code.toUpperCase()); return true; } catch (IllegalArgumentException e) { return false; }
    }

    public static BigDecimal round(BigDecimal amount, String currency) {
        if (amount == null) return null;
        int digits = validCurrency(currency) ? Math.max(Currency.getInstance(currency.toUpperCase()).getDefaultFractionDigits(), 0) : 2;
        return amount.setScale(digits, RoundingMode.HALF_UP);
    }

    /** value x probability% (0-100), rounded to the currency. */
    public static BigDecimal weighted(BigDecimal value, int probabilityPercent, String currency) {
        if (value == null) return BigDecimal.ZERO;
        return round(value.multiply(BigDecimal.valueOf(probabilityPercent)).divide(BigDecimal.valueOf(100), 8, RoundingMode.HALF_UP), currency);
    }
}
