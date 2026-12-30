package com.prowosma.backend.approvals;

import com.prowosma.backend.crm.core.SignatureRules;
import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.repository.TeamMemberRepository;
import com.prowosma.backend.repository.WorkspaceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * The one place approvals are asked for and decided, for every module. Who may decide depends only on being named as an approver (or covering for one)
 * and still belonging to the workspace; it never depends on access to the module the request came from, and it shows only the summary the module wrote.
 * Every decision re-checks the workspace, the approver, the status, the expiry and the version of the thing being approved, and is written with a
 * revision check so a double click or a replayed link can't decide twice.
 */
@Service
public class ApprovalHub {
    private static final Logger log = LoggerFactory.getLogger(ApprovalHub.class);
    static final String CASES = "ap_cases", DELEGATIONS = "ap_delegations", ALTERNATES = "ap_alternates", LEGACY_COVER = "crm_approval_cover";
    public static final int DEFAULT_EXPIRY_HOURS = 168, DEFAULT_REMINDER_HOURS = 24, DEFAULT_ESCALATE_HOURS = 72;

    private final MongoTemplate mongo;
    private final TeamMemberRepository members;
    private final WorkspaceRepository workspaces;
    private final Map<String, ApprovalHandler> handlers = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private com.prowosma.backend.service.EmailService mail;
    private org.springframework.beans.factory.ObjectProvider<ApprovalBridge> bridges;
    private ApprovalBridge bridge() { return bridges == null ? null : bridges.getIfAvailable(); }
    @org.springframework.beans.factory.annotation.Value("${app.frontend.url:http://localhost:5173}") private String frontendUrl;

    public ApprovalHub(MongoTemplate mongo, TeamMemberRepository members, WorkspaceRepository workspaces, List<ApprovalHandler> list) {
        this.mongo = mongo; this.members = members; this.workspaces = workspaces;
        for (ApprovalHandler h : list) handlers.put(h.module(), h);
    }
    @org.springframework.beans.factory.annotation.Autowired(required = false) public void setMail(com.prowosma.backend.service.EmailService m) { this.mail = m; }
    /** Another module's own approvals, shown in the same inbox (see ApprovalBridge). */
    @org.springframework.beans.factory.annotation.Autowired public void setBridges(org.springframework.beans.factory.ObjectProvider<ApprovalBridge> b) { this.bridges = b; }

    // ── who is who ───────────────────────────────────────────────────────────
    static String norm(String e) { return e == null ? null : e.trim().toLowerCase(Locale.ROOT); }

    public boolean isMember(String org, String email) {
        if (org == null || email == null || email.isBlank()) return false;
        if (deactivated(org, email)) return false;
        var ws = workspaces.findById(org);
        if (ws.isPresent() && email.trim().equalsIgnoreCase(ws.get().getOwnerEmail())) return true;
        return !members.findAllByEmailAndOrganizationId(email.trim(), org).isEmpty() || !members.findAllByEmailAndOrganizationId(norm(email), org).isEmpty();
    }

    /** A login switched off by the identity provider (SCIM) no longer counts as a member, whatever the team list still says. */
    private boolean deactivated(String org, String email) {
        return mongo.exists(Query.query(Criteria.where("organizationId").is(org).and("email").regex("^" + java.util.regex.Pattern.quote(email.trim()) + "$", "i").and("role").is("DEACTIVATED")), "users");
    }

    public boolean isAdmin(String org, String email) {
        if (!isMember(org, email)) return false;
        var ws = workspaces.findById(org);
        if (ws.isPresent() && email.trim().equalsIgnoreCase(ws.get().getOwnerEmail())) return true;
        return members.findAllByEmailAndOrganizationId(email.trim(), org).stream().anyMatch(m -> "ADMIN".equals(m.getRole()) || "OWNER".equals(m.getRole()));
    }

    /** The people who run the workspace, owner first. */
    public List<String> admins(String org) {
        List<String> out = new ArrayList<>();
        workspaces.findById(org).ifPresent(w -> { if (w.getOwnerEmail() != null) out.add(norm(w.getOwnerEmail())); });
        for (TeamMember m : members.findByOrganizationId(org)) if (("ADMIN".equals(m.getRole()) || "OWNER".equals(m.getRole())) && m.getEmail() != null && !out.contains(norm(m.getEmail()))) out.add(norm(m.getEmail()));
        return out;
    }

    /** The email of this person's manager in the team directory, or null. */
    public String managerOf(String org, String email) {
        if (email == null) return null;
        for (TeamMember m : members.findAllByEmailAndOrganizationId(email.trim(), org)) {
            if (m.getManagerId() == null) continue;
            Optional<TeamMember> boss = members.findById(m.getManagerId());
            if (boss.isPresent() && org.equals(boss.get().getOrganizationId()) && boss.get().getEmail() != null) return norm(boss.get().getEmail());
        }
        return null;
    }

