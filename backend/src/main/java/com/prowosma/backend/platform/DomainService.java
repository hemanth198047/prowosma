package com.prowosma.backend.platform;

import com.prowosma.backend.config.TenantGate;
import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.model.Workspace;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.repository.WorkspaceRepository;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Custom domains for a workspace's PUBLIC pages (a public form or booking page). A domain is claimed by adding a DNS TXT record that holds a secret token.
 * The domain name is the record id, so it can belong to one workspace only. A verified domain is never used to decide which workspace a signed-in request belongs to.
 * Not built: certificates and the reverse proxy that would serve the domain; until those exist the status says "verified, certificate pending", never "live".
 */
@Service
public class DomainService {
    static final String C = "custom_domains";
    static final Pattern HOST = Pattern.compile("^(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");
    static final Pattern IPV4 = Pattern.compile("^[0-9.]+$");
    private static final SecureRandom RNG = new SecureRandom();
    private final MongoTemplate mongo; private final WorkspaceContext ctx; private final WorkspaceRepository workspaces; private final DnsTxtResolver dns; private final PlatformService platform;
    @Value("${app.domains.reserved-suffixes:prowosma.com,localhost}") private String reserved;
    @Value("${app.domains.claim-hours:48}") private int claimHours;
    public DomainService(MongoTemplate mongo, WorkspaceContext ctx, WorkspaceRepository workspaces, DnsTxtResolver dns, PlatformService platform) { this.mongo = mongo; this.ctx = ctx; this.workspaces = workspaces; this.dns = dns; this.platform = platform; }

    private String org() { String o = ctx.getWorkspaceId(); if (o == null || o.isBlank()) throw OpsException.forbidden("No workspace is selected."); return o; }
    private void ownerOnly(String email, String org) {
        if (!workspaces.findById(org).map(Workspace::getOwnerEmail).map(e -> e.equalsIgnoreCase(email)).orElse(false)) throw OpsException.forbidden("Only the workspace owner manages domains.");
    }
    static String recordName(String domain) { return "_prowosma-challenge." + domain; }

    private Map<String, Object> view(Document d) {
        Map<String, Object> m = new LinkedHashMap<>(); String st = d.getString("status");
        m.put("domain", d.getString("_id")); m.put("status", st); m.put("landing", d.get("landing"));
        m.put("createdAt", d.get("createdAt")); m.put("verifiedAt", d.get("verifiedAt")); m.put("lastCheckedAt", d.get("lastCheckedAt"));
        if (!"VERIFIED".equals(st)) { m.put("dnsRecordName", recordName(d.getString("_id"))); m.put("dnsRecordType", "TXT"); m.put("dnsRecordValue", "prowosma-verify=" + d.getString("token")); }
        m.put("certificate", "VERIFIED".equals(st) ? "PENDING" : "NOT_STARTED");
        m.put("note", "VERIFIED".equals(st) ? "Verified. Serving pages on this domain also needs a certificate and a proxy, which this deployment does not manage yet, so it is not live." : "Add the TXT record, then check again. Until then this domain does nothing.");
        return m;
    }

