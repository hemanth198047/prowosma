package com.prowosma.backend.crm.core;

import java.util.Locale;
import java.util.Set;

/** Canonical forms used for duplicate detection and matching. Pure and cheap, so they can be stored next to the raw value and indexed. */
public final class CrmNormalize {
    private CrmNormalize() {}

    private static final Set<String> FREE_MAIL = Set.of("gmail.com", "yahoo.com", "outlook.com", "hotmail.com", "icloud.com", "aol.com", "proton.me", "protonmail.com", "live.com", "rediffmail.com", "yahoo.in");

    public static String email(String s) {
        if (s == null) return null;
        String e = s.trim().toLowerCase(Locale.ROOT);
        return e.isEmpty() ? null : e;
    }

    public static boolean validEmail(String s) {
        String e = email(s);
        return e != null && e.length() <= 254 && e.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$");
    }

    /** Digits only, keeping the last 10 as the matching key ("+91 98765-43210" and "098765 43210" match). Null when too short to be a phone. */
    public static String phoneKey(String s) {
        if (s == null) return null;
        String d = s.replaceAll("\\D", "");
        if (d.length() < 7) return null;
        return d.length() > 10 ? d.substring(d.length() - 10) : d;
    }

    public static boolean validPhone(String s) {
        if (s == null) return false;
        String d = s.replaceAll("\\D", "");
        return d.length() >= 7 && d.length() <= 15 && s.matches("^[+0-9()\\-\\s.]+$");
    }

    /** "https://www.Acme.com/about" and "ceo@acme.com" both give "acme.com". */
    public static String domain(String s) {
        if (s == null) return null;
        String d = s.trim().toLowerCase(Locale.ROOT);
        int at = d.lastIndexOf('@');
        if (at >= 0) d = d.substring(at + 1);
        d = d.replaceFirst("^[a-z]+://", "");
        int slash = d.indexOf('/');
        if (slash >= 0) d = d.substring(0, slash);
        int colon = d.indexOf(':');
        if (colon >= 0) d = d.substring(0, colon);
        d = d.replaceFirst("^www\\.", "");
        return d.isEmpty() || !d.contains(".") ? null : d;
    }

    public static boolean isFreeMailDomain(String domain) { return domain != null && FREE_MAIL.contains(domain); }

    /** Lower-case letters and digits only, with common company suffixes dropped, for comparing names. */
    public static String nameKey(String s) {
        if (s == null) return "";
        String n = s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} ]", " ");
        n = n.replaceAll("\\b(pvt|private|ltd|limited|llc|inc|incorporated|corp|corporation|co|company|gmbh|llp|plc)\\b", " ");
        return n.replaceAll("\\s+", " ").trim();
    }

    /** 0..1 similarity of two name keys (1 = same), from edit distance. */
    public static double similarity(String a, String b) {
        String x = nameKey(a), y = nameKey(b);
        if (x.isEmpty() || y.isEmpty()) return 0;
        if (x.equals(y)) return 1;
        int[] prev = new int[y.length() + 1], cur = new int[y.length() + 1];
        for (int j = 0; j <= y.length(); j++) prev[j] = j;
        for (int i = 1; i <= x.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= y.length(); j++)
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + (x.charAt(i - 1) == y.charAt(j - 1) ? 0 : 1));
            int[] t = prev; prev = cur; cur = t;
        }
        return 1.0 - (double) prev[y.length()] / Math.max(x.length(), y.length());
    }
}
