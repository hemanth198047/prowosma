package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Finds companies or contacts that look like the same one and merges a duplicate into the record to keep. Needs full update and delete
 * rights on that kind. Nothing is deleted: the duplicate is archived and points at the survivor, and everything that referred to it moves.
 * The steps are not one database transaction, so a merge that fails half way can be run again and finishes (every step is repeatable).
 */
@Service
public class CrmMerge {
    private static final int LIMIT = 2000;
    private final CrmStore store;
    private final CrmAudit audit;

    public CrmMerge(CrmStore store, CrmAudit audit) { this.store = store; this.audit = audit; }

    private void rights(CrmContext.Ctx ctx, CrmObject o) {
        ctx.require(o, CrmAction.UPDATE); ctx.require(o, CrmAction.DELETE);
        if (ctx.scope(o, CrmAction.UPDATE) != CrmScope.ALL || ctx.scope(o, CrmAction.DELETE) != CrmScope.ALL) throw CrmException.forbidden("Merging needs access to every " + o.name().toLowerCase(Locale.ROOT) + " record, not only your own.");
    }

    public List<List<Map<String, Object>>> duplicates(CrmContext.Ctx ctx, String kind) {
        boolean company = "companies".equals(kind);
        if ("leads".equals(kind)) return leadDuplicates(ctx);
        if (!company && !"contacts".equals(kind)) throw CrmException.invalid("Duplicates can be found for companies, contacts and leads.");
        rights(ctx, company ? CrmObject.COMPANY : CrmObject.CONTACT);
        List<DuplicateFinder.Item> items = new ArrayList<>();
        if (company) for (CrmCompany c : store.scan(CrmCompany.class, ctx, CrmObject.COMPANY, new Criteria(), LIMIT).items()) {
            List<String> keys = new ArrayList<>();
            if (c.getNameKey() != null && c.getNameKey().length() >= 3) keys.add("n:" + c.getNameKey());
            if (c.getDomains() != null) c.getDomains().stream().filter(d -> !CrmNormalize.isFreeMailDomain(d)).forEach(d -> keys.add("d:" + d));
            items.add(new DuplicateFinder.Item(c.getId(), c.getName(), keys));
        }
        else for (CrmContact c : store.scan(CrmContact.class, ctx, CrmObject.CONTACT, new Criteria(), LIMIT).items()) {
            List<String> keys = new ArrayList<>();
            if (c.getEmails() != null) c.getEmails().forEach(e -> keys.add("e:" + e));
            if (c.getPhoneKeys() != null) c.getPhoneKeys().forEach(k -> keys.add("p:" + k));
            items.add(new DuplicateFinder.Item(c.getId(), c.getDisplayName(), keys));
        }
        List<List<Map<String, Object>>> out = new ArrayList<>();
        for (List<DuplicateFinder.Item> g : DuplicateFinder.groups(items)) {
            if (out.size() >= 50) break;
            out.add(g.stream().map(i -> Map.<String, Object>of("id", i.id(), "label", String.valueOf(i.label()))).toList());
        }
        return out;
    }

    private List<List<Map<String, Object>>> leadDuplicates(CrmContext.Ctx ctx) {
        rights(ctx, CrmObject.LEAD);
        List<DuplicateFinder.Item> items = new ArrayList<>();
        for (CrmLead l : store.scan(CrmLead.class, ctx, CrmObject.LEAD, Criteria.where("status").ne("CONVERTED"), LIMIT).items()) {
            List<String> keys = new ArrayList<>();
            if (l.getEmail() != null) keys.add("e:" + l.getEmail());
            if (l.getPhoneKey() != null) keys.add("p:" + l.getPhoneKey());
            items.add(new DuplicateFinder.Item(l.getId(), l.getDisplayName(), keys));
        }
        List<List<Map<String, Object>>> out = new ArrayList<>();
        for (List<DuplicateFinder.Item> g : DuplicateFinder.groups(items)) { if (out.size() >= 50) break; out.add(g.stream().map(i -> Map.<String, Object>of("id", i.id(), "label", String.valueOf(i.label()))).toList()); }
        return out;
    }

