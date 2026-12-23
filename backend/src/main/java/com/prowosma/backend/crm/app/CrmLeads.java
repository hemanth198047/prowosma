package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

@Service
public class CrmLeads {
    static final Set<String> FIELDS = Set.of("firstName", "lastName", "email", "phone", "jobTitle", "companyName", "website", "industry", "country", "source", "campaignId", "budget", "currency", "notes", "tags", "customFields", "utm", "ownerEmail");
    static final Set<String> STATUSES = Set.of("NEW", "ASSIGNED", "CONTACTED", "WORKING", "QUALIFIED", "NURTURING", "DISQUALIFIED", "CONVERTED", "REOPENED");

    private final CrmStore store;
    private final CrmAudit audit;
    private final CrmParties parties;
    private final CrmPipelines pipelines;
    private final CrmDeals deals;
    private final CrmAutomation automation;
    private final CrmCustomFields custom;
    private final CrmTerritories territories;

    public CrmLeads(CrmStore store, CrmAudit audit, CrmParties parties, CrmPipelines pipelines, CrmDeals deals, CrmAutomation automation, CrmCustomFields custom, CrmTerritories territories) {
        this.territories = territories; this.custom = custom; this.store = store; this.audit = audit; this.parties = parties; this.pipelines = pipelines; this.deals = deals; this.automation = automation;
    }

    public CrmStore.Page<CrmLead> list(CrmContext.Ctx ctx, String q, String status, String category, boolean archived, int page, int size, String sort, boolean desc) {
        List<Criteria> parts = new ArrayList<>();
        if (status != null && !status.isBlank()) parts.add(Criteria.where("status").is(status));
        if (category != null && !category.isBlank()) parts.add(Criteria.where("scoreCategory").is(category));
        return store.page(CrmLead.class, ctx, CrmObject.LEAD, CrmStore.and(parts.toArray(Criteria[]::new)), q, List.of("displayName", "email", "companyName", "phone"), archived, sort, desc, page, size);
    }

    public CrmLead get(CrmContext.Ctx ctx, String id) { return store.load(CrmLead.class, ctx, CrmObject.LEAD, CrmAction.READ, id, "lead"); }

    public CrmLead create(CrmContext.Ctx ctx, Map<String, Object> body, boolean allowDuplicate) {
        ctx.require(CrmObject.LEAD, CrmAction.CREATE);
        CrmLead l = store.create(CrmLead.class, body, ctx.can(CrmObject.LEAD, CrmAction.ASSIGN) ? FIELDS : CrmParties.without(FIELDS, "ownerEmail"));
        derive(l);
        custom.check(ctx, "LEAD", l.getCustomFields());
        if (!allowDuplicate) {
            List<Criteria> or = new ArrayList<>();
            if (l.getEmail() != null) or.add(Criteria.where("email").is(l.getEmail()));
            if (l.getPhoneKey() != null) or.add(Criteria.where("phoneKey").is(l.getPhoneKey()));
            if (!or.isEmpty()) {
                // duplicate check looks across the whole workspace on purpose (a rep must learn the lead exists), but reveals only that and the name
                List<CrmLead> dup = store.mongo().find(new Query(new Criteria().andOperator(Criteria.where("organizationId").is(ctx.org()).and("archived").is(false), new Criteria().orOperator(or.toArray(Criteria[]::new)))).limit(5), CrmLead.class);
                if (!dup.isEmpty()) throw CrmException.conflict("POSSIBLE_DUPLICATE", "A lead with the same email or phone already exists.").with("count", dup.size());
            }
        }
        // a lead nobody was named for goes to the next person in its territory, when one matches (people who may only own their own leads keep what they create)
        if ((l.getOwnerEmail() == null || l.getOwnerEmail().isBlank()) && !body.containsKey("ownerEmail") && ctx.scope(CrmObject.LEAD, CrmAction.UPDATE) == CrmScope.ALL)
            territories.nextOwner(ctx, l.getCountry(), l.getIndustry()).ifPresent(l::setOwnerEmail);
        l.setStatus(l.getOwnerEmail() != null && !l.getOwnerEmail().equalsIgnoreCase(ctx.email()) ? "ASSIGNED" : "NEW");
        score(ctx, l);
        CrmLead saved = store.insert(l, ctx, CrmObject.LEAD);
        audit.record(ctx, "CREATE", "LEAD", saved.getId(), Map.of("name", Arrays.asList(null, saved.getDisplayName()), "source", Arrays.asList(null, saved.getSource())), null);
        automation.fire(ctx, "LEAD_CREATED", "LEAD", saved.getId(), saved);
        return saved;
    }