    // ── delegation and alternates ────────────────────────────────────────────
    /** Who decides for this approver today (a dated delegation, or the older CRM cover), or null. */
    public String activeDelegate(String org, String approver) {
        if (approver == null) return null;
        String today = LocalDate.now().toString();
        for (String coll : new String[]{DELEGATIONS, LEGACY_COVER}) {
            org.bson.Document d = mongo.findOne(Query.query(Criteria.where("_id").is(org + ":" + norm(approver))), org.bson.Document.class, coll);
            if (d == null) continue;
            String to = d.getString(DELEGATIONS.equals(coll) ? "delegateEmail" : "coverEmail");
            if (to != null && today.compareTo(d.getString("from")) >= 0 && today.compareTo(d.getString("to")) <= 0 && isMember(org, to)) return norm(to);
        }
        return null;
    }

    public Map<String, Object> myDelegation(String org, String me) {
        org.bson.Document d = mongo.findOne(Query.query(Criteria.where("_id").is(org + ":" + norm(me))), org.bson.Document.class, DELEGATIONS);
        org.bson.Document a = mongo.findOne(Query.query(Criteria.where("_id").is(org + ":" + norm(me))), org.bson.Document.class, ALTERNATES);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("delegateEmail", d == null ? null : d.getString("delegateEmail")); m.put("from", d == null ? null : d.getString("from")); m.put("to", d == null ? null : d.getString("to"));
        m.put("alternateEmail", a == null ? null : a.getString("alternateEmail"));
        return m;
    }

    public Map<String, Object> setDelegation(String org, String me, String delegate, String from, String to) {
        String dl = norm(delegate);
        if (dl == null || !dl.contains("@")) throw ApprovalException.invalid("Give the e-mail address of the person who will decide for you.");
        if (dl.equals(norm(me))) throw ApprovalException.invalid("Choose someone other than yourself.");
        if (!isMember(org, dl)) throw ApprovalException.invalid(dl + " isn't a member of this workspace.");
        LocalDate f, t;
        try { f = LocalDate.parse(from); t = LocalDate.parse(to); } catch (RuntimeException e) { throw ApprovalException.invalid("Give the first and last day as dates."); }
        if (t.isBefore(f)) throw ApprovalException.invalid("The last day can't be before the first.");
        if (t.isBefore(LocalDate.now())) throw ApprovalException.invalid("The last day is already past.");
        if (ChronoUnit.DAYS.between(f, t) > 90) throw ApprovalException.invalid("A delegation can last up to 90 days. Set it again after that.");
        mongo.save(new org.bson.Document("_id", org + ":" + norm(me)).append("organizationId", org).append("email", norm(me)).append("delegateEmail", dl).append("from", f.toString()).append("to", t.toString()), DELEGATIONS);
        return myDelegation(org, me);
    }

    public void clearDelegation(String org, String me) { mongo.remove(Query.query(Criteria.where("_id").is(org + ":" + norm(me))), DELEGATIONS); }

    public Map<String, Object> setAlternate(String org, String me, String alt) {
        String a = norm(alt);
        if (a == null || a.isEmpty()) { mongo.remove(Query.query(Criteria.where("_id").is(org + ":" + norm(me))), ALTERNATES); return myDelegation(org, me); }
        if (!a.contains("@") || a.equals(norm(me))) throw ApprovalException.invalid("Give the e-mail address of someone other than yourself.");
        if (!isMember(org, a)) throw ApprovalException.invalid(a + " isn't a member of this workspace.");
        mongo.save(new org.bson.Document("_id", org + ":" + norm(me)).append("organizationId", org).append("email", norm(me)).append("alternateEmail", a), ALTERNATES);
        return myDelegation(org, me);
    }

    /** Who takes over when this person can't decide: their own alternate, then their manager, then whoever runs the workspace. Never the excluded people. */
    public String replacementFor(String org, String leaving, Collection<String> exclude) {
        Set<String> ex = new HashSet<>(); if (exclude != null) for (String e : exclude) if (e != null) ex.add(norm(e)); ex.add(norm(leaving));
        org.bson.Document a = mongo.findOne(Query.query(Criteria.where("_id").is(org + ":" + norm(leaving))), org.bson.Document.class, ALTERNATES);
        List<String> candidates = new ArrayList<>();
        if (a != null) candidates.add(a.getString("alternateEmail"));
        candidates.add(managerOf(org, leaving));
        candidates.addAll(admins(org));
        for (String c : candidates) if (c != null && !ex.contains(norm(c)) && isMember(org, c)) return norm(c);
        return null;
    }

    // ── creating ─────────────────────────────────────────────────────────────
    public static class Spec {
        public String org, module, type, sourceId, version, title, requestedBy;
        public boolean proposedByAi, selfApprovalAllowed;
        public List<Map<String, String>> summary = new ArrayList<>();
        public List<StageSpec> stages = new ArrayList<>();
        public Integer expiresInHours, reminderAfterHours, escalateAfterHours;
    }
    public static class StageSpec {
        public String name, mode = "ALL"; public List<String> approvers = new ArrayList<>();
        public StageSpec() {}
        public StageSpec(String name, String mode, List<String> approvers) { this.name = name; this.mode = mode; this.approvers = approvers; }
    }

