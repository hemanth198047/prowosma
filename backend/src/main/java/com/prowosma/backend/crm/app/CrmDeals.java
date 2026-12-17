package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

@Service
public class CrmDeals {
    static final Set<String> FIELDS = Set.of("name", "companyId", "contactIds", "leadId", "partnerId", "pipelineId", "amount", "currency", "probability", "expectedCloseDate", "dealType", "source", "nextStep", "description", "competitors", "risks", "teamEmails", "recurringAmount", "oneTimeAmount", "tags", "customFields", "ownerEmail");

    private final CrmStore store;
    private final CrmAudit audit;
    private final CrmPipelines pipelines;
    private final CrmAutomation automation;
    private final CrmCustomFields custom;

    public CrmDeals(CrmStore store, CrmAudit audit, CrmPipelines pipelines, CrmAutomation automation, CrmCustomFields custom) { this.custom = custom; this.store = store; this.audit = audit; this.pipelines = pipelines; this.automation = automation; }

    public CrmStore.Page<CrmDeal> list(CrmContext.Ctx ctx, String q, String pipelineId, String stageId, String status, String companyId, boolean archived, int page, int size, String sort, boolean desc) {
        List<Criteria> parts = new ArrayList<>();
        if (pipelineId != null && !pipelineId.isBlank()) parts.add(Criteria.where("pipelineId").is(pipelineId));
        if (stageId != null && !stageId.isBlank()) parts.add(Criteria.where("stageId").is(stageId));
        if (status != null && !status.isBlank()) parts.add(Criteria.where("status").is(status));
        if (companyId != null && !companyId.isBlank()) parts.add(Criteria.where("companyId").is(companyId));
        return store.page(CrmDeal.class, ctx, CrmObject.DEAL, CrmStore.and(parts.toArray(Criteria[]::new)), q, List.of("name", "nextStep"), archived, sort, desc, page, size);
    }

    public CrmDeal get(CrmContext.Ctx ctx, String id) { return store.load(CrmDeal.class, ctx, CrmObject.DEAL, CrmAction.READ, id, "deal"); }

    public CrmDeal create(CrmContext.Ctx ctx, Map<String, Object> body) {
        ctx.require(CrmObject.DEAL, CrmAction.CREATE);
        CrmDeal d = store.create(CrmDeal.class, body, ctx.can(CrmObject.DEAL, CrmAction.ASSIGN) ? FIELDS : CrmParties.without(FIELDS, "ownerEmail"));
        if (d.getName() == null || d.getName().isBlank()) throw CrmException.invalid("A deal needs a name.");
        d.setName(d.getName().trim());
        custom.check(ctx, "DEAL", d.getCustomFields());
        CrmPipeline p = d.getPipelineId() == null || d.getPipelineId().isBlank() ? pipelines.defaultOf(ctx) : pipelines.get(ctx, d.getPipelineId());
        d.setPipelineId(p.getId());
        List<CrmPipeline.Stage> stages = p.getStages().stream().sorted(Comparator.comparingInt(CrmPipeline.Stage::getOrder)).toList();
        CrmPipeline.Stage first = stages.stream().filter(s -> "OPEN".equals(s.getType())).findFirst().orElseThrow(() -> CrmException.invalid("This pipeline has no open stage."));
        String wanted = body.get("stageId") instanceof String s && !s.isBlank() ? s : first.getId();
        CrmPipeline.Stage stage = stages.stream().filter(s -> s.getId().equals(wanted)).findFirst().orElseThrow(() -> CrmException.invalid("That stage isn't in this pipeline."));
        if (!"OPEN".equals(stage.getType())) throw CrmException.invalid("A new deal starts in an open stage. Close it after it's created.");
        d.setStageId(stage.getId()); d.setStageEnteredAt(Instant.now());
        d.setCurrency(d.getCurrency() == null || d.getCurrency().isBlank() ? p.getCurrency() : d.getCurrency().toUpperCase(Locale.ROOT));
        checkMoney(d);
        links(ctx, d);
        if (!d.isProbabilityManual() && !body.containsKey("probability")) d.setProbability(stage.getProbability());
        checkProbability(d);
        d.setStatus("OPEN");
        // a rep must be able to reach the deal they create
        CrmDeal saved = store.insert(d, ctx, CrmObject.DEAL);
        history(ctx, saved, null, stage, "Deal created");
        audit.record(ctx, "CREATE", "DEAL", saved.getId(), Map.of("name", Arrays.asList(null, saved.getName()), "amount", Arrays.asList(null, saved.getAmount())), null);
        automation.fire(ctx, "DEAL_CREATED", "DEAL", saved.getId(), saved);
        return saved;
    }

