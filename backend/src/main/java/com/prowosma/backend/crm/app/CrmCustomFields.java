package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.CrmFieldDefs;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/** Workspace-defined extra fields on companies, contacts, leads and deals: definitions (admin) and the check every write goes through. */
@Service
public class CrmCustomFields {
    public static final Set<String> KINDS = Set.of("COMPANY", "CONTACT", "LEAD", "DEAL");
    private final CrmStore store;
    private final CrmAudit audit;

    public CrmCustomFields(CrmStore store, CrmAudit audit) { this.store = store; this.audit = audit; }

    private CrmFieldDefs doc(String org) { return store.mongo().findOne(Query.query(Criteria.where("organizationId").is(org)), CrmFieldDefs.class); }

    private static List<CustomFieldRules.Def> rules(List<CrmFieldDefs.Def> l) {
        return l == null ? List.of() : l.stream().map(d -> new CustomFieldRules.Def(d.getKey(), d.getLabel(), d.getType(), d.isRequired(), d.getOptions())).toList();
    }

    /** Every signed-in CRM user may read the definitions (the forms need them). */
    public Map<String, List<CrmFieldDefs.Def>> all(CrmContext.Ctx ctx) {
        CrmFieldDefs d = doc(ctx.org());
        Map<String, List<CrmFieldDefs.Def>> out = new LinkedHashMap<>();
        for (String k : List.of("COMPANY", "CONTACT", "LEAD", "DEAL")) out.put(k, d == null || d.getByKind().get(k) == null ? List.of() : d.getByKind().get(k));
        return out;
    }

    public List<CrmFieldDefs.Def> save(CrmContext.Ctx ctx, String kind, List<Map<String, Object>> body) {
        ctx.require(CrmObject.SETTINGS, CrmAction.CONFIGURE);
        if (!KINDS.contains(kind)) throw CrmException.invalid("Custom fields are available for companies, contacts, leads and deals.");
        List<CrmFieldDefs.Def> defs = new ArrayList<>();
        for (Map<String, Object> m : body == null ? List.<Map<String, Object>>of() : body) {
            CrmFieldDefs.Def d = new CrmFieldDefs.Def();
            d.setKey(m.get("key") == null ? null : String.valueOf(m.get("key")).trim());
            d.setLabel(m.get("label") == null ? null : String.valueOf(m.get("label")).trim());
            d.setType(m.get("type") == null ? null : String.valueOf(m.get("type")));
            d.setRequired(Boolean.TRUE.equals(m.get("required")));
            if (m.get("options") instanceof List<?> o) for (Object x : o) if (x != null && !String.valueOf(x).isBlank()) d.getOptions().add(String.valueOf(x).trim());
            defs.add(d);
        }
        List<String> problems = CustomFieldRules.validateDefs(rules(defs));
        if (!problems.isEmpty()) throw CrmException.invalid(String.join(" ", problems));
        CrmFieldDefs doc = doc(ctx.org());
        if (doc == null) { doc = new CrmFieldDefs(); doc.setOrganizationId(ctx.org()); }
        int before = doc.getByKind().getOrDefault(kind, List.of()).size();
        doc.getByKind().put(kind, defs);
        doc.setUpdatedAt(Instant.now()); doc.setUpdatedBy(ctx.email());
        store.mongo().save(doc);
        audit.record(ctx, "UPDATE", "CUSTOM_FIELDS", kind, Map.of("fieldCount", Arrays.asList(before, defs.size())), null);
        return defs;
    }

    /** Throws a 400 listing what is wrong with the custom values; does nothing when the workspace has no fields for this kind and none are sent. */
    public void check(CrmContext.Ctx ctx, String kind, Map<String, Object> values) {
        CrmFieldDefs d = doc(ctx.org());
        List<CustomFieldRules.Def> defs = d == null ? List.of() : rules(d.getByKind().get(kind));
        List<String> problems = CustomFieldRules.validateValues(defs, values);
        if (!problems.isEmpty()) throw CrmException.invalid(String.join(" ", problems));
    }
}
