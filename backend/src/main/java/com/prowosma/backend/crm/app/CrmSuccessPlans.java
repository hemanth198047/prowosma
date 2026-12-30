package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.CrmActivity;
import com.prowosma.backend.crm.model.CrmCompany;
import java.time.Instant;
import org.springframework.data.mongodb.core.query.Update;
import com.prowosma.backend.crm.model.CrmSuccessPlan;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Customer success plans and the playbooks they start from. A plan belongs to one company and is visible to, and editable by, whoever can see or
 * change that company. Playbooks are starting checklists; a step can carry an automatic action and can wait for an event (see AUTO and WAIT), run by the nightly job.
 */
@Service
public class CrmSuccessPlans {
    public static final Map<String, List<Object[]>> PLAYBOOKS = new LinkedHashMap<>();
    static {
        PLAYBOOKS.put("ONBOARDING", List.of(new Object[]{"Kick-off call with the customer", 3}, new Object[]{"Agree success criteria", 7}, new Object[]{"Complete set-up and training", 21}, new Object[]{"30-day check-in", 30}));
        PLAYBOOKS.put("RENEWAL", List.of(new Object[]{"Review usage and open tickets", 0}, new Object[]{"Meet the customer to confirm needs", 30}, new Object[]{"Send the renewal quote", 45}, new Object[]{"Agree and sign", 60}));
        PLAYBOOKS.put("AT_RISK", List.of(new Object[]{"Call the main contact to hear the problem", 1}, new Object[]{"Agree a recovery plan with the customer", 7}, new Object[]{"Review progress with a manager", 21}));
    }
    private static final Set<String> FIELDS = Set.of("title", "goal", "targetDate", "status", "steps");
    static final Set<String> AUTO = Set.of("FOLLOW_UP", "EMAIL_OWNER", "ADD_TAG", "SET_LIFECYCLE_STAGE", "CREATE_TICKET");
    static final Set<String> WAIT = Set.of("TICKET_RESOLVED", "DEAL_WON", "SURVEY_ANSWERED");
    private static final java.util.regex.Pattern STAGE = java.util.regex.Pattern.compile("[A-Z][A-Z_]{1,29}");

    /** Checks and tidies a step's action, its argument and what it waits for; returns the argument to keep. */
    static String checkAction(String auto, String arg, String waitFor) {
        if (waitFor != null && !waitFor.isEmpty() && !WAIT.contains(waitFor)) throw CrmException.invalid("A step can wait for TICKET_RESOLVED, DEAL_WON or SURVEY_ANSWERED, or nothing.");
        if (auto == null || auto.isEmpty()) return null;
        if (!AUTO.contains(auto)) throw CrmException.invalid("A step can run by itself as " + String.join(", ", new TreeSet<>(AUTO)) + ", or be left blank.");
        String a = arg == null ? "" : arg.trim();
        switch (auto) {
            case "ADD_TAG" -> { if (a.isEmpty() || a.length() > 40 || a.contains(",")) throw CrmException.invalid("Adding a tag needs the tag, up to 40 characters and no commas."); return a; }
            case "SET_LIFECYCLE_STAGE" -> { a = a.toUpperCase(Locale.ROOT).replace(' ', '_'); if (!STAGE.matcher(a).matches()) throw CrmException.invalid("Setting the lifecycle stage needs a stage such as CUSTOMER or AT_RISK (letters and underscores)."); return a; }
            case "CREATE_TICKET" -> { a = a.isEmpty() ? "MEDIUM" : a.toUpperCase(Locale.ROOT); if (!CrmServiceDesk.PRIORITIES.contains(a)) throw CrmException.invalid("A ticket priority is LOW, MEDIUM, HIGH or URGENT."); return a; }
            default -> { return null; }
        }
    }
    private static final Set<String> STATUSES = Set.of("ACTIVE", "DONE", "CANCELLED");

    private final CrmStore store;
    private final CrmAudit audit;

    public CrmSuccessPlans(CrmStore store, CrmAudit audit) { this.store = store; this.audit = audit; }