    public CrmLead update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmLead l = store.load(CrmLead.class, ctx, CrmObject.LEAD, CrmAction.UPDATE, id, "lead");
        if ("CONVERTED".equals(l.getStatus())) throw CrmException.conflict("ALREADY_CONVERTED", "This lead was already converted. Open the contact or deal instead.");
        if (body.containsKey("ownerEmail")) ctx.require(CrmObject.LEAD, CrmAction.ASSIGN);
        Map<String, Object> changes = store.patch(l, body, ctx.can(CrmObject.LEAD, CrmAction.ASSIGN) ? FIELDS : CrmParties.without(FIELDS, "ownerEmail"));
        derive(l);
        custom.check(ctx, "LEAD", l.getCustomFields());
        score(ctx, l);
        CrmLead saved = store.save(l, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "LEAD", id, changes, null);
        return saved;
    }

    /** Moves a lead through its status. Disqualifying needs a reason; converting goes through {@link #convert}. */
    public CrmLead setStatus(CrmContext.Ctx ctx, String id, String status, String reason) {
        CrmLead l = store.load(CrmLead.class, ctx, CrmObject.LEAD, CrmAction.UPDATE, id, "lead");
        if (status == null || !STATUSES.contains(status) || "CONVERTED".equals(status)) throw CrmException.invalid("Choose a valid lead status. To convert a lead, use Convert.");
        if ("CONVERTED".equals(l.getStatus())) throw CrmException.conflict("ALREADY_CONVERTED", "This lead was already converted.");
        if ("DISQUALIFIED".equals(status) && (reason == null || reason.isBlank())) throw CrmException.invalid("Say why this lead is disqualified.");
        String before = l.getStatus();
        l.setStatus(status);
        l.setDisqualifiedReason("DISQUALIFIED".equals(status) ? reason.trim() : null);
        if ("CONTACTED".equals(status) && l.getFirstResponseAt() == null) l.setFirstResponseAt(Instant.now());
        CrmLead saved = store.save(l, ctx, null);
        audit.record(ctx, "STATUS", "LEAD", id, Map.of("status", Arrays.asList(before, status)), reason);
        return saved;
    }

    public CrmLead assign(CrmContext.Ctx ctx, String id, String ownerEmail) {
        ctx.require(CrmObject.LEAD, CrmAction.ASSIGN);
        CrmLead l = store.load(CrmLead.class, ctx, CrmObject.LEAD, CrmAction.READ, id, "lead");
        String owner = CrmNormalize.email(ownerEmail);
        if (owner == null || owner.isBlank()) throw CrmException.invalid("Choose who should own this lead.");
        String before = l.getOwnerEmail();
        l.setOwnerEmail(owner); l.setAssignedAt(Instant.now());
        if ("NEW".equals(l.getStatus())) l.setStatus("ASSIGNED");
        CrmLead saved = store.save(l, ctx, null);
        audit.record(ctx, "ASSIGN", "LEAD", id, Map.of("ownerEmail", Arrays.asList(before, owner)), null);
        return saved;
    }

    /**
     * Turns a lead into a company, a contact and (optionally) a deal. If the company or contact already exists, it is reused when the caller
     * names it, so nothing is duplicated. Converting twice is refused.
     */
    public Map<String, Object> convert(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmLead l = store.load(CrmLead.class, ctx, CrmObject.LEAD, CrmAction.UPDATE, id, "lead");
        if ("CONVERTED".equals(l.getStatus())) throw CrmException.conflict("ALREADY_CONVERTED", "This lead was already converted.");
        if ("DISQUALIFIED".equals(l.getStatus())) throw CrmException.conflict("DISQUALIFIED", "Reopen this disqualified lead before converting it.");
        ctx.require(CrmObject.CONTACT, CrmAction.CREATE);

        String companyId = body.get("companyId") instanceof String s && !s.isBlank() ? s : null;
        CrmCompany company = null;
        if (companyId != null) company = parties.company(ctx, companyId);
        else if (l.getCompanyName() != null && !l.getCompanyName().isBlank()) {
            ctx.require(CrmObject.COMPANY, CrmAction.CREATE);
            List<CrmCompany> same = parties.similarCompanies(ctx, l.getCompanyName(), l.getWebsite(), null);
            if (!same.isEmpty() && !Boolean.TRUE.equals(body.get("createNewCompany")))
                throw CrmException.conflict("POSSIBLE_DUPLICATE", "A company like \"" + l.getCompanyName() + "\" already exists. Pick it, or confirm a new company.")
                        .with("matches", same.stream().map(d -> Map.of("id", d.getId(), "name", d.getName())).toList());
            Map<String, Object> cb = new LinkedHashMap<>();
            cb.put("name", l.getCompanyName()); cb.put("website", l.getWebsite()); cb.put("industry", l.getIndustry()); cb.put("type", "PROSPECT");
            company = parties.createCompany(ctx, cb, true);
        }
        String contactId = body.get("contactId") instanceof String s && !s.isBlank() ? s : null;
        CrmContact contact;
        if (contactId != null) contact = parties.contact(ctx, contactId);
        else {
            Map<String, Object> kb = new LinkedHashMap<>();
            kb.put("firstName", l.getFirstName()); kb.put("lastName", l.getLastName());
            kb.put("emails", l.getEmail() == null ? List.of() : List.of(l.getEmail()));
            kb.put("phones", l.getPhone() == null ? List.of() : List.of(l.getPhone()));
            kb.put("jobTitle", l.getJobTitle()); kb.put("country", l.getCountry());
            if (company != null) kb.put("primaryCompanyId", company.getId());
            kb.put("ownerEmail", l.getOwnerEmail());
            if (l.isMarketingConsent()) { kb.put("marketingConsent", true); kb.put("consentSource", l.getConsentSource()); }
            contact = parties.createContact(ctx, kb, Boolean.TRUE.equals(body.get("allowDuplicateContact")));
            contact.setLeadId(l.getId()); contact.setLifecycleStage("OPPORTUNITY");
            if (l.isMarketingConsent() && l.getConsentAt() != null) contact.setConsentAt(l.getConsentAt());
            contact = store.save(contact, ctx, null);
        }
        CrmDeal deal = null;
        if (body.get("deal") instanceof Map<?, ?> dm) {
            @SuppressWarnings("unchecked") Map<String, Object> db = new LinkedHashMap<>((Map<String, Object>) dm);
            if (company != null) db.put("companyId", company.getId());
            db.put("contactIds", List.of(contact.getId()));
            db.put("leadId", l.getId());
            db.putIfAbsent("source", l.getSource());
            db.putIfAbsent("ownerEmail", l.getOwnerEmail());
            deal = deals.create(ctx, db);
        }
        l.setStatus("CONVERTED"); l.setConvertedAt(Instant.now());
        l.setConvertedCompanyId(company == null ? null : company.getId());
        l.setConvertedContactId(contact.getId());
        l.setConvertedDealId(deal == null ? null : deal.getId());
        store.save(l, ctx, null);
        Map<String, Object> ch = new LinkedHashMap<>();
        ch.put("status", Arrays.asList("QUALIFIED", "CONVERTED")); ch.put("contactId", contact.getId());
        if (company != null) ch.put("companyId", company.getId());
        if (deal != null) ch.put("dealId", deal.getId());
        audit.record(ctx, "CONVERT", "LEAD", id, ch, null);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("lead", l); out.put("company", company); out.put("contact", contact); out.put("deal", deal);
        return out;
    }

    private void derive(CrmLead l) {
        String first = l.getFirstName() == null ? "" : l.getFirstName().trim(), last = l.getLastName() == null ? "" : l.getLastName().trim();
        if (first.isEmpty() && last.isEmpty() && (l.getCompanyName() == null || l.getCompanyName().isBlank())) throw CrmException.invalid("A lead needs a name or a company.");
        l.setFirstName(first); l.setLastName(last);
        l.setDisplayName((first + " " + last).trim().isEmpty() ? l.getCompanyName().trim() : (first + " " + last).trim());
        if (l.getEmail() != null && !l.getEmail().isBlank()) {
            String e = CrmNormalize.email(l.getEmail());
            if (!CrmNormalize.validEmail(e)) throw CrmException.invalid("\"" + l.getEmail() + "\" isn't a valid email address.");
            l.setEmail(e);
        } else l.setEmail(null);
        if (l.getPhone() != null && !l.getPhone().isBlank()) {
            if (!CrmNormalize.validPhone(l.getPhone())) throw CrmException.invalid("\"" + l.getPhone() + "\" isn't a valid phone number.");
            l.setPhoneKey(CrmNormalize.phoneKey(l.getPhone()));
        } else { l.setPhone(null); l.setPhoneKey(null); }
        if (l.getEmail() == null && l.getPhone() == null) throw CrmException.invalid("Give an email or a phone number so the lead can be reached.");
        l.setDomain(CrmNormalize.domain(l.getWebsite() != null && !l.getWebsite().isBlank() ? l.getWebsite() : l.getEmail()));
        if (l.getCurrency() != null && !CrmMoney.validCurrency(l.getCurrency())) throw CrmException.invalid("\"" + l.getCurrency() + "\" isn't a currency code.");
    }

    /** Scores the lead with the workspace's rules and keeps the reasons, so a person can see why a lead is hot. */
    void score(CrmContext.Ctx ctx, CrmLead l) {
        Map<String, Object> facts = new HashMap<>();
        facts.put("jobTitle", l.getJobTitle()); facts.put("phone", l.getPhone()); facts.put("companyName", l.getCompanyName());
        facts.put("source", l.getSource()); facts.put("industry", l.getIndustry()); facts.put("country", l.getCountry());
        facts.put("budget", l.getBudget() == null ? null : l.getBudget().doubleValue());
        facts.put("emailFreeMail", l.getDomain() != null && l.getEmail() != null && CrmNormalize.isFreeMailDomain(CrmNormalize.domain(l.getEmail())) ? "true" : "false");
        LeadScoring.Result r = LeadScoring.score(LeadScoring.defaultModel(), facts);
        l.setScore(r.score()); l.setScoreCategory(r.category()); l.setScoreModelVersion(LeadScoring.defaultModel().version());
        l.setScoreExplanation(r.explanation().stream().map(h -> Map.<String, Object>of("label", h.label(), "points", h.points())).toList());
    }
}
