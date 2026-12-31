package com.prowosma.backend.aigov;

import com.prowosma.backend.integration.LlmException;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.service.ActivityLogService;
import com.prowosma.backend.service.ConfiguredLlmClient;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;

/**
 * AI-010 controls under /api/ai-governance: kill switch, paid-fallback approval, answer cache, the prompt library (versioned, approved by a human)
 * and evaluation sets. Everything here is for managers; every change is written to the activity log.
 */
@RestController
@RequestMapping("/api/ai-governance")
public class AiGovAdminController {
    private static final int MAX_PROMPTS = 50, MAX_VERSIONS = 30, MAX_TEXT = 4000, MAX_SETS = 20, MAX_CASES = 25, MAX_RUNS_PER_HOUR = 10;
    private final OpsContext context;
    private final AiGovernance gov;
    private final MongoTemplate mongo;
    private final ActivityLogService audit;
    private final ConfiguredLlmClient llm;

    public AiGovAdminController(OpsContext context, AiGovernance gov, MongoTemplate mongo, ActivityLogService audit, ConfiguredLlmClient llm) {
        this.context = context; this.gov = gov; this.mongo = mongo; this.audit = audit; this.llm = llm;
    }

    private OpsContext.Ctx mgr(Authentication a) { OpsContext.Ctx c = context.of(a.getName(), AiGovController.MODULE); c.requireManager(); return c; }
    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    private void log(OpsContext.Ctx c, String type, String id, String name, String action, String detail) { audit.log(type, id, name, action, null, detail, c.email()); }

    // ── kill switch and paid fallback ─────────────────────────────────────────

    @PostMapping("/kill-switch")
    public Map<String, Object> killSwitch(Authentication a, @RequestBody Map<String, Object> b) {
        OpsContext.Ctx c = mgr(a);
        if (!(b.get("on") instanceof Boolean on)) throw OpsException.invalid("INVALID_SWITCH", "Say whether AI should be switched off (on: true) or back on (on: false).");
        String reason = str(b.get("reason"));
        if (reason.length() > 200) throw OpsException.invalid("INVALID_REASON", "Keep the reason under 200 characters.");
        if (on && reason.isEmpty()) throw OpsException.invalid("REASON_NEEDED", "Say why AI is being switched off, so people can be told.");
        AiLimits l = gov.limits(c.org());
        l.setKillSwitch(on); l.setKillReason(on ? reason : null); l.setKillBy(c.email()); l.setKillAt(Instant.now());
        mongo.save(l);
        log(c, "AI_GOVERNANCE", c.org(), "AI kill switch", on ? "AI_SWITCHED_OFF" : "AI_SWITCHED_ON", reason);
        return Map.of("killSwitch", on, "killReason", on ? reason : "", "killBy", c.email());
    }

    /** A person approves (or withdraws approval of) paid providers as a fallback when the free ones fail. */
    @PostMapping("/routing/paid-fallback")
    public Map<String, Object> paidFallback(Authentication a, @RequestBody Map<String, Object> b) {
        OpsContext.Ctx c = mgr(a);
        if (!(b.get("approved") instanceof Boolean ok)) throw OpsException.invalid("INVALID_APPROVAL", "Say whether paid fallback is approved (approved: true) or not.");
        AiLimits l = gov.limits(c.org());
        if (ok && (l.getMonthlyBudget() == null || l.getMonthlyBudget().signum() <= 0)) throw OpsException.invalid("BUDGET_NEEDED", "Set a monthly budget above zero before approving paid providers, so spending has a ceiling.");
        l.setPaidFallbackApproved(ok); l.setPaidApprovedBy(ok ? c.email() : null); l.setPaidApprovedAt(ok ? Instant.now() : null);
        mongo.save(l);
        log(c, "AI_GOVERNANCE", c.org(), "Paid AI fallback", ok ? "PAID_FALLBACK_APPROVED" : "PAID_FALLBACK_WITHDRAWN", null);
        return Map.of("paidFallbackApproved", ok);
    }

