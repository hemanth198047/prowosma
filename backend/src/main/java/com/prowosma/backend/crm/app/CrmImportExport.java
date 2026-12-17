package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.util.*;

/** CSV import (preview first, then commit) and CSV export for companies, contacts and leads (deals export only). */
@Service
public class CrmImportExport {
    public static final int IMPORT_LIMIT = 1000, EXPORT_LIMIT = 5000;
    private static final Map<String, CrmObject> OBJECT = Map.of("companies", CrmObject.COMPANY, "contacts", CrmObject.CONTACT, "leads", CrmObject.LEAD, "deals", CrmObject.DEAL);
    private static final Map<String, List<String>> COLUMNS = Map.of(
            "companies", List.of("name", "type", "status", "industry", "website", "phone", "territory", "ownerEmail", "tags"),
            "contacts", List.of("firstName", "lastName", "emails", "phones", "jobTitle", "department", "city", "country", "ownerEmail", "tags"),
            "leads", List.of("firstName", "lastName", "email", "phone", "companyName", "jobTitle", "source", "status", "scoreCategory", "ownerEmail", "tags"),
            "deals", List.of("name", "amount", "currency", "status", "probability", "expectedCloseDate", "actualCloseDate", "dealType", "source", "ownerEmail"));

    private final CrmStore store;
    private final CrmAudit audit;
    private final CrmParties parties;
    private final CrmLeads leads;

    public CrmImportExport(CrmStore store, CrmAudit audit, CrmParties parties, CrmLeads leads) { this.store = store; this.audit = audit; this.parties = parties; this.leads = leads; }

    private static void kind(String kind) { if (!ImportPlan.supports(kind)) throw CrmException.invalid("You can import companies, contacts and leads."); }

    private record Parsed(List<String> headers, ImportPlan.Mapping mapping, List<List<String>> rows) {}

    private Parsed parse(CrmContext.Ctx ctx, String kind, String csv) {
        kind(kind);
        ctx.require(OBJECT.get(kind), CrmAction.IMPORT);
        ctx.require(OBJECT.get(kind), CrmAction.CREATE);
        List<List<String>> all;
        try { all = CsvCodec.parse(csv); } catch (IllegalArgumentException e) { throw CrmException.invalid(e.getMessage()); }
        if (all.size() < 2) throw CrmException.invalid("The file needs a header row and at least one row of data.");
        if (all.size() - 1 > IMPORT_LIMIT) throw CrmException.invalid("Import up to " + IMPORT_LIMIT + " rows at a time. This file has " + (all.size() - 1) + ".");
        ImportPlan.Mapping m = ImportPlan.map(kind, all.get(0));
        if (m.columnToField().isEmpty()) throw CrmException.invalid("None of the column headings were recognised. Use headings like " + String.join(", ", COLUMNS.get(kind).subList(0, 4)) + ".");
        return new Parsed(all.get(0), m, all.subList(1, all.size()));
    }

    /** Nothing is written. Says how the columns map and which rows would be refused, and why. */
    public Map<String, Object> preview(CrmContext.Ctx ctx, String kind, String csv) {
        Parsed p = parse(ctx, kind, csv);
        List<Map<String, Object>> problems = new ArrayList<>();
        int ok = 0;
        for (int i = 0; i < p.rows().size(); i++) {
            List<String> why = ImportPlan.rowProblems(kind, ImportPlan.body(p.mapping(), p.rows().get(i)));
            if (why.isEmpty()) ok++; else if (problems.size() < 50) problems.add(Map.of("row", i + 2, "problems", why));
        }
        Map<String, String> mapped = new LinkedHashMap<>();
        p.mapping().columnToField().forEach((col, field) -> mapped.put(p.headers().get(col), field));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rows", p.rows().size()); out.put("ready", ok); out.put("refused", p.rows().size() - ok);
        out.put("mapped", mapped); out.put("ignoredColumns", p.mapping().unmappedHeaders()); out.put("problems", problems);
        return out;
    }

    /** Creates the valid rows. A row that looks like an existing record is skipped, not duplicated; one bad row never stops the rest. */
    public Map<String, Object> commit(CrmContext.Ctx ctx, String kind, String csv) {
        Parsed p = parse(ctx, kind, csv);
        int created = 0, skipped = 0, failed = 0;
        List<Map<String, Object>> notes = new ArrayList<>();
        for (int i = 0; i < p.rows().size(); i++) {
            Map<String, Object> body = ImportPlan.body(p.mapping(), p.rows().get(i));
            List<String> why = ImportPlan.rowProblems(kind, body);
            if (!why.isEmpty()) { failed++; note(notes, i + 2, "refused", String.join("; ", why)); continue; }
            try {
                switch (kind) {
                    case "companies" -> parties.createCompany(ctx, body, false);
                    case "contacts" -> parties.createContact(ctx, body, false);
                    default -> leads.create(ctx, body, false);
                }
                created++;
            } catch (CrmException e) {
                if ("POSSIBLE_DUPLICATE".equals(e.getCode())) { skipped++; note(notes, i + 2, "skipped", "already exists"); }
                else { failed++; note(notes, i + 2, "refused", e.getMessage()); }
            } catch (RuntimeException e) { failed++; note(notes, i + 2, "refused", "could not be saved"); }
        }
        audit.record(ctx, "IMPORT", kind.toUpperCase(Locale.ROOT), "csv", Map.of("created", Arrays.asList(null, created), "skipped", Arrays.asList(null, skipped), "failed", Arrays.asList(null, failed)), null);
        return Map.of("created", created, "skipped", skipped, "failed", failed, "notes", notes);
    }

    private static void note(List<Map<String, Object>> notes, int row, String outcome, String why) { if (notes.size() < 50) notes.add(Map.of("row", row, "outcome", outcome, "why", why)); }

    public record Export(String csv, int rows, boolean partial) {}

    /** Records the caller may read, in the caller's scope, as CSV with spreadsheet formulas neutralised. */
    public Export export(CrmContext.Ctx ctx, String kind) {
        CrmObject obj = OBJECT.get(kind);
        if (obj == null) throw CrmException.invalid("You can export companies, contacts, leads and deals.");
        ctx.require(obj, CrmAction.EXPORT);
        Class<? extends CrmBase> cls = switch (kind) { case "companies" -> CrmCompany.class; case "contacts" -> CrmContact.class; case "leads" -> CrmLead.class; default -> CrmDeal.class; };
        CrmStore.Scan<? extends CrmBase> scan = store.scan(cls, ctx, obj, new Criteria(), EXPORT_LIMIT);
        List<String> cols = COLUMNS.get(kind);
        List<List<String>> rows = new ArrayList<>();
        rows.add(cols);
        for (CrmBase r : scan.items()) {
            Map<String, Object> f = store.facts(r);
            List<String> line = new ArrayList<>();
            for (String c : cols) line.add(cell(f.get(c)));
            rows.add(line);
        }
        audit.record(ctx, "EXPORT", kind.toUpperCase(Locale.ROOT), "csv", Map.of("rows", Arrays.asList(null, scan.items().size())), null);
        return new Export(CsvCodec.toCsv(rows), scan.items().size(), scan.partial());
    }

    private static String cell(Object o) {
        if (o == null) return "";
        if (o instanceof Collection<?> c) { StringJoiner j = new StringJoiner("; "); c.forEach(x -> j.add(String.valueOf(x))); return j.toString(); }
        return String.valueOf(o);
    }
}
