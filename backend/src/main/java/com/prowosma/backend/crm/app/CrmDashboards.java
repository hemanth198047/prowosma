package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.CrmDashboard;
import com.prowosma.backend.crm.model.CrmSavedReport;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Dashboards made of saved reports. The creator picks the reports, the view of each (table or bar) and the order; whoever opens a dashboard sees each widget run
 * with their own access, and a widget whose report they cannot open or whose data they may not read is shown as unavailable, never as an empty or zero figure.
 */
@Service
public class CrmDashboards {
    static final Set<String> FIELDS = Set.of("name", "shared", "widgets");
    static final int MAX_PER_PERSON = 30, MAX_WIDGETS = 12;
    private final CrmStore store;
    private final CrmAudit audit;
    private final CrmReportTables tables;

    public CrmDashboards(CrmStore store, CrmAudit audit, CrmReportTables tables) { this.store = store; this.audit = audit; this.tables = tables; }

    private Criteria visible(CrmContext.Ctx ctx) { return Criteria.where("organizationId").is(ctx.org()).and("archived").is(false).orOperator(Criteria.where("ownerEmail").is(ctx.email()), Criteria.where("shared").is(true)); }

    public List<CrmDashboard> list(CrmContext.Ctx ctx) { return store.mongo().find(new Query(visible(ctx)).with(Sort.by("name")).limit(100), CrmDashboard.class); }

    private CrmDashboard mine(CrmContext.Ctx ctx, String id) {
        CrmDashboard d = id == null ? null : store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org()).and("archived").is(false)), CrmDashboard.class);
        if (d == null || !(d.getOwnerEmail().equalsIgnoreCase(ctx.email()) || d.isShared())) throw CrmException.notFound("dashboard");
        return d;
    }

    private CrmSavedReport report(CrmContext.Ctx ctx, String id) {
        return id == null ? null : store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org()).and("archived").is(false)
                .orOperator(Criteria.where("ownerEmail").is(ctx.email()), Criteria.where("shared").is(true))), CrmSavedReport.class);
    }

    private void check(CrmContext.Ctx ctx, CrmDashboard d) {
        if (d.getName() == null || d.getName().isBlank()) throw CrmException.invalid("Give the dashboard a name.");
        d.setName(d.getName().trim());
        if (d.getName().length() > 100) throw CrmException.invalid("A name can be up to 100 characters.");
        if (d.getWidgets() == null) d.setWidgets(new ArrayList<>());
        if (d.getWidgets().size() > MAX_WIDGETS) throw CrmException.invalid("A dashboard holds at most " + MAX_WIDGETS + " widgets.");
        List<Map<String, String>> clean = new ArrayList<>();
        for (Map<String, String> w : d.getWidgets()) {
            String rid = w == null ? null : w.get("reportId"), view = w == null || w.get("view") == null ? "TABLE" : w.get("view").toUpperCase(Locale.ROOT);
            if (!Set.of("TABLE", "BAR").contains(view)) throw CrmException.invalid("A widget's view is TABLE or BAR.");
            CrmSavedReport r = report(ctx, rid);
            if (r == null) throw CrmException.invalid("A widget uses a saved report that you can't open.");
            String title = w.get("title") == null || w.get("title").isBlank() ? r.getName() : w.get("title").trim();
            if (title.length() > 100) throw CrmException.invalid("A widget title can be up to 100 characters.");
            Map<String, String> m = new LinkedHashMap<>(); m.put("reportId", rid); m.put("view", view); m.put("title", title); clean.add(m);
        }
        d.setWidgets(clean);
    }

    public CrmDashboard create(CrmContext.Ctx ctx, Map<String, Object> body) {
        CrmDashboard d = store.create(CrmDashboard.class, body, FIELDS);
        check(ctx, d);
        if (store.mongo().count(Query.query(Criteria.where("organizationId").is(ctx.org()).and("ownerEmail").is(ctx.email()).and("archived").is(false)), CrmDashboard.class) >= MAX_PER_PERSON) throw CrmException.conflict("TOO_MANY", "You can keep up to " + MAX_PER_PERSON + " dashboards.");
        d.setId(null); d.setVersion(null); d.setOrganizationId(ctx.org()); d.setOwnerEmail(ctx.email()); d.setCreatedBy(ctx.email()); d.setUpdatedBy(ctx.email());
        d.setCreatedAt(java.time.Instant.now()); d.setUpdatedAt(d.getCreatedAt()); d.setArchived(false);
        CrmDashboard saved = store.mongo().insert(d);
        audit.record(ctx, "CREATE", "DASHBOARD", saved.getId(), Map.of("name", Arrays.asList(null, saved.getName())), null);
        return saved;
    }

    public CrmDashboard update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmDashboard d = mine(ctx, id);
        if (!d.getOwnerEmail().equalsIgnoreCase(ctx.email()) && !ctx.admin()) throw CrmException.forbidden("Only the person who made this dashboard can change it.");
        Map<String, Object> changes = store.patch(d, body, FIELDS);
        check(ctx, d);
        CrmDashboard saved = store.save(d, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "DASHBOARD", id, changes, null);
        return saved;
    }

    public void remove(CrmContext.Ctx ctx, String id) {
        CrmDashboard d = mine(ctx, id);
        if (!d.getOwnerEmail().equalsIgnoreCase(ctx.email()) && !ctx.admin()) throw CrmException.forbidden("Only the person who made this dashboard can remove it.");
        d.setArchived(true); d.setArchivedAt(java.time.Instant.now());
        store.save(d, ctx, null);
        audit.record(ctx, "ARCHIVE", "DASHBOARD", id, Map.of("archived", Arrays.asList(false, true)), null);
    }

    /** Every widget run for the person who opens it, in the saved order. */
    public Map<String, Object> run(CrmContext.Ctx ctx, String id) {
        CrmDashboard d = mine(ctx, id);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, String> w : d.getWidgets()) {
            Map<String, Object> m = new LinkedHashMap<>(); m.put("title", w.get("title")); m.put("view", w.get("view")); m.put("reportId", w.get("reportId"));
            CrmSavedReport r = report(ctx, w.get("reportId"));
            CrmObject src = r == null ? null : CrmReportTables.SOURCE.get(r.getSection());
            if (r == null || src == null || !ctx.can(src, CrmAction.READ)) { m.put("available", false); m.put("reason", "You don't have access to this report."); }
            else {
                try { CrmReportTables.Table t = tables.table(ctx, r.getSection(), r.getFilters()); m.put("available", true); m.put("columns", t.columns()); m.put("rows", t.rows().stream().limit(200).toList()); m.put("partial", t.partial()); m.put("rowCount", t.rows().size()); }
                catch (CrmException e) { m.put("available", false); m.put("reason", e.getMessage()); }
            }
            out.add(m);
        }
        Map<String, Object> res = new LinkedHashMap<>(); res.put("id", d.getId()); res.put("name", d.getName()); res.put("widgets", out);
        return res;
    }
}
