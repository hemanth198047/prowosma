package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Journeys: a person in a marketing list is walked through timed internal steps (wait, follow-up task, tag, note to a team member).
 * Enrolment is idempotent, a person leaves when they convert, are disqualified, unsubscribe or are archived, and a failing step is recorded and
 * skipped so one bad step can't hold everyone up. A journey never e-mails the people in the list.
 */
@Service
public class CrmJourneys {
    private static final Logger log = LoggerFactory.getLogger(CrmJourneys.class);
    static final int MAX_STEPS = 10, MAX_WAIT_DAYS = 90, MAX_JOURNEYS = 50, BATCH = 500;
    static final Set<String> STEP_TYPES = Set.of("WAIT", "CREATE_FOLLOW_UP", "ADD_TAG", "SEND_EMAIL", "SEND_TEMPLATE");
    private final CrmStore store; private final CrmAudit audit; private final CrmMarketingPlus marketing; private final CrmAutomation automation; private final CrmEmailing emailing;

    public CrmJourneys(CrmStore store, CrmAudit audit, CrmMarketingPlus marketing, CrmAutomation automation, CrmEmailing emailing) { this.emailing = emailing; this.store = store; this.audit = audit; this.marketing = marketing; this.automation = automation; }

    private static String s(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    public List<Map<String, Object>> list(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.READ);
        List<Map<String, Object>> out = new ArrayList<>();
        for (CrmJourney j : store.mongo().find(Query.query(org(ctx.org())).limit(200), CrmJourney.class)) out.add(view(j));
        return out;
    }

