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
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AiGovernance.class);
    private final MongoTemplate mongo;
    /** org to {cache expiry millis, tokens used this month}. A short cache so the cap check doesn't add a database sum to every call. */
    private final Map<String, long[]> used = new ConcurrentHashMap<>();

    public AiGovernance(MongoTemplate mongo) { this.mongo = mongo; }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.prowosma.backend.service.FieldEncryptionService crypto;

    private static final ThreadLocal<String> ATTRIBUTED = new ThreadLocal<>();

    /** Background work done for a named person (for example a meeting job someone asked for): its AI use counts toward that person's allowance too. Use in try-with-resources. */
    public static AutoCloseable attributeTo(String email) {
        String e = email == null ? null : email.trim().toLowerCase(java.util.Locale.ROOT);
        if (e == null || !e.matches("[^@\\s]+@[^@\\s]+") || currentSignedIn() != null) return () -> { };
        ATTRIBUTED.set(e);
        return ATTRIBUTED::remove;
    }

    /** The person signed in on this thread, lower-case, or null (background work, or no sign-in). */
    private static String currentSignedIn() {
        try {
            var a = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            return a == null || !a.isAuthenticated() || "anonymousUser".equals(a.getPrincipal()) || a.getName() == null ? null : a.getName().toLowerCase(java.util.Locale.ROOT);
        } catch (RuntimeException e) { return null; }
    }

    /** The person this call is charged to: the signed-in person, or whoever a background job was started for; null when nobody is attributable. */
    private static String currentUser() { String s = currentSignedIn(); return s != null ? s : ATTRIBUTED.get(); }

    /** True when nobody is signed in on this thread: a scheduled or queued job. Such work always counts against its service's allowance, and also against the person it is attributed to. */
    private static boolean isBackground() { return currentSignedIn() == null; }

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
        long n = mongo.count(Query.query(Criteria.where("organizationId").is(org).and("at").gte(monthStart()).and("ok").is(true).and("cached").ne(true)), "ai_usage");
        callCache.put(org, new long[]{now + 30_000, n}); return n;
    }

    /** Called before a call (no feature known). Returns the text to send (masked if the workspace asked for that) or throws when a limit is reached. */
    public String prepare(String org, String userText) {
        if (org == null) return userText;
        AiLimits l = limits(org);
        checkLimits(org, null, l);
        return l.isRedact() ? redact(userText) : userText;
    }

    private static String actorOf(String who, String feature) { return !isBackground() && who != null ? "user:" + who : "service:" + (feature == null || feature.isBlank() ? "background" : feature); }

    public static BigDecimal cost(AiLimits l, long in, long out) {
        if (l.getPriceInPerMillion() == null || l.getPriceOutPerMillion() == null) return null;
        return BigDecimal.valueOf(in).multiply(l.getPriceInPerMillion()).add(BigDecimal.valueOf(out).multiply(l.getPriceOutPerMillion())).divide(BigDecimal.valueOf(1_000_000), 4, RoundingMode.HALF_UP);
    }

    private final Map<String, long[]> usedIo = new ConcurrentHashMap<>();
    /** {input, output} tokens this month for the workspace, cached for half a minute and topped up as calls are recorded. */
    public long[] monthIo(String org) {
        long now = System.currentTimeMillis(); long[] c = usedIo.get(org);
        if (c != null && c[0] > now) return new long[]{c[1], c[2]};
        var agg = Aggregation.newAggregation(Aggregation.match(Criteria.where("organizationId").is(org).and("at").gte(monthStart())),
                Aggregation.group().sum("inputTokens").as("i").sum("outputTokens").as("o"));
        org.bson.Document d = mongo.aggregate(agg, "ai_usage", org.bson.Document.class).getUniqueMappedResult();
        long i = d == null ? 0 : ((Number) d.get("i")).longValue(), o = d == null ? 0 : ((Number) d.get("o")).longValue();
        usedIo.put(org, new long[]{now + 30_000, i, o});
        return new long[]{i, o};
    }

    private final Map<String, long[]> usedByActor = new ConcurrentHashMap<>();
    public long usedThisMonthByService(String org, String actor) {
        String k = org + "|" + actor; long now = System.currentTimeMillis(); long[] c = usedByActor.get(k);
        if (c != null && c[0] > now) return c[1];
        var agg = Aggregation.newAggregation(Aggregation.match(Criteria.where("organizationId").is(org).and("actor").is(actor).and("at").gte(monthStart())),
                Aggregation.group().sum("inputTokens").as("i").sum("outputTokens").as("o"));
        org.bson.Document d = mongo.aggregate(agg, "ai_usage", org.bson.Document.class).getUniqueMappedResult();
        long total = d == null ? 0 : ((Number) d.get("i")).longValue() + ((Number) d.get("o")).longValue();
        usedByActor.put(k, new long[]{now + 30_000, total});
        return total;
    }

    /** Everything that can stop a call before it is made: kill switch, plan calls, workspace tokens, money budget, per-person and per-service limits. */
    private void checkLimits(String org, String feature, AiLimits l) {
        if (l.isKillSwitch())
            throw new LlmException(LlmException.Kind.NOT_CONFIGURED, "AI is switched off for this workspace by an admin" + (l.getKillReason() == null || l.getKillReason().isBlank() ? "." : " (" + l.getKillReason() + ")."));
        int callCap = com.prowosma.backend.config.TenantGate.quota(org, "aiCallsMonthly");
        if (callCap > 0 && callsThisMonth(org) >= callCap)
            throw new LlmException(LlmException.Kind.RATE_LIMITED, "This workspace has used the AI calls included in its plan this month (" + callCap + "). It resets next month, or the Prowosma team can raise it.");
        if (l.getMonthlyTokenCap() > 0 && usedThisMonth(org) >= l.getMonthlyTokenCap())
            throw new LlmException(LlmException.Kind.RATE_LIMITED, "This workspace has used its monthly AI allowance (" + l.getMonthlyTokenCap() + " tokens). An admin can raise it under AI governance, or it resets next month.");
        if (l.getMonthlyBudget() != null && l.getMonthlyBudget().signum() > 0) {
            long[] io = monthIo(org); BigDecimal spent = cost(l, io[0], io[1]);
            if (spent != null && spent.compareTo(l.getMonthlyBudget()) >= 0)
                throw new LlmException(LlmException.Kind.RATE_LIMITED, "This workspace has reached its monthly AI budget (" + l.getMonthlyBudget().stripTrailingZeros().toPlainString() + (l.getCurrency() == null ? "" : " " + l.getCurrency()) + "). An admin can raise it under AI governance, or it resets next month.");
        }
        String who = currentUser();
        if (who != null && l.getPerUserMonthlyTokenCap() > 0 && usedThisMonthByUser(org, who) >= l.getPerUserMonthlyTokenCap())
            throw new LlmException(LlmException.Kind.RATE_LIMITED, "You have used your own monthly AI allowance (" + l.getPerUserMonthlyTokenCap() + " tokens). An admin can raise it under AI governance, or it resets next month.");
        if (isBackground() && l.getPerServiceMonthlyTokenCap() > 0 && usedThisMonthByService(org, actorOf(null, feature)) >= l.getPerServiceMonthlyTokenCap())
            throw new LlmException(LlmException.Kind.RATE_LIMITED, "This background AI service has used its monthly allowance (" + l.getPerServiceMonthlyTokenCap() + " tokens). An admin can raise it under AI governance, or it resets next month.");
    }

    /** What goes to the model for one call, and what was decided about it. */
    public record Plan(String system, String user, String actor, boolean flagged, String cacheKey, boolean cacheable) {}

    /** The text of the approved active version of the workspace's instructions for a feature, or null. */
    public String appendix(String org, String feature) {
        if (org == null || feature == null) return null;
        AiPrompt p = mongo.findOne(Query.query(Criteria.where("organizationId").is(org).and("feature").is(feature).and("activeVersion").gt(0)), AiPrompt.class);
        if (p == null) return null;
        return p.getVersions().stream().filter(v -> v.getNumber() == p.getActiveVersion() && "APPROVED".equals(v.getStatus())).map(AiPrompt.Version::getText).findFirst().orElse(null);
    }

    /** All the checks and changes before a call: limits, masking, library instructions, injection guard and the cache key. */
    public Plan begin(String org, String feature, String system, String user) {
        if (org == null) return new Plan(system, user, actorOf(currentUser(), feature), false, null, false);
        AiLimits l = limits(org);
        checkLimits(org, feature, l);
        String who = currentUser(); String actor = actorOf(who, feature);
        String text = l.isRedact() ? redact(user) : user;
        boolean redactedSomething = l.isRedact() && user != null && !user.equals(text);
        boolean flagged = false; String mode = l.getInjectionMode() == null ? "FLAG" : l.getInjectionMode();
        String sys = system == null ? "" : system;
        String extra = appendix(org, feature);
        if (extra != null && !extra.isBlank()) sys = sys + "\n\nWorkspace instructions (approved by an admin):\n" + extra;
        if (!"OFF".equals(mode)) {
            List<String> hits = PromptGuard.scan(text);
            if (!hits.isEmpty()) {
                flagged = true;
                if ("BLOCK".equals(mode)) {
                    recordFailure(org, feature, "INJECTION_BLOCKED");
                    throw new LlmException(LlmException.Kind.BAD_RESPONSE, "This text contains wording that tries to give the AI orders (" + String.join(", ", hits) + "), so it was not sent. An admin can change this under AI governance.");
                }
            }
            sys = sys + PromptGuard.GUARD;
        }
        boolean cacheable = !isBackground() && l.isCacheEnabled() && crypto != null && crypto.isActive() && !flagged && !redactedSomething && feature != null && !"ai_eval".equals(feature)
                && text != null && text.length() <= 40_000;
        String key = cacheable ? sha(org + "\u0001" + actor + "\u0001" + feature + "\u0001" + sys + "\u0001" + text) : null;
        return new Plan(sys, text, actor, flagged, key, cacheable);
    }

    private static String sha(String s) {
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** A kept answer for exactly this workspace, person, feature, instructions and text, if still fresh. */
    public Optional<LlmClient.Result> cached(String org, Plan p) {
        if (org == null || !p.cacheable() || p.cacheKey() == null) return Optional.empty();
        try {
            AiCacheEntry e = mongo.findOne(Query.query(Criteria.where("organizationId").is(org).and("actor").is(p.actor()).and("keyHash").is(p.cacheKey()).and("expiresAt").gt(Instant.now())), AiCacheEntry.class);
            if (e == null) return Optional.empty();
            mongo.updateFirst(Query.query(Criteria.where("_id").is(e.getId())), new org.springframework.data.mongodb.core.query.Update().inc("hits", 1), AiCacheEntry.class);
            return Optional.of(new LlmClient.Result(crypto.decrypt(e.getTextEnc()), 0, 0, e.getProvider(), e.getModel(), false));
        } catch (RuntimeException ex) { LOG.warn("AI cache lookup failed: {}", ex.toString()); return Optional.empty(); }
    }

    public void recordCacheHit(String org, String feature, Plan p, LlmClient.Result r) {
        try {
            AiUsage u = new AiUsage(); u.setOrganizationId(org); u.setAt(Instant.now()); u.setFeature(feature); u.setUserEmail(currentUser()); u.setActor(p.actor());
            u.setProvider(r.provider()); u.setModel(r.model()); u.setCached(true); u.setOk(true); mongo.insert(u);
        } catch (RuntimeException ignored) { }
    }

    /** After a successful call: records usage, refuses an answer that repeats the hidden instructions, removes remote images, and keeps the answer if caching is on. */
    public LlmClient.Result finish(String org, String feature, Plan p, LlmClient.Result r) {
        record(org, feature, r, p);
        if (PromptGuard.leaked(r.text())) {
            recordFailure(org, feature, "INSTRUCTIONS_LEAKED");
            throw new LlmException(LlmException.Kind.BAD_RESPONSE, "The AI reply was withheld because it repeated its hidden instructions.");
        }
        String text = PromptGuard.scrub(r.text());
        LlmClient.Result out = text.equals(r.text()) ? r : new LlmClient.Result(text, r.inputTokens(), r.outputTokens(), r.provider(), r.model(), r.truncated());
        if (p.cacheable() && p.cacheKey() != null && !out.truncated() && org != null && text.length() <= 40_000) {
            try {
                AiLimits l = limits(org);
                AiCacheEntry e = new AiCacheEntry(); e.setOrganizationId(org); e.setActor(p.actor()); e.setKeyHash(p.cacheKey()); e.setTextEnc(crypto.encrypt(text));
                e.setInputTokens(r.inputTokens()); e.setOutputTokens(r.outputTokens()); e.setProvider(r.provider()); e.setModel(r.model());
                e.setCreatedAt(Instant.now()); e.setExpiresAt(Instant.now().plusSeconds(3600L * Math.max(1, Math.min(168, l.getCacheHours()))));
                mongo.insert(e);
            } catch (RuntimeException ex) { LOG.warn("AI answer could not be kept: {}", ex.toString()); }
        }
        return out;
    }

    public void record(String org, String feature, LlmClient.Result r) { record(org, feature, r, null); }

    /** Usage for a call made outside the central client (the older assistant path), whose provider reply carries no token counts: sizes are estimated from the text length and marked as such. */
    public void recordEstimated(String org, String feature, String provider, String model, String system, String user, String answer) {
        try {
            long in = ((system == null ? 0 : system.length()) + (user == null ? 0 : user.length())) / 4, out = (answer == null ? 0 : answer.length()) / 4;
            AiUsage u = new AiUsage(); u.setOrganizationId(org); u.setAt(Instant.now()); u.setFeature(feature); u.setUserEmail(currentUser()); u.setActor(actorOf(currentUser(), feature));
            u.setProvider(provider); u.setModel(model); u.setInputTokens((int) in); u.setOutputTokens((int) out); u.setOk(true); u.setEstimated(true);
            mongo.insert(u);
            long[] c = used.get(org); if (c != null) c[1] += in + out;
            long[] io = usedIo.get(org); if (io != null) { io[1] += in; io[2] += out; }
        } catch (RuntimeException ignored) { }
    }

    private void record(String org, String feature, LlmClient.Result r, Plan p) {
        try {
            String who = currentUser();
            AiUsage u = new AiUsage(); u.setOrganizationId(org); u.setAt(Instant.now()); u.setFeature(feature); u.setUserEmail(who); u.setActor(p != null ? p.actor() : actorOf(who, feature)); u.setFlagged(p != null && p.flagged());
            u.setProvider(r.provider()); u.setModel(r.model()); u.setInputTokens(r.inputTokens()); u.setOutputTokens(r.outputTokens()); u.setOk(true);
            mongo.insert(u);
            long n = (long) r.inputTokens() + r.outputTokens();
            long[] c = used.get(org); if (c != null) c[1] += n;
            long[] io = usedIo.get(org); if (io != null) { io[1] += r.inputTokens(); io[2] += r.outputTokens(); }
            if (who != null) { long[] uc = usedByUser.get(org + "|" + who); if (uc != null) uc[1] += n; }
            if (isBackground()) { long[] sc = usedByActor.get(org + "|" + u.getActor()); if (sc != null) sc[1] += n; }
            long[] cc = callCache.get(org); if (cc != null) cc[1]++;
        } catch (RuntimeException ignored) { /* never break AI over bookkeeping */ }
    }

    public void recordFailure(String org, String feature, String kind) {
        try { AiUsage u = new AiUsage(); u.setOrganizationId(org); u.setAt(Instant.now()); u.setFeature(feature); u.setOk(false); u.setFailure(kind); mongo.insert(u); } catch (RuntimeException ignored) { }
    }

    public int purgeOld() {
        int n = 0;
        for (AiLimits l : mongo.findAll(AiLimits.class)) n += (int) mongo.remove(Query.query(Criteria.where("organizationId").is(l.getOrganizationId()).and("at").lt(Instant.now().minusSeconds(86400L * l.getRetentionDays()))), AiUsage.class).getDeletedCount();
        n += (int) mongo.remove(Query.query(Criteria.where("at").lt(Instant.now().minusSeconds(86400L * 365 * 3))), AiUsage.class).getDeletedCount();
        n += (int) mongo.remove(Query.query(Criteria.where("expiresAt").lt(Instant.now())), AiCacheEntry.class).getDeletedCount();
        return n;
    }
}
