package com.prowosma.backend.subs;

import com.prowosma.backend.accounting.app.AccContext;
import com.prowosma.backend.accounting.app.AccPeriods;
import com.prowosma.backend.accounting.app.AccReceivables;
import com.prowosma.backend.accounting.core.AccException;
import com.prowosma.backend.accounting.model.AccInvoice;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * A subscription invoice as a DRAFT sales invoice in accounting. Nothing is posted: a person reviews and issues it there. One draft per subscription invoice.
 * Accounting cannot hold a negative price, so an invoice with a discount or credit line becomes one line at the invoice total, described as net of those lines.
 */
@Service
public class SubsBilling {
    private final OpsStore store;
    private final AccContext accCtx;
    private final AccReceivables receivables;
    private final AccPeriods periods;

    public SubsBilling(OpsStore store, AccContext accCtx, AccReceivables receivables, AccPeriods periods) { this.store = store; this.accCtx = accCtx; this.receivables = receivables; this.periods = periods; }

    /** True while the accounting invoice still exists (a discarded draft is deleted). */
    static boolean draftExists(String org, String accountingId, org.springframework.data.mongodb.core.MongoTemplate mongo) { return mongo.exists(Query.query(Criteria.where("organizationId").is(org).and("_id").is(accountingId)), "acc_invoices"); }
    private boolean draftExists(String org, String accountingId) { return draftExists(org, accountingId, store.mongo()); }

    @SuppressWarnings("unchecked") private static List<Document> docs(Object v) { return v == null ? List.of() : (List<Document>) v; }

    public Map<String, Object> draftInvoice(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document inv = store.get(c, SubsService.INV, id, "invoice");
        String existing = inv.getString("accountingInvoiceId");
        if (existing != null && !"PENDING".equals(existing)) {
            if (draftExists(c.org(), existing)) return Map.of("invoiceId", existing, "created", false);
            // The draft was discarded in Accounting: forget the dead link so the invoice can be sent again.
            store.mongo().updateFirst(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(id).and("accountingInvoiceId").is(existing)), new Update().unset("accountingInvoiceId"), SubsService.INV);
            inv.remove("accountingInvoiceId");
        }
        String customerId = str(b.get("customerId")), accountId = str(b.get("accountId"));
        if (customerId.isEmpty() || accountId.isEmpty()) throw OpsException.invalid("CHOOSE_CUSTOMER_AND_ACCOUNT", "Choose the accounting customer and the income account.");
        if (!"OPEN".equals(inv.getString("status"))) throw OpsException.conflict("NOT_OPEN", "Only an open invoice can be sent to accounting (this one is " + inv.getString("status") + ").");
        BigDecimal total = bd(inv.get("total"));
        if (total.signum() <= 0) throw OpsException.conflict("NOTHING_TO_BILL", "This invoice has nothing to pay.");
        List<AccReceivables.LineIn> lines = new ArrayList<>();
        List<String> negatives = new ArrayList<>(); String first = null;
        for (Document l : docs(inv.get("lines"))) {
            BigDecimal amt = bd(l.get("amount"));
            if (amt.signum() < 0) negatives.add(l.getString("description")); else if (first == null) first = l.getString("description");
        }
        if (negatives.isEmpty()) {
            for (Document l : docs(inv.get("lines"))) lines.add(new AccReceivables.LineIn(l.getString("description"), BigDecimal.ONE, bd(l.get("amount")), accountId, null));
        } else {
            String d = (first == null ? "Subscription" : first) + " (net of " + String.join(", ", negatives) + ")";
            lines.add(new AccReceivables.LineIn(d.length() > 300 ? d.substring(0, 297) + "..." : d, BigDecimal.ONE, total, accountId, null));
        }
        // Claim first so two requests cannot make two drafts; release if the draft fails.
        if (store.mongo().updateFirst(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(id).and("accountingInvoiceId").is(null)), new Update().set("accountingInvoiceId", "PENDING"), SubsService.INV).getModifiedCount() == 0) {
            Document again = store.get(c, SubsService.INV, id, "invoice");
            String now = again.getString("accountingInvoiceId");
            if (now != null && !"PENDING".equals(now)) return Map.of("invoiceId", now, "created", false);
            throw OpsException.conflict("BUSY", "A draft is being made for this invoice. Try again in a moment.");
        }
        try {
            AccContext.Ctx ac = accCtx.of(c.email());
            String base = periods.settings(ac).getBaseCurrency();
            String cur = inv.getString("currency");
            if (cur != null && !base.equalsIgnoreCase(cur)) throw OpsException.conflict("CURRENCY_MISMATCH", "This invoice is in " + cur + " but the books are kept in " + base + ". Make the invoice in accounting by hand.");
            String issue = java.time.LocalDate.now().toString();
            String due = inv.getString("dueOn") == null || inv.getString("dueOn").compareTo(issue) < 0 ? issue : inv.getString("dueOn");
            AccInvoice draft = receivables.createDraft(ac, customerId, issue, due, "Subscription " + inv.getString("subNumber") + " invoice " + inv.getString("number"), lines);
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("accountingInvoiceId", draft.getId()), SubsService.INV);
            store.audit(c, "subscriptions", "invoice", id, "DRAFTED_IN_ACCOUNTING", draft.getId());
            return Map.of("invoiceId", draft.getId(), "created", true);
        } catch (AccException ex) {
            release(c, id);
            throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage());
        } catch (RuntimeException ex) {
            release(c, id);
            throw ex;
        }
    }

    private void release(OpsContext.Ctx c, String id) {
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("accountingInvoiceId").is("PENDING")), new Update().unset("accountingInvoiceId"), SubsService.INV);
    }
}
