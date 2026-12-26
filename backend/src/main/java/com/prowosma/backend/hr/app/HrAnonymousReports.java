package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrAnonymousReport;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Anonymous reports (HR-021). A signed-in workspace member can file a concern without their name attached. The application stores nothing that says who filed it:
 * not the account, not the employee record, not the time of day. The reporter gets a follow-up code once and uses it to read replies and answer; only its hash is kept.
 * This does not hide the request from the network or from server, proxy and access logs, which may show that the account used this page and when, and the screen says so. The platform's general per-account request counter records only that an account was active in a minute.
 * HR is not emailed when a report or reply arrives: an email would give the minute it was sent. The Cases page shows how many reports are open. Files can't be attached, because storing a file records who uploaded it.
 * HR administrators see every report (an administrator who filed one can't be told apart, so they may see their own).
 */
@Service
public class HrAnonymousReports {
    private static final Set<String> STATUSES = Set.of("OPEN", "INVESTIGATING", "RESOLVED", "CLOSED");
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int FILINGS_PER_HOUR = 5, LOOKUPS_PER_QUARTER_HOUR = 10;
    private final MongoTemplate mongo;
    /** Attempt times by a one-way key of the account. Held in memory only and never written anywhere. */
    private final Map<String, Deque<Long>> attempts = new ConcurrentHashMap<>();

    public HrAnonymousReports(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String today() { return LocalDate.now(ZoneOffset.UTC).toString(); }

    static String hash(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static String normalise(String code) { return code == null ? "" : code.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", ""); }

    private void limit(String kind, HrContext.Ctx c, int max, long windowMs) {
        String key = hash(kind + "|" + c.org() + "|" + c.email());
        long now = System.currentTimeMillis();
        Deque<Long> q = attempts.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && now - q.peekFirst() > windowMs) q.pollFirst();
            if (q.size() >= max) throw HrException.conflict("TOO_MANY_TRIES", "Too many tries. Wait a little and try again.");
            q.addLast(now);
        }
        if (attempts.size() > 5000) attempts.entrySet().removeIf(e -> e.getValue().isEmpty() || now - e.getValue().peekLast() > 3_600_000);
    }

    private static String text(Map<String, Object> b, String k) { return b.get(k) == null ? "" : String.valueOf(b.get(k)).trim(); }

    private Map<String, Object> reporterView(HrAnonymousReport r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("category", r.getCategory()); m.put("subject", r.getSubject()); m.put("status", r.getStatus()); m.put("resolution", r.getResolution()); m.put("filedOn", r.getFiledOn()); m.put("thread", thread(r));
        return m;
    }
    private static List<Map<String, Object>> thread(HrAnonymousReport r) {
        List<Map<String, Object>> t = new ArrayList<>();
        for (HrAnonymousReport.Message x : r.getThread()) t.add(Map.of("from", x.getFrom(), "text", x.getText(), "on", x.getOn()));
        return t;
    }
    private Map<String, Object> hrView(HrAnonymousReport r) {
        Map<String, Object> m = reporterView(r);
        m.put("id", r.getId()); m.put("description", r.getDescription()); m.put("updatedOn", r.getUpdatedOn());
        List<Map<String, Object>> acts = new ArrayList<>();
        for (HrAnonymousReport.Action a : r.getActions()) acts.add(Map.of("by", a.getBy(), "what", a.getWhat(), "at", a.getAt().toString()));
        m.put("actions", acts);
        return m;
    }

    /** Files a report and returns the follow-up code, shown once. */
    public Map<String, Object> file(HrContext.Ctx c, Map<String, Object> b) {
        String cat = text(b, "category"), sub = text(b, "subject"), desc = text(b, "description");
        if (cat.isEmpty() || cat.length() > 60) throw HrException.invalid("INVALID_CATEGORY", "Enter a category of at most 60 characters.");
        if (sub.isEmpty() || sub.length() > 120) throw HrException.invalid("INVALID_SUBJECT", "Enter a subject of at most 120 characters.");
        if (desc.isEmpty() || desc.length() > 5000) throw HrException.invalid("INVALID_DESCRIPTION", "Describe it, in up to 5,000 characters.");
        limit("file", c, FILINGS_PER_HOUR, 3_600_000);
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 16; i++) code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        HrAnonymousReport r = new HrAnonymousReport();
        r.setId(UUID.randomUUID().toString()); r.setOrganizationId(c.org()); r.setCodeHash(hash(code.toString())); r.setCategory(cat); r.setSubject(sub); r.setDescription(desc); r.setFiledOn(today()); r.setUpdatedOn(today());
        mongo.insert(r);
        String shown = code.substring(0, 4) + "-" + code.substring(4, 8) + "-" + code.substring(8, 12) + "-" + code.substring(12);
        return Map.of("code", shown, "notice", "Keep this code. It is shown only now and can't be recovered. Nothing stored with the report says who sent it, but server, proxy and access logs may show that your account used the anonymous reporting page, and when. Don't rely on this to hide that you reported.");
    }

    private HrAnonymousReport byCode(HrContext.Ctx c, String code) {
        limit("lookup", c, LOOKUPS_PER_QUARTER_HOUR, 900_000);
        String n = normalise(code);
        HrAnonymousReport r = n.length() == 16 ? mongo.findOne(Query.query(org(c.org()).and("codeHash").is(hash(n))), HrAnonymousReport.class) : null;
        if (r == null) throw HrException.notFound("report");
        return r;
    }

    public Map<String, Object> lookup(HrContext.Ctx c, String code) { return reporterView(byCode(c, code)); }

    public Map<String, Object> reporterReply(HrContext.Ctx c, String code, String text) {
        HrAnonymousReport r = byCode(c, code);
        String t = text == null ? "" : text.trim();
        if (t.isEmpty() || t.length() > 2000) throw HrException.invalid("INVALID_MESSAGE", "Write the message, up to 2,000 characters.");
        HrAnonymousReport done = push(r.getId(), c.org(), "REPORTER", t, null);
        return reporterView(done);
    }

    private static HrAnonymousReport.Action act(String by, String what) {
        HrAnonymousReport.Action a = new HrAnonymousReport.Action(); a.setBy(by); a.setWhat(what); a.setAt(Instant.now()); return a;
    }

    private HrAnonymousReport push(String id, String org, String from, String t, HrAnonymousReport.Action action) {
        HrAnonymousReport.Message m = new HrAnonymousReport.Message(); m.setFrom(from); m.setText(t); m.setOn(today());
        Update u = new Update().push("thread", m).set("updatedOn", today());
        if (action != null) u.push("actions", action);   // HR only: who answered. The reporter's own replies leave no actor.
        HrAnonymousReport done = mongo.findAndModify(Query.query(org(org).and("_id").is(id).and("status").ne("CLOSED")), u, FindAndModifyOptions.options().returnNew(true), HrAnonymousReport.class);
        if (done == null) throw HrException.conflict("CLOSED", "This report is closed.");
        return done;
    }

    public List<Map<String, Object>> list(HrContext.Ctx c, String status) {
        c.requireAdmin();
        Query q = Query.query(org(c.org()));
        if (status != null && !status.isBlank()) q.addCriteria(Criteria.where("status").is(status));
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrAnonymousReport r : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "filedOn")).limit(300), HrAnonymousReport.class)) out.add(hrView(r));
        return out;
    }

    private HrAnonymousReport hrLoad(HrContext.Ctx c, String id) {
        c.requireAdmin();
        HrAnonymousReport r = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrAnonymousReport.class);
        if (r == null) throw HrException.notFound("report");
        return r;
    }

    /** HR writes to the reporter, who sees it when they look the report up with their code. */
    public Map<String, Object> hrReply(HrContext.Ctx c, String id, String text) {
        hrLoad(c, id);
        String t = text == null ? "" : text.trim();
        if (t.isEmpty() || t.length() > 2000) throw HrException.invalid("INVALID_MESSAGE", "Write the message, up to 2,000 characters.");
        return hrView(push(id, c.org(), "HR", t, act(c.email(), "Replied to the reporter")));
    }

    public Map<String, Object> setStatus(HrContext.Ctx c, String id, Map<String, Object> b) {
        HrAnonymousReport r = hrLoad(c, id);
        String st = text(b, "status");
        if (!STATUSES.contains(st)) throw HrException.invalid("INVALID_STATUS", "The status is one of " + new TreeSet<>(STATUSES) + ".");
        String res = text(b, "resolution");
        if (("RESOLVED".equals(st) || "CLOSED".equals(st)) && res.isEmpty() && r.getResolution() == null) throw HrException.invalid("RESOLUTION_REQUIRED", "Say how it was resolved.");
        if (res.length() > 2000) throw HrException.invalid("INVALID_RESOLUTION", "The resolution can be at most 2,000 characters.");
        Update u = new Update().set("status", st).set("updatedOn", today()).push("actions", act(c.email(), "Set the status to " + st));
        if (!res.isEmpty()) u.set("resolution", res);
        HrAnonymousReport done = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").ne("CLOSED")), u, FindAndModifyOptions.options().returnNew(true), HrAnonymousReport.class);
        if (done == null) throw HrException.conflict("CLOSED", "This report is closed.");
        return hrView(done);
    }
}
