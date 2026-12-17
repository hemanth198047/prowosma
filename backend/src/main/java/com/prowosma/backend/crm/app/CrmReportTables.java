package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

/** Each report section as a flat table (columns and rows of text), so the same numbers can be shown, saved with filters, and exported. */
@Service
public class CrmReportTables {
    static final int LIMIT = 2000;
    public static final Map<String, CrmObject> SOURCE = Map.of("pipeline", CrmObject.DEAL, "forecast", CrmObject.DEAL, "winLoss", CrmObject.DEAL, "leadSources", CrmObject.LEAD, "tickets", CrmObject.TICKET, "renewals", CrmObject.CONTRACT);
    public static final Set<String> FILTERS = Set.of("owner", "from", "to");

    public record Table(String section, List<String> columns, List<List<String>> rows, boolean partial, List<String> notes) {}

    private final CrmStore store;
    private final CrmPipelines pipelines;

    public CrmReportTables(CrmStore store, CrmPipelines pipelines) { this.store = store; this.pipelines = pipelines; }

    /** Plain-language problem with a filter set, or null. */
    public static String filterProblem(Map<String, String> f) {
        if (f == null) return null;
        for (var e : f.entrySet()) {
            if (!FILTERS.contains(e.getKey())) return "\"" + e.getKey() + "\" isn't a report filter.";
            if (e.getValue() == null || e.getValue().isBlank()) continue;
            if (!e.getKey().equals("owner")) try { LocalDate.parse(e.getValue()); } catch (Exception x) { return "The " + e.getKey() + " date must look like 2027-03-31."; }
        }
        LocalDate from = date(f, "from"), to = date(f, "to");
        return from != null && to != null && from.isAfter(to) ? "The start date is after the end date." : null;
    }
    private static LocalDate date(Map<String, String> f, String k) { String v = f == null ? null : f.get(k); return v == null || v.isBlank() ? null : LocalDate.parse(v); }
    private static String owner(Map<String, String> f) { String v = f == null ? null : f.get("owner"); return v == null || v.isBlank() ? null : v.trim().toLowerCase(Locale.ROOT); }
    private static boolean ownerOk(String o, CrmBase r) { return o == null || o.equalsIgnoreCase(r.getOwnerEmail()); }
    private static boolean within(LocalDate d, LocalDate from, LocalDate to) { return d != null ? (from == null || !d.isBefore(from)) && (to == null || !d.isAfter(to)) : from == null && to == null; }
    private static LocalDate day(java.time.Instant i) { return i == null ? null : i.atZone(ZoneOffset.UTC).toLocalDate(); }
    private static String money(Map<String, BigDecimal> m) { StringJoiner j = new StringJoiner("; "); m.forEach((c, v) -> j.add(c + " " + v.toPlainString())); return j.length() == 0 ? "" : j.toString(); }

