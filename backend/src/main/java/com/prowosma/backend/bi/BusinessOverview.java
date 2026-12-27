package com.prowosma.backend.bi;

import com.prowosma.backend.automationx.AutomationHub;
import com.prowosma.backend.files.FilesService;
import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.app.HrWorkforce;
import com.prowosma.backend.inventory.InventoryService;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.procurement.ProcurementService;
import com.prowosma.backend.schedule.ScheduleService;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Supplier;

/**
 * One page of headline numbers from the modules the person is allowed to see, each with how it is worked out, thresholds that mark a number as breached,
 * and a per-day history recorded whenever the dashboard is opened and each morning by BiJobs (for workspaces with a limit, a subscription or a dashboard). A module that is
 * switched off, or that the person can't see, is left out rather than shown as zero. Every metric is workspace-wide when it is shown at all (the modules gate whole metrics by role,
 * they do not return a smaller figure to a smaller role), so one person's snapshot never differs from another's.
 * Not built: drag-and-drop dashboard design, pivot tables, chart types beyond card, line and gauge, datasets, drill-down, forecasting beyond a straight line, row or column rules beyond each module's own.
 */
@Service
public class BusinessOverview {
    public static final String MODULE = "bi";
    private final MongoTemplate mongo;
    private final OpsContext ops;
    private final HrContext hr;
    private final InventoryService inventory;
    private final ProcurementService procurement;
    private final FilesService files;
    private final ScheduleService schedule;
    private final HrWorkforce workforce;
    private final AutomationHub automation;

    public BusinessOverview(MongoTemplate mongo, OpsContext ops, HrContext hr, InventoryService inventory, ProcurementService procurement, FilesService files, ScheduleService schedule, HrWorkforce workforce, AutomationHub automation) {
        this.mongo = mongo; this.ops = ops; this.hr = hr; this.inventory = inventory; this.procurement = procurement; this.files = files; this.schedule = schedule; this.workforce = workforce; this.automation = automation;
    }

