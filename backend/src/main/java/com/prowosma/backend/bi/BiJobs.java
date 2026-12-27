package com.prowosma.backend.bi;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.service.EmailService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Every morning, for each workspace that has a limit or a subscription: today's values are recorded (so history does not depend on someone opening the page),
 * the person who set a limit is e-mailed once when it starts being breached (and the mark is cleared when it stops), and each subscriber is sent their own copy
 * of the overview, built with their own access. Nothing goes to anyone else. A failed e-mail is retried the next morning.
 */
@Component
public class BiJobs {
    private static final Logger log = LoggerFactory.getLogger(BiJobs.class);
    private final MongoTemplate mongo;
    private final BusinessOverview overview;
    private final OpsContext ops;
    private final WorkspaceContext workspaceContext;
    private final EmailService email;
    private final com.prowosma.backend.service.VisibilityService visibility;

    public BiJobs(MongoTemplate mongo, BusinessOverview overview, OpsContext ops, WorkspaceContext workspaceContext, EmailService email, com.prowosma.backend.service.VisibilityService visibility) { this.mongo = mongo; this.overview = overview; this.ops = ops; this.workspaceContext = workspaceContext; this.email = email; this.visibility = visibility; }

    // ── a person's own subscription ──────────────────────────────────────────
    public Map<String, Object> subscription(String who) {
        OpsContext.Ctx c = ops.of(who, BusinessOverview.MODULE);
        BiSubscription s = mongo.findById(c.org() + ":" + c.email(), BiSubscription.class);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("frequency", s == null ? null : s.getFrequency()); m.put("lastSentAt", s == null || s.getLastSentAt() == null ? null : s.getLastSentAt().toString());
        return m;
    }