    public ApprovalCase create(Spec s) {
        if (s.org == null || s.module == null || !handlers.containsKey(s.module)) throw ApprovalException.invalid("Unknown approval module.");
        if (s.title == null || s.title.isBlank()) throw ApprovalException.invalid("An approval needs a title.");
        if (s.stages.isEmpty() || s.stages.size() > 5) throw ApprovalException.invalid("An approval needs between 1 and 5 stages.");
        ApprovalCase c = new ApprovalCase();
        c.setOrganizationId(s.org); c.setModule(s.module); c.setType(s.type); c.setSourceId(s.sourceId); c.setVersion(s.version);
        c.setTitle(clip(s.title, 200)); c.setRequestedBy(norm(s.requestedBy)); c.setProposedByAi(s.proposedByAi); c.setSelfApprovalAllowed(s.selfApprovalAllowed);
        for (Map<String, String> row : s.summary.size() > 12 ? s.summary.subList(0, 12) : s.summary) {
            Map<String, String> r = new LinkedHashMap<>(); r.put("label", clip(row.get("label"), 60)); r.put("value", clip(row.get("value"), 300)); c.getSummary().add(r);
        }
        Set<String> seen = new HashSet<>();
        for (StageSpec ss : s.stages) {
            ApprovalCase.Stage st = new ApprovalCase.Stage(); st.setName(ss.name == null ? "Approval" : clip(ss.name, 60)); st.setMode("ANY".equals(ss.mode) ? "ANY" : "ALL");
            for (String e : ss.approvers) {
                String em = norm(e);
                if (em == null || !em.contains("@")) continue;
                if (!isMember(s.org, em)) throw ApprovalException.invalid(em + " isn't a member of this workspace, so they can't be asked to approve.");
                if (!seen.add(em) ) continue;     // one person never decides twice on the same request
                ApprovalCase.Approver a = new ApprovalCase.Approver(); a.setEmail(em); st.getApprovers().add(a);
            }
            if (st.getApprovers().isEmpty()) throw ApprovalException.invalid("Every stage needs at least one approver who is a member of this workspace.");
            c.getStages().add(st);
        }
        // nobody may be the only approver of their own request unless the module allows it
        if (!c.isSelfApprovalAllowed() && c.getRequestedBy() != null && c.getStages().stream().allMatch(st -> st.getApprovers().stream().allMatch(a -> a.getEmail().equals(c.getRequestedBy()))))
            throw ApprovalException.conflict("NO_INDEPENDENT_APPROVER", "The only approver is the person asking, and self-approval isn't allowed.");
        Instant now = Instant.now();
        c.setStatus("PENDING"); c.setCurrentStage(0); c.setCreatedAt(now);
        c.setExpiresAt(now.plus(s.expiresInHours == null || s.expiresInHours <= 0 ? DEFAULT_EXPIRY_HOURS : Math.min(s.expiresInHours, 24 * 90), ChronoUnit.HOURS));
        c.setReminderAfterHours(s.reminderAfterHours == null ? DEFAULT_REMINDER_HOURS : s.reminderAfterHours);
        c.setEscalateAfterHours(s.escalateAfterHours == null ? DEFAULT_ESCALATE_HOURS : s.escalateAfterHours);
        c.getStages().get(0).setAskedAt(now);
        event(c, c.getRequestedBy() == null ? "system" : c.getRequestedBy(), "REQUESTED", c.isProposedByAi() ? "Proposed by AI" : null);
        mongo.insert(c, CASES);
        notifyStage(c, false);
        return load(c.getOrganizationId(), c.getId());
    }

    // ── reading ──────────────────────────────────────────────────────────────
    static String clip(String s, int n) { if (s == null) return ""; String t = s.trim(); return t.length() > n ? t.substring(0, n) : t; }

