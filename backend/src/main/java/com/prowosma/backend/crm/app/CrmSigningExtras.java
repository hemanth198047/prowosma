package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Contract PDF, e-mailed signing reminders and provider-backed signing (CTR-010), plus provider-backed quote signing (CRM-009).
 * Only the TEST provider exists; a live one is refused. Reminders are transactional mails to people already asked to sign, at most one per contract within the workspace reminder gap (3 days unless changed).
 */
@Service
public class CrmSigningExtras {
    private final CrmStore store; private final CrmAudit audit; private final CrmContractDocs docs; private final CrmCommercial commercial;
    private final CrmContractPdf pdf; private final MailGateway mail; private final CompanyDefaults defaults; private final Map<String, SignatureProvider> providers = new LinkedHashMap<>();
    @Value("${app.frontend.url:http://localhost:5173}") private String frontendUrl;

    public CrmSigningExtras(CrmStore store, CrmAudit audit, CrmContractDocs docs, CrmCommercial commercial, CrmContractPdf pdf, MailGateway mail, CompanyDefaults defaults, List<SignatureProvider> list) {
        this.defaults = defaults;
        this.store = store; this.audit = audit; this.docs = docs; this.commercial = commercial; this.pdf = pdf; this.mail = mail;
        for (SignatureProvider p : list) providers.put(p.id(), p);
    }

    public byte[] contractPdf(CrmContext.Ctx ctx, String id) { return pdf.render(docs.get(ctx, id)); }

