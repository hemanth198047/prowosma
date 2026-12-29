package com.prowosma.backend.aigov;

import com.prowosma.backend.integration.LlmClient;
import com.prowosma.backend.integration.LlmException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Sits in front of every AI call: refuses calls past the workspace's monthly token cap, masks personal data when asked, and records what each call used.
 * It records counts only, never the text. A problem in here must not break AI, so recording failures are swallowed.
 */
@Component
public class AiGovernance {
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern CARD = Pattern.compile("\\b(?:\\d[ -]?){13,19}\\b");
    private static final Pattern AADHAAR = Pattern.compile("\\b\\d{4}\\s\\d{4}\\s\\d{4}\\b");
    private static final Pattern PAN = Pattern.compile("\\b[A-Z]{5}\\d{4}[A-Z]\\b");
    private static final Pattern PHONE = Pattern.compile("(?<![\\w.])\\+?\\d[\\d\\s().-]{8,}\\d(?![\\w.])");

    private final MongoTemplate mongo;
    /** org to {cache expiry millis, tokens used this month}. A short cache so the cap check doesn't add a database sum to every call. */
    private final Map<String, long[]> used = new ConcurrentHashMap<>();

    public AiGovernance(MongoTemplate mongo) { this.mongo = mongo; }

    /** The signed-in person on this thread, lower-case, or null (background work, or no sign-in). */
    private static String currentUser() {
        try {
            var a = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            return a == null || !a.isAuthenticated() || "anonymousUser".equals(a.getPrincipal()) || a.getName() == null ? null : a.getName().toLowerCase(java.util.Locale.ROOT);
        } catch (RuntimeException e) { return null; }
    }

    private final Map<String, long[]> usedByUser = new ConcurrentHashMap<>();
    public long usedThisMonthByUser(String org, String email) {
        String k = org + "|" + email; long now = System.currentTimeMillis(); long[] c = usedByUser.get(k);
        if (c != null && c[0] > now) return c[1];
        var agg = Aggregation.newAggregation(Aggregation.match(Criteria.where("organizationId").is(org).and("userEmail").is(email).and("at").gte(monthStart())),
                Aggregation.group().sum("inputTokens").as("i").sum("outputTokens").as("o"));
        org.bson.Document d = mongo.aggregate(agg, "ai_usage", org.bson.Document.class).getUniqueMappedResult();
        long total = d == null ? 0 : ((Number) d.get("i")).longValue() + ((Number) d.get("o")).longValue();
        usedByUser.put(k, new long[]{now + 30_000, total});
        return total;
    }

    public AiLimits limits(String org) {
        AiLimits l = org == null ? null : mongo.findById(org, AiLimits.class);
        if (l == null) { l = new AiLimits(); l.setId(org); l.setOrganizationId(org); }
        return l;
    }

    public static String redact(String text) {
        if (text == null) return null;
        String t = EMAIL.matcher(text).replaceAll("[email]");
        t = AADHAAR.matcher(t).replaceAll("[id number]");
        t = PAN.matcher(t).replaceAll("[id number]");
        t = CARD.matcher(t).replaceAll("[number]");
        return PHONE.matcher(t).replaceAll("[phone]");
    }

    public static Instant monthStart() { LocalDate d = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1); return d.atStartOfDay().toInstant(ZoneOffset.UTC); }

    public long usedThisMonth(String org) {
        long now = System.currentTimeMillis(); long[] c = used.get(org);
        if (c != null && c[0] > now) return c[1];
        var agg = Aggregation.newAggregation(Aggregation.match(Criteria.where("organizationId").is(org).and("at").gte(monthStart())),
                Aggregation.group().sum("inputTokens").as("i").sum("outputTokens").as("o"));
        org.bson.Document d = mongo.aggregate(agg, "ai_usage", org.bson.Document.class).getUniqueMappedResult();
        long total = d == null ? 0 : ((Number) d.get("i")).longValue() + ((Number) d.get("o")).longValue();
        used.put(org, new long[]{now + 60_000, total});
        return total;
    }

    private final java.util.concurrent.ConcurrentHashMap<String, long[]> callCache = new java.util.concurrent.ConcurrentHashMap<>();
    public long callsThisMonth(String org) {
        long now = System.currentTimeMillis(); long[] c = callCache.get(org);
        if (c != null && c[0] > now) return c[1];
        long n = mongo.count(Query.query(Criteria.where("organizationId").is(org).and("at").gte(monthStart()).and("ok").is(true)), "ai_usage");
        callCache.put(org, new long[]{now + 30_000, n}); return n;
    }

    /** Called before a call. Returns the text to send (masked if the workspace asked for that) or throws when the monthly cap is used up. */
    public String prepare(String org, String userText) {
        if (org == null) return userText;
        int callCap = com.prowosma.backend.config.TenantGate.quota(org, "aiCallsMonthly");
        if (callCap > 0 && callsThisMonth(org) >= callCap)
            throw new LlmException(LlmException.Kind.RATE_LIMITED, "This workspace has used the AI calls included in its plan this month (" + callCap + "). It resets next month, or the Prowosma team can raise it.");
        AiLimits l = limits(org);
        if (l.getMonthlyTokenCap() > 0 && usedThisMonth(org) >= l.getMonthlyTokenCap())
            throw new LlmException(LlmException.Kind.RATE_LIMITED, "This workspace has used its monthly AI allowance (" + l.getMonthlyTokenCap() + " tokens). An admin can raise it under AI governance, or it resets next month.");
        String who = currentUser();
        if (who != null && l.getPerUserMonthlyTokenCap() > 0 && usedThisMonthByUser(org, who) >= l.getPerUserMonthlyTokenCap())
            throw new LlmException(LlmException.Kind.RATE_LIMITED, "You have used your own monthly AI allowance (" + l.getPerUserMonthlyTokenCap() + " tokens). An admin can raise it under AI governance, or it resets next month.");
        return l.isRedact() ? redact(userText) : userText;
    }

    public void record(String org, String feature, LlmClient.Result r) {
        try {
            AiUsage u = new AiUsage(); u.setOrganizationId(org); u.setAt(Instant.now()); u.setFeature(feature); u.setUserEmail(currentUser()); u.setProvider(r.provider()); u.setModel(r.model()); u.setInputTokens(r.inputTokens()); u.setOutputTokens(r.outputTokens()); u.setOk(true);
            mongo.insert(u);
            long[] c = used.get(org); if (c != null) c[1] += r.inputTokens() + r.outputTokens();
            String who = currentUser(); if (who != null) { long[] uc = usedByUser.get(org + "|" + who); if (uc != null) uc[1] += r.inputTokens() + r.outputTokens(); }
        } catch (RuntimeException ignored) { /* never break AI over bookkeeping */ }
    }

    public void recordFailure(String org, String feature, String kind) {
        try { AiUsage u = new AiUsage(); u.setOrganizationId(org); u.setAt(Instant.now()); u.setFeature(feature); u.setOk(false); u.setFailure(kind); mongo.insert(u); } catch (RuntimeException ignored) { }
    }

    public int purgeOld() {
        int n = 0;
        for (AiLimits l : mongo.findAll(AiLimits.class)) n += (int) mongo.remove(Query.query(Criteria.where("organizationId").is(l.getOrganizationId()).and("at").lt(Instant.now().minusSeconds(86400L * l.getRetentionDays()))), AiUsage.class).getDeletedCount();
        n += (int) mongo.remove(Query.query(Criteria.where("at").lt(Instant.now().minusSeconds(86400L * 365 * 3))), AiUsage.class).getDeletedCount();
        return n;
    }
}
