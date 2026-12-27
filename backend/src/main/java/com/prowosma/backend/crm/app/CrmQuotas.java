package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import com.prowosma.backend.repository.TeamMemberRepository;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** Sales targets per person or for the team, and how much has been won against each. Attainment counts won deals by their actual close date. */
@Service
public class CrmQuotas {
    private static final int LIMIT = 2000;
    static final Set<String> FIELDS = Set.of("period", "subject", "currency", "target");
    private final CrmStore store;
    private final CrmAudit audit;
    private final TeamMemberRepository members;

    public CrmQuotas(CrmStore store, CrmAudit audit, TeamMemberRepository members) { this.store = store; this.audit = audit; this.members = members; }

    private CrmContext membership;
    @org.springframework.beans.factory.annotation.Autowired(required = false) public void setMembership(CrmContext c) { this.membership = c; }
    /** A workspace member: a team-member row, or the workspace owner (who needs no row). */
    private boolean isMember(String org, String email) { return membership != null ? membership.isMember(org, email) : !members.findAllByEmailAndOrganizationId(email, org).isEmpty(); }

    /** Creates or replaces the target for the same period, person and currency. */
    public CrmQuota set(CrmContext.Ctx ctx, Map<String, Object> body) {
        ctx.require(CrmObject.FORECAST, CrmAction.UPDATE);
        CrmQuota q = store.create(CrmQuota.class, body, FIELDS);
        if (QuotaMath.range(q.getPeriod()).isEmpty()) throw CrmException.invalid("The period is a month like 2027-03 or a quarter like 2027-Q1.");
        String subject = q.getSubject() == null ? "team" : q.getSubject().trim().toLowerCase(Locale.ROOT);
        if (!"team".equals(subject) && !isMember(ctx.org(), subject)) throw CrmException.invalid(subject + " isn't a member of this workspace.");
        q.setSubject(subject);
        String cur = q.getCurrency() == null ? "INR" : q.getCurrency().trim().toUpperCase(Locale.ROOT);
        if (!CrmMoney.validCurrency(cur)) throw CrmException.invalid("\"" + cur + "\" isn't a currency code.");
        q.setCurrency(cur);
        if (q.getTarget() == null || q.getTarget().signum() <= 0) throw CrmException.invalid("A target must be more than zero.");
        if (q.getTarget().scale() > 2) q.setTarget(q.getTarget().setScale(2, java.math.RoundingMode.HALF_UP));
        CrmQuota existing = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(ctx.org()).and("period").is(q.getPeriod()).and("subject").is(subject).and("currency").is(cur)), CrmQuota.class);
        if (existing != null) {
            BigDecimal before = existing.getTarget();
            existing.setTarget(q.getTarget());
            CrmQuota saved = store.save(existing, ctx, null);
            audit.record(ctx, "UPDATE", "QUOTA", saved.getId(), Map.of("target", Arrays.asList(before, saved.getTarget())), null);
            return saved;
        }
        q.setOwnerEmail(ctx.email());
        CrmQuota saved = store.insert(q, ctx, CrmObject.FORECAST);
        audit.record(ctx, "CREATE", "QUOTA", saved.getId(), Map.of("period", Arrays.asList(null, saved.getPeriod()), "subject", Arrays.asList(null, subject), "target", Arrays.asList(null, saved.getTarget())), null);
        return saved;
    }

    public void remove(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.FORECAST, CrmAction.DELETE);
        CrmQuota q = store.load(CrmQuota.class, ctx, CrmObject.FORECAST, CrmAction.DELETE, id, "target");
        q.setArchived(true); q.setArchivedAt(java.time.Instant.now());
        store.save(q, ctx, null);
        audit.record(ctx, "ARCHIVE", "QUOTA", id, Map.of("archived", Arrays.asList(false, true)), null);
    }

    public Map<String, Object> attainment(CrmContext.Ctx ctx, String period, LocalDate today) {
        ctx.require(CrmObject.FORECAST, CrmAction.READ);
        QuotaMath.Range range = QuotaMath.range(period).orElseThrow(() -> CrmException.invalid("The period is a month like 2027-03 or a quarter like 2027-Q1."));
        List<CrmQuota> quotas = store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org()).and("period").is(period).and("archived").is(false)), CrmQuota.class);
        CrmStore.Scan<CrmDeal> won = store.scan(CrmDeal.class, ctx, CrmObject.DEAL, Criteria.where("status").is("WON"), LIMIT);
        List<CrmDeal> inRange = won.items().stream().filter(d -> d.getActualCloseDate() != null && !d.getActualCloseDate().isBefore(range.start()) && !d.getActualCloseDate().isAfter(range.end()) && d.getAmount() != null).toList();
        List<Map<String, Object>> rows = new ArrayList<>();
        Set<String> counted = new HashSet<>();
        for (CrmQuota q : quotas) {
            BigDecimal sum = BigDecimal.ZERO; int n = 0;
            for (CrmDeal d : inRange) {
                if (!q.getCurrency().equalsIgnoreCase(d.getCurrency() == null ? "INR" : d.getCurrency())) continue;
                if (!"team".equals(q.getSubject()) && !q.getSubject().equalsIgnoreCase(d.getOwnerEmail())) continue;
                sum = sum.add(d.getAmount()); n++; counted.add(d.getId());
            }
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", q.getId()); r.put("subject", q.getSubject()); r.put("currency", q.getCurrency()); r.put("target", q.getTarget());
            r.put("won", sum); r.put("dealsWon", n); r.put("attainmentPct", QuotaMath.attainmentPct(sum, q.getTarget()));
            rows.add(r);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("period", period); out.put("start", range.start().toString()); out.put("end", range.end().toString());
        out.put("elapsedPct", QuotaMath.elapsedPct(range, today));
        out.put("rows", rows);
        out.put("wonDealsNotInAnyTarget", inRange.stream().filter(d -> !counted.contains(d.getId())).count());
        out.put("partial", won.partial());
        return out;
    }
}
