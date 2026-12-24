package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.CrmCompany;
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
 * change that company. Playbooks are fixed starting checklists, not automations: nothing happens by itself when a plan is created.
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
    private static final Set<String> STATUSES = Set.of("ACTIVE", "DONE", "CANCELLED");

    private final CrmStore store;
    private final CrmAudit audit;

    public CrmSuccessPlans(CrmStore store, CrmAudit audit) { this.store = store; this.audit = audit; }

    static final String CUSTOM = "crm_playbooks";

    /** The built-in playbooks plus this workspace's own, keyed "CUSTOM:id". */
    public Map<String, List<Object[]>> playbooks(CrmContext.Ctx ctx) {
        Map<String, List<Object[]>> all = new LinkedHashMap<>(PLAYBOOKS);
        for (org.bson.Document d : customDocs(ctx.org())) {
            List<Object[]> steps = new ArrayList<>();
            for (Object o : (List<?>) d.get("steps")) { org.bson.Document st = (org.bson.Document) o; steps.add(new Object[]{st.getString("text"), st.getInteger("days", 0)}); }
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
            steps.add(new org.bson.Document("text", text).append("days", days));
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
            for (Object[] s : all.get(playbook)) { CrmSuccessPlan.Step st = step((String) s[0]); st.setDueDate(start.plusDays((Integer) s[1])); p.getSteps().add(st); }
            if (p.getTitle() == null || p.getTitle().isBlank()) p.setTitle(playbook.startsWith("CUSTOM:") ? customName(ctx, playbook) + " plan" : playbook.charAt(0) + playbook.substring(1).toLowerCase(Locale.ROOT).replace('_', ' ') + " plan");
        }
        check(p);
        CrmSuccessPlan saved = store.insert(p, ctx, CrmObject.COMPANY);
        audit.record(ctx, "CREATE", "SUCCESS_PLAN", saved.getId(), Map.of("title", Arrays.asList(null, saved.getTitle()), "companyId", Arrays.asList(null, companyId)), null);
        return saved;
    }

    public CrmSuccessPlan update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmSuccessPlan p = load(ctx, id, CrmAction.UPDATE);
        Map<String, Object> changes = store.patch(p, body, FIELDS);
        for (CrmSuccessPlan.Step s : p.getSteps()) { if (s.getId() == null || s.getId().isBlank()) s.setId(UUID.randomUUID().toString().substring(0, 8)); }
        check(p);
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
        }
    }
}
