package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Lets a customer accept or decline a sent quote from a link, without an account. This is an in-app acceptance: it records the typed name,
 * time, network address and a fingerprint of the quote as shown. It is NOT a certified or qualified electronic signature and has no identity
 * check beyond possession of the link; contracts that need one still need a provider such as DocuSign (not connected).
 * The link token is 256 random bits, only its hash is stored, it expires, works once, and stops working if the quote changes.
 */
@Service
public class CrmSignatures {
    private final CrmStore store;
    private final CrmAudit audit;
    private final CrmCommercial commercial;
    private final CrmFeature feature;

    public CrmSignatures(CrmStore store, CrmAudit audit, CrmCommercial commercial, CrmFeature feature) { this.store = store; this.audit = audit; this.commercial = commercial; this.feature = feature; }

    static String fingerprint(CrmQuote q) {
        StringBuilder b = new StringBuilder().append(q.getNumber()).append('|').append(q.getCurrency()).append('|').append(q.getTotal()).append('|').append(q.getValidUntil()).append('|').append(q.getTerms());
        for (CrmQuote.Line l : q.getLines()) b.append('|').append(l.getDescription()).append(':').append(l.getQuantity()).append(':').append(l.getUnitPrice()).append(':').append(l.getDiscountPct()).append(':').append(l.getTaxPct());
        return SignatureRules.sha256(b.toString());
    }

