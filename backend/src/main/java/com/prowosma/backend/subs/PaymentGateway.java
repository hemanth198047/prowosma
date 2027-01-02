package com.prowosma.backend.subs;

import java.math.BigDecimal;

/**
 * A way to collect a payment for a subscription invoice. The app only ever holds an opaque token for the customer's payment method
 * (never a card number). Adding a real provider means writing one class that implements this; nothing else changes.
 */
public interface PaymentGateway {
    record Result(String status, String reference, String reason) {
        public boolean ok() { return "SUCCEEDED".equals(status); }
    }

    String id();

    /** True only for a provider that really moves money. */
    boolean live();

    /** A plain sentence the settings screen shows next to this gateway. */
    default String note() { return live() ? "Moves real money." : "Test only: moves no money."; }

    /** Says why a payment-method token is not acceptable, or null when it is. */
    String checkMethod(String methodRef);

    /** Must be safe to call twice with the same key (returns the first outcome, never charges twice). */
    Result charge(String org, String methodRef, BigDecimal amount, String currency, String idempotencyKey);
}
