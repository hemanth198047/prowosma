package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.util.*;

/** Companies and contacts: create/update with validation, duplicate detection, archive/restore, and relationships. */
@Service
public class CrmParties {
    static final Set<String> COMPANY_FIELDS = Set.of("name", "type", "status", "lifecycleStage", "industry", "size", "employeeCount", "annualRevenue", "currency", "website", "phone", "addresses", "parentCompanyId", "taxId", "registrationId", "territory", "description", "linkedinUrl", "tags", "customFields", "ownerEmail", "domains");
    static final Set<String> CONTACT_FIELDS = Set.of("firstName", "lastName", "emails", "phones", "jobTitle", "department", "primaryCompanyId", "companyIds", "city", "country", "timezone", "language", "preferredChannel", "lifecycleStage", "status", "roles", "relationshipStrength", "marketingConsent", "consentSource", "unsubscribed", "linkedinUrl", "tags", "customFields", "ownerEmail");

    private final CrmStore store;
    private final CrmAudit audit;
    private final CrmCustomFields custom;

    public CrmParties(CrmStore store, CrmAudit audit, CrmCustomFields custom) { this.store = store; this.audit = audit; this.custom = custom; }

    // ── companies ────────────────────────────────────────────────────────────
    public CrmStore.Page<CrmCompany> companies(CrmContext.Ctx ctx, String q, String type, boolean archived, int page, int size, String sort, boolean desc) {
        Criteria extra = type == null || type.isBlank() ? null : Criteria.where("type").is(type);
        return store.page(CrmCompany.class, ctx, CrmObject.COMPANY, extra, q, List.of("name", "domains", "industry", "territory"), archived, sort, desc, page, size);
    }

    public CrmCompany company(CrmContext.Ctx ctx, String id) { return store.load(CrmCompany.class, ctx, CrmObject.COMPANY, CrmAction.READ, id, "company"); }

    /** Companies that look like this one: same domain or a very similar name. Used before creating and shown in the UI. */
    public List<CrmCompany> similarCompanies(CrmContext.Ctx ctx, String name, String website, String excludeId) {
        ctx.require(CrmObject.COMPANY, CrmAction.READ);
        String key = CrmNormalize.nameKey(name), dom = CrmNormalize.domain(website);
        List<Criteria> or = new ArrayList<>();
        if (key != null && !key.isBlank()) or.add(Criteria.where("nameKey").is(key));
        if (dom != null && !dom.isBlank() && !CrmNormalize.isFreeMailDomain(dom)) or.add(Criteria.where("domains").is(dom));
        List<CrmCompany> out = new ArrayList<>();
        Criteria base = Criteria.where("organizationId").is(ctx.org()).and("archived").is(false);
        if (!or.isEmpty()) out.addAll(store.mongo().find(new Query(new Criteria().andOperator(base, new Criteria().orOperator(or.toArray(Criteria[]::new)))).limit(10), CrmCompany.class));
        if (key != null && key.length() >= 4 && out.isEmpty())
            for (CrmCompany c : store.mongo().find(new Query(base).limit(500), CrmCompany.class))
                if (c.getNameKey() != null && CrmNormalize.similarity(key, c.getNameKey()) >= 0.88) out.add(c);
        out.removeIf(c -> c.getId().equals(excludeId));
        return out;
    }

    public CrmCompany createCompany(CrmContext.Ctx ctx, Map<String, Object> body, boolean allowDuplicate) {
        ctx.require(CrmObject.COMPANY, CrmAction.CREATE);
        CrmCompany c = store.create(CrmCompany.class, body, COMPANY_FIELDS);
        derive(c, ctx);
        if (!allowDuplicate) {
            List<CrmCompany> dup = similarCompanies(ctx, c.getName(), c.getWebsite(), null);
            if (!dup.isEmpty()) throw CrmException.conflict("POSSIBLE_DUPLICATE", "A company like \"" + c.getName() + "\" already exists. Open it, or confirm this is a different company.")
                    .with("matches", dup.stream().map(d -> Map.of("id", d.getId(), "name", d.getName())).toList());
        }
        CrmCompany saved = store.insert(c, ctx, CrmObject.COMPANY);
        audit.record(ctx, "CREATE", "COMPANY", saved.getId(), Map.of("name", Arrays.asList(null, saved.getName())), null);
        return saved;
    }