    ApprovalCase load(String org, String id) {
        ApprovalCase c = id == null ? null : mongo.findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(org)), ApprovalCase.class, CASES);
        if (c == null) throw ApprovalException.notFound();
        return c;
    }

    private ApprovalCase.Approver waitingApprover(ApprovalCase c, String email) {
        if (c.getCurrentStage() >= c.getStages().size()) return null;
        for (ApprovalCase.Approver a : c.getStages().get(c.getCurrentStage()).getApprovers()) if ("WAITING".equals(a.getStatus()) && email != null && email.equals(a.getEmail())) return a;
        return null;
    }

    /** The approver this person may decide as right now: themselves, or someone who has delegated to them. */
    private ApprovalCase.Approver eligible(ApprovalCase c, String me) {
        ApprovalCase.Approver own = waitingApprover(c, me);
        if (own != null) return own;
        if (c.getCurrentStage() >= c.getStages().size()) return null;
        for (ApprovalCase.Approver a : c.getStages().get(c.getCurrentStage()).getApprovers())
            if ("WAITING".equals(a.getStatus()) && me.equals(activeDelegate(c.getOrganizationId(), a.getEmail()))) return a;
        return null;
    }

    /** What an approver sees in a list: the summary the module wrote, who asked, and where the request stands. Nothing else. */
    private Map<String, Object> item(ApprovalCase c, String me, ApprovalCase.Approver as) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", "HUB"); m.put("id", c.getId()); m.put("module", c.getModule()); m.put("type", c.getType()); m.put("title", c.getTitle()); m.put("summary", c.getSummary());
        m.put("requestedBy", c.getRequestedBy()); m.put("proposedByAi", c.isProposedByAi()); m.put("status", c.getStatus()); m.put("version", c.getVersion());
        m.put("createdAt", c.getCreatedAt()); m.put("expiresAt", c.getExpiresAt());
        m.put("stage", Math.min(c.getCurrentStage() + 1, c.getStages().size())); m.put("stages", c.getStages().size());
        if (c.getCurrentStage() < c.getStages().size()) { m.put("stageName", c.getStages().get(c.getCurrentStage()).getName()); m.put("stageMode", c.getStages().get(c.getCurrentStage()).getMode()); }
        m.put("onBehalfOf", as != null && !me.equals(as.getEmail()) ? as.getEmail() : null);
        m.put("canDecide", as != null && ("PENDING".equals(c.getStatus())) && (c.isSelfApprovalAllowed() || !me.equals(c.getRequestedBy())));
        m.put("selfRequest", me.equals(c.getRequestedBy()));
        return m;
    }

    /** Pending decisions for this person (including those they cover), then CRM's own approvals. */
    public List<Map<String, Object>> inbox(String org, String me) {
        me = norm(me);
        List<Map<String, Object>> out = new ArrayList<>();
        for (ApprovalCase c : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("status").in("PENDING")).with(Sort.by(Sort.Direction.ASC, "createdAt")).limit(500), ApprovalCase.class, CASES)) {
            ApprovalCase.Approver as = eligible(c, me);
            if (as != null) out.add(item(c, me, as));
        }
        ApprovalBridge br = bridge(); if (br != null) out.addAll(br.pending(org, me));
        return out;
    }

    /** Requests this person asked for, newest first. */
    public List<Map<String, Object>> requested(String org, String me) {
        me = norm(me); List<Map<String, Object>> out = new ArrayList<>();
        for (ApprovalCase c : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("requestedBy").is(me)).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(100), ApprovalCase.class, CASES)) out.add(item(c, me, null));
        return out;
    }

    /** Requests this person has decided, newest first. */
    public List<Map<String, Object>> decidedByMe(String org, String me) {
        String m = norm(me); List<Map<String, Object>> out = new ArrayList<>();
        Criteria mine = new Criteria().orOperator(Criteria.where("stages.approvers.decidedBy").is(m));
        for (ApprovalCase c : mongo.find(Query.query(new Criteria().andOperator(Criteria.where("organizationId").is(org), mine)).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(100), ApprovalCase.class, CASES)) out.add(item(c, m, null));
        return out;
    }

    /** The whole record of one request: visible to its approvers (and those covering them), the person who asked, and administrators. */
    public ApprovalCase detail(String org, String me, String id) {
        String m = norm(me); ApprovalCase c = load(org, id);
        boolean involved = m.equals(c.getRequestedBy()) || isAdmin(org, m) || c.getStages().stream().anyMatch(st -> st.getApprovers().stream().anyMatch(a -> m.equals(a.getEmail()) || m.equals(a.getDecidedBy()) || m.equals(activeDelegate(org, a.getEmail()))));
        if (!involved) throw ApprovalException.notFound();
        return c;
    }

    // ── saving with a revision check ─────────────────────────────────────────
    static void event(ApprovalCase c, String actor, String action, String detail) {
        ApprovalCase.Event e = new ApprovalCase.Event(); e.setAt(Instant.now()); e.setActor(actor); e.setAction(action); e.setDetail(detail == null ? null : clip(detail, 500)); c.getHistory().add(e);
    }

    /** Writes the changed request only if nobody else changed it since it was read. */
    private void save(ApprovalCase c) {
        long was = c.getRev(); c.setRev(was + 1);
        var old = mongo.findAndReplace(Query.query(Criteria.where("_id").is(c.getId()).and("organizationId").is(c.getOrganizationId()).and("rev").is(was)), c, org.springframework.data.mongodb.core.FindAndReplaceOptions.empty(), ApprovalCase.class, CASES, ApprovalCase.class);
        if (old == null) throw ApprovalException.conflict("ALREADY_DECIDED", "Someone has just changed this approval. Reload it and look again.");
    }

    // ── deciding ─────────────────────────────────────────────────────────────
    public ApprovalCase decide(String org, String me, String id, String decision, String comment, String expectedVersion) { return decide(org, norm(me), id, decision, comment, expectedVersion, null); }

    private ApprovalCase decide(String org, String me, String id, String decision, String comment, String expectedVersion, String linkApprover) {
        String d = decision == null ? "" : decision.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("APPROVE", "REJECT", "CLARIFY").contains(d)) throw ApprovalException.invalid("Choose approve, reject or ask for clarification.");
        String cm = comment == null ? "" : comment.trim();
        if (cm.length() > 500) throw ApprovalException.invalid("A comment can be up to 500 characters.");
        if (!"APPROVE".equals(d) && cm.length() < 3) throw ApprovalException.invalid("Say why (at least 3 characters).");
        ApprovalCase c = load(org, id);
        if (!isMember(org, me)) throw ApprovalException.forbidden("NOT_A_MEMBER", "You aren't a member of this workspace.");
        if (!"PENDING".equals(c.getStatus())) throw ApprovalException.conflict("NOT_PENDING", "This approval is " + c.getStatus().toLowerCase(Locale.ROOT).replace('_', ' ') + ".");
        if (c.getExpiresAt() != null && Instant.now().isAfter(c.getExpiresAt())) { closeWithoutDecision(org, c, "EXPIRED", "Expired before anyone decided"); throw ApprovalException.conflict("EXPIRED", "This approval has expired."); }
        ApprovalCase.Approver as = linkApprover != null ? waitingApprover(c, linkApprover) : eligible(c, me);
        if (as == null) throw ApprovalException.forbidden("NOT_YOUR_TURN", "It isn't your turn to decide this approval.");
        if (!c.isSelfApprovalAllowed() && me.equals(c.getRequestedBy())) throw ApprovalException.forbidden("SELF_APPROVAL", "You can't decide a request you made yourself.");
        if (!c.isSelfApprovalAllowed() && as.getEmail().equals(c.getRequestedBy())) throw ApprovalException.forbidden("SELF_APPROVAL", "A request can't be decided for the person who made it.");
        if (expectedVersion != null && !expectedVersion.isBlank() && !expectedVersion.equals(c.getVersion())) throw ApprovalException.conflict("VERSION_MISMATCH", "What you were looking at has changed. Reload it and look again.");
        ApprovalHandler h = handlers.get(c.getModule());
        if ("APPROVE".equals(d) && h != null) {
            String now = h.currentVersion(c);
            if (now != null && !now.equals(c.getVersion())) { closeWithoutDecision(org, c, "STALE", "The record changed after approval was asked for"); throw ApprovalException.conflict("RECORD_CHANGED", "What was to be approved has changed since it was asked for, so this approval is closed. Ask again."); }
        }
        boolean viaDelegate = !me.equals(as.getEmail());
        String via = linkApprover != null ? "LINK" : viaDelegate ? "DELEGATE" : "SCREEN";
        Instant at = Instant.now();
        if ("CLARIFY".equals(d)) {
            c.setStatus("NEEDS_CLARIFICATION"); event(c, me, "CLARIFICATION_REQUESTED", cm); save(c); notifyRequester(c, "Clarification needed: " + c.getTitle(), cm); return load(org, id);
        }
        as.setStatus("APPROVE".equals(d) ? "APPROVED" : "REJECTED"); as.setComment(cm.isEmpty() ? null : cm); as.setDecidedAt(at); as.setDecidedBy(me); as.setDecidedVia(via); as.setTokenHash(null); as.setTokenExpiresAt(null);
        event(c, me, d, (viaDelegate ? "for " + as.getEmail() + ": " : "") + cm);
        boolean advanced = false;
        ApprovalCase.Stage st = c.getStages().get(c.getCurrentStage());
        if ("REJECT".equals(d)) { st.setStatus("REJECTED"); c.setStatus("REJECTED"); c.setDecidedAt(at); closeTokens(c); }
        else {
            boolean stageDone = "ANY".equals(st.getMode()) || st.getApprovers().stream().noneMatch(a -> "WAITING".equals(a.getStatus()));
            if (stageDone) {
                for (ApprovalCase.Approver a : st.getApprovers()) if ("WAITING".equals(a.getStatus())) { a.setStatus("SUPERSEDED"); a.setTokenHash(null); a.setTokenExpiresAt(null); }
                st.setStatus("APPROVED");
                if (c.getCurrentStage() == c.getStages().size() - 1) { c.setStatus("APPROVED"); c.setDecidedAt(at); closeTokens(c); }
                else { c.setCurrentStage(c.getCurrentStage() + 1); c.getStages().get(c.getCurrentStage()).setAskedAt(at); advanced = true; }
            }
        }
        save(c);
        ApprovalCase done = load(org, id);
        if (advanced) notifyStage(done, false);
        if ("APPROVED".equals(done.getStatus())) runOutcome(done, true);
        else if ("REJECTED".equals(done.getStatus())) runOutcome(done, false);
        return load(org, id);
    }

    private void closeTokens(ApprovalCase c) { for (ApprovalCase.Stage s : c.getStages()) for (ApprovalCase.Approver a : s.getApprovers()) { a.setTokenHash(null); a.setTokenExpiresAt(null); } }

    /** The module's handler runs once: the claim below can be won by one caller only. */
    private void runOutcome(ApprovalCase c, boolean approved) {
        var claim = mongo.updateFirst(Query.query(Criteria.where("_id").is(c.getId()).and("outcome").is(null)), new org.springframework.data.mongodb.core.query.Update().set("outcome", "RUNNING"), ApprovalCase.class, CASES);
        if (claim.getModifiedCount() == 0) return;
        String outcome;
        try { ApprovalHandler h = handlers.get(c.getModule()); if (approved) h.onApproved(c); else h.onRejected(c); outcome = approved ? "APPROVED_HANDLED" : "REJECTED_HANDLED"; }
        catch (RuntimeException e) { log.warn("approval handler {} failed: {}", c.getModule(), e.toString()); outcome = "HANDLER_FAILED: " + clip(e.getMessage(), 200); }
        mongo.updateFirst(Query.query(Criteria.where("_id").is(c.getId())), new org.springframework.data.mongodb.core.query.Update().set("outcome", outcome), ApprovalCase.class, CASES);
    }

    private void closeWithoutDecision(String org, ApprovalCase c, String status, String why) {
        c.setStatus(status); c.setDecidedAt(Instant.now()); event(c, "system", status, why); closeTokens(c);
        try { save(c); } catch (ApprovalException e) { return; }
        try { ApprovalHandler h = handlers.get(c.getModule()); if (h != null) h.onClosedWithoutDecision(c, why); } catch (RuntimeException e) { log.warn("approval handler {} failed: {}", c.getModule(), e.toString()); }
    }

    /** The platform closes a request because what it was about was replaced. */
    public ApprovalCase cancelBySystem(String org, String id, String reason) {
        ApprovalCase c = load(org, id);
        if (Set.of("PENDING", "NEEDS_CLARIFICATION").contains(c.getStatus())) closeWithoutDecision(org, c, "CANCELLED", reason);
        return load(org, id);
    }

    /** Best-effort note to one person (the requester hearing how their request ended, say). */
    public void tell(String org, String email, String subject, String text) {
        if (mail == null || email == null) return;
        try { mail.sendHtmlEmailForWorkspace(org, email, null, subject, "<p>" + esc(text) + "</p><p>Open Prowosma to see the details.</p>"); } catch (RuntimeException e) { log.warn("note failed: {}", e.toString()); }
    }

    /** The person who asked answers a request for clarification; the request goes back to the approvers. */
    public ApprovalCase respond(String org, String me, String id, String comment) {
        ApprovalCase c = load(org, id); String m = norm(me);
        if (!m.equals(c.getRequestedBy())) throw ApprovalException.forbidden("NOT_REQUESTER", "Only the person who asked can answer.");
        if (!"NEEDS_CLARIFICATION".equals(c.getStatus())) throw ApprovalException.conflict("NOT_WAITING_FOR_YOU", "Nothing is waiting for an answer.");
        if (comment == null || comment.trim().length() < 3) throw ApprovalException.invalid("Write your answer (at least 3 characters).");
        c.setStatus("PENDING"); event(c, m, "CLARIFIED", clip(comment, 500)); save(c);
        ApprovalCase done = load(org, id); notifyStage(done, false); return done;
    }

    public ApprovalCase cancel(String org, String me, String id, String reason) {
        ApprovalCase c = load(org, id); String m = norm(me);
        if (!m.equals(c.getRequestedBy()) && !isAdmin(org, m)) throw ApprovalException.forbidden("NOT_ALLOWED", "Only the person who asked, or an administrator, can cancel this.");
        if (!Set.of("PENDING", "NEEDS_CLARIFICATION").contains(c.getStatus())) throw ApprovalException.conflict("NOT_OPEN", "Only an open approval can be cancelled.");
        closeWithoutDecision(org, c, "CANCELLED", "Cancelled by " + m + (reason == null || reason.isBlank() ? "" : ": " + clip(reason, 300)));
        return load(org, id);
    }

    /** The module changed what is being approved: approvals so far no longer count and the first stage is asked again. */
    public ApprovalCase restart(String org, String actor, String id, String newVersion, List<Map<String, String>> newSummary, String why) {
        ApprovalCase c = load(org, id);
        if (!Set.of("PENDING", "NEEDS_CLARIFICATION").contains(c.getStatus())) throw ApprovalException.conflict("NOT_OPEN", "Only an open approval can be changed.");
        c.setVersion(newVersion); c.setSummary(new ArrayList<>());
        for (Map<String, String> row : newSummary) { Map<String, String> r = new LinkedHashMap<>(); r.put("label", clip(row.get("label"), 60)); r.put("value", clip(row.get("value"), 300)); c.getSummary().add(r); }
        for (ApprovalCase.Stage s : c.getStages()) { s.setStatus("WAITING"); s.setAskedAt(null); for (ApprovalCase.Approver a : s.getApprovers()) if (!Set.of("REVOKED").contains(a.getStatus())) { a.setStatus("WAITING"); a.setComment(null); a.setDecidedAt(null); a.setDecidedBy(null); a.setDecidedVia(null); a.setRemindedAt(null); a.setTokenHash(null); a.setTokenExpiresAt(null); } }
        c.setCurrentStage(0); c.getStages().get(0).setAskedAt(Instant.now()); c.setStatus("PENDING");
        event(c, norm(actor), "MODIFIED", why); save(c);
        ApprovalCase done = load(org, id); notifyStage(done, false); return done;
    }

    // ── people leaving, roles changing ───────────────────────────────────────
    /**
     * This person can no longer decide (they left, were deactivated or changed role): every open request that was waiting for them goes to their alternate,
     * their manager or an administrator instead. A request with nobody left who may decide is closed, not left waiting for no one.
     */
    public int reroute(String org, String person, String why) {
        String p = norm(person); int n = 0;
        Criteria open = Criteria.where("organizationId").is(org).and("status").in("PENDING", "NEEDS_CLARIFICATION").and("stages.approvers.email").is(p);
        for (ApprovalCase c : mongo.find(Query.query(open).limit(1000), ApprovalCase.class, CASES)) {
            boolean changed = false, nobody = false;
            for (int i = c.getCurrentStage(); i < c.getStages().size(); i++) {
                ApprovalCase.Stage st = c.getStages().get(i);
                for (ApprovalCase.Approver a : new ArrayList<>(st.getApprovers())) {
                    if (!p.equals(a.getEmail()) || !"WAITING".equals(a.getStatus())) continue;
                    a.setStatus("REVOKED"); a.setTokenHash(null); a.setTokenExpiresAt(null); changed = true;
                    List<String> ex = new ArrayList<>(); st.getApprovers().forEach(x -> ex.add(x.getEmail()));
                    c.getStages().forEach(s2 -> s2.getApprovers().forEach(x -> ex.add(x.getEmail())));
                    if (!c.isSelfApprovalAllowed() && c.getRequestedBy() != null) ex.add(c.getRequestedBy());
                    String rep = replacementFor(org, p, ex);
                    if (rep != null) { ApprovalCase.Approver na = new ApprovalCase.Approver(); na.setEmail(rep); na.setAddedBecause("Replaces " + p + " (" + why + ")"); st.getApprovers().add(na); event(c, "system", "REROUTED", p + " → " + rep + " (" + why + ")"); }
                    else event(c, "system", "REVOKED", p + " can no longer approve (" + why + ") and nobody else is eligible");
                }
                if (st.getApprovers().stream().noneMatch(x -> "WAITING".equals(x.getStatus()) || "APPROVED".equals(x.getStatus()))) nobody = true;
            }
            if (!changed) continue;
            try {
                if (nobody) { closeWithoutDecision(org, c, "CANCELLED", "Nobody eligible is left to decide (" + p + " " + why + ")"); }
                else { save(c); notifyStage(load(org, c.getId()), false); }
                n++;
            } catch (ApprovalException e) { /* changed meanwhile: the next sweep or decision re-checks */ }
        }
        ApprovalBridge br = bridge(); if (br != null) n += br.reroute(org, p, why);
        return n;
    }

    // ── reminders, escalation, expiry ────────────────────────────────────────
    @org.springframework.scheduling.annotation.Scheduled(cron = "0 20 * * * *")
    public void sweepHourly() { try { sweep(Instant.now()); } catch (RuntimeException e) { log.warn("approval sweep failed: {}", e.toString()); } }

    /** Expires what ran out, reminds approvers who haven't answered, and hands a request that has waited too long to the approver's alternate or an administrator. */
    public Map<String, Integer> sweep(Instant now) {
        int expired = 0, reminded = 0, escalated = 0;
        for (ApprovalCase c : mongo.find(Query.query(Criteria.where("status").is("PENDING")).limit(5000), ApprovalCase.class, CASES)) {
            String org = c.getOrganizationId();
            try {
                if (c.getExpiresAt() != null && now.isAfter(c.getExpiresAt())) { closeWithoutDecision(org, c, "EXPIRED", "Expired before anyone decided"); expired++; continue; }
                if (c.getCurrentStage() >= c.getStages().size()) continue;
                ApprovalCase.Stage st = c.getStages().get(c.getCurrentStage()); if (st.getAskedAt() == null) continue;
                boolean changed = false;
                if (c.getEscalateAfterHours() != null && c.getEscalateAfterHours() > 0 && now.isAfter(st.getAskedAt().plus(c.getEscalateAfterHours(), ChronoUnit.HOURS))) {
                    for (ApprovalCase.Approver a : new ArrayList<>(st.getApprovers())) {
                        if (!"WAITING".equals(a.getStatus()) || a.getAddedBecause() != null) continue;
                        List<String> ex = new ArrayList<>(); c.getStages().forEach(s2 -> s2.getApprovers().forEach(x -> ex.add(x.getEmail())));
                        if (!c.isSelfApprovalAllowed() && c.getRequestedBy() != null) ex.add(c.getRequestedBy());
                        String rep = replacementFor(org, a.getEmail(), ex);
                        if (rep == null) continue;
                        ApprovalCase.Approver na = new ApprovalCase.Approver(); na.setEmail(rep); na.setAddedBecause("Escalated: " + a.getEmail() + " didn't answer in " + c.getEscalateAfterHours() + " hours");
                        st.getApprovers().add(na); a.setAddedBecause("Escalated to " + rep);   // marks the original so they are not escalated again
                        event(c, "system", "ESCALATED", a.getEmail() + " → also " + rep); changed = true; escalated++;
                    }
                }
                if (c.getReminderAfterHours() != null && c.getReminderAfterHours() > 0 && now.isAfter(st.getAskedAt().plus(c.getReminderAfterHours(), ChronoUnit.HOURS)))
                    for (ApprovalCase.Approver a : st.getApprovers()) if ("WAITING".equals(a.getStatus()) && a.getRemindedAt() == null) { a.setRemindedAt(now); changed = true; reminded++; }
                if (changed) { save(c); ApprovalCase fresh = load(org, c.getId()); notifyStage(fresh, true); }
            } catch (ApprovalException e) { /* someone decided meanwhile */ }
        }
        ApprovalBridge br = bridge(); if (br != null) escalated += br.sweep(now);
        Map<String, Integer> r = new LinkedHashMap<>(); r.put("expired", expired); r.put("reminded", reminded); r.put("escalated", escalated); return r;
    }

    // ── e-mail and one-use links ─────────────────────────────────────────────
    private static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); }

    /** Best effort: a failed e-mail never blocks the approval, which is also in the person's inbox. Each approver gets their own one-use link (only its fingerprint is kept). */
    private void notifyStage(ApprovalCase c, boolean reminder) {
        if (mail == null || c.getCurrentStage() >= c.getStages().size()) return;
        try {
            ApprovalCase.Stage st = c.getStages().get(c.getCurrentStage());
            Instant expires = c.getExpiresAt() == null ? Instant.now().plus(14, ChronoUnit.DAYS) : c.getExpiresAt();
            for (ApprovalCase.Approver a : st.getApprovers()) {
                if (!"WAITING".equals(a.getStatus())) continue;
                if (reminder && a.getRemindedAt() == null) continue;
                byte[] raw = new byte[32]; random.nextBytes(raw);
                String tok = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
                var claim = mongo.updateFirst(Query.query(Criteria.where("_id").is(c.getId()).and("status").is("PENDING").and("stages." + c.getCurrentStage() + ".approvers.email").is(a.getEmail())),
                        new org.springframework.data.mongodb.core.query.Update().set("stages." + c.getCurrentStage() + ".approvers.$.tokenHash", SignatureRules.sha256(tok)).set("stages." + c.getCurrentStage() + ".approvers.$.tokenExpiresAt", expires), ApprovalCase.class, CASES);
                String link = claim.getModifiedCount() == 0 ? "" : "<p><a href=\"" + esc(frontendUrl.replaceAll("/+$", "")) + "/approval/" + tok + "\">Review and decide without signing in</a> (one use)</p>";
                String body = "<p>" + esc(c.getTitle()) + "</p>" + link + "<p>Or open My approvals in Prowosma.</p>";
                mail.sendHtmlEmailForWorkspace(c.getOrganizationId(), a.getEmail(), null, (reminder ? "Reminder, approval needed: " : "Approval needed: ") + c.getTitle(), body);
                String dl = activeDelegate(c.getOrganizationId(), a.getEmail());
                if (dl != null) mail.sendHtmlEmailForWorkspace(c.getOrganizationId(), dl, null, "Approval needed (covering for " + a.getEmail() + "): " + c.getTitle(), "<p>" + esc(c.getTitle()) + "</p><p>Open My approvals in Prowosma to decide as yourself.</p>");
            }
        } catch (RuntimeException e) { log.warn("approval e-mail failed: {}", e.toString()); }
    }

    private void notifyRequester(ApprovalCase c, String subject, String text) {
        if (mail == null || c.getRequestedBy() == null) return;
        try { mail.sendHtmlEmailForWorkspace(c.getOrganizationId(), c.getRequestedBy(), null, subject, "<p>" + esc(c.getTitle()) + "</p><p>" + esc(text) + "</p><p>Open My approvals in Prowosma to answer.</p>"); }
        catch (RuntimeException e) { log.warn("approval e-mail failed: {}", e.toString()); }
    }

    private ApprovalCase byToken(String tok) {
        if (tok == null || tok.length() < 20 || tok.length() > 80) throw ApprovalException.notFound();
        String hash = SignatureRules.sha256(tok);
        ApprovalCase c = mongo.findOne(Query.query(Criteria.where("status").is("PENDING").and("stages.approvers.tokenHash").is(hash)), ApprovalCase.class, CASES);
        if (c == null) throw ApprovalException.notFound();
        com.prowosma.backend.config.TenantGate.require(c.getOrganizationId());
        return c;
    }

    private ApprovalCase.Approver tokenApprover(ApprovalCase c, String tok) {
        String hash = SignatureRules.sha256(tok);
        if (c.getCurrentStage() >= c.getStages().size()) throw ApprovalException.notFound();
        for (ApprovalCase.Approver a : c.getStages().get(c.getCurrentStage()).getApprovers())
            if ("WAITING".equals(a.getStatus()) && hash.equals(a.getTokenHash()) && a.getTokenExpiresAt() != null && a.getTokenExpiresAt().isAfter(Instant.now()) && isMember(c.getOrganizationId(), a.getEmail())) return a;
        throw ApprovalException.notFound();
    }

    /** What someone with the link sees before deciding: the same summary, nothing more. */
    public Map<String, Object> linkView(String tok) {
        ApprovalCase c = byToken(tok); ApprovalCase.Approver a = tokenApprover(c, tok);
        Map<String, Object> m = item(c, a.getEmail(), a); m.put("approver", a.getEmail()); return m;
    }

    public Map<String, Object> linkDecide(String tok, String decision, String comment) {
        if (!"APPROVE".equalsIgnoreCase(decision) && !"REJECT".equalsIgnoreCase(decision)) throw ApprovalException.invalid("Choose approve or reject.");
        ApprovalCase c = byToken(tok); ApprovalCase.Approver a = tokenApprover(c, tok);
        ApprovalCase done = decide(c.getOrganizationId(), a.getEmail(), c.getId(), decision, comment, null, a.getEmail());
        return Map.of("status", done.getStatus());
    }
}