    private static BigDecimal num(Object o) { return o instanceof BigDecimal b ? b : o == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(o)); }

    private record M(String key, String label, String module, String unit, String definition, String source, BigDecimal value) {}

    private void add(List<M> out, Supplier<List<M>> s) {
        try { out.addAll(s.get()); } catch (RuntimeException skipped) { /* off, or not for this person: leave it out */ }
    }

    private List<M> compute(String email) {
        List<M> out = new ArrayList<>();
        add(out, () -> {
            OpsContext.Ctx c = ops.of(email, OpsContext.INVENTORY);
            Map<String, Object> o = inventory.overview(c, 90);
            return List.of(
                new M("inventory.stockValue", "Stock value", "Inventory", "money", "Quantity on hand times weighted average cost, summed over every item and warehouse.", "Inventory stock levels", num(o.get("stockValue"))),
                new M("inventory.lowStockItems", "Items at or under reorder level", "Inventory", "count", "Active stocked items whose total on hand is at or below their reorder level (items with a level of 0 are ignored).", "Inventory items and stock", BigDecimal.valueOf(((List<?>) o.get("lowStock")).size())),
                new M("inventory.noRecentIssues", "Items with nothing issued in 90 days", "Inventory", "count", "Items with stock on hand and no issue movement in the last 90 days.", "Inventory movements", BigDecimal.valueOf(((List<?>) o.get("noRecentIssues")).size())));
        });
        add(out, () -> {
            OpsContext.Ctx c = ops.of(email, OpsContext.PROCUREMENT);
            BigDecimal value = BigDecimal.ZERO; int open = 0, waiting = 0;
            for (Map<String, Object> po : procurement.orders(c, null)) {
                String st = String.valueOf(po.get("status"));
                if (Set.of("PENDING_APPROVAL", "APPROVED", "PARTIALLY_RECEIVED").contains(st)) { open++; value = value.add(num(po.get("total"))); }
                if ("PENDING_APPROVAL".equals(st)) waiting++;
            }
            return List.of(
                new M("procurement.openOrders", "Open purchase orders", "Procurement", "count", "Orders waiting for approval, approved, or partly received. Looks at the latest 300 orders.", "Purchase orders", BigDecimal.valueOf(open)),
                new M("procurement.openOrderValue", "Value of open purchase orders", "Procurement", "money", "Order totals of the open orders above, in each order's own currency added together without conversion.", "Purchase orders", value),
                new M("procurement.awaitingApproval", "Orders awaiting approval", "Procurement", "count", "Purchase orders submitted and not yet approved or rejected.", "Purchase orders", BigDecimal.valueOf(waiting)));
        });
        add(out, () -> {
            OpsContext.Ctx c = ops.of(email, FilesService.MODULE);
            Map<String, Object> a = files.analytics(c);
            BigDecimal used = num(a.get("usedBytes")), quota = num(a.get("quotaBytes"));
            return List.of(
                new M("files.usedPercent", "File storage used", "Files", "percent", "Bytes in every version of every file, including the recycle bin, as a share of the workspace quota.", "File library", quota.signum() == 0 ? BigDecimal.ZERO : used.multiply(BigDecimal.valueOf(100)).divide(quota, 1, java.math.RoundingMode.HALF_UP)),
                new M("files.binBytes", "Recycle bin size", "Files", "bytes", "Bytes held by files that are deleted but not yet removed for good.", "File library", num(a.get("binBytes"))));
        });
        add(out, () -> {
            Map<String, Object> a = workforce.analytics(hr.of(email), 1);
            @SuppressWarnings("unchecked") List<Map<String, Object>> months = (List<Map<String, Object>>) a.get("months");
            Map<String, Object> last = months.get(months.size() - 1);
            List<M> r = new ArrayList<>(List.of(new M("hr.headcount", "Headcount", "HR", "count", "People employed at the end of the current month (joined on or before, and not exited).", "HR employee records", num(last.get("closingHeadcount")))));
            if (last.get("attritionPercent") != null) r.add(new M("hr.attritionPercent", "Attrition this month", "HR", "percent", "Leavers in the month divided by the average of opening and closing headcount.", "HR employee records", num(last.get("attritionPercent"))));
            return r;
        });
        add(out, () -> {
            OpsContext.Ctx c = ops.of(email, ScheduleService.MODULE);
            return List.of(new M("schedule.timesheetsPending", "Timesheets awaiting approval", "Time", "count", "Weekly timesheets submitted and not yet approved or sent back.", "Timesheets", BigDecimal.valueOf(schedule.pendingSheets(c).size())));
        });
        add(out, () -> {
            Map<String, Object> a = automation.analytics();
            long runs = ((Number) a.get("totalRuns")).longValue(), fails = ((Number) a.get("totalFailures")).longValue();
            return List.of(new M("automation.failurePercent", "Automation failure rate", "Automation", "percent", "Failed runs divided by all runs (successful plus failed) of every rule since each was created.", "Automation rules", runs + fails == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(fails * 1000L / (runs + fails)).movePointLeft(1)));
        });
        return out;
    }

    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    public List<Map<String, Object>> overview(String email) {
        OpsContext.Ctx c = ops.of(email, MODULE);
        Map<String, BiThreshold> limits = new HashMap<>();
        for (BiThreshold t : mongo.find(Query.query(org(c)), BiThreshold.class)) limits.put(t.getMetric(), t);
        String day = LocalDate.now().toString();
        List<Map<String, Object>> out = new ArrayList<>();
        for (M m : compute(email)) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("key", m.key()); r.put("label", m.label()); r.put("module", m.module()); r.put("unit", m.unit()); r.put("value", m.value()); r.put("definition", m.definition()); r.put("source", m.source());
            BiThreshold t = limits.get(m.key());
            if (t != null) { r.put("threshold", Map.of("op", t.getOp(), "value", t.getValue())); r.put("breached", "GT".equals(t.getOp()) ? m.value().compareTo(t.getValue()) > 0 : m.value().compareTo(t.getValue()) < 0); }
            out.add(r);
            // The day's latest value is kept for the history view. Only a person who can see the number records it, so a restricted view never writes a lower-visibility figure.
            BiSnapshot s = new BiSnapshot(); s.setId(c.org() + ":" + m.key() + ":" + day); s.setOrganizationId(c.org()); s.setMetric(m.key()); s.setDay(day); s.setValue(m.value());
            mongo.save(s);
        }
        return out;
    }

    public List<Map<String, Object>> history(String email, String metric) {
        OpsContext.Ctx c = ops.of(email, MODULE);
        // only metrics this person can currently see
        if (compute(email).stream().noneMatch(m -> m.key().equals(metric))) throw OpsException.notFound("metric");
        return recorded(c.org(), metric);
    }

    /** The recorded days of a metric, oldest first, with no visibility check: the caller has already worked out that the person can see it. */
    List<Map<String, Object>> recorded(String org, String metric) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (BiSnapshot s : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("metric").is(metric)).with(Sort.by(Sort.Direction.DESC, "day")).limit(90), BiSnapshot.class)) out.add(Map.of("day", s.getDay(), "value", s.getValue()));
        Collections.reverse(out);
        return out;
    }

    /** A value the way the screen shows it, as plain text (no exponent or trailing zeros), for e-mail and PDF. */
    static String display(String unit, Object value) {
        BigDecimal v = num(value);
        return switch (String.valueOf(unit)) {
            case "money" -> String.format("%,.2f", v.setScale(2, java.math.RoundingMode.HALF_UP));
            case "percent" -> v.stripTrailingZeros().toPlainString() + "%";
            case "bytes" -> v.compareTo(BigDecimal.valueOf(1048576)) >= 0 ? v.divide(BigDecimal.valueOf(1048576), 1, java.math.RoundingMode.HALF_UP).toPlainString() + " MB" : v.divide(BigDecimal.valueOf(1024), 0, java.math.RoundingMode.HALF_UP).toPlainString() + " KB";
            default -> v.stripTrailingZeros().toPlainString();
        };
    }

    /** Trend and unusual-value check over the recorded days of one metric (see BiTrend for exactly what is worked out). */
    public Map<String, Object> analysis(String email, String metric) {
        List<BigDecimal> values = new ArrayList<>(); for (Map<String, Object> h : history(email, metric)) values.add(num(h.get("value")));
        Map<String, Object> out = new LinkedHashMap<>(); out.put("metric", metric); out.putAll(BiTrend.analyse(values, 30));
        return out;
    }

    public byte[] pdf(String email) {
        List<List<String>> rows = new ArrayList<>();
        for (Map<String, Object> r : overview(email)) rows.add(List.of(String.valueOf(r.get("label")), String.valueOf(r.get("module")), display(String.valueOf(r.get("unit")), r.get("value")), String.valueOf(r.get("unit")), r.containsKey("breached") ? (Boolean.TRUE.equals(r.get("breached")) ? "Yes" : "No") : "", String.valueOf(r.get("definition"))));
        return com.prowosma.backend.util.TablePdf.build("Business overview", List.of("As of " + LocalDate.now() + ". Only the numbers you are allowed to see."), List.of("Metric", "Module", "Value", "Unit", "Over limit", "How it is worked out"), rows);
    }

    private static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); }

    /** The overview as an HTML table for e-mail. */
    public static String html(List<Map<String, Object>> rows) {
        StringBuilder b = new StringBuilder("<table border=\"1\" cellpadding=\"4\" style=\"border-collapse:collapse\"><tr><th>Metric</th><th>Value</th><th>Limit</th></tr>");
        for (Map<String, Object> r : rows) {
            String limit = r.containsKey("threshold") ? ("GT".equals(((Map<?, ?>) r.get("threshold")).get("op")) ? "above " : "below ") + display(String.valueOf(r.get("unit")), ((Map<?, ?>) r.get("threshold")).get("value")) + (Boolean.TRUE.equals(r.get("breached")) ? " (BREACHED)" : "") : "";
            b.append("<tr><td>").append(esc(String.valueOf(r.get("label")))).append("</td><td>").append(esc(display(String.valueOf(r.get("unit")), r.get("value")))).append("</td><td>").append(esc(limit)).append("</td></tr>");
        }
        return b.append("</table>").toString();
    }

    public Map<String, Object> setThreshold(String email, String metric, String op, Object value) {
        OpsContext.Ctx c = ops.of(email, MODULE); c.requireManager();
        if (compute(email).stream().noneMatch(m -> m.key().equals(metric))) throw OpsException.notFound("metric");
        if (!Set.of("GT", "LT").contains(op)) throw OpsException.invalid("INVALID_OP", "Choose GT (alert above) or LT (alert below).");
        BigDecimal v; try { v = new BigDecimal(String.valueOf(value).trim()); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_VALUE", "The limit must be a number."); }
        BiThreshold t = new BiThreshold(); t.setId(c.org() + ":" + metric); t.setOrganizationId(c.org()); t.setMetric(metric); t.setOp(op); t.setValue(v); t.setSetBy(c.email());
        mongo.save(t);
        return Map.of("metric", metric, "op", op, "value", v);
    }

    public void clearThreshold(String email, String metric) {
        OpsContext.Ctx c = ops.of(email, MODULE); c.requireManager();
        mongo.remove(Query.query(org(c).and("_id").is(c.org() + ":" + metric)), BiThreshold.class);
    }

    private static String csv(Object v) {
        String s = v == null ? "" : String.valueOf(v);
        if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) s = "'" + s; // keeps a spreadsheet from running it as a formula
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    public String csv(String email) {
        StringBuilder sb = new StringBuilder("Metric,Module,Value,Unit,Definition,Source,Breached\r\n");
        for (Map<String, Object> r : overview(email)) sb.append(csv(r.get("label"))).append(',').append(csv(r.get("module"))).append(',').append(csv(r.get("value"))).append(',').append(csv(r.get("unit"))).append(',').append(csv(r.get("definition"))).append(',').append(csv(r.get("source"))).append(',').append(csv(r.get("breached") == null ? "" : r.get("breached"))).append("\r\n");
        return sb.toString();
    }
}