    public CrmCompany updateCompany(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmCompany c = store.load(CrmCompany.class, ctx, CrmObject.COMPANY, CrmAction.UPDATE, id, "company");
        if (body.containsKey("ownerEmail")) ctx.require(CrmObject.COMPANY, CrmAction.ASSIGN);
        Map<String, Object> changes = store.patch(c, body, ctx.can(CrmObject.COMPANY, CrmAction.ASSIGN) ? COMPANY_FIELDS : without(COMPANY_FIELDS, "ownerEmail"));
        derive(c, ctx);
        if (c.getParentCompanyId() != null) {
            if (c.getParentCompanyId().equals(c.getId())) throw CrmException.invalid("A company can't be its own parent.");
            store.loadForLink(CrmCompany.class, ctx, CrmObject.COMPANY, c.getParentCompanyId(), "parent company");
        }
        CrmCompany saved = store.save(c, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "COMPANY", id, changes, null);
        return saved;
    }

    private void derive(CrmCompany c, CrmContext.Ctx ctx) {
        if (c.getName() == null || c.getName().isBlank()) throw CrmException.invalid("A company needs a name.");
        c.setName(c.getName().trim());
        custom.check(ctx, "COMPANY", c.getCustomFields());
        c.setNameKey(CrmNormalize.nameKey(c.getName()));
        if (c.getCurrency() != null && !CrmMoney.validCurrency(c.getCurrency())) throw CrmException.invalid("\"" + c.getCurrency() + "\" isn't a currency code.");
        LinkedHashSet<String> doms = new LinkedHashSet<>();
        String w = CrmNormalize.domain(c.getWebsite());
        if (w != null && !w.isBlank()) doms.add(w);
        if (c.getDomains() != null) for (String d : c.getDomains()) { String n = CrmNormalize.domain(d); if (n != null && !n.isBlank()) doms.add(n); }
        c.setDomains(new ArrayList<>(doms));
    }

    // ── contacts ─────────────────────────────────────────────────────────────
    public CrmStore.Page<CrmContact> contacts(CrmContext.Ctx ctx, String q, String companyId, boolean archived, int page, int size, String sort, boolean desc) {
        Criteria extra = companyId == null || companyId.isBlank() ? null : new Criteria().orOperator(Criteria.where("primaryCompanyId").is(companyId), Criteria.where("companyIds").is(companyId));
        return store.page(CrmContact.class, ctx, CrmObject.CONTACT, extra, q, List.of("displayName", "emails", "phones", "jobTitle"), archived, sort, desc, page, size);
    }

    public CrmContact contact(CrmContext.Ctx ctx, String id) { return store.load(CrmContact.class, ctx, CrmObject.CONTACT, CrmAction.READ, id, "contact"); }

    public List<CrmContact> similarContacts(CrmContext.Ctx ctx, List<String> emails, List<String> phoneKeys, String excludeId) {
        ctx.require(CrmObject.CONTACT, CrmAction.READ);
        List<Criteria> or = new ArrayList<>();
        if (emails != null && !emails.isEmpty()) or.add(Criteria.where("emails").in(emails));
        if (phoneKeys != null && !phoneKeys.isEmpty()) or.add(Criteria.where("phoneKeys").in(phoneKeys));
        if (or.isEmpty()) return List.of();
        Criteria base = Criteria.where("organizationId").is(ctx.org()).and("archived").is(false);
        List<CrmContact> out = new ArrayList<>(store.mongo().find(new Query(new Criteria().andOperator(base, new Criteria().orOperator(or.toArray(Criteria[]::new)))).limit(10), CrmContact.class));
        out.removeIf(c -> c.getId().equals(excludeId));
        return out;
    }

    public CrmContact createContact(CrmContext.Ctx ctx, Map<String, Object> body, boolean allowDuplicate) {
        ctx.require(CrmObject.CONTACT, CrmAction.CREATE);
        CrmContact c = store.create(CrmContact.class, body, CONTACT_FIELDS);
        derive(c, ctx);
        if (!allowDuplicate) {
            List<CrmContact> dup = similarContacts(ctx, c.getEmails(), c.getPhoneKeys(), null);
            if (!dup.isEmpty()) throw CrmException.conflict("POSSIBLE_DUPLICATE", "A contact with the same email or phone already exists.")
                    .with("matches", dup.stream().map(d -> Map.of("id", d.getId(), "name", String.valueOf(d.getDisplayName()))).toList());
        }
        CrmContact saved = store.insert(c, ctx, CrmObject.CONTACT);
        audit.record(ctx, "CREATE", "CONTACT", saved.getId(), Map.of("name", Arrays.asList(null, saved.getDisplayName())), null);
        return saved;
    }

