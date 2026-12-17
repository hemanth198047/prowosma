package com.prowosma.backend.crm.core;

import java.math.BigDecimal;

/** Partner commission estimates. Pure. An estimate to plan with, not an invoice. */
public final class PartnerMath {
    private PartnerMath() {}
    public static boolean validPct(BigDecimal pct) { return pct != null && pct.signum() >= 0 && pct.compareTo(BigDecimal.valueOf(100)) <= 0; }
    public static BigDecimal commission(BigDecimal amount, BigDecimal pct, String currency) {
        if (amount == null || pct == null) return BigDecimal.ZERO;
        return CrmMoney.round(amount.multiply(pct).divide(BigDecimal.valueOf(100), 6, java.math.RoundingMode.HALF_UP), currency);
    }
}
