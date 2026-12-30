package com.prowosma.backend.timeplan;

import com.prowosma.backend.model.Invoice;
import com.prowosma.backend.model.Task;
import com.prowosma.backend.model.TimeLog;
import com.prowosma.backend.repository.InvoiceRepository;
import com.prowosma.backend.repository.ProjectRepository;
import com.prowosma.backend.repository.TaskRepository;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Invoices built from logged time. Each billable entry can be invoiced once: it is stamped with the invoice id, and stamped entries are skipped next time.
 * Amounts are worked in BigDecimal from minutes (after the workspace's rounding policy) and the entry's rate, else the person's billing rate, else the rate typed
 * for the invoice. Time that has no rate at all stops the invoice, so nothing is billed at zero without anyone noticing. Only draft invoices can be removed,
 * and removing one frees its time again. Everything is limited to the caller's workspace.
 */
@Component
public class InvoiceFromTime {
    private final MongoTemplate mongo;
    private final TaskRepository tasks;
    private final ProjectRepository projects;
    private final InvoiceRepository invoices;
    private final TimePlanService plan;

    public InvoiceFromTime(MongoTemplate mongo, TaskRepository tasks, ProjectRepository projects, InvoiceRepository invoices, TimePlanService plan) {
        this.mongo = mongo; this.tasks = tasks; this.projects = projects; this.invoices = invoices; this.plan = plan;
    }

    private static ResponseStatusException bad(HttpStatus s, String m) { return new ResponseStatusException(s, m); }
    private static BigDecimal dec(double v, String what, BigDecimal max) { return dec((Object) BigDecimal.valueOf(v).toPlainString(), what, max); }
    private static BigDecimal dec(Object v, String what, BigDecimal max) {
        try { BigDecimal b = v == null || String.valueOf(v).isBlank() ? BigDecimal.ZERO : new BigDecimal(String.valueOf(v)); if (b.signum() < 0 || b.compareTo(max) > 0) throw new NumberFormatException(); return b; }
        catch (NumberFormatException e) { throw bad(HttpStatus.BAD_REQUEST, what + " must be a number of 0 or more."); }
    }

    public Invoice generate(String org, String by, Map<String, Object> req) {
        String projectId = req.get("projectId") == null || String.valueOf(req.get("projectId")).isBlank() ? null : String.valueOf(req.get("projectId"));
        var project = projectId == null ? null : projects.findById(projectId).filter(p -> org.equals(p.getOrganizationId())).orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "That project doesn't exist."));
        String cur = currency(req.get("currency"));
        BigDecimal typedRate = dec(req.get("hourlyRate"), "The hourly rate", new BigDecimal("1000000")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal taxRate = dec(req.get("taxRate"), "The tax rate", new BigDecimal("100"));
        LocalDateTime from = req.get("from") == null ? null : LocalDateTime.parse(String.valueOf(req.get("from"))), to = req.get("to") == null ? null : LocalDateTime.parse(String.valueOf(req.get("to")));
        TimePolicy policy = plan.policy(org); Map<String, TimeRate> rates = plan.rates(org);

        String lockId = org;   // one lock per workspace: an all-projects invoice and a project invoice must not run together
        try { mongo.insert(new Document("_id", lockId).append("at", new Date()), "time_invoice_locks"); }
        catch (DuplicateKeyException busy) {
            // a lock left behind by a crash must not block billing for good
            if (mongo.remove(Query.query(Criteria.where("_id").is(lockId).and("at").lt(new Date(System.currentTimeMillis() - 120_000))), "time_invoice_locks").getDeletedCount() == 0) throw bad(HttpStatus.CONFLICT, "Another invoice is being created for this workspace. Try again in a moment.");
            try { mongo.insert(new Document("_id", lockId).append("at", new Date()), "time_invoice_locks"); } catch (DuplicateKeyException again) { throw bad(HttpStatus.CONFLICT, "Another invoice is being created for this workspace. Try again in a moment."); }
        }
        try {
            Criteria c = Criteria.where("organizationId").is(org).and("timeLogs").elemMatch(Criteria.where("billable").is(true).and("invoiceId").is(null));
            if (projectId != null) c = c.and("projectId").is(projectId);
            List<Task> ts = mongo.find(Query.query(c).limit(5000), Task.class);
            Map<String, Invoice.InvoiceLineItem> lines = new LinkedHashMap<>(); Map<String, int[]> raw = new HashMap<>(); long unassignedMin = 0; BigDecimal subtotal = BigDecimal.ZERO; long unrated = 0; List<Object[]> picked = new ArrayList<>();   // task, log, index in the task
            
            for (Task t : ts) {
                if (t.getTimeLogs() == null) continue;
                for (int li0 = 0; li0 < t.getTimeLogs().size(); li0++) {
                    TimeLog l = t.getTimeLogs().get(li0); final int idx = li0;
                    if (!l.isBillable() || l.getInvoiceId() != null || l.getMinutes() <= 0) continue;
                    if (TimeAttribution.blank(l.getLoggedBy())) { unassignedMin += l.getMinutes(); continue; }   // old entries with no person are never billed until an administrator maps them
                    if ((from != null && l.getLoggedAt().isBefore(from)) || (to != null && !l.getLoggedAt().isBefore(to))) continue;
                    BigDecimal r0 = TimePlanService.rateFor(l.getHourlyRate(), l.getLoggedBy(), rates); final BigDecimal rate = r0.signum() == 0 ? typedRate : r0;
                    int bm = plan.billed(policy, l.getMinutes());
                    if (rate.signum() == 0) { unrated += bm; continue; }
                    String key = t.getId() + "|" + l.getLoggedBy() + "|" + rate.toPlainString();
                    Invoice.InvoiceLineItem li = lines.computeIfAbsent(key, k -> { Invoice.InvoiceLineItem x = new Invoice.InvoiceLineItem(); x.setTaskTitle(t.getTitle()); x.setDescription("Time logged: " + t.getTitle()); x.setLoggedBy(l.getLoggedBy()); x.setHourlyRate(rate.doubleValue()); return x; });
                    li.setMinutes(li.getMinutes() + bm); raw.computeIfAbsent(key, k -> new int[1])[0] += l.getMinutes(); picked.add(new Object[]{t, l, idx});
                }
            }
            if (unrated > 0) throw bad(HttpStatus.UNPROCESSABLE_CONTENT, unrated + " billable minutes have no rate. Set a billing rate for the person, or type an hourly rate for this invoice.");
            if (lines.isEmpty()) throw bad(HttpStatus.UNPROCESSABLE_CONTENT, "There is no billable time left to invoice." + (unassignedMin > 0 ? " " + unassignedMin + " minutes of old time have no person and are not billed until they are mapped to one." : ""));
            List<Invoice.InvoiceLineItem> items = new ArrayList<>();
            for (Invoice.InvoiceLineItem li : lines.values()) {
                BigDecimal amt = TimePlanService.amount(BigDecimal.valueOf(li.getHourlyRate()), li.getMinutes());
                li.setHours(BigDecimal.valueOf(li.getMinutes()).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP).doubleValue()); li.setAmount(amt.doubleValue()); subtotal = subtotal.add(amt); items.add(li);
            }
            BigDecimal tax = subtotal.multiply(taxRate).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            Invoice inv = new Invoice(); inv.setOrganizationId(org); inv.setProjectId(projectId); inv.setProjectName(project == null ? "All Projects" : project.getName());
            inv.setClientName(String.valueOf(req.getOrDefault("clientName", ""))); inv.setClientEmail(String.valueOf(req.getOrDefault("clientEmail", "")));
            inv.setTaxRate(taxRate.doubleValue()); inv.setLineItems(items); inv.setCreatedBy(by); inv.setIssuedAt(LocalDateTime.now()); inv.setDueAt(LocalDateTime.now().plusDays(30));
            inv.setInvoiceNumber(nextNumber(org)); inv.setCurrency(cur);
            inv.setSubtotal(subtotal.doubleValue()); inv.setTaxAmount(tax.doubleValue()); inv.setTotal(subtotal.add(tax).doubleValue());
            Invoice saved = invoices.save(inv);
            // Stamp each entry with a targeted update that only matches the same entry, still unstamped. If anything changed since it was read, undo and stop.
            List<Object[]> stamped = new ArrayList<>();
            for (Object[] pl : picked) {
                Task t = (Task) pl[0]; TimeLog l = (TimeLog) pl[1]; int i = (int) pl[2];
                var r = mongo.updateFirst(Query.query(Criteria.where("_id").is(t.getId()).and("organizationId").is(org).and("timeLogs." + i + "._id").is(l.getId()).and("timeLogs." + i + ".invoiceId").is(null)),
                        new Update().set("timeLogs." + i + ".invoiceId", saved.getId()), Task.class);
                if (r.getModifiedCount() == 0) { release(org, saved.getId()); invoices.deleteById(saved.getId()); throw bad(HttpStatus.CONFLICT, "Time entries changed while the invoice was being made. Nothing was invoiced; try again."); }
                stamped.add(pl);
            }
            return saved;
        } finally { mongo.remove(Query.query(Criteria.where("_id").is(lockId)), "time_invoice_locks"); }
    }

    /** Numbers come from a counter, never from a count of existing invoices, so deleting a draft can't make a number repeat. */
    public String nextNumber(String org) {
        long highest = 0;
        for (Invoice i : invoices.findByOrganizationId(org)) { String n = i.getInvoiceNumber() == null ? "" : i.getInvoiceNumber().replaceAll("\\D", ""); if (!n.isEmpty() && n.length() < 12) highest = Math.max(highest, Long.parseLong(n)); }
        mongo.upsert(Query.query(Criteria.where("_id").is("invoice:" + org)), new Update().setOnInsert("seq", highest).set("organizationId", org), "counters");
        // a counter that fell behind the invoices that exist (older data, restores) is moved up first
        mongo.updateFirst(Query.query(Criteria.where("_id").is("invoice:" + org).and("seq").lt(highest)), new Update().set("seq", highest), "counters");
        Document d = mongo.findAndModify(Query.query(Criteria.where("_id").is("invoice:" + org)), new Update().inc("seq", 1), FindAndModifyOptions.options().returnNew(true), Document.class, "counters");
        return "INV-" + String.format("%04d", ((Number) d.get("seq")).longValue());
    }

    private static String currency(Object v) {
        String c = v == null ? "USD" : String.valueOf(v).trim().toUpperCase(Locale.ROOT);
        if (!c.matches("[A-Z]{3}")) throw bad(HttpStatus.BAD_REQUEST, "The currency must be a three-letter code like USD or INR.");
        return c;
    }

    /** A manually entered invoice: always a new record in this workspace (any id sent is ignored), totals worked out here in exact money. */
    public Invoice create(String org, String by, Invoice in) {
        in.setId(null); in.setOrganizationId(org); in.setCreatedBy(by); in.setIssuedAt(LocalDateTime.now()); in.setStatus("DRAFT"); in.setPaidAt(null);
        in.setInvoiceNumber(nextNumber(org)); in.setCurrency(currency(in.getCurrency()));
        BigDecimal tax = dec(in.getTaxRate(), "The tax rate", new BigDecimal("100")), sub = BigDecimal.ZERO;
        if (in.getLineItems() != null) for (Invoice.InvoiceLineItem li : in.getLineItems()) { if (li.getAmount() < 0 || li.getAmount() > 1e9) throw bad(HttpStatus.BAD_REQUEST, "Line amounts must be 0 or more."); sub = sub.add(BigDecimal.valueOf(li.getAmount()).setScale(2, RoundingMode.HALF_UP)); }
        BigDecimal t = sub.multiply(tax).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        in.setSubtotal(sub.doubleValue()); in.setTaxAmount(t.doubleValue()); in.setTotal(sub.add(t).doubleValue());
        return invoices.save(in);
    }

    private static final Map<String, Set<String>> NEXT = Map.of("DRAFT", Set.of("SENT"), "SENT", Set.of("PAID", "OVERDUE"), "OVERDUE", Set.of("PAID", "SENT"), "PAID", Set.of());

    /** Status only moves forward: DRAFT to SENT to PAID (or OVERDUE). A sent invoice can't go back to a draft, so it can't be deleted by that route. */
    public Invoice update(String org, String id, Invoice u) {
        Invoice e = mine(org, id);
        if (u.getStatus() != null && !u.getStatus().equals(e.getStatus())) {
            if (!NEXT.getOrDefault(e.getStatus(), Set.of()).contains(u.getStatus())) throw bad(HttpStatus.CONFLICT, "An invoice can't go from " + e.getStatus().toLowerCase() + " to " + u.getStatus().toLowerCase() + ".");
            e.setStatus(u.getStatus()); if ("PAID".equals(u.getStatus())) e.setPaidAt(LocalDateTime.now());
        }
        if (u.getClientName() != null) e.setClientName(u.getClientName());
        if (u.getClientEmail() != null) e.setClientEmail(u.getClientEmail());
        if (u.getNotes() != null) e.setNotes(u.getNotes());
        if (u.getDueAt() != null) e.setDueAt(u.getDueAt());
        return invoices.save(e);
    }

    private void release(String org, String invoiceId) {
        for (Task t : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("timeLogs.invoiceId").is(invoiceId)), Task.class))
            for (int i = 0; i < t.getTimeLogs().size(); i++)
                if (invoiceId.equals(t.getTimeLogs().get(i).getInvoiceId()))
                    mongo.updateFirst(Query.query(Criteria.where("_id").is(t.getId()).and("timeLogs." + i + ".invoiceId").is(invoiceId)), new Update().set("timeLogs." + i + ".invoiceId", null), Task.class);
    }

    public Invoice mine(String org, String id) { return invoices.findById(id).filter(i -> org.equals(i.getOrganizationId())).orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "Invoice not found.")); }

    /** Removes a draft invoice and frees its time. Sent, paid and overdue invoices are records and stay. */
    public void delete(String org, String id) {
        Invoice i = mine(org, id);
        if (!"DRAFT".equals(i.getStatus())) throw bad(HttpStatus.CONFLICT, "Only a draft invoice can be deleted. This one is " + i.getStatus().toLowerCase() + ".");
        release(org, id); invoices.deleteById(id);
    }
}