    public CrmContact updateContact(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmContact c = store.load(CrmContact.class, ctx, CrmObject.CONTACT, CrmAction.UPDATE, id, "contact");
        if (body.containsKey("ownerEmail")) ctx.require(CrmObject.CONTACT, CrmAction.ASSIGN);
        Map<String, Object> changes = store.patch(c, body, ctx.can(CrmObject.CONTACT, CrmAction.ASSIGN) ? CONTACT_FIELDS : without(CONTACT_FIELDS, "ownerEmail"));
        derive(c, ctx);
        CrmContact saved = store.save(c, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "CONTACT", id, changes, null);
        return saved;
    }

    private void derive(CrmContact c, CrmContext.Ctx ctx) {
        String first = c.getFirstName() == null ? "" : c.getFirstName().trim(), last = c.getLastName() == null ? "" : c.getLastName().trim();
        if (first.isEmpty() && last.isEmpty()) throw CrmException.invalid("A contact needs a name.");
        custom.check(ctx, "CONTACT", c.getCustomFields());
        c.setFirstName(first); c.setLastName(last); c.setDisplayName((first + " " + last).trim());
        LinkedHashSet<String> emails = new LinkedHashSet<>();
        for (String e : c.getEmails() == null ? List.<String>of() : c.getEmails()) {
            String n = CrmNormalize.email(e);
            if (n == null || n.isBlank()) continue;
            if (!CrmNormalize.validEmail(n)) throw CrmException.invalid("\"" + e + "\" isn't a valid email address.");
            emails.add(n);
        }
        c.setEmails(new ArrayList<>(emails));
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        List<String> phones = new ArrayList<>();
        for (String p : c.getPhones() == null ? List.<String>of() : c.getPhones()) {
            if (p == null || p.isBlank()) continue;
            if (!CrmNormalize.validPhone(p)) throw CrmException.invalid("\"" + p + "\" isn't a valid phone number.");
            phones.add(p.trim()); keys.add(CrmNormalize.phoneKey(p));
        }
        c.setPhones(phones); c.setPhoneKeys(new ArrayList<>(keys));
        Set<String> companies = new LinkedHashSet<>(c.getCompanyIds() == null ? List.<String>of() : c.getCompanyIds());
        if (c.getPrimaryCompanyId() != null && !c.getPrimaryCompanyId().isBlank()) companies.add(c.getPrimaryCompanyId()); else c.setPrimaryCompanyId(null);
        for (String cid : companies) store.loadForLink(CrmCompany.class, ctx, CrmObject.COMPANY, cid, "company");
        c.setCompanyIds(new ArrayList<>(companies));
        if (c.getRelationshipStrength() != null && (c.getRelationshipStrength() < 1 || c.getRelationshipStrength() > 5)) throw CrmException.invalid("Relationship strength is 1 to 5.");
        if (c.isMarketingConsent() && c.getConsentAt() == null) c.setConsentAt(java.time.Instant.now());
    }

    // ── archive / restore (both kinds) ───────────────────────────────────────
    public <T extends CrmBase> T setArchived(CrmContext.Ctx ctx, Class<T> type, CrmObject obj, String id, boolean archive, String objectName) {
        T t = store.load(type, ctx, obj, archive ? CrmAction.DELETE : CrmAction.RESTORE, id, objectName.toLowerCase(Locale.ROOT));
        if (t.isArchived() == archive) return t;
        t.setArchived(archive); t.setArchivedAt(archive ? java.time.Instant.now() : null);
        T saved = store.save(t, ctx, null);
        audit.record(ctx, archive ? "ARCHIVE" : "RESTORE", objectName, id, Map.of("archived", Arrays.asList(!archive, archive)), null);
        return saved;
    }

    static Set<String> without(Set<String> s, String drop) { Set<String> c = new HashSet<>(s); c.remove(drop); return c; }
}
