package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.http.HttpStatus;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** Products, quotes (priced on the server, with discount approval) and contracts created from accepted quotes. */
@Service
public class CrmCommercial {
    static final Set<String> PRODUCT_FIELDS = Set.of("sku", "name", "description", "category", "unit", "unitPrice", "currency", "taxPct", "active", "tags", "customFields");
    static final Set<String> QUOTE_FIELDS = Set.of("dealId", "companyId", "contactId", "title", "priceBookId", "currency", "lines", "validUntil", "terms", "notes", "tags", "customFields");
    static final Set<String> CONTRACT_FIELDS = Set.of("title", "noticeDays", "autoRenew", "notes", "tags", "customFields");

    private final CrmStore store;
    private final CrmAudit audit;
    private final CrmDeals deals;
    private final CrmPipelines pipelines;

    public CrmCommercial(CrmStore store, CrmAudit audit, CrmDeals deals, CrmPipelines pipelines) { this.store = store; this.audit = audit; this.deals = deals; this.pipelines = pipelines; }

    // ── products ─────────────────────────────────────────────────────────────
    public CrmStore.Page<CrmProduct> products(CrmContext.Ctx ctx, String q, boolean activeOnly, int page, int size) {
        Criteria extra = activeOnly ? Criteria.where("active").is(true) : null;
        return store.page(CrmProduct.class, ctx, CrmObject.PRODUCT, extra, q, List.of("name", "sku", "category"), false, "name", false, page, size);
    }

    public CrmProduct createProduct(CrmContext.Ctx ctx, Map<String, Object> body) {
        ctx.require(CrmObject.PRODUCT, CrmAction.CREATE);
        CrmProduct p = store.create(CrmProduct.class, body, PRODUCT_FIELDS);
        checkProduct(ctx, p, null);
        CrmProduct saved = store.insert(p, ctx, CrmObject.PRODUCT);
        audit.record(ctx, "CREATE", "PRODUCT", saved.getId(), Map.of("name", Arrays.asList(null, saved.getName())), null);
        return saved;
    }

    public CrmProduct updateProduct(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmProduct p = store.load(CrmProduct.class, ctx, CrmObject.PRODUCT, CrmAction.UPDATE, id, "product");
        Map<String, Object> changes = store.patch(p, body, PRODUCT_FIELDS);
        checkProduct(ctx, p, id);
        CrmProduct saved = store.save(p, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "PRODUCT", id, changes, null);
        return saved;
    }

    private void checkProduct(CrmContext.Ctx ctx, CrmProduct p, String selfId) {
        if (p.getName() == null || p.getName().isBlank()) throw CrmException.invalid("A product needs a name.");
        if (p.getUnitPrice() == null || p.getUnitPrice().signum() < 0) throw CrmException.invalid("Give the product a price of zero or more.");
        if (!CrmMoney.validCurrency(p.getCurrency())) throw CrmException.invalid("\"" + p.getCurrency() + "\" isn't a currency code.");
        if (p.getTaxPct() == null || p.getTaxPct().signum() < 0 || p.getTaxPct().compareTo(BigDecimal.valueOf(100)) > 0) throw CrmException.invalid("Tax is 0 to 100 percent.");
        p.setName(p.getName().trim()); p.setCurrency(p.getCurrency().toUpperCase(Locale.ROOT));
        p.setUnitPrice(CrmMoney.round(p.getUnitPrice(), p.getCurrency()));
        if (p.getSku() != null && !p.getSku().isBlank()) {
            p.setSku(p.getSku().trim());
            Criteria c = Criteria.where("organizationId").is(ctx.org()).and("sku").is(p.getSku());
            if (selfId != null) c = c.and("_id").ne(selfId);
            if (store.mongo().exists(org.springframework.data.mongodb.core.query.Query.query(c), CrmProduct.class)) throw CrmException.conflict("DUPLICATE_SKU", "Another product already uses the code \"" + p.getSku() + "\".");
        } else p.setSku(null);
    }