    public Table table(CrmContext.Ctx ctx, String section, Map<String, String> filters) {
        CrmObject src = SOURCE.get(section);
        if (src == null) throw CrmException.invalid("Choose a report: pipeline, forecast, winLoss, leadSources, tickets or renewals.");
        ctx.require(src, CrmAction.READ);
        String problem = filterProblem(filters);
        if (problem != null) throw CrmException.invalid(problem);
        String own = owner(filters); LocalDate from = date(filters, "from"), to = date(filters, "to");
        List<String> notes = new ArrayList<>();
        if (!"renewals".equals(section) && ctx.scope(src, CrmAction.READ) == CrmScope.OWN) notes.add("You can see only the records you own, so these figures cover only those.");
        switch (section) {
            case "pipeline" -> {
                CrmStore.Scan<CrmDeal> open = store.scan(CrmDeal.class, ctx, CrmObject.DEAL, Criteria.where("status").is("OPEN"), LIMIT);
                List<Map<String, Object>> rows = CrmReports.pipeline(pipelines.defaultOf(ctx), open.items().stream().filter(d -> ownerOk(own, d) && (from == null && to == null || within(d.getExpectedCloseDate(), from, to))).toList());
                return new Table(section, List.of("Stage", "Deals", "Total", "Weighted"), rows.stream().map(r -> List.of(String.valueOf(r.get("stage")), String.valueOf(r.get("count")), money((Map<String, BigDecimal>) r.get("total")), money((Map<String, BigDecimal>) r.get("weighted")))).toList(), open.partial(), notes);
            }
            case "forecast" -> {
                CrmStore.Scan<CrmDeal> open = store.scan(CrmDeal.class, ctx, CrmObject.DEAL, Criteria.where("status").is("OPEN"), LIMIT);
                var f = CrmReports.forecast(open.items().stream().filter(d -> ownerOk(own, d) && (from == null && to == null || within(d.getExpectedCloseDate(), from, to))).toList());
                List<List<String>> rows = new ArrayList<>();
                f.forEach((month, byCur) -> byCur.forEach((cur, b) -> rows.add(List.of(String.valueOf(month), cur, String.valueOf(b.count()), b.total().toPlainString(), b.weighted().toPlainString()))));
                return new Table(section, List.of("Month", "Currency", "Deals", "Total", "Weighted"), rows, open.partial(), notes);
            }
            case "winLoss" -> {
                CrmStore.Scan<CrmDeal> closed = store.scan(CrmDeal.class, ctx, CrmObject.DEAL, Criteria.where("status").in("WON", "LOST"), LIMIT);
                LocalDate defFrom = from == null && to == null ? LocalDate.now().minusDays(365) : from;
                if (from == null && to == null) notes.add("Showing the last 365 days.");
                Map<String, Object> w = CrmReports.winLoss(closed.items().stream().filter(d -> ownerOk(own, d) && (d.getActualCloseDate() == null && from == null && to == null || d.getActualCloseDate() != null && (defFrom == null || !d.getActualCloseDate().isBefore(defFrom)) && (to == null || !d.getActualCloseDate().isAfter(to)))).toList());
                List<List<String>> rows = new ArrayList<>();
                rows.add(List.of("Won", String.valueOf(w.get("won")))); rows.add(List.of("Lost", String.valueOf(w.get("lost"))));
                rows.add(List.of("Win rate %", String.valueOf(w.get("winRatePct")))); rows.add(List.of("Average days to win", String.valueOf(w.get("avgCycleDays"))));
                ((Map<String, Map<String, BigDecimal>>) w.get("wonByOwner")).forEach((o, m) -> rows.add(List.of("Won by " + o, money(m))));
                ((List<Map<String, Object>>) w.get("lossReasons")).forEach(r -> rows.add(List.of("Lost: " + r.get("reason"), String.valueOf(r.get("count")))));
                return new Table(section, List.of("Measure", "Value"), rows, closed.partial(), notes);
            }
            case "leadSources" -> {
                CrmStore.Scan<CrmLead> leads = store.scan(CrmLead.class, ctx, CrmObject.LEAD, null, LIMIT);
                var rows = CrmReports.leadSources(leads.items().stream().filter(l -> ownerOk(own, l) && (from == null && to == null || within(day(l.getCreatedAt()), from, to))).toList());
                return new Table(section, List.of("Source", "Leads", "Converted", "Conversion %"), rows.stream().map(r -> List.of(String.valueOf(r.get("source")), String.valueOf(r.get("leads")), String.valueOf(r.get("converted")), String.valueOf(r.get("conversionPct")))).toList(), leads.partial(), notes);
            }
            case "tickets" -> {
                CrmStore.Scan<CrmTicket> ts = store.scan(CrmTicket.class, ctx, CrmObject.TICKET, null, LIMIT);
                Map<String, Object> t = CrmReports.tickets(ts.items().stream().filter(x -> ownerOk(own, x) && (from == null && to == null || within(day(x.getCreatedAt()), from, to))).toList());
                List<List<String>> rows = new ArrayList<>();
                for (String k : List.of("total", "open", "missedTarget", "avgResolutionHours")) rows.add(List.of(k, String.valueOf(t.get(k))));
                ((Map<String, Integer>) t.get("openByPriority")).forEach((p, n) -> rows.add(List.of("Open " + p, String.valueOf(n))));
                return new Table(section, List.of("Measure", "Value"), rows, ts.partial(), notes);
            }
            default -> {
                CrmStore.Scan<CrmContract> cs = store.scan(CrmContract.class, ctx, CrmObject.CONTRACT, Criteria.where("status").is("ACTIVE"), LIMIT);
                LocalDate limit = to != null ? to : LocalDate.now().plusDays(90);
                List<CrmContract> due = cs.items().stream().filter(c -> ownerOk(own, c) && c.getEndDate() != null && !c.getEndDate().isAfter(limit) && (from == null || !c.getEndDate().isBefore(from))).sorted(Comparator.comparing(CrmContract::getEndDate)).toList();
                if (to == null) notes.add("Showing contracts that end within 90 days.");
                return new Table(section, List.of("Contract", "Title", "Value", "Currency", "Ends", "Renewal started"), due.stream().map(c -> List.of(String.valueOf(c.getNumber()), String.valueOf(c.getTitle()), c.getValue() == null ? "" : c.getValue().toPlainString(), String.valueOf(c.getCurrency()), c.getEndDate().toString(), c.getRenewalDealId() != null ? "Yes" : "No")).toList(), cs.partial(), notes);
            }
        }
    }
}