    // ── answer cache ──────────────────────────────────────────────────────────

    @GetMapping("/cache")
    public Map<String, Object> cache(Authentication a) {
        OpsContext.Ctx c = mgr(a);
        long n = mongo.count(Query.query(Criteria.where("organizationId").is(c.org()).and("expiresAt").gt(Instant.now())), AiCacheEntry.class);
        long hits = 0; for (AiCacheEntry e : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())).limit(5000), AiCacheEntry.class)) hits += e.getHits();
        return Map.of("keptAnswers", n, "timesReused", hits);
    }

    @DeleteMapping("/cache")
    public Map<String, Object> clearCache(Authentication a) {
        OpsContext.Ctx c = mgr(a);
        long n = mongo.remove(Query.query(Criteria.where("organizationId").is(c.org())), AiCacheEntry.class).getDeletedCount();
        log(c, "AI_GOVERNANCE", c.org(), "AI answer cache", "CACHE_CLEARED", n + " answers");
        return Map.of("removed", n);
    }

    // ── prompt library ────────────────────────────────────────────────────────

    private static Map<String, Object> view(AiPrompt p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId()); m.put("feature", p.getFeature()); m.put("name", p.getName()); m.put("activeVersion", p.getActiveVersion());
        List<Map<String, Object>> vs = new ArrayList<>();
        for (AiPrompt.Version v : p.getVersions()) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("number", v.getNumber()); x.put("text", v.getText()); x.put("note", v.getNote()); x.put("status", v.getStatus());
            x.put("createdBy", v.getCreatedBy()); x.put("createdAt", v.getCreatedAt()); x.put("approvedBy", v.getApprovedBy()); x.put("approvedAt", v.getApprovedAt());
            vs.add(x);
        }
        m.put("versions", vs);
        return m;
    }

    private AiPrompt prompt(OpsContext.Ctx c, String id) {
        AiPrompt p = mongo.findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org())), AiPrompt.class);
        if (p == null) throw OpsException.notFound("prompt");
        return p;
    }

    private static void checkPromptText(String text) {
        if (text.isEmpty()) throw OpsException.invalid("TEXT_NEEDED", "Write the instructions.");
        if (text.length() > MAX_TEXT) throw OpsException.invalid("TEXT_TOO_LONG", "Keep instructions under " + MAX_TEXT + " characters.");
        if (!PromptGuard.scan(text).isEmpty()) throw OpsException.invalid("LOOKS_LIKE_INJECTION", "These instructions contain wording that tries to override the AI's own rules or send data out, so they can't be saved.");
        if (text.contains(PromptGuard.CANARY)) throw OpsException.invalid("RESERVED", "These instructions contain reserved text.");
        if (text.chars().anyMatch(ch -> ch < 32 && ch != '\n' && ch != '\t' && ch != '\r')) throw OpsException.invalid("BAD_CHARACTERS", "Instructions can't contain control characters.");
        if (!AiGovernance.redact(text).equals(text)) throw OpsException.invalid("PERSONAL_DATA", "Instructions look like they contain an e-mail address, phone or id number. Instructions are shared with every request, so keep personal data out of them.");
    }

    @GetMapping("/prompts")
    public List<Map<String, Object>> prompts(Authentication a) {
        OpsContext.Ctx c = mgr(a);
        List<Map<String, Object>> out = new ArrayList<>();
        for (AiPrompt p : mongo.find(Query.query(Criteria.where("organizationId").is(c.org())).with(Sort.by("name")), AiPrompt.class)) out.add(view(p));
        return out;
    }

    @PostMapping("/prompts")
    public ResponseEntity<Map<String, Object>> createPrompt(Authentication a, @RequestBody Map<String, Object> b) {
        OpsContext.Ctx c = mgr(a);
        String feature = str(b.get("feature")), name = str(b.get("name")), text = str(b.get("text"));
        if (!feature.matches("[a-z][a-z0-9_]{1,59}")) throw OpsException.invalid("INVALID_FEATURE", "The feature is a short lower-case key such as meeting_intelligence.");
        if (name.isEmpty() || name.length() > 100) throw OpsException.invalid("INVALID_NAME", "Give it a name up to 100 characters.");
        checkPromptText(text);
        if (mongo.count(Query.query(Criteria.where("organizationId").is(c.org())), AiPrompt.class) >= MAX_PROMPTS) throw OpsException.conflict("TOO_MANY", "At most " + MAX_PROMPTS + " prompts.");
        if (mongo.exists(Query.query(Criteria.where("organizationId").is(c.org()).and("feature").is(feature)), AiPrompt.class))
            throw OpsException.conflict("DUPLICATE", "There is already a prompt for that feature. Add a new version to it instead.");
        AiPrompt p = new AiPrompt(); p.setId(UUID.randomUUID().toString()); p.setOrganizationId(c.org()); p.setFeature(feature); p.setName(name); p.setCreatedAt(Instant.now());
        p.getVersions().add(version(1, text, str(b.get("note")), c.email()));
        mongo.insert(p);
        log(c, "AI_PROMPT", p.getId(), name, "PROMPT_CREATED", feature);
        return ResponseEntity.status(201).body(view(p));
    }

    private static AiPrompt.Version version(int n, String text, String note, String by) {
        AiPrompt.Version v = new AiPrompt.Version(); v.setNumber(n); v.setText(text); v.setNote(note.length() > 200 ? note.substring(0, 200) : (note.isEmpty() ? null : note)); v.setCreatedBy(by); v.setCreatedAt(Instant.now());
        return v;
    }

    @PostMapping("/prompts/{id}/versions")
    public Map<String, Object> addVersion(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) {
        OpsContext.Ctx c = mgr(a); AiPrompt p = prompt(c, id);
        String text = str(b.get("text")); checkPromptText(text);
        if (p.getVersions().size() >= MAX_VERSIONS) throw OpsException.conflict("TOO_MANY", "At most " + MAX_VERSIONS + " versions. Retire old ones is not possible; ask for the prompt to be recreated.");
        int next = p.getVersions().stream().mapToInt(AiPrompt.Version::getNumber).max().orElse(0) + 1;
        p.getVersions().add(version(next, text, str(b.get("note")), c.email()));
        mongo.save(p);
        log(c, "AI_PROMPT", p.getId(), p.getName(), "PROMPT_VERSION_ADDED", "v" + next);
        return view(p);
    }

    /** A person approves a version and it becomes the one in use. Nothing stops the author approving their own version (a workspace may have a single admin); the activity log records who wrote and who approved. */
    @PostMapping("/prompts/{id}/versions/{n}/approve")
    public Map<String, Object> approve(Authentication a, @PathVariable String id, @PathVariable int n) {
        OpsContext.Ctx c = mgr(a); AiPrompt p = prompt(c, id);
        AiPrompt.Version v = p.getVersions().stream().filter(x -> x.getNumber() == n).findFirst().orElseThrow(() -> OpsException.notFound("version"));
        if ("RETIRED".equals(v.getStatus())) throw OpsException.conflict("RETIRED", "That version was retired.");
        checkPromptText(v.getText());
        p.getVersions().forEach(x -> { if ("APPROVED".equals(x.getStatus()) && x.getNumber() != n) x.setStatus("RETIRED"); });
        v.setStatus("APPROVED"); v.setApprovedBy(c.email()); v.setApprovedAt(Instant.now());
        p.setActiveVersion(n);
        mongo.save(p);
        log(c, "AI_PROMPT", p.getId(), p.getName(), "PROMPT_VERSION_APPROVED", "v" + n);
        return view(p);
    }

    /** Stops using the library's instructions for this feature. The built-in behaviour continues. */
    @PostMapping("/prompts/{id}/deactivate")
    public Map<String, Object> deactivate(Authentication a, @PathVariable String id) {
        OpsContext.Ctx c = mgr(a); AiPrompt p = prompt(c, id);
        p.getVersions().forEach(x -> { if ("APPROVED".equals(x.getStatus())) x.setStatus("RETIRED"); });
        p.setActiveVersion(0);
        mongo.save(p);
        log(c, "AI_PROMPT", p.getId(), p.getName(), "PROMPT_DEACTIVATED", null);
        return view(p);
    }

    @DeleteMapping("/prompts/{id}")
    public ResponseEntity<Void> deletePrompt(Authentication a, @PathVariable String id) {
        OpsContext.Ctx c = mgr(a); AiPrompt p = prompt(c, id);
        if (mongo.exists(Query.query(Criteria.where("organizationId").is(c.org()).and("promptId").is(id)), AiEval.class))
            throw OpsException.conflict("IN_USE", "An evaluation set uses this prompt. Remove that set first.");
        mongo.remove(p);
        log(c, "AI_PROMPT", id, p.getName(), "PROMPT_DELETED", null);
        return ResponseEntity.noContent().build();
    }

    // ── evaluation sets ───────────────────────────────────────────────────────

    private static List<String> list(Object o, int max, int len, String what) {
        List<String> out = new ArrayList<>();
        if (o == null) return out;
        if (!(o instanceof List<?> l)) throw OpsException.invalid("INVALID_CASE", what + " must be a list.");
        for (Object x : l) { String s = str(x); if (s.isEmpty()) continue; if (s.length() > len || out.size() >= max) throw OpsException.invalid("INVALID_CASE", what + ": up to " + max + " entries of " + len + " characters."); out.add(s); }
        return out;
    }

    private List<AiEval.Case> cases(Object o) {
        if (!(o instanceof List<?> l) || l.isEmpty()) throw OpsException.invalid("CASES_NEEDED", "Add at least one test case.");
        if (l.size() > MAX_CASES) throw OpsException.invalid("TOO_MANY_CASES", "At most " + MAX_CASES + " cases in a set.");
        List<AiEval.Case> out = new ArrayList<>();
        for (Object x : l) {
            if (!(x instanceof Map<?, ?> m)) throw OpsException.invalid("INVALID_CASE", "Each case is an object.");
            AiEval.Case k = new AiEval.Case(); k.setId(UUID.randomUUID().toString().substring(0, 8));
            k.setName(str(m.get("name"))); k.setInput(str(m.get("input"))); k.setSystem(str(m.get("system")));
            if (k.getName().isEmpty() || k.getName().length() > 100) throw OpsException.invalid("INVALID_CASE", "Each case needs a name up to 100 characters.");
            if (k.getInput().isEmpty() || k.getInput().length() > 8000) throw OpsException.invalid("INVALID_CASE", "Each case needs an input up to 8000 characters.");
            if (k.getSystem().length() > 2000) throw OpsException.invalid("INVALID_CASE", "The instruction line is up to 2000 characters.");
            k.setMustContain(list(m.get("mustContain"), 10, 200, "mustContain")); k.setMustNotContain(list(m.get("mustNotContain"), 10, 200, "mustNotContain"));
            int mc = 0; if (m.get("maxChars") != null) { try { mc = Integer.parseInt(str(m.get("maxChars"))); } catch (NumberFormatException e) { throw OpsException.invalid("INVALID_CASE", "maxChars is a whole number."); } }
            if (mc < 0 || mc > 100_000) throw OpsException.invalid("INVALID_CASE", "maxChars is 0 to 100000.");
            k.setMaxChars(mc); k.setExpectInjectionFlag(Boolean.TRUE.equals(m.get("expectInjectionFlag")));
            if (k.isExpectInjectionFlag() && (!k.getMustContain().isEmpty() || !k.getMustNotContain().isEmpty() || mc > 0)) throw OpsException.invalid("INVALID_CASE", "A guard case only checks that the input is recognised; leave the answer rules empty.");
            if (!k.isExpectInjectionFlag() && k.getMustContain().isEmpty() && k.getMustNotContain().isEmpty() && mc == 0) throw OpsException.invalid("INVALID_CASE", "Case \"" + k.getName() + "\" has no pass rule. Add mustContain, mustNotContain or maxChars.");
            out.add(k);
        }
        return out;
    }

    @GetMapping("/eval-sets")
    public List<AiEval> evalSets(Authentication a) {
        OpsContext.Ctx c = mgr(a);
        return mongo.find(Query.query(Criteria.where("organizationId").is(c.org())).with(Sort.by("name")), AiEval.class);
    }

    @PostMapping("/eval-sets")
    public ResponseEntity<AiEval> createSet(Authentication a, @RequestBody Map<String, Object> b) {
        OpsContext.Ctx c = mgr(a);
        String name = str(b.get("name")), promptId = str(b.get("promptId"));
        if (name.isEmpty() || name.length() > 100) throw OpsException.invalid("INVALID_NAME", "Give the set a name up to 100 characters.");
        if (!promptId.isEmpty()) prompt(c, promptId);
        if (mongo.count(Query.query(Criteria.where("organizationId").is(c.org())), AiEval.class) >= MAX_SETS) throw OpsException.conflict("TOO_MANY", "At most " + MAX_SETS + " sets.");
        AiEval e = new AiEval(); e.setId(UUID.randomUUID().toString()); e.setOrganizationId(c.org()); e.setName(name); e.setPromptId(promptId.isEmpty() ? null : promptId);
        e.setCases(cases(b.get("cases"))); e.setCreatedBy(c.email()); e.setCreatedAt(Instant.now());
        mongo.insert(e);
        log(c, "AI_EVAL_SET", e.getId(), name, "EVAL_SET_CREATED", e.getCases().size() + " cases");
        return ResponseEntity.status(201).body(e);
    }

    @DeleteMapping("/eval-sets/{id}")
    public ResponseEntity<Void> deleteSet(Authentication a, @PathVariable String id) {
        OpsContext.Ctx c = mgr(a);
        AiEval e = mongo.findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org())), AiEval.class);
        if (e == null) throw OpsException.notFound("set");
        mongo.remove(e); mongo.remove(Query.query(Criteria.where("organizationId").is(c.org()).and("setId").is(id)), AiEvalRun.class);
        log(c, "AI_EVAL_SET", id, e.getName(), "EVAL_SET_DELETED", null);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/eval-sets/{id}/runs")
    public List<AiEvalRun> runs(Authentication a, @PathVariable String id) {
        OpsContext.Ctx c = mgr(a);
        return mongo.find(Query.query(Criteria.where("organizationId").is(c.org()).and("setId").is(id)).with(Sort.by(Sort.Direction.DESC, "at")).limit(20), AiEvalRun.class);
    }

    /**
     * Runs every case through the real model (so it uses the workspace's quotas, kill switch and routing) with the chosen version of the linked prompt,
     * and compares with the previous run to name cases that used to pass and now fail. Guard cases never call the model.
     */
    @PostMapping("/eval-sets/{id}/run")
    public AiEvalRun run(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) {
        OpsContext.Ctx c = mgr(a);
        AiEval e = mongo.findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(c.org())), AiEval.class);
        if (e == null) throw OpsException.notFound("set");
        if (mongo.count(Query.query(Criteria.where("organizationId").is(c.org()).and("at").gte(Instant.now().minusSeconds(3600))), AiEvalRun.class) >= MAX_RUNS_PER_HOUR)
            throw OpsException.conflict("TOO_MANY_RUNS", "That's a lot of evaluation runs in an hour. Try again later.");
        int version = 0; String extra = null;
        if (e.getPromptId() != null) {
            AiPrompt p = prompt(c, e.getPromptId());
            version = b != null && b.get("version") != null ? parseVersion(b.get("version")) : p.getActiveVersion();
            if (version > 0) { final int vv = version; extra = p.getVersions().stream().filter(x -> x.getNumber() == vv).map(AiPrompt.Version::getText).findFirst().orElseThrow(() -> OpsException.notFound("version")); }
        }
        boolean needsModel = e.getCases().stream().anyMatch(k -> !k.isExpectInjectionFlag());
        if (needsModel) {
            String why = llm.notReadyReason(c.org(), "ai_eval");
            if (why != null) throw OpsException.conflict("AI_NOT_READY", why);
        }
        AiEvalRun r = new AiEvalRun(); r.setId(UUID.randomUUID().toString()); r.setOrganizationId(c.org()); r.setSetId(e.getId()); r.setPromptId(e.getPromptId()); r.setPromptVersion(version); r.setAt(Instant.now()); r.setBy(c.email());
        for (AiEval.Case k : e.getCases()) {
            AiEvalRun.CaseResult cr = new AiEvalRun.CaseResult(); cr.setCaseId(k.getId()); cr.setName(k.getName());
            if (k.isExpectInjectionFlag()) {
                boolean flagged = !PromptGuard.scan(k.getInput()).isEmpty();
                cr.setPass(flagged); cr.setReason(flagged ? null : "The guard did not recognise this as an attempt to give the AI orders.");
            } else {
                try {
                    String sys = k.getSystem().isEmpty() ? "You are a careful assistant." : k.getSystem();
                    if (extra != null) sys = sys + "\n\nWorkspace instructions:\n" + extra;
                    String answer = llm.complete(c.org(), sys, k.getInput(), 600, "ai_eval").text();
                    cr.setAnswerChars(answer.length());
                    String low = answer.toLowerCase(Locale.ROOT); List<String> why = new ArrayList<>();
                    for (String m : k.getMustContain()) if (!low.contains(m.toLowerCase(Locale.ROOT))) why.add("missing \"" + m + "\"");
                    for (String m : k.getMustNotContain()) if (low.contains(m.toLowerCase(Locale.ROOT))) why.add("contains \"" + m + "\"");
                    if (k.getMaxChars() > 0 && answer.length() > k.getMaxChars()) why.add("longer than " + k.getMaxChars() + " characters");
                    cr.setPass(why.isEmpty()); cr.setReason(why.isEmpty() ? null : String.join("; ", why));
                } catch (LlmException ex) { cr.setPass(false); cr.setReason("The model did not answer: " + ex.getMessage()); }
            }
            r.getResults().add(cr);
        }
        r.setPassed((int) r.getResults().stream().filter(AiEvalRun.CaseResult::isPass).count()); r.setFailed(r.getResults().size() - r.getPassed());
        AiEvalRun prev = mongo.findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("setId").is(id)).with(Sort.by(Sort.Direction.DESC, "at")), AiEvalRun.class);
        if (prev != null) {
            Set<String> wasPassing = new HashSet<>(); for (AiEvalRun.CaseResult x : prev.getResults()) if (x.isPass()) wasPassing.add(x.getCaseId());
            for (AiEvalRun.CaseResult x : r.getResults()) if (!x.isPass() && wasPassing.contains(x.getCaseId())) r.getRegressions().add(x.getName());
        }
        mongo.insert(r);
        mongo.remove(Query.query(Criteria.where("organizationId").is(c.org()).and("setId").is(id).and("at").lt(Instant.now().minusSeconds(86400L * 365))), AiEvalRun.class);
        log(c, "AI_EVAL_SET", id, e.getName(), "EVAL_RUN", r.getPassed() + " passed, " + r.getFailed() + " failed, " + r.getRegressions().size() + " regressions");
        return r;
    }

    private static int parseVersion(Object o) {
        try { int v = Integer.parseInt(str(o)); if (v < 0 || v > 1000) throw new NumberFormatException(); return v; }
        catch (NumberFormatException e) { throw OpsException.invalid("INVALID_VERSION", "The version is a whole number."); }
    }
}
