package com.prowosma.backend.aigov;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;

/** AI governance under /api/ai-governance: limits, usage with cost, and feedback. Only counts are stored, never prompts or answers. */
@RestController
@RequestMapping("/api/ai-governance")
public class AiGovController {
    public static final String MODULE = "aigov";
    private final OpsContext context;
    private final AiGovernance gov;
    private final MongoTemplate mongo;
    private final com.prowosma.backend.service.ActivityLogService audit;
    private final com.prowosma.backend.service.FieldEncryptionService crypto;

    public AiGovController(OpsContext context, AiGovernance gov, MongoTemplate mongo, com.prowosma.backend.service.ActivityLogService audit, com.prowosma.backend.service.FieldEncryptionService crypto) { this.context = context; this.gov = gov; this.mongo = mongo; this.audit = audit; this.crypto = crypto; }

    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), MODULE); }
    /** The settings that matter for money, safety and routing, as one readable line, for the audit log (never any secret). */
    private static String snapshot(AiLimits l) {
        return "tokenCap=" + l.getMonthlyTokenCap() + "; perUser=" + l.getPerUserMonthlyTokenCap() + "; perService=" + l.getPerServiceMonthlyTokenCap()
                + "; budget=" + l.getMonthlyBudget() + "; redact=" + l.isRedact() + "; injection=" + l.getInjectionMode() + "; cache=" + l.isCacheEnabled() + "/" + l.getCacheHours() + "h"
                + "; routing=" + l.getRoutingMode() + "; free=" + l.getFreeTargets() + "; pins=" + l.getFeatureRoutes() + "; paidApproved=" + l.isPaidFallbackApproved()
                + "; priceIn=" + l.getPriceInPerMillion() + "; priceOut=" + l.getPriceOutPerMillion() + "; retention=" + l.getRetentionDays();
    }
    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    private static BigDecimal price(Object v, String what) {
        if (v == null || str(v).isEmpty()) return null;
        try { BigDecimal b = new BigDecimal(str(v)); if (b.signum() < 0 || b.compareTo(new BigDecimal("100000")) > 0) throw new NumberFormatException(); return b; }
        catch (NumberFormatException e) { throw OpsException.invalid("INVALID_PRICE", what + " must be a number from 0 to 100000."); }
    }

    @GetMapping("/limits")
    public Map<String, Object> limits(Authentication a) {
        OpsContext.Ctx c = ctx(a); AiLimits l = gov.limits(c.org());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("monthlyTokenCap", l.getMonthlyTokenCap()); m.put("perUserMonthlyTokenCap", l.getPerUserMonthlyTokenCap()); m.put("redact", l.isRedact()); m.put("retentionDays", l.getRetentionDays()); m.put("priceInPerMillion", l.getPriceInPerMillion()); m.put("priceOutPerMillion", l.getPriceOutPerMillion()); m.put("currency", l.getCurrency());
        m.put("usedThisMonth", gov.usedThisMonth(c.org())); m.put("manager", c.manager());
        m.put("killSwitch", l.isKillSwitch()); m.put("killReason", l.getKillReason());
        if (c.manager()) {
            m.put("monthlyBudget", l.getMonthlyBudget()); m.put("perServiceMonthlyTokenCap", l.getPerServiceMonthlyTokenCap());
            long[] io = gov.monthIo(c.org()); BigDecimal spent = AiGovernance.cost(l, io[0], io[1]);
            if (spent != null) m.put("spentThisMonth", spent.setScale(2, RoundingMode.HALF_UP));
            m.put("killBy", l.getKillBy()); m.put("killAt", l.getKillAt());
            m.put("injectionMode", l.getInjectionMode()); m.put("cacheEnabled", l.isCacheEnabled()); m.put("cacheHours", l.getCacheHours());
            m.put("routingMode", l.getRoutingMode()); m.put("freeTargets", l.getFreeTargets()); m.put("featureRoutes", l.getFeatureRoutes());
            m.put("paidFallbackApproved", l.isPaidFallbackApproved()); m.put("paidApprovedBy", l.getPaidApprovedBy()); m.put("paidApprovedAt", l.getPaidApprovedAt());
        }
        return m;
    }

    @PutMapping("/limits")
    public Map<String, Object> saveLimits(Authentication a, @RequestBody Map<String, Object> b) {
        OpsContext.Ctx c = ctx(a); c.requireManager();
        AiLimits l = gov.limits(c.org());
        String before = snapshot(l);
        if (b.containsKey("monthlyTokenCap")) { long v; try { v = Long.parseLong(str(b.get("monthlyTokenCap"))); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_CAP", "The cap is a whole number of tokens (0 for none)."); } if (v < 0 || v > 100_000_000_000L) throw OpsException.invalid("INVALID_CAP", "The cap is 0 to 100 billion tokens."); l.setMonthlyTokenCap(v); }
        if (b.containsKey("perUserMonthlyTokenCap")) { long v; try { v = Long.parseLong(str(b.get("perUserMonthlyTokenCap"))); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_CAP", "The limit is a whole number of tokens (0 for none)."); } if (v < 0 || v > 100_000_000_000L) throw OpsException.invalid("INVALID_CAP", "The limit is 0 to 100 billion tokens."); l.setPerUserMonthlyTokenCap(v); }
        if (b.get("redact") instanceof Boolean r) l.setRedact(r);
        if (b.containsKey("retentionDays")) { int d; try { d = Integer.parseInt(str(b.get("retentionDays"))); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_RETENTION", "Keep usage for 30 to 1095 days."); } if (d < 30 || d > 1095) throw OpsException.invalid("INVALID_RETENTION", "Keep usage for 30 to 1095 days."); l.setRetentionDays(d); }
        if (b.containsKey("priceInPerMillion")) l.setPriceInPerMillion(price(b.get("priceInPerMillion"), "The input price"));
        if (b.containsKey("priceOutPerMillion")) l.setPriceOutPerMillion(price(b.get("priceOutPerMillion"), "The output price"));
        if (b.containsKey("currency")) { String cur = str(b.get("currency")).toUpperCase(Locale.ROOT); if (!cur.isEmpty() && !cur.matches("[A-Z]{3}")) throw OpsException.invalid("INVALID_CURRENCY", "Use a 3-letter currency code."); l.setCurrency(cur.isEmpty() ? null : cur); }
        if (b.containsKey("perServiceMonthlyTokenCap")) { long v; try { v = Long.parseLong(str(b.get("perServiceMonthlyTokenCap"))); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_CAP", "The limit is a whole number of tokens (0 for none)."); } if (v < 0 || v > 100_000_000_000L) throw OpsException.invalid("INVALID_CAP", "The limit is 0 to 100 billion tokens."); l.setPerServiceMonthlyTokenCap(v); }
        if (b.containsKey("monthlyBudget")) l.setMonthlyBudget(price(b.get("monthlyBudget"), "The monthly budget"));
        if (l.getMonthlyBudget() != null && l.getMonthlyBudget().signum() > 0 && (l.getPriceInPerMillion() == null || l.getPriceOutPerMillion() == null))
            throw OpsException.invalid("PRICES_NEEDED", "A money budget needs both prices (per million tokens) so spending can be worked out. Enter the prices first.");
        if (b.containsKey("injectionMode")) { String m = str(b.get("injectionMode")).toUpperCase(Locale.ROOT); if (!Set.of("OFF", "FLAG", "BLOCK").contains(m)) throw OpsException.invalid("INVALID_MODE", "Injection protection is OFF, FLAG or BLOCK."); l.setInjectionMode(m); }
        if (b.get("cacheEnabled") instanceof Boolean ce) {
            if (ce && !l.isCacheEnabled() && !crypto.isActive()) throw OpsException.conflict("ENCRYPTION_OFF", "Answers can only be kept when the server's encryption key is set, because kept answers are stored encrypted. Ask whoever runs the server to set ENCRYPTION_KEY.");
            l.setCacheEnabled(ce);
        }
        if (b.containsKey("cacheHours")) { int h; try { h = Integer.parseInt(str(b.get("cacheHours"))); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_CACHE", "Keep answers for 1 to 168 hours."); } if (h < 1 || h > 168) throw OpsException.invalid("INVALID_CACHE", "Keep answers for 1 to 168 hours."); l.setCacheHours(h); }
        if (b.containsKey("routingMode")) { String m = str(b.get("routingMode")).toUpperCase(Locale.ROOT); if (!Set.of("DEFAULT", "FREE_FIRST").contains(m)) throw OpsException.invalid("INVALID_MODE", "Routing is DEFAULT or FREE_FIRST."); l.setRoutingMode(m); }
        if (b.get("freeTargets") instanceof List<?> ft) { List<String> out = new ArrayList<>(); for (Object o : ft) { String t = str(o); if (!t.isEmpty() && t.length() <= 60 && !out.contains(t)) out.add(t); } if (out.size() > 10) throw OpsException.invalid("INVALID_ROUTE", "Name at most 10 free providers."); l.setFreeTargets(out); }
        if (b.get("featureRoutes") instanceof Map<?, ?> fr) { Map<String, String> out = new LinkedHashMap<>(); fr.forEach((k, v) -> { String key = str(k), val = str(v); if (!key.isEmpty() && !val.isEmpty()) { if (key.length() > 60 || val.length() > 60 || out.size() >= 30) throw OpsException.invalid("INVALID_ROUTE", "Feature names and provider labels are up to 60 characters; at most 30 routes."); out.put(key, val); } }); l.setFeatureRoutes(out); }
        if ("FREE_FIRST".equals(l.getRoutingMode()) && l.getFreeTargets().isEmpty()) throw OpsException.invalid("NO_FREE_TARGET", "Free-first routing needs at least one provider named as free (the label shown in AI Settings, or \"main provider\").");
        if (l.isPaidFallbackApproved() && (l.getMonthlyBudget() == null || l.getMonthlyBudget().signum() <= 0)) {      // no ceiling, no paid fallback
            l.setPaidFallbackApproved(false); l.setPaidApprovedBy(null); l.setPaidApprovedAt(null);
        }
        mongo.save(l);
        String after = snapshot(l);
        if (!before.equals(after)) audit.log("AI_GOVERNANCE", c.org(), "AI limits", "UPDATED", before, after, c.email());
        return limits(a);
    }

    /** Usage in a date range (default: this month). Cost is shown only when the admin has entered prices. */
    @GetMapping("/usage")
    public Map<String, Object> usage(Authentication a, @RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        OpsContext.Ctx c = ctx(a); c.requireManager();
        Instant lo, hi;
        try { lo = from == null || from.isBlank() ? AiGovernance.monthStart() : java.time.LocalDate.parse(from).atStartOfDay().toInstant(ZoneOffset.UTC); hi = to == null || to.isBlank() ? Instant.now().plusSeconds(60) : java.time.LocalDate.parse(to).plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC); }
        catch (RuntimeException e) { throw OpsException.invalid("INVALID_DATE", "Dates are year-month-day."); }
        Map<String, long[]> byFeature = new TreeMap<>(), byModel = new TreeMap<>(), byDay = new TreeMap<>();
        long calls = 0, failed = 0, in = 0, out = 0, cachedHits = 0, flaggedCalls = 0;
        for (AiUsage u : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("at").gte(lo).lt(hi)).limit(200000), AiUsage.class)) {
            calls++; if (!u.isOk()) failed++; if (u.isCached()) cachedHits++; if (u.isFlagged()) flaggedCalls++; in += u.getInputTokens(); out += u.getOutputTokens();
            add(byFeature, u.getFeature() == null ? "(unnamed)" : u.getFeature(), u); add(byModel, u.getModel() == null ? "(none)" : u.getModel(), u); add(byDay, u.getAt().atZone(ZoneOffset.UTC).toLocalDate().toString(), u);
        }
        AiLimits l = gov.limits(c.org());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("calls", calls); m.put("failedCalls", failed); m.put("cachedAnswers", cachedHits); m.put("flaggedForInjection", flaggedCalls); m.put("inputTokens", in); m.put("outputTokens", out);
        if (l.getPriceInPerMillion() != null && l.getPriceOutPerMillion() != null) {
            BigDecimal cost = BigDecimal.valueOf(in).multiply(l.getPriceInPerMillion()).add(BigDecimal.valueOf(out).multiply(l.getPriceOutPerMillion())).divide(BigDecimal.valueOf(1_000_000), 2, RoundingMode.HALF_UP);
            m.put("estimatedCost", cost); m.put("currency", l.getCurrency());
        }
        m.put("byFeature", table(byFeature)); m.put("byModel", table(byModel)); m.put("byDay", table(byDay));
        return m;
    }

    private static void add(Map<String, long[]> map, String key, AiUsage u) { long[] r = map.computeIfAbsent(key, k -> new long[3]); r[0]++; r[1] += u.getInputTokens(); r[2] += u.getOutputTokens(); }
    private static List<Map<String, Object>> table(Map<String, long[]> map) { List<Map<String, Object>> out = new ArrayList<>(); map.forEach((k, r) -> out.add(Map.of("name", k, "calls", r[0], "inputTokens", r[1], "outputTokens", r[2]))); return out; }

    @PostMapping("/feedback")
    public ResponseEntity<Void> feedback(Authentication a, @RequestBody Map<String, Object> b) {
        OpsContext.Ctx c = ctx(a);
        String rating = str(b.get("rating")).toUpperCase(Locale.ROOT), feature = str(b.get("feature")), comment = str(b.get("comment"));
        if (!Set.of("UP", "DOWN").contains(rating)) throw OpsException.invalid("INVALID_RATING", "Rating is UP or DOWN.");
        if (feature.length() > 60 || comment.length() > 500) throw OpsException.invalid("INVALID_FEEDBACK", "Keep the feature name under 60 and the comment under 500 characters.");
        if (mongo.count(Query.query(Criteria.where("organizationId").is(c.org()).and("by").is(c.email()).and("at").gte(Instant.now().minusSeconds(3600))), AiFeedback.class) >= 60) throw OpsException.conflict("TOO_MANY", "That's a lot of feedback in an hour. Try again later.");
        AiFeedback f = new AiFeedback(); f.setId(UUID.randomUUID().toString()); f.setOrganizationId(c.org()); f.setFeature(feature.isEmpty() ? null : feature); f.setRating(rating); f.setComment(comment.isEmpty() ? null : comment); f.setBy(c.email()); f.setAt(Instant.now());
        mongo.insert(f);
        return ResponseEntity.status(201).build();
    }

    @GetMapping("/feedback")
    public Map<String, Object> feedbackSummary(Authentication a) {
        OpsContext.Ctx c = ctx(a); c.requireManager();
        Map<String, long[]> by = new TreeMap<>(); List<Map<String, Object>> recent = new ArrayList<>();
        for (AiFeedback f : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())).with(Sort.by(Sort.Direction.DESC, "at")).limit(2000), AiFeedback.class)) {
            long[] r = by.computeIfAbsent(f.getFeature() == null ? "(unnamed)" : f.getFeature(), k -> new long[2]); r["UP".equals(f.getRating()) ? 0 : 1]++;
            if ("DOWN".equals(f.getRating()) && f.getComment() != null && recent.size() < 20) recent.add(Map.of("feature", f.getFeature() == null ? "" : f.getFeature(), "comment", f.getComment(), "at", f.getAt().toString()));
        }
        List<Map<String, Object>> rows = new ArrayList<>(); by.forEach((k, r) -> rows.add(Map.of("feature", k, "up", r[0], "down", r[1])));
        return Map.of("byFeature", rows, "recentComplaints", recent);
    }

    @Scheduled(cron = "0 45 3 * * *")
    public void purge() { try { gov.purgeOld(); } catch (RuntimeException ignored) { } }
}
