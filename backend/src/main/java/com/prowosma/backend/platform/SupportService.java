package com.prowosma.backend.platform;

import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.model.Workspace;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.repository.WorkspaceRepository;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Support between a customer workspace and the platform team. A customer sees only their own workspace's tickets and never the staff's internal notes.
 * Platform owners see every ticket. No e-mail is sent and nobody can act inside a customer's workspace from here.
 */
@Service
public class SupportService {
    static final String C = "platform_support";
    static final Set<String> PRIORITIES = Set.of("LOW", "NORMAL", "HIGH", "URGENT");
    static final Set<String> STATUSES = Set.of("OPEN", "IN_PROGRESS", "WAITING_ON_CUSTOMER", "CLOSED");
    private final MongoTemplate mongo; private final WorkspaceContext ctx; private final WorkspaceRepository workspaces; private final PlatformService platform;
    public SupportService(MongoTemplate mongo, WorkspaceContext ctx, WorkspaceRepository workspaces, PlatformService platform) { this.mongo = mongo; this.ctx = ctx; this.workspaces = workspaces; this.platform = platform; }

    private static String s(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
    private String org() { String o = ctx.getWorkspaceId(); if (o == null || o.isBlank()) throw OpsException.forbidden("No workspace is selected."); return o; }
    private boolean isWorkspaceOwner(String email, String org) { return workspaces.findById(org).map(Workspace::getOwnerEmail).map(e -> e.equalsIgnoreCase(email)).orElse(false); }

    private Map<String, Object> view(Document d, boolean staff) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String k : List.of("subject", "category", "priority", "status", "createdBy", "workspaceId", "number")) m.put(k, d.get(k));
        m.put("id", d.getString("_id")); m.put("createdAt", d.get("createdAt")); m.put("updatedAt", d.get("updatedAt"));
        if (staff) { m.put("assignee", d.get("assignee")); Workspace w = workspaces.findById(d.getString("workspaceId")).orElse(null); m.put("workspaceName", w == null ? null : w.getName()); }
        List<Map<String, Object>> msgs = new ArrayList<>();
        if (d.get("messages") instanceof List<?> l) for (Object o : l) if (o instanceof Document x && (staff || !Boolean.TRUE.equals(x.getBoolean("internal")))) {
            Map<String, Object> r = new LinkedHashMap<>(); r.put("by", x.get("by")); r.put("role", x.get("role")); r.put("text", x.get("text")); r.put("at", x.get("at")); if (staff) r.put("internal", Boolean.TRUE.equals(x.getBoolean("internal"))); msgs.add(r);
        }
        m.put("messages", msgs); return m;
    }
    private Document load(String id, String orgOrNull) {
        Criteria c = Criteria.where("_id").is(id); if (orgOrNull != null) c = c.and("workspaceId").is(orgOrNull);
        Document d = mongo.findOne(Query.query(c), Document.class, C); if (d == null) throw OpsException.notFound("ticket"); return d;
    }
    private static Document msg(String by, String role, String text, boolean internal) { return new Document("by", by).append("role", role).append("text", text).append("internal", internal).append("at", new Date()); }

    // ── customer side ──────────────────────────────────────────────
    public Map<String, Object> raise(String email, Map<String, Object> b) {
        String org = org(); String subject = s(b.get("subject")), text = s(b.get("message")), cat = s(b.get("category")).isEmpty() ? "GENERAL" : s(b.get("category")).toUpperCase(Locale.ROOT);
        if (subject.length() < 5 || subject.length() > 150) throw OpsException.invalid("INVALID_SUBJECT", "Subject: 5 to 150 characters.");
        if (text.length() < 5 || text.length() > 5000) throw OpsException.invalid("INVALID_MESSAGE", "Message: 5 to 5000 characters.");
        if (!Set.of("GENERAL", "BILLING", "TECHNICAL", "ACCOUNT", "OTHER").contains(cat)) throw OpsException.invalid("INVALID_CATEGORY", "Category: general, billing, technical, account or other.");
        if (mongo.count(Query.query(Criteria.where("workspaceId").is(org).and("status").ne("CLOSED")), C) >= 20) throw OpsException.conflict("TOO_MANY_OPEN", "This workspace already has 20 open tickets. Close some before raising more.");
        long n = mongo.count(new Query(), C) + 1;
        Document d = new Document("_id", UUID.randomUUID().toString()).append("number", "SUP-" + String.format("%05d", n)).append("workspaceId", org).append("subject", subject).append("category", cat).append("priority", "NORMAL").append("status", "OPEN")
                .append("createdBy", email).append("assignee", null).append("messages", new ArrayList<>(List.of(msg(email, "CUSTOMER", text, false)))).append("createdAt", new Date()).append("updatedAt", new Date());
        mongo.insert(d, C); return view(d, false);
    }
    public List<Map<String, Object>> mine(String email) {
        String org = org(); Criteria c = Criteria.where("workspaceId").is(org); if (!isWorkspaceOwner(email, org)) c = c.and("createdBy").is(email);
        List<Map<String, Object>> out = new ArrayList<>(); for (Document d : mongo.find(Query.query(c).with(Sort.by(Sort.Direction.DESC, "updatedAt")).limit(200), Document.class, C)) out.add(view(d, false)); return out;
    }
    private Document mineOne(String email, String id) {
        String org = org(); Document d = load(id, org); if (!isWorkspaceOwner(email, org) && !email.equalsIgnoreCase(d.getString("createdBy"))) throw OpsException.notFound("ticket"); return d;
    }
    public Map<String, Object> mineGet(String email, String id) { return view(mineOne(email, id), false); }
    public Map<String, Object> customerReply(String email, String id, String text) {
        Document d = mineOne(email, id); text = s(text); if (text.length() < 2 || text.length() > 5000) throw OpsException.invalid("INVALID_MESSAGE", "Message: 2 to 5000 characters.");
        if ("CLOSED".equals(d.getString("status"))) throw OpsException.conflict("CLOSED", "This ticket is closed. Raise a new one.");
        if (((List<?>) d.get("messages")).size() >= 200) throw OpsException.conflict("TOO_LONG", "This ticket has too many messages. Raise a new one.");
        Update u = new Update().push("messages", msg(email, "CUSTOMER", text, false)).set("updatedAt", new Date()); if ("WAITING_ON_CUSTOMER".equals(d.getString("status"))) u.set("status", "OPEN");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), u, C); return view(load(id, null), false);
    }
    public Map<String, Object> customerClose(String email, String id) {
        mineOne(email, id); mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "CLOSED").set("updatedAt", new Date()), C); return view(load(id, null), false);
    }

    // ── platform side ──────────────────────────────────────────────
    public List<Map<String, Object>> all(String email, String status) {
        platform.requireOwner(email); Criteria c = new Criteria(); if (!status.isEmpty()) { if (!STATUSES.contains(status)) throw OpsException.invalid("INVALID_STATUS", "Unknown status."); c = Criteria.where("status").is(status); }
        List<Map<String, Object>> out = new ArrayList<>(); for (Document d : mongo.find(Query.query(c).with(Sort.by(Sort.Direction.DESC, "updatedAt")).limit(300), Document.class, C)) out.add(view(d, true)); return out;
    }
    public Map<String, Object> get(String email, String id) { platform.requireOwner(email); return view(load(id, null), true); }
    public Map<String, Object> staffReply(String email, String id, String text, boolean internal) {
        platform.requireOwner(email); Document d = load(id, null); text = s(text); if (text.length() < 2 || text.length() > 5000) throw OpsException.invalid("INVALID_MESSAGE", "Message: 2 to 5000 characters.");
        Update u = new Update().push("messages", msg(email, "STAFF", text, internal)).set("updatedAt", new Date());
        if (!internal && "OPEN".equals(d.getString("status"))) u.set("status", "WAITING_ON_CUSTOMER");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), u, C); platform.record(email, internal ? "SUPPORT_NOTE" : "SUPPORT_REPLY", d.getString("workspaceId"), d.getString("number")); return view(load(id, null), true);
    }
    public Map<String, Object> assign(String email, String id, String assignee) {
        platform.requireOwner(email); load(id, null); String a = s(assignee).toLowerCase(Locale.ROOT);
        if (!a.isEmpty() && !platform.isOwner(a)) throw OpsException.invalid("NOT_A_PLATFORM_OWNER", "Assign tickets to a platform owner.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("assignee", a.isEmpty() ? null : a).set("updatedAt", new Date()), C); platform.record(email, "SUPPORT_ASSIGNED", id, a); return view(load(id, null), true);
    }
    public Map<String, Object> setPriority(String email, String id, String priority) {
        platform.requireOwner(email); load(id, null); String p = s(priority).toUpperCase(Locale.ROOT); if (!PRIORITIES.contains(p)) throw OpsException.invalid("INVALID_PRIORITY", "Low, normal, high or urgent.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("priority", p).set("updatedAt", new Date()), C); platform.record(email, "SUPPORT_PRIORITY", id, p); return view(load(id, null), true);
    }
    public Map<String, Object> setStatus(String email, String id, String status) {
        platform.requireOwner(email); load(id, null); String st = s(status).toUpperCase(Locale.ROOT); if (!STATUSES.contains(st)) throw OpsException.invalid("INVALID_STATUS", "Unknown status.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", st).set("updatedAt", new Date()), C); platform.record(email, "SUPPORT_STATUS", id, st); return view(load(id, null), true);
    }
}
