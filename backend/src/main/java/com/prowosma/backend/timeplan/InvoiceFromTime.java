package com.prowosma.backend.timeplan;

import com.prowosma.backend.model.Invoice;
import com.prowosma.backend.model.Task;
import com.prowosma.backend.model.TimeLog;
import com.prowosma.backend.repository.InvoiceRepository;
import com.prowosma.backend.repository.ProjectRepository;
import com.prowosma.backend.repository.TaskRepository;
import org.springframework.dao.DuplicateKeyException;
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
    private static BigDecimal dec(Object v, String what, BigDecimal max) {
        try { BigDecimal b = v == null || String.valueOf(v).isBlank() ? BigDecimal.ZERO : new BigDecimal(String.valueOf(v)); if (b.signum() < 0 || b.compareTo(max) > 0) throw new NumberFormatException(); return b; }
        catch (NumberFormatException e) { throw bad(HttpStatus.BAD_REQUEST, what + " must be a number of 0 or more."); }
    }

    public Invoice generate(String org, String by, Map<String, Object> req) {
        String projectId = req.get("projectId") == null || String.valueOf(req.get("projectId")).isBlank() ? null : String.valueOf(req.get("projectId"));
        var project = projectId == null ? null : projects.findById(projectId).filter(p -> org.equals(p.getOrganizationId())).orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "That project doesn't exist."));
        BigDecimal typedRate = dec(req.get("hourlyRate"), "The hourly rate", new BigDecimal("1000000")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal taxRate = dec(req.get("taxRate"), "The tax rate", new BigDecimal("100"));
        LocalDateTime from = req.get("from") == null ? null : LocalDateTime.parse(String.valueOf(req.get("from"))), to = req.get("to") == null ? null : LocalDateTime.parse(String.valueOf(req.get("to")));
        TimePolicy policy = plan.policy(org); Map<String, TimeRate> rates = plan.rates(org);

        String lockId = org + ":" + (projectId == null ? "ALL" : projectId);
        try { mongo.insert(new org.bson.Document("_id", lockId).append("at", new Date()), "time_invoice_locks"); }
        catch (DuplicateKeyException busy) {
            // a lock left behind by a crash must not block billing for good
            if (mongo.remove(Query.query(Criteria.where("_id").is(lockId).and("at").lt(new Date(System.currentTimeMillis() - 120_000))), "time_invoice_locks").getDeletedCount() == 0) throw bad(HttpStatus.CONFLICT, "Another invoice for this project is being created. Try again in a moment.");
            try { mongo.insert(new org.bson.Document("_id", lockId).append("at", new Date()), "time_invoice_locks"); } catch (DuplicateKeyException again) { throw bad(HttpStatus.CONFLICT, "Another invoice for this project is being created. Try again in a moment."); }
        }
        try {
            Criteria c = Criteria.where("organizationId").is(org).and("timeLogs").elemMatch(Criteria.where("billable").is(true).and("invoiceId").is(null));
            if (projectId != null) c = c.and("projectId").is(projectId);
            List<Task> ts = mongo.find(Query.query(c).limit(5000), Task.class);
            Map<String, Invoice.InvoiceLineItem> lines = new LinkedHashMap<>(); Map<String, int[]> raw = new HashMap<>(); BigDecimal subtotal = BigDecimal.ZERO; long unrated = 0; List<Object[]> picked = new ArrayList<>();
            for (Task t : ts) {
                if (t.getTimeLogs() == null) continue;
                for (TimeLog l : t.getTimeLogs()) {
                    if (!l.isBillable() || l.getInvoiceId() != null || l.getMinutes() <= 0) continue;
                    if ((from != null && l.getLoggedAt().isBefore(from)) || (to != null && !l.getLoggedAt().isBefore(to))) continue;
                    BigDecimal r0 = TimePlanService.rateFor(l.getHourlyRate(), l.getLoggedBy(), rates); final BigDecimal rate = r0.signum() == 0 ? typedRate : r0;
                    int bm = plan.billed(policy, l.getMinutes());
                    if (rate.signum() == 0) { unrated += bm; continue; }
                    String key = t.getId() + "|" + l.getLoggedBy() + "|" + rate.toPlainString();
                    Invoice.InvoiceLineItem li = lines.computeIfAbsent(key, k -> { Invoice.InvoiceLineItem x = new Invoice.InvoiceLineItem(); x.setTaskTitle(t.getTitle()); x.setDescription("Time logged: " + t.getTitle()); x.setLoggedBy(l.getLoggedBy()); x.setHourlyRate(rate.doubleValue()); return x; });
                    li.setMinutes(li.getMinutes() + bm); raw.computeIfAbsent(key, k -> new int[1])[0] += l.getMinutes(); picked.add(new Object[]{t, l});
                }
            }
            if (unrated > 0) throw bad(HttpStatus.UNPROCESSABLE_CONTENT, unrated + " billable minutes have no rate. Set a billing rate for the person, or type an hourly rate for this invoice.");
            if (lines.isEmpty()) throw bad(HttpStatus.UNPROCESSABLE_CONTENT, "There is no billable time left to invoice.");
            List<Invoice.InvoiceLineItem> items = new ArrayList<>();
            for (Invoice.InvoiceLineItem li : lines.values()) {
                BigDecimal amt = TimePlanService.amount(BigDecimal.valueOf(li.getHourlyRate()), li.getMinutes());
                li.setHours(BigDecimal.valueOf(li.getMinutes()).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP).doubleValue()); li.setAmount(amt.doubleValue()); subtotal = subtotal.add(amt); items.add(li);
            }
            BigDecimal tax = subtotal.multiply(taxRate).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            Invoice inv = new Invoice(); inv.setOrganizationId(org); inv.setProjectId(projectId); inv.setProjectName(project == null ? "All Projects" : project.getName());
            inv.setClientName(String.valueOf(req.getOrDefault("clientName", ""))); inv.setClientEmail(String.valueOf(req.getOrDefault("clientEmail", "")));
            inv.setTaxRate(taxRate.doubleValue()); inv.setLineItems(items); inv.setCreatedBy(by); inv.setIssuedAt(LocalDateTime.now()); inv.setDueAt(LocalDateTime.now().plusDays(30));
            inv.setInvoiceNumber("INV-" + String.format("%04d", invoices.countByOrganizationId(org) + 1));
            inv.setSubtotal(subtotal.doubleValue()); inv.setTaxAmount(tax.doubleValue()); inv.setTotal(subtotal.add(tax).doubleValue());
            Invoice saved = invoices.save(inv);
            try {
                Set<Task> touched = new LinkedHashSet<>(); for (Object[] pl : picked) { ((TimeLog) pl[1]).setInvoiceId(saved.getId()); touched.add((Task) pl[0]); }
                for (Task t : touched) tasks.save(t);
            } catch (RuntimeException e) { release(org, saved.getId()); invoices.deleteById(saved.getId()); throw e; }
            return saved;
        } finally { mongo.remove(Query.query(Criteria.where("_id").is(lockId)), "time_invoice_locks"); }
    }

    private void release(String org, String invoiceId) {
        for (Task t : mongo.find(Query.query(Criteria.where("organizationId").is(org).and("timeLogs.invoiceId").is(invoiceId)), Task.class)) {
            for (TimeLog l : t.getTimeLogs()) if (invoiceId.equals(l.getInvoiceId())) l.setInvoiceId(null);
            tasks.save(t);
        }
    }

    public Invoice mine(String org, String id) { return invoices.findById(id).filter(i -> org.equals(i.getOrganizationId())).orElseThrow(() -> bad(HttpStatus.NOT_FOUND, "Invoice not found.")); }

    /** Removes a draft invoice and frees its time. Sent, paid and overdue invoices are records and stay. */
    public void delete(String org, String id) {
        Invoice i = mine(org, id);
        if (!"DRAFT".equals(i.getStatus())) throw bad(HttpStatus.CONFLICT, "Only a draft invoice can be deleted. This one is " + i.getStatus().toLowerCase() + ".");
        release(org, id); invoices.deleteById(id);
    }
}
