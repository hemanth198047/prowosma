package com.prowosma.backend.crm.core;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static com.prowosma.backend.crm.core.CrmAction.*;
import static com.prowosma.backend.crm.core.CrmObject.*;
import static com.prowosma.backend.crm.core.CrmScope.*;

/**
 * The CRM permission matrix: for each role and kind of record, which actions it may take and how much of the workspace's data it reaches
 * when reading and when changing. It is the single place the rules live; services ask it, the UI only mirrors the answer.
 * A workspace owner or admin is always {@link #CRM_ADMIN}.
 */
public enum CrmRole {
    CRM_ADMIN, SALES_MANAGER, SALES_REP, MARKETING, SUPPORT_AGENT, CUSTOMER_SUCCESS, FINANCE, EXECUTIVE, READ_ONLY;

    public record Grant(Set<CrmAction> actions, CrmScope read, CrmScope write) {}

    private static final Grant NO = new Grant(EnumSet.noneOf(CrmAction.class), NONE, NONE);
    private static final Map<CrmRole, Map<CrmObject, Grant>> MATRIX = new EnumMap<>(CrmRole.class);

    private static Grant g(CrmScope read, CrmScope write, CrmAction... a) {
        Set<CrmAction> s = EnumSet.noneOf(CrmAction.class);
        for (CrmAction x : a) s.add(x);
        return new Grant(s, read, write);
    }

    private static void put(CrmRole r, Grant grant, CrmObject... objects) {
        Map<CrmObject, Grant> m = MATRIX.computeIfAbsent(r, k -> new EnumMap<>(CrmObject.class));
        for (CrmObject o : objects) m.put(o, grant);
    }

    static {
        for (CrmObject o : CrmObject.values()) put(CRM_ADMIN, new Grant(EnumSet.allOf(CrmAction.class), ALL, ALL), o);

        Grant managerFull = g(ALL, ALL, READ, CREATE, UPDATE, DELETE, RESTORE, EXPORT, IMPORT, ASSIGN, APPROVE, VIEW_SENSITIVE);
        put(SALES_MANAGER, managerFull, COMPANY, CONTACT, LEAD, DEAL, ACTIVITY, PRODUCT, QUOTE, CONTRACT, FORECAST, PARTNER);
        put(SALES_MANAGER, g(ALL, NONE, READ), PIPELINE, CAMPAIGN, TICKET, KNOWLEDGE, HEALTH);

        put(SALES_REP, g(ALL, OWN, READ, CREATE, UPDATE, IMPORT), COMPANY, CONTACT);
        put(SALES_REP, g(OWN, OWN, READ, CREATE, UPDATE), LEAD, DEAL, ACTIVITY, QUOTE);
        put(SALES_REP, g(ALL, NONE, READ), PIPELINE, PRODUCT, KNOWLEDGE, PARTNER);

        put(MARKETING, g(ALL, ALL, READ, CREATE, UPDATE, IMPORT, EXPORT), COMPANY, CONTACT, LEAD);
        put(MARKETING, g(ALL, ALL, READ, CREATE, UPDATE, DELETE, RESTORE, EXPORT, IMPORT), CAMPAIGN);
        put(MARKETING, g(ALL, NONE, READ), DEAL, PIPELINE, KNOWLEDGE, PARTNER);

        put(SUPPORT_AGENT, g(ALL, ALL, READ, CREATE, UPDATE, ASSIGN), TICKET);
        put(SUPPORT_AGENT, g(ALL, ALL, READ, CREATE, UPDATE), KNOWLEDGE);
        put(SUPPORT_AGENT, g(ALL, NONE, READ), COMPANY, CONTACT);

        put(CUSTOMER_SUCCESS, g(ALL, ALL, READ, CREATE, UPDATE), HEALTH, ACTIVITY);
        put(CUSTOMER_SUCCESS, g(ALL, ALL, READ, UPDATE), COMPANY, CONTACT);
        put(CUSTOMER_SUCCESS, g(ALL, NONE, READ), DEAL, TICKET, CONTRACT, KNOWLEDGE, PIPELINE);

        put(FINANCE, g(ALL, NONE, READ, APPROVE, VIEW_SENSITIVE, EXPORT), DEAL, QUOTE, CONTRACT, PRODUCT, FORECAST, PARTNER);
        put(FINANCE, g(ALL, NONE, READ), COMPANY, CONTACT, PIPELINE);

        for (CrmObject o : CrmObject.values()) {
            if (o != SETTINGS) put(EXECUTIVE, g(ALL, NONE, READ, EXPORT), o);
            if (o == COMPANY || o == CONTACT || o == DEAL || o == ACTIVITY || o == PIPELINE || o == KNOWLEDGE) put(READ_ONLY, g(ALL, NONE, READ), o);
        }
    }

    public Grant grant(CrmObject object) { return MATRIX.getOrDefault(this, Map.of()).getOrDefault(object, NO); }

    public boolean can(CrmObject object, CrmAction action) { return grant(object).actions().contains(action); }

    /** How much of the object's records the role reaches for this action (reading uses the read scope; everything else the write scope). */
    public CrmScope scope(CrmObject object, CrmAction action) {
        Grant gr = grant(object);
        if (!gr.actions().contains(action)) return NONE;
        return action == READ ? gr.read() : gr.write();
    }

    public static CrmRole parse(String s, CrmRole fallback) {
        if (s == null) return fallback;
        try { return valueOf(s.trim().toUpperCase()); } catch (IllegalArgumentException e) { return fallback; }
    }
}
