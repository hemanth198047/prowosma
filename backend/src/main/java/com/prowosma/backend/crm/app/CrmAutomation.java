package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import com.prowosma.backend.repository.TeamMemberRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Rules of the form "when this happens and these conditions hold, do that". Rules are written by admins; {@link #fire} is called by the
 * lead, deal and ticket services after the person's own change has been saved. A rule can never make that change fail or roll back: errors
 * are caught and recorded in the run log. Actions only touch tags, owner and follow-up activities, none of which raise events, so rules
 * cannot trigger each other in a loop.
 */
@Service
public class CrmAutomation {
    private static final Logger log = LoggerFactory.getLogger(CrmAutomation.class);
    static final Set<String> FIELDS = Set.of("name", "enabled", "event", "conditions", "actions");
    private static final Map<String, Class<? extends CrmBase>> TARGET = Map.of("LEAD", CrmLead.class, "DEAL", CrmDeal.class, "TICKET", CrmTicket.class);

    private final CrmStore store;
    private final CrmAudit audit;
    private final TeamMemberRepository members;

    private CrmWebhooks webhooks;

    public CrmAutomation(CrmStore store, CrmAudit audit, TeamMemberRepository members) { this.store = store; this.audit = audit; this.members = members; }

    /** Optional: when present, every event that can trigger a rule is also offered to the workspace's webhooks. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setWebhooks(CrmWebhooks webhooks) { this.webhooks = webhooks; }

    // ── administration ───────────────────────────────────────────────────────
    public List<CrmAutomationRule> rules(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        return store.mongo().find(new Query(Criteria.where("organizationId").is(ctx.org()).and("archived").is(false)).with(Sort.by("createdAt")), CrmAutomationRule.class);
    }

    public CrmAutomationRule create(CrmContext.Ctx ctx, Map<String, Object> body) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        CrmAutomationRule r = store.create(CrmAutomationRule.class, body, FIELDS);
        check(r);
        if (store.mongo().count(Query.query(Criteria.where("organizationId").is(ctx.org()).and("archived").is(false)), CrmAutomationRule.class) >= 50) throw CrmException.conflict("TOO_MANY", "A workspace can have 50 automation rules. Remove one first.");
        CrmAutomationRule saved = store.insert(r, ctx, CrmObject.SETTINGS);
        audit.record(ctx, "CREATE", "AUTOMATION", saved.getId(), Map.of("name", Arrays.asList(null, saved.getName()), "event", Arrays.asList(null, saved.getEvent())), null);
        return saved;
    }

    public CrmAutomationRule update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        CrmAutomationRule r = store.load(CrmAutomationRule.class, ctx, CrmObject.SETTINGS, CrmAction.CONFIGURE, id, "rule");
        Map<String, Object> changes = store.patch(r, body, FIELDS);
        check(r);
        CrmAutomationRule saved = store.save(r, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "AUTOMATION", id, changes, null);
        return saved;
    }

    public void remove(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        CrmAutomationRule r = store.load(CrmAutomationRule.class, ctx, CrmObject.SETTINGS, CrmAction.CONFIGURE, id, "rule");
        r.setArchived(true); r.setEnabled(false); r.setArchivedAt(Instant.now());
        store.save(r, ctx, null);
        audit.record(ctx, "ARCHIVE", "AUTOMATION", id, Map.of("archived", Arrays.asList(false, true)), null);
    }

    public List<CrmAutomationRun> runs(CrmContext.Ctx ctx, String ruleId) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        Criteria c = Criteria.where("organizationId").is(ctx.org());
        if (ruleId != null && !ruleId.isBlank()) c = c.and("ruleId").is(ruleId);
        return store.mongo().find(new Query(c).with(Sort.by(Sort.Direction.DESC, "at")).limit(100), CrmAutomationRun.class);
    }

    private void check(CrmAutomationRule r) {
        List<RuleEngine.Condition> conds = r.getConditions() == null ? List.of() : r.getConditions().stream().map(c -> new RuleEngine.Condition(c.getField(), c.getOp(), c.getValue())).toList();
        List<RuleEngine.Action> acts = r.getActions() == null ? List.of() : r.getActions().stream().map(a -> new RuleEngine.Action(a.getType(), a.getParams())).toList();
        List<String> problems = RuleEngine.validate(r.getName(), r.getEvent(), conds, acts);
        // an action must make sense for the thing the event is about
        if (r.getEvent() != null && r.getEvent().startsWith("TICKET") && r.getActions() != null) for (CrmAutomationRule.Act a : r.getActions()) if ("CREATE_FOLLOW_UP".equals(a.getType())) problems.add("A follow-up is attached to a company, lead or deal, so it can't be created from a ticket event.");
        if (!problems.isEmpty()) throw CrmException.invalid(String.join(" ", problems));
        r.setName(r.getName().trim());
    }

    // ── running ──────────────────────────────────────────────────────────────
    /** Called after a lead, deal or ticket was saved. Never throws. */
    public void fire(CrmContext.Ctx ctx, String event, String recordType, String recordId, Object record) {
        if (webhooks != null) { try { webhooks.dispatch(ctx, event, recordType, recordId, store.facts(record)); } catch (RuntimeException e) { log.warn("CRM webhook dispatch failed for {}: {}", event, e.toString()); } }
        try {
            List<CrmAutomationRule> rules = store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org()).and("event").is(event).and("enabled").is(true).and("archived").is(false)).limit(100), CrmAutomationRule.class);
            if (rules.isEmpty()) return;
            Map<String, Object> facts = store.facts(record);
            for (CrmAutomationRule rule : rules) {
                List<RuleEngine.Condition> conds = rule.getConditions().stream().map(c -> new RuleEngine.Condition(c.getField(), c.getOp(), c.getValue())).toList();
                if (!RuleEngine.matches(conds, facts)) continue;
                runRule(ctx, rule, event, recordType, recordId, facts);
            }
        } catch (RuntimeException e) {
            log.warn("CRM automation could not run for {} {}: {}", event, recordId, e.toString());
        }
    }

    // ── scheduled triggers ───────────────────────────────────────────────────
    private static final int SCHEDULED_BATCH = 500, REPEAT_AFTER_DAYS = 30;

    /** Every night: open leads and deals with no activity for a while raise LEAD_INACTIVE / DEAL_INACTIVE. A rule fires at most once per record every 30 days. */
    @org.springframework.scheduling.annotation.Scheduled(cron = "0 40 3 * * *")
    public void runScheduled() {
        try {
            Set<String> orgs = new LinkedHashSet<>();
            for (CrmAutomationRule r : store.mongo().find(Query.query(Criteria.where("event").in(RuleEngine.SCHEDULED_EVENTS).and("enabled").is(true).and("archived").is(false)), CrmAutomationRule.class)) orgs.add(r.getOrganizationId());
            for (String org : orgs) { try { runScheduledFor(new CrmContext.Ctx(org, "system", CrmRole.CRM_ADMIN), Instant.now()); } catch (RuntimeException e) { log.warn("CRM scheduled rules failed for a workspace: {}", e.toString()); } }
        } catch (RuntimeException e) { log.warn("CRM scheduled rules could not run: {}", e.toString()); }
    }

    /** One workspace; returns how many rule runs happened. Public so it can be run and tested without waiting for the night job. */
    public int runScheduledFor(CrmContext.Ctx sys, Instant now) {
        int runs = 0;
        for (String event : RuleEngine.SCHEDULED_EVENTS) {
            List<CrmAutomationRule> rules = store.mongo().find(Query.query(Criteria.where("organizationId").is(sys.org()).and("event").is(event).and("enabled").is(true).and("archived").is(false)).limit(100), CrmAutomationRule.class);
            if (rules.isEmpty()) continue;
            boolean lead = "LEAD_INACTIVE".equals(event);
            Criteria open = Criteria.where("organizationId").is(sys.org()).and("archived").is(false);
            open = lead ? open.and("status").nin("DISQUALIFIED", "CONVERTED") : open.and("status").is("OPEN");
            List<CrmBase> records = new ArrayList<>();
            if (lead) records.addAll(store.mongo().find(new Query(open).limit(SCHEDULED_BATCH), CrmLead.class)); else records.addAll(store.mongo().find(new Query(open).limit(SCHEDULED_BATCH), CrmDeal.class));
            for (CrmBase rec : records) {
                Instant last = rec instanceof CrmLead l && l.getLastActivityAt() != null ? l.getLastActivityAt() : rec.getUpdatedAt() != null ? rec.getUpdatedAt() : rec.getCreatedAt();
                if (last == null) continue;
                Map<String, Object> facts = new LinkedHashMap<>(store.facts(rec));
                facts.put("daysInactive", ChronoUnit.DAYS.between(last, now));
                for (CrmAutomationRule rule : rules) {
                    List<RuleEngine.Condition> conds = rule.getConditions().stream().map(c -> new RuleEngine.Condition(c.getField(), c.getOp(), c.getValue())).toList();
                    if (!RuleEngine.matches(conds, facts)) continue;
                    boolean recent = store.mongo().exists(Query.query(Criteria.where("organizationId").is(sys.org()).and("ruleId").is(rule.getId()).and("recordId").is(rec.getId()).and("at").gt(now.minus(REPEAT_AFTER_DAYS, ChronoUnit.DAYS))), CrmAutomationRun.class);
                    if (recent) continue;
                    runRule(sys, rule, event, lead ? "LEAD" : "DEAL", rec.getId(), facts); runs++;
                }
            }
        }
        return runs;
    }

    private void runRule(CrmContext.Ctx ctx, CrmAutomationRule rule, String event, String recordType, String recordId, Map<String, Object> facts) {
        List<String> done = new ArrayList<>(), failed = new ArrayList<>();
        for (CrmAutomationRule.Act a : rule.getActions()) {
            try { done.add(act(ctx, a, recordType, recordId, facts)); }
            catch (CrmException e) { failed.add(a.getType() + ": " + e.getMessage()); }
            catch (RuntimeException e) { failed.add(a.getType() + ": could not be done"); log.warn("CRM automation action {} failed: {}", a.getType(), e.toString()); }
        }
        CrmAutomationRun run = new CrmAutomationRun();
        run.setOrganizationId(ctx.org()); run.setRuleId(rule.getId()); run.setRuleName(rule.getName()); run.setEvent(event);
        run.setRecordType(recordType); run.setRecordId(recordId); run.setActor(ctx.email()); run.setAt(Instant.now());
        run.setStatus(failed.isEmpty() ? "DONE" : done.isEmpty() ? "FAILED" : "PARTIAL");
        run.setMessage(String.join("; ", done) + (failed.isEmpty() ? "" : (done.isEmpty() ? "" : " | ") + String.join("; ", failed)));
        store.mongo().insert(run);
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(rule.getId()).and("organizationId").is(ctx.org())), new Update().set("lastRunAt", run.getAt()), CrmAutomationRule.class);
    }

    private com.prowosma.backend.service.EmailService mail;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setMail(com.prowosma.backend.service.EmailService mail) { this.mail = mail; }

    private static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }

    /** Runs one action outside a rule (used by marketing journeys). Same checks and same limits as a rule's action. */
    public String perform(CrmContext.Ctx ctx, CrmAutomationRule.Act a, String recordType, String recordId, Map<String, Object> facts) { return act(ctx, a, recordType, recordId, facts); }

    private String act(CrmContext.Ctx ctx, CrmAutomationRule.Act a, String recordType, String recordId, Map<String, Object> facts) {
        Map<String, String> p = a.getParams() == null ? Map.of() : a.getParams();
        switch (a.getType()) {
            case "ADD_TAG" -> {
                Class<? extends CrmBase> cls = TARGET.get(recordType);
                if (cls == null) throw CrmException.invalid("Can't tag a " + recordType.toLowerCase(Locale.ROOT) + ".");
                store.mongo().updateFirst(Query.query(Criteria.where("_id").is(recordId).and("organizationId").is(ctx.org())), new Update().addToSet("tags", p.get("tag").trim()), cls);
                return "added tag \"" + p.get("tag").trim() + "\"";
            }
            case "ASSIGN_OWNER" -> {
                Class<? extends CrmBase> cls = TARGET.get(recordType);
                String owner = CrmNormalize.email(p.get("ownerEmail"));
                if (cls == null) throw CrmException.invalid("Can't assign a " + recordType.toLowerCase(Locale.ROOT) + ".");
                if (members.findAllByEmailAndOrganizationId(owner, ctx.org()).isEmpty()) throw CrmException.invalid(owner + " isn't a member of this workspace.");
                store.mongo().updateFirst(Query.query(Criteria.where("_id").is(recordId).and("organizationId").is(ctx.org())), new Update().set("ownerEmail", owner), cls);
                return "assigned to " + owner;
            }
            case "CREATE_FOLLOW_UP" -> {
                String link = recordType + ":" + recordId;
                if (!CrmTimeline.CLASSES.containsKey(recordType)) {
                    Object company = facts.get("companyId");
                    if (company == null) throw CrmException.invalid("There is no company to attach the follow-up to.");
                    link = "COMPANY:" + company;
                }
                CrmActivity act = new CrmActivity();
                act.setOrganizationId(ctx.org()); act.setType("FOLLOW_UP"); act.setSubject(p.get("subject").trim()); act.setStatus("PLANNED"); act.setSource("AUTOMATION");
                act.setDueAt(Instant.now().plus(RuleEngine.days(p.get("dueInDays")), ChronoUnit.DAYS));
                act.setLinks(new ArrayList<>(List.of(link)));
                Object owner = facts.get("ownerEmail");
                act.setOwnerEmail(owner == null ? ctx.email() : String.valueOf(owner)); act.setCreatedBy("automation"); act.setUpdatedBy("automation");
                act.setCreatedAt(Instant.now()); act.setUpdatedAt(act.getCreatedAt());
                store.mongo().insert(act);
                return "created follow-up \"" + act.getSubject() + "\"";
            }
            case "SEND_EMAIL" -> {
                // Only to people inside the workspace: a rule can't be used to mail customers or outsiders.
                String to = "OWNER".equalsIgnoreCase(p.get("to").trim()) ? CrmNormalize.email(String.valueOf(facts.get("ownerEmail"))) : CrmNormalize.email(p.get("to"));
                if (to == null || to.isBlank() || "null".equals(to) || members.findAllByEmailAndOrganizationId(to, ctx.org()).isEmpty()) throw CrmException.invalid("The e-mail recipient isn't a member of this workspace.");
                if (mail == null) throw CrmException.invalid("E-mail isn't set up.");
                String body = "<p>" + esc(p.getOrDefault("body", "")).replace("\n", "<br>") + "</p><p>Record: " + esc(recordType) + " " + esc(String.valueOf(facts.getOrDefault("name", facts.getOrDefault("subject", recordId)))) + "</p>";
                if (!mail.sendHtmlEmailForWorkspace(ctx.org(), to, null, p.get("subject").trim(), body)) throw CrmException.invalid("The e-mail could not be sent.");
                return "e-mailed " + to;
            }
            default -> throw CrmException.invalid("Unknown action.");
        }
    }
}
