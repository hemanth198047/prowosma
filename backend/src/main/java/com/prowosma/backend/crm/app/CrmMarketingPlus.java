package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Marketing lists and segments, consent and suppression, public lead-capture forms, UTM links, campaign calendar and ROI.
 * It never sends anything: lists are exported for a sending provider, and only people who gave consent and are not suppressed are included.
 */
@Service
public class CrmMarketingPlus {
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern UTM_VALUE = Pattern.compile("^[a-z0-9._~-]{1,100}$");
    private static final SecureRandom RANDOM = new SecureRandom();
    private final CrmStore store;
    private final CrmAudit audit;
    private final CrmLeads leads;

    public CrmMarketingPlus(CrmStore store, CrmAudit audit, CrmLeads leads) { this.store = store; this.audit = audit; this.leads = leads; }

    private static String s(Object v) { return v == null ? "" : String.valueOf(v).trim(); }
    private static String lc(Object v) { return s(v).toLowerCase(Locale.ROOT); }
    private static String rnd(int bytes) { byte[] b = new byte[bytes]; RANDOM.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    private static String sha(String x) { return SignatureRules.sha256(x); }
    private static String supId(String org, String email) { return org + ":" + sha(email.toLowerCase(Locale.ROOT)); }

    // ── suppression and unsubscribe ──────────────────────────────────────────
    public List<CrmSuppression> suppressions(CrmContext.Ctx ctx, int limit) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.READ);
        return store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org())).with(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "at")).limit(Math.max(1, Math.min(limit, 1000))), CrmSuppression.class);
    }

    public CrmSuppression suppress(CrmContext.Ctx ctx, Map<String, Object> b) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        String email = lc(b.get("email")), reason = s(b.get("reason")).toUpperCase(Locale.ROOT);
        if (!EMAIL.matcher(email).matches()) throw CrmException.invalid("Enter a valid email address.");
        if (!Set.of("BOUNCE", "COMPLAINT", "MANUAL", "UNSUBSCRIBE").contains(reason)) throw CrmException.invalid("Reason is BOUNCE, COMPLAINT, UNSUBSCRIBE or MANUAL.");
        CrmSuppression x = addSuppression(ctx.org(), email, reason, "manual", ctx.email());
        audit.record(ctx, "SUPPRESS", "MARKETING", x.getId(), Map.of("reason", Arrays.asList(null, reason)), null);
        return x;
    }

    CrmSuppression addSuppression(String org, String email, String reason, String source, String by) {
        CrmSuppression x = new CrmSuppression(); x.setId(supId(org, email)); x.setOrganizationId(org); x.setEmail(email); x.setReason(reason); x.setSource(source); x.setAddedBy(by); x.setAt(Instant.now());
        store.mongo().save(x);
        // keep the contact record in step so the CRM screens show it too
        store.mongo().updateMulti(Query.query(Criteria.where("organizationId").is(org).and("emails").is(email)), new Update().set("unsubscribed", true), CrmContact.class);
        return x;
    }

    /** Taking someone off the list is allowed (a mistake, or they re-subscribed themselves) but is audited. They still need consent to be mailed. */
    public void removeSuppression(CrmContext.Ctx ctx, String email) {
        if (!ctx.admin()) throw CrmException.forbidden("Only a CRM admin can remove an address from the suppression list.");
        String e = lc(email);
        if (store.mongo().remove(Query.query(Criteria.where("_id").is(supId(ctx.org(), e))), CrmSuppression.class).getDeletedCount() == 0) throw CrmException.notFound("suppressed address");
        audit.record(ctx, "UNSUPPRESS", "MARKETING", supId(ctx.org(), e), Map.of("email", Arrays.asList(e, null)), null);
    }

    boolean suppressed(String org, String email) { return email != null && store.mongo().exists(Query.query(Criteria.where("_id").is(supId(org, email))), CrmSuppression.class); }

    private byte[] secret(String org) {
        org.bson.Document d = store.mongo().findAndModify(Query.query(Criteria.where("_id").is(org)), new Update().setOnInsert("key", rnd(32)),
                FindAndModifyOptions.options().upsert(true).returnNew(true), org.bson.Document.class, "crm_mkt_secret");
        return String.valueOf(d.get("key")).getBytes(StandardCharsets.UTF_8);
    }

    private String mac(String org, String payload) {
        try { Mac m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(secret(org), "HmacSHA256")); return Base64.getUrlEncoder().withoutPadding().encodeToString(m.doFinal(payload.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    /** A stable unsubscribe token for one address in one workspace, signed with the workspace's own secret so it can't be forged or reused elsewhere. */
    public String unsubToken(String org, String email) {
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString((org + "\n" + email.toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8));
        return payload + "." + mac(org, payload);
    }

    private String[] parseToken(String token) {
        try {
            if (token == null || token.length() > 600 || !token.contains(".")) throw new IllegalArgumentException();
            String[] parts = token.split("\\.", 2);
            String[] oe = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8).split("\n", 2);
            if (oe.length != 2 || !MessageDigest.isEqual(mac(oe[0], parts[0]).getBytes(StandardCharsets.UTF_8), parts[1].getBytes(StandardCharsets.UTF_8))) throw new IllegalArgumentException();
            return oe;
        } catch (RuntimeException e) { throw CrmException.notFound("unsubscribe link"); }
    }

    public Map<String, Object> unsubView(String token) {
        String[] oe = parseToken(token);
        String e = oe[1]; int at = e.indexOf('@');
        return Map.of("address", e.charAt(0) + "***" + e.substring(Math.max(1, at)), "already", suppressed(oe[0], e));
    }

    public Map<String, Object> unsubscribe(String token) {
        String[] oe = parseToken(token);
        addSuppression(oe[0], oe[1], "UNSUBSCRIBE", "link", oe[1]);
        return Map.of("unsubscribed", true);
    }

    // ── lists and segments ───────────────────────────────────────────────────
    public List<CrmMktList> lists(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.READ);
        return store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org())).with(org.springframework.data.domain.Sort.by("name")).limit(500), CrmMktList.class);
    }

    @SuppressWarnings("unchecked")
    public CrmMktList saveList(CrmContext.Ctx ctx, String id, Map<String, Object> b) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        String name = s(b.get("name")), kind = s(b.get("kind")).isEmpty() ? "CONTACT" : s(b.get("kind")).toUpperCase(Locale.ROOT), mode = s(b.get("mode")).isEmpty() ? "DYNAMIC" : s(b.get("mode")).toUpperCase(Locale.ROOT);
        if (name.isEmpty() || name.length() > 80) throw CrmException.invalid("Give the list a name of up to 80 characters.");
        if (!Set.of("CONTACT", "LEAD").contains(kind)) throw CrmException.invalid("A list holds CONTACT or LEAD records.");
        if (!Set.of("STATIC", "DYNAMIC").contains(mode)) throw CrmException.invalid("A list is STATIC or DYNAMIC.");
        CrmMktList l;
        if (id == null) { l = new CrmMktList(); l.setOrganizationId(ctx.org()); l.setCreatedBy(ctx.email()); l.setCreatedAt(Instant.now()); }
        else { l = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CrmMktList.class); if (l == null) throw CrmException.notFound("list"); }
        l.setName(name); l.setKind(kind); l.setMode(mode);
        Set<String> allowed = "CONTACT".equals(kind) ? Set.of("lifecycleStage", "country", "tag") : Set.of("source", "country", "campaignId", "status", "tag");
        Map<String, String> crit = new LinkedHashMap<>();
        if (b.get("criteria") instanceof Map<?, ?> cm) for (Map.Entry<?, ?> e : cm.entrySet()) { String k = s(e.getKey()), v = s(e.getValue()); if (v.isEmpty()) continue; if (!allowed.contains(k)) throw CrmException.invalid("'" + k + "' can't be used to filter " + kind.toLowerCase(Locale.ROOT) + "s. Use: " + String.join(", ", new TreeSet<>(allowed)) + "."); crit.put(k, v); }
        if ("DYNAMIC".equals(mode) && crit.isEmpty()) throw CrmException.invalid("A segment needs at least one rule.");
        l.setCriteria(crit);
        List<String> members = new ArrayList<>();
        if ("STATIC".equals(mode) && b.get("memberIds") instanceof List<?> ml) { if (ml.size() > 5000) throw CrmException.invalid("A fixed list holds up to 5,000 records."); for (Object o : ml) if (!s(o).isEmpty()) members.add(s(o)); }
        l.setMemberIds(members);
        try { return store.mongo().save(l); }
        catch (org.springframework.dao.DuplicateKeyException e) { throw CrmException.conflict("DUPLICATE", "A list with that name already exists."); }
    }

    public void deleteList(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        if (store.mongo().remove(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CrmMktList.class).getDeletedCount() == 0) throw CrmException.notFound("list");
    }

    private record Member(String id, String name, String email, boolean consent, boolean unsubscribed, String phone) {}

    private List<Member> members(CrmContext.Ctx ctx, CrmMktList l, boolean[] partial) { return members(ctx, l, partial, 5000); }
    private List<Member> members(CrmContext.Ctx ctx, CrmMktList l, boolean[] partial, int limit) {
        List<Member> out = new ArrayList<>();
        if ("CONTACT".equals(l.getKind())) {
            List<Criteria> parts = new ArrayList<>();
            if ("STATIC".equals(l.getMode())) parts.add(Criteria.where("_id").in(l.getMemberIds()));
            else l.getCriteria().forEach((k, v) -> parts.add("tag".equals(k) ? Criteria.where("tags").is(v) : Criteria.where(k).is(v)));
            var scan = store.scan(CrmContact.class, ctx, CrmObject.CONTACT, CrmStore.and(parts.toArray(Criteria[]::new)), limit); partial[0] = scan.partial();
            for (CrmContact c : scan.items()) out.add(new Member(c.getId(), ((s(c.getFirstName()) + " " + s(c.getLastName())).trim()), c.getEmails().isEmpty() ? null : c.getEmails().get(0), c.isMarketingConsent(), c.isUnsubscribed(), c.getPhones().isEmpty() ? null : c.getPhones().get(0)));
        } else {
            List<Criteria> parts = new ArrayList<>();
            if ("STATIC".equals(l.getMode())) parts.add(Criteria.where("_id").in(l.getMemberIds()));
            else l.getCriteria().forEach((k, v) -> parts.add("tag".equals(k) ? Criteria.where("tags").is(v) : Criteria.where(k).is(v)));
            var scan = store.scan(CrmLead.class, ctx, CrmObject.LEAD, CrmStore.and(parts.toArray(Criteria[]::new)), limit); partial[0] = scan.partial();
            for (CrmLead c : scan.items()) out.add(new Member(c.getId(), s(c.getDisplayName()), c.getEmail(), c.isMarketingConsent(), false, c.getPhone()));
        }
        return out;
    }

    public record ListRef(String id, String kind) {}

    /** The people in a list, for journeys. Same access checks as previewing the list. */
    public List<ListRef> listRefs(CrmContext.Ctx ctx, String listId, boolean[] partial) {
        CrmMktList l = loadList(ctx, listId);
        List<ListRef> out = new ArrayList<>();
        for (Member m : members(ctx, l, partial)) out.add(new ListRef(m.id(), l.getKind()));
        return out;
    }

    /** A person who may be mailed: has an address, gave consent, hasn't unsubscribed and isn't suppressed. */
    public record Mailable(String id, String kind, String name, String email, String phone) {}

    /** Everyone in the list who may be mailed (at most {@code limit}); {@code counts[0]} receives how many list members were left out. */
    public List<Mailable> mailable(CrmContext.Ctx ctx, String listId, int limit, int[] counts) {
        CrmMktList l = loadList(ctx, listId); boolean[] partial = {false}; List<Mailable> out = new ArrayList<>();
        for (Member m : members(ctx, l, partial, limit)) {
            if (m.email() == null || m.email().isBlank() || !m.consent() || m.unsubscribed() || suppressed(ctx.org(), m.email())) { if (counts != null) counts[0]++; continue; }
            out.add(new Mailable(m.id(), l.getKind(), m.name(), m.email().toLowerCase(Locale.ROOT), m.phone()));
        }
        return out;
    }

    /** One record, for a journey step: null if they may not be mailed right now (no consent, unsubscribed, suppressed, archived or gone). */
    public Mailable mailableRecord(String org, String kind, String id) {
        if ("CONTACT".equals(kind)) {
            CrmContact c = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(org)), CrmContact.class);
            if (c == null || c.isArchived() || !c.isMarketingConsent() || c.isUnsubscribed() || c.getEmails().isEmpty() || suppressed(org, c.getEmails().get(0))) return null;
            return new Mailable(c.getId(), kind, (s(c.getFirstName()) + " " + s(c.getLastName())).trim(), c.getEmails().get(0).toLowerCase(Locale.ROOT), c.getPhones().isEmpty() ? null : c.getPhones().get(0));
        }
        CrmLead c = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(org)), CrmLead.class);
        if (c == null || c.isArchived() || !c.isMarketingConsent() || s(c.getEmail()).isEmpty() || suppressed(org, c.getEmail())) return null;
        return new Mailable(c.getId(), "LEAD", s(c.getDisplayName()), c.getEmail().toLowerCase(Locale.ROOT), c.getPhone());
    }

    public CrmSuppression suppressFrom(String org, String email, String reason, String source) { return addSuppression(org, email.toLowerCase(Locale.ROOT), reason, source, source); }
    public boolean isSuppressed(String org, String email) { return suppressed(org, email); }

    public String listKind(CrmContext.Ctx ctx, String listId) { return loadList(ctx, listId).getKind(); }

    private CrmMktList loadList(CrmContext.Ctx ctx, String id) {
        CrmMktList l = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CrmMktList.class);
        if (l == null) throw CrmException.notFound("list");
        ctx.require("CONTACT".equals(l.getKind()) ? CrmObject.CONTACT : CrmObject.LEAD, CrmAction.READ);
        return l;
    }

    /** How many people are in the list and how many of them may actually be mailed. */
    public Map<String, Object> preview(CrmContext.Ctx ctx, String id) {
        CrmMktList l = loadList(ctx, id); boolean[] partial = {false};
        long total = 0, noEmail = 0, noConsent = 0, unsub = 0, supp = 0, ok = 0;
        for (Member m : members(ctx, l, partial)) {
            total++;
            if (m.email() == null || m.email().isBlank()) noEmail++;
            else if (!m.consent()) noConsent++;
            else if (m.unsubscribed()) unsub++;
            else if (suppressed(ctx.org(), m.email())) supp++;
            else ok++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", l.getName()); out.put("total", total); out.put("canMail", ok); out.put("noEmail", noEmail); out.put("noConsent", noConsent); out.put("unsubscribed", unsub); out.put("suppressed", supp); out.put("partial", partial[0]);
        return out;
    }

    /** CSV for a sending provider, only people who may be mailed. Each row carries that person's unsubscribe path. */
    static final int EXPORT_LIMIT = 100_000;
    public String exportCsv(CrmContext.Ctx ctx, String id) {
        CrmMktList l = loadList(ctx, id);
        ctx.require("CONTACT".equals(l.getKind()) ? CrmObject.CONTACT : CrmObject.LEAD, CrmAction.EXPORT);
        boolean[] partial = {false};
        StringBuilder sb = new StringBuilder("name,email,unsubscribe_path\n");
        List<Member> everyone = members(ctx, l, partial, EXPORT_LIMIT);
        // a list longer than the limit is refused, never exported part-way without saying so
        if (partial[0]) throw CrmException.conflict("EXPORT_TOO_LARGE", "This list has more than " + EXPORT_LIMIT + " people, so it can't be exported in one file. Narrow the list (for example by tag) and export the parts.");
        for (Member m : everyone) {
            if (m.email() == null || !m.consent() || m.unsubscribed() || suppressed(ctx.org(), m.email())) continue;
            sb.append(csv(m.name())).append(',').append(csv(m.email())).append(',').append(csv("/unsubscribe/" + unsubToken(ctx.org(), m.email()))).append('\n');
        }
        audit.record(ctx, "EXPORT", "MARKETING", id, Map.of("list", Arrays.asList(null, l.getName())), null);
        return sb.toString();
    }

    private static String csv(String v) {
        String x = v == null ? "" : v;
        if (!x.isEmpty() && "=+-@\t\r".indexOf(x.charAt(0)) >= 0) x = "'" + x; // stop spreadsheets running it as a formula
        return "\"" + x.replace("\"", "\"\"") + "\"";
    }

    // ── lead forms ───────────────────────────────────────────────────────────
    public List<CrmLeadForm> forms(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.READ);
        return store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org())).limit(200), CrmLeadForm.class);
    }

    public CrmLeadForm saveForm(CrmContext.Ctx ctx, String id, Map<String, Object> b) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        CrmLeadForm f;
        if (id == null) {
            f = new CrmLeadForm(); f.setId(rnd(15)); f.setOrganizationId(ctx.org()); f.setCreatedBy(ctx.email()); f.setCreatedAt(Instant.now());
            if (store.mongo().count(Query.query(Criteria.where("organizationId").is(ctx.org())), CrmLeadForm.class) >= 100) throw CrmException.invalid("At most 100 forms.");
        } else { f = store.mongo().findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CrmLeadForm.class); if (f == null) throw CrmException.notFound("form"); }
        if (b.containsKey("name") || id == null) { String n = s(b.get("name")); if (n.isEmpty() || n.length() > 80) throw CrmException.invalid("Give the form a name of up to 80 characters."); f.setName(n); }
        if (b.containsKey("ownerEmail") || id == null) { String o = lc(b.get("ownerEmail")); if (!EMAIL.matcher(o).matches()) throw CrmException.invalid("Choose who new leads from this form are assigned to (an email address)."); f.setOwnerEmail(o); }
        if (b.containsKey("campaignId")) { String c = s(b.get("campaignId")); if (!c.isEmpty()) store.loadForLink(CrmCampaign.class, ctx, CrmObject.CAMPAIGN, c, "campaign"); f.setCampaignId(c.isEmpty() ? null : c); }
        if (b.containsKey("source")) { String sc = s(b.get("source")).toUpperCase(Locale.ROOT); if (!Set.of("WEBSITE_FORM", "LANDING_PAGE").contains(sc)) throw CrmException.invalid("Source is WEBSITE_FORM or LANDING_PAGE."); f.setSource(sc); }
        if (b.get("requireConsent") instanceof Boolean r) f.setRequireConsent(r);
        if (b.containsKey("consentText")) { String t = s(b.get("consentText")); if (t.length() > 500) throw CrmException.invalid("Keep the consent wording under 500 characters."); if (!t.isEmpty()) f.setConsentText(t); }
        if (b.containsKey("pageHeadline")) { String h = s(b.get("pageHeadline")); if (h.length() > 120) throw CrmException.invalid("Keep the page headline under 120 characters."); f.setPageHeadline(h.isEmpty() ? null : h); }
        if (b.containsKey("pageBody")) { String t = String.valueOf(b.get("pageBody") == null ? "" : b.get("pageBody")).trim(); if (t.length() > 3000) throw CrmException.invalid("Keep the page text under 3,000 characters."); f.setPageBody(t.isEmpty() ? null : t); }
        if (b.containsKey("buttonText")) { String t = s(b.get("buttonText")); if (t.length() > 40) throw CrmException.invalid("Keep the button text under 40 characters."); f.setButtonText(t.isEmpty() ? null : t); }
        if (b.get("enabled") instanceof Boolean e) f.setEnabled(e);
        return store.mongo().save(f);
    }

    public void deleteForm(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.UPDATE);
        if (store.mongo().remove(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), CrmLeadForm.class).getDeletedCount() == 0) throw CrmException.notFound("form");
    }

    private CrmLeadForm publicForm(String key) {
        CrmLeadForm f = key == null || key.length() < 10 || key.length() > 40 ? null : store.mongo().findOne(Query.query(Criteria.where("_id").is(key).and("enabled").is(true)), CrmLeadForm.class);
        if (f == null) throw CrmException.notFound("form");
        com.prowosma.backend.config.TenantGate.require(f.getOrganizationId());
        return f;
    }

    public Map<String, Object> publicFormView(String key) {
        CrmLeadForm f = publicForm(key);
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(f.getId())), new Update().inc("views", 1), CrmLeadForm.class);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", f.getName()); m.put("requireConsent", f.isRequireConsent()); m.put("consentText", f.getConsentText());
        m.put("pageHeadline", f.getPageHeadline()); m.put("pageBody", f.getPageBody()); m.put("buttonText", f.getButtonText());
        return m;
    }

    /** A visitor submits the form. Always answers "received" for a repeat visitor, so the form can't be used to find out who is already a lead. */
    public Map<String, Object> publicSubmit(String key, Map<String, Object> b) {
        CrmLeadForm f = publicForm(key);
        if (!s(b.get("website")).isEmpty()) return Map.of("received", true); // hidden field only bots fill in
        String email = lc(b.get("email")), first = s(b.get("firstName")), last = s(b.get("lastName")), phone = s(b.get("phone")), company = s(b.get("company")), msg = s(b.get("message"));
        if (!EMAIL.matcher(email).matches() || email.length() > 200) throw CrmException.invalid("Enter a valid email address.");
        if (first.length() > 100 || last.length() > 100 || phone.length() > 40 || company.length() > 160 || msg.length() > 2000) throw CrmException.invalid("One of the answers is too long.");
        if (first.isEmpty() && last.isEmpty()) throw CrmException.invalid("Tell us your name.");
        boolean consent = Boolean.TRUE.equals(b.get("consent"));
        if (f.isRequireConsent() && !consent) throw CrmException.invalid("Please tick the box to agree before sending.");
        if (store.mongo().count(Query.query(Criteria.where("organizationId").is(f.getOrganizationId()).and("source").is(f.getSource()).and("createdAt").gte(Instant.now().minus(1, ChronoUnit.HOURS))), CrmLead.class) >= 300)
            throw CrmException.conflict("BUSY", "We're getting a lot of requests right now. Please try again later.");
        Map<String, String> utm = new LinkedHashMap<>();
        for (String k : List.of("source", "medium", "campaign", "term", "content")) { String v = lc(b.get("utm_" + k)); if (UTM_VALUE.matcher(v).matches()) utm.put("utm_" + k, v); }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("firstName", first); body.put("lastName", last); body.put("email", email); body.put("phone", phone.isEmpty() ? null : phone); body.put("companyName", company.isEmpty() ? null : company);
        body.put("source", f.getSource()); body.put("ownerEmail", f.getOwnerEmail()); body.put("utm", utm); body.put("notes", msg.isEmpty() ? null : msg);
        if (f.getCampaignId() != null) body.put("campaignId", f.getCampaignId());
        CrmContext.Ctx sys = new CrmContext.Ctx(f.getOrganizationId(), "system", CrmRole.CRM_ADMIN);
        try {
            CrmLead l = leads.create(sys, body, false);
            if (consent) {
                CrmLead stored = store.load(CrmLead.class, sys, CrmObject.LEAD, CrmAction.UPDATE, l.getId(), "lead");
                stored.setMarketingConsent(true); stored.setConsentAt(Instant.now()); stored.setConsentSource("form:" + f.getName()); stored.setConsentText(f.getConsentText());
                store.save(stored, sys, null);
            }
        } catch (CrmException e) { if (!"POSSIBLE_DUPLICATE".equals(e.getCode())) throw e; }
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(f.getId())), new Update().inc("submissions", 1), CrmLeadForm.class);
        return Map.of("received", true);
    }

    // ── UTM links ────────────────────────────────────────────────────────────
    public Map<String, Object> utmLink(Map<String, Object> b) {
        String base = s(b.get("url"));
        java.net.URI u;
        try { u = java.net.URI.create(base); } catch (IllegalArgumentException e) { throw CrmException.invalid("That isn't a valid web address."); }
        if (u.getScheme() == null || !Set.of("http", "https").contains(u.getScheme().toLowerCase(Locale.ROOT)) || u.getHost() == null) throw CrmException.invalid("Use a full web address starting with http:// or https://.");
        UriComponentsBuilder ub = UriComponentsBuilder.fromUri(u);
        Map<String, String> used = new LinkedHashMap<>();
        for (String k : List.of("source", "medium", "campaign", "term", "content")) {
            String v = s(b.get(k)).toLowerCase(Locale.ROOT).replaceAll("\\s+", "-");
            if (v.isEmpty()) { if (Set.of("source", "medium", "campaign").contains(k)) throw CrmException.invalid("utm " + k + " is required."); continue; }
            if (!UTM_VALUE.matcher(v).matches()) throw CrmException.invalid("utm " + k + " can use letters, numbers, dots, dashes and underscores only, up to 100 characters.");
            used.put("utm_" + k, v); ub.replaceQueryParam("utm_" + k, v);
        }
        return Map.of("url", ub.build().encode().toUriString(), "params", used);
    }

    // ── calendar and ROI ─────────────────────────────────────────────────────
    public Map<String, Object> calendar(CrmContext.Ctx ctx, String from, String to) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.READ);
        LocalDate lo, hi;
        try { lo = from == null || from.isBlank() ? LocalDate.now().withDayOfMonth(1) : LocalDate.parse(from); hi = to == null || to.isBlank() ? lo.plusMonths(3) : LocalDate.parse(to); }
        catch (RuntimeException e) { throw CrmException.invalid("Dates are year-month-day."); }
        if (hi.isBefore(lo) || lo.plusYears(2).isBefore(hi)) throw CrmException.invalid("Choose a range of up to two years.");
        var scan = store.scan(CrmCampaign.class, ctx, CrmObject.CAMPAIGN, new Criteria(), 2000);
        List<Map<String, Object>> rows = new ArrayList<>(); Map<String, BigDecimal> budget = new TreeMap<>(), actual = new TreeMap<>();
        for (CrmCampaign c : scan.items()) {
            LocalDate a = c.getStartDate(), z = c.getEndDate() == null ? c.getStartDate() : c.getEndDate();
            if (a == null || a.isAfter(hi) || z.isBefore(lo) || "CANCELLED".equals(c.getStatus())) continue;
            Map<String, Object> m = new LinkedHashMap<>(); m.put("id", c.getId()); m.put("name", c.getName()); m.put("type", c.getType()); m.put("status", c.getStatus()); m.put("start", a.toString()); m.put("end", z.toString()); m.put("budget", c.getBudget()); m.put("actualCost", c.getActualCost()); m.put("currency", c.getCurrency());
            rows.add(m);
            if (c.getBudget() != null) budget.merge(c.getCurrency(), c.getBudget(), BigDecimal::add);
            if (c.getActualCost() != null) actual.merge(c.getCurrency(), c.getActualCost(), BigDecimal::add);
        }
        rows.sort(Comparator.comparing(m -> String.valueOf(m.get("start"))));
        Map<String, Object> out = new LinkedHashMap<>(); out.put("from", lo.toString()); out.put("to", hi.toString()); out.put("campaigns", rows); out.put("budgetByCurrency", budget); out.put("actualByCurrency", actual); out.put("partial", scan.partial());
        return out;
    }

    /** Leads, conversions, won revenue and return per campaign, plus where leads come from. First-touch only: a lead belongs to the campaign it arrived through. */
    public Map<String, Object> roi(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.CAMPAIGN, CrmAction.READ); ctx.require(CrmObject.LEAD, CrmAction.READ);
        var cs = store.scan(CrmCampaign.class, ctx, CrmObject.CAMPAIGN, new Criteria(), 1000);
        var ls = store.scan(CrmLead.class, ctx, CrmObject.LEAD, new Criteria(), 5000);
        Map<String, BigDecimal> wonByDeal = new HashMap<>();
        List<String> dealIds = ls.items().stream().map(CrmLead::getConvertedDealId).filter(Objects::nonNull).distinct().toList();
        if (!dealIds.isEmpty() && ctx.can(CrmObject.DEAL, CrmAction.READ))
            for (CrmDeal d : store.scan(CrmDeal.class, ctx, CrmObject.DEAL, Criteria.where("_id").in(dealIds).and("status").is("WON"), 5000).items()) if (d.getAmount() != null) wonByDeal.put(d.getId() + "|" + d.getCurrency(), d.getAmount());
        Map<String, long[]> counts = new HashMap<>(); Map<String, Map<String, BigDecimal>> won = new HashMap<>();
        Map<String, Long> bySource = new TreeMap<>(), byUtmSource = new TreeMap<>(), byUtmMedium = new TreeMap<>();
        for (CrmLead l : ls.items()) {
            bySource.merge(l.getSource() == null ? "(none)" : l.getSource(), 1L, Long::sum);
            if (l.getUtm() != null) { if (l.getUtm().get("utm_source") != null) byUtmSource.merge(l.getUtm().get("utm_source"), 1L, Long::sum); if (l.getUtm().get("utm_medium") != null) byUtmMedium.merge(l.getUtm().get("utm_medium"), 1L, Long::sum); }
            if (l.getCampaignId() == null) continue;
            long[] c = counts.computeIfAbsent(l.getCampaignId(), k -> new long[2]); c[0]++; if ("CONVERTED".equals(l.getStatus())) c[1]++;
            if (l.getConvertedDealId() != null) for (Map.Entry<String, BigDecimal> e : wonByDeal.entrySet()) if (e.getKey().startsWith(l.getConvertedDealId() + "|")) won.computeIfAbsent(l.getCampaignId(), k -> new TreeMap<>()).merge(e.getKey().substring(e.getKey().indexOf('|') + 1), e.getValue(), BigDecimal::add);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (CrmCampaign c : cs.items()) {
            long[] n = counts.getOrDefault(c.getId(), new long[2]); Map<String, BigDecimal> w = won.getOrDefault(c.getId(), Map.of());
            Map<String, Object> m = new LinkedHashMap<>(); m.put("id", c.getId()); m.put("name", c.getName()); m.put("status", c.getStatus()); m.put("currency", c.getCurrency()); m.put("budget", c.getBudget()); m.put("actualCost", c.getActualCost());
            m.put("leads", n[0]); m.put("converted", n[1]); m.put("wonByCurrency", w);
            if (c.getActualCost() != null && n[0] > 0) m.put("costPerLead", c.getActualCost().divide(BigDecimal.valueOf(n[0]), 2, java.math.RoundingMode.HALF_UP));
            // a percentage only when the money is in one currency, otherwise it would mix currencies
            if (c.getActualCost() != null && c.getActualCost().signum() > 0 && w.size() == 1 && w.containsKey(c.getCurrency()))
                m.put("roiPercent", w.get(c.getCurrency()).subtract(c.getActualCost()).multiply(BigDecimal.valueOf(100)).divide(c.getActualCost(), 1, java.math.RoundingMode.HALF_UP));
            rows.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>(); out.put("campaigns", rows); out.put("leadsBySource", bySource); out.put("leadsByUtmSource", byUtmSource); out.put("leadsByUtmMedium", byUtmMedium);
        out.put("partial", cs.partial() || ls.partial()); out.put("model", "FIRST_TOUCH");
        return out;
    }
}
