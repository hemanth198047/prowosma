package com.prowosma.backend.aiaction;

import com.prowosma.backend.approvals.ApprovalCase;
import com.prowosma.backend.approvals.ApprovalException;
import com.prowosma.backend.approvals.ApprovalHub;
import com.prowosma.backend.crm.app.CrmContext;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Risk-based approval of actions an AI assistant proposes. Every proposal is classified (level 1 to 4) from the workspace's policy, shown to the people who must
 * decide with exactly what would change, approved through the central approval engine, and checked again immediately before it runs. An approval covers one exact
 * action on one exact version of each record: if either changes, nothing runs and a new proposal is needed. The AI is never a decider and cannot edit the policy.
 */
@Service
public class AiActionService {
    static final String SEND = "crm.lead.send_email";
    private static final Logger log = LoggerFactory.getLogger(AiActionService.class);
    static final String POLICY = "ai_action_policy", ACTIONS = "ai_actions";
    private final MongoTemplate mongo; private final ApprovalHub hub; private final CrmContext crm; private final com.prowosma.backend.crm.app.CrmAudit audit;

    private final com.prowosma.backend.crm.app.CrmEmailing emailing;
    public AiActionService(MongoTemplate mongo, @Lazy ApprovalHub hub, CrmContext crm, com.prowosma.backend.crm.app.CrmAudit audit, @Lazy com.prowosma.backend.crm.app.CrmEmailing emailing) { this.mongo = mongo; this.hub = hub; this.crm = crm; this.audit = audit; this.emailing = emailing; }

    /** Mongo doesn't allow dots in map keys. */
    static String enc(String key) { return key.replace('.', '~'); }

    // ── policy ───────────────────────────────────────────────────────────────
    public AiActionPolicy policy(String org) {
        AiActionPolicy p = mongo.findById(org, AiActionPolicy.class, POLICY);
        if (p == null) { p = new AiActionPolicy(); p.setId(org); }
        return p;
    }

    /** Only a workspace administrator can change this, and only a person: nothing in this service lets an AI or an approver edit it. */
    @SuppressWarnings("unchecked")
    public AiActionPolicy savePolicy(String org, String by, Map<String, Object> b) {
        if (!hub.isAdmin(org, by)) throw ApprovalException.forbidden("ADMIN_ONLY", "Only a workspace administrator can change the AI action policy.");
        AiActionPolicy p = policy(org);
        if (b.get("autoExecuteReadOnly") instanceof Boolean v) p.setAutoExecuteReadOnly(v);
        if (b.get("bulkLimit") instanceof Number n) { if (n.intValue() < 1 || n.intValue() > p.getBulkHardMax()) throw ApprovalException.invalid("The bulk limit is 1 to " + p.getBulkHardMax() + "."); p.setBulkLimit(n.intValue()); }
        if (b.get("expiryHours") instanceof Number n) { if (n.intValue() < 1 || n.intValue() > 24 * 30) throw ApprovalException.invalid("Expiry is 1 hour to 30 days."); p.setExpiryHours(n.intValue()); }
        if (b.get("escalateAfterHours") instanceof Number n) { if (n.intValue() < 1 || n.intValue() > 24 * 30) throw ApprovalException.invalid("Escalation is 1 hour to 30 days."); p.setEscalateAfterHours(n.intValue()); }
        if (b.get("actions") instanceof Map<?, ?> acts) {
            for (Map.Entry<?, ?> e : acts.entrySet()) {
                String key = String.valueOf(e.getKey());
                if (AiActionCatalog.prohibited(key)) throw ApprovalException.invalid(key + " is prohibited and can't be configured.");
                AiActionCatalog.Type t = AiActionCatalog.TYPES.get(key);
                if (t == null) throw ApprovalException.invalid("Unknown action type " + key + ".");
                if (!(e.getValue() instanceof Map<?, ?> r)) throw ApprovalException.invalid("Settings for " + key + " must be an object.");
                AiActionPolicy.Rule rule = p.getActions().getOrDefault(enc(key), new AiActionPolicy.Rule());
                if (r.containsKey("level")) {
                    if (r.get("level") == null) rule.setLevel(null);
                    else if (r.get("level") instanceof Number n && n.intValue() >= 1 && n.intValue() <= 4) {
                        if (!t.readOnly() && n.intValue() < 2) throw ApprovalException.invalid("An action that changes records can't be lower than level 2.");
                        rule.setLevel(n.intValue());
                    } else throw ApprovalException.invalid("The level is 1 to 4.");
                }
                if (r.get("enabled") instanceof Boolean v) rule.setEnabled(v);
                if (r.containsKey("monetaryThreshold")) {
                    Object v = r.get("monetaryThreshold");
                    if (v == null || String.valueOf(v).isBlank()) rule.setMonetaryThreshold(null);
                    else try { BigDecimal d = new BigDecimal(String.valueOf(v)); if (d.signum() < 0) throw new NumberFormatException(); rule.setMonetaryThreshold(d); } catch (NumberFormatException ex) { throw ApprovalException.invalid("The monetary threshold must be a number, zero or more."); }
                }
                if (r.get("authorityEmails") instanceof List<?> l) {
                    List<String> out = new ArrayList<>();
                    for (Object o : l) { String m = String.valueOf(o).trim().toLowerCase(Locale.ROOT); if (m.isEmpty()) continue; if (!hub.isMember(org, m)) throw ApprovalException.invalid(m + " isn't a member of this workspace."); if (!out.contains(m)) out.add(m); }
                    rule.setAuthorityEmails(out);
                }
                p.getActions().put(enc(key), rule);
            }
        }
        p.setUpdatedAt(Instant.now()); p.setUpdatedBy(by);
        Map<String, String> h = new LinkedHashMap<>(); h.put("at", Instant.now().toString()); h.put("by", by); h.put("change", clip(String.valueOf(b), 600)); p.getHistory().add(h);
        if (p.getHistory().size() > 200) p.setHistory(new ArrayList<>(p.getHistory().subList(p.getHistory().size() - 200, p.getHistory().size())));
        mongo.save(p, POLICY);
        return p;
    }