    private Map<String, Object> view(CrmJourney j) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", j.getId()); m.put("name", j.getName()); m.put("listId", j.getListId()); m.put("status", j.getStatus()); m.put("steps", j.getSteps()); m.put("entry", j.getEntry()); m.put("lastRunAt", j.getLastRunAt());
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String st : List.of("ACTIVE", "DONE", "EXITED")) counts.put(st.toLowerCase(Locale.ROOT), store.mongo().count(Query.query(org(j.getOrganizationId()).and("journeyId").is(j.getId()).and("status").is(st)), CrmJourneyEnrolment.class));
        m.put("people", counts);
        return m;
    }

    public Map<String, Object> save(CrmContext.Ctx ctx, String id, Map<String, Object> b) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        CrmJourney j;
        if (id == null) {
            if (store.mongo().count(Query.query(org(ctx.org())), CrmJourney.class) >= MAX_JOURNEYS) throw CrmException.invalid("At most " + MAX_JOURNEYS + " journeys.");
            j = new CrmJourney(); j.setId(UUID.randomUUID().toString().replace("-", "")); j.setOrganizationId(ctx.org()); j.setCreatedBy(ctx.email()); j.setCreatedAt(Instant.now());
        } else {
            j = load(ctx, id);
            if ("ACTIVE".equals(j.getStatus()) && (b.containsKey("steps") || b.containsKey("listId"))) throw CrmException.conflict("PAUSE_FIRST", "Pause the journey before changing its steps or its list, so people already part-way through aren't confused.");
        }
        if (b.containsKey("name") || id == null) { String n = s(b.get("name")); if (n.isEmpty() || n.length() > 80) throw CrmException.invalid("Give the journey a name of up to 80 characters."); j.setName(n); }
        if (b.containsKey("listId") || id == null) { String l = s(b.get("listId")); if (l.isEmpty()) throw CrmException.invalid("Choose the list of people this journey is for."); marketing.listKind(ctx, l); j.setListId(l); }
        if (b.containsKey("steps") || id == null) j.setSteps(steps(b.get("steps")));
        if (b.containsKey("entry")) j.setEntry(entry(b.get("entry")));
        try { store.mongo().save(j); } catch (org.springframework.dao.DuplicateKeyException e) { throw CrmException.conflict("DUPLICATE_NAME", "There is already a journey with that name."); }
        audit.record(ctx, id == null ? "CREATE" : "UPDATE", "JOURNEY", j.getId(), Map.of("name", Arrays.asList(null, j.getName())), null);
        return view(j);
    }

    @SuppressWarnings("unchecked")
    private List<CrmJourney.Step> steps(Object raw) {
        if (!(raw instanceof List<?> in) || in.isEmpty()) throw CrmException.invalid("Add at least one step.");
        if (in.size() > MAX_STEPS) throw CrmException.invalid("A journey can have at most " + MAX_STEPS + " steps.");
        List<CrmJourney.Step> out = new ArrayList<>();
        List<RuleEngine.Action> actions = new ArrayList<>();
        for (Object o : in) {
            if (!(o instanceof Map<?, ?> m)) throw CrmException.invalid("A step isn't valid.");
            CrmJourney.Step st = new CrmJourney.Step(); st.setType(s(m.get("type")).toUpperCase(Locale.ROOT));
            if (!STEP_TYPES.contains(st.getType())) throw CrmException.invalid("\"" + st.getType() + "\" isn't a journey step. Choose wait, follow-up, tag or e-mail a team member.");
            Map<String, String> params = new LinkedHashMap<>();
            if (m.get("params") instanceof Map<?, ?> pm) pm.forEach((k, v) -> params.put(String.valueOf(k), v == null ? "" : String.valueOf(v)));
            st.setParams(params);
            if ("WAIT".equals(st.getType())) {
                int d = RuleEngine.days(params.get("days"));
                if (d < 1 || d > MAX_WAIT_DAYS) throw CrmException.invalid("A wait is 1 to " + MAX_WAIT_DAYS + " days.");
            } else if ("SEND_TEMPLATE".equals(st.getType())) {
                if (s(params.get("templateId")).isEmpty()) throw CrmException.invalid("Choose the e-mail template this step sends.");
                Set<String> keep = Set.of("templateId"); params.keySet().retainAll(keep);
            } else actions.add(new RuleEngine.Action(st.getType(), params));
            out.add(st);
        }
        if (out.stream().allMatch(x -> "WAIT".equals(x.getType()))) throw CrmException.invalid("A journey that only waits does nothing. Add a follow-up, tag or e-mail step.");
        List<String> problems = actions.isEmpty() ? List.<String>of() : RuleEngine.validate("journey", "LEAD_CREATED", null, actions);
        if (!problems.isEmpty()) throw CrmException.invalid(problems.get(0));
        return out;
    }

    private List<CrmJourney.Cond> entry(Object raw) {
        if (raw == null) return new ArrayList<>();
        if (!(raw instanceof List<?> in) || in.size() > 5) throw CrmException.invalid("Give at most 5 entry conditions.");
        List<CrmJourney.Cond> out = new ArrayList<>(); List<RuleEngine.Condition> check = new ArrayList<>();
        for (Object o : in) {
            if (!(o instanceof Map<?, ?> m)) throw CrmException.invalid("An entry condition isn't valid.");
            CrmJourney.Cond c = new CrmJourney.Cond(); c.setField(s(m.get("field"))); c.setOp(s(m.get("op")).toUpperCase(Locale.ROOT)); c.setValue(s(m.get("value")));
            out.add(c); check.add(new RuleEngine.Condition(c.getField(), c.getOp(), c.getValue()));
        }
        List<String> problems = RuleEngine.validate("journey", "LEAD_CREATED", check, List.of(new RuleEngine.Action("ADD_TAG", Map.of("tag", "x"))));
        problems.removeIf(x -> x.contains("at least one thing") || x.toLowerCase(Locale.ROOT).contains("tag"));
        if (!problems.isEmpty()) throw CrmException.invalid(problems.get(0));
        return out;
    }

    /** How many people reached, are waiting at, and finished each step, plus the outcome totals. */
    public Map<String, Object> report(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.READ);
        CrmJourney j = load(ctx, id);
        List<CrmJourneyEnrolment> all = store.mongo().find(Query.query(org(ctx.org()).and("journeyId").is(id)).limit(50_000), CrmJourneyEnrolment.class);
        List<Map<String, Object>> steps = new ArrayList<>();
        for (int i = 0; i < j.getSteps().size(); i++) {
            final int idx = i; CrmJourney.Step st = j.getSteps().get(i);
            long reached = all.stream().filter(e -> e.getStep() > idx || "DONE".equals(e.getStatus())).count();
            long waiting = all.stream().filter(e -> "ACTIVE".equals(e.getStatus()) && e.getStep() == idx).count();
            steps.add(new LinkedHashMap<>(Map.of("step", i + 1, "type", st.getType(), "reached", reached, "waitingHere", waiting)));
        }
        Map<String, Long> status = new LinkedHashMap<>();
        for (String st : List.of("ACTIVE", "DONE", "EXITED")) status.put(st.toLowerCase(Locale.ROOT), all.stream().filter(e -> st.equals(e.getStatus())).count());
        Map<String, Long> exits = new LinkedHashMap<>();
        all.stream().filter(e -> e.getExitReason() != null).forEach(e -> exits.merge(e.getExitReason(), 1L, Long::sum));
        return Map.of("enrolled", (long) all.size(), "steps", steps, "status", status, "exitReasons", exits, "note", "Counts are from the journey's own records. Opens and clicks are in the e-mailing results, not here.");
    }

    private CrmJourney load(CrmContext.Ctx ctx, String id) {
        CrmJourney j = store.mongo().findOne(Query.query(org(ctx.org()).and("_id").is(id)), CrmJourney.class);
        if (j == null) throw CrmException.notFound("journey");
        return j;
    }

    public void delete(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        CrmJourney j = load(ctx, id);
        if ("ACTIVE".equals(j.getStatus())) throw CrmException.conflict("PAUSE_FIRST", "Pause the journey before deleting it.");
        store.mongo().remove(Query.query(org(ctx.org()).and("journeyId").is(id)), CrmJourneyEnrolment.class);
        store.mongo().remove(Query.query(org(ctx.org()).and("_id").is(id)), CrmJourney.class);
        audit.record(ctx, "DELETE", "JOURNEY", id, Map.of("name", Arrays.asList(j.getName(), null)), null);
    }

    /** ACTIVE enrols everyone currently in the list and starts the clock; PAUSED stops processing without losing anyone's place. */
    public Map<String, Object> setStatus(CrmContext.Ctx ctx, String id, String status) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        if (!Set.of("ACTIVE", "PAUSED").contains(status)) throw CrmException.invalid("Status is ACTIVE or PAUSED.");
        CrmJourney j = load(ctx, id);
        if (status.equals(j.getStatus())) return view(j);
        if ("ACTIVE".equals(status) && j.getSteps().stream().anyMatch(x -> "SEND_TEMPLATE".equals(x.getType()))) {
            if (emailing.settings(ctx.org()).getPostalAddress() == null) throw CrmException.conflict("NO_ADDRESS", "Enter the sender's postal address in the sending settings before a journey that e-mails people can start.");
            for (CrmJourney.Step x : j.getSteps()) if ("SEND_TEMPLATE".equals(x.getType())) emailing.template(ctx, x.getParams().get("templateId"));
        }
        j.setStatus(status); store.mongo().save(j);
        audit.record(ctx, "UPDATE", "JOURNEY", id, Map.of("status", Arrays.asList("ACTIVE".equals(status) ? j.getStatus() : "ACTIVE", status)), null);
        if ("ACTIVE".equals(status)) enrol(ctx, j, Instant.now());
        return view(j);
    }

    /** Adds anyone in the list who isn't yet in the journey. Safe to repeat: the unique key makes a second attempt do nothing. */
    int enrol(CrmContext.Ctx ctx, CrmJourney j, Instant now) {
        boolean[] partial = {false};
        int added = 0;
        List<RuleEngine.Condition> entry = j.getEntry() == null ? List.of() : j.getEntry().stream().map(c -> new RuleEngine.Condition(c.getField(), c.getOp(), c.getValue())).toList();
        for (CrmMarketingPlus.ListRef r : marketing.listRefs(ctx, j.getListId(), partial)) {
            if (!entry.isEmpty()) {
                Query byId = Query.query(org(j.getOrganizationId()).and("_id").is(r.id()));
                CrmBase rec = "LEAD".equals(r.kind()) ? store.mongo().findOne(byId, CrmLead.class) : store.mongo().findOne(byId, CrmContact.class);
                if (rec == null || !RuleEngine.matches(entry, store.facts(rec))) continue;
            }
            CrmJourneyEnrolment e = new CrmJourneyEnrolment();
            e.setId(j.getId() + ":" + r.id()); e.setOrganizationId(j.getOrganizationId()); e.setJourneyId(j.getId()); e.setRecordType(r.kind()); e.setRecordId(r.id()); e.setEnrolledAt(now); e.setNextRunAt(now);
            try { store.mongo().insert(e); added++; } catch (org.springframework.dao.DuplicateKeyException ignored) { /* already in the journey */ }
        }
        return added;
    }

    public Map<String, Object> runNow(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        CrmJourney j = load(ctx, id);
        if (!"ACTIVE".equals(j.getStatus())) throw CrmException.conflict("NOT_ACTIVE", "Start the journey first.");
        int enrolled = enrol(ctx, j, Instant.now());
        int processed = process(ctx, j, Instant.now());
        return Map.of("enrolled", enrolled, "processed", processed);
    }

    @Scheduled(cron = "0 50 3 * * *")
    public void runScheduled() {
        try {
            for (String o : store.mongo().findDistinct(Query.query(Criteria.where("status").is("ACTIVE")), "organizationId", CrmJourney.class, String.class)) {
                CrmContext.Ctx sys = new CrmContext.Ctx(o, "system", CrmRole.CRM_ADMIN);
                try { runDue(sys, Instant.now()); } catch (RuntimeException e) { log.warn("Journeys failed for a workspace: {}", e.getMessage()); }
            }
        } catch (RuntimeException e) { log.warn("Journeys run failed: {}", e.getMessage()); }
    }

    public int runDue(CrmContext.Ctx sys, Instant now) {
        int total = 0;
        for (CrmJourney j : store.mongo().find(Query.query(org(sys.org()).and("status").is("ACTIVE")), CrmJourney.class)) {
            try { enrol(sys, j, now); } catch (RuntimeException e) { log.warn("Couldn't enrol people into journey {}: {}", j.getId(), e.getMessage()); }
            total += process(sys, j, now);
        }
        return total;
    }

    private int process(CrmContext.Ctx ctx, CrmJourney j, Instant now) {
        int n = 0;
        Query q = Query.query(org(j.getOrganizationId()).and("journeyId").is(j.getId()).and("status").is("ACTIVE").and("nextRunAt").lte(now)).limit(BATCH);
        for (CrmJourneyEnrolment e : store.mongo().find(q, CrmJourneyEnrolment.class)) {
            try { advance(ctx, j, e, now); n++; } catch (RuntimeException ex) { log.warn("Journey step failed for {}: {}", e.getId(), ex.getMessage()); }
        }
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(j.getId())), new Update().set("lastRunAt", now), CrmJourney.class);
        return n;
    }

    private void advance(CrmContext.Ctx ctx, CrmJourney j, CrmJourneyEnrolment e, Instant now) {
        Query byId = Query.query(org(e.getOrganizationId()).and("_id").is(e.getRecordId()));
        CrmBase rec = "LEAD".equals(e.getRecordType()) ? store.mongo().findOne(byId, CrmLead.class) : store.mongo().findOne(byId, CrmContact.class);
        String exit = rec == null ? "The record no longer exists." : exitReason(rec);
        if (exit != null) { finish(e, "EXITED", exit); return; }
        Map<String, Object> facts = new LinkedHashMap<>(store.facts(rec));
        while (e.getStep() < j.getSteps().size()) {
            CrmJourney.Step st = j.getSteps().get(e.getStep());
            e.setStep(e.getStep() + 1);
            if ("WAIT".equals(st.getType())) {
                e.setNextRunAt(now.plus(RuleEngine.days(st.getParams().get("days")), ChronoUnit.DAYS));
                note(e, "waiting " + st.getParams().get("days") + " day(s)");
                if (e.getStep() >= j.getSteps().size()) { finish(e, "DONE", null); return; }
                store.mongo().save(e); return;
            }
            if ("SEND_TEMPLATE".equals(st.getType())) {
                note(e, "step " + e.getStep() + ": " + emailing.sendToRecord(ctx, st.getParams().get("templateId"), e.getRecordType(), e.getRecordId(), "journey:" + j.getId() + ":" + e.getStep()));
                continue;
            }
            CrmAutomationRule.Act a = new CrmAutomationRule.Act(); a.setType(st.getType()); a.setParams(st.getParams());
            try { note(e, automation.perform(ctx, a, e.getRecordType(), e.getRecordId(), facts)); }
            catch (RuntimeException ex) { note(e, "step " + e.getStep() + " (" + st.getType() + ") failed: " + ex.getMessage()); }
        }
        finish(e, "DONE", null);
    }

    private static String exitReason(CrmBase rec) {
        if (rec instanceof CrmBase b && b.isArchived()) return "The record was archived.";
        if (rec instanceof CrmLead l && ("CONVERTED".equals(l.getStatus()) || "DISQUALIFIED".equals(l.getStatus()))) return "The lead is " + l.getStatus().toLowerCase(Locale.ROOT) + ".";
        if (rec instanceof CrmContact c && c.isUnsubscribed()) return "The contact unsubscribed.";
        return null;
    }

    private void finish(CrmJourneyEnrolment e, String status, String reason) {
        e.setStatus(status); e.setExitReason(reason); e.setNextRunAt(null);
        if (reason != null) note(e, "left the journey: " + reason);
        store.mongo().save(e);
    }

    private static void note(CrmJourneyEnrolment e, String line) {
        e.getLog().add(Instant.now() + " " + line);
        while (e.getLog().size() > 30) e.getLog().remove(0);
    }

    /** What happened to one person in the journey, for the record's owner. */
    public List<Map<String, Object>> people(CrmContext.Ctx ctx, String id, int limit) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.READ);
        load(ctx, id);
        List<Map<String, Object>> out = new ArrayList<>();
        for (CrmJourneyEnrolment e : store.mongo().find(Query.query(org(ctx.org()).and("journeyId").is(id)).limit(Math.max(1, Math.min(limit, 200))), CrmJourneyEnrolment.class)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("recordType", e.getRecordType()); m.put("recordId", e.getRecordId()); m.put("status", e.getStatus()); m.put("step", e.getStep()); m.put("nextRunAt", e.getNextRunAt()); m.put("exitReason", e.getExitReason()); m.put("log", e.getLog());
            out.add(m);
        }
        return out;
    }
}
