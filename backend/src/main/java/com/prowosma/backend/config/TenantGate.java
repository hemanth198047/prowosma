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

    /** Forget what was cached for one workspace: used right after the platform owner changes its status. */
    public void forget(String org) { if (org != null) cache.remove(org); }

    public static void forgetStatic(String org) { TenantGate g = instance; if (g != null) g.forget(org); }
    public static boolean available() { return instance != null; }
    public static boolean isSuspended(String org) { TenantGate g = instance; return g != null && g.suspended(org); }

    /** For public routes. Says nothing about the workspace beyond "not available", so a stranger learns nothing about it. */
    public static void require(String org) {
        if (isSuspended(org)) throw new OpsException(HttpStatus.LOCKED, "UNAVAILABLE", "This page is not available right now.");
    }
}