    public Map<String, Object> mergeLeads(CrmContext.Ctx ctx, String survivorId, String duplicateId) {
        rights(ctx, CrmObject.LEAD);
        if (survivorId == null || survivorId.equals(duplicateId)) throw CrmException.invalid("Pick two different leads.");
        CrmLead s = store.load(CrmLead.class, ctx, CrmObject.LEAD, CrmAction.UPDATE, survivorId, "lead"), d = store.load(CrmLead.class, ctx, CrmObject.LEAD, CrmAction.UPDATE, duplicateId, "lead");
        if (d.getMergedInto() != null && d.getMergedInto().equals(s.getId())) return Map.of("merged", true, "alreadyMerged", true, "survivorId", s.getId());
        if (s.getMergedInto() != null) throw CrmException.conflict("SURVIVOR_MERGED", "That lead was itself merged into another. Pick the one it was merged into.");
        if (d.getMergedInto() != null) throw CrmException.conflict("ALREADY_MERGED", "That lead was already merged into another.");
        if ("CONVERTED".equals(s.getStatus()) || "CONVERTED".equals(d.getStatus())) throw CrmException.conflict("ALREADY_CONVERTED", "A converted lead already has a contact and deal, so it can't be merged. Merge the contacts instead.");
        fill(s, d, CrmLead::getEmail, (a, v) -> a.setEmail((String) v));
        fill(s, d, CrmLead::getPhone, (a, v) -> a.setPhone((String) v));
        fill(s, d, CrmLead::getPhoneKey, (a, v) -> a.setPhoneKey((String) v));
        fill(s, d, CrmLead::getJobTitle, (a, v) -> a.setJobTitle((String) v));
        fill(s, d, CrmLead::getCompanyName, (a, v) -> a.setCompanyName((String) v));
        fill(s, d, CrmLead::getWebsite, (a, v) -> a.setWebsite((String) v));
        fill(s, d, CrmLead::getCampaignId, (a, v) -> a.setCampaignId((String) v));
        fill(s, d, CrmLead::getIndustry, (a, v) -> a.setIndustry((String) v));
        fill(s, d, CrmLead::getCountry, (a, v) -> a.setCountry((String) v));
        mergeTags(s, d);
        d.getCustomFields().forEach((k, v) -> s.getCustomFields().putIfAbsent(k, v));
        store.save(s, ctx, null);
        long moved = relinkActivities(ctx.org(), "LEAD", d.getId(), s.getId());
        d.setArchived(true); d.setArchivedAt(Instant.now()); d.setMergedInto(s.getId());
        store.save(d, ctx, null);
        audit.record(ctx, "MERGE", "LEAD", s.getId(), Map.of("mergedFrom", Arrays.asList(null, d.getId()), "recordsMoved", Arrays.asList(null, moved)), null);
        return Map.of("merged", true, "survivorId", s.getId(), "recordsMoved", moved);
    }

    public Map<String, Object> mergeDeals(CrmContext.Ctx ctx, String survivorId, String duplicateId) {
        rights(ctx, CrmObject.DEAL);
        if (survivorId == null || survivorId.equals(duplicateId)) throw CrmException.invalid("Pick two different deals.");
        CrmDeal s = store.load(CrmDeal.class, ctx, CrmObject.DEAL, CrmAction.UPDATE, survivorId, "deal"), d = store.load(CrmDeal.class, ctx, CrmObject.DEAL, CrmAction.UPDATE, duplicateId, "deal");
        if (d.getMergedInto() != null && d.getMergedInto().equals(s.getId())) return Map.of("merged", true, "alreadyMerged", true, "survivorId", s.getId());
        if (s.getMergedInto() != null) throw CrmException.conflict("SURVIVOR_MERGED", "That deal was itself merged into another. Pick the one it was merged into.");
        if (d.getMergedInto() != null) throw CrmException.conflict("ALREADY_MERGED", "That deal was already merged into another.");
        if (!"OPEN".equals(s.getStatus()) || !"OPEN".equals(d.getStatus())) throw CrmException.conflict("DEAL_CLOSED", "Only open deals can be merged. Reopen a closed deal first.");
        if (s.getCompanyId() != null && d.getCompanyId() != null && !s.getCompanyId().equals(d.getCompanyId())) throw CrmException.conflict("DIFFERENT_COMPANY", "These deals belong to different companies. Merge the companies first if they are the same one.");
        fill(s, d, CrmDeal::getCompanyId, (a, v) -> a.setCompanyId((String) v));
        fill(s, d, CrmDeal::getNextStep, (a, v) -> a.setNextStep((String) v));
        fill(s, d, CrmDeal::getDescription, (a, v) -> a.setDescription((String) v));
        fill(s, d, CrmDeal::getSource, (a, v) -> a.setSource((String) v));
        fill(s, d, CrmDeal::getLeadId, (a, v) -> a.setLeadId((String) v));
        fill(s, d, CrmDeal::getProjectId, (a, v) -> a.setProjectId((String) v));
        s.setContactIds(union(s.getContactIds(), d.getContactIds())); s.setCompetitors(union(s.getCompetitors(), d.getCompetitors())); s.setRisks(union(s.getRisks(), d.getRisks()));
        mergeTags(s, d);
        d.getCustomFields().forEach((k, v) -> s.getCustomFields().putIfAbsent(k, v));
        store.save(s, ctx, null);
        String org = ctx.org();
        long moved = 0;
        for (Class<?> c : List.of(CrmQuote.class, CrmContract.class, CrmTicket.class)) moved += store.mongo().updateMulti(Query.query(Criteria.where("organizationId").is(org).and("dealId").is(d.getId())), new Update().set("dealId", s.getId()), c).getModifiedCount();
        moved += relinkActivities(org, "DEAL", d.getId(), s.getId());
        d.setArchived(true); d.setArchivedAt(Instant.now()); d.setMergedInto(s.getId());
        store.save(d, ctx, null);
        audit.record(ctx, "MERGE", "DEAL", s.getId(), Map.of("mergedFrom", Arrays.asList(null, d.getId()), "recordsMoved", Arrays.asList(null, moved)), null);
        return Map.of("merged", true, "survivorId", s.getId(), "recordsMoved", moved);
    }

