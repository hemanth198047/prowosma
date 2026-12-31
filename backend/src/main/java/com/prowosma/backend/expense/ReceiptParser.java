package com.prowosma.backend.expense;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Suggests the amount, currency, date and merchant from the text read off a receipt. These are suggestions only: every field carries a confidence (HIGH, MEDIUM, LOW),
 * and anything the reader is not sure of, or that could mean two things (a date like 03/04/2026, a "$" sign), is marked LOW so a person looks at it. Nothing here creates a claim line.
 */
public final class ReceiptParser {
    private ReceiptParser() {}

    public record Field<T>(T value, String confidence, String note) {}
    public record Suggestion(Field<BigDecimal> amount, Field<String> currency, Field<LocalDate> date, Field<String> merchant) {
        public boolean needsReview() { return amount.value() == null || date.value() == null || merchant.value() == null || !"HIGH".equals(amount.confidence()) || "LOW".equals(date.confidence()) || "LOW".equals(currency.confidence()) || "LOW".equals(merchant.confidence()); }
    }

    private static final Pattern NUM_EU = Pattern.compile("(?<![\\d.,])(\\d{1,3}(?:\\.\\d{3})*,\\d{2})(?![\\d])");
    private static final Pattern NUM = Pattern.compile("(?<![\\d.,])(\\d{1,3}(?:,\\d{3})*\\.\\d{2}|\\d+\\.\\d{2})(?![\\d])");
    private static final Pattern TOTAL = Pattern.compile("(?i)\\b(grand\\s*total|total\\s*due|amount\\s*due|balance\\s*due|total\\s*amount|amount\\s*paid|net\\s*total|total)\\b");
    private static final Pattern SUB = Pattern.compile("(?i)\\bsub\\s*-?\\s*total\\b");
    private static final Pattern SUBTOTAL = Pattern.compile("(?i)\\b(sub\\s*-?\\s*total|tax|vat|gst|tip|change|cash|tendered)\\b");
    private static final Set<String> CODES = Set.of("USD", "EUR", "GBP", "INR", "AUD", "CAD", "SGD", "AED", "JPY", "CHF", "CNY", "NZD", "ZAR", "SEK", "NOK", "DKK", "HKD", "MYR", "THB", "SAR", "QAR");
    private static final Pattern ISO = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})");
    private static final Pattern SLASH = Pattern.compile("(?<!\\d)(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-](\\d{4})(?!\\d)");
    private static final Pattern NAMED1 = Pattern.compile("(?i)(?<!\\d)(\\d{1,2})\\s+(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\.?,?\\s+(\\d{4})");
    private static final Pattern NAMED2 = Pattern.compile("(?i)(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\.?\\s+(\\d{1,2}),?\\s+(\\d{4})");
    private static final List<String> MONTHS = List.of("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec");

    public static Suggestion parse(String text, LocalDate today) {
        String t = text == null ? "" : text;
        List<String> lines = new ArrayList<>();
        for (String l : t.split("\\R")) if (!l.isBlank()) lines.add(l.trim());
        return new Suggestion(amount(lines), currency(t), date(t, today), merchant(lines));
    }

    static List<BigDecimal> numbers(String line) {
        List<BigDecimal> out = new ArrayList<>();
        Matcher m = NUM_EU.matcher(line);
        while (m.find()) out.add(new BigDecimal(m.group(1).replace(".", "").replace(',', '.')));
        m = NUM.matcher(line);
        while (m.find()) out.add(new BigDecimal(m.group(1).replace(",", "")));
        return out;
    }

    private static Field<BigDecimal> amount(List<String> lines) {
        Set<BigDecimal> totals = new LinkedHashSet<>();
        for (String l : lines) if (TOTAL.matcher(l).find() && !SUB.matcher(l).find() && !SUBTOTAL.matcher(l.replaceAll("(?i)\\btotal\\b", "")).find()) { List<BigDecimal> n = numbers(l); if (!n.isEmpty()) totals.add(n.get(n.size() - 1)); }
        if (totals.size() == 1) return new Field<>(totals.iterator().next(), "HIGH", "Read from the line marked total.");
        if (totals.size() > 1) return new Field<>(Collections.max(totals), "LOW", "Several different totals were found (" + totals + "); the largest is suggested.");
        BigDecimal max = null;
        for (String l : lines) for (BigDecimal n : numbers(l)) if (max == null || n.compareTo(max) > 0) max = n;
        return max == null ? new Field<>(null, "LOW", "No amount could be read.") : new Field<>(max, "LOW", "No line is marked total; the largest amount on the receipt is suggested.");
    }

    private static Field<String> currency(String t) {
        Set<String> found = new LinkedHashSet<>();
        Matcher m = Pattern.compile("\\b([A-Z]{3})\\b").matcher(t);
        while (m.find()) if (CODES.contains(m.group(1))) found.add(m.group(1));
        if (found.size() == 1) return new Field<>(found.iterator().next(), "HIGH", "Printed on the receipt.");
        if (found.size() > 1) return new Field<>(found.iterator().next(), "LOW", "More than one currency is printed (" + found + ").");
        if (t.contains("₹") || t.matches("(?s).*\\bRs\\.?\\s*\\d.*")) return new Field<>("INR", "MEDIUM", "From the rupee sign.");
        if (t.contains("€")) return new Field<>("EUR", "MEDIUM", "From the euro sign.");
        if (t.contains("£")) return new Field<>("GBP", "MEDIUM", "From the pound sign.");
        if (t.contains("$")) return new Field<>("USD", "LOW", "A dollar sign is used by several currencies; check which one.");
        return new Field<>(null, "LOW", "No currency was found.");
    }

    private static Field<LocalDate> date(String t, LocalDate today) {
        List<LocalDate> found = new ArrayList<>(); boolean ambiguous = false;
        Matcher m = ISO.matcher(t);
        while (m.find()) add(found, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
        m = NAMED1.matcher(t);
        while (m.find()) add(found, Integer.parseInt(m.group(3)), MONTHS.indexOf(m.group(2).toLowerCase(Locale.ROOT)) + 1, Integer.parseInt(m.group(1)));
        m = NAMED2.matcher(t);
        while (m.find()) add(found, Integer.parseInt(m.group(3)), MONTHS.indexOf(m.group(1).toLowerCase(Locale.ROOT)) + 1, Integer.parseInt(m.group(2)));
        m = SLASH.matcher(t);
        while (m.find()) {
            int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2)), y = Integer.parseInt(m.group(3));
            if (a <= 12 && b <= 12 && a != b) ambiguous = true;
            add(found, y, a > 12 ? b : (b > 12 ? a : b), a > 12 ? a : (b > 12 ? b : a));   // day first unless the numbers say otherwise
        }
        List<LocalDate> sane = new ArrayList<>();
        for (LocalDate d : found) if (!d.isAfter(today.plusDays(1)) && d.isAfter(today.minusYears(3))) sane.add(d);
        if (sane.isEmpty()) return new Field<>(null, "LOW", found.isEmpty() ? "No date was found." : "The date found is in the future or more than three years old.");
        Set<LocalDate> distinct = new LinkedHashSet<>(sane);
        if (distinct.size() > 1) return new Field<>(sane.get(0), "LOW", "More than one date is printed (" + distinct + ").");
        if (ambiguous) return new Field<>(sane.get(0), "LOW", "Could be day/month or month/day; read as day first.");
        return new Field<>(sane.get(0), "HIGH", "Printed on the receipt.");
    }

    private static void add(List<LocalDate> into, int y, int month, int day) { try { into.add(LocalDate.of(y, month, day)); } catch (RuntimeException ignored) { /* not a real date */ } }

    private static Field<String> merchant(List<String> lines) {
        for (int i = 0; i < Math.min(lines.size(), 6); i++) {
            String l = lines.get(i);
            long letters = l.chars().filter(Character::isLetter).count();
            if (letters >= 3 && letters * 2 >= l.length() && !TOTAL.matcher(l).find() && !SLASH.matcher(l).find() && !ISO.matcher(l).find() && !l.toLowerCase(Locale.ROOT).matches(".*\\b(receipt|invoice|tax|bill|date|tel|phone|gst|vat)\\b.*"))
                return new Field<>(l.length() > 120 ? l.substring(0, 120) : l, i == 0 ? "MEDIUM" : "LOW", i == 0 ? "First line of the receipt." : "Taken from line " + (i + 1) + " of the receipt.");
        }
        return new Field<>(null, "LOW", "No merchant name was found.");
    }
}
