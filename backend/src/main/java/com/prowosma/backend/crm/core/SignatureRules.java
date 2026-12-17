package com.prowosma.backend.crm.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;

/** Tokens and fingerprints for quote acceptance links. Pure. */
public final class SignatureRules {
    private SignatureRules() {}
    public static final int DEFAULT_DAYS = 14, MAX_DAYS = 60;

    /** An unguessable link token (256 bits). Only its hash is stored. */
    public static String newToken() { byte[] b = new byte[32]; new SecureRandom().nextBytes(b); return HexFormat.of().formatHex(b); }
    public static boolean looksLikeToken(String t) { return t != null && t.matches("[0-9a-f]{64}"); }
    public static String sha256(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    public static boolean expired(Instant expiresAt, Instant now) { return expiresAt == null || !now.isBefore(expiresAt); }
    public static boolean validName(String n) { return n != null && n.trim().length() >= 2 && n.trim().length() <= 120; }
    /** Keeps the user-agent and similar free text short and free of line breaks before it is stored. */
    public static String tidy(String s, int max) { if (s == null) return null; String t = s.replaceAll("[\\r\\n\\t]+", " ").trim(); return t.length() > max ? t.substring(0, max) : t; }
}
