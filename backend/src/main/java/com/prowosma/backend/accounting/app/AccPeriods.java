package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.*;
import com.prowosma.backend.accounting.model.*;
import com.prowosma.backend.config.WorkspaceContext;
import com.prowosma.backend.repository.TeamMemberRepository;
import com.prowosma.backend.repository.WorkspaceRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Fiscal years, the period lock date, the base currency and who has which accounting role. */
@Component
public class AccPeriods {
    private final MongoTemplate mongo;
    private final AccAudit audit;
    private final WorkspaceRepository workspaces;
    private final TeamMemberRepository members;

    public AccPeriods(MongoTemplate mongo, AccAudit audit, WorkspaceRepository workspaces, TeamMemberRepository members) {
        this.mongo = mongo; this.audit = audit; this.workspaces = workspaces; this.members = members;
    }

    private static Criteria org(AccContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    // ── fiscal years ──
    public List<AccFiscalYear> years(AccContext.Ctx c) {
        c.require(AccAction.READ);
        return mongo.find(Query.query(org(c)).with(Sort.by("startDate")), AccFiscalYear.class);
    }

    public AccFiscalYear createYear(AccContext.Ctx c, String name, String start, String end) {
        c.require(AccAction.MANAGE_PERIODS);
        if (name == null || name.isBlank() || name.trim().length() > 60) throw AccException.invalid("NAME", "Give the fiscal year a name of up to 60 characters, for example FY 2026-27.");
        LocalDate s = PostingGate.parse(start, "start date"), e = PostingGate.parse(end, "end date");
        if (!e.isAfter(s)) throw AccException.invalid("YEAR_DATES", "The end date must be after the start date.");
        if (ChronoUnit.DAYS.between(s, e) + 1 > 366) throw AccException.invalid("YEAR_LENGTH", "A fiscal year can't be longer than 366 days.");
        for (AccFiscalYear y : years(c)) {
            if (!(e.toString().compareTo(y.getStartDate()) < 0 || s.toString().compareTo(y.getEndDate()) > 0))
                throw AccException.conflict("YEAR_OVERLAP", "These dates overlap the fiscal year " + y.getName() + " (" + y.getStartDate() + " to " + y.getEndDate() + ").");
        }
        AccFiscalYear y = new AccFiscalYear();
        y.setOrganizationId(c.org()); y.setName(name.trim()); y.setStartDate(s.toString()); y.setEndDate(e.toString()); y.setCreatedBy(c.email());
        y.setCreatedAt(Instant.now()); y.setUpdatedAt(y.getCreatedAt());
        try { mongo.insert(y); } catch (DuplicateKeyException ex) { throw AccException.conflict("DUPLICATE_YEAR", "A fiscal year named " + y.getName() + " already exists."); }
        audit.record(c, "FISCAL_YEAR_CREATED", "FISCAL_YEAR", y.getId(), Map.of("name", y.getName(), "start", y.getStartDate(), "end", y.getEndDate()));
        return y;
    }

    public AccFiscalYear year(AccContext.Ctx c, String id) {
        AccFiscalYear y = id == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(id)), AccFiscalYear.class);
        if (y == null) throw AccException.notFound("fiscal year");
        return y;
    }

    public AccFiscalYear saveYear(AccFiscalYear y) {
        y.setUpdatedAt(Instant.now());
        try { return mongo.save(y); } catch (org.springframework.dao.OptimisticLockingFailureException ex) { throw AccException.conflict("CHANGED", "Someone else changed this year. Reload and try again."); }
    }

    public AccFiscalYear setYearStatus(AccContext.Ctx c, String id, String status) {
        c.require(AccAction.MANAGE_PERIODS);
        if (!"OPEN".equals(status) && !"CLOSED".equals(status)) throw AccException.invalid("STATUS", "Status must be OPEN or CLOSED.");
        AccFiscalYear y = id == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(id)), AccFiscalYear.class);
        if (y == null) throw AccException.notFound("fiscal year");
        if ("OPEN".equals(status) && y.getClosingEntryId() != null)
            throw AccException.conflict("YEAR_HAS_CLOSING_ENTRY", "This year was closed with a closing entry. Use \"Reopen year\", which reverses that entry.");
        if (!status.equals(y.getStatus())) {
            String from = y.getStatus();
            y.setStatus(status); y.setUpdatedAt(Instant.now());
            try { y = mongo.save(y); } catch (org.springframework.dao.OptimisticLockingFailureException ex) { throw AccException.conflict("CHANGED", "Someone else changed this year. Reload and try again."); }
            audit.record(c, "FISCAL_YEAR_" + status, "FISCAL_YEAR", y.getId(), Map.of("from", from, "to", status));
        }
        return y;
    }

    public List<PostingGate.Year> gateYears(AccContext.Ctx c) {
        List<PostingGate.Year> out = new ArrayList<>();
        for (AccFiscalYear y : years(c)) out.add(new PostingGate.Year(y.getName(), y.getStartDate(), y.getEndDate(), "OPEN".equals(y.getStatus())));
        return out;
    }

    // ── settings ──
    public AccSettings settings(AccContext.Ctx c) {
        c.require(AccAction.READ);
        AccSettings s = mongo.findOne(Query.query(org(c)), AccSettings.class);
        if (s == null) { s = new AccSettings(); s.setOrganizationId(c.org()); }
        return s;
    }

    public AccSettings setLockDate(AccContext.Ctx c, String date) {
        c.require(AccAction.MANAGE_PERIODS);
        String d = date == null || date.isBlank() ? null : PostingGate.parse(date, "lock date").toString();
        AccSettings s = settings(c);
        String before = s.getPeriodLockDate();
        s.setPeriodLockDate(d);
        AccSettings saved = saveSettings(c, s);
        audit.record(c, "LOCK_DATE_CHANGED", "SETTINGS", saved.getId(), mapOf("from", before, "to", d));
        return saved;
    }

    public AccSettings setSelfApproval(AccContext.Ctx c, boolean allowed) {
        c.require(AccAction.MANAGE_PERIODS);
        AccSettings s = settings(c);
        if (s.isSelfApproval() == allowed) return s;
        s.setSelfApproval(allowed);
        AccSettings saved = saveSettings(c, s);
        audit.record(c, "SELF_APPROVAL_CHANGED", "SETTINGS", saved.getId(), mapOf("from", String.valueOf(!allowed), "to", String.valueOf(allowed)));
        return saved;
    }

    public AccSettings setReceivablesAccount(AccContext.Ctx c, String accountId) {
        c.require(AccAction.MANAGE_PERIODS);
        AccSettings s = settings(c);
        if (accountId != null && accountId.equals(s.getReceivablesAccountId())) return s;
        if (mongo.exists(Query.query(org(c).and("status").is("ISSUED")), com.prowosma.backend.accounting.model.AccInvoice.class))
            throw AccException.conflict("RECEIVABLES_FIXED", "The receivables account can't change once an invoice has been issued.");
        com.prowosma.backend.accounting.model.AccAccount a = accountId == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(accountId)), com.prowosma.backend.accounting.model.AccAccount.class);
        if (a == null) throw AccException.invalid("ACCOUNT_UNKNOWN", "Choose an account from this workspace's chart.");
        if (a.isGroup() || !a.isActive() || !"ASSET".equals(a.getRootType())) throw AccException.invalid("RECEIVABLES_ACCOUNT", "The receivables account must be an active asset account that isn't a group.");
        if (mongo.exists(Query.query(org(c).and("lines.accountId").is(accountId)), com.prowosma.backend.accounting.model.AccJournalEntry.class))
            throw AccException.conflict("RECEIVABLES_USED", "That account already has manual postings, which would not match customer balances. Choose an account with no postings.");
        s.setReceivablesAccountId(accountId);
        AccSettings saved = saveSettings(c, s);
        audit.record(c, "RECEIVABLES_ACCOUNT_SET", "SETTINGS", saved.getId(), mapOf("from", String.valueOf(s.getReceivablesAccountId()), "to", a.getCode()));
        return saved;
    }

    public AccSettings setCashAccounts(AccContext.Ctx c, java.util.List<String> accountIds) {
        c.require(AccAction.MANAGE_PERIODS);
        java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>(accountIds == null ? java.util.List.<String>of() : accountIds);
        if (ids.size() > 50) throw AccException.invalid("CASH_ACCOUNTS", "Choose at most 50 cash accounts.");
        AccSettings s = settings(c);
        for (String id : ids) {
            com.prowosma.backend.accounting.model.AccAccount a = id == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(id)), com.prowosma.backend.accounting.model.AccAccount.class);
            if (a == null) throw AccException.invalid("ACCOUNT_UNKNOWN", "Choose accounts from this workspace's chart.");
            if (a.isGroup() || !"ASSET".equals(a.getRootType())) throw AccException.invalid("CASH_ACCOUNTS", a.getCode() + " " + a.getName() + " isn't a bank or cash account. Cash accounts are asset accounts that aren't groups.");
            if (id.equals(s.getReceivablesAccountId()) || id.equals(s.getPayablesAccountId())) throw AccException.invalid("CASH_ACCOUNTS", a.getCode() + " is a control account and can't be a cash account.");
        }
        s.setCashAccountIds(new java.util.ArrayList<>(ids));
        AccSettings saved = saveSettings(c, s);
        audit.record(c, "CASH_ACCOUNTS_SET", "SETTINGS", saved.getId(), mapOf("count", String.valueOf(ids.size()), "", ""));
        return saved;
    }

    /** Chooses the cash flow section for named accounts, overriding the classification by account type. An empty map clears every override. */
    public AccSettings setCashFlowClasses(AccContext.Ctx c, java.util.Map<String, String> classes) {
        c.require(AccAction.MANAGE_PERIODS);
        java.util.Map<String, String> clean = new java.util.LinkedHashMap<>();
        if (classes != null) {
            if (classes.size() > 500) throw AccException.invalid("CASH_FLOW_CLASS", "Choose at most 500 overrides.");
            AccSettings cur = settings(c);
            for (java.util.Map.Entry<String, String> e : classes.entrySet()) {
                String k = e.getValue() == null ? "" : e.getValue().trim().toUpperCase(java.util.Locale.ROOT);
                if (e.getKey() == null || k.isEmpty() || k.equals("DEFAULT")) continue;
                if (!java.util.List.of("OPERATING", "INVESTING", "FINANCING").contains(k)) throw AccException.invalid("CASH_FLOW_CLASS", "A section must be OPERATING, INVESTING or FINANCING.");
                com.prowosma.backend.accounting.model.AccAccount a = mongo.findOne(Query.query(org(c).and("_id").is(e.getKey())), com.prowosma.backend.accounting.model.AccAccount.class);
                if (a == null) throw AccException.invalid("ACCOUNT_UNKNOWN", "Choose accounts from this workspace's chart.");
                if (a.isGroup()) throw AccException.invalid("CASH_FLOW_CLASS", a.getCode() + " is a group, not an account that carries postings.");
                if (cur.getCashAccountIds() != null && cur.getCashAccountIds().contains(a.getId())) throw AccException.invalid("CASH_FLOW_CLASS", a.getCode() + " is a cash account, so it is not a section of the statement.");
                clean.put(a.getId(), k);
            }
        }
        AccSettings s = settings(c);
        s.setCashFlowClasses(clean);
        AccSettings saved = saveSettings(c, s);
        audit.record(c, "CASH_FLOW_CLASSES_SET", "SETTINGS", saved.getId(), mapOf("count", String.valueOf(clean.size()), "", ""));
        return saved;
    }

    public AccSettings setPayablesAccount(AccContext.Ctx c, String accountId) {
        c.require(AccAction.MANAGE_PERIODS);
        AccSettings s = settings(c);
        if (accountId != null && accountId.equals(s.getPayablesAccountId())) return s;
        if (mongo.exists(Query.query(org(c).and("status").is("ISSUED")), com.prowosma.backend.accounting.model.AccBill.class))
            throw AccException.conflict("PAYABLES_FIXED", "The payables account can't change once a bill has been posted.");
        com.prowosma.backend.accounting.model.AccAccount a = accountId == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(accountId)), com.prowosma.backend.accounting.model.AccAccount.class);
        if (a == null) throw AccException.invalid("ACCOUNT_UNKNOWN", "Choose an account from this workspace's chart.");
        if (a.isGroup() || !a.isActive() || !"LIABILITY".equals(a.getRootType())) throw AccException.invalid("PAYABLES_ACCOUNT", "The payables account must be an active liability account that isn't a group.");
        if (mongo.exists(Query.query(org(c).and("lines.accountId").is(accountId)), com.prowosma.backend.accounting.model.AccJournalEntry.class))
            throw AccException.conflict("PAYABLES_USED", "That account already has manual postings, which would not match vendor balances. Choose an account with no postings.");
        String before = String.valueOf(s.getPayablesAccountId());
        s.setPayablesAccountId(accountId);
        AccSettings saved = saveSettings(c, s);
        audit.record(c, "PAYABLES_ACCOUNT_SET", "SETTINGS", saved.getId(), mapOf("from", before, "to", a.getCode()));
        return saved;
    }

    public AccSettings setCurrency(AccContext.Ctx c, String currency) {
        c.require(AccAction.MANAGE_PERIODS);
        if (!AccMoney.validCurrency(currency)) throw AccException.invalid("CURRENCY", "Use a three-letter currency code such as INR or USD.");
        String cur = currency.toUpperCase(Locale.ROOT);
        AccSettings s = settings(c);
        if (cur.equals(s.getBaseCurrency())) return s;
        if (mongo.exists(Query.query(org(c)), AccJournalEntry.class)) throw AccException.conflict("CURRENCY_FIXED", "The currency can't change once an entry has been posted.");
        String before = s.getBaseCurrency();
        s.setBaseCurrency(cur);
        AccSettings saved = saveSettings(c, s);
        audit.record(c, "BASE_CURRENCY_CHANGED", "SETTINGS", saved.getId(), mapOf("from", before, "to", cur));
        return saved;
    }

    private AccSettings saveSettings(AccContext.Ctx c, AccSettings s) {
        s.setUpdatedBy(c.email()); s.setUpdatedAt(Instant.now());
        try { return mongo.save(s); }
        catch (DuplicateKeyException | org.springframework.dao.OptimisticLockingFailureException e) { throw AccException.conflict("CHANGED", "Someone else changed the settings at the same time. Reload and try again."); }
    }

    // ── who may do what ──
    public List<AccMemberRole> memberRoles(AccContext.Ctx c) {
        c.require(AccAction.MANAGE_MEMBERS);
        return mongo.find(Query.query(org(c)).with(Sort.by("email")), AccMemberRole.class);
    }

    /** role = ACCOUNTANT, VIEWER, or NONE to remove. Only people who are already members of the workspace can be given a role. */
    public void setMemberRole(AccContext.Ctx c, String email, String role) {
        c.require(AccAction.MANAGE_MEMBERS);
        String e = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (e.isEmpty()) throw AccException.invalid("EMAIL", "Enter the person's email address.");
        boolean owner = workspaces.findById(c.org()).map(w -> e.equalsIgnoreCase(w.getOwnerEmail())).orElse(false);
        boolean member = owner || !members.findAllByEmailAndOrganizationId(e, c.org()).isEmpty();
        if (!member) throw AccException.invalid("NOT_A_MEMBER", e + " isn't a member of this workspace. Invite them to the workspace first.");
        Query q = Query.query(org(c).and("email").is(e));
        if (role == null || "NONE".equalsIgnoreCase(role)) {
            mongo.remove(q, AccMemberRole.class);
            audit.record(c, "MEMBER_ROLE_REMOVED", "MEMBER", e, Map.of("email", e));
            return;
        }
        AccRole r = AccRole.parse(role);
        if (r == null || r == AccRole.ACC_ADMIN) throw AccException.invalid("ROLE", "Choose ACCOUNTANT or VIEWER. Workspace owners and admins already have full access.");
        AccMemberRole m = mongo.findOne(q, AccMemberRole.class);
        if (m == null) { m = new AccMemberRole(); m.setOrganizationId(c.org()); m.setEmail(e); }
        m.setRole(r.name()); m.setGrantedBy(c.email()); m.setGrantedAt(Instant.now());
        try { mongo.save(m); } catch (DuplicateKeyException ex) { /* a concurrent grant for the same person: the other one wins */ }
        audit.record(c, "MEMBER_ROLE_SET", "MEMBER", e, Map.of("email", e, "role", r.name()));
    }

    private static Map<String, Object> mapOf(String k1, Object v1, String k2, Object v2) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put(k1, v1); m.put(k2, v2); return m;
    }
}