    /** The policy as the screen needs it: every action type with its effective level. */
    public Map<String, Object> policyView(String org) {
        AiActionPolicy p = policy(org); Map<String, Object> out = new LinkedHashMap<>();
        out.put("autoExecuteReadOnly", p.isAutoExecuteReadOnly()); out.put("bulkLimit", p.getBulkLimit()); out.put("bulkHardMax", p.getBulkHardMax()); out.put("expiryHours", p.getExpiryHours()); out.put("escalateAfterHours", p.getEscalateAfterHours());
        List<Map<String, Object>> types = new ArrayList<>();
        for (AiActionCatalog.Type t : AiActionCatalog.TYPES.values()) {
            AiActionPolicy.Rule r = p.getActions().get(enc(t.key())); Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", t.key()); m.put("title", t.title()); m.put("readOnly", t.readOnly()); m.put("reversible", t.reversible()); m.put("defaultLevel", t.defaultLevel());
            m.put("level", r != null && r.getLevel() != null ? r.getLevel() : t.defaultLevel()); m.put("enabled", r == null || r.isEnabled());
            m.put("monetaryThreshold", r == null ? null : r.getMonetaryThreshold()); m.put("authorityEmails", r == null ? List.of() : r.getAuthorityEmails());
            types.add(m);
        }
        out.put("actions", types); out.put("prohibited", new TreeSet<>(AiActionCatalog.PROHIBITED)); out.put("updatedAt", p.getUpdatedAt()); out.put("updatedBy", p.getUpdatedBy());
        return out;
    }

    // ── targets and values ───────────────────────────────────────────────────
    private record Target(String object, String id, CrmBase rec, String name) {
        Class<? extends CrmBase> cls() { return "LEAD".equals(object) ? CrmLead.class : CrmDeal.class; }
    }

    @SuppressWarnings("unchecked")
    private List<String> ids(Map<String, Object> params) {
        Object o = params.get("ids");
        if (o == null && params.get("id") != null) o = List.of(params.get("id"));
        if (!(o instanceof List<?> l) || l.isEmpty()) throw ApprovalException.invalid("Say which records the action is about.");
        LinkedHashSet<String> out = new LinkedHashSet<>(); for (Object x : l) if (x != null && !String.valueOf(x).isBlank()) out.add(String.valueOf(x).trim());
        return new ArrayList<>(out);
    }

