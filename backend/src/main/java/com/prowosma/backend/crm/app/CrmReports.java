package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Report figures worked out from the records the caller may read. A rep sees numbers for their own deals and leads, a manager for everyone's;
 * the report says which. A section the role can't read is named in {@code hidden} instead of being shown as zeros. Reads at most
 * {@value #LIMIT} records per source and says so when there were more.
 */
@Service
public class CrmReports {
    private static final int LIMIT = 2000;

    private final CrmStore store;
    private final CrmPipelines pipelines;

    public CrmReports(CrmStore store, CrmPipelines pipelines) { this.store = store; this.pipelines = pipelines; }

    public Map<String, Object> summary(CrmContext.Ctx ctx) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<String> hidden = new ArrayList<>();
        List<String> partial = new ArrayList<>();
        out.put("generatedAt", Instant.now().toString());

        if (ctx.can(CrmObject.DEAL, CrmAction.READ)) {
            out.put("dealScope", ctx.scope(CrmObject.DEAL, CrmAction.READ).name());
            CrmPipeline p = pipelines.defaultOf(ctx);
            CrmStore.Scan<CrmDeal> open = store.scan(CrmDeal.class, ctx, CrmObject.DEAL, Criteria.where("status").is("OPEN"), LIMIT);
            if (open.partial()) partial.add("open deals");
            out.put("pipeline", pipeline(p, open.items()));
            out.put("forecast", forecast(open.items()));
            LocalDate yearAgo = LocalDate.now().minusDays(365);
            CrmStore.Scan<CrmDeal> closed = store.scan(CrmDeal.class, ctx, CrmObject.DEAL, Criteria.where("status").in("WON", "LOST"), LIMIT);
            if (closed.partial()) partial.add("closed deals");
            out.put("winLoss", winLoss(closed.items().stream().filter(d -> d.getActualCloseDate() == null || !d.getActualCloseDate().isBefore(yearAgo)).toList()));
        } else hidden.addAll(List.of("pipeline", "forecast", "winLoss"));

        if (ctx.can(CrmObject.LEAD, CrmAction.READ)) {
            out.put("leadScope", ctx.scope(CrmObject.LEAD, CrmAction.READ).name());
            CrmStore.Scan<CrmLead> leads = store.scan(CrmLead.class, ctx, CrmObject.LEAD, null, LIMIT);
            if (leads.partial()) partial.add("leads");
            out.put("leadSources", leadSources(leads.items()));
        } else hidden.add("leadSources");

        if (ctx.can(CrmObject.TICKET, CrmAction.READ)) {
            CrmStore.Scan<CrmTicket> t = store.scan(CrmTicket.class, ctx, CrmObject.TICKET, null, LIMIT);
            if (t.partial()) partial.add("tickets");
            out.put("tickets", tickets(t.items()));
        } else hidden.add("tickets");

        if (ctx.can(CrmObject.CONTRACT, CrmAction.READ)) out.put("renewals", renewals(ctx));
        else hidden.add("renewals");

        out.put("hidden", hidden);
        out.put("partial", partial);
        return out;
    }

    static List<Map<String, Object>> pipeline(CrmPipeline p, List<CrmDeal> open) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (CrmPipeline.Stage s : p.getStages().stream().sorted(Comparator.comparingInt(CrmPipeline.Stage::getOrder)).toList()) {
            if (!"OPEN".equals(s.getType())) continue;
            Map<String, BigDecimal> total = new TreeMap<>(), weighted = new TreeMap<>();
            int n = 0;
            for (CrmDeal d : open) if (s.getId().equals(d.getStageId()) && p.getId().equals(d.getPipelineId())) {
                n++;
                if (d.getAmount() != null) { total.merge(d.getCurrency(), d.getAmount(), BigDecimal::add); weighted.merge(d.getCurrency(), CrmMoney.weighted(d.getAmount(), d.getProbability(), d.getCurrency()), BigDecimal::add); }
            }
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("stage", s.getName()); r.put("count", n); r.put("total", total); r.put("weighted", weighted);
            rows.add(r);
        }
        return rows;
    }

    static Map<String, Map<String, ReportMath.Bucket>> forecast(List<CrmDeal> open) {
        return ReportMath.forecastByMonth(open.stream().map(d -> new ReportMath.DealFact(d.getAmount(), d.getCurrency(), d.getProbability(), d.getExpectedCloseDate())).toList());
    }

    static Map<String, Object> winLoss(List<CrmDeal> closed) {
        long won = closed.stream().filter(d -> "WON".equals(d.getStatus())).count(), lost = closed.size() - won;
        List<LocalDate[]> cycles = new ArrayList<>();
        Map<String, Map<String, BigDecimal>> byOwner = new TreeMap<>();
        Map<String, Integer> reasons = new TreeMap<>();
        for (CrmDeal d : closed) {
            if ("WON".equals(d.getStatus())) {
                if (d.getCreatedAt() != null && d.getActualCloseDate() != null) cycles.add(new LocalDate[]{d.getCreatedAt().atZone(ZoneOffset.UTC).toLocalDate(), d.getActualCloseDate()});
                if (d.getAmount() != null) byOwner.computeIfAbsent(d.getOwnerEmail(), k -> new TreeMap<>()).merge(d.getCurrency(), d.getAmount(), BigDecimal::add);
            } else if (d.getLostReason() != null) reasons.merge(d.getLostReason().trim().toLowerCase(Locale.ROOT), 1, Integer::sum);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("won", won); out.put("lost", lost); out.put("winRatePct", ReportMath.winRate(won, lost));
        out.put("avgCycleDays", ReportMath.avgCycleDays(cycles));
        out.put("wonByOwner", byOwner);
        out.put("lossReasons", reasons.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(5).map(e -> Map.<String, Object>of("reason", e.getKey(), "count", e.getValue())).toList());
        out.put("periodDays", 365);
        return out;
    }

    static List<Map<String, Object>> leadSources(List<CrmLead> leads) {
        Map<String, long[]> by = new TreeMap<>();
        for (CrmLead l : leads) { long[] c = by.computeIfAbsent(l.getSource() == null ? "UNKNOWN" : l.getSource(), k -> new long[2]); c[0]++; if ("CONVERTED".equals(l.getStatus())) c[1]++; }
        List<Map<String, Object>> rows = new ArrayList<>();
        by.forEach((k, c) -> { Map<String, Object> r = new LinkedHashMap<>(); r.put("source", k); r.put("leads", c[0]); r.put("converted", c[1]); r.put("conversionPct", ReportMath.conversionRate(c[0], c[1])); rows.add(r); });
        rows.sort((a, b) -> Long.compare((Long) b.get("leads"), (Long) a.get("leads")));
        return rows;
    }

    static Map<String, Object> tickets(List<CrmTicket> ts) {
        Instant now = Instant.now();
        int open = 0, breached = 0, resolved = 0;
        double hours = 0;
        Map<String, Integer> byPriority = new TreeMap<>();
        for (CrmTicket t : ts) {
            boolean isOpen = !Set.of("RESOLVED", "CLOSED").contains(t.getStatus());
            if (isOpen) { open++; byPriority.merge(t.getPriority(), 1, Integer::sum); }
            if (CrmSuccess.missed(t, now)) breached++;
            if (t.getResolvedAt() != null && t.getCreatedAt() != null) { resolved++; hours += Duration.between(t.getCreatedAt(), t.getResolvedAt()).toMinutes() / 60.0; }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", ts.size()); out.put("open", open); out.put("missedTarget", breached); out.put("openByPriority", byPriority);
        out.put("avgResolutionHours", resolved == 0 ? null : Math.round(hours / resolved * 10) / 10.0);
        return out;
    }

    private List<Map<String, Object>> renewals(CrmContext.Ctx ctx) {
        LocalDate today = LocalDate.now();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (CrmContract c : store.scan(CrmContract.class, ctx, CrmObject.CONTRACT, Criteria.where("status").is("ACTIVE"), LIMIT).items()) {
            if (c.getEndDate() == null || c.getEndDate().isAfter(today.plusDays(90))) continue;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("contractId", c.getId()); r.put("number", c.getNumber()); r.put("title", c.getTitle()); r.put("value", c.getValue()); r.put("currency", c.getCurrency());
            r.put("endDate", c.getEndDate().toString()); r.put("daysLeft", ContractDates.daysLeft(c.getEndDate(), today)); r.put("renewalOpen", c.getRenewalDealId() != null);
            rows.add(r);
        }
        rows.sort(Comparator.comparing(r -> (String) r.get("endDate")));
        return rows;
    }
}