    public Map<String, Object> claim(String email, String raw) {
        String org = org(); ownerOnly(email, org); String domain = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (domain.endsWith(".")) domain = domain.substring(0, domain.length() - 1);
        if (!HOST.matcher(domain).matches() || IPV4.matcher(domain).matches()) throw OpsException.invalid("INVALID_DOMAIN", "Enter a domain name such as help.example.com.");
        for (String suf : reserved.split(",")) { String x = suf.trim().toLowerCase(Locale.ROOT); if (!x.isEmpty() && (domain.equals(x) || domain.endsWith("." + x))) throw OpsException.invalid("RESERVED_DOMAIN", "That domain belongs to the platform."); }
        if (mongo.count(Query.query(Criteria.where("workspaceId").is(org)), C) >= 5) throw OpsException.conflict("TOO_MANY", "A workspace can hold at most 5 domains.");
        Document existing = mongo.findOne(Query.query(Criteria.where("_id").is(domain)), Document.class, C);
        if (existing != null) {
            if (org.equals(existing.getString("workspaceId"))) return view(existing);
            boolean stale = !"VERIFIED".equals(existing.getString("status")) && existing.getDate("createdAt") != null && existing.getDate("createdAt").before(new Date(System.currentTimeMillis() - claimHours * 3_600_000L));
            if (!stale) throw OpsException.conflict("DOMAIN_TAKEN", "That domain is already claimed by another workspace.");
            mongo.remove(Query.query(Criteria.where("_id").is(domain)), C);
        }
        byte[] b = new byte[24]; RNG.nextBytes(b); String token = HexFormat.of().formatHex(b);
        Document d = new Document("_id", domain).append("workspaceId", org).append("token", token).append("status", "PENDING").append("createdBy", email).append("createdAt", new Date()).append("landing", null);
        try { mongo.insert(d, C); } catch (org.springframework.dao.DuplicateKeyException e) { throw OpsException.conflict("DOMAIN_TAKEN", "That domain is already claimed by another workspace."); }
        platform.record(email, "DOMAIN_CLAIMED", org, domain); return view(d);
    }
    public List<Map<String, Object>> list(String email) { String org = org(); ownerOnly(email, org); List<Map<String, Object>> o = new ArrayList<>(); for (Document d : mongo.find(Query.query(Criteria.where("workspaceId").is(org)), Document.class, C)) o.add(view(d)); return o; }
    private Document mine(String org, String domain) { Document d = mongo.findOne(Query.query(Criteria.where("_id").is(domain.toLowerCase(Locale.ROOT)).and("workspaceId").is(org)), Document.class, C); if (d == null) throw OpsException.notFound("domain"); return d; }

    /** Checks the TXT record now. A verified domain whose record has gone is put back to pending, so a lapsed domain stops resolving. */
    public Map<String, Object> verify(String email, String domain) {
        String org = org(); ownerOnly(email, org); Document d = mine(org, domain);
        boolean ok = dns.txt(recordName(d.getString("_id"))).stream().anyMatch(v -> v.equals("prowosma-verify=" + d.getString("token")));
        Update u = new Update().set("lastCheckedAt", new Date());
        if (ok) { if (!"VERIFIED".equals(d.getString("status"))) u.set("status", "VERIFIED").set("verifiedAt", new Date()); } else u.set("status", "PENDING").unset("verifiedAt");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(d.getString("_id"))), u, C); platform.record(email, ok ? "DOMAIN_VERIFIED" : "DOMAIN_CHECK_FAILED", org, d.getString("_id"));
        return view(mine(org, domain));
    }
    public Map<String, Object> setLanding(String email, String domain, String kind, String key) {
        String org = org(); ownerOnly(email, org); mine(org, domain); String k = key == null ? "" : key.trim();
        if (kind == null || kind.isBlank()) { mongo.updateFirst(Query.query(Criteria.where("_id").is(domain.toLowerCase(Locale.ROOT))), new Update().unset("landing"), C); return view(mine(org, domain)); }
        boolean found = switch (kind) {
            case "form" -> mongo.exists(Query.query(Criteria.where("key").is(k).and("organizationId").is(org).and("visibility").is("PUBLIC").and("status").is("PUBLISHED")), "frm_forms");
            case "booking" -> mongo.exists(Query.query(Criteria.where("publicId").is(k).and("organizationId").is(org).and("active").is(true)), "sch_types");
            default -> throw OpsException.invalid("INVALID_LANDING", "Choose a public form or a booking page.");
        };
        if (!found) throw OpsException.invalid("LANDING_NOT_FOUND", "That public page doesn't exist in this workspace.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(domain.toLowerCase(Locale.ROOT))), new Update().set("landing", new Document("kind", kind).append("key", k)), C); return view(mine(org, domain));
    }
    public void remove(String email, String domain) { String org = org(); ownerOnly(email, org); Document d = mine(org, domain); mongo.remove(Query.query(Criteria.where("_id").is(d.getString("_id"))), C); platform.record(email, "DOMAIN_REMOVED", org, d.getString("_id")); }

    /** Public: what a visitor arriving on a verified domain should be shown. Tells nothing about the workspace beyond the one page it chose. */
    public Map<String, Object> lookup(String host) {
        String h = host == null ? "" : host.trim().toLowerCase(Locale.ROOT);
        Document d = h.length() > 253 ? null : mongo.findOne(Query.query(Criteria.where("_id").is(h).and("status").is("VERIFIED")), Document.class, C);
        if (d == null || !(d.get("landing") instanceof Document l)) throw OpsException.notFound("page");
        TenantGate.require(d.getString("workspaceId"));
        return Map.of("kind", l.getString("kind"), "key", l.getString("key"));
    }
}
