package com.prowosma.backend.subs;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.concurrent.ConcurrentHashMap;

/** A pretend gateway for trying the flow. It moves no money and contacts nobody. test_ok* succeeds, test_decline* is declined. */
@Component
public class TestPaymentGateway implements PaymentGateway {
    private final ConcurrentHashMap<String, Result> seen = new ConcurrentHashMap<>();

    @Override public String id() { return "TEST"; }
    @Override public boolean live() { return false; }

    @Override public String checkMethod(String ref) {
        if (ref != null && (ref.startsWith("test_ok") || ref.startsWith("test_decline"))) return null;
        return "The test gateway only accepts payment methods that start with test_ok or test_decline.";
    }

    @Override public Result charge(String org, String ref, BigDecimal amount, String currency, String key) {
        return seen.computeIfAbsent(key, k -> ref != null && ref.startsWith("test_ok")
                ? new Result("SUCCEEDED", "test-" + Integer.toHexString(k.hashCode()), null)
                : new Result("FAILED", null, "Payment declined (test gateway)."));
    }
}
