package com.prowosma.backend.accounting.core;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

import static com.prowosma.backend.accounting.core.AccAction.*;

/**
 * Accounting permission matrix. A workspace owner or admin is always ACC_ADMIN. Other members get no access at all until an admin gives them a
 * role: finance data is sensitive, so the default is closed, not open.
 */
public enum AccRole {
    ACC_ADMIN(EnumSet.allOf(AccAction.class)),
    ACCOUNTANT(EnumSet.of(READ, MANAGE_ACCOUNTS, POST_JOURNAL)),
    VIEWER(EnumSet.of(READ));

    private final Set<AccAction> actions;
    AccRole(Set<AccAction> actions) { this.actions = actions; }

    public boolean can(AccAction a) { return actions.contains(a); }
    public Set<AccAction> actions() { return actions; }

    public static AccRole parse(String s) {
        if (s == null) return null;
        try { return valueOf(s.trim().toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException e) { return null; }
    }
}
