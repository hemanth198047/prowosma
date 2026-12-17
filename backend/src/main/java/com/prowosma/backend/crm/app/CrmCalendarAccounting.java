package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Two file exports that need no outside account: a calendar file (.ics) of the person's planned follow-ups and upcoming contract end dates,
 * to import into any calendar app, and an accounting CSV of accepted quotes, one row per line, for a bookkeeper or accounting system to import.
 * Neither is a live connection: they are snapshots at the moment of download.
 */
@Service
public class CrmCalendarAccounting {
    private static final int LIMIT = 2000;
    private final CrmStore store;
    private final CrmAudit audit;

    public CrmCalendarAccounting(CrmStore store, CrmAudit audit) { this.store = store; this.audit = audit; }

    public String calendar(CrmContext.Ctx ctx, Instant now) {
        List<IcsWriter.Event> events = new ArrayList<>();
        if (ctx.can(CrmObject.ACTIVITY, CrmAction.READ)) {
            Criteria c = Criteria.where("organizationId").is(ctx.org()).and("archived").is(false).and("status").is("PLANNED").and("ownerEmail").is(ctx.email()).and("dueAt").ne(null);
            for (CrmActivity a : store.mongo().find(new Query(c).limit(LIMIT), CrmActivity.class))
                events.add(new IcsWriter.Event("act-" + a.getId() + "@prowosma-crm", (a.getType() == null ? "Follow-up" : a.getType().replace('_', ' ').toLowerCase(Locale.ROOT)) + ": " + a.getSubject(), a.getDescription(), a.getDueAt(), 30, null));
        }
        if (ctx.can(CrmObject.CONTRACT, CrmAction.READ)) {
            CrmStore.Scan<CrmContract> cs = store.scan(CrmContract.class, ctx, CrmObject.CONTRACT, Criteria.where("status").is("ACTIVE"), LIMIT);
            for (CrmContract k : cs.items()) if (k.getEndDate() != null && !k.getEndDate().isBefore(now.atZone(ZoneOffset.UTC).toLocalDate()))
                events.add(new IcsWriter.Event("contract-" + k.getId() + "@prowosma-crm", "Contract ends: " + (k.getTitle() == null ? k.getNumber() : k.getTitle()), "Contract " + k.getNumber() + " ends. Notice period " + k.getNoticeDays() + " days.", null, 0, k.getEndDate()));
        }
        audit.record(ctx, "EXPORT", "CALENDAR", "ics", Map.of("events", Arrays.asList(null, events.size())), null);
        return IcsWriter.calendar("Prowosma", events, now);
    }

    /** One row per quote line for accepted quotes. Needs the export right on quotes. */
    public String accountingCsv(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.QUOTE, CrmAction.EXPORT);
        CrmStore.Scan<CrmQuote> quotes = store.scan(CrmQuote.class, ctx, CrmObject.QUOTE, Criteria.where("status").is("ACCEPTED"), LIMIT);
        Set<String> ids = new HashSet<>();
        quotes.items().forEach(q -> { if (q.getCompanyId() != null) ids.add(q.getCompanyId()); });
        Map<String, String> names = new HashMap<>();
        if (!ids.isEmpty() && ctx.can(CrmObject.COMPANY, CrmAction.READ))
            store.mongo().find(Query.query(Criteria.where("_id").in(ids).and("organizationId").is(ctx.org())), CrmCompany.class).forEach(c -> names.put(c.getId(), c.getName()));
        List<List<String>> rows = new ArrayList<>();
        rows.add(List.of("Quote", "Accepted on", "Customer", "Currency", "Description", "Quantity", "Unit price", "Discount %", "Tax %", "Net amount", "Tax amount", "Quote total"));
        for (CrmQuote q : quotes.items()) for (CrmQuote.Line l : q.getLines())
            rows.add(List.of(s(q.getNumber()), q.getDecidedAt() == null ? "" : q.getDecidedAt().atZone(ZoneOffset.UTC).toLocalDate().toString(), names.getOrDefault(q.getCompanyId(), ""), s(q.getCurrency()), s(l.getDescription()), s(l.getQuantity()), s(l.getUnitPrice()), s(l.getDiscountPct()), s(l.getTaxPct()), s(l.getNetAmount()), s(l.getTaxAmount()), s(q.getTotal())));
        audit.record(ctx, "EXPORT", "ACCOUNTING", "csv", Map.of("rows", Arrays.asList(null, rows.size() - 1)), null);
        return CsvCodec.toCsv(rows);
    }
    private static String s(Object o) { return o == null ? "" : (o instanceof java.math.BigDecimal b ? b.toPlainString() : String.valueOf(o)); }
}
