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
 * This does not hide the request from the network, the server's access logs or the platform's general per-account request counter (which records that an account was active in a minute, with no path and no content), and the screen says so. Files can't be attached, because storing a file records who uploaded it.
 * HR administrators see every report (an administrator who filed one can't be told apart, so they may see their own).
 */
@Service
public class HrAnonymousReports {
    private static final Set<String> STATUSES = Set.of("OPEN", "INVESTIGATING", "RESOLVED", "CLOSED");
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int FILINGS_PER_HOUR = 5, LOOKUPS_PER_QUARTER_HOUR = 10;
    private final MongoTemplate mongo;
    private final HrContext context;
    @org.springframework.beans.factory.annotation.Autowired(required = false) private com.prowosma.backend.service.EmailService email;
    /** Attempt times by a one-way key of the account. Held in memory only and never written anywhere. */
    private final Map<String, Deque<Long>> attempts = new ConcurrentHashMap<>();

    public HrAnonymousReports(MongoTemplate mongo, HrContext context) { this.mongo = mongo; this.context = context; }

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
        tellHr(c.org(), "A new anonymous report");
        String shown = code.substring(0, 4) + "-" + code.substring(4, 8) + "-" + code.substring(8, 12) + "-" + code.substring(12);
        return Map.of("code", shown, "notice", "Keep this code. It is shown only now and can't be recovered. Nothing stored with the report says who sent it, but the platform's general request counter and the server's access logs can show that your account was active at some moment, and they don't record what you sent.");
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
        HrAnonymousReport done = push(r.getId(), c.org(), "REPORTER", t);
        tellHr(c.org(), "A reply on an anonymous report");
        return reporterView(done);
    }

    private HrAnonymousReport push(String id, String org, String from, String t) {
        HrAnonymousReport.Message m = new HrAnonymousReport.Message(); m.setFrom(from); m.setText(t); m.setOn(today());
        HrAnonymousReport done = mongo.findAndModify(Query.query(org(org).and("_id").is(id).and("status").ne("CLOSED")), new Update().push("thread", m).set("updatedOn", today()), FindAndModifyOptions.options().returnNew(true), HrAnonymousReport.class);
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
        return hrView(push(id, c.org(), "HR", t));
    }

    public Map<String, Object> setStatus(HrContext.Ctx c, String id, Map<String, Object> b) {
        HrAnonymousReport r = hrLoad(c, id);
        String st = text(b, "status");
        if (!STATUSES.contains(st)) throw HrException.invalid("INVALID_STATUS", "The status is one of " + new TreeSet<>(STATUSES) + ".");
        String res = text(b, "resolution");
        if (("RESOLVED".equals(st) || "CLOSED".equals(st)) && res.isEmpty() && r.getResolution() == null) throw HrException.invalid("RESOLUTION_REQUIRED", "Say how it was resolved.");
        if (res.length() > 2000) throw HrException.invalid("INVALID_RESOLUTION", "The resolution can be at most 2,000 characters.");
        Update u = new Update().set("status", st).set("updatedOn", today());
        if (!res.isEmpty()) u.set("resolution", res);
        HrAnonymousReport done = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").ne("CLOSED")), u, FindAndModifyOptions.options().returnNew(true), HrAnonymousReport.class);
        if (done == null) throw HrException.conflict("CLOSED", "This report is closed.");
        return hrView(done);
    }

    /** Never says who sent it, and carries none of the text. */
    private void tellHr(String org, String subject) {
        if (email == null) return;
        try {
            for (String x : context.hrContacts(org)) {
                try { email.sendHtmlEmailForWorkspace(org, x, "", subject, "<p>There is an anonymous report waiting. Open the Cases page to read it.</p>"); } catch (RuntimeException ignored) { }
            }
        } catch (RuntimeException ignored) { }
    }
}
