package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.*;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Reward points (HR-020). Points come from peer recognition (an amount HR sets, with a monthly cap per person so recognition can't be farmed) or from an HR grant.
 * A person spends them on catalogue items; HR then fulfils the request or rejects it, which gives the points back. The balance is a running total moved with conditional updates
 * (a spend only succeeds while enough points remain), and every movement is also written to an append-only ledger. Points have no cash value and payroll never reads them.
 */
@Service
public class HrRewards {
    static final long MAX_COST = 1_000_000, MAX_GRANT = 10_000;
    private final MongoTemplate mongo;

    public HrRewards(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String name(HrEmployee e) { return (e.getFirstName() + " " + e.getLastName()).trim(); }
    private static String balanceId(String org, String emp) { return org + ":" + emp; }

    private static long whole(Object o, String field, long min, long max) {
        try { long n = Long.parseLong(String.valueOf(o).trim()); if (n < min || n > max) throw new NumberFormatException(); return n; }
        catch (RuntimeException e) { throw HrException.invalid("INVALID_" + field.toUpperCase(Locale.ROOT), field + " must be a whole number from " + min + " to " + max + "."); }
    }

    // ------------------------------------------------------------------ settings

    private Document settings(String org) {
        Document d = mongo.findById(org, Document.class, "hr_reward_settings");
        return d == null ? new Document("pointsPerRecognition", 0L).append("monthlyRecognitionCap", 200L) : d;
    }

    public Map<String, Object> getSettings(HrContext.Ctx c) {
        c.requireAdmin();
        Document d = settings(c.org());
        return Map.of("pointsPerRecognition", ((Number) d.get("pointsPerRecognition")).longValue(), "monthlyRecognitionCap", ((Number) d.get("monthlyRecognitionCap")).longValue());
    }

    public Map<String, Object> saveSettings(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        Document d = settings(c.org());
        long per = b.containsKey("pointsPerRecognition") ? whole(b.get("pointsPerRecognition"), "pointsPerRecognition", 0, 1000) : ((Number) d.get("pointsPerRecognition")).longValue();
        long cap = b.containsKey("monthlyRecognitionCap") ? whole(b.get("monthlyRecognitionCap"), "monthlyRecognitionCap", 0, 100_000) : ((Number) d.get("monthlyRecognitionCap")).longValue();
        mongo.save(new Document("_id", c.org()).append("organizationId", c.org()).append("pointsPerRecognition", per).append("monthlyRecognitionCap", cap), "hr_reward_settings");
        return getSettings(c);
    }

    // ------------------------------------------------------------------ points

    private void move(String org, String emp, String kind, long points, String reason, String reference, String by) {
        HrRewardEntry e = new HrRewardEntry();
        e.setOrganizationId(org); e.setEmployeeId(emp); e.setKind(kind); e.setPoints(points); e.setReason(reason); e.setReference(reference); e.setBy(by); e.setAt(Instant.now());
        mongo.insert(e);
    }

    private void credit(String org, String emp, long points) {
        mongo.upsert(Query.query(Criteria.where("_id").is(balanceId(org, emp))), new Update().inc("points", points).setOnInsert("organizationId", org).setOnInsert("employeeId", emp), "hr_reward_balances");
    }

    /** True when the balance covered the spend and has been reduced. */
    private boolean debit(String org, String emp, long points) {
        Document hit = mongo.findAndModify(Query.query(Criteria.where("_id").is(balanceId(org, emp)).and("points").gte(points)), new Update().inc("points", -points), FindAndModifyOptions.options().returnNew(false), Document.class, "hr_reward_balances");
        return hit != null;
    }

    public long balance(String org, String emp) {
        Document d = mongo.findById(balanceId(org, emp), Document.class, "hr_reward_balances");
        return d == null ? 0 : ((Number) d.get("points")).longValue();
    }

    /** Called when someone is recognised. Gives the receiver the configured points, never beyond the monthly cap. Returns the points awarded. */
    public long awardForRecognition(String org, String toEmployeeId, String recognitionId) {
        Document s = settings(org);
        long per = ((Number) s.get("pointsPerRecognition")).longValue(), cap = ((Number) s.get("monthlyRecognitionCap")).longValue();
        if (per <= 0 || cap <= 0) return 0;
        Instant monthStart = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        long earned = mongo.find(Query.query(org(org).and("employeeId").is(toEmployeeId).and("kind").is("RECOGNITION").and("at").gte(monthStart)), HrRewardEntry.class).stream().mapToLong(HrRewardEntry::getPoints).sum();
        long give = Math.min(per, cap - earned);
        if (give <= 0) return 0;
        credit(org, toEmployeeId, give);
        move(org, toEmployeeId, "RECOGNITION", give, "Recognised by a colleague", recognitionId, null);
        return give;
    }

    public Map<String, Object> grant(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        String to = b.get("employeeId") == null ? "" : String.valueOf(b.get("employeeId"));
        if (to.equals(c.employeeId())) throw HrException.forbidden("You can't give points to yourself. Another HR administrator must.");
        HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(to)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This person has left.");
        long pts = whole(b.get("points"), "points", 1, MAX_GRANT);
        String reason = b.get("reason") == null ? "" : String.valueOf(b.get("reason")).trim();
        if (reason.isEmpty() || reason.length() > 300) throw HrException.invalid("REASON_REQUIRED", "Give a reason of up to 300 characters.");
        credit(c.org(), to, pts);
        move(c.org(), to, "GRANT", pts, reason, null, c.email());
        return Map.of("employeeId", to, "employee", name(e), "balance", balance(c.org(), to));
    }

    public Map<String, Object> mine(HrContext.Ctx c) {
        if (c.employeeId() == null) throw HrException.notFound("employee record");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("balance", balance(c.org(), c.employeeId()));
        List<Map<String, Object>> ledger = new ArrayList<>();
        for (HrRewardEntry e : mongo.find(Query.query(org(c.org()).and("employeeId").is(c.employeeId())).with(Sort.by(Sort.Direction.DESC, "at")).limit(50), HrRewardEntry.class))
            ledger.add(Map.of("kind", e.getKind(), "points", e.getPoints(), "reason", e.getReason() == null ? "" : e.getReason(), "at", e.getAt().toString()));
        m.put("ledger", ledger);
        return m;
    }

    // ------------------------------------------------------------------ catalogue

    private Map<String, Object> itemView(HrRewardItem i) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", i.getId()); m.put("name", i.getName()); m.put("description", i.getDescription()); m.put("pointsCost", i.getPointsCost()); m.put("stock", i.getStock()); m.put("active", i.isActive());
        return m;
    }

    public List<Map<String, Object>> items(HrContext.Ctx c) {
        Query q = Query.query(org(c.org()));
        if (!c.admin()) q.addCriteria(Criteria.where("active").is(true));
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrRewardItem i : mongo.find(q.with(Sort.by("pointsCost")), HrRewardItem.class)) out.add(itemView(i));
        return out;
    }

    public Map<String, Object> saveItem(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        HrRewardItem i = id == null ? new HrRewardItem() : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrRewardItem.class);
        if (i == null) throw HrException.notFound("reward");
        if (id == null) { i.setOrganizationId(c.org()); i.setCreatedAt(Instant.now()); }
        if (b.containsKey("name") || id == null) {
            String n = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim();
            if (n.isEmpty() || n.length() > 100) throw HrException.invalid("INVALID_NAME", "Give the reward a name (up to 100 characters).");
            i.setName(n);
        }
        if (b.containsKey("description")) { String d = b.get("description") == null ? "" : String.valueOf(b.get("description")).trim(); if (d.length() > 500) throw HrException.invalid("INVALID_DESCRIPTION", "Description is too long."); i.setDescription(d.isEmpty() ? null : d); }
        if (b.containsKey("pointsCost") || id == null) i.setPointsCost(whole(b.get("pointsCost"), "pointsCost", 1, MAX_COST));
        if (b.containsKey("stock")) i.setStock(b.get("stock") == null || String.valueOf(b.get("stock")).isBlank() ? null : whole(b.get("stock"), "stock", 0, 1_000_000));
        if (b.containsKey("active")) i.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
        return itemView(mongo.save(i));
    }

    // ------------------------------------------------------------------ redemption

    private Map<String, Object> redView(HrRewardRedemption r, HrEmployee e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId()); m.put("employeeId", r.getEmployeeId()); m.put("employee", e == null ? null : name(e)); m.put("item", r.getItemName()); m.put("pointsSpent", r.getPointsSpent());
        m.put("status", r.getStatus()); m.put("note", r.getNote()); m.put("createdAt", r.getCreatedAt().toString());
        return m;
    }

    public Map<String, Object> redeem(HrContext.Ctx c, String itemId) {
        if (c.employeeId() == null) throw HrException.notFound("employee record");
        HrRewardItem item = mongo.findOne(Query.query(org(c.org()).and("_id").is(itemId).and("active").is(true)), HrRewardItem.class);
        if (item == null) throw HrException.notFound("reward");
        boolean limited = item.getStock() != null;
        if (limited) {
            HrRewardItem got = mongo.findAndModify(Query.query(Criteria.where("_id").is(itemId).and("organizationId").is(c.org()).and("active").is(true).and("stock").gt(0)), new Update().inc("stock", -1), HrRewardItem.class);
            if (got == null) throw HrException.conflict("OUT_OF_STOCK", "That reward is out of stock.");
        }
        if (!debit(c.org(), c.employeeId(), item.getPointsCost())) {
            if (limited) mongo.updateFirst(Query.query(Criteria.where("_id").is(itemId)), new Update().inc("stock", 1), HrRewardItem.class);
            throw HrException.conflict("NOT_ENOUGH_POINTS", "You have " + balance(c.org(), c.employeeId()) + " points and this costs " + item.getPointsCost() + ".");
        }
        HrRewardRedemption r = new HrRewardRedemption();
        r.setOrganizationId(c.org()); r.setEmployeeId(c.employeeId()); r.setItemId(itemId); r.setItemName(item.getName()); r.setPointsSpent(item.getPointsCost()); r.setCreatedAt(Instant.now());
        mongo.save(r);
        move(c.org(), c.employeeId(), "REDEMPTION", -item.getPointsCost(), item.getName(), r.getId(), c.email());
        return redView(r, mongo.findOne(Query.query(org(c.org()).and("_id").is(c.employeeId())), HrEmployee.class));
    }

    public List<Map<String, Object>> redemptions(HrContext.Ctx c, String scope) {
        Criteria cr = org(c.org());
        if ("all".equals(scope)) c.requireAdmin();
        else { if (c.employeeId() == null) return List.of(); cr = cr.and("employeeId").is(c.employeeId()); }
        Map<String, HrEmployee> cache = new HashMap<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrRewardRedemption r : mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(300), HrRewardRedemption.class))
            out.add(redView(r, cache.computeIfAbsent(r.getEmployeeId(), k -> mongo.findOne(Query.query(org(c.org()).and("_id").is(k)), HrEmployee.class))));
        return out;
    }

    /** HR fulfils (hands the reward over) or rejects (points go back, stock too). Someone else decides your own request. */
    public Map<String, Object> decide(HrContext.Ctx c, String id, boolean fulfil, String note) {
        c.requireAdmin();
        HrRewardRedemption r = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrRewardRedemption.class);
        if (r == null) throw HrException.notFound("redemption");
        if (r.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't decide your own request. Another HR administrator must.");
        String n = note == null ? "" : note.trim();
        if (n.length() > 300) throw HrException.invalid("NOTE_TOO_LONG", "Keep the note under 300 characters.");
        if (!fulfil && n.isEmpty()) throw HrException.invalid("NOTE_REQUIRED", "Say why it is being rejected.");
        Update u = new Update().set("status", fulfil ? "FULFILLED" : "REJECTED").set("decidedBy", c.email()).set("decidedAt", Instant.now());
        if (!n.isEmpty()) u.set("note", n);
        long hit = mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org()).and("status").is("PENDING")), u, HrRewardRedemption.class).getModifiedCount();
        if (hit == 0) throw HrException.conflict("ALREADY_DECIDED", "That request has already been decided.");
        if (!fulfil) {
            credit(c.org(), r.getEmployeeId(), r.getPointsSpent());
            move(c.org(), r.getEmployeeId(), "REFUND", r.getPointsSpent(), r.getItemName() + ": " + n, id, c.email());
            mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getItemId()).and("organizationId").is(c.org()).and("stock").ne(null)), new Update().inc("stock", 1), HrRewardItem.class);
        }
        return redView(mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrRewardRedemption.class), mongo.findOne(Query.query(org(c.org()).and("_id").is(r.getEmployeeId())), HrEmployee.class));
    }
}
