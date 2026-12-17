package com.prowosma.backend.accounting.app;

import com.prowosma.backend.accounting.core.*;
import com.prowosma.backend.accounting.model.AccAccount;
import com.prowosma.backend.accounting.model.AccJournalEntry;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/** The chart of accounts. Every query starts with the workspace id from the session. */
@Component
public class AccChart {
    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,19}$");
    private final MongoTemplate mongo;
    private final AccAudit audit;

    public AccChart(MongoTemplate mongo, AccAudit audit) { this.mongo = mongo; this.audit = audit; }

    private static Criteria org(AccContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }

    public List<AccAccount> list(AccContext.Ctx c, boolean includeInactive) {
        c.require(AccAction.READ);
        Criteria cr = org(c);
        if (!includeInactive) cr = cr.and("active").is(true);
        return mongo.find(Query.query(cr).with(Sort.by("code")), AccAccount.class);
    }

    public AccAccount get(AccContext.Ctx c, String id) {
        c.require(AccAction.READ);
        AccAccount a = id == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(id)), AccAccount.class);
        if (a == null) throw AccException.notFound("account");
        return a;
    }

    public AccAccount create(AccContext.Ctx c, Map<String, Object> b) {
        c.require(AccAction.MANAGE_ACCOUNTS);
        String code = text(b, "code", 20), name = text(b, "name", 120);
        if (code == null || !CODE.matcher(code).matches()) throw AccException.invalid("CODE", "The account code must be 1-20 letters, digits, dots, dashes or underscores.");
        if (name == null || name.isEmpty()) throw AccException.invalid("NAME", "Enter an account name.");
        AccRootType type = AccRootType.parse(str(b.get("rootType")));
        AccAccount parent = parentOf(c, str(b.get("parentId")), type, null);
        AccAccount a = new AccAccount();
        a.setOrganizationId(c.org()); a.setCode(code); a.setName(name); a.setRootType(type.name());
        a.setParentId(parent == null ? null : parent.getId()); a.setGroup(Boolean.TRUE.equals(b.get("group")));
        a.setDescription(text(b, "description", 500)); a.setCreatedBy(c.email()); a.setCreatedAt(Instant.now()); a.setUpdatedAt(a.getCreatedAt());
        try { mongo.insert(a); }
        catch (DuplicateKeyException e) { throw AccException.conflict("DUPLICATE_CODE", "An account with code " + code + " already exists."); }
        audit.record(c, "ACCOUNT_CREATED", "ACCOUNT", a.getId(), Map.of("code", code, "name", name, "rootType", type.name()));
        return a;
    }

    public AccAccount update(AccContext.Ctx c, String id, Map<String, Object> b) {
        c.require(AccAction.MANAGE_ACCOUNTS);
        AccAccount a = get(c, id);
        boolean used = isUsed(c, a.getId());
        Map<String, Object> changed = new LinkedHashMap<>();
        if (b.containsKey("name")) { String n = text(b, "name", 120); if (n == null || n.isEmpty()) throw AccException.invalid("NAME", "Enter an account name."); if (!n.equals(a.getName())) { changed.put("name", n); a.setName(n); } }
        if (b.containsKey("description")) a.setDescription(text(b, "description", 500));
        if (b.containsKey("code")) {
            String code = text(b, "code", 20);
            if (!Objects.equals(code, a.getCode())) {
                if (used) throw AccException.conflict("ACCOUNT_IN_USE", "This account already has postings, so its code can't change.");
                if (code == null || !CODE.matcher(code).matches()) throw AccException.invalid("CODE", "The account code must be 1-20 letters, digits, dots, dashes or underscores.");
                changed.put("code", code); a.setCode(code);
            }
        }
        if (b.containsKey("rootType")) {
            AccRootType t = AccRootType.parse(str(b.get("rootType")));
            if (!t.name().equals(a.getRootType())) {
                if (used) throw AccException.conflict("ACCOUNT_IN_USE", "This account already has postings, so its type can't change.");
                if (hasChildren(c, a.getId())) throw AccException.conflict("HAS_CHILDREN", "Move or change the accounts under this one first.");
                changed.put("rootType", t.name()); a.setRootType(t.name());
            }
        }
        if (b.containsKey("group")) {
            boolean g = Boolean.TRUE.equals(b.get("group"));
            if (g != a.isGroup()) {
                if (used && g) throw AccException.conflict("ACCOUNT_IN_USE", "This account already has postings, so it can't become a group.");
                if (!g && hasChildren(c, a.getId())) throw AccException.conflict("HAS_CHILDREN", "This account has accounts under it, so it must stay a group.");
                changed.put("group", g); a.setGroup(g);
            }
        }
        if (b.containsKey("parentId")) {
            AccAccount parent = parentOf(c, str(b.get("parentId")), AccRootType.parse(a.getRootType()), a.getId());
            String pid = parent == null ? null : parent.getId();
            if (!Objects.equals(pid, a.getParentId())) { changed.put("parentId", pid); a.setParentId(pid); }
        }
        if (b.containsKey("active")) {
            boolean on = !Boolean.FALSE.equals(b.get("active"));
            if (on != a.isActive()) {
                if (!on && mongo.exists(Query.query(org(c).and("parentId").is(a.getId()).and("active").is(true)), AccAccount.class))
                    throw AccException.conflict("HAS_ACTIVE_CHILDREN", "Archive the accounts under this one first.");
                changed.put("active", on); a.setActive(on);
            }
        }
        a.setUpdatedAt(Instant.now());
        try { a = mongo.save(a); }
        catch (DuplicateKeyException e) { throw AccException.conflict("DUPLICATE_CODE", "An account with that code already exists."); }
        catch (org.springframework.dao.OptimisticLockingFailureException e) { throw AccException.conflict("CHANGED", "Someone else changed this account. Reload and try again."); }
        if (!changed.isEmpty()) audit.record(c, "ACCOUNT_UPDATED", "ACCOUNT", a.getId(), new LinkedHashMap<>(changed));
        return a;
    }

    /** Creates the starter chart, only in a workspace that has no accounts yet. */
    public List<AccAccount> seedDefault(AccContext.Ctx c) {
        c.require(AccAction.MANAGE_ACCOUNTS);
        if (mongo.exists(Query.query(org(c)), AccAccount.class)) throw AccException.conflict("CHART_EXISTS", "This workspace already has accounts, so the starter chart wasn't added.");
        Map<String, AccAccount> byCode = new LinkedHashMap<>();
        Instant now = Instant.now();
        for (DefaultChart.Row r : DefaultChart.ROWS) {
            AccAccount a = new AccAccount();
            a.setOrganizationId(c.org()); a.setCode(r.code()); a.setName(r.name()); a.setRootType(r.type().name()); a.setGroup(r.group());
            a.setParentId(r.parent() == null ? null : byCode.get(r.parent()).getId()); a.setCreatedBy(c.email()); a.setCreatedAt(now); a.setUpdatedAt(now);
            try { mongo.insert(a); } catch (DuplicateKeyException e) { throw AccException.conflict("CHART_EXISTS", "Another request is already adding the starter chart."); }
            byCode.put(r.code(), a);
        }
        audit.record(c, "CHART_SEEDED", "ACCOUNT", null, Map.of("accounts", byCode.size()));
        return new ArrayList<>(byCode.values());
    }

    boolean isUsed(AccContext.Ctx c, String accountId) {
        return mongo.exists(Query.query(org(c).and("lines.accountId").is(accountId)), AccJournalEntry.class);
    }

    private boolean hasChildren(AccContext.Ctx c, String id) { return mongo.exists(Query.query(org(c).and("parentId").is(id)), AccAccount.class); }

    private AccAccount parentOf(AccContext.Ctx c, String parentId, AccRootType type, String selfId) {
        if (parentId == null || parentId.isBlank()) return null;
        AccAccount p = mongo.findOne(Query.query(org(c).and("_id").is(parentId)), AccAccount.class);
        if (p == null) throw AccException.invalid("PARENT", "The parent account doesn't exist.");
        if (!p.isGroup()) throw AccException.invalid("PARENT_NOT_GROUP", "Only a group account can have accounts under it.");
        if (!p.getRootType().equals(type.name())) throw AccException.invalid("PARENT_TYPE", "An account must have the same type as its parent (" + p.getRootType() + ").");
        if (selfId != null) {
            AccAccount cur = p; int guard = 0;
            while (cur != null && guard++ < 50) {
                if (selfId.equals(cur.getId())) throw AccException.invalid("PARENT_CYCLE", "An account can't sit under itself.");
                cur = cur.getParentId() == null ? null : mongo.findOne(Query.query(org(c).and("_id").is(cur.getParentId())), AccAccount.class);
            }
        }
        return p;
    }

    private static String str(Object o) { return o == null ? null : String.valueOf(o).trim(); }
    private static String text(Map<String, Object> b, String key, int max) {
        String s = str(b.get(key));
        if (s == null || s.isEmpty()) return null;
        if (s.length() > max) throw AccException.invalid(key.toUpperCase(Locale.ROOT), "'" + key + "' is limited to " + max + " characters.");
        return s;
    }
}
