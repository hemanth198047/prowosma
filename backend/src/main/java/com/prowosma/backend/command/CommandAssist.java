package com.prowosma.backend.command;

import com.prowosma.backend.aigov.PromptGuard;
import com.prowosma.backend.integration.LlmException;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.service.ActivityLogService;
import com.prowosma.backend.service.ConfiguredLlmClient;
import com.prowosma.backend.service.FieldEncryptionService;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * CMD-010: read-only natural-language questions, suggested follow-ups and self-repair diagnostics.
 * Nothing here changes business data. Questions are answered only from records the asking person may already see in the attention feed (and the decisions memory),
 * every answer cites those records, and a model that is off, over its limits or answers without citations is replaced by a plain list of the matching records.
 */
@Service
public class CommandAssist {
    public static final String FEATURE = "command_ask";
    private static final Set<String> STOP = Set.of("the", "and", "for", "are", "was", "what", "which", "who", "how", "many", "much", "any", "all", "with", "have", "has", "that", "this", "from", "about", "need", "needs", "our", "your", "show", "list", "tell", "give", "please", "there", "their", "them", "been", "when", "where", "does", "did", "can", "should", "waiting", "today");
    private final MongoTemplate mongo;
    private final CommandService command;
    private final ConfiguredLlmClient llm;
    private final ActivityLogService audit;
    private final FieldEncryptionService crypto;