    public Map<String, Object> subscribe(String who, String frequency) {
        OpsContext.Ctx c = ops.of(who, BusinessOverview.MODULE);
        String f = frequency == null ? "" : frequency.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("DAILY", "WEEKLY", "MONTHLY").contains(f)) throw OpsException.invalid("INVALID_FREQUENCY", "Choose DAILY, WEEKLY or MONTHLY.");
        BiSubscription s = mongo.findById(c.org() + ":" + c.email(), BiSubscription.class);
        if (s == null) { s = new BiSubscription(); s.setId(c.org() + ":" + c.email()); s.setOrganizationId(c.org()); s.setEmail(c.email()); }
        s.setFrequency(f); mongo.save(s);
        return subscription(who);
    }

    public void unsubscribe(String who) { OpsContext.Ctx c = ops.of(who, BusinessOverview.MODULE); mongo.remove(Query.query(Criteria.where("_id").is(c.org() + ":" + c.email())), BiSubscription.class); }

    static boolean due(BiSubscription s, Instant now) {
        if (s.getLastSentAt() == null) return true;
        long hours = Duration.between(s.getLastSentAt(), now).toHours();
        return switch (s.getFrequency()) { case "DAILY" -> hours >= 20; case "WEEKLY" -> hours >= 6 * 24 + 12; case "MONTHLY" -> hours >= 27 * 24; default -> false; };
    }

    // ── the morning run ──────────────────────────────────────────────────────
    @Scheduled(cron = "0 40 6 * * *")
    public void morning() { try { run(Instant.now()); } catch (RuntimeException e) { log.warn("business overview morning run failed: {}", e.toString()); } }

    /** Returns {alerts, reports}: how many breach e-mails and subscription e-mails were sent. */
    public int[] run(Instant now) {
        Set<String> orgs = new LinkedHashSet<>();
        orgs.addAll(mongo.findDistinct(new Query(), "organizationId", BiThreshold.class, String.class));
        orgs.addAll(mongo.findDistinct(new Query(), "organizationId", BiSubscription.class, String.class));
        orgs.addAll(mongo.findDistinct(new Query(), "organizationId", BiDashboard.class, String.class));
        int alerts = 0, reports = 0;
        for (String org : orgs) {
            if (org == null) continue;
            RequestAttributes previous = RequestContextHolder.getRequestAttributes();
            RequestContextHolder.setRequestAttributes(new Plain());
            try {
                workspaceContext.setWorkspaceId(org);
                alerts += alertsFor(org);
                reports += reportsFor(org, now);
            } catch (RuntimeException e) { log.warn("business overview run failed for a workspace: {}", e.toString()); }
            finally { RequestContextHolder.setRequestAttributes(previous); }
        }
        return new int[]{alerts, reports};
    }

    private int alertsFor(String org) {
        int sent = 0;
        Map<String, List<BiThreshold>> bySetter = new LinkedHashMap<>();
        for (BiThreshold t : mongo.find(Query.query(Criteria.where("organizationId").is(org)).limit(500), BiThreshold.class)) bySetter.computeIfAbsent(String.valueOf(t.getSetBy()), k -> new ArrayList<>()).add(t);
        String today = LocalDate.now().toString();
        for (Map.Entry<String, List<BiThreshold>> e : bySetter.entrySet()) {
            try {
                if (restricted(org, e.getKey())) continue;
                // worked out with the access of the person who set the limit, who is the only one told
                Map<String, Map<String, Object>> rows = new HashMap<>();
                for (Map<String, Object> r : overview.overview(e.getKey())) rows.put(String.valueOf(r.get("key")), r);
                List<Map<String, Object>> newlyBreached = new ArrayList<>();
                for (BiThreshold t : e.getValue()) {
                    Map<String, Object> r = rows.get(t.getMetric());
                    if (r == null) continue;                                         // not visible to them now: leave the mark as it is
                    boolean breached = Boolean.TRUE.equals(r.get("breached"));
                    if (breached && t.getBreachedSince() == null) {
                        // claim first, so a second server cannot send the same alert
                        if (mongo.updateFirst(Query.query(Criteria.where("_id").is(t.getId()).and("breachedSince").is(null)), new Update().set("breachedSince", today), BiThreshold.class).getModifiedCount() == 1) newlyBreached.add(r);
                    } else if (!breached && t.getBreachedSince() != null) mongo.updateFirst(Query.query(Criteria.where("_id").is(t.getId())), new Update().unset("breachedSince"), BiThreshold.class);
                }
                if (!newlyBreached.isEmpty()) {
                    boolean ok;
                    try { ok = email.sendHtmlEmailForWorkspace(org, e.getKey(), null, "Limit breached: " + newlyBreached.stream().map(r -> String.valueOf(r.get("label"))).limit(3).reduce((a, b) -> a + ", " + b).orElse(""), "<p>These numbers have gone past the limits you set:</p>" + BusinessOverview.html(newlyBreached)); }
                    catch (RuntimeException failed) { ok = false; }
                    if (ok) sent++;
                    else for (Map<String, Object> r : newlyBreached) mongo.updateFirst(Query.query(Criteria.where("_id").is(org + ":" + r.get("key"))), new Update().unset("breachedSince"), BiThreshold.class);   // try again tomorrow
                }
            } catch (RuntimeException one) { log.warn("limit check failed for one person: {}", one.toString()); }
        }
        return sent;
    }

    private int reportsFor(String org, Instant now) {
        int sent = 0;
        for (BiSubscription s : mongo.find(Query.query(Criteria.where("organizationId").is(org)).limit(500), BiSubscription.class)) {
            if (!due(s, now)) continue;
            try {
                if (restricted(org, s.getEmail())) continue;
                List<Map<String, Object>> rows = overview.overview(s.getEmail());
                if (email.sendHtmlEmailForWorkspace(org, s.getEmail(), null, "Your business overview", "<p>Your " + s.getFrequency().toLowerCase(Locale.ROOT) + " business overview, as of " + LocalDate.now() + ".</p>" + BusinessOverview.html(rows))) {
                    mongo.updateFirst(Query.query(Criteria.where("_id").is(s.getId())), new Update().set("lastSentAt", now), BiSubscription.class); sent++;
                }
            } catch (RuntimeException one) { /* no longer a member, or the module is off: nothing is sent */ }
        }
        return sent;
    }

    /** A background job cannot apply an access profile, so anyone under one gets nothing from it rather than a figure their profile might hide. */
    private boolean restricted(String org, String person) { return visibility.scopeFor(person, org).isRestricted(); }

    private static final class Plain implements RequestAttributes {
        private final Map<String, Object> map = new HashMap<>();
        public Object getAttribute(String name, int scope) { return map.get(name); }
        public void setAttribute(String name, Object value, int scope) { map.put(name, value); }
        public void removeAttribute(String name, int scope) { map.remove(name); }
        public String[] getAttributeNames(int scope) { return map.keySet().toArray(new String[0]); }
        public void registerDestructionCallback(String name, Runnable callback, int scope) { }
        public Object resolveReference(String key) { return null; }
        public String getSessionId() { return "background"; }
        public Object getSessionMutex() { return this; }
    }
}
