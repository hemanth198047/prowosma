package com.prowosma.backend.commerce;

import com.prowosma.backend.accounting.app.AccContext;
import com.prowosma.backend.accounting.app.AccPeriods;
import com.prowosma.backend.accounting.app.AccReceivables;
import com.prowosma.backend.accounting.core.AccException;
import com.prowosma.backend.accounting.model.AccInvoice;
import com.prowosma.backend.crm.app.CrmContext;
import com.prowosma.backend.crm.app.CrmParties;
import com.prowosma.backend.crm.core.CrmException;
import com.prowosma.backend.crm.model.CrmContact;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Hands a shop order to Accounting (one DRAFT sales invoice with exactly the order's total; nothing is posted until it is issued there)
 * and to the CRM (a contact for the buyer). Both are done by a person, once per order; asking again returns the first result.
 */
@Service
public class ShopPosting {
    private final OpsStore store;
    private final AccContext accCtx;
    private final AccReceivables receivables;
    private final AccPeriods periods;
    private final CrmContext crmCtx;
    private final CrmParties parties;

    public ShopPosting(OpsStore store, AccContext accCtx, AccReceivables receivables, AccPeriods periods, CrmContext crmCtx, CrmParties parties) {
        this.store = store; this.accCtx = accCtx; this.receivables = receivables; this.periods = periods; this.crmCtx = crmCtx; this.parties = parties;
    }

    public Map<String, Object> draftInvoice(OpsContext.Ctx c, String orderId, Map<String, Object> b) {
        c.requireManager(); Document o = store.get(c, ShopService.ORDERS, orderId, "order");
        String existing = o.getString("accountingInvoiceId");
        if (existing != null && !"PENDING".equals(existing)) {
            if (store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(existing)), "acc_invoices")) return Map.of("invoiceId", existing, "created", false);
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(orderId).and("accountingInvoiceId").is(existing)), new Update().unset("accountingInvoiceId"), ShopService.ORDERS);
        }
        if ("CANCELLED".equals(o.getString("status"))) throw OpsException.conflict("CANCELLED", "A cancelled order can't be invoiced.");
        String customerId = str(b.get("customerId")), incomeId = str(b.get("incomeAccountId")), taxCodeId = str(b.get("taxCodeId"));
        if (customerId.isEmpty() || incomeId.isEmpty()) throw OpsException.invalid("CHOOSE_CUSTOMER_AND_ACCOUNT", "Choose the accounting customer and the sales income account.");
        BigDecimal tax = bd(o.get("tax"));
        if (tax.signum() > 0 && taxCodeId.isEmpty()) throw OpsException.invalid("TAX_CODE_REQUIRED", "This order carries " + tax.toPlainString() + " tax. Choose the sales tax code that matches the shop's rate.");
        if (tax.signum() > 0 && bd(o.get("subtotal")).subtract(bd(o.get("discount"))).add(bd(o.get("shipping"))).compareTo(bd(o.get("total"))) == 0) throw OpsException.conflict("TAX_INCLUDED", "This shop's prices include tax. Make the invoice in Accounting by hand so the tax is split correctly.");
        String tc = tax.signum() > 0 ? taxCodeId : null;
        List<AccReceivables.LineIn> lines = new ArrayList<>();
        for (Document l : ShopService.docs(o.get("lines"))) lines.add(new AccReceivables.LineIn((str(l.get("title")).length() > 280 ? str(l.get("title")).substring(0, 280) : str(l.get("title"))) + " x " + l.get("quantity"), BigDecimal.ONE, bd(l.get("lineTotal")), incomeId, tc));
        if (bd(o.get("discount")).signum() > 0) lines.add(new AccReceivables.LineIn("Discount", BigDecimal.ONE, bd(o.get("discount")).negate(), incomeId, tc));
        if (bd(o.get("shipping")).signum() > 0) lines.add(new AccReceivables.LineIn("Shipping", BigDecimal.ONE, bd(o.get("shipping")), incomeId, null));
        if (store.mongo().updateFirst(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(orderId).and("accountingInvoiceId").is(null)), new Update().set("accountingInvoiceId", "PENDING"), ShopService.ORDERS).getModifiedCount() == 0) {
            String now = store.get(c, ShopService.ORDERS, orderId, "order").getString("accountingInvoiceId");
            if (now != null && !"PENDING".equals(now)) return Map.of("invoiceId", now, "created", false);
            throw OpsException.conflict("BUSY", "A draft is being made for this order. Try again in a moment.");
        }
        try {
            AccContext.Ctx ac = accCtx.of(c.email()); String base = periods.settings(ac).getBaseCurrency(), cur = o.getString("currency");
            if (cur != null && !base.equalsIgnoreCase(cur)) throw OpsException.conflict("CURRENCY_MISMATCH", "This order is in " + cur + " but the books are kept in " + base + ". Make the invoice in Accounting by hand.");
            String today = LocalDate.now().toString();
            AccInvoice draft = receivables.createDraft(ac, customerId, today, today, "Shop order " + o.getString("number"), lines);
            if (draft.getTotal().compareTo(bd(o.get("total"))) != 0) {
                BigDecimal got = draft.getTotal(); receivables.discardDraft(ac, draft.getId());
                throw OpsException.conflict("TOTAL_MISMATCH", "Accounting worked out " + got.toPlainString() + " but the order total is " + bd(o.get("total")).toPlainString() + " (the tax code's rate probably differs from the shop's). No invoice was made.");
            }
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(orderId)), new Update().set("accountingInvoiceId", draft.getId()), ShopService.ORDERS);
            store.audit(c, "commerce", "order", orderId, "DRAFTED_IN_ACCOUNTING", draft.getId());
            return Map.of("invoiceId", draft.getId(), "created", true);
        } catch (AccException ex) { release(orderId); throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage()); }
        catch (RuntimeException ex) { release(orderId); throw ex; }
    }
    private void release(String id) { store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("accountingInvoiceId").is("PENDING")), new Update().unset("accountingInvoiceId"), ShopService.ORDERS); }

    /** Finds the buyer in the CRM by e-mail or adds them. Marketing consent is recorded only if the buyer ticked it at checkout. */
    public Map<String, Object> toCrm(OpsContext.Ctx c, String orderId) {
        c.requireManager(); Document o = store.get(c, ShopService.ORDERS, orderId, "order");
        if (o.getString("crmContactId") != null) return Map.of("contactId", o.getString("crmContactId"), "created", false);
        Document cust = o.get("customer", Document.class); String email = cust.getString("email");
        CrmContext.Ctx cc; try { cc = crmCtx.of(c.email()); } catch (RuntimeException e) { throw OpsException.conflict("NO_CRM_ACCESS", "You don't have access to the CRM."); }
        try {
            List<CrmContact> found = parties.similarContacts(cc, List.of(email), List.of(), null);
            String id; boolean created = false;
            if (!found.isEmpty()) id = found.get(0).getId();
            else {
                String name = str(cust.getString("name")); int sp = name.lastIndexOf(' ');
                Map<String, Object> body = new LinkedHashMap<>(); body.put("firstName", sp > 0 ? name.substring(0, sp) : name); body.put("lastName", sp > 0 ? name.substring(sp + 1) : ""); body.put("emails", List.of(email));
                if (!str(cust.getString("phone")).isEmpty()) body.put("phones", List.of(cust.getString("phone")));
                if (Boolean.TRUE.equals(o.getBoolean("marketingConsent"))) { body.put("marketingConsent", true); body.put("consentSource", "Shop checkout " + o.getString("number")); }
                id = parties.createContact(cc, body, true).getId(); created = true;
            }
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(orderId).and("crmContactId").is(null)), new Update().set("crmContactId", id), ShopService.ORDERS);
            store.audit(c, "commerce", "order", orderId, "LINKED_TO_CRM", id);
            return Map.of("contactId", id, "created", created);
        } catch (CrmException e) { throw OpsException.conflict("CRM_REFUSED", e.getMessage()); }
    }
}
