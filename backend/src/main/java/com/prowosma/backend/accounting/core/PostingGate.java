package com.prowosma.backend.accounting.core;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;

/** Decides whether a date may be posted to: it must lie in an open fiscal year and after the period lock date. */
public final class PostingGate {
    private PostingGate() {}

    public record Year(String name, String start, String end, boolean open) {}

    public static LocalDate parse(String iso, String what) {
        if (iso == null || iso.isBlank()) throw AccException.invalid("DATE_REQUIRED", "Enter the " + what + ".");
        try { return LocalDate.parse(iso.trim()); }
        catch (DateTimeParseException e) { throw AccException.invalid("DATE_FORMAT", "The " + what + " must be a date like 2026-04-01."); }
    }

    public static void check(String date, List<Year> years, String lockDate) {
        LocalDate d = parse(date, "date");
        if (lockDate != null && !lockDate.isBlank() && !d.isAfter(LocalDate.parse(lockDate)))
            throw AccException.conflict("PERIOD_LOCKED", "Entries dated " + lockDate + " or earlier are locked. Choose a later date, or ask an accounting admin to move the lock date.")
                    .with("lockDate", lockDate);
        Year in = null;
        for (Year y : years) if (!d.isBefore(LocalDate.parse(y.start())) && !d.isAfter(LocalDate.parse(y.end()))) { in = y; break; }
        if (in == null) throw AccException.conflict("NO_FISCAL_YEAR", "No fiscal year covers " + date + ". Create one under Setup first.");
        if (!in.open()) throw AccException.conflict("FISCAL_YEAR_CLOSED", "The fiscal year " + in.name() + " is closed. An accounting admin can reopen it.").with("fiscalYear", in.name());
    }
}
