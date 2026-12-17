package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

/**
 * Campaigns and what came of them. Leads carry a campaign id; performance is counted from those leads and from the deals they were
 * converted into, scoped to what the caller may read. Sending campaign e-mail is not part of this: no mail provider is connected.
 */
@Service
public class CrmMarketing {
    static final Set<String> FIELDS = Set.of("name", "type", "status", "startDate", "endDate", "budget", "actualCost", "currency", "goal", "description", "tags", "customFields");
    static final Set<String> TYPES = Set.of("EMAIL", "EVENT", "WEBINAR", "ADS", "SOCIAL", "CONTENT", "OTHER");
    static final Set<String> STATUSES = Set.of("PLANNED", "ACTIVE", "COMPLETED", "CANCELLED");

    private final CrmStore store;
    private final CrmAudit audit;

    public CrmMarketing(CrmStore store, CrmAudit audit) { this.store = store; this.audit = audit; }

    public CrmStore.Page<CrmCampaign> list(CrmContext.Ctx ctx, String q, String status, int page, int size) {
        Criteria extra = status == null || status.isBlank() ? null : Criteria.where("status").is(status);
        return store.page(CrmCampaign.class, ctx, CrmObject.CAMPAIGN, extra, q, List.of("name", "goal"), false, "createdAt", true, page, size);
    }

    public CrmCampaign get(CrmContext.Ctx ctx, String id) { return store.load(CrmCampaign.class, ctx, CrmObject.CAMPAIGN, CrmAction.READ, id, "campaign"); }

    public CrmCampaign create(CrmContext.Ctx ctx, Map<String, Object> body) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.CREATE);
        CrmCampaign c = store.create(CrmCampaign.class, body, FIELDS);
        check(c);
        CrmCampaign saved = store.insert(c, ctx, CrmObject.CAMPAIGN);
        audit.record(ctx, "CREATE", "CAMPAIGN", saved.getId(), Map.of("name", Arrays.asList(null, saved.getName())), null);
        return saved;
    }

    public CrmCampaign update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmCampaign c = store.load(CrmCampaign.class, ctx, CrmObject.CAMPAIGN, CrmAction.UPDATE, id, "campaign");
        Map<String, Object> changes = store.patch(c, body, FIELDS);
        check(c);
        CrmCampaign saved = store.save(c, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "CAMPAIGN", id, changes, null);
        return saved;
    }

    private void check(CrmCampaign c) {
        if (c.getName() == null || c.getName().isBlank()) throw CrmException.invalid("A campaign needs a name.");
        c.setName(c.getName().trim());
        if (!TYPES.contains(c.getType())) throw CrmException.invalid("Choose a campaign type: " + String.join(", ", new TreeSet<>(TYPES)) + ".");
        if (!STATUSES.contains(c.getStatus())) throw CrmException.invalid("Choose a campaign status.");
        if (c.getStartDate() != null && c.getEndDate() != null && c.getEndDate().isBefore(c.getStartDate())) throw CrmException.invalid("The end date is before the start date.");
        if (!CrmMoney.validCurrency(c.getCurrency())) throw CrmException.invalid("\"" + c.getCurrency() + "\" isn't a currency code.");
        for (BigDecimal v : new BigDecimal[]{c.getBudget(), c.getActualCost()}) if (v != null && v.signum() < 0) throw CrmException.invalid("Budget and cost can't be negative.");
        if (c.getBudget() != null) c.setBudget(CrmMoney.round(c.getBudget(), c.getCurrency()));
        if (c.getActualCost() != null) c.setActualCost(CrmMoney.round(c.getActualCost(), c.getCurrency()));
    }

    /** Leads, conversions, won revenue and cost per lead for one campaign. Counts only records the caller may read; says so when part is hidden. */
    public Map<String, Object> performance(CrmContext.Ctx ctx, String id) {
        CrmCampaign c = get(ctx, id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("campaignId", id); out.put("name", c.getName());
        if (!ctx.can(CrmObject.LEAD, CrmAction.READ)) { out.put("leadsHidden", true); return out; }
        CrmStore.Page<CrmLead> leads = store.page(CrmLead.class, ctx, CrmObject.LEAD, Criteria.where("campaignId").is(id), null, List.of(), false, "createdAt", true, 0, CrmStore.MAX_PAGE);
        long converted = leads.items().stream().filter(l -> "CONVERTED".equals(l.getStatus())).count();
        long hot = leads.items().stream().filter(l -> "HOT".equals(l.getScoreCategory())).count();
        out.put("leads", leads.total()); out.put("hotLeads", hot); out.put("converted", converted);
        out.put("isPartial", leads.total() > leads.items().size());
        List<String> dealIds = leads.items().stream().map(CrmLead::getConvertedDealId).filter(Objects::nonNull).toList();
        Map<String, BigDecimal> won = new TreeMap<>();
        long wonCount = 0;
        if (!dealIds.isEmpty() && ctx.can(CrmObject.DEAL, CrmAction.READ)) {
            List<CrmDeal> deals = store.page(CrmDeal.class, ctx, CrmObject.DEAL, Criteria.where("_id").in(dealIds).and("status").is("WON"), null, List.of(), false, "createdAt", true, 0, CrmStore.MAX_PAGE).items();
            for (CrmDeal d : deals) if (d.getAmount() != null) { won.merge(d.getCurrency(), d.getAmount(), BigDecimal::add); wonCount++; }
        }
        out.put("dealsWon", wonCount); out.put("wonValueByCurrency", won);
        if (c.getActualCost() != null && leads.total() > 0) out.put("costPerLead", c.getActualCost().divide(BigDecimal.valueOf(leads.total()), 2, java.math.RoundingMode.HALF_UP));
        out.put("currency", c.getCurrency());
        return out;
    }
}