    private com.prowosma.backend.repository.TeamMemberRepository members;
    private com.prowosma.backend.service.EmailService mail;
    private CrmServiceDesk desk;
    @org.springframework.beans.factory.annotation.Autowired(required = false) public void setDesk(@org.springframework.context.annotation.Lazy CrmServiceDesk d) { this.desk = d; }
    @org.springframework.beans.factory.annotation.Autowired(required = false) public void setMembers(com.prowosma.backend.repository.TeamMemberRepository m) { this.members = m; }
    @org.springframework.beans.factory.annotation.Autowired(required = false) public void setMail(com.prowosma.backend.service.EmailService m) { this.mail = m; }
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CrmSuccessPlans.class);

    // ── steps that run by themselves ─────────────────────────────────────────
    private static Criteria dueAuto(LocalDate today) {
        return Criteria.where("auto").ne(null).and("waitFor").is(null).and("done").is(false).and("autoRanAt").is(null).and("dueDate").lte(today);
    }

    /** Every night: steps with an automatic action that have come due (and are not done) run once. */
    @org.springframework.scheduling.annotation.Scheduled(cron = "0 20 4 * * *")
    public void runDueNightly() {
        try {
            LocalDate today = LocalDate.now();
            Set<String> orgs = new LinkedHashSet<>();
            orgs.addAll(store.mongo().findDistinct(Query.query(Criteria.where("status").is("ACTIVE").and("archived").is(false).and("steps").elemMatch(dueAuto(today))), "organizationId", CrmSuccessPlan.class, String.class));
            orgs.addAll(store.mongo().findDistinct(Query.query(Criteria.where("status").is("ACTIVE").and("archived").is(false).and("steps").elemMatch(Criteria.where("waitFor").ne(null).and("done").is(false).and("eventAt").is(null))), "organizationId", CrmSuccessPlan.class, String.class));
            for (String org : orgs) {
                try { runDueSteps(org, today); } catch (RuntimeException e) { log.warn("success plan steps failed for a workspace: {}", e.toString()); }
                try { runEventSteps(org); } catch (RuntimeException e) { log.warn("success plan event steps failed for a workspace: {}", e.toString()); }
            }
        } catch (RuntimeException e) { log.warn("success plan steps could not run: {}", e.toString()); }
    }

    private static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;"); }

    /** One workspace. Returns how many steps were carried out (a skipped or failed step is recorded on the step but not counted). A step claims itself first (conditional write), so it can never run twice. */
    public int runDueSteps(String org, LocalDate today) {
        int ran = 0;
        List<CrmSuccessPlan> plans = store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("status").is("ACTIVE").and("archived").is(false).and("steps").elemMatch(dueAuto(today))).limit(500), CrmSuccessPlan.class);
        for (CrmSuccessPlan p : plans) {
            CrmCompany company = store.mongo().findOne(Query.query(Criteria.where("_id").is(p.getCompanyId()).and("organizationId").is(org).and("archived").is(false)), CrmCompany.class);
            if (company == null) continue;
            for (int ix = 0; ix < p.getSteps().size(); ix++) {
                CrmSuccessPlan.Step st = p.getSteps().get(ix);
                if (st.getAuto() == null || st.getWaitFor() != null || st.isDone() || st.getAutoRanAt() != null || st.getDueDate() == null || st.getDueDate().isAfter(today)) continue;
                String pre = "steps." + ix;
                var claim = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(p.getId()).and("organizationId").is(org).and("status").is("ACTIVE").and(pre + ".id").is(st.getId()).and(pre + ".done").is(false).and(pre + ".autoRanAt").is(null).and(pre + ".waitFor").is(null)), new Update().set(pre + ".autoRanAt", Instant.now()).inc("version", 1), CrmSuccessPlan.class);
                if (claim.getModifiedCount() == 0) continue;
                String result;
                try { result = carryOut(org, p, company, st); }
                catch (RuntimeException e) { log.warn("plan step action failed: {}", e.toString()); result = "FAILED: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()); }
                store.mongo().updateFirst(Query.query(Criteria.where("_id").is(p.getId()).and("organizationId").is(org)), new Update().set(pre + ".autoResult", result.length() > 200 ? result.substring(0, 200) : result), CrmSuccessPlan.class);
                if ("DONE".equals(result)) ran++;
            }
        }
        return ran;
    }

    /** Steps that wait for something that happens: when it has happened for the plan's company since the plan started, the step ticks itself (once) and runs its action. */
    public int runEventSteps(String org) {
        int ticked = 0;
        Query waiting = Query.query(Criteria.where("organizationId").is(org).and("status").is("ACTIVE").and("archived").is(false).and("steps").elemMatch(Criteria.where("waitFor").ne(null).and("done").is(false).and("eventAt").is(null))).with(Sort.by("_id")).limit(20000);
        waiting.fields().include("_id");
        List<String> ids = new ArrayList<>();
        for (CrmSuccessPlan p : store.mongo().find(waiting, CrmSuccessPlan.class)) ids.add(p.getId());      // every waiting plan, read in batches by id, so plans that keep waiting can't crowd the others out
        for (int from = 0; from < ids.size(); from += 200) {
            List<CrmSuccessPlan> plans = store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("_id").in(ids.subList(from, Math.min(ids.size(), from + 200)))), CrmSuccessPlan.class);
            ticked += eventBatch(org, plans);
        }
        return ticked;
    }

    private int eventBatch(String org, List<CrmSuccessPlan> plans) {
        int ticked = 0;
        for (CrmSuccessPlan p : plans) {
            CrmCompany company = store.mongo().findOne(Query.query(Criteria.where("_id").is(p.getCompanyId()).and("organizationId").is(org).and("archived").is(false)), CrmCompany.class);
            if (company == null || p.getCreatedAt() == null) continue;
            for (int ix = 0; ix < p.getSteps().size(); ix++) {
                CrmSuccessPlan.Step st = p.getSteps().get(ix);
                if (st.getWaitFor() == null || st.isDone() || st.getEventAt() != null || !happened(org, p, st.getWaitFor())) continue;
                String pre = "steps." + ix;
                Update u = new Update().set(pre + ".done", true).set(pre + ".doneBy", "automation").set(pre + ".eventAt", Instant.now());
                if (st.getAuto() != null && st.getAutoRanAt() == null) u.set(pre + ".autoRanAt", Instant.now());
                var claim = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(p.getId()).and("organizationId").is(org).and("status").is("ACTIVE").and(pre + ".id").is(st.getId()).and(pre + ".done").is(false).and(pre + ".eventAt").is(null)), u.inc("version", 1), CrmSuccessPlan.class);
                if (claim.getModifiedCount() == 0) continue;
                ticked++;
                if (st.getAuto() == null || st.getAutoRanAt() != null) continue;
                String result;
                try { result = carryOut(org, p, company, st); }
                catch (RuntimeException e) { log.warn("plan step action failed: {}", e.toString()); result = "FAILED: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()); }
                store.mongo().updateFirst(Query.query(Criteria.where("_id").is(p.getId()).and("organizationId").is(org)), new Update().set(pre + ".autoResult", result.length() > 200 ? result.substring(0, 200) : result), CrmSuccessPlan.class);
            }
        }
        return ticked;
    }

    private boolean happened(String org, CrmSuccessPlan p, String event) {
        Instant since = p.getCreatedAt();
        Criteria base = Criteria.where("organizationId").is(org).and("archived").is(false);
        return switch (event) {
            case "TICKET_RESOLVED" -> store.mongo().exists(Query.query(base.and("companyId").is(p.getCompanyId()).and("resolvedAt").gte(since)), com.prowosma.backend.crm.model.CrmTicket.class);
            case "DEAL_WON" -> store.mongo().exists(Query.query(base.and("companyId").is(p.getCompanyId()).and("status").is("WON").and("stageEnteredAt").gte(since)), com.prowosma.backend.crm.model.CrmDeal.class);
            case "SURVEY_ANSWERED" -> {
                List<String> dealIds = new ArrayList<>(), contactIds = new ArrayList<>();
                for (com.prowosma.backend.crm.model.CrmDeal d : store.mongo().find(Query.query(base.and("companyId").is(p.getCompanyId())).limit(2000), com.prowosma.backend.crm.model.CrmDeal.class)) dealIds.add(d.getId());
                for (com.prowosma.backend.crm.model.CrmContact c : store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("archived").is(false).orOperator(Criteria.where("primaryCompanyId").is(p.getCompanyId()), Criteria.where("companyIds").is(p.getCompanyId()))).limit(2000), com.prowosma.backend.crm.model.CrmContact.class)) contactIds.add(c.getId());
                List<Criteria> any = new ArrayList<>(List.of(Criteria.where("companyId").is(p.getCompanyId())));
                if (!dealIds.isEmpty()) any.add(Criteria.where("dealId").in(dealIds));
                if (!contactIds.isEmpty()) any.add(Criteria.where("contactId").in(contactIds));
                for (com.prowosma.backend.crm.model.CrmTicket t : store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("archived").is(false).and("csatAt").gte(since).orOperator(any.toArray(Criteria[]::new))).limit(200), com.prowosma.backend.crm.model.CrmTicket.class))
                    if (p.getCompanyId().equals(companyOfTicket(t))) yield true;
                yield false;
            }
            default -> false;
        };
    }

    /** The company a ticket is about: its own, else its deal's, else its contact's main company. */
    public String companyOfTicket(com.prowosma.backend.crm.model.CrmTicket t) {
        if (t.getCompanyId() != null && !t.getCompanyId().isBlank()) return t.getCompanyId();
        if (t.getDealId() != null && !t.getDealId().isBlank()) {
            com.prowosma.backend.crm.model.CrmDeal d = store.mongo().findOne(Query.query(Criteria.where("_id").is(t.getDealId()).and("organizationId").is(t.getOrganizationId())), com.prowosma.backend.crm.model.CrmDeal.class);
            if (d != null && d.getCompanyId() != null && !d.getCompanyId().isBlank()) return d.getCompanyId();
        }
        if (t.getContactId() != null && !t.getContactId().isBlank()) {
            com.prowosma.backend.crm.model.CrmContact c = store.mongo().findOne(Query.query(Criteria.where("_id").is(t.getContactId()).and("organizationId").is(t.getOrganizationId())), com.prowosma.backend.crm.model.CrmContact.class);
            if (c != null) {
                if (c.getPrimaryCompanyId() != null && !c.getPrimaryCompanyId().isBlank()) return c.getPrimaryCompanyId();
                if (c.getCompanyIds() != null && c.getCompanyIds().size() == 1) return c.getCompanyIds().get(0);
            }
        }
        return null;
    }

    private String carryOut(String org, CrmSuccessPlan p, CrmCompany company, CrmSuccessPlan.Step st) {
        String owner = company.getOwnerEmail() == null ? "" : company.getOwnerEmail().trim();
        boolean needsOwner = "FOLLOW_UP".equals(st.getAuto()) || "EMAIL_OWNER".equals(st.getAuto());
        if (owner.isEmpty() && needsOwner) return "SKIPPED: the company has no owner";
        if ("FOLLOW_UP".equals(st.getAuto())) {
            CrmActivity a = new CrmActivity();
            a.setOrganizationId(org); a.setType("FOLLOW_UP"); a.setSubject(st.getText()); a.setStatus("PLANNED"); a.setSource("AUTOMATION");
            a.setDueAt(Instant.now()); a.setLinks(new ArrayList<>(List.of("COMPANY:" + p.getCompanyId()))); a.setOwnerEmail(owner); a.setCreatedBy("automation"); a.setUpdatedBy("automation");
            a.setCreatedAt(Instant.now()); a.setUpdatedAt(a.getCreatedAt());
            store.mongo().insert(a);
            return "DONE";
        }
        if ("ADD_TAG".equals(st.getAuto())) {
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(p.getCompanyId()).and("organizationId").is(org)), new Update().addToSet("tags", st.getAutoArg()), CrmCompany.class);
            audit.record(new CrmContext.Ctx(org, "system", CrmRole.CRM_ADMIN), "UPDATE", "COMPANY", p.getCompanyId(), Map.of("tags", Arrays.asList(null, st.getAutoArg())), "customer success plan step: " + st.getText());
            return "DONE";
        }
        if ("SET_LIFECYCLE_STAGE".equals(st.getAuto())) {
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(p.getCompanyId()).and("organizationId").is(org)), new Update().set("lifecycleStage", st.getAutoArg()), CrmCompany.class);
            audit.record(new CrmContext.Ctx(org, "system", CrmRole.CRM_ADMIN), "UPDATE", "COMPANY", p.getCompanyId(), Map.of("lifecycleStage", Arrays.asList(company.getLifecycleStage(), st.getAutoArg())), "customer success plan step: " + st.getText());
            return "DONE";
        }
        if ("CREATE_TICKET".equals(st.getAuto())) {
            if (desk == null) return "SKIPPED: the service desk is not available";
            Map<String, Object> tb = new LinkedHashMap<>();
            tb.put("subject", st.getText()); tb.put("description", "Created by the customer success plan \"" + p.getTitle() + "\"."); tb.put("companyId", p.getCompanyId()); tb.put("priority", st.getAutoArg() == null ? "MEDIUM" : st.getAutoArg()); tb.put("channel", "AUTOMATION");
            if (!owner.isEmpty()) tb.put("ownerEmail", owner);
            desk.create(new CrmContext.Ctx(org, "system", CrmRole.CRM_ADMIN), tb);
            return "DONE";
        }
        if (mail == null || members == null) return "SKIPPED: e-mail is not available";
        if (members.findAllByEmailAndOrganizationId(owner.toLowerCase(Locale.ROOT), org).isEmpty()) return "SKIPPED: the owner is not a member of this workspace";
        boolean sent = mail.sendHtmlEmailForWorkspace(org, owner, null, "Customer success step due: " + st.getText(), "<p>" + esc(st.getText()) + "</p><p>Plan: " + esc(p.getTitle()) + "</p>");
        return sent ? "DONE" : "FAILED: the e-mail was not sent";
    }

    // ── a poor survey answer starts a playbook ───────────────────────────────
    static final String SURVEY = "crm_success_settings";

    public Map<String, Object> surveyTrigger(CrmContext.Ctx ctx) {
        org.bson.Document d = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(ctx.org())), org.bson.Document.class, SURVEY);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("playbook", d == null ? null : d.getString("playbook")); m.put("csatAtMost", d == null || d.getInteger("csatAtMost") == null ? 2 : d.getInteger("csatAtMost")); m.put("npsAtMost", d == null || d.getInteger("npsAtMost") == null ? 6 : d.getInteger("npsAtMost"));
        return m;
    }

    /** CRM admins choose which playbook a poor customer answer starts (or none) and what counts as poor. */
    public Map<String, Object> saveSurveyTrigger(CrmContext.Ctx ctx, Map<String, Object> b) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can change this.");
        String pb = b.get("playbook") == null ? "" : String.valueOf(b.get("playbook")).trim();
        if (!pb.isEmpty() && !playbooks(ctx).containsKey(pb.startsWith("CUSTOM:") ? pb : pb.toUpperCase(Locale.ROOT))) throw CrmException.invalid("Choose one of the playbooks, or none.");
        if (!pb.isEmpty() && !pb.startsWith("CUSTOM:")) pb = pb.toUpperCase(Locale.ROOT);
        int csat, nps;
        try { csat = b.get("csatAtMost") == null ? 2 : Integer.parseInt(String.valueOf(b.get("csatAtMost"))); nps = b.get("npsAtMost") == null ? 6 : Integer.parseInt(String.valueOf(b.get("npsAtMost"))); }
        catch (NumberFormatException e) { throw CrmException.invalid("Scores must be whole numbers."); }
        if (csat < 1 || csat > 4) throw CrmException.invalid("A poor satisfaction score is 1 to 4 or less.");
        if (nps < 0 || nps > 8) throw CrmException.invalid("A poor recommendation score is 0 to 8 or less.");
        org.bson.Document d = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(ctx.org())), org.bson.Document.class, SURVEY);
        if (d == null) d = new org.bson.Document("_id", UUID.randomUUID().toString()).append("organizationId", ctx.org());
        d.put("playbook", pb.isEmpty() ? null : pb); d.put("csatAtMost", csat); d.put("npsAtMost", nps);
        store.mongo().save(d, SURVEY);
        audit.record(ctx, "UPDATE", "SURVEY_TRIGGER", d.getString("_id"), Map.of("playbook", Arrays.asList(null, pb)), null);
        return surveyTrigger(ctx);
    }

    /** Called after a customer's first answer was recorded. Never throws. Starts the chosen playbook for the company unless one from it is already active. */
    public void onSurveyAnswer(com.prowosma.backend.crm.model.CrmTicket ticket, int csat, int nps) {
        String org = ticket.getOrganizationId();
        try {
            String companyId = companyOfTicket(ticket);
            if (companyId == null || companyId.isBlank()) return;
            CrmContext.Ctx sys = new CrmContext.Ctx(org, "system", CrmRole.CRM_ADMIN);
            Map<String, Object> cfg = surveyTrigger(sys);
            String pb = (String) cfg.get("playbook");
            if (pb == null || pb.isBlank()) return;
            boolean poor = csat <= (Integer) cfg.get("csatAtMost") || (nps >= 0 && nps <= (Integer) cfg.get("npsAtMost"));
            if (!poor) return;
            // Two poor answers at the same moment must start one plan, not two: whoever inserts the claim first creates it, the other finds it and adds a note to it
            String claimId = org + "|" + companyId + "|" + pb;
            store.mongo().remove(Query.query(Criteria.where("_id").is(claimId).and("at").lt(Instant.now().minusSeconds(120))), TRIGGER_CLAIMS);   // a claim left by a crash
            try { store.mongo().insert(new org.bson.Document("_id", claimId).append("organizationId", org).append("at", Instant.now()), TRIGGER_CLAIMS); }
            catch (org.springframework.dao.DuplicateKeyException dup) { noteAgain(org, companyId, pb, ticket, csat, nps); return; }
            try {
                CrmSuccessPlan existing = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(org).and("companyId").is(companyId).and("playbook").is(pb).and("status").is("ACTIVE").and("archived").is(false)), CrmSuccessPlan.class);
                if (existing != null) { noteAgain(org, companyId, pb, ticket, csat, nps); return; }
                create(sys, companyId, new LinkedHashMap<>(Map.of("playbook", pb, "goal", "Started automatically after a poor customer survey answer.")));
            } finally { store.mongo().remove(Query.query(Criteria.where("_id").is(claimId)), TRIGGER_CLAIMS); }
        } catch (RuntimeException e) { log.warn("survey-triggered plan could not start: {}", e.toString()); }
    }

    static final String CUSTOM = "crm_playbooks";
    static final String TRIGGER_CLAIMS = "crm_survey_plan_claims";

    /** Another poor answer while a plan from the playbook is already active: it goes on that plan's history instead of starting a second one. */
    private void noteAgain(String org, String companyId, String pb, com.prowosma.backend.crm.model.CrmTicket ticket, int csat, int nps) {
        CrmSuccessPlan p = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(org).and("companyId").is(companyId).and("playbook").is(pb).and("status").is("ACTIVE").and("archived").is(false)), CrmSuccessPlan.class);
        if (p == null) return;
        audit.record(new CrmContext.Ctx(org, "system", CrmRole.CRM_ADMIN), "UPDATE", "SUCCESS_PLAN", p.getId(), Map.of("another poor survey answer", Arrays.asList(null, "satisfaction " + csat + (nps >= 0 ? ", recommend " + nps : "") + " on ticket " + ticket.getId())), null);
    }

    /** The built-in playbooks plus this workspace's own, keyed "CUSTOM:id". */
    public Map<String, List<Object[]>> playbooks(CrmContext.Ctx ctx) {
        Map<String, List<Object[]>> all = new LinkedHashMap<>(PLAYBOOKS);
        for (org.bson.Document d : customDocs(ctx.org())) {
            List<Object[]> steps = new ArrayList<>();
            for (Object o : (List<?>) d.get("steps")) { org.bson.Document st = (org.bson.Document) o; steps.add(new Object[]{st.getString("text"), st.getInteger("days", 0), st.getString("auto"), st.getString("autoArg"), st.getString("waitFor")}); }
            all.put("CUSTOM:" + d.getString("_id"), steps);
        }
        return all;
    }

    private List<org.bson.Document> customDocs(String org) {
        return store.mongo().find(Query.query(Criteria.where("organizationId").is(org)).with(Sort.by("name")), org.bson.Document.class, CUSTOM);
    }

    public List<Map<String, Object>> customPlaybooks(CrmContext.Ctx ctx) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (org.bson.Document d : customDocs(ctx.org())) out.add(new LinkedHashMap<>(Map.of("id", d.getString("_id"), "name", d.getString("name"), "steps", d.get("steps"))));
        return out;
    }

    /** A workspace's own playbook: a name and 1 to 30 starting steps, each with the days after the plan starts that it is due. CRM admins only. */
    public Map<String, Object> saveCustomPlaybook(CrmContext.Ctx ctx, String id, Map<String, Object> b) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can change playbooks.");
        String name = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim();
        if (name.isEmpty() || name.length() > 60) throw CrmException.invalid("Give the playbook a name of up to 60 characters.");
        if (!(b.get("steps") instanceof List<?> raw) || raw.isEmpty() || raw.size() > 30) throw CrmException.invalid("A playbook needs 1 to 30 steps.");
        List<org.bson.Document> steps = new ArrayList<>();
        for (Object o : raw) {
            if (!(o instanceof Map<?, ?> m)) throw CrmException.invalid("Each step needs text.");
            String text = m.get("text") == null ? "" : String.valueOf(m.get("text")).trim();
            if (text.isEmpty() || text.length() > 200) throw CrmException.invalid("Every step needs text of up to 200 characters.");
            int days;
            try { days = m.get("days") == null ? 0 : Integer.parseInt(String.valueOf(m.get("days"))); } catch (NumberFormatException e) { throw CrmException.invalid("Days must be a whole number."); }
            if (days < 0 || days > 730) throw CrmException.invalid("Days must be between 0 and 730.");
            String auto = m.get("auto") == null ? "" : String.valueOf(m.get("auto")).trim().toUpperCase(Locale.ROOT);
            String waitFor = m.get("waitFor") == null ? "" : String.valueOf(m.get("waitFor")).trim().toUpperCase(Locale.ROOT);
            String arg = checkAction(auto, m.get("autoArg") == null ? null : String.valueOf(m.get("autoArg")), waitFor);
            steps.add(new org.bson.Document("text", text).append("days", days).append("auto", auto.isEmpty() ? null : auto).append("autoArg", arg).append("waitFor", waitFor.isEmpty() ? null : waitFor));
        }
        for (org.bson.Document other : customDocs(ctx.org())) if (other.getString("name").equalsIgnoreCase(name) && !other.getString("_id").equals(id)) throw CrmException.invalid("A playbook with that name already exists.");
        org.bson.Document existing = id == null ? null : store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), org.bson.Document.class, CUSTOM);
        if (id != null && existing == null) throw CrmException.notFound("playbook");
        org.bson.Document d = existing != null ? existing : new org.bson.Document("_id", UUID.randomUUID().toString().substring(0, 8)).append("organizationId", ctx.org()).append("createdBy", ctx.email());
        d.put("name", name); d.put("steps", steps); d.put("updatedBy", ctx.email());
        store.mongo().save(d, CUSTOM);
        audit.record(ctx, existing == null ? "CREATE" : "UPDATE", "PLAYBOOK", d.getString("_id"), Map.of("name", Arrays.asList(existing == null ? null : existing.getString("name"), name)), null);
        return new LinkedHashMap<>(Map.of("id", d.getString("_id"), "name", name, "steps", steps));
    }

    public void removeCustomPlaybook(CrmContext.Ctx ctx, String id) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can change playbooks.");
        if (store.mongo().remove(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CUSTOM).getDeletedCount() == 0) throw CrmException.notFound("playbook");
        store.mongo().updateFirst(Query.query(Criteria.where("organizationId").is(ctx.org()).and("playbook").is("CUSTOM:" + id)), new Update().set("playbook", null), SURVEY);   // the survey setting must not point at a playbook that is gone
        audit.record(ctx, "DELETE", "PLAYBOOK", id, Map.of(), null);   // plans already started from it keep their steps
    }

    /** All plans in the workspace: how many are in each status and which open steps of active plans are overdue. CRM admins only, since it spans every company. */
    public Map<String, Object> report(CrmContext.Ctx ctx) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can run the success plan report.");
        Map<String, Integer> byStatus = new LinkedHashMap<>(); for (String st : List.of("ACTIVE", "DONE", "CANCELLED")) byStatus.put(st, 0);
        int open = 0, done = 0; List<Map<String, Object>> overdue = new ArrayList<>(); LocalDate today = LocalDate.now();
        for (CrmSuccessPlan p : store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org()).and("archived").is(false)), CrmSuccessPlan.class)) {
            byStatus.merge(p.getStatus(), 1, Integer::sum);
            if (!"ACTIVE".equals(p.getStatus())) continue;
            for (CrmSuccessPlan.Step st : p.getSteps()) {
                if (st.isDone()) { done++; continue; }
                open++;
                if (st.getDueDate() != null && st.getDueDate().isBefore(today) && overdue.size() < 200) overdue.add(new LinkedHashMap<>(Map.of("planId", p.getId(), "companyId", p.getCompanyId(), "plan", p.getTitle(), "step", st.getText(), "dueDate", st.getDueDate().toString())));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("plansByStatus", byStatus); out.put("openSteps", open); out.put("doneSteps", done); out.put("overdueSteps", overdue);
        return out;
    }

    public List<CrmSuccessPlan> forCompany(CrmContext.Ctx ctx, String companyId) {
        store.load(CrmCompany.class, ctx, CrmObject.COMPANY, CrmAction.READ, companyId, "company");
        return store.mongo().find(new Query(Criteria.where("organizationId").is(ctx.org()).and("companyId").is(companyId).and("archived").is(false)).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(100), CrmSuccessPlan.class);
    }

    public CrmSuccessPlan create(CrmContext.Ctx ctx, String companyId, Map<String, Object> body) {
        store.load(CrmCompany.class, ctx, CrmObject.COMPANY, CrmAction.UPDATE, companyId, "company");
        Map<String, Object> b = new LinkedHashMap<>(body == null ? Map.of() : body);
        String playbook = b.get("playbook") == null ? null : String.valueOf(b.get("playbook")).toUpperCase(Locale.ROOT);
        String rawPlaybook = b.get("playbook") == null ? null : String.valueOf(b.get("playbook")).trim();
        b.remove("playbook"); b.remove("steps");
        CrmSuccessPlan p = store.create(CrmSuccessPlan.class, b, FIELDS);
        p.setCompanyId(companyId);
        if (playbook != null && !playbook.isBlank()) {
            if (rawPlaybook != null && rawPlaybook.startsWith("CUSTOM:")) playbook = rawPlaybook;   // custom ids are case-sensitive
            Map<String, List<Object[]>> all = playbooks(ctx);
            if (!all.containsKey(playbook)) throw CrmException.invalid("Choose one of the playbooks: " + String.join(", ", all.keySet()) + ".");
            p.setPlaybook(playbook);
            LocalDate start = LocalDate.now();
            for (Object[] s : all.get(playbook)) { CrmSuccessPlan.Step st = step((String) s[0]); if (!(s.length > 4 && s[4] != null)) st.setDueDate(start.plusDays((Integer) s[1])); if (s.length > 2 && s[2] != null) st.setAuto((String) s[2]); if (s.length > 3) st.setAutoArg((String) s[3]); if (s.length > 4) st.setWaitFor((String) s[4]); p.getSteps().add(st); }
            if (p.getTitle() == null || p.getTitle().isBlank()) p.setTitle(playbook.startsWith("CUSTOM:") ? customName(ctx, playbook) + " plan" : playbook.charAt(0) + playbook.substring(1).toLowerCase(Locale.ROOT).replace('_', ' ') + " plan");
        }
        check(p);
        CrmSuccessPlan saved = store.insert(p, ctx, CrmObject.COMPANY);
        audit.record(ctx, "CREATE", "SUCCESS_PLAN", saved.getId(), Map.of("title", Arrays.asList(null, saved.getTitle()), "companyId", Arrays.asList(null, companyId)), null);
        return saved;
    }

    public CrmSuccessPlan update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmSuccessPlan p = load(ctx, id, CrmAction.UPDATE);
        Map<String, CrmSuccessPlan.Step> stored = new HashMap<>();
        for (CrmSuccessPlan.Step s : p.getSteps()) { CrmSuccessPlan.Step c = new CrmSuccessPlan.Step(); c.setAuto(s.getAuto()); c.setAutoArg(s.getAutoArg()); c.setAutoRanAt(s.getAutoRanAt()); c.setAutoResult(s.getAutoResult()); c.setEventAt(s.getEventAt()); stored.put(s.getId(), c); }
        List<CrmSuccessPlan.Step> before = new ArrayList<>(p.getSteps());
        Map<String, Object> changes = store.patch(p, body, FIELDS);
        // a step sent without its id keeps the identity (and what the system recorded for it) of the step that was in that place with the same text
        Set<String> sent = new HashSet<>(); for (CrmSuccessPlan.Step s : p.getSteps()) if (s.getId() != null && !s.getId().isBlank()) sent.add(s.getId());
        for (int i = 0; i < p.getSteps().size(); i++) {
            CrmSuccessPlan.Step s = p.getSteps().get(i);
            if ((s.getId() == null || s.getId().isBlank()) && i < before.size() && before.get(i).getId() != null && !sent.contains(before.get(i).getId()) && Objects.equals(before.get(i).getText(), s.getText())) { s.setId(before.get(i).getId()); sent.add(s.getId()); }
        }
        for (CrmSuccessPlan.Step s : p.getSteps()) { if (s.getId() == null || s.getId().isBlank()) s.setId(UUID.randomUUID().toString().substring(0, 8)); }
        check(p);
        for (CrmSuccessPlan.Step s : p.getSteps()) {      // what the system did is the system's to say: a client can't clear it (which would run the action again) or set it
            CrmSuccessPlan.Step was = stored.get(s.getId());
            s.setAutoRanAt(was == null ? null : was.getAutoRanAt()); s.setAutoResult(was == null ? null : was.getAutoResult()); s.setEventAt(was == null ? null : was.getEventAt());
            if ("CREATE_TICKET".equals(s.getAuto()) && (was == null || !"CREATE_TICKET".equals(was.getAuto()) || !Objects.equals(was.getAutoArg(), s.getAutoArg()))) ctx.require(CrmObject.TICKET, CrmAction.CREATE);   // the job opens it as an administrator, so the person adding it must be allowed to
        }
        CrmSuccessPlan saved = store.save(p, ctx, body != null && body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "SUCCESS_PLAN", id, changes, null);
        return saved;
    }

    /** Ticks a step on or off. The person who ticked it is recorded. */
    public CrmSuccessPlan setStepDone(CrmContext.Ctx ctx, String id, String stepId, boolean done) {
        CrmSuccessPlan p = load(ctx, id, CrmAction.UPDATE);
        CrmSuccessPlan.Step s = p.getSteps().stream().filter(x -> stepId != null && stepId.equals(x.getId())).findFirst().orElseThrow(() -> CrmException.notFound("step"));
        s.setDone(done); s.setDoneBy(done ? ctx.email() : null);
        CrmSuccessPlan saved = store.save(p, ctx, null);
        audit.record(ctx, "UPDATE", "SUCCESS_PLAN", id, Map.of("step " + stepId, Arrays.asList(!done, done)), null);
        return saved;
    }

    public void remove(CrmContext.Ctx ctx, String id) {
        CrmSuccessPlan p = load(ctx, id, CrmAction.UPDATE);
        p.setArchived(true); p.setArchivedAt(java.time.Instant.now());
        store.save(p, ctx, null);
        audit.record(ctx, "ARCHIVE", "SUCCESS_PLAN", id, Map.of("archived", Arrays.asList(false, true)), null);
    }

    private CrmSuccessPlan load(CrmContext.Ctx ctx, String id, CrmAction action) {
        CrmSuccessPlan p = id == null ? null : store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org()).and("archived").is(false)), CrmSuccessPlan.class);
        if (p == null) throw CrmException.notFound("plan");
        store.load(CrmCompany.class, ctx, CrmObject.COMPANY, action, p.getCompanyId(), "plan");   // same reach as the company it belongs to
        return p;
    }

    private String customName(CrmContext.Ctx ctx, String key) {
        org.bson.Document d = store.mongo().findOne(Query.query(Criteria.where("_id").is(key.substring(7)).and("organizationId").is(ctx.org())), org.bson.Document.class, CUSTOM);
        return d == null ? "Custom" : d.getString("name");
    }

    private static CrmSuccessPlan.Step step(String text) { CrmSuccessPlan.Step s = new CrmSuccessPlan.Step(); s.setId(UUID.randomUUID().toString().substring(0, 8)); s.setText(text); return s; }

    private static void check(CrmSuccessPlan p) {
        if (p.getTitle() == null || p.getTitle().isBlank() || p.getTitle().length() > 120) throw CrmException.invalid("Give the plan a title of up to 120 characters.");
        p.setTitle(p.getTitle().trim());
        if (p.getGoal() != null && p.getGoal().length() > 500) throw CrmException.invalid("The goal can be up to 500 characters.");
        if (!STATUSES.contains(p.getStatus())) throw CrmException.invalid("The status is one of " + STATUSES + ".");
        if (p.getSteps().size() > 50) throw CrmException.invalid("A plan can have up to 50 steps.");
        for (CrmSuccessPlan.Step s : p.getSteps()) {
            if (s.getText() == null || s.getText().isBlank() || s.getText().length() > 200) throw CrmException.invalid("Every step needs text of up to 200 characters.");
            if (s.getId() == null || s.getId().isBlank()) s.setId(UUID.randomUUID().toString().substring(0, 8));
            if (s.getAuto() != null && s.getAuto().isBlank()) s.setAuto(null);
            if (s.getWaitFor() != null && s.getWaitFor().isBlank()) s.setWaitFor(null);
            if (s.getAuto() != null) s.setAuto(s.getAuto().trim().toUpperCase(Locale.ROOT));
            if (s.getWaitFor() != null) s.setWaitFor(s.getWaitFor().trim().toUpperCase(Locale.ROOT));
            s.setAutoArg(checkAction(s.getAuto(), s.getAutoArg(), s.getWaitFor()));
        }
    }
}
