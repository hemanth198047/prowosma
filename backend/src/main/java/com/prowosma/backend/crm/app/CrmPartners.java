package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

/** Partners (resellers, referrers, agencies) and what they brought in. */
@Service
public class CrmPartners {
    static final Set<String> FIELDS = Set.of("name", "type", "status", "tier", "companyId", "contactName", "contactEmail", "commissionPct", "notes", "tags", "customFields", "ownerEmail");
    static final Set<String> TYPES = Set.of("RESELLER", "REFERRAL", "TECHNOLOGY", "AGENCY"), STATUSES = Set.of("ACTIVE", "PENDING", "INACTIVE");
    private final CrmStore store;
    private final CrmAudit audit;

    public CrmPartners(CrmStore store, CrmAudit audit) { this.store = store; this.audit = audit; }

    public CrmStore.Page<CrmPartner> list(CrmContext.Ctx ctx, String q, String status, int page, int size) {
        Criteria extra = status == null || status.isBlank() ? null : Criteria.where("status").is(status);
        return store.page(CrmPartner.class, ctx, CrmObject.PARTNER, extra, q, List.of("name", "contactName", "tier"), false, "name", false, page, size);
    }

    public CrmPartner get(CrmContext.Ctx ctx, String id) { ctx.require(CrmObject.PARTNER, CrmAction.READ); return store.load(CrmPartner.class, ctx, CrmObject.PARTNER, CrmAction.READ, id, "partner"); }

    private void check(CrmContext.Ctx ctx, CrmPartner p) {
        if (p.getName() == null || p.getName().isBlank()) throw CrmException.invalid("Give the partner a name.");
        p.setName(p.getName().trim());
        if (!TYPES.contains(p.getType())) throw CrmException.invalid("Partner type is RESELLER, REFERRAL, TECHNOLOGY or AGENCY.");
        if (!STATUSES.contains(p.getStatus())) throw CrmException.invalid("Partner status is ACTIVE, PENDING or INACTIVE.");
        if (p.getCommissionPct() == null) p.setCommissionPct(BigDecimal.ZERO);
        if (!PartnerMath.validPct(p.getCommissionPct())) throw CrmException.invalid("Commission is a percentage from 0 to 100.");
        if (p.getContactEmail() != null && !p.getContactEmail().isBlank()) {
            String e = CrmNormalize.email(p.getContactEmail());
            if (!CrmNormalize.validEmail(e)) throw CrmException.invalid("\"" + p.getContactEmail() + "\" isn't a valid email address.");
            p.setContactEmail(e);
        } else p.setContactEmail(null);
        if (p.getCompanyId() != null && !p.getCompanyId().isBlank()) store.loadForLink(CrmCompany.class, ctx, CrmObject.COMPANY, p.getCompanyId(), "company"); else p.setCompanyId(null);
    }

    public CrmPartner create(CrmContext.Ctx ctx, Map<String, Object> body) {
        ctx.require(CrmObject.PARTNER, CrmAction.CREATE);
        CrmPartner p = store.create(CrmPartner.class, body, FIELDS);
        check(ctx, p);
        CrmPartner saved = store.insert(p, ctx, CrmObject.PARTNER);
        audit.record(ctx, "CREATE", "PARTNER", saved.getId(), Map.of("name", Arrays.asList(null, saved.getName())), null);
        return saved;
    }

    public CrmPartner update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        ctx.require(CrmObject.PARTNER, CrmAction.UPDATE);
        CrmPartner p = store.load(CrmPartner.class, ctx, CrmObject.PARTNER, CrmAction.UPDATE, id, "partner");
        if (body.containsKey("ownerEmail")) ctx.require(CrmObject.PARTNER, CrmAction.ASSIGN);
        Map<String, Object> changes = store.patch(p, body, ctx.can(CrmObject.PARTNER, CrmAction.ASSIGN) ? FIELDS : CrmParties.without(FIELDS, "ownerEmail"));
        check(ctx, p);
        CrmPartner saved = store.save(p, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "PARTNER", id, changes, null);
        return saved;
    }

    /** Deals tied to the partner (only the ones the caller may read), won value and an estimated commission per currency. */
    public Map<String, Object> performance(CrmContext.Ctx ctx, String id) {
        CrmPartner p = get(ctx, id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("partnerId", id); out.put("commissionPct", p.getCommissionPct());
        if (!ctx.can(CrmObject.DEAL, CrmAction.READ)) { out.put("dealsHidden", true); return out; }
        CrmStore.Scan<CrmDeal> deals = store.scan(CrmDeal.class, ctx, CrmObject.DEAL, Criteria.where("partnerId").is(id), 2000);
        long open = 0, won = 0, lost = 0;
        Map<String, BigDecimal> openValue = new TreeMap<>(), wonValue = new TreeMap<>(), commission = new TreeMap<>();
        for (CrmDeal d : deals.items()) {
            String cur = d.getCurrency() == null ? "INR" : d.getCurrency();
            BigDecimal amt = d.getAmount() == null ? BigDecimal.ZERO : d.getAmount();
            switch (d.getStatus()) {
                case "WON" -> { won++; wonValue.merge(cur, amt, BigDecimal::add); commission.merge(cur, PartnerMath.commission(amt, p.getCommissionPct(), cur), BigDecimal::add); }
                case "LOST" -> lost++;
                default -> { open++; openValue.merge(cur, amt, BigDecimal::add); }
            }
        }
        out.put("open", open); out.put("won", won); out.put("lost", lost); out.put("openValue", openValue); out.put("wonValue", wonValue);
        out.put("estimatedCommission", commission); out.put("commissionNote", "An estimate from won deal amounts and the partner's commission rate. It is not an invoice or a payment record.");
        out.put("partial", deals.partial());
        return out;
    }
}