    private static <T> void fill(T survivor, T dup, java.util.function.Function<T, Object> get, java.util.function.BiConsumer<T, Object> set) {
        Object v = get.apply(survivor);
        if (v == null || (v instanceof String s && s.isBlank())) { Object d = get.apply(dup); if (d != null) set.accept(survivor, d); }
    }

    public Map<String, Object> mergeCompanies(CrmContext.Ctx ctx, String survivorId, String duplicateId) {
        rights(ctx, CrmObject.COMPANY);
        if (survivorId == null || survivorId.equals(duplicateId)) throw CrmException.invalid("Pick two different companies.");
        CrmCompany s = store.load(CrmCompany.class, ctx, CrmObject.COMPANY, CrmAction.UPDATE, survivorId, "company"), d = store.load(CrmCompany.class, ctx, CrmObject.COMPANY, CrmAction.UPDATE, duplicateId, "company");
        if (d.getMergedInto() != null && d.getMergedInto().equals(s.getId())) return Map.of("merged", true, "alreadyMerged", true, "survivorId", s.getId());
        if (s.getMergedInto() != null) throw CrmException.conflict("SURVIVOR_MERGED", "That company was itself merged into another. Pick the one it was merged into.");
        if (d.getMergedInto() != null) throw CrmException.conflict("ALREADY_MERGED", "That company was already merged into another.");
        if (s.getId().equals(d.getParentCompanyId()) || d.getId().equals(s.getParentCompanyId())) throw CrmException.conflict("PARENT_CHILD", "One of these is the other's parent company. Change the parent first, then merge.");
        fill(s, d, CrmCompany::getIndustry, (a, v) -> a.setIndustry((String) v));
        fill(s, d, CrmCompany::getWebsite, (a, v) -> a.setWebsite((String) v));
        fill(s, d, CrmCompany::getPhone, (a, v) -> a.setPhone((String) v));
        fill(s, d, CrmCompany::getTerritory, (a, v) -> a.setTerritory((String) v));
        fill(s, d, CrmCompany::getDescription, (a, v) -> a.setDescription((String) v));
        fill(s, d, CrmCompany::getTaxId, (a, v) -> a.setTaxId((String) v));
        if ("CUSTOMER".equals(d.getType())) s.setType("CUSTOMER");
        LinkedHashSet<String> doms = new LinkedHashSet<>(s.getDomains() == null ? List.of() : s.getDomains()); if (d.getDomains() != null) doms.addAll(d.getDomains());
        s.setDomains(new ArrayList<>(doms));
        mergeTags(s, d);
        d.getCustomFields().forEach((k, v) -> s.getCustomFields().putIfAbsent(k, v));
        store.save(s, ctx, null);

        String org = ctx.org();
        Query q = Query.query(Criteria.where("organizationId").is(org).and("companyId").is(d.getId()));
        Update toS = new Update().set("companyId", s.getId());
        long moved = 0;
        for (Class<?> c : List.of(CrmDeal.class, CrmQuote.class, CrmContract.class, CrmTicket.class)) moved += store.mongo().updateMulti(q, toS, c).getModifiedCount();
        // contacts: swap the company in the list and the primary pointer
        for (CrmContact c : store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("companyIds").is(d.getId())), CrmContact.class)) {
            LinkedHashSet<String> ids = new LinkedHashSet<>(c.getCompanyIds()); ids.remove(d.getId()); ids.add(s.getId());
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(c.getId()).and("organizationId").is(org)), new Update().set("companyIds", new ArrayList<>(ids)).set("primaryCompanyId", d.getId().equals(c.getPrimaryCompanyId()) ? s.getId() : c.getPrimaryCompanyId()), CrmContact.class);
            moved++;
        }
        moved += store.mongo().updateMulti(Query.query(Criteria.where("organizationId").is(org).and("parentCompanyId").is(d.getId())), new Update().set("parentCompanyId", s.getId()), CrmCompany.class).getModifiedCount();
        moved += relinkActivities(org, "COMPANY", d.getId(), s.getId());
        d.setArchived(true); d.setArchivedAt(Instant.now()); d.setMergedInto(s.getId());
        store.save(d, ctx, null);
        audit.record(ctx, "MERGE", "COMPANY", s.getId(), Map.of("mergedFrom", Arrays.asList(null, d.getId()), "recordsMoved", Arrays.asList(null, moved)), null);
        return Map.of("merged", true, "survivorId", s.getId(), "recordsMoved", moved);
    }

    public Map<String, Object> mergeContacts(CrmContext.Ctx ctx, String survivorId, String duplicateId) {
        rights(ctx, CrmObject.CONTACT);
        if (survivorId == null || survivorId.equals(duplicateId)) throw CrmException.invalid("Pick two different contacts.");
        CrmContact s = store.load(CrmContact.class, ctx, CrmObject.CONTACT, CrmAction.UPDATE, survivorId, "contact"), d = store.load(CrmContact.class, ctx, CrmObject.CONTACT, CrmAction.UPDATE, duplicateId, "contact");
        if (d.getMergedInto() != null && d.getMergedInto().equals(s.getId())) return Map.of("merged", true, "alreadyMerged", true, "survivorId", s.getId());
        if (s.getMergedInto() != null) throw CrmException.conflict("SURVIVOR_MERGED", "That contact was itself merged into another. Pick the one it was merged into.");
        if (d.getMergedInto() != null) throw CrmException.conflict("ALREADY_MERGED", "That contact was already merged into another.");
        fill(s, d, CrmContact::getJobTitle, (a, v) -> a.setJobTitle((String) v));
        fill(s, d, CrmContact::getDepartment, (a, v) -> a.setDepartment((String) v));
        fill(s, d, CrmContact::getCity, (a, v) -> a.setCity((String) v));
        fill(s, d, CrmContact::getCountry, (a, v) -> a.setCountry((String) v));
        fill(s, d, CrmContact::getPrimaryCompanyId, (a, v) -> a.setPrimaryCompanyId((String) v));
        s.setEmails(union(s.getEmails(), d.getEmails())); s.setPhones(union(s.getPhones(), d.getPhones())); s.setPhoneKeys(union(s.getPhoneKeys(), d.getPhoneKeys()));
        s.setCompanyIds(union(s.getCompanyIds(), d.getCompanyIds()));
        // consent is never inherited: a person's marketing consent belongs to the record they gave it on
        mergeTags(s, d);
        d.getCustomFields().forEach((k, v) -> s.getCustomFields().putIfAbsent(k, v));
        store.save(s, ctx, null);

        String org = ctx.org();
        long moved = 0;
        for (Class<?> c : List.of(CrmQuote.class, CrmTicket.class)) moved += store.mongo().updateMulti(Query.query(Criteria.where("organizationId").is(org).and("contactId").is(d.getId())), new Update().set("contactId", s.getId()), c).getModifiedCount();
        for (CrmDeal deal : store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("contactIds").is(d.getId())), CrmDeal.class)) {
            LinkedHashSet<String> ids = new LinkedHashSet<>(deal.getContactIds()); ids.remove(d.getId()); ids.add(s.getId());
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(deal.getId()).and("organizationId").is(org)), new Update().set("contactIds", new ArrayList<>(ids)), CrmDeal.class);
            moved++;
        }
        moved += relinkActivities(org, "CONTACT", d.getId(), s.getId());
        d.setArchived(true); d.setArchivedAt(Instant.now()); d.setMergedInto(s.getId());
        store.save(d, ctx, null);
        audit.record(ctx, "MERGE", "CONTACT", s.getId(), Map.of("mergedFrom", Arrays.asList(null, d.getId()), "recordsMoved", Arrays.asList(null, moved)), null);
        return Map.of("merged", true, "survivorId", s.getId(), "recordsMoved", moved);
    }

    private long relinkActivities(String org, String type, String from, String to) {
        long n = 0;
        for (CrmActivity a : store.mongo().find(Query.query(Criteria.where("organizationId").is(org).and("links").is(type + ":" + from)), CrmActivity.class)) {
            LinkedHashSet<String> links = new LinkedHashSet<>(a.getLinks()); links.remove(type + ":" + from); links.add(type + ":" + to);
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(a.getId()).and("organizationId").is(org)), new Update().set("links", new ArrayList<>(links)), CrmActivity.class);
            n++;
        }
        return n;
    }

    private static List<String> union(List<String> a, List<String> b) { LinkedHashSet<String> u = new LinkedHashSet<>(a == null ? List.of() : a); if (b != null) u.addAll(b); return new ArrayList<>(u); }
    private static void mergeTags(CrmBase s, CrmBase d) { s.setTags(union(s.getTags(), d.getTags())); }
}