    // ── inside the CRM ───────────────────────────────────────────────────────
    /** Creates a link for a sent quote and cancels any earlier open one. The token is returned only here. */
    public Map<String, Object> request(CrmContext.Ctx ctx, String quoteId, Integer days) {
        ctx.require(CrmObject.QUOTE, CrmAction.UPDATE);
        CrmQuote q = store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.UPDATE, quoteId, "quote");
        if (!"SENT".equals(q.getStatus())) throw CrmException.conflict("NOT_SENT", "Send the quote first. A customer can accept a quote only after it is marked as sent.");
        if (q.getValidUntil() != null && q.getValidUntil().isBefore(LocalDate.now())) throw CrmException.conflict("EXPIRED", "The valid-until date has passed. Change it before asking for acceptance.");
        int d = days == null ? SignatureRules.DEFAULT_DAYS : days;
        if (d < 1 || d > SignatureRules.MAX_DAYS) throw CrmException.invalid("The link can last 1 to " + SignatureRules.MAX_DAYS + " days.");
        store.mongo().updateMulti(Query.query(Criteria.where("organizationId").is(ctx.org()).and("quoteId").is(quoteId).and("status").is("PENDING")), new Update().set("status", "CANCELLED"), CrmSignatureRequest.class);
        String token = SignatureRules.newToken();
        CrmSignatureRequest r = new CrmSignatureRequest();
        r.setOrganizationId(ctx.org()); r.setQuoteId(quoteId); r.setQuoteNumber(q.getNumber()); r.setTokenHash(SignatureRules.sha256(token));
        r.setExpiresAt(Instant.now().plus(Duration.ofDays(d))); r.setRequestedBy(ctx.email()); r.setCreatedAt(Instant.now()); r.setDocumentHash(fingerprint(q));
        if (q.getContactId() != null && !q.getContactId().isBlank() && ctx.can(CrmObject.CONTACT, CrmAction.READ)) {
            CrmContact c = store.mongo().findOne(Query.query(Criteria.where("_id").is(q.getContactId()).and("organizationId").is(ctx.org())), CrmContact.class);
            if (c != null && c.getEmails() != null && !c.getEmails().isEmpty()) r.setSignerEmail(c.getEmails().get(0));
        }
        store.mongo().insert(r);
        audit.record(ctx, "REQUEST_ACCEPTANCE", "QUOTE", quoteId, Map.of("expiresAt", Arrays.asList(null, r.getExpiresAt().toString())), null);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("token", token); out.put("path", "/sign/" + token); out.put("expiresAt", r.getExpiresAt()); out.put("note", "Copy the link now. It won't be shown again. Anyone with it can accept or decline this quote.");
        return out;
    }

    public List<Map<String, Object>> forQuote(CrmContext.Ctx ctx, String quoteId) {
        store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.READ, quoteId, "quote");
        List<Map<String, Object>> out = new ArrayList<>();
        for (CrmSignatureRequest r : store.mongo().find(new Query(Criteria.where("organizationId").is(ctx.org()).and("quoteId").is(quoteId)).with(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt")).limit(20), CrmSignatureRequest.class)) {
            Map<String, Object> m = new LinkedHashMap<>();
            String status = r.getStatus().equals("PENDING") && SignatureRules.expired(r.getExpiresAt(), Instant.now()) ? "EXPIRED" : r.getStatus();
            m.put("id", r.getId()); m.put("status", status); m.put("createdAt", r.getCreatedAt()); m.put("expiresAt", r.getExpiresAt()); m.put("requestedBy", r.getRequestedBy());
            m.put("signerName", r.getSignerName()); m.put("decidedAt", r.getDecidedAt()); m.put("declineReason", r.getDeclineReason());
            out.add(m);
        }
        return out;
    }

    public void cancel(CrmContext.Ctx ctx, String quoteId, String requestId) {
        store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.UPDATE, quoteId, "quote");
        long n = store.mongo().updateFirst(Query.query(Criteria.where("_id").is(requestId).and("organizationId").is(ctx.org()).and("quoteId").is(quoteId).and("status").is("PENDING")), new Update().set("status", "CANCELLED"), CrmSignatureRequest.class).getModifiedCount();
        if (n == 0) throw CrmException.notFound("open link");
        audit.record(ctx, "CANCEL_ACCEPTANCE", "QUOTE", quoteId, Map.of(), null);
    }

    // ── public side (no sign-in) ─────────────────────────────────────────────
    private CrmSignatureRequest open(String token) {
        if (!SignatureRules.looksLikeToken(token)) throw new CrmException(HttpStatus.NOT_FOUND, "LINK_INVALID", "This link isn't valid.");
        CrmSignatureRequest r = store.mongo().findOne(Query.query(Criteria.where("tokenHash").is(SignatureRules.sha256(token))), CrmSignatureRequest.class);
        if (r == null) throw new CrmException(HttpStatus.NOT_FOUND, "LINK_INVALID", "This link isn't valid.");
        feature.require(r.getOrganizationId());
        if ("SIGNED".equals(r.getStatus()) || "DECLINED".equals(r.getStatus())) throw new CrmException(HttpStatus.GONE, "ALREADY_DECIDED", "This quote has already been " + ("SIGNED".equals(r.getStatus()) ? "accepted" : "declined") + ". Thank you.");
        if ("CANCELLED".equals(r.getStatus())) throw new CrmException(HttpStatus.GONE, "LINK_CANCELLED", "This link was replaced or withdrawn. Ask the sender for a new one.");
        if (SignatureRules.expired(r.getExpiresAt(), Instant.now())) throw new CrmException(HttpStatus.GONE, "LINK_EXPIRED", "This link has expired. Ask the sender for a new one.");
        return r;
    }

    private CrmQuote quoteFor(CrmSignatureRequest r) {
        CrmQuote q = store.mongo().findOne(Query.query(Criteria.where("_id").is(r.getQuoteId()).and("organizationId").is(r.getOrganizationId())), CrmQuote.class);
        if (q == null || !"SENT".equals(q.getStatus()) || (q.getValidUntil() != null && q.getValidUntil().isBefore(LocalDate.now())) || !fingerprint(q).equals(r.getDocumentHash()))
            throw new CrmException(HttpStatus.GONE, "QUOTE_CHANGED", "This quote has changed or is no longer open. Ask the sender for a new link.");
        return q;
    }

    /** What the customer sees: only what is needed to decide. No ids, owners, internal notes, discounts' approval trail or other customers' data. */
    public Map<String, Object> view(String token) {
        CrmSignatureRequest r = open(token);
        CrmQuote q = quoteFor(r);
        CrmCompany c = q.getCompanyId() == null ? null : store.mongo().findOne(Query.query(Criteria.where("_id").is(q.getCompanyId()).and("organizationId").is(r.getOrganizationId())), CrmCompany.class);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("number", q.getNumber()); out.put("title", q.getTitle()); out.put("company", c == null ? null : c.getName()); out.put("currency", q.getCurrency());
        out.put("lines", q.getLines().stream().map(l -> {
            Map<String, Object> m = new LinkedHashMap<>(); m.put("description", l.getDescription()); m.put("quantity", l.getQuantity()); m.put("unitPrice", l.getUnitPrice()); m.put("discountPct", l.getDiscountPct()); m.put("taxPct", l.getTaxPct()); m.put("amount", l.getNetAmount()); return m; }).toList());
        out.put("subtotal", q.getSubtotal()); out.put("tax", q.getTaxTotal()); out.put("total", q.getTotal()); out.put("validUntil", q.getValidUntil()); out.put("terms", q.getTerms()); out.put("expiresAt", r.getExpiresAt());
        return out;
    }

    private CrmContext.Ctx actor(CrmSignatureRequest r, String name) { return new CrmContext.Ctx(r.getOrganizationId(), "customer-link:" + (r.getSignerEmail() != null ? r.getSignerEmail() : SignatureRules.tidy(name, 60)), CrmRole.CRM_ADMIN); }

    private boolean claim(CrmSignatureRequest r, String to) {
        return store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("status").is("PENDING")), new Update().set("status", to), CrmSignatureRequest.class).getModifiedCount() == 1;
    }

    public Map<String, Object> accept(String token, String name, boolean agree, String ip, String userAgent) {
        CrmSignatureRequest r = open(token);
        if (!SignatureRules.validName(name)) throw CrmException.invalid("Type your full name to accept.");
        if (!agree) throw CrmException.invalid("Tick the box to confirm you accept this quote.");
        CrmQuote q = quoteFor(r);
        if (!claim(r, "SIGNED")) throw new CrmException(HttpStatus.GONE, "ALREADY_DECIDED", "This quote has already been accepted or declined.");
        try {
            commercial.decide(actor(r, name), q.getId(), true, null);
        } catch (RuntimeException e) {
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("status", "PENDING"), CrmSignatureRequest.class);   // nothing was recorded; the link works again
            throw e;
        }
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("signerName", name.trim()).set("decidedAt", Instant.now()).set("decidedFromIp", SignatureRules.tidy(ip, 64)).set("decidedUserAgent", SignatureRules.tidy(userAgent, 200)), CrmSignatureRequest.class);
        audit.record(actor(r, name), "ACCEPT_BY_LINK", "QUOTE", q.getId(), Map.of("signer", Arrays.asList(null, name.trim())), null);
        return Map.of("accepted", true, "number", q.getNumber());
    }

    public Map<String, Object> decline(String token, String name, String reason, String ip, String userAgent) {
        CrmSignatureRequest r = open(token);
        if (reason == null || reason.isBlank()) throw CrmException.invalid("Tell us why you're declining.");
        CrmQuote q = quoteFor(r);
        if (!claim(r, "DECLINED")) throw new CrmException(HttpStatus.GONE, "ALREADY_DECIDED", "This quote has already been accepted or declined.");
        try {
            commercial.decide(actor(r, name), q.getId(), false, SignatureRules.tidy(reason, 500));
        } catch (RuntimeException e) {
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("status", "PENDING"), CrmSignatureRequest.class);
            throw e;
        }
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("signerName", SignatureRules.tidy(name, 120)).set("declineReason", SignatureRules.tidy(reason, 500)).set("decidedAt", Instant.now()).set("decidedFromIp", SignatureRules.tidy(ip, 64)).set("decidedUserAgent", SignatureRules.tidy(userAgent, 200)), CrmSignatureRequest.class);
        audit.record(actor(r, name), "DECLINE_BY_LINK", "QUOTE", q.getId(), Map.of(), reason);
        return Map.of("declined", true, "number", q.getNumber());
    }
}