    // ── quotes ───────────────────────────────────────────────────────────────
    public CrmStore.Page<CrmQuote> quotes(CrmContext.Ctx ctx, String dealId, String status, int page, int size) {
        List<Criteria> parts = new ArrayList<>();
        if (dealId != null && !dealId.isBlank()) parts.add(Criteria.where("dealId").is(dealId));
        if (status != null && !status.isBlank()) parts.add(Criteria.where("status").is(status));
        CrmStore.Page<CrmQuote> pg = store.page(CrmQuote.class, ctx, CrmObject.QUOTE, CrmStore.and(parts.toArray(Criteria[]::new)), null, List.of(), false, "createdAt", true, page, size);
        pg.items().forEach(this::expireIfDue);
        return pg;
    }

    public CrmQuote quote(CrmContext.Ctx ctx, String id) {
        CrmQuote q = store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.READ, id, "quote");
        expireIfDue(q);
        return q;
    }

    /** A sent quote past its valid-until date reads as expired (it is saved as expired the next time anyone acts on it). */
    private void expireIfDue(CrmQuote q) { if ("SENT".equals(q.getStatus()) && q.getValidUntil() != null && q.getValidUntil().isBefore(LocalDate.now())) q.setStatus("EXPIRED"); }

    public CrmQuote createQuote(CrmContext.Ctx ctx, Map<String, Object> body) {
        ctx.require(CrmObject.QUOTE, CrmAction.CREATE);
        CrmQuote q = store.create(CrmQuote.class, body, QUOTE_FIELDS);
        link(ctx, q);
        if (q.getCurrency() == null || q.getCurrency().isBlank()) q.setCurrency("INR");
        q.setCurrency(q.getCurrency().toUpperCase(Locale.ROOT));
        price(ctx, q);
        q.setNumber(String.format("Q-%d-%04d", LocalDate.now().getYear(), store.nextNumber(ctx.org(), "quote")));
        q.setStatus("DRAFT");
        CrmQuote saved = store.insert(q, ctx, CrmObject.QUOTE);
        audit.record(ctx, "CREATE", "QUOTE", saved.getId(), Map.of("number", Arrays.asList(null, saved.getNumber()), "total", Arrays.asList(null, saved.getTotal())), null);
        return saved;
    }

    public CrmQuote updateQuote(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmQuote q = store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.UPDATE, id, "quote");
        if (!"DRAFT".equals(q.getStatus())) throw CrmException.conflict("QUOTE_LOCKED", "Only a draft quote can be edited. Reopen it first; that cancels any approval it had.");
        Map<String, Object> changes = store.patch(q, body, QUOTE_FIELDS);
        link(ctx, q);
        q.setCurrency(q.getCurrency() == null ? "INR" : q.getCurrency().toUpperCase(Locale.ROOT));
        price(ctx, q);
        CrmQuote saved = store.save(q, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "QUOTE", id, changes, null);
        return saved;
    }

    private void link(CrmContext.Ctx ctx, CrmQuote q) {
        if (q.getDealId() == null || q.getDealId().isBlank()) throw CrmException.invalid("A quote belongs to a deal. Pick the deal first.");
        CrmDeal d = deals.get(ctx, q.getDealId());
        if (q.getCompanyId() == null || q.getCompanyId().isBlank()) q.setCompanyId(d.getCompanyId());
        if (q.getCompanyId() != null) store.loadForLink(CrmCompany.class, ctx, CrmObject.COMPANY, q.getCompanyId(), "company");
        if (q.getContactId() != null && !q.getContactId().isBlank()) store.loadForLink(CrmContact.class, ctx, CrmObject.CONTACT, q.getContactId(), "contact"); else q.setContactId(null);
    }

    /** Fills in product prices where a line names a product and has no price, then prices the whole quote. Totals are never taken from the request. */
    private void price(CrmContext.Ctx ctx, CrmQuote q) {
        List<QuoteMath.Line> lines = new ArrayList<>();
        CrmPriceBook book = null;
        if (q.getPriceBookId() != null && !q.getPriceBookId().isBlank()) {
            book = store.loadForLink(CrmPriceBook.class, ctx, CrmObject.PRODUCT, q.getPriceBookId(), "price book");
            if (!book.isActive()) throw CrmException.invalid("The price book \"" + book.getName() + "\" is switched off. Pick another or none.");
            if (!book.getCurrency().equalsIgnoreCase(q.getCurrency())) throw CrmException.invalid("The price book \"" + book.getName() + "\" is in " + book.getCurrency() + ", but this quote is in " + q.getCurrency() + ".");
        } else q.setPriceBookId(null);
        for (CrmQuote.Line l : q.getLines()) {
            if (l.getProductId() != null && !l.getProductId().isBlank()) {
                CrmProduct p = store.loadForLink(CrmProduct.class, ctx, CrmObject.PRODUCT, l.getProductId(), "product");
                if (!p.isActive()) throw CrmException.invalid("\"" + p.getName() + "\" is no longer sold. Pick another product.");
                if (!p.getCurrency().equalsIgnoreCase(q.getCurrency())) throw CrmException.invalid("\"" + p.getName() + "\" is priced in " + p.getCurrency() + ", but this quote is in " + q.getCurrency() + ".");
                if (l.getDescription() == null || l.getDescription().isBlank()) l.setDescription(p.getName());
                if (l.getUnitPrice() == null) l.setUnitPrice(CrmPriceBooks.priceFor(book, p));
                if (l.getTaxPct() == null || l.getTaxPct().signum() == 0) l.setTaxPct(p.getTaxPct());
            }
            lines.add(new QuoteMath.Line(l.getDescription(), l.getQuantity(), l.getUnitPrice(), l.getDiscountPct(), l.getTaxPct()));
        }
        List<String> problems = QuoteMath.validate(lines, q.getCurrency());
        if (!problems.isEmpty()) throw CrmException.invalid(String.join(" ", problems));
        QuoteMath.Totals t = QuoteMath.price(lines, q.getCurrency());
        for (int i = 0; i < q.getLines().size(); i++) { q.getLines().get(i).setNetAmount(t.lines().get(i).net()); q.getLines().get(i).setTaxAmount(t.lines().get(i).tax()); }
        q.setListTotal(t.list()); q.setDiscountTotal(t.discount()); q.setSubtotal(t.subtotal()); q.setTaxTotal(t.tax()); q.setTotal(t.total());
        q.setMaxDiscountPct(t.maxDiscountPct()); q.setNeedsApproval(t.needsApproval());
    }

    /** Unset by default: a second approver is required only when a workspace owner configures a threshold, so no quote becomes unsendable by surprise. */
    private String secondApprovalDiscountPct;
    @org.springframework.beans.factory.annotation.Value("${app.crm.quote.second-approval-discount-pct:}")
    public void setSecondApprovalDiscountPct(String v) { this.secondApprovalDiscountPct = v; }
    /** The workspace's own setting wins; the server property is only the fallback for workspaces that have not set one. */
    private BigDecimal secondApprovalPct(String orgId) {
        try {
            CrmSettings st = store.mongo() == null ? null : store.mongo().findOne(org.springframework.data.mongodb.core.query.Query.query(org.springframework.data.mongodb.core.query.Criteria.where("organizationId").is(orgId)), CrmSettings.class);
            if (st != null && st.getSecondApprovalDiscountPct() != null) return st.getSecondApprovalDiscountPct();
        } catch (RuntimeException ignored) { /* fall back to the server property */ }
        if (secondApprovalDiscountPct == null || secondApprovalDiscountPct.isBlank()) return null;
        try { BigDecimal v = new BigDecimal(secondApprovalDiscountPct.trim()); return v.signum() > 0 && v.compareTo(new BigDecimal("100")) <= 0 ? v : null; } catch (NumberFormatException e) { return null; }
    }

    public Map<String, Object> quoteSettings(CrmContext.Ctx ctx) {
        BigDecimal v = secondApprovalPct(ctx.org());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("firstApprovalDiscountPct", QuoteMath.APPROVAL_DISCOUNT_PCT);
        m.put("secondApprovalDiscountPct", v);
        CrmSettings st = settings(ctx.org());
        m.put("firstApprovers", st == null ? List.of() : st.getQuoteFirstApprovers());
        m.put("levels", st == null ? List.of() : st.getQuoteLevels());
        return m;
    }

    private CrmSettings settings(String orgId) {
        return store.mongo().findOne(org.springframework.data.mongodb.core.query.Query.query(Criteria.where("organizationId").is(orgId)), CrmSettings.class);
    }

    private static final java.util.regex.Pattern MAIL = java.util.regex.Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static List<String> people(Object o, String what) {
        if (o == null) return new ArrayList<>();
        if (!(o instanceof List<?> l) || l.size() > 10) throw CrmException.invalid(what + ": give up to 10 e-mail addresses.");
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (Object x : l) { String e = String.valueOf(x).trim().toLowerCase(Locale.ROOT); if (!MAIL.matcher(e).matches()) throw CrmException.invalid(what + ": \"" + e + "\" isn't an e-mail address."); out.add(e); }
        return new ArrayList<>(out);
    }

    /**
     * Named approvers per step. Body: {"firstApprovers":[...], "levels":[{"name":"Sales director","fromDiscountPct":30,"approvers":[...]}, ...]}.
     * The first approval (discount above 15%) is given by the first approvers (or anyone with the approval right if none are named); every level a quote's discount is above adds one more step, in order, by a different person.
     * When levels exist they replace the single "second approver" threshold. Quotes already waiting keep the chain they were submitted with.
     */
    public Map<String, Object> setQuoteChain(CrmContext.Ctx ctx, Map<String, Object> b) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        List<CrmSettings.QuoteLevel> levels = new ArrayList<>(); BigDecimal prev = QuoteMath.APPROVAL_DISCOUNT_PCT;
        Object raw = b.get("levels");
        if (raw != null && (!(raw instanceof List<?> rl) || rl.size() > 5)) throw CrmException.invalid("Give at most 5 extra approval levels.");
        if (raw instanceof List<?> rl) for (Object o : rl) {
            if (!(o instanceof Map<?, ?> m)) throw CrmException.invalid("A level isn't valid.");
            CrmSettings.QuoteLevel lv = new CrmSettings.QuoteLevel(); lv.setName(String.valueOf(m.get("name") == null ? "" : m.get("name")).trim());
            if (lv.getName().isEmpty() || lv.getName().length() > 60) throw CrmException.invalid("Each level needs a name of up to 60 characters.");
            try { lv.setFromDiscountPct(new BigDecimal(String.valueOf(m.get("fromDiscountPct")).trim())); } catch (RuntimeException e) { throw CrmException.invalid("Enter each level's discount as a number."); }
            if (lv.getFromDiscountPct().compareTo(prev) <= 0 || lv.getFromDiscountPct().compareTo(new BigDecimal("100")) > 0) throw CrmException.invalid("Each level's discount must be above the one before (and the first above " + QuoteMath.APPROVAL_DISCOUNT_PCT.stripTrailingZeros().toPlainString() + "%), and at most 100%.");
            prev = lv.getFromDiscountPct(); lv.setApprovers(people(m.get("approvers"), lv.getName()));
            if (lv.getApprovers().isEmpty()) throw CrmException.invalid(lv.getName() + ": name at least one approver.");
            levels.add(lv);
        }
        List<String> first = people(b.get("firstApprovers"), "First approvers");
        CrmSettings st = settings(ctx.org());
        if (st == null) { st = new CrmSettings(); st.setId(java.util.UUID.randomUUID().toString()); st.setOrganizationId(ctx.org()); }
        st.setQuoteFirstApprovers(first); st.setQuoteLevels(levels); st.setUpdatedAt(Instant.now()); st.setUpdatedBy(ctx.email());
        store.mongo().save(st);
        audit.record(ctx, "CONFIGURE", "SETTINGS", st.getId(), Map.of("quoteChain", Arrays.asList(null, levels.size() + " level(s)")), null);
        return quoteSettings(ctx);
    }

    /** The steps a quote with this biggest discount must pass. Empty when no approval is needed. */
    private List<CrmQuote.Stage> stagesFor(String org, BigDecimal maxDiscountPct) {
        List<CrmQuote.Stage> out = new ArrayList<>();
        if (maxDiscountPct == null || maxDiscountPct.compareTo(QuoteMath.APPROVAL_DISCOUNT_PCT) <= 0) return out;
        CrmSettings st = settings(org);
        CrmQuote.Stage f = new CrmQuote.Stage(); f.setName("Approval"); f.setApprovers(st == null ? new ArrayList<>() : new ArrayList<>(st.getQuoteFirstApprovers())); out.add(f);
        if (st != null) for (CrmSettings.QuoteLevel lv : st.getQuoteLevels()) if (maxDiscountPct.compareTo(lv.getFromDiscountPct()) > 0) { CrmQuote.Stage s = new CrmQuote.Stage(); s.setName(lv.getName()); s.setApprovers(new ArrayList<>(lv.getApprovers())); out.add(s); }
        return out;
    }

    /** Sets or, with null, clears the workspace's second-approver threshold. Quotes already waiting keep the number of approvals they were submitted with. */
    public Map<String, Object> setSecondApproval(CrmContext.Ctx ctx, BigDecimal pct) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        if (pct != null && (pct.compareTo(QuoteMath.APPROVAL_DISCOUNT_PCT) <= 0 || pct.compareTo(new BigDecimal("100")) > 0))
            throw CrmException.invalid("The second approver threshold must be above " + QuoteMath.APPROVAL_DISCOUNT_PCT.stripTrailingZeros().toPlainString() + "% (where the first approval starts) and at most 100%.");
        var mongo = store.mongo();
        CrmSettings st = mongo.findOne(org.springframework.data.mongodb.core.query.Query.query(org.springframework.data.mongodb.core.query.Criteria.where("organizationId").is(ctx.org())), CrmSettings.class);
        if (st == null) { st = new CrmSettings(); st.setId(java.util.UUID.randomUUID().toString()); st.setOrganizationId(ctx.org()); }
        BigDecimal before = st.getSecondApprovalDiscountPct();
        st.setSecondApprovalDiscountPct(pct); st.setUpdatedAt(Instant.now()); st.setUpdatedBy(ctx.email());
        mongo.save(st);
        audit.record(ctx, "CONFIGURE", "SETTINGS", st.getId(), Map.of("secondApprovalDiscountPct", Arrays.asList(before, pct)), null);
        return quoteSettings(ctx);
    }

    /** Draft → ready. A quote with a big discount waits for approval; any other goes straight to approved (ready to send). */
    public CrmQuote submit(CrmContext.Ctx ctx, String id) {
        CrmQuote q = store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.UPDATE, id, "quote");
        if (!"DRAFT".equals(q.getStatus())) throw CrmException.conflict("BAD_STATE", "Only a draft quote can be submitted.");
        price(ctx, q);
        CrmSettings cs = settings(ctx.org());
        boolean chain = cs != null && (!cs.getQuoteLevels().isEmpty() || !cs.getQuoteFirstApprovers().isEmpty());
        q.setApprovalStages(chain ? stagesFor(ctx.org(), q.getMaxDiscountPct()) : new ArrayList<>());
        q.setApprovalsRequired(chain ? q.getApprovalStages().size() : QuoteMath.approvalsRequired(q.getMaxDiscountPct(), secondApprovalPct(ctx.org()))); q.setApprovals(new ArrayList<>());
        q.setStatus(q.isNeedsApproval() ? "PENDING_APPROVAL" : "APPROVED");
        q.setApprovalRequestedBy(ctx.email()); q.setApprovalRequestedAt(Instant.now());
        CrmQuote saved = store.save(q, ctx, null);
        audit.record(ctx, "SUBMIT", "QUOTE", id, Map.of("status", Arrays.asList("DRAFT", saved.getStatus()), "maxDiscountPct", Arrays.asList(null, saved.getMaxDiscountPct())), null);
        return saved;
    }

    /** A different person approves. Nobody approves their own quote. */
    public CrmQuote approve(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.QUOTE, CrmAction.APPROVE);
        CrmQuote q = store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.READ, id, "quote");
        if (!"PENDING_APPROVAL".equals(q.getStatus())) throw CrmException.conflict("BAD_STATE", "This quote isn't waiting for approval.");
        if (ctx.email().equalsIgnoreCase(q.getApprovalRequestedBy())) throw CrmException.forbidden("You can't approve a quote you submitted. Ask another approver.");
        if (q.getApprovals() != null && q.getApprovals().stream().anyMatch(a -> ctx.email().equalsIgnoreCase(a.getBy()))) throw CrmException.forbidden("You have already approved this quote. A different approver has to give the next approval.");
        int stage = q.getApprovals() == null ? 0 : q.getApprovals().size();
        if (q.getApprovalStages() != null && stage < q.getApprovalStages().size()) {
            CrmQuote.Stage sg = q.getApprovalStages().get(stage);
            if (!sg.getApprovers().isEmpty() && sg.getApprovers().stream().noneMatch(x -> x.equalsIgnoreCase(ctx.email()))) throw CrmException.forbidden("This step (" + sg.getName() + ") is for: " + String.join(", ", sg.getApprovers()) + ".");
        }
        CrmQuote.Approval a = new CrmQuote.Approval(); a.setBy(ctx.email()); a.setAt(Instant.now()); a.setStage(stage);
        if (q.getApprovals() == null) q.setApprovals(new ArrayList<>());
        q.getApprovals().add(a);
        q.setRejectionReason(null);
        boolean done = q.getApprovals().size() >= Math.max(1, q.getApprovalsRequired());
        if (done) { q.setStatus("APPROVED"); q.setApprovedBy(ctx.email()); q.setApprovedAt(a.getAt()); }
        CrmQuote saved = store.save(q, ctx, null);
        audit.record(ctx, "APPROVE", "QUOTE", id, Map.of("status", Arrays.asList("PENDING_APPROVAL", saved.getStatus()), "approvals", Arrays.asList(q.getApprovals().size() - 1, q.getApprovals().size())), null);
        return saved;
    }

    public CrmQuote reject(CrmContext.Ctx ctx, String id, String reason) {
        ctx.require(CrmObject.QUOTE, CrmAction.APPROVE);
        CrmQuote q = store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.READ, id, "quote");
        if (!"PENDING_APPROVAL".equals(q.getStatus())) throw CrmException.conflict("BAD_STATE", "This quote isn't waiting for approval.");
        if (reason == null || reason.isBlank()) throw CrmException.invalid("Say what needs to change.");
        q.setStatus("REJECTED"); q.setRejectionReason(reason.trim());
        CrmQuote saved = store.save(q, ctx, null);
        audit.record(ctx, "REJECT", "QUOTE", id, Map.of("status", Arrays.asList("PENDING_APPROVAL", "REJECTED")), reason);
        return saved;
    }

    /** Back to draft so it can be edited; any approval is cleared. */
    public CrmQuote reopen(CrmContext.Ctx ctx, String id) {
        CrmQuote q = store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.UPDATE, id, "quote");
        expireIfDue(q);
        if (!Set.of("REJECTED", "APPROVED", "PENDING_APPROVAL", "SENT", "EXPIRED", "DECLINED").contains(q.getStatus())) throw CrmException.conflict("BAD_STATE", "This quote can't be reopened.");
        String before = q.getStatus();
        q.setApprovalStages(new ArrayList<>()); q.setStatus("DRAFT"); q.setApprovedBy(null); q.setApprovedAt(null); q.setApprovals(new ArrayList<>()); q.setApprovalRequestedBy(null); q.setApprovalRequestedAt(null); q.setSentAt(null);
        CrmQuote saved = store.save(q, ctx, null);
        audit.record(ctx, "REOPEN", "QUOTE", id, Map.of("status", Arrays.asList(before, "DRAFT")), null);
        return saved;
    }

    /** Marks an approved quote as sent. Nothing is e-mailed from here: no mail provider is connected, so the person sends the quote themselves. */
    public CrmQuote markSent(CrmContext.Ctx ctx, String id) {
        CrmQuote q = store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.UPDATE, id, "quote");
        if (!"APPROVED".equals(q.getStatus())) throw CrmException.conflict("NOT_APPROVED", q.isNeedsApproval() ? "This quote has a discount above " + QuoteMath.APPROVAL_DISCOUNT_PCT + "% and needs approval before it is sent." : "Submit the quote first.");
        if (q.getValidUntil() != null && q.getValidUntil().isBefore(LocalDate.now())) throw CrmException.conflict("EXPIRED", "The valid-until date has passed. Change it before sending.");
        q.setStatus("SENT"); q.setSentAt(Instant.now());
        CrmQuote saved = store.save(q, ctx, null);
        audit.record(ctx, "SEND", "QUOTE", id, Map.of("status", Arrays.asList("APPROVED", "SENT")), null);
        return saved;
    }

    /** Records the customer's answer. Accepting also moves the deal's amount to the quote total so the pipeline matches what was agreed. */
    public CrmQuote decide(CrmContext.Ctx ctx, String id, boolean accepted, String reason) {
        CrmQuote q = store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.UPDATE, id, "quote");
        expireIfDue(q);
        if (!"SENT".equals(q.getStatus())) throw CrmException.conflict("BAD_STATE", "Only a sent quote can be accepted or declined" + ("EXPIRED".equals(q.getStatus()) ? " (this one has expired)." : "."));
        if (!accepted && (reason == null || reason.isBlank())) throw CrmException.invalid("Say why the customer declined.");
        q.setStatus(accepted ? "ACCEPTED" : "DECLINED"); q.setDecidedAt(Instant.now()); if (!accepted) q.setDeclineReason(reason.trim());
        CrmQuote saved = store.save(q, ctx, null);
        if (accepted) {
            CrmDeal d = deals.get(ctx, q.getDealId());
            if ("OPEN".equals(d.getStatus()) && d.getCurrency().equalsIgnoreCase(q.getCurrency())) deals.update(ctx, d.getId(), Map.of("amount", q.getTotal()));
        }
        audit.record(ctx, accepted ? "ACCEPT" : "DECLINE", "QUOTE", id, Map.of("status", Arrays.asList("SENT", saved.getStatus())), reason);
        return saved;
    }

    // ── contracts ────────────────────────────────────────────────────────────
    public CrmStore.Page<CrmContract> contracts(CrmContext.Ctx ctx, String companyId, String state, int page, int size) {
        Criteria extra = companyId == null || companyId.isBlank() ? null : Criteria.where("companyId").is(companyId);
        CrmStore.Page<CrmContract> pg = store.page(CrmContract.class, ctx, CrmObject.CONTRACT, extra, null, List.of(), false, "endDate", false, page, size);
        pg.items().forEach(this::decorate);
        if (state == null || state.isBlank()) return pg;
        List<CrmContract> filtered = pg.items().stream().filter(c -> state.equals(c.getState())).toList();
        return new CrmStore.Page<>(filtered, filtered.size(), pg.page(), pg.size());
    }

    public CrmContract contract(CrmContext.Ctx ctx, String id) { CrmContract c = store.load(CrmContract.class, ctx, CrmObject.CONTRACT, CrmAction.READ, id, "contract"); decorate(c); return c; }

    private void decorate(CrmContract c) {
        if ("TERMINATED".equals(c.getStatus())) { c.setState("TERMINATED"); return; }
        c.setState(ContractDates.state(c.getStartDate(), c.getEndDate(), c.getNoticeDays(), LocalDate.now()).name());
        if (c.getEndDate() != null) c.setDaysLeft(ContractDates.daysLeft(c.getEndDate(), LocalDate.now()));
    }

    /** A contract can only come from an accepted quote, once. Its value, currency and company come from the quote, not the request. */
    public CrmContract createFromQuote(CrmContext.Ctx ctx, String quoteId, Map<String, Object> body) {
        ctx.require(CrmObject.CONTRACT, CrmAction.CREATE);
        CrmQuote q = store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.READ, quoteId, "quote");
        if (!"ACCEPTED".equals(q.getStatus())) throw CrmException.conflict("QUOTE_NOT_ACCEPTED", "A contract starts from an accepted quote.");
        if (q.getContractId() != null) throw CrmException.conflict("ALREADY_HAS_CONTRACT", "This quote already has a contract.");
        LocalDate start;
        try { start = LocalDate.parse(String.valueOf(body.get("startDate"))); } catch (Exception e) { throw CrmException.invalid("Give the contract a start date."); }
        int months = body.get("termMonths") instanceof Number n ? n.intValue() : 12;
        if (months < 1 || months > 120) throw CrmException.invalid("A term is 1 to 120 months.");
        CrmContract c = new CrmContract();
        c.setTitle(body.get("title") instanceof String s && !s.isBlank() ? s.trim() : (q.getTitle() != null ? q.getTitle() : "Contract for " + q.getNumber()));
        c.setCompanyId(q.getCompanyId()); c.setDealId(q.getDealId()); c.setQuoteId(q.getId());
        c.setValue(q.getTotal()); c.setCurrency(q.getCurrency());
        c.setStartDate(start); c.setTermMonths(months); c.setEndDate(ContractDates.endFromTerm(start, months));
        c.setNoticeDays(body.get("noticeDays") instanceof Number n && n.intValue() >= 0 ? n.intValue() : 60);
        c.setAutoRenew(Boolean.TRUE.equals(body.get("autoRenew")));
        c.setNumber(String.format("C-%d-%04d", LocalDate.now().getYear(), store.nextNumber(ctx.org(), "contract")));
        c.setOwnerEmail(q.getOwnerEmail());
        CrmContract saved = store.insert(c, ctx, CrmObject.CONTRACT);
        q.setContractId(saved.getId());
        store.save(q, ctx, null);
        audit.record(ctx, "CREATE", "CONTRACT", saved.getId(), Map.of("number", Arrays.asList(null, saved.getNumber()), "quote", Arrays.asList(null, q.getNumber())), null);
        decorate(saved);
        return saved;
    }

    public CrmContract updateContract(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmContract c = store.load(CrmContract.class, ctx, CrmObject.CONTRACT, CrmAction.UPDATE, id, "contract");
        if ("TERMINATED".equals(c.getStatus())) throw CrmException.conflict("TERMINATED", "A terminated contract can't be edited.");
        Map<String, Object> changes = store.patch(c, body, CONTRACT_FIELDS);
        if (c.getNoticeDays() < 0 || c.getNoticeDays() > 365) throw CrmException.invalid("Notice is 0 to 365 days.");
        CrmContract saved = store.save(c, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "CONTRACT", id, changes, null);
        decorate(saved);
        return saved;
    }

    public CrmContract terminate(CrmContext.Ctx ctx, String id, String reason) {
        CrmContract c = store.load(CrmContract.class, ctx, CrmObject.CONTRACT, CrmAction.UPDATE, id, "contract");
        if ("TERMINATED".equals(c.getStatus())) throw CrmException.conflict("TERMINATED", "This contract is already terminated.");
        if (reason == null || reason.isBlank()) throw CrmException.invalid("Say why the contract is being terminated.");
        c.setStatus("TERMINATED"); c.setTerminatedAt(Instant.now()); c.setTerminationReason(reason.trim());
        CrmContract saved = store.save(c, ctx, null);
        audit.record(ctx, "TERMINATE", "CONTRACT", id, Map.of("status", Arrays.asList("ACTIVE", "TERMINATED")), reason);
        decorate(saved);
        return saved;
    }

    /** Opens a renewal deal for a contract that is due for renewal (or expired), once. Its amount starts at the current contract value. */
    public CrmDeal startRenewal(CrmContext.Ctx ctx, String id) {
        CrmContract c = store.load(CrmContract.class, ctx, CrmObject.CONTRACT, CrmAction.UPDATE, id, "contract");
        decorate(c);
        if (c.getRenewalDealId() != null) throw CrmException.conflict("RENEWAL_EXISTS", "A renewal deal was already opened for this contract.");
        if ("TERMINATED".equals(c.getState())) throw CrmException.conflict("TERMINATED", "A terminated contract can't be renewed.");
        if (!Set.of("RENEWAL_DUE", "EXPIRED").contains(c.getState())) throw CrmException.conflict("TOO_EARLY", "This contract isn't due for renewal until " + ContractDates.renewalReminder(c.getEndDate(), c.getNoticeDays()) + ".");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Renewal: " + c.getTitle());
        body.put("companyId", c.getCompanyId()); body.put("amount", c.getValue()); body.put("currency", c.getCurrency());
        body.put("dealType", "RENEWAL"); body.put("expectedCloseDate", c.getEndDate().toString());
        CrmDeal d = deals.create(ctx, body);
        c.setRenewalDealId(d.getId());
        store.save(c, ctx, null);
        audit.record(ctx, "RENEWAL", "CONTRACT", id, Map.of("renewalDealId", Arrays.asList(null, d.getId())), null);
        return d;
    }
}
