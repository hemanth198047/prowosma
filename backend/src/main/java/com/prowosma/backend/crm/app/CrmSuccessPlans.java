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

    public Map<String, List<Object[]>> playbooks() { return PLAYBOOKS; }

    public List<CrmSuccessPlan> forCompany(CrmContext.Ctx ctx, String companyId) {
        store.load(CrmCompany.class, ctx, CrmObject.COMPANY, CrmAction.READ, companyId, "company");
        return store.mongo().find(new Query(Criteria.where("organizationId").is(ctx.org()).and("companyId").is(companyId).and("archived").is(false)).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(100), CrmSuccessPlan.class);
    }

    public CrmSuccessPlan create(CrmContext.Ctx ctx, String companyId, Map<String, Object> body) {
        store.load(CrmCompany.class, ctx, CrmObject.COMPANY, CrmAction.UPDATE, companyId, "company");
        Map<String, Object> b = new LinkedHashMap<>(body == null ? Map.of() : body);
        String playbook = b.get("playbook") == null ? null : String.valueOf(b.get("playbook")).toUpperCase(Locale.ROOT);
        b.remove("playbook"); b.remove("steps");
        CrmSuccessPlan p = store.create(CrmSuccessPlan.class, b, FIELDS);
        p.setCompanyId(companyId);
        if (playbook != null && !playbook.isBlank()) {
            if (!PLAYBOOKS.containsKey(playbook)) throw CrmException.invalid("Choose one of the playbooks: " + String.join(", ", PLAYBOOKS.keySet()) + ".");
            p.setPlaybook(playbook);
            LocalDate start = LocalDate.now();
            for (Object[] s : PLAYBOOKS.get(playbook)) { CrmSuccessPlan.Step st = step((String) s[0]); st.setDueDate(start.plusDays((Integer) s[1])); p.getSteps().add(st); }
            if (p.getTitle() == null || p.getTitle().isBlank()) p.setTitle(playbook.charAt(0) + playbook.substring(1).toLowerCase(Locale.ROOT).replace('_', ' ') + " plan");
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