    private Target load(String org, String object, String id) {
        Class<? extends CrmBase> cls = "LEAD".equals(object) ? CrmLead.class : CrmDeal.class;
        CrmBase r = mongo.findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(org).and("archived").is(false)), cls);
        if (r == null) throw ApprovalException.invalid("A record in this proposal doesn't exist in this workspace.");
        return new Target(object, id, r, r instanceof CrmLead l ? (l.getDisplayName() == null ? l.getId() : l.getDisplayName()) : ((CrmDeal) r).getName());
    }

    private Object[] value(String object, String field, Object raw) {
        String s = raw == null ? "" : String.valueOf(raw).trim();
        try {
            switch (field) {
                case "amount" -> { BigDecimal d = new BigDecimal(s); if (d.signum() < 0 || d.compareTo(new BigDecimal("1000000000000")) > 0) throw new NumberFormatException(); return new Object[]{d, d.stripTrailingZeros().toPlainString()}; }
                case "expectedCloseDate" -> { LocalDate d = LocalDate.parse(s); return new Object[]{d, d.toString()}; }
                case "nextStep", "jobTitle", "industry" -> { if (s.length() > 300) throw new IllegalArgumentException(); return new Object[]{s, s}; }
                case "notes", "description" -> { if (s.length() > 2000) throw new IllegalArgumentException(); return new Object[]{s, s}; }
                default -> throw new IllegalArgumentException();
            }
        } catch (RuntimeException e) { throw ApprovalException.invalid("The value for " + field + " isn't acceptable."); }
    }

    private static String shown(CrmBase rec, String field) {
        Object v = switch (field) {
            case "amount" -> ((CrmDeal) rec).getAmount(); case "expectedCloseDate" -> ((CrmDeal) rec).getExpectedCloseDate(); case "nextStep" -> ((CrmDeal) rec).getNextStep(); case "description" -> ((CrmDeal) rec).getDescription();
            case "notes" -> ((CrmLead) rec).getNotes(); case "jobTitle" -> ((CrmLead) rec).getJobTitle(); case "industry" -> ((CrmLead) rec).getIndustry(); default -> null; };
        return v == null ? "" : v instanceof BigDecimal d ? d.stripTrailingZeros().toPlainString() : String.valueOf(v);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> changes(AiActionCatalog.Type t, Map<String, Object> params) {
        if (!(params.get("changes") instanceof Map<?, ?> m) || m.isEmpty()) throw ApprovalException.invalid("Say what should change.");
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : m.entrySet()) {
            String f = String.valueOf(e.getKey());
            if (!t.fields().contains(f)) throw ApprovalException.invalid(f + " can't be changed by this kind of action.");
            out.put(f, value(t.object(), f, e.getValue())[1]);
        }
        return out;
    }

    // ── classification ───────────────────────────────────────────────────────
    private int levelFor(AiActionPolicy p, AiActionCatalog.Type t, Map<String, Object> changes, int count, List<Target> targets) {
        AiActionPolicy.Rule r = p.getActions().get(enc(t.key()));
        int level = r != null && r.getLevel() != null ? r.getLevel() : t.defaultLevel();
        if (!t.readOnly()) level = Math.max(level, 2);
        if (SEND.equals(t.key())) level = 4;   // sending to a person is never below two humans, whatever the policy says
        if (count > p.getBulkLimit()) level = Math.max(level, 3);
        if (r != null && r.getMonetaryThreshold() != null && changes != null && changes.get("amount") != null && new BigDecimal(String.valueOf(changes.get("amount"))).compareTo(r.getMonetaryThreshold()) >= 0) level = Math.max(level, 3);
        // the size of the CHANGE counts too: a small proposed amount can still move a big deal's value a lot
        if (r != null && r.getMonetaryThreshold() != null && changes != null && changes.get("amount") != null && targets != null) {
            BigDecimal next = new BigDecimal(String.valueOf(changes.get("amount")));
            for (Target tg : targets) if (tg.rec() instanceof CrmDeal d) {
                BigDecimal old = d.getAmount() == null ? BigDecimal.ZERO : d.getAmount();
                if (next.subtract(old).abs().compareTo(r.getMonetaryThreshold()) >= 0) { level = Math.max(level, 3); break; }
            }
        }
        return Math.min(level, 4);
    }

    private static String clip(String s, int n) { if (s == null) return ""; String t = s.trim(); return t.length() > n ? t.substring(0, n) : t; }

    private String hash(String type, Map<String, Object> params, List<Target> targets) {
        StringBuilder sb = new StringBuilder(type).append('|').append(canon(params));
        for (Target t : targets) sb.append('|').append(t.object()).append(':').append(t.id()).append(':').append(t.rec().getVersion());
        return SignatureRules.sha256(sb.toString());
    }
    @SuppressWarnings("unchecked")
    private static String canon(Object o) {
        if (o instanceof Map<?, ?> m) { StringBuilder sb = new StringBuilder("{"); new TreeMap<>((Map<String, Object>) m).forEach((k, v) -> sb.append(k).append('=').append(canon(v)).append(',')); return sb.append('}').toString(); }
        if (o instanceof List<?> l) { StringBuilder sb = new StringBuilder("["); for (Object x : l) sb.append(canon(x)).append(','); return sb.append(']').toString(); }
        return String.valueOf(o);
    }

    // ── propose ──────────────────────────────────────────────────────────────
    /** An AI assistant, acting for {@code requester}, proposes an action. The requester is always the signed-in person; nothing in the body can name anyone else. */
    @SuppressWarnings("unchecked")
    public AiAction propose(String org, String requester, Map<String, Object> body) {
        String me = requester == null ? "" : requester.trim().toLowerCase(Locale.ROOT);
        if (!hub.isMember(org, me)) throw ApprovalException.forbidden("NOT_A_MEMBER", "You aren't a member of this workspace.");
        String key = body.get("idempotencyKey") == null ? null : clip(String.valueOf(body.get("idempotencyKey")), 100);
        if (key != null && !key.isEmpty()) {
            AiAction again = mongo.findOne(Query.query(Criteria.where("organizationId").is(org).and("requestedBy").is(me).and("idempotencyKey").is(key)), AiAction.class, ACTIONS);
            if (again != null) return again;      // the same proposal sent twice is one proposal
        }
        String type = body.get("type") == null ? "" : String.valueOf(body.get("type")).trim();
        String why = clip(body.get("justification") == null ? "" : String.valueOf(body.get("justification")), 1000);
        Map<String, Object> params = body.get("params") instanceof Map<?, ?> m ? new LinkedHashMap<>((Map<String, Object>) m) : new LinkedHashMap<>();
        AiAction a = new AiAction(); a.setOrganizationId(org); a.setType(type); a.setRequestedBy(me); a.setJustification(why); a.setIdempotencyKey(key == null || key.isEmpty() ? null : key); a.setCreatedAt(Instant.now());

        AiActionCatalog.Type t = AiActionCatalog.TYPES.get(type);
        AiActionPolicy policy = policy(org); AiActionPolicy.Rule rule = t == null ? null : policy.getActions().get(enc(type));
        if (AiActionCatalog.prohibited(type)) return blocked(a, "BLOCKED", "This kind of action is prohibited and can never be run by an AI.");
        if (t == null) return blocked(a, "BLOCKED", "This kind of action isn't known, so it can't run automatically. A person can do it themselves.");
        if (rule != null && !rule.isEnabled()) return blocked(a, "BLOCKED", "Your administrators have switched this kind of action off.");
        if (!t.readOnly() && why.length() < 10) throw ApprovalException.invalid("Say why this change is proposed (at least 10 characters).");

        CrmContext.Ctx ctx = crm.forSubject(org, me);
        List<Target> targets = new ArrayList<>(); Map<String, Object> ch = null; List<String> idList = List.of();
        if (t.object() != null) {
            idList = ids(params);
            if (idList.size() > policy.getBulkHardMax()) return blocked(a, "BLOCKED", "More than " + policy.getBulkHardMax() + " records in one action is never allowed.");
            if ("crm.deal.bulk_update".equals(type) && idList.size() < 2) throw ApprovalException.invalid("A bulk action needs at least two records.");
            for (String id : idList) {
                Target tg = load(org, t.object(), id); targets.add(tg);
                CrmObject obj = "LEAD".equals(t.object()) ? CrmObject.LEAD : CrmObject.DEAL;
                if (!ctx.can(obj, t.readOnly() ? CrmAction.READ : CrmAction.UPDATE)) throw ApprovalException.forbidden("NO_PERMISSION", "You aren't allowed to " + (t.readOnly() ? "read" : "change") + " " + tg.name() + ".");
            }
        }
        if (SEND.equals(type)) {
            if (idList.size() != 1) throw ApprovalException.invalid("An e-mail goes to one lead at a time.");
            String tid = params.get("templateId") == null ? "" : String.valueOf(params.get("templateId")).trim();
            String ver = emailing.templateVersion(org, tid);
            if (ver == null) throw ApprovalException.invalid("That e-mail template doesn't exist.");
            params = new LinkedHashMap<>(params); params.put("templateId", tid); params.put("templateVersion", ver);
        } else if (!t.readOnly()) ch = changes(t, params);
        // keep only what's needed, in a fixed shape, so the same proposal always has the same fingerprint
        Map<String, Object> clean = new LinkedHashMap<>();
        if (t.object() != null) clean.put("ids", idList);
        if (ch != null) clean.put("changes", ch);
        if (SEND.equals(type)) { clean.put("templateId", params.get("templateId")); clean.put("templateVersion", params.get("templateVersion")); }
        if ("crm.draft.text".equals(type)) { String text = clip(params.get("text") == null ? "" : String.valueOf(params.get("text")), 4000); if (text.isEmpty()) throw ApprovalException.invalid("The draft is empty."); clean.put("text", text); }
        a.setParams(clean);
        int level = levelFor(policy, t, ch, targets.size(), targets);
        a.setLevel(level); a.setPayloadHash(hash(type, clean, targets)); a.setPreview(preview(t, a, targets, ch, level));
        event(a, me, "PROPOSED", "Level " + level);

        if (level == 1 && policy.isAutoExecuteReadOnly()) {
            mongo.insert(a, ACTIONS);
            return runReadOnly(a, ctx, targets);
        }
        a.setStatus("AWAITING_APPROVAL");
        mongo.insert(a, ACTIONS);
        try { openApproval(org, me, a, t, targets, rule, policy, modifier.get()); }
        catch (ApprovalException e) {
            setStatus(a.getId(), "BLOCKED", e.getMessage());
            throw e;
        }
        return mongo.findById(a.getId(), AiAction.class, ACTIONS);
    }

    private AiAction blocked(AiAction a, String status, String why) {
        a.setStatus(status); a.setStatusDetail(why); a.setLevel(0); event(a, "system", "BLOCKED", why);
        mongo.insert(a, ACTIONS);
        throw ApprovalException.forbidden("ACTION_BLOCKED", why + " (Recorded as " + a.getId() + ".)");
    }

    private Map<String, Object> preview(AiActionCatalog.Type t, AiAction a, List<Target> targets, Map<String, Object> ch, int level) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("action", t.title()); p.put("justification", a.getJustification()); p.put("level", level); p.put("reversible", t.reversible());
        List<Map<String, Object>> recs = new ArrayList<>(); List<Map<String, Object>> diff = new ArrayList<>();
        for (Target tg : targets) {
            recs.add(Map.of("type", tg.object(), "id", tg.id(), "name", String.valueOf(tg.name())));
            if (ch != null) for (Map.Entry<String, Object> e : ch.entrySet()) { Map<String, Object> d = new LinkedHashMap<>(); d.put("record", tg.name()); d.put("field", e.getKey()); d.put("from", shown(tg.rec(), e.getKey())); d.put("to", e.getValue()); diff.add(d); }
        }
        p.put("records", recs); p.put("changes", diff);
        if (SEND.equals(t.key())) {
            p.put("impact", "One e-mail would be sent to " + (targets.isEmpty() ? "the lead" : targets.get(0).name()) + ". It is only sent if they agreed to marketing and haven't opted out. This can't be undone.");
            return p;
        }
        p.put("impact", t.readOnly() ? "Nothing is changed." : targets.size() + " record" + (targets.size() == 1 ? "" : "s") + " would be changed" + (t.reversible() ? "; this can be undone while nobody else has changed them since." : "; this can't be undone."));
        return p;
    }

    private void openApproval(String org, String me, AiAction a, AiActionCatalog.Type t, List<Target> targets, AiActionPolicy.Rule rule, AiActionPolicy policy, String modifier) {
        ApprovalHub.Spec s = new ApprovalHub.Spec();
        s.org = org; s.module = "AI_ACTION"; s.type = a.getType(); s.sourceId = a.getId(); s.version = a.getPayloadHash(); s.requestedBy = me; s.proposedByAi = true;
        s.title = "AI proposal: " + t.title() + (targets.size() == 1 ? " (" + targets.get(0).name() + ")" : targets.size() > 1 ? " (" + targets.size() + " records)" : "");
        s.expiresInHours = policy.getExpiryHours(); s.escalateAfterHours = policy.getEscalateAfterHours(); s.reminderAfterHours = Math.max(1, policy.getEscalateAfterHours() / 2);
        s.summary.add(row("Level", "Level " + a.getLevel())); s.summary.add(row("Proposed action", t.title())); s.summary.add(row("Why", a.getJustification()));
        s.summary.add(row("Affects", String.join(", ", targets.stream().map(x -> String.valueOf(x.name())).limit(5).toList()) + (targets.size() > 5 ? " and " + (targets.size() - 5) + " more" : "")));
        @SuppressWarnings("unchecked") List<Map<String, Object>> diff = (List<Map<String, Object>>) a.getPreview().get("changes");
        int shown = 0; for (Map<String, Object> d : diff) { if (shown++ >= 4) break; s.summary.add(row("Change: " + d.get("record") + " · " + d.get("field"), "'" + d.get("from") + "' → '" + d.get("to") + "'")); }
        s.summary.add(row("Impact", String.valueOf(a.getPreview().get("impact")))); s.summary.add(row("Reversible", t.reversible() ? "Yes" : "No"));
        Set<String> exclude = new HashSet<>(); if (modifier != null && a.getLevel() >= 3) exclude.add(modifier);
        if (a.getLevel() == 2) {
            s.selfApprovalAllowed = true;          // level 2 is "confirm your own request": the person it is for, or the record's owner
            List<String> who = new ArrayList<>(); who.add(me);
            for (Target tg : targets) { String o = tg.rec().getOwnerEmail(); if (o != null && hub.isMember(org, o) && !who.contains(o.toLowerCase(Locale.ROOT))) who.add(o.toLowerCase(Locale.ROOT)); }
            s.stages.add(new ApprovalHub.StageSpec("Requester or record owner", "ANY", who));
        } else {
            List<String> first = authority(org, me, rule, exclude, a.getLevel() == 3);
            if (first.isEmpty()) throw ApprovalException.conflict("NO_ELIGIBLE_APPROVER", "Nobody eligible is available to approve this (the person asking can't approve a level " + a.getLevel() + " action).");
            s.stages.add(new ApprovalHub.StageSpec(a.getLevel() == 3 ? "Manager or designated authority" : "Specialist authority", "ANY", first));
            if (a.getLevel() == 4) {
                List<String> second = new ArrayList<>(hub.admins(org)); second.removeAll(first); second.remove(me); second.removeAll(exclude);
                if (second.isEmpty() && first.size() >= 2) { second = new ArrayList<>(List.of(first.get(first.size() - 1))); first = new ArrayList<>(first.subList(0, first.size() - 1)); s.stages.clear(); s.stages.add(new ApprovalHub.StageSpec("Specialist authority", "ANY", first)); }
                if (second.isEmpty()) throw ApprovalException.conflict("NO_ELIGIBLE_APPROVER", "A level 4 action needs two different approvers and only one is available.");
                s.stages.add(new ApprovalHub.StageSpec("Second approval", "ANY", second));
            }
        }
        ApprovalCase c = hub.create(s);
        mongo.updateFirst(Query.query(Criteria.where("_id").is(a.getId())), new Update().set("approvalId", c.getId()), AiAction.class, ACTIONS);
    }

    private List<String> authority(String org, String me, AiActionPolicy.Rule rule, Set<String> exclude, boolean preferManager) {
        List<List<String>> sources = new ArrayList<>();
        if (rule != null) sources.add(new ArrayList<>(rule.getAuthorityEmails()));
        if (preferManager) { String m = hub.managerOf(org, me); if (m != null) sources.add(new ArrayList<>(List.of(m))); }
        sources.add(new ArrayList<>(hub.admins(org)));
        for (List<String> src : sources) {      // the first source that still has an eligible person wins
            src.removeIf(e -> e.equalsIgnoreCase(me) || exclude.contains(e) || !hub.isMember(org, e));
            if (!src.isEmpty()) return src;
        }
        return new ArrayList<>();
    }
    private static Map<String, String> row(String l, String v) { Map<String, String> m = new LinkedHashMap<>(); m.put("label", l); m.put("value", v); return m; }

    private AiAction runReadOnly(AiAction a, CrmContext.Ctx ctx, List<Target> targets) {
        String result;
        if ("crm.draft.text".equals(a.getType())) result = String.valueOf(a.getParams().get("text"));
        else { CrmDeal d = (CrmDeal) targets.get(0).rec(); result = d.getName() + ": " + (d.getAmount() == null ? "no amount" : d.getAmount().toPlainString() + " " + (d.getCurrency() == null ? "" : d.getCurrency())) + ", status " + d.getStatus() + (d.getExpectedCloseDate() == null ? "" : ", expected close " + d.getExpectedCloseDate()) + (d.getNextStep() == null ? "" : ", next step: " + d.getNextStep()); }
        mongo.updateFirst(Query.query(Criteria.where("_id").is(a.getId())), new Update().set("status", "EXECUTED").set("executedAt", Instant.now()).set("result", result).push("history", hist("system", "EXECUTED", "Read-only, run within " + ctx.email() + "'s own rights")), AiAction.class, ACTIONS);
        return mongo.findById(a.getId(), AiAction.class, ACTIONS);
    }

    // ── reading ──────────────────────────────────────────────────────────────
    public List<AiAction> list(String org, String me) {
        boolean admin = hub.isAdmin(org, me);
        Criteria c = Criteria.where("organizationId").is(org); if (!admin) c = c.and("requestedBy").is(me.toLowerCase(Locale.ROOT));
        return mongo.find(Query.query(c).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), AiAction.class, ACTIONS);
    }

    public AiAction get(String org, String me, String id) {
        AiAction a = mongo.findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(org)), AiAction.class, ACTIONS);
        if (a == null) throw ApprovalException.notFound();
        String m = me.toLowerCase(Locale.ROOT); boolean involved = m.equals(a.getRequestedBy()) || hub.isAdmin(org, m);
        if (!involved && a.getApprovalId() != null) { try { hub.detail(org, m, a.getApprovalId()); involved = true; } catch (ApprovalException e) { /* not an approver either */ } }
        if (!involved) throw ApprovalException.notFound();
        return a;
    }

    // ── what the approval engine asks ────────────────────────────────────────
    /** The fingerprint of the action as it would run now. A different value than the approved one means something changed after approval was asked for. */
    public String currentHash(String org, String actionId) {
        AiAction a = mongo.findOne(Query.query(Criteria.where("_id").is(actionId).and("organizationId").is(org)), AiAction.class, ACTIONS);
        if (a == null) return "MISSING";
        AiActionCatalog.Type t = AiActionCatalog.TYPES.get(a.getType()); if (t == null) return "MISSING";
        try {
            List<Target> targets = new ArrayList<>();
            if (t.object() != null) for (Object id : (List<?>) a.getParams().get("ids")) targets.add(load(org, t.object(), String.valueOf(id)));
            return hash(a.getType(), a.getParams(), targets);
        } catch (RuntimeException e) { return "MISSING"; }
    }

    void closed(ApprovalCase c, String status, String why) {
        setStatus(c.getSourceId(), status, clip(why, 300));
        AiAction a = mongo.findById(c.getSourceId(), AiAction.class, ACTIONS);
        if (a != null) hub.tell(c.getOrganizationId(), a.getRequestedBy(), "AI proposal " + status.toLowerCase(Locale.ROOT).replace('_', ' ') + ": " + c.getTitle(), clip(why, 300));
    }

    private void setStatus(String id, String status, String detail) {
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").in("AWAITING_APPROVAL", "PROPOSED")), new Update().set("status", status).set("statusDetail", detail).push("history", hist("system", status, detail)), AiAction.class, ACTIONS);
    }

    private static Map<String, String> hist(String who, String what, String detail) { Map<String, String> h = new LinkedHashMap<>(); h.put("at", Instant.now().toString()); h.put("actor", who); h.put("action", what); h.put("detail", detail == null ? "" : clip(detail, 400)); return h; }
    private static void event(AiAction a, String who, String what, String detail) { a.getHistory().add(hist(who, what, detail)); }

    // ── execution ────────────────────────────────────────────────────────────
    /** Runs an approved action. Checks everything again first; only one caller can ever claim it. */
    @SuppressWarnings("unchecked")
    public void execute(String org, String actionId) {
        var claim = mongo.updateFirst(Query.query(Criteria.where("_id").is(actionId).and("organizationId").is(org).and("status").is("AWAITING_APPROVAL")), new Update().set("status", "EXECUTING").push("history", hist("system", "EXECUTING", "Approved; checking again before running")), AiAction.class, ACTIONS);
        if (claim.getModifiedCount() == 0) return;     // already run, or no longer waiting
        AiAction a = mongo.findById(actionId, AiAction.class, ACTIONS);
        AiActionCatalog.Type t = AiActionCatalog.TYPES.get(a.getType());
        try {
            if (t == null || AiActionCatalog.prohibited(a.getType())) { finish(a, "BLOCKED_POLICY", "This kind of action is no longer allowed."); return; }
            AiActionPolicy policy = policy(org); AiActionPolicy.Rule rule = policy.getActions().get(enc(a.getType()));
            if (rule != null && !rule.isEnabled()) { finish(a, "BLOCKED_POLICY", "The policy now switches this kind of action off."); return; }
            List<Target> targets = new ArrayList<>(); for (String id : (List<String>) a.getParams().get("ids")) targets.add(load(org, t.object(), id));
            Map<String, Object> ch = (Map<String, Object>) a.getParams().get("changes");
            if (levelFor(policy, t, ch, targets.size(), targets) > a.getLevel()) { finish(a, "BLOCKED_POLICY", "The policy now treats this as a higher-risk action than the one that was approved. Propose it again."); return; }
            CrmContext.Ctx ctx;
            try { ctx = crm.forSubject(org, a.getRequestedBy()); } catch (RuntimeException e) { finish(a, "BLOCKED_PERMISSION", "The person who asked no longer has access."); return; }
            CrmObject obj = "LEAD".equals(t.object()) ? CrmObject.LEAD : CrmObject.DEAL;
            if (!ctx.can(obj, CrmAction.UPDATE)) { finish(a, "BLOCKED_PERMISSION", "The person who asked is no longer allowed to make this change."); return; }
            if (!hash(a.getType(), a.getParams(), targets).equals(a.getPayloadHash())) { finish(a, "BLOCKED_CHANGED", "A record changed after approval, so nothing was done. A new proposal needs a new approval."); return; }
            if (SEND.equals(a.getType())) {
                String tid = String.valueOf(a.getParams().get("templateId"));
                String ver = emailing.templateVersion(org, tid);
                if (ver == null) { finish(a, "BLOCKED_CHANGED", "The e-mail template is gone, so nothing was sent."); return; }
                if (!ver.equals(String.valueOf(a.getParams().get("templateVersion")))) { finish(a, "BLOCKED_CHANGED", "The e-mail template was edited after approval, so nothing was sent. A new proposal needs a new approval."); return; }
                String out = emailing.sendToRecord(ctx, tid, "LEAD", targets.get(0).id(), "ai-action:" + actionId);
                if (!out.startsWith("e-mailed")) { finish(a, "BLOCKED_POLICY", "Nothing was sent: " + out); return; }
                mongo.updateFirst(Query.query(Criteria.where("_id").is(actionId)), new Update().set("status", "EXECUTED").set("executedAt", Instant.now()).set("result", out).push("history", hist("system", "EXECUTED", out)), AiAction.class, ACTIONS);
                audit.record(ctx, "UPDATE", "AI_ACTION", targets.get(0).id(), Map.of("by AI action " + a.getId(), Arrays.asList(null, a.getType())), a.getJustification());
                hub.tell(org, a.getRequestedBy(), "AI proposal done: " + t.title(), out);
                return;
            }
            List<Map<String, Object>> done = new ArrayList<>();
            for (Target tg : targets) {
                Update u = new Update(); Map<String, Object> prev = new LinkedHashMap<>();
                for (Map.Entry<String, Object> e : ch.entrySet()) { prev.put(e.getKey(), shown(tg.rec(), e.getKey())); u.set(e.getKey(), value(t.object(), e.getKey(), e.getValue())[0]); }
                u.set("updatedAt", Instant.now()).set("updatedBy", "ai-action:" + a.getRequestedBy()).inc("version", 1);
                var res = mongo.updateFirst(Query.query(Criteria.where("_id").is(tg.id()).and("organizationId").is(org).and("version").is(tg.rec().getVersion())), u, tg.cls());
                if (res.getModifiedCount() == 0) { restore(org, t, done); finish(a, "FAILED", "A record changed while the action was running; what had been done was put back."); return; }
                Map<String, Object> ap = new LinkedHashMap<>(); ap.put("id", tg.id()); ap.put("type", tg.object()); ap.put("name", tg.name()); ap.put("versionBefore", tg.rec().getVersion()); ap.put("versionAfter", tg.rec().getVersion() + 1); ap.put("previous", prev); done.add(ap);
            }
            mongo.updateFirst(Query.query(Criteria.where("_id").is(actionId)), new Update().set("applied", done).set("status", "EXECUTED").set("executedAt", Instant.now()).set("result", done.size() + " record(s) changed").push("history", hist("system", "EXECUTED", done.size() + " record(s) changed")), AiAction.class, ACTIONS);
            for (Map<String, Object> d : done) audit.record(ctx, "UPDATE", "AI_ACTION", String.valueOf(d.get("id")), Map.of("by AI action " + a.getId(), Arrays.asList(null, a.getType())), a.getJustification());
            hub.tell(org, a.getRequestedBy(), "AI proposal done: " + t.title(), done.size() + " record(s) changed.");
        } catch (RuntimeException e) {
            log.warn("AI action {} failed: {}", actionId, e.toString());
            finish(a, "FAILED", "It could not be done: " + clip(e.getMessage(), 200));
        }
    }

    private void finish(AiAction a, String status, String detail) {
        mongo.updateFirst(Query.query(Criteria.where("_id").is(a.getId())), new Update().set("status", status).set("statusDetail", detail).push("history", hist("system", status, detail)), AiAction.class, ACTIONS);
        hub.tell(a.getOrganizationId(), a.getRequestedBy(), "AI proposal " + status.toLowerCase(Locale.ROOT).replace('_', ' '), detail);
    }

    /** Puts back what an action changed, but only on records nobody has touched since. Returns how many couldn't be put back. */
    @SuppressWarnings("unchecked")
    private int restore(String org, AiActionCatalog.Type t, List<Map<String, Object>> applied) {
        int skipped = 0;
        for (Map<String, Object> d : applied) {
            String object = String.valueOf(d.get("type")); Update u = new Update(); Class<? extends CrmBase> cls = "LEAD".equals(object) ? CrmLead.class : CrmDeal.class;
            for (Map.Entry<String, Object> e : ((Map<String, Object>) d.get("previous")).entrySet()) {
                String raw = String.valueOf(e.getValue());
                if (raw.isEmpty()) u.unset(e.getKey()); else u.set(e.getKey(), value(object, e.getKey(), raw)[0]);
            }
            u.set("updatedAt", Instant.now()).inc("version", 1);
            var res = mongo.updateFirst(Query.query(Criteria.where("_id").is(d.get("id")).and("organizationId").is(org).and("version").is(((Number) d.get("versionAfter")).longValue())), u, cls);
            if (res.getModifiedCount() == 0) skipped++;
        }
        return skipped;
    }

    // ── people acting on proposals ───────────────────────────────────────────
    public AiAction cancel(String org, String me, String id, String reason) {
        AiAction a = get(org, me, id);
        if (a.getApprovalId() == null) throw ApprovalException.conflict("NOT_OPEN", "Nothing is waiting on this proposal.");
        hub.cancel(org, me, a.getApprovalId(), reason);
        return get(org, me, id);
    }

    /** The requester, or the approver who is looking at it, changes what is proposed. That is a different action, so the old approval is closed and the new one asks again. */
    public AiAction modify(String org, String me, String id, Map<String, Object> newParams, String note) {
        AiAction old = get(org, me, id); String m = me.toLowerCase(Locale.ROOT);
        if (!"AWAITING_APPROVAL".equals(old.getStatus())) throw ApprovalException.conflict("NOT_OPEN", "Only a proposal that is waiting can be changed.");
        ApprovalCase c = hub.detail(org, m, old.getApprovalId());
        boolean approver = c.getStages().stream().anyMatch(s -> s.getApprovers().stream().anyMatch(x -> m.equals(x.getEmail())));
        if (!m.equals(old.getRequestedBy()) && !approver) throw ApprovalException.forbidden("NOT_ALLOWED", "Only the person it is for, or one of its approvers, can change it.");
        Map<String, Object> body = new LinkedHashMap<>(); body.put("type", old.getType()); body.put("justification", old.getJustification() + (note == null || note.isBlank() ? "" : " | Changed by " + m + ": " + clip(note, 300)));
        Map<String, Object> merged = new LinkedHashMap<>(old.getParams()); if (newParams != null) merged.putAll(newParams); body.put("params", merged);
        hub.cancelBySystem(org, old.getApprovalId(), "Replaced by a changed proposal (" + m + ")");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "SUPERSEDED").set("statusDetail", "Changed by " + m).push("history", hist(m, "SUPERSEDED", "Changed; a new approval is needed")), AiAction.class, ACTIONS);
        AiAction fresh = propose(org, old.getRequestedBy(), body, m);
        mongo.updateFirst(Query.query(Criteria.where("_id").is(fresh.getId())), new Update().set("supersedes", id).set("modifiedBy", m), AiAction.class, ACTIONS);
        return mongo.findById(fresh.getId(), AiAction.class, ACTIONS);
    }

    private AiAction propose(String org, String requester, Map<String, Object> body, String modifier) {
        // a modified proposal is judged like a new one; the person who changed it can't be the one who approves the change at level 3 and 4
        this.modifier.set(modifier);
        try { return propose(org, requester, body); } finally { this.modifier.remove(); }
    }
    private final ThreadLocal<String> modifier = new ThreadLocal<>();

    /** Puts the records back as they were, if nobody has changed them since. */
    public AiAction rollback(String org, String me, String id) {
        AiAction a = get(org, me, id); String m = me.toLowerCase(Locale.ROOT);
        if (!m.equals(a.getRequestedBy()) && !hub.isAdmin(org, m)) throw ApprovalException.forbidden("NOT_ALLOWED", "Only the person it was for, or an administrator, can undo it.");
        if (!"EXECUTED".equals(a.getStatus()) || a.getApplied().isEmpty()) throw ApprovalException.conflict("NOT_UNDOABLE", "Only a change that has been made can be undone.");
        AiActionCatalog.Type t = AiActionCatalog.TYPES.get(a.getType());
        for (Map<String, Object> d : a.getApplied()) {
            Class<? extends CrmBase> cls = "LEAD".equals(d.get("type")) ? CrmLead.class : CrmDeal.class;
            CrmBase cur = mongo.findOne(Query.query(Criteria.where("_id").is(d.get("id")).and("organizationId").is(org)), cls);
            if (cur == null || cur.getVersion() == null || cur.getVersion() != ((Number) d.get("versionAfter")).longValue())
                throw ApprovalException.conflict("CHANGED_SINCE", "Somebody has changed " + d.get("name") + " since, so this can't be undone automatically.");
        }
        var claim = mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is("EXECUTED")), new Update().set("status", "ROLLED_BACK").set("rolledBackAt", Instant.now()).set("rolledBackBy", m).push("history", hist(m, "ROLLED_BACK", "Undone")), AiAction.class, ACTIONS);
        if (claim.getModifiedCount() == 0) throw ApprovalException.conflict("NOT_UNDOABLE", "Someone has just undone it.");
        int skipped = restore(org, t, a.getApplied());
        if (skipped > 0) mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("statusDetail", skipped + " record(s) changed while undoing and were left alone"), AiAction.class, ACTIONS);
        return get(org, me, id);
    }
}
