package com.prowosma.backend.config;

import com.prowosma.backend.ops.OpsException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

/**
 * One place that answers "is this workspace suspended?". Signed-in requests are checked in WorkspaceFilter; public pages, links and
 * inbound callbacks find their workspace from a key or token, so each of them calls {@link #require(String)} right after that lookup.
 * The answer is cached for 15 seconds, so a suspension or reactivation takes effect within that time.
 */
@Component
public class TenantGate {
    private static volatile TenantGate instance;
    private final MongoTemplate mongo;
    private final ConcurrentHashMap<String, long[]> cache = new ConcurrentHashMap<>();

    public TenantGate(MongoTemplate mongo) { this.mongo = mongo; instance = this; }

    public boolean suspended(String org) {
        if (org == null || org.isBlank()) return false;
        long now = System.currentTimeMillis(); long[] hit = cache.get(org);
        if (hit != null && now - hit[1] < 15_000) return hit[0] == 1;
        boolean v;
        try { v = mongo.exists(Query.query(Criteria.where("_id").is(org).and("status").is("SUSPENDED")), "platform_tenants"); }
        catch (RuntimeException e) { return false; }
        if (cache.size() > 10_000) cache.clear();
        cache.put(org, new long[]{v ? 1 : 0, now}); return v;
    }

    private final ConcurrentHashMap<String, long[]> quotaCache = new ConcurrentHashMap<>();
    /** A limit the platform owner set for this workspace (seatQuota, storageMb, aiCallsMonthly). 0 means no limit, and so does a workspace with no plan record. */
    public static int quota(String org, String field) {
        TenantGate g = instance; if (g == null || org == null) return 0;
        String k = org + "|" + field; long now = System.currentTimeMillis(); long[] hit = g.quotaCache.get(k);
        if (hit != null && now - hit[1] < 15_000) return (int) hit[0];
        int v = 0;
        try { org.bson.Document t = g.mongo.findOne(Query.query(Criteria.where("_id").is(org)), org.bson.Document.class, "platform_tenants"); if (t != null && t.get(field) instanceof Number n) v = Math.max(0, n.intValue()); }
        catch (RuntimeException e) { return 0; }
        if (g.quotaCache.size() > 10_000) g.quotaCache.clear();
        g.quotaCache.put(k, new long[]{v, now}); return v;
    }

    /** Forget what was cached for one workspace: used right after the platform owner changes its status. */
    public void forget(String org) { if (org != null) { cache.remove(org); quotaCache.keySet().removeIf(k -> k.startsWith(org + "|")); } }

    public static void forgetStatic(String org) { TenantGate g = instance; if (g != null) g.forget(org); }
    /** People in a workspace for seat purposes: the larger of sign-in accounts and team-member records, so neither way of adding people escapes the limit. */
    public static long peopleIn(String org) {
        TenantGate g = instance; if (g == null) return 0;
        Query q = Query.query(Criteria.where("organizationId").is(org));
        return Math.max(g.mongo.count(q, com.prowosma.backend.model.User.class), g.mongo.count(q, com.prowosma.backend.model.TeamMember.class));
    }
    private volatile java.util.Map<String, Integer> rollouts = java.util.Map.of(); private volatile long rolloutsAt;
    /**
     * Gradual release of a module. With no rollout record a module is for everyone; with one, a workspace is in when a fixed hash of
     * its id and the module is below the percentage. The same workspace always gets the same answer, and raising the percentage only ever adds workspaces.
     */
    public static boolean inRollout(String org, String module) {
        TenantGate g = instance; if (g == null || org == null || module == null) return true;
        long now = System.currentTimeMillis();
        if (now - g.rolloutsAt > 15_000) {
            try { java.util.Map<String, Integer> m = new java.util.HashMap<>(); for (org.bson.Document d : g.mongo.findAll(org.bson.Document.class, "platform_rollouts")) if (d.get("percent") instanceof Number n) m.put(d.getString("_id"), n.intValue()); g.rollouts = m; }
            catch (RuntimeException e) { g.rollouts = java.util.Map.of(); }
            g.rolloutsAt = now;
        }
        Integer pct = g.rollouts.get(module); if (pct == null || pct >= 100) return true; if (pct <= 0) return false;
        return bucket(org, module) < pct;
    }
    public static int bucket(String org, String module) { java.util.zip.CRC32 c = new java.util.zip.CRC32(); c.update((org + ":" + module).getBytes(java.nio.charset.StandardCharsets.UTF_8)); return (int) (c.getValue() % 100); }
    public static void forgetRollouts() { TenantGate g = instance; if (g != null) g.rolloutsAt = 0; }
    public static boolean available() { return instance != null; }
    public static boolean isSuspended(String org) { TenantGate g = instance; return g != null && g.suspended(org); }

    /** For public routes. Says nothing about the workspace beyond "not available", so a stranger learns nothing about it. */
    public static void require(String org) {
        if (isSuspended(org)) throw new OpsException(HttpStatus.LOCKED, "UNAVAILABLE", "This page is not available right now.");
    }
}
