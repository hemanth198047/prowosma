package com.prowosma.backend.crm.core;

/** Which records of an object a role may reach: only the ones it owns, or all in the workspace. (Team scope arrives with the team hierarchy.) */
public enum CrmScope {
    NONE, OWN, ALL;
    public boolean atLeast(CrmScope other) { return ordinal() >= other.ordinal(); }
}
