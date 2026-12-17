package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.CrmSavedReport;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.util.*;

/** Saved report definitions and CSV export of any report. A report is private to its creator unless shared; running it always applies the runner's own access. */
@Service
public class CrmSavedReports {
    static final Set<String> FIELDS = Set.of("name", "section", "filters", "shared");
    static final int MAX_PER_PERSON = 50;
    private final CrmStore store;
    private final CrmAudit audit;
    private final CrmReportTables tables;

    public CrmSavedReports(CrmStore store, CrmAudit audit, CrmReportTables tables) { this.store = store; this.audit = audit; this.tables = tables; }

    private Criteria visible(CrmContext.Ctx ctx) { return Criteria.where("organizationId").is(ctx.org()).and("archived").is(false).orOperator(Criteria.where("ownerEmail").is(ctx.email()), Criteria.where("shared").is(true)); }

    public List<CrmSavedReport> list(CrmContext.Ctx ctx) {
        // only reports whose data the person may read, so a shared sales report doesn't appear for a role with no deal access
        return store.mongo().find(new Query(visible(ctx)).with(Sort.by("name")).limit(200), CrmSavedReport.class).stream()
                .filter(r -> CrmReportTables.SOURCE.get(r.getSection()) != null && ctx.can(CrmReportTables.SOURCE.get(r.getSection()), CrmAction.READ)).toList();
    }

    private CrmSavedReport mine(CrmContext.Ctx ctx, String id) {
        CrmSavedReport r = id == null ? null : store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org()).and("archived").is(false)), CrmSavedReport.class);
        if (r == null || !(r.getOwnerEmail().equalsIgnoreCase(ctx.email()) || r.isShared())) throw CrmException.notFound("report");
        return r;
    }

    private void check(CrmContext.Ctx ctx, CrmSavedReport r) {
        if (r.getName() == null || r.getName().isBlank()) throw CrmException.invalid("Give the report a name.");
        r.setName(r.getName().trim());
        CrmObject src = CrmReportTables.SOURCE.get(r.getSection());
        if (src == null) throw CrmException.invalid("Choose a report: pipeline, forecast, winLoss, leadSources, tickets or renewals.");
        ctx.require(src, CrmAction.READ);
        String p = CrmReportTables.filterProblem(r.getFilters());
        if (p != null) throw CrmException.invalid(p);
        r.getFilters().values().removeIf(v -> v == null || v.isBlank());
    }

    public CrmSavedReport create(CrmContext.Ctx ctx, Map<String, Object> body) {
        CrmSavedReport r = store.create(CrmSavedReport.class, body, FIELDS);
        check(ctx, r);
        if (store.mongo().count(Query.query(Criteria.where("organizationId").is(ctx.org()).and("ownerEmail").is(ctx.email()).and("archived").is(false)), CrmSavedReport.class) >= MAX_PER_PERSON) throw CrmException.conflict("TOO_MANY", "You can keep " + MAX_PER_PERSON + " saved reports. Remove one first.");
        r.setOwnerEmail(ctx.email());
        CrmSavedReport saved = store.mongo().insert(prepare(r, ctx));
        audit.record(ctx, "CREATE", "REPORT", saved.getId(), Map.of("name", Arrays.asList(null, saved.getName()), "section", Arrays.asList(null, saved.getSection())), null);
        return saved;
    }

    private CrmSavedReport prepare(CrmSavedReport r, CrmContext.Ctx ctx) {
        r.setId(null); r.setVersion(null); r.setOrganizationId(ctx.org()); r.setCreatedBy(ctx.email()); r.setUpdatedBy(ctx.email());
        r.setCreatedAt(java.time.Instant.now()); r.setUpdatedAt(r.getCreatedAt()); r.setArchived(false);
        return r;
    }

    public CrmSavedReport update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmSavedReport r = mine(ctx, id);
        if (!r.getOwnerEmail().equalsIgnoreCase(ctx.email()) && !ctx.admin()) throw CrmException.forbidden("Only the person who saved this report can change it.");
        Map<String, Object> changes = store.patch(r, body, FIELDS);
        check(ctx, r);
        CrmSavedReport saved = store.save(r, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "REPORT", id, changes, null);
        return saved;
    }

    public void remove(CrmContext.Ctx ctx, String id) {
        CrmSavedReport r = mine(ctx, id);
        if (!r.getOwnerEmail().equalsIgnoreCase(ctx.email()) && !ctx.admin()) throw CrmException.forbidden("Only the person who saved this report can remove it.");
        r.setArchived(true); r.setArchivedAt(java.time.Instant.now());
        store.save(r, ctx, null);
        audit.record(ctx, "ARCHIVE", "REPORT", id, Map.of("archived", Arrays.asList(false, true)), null);
    }

    public CrmReportTables.Table run(CrmContext.Ctx ctx, String id) { CrmSavedReport r = mine(ctx, id); return tables.table(ctx, r.getSection(), r.getFilters()); }

    public CrmReportTables.Table adHoc(CrmContext.Ctx ctx, String section, Map<String, String> filters) { return tables.table(ctx, section, filters); }

    /** CSV of a report. Needs the export right on the report's source records, and is audited. */
    public String csv(CrmContext.Ctx ctx, CrmReportTables.Table t) {
        ctx.require(CrmReportTables.SOURCE.get(t.section()), CrmAction.EXPORT);
        List<List<String>> rows = new ArrayList<>();
        rows.add(t.columns()); rows.addAll(t.rows());
        audit.record(ctx, "EXPORT", "REPORT", t.section(), Map.of("rows", Arrays.asList(null, t.rows().size())), null);
        return CsvCodec.toCsv(rows);
    }
}
