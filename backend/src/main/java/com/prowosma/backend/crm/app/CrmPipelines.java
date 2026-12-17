package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.CrmPipeline;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class CrmPipelines {
    private final CrmStore store;
    private final CrmAudit audit;

    public CrmPipelines(CrmStore store, CrmAudit audit) { this.store = store; this.audit = audit; }

    public static List<CrmPipeline.Stage> defaultStages() {
        Object[][] rows = {
                {"qualification", "Qualification", 10, "OPEN", List.of()},
                {"discovery", "Discovery", 25, "OPEN", List.of()},
                {"proposal", "Proposal", 50, "OPEN", List.of("amount", "expectedCloseDate")},
                {"negotiation", "Negotiation", 75, "OPEN", List.of("amount", "expectedCloseDate")},
                {"won", "Closed won", 100, "WON", List.of("amount")},
                {"lost", "Closed lost", 0, "LOST", List.of()}};
        List<CrmPipeline.Stage> out = new ArrayList<>();
        int i = 0;
        for (Object[] r : rows) {
            CrmPipeline.Stage s = new CrmPipeline.Stage();
            s.setId((String) r[0]); s.setName((String) r[1]); s.setOrder(i++); s.setProbability((Integer) r[2]); s.setType((String) r[3]);
            @SuppressWarnings("unchecked") List<String> req = (List<String>) r[4];
            s.setRequiredFields(new ArrayList<>(req));
            out.add(s);
        }
        return out;
    }

    public static List<StageRules.StageDef> defs(CrmPipeline p) {
        List<StageRules.StageDef> out = new ArrayList<>();
        for (CrmPipeline.Stage s : p.getStages())
            out.add(new StageRules.StageDef(s.getId(), s.getName(), s.getOrder(), s.getProbability(), StageRules.Type.valueOf(s.getType()),
                    s.getRequiredFields() == null ? List.of() : s.getRequiredFields(), s.getAllowedNext() == null ? List.of() : s.getAllowedNext()));
        return out;
    }

    /** Every workspace gets a working sales pipeline the first time anyone opens the CRM. */
    public List<CrmPipeline> list(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.PIPELINE, CrmAction.READ);
        List<CrmPipeline> all = store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org()).and("archived").is(false)), CrmPipeline.class);
        if (all.isEmpty()) {
            CrmPipeline p = new CrmPipeline();
            p.setName("Sales pipeline"); p.setDefaultPipeline(true); p.setStages(defaultStages());
            p.setOwnerEmail(ctx.email()); p.setOrganizationId(ctx.org());
            p.setCreatedBy(ctx.email()); p.setUpdatedBy(ctx.email()); p.setCreatedAt(java.time.Instant.now()); p.setUpdatedAt(p.getCreatedAt());
            store.mongo().insert(p);
            audit.record(ctx, "CREATE", "PIPELINE", p.getId(), Map.of("name", List.of("", p.getName())), "Default pipeline created on first use");
            all = new ArrayList<>(List.of(p));
        }
        return all;
    }

    public CrmPipeline get(CrmContext.Ctx ctx, String id) {
        return list(ctx).stream().filter(p -> p.getId().equals(id)).findFirst().orElseThrow(() -> CrmException.notFound("pipeline"));
    }

    public CrmPipeline defaultOf(CrmContext.Ctx ctx) {
        List<CrmPipeline> all = list(ctx);
        return all.stream().filter(CrmPipeline::isDefaultPipeline).findFirst().orElse(all.get(0));
    }

    /** Admin edit of the stages. Deals sitting in a stage that would disappear block the change. */
    @SuppressWarnings("unchecked")
    public CrmPipeline update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        ctx.require(CrmObject.PIPELINE, CrmAction.CONFIGURE);
        CrmPipeline p = get(ctx, id);
        String name = body.get("name") instanceof String s && !s.isBlank() ? s.trim() : p.getName();
        List<CrmPipeline.Stage> stages = p.getStages();
        if (body.get("stages") instanceof List<?> raw) {
            stages = new ArrayList<>();
            int i = 0;
            for (Object o : raw) {
                if (!(o instanceof Map<?, ?> m)) throw CrmException.invalid("Each stage needs a name.");
                CrmPipeline.Stage s = new CrmPipeline.Stage();
                String sid = m.get("id") instanceof String x && !x.isBlank() ? x : UUID.randomUUID().toString().substring(0, 8);
                s.setId(sid); s.setName(String.valueOf(m.get("name"))); s.setOrder(i++);
                s.setProbability(m.get("probability") instanceof Number n ? n.intValue() : 0);
                s.setType(m.get("type") == null ? "OPEN" : String.valueOf(m.get("type")));
                s.setRequiredFields(m.get("requiredFields") instanceof List<?> l ? (List<String>) l : new ArrayList<>());
                s.setAllowedNext(m.get("allowedNext") instanceof List<?> l ? (List<String>) l : new ArrayList<>());
                stages.add(s);
            }
            try { stages.forEach(s -> StageRules.Type.valueOf(s.getType())); } catch (IllegalArgumentException e) { throw CrmException.invalid("A stage type must be OPEN, WON or LOST."); }
            CrmPipeline probe = new CrmPipeline(); probe.setStages(stages);
            List<String> problems = StageRules.validateStages(defs(probe));
            if (!problems.isEmpty()) throw CrmException.invalid(String.join(" ", problems));
            Set<String> keep = new HashSet<>(); stages.forEach(s -> keep.add(s.getId()));
            for (CrmPipeline.Stage old : p.getStages()) if (!keep.contains(old.getId())) {
                long inUse = store.mongo().count(Query.query(Criteria.where("organizationId").is(ctx.org()).and("pipelineId").is(p.getId()).and("stageId").is(old.getId())), com.prowosma.backend.crm.model.CrmDeal.class);
                if (inUse > 0) throw CrmException.conflict("STAGE_IN_USE", inUse + " deal(s) are in \"" + old.getName() + "\". Move them to another stage before removing it.");
            }
        }
        Map<String, Object> changes = new LinkedHashMap<>();
        if (!name.equals(p.getName())) changes.put("name", Arrays.asList(p.getName(), name));
        changes.put("stages", "updated");
        p.setName(name); p.setStages(stages);
        CrmPipeline saved = store.save(p, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        audit.record(ctx, "UPDATE", "PIPELINE", p.getId(), changes, null);
        return saved;
    }
}
