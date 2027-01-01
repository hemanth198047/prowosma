package com.prowosma.backend.commerce;

import java.math.BigDecimal;

/** A card reader at the till. A real one needs a provider's device and keys; this interface is what it must implement. */
public interface CardTerminal {
    record Result(String status, String reference, String reason) { public boolean ok() { return "APPROVED".equals(status); } }
    String id();
    boolean live();
    /** Asks the reader to take the payment. The same key must never charge twice. */
    Result collect(String org, String registerId, BigDecimal amount, String currency, String idempotencyKey);
    /** Reverses an approved payment (used if the sale fails afterwards). */
    boolean cancel(String org, String reference);
}
