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
    static final Set<String> FIELDS = Set.of("name", "section", "filters", "shared", "schedule", "recipients");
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
        if (r.getSchedule() != null && r.getSchedule().isBlank()) r.setSchedule(null);
        if (r.getSchedule() != null && !Set.of("DAILY", "WEEKLY", "MONTHLY").contains(r.getSchedule())) throw CrmException.invalid("Schedule is DAILY, WEEKLY or MONTHLY, or leave it empty.");
        List<String> rec = new ArrayList<>();
        for (String e : r.getRecipients() == null ? List.<String>of() : r.getRecipients()) { String n = CrmNormalize.email(e); if (n != null && !rec.contains(n) && !n.equalsIgnoreCase(r.getOwnerEmail() == null ? ctx.email() : r.getOwnerEmail())) rec.add(n); }
        if (rec.size() > 10) throw CrmException.invalid("A report can go to at most 10 other people.");
        if (!rec.isEmpty() && r.getSchedule() == null) throw CrmException.invalid("Choose a schedule to send the report to other people.");
        for (String n : rec) if (context == null || !context.isMember(ctx.org(), n)) throw CrmException.invalid(n + " isn't a member of this workspace.");
        r.setRecipients(rec);
    }

    // ── scheduled delivery ───────────────────────────────────────────────────
    private com.prowosma.backend.service.EmailService email;
    private CrmContext context;
    private com.prowosma.backend.service.VisibilityService visibility;
    @org.springframework.beans.factory.annotation.Autowired(required = false) public void setVisibility(com.prowosma.backend.service.VisibilityService v) { this.visibility = v; }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setDelivery(com.prowosma.backend.service.EmailService email, CrmContext context) { this.email = email; this.context = context; }

    /** Every morning: scheduled reports that are due are run with their owner's own access and e-mailed to that owner only. */
    @org.springframework.scheduling.annotation.Scheduled(cron = "0 30 6 * * *")
    public void deliverDueReports() { try { deliverDue(java.time.Instant.now()); } catch (RuntimeException e) { /* next morning retries */ } }

    /** Returns how many reports were sent. */
    public int deliverDue(java.time.Instant now) {
        if (email == null || context == null) return 0;
        int sent = 0;
        for (CrmSavedReport r : store.mongo().find(Query.query(Criteria.where("schedule").ne(null).and("archived").is(false)).limit(500), CrmSavedReport.class)) {
            if (!due(r, now)) continue;
            try {
                CrmObject src = CrmReportTables.SOURCE.get(r.getSection());
                String org = r.getOrganizationId();
                // no valid owner, no report: if the owner has left, lost access or is under an access profile, nothing goes to anyone
                if (!eligible(org, r.getOwnerEmail(), src)) continue;
                List<String> people = new ArrayList<>(); people.add(r.getOwnerEmail()); if (r.getRecipients() != null) people.addAll(r.getRecipients());
                List<String> done = new ArrayList<>(r.getDeliveredThisRound() == null ? List.<String>of() : r.getDeliveredThisRound());
                boolean allDone = true;
                for (String person : people) {
                    if (done.contains(person)) continue;
                    try {
                        // each person gets the report run with their own access; someone who lost access, left the workspace or is under an access profile gets nothing
                        if (!person.equalsIgnoreCase(r.getOwnerEmail()) && !eligible(org, person, src)) continue;
                        CrmReportTables.Table t = tables.table(context.forOrg(org, person), r.getSection(), r.getFilters());
                        if (email.sendHtmlEmailForWorkspace(org, person, null, "Report: " + r.getName(), html(r, t))) {
                            done.add(person);
                            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new org.springframework.data.mongodb.core.query.Update().set("deliveredThisRound", done), CrmSavedReport.class);
                        } else allDone = false;
                    } catch (RuntimeException one) { allDone = false; /* retried for this person next time */ }
                }
                if (allDone) {
                    store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new org.springframework.data.mongodb.core.query.Update().set("lastSentAt", now).set("deliveredThisRound", new ArrayList<String>()), CrmSavedReport.class);
                    sent++;
                }
            } catch (RuntimeException e) { /* one failing report must not stop the rest */ }
        }
        return sent;
    }

    /** In the workspace now, allowed to read the report's data, and not under an access profile (which a background job cannot apply, so it sends nothing rather than guess). */
    private boolean eligible(String org, String person, CrmObject src) {
        if (src == null || !context.isMember(org, person)) return false;
        try {
            if (visibility != null && visibility.scopeFor(person, org).isRestricted()) return false;
            return context.forOrg(org, person).can(src, CrmAction.READ);
        } catch (RuntimeException e) { return false; }
    }

    static boolean due(CrmSavedReport r, java.time.Instant now) {
        if (r.getSchedule() == null) return false;
        if (r.getLastSentAt() == null) return true;
        long hours = java.time.Duration.between(r.getLastSentAt(), now).toHours();
        return switch (r.getSchedule()) { case "DAILY" -> hours >= 20; case "WEEKLY" -> hours >= 6 * 24 + 12; case "MONTHLY" -> hours >= 27 * 24; default -> false; };
    }

    private static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); }

    private static String html(CrmSavedReport r, CrmReportTables.Table t) {
        StringBuilder b = new StringBuilder("<p>Your scheduled report <b>").append(esc(r.getName())).append("</b> (").append(esc(r.getSchedule().toLowerCase(Locale.ROOT))).append(").</p><table border=\"1\" cellpadding=\"4\" style=\"border-collapse:collapse\"><tr>");
        for (String c : t.columns()) b.append("<th>").append(esc(c)).append("</th>");
        b.append("</tr>");
        int n = 0;
        for (List<String> row : t.rows()) { if (n++ >= 100) break; b.append("<tr>"); for (String c : row) b.append("<td>").append(esc(c)).append("</td>"); b.append("</tr>"); }
        b.append("</table>");
        if (t.rows().size() > 100) b.append("<p>Showing the first 100 of ").append(t.rows().size()).append(" rows. Open the report in the CRM for the rest.</p>");
        if (t.partial()) b.append("<p>This report is partial: some records were not included.</p>");
        return b.toString();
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

    /** The report as a PDF: the same table and the same access and export check as the CSV, audited. */
    public byte[] pdf(CrmContext.Ctx ctx, CrmReportTables.Table t, String title) {
        ctx.require(CrmReportTables.SOURCE.get(t.section()), CrmAction.EXPORT);
        audit.record(ctx, "EXPORT", "REPORT", t.section(), Map.of("rows", Arrays.asList(null, t.rows().size()), "format", Arrays.asList(null, "pdf")), null);
        List<String> notes = new ArrayList<>(t.notes() == null ? List.<String>of() : t.notes());
        if (t.partial()) notes.add("This report is partial: some records were not included.");
        if (t.rows().size() > 2000) notes.add("Showing the first 2000 of " + t.rows().size() + " rows.");
        return com.prowosma.backend.util.TablePdf.build(title, notes, t.columns(), t.rows().stream().limit(2000).toList());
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