    public CrmDeal update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmDeal d = store.load(CrmDeal.class, ctx, CrmObject.DEAL, CrmAction.UPDATE, id, "deal");
        if (!"OPEN".equals(d.getStatus())) throw CrmException.conflict("DEAL_CLOSED", "This deal is closed. Reopen it to change it.");
        if (body.containsKey("ownerEmail")) ctx.require(CrmObject.DEAL, CrmAction.ASSIGN);
        String pipeline = d.getPipelineId();
        Set<String> allowed = new HashSet<>(ctx.can(CrmObject.DEAL, CrmAction.ASSIGN) ? FIELDS : CrmParties.without(FIELDS, "ownerEmail"));
        allowed.remove("pipelineId"); // a deal changes pipeline only through an explicit move
        Map<String, Object> changes = store.patch(d, body, allowed);
        if (body.containsKey("probability")) d.setProbabilityManual(true);
        d.setPipelineId(pipeline);
        d.setCurrency(d.getCurrency() == null ? "INR" : d.getCurrency().toUpperCase(Locale.ROOT));
        checkMoney(d); checkProbability(d); links(ctx, d);
        custom.check(ctx, "DEAL", d.getCustomFields());
        CrmDeal saved = store.save(d, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "DEAL", id, changes, null);
        return saved;
    }

    /** Moves a deal to another stage of its pipeline, enforcing the stage rules. Moving to a won/lost stage closes it. */
    public CrmDeal moveStage(CrmContext.Ctx ctx, String id, String toStageId, String lostReason, String note, boolean reopen) {
        CrmDeal d = store.load(CrmDeal.class, ctx, CrmObject.DEAL, CrmAction.UPDATE, id, "deal");
        CrmPipeline p = pipelines.get(ctx, d.getPipelineId());
        List<StageRules.StageDef> defs = CrmPipelines.defs(p);
        if (reopen && "OPEN".equals(d.getStatus())) reopen = false;
        Set<String> filled = new HashSet<>();
        if (d.getAmount() != null) filled.add("amount");
        if (d.getExpectedCloseDate() != null) filled.add("expectedCloseDate");
        if (d.getCompanyId() != null) filled.add("companyId");
        if (d.getContactIds() != null && !d.getContactIds().isEmpty()) filled.add("contactIds");
        if (d.getNextStep() != null && !d.getNextStep().isBlank()) filled.add("nextStep");
        List<String> problems = StageRules.validateMove(defs, d.getStageId(), toStageId, filled, lostReason, reopen);
        if (!problems.isEmpty()) throw new CrmException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY, "STAGE_RULES", String.join(" ", problems)).with("problems", problems);
        CrmPipeline.Stage from = p.getStages().stream().filter(s -> s.getId().equals(d.getStageId())).findFirst().orElse(null);
        CrmPipeline.Stage to = p.getStages().stream().filter(s -> s.getId().equals(toStageId)).findFirst().orElseThrow();
        String beforeStatus = d.getStatus();
        d.setStageId(to.getId()); d.setStageEnteredAt(Instant.now());
        if (!d.isProbabilityManual() || !"OPEN".equals(to.getType())) d.setProbability(to.getProbability());
        switch (to.getType()) {
            case "WON" -> { d.setStatus("WON"); d.setActualCloseDate(LocalDate.now()); d.setLostReason(null); if (note != null && !note.isBlank()) d.setWinReason(note.trim()); }
            case "LOST" -> { d.setStatus("LOST"); d.setActualCloseDate(LocalDate.now()); d.setLostReason(lostReason.trim()); }
            default -> { d.setStatus("OPEN"); d.setActualCloseDate(null); d.setLostReason(null); }
        }
        CrmDeal saved = store.save(d, ctx, null);
        history(ctx, saved, from, to, note);
        Map<String, Object> ch = new LinkedHashMap<>();
        ch.put("stage", Arrays.asList(from == null ? null : from.getName(), to.getName()));
        if (!Objects.equals(beforeStatus, saved.getStatus())) ch.put("status", Arrays.asList(beforeStatus, saved.getStatus()));
        audit.record(ctx, reopen ? "REOPEN" : "MOVE_STAGE", "DEAL", id, ch, lostReason);
        if ("WON".equals(saved.getStatus()) && saved.getCompanyId() != null) promoteToCustomer(ctx, saved);
        automation.fire(ctx, "DEAL_STAGE_CHANGED", "DEAL", saved.getId(), saved);
        return saved;
    }

    /** Winning a deal makes its company a customer (once), so customer success and renewals have something to work with. */
    private void promoteToCustomer(CrmContext.Ctx ctx, CrmDeal d) {
        com.mongodb.client.result.UpdateResult r = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(d.getCompanyId()).and("organizationId").is(ctx.org()).and("type").is("PROSPECT")),
                new org.springframework.data.mongodb.core.query.Update().set("type", "CUSTOMER").set("lifecycleStage", "CUSTOMER"), CrmCompany.class);
        if (r != null && r.getModifiedCount() > 0) audit.record(ctx, "UPDATE", "COMPANY", d.getCompanyId(), Map.of("type", Arrays.asList("PROSPECT", "CUSTOMER")), "Deal won: " + d.getName());
    }

    public List<CrmStageHistory> history(CrmContext.Ctx ctx, String dealId) {
        get(ctx, dealId); // proves the caller may see the deal
        return store.mongo().find(new Query(Criteria.where("organizationId").is(ctx.org()).and("dealId").is(dealId)).with(Sort.by("changedAt")), CrmStageHistory.class);
    }

    /** Open deals per stage with counts, totals and weighted totals, for the board header. Scoped to what the caller may read. */
    public List<Map<String, Object>> board(CrmContext.Ctx ctx, String pipelineId) {
        CrmPipeline p = pipelineId == null || pipelineId.isBlank() ? pipelines.defaultOf(ctx) : pipelines.get(ctx, pipelineId);
        CrmStore.Page<CrmDeal> all = store.page(CrmDeal.class, ctx, CrmObject.DEAL, Criteria.where("pipelineId").is(p.getId()).and("status").is("OPEN"), null, List.of(), false, "stageEnteredAt", true, 0, CrmStore.MAX_PAGE);
        List<Map<String, Object>> cols = new ArrayList<>();
        for (CrmPipeline.Stage s : p.getStages().stream().sorted(Comparator.comparingInt(CrmPipeline.Stage::getOrder)).toList()) {
            if (!"OPEN".equals(s.getType())) continue;
            List<CrmDeal> in = all.items().stream().filter(x -> s.getId().equals(x.getStageId())).toList();
            BigDecimal total = BigDecimal.ZERO, weighted = BigDecimal.ZERO;
            for (CrmDeal x : in) if (x.getAmount() != null && p.getCurrency().equals(x.getCurrency())) { total = total.add(x.getAmount()); weighted = weighted.add(CrmMoney.weighted(x.getAmount(), x.getProbability(), x.getCurrency())); }
            Map<String, Object> col = new LinkedHashMap<>();
            col.put("stage", s); col.put("deals", in); col.put("count", in.size()); col.put("total", total); col.put("weighted", weighted); col.put("currency", p.getCurrency());
            cols.add(col);
        }
        return cols;
    }

    private void checkMoney(CrmDeal d) {
        if (!CrmMoney.validCurrency(d.getCurrency())) throw CrmException.invalid("\"" + d.getCurrency() + "\" isn't a currency code.");
        if (d.getAmount() != null) {
            if (d.getAmount().signum() < 0) throw CrmException.invalid("A deal amount can't be negative.");
            d.setAmount(CrmMoney.round(d.getAmount(), d.getCurrency()));
        }
    }

    private void checkProbability(CrmDeal d) { if (d.getProbability() < 0 || d.getProbability() > 100) throw CrmException.invalid("Probability is 0 to 100."); }

    private void links(CrmContext.Ctx ctx, CrmDeal d) {
        if (d.getCompanyId() != null && !d.getCompanyId().isBlank()) store.loadForLink(CrmCompany.class, ctx, CrmObject.COMPANY, d.getCompanyId(), "company"); else d.setCompanyId(null);
        if (d.getPartnerId() != null && !d.getPartnerId().isBlank()) store.loadForLink(CrmPartner.class, ctx, CrmObject.PARTNER, d.getPartnerId(), "partner"); else d.setPartnerId(null);
        if (d.getContactIds() == null) d.setContactIds(new ArrayList<>());
        for (String cid : d.getContactIds()) store.loadForLink(CrmContact.class, ctx, CrmObject.CONTACT, cid, "contact");
    }

    private void history(CrmContext.Ctx ctx, CrmDeal d, CrmPipeline.Stage from, CrmPipeline.Stage to, String note) {
        CrmStageHistory h = new CrmStageHistory();
        h.setOrganizationId(ctx.org()); h.setDealId(d.getId());
        h.setFromStageId(from == null ? null : from.getId()); h.setToStageId(to.getId());
        h.setFromStageName(from == null ? null : from.getName()); h.setToStageName(to.getName());
        h.setChangedBy(ctx.email()); h.setChangedAt(Instant.now());
        if (from != null) {
            CrmStageHistory prev = store.mongo().findOne(new Query(Criteria.where("organizationId").is(ctx.org()).and("dealId").is(d.getId())).with(Sort.by(Sort.Direction.DESC, "changedAt")), CrmStageHistory.class);
            if (prev != null && prev.getChangedAt() != null) h.setSecondsInPreviousStage(Duration.between(prev.getChangedAt(), h.getChangedAt()).getSeconds());
        }
        h.setAmount(d.getAmount()); h.setCurrency(d.getCurrency()); h.setProbability(d.getProbability()); h.setExpectedCloseDate(d.getExpectedCloseDate()); h.setNote(note);
        store.mongo().insert(h);
    }
}
