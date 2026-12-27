package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.CrmTerritory;
import com.prowosma.backend.repository.TeamMemberRepository;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.util.*;

/** Territories: admin-managed rules that give a new lead to the next person in the matching territory. */
@Service
public class CrmTerritories {
    static final Set<String> FIELDS = Set.of("name", "priority", "active", "countries", "industries", "owners");
    private final CrmStore store;
    private final CrmAudit audit;
    private final TeamMemberRepository members;

    public CrmTerritories(CrmStore store, CrmAudit audit, TeamMemberRepository members) { this.store = store; this.audit = audit; this.members = members; }

    private CrmContext membership;
    @org.springframework.beans.factory.annotation.Autowired(required = false) public void setMembership(CrmContext c) { this.membership = c; }
    /** A workspace member: a team-member row, or the workspace owner (who needs no row). */
    private boolean isMember(String org, String email) { return membership != null ? membership.isMember(org, email) : !members.findAllByEmailAndOrganizationId(email, org).isEmpty(); }

    public List<CrmTerritory> list(CrmContext.Ctx ctx) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        return store.mongo().find(new Query(Criteria.where("organizationId").is(ctx.org()).and("archived").is(false)).with(Sort.by("priority", "name")).limit(200), CrmTerritory.class);
    }

    private void check(CrmContext.Ctx ctx, CrmTerritory t) {
        t.setOwners(new ArrayList<>(new LinkedHashSet<>(t.getOwners().stream().map(CrmNormalize::email).filter(e -> e != null && !e.isBlank()).toList())));
        List<String> p = TerritoryRules.problems(t.getName(), t.getPriority(), t.getOwners());
        if (!p.isEmpty()) throw CrmException.invalid(String.join(" ", p));
        t.setName(t.getName().trim());
        for (String o : t.getOwners()) if (!isMember(ctx.org(), o)) throw CrmException.invalid(o + " isn't a member of this workspace.");
        t.setCountries(clean(t.getCountries())); t.setIndustries(clean(t.getIndustries()));
    }
    private static List<String> clean(List<String> l) { return l == null ? new ArrayList<>() : new ArrayList<>(new LinkedHashSet<>(l.stream().filter(s -> s != null && !s.isBlank()).map(String::trim).toList())); }

    public CrmTerritory create(CrmContext.Ctx ctx, Map<String, Object> body) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        CrmTerritory t = store.create(CrmTerritory.class, body, FIELDS);
        check(ctx, t);
        CrmTerritory saved = store.insert(t, ctx, CrmObject.SETTINGS);
        audit.record(ctx, "CREATE", "TERRITORY", saved.getId(), Map.of("name", Arrays.asList(null, saved.getName())), null);
        return saved;
    }

    public CrmTerritory update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        CrmTerritory t = store.load(CrmTerritory.class, ctx, CrmObject.SETTINGS, CrmAction.CONFIGURE, id, "territory");
        Map<String, Object> changes = store.patch(t, body, FIELDS);
        check(ctx, t);
        CrmTerritory saved = store.save(t, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "TERRITORY", id, changes, null);
        return saved;
    }

    public void remove(CrmContext.Ctx ctx, String id) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        CrmTerritory t = store.load(CrmTerritory.class, ctx, CrmObject.SETTINGS, CrmAction.CONFIGURE, id, "territory");
        t.setArchived(true); t.setActive(false); t.setArchivedAt(java.time.Instant.now());
        store.save(t, ctx, null);
        audit.record(ctx, "ARCHIVE", "TERRITORY", id, Map.of("archived", Arrays.asList(false, true)), null);
    }

    /** Which territory a lead from this country and industry falls in, for the preview on the setup page. */
    public Optional<CrmTerritory> matchFor(CrmContext.Ctx ctx, String country, String industry) {
        List<CrmTerritory> all = store.mongo().find(new Query(Criteria.where("organizationId").is(ctx.org()).and("active").is(true).and("archived").is(false)).limit(200), CrmTerritory.class);
        Map<String, CrmTerritory> byId = new HashMap<>(); all.forEach(t -> byId.put(t.getId(), t));
        return TerritoryRules.match(all.stream().map(t -> new TerritoryRules.Territory(t.getId(), t.getName(), t.getPriority(), t.getCountries(), t.getIndustries(), t.getOwners(), t.getCursor())).toList(), country, industry).map(m -> byId.get(m.id()));
    }

    public Map<String, Object> preview(CrmContext.Ctx ctx, String country, String industry) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        return matchFor(ctx, country, industry).<Map<String, Object>>map(t -> Map.of("matched", true, "territory", t.getName(), "nextOwner", TerritoryRules.ownerAt(new TerritoryRules.Territory(t.getId(), t.getName(), t.getPriority(), t.getCountries(), t.getIndustries(), t.getOwners(), t.getCursor()))))
                .orElse(Map.of("matched", false));
    }

    /** Owner for a new lead, advancing the territory's turn. Empty when no territory applies. Never throws: a failure here must not stop a lead being created. */
    public Optional<String> nextOwner(CrmContext.Ctx ctx, String country, String industry) {
        try {
            Optional<CrmTerritory> t = matchFor(ctx, country, industry);
            if (t.isEmpty()) return Optional.empty();
            CrmTerritory m = t.get();
            String owner = TerritoryRules.ownerAt(new TerritoryRules.Territory(m.getId(), m.getName(), m.getPriority(), m.getCountries(), m.getIndustries(), m.getOwners(), m.getCursor()));
            store.mongo().updateFirst(Query.query(Criteria.where("_id").is(m.getId()).and("organizationId").is(ctx.org())), new Update().inc("cursor", 1), CrmTerritory.class);
            return Optional.of(owner);
        } catch (RuntimeException e) { return Optional.empty(); }
    }
}