    /** Providers a workspace can pick from, and whether each is real. */
    public List<Map<String, Object>> providers(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.CONTRACT, CrmAction.READ);
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(Map.of("id", "BUILT_IN", "live", false, "assurance", CrmContractDocs.ASSURANCE, "note", "Typed name and consent on a private link. Not certificate-backed."));
        for (SignatureProvider p : providers.values()) out.add(Map.of("id", p.id(), "live", p.live(), "assurance", "PROVIDER_" + p.id(), "note", p.live() ? "Provider-backed." : "A stand-in for trying the flow. Nothing is sent and the result is not legally certified."));
        return out;
    }

    private SignatureProvider provider(String id) {
        SignatureProvider p = id == null ? null : providers.get(id.trim().toUpperCase(Locale.ROOT));
        if (p == null) throw CrmException.invalid("No signature provider called \"" + (id == null ? "" : id) + "\" is connected. Only TEST is available; a real provider needs to be built in, configured with your account and signed off first.");
        if (p.live()) throw CrmException.conflict("PROVIDER_NOT_SIGNED_OFF", "Live signature providers aren't enabled yet.");
        return p;
    }

    // ── e-mailed reminders ───────────────────────────────────────────────────
    /** E-mails a fresh link to every signer whose turn it is. Earlier links for them stop working. Returns who was e-mailed and who was skipped. */
    public Map<String, Object> emailReminders(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.CONTRACT, CrmAction.UPDATE);
        CrmContractDoc d = docs.get(ctx, id);
        if (!"OUT_FOR_SIGNATURE".equals(d.getStatus())) throw CrmException.conflict("BAD_STATE", "This contract isn't out for signature.");
        if (d.getProviderId() != null) throw CrmException.conflict("PROVIDER_SIGNING", "This contract is signed through " + d.getProviderId() + ", so there are no links to send.");
        if (d.getLastReminderAt() != null && d.getLastReminderAt().isAfter(Instant.now().minus(defaults.reminderGap(ctx.org())))) throw CrmException.conflict("TOO_SOON", "A reminder already went out within the last " + defaults.reminderGap(ctx.org()).toHours() + " hours. Change the gap in Company settings.");
        int turn = d.getSigners().stream().filter(s -> "PENDING".equals(s.getStatus())).mapToInt(CrmContractDoc.Signer::getOrder).min().orElse(0);
        List<String> emailed = new ArrayList<>(), skipped = new ArrayList<>();
        for (CrmContractDoc.Signer s : new ArrayList<>(d.getSigners())) {
            if (!"PENDING".equals(s.getStatus()) || ("SEQUENTIAL".equals(d.getSigningMode()) && s.getOrder() != turn)) continue;
            Map<String, Object> r = docs.remind(ctx, id, s.getId());
            String link = frontendUrl + r.get("link");
            String html = "<p>Hello " + HtmlUtils.htmlEscape(s.getName()) + ",</p><p>A contract is waiting for your signature: <b>" + HtmlUtils.htmlEscape(String.valueOf(d.getTitle())) + "</b>.</p>"
                    + "<p><a href=\"" + HtmlUtils.htmlEscape(link) + "\">Open the contract</a></p><p>The link stops working on " + d.getExpiresAt() + ".</p>";
            if (mail.send(s.getEmail(), s.getName(), "Reminder: please sign " + d.getTitle(), html)) emailed.add(s.getEmail()); else skipped.add(s.getEmail());
        }
        if (!emailed.isEmpty()) store.mongo().updateFirst(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), new Update().inc("remindersEmailed", emailed.size()), CrmContractDoc.class);
        audit.record(ctx, "REMIND_EMAIL", "CONTRACT_DOC", id, Map.of("emailed", Arrays.asList(null, emailed.size()), "notSent", Arrays.asList(null, skipped.size())), null);
        return Map.of("emailed", emailed, "notSent", skipped, "note", skipped.isEmpty() ? "Reminders sent." : "Some mails weren't sent (the mailbox refused or isn't set up). Those people's earlier links no longer work: use Remind on their row to get a link to pass on by hand.");
    }

    // ── provider-backed contract signing ─────────────────────────────────────
    @SuppressWarnings("unchecked")
    public Map<String, Object> sendViaProvider(CrmContext.Ctx ctx, String id, Map<String, Object> b) {
        ctx.require(CrmObject.CONTRACT, CrmAction.UPDATE);
        SignatureProvider p = provider(b.get("provider") == null ? null : String.valueOf(b.get("provider")));
        CrmContractDoc d = docs.get(ctx, id);
        boolean needsApproval = !d.getApprovals().isEmpty();
        if (!(needsApproval ? "APPROVED" : "DRAFT").equals(d.getStatus()) && !"APPROVED".equals(d.getStatus())) throw CrmException.conflict("BAD_STATE", needsApproval ? "Get the approvals first." : "Only a draft or approved contract can be sent for signature.");
        if (!(b.get("signers") instanceof List<?> sl) || sl.isEmpty() || sl.size() > 10) throw CrmException.invalid("Add 1 to 10 signers.");
        CrmContractDoc.Ver v = d.getVersions().get(d.getVersions().size() - 1);
        if (java.util.regex.Pattern.compile("\\{\\{\\s*[A-Za-z][A-Za-z0-9_.]{0,39}\\s*}}").matcher(v.getBody()).find()) throw CrmException.conflict("PLACEHOLDERS", "The text still has {{placeholders}}. Fill them in with a new version first.");
        List<SignatureProvider.Signer> people = new ArrayList<>(); List<CrmContractDoc.Signer> rows = new ArrayList<>(); Set<String> seen = new HashSet<>(); int order = 1;
        for (Object o : sl) {
            if (!(o instanceof Map<?, ?> m)) continue;
            String name = m.get("name") == null ? "" : String.valueOf(m.get("name")).trim(), email = m.get("email") == null ? "" : String.valueOf(m.get("email")).trim().toLowerCase(Locale.ROOT);
            if (!SignatureRules.validName(name)) throw CrmException.invalid("Each signer needs a full name.");
            if (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") || !seen.add(email)) throw CrmException.invalid("Each signer needs a different, valid email address.");
            CrmContractDoc.Signer s = new CrmContractDoc.Signer(); s.setId(UUID.randomUUID().toString().substring(0, 8)); s.setName(name); s.setEmail(email); s.setOrder(order++); rows.add(s); people.add(new SignatureProvider.Signer(name, email));
        }
        String ref = p.request(ctx.org(), d.getTitle(), v.getHash(), people);
        d.setSigners(rows); d.setSigningMode("PARALLEL"); d.setStatus("OUT_FOR_SIGNATURE"); d.setSentAt(Instant.now()); d.setSentHash(v.getHash()); d.setExpiresAt(Instant.now().plus(Duration.ofDays(30)));
        d.setProviderId(p.id()); d.setProviderRef(ref); d.setProviderStatus("PENDING"); d.setUpdatedAt(Instant.now());
        try { store.mongo().save(d); } catch (org.springframework.dao.OptimisticLockingFailureException e) { throw CrmException.conflict("STALE_VERSION", "Someone else changed this contract. Reload it and try again."); }
        audit.record(ctx, "SEND_FOR_SIGNATURE", "CONTRACT_DOC", id, Map.of("provider", Arrays.asList(null, p.id())), null);
        return Map.of("provider", p.id(), "reference", ref, "assurance", "PROVIDER_" + p.id(), "note", p.live() ? "Sent to the provider." : "Sent to the TEST stand-in. Nothing left this system and the result is not legally certified.");
    }

    /** Asks the provider how it went and updates the contract. */
    public CrmContractDoc syncContract(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.CONTRACT, CrmAction.UPDATE);
        CrmContractDoc d = docs.get(ctx, id);
        if (d.getProviderId() == null || !"OUT_FOR_SIGNATURE".equals(d.getStatus())) throw CrmException.conflict("BAD_STATE", "This contract isn't waiting on a signature provider.");
        String st = provider(d.getProviderId()).status(d.getProviderRef());
        d.setProviderStatus(st);
        if ("COMPLETED".equals(st)) { d.setStatus("SIGNED"); d.setSignedAt(Instant.now()); d.setFinalHash(d.getSentHash()); d.getSigners().forEach(s -> { s.setStatus("SIGNED"); s.setAt(Instant.now()); }); }
        else if ("DECLINED".equals(st)) { d.setStatus("DECLINED"); d.getSigners().forEach(s -> { if ("PENDING".equals(s.getStatus())) s.setStatus("DECLINED"); }); }
        d.setUpdatedAt(Instant.now());
        try { store.mongo().save(d); } catch (org.springframework.dao.OptimisticLockingFailureException e) { throw CrmException.conflict("STALE_VERSION", "Someone else changed this contract. Reload it and try again."); }
        audit.record(ctx, "PROVIDER_SYNC", "CONTRACT_DOC", id, Map.of("status", Arrays.asList(null, st)), null);
        return d;
    }

    // ── provider-backed quote signing (CRM-009) ──────────────────────────────
    public Map<String, Object> requestQuoteSignature(CrmContext.Ctx ctx, String quoteId, Map<String, Object> b) {
        ctx.require(CrmObject.QUOTE, CrmAction.UPDATE);
        SignatureProvider p = provider(b.get("provider") == null ? null : String.valueOf(b.get("provider")));
        CrmQuote q = store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.UPDATE, quoteId, "quote");
        if (!"SENT".equals(q.getStatus())) throw CrmException.conflict("NOT_SENT", "Send the quote first.");
        String name = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim(), email = b.get("email") == null ? "" : String.valueOf(b.get("email")).trim().toLowerCase(Locale.ROOT);
        if (!SignatureRules.validName(name) || !email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw CrmException.invalid("Give the signer's full name and a valid e-mail address.");
        String hash = CrmSignatures.fingerprint(q);
        String ref = p.request(ctx.org(), "Quote " + q.getNumber(), hash, List.of(new SignatureProvider.Signer(name, email)));
        Map<String, Object> rec = new LinkedHashMap<>(Map.of("provider", p.id(), "reference", ref, "status", "PENDING", "documentHash", hash, "signer", email, "requestedBy", ctx.email(), "at", Instant.now().toString(), "live", p.live()));
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(quoteId).and("organizationId").is(ctx.org())), new Update().set("providerSignature", rec), CrmQuote.class);
        audit.record(ctx, "SIGNATURE_REQUEST", "QUOTE", quoteId, Map.of("provider", Arrays.asList(null, p.id())), null);
        return rec;
    }

    /** Asks the provider; a completed signature on an unchanged quote accepts it, a declined one declines it. */
    public Map<String, Object> syncQuoteSignature(CrmContext.Ctx ctx, String quoteId) {
        ctx.require(CrmObject.QUOTE, CrmAction.UPDATE);
        CrmQuote q = store.load(CrmQuote.class, ctx, CrmObject.QUOTE, CrmAction.UPDATE, quoteId, "quote");
        Map<String, Object> rec = q.getProviderSignature();
        if (rec == null || !"PENDING".equals(rec.get("status"))) throw CrmException.conflict("BAD_STATE", "No signature request is waiting on a provider for this quote.");
        String st = provider(String.valueOf(rec.get("provider"))).status(String.valueOf(rec.get("reference")));
        if ("COMPLETED".equals(st) && !String.valueOf(rec.get("documentHash")).equals(CrmSignatures.fingerprint(q))) throw CrmException.conflict("CHANGED", "The quote changed after it was sent for signature, so the signature doesn't cover it. Request a new one.");
        Map<String, Object> next = new LinkedHashMap<>(rec); next.put("status", st);
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(quoteId).and("organizationId").is(ctx.org())), new Update().set("providerSignature", next), CrmQuote.class);
        if ("COMPLETED".equals(st)) commercial.decide(ctx, quoteId, true, null);
        else if ("DECLINED".equals(st)) commercial.decide(ctx, quoteId, false, "Declined through " + rec.get("provider"));
        return next;
    }
}
