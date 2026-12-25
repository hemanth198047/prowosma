package com.prowosma.backend.timeplan;

/** Time rounding for billing. Raw logged minutes are never changed; rounding is applied when time is invoiced or reported as billable. */
public final class TimeRounding {
    private TimeRounding() {}
    public static final java.util.Set<String> MODES = java.util.Set.of("NONE", "UP", "DOWN", "NEAREST");
    public static final java.util.Set<Integer> INCREMENTS = java.util.Set.of(1, 5, 6, 10, 15, 30, 60);

    /** @param minutes logged minutes (>= 0); mode NONE/UP/DOWN/NEAREST (half rounds up); increment in minutes; minimum billed for any non-zero entry (0 = none). */
    public static int apply(int minutes, String mode, int increment, int minimum) {
        if (minutes <= 0) return 0;
        int inc = Math.max(1, increment), r;
        switch (mode == null ? "NONE" : mode) {
            case "UP" -> r = ((minutes + inc - 1) / inc) * inc;
            case "DOWN" -> r = (minutes / inc) * inc;
            case "NEAREST" -> r = ((minutes + inc / 2) / inc) * inc;
            default -> r = minutes;
        }
        return Math.max(r, Math.max(0, minimum));
    }
}
