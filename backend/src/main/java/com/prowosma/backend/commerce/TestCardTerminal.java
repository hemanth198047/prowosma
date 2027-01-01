package com.prowosma.backend.commerce;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** A pretend reader: approves every amount except those whose cents end in 13. Moves no money. */
@Component
public class TestCardTerminal implements CardTerminal {
    private final ConcurrentHashMap<String, Result> seen = new ConcurrentHashMap<>();
    private final Set<String> cancelled = ConcurrentHashMap.newKeySet();
    @Override public String id() { return "TEST"; }
    @Override public boolean live() { return false; }
    @Override public Result collect(String org, String reg, BigDecimal amount, String cur, String key) {
        return seen.computeIfAbsent(key, k -> amount.movePointRight(2).toBigInteger().mod(java.math.BigInteger.valueOf(100)).intValue() == 13 ? new Result("DECLINED", null, "Declined (test reader)") : new Result("APPROVED", "term-" + Integer.toHexString(k.hashCode()), null));
    }
    @Override public boolean cancel(String org, String ref) { return cancelled.add(ref); }
    boolean wasCancelled(String ref) { return cancelled.contains(ref); }
}