    public CommandAssist(MongoTemplate mongo, CommandService command, ConfiguredLlmClient llm, ActivityLogService audit, FieldEncryptionService crypto) {
        this.mongo = mongo; this.command = command; this.llm = llm; this.audit = audit; this.crypto = crypto;
    }

    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }

    // ───────────── settings ─────────────

    private Document settingsDoc(String org) {
        Document d = mongo.findOne(Query.query(Criteria.where("_id").is(org)), Document.class, "cm_ask_settings");
        return d != null ? d : new Document("_id", org).append("enabled", false).append("perUserDaily", 20).append("workspaceDaily", 200);
    }

    public Map<String, Object> settings(OpsContext.Ctx c) {
        Document d = settingsDoc(c.org());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", Boolean.TRUE.equals(d.getBoolean("enabled"))); m.put("perUserDaily", d.getInteger("perUserDaily", 20)); m.put("workspaceDaily", d.getInteger("workspaceDaily", 200));
        m.put("manager", c.manager());
        m.put("note", "Questions use the AI, so they follow the workspace's AI governance: kill switch, budgets, free-first routing and paid-fallback approval. Paid providers are used only after an admin approves them there.");
        return m;
    }

    public Map<String, Object> saveSettings(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        Document d = settingsDoc(c.org());
        if (b.get("enabled") instanceof Boolean e) d.put("enabled", e);
        if (b.containsKey("perUserDaily")) d.put("perUserDaily", bounded(b.get("perUserDaily"), 1, 500, "The daily limit per person"));
        if (b.containsKey("workspaceDaily")) d.put("workspaceDaily", bounded(b.get("workspaceDaily"), 1, 5000, "The daily limit for the workspace"));
        d.put("organizationId", c.org());
        mongo.save(d, "cm_ask_settings");
        audit.log("COMMAND_CENTRE", c.org(), "Natural-language questions", "SETTINGS_CHANGED", null, "enabled=" + d.get("enabled") + "; perUserDaily=" + d.get("perUserDaily") + "; workspaceDaily=" + d.get("workspaceDaily"), c.email());
        return settings(c);
    }

    private static int bounded(Object v, int lo, int hi, String what) {
        try { int n = Integer.parseInt(str(v)); if (n < lo || n > hi) throw new NumberFormatException(); return n; }
        catch (NumberFormatException e) { throw OpsException.invalid("INVALID_LIMIT", what + " is a whole number from " + lo + " to " + hi + "."); }
    }

    // ───────────── questions ─────────────

    private static Set<String> keywords(String q) {
        Set<String> k = new LinkedHashSet<>();
        for (String w : q.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) if (w.length() >= 3 && !STOP.contains(w)) k.add(w.length() > 5 && w.endsWith("s") ? w.substring(0, w.length() - 1) : w);
        return k;
    }

    private static int score(Set<String> kw, String... texts) {
        String t = String.join(" ", texts).toLowerCase(Locale.ROOT); int n = 0;
        for (String w : kw) if (t.contains(w)) n++;
        return n;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> ask(OpsContext.Ctx c, Map<String, Object> body) {
        Document st = settingsDoc(c.org());
        if (!Boolean.TRUE.equals(st.getBoolean("enabled"))) throw OpsException.conflict("ASK_OFF", "Questions are switched off for this workspace. A manager can switch them on in the command centre.");
        String q = str(body.get("question"));
        if (q.length() < 3 || q.length() > 500) throw OpsException.invalid("INVALID_QUESTION", "Ask a question of 3 to 500 characters.");
        if (!PromptGuard.scan(q).isEmpty()) throw OpsException.invalid("LOOKS_LIKE_INSTRUCTION", "That reads like an instruction to the AI rather than a question about your records, so it was not sent.");
        Instant dayStart = LocalDate.now(ZoneOffset.UTC).atStartOfDay().toInstant(ZoneOffset.UTC);
        if (mongo.count(Query.query(Criteria.where("organizationId").is(c.org()).and("by").is(c.email()).and("at").gte(dayStart)), "cm_ask_log") >= st.getInteger("perUserDaily", 20))
            throw OpsException.conflict("DAILY_LIMIT", "You have used today's question allowance (" + st.getInteger("perUserDaily", 20) + "). It resets tomorrow, or a manager can raise it.");
        if (mongo.count(Query.query(Criteria.where("organizationId").is(c.org()).and("at").gte(dayStart)), "cm_ask_log") >= st.getInteger("workspaceDaily", 200))
            throw OpsException.conflict("DAILY_LIMIT", "The workspace has used today's question allowance. It resets tomorrow, or a manager can raise it.");

        // 1. what this person may see, as numbered records
        Set<String> kw = keywords(q);
        List<Map<String, Object>> ctx = new ArrayList<>();
        Map<String, Object> att = command.attention(c);
        for (Map<String, Object> i : (List<Map<String, Object>>) att.get("items"))
            ctx.add(new LinkedHashMap<>(Map.of("kind", "COUNT", "module", i.get("module"), "text", i.get("count") + " " + String.valueOf(i.get("text")).toLowerCase(Locale.ROOT), "link", i.get("link"), "_s", score(kw, String.valueOf(i.get("module")), String.valueOf(i.get("text"))))));
        for (Map<String, Object> e : command.evidence(c, 3))
            ctx.add(new LinkedHashMap<>(Map.of("kind", "RECORD", "module", e.get("module"), "text", e.get("rule") + ": " + e.get("record") + (e.get("status") != null ? " (" + e.get("status") + ")" : ""), "link", e.get("link"), "_s", score(kw, String.valueOf(e.get("module")), String.valueOf(e.get("rule")), String.valueOf(e.get("record"))))));
        if (!kw.isEmpty()) for (Map<String, Object> d : command.decisions(c, kw.iterator().next()).stream().filter(x -> "ACTIVE".equals(x.get("status"))).limit(5).toList())
            ctx.add(new LinkedHashMap<>(Map.of("kind", "DECISION", "module", "decisions", "text", "Decision: " + str(d.get("title")) + " — " + str(d.get("decision")), "link", "/command", "_s", 1 + score(kw, str(d.get("title")), str(d.get("decision"))))));
        boolean anyMatch = ctx.stream().anyMatch(x -> (int) x.get("_s") > 0);
        ctx.sort((a, b) -> Integer.compare((int) b.get("_s"), (int) a.get("_s")));
        List<Map<String, Object>> chosen = new ArrayList<>(ctx.subList(0, Math.min(30, ctx.size())));
        // with no keyword hit at all, a general question ("what needs me?") gets the counts rather than nothing
        if (!anyMatch) chosen.removeIf(x -> !"COUNT".equals(x.get("kind")));
        for (int i = 0; i < chosen.size(); i++) chosen.get(i).put("id", "C" + (i + 1));

        String mode = "RECORDS_ONLY", note = null, answer;
        List<Map<String, Object>> cited = new ArrayList<>();
        if (chosen.isEmpty()) {
            answer = "I found nothing in the records you can see that relates to that.";
            cited = List.of();
        } else {
            answer = null;
            String why = llm.notReadyReason(c.org(), FEATURE);
            if (why != null) note = why;
            else {
                StringBuilder sb = new StringBuilder("Records you may see (each has an id):\n");
                for (Map<String, Object> m : chosen) sb.append('[').append(m.get("id")).append("] ").append(m.get("text")).append('\n');
                sb.append("\nQuestion: ").append(q);
                String sys = "You answer questions about a business workspace using ONLY the numbered records you are given. Cite every statement with its record id in square brackets, like [C2]. "
                        + "If the records do not contain the answer, say so plainly. You can only read; never say or imply that you changed, sent or approved anything. Keep the answer under 120 words.";
                try {
                    String text = llm.complete(c.org(), sys, sb.toString(), 400, FEATURE).text();
                    Set<String> valid = new HashSet<>(); for (Map<String, Object> m : chosen) valid.add(String.valueOf(m.get("id")));
                    Matcher m = Pattern.compile("\\[(C\\d+)]").matcher(text); Set<String> used = new LinkedHashSet<>(); StringBuffer out = new StringBuffer();
                    while (m.find()) { if (valid.contains(m.group(1))) { used.add(m.group(1)); m.appendReplacement(out, Matcher.quoteReplacement(m.group())); } else m.appendReplacement(out, ""); }
                    m.appendTail(out);
                    if (used.isEmpty()) note = "The AI's answer cited no record, so it was not used.";
                    else {
                        mode = "AI"; answer = out.toString().trim();
                        for (Map<String, Object> r : chosen) if (used.contains(String.valueOf(r.get("id")))) cited.add(r);
                    }
                } catch (LlmException e) { note = e.getMessage(); }
            }
            if (answer == null) {
                StringBuilder sb = new StringBuilder("Here is what the records you can see show:");
                int n = 0; for (Map<String, Object> r : chosen) { if (n++ >= 8) break; sb.append("\n[").append(r.get("id")).append("] ").append(r.get("text")); cited.add(r); }
                answer = sb.toString();
            }
        }
        List<Map<String, Object>> cites = new ArrayList<>();
        for (Map<String, Object> r : cited) { Map<String, Object> x = new LinkedHashMap<>(r); x.remove("_s"); cites.add(x); }
        Document log = new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("by", c.email()).append("at", Instant.now()).append("question", q).append("mode", mode).append("cited", cites.size());
        mongo.insert(log, "cm_ask_log");
        mongo.remove(Query.query(Criteria.where("at").lt(Instant.now().minusSeconds(86400L * 90))), "cm_ask_log");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", mode); out.put("answer", answer); out.put("citations", cites); if (note != null) out.put("note", note);
        out.put("basis", "Read-only. Built only from records you can already see in the attention feed and the decisions memory. Not a substitute for opening the record.");
        return out;
    }

    // ───────────── follow-ups ─────────────

    private static String week() { var d = LocalDate.now(); return d.getYear() + "-W" + d.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR); }

    /** Suggests one follow-up per attention line that is still waiting (once a week), and closes suggestions whose line has cleared. Nothing is sent to anyone. */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> refreshFollowups(OpsContext.Ctx c) {
        Map<String, Object> att = command.attention(c);
        Set<String> live = new HashSet<>();
        for (Map<String, Object> i : (List<Map<String, Object>>) att.get("items")) {
            long n = ((Number) i.get("count")).longValue(); String key = c.org() + "|" + c.email() + "|" + i.get("module") + "|" + i.get("text") + "|" + week();
            live.add(i.get("module") + "|" + i.get("text"));
            if (mongo.exists(Query.query(Criteria.where("key").is(key)), "cm_followups")) { mongo.updateFirst(Query.query(Criteria.where("key").is(key).and("status").in("OPEN", "SNOOZED")), new Update().set("count", n), "cm_followups"); continue; }
            // a dismissed or finished suggestion for the same line stays quiet for 7 days
            if (mongo.exists(Query.query(Criteria.where("organizationId").is(c.org()).and("by").is(c.email()).and("line").is(i.get("module") + "|" + i.get("text")).and("status").in("DISMISSED", "DONE").and("closedAt").gt(Instant.now().minusSeconds(86400L * 7))), "cm_followups")) continue;
            Document d = new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("by", c.email()).append("key", key).append("line", i.get("module") + "|" + i.get("text"))
                    .append("module", i.get("module")).append("text", "Work through: " + i.get("text") + " (" + n + ")").append("count", n).append("link", i.get("link"))
                    .append("priority", n >= 10 ? "HIGH" : n >= 3 ? "MEDIUM" : "LOW").append("status", "OPEN").append("createdAt", Instant.now());
            mongo.insert(d, "cm_followups");
        }
        for (Document d : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("by").is(c.email()).and("status").in("OPEN", "SNOOZED")), Document.class, "cm_followups"))
            if (!live.contains(d.getString("line"))) mongo.updateFirst(Query.query(Criteria.where("_id").is(d.get("_id"))), new Update().set("status", "RESOLVED").set("closedAt", Instant.now()), "cm_followups");
        return followups(c);
    }

    public List<Map<String, Object>> followups(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        Instant now = Instant.now();
        for (Document d : mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("by").is(c.email()).and("status").in("OPEN", "SNOOZED")).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(100), Document.class, "cm_followups")) {
            if ("SNOOZED".equals(d.getString("status")) && d.get("snoozeUntil", Date.class) != null && d.get("snoozeUntil", Date.class).toInstant().isAfter(now)) continue;
            Map<String, Object> m = new LinkedHashMap<>(); m.put("id", d.get("_id")); for (String k : new String[]{"module", "text", "count", "link", "priority", "status"}) m.put(k, d.get(k));
            out.add(m);
        }
        out.sort(Comparator.comparingInt(m -> "HIGH".equals(m.get("priority")) ? 0 : "MEDIUM".equals(m.get("priority")) ? 1 : 2));
        return out;
    }

    public Map<String, Object> followupAction(OpsContext.Ctx c, String id, String action, Object days) {
        Document d = mongo.findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org()).and("by").is(c.email())), Document.class, "cm_followups");
        if (d == null) throw OpsException.notFound("follow-up");
        Update u = new Update();
        switch (action) {
            case "done" -> u.set("status", "DONE").set("closedAt", Instant.now());
            case "dismiss" -> u.set("status", "DISMISSED").set("closedAt", Instant.now());
            case "snooze" -> { int n = bounded(days == null ? 1 : days, 1, 30, "Snooze days"); u.set("status", "SNOOZED").set("snoozeUntil", Instant.now().plusSeconds(86400L * n)); }
            default -> throw OpsException.invalid("INVALID_ACTION", "Use done, dismiss or snooze.");
        }
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), u, "cm_followups");
        return Map.of("id", id, "action", action);
    }

    // ───────────── diagnostics (self-repair, proposals only) ─────────────

    private record Check(String code, String severity, String title, String sees, String proposal, String steps, String test, String rollback, String link) {}

    private long count(String coll, Criteria c) { try { return mongo.count(Query.query(c), coll); } catch (RuntimeException e) { return 0; } }

    /**
     * Read-only checks. Each finding carries a written proposal, the steps, how to test it and how to undo it, for a person to carry out.
     * There is no operation anywhere that applies a proposal.
     */
    public Map<String, Object> diagnostics(OpsContext.Ctx c) {
        c.requireManager();
        List<Check> found = new ArrayList<>();
        Document lim = mongo.findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, "ai_limits");
        if (lim != null && Boolean.TRUE.equals(lim.getBoolean("killSwitch")))
            found.add(new Check("AI_SWITCHED_OFF", "WARN", "AI is switched off", "The AI kill switch is on" + (lim.getString("killReason") != null ? " (" + lim.getString("killReason") + ")" : "") + ", so AI features and questions fall back to plain lists.",
                    "If the reason has passed, switch AI back on.", "Open AI governance, check the reason with whoever switched it off, then press Switch AI back on.", "Ask a question in the command centre and check it answers with mode AI.", "Switch it off again with a reason.", "/ai-governance"));
        if (!crypto.isActive())
            found.add(new Check("ENCRYPTION_KEY_MISSING", "HIGH", "The server's encryption key is not set", "Saved credentials and kept AI answers cannot be stored, and some secrets are saved without encryption.",
                    "Ask whoever runs the server to set ENCRYPTION_KEY (a 32-byte key, base64) and restart.", "Set the key in the server settings (never in chat or in code), restart, then re-enter the secrets that were refused.", "Open Automation > Connections: the store-secret form should now be enabled.", "Remove the key setting and restart; secrets stored while it was on become unreadable, so keep a copy of the key.", "/automations"));
        long failing = count("automations", Criteria.where("organizationId").is(c.org()).and("enabled").is(true).and("failCount").gt(0));
        if (failing > 0)
            found.add(new Check("AUTOMATIONS_FAILING", failing >= 5 ? "HIGH" : "WARN", "Automation rules are failing", failing + " enabled rules have failed runs recorded.",
                    "Open each failing rule, read its latest error, fix the action or switch the rule off.", "Automations > the rule > recent runs. Correct the destination, recipient or field named in the error.", "Run the rule on a test record and check the run log shows success.", "Switch the rule off, or restore its previous settings from the activity log.", "/automations"));
        long failedJobs = count("meeting_jobs", Criteria.where("organizationId").is(c.org()).and("status").is("FAILED").and("createdAt").gt(Instant.now().minusSeconds(86400L * 7)));
        if (failedJobs > 0)
            found.add(new Check("MEETING_JOBS_FAILED", "WARN", "Meeting processing jobs failed this week", failedJobs + " meeting jobs ended in failure in the last 7 days.",
                    "Open the affected meetings and retry processing once the cause (provider, limits or permissions) is fixed.", "Meetings > the meeting > processing status > retry.", "The job should finish as succeeded and outputs appear.", "Nothing is changed by a failed job; a retry can be stopped from the same page.", "/meetings"));
        long openIncidents = count("dq_incidents", Criteria.where("organizationId").is(c.org()).and("status").in("OPEN", "MITIGATED"));
        if (openIncidents > 0)
            found.add(new Check("INCIDENTS_OPEN", "WARN", "Production incidents are still open", openIncidents + " incidents are open or only mitigated.",
                    "Follow each incident to a decided state: resolved, or accepted with an owner.", "Dev and QA > Incidents.", "The incident shows resolved and the monitoring that raised it is quiet.", "Reopen the incident from the same page.", "/devqa"));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Check k : found) {
            Document ack = mongo.findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("code").is(k.code())), Document.class, "cm_remediations");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", k.code()); m.put("severity", k.severity()); m.put("title", k.title()); m.put("whatWeSee", k.sees()); m.put("proposal", k.proposal()); m.put("steps", k.steps()); m.put("test", k.test()); m.put("rollback", k.rollback()); m.put("link", k.link());
            m.put("status", ack == null ? "PROPOSED" : ack.getString("status")); if (ack != null) { m.put("by", ack.getString("by")); m.put("note", ack.getString("note")); }
            out.add(m);
        }
        return Map.of("findings", out, "checked", List.of("AI switch", "encryption key", "failing automations", "failed meeting jobs", "open incidents"),
                "rule", "These are read-only checks with written proposals. The product never applies a change itself: a person carries out the steps, runs the test and keeps the rollback. Acknowledging only records that someone has taken it on.");
    }

    public Map<String, Object> remediate(OpsContext.Ctx c, String code, Map<String, Object> b) {
        c.requireManager();
        Set<String> live = new HashSet<>(); for (Map<String, Object> f : (List<Map<String, Object>>) diagnostics(c).get("findings")) live.add(String.valueOf(f.get("code")));
        if (!live.contains(code)) throw OpsException.notFound("finding");
        String status = str(b.get("status")).toUpperCase(Locale.ROOT);
        if (!Set.of("ACKNOWLEDGED", "DISMISSED", "PROPOSED").contains(status)) throw OpsException.invalid("INVALID_STATUS", "Use ACKNOWLEDGED, DISMISSED or PROPOSED.");
        String note = str(b.get("note")); if (note.length() > 300) throw OpsException.invalid("INVALID_NOTE", "Keep the note under 300 characters.");
        if (status.equals("DISMISSED") && note.isEmpty()) throw OpsException.invalid("NOTE_NEEDED", "Say why it is being dismissed.");
        Document d = new Document("_id", c.org() + ":" + code).append("organizationId", c.org()).append("code", code).append("status", status).append("by", c.email()).append("note", note).append("at", Instant.now());
        mongo.save(d, "cm_remediations");
        audit.log("COMMAND_CENTRE", c.org(), code, "DIAGNOSTIC_" + status, null, note, c.email());
        return Map.of("code", code, "status", status);
    }
}
