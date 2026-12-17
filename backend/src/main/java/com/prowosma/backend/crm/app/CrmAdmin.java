package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import com.prowosma.backend.model.TeamMember;
import com.prowosma.backend.repository.TeamMemberRepository;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** CRM roles for people, record history, and the home-page summary. */
@Service
public class CrmAdmin {
    private final CrmStore store;
    private final CrmAudit audit;
    private final TeamMemberRepository members;

    public CrmAdmin(CrmStore store, CrmAudit audit, TeamMemberRepository members) { this.store = store; this.audit = audit; this.members = members; }

    public List<Map<String, Object>> members(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        Map<String, String> set = new HashMap<>();
        for (CrmMemberRole r : store.mongo().find(Query.query(Criteria.where("organizationId").is(ctx.org())), CrmMemberRole.class)) set.put(r.getEmail(), r.getRole());
        List<Map<String, Object>> out = new ArrayList<>();
        for (TeamMember m : members.findByOrganizationId(ctx.org())) {
            if (m.getEmail() == null) continue;
            String e = m.getEmail().toLowerCase(Locale.ROOT);
            boolean wsAdmin = "OWNER".equals(m.getRole()) || "ADMIN".equals(m.getRole());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("email", e); row.put("name", m.getName()); row.put("workspaceRole", m.getRole());
            row.put("crmRole", wsAdmin ? CrmRole.CRM_ADMIN.name() : set.getOrDefault(e, "VIEWER".equals(m.getRole()) ? CrmRole.READ_ONLY.name() : CrmRole.SALES_REP.name()));
            row.put("fixed", wsAdmin);
            out.add(row);
        }
        return out;
    }

    public Map<String, Object> setRole(CrmContext.Ctx ctx, String email, String role) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        String e = CrmNormalize.email(email);
        CrmRole parsed = CrmRole.parse(role, null);
        if (parsed == null) throw CrmException.invalid("Choose a valid CRM role.");
        TeamMember m = members.findAllByEmailAndOrganizationId(e, ctx.org()).stream().findFirst().orElseThrow(() -> CrmException.notFound("team member"));
        if ("OWNER".equals(m.getRole()) || "ADMIN".equals(m.getRole())) throw CrmException.conflict("FIXED_ROLE", "Workspace owners and admins always have full CRM access. Change their workspace role instead.");
        CrmMemberRole r = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(ctx.org()).and("email").is(e)), CrmMemberRole.class);
        String before = r == null ? null : r.getRole();
        if (r == null) { r = new CrmMemberRole(); r.setOrganizationId(ctx.org()); r.setEmail(e); }
        r.setRole(parsed.name()); r.setUpdatedBy(ctx.email()); r.setUpdatedAt(Instant.now());
        store.mongo().save(r);
        audit.record(ctx, "ROLE", "MEMBER", e, Map.of("crmRole", Arrays.asList(before, parsed.name())), null);
        return Map.of("email", e, "crmRole", parsed.name());
    }

    /** Change history of one record. The caller must be able to read the record. */
    public List<CrmAuditEvent> auditFor(CrmContext.Ctx ctx, String type, String id) {
        Map<String, Class<? extends CrmBase>> cls = Map.of("COMPANY", CrmCompany.class, "CONTACT", CrmContact.class, "LEAD", CrmLead.class, "DEAL", CrmDeal.class);
        Map<String, CrmObject> obj = Map.of("COMPANY", CrmObject.COMPANY, "CONTACT", CrmObject.CONTACT, "LEAD", CrmObject.LEAD, "DEAL", CrmObject.DEAL);
        if (!cls.containsKey(type)) throw CrmException.invalid("History is kept for companies, contacts, leads and deals.");
        store.load(cls.get(type), ctx, obj.get(type), CrmAction.READ, id, type.toLowerCase(Locale.ROOT));
        return store.mongo().find(new Query(Criteria.where("organizationId").is(ctx.org()).and("objectType").is(type).and("recordId").is(id)).with(Sort.by(Sort.Direction.DESC, "at")).limit(200), CrmAuditEvent.class);
    }

    /** Counts and open pipeline value for the CRM home page, from what this caller may read. */
    public Map<String, Object> summary(CrmContext.Ctx ctx) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (ctx.can(CrmObject.COMPANY, CrmAction.READ)) out.put("companies", store.page(CrmCompany.class, ctx, CrmObject.COMPANY, null, null, List.of(), false, null, true, 0, 1).total());
        if (ctx.can(CrmObject.CONTACT, CrmAction.READ)) out.put("contacts", store.page(CrmContact.class, ctx, CrmObject.CONTACT, null, null, List.of(), false, null, true, 0, 1).total());
        if (ctx.can(CrmObject.LEAD, CrmAction.READ)) {
            out.put("leads", store.page(CrmLead.class, ctx, CrmObject.LEAD, Criteria.where("status").nin("CONVERTED", "DISQUALIFIED"), null, List.of(), false, null, true, 0, 1).total());
            out.put("hotLeads", store.page(CrmLead.class, ctx, CrmObject.LEAD, Criteria.where("scoreCategory").is("HOT").and("status").nin("CONVERTED", "DISQUALIFIED"), null, List.of(), false, null, true, 0, 1).total());
        }
        if (ctx.can(CrmObject.DEAL, CrmAction.READ)) {
            CrmStore.Page<CrmDeal> open = store.page(CrmDeal.class, ctx, CrmObject.DEAL, Criteria.where("status").is("OPEN"), null, List.of(), false, null, true, 0, CrmStore.MAX_PAGE);
            Map<String, BigDecimal> total = new TreeMap<>(), weighted = new TreeMap<>();
            for (CrmDeal d : open.items()) if (d.getAmount() != null) {
                total.merge(d.getCurrency(), d.getAmount(), BigDecimal::add);
                weighted.merge(d.getCurrency(), CrmMoney.weighted(d.getAmount(), d.getProbability(), d.getCurrency()), BigDecimal::add);
            }
            out.put("openDeals", open.total()); out.put("openValueByCurrency", total); out.put("weightedValueByCurrency", weighted);
            out.put("openValueIsPartial", open.total() > open.items().size());
        }
        return out;
    }
}
