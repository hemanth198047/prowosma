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

    public AiGovController(OpsContext context, AiGovernance gov, MongoTemplate mongo) { this.context = context; this.gov = gov; this.mongo = mongo; }

    private OpsContext.Ctx ctx(Authentication a) { return context.of(a.getName(), MODULE); }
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
        return m;
    }

    @PutMapping("/limits")
    public Map<String, Object> saveLimits(Authentication a, @RequestBody Map<String, Object> b) {
        OpsContext.Ctx c = ctx(a); c.requireManager();
        AiLimits l = gov.limits(c.org());
        if (b.containsKey("monthlyTokenCap")) { long v; try { v = Long.parseLong(str(b.get("monthlyTokenCap"))); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_CAP", "The cap is a whole number of tokens (0 for none)."); } if (v < 0 || v > 100_000_000_000L) throw OpsException.invalid("INVALID_CAP", "The cap is 0 to 100 billion tokens."); l.setMonthlyTokenCap(v); }
        if (b.containsKey("perUserMonthlyTokenCap")) { long v; try { v = Long.parseLong(str(b.get("perUserMonthlyTokenCap"))); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_CAP", "The limit is a whole number of tokens (0 for none)."); } if (v < 0 || v > 100_000_000_000L) throw OpsException.invalid("INVALID_CAP", "The limit is 0 to 100 billion tokens."); l.setPerUserMonthlyTokenCap(v); }
        if (b.get("redact") instanceof Boolean r) l.setRedact(r);
        if (b.containsKey("retentionDays")) { int d; try { d = Integer.parseInt(str(b.get("retentionDays"))); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_RETENTION", "Keep usage for 30 to 1095 days."); } if (d < 30 || d > 1095) throw OpsException.invalid("INVALID_RETENTION", "Keep usage for 30 to 1095 days."); l.setRetentionDays(d); }
        if (b.containsKey("priceInPerMillion")) l.setPriceInPerMillion(price(b.get("priceInPerMillion"), "The input price"));
        if (b.containsKey("priceOutPerMillion")) l.setPriceOutPerMillion(price(b.get("priceOutPerMillion"), "The output price"));
        if (b.containsKey("currency")) { String cur = str(b.get("currency")).toUpperCase(Locale.ROOT); if (!cur.isEmpty() && !cur.matches("[A-Z]{3}")) throw OpsException.invalid("INVALID_CURRENCY", "Use a 3-letter currency code."); l.setCurrency(cur.isEmpty() ? null : cur); }
        mongo.save(l);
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
        long calls = 0, failed = 0, in = 0, out = 0;
        for (AiUsage u : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("at").gte(lo).lt(hi)).limit(200000), AiUsage.class)) {
            calls++; if (!u.isOk()) failed++; in += u.getInputTokens(); out += u.getOutputTokens();
            add(byFeature, u.getFeature() == null ? "(unnamed)" : u.getFeature(), u); add(byModel, u.getModel() == null ? "(none)" : u.getModel(), u); add(byDay, u.getAt().atZone(ZoneOffset.UTC).toLocalDate().toString(), u);
        }
        AiLimits l = gov.limits(c.org());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("calls", calls); m.put("failedCalls", failed); m.put("inputTokens", in); m.put("outputTokens", out);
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
