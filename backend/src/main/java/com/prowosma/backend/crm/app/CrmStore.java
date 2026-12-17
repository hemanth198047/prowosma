package com.prowosma.backend.crm.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.CrmBase;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/**
 * The only way CRM services read and write records. Every query starts with the workspace id from the signed-in session and narrows by the
 * caller's scope, so a service cannot forget tenant isolation or ownership. A record that is missing and one the caller may not reach look
 * the same (404), which leaves nothing to probe by guessing ids.
 */
@Component
public class CrmStore {
    public static final int MAX_PAGE = 100;
    private final MongoTemplate mongo;
    private final ObjectMapper mapper;

    public CrmStore(MongoTemplate mongo, ObjectMapper mapper) { this.mongo = mongo; this.mapper = mapper; }

    public MongoTemplate mongo() { return mongo; }

    /** A record as a plain map of its fields, for rule conditions. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> facts(Object record) { return mapper.convertValue(record, Map.class); }

    public record Page<T>(List<T> items, long total, int page, int size) {}

    public <T extends CrmBase> T load(Class<T> type, CrmContext.Ctx ctx, CrmObject object, CrmAction action, String id, String what) {
        ctx.require(object, action);
        T t = id == null ? null : mongo.findOne(Query.query(Criteria.where("_id").is(id).and("organizationId").is(ctx.org())), type);
        if (t == null || !ctx.reaches(object, action, t.getOwnerEmail())) throw CrmException.notFound(what);
        return t;
    }

    /** Like {@link #load} for a record the caller only needs to exist in the workspace (a company a deal points at), with read access to its kind. */
    public <T extends CrmBase> T loadForLink(Class<T> type, CrmContext.Ctx ctx, CrmObject object, String id, String what) {
        return load(type, ctx, object, CrmAction.READ, id, what);
    }

    public <T extends CrmBase> Page<T> page(Class<T> type, CrmContext.Ctx ctx, CrmObject object, Criteria extra, String q, List<String> searchFields, boolean archived, String sortBy, boolean desc, int page, int size) {
        Criteria scope = ctx.scopeCriteria(object, CrmAction.READ);
        List<Criteria> all = new ArrayList<>();
        all.add(Criteria.where("organizationId").is(ctx.org()));
        all.add(Criteria.where("archived").is(archived));
        if (scope != null && !scope.getCriteriaObject().isEmpty()) all.add(scope);
        if (extra != null && !extra.getCriteriaObject().isEmpty()) all.add(extra);
        if (q != null && !q.isBlank() && !searchFields.isEmpty()) {
            Pattern p = Pattern.compile(Pattern.quote(q.trim()), Pattern.CASE_INSENSITIVE);
            all.add(new Criteria().orOperator(searchFields.stream().map(f -> Criteria.where(f).regex(p)).toArray(Criteria[]::new)));
        }
        Query query = new Query(new Criteria().andOperator(all.toArray(Criteria[]::new)));
        long total = mongo.count(query, type);
        int sz = Math.max(1, Math.min(size, MAX_PAGE));
        int pg = Math.max(0, page);
        query.with(PageRequest.of(pg, sz, Sort.by(desc ? Sort.Direction.DESC : Sort.Direction.ASC, safeSort(sortBy)).and(Sort.by("_id"))));
        return new Page<>(mongo.find(query, type), total, pg, sz);
    }

    public record Scan<T>(List<T> items, boolean partial) {}

    /** Reads up to {@code limit} matching records the caller may read, page by page, for reports that need to look at many. {@code partial} says when there were more. */
    public <T extends CrmBase> Scan<T> scan(Class<T> type, CrmContext.Ctx ctx, CrmObject object, Criteria extra, int limit) {
        List<T> all = new ArrayList<>();
        int page = 0;
        while (all.size() < limit) {
            Page<T> p = page(type, ctx, object, extra, null, List.of(), false, "createdAt", true, page++, MAX_PAGE);
            all.addAll(p.items());
            if (p.items().size() < MAX_PAGE || all.size() >= p.total()) return new Scan<>(all.size() > limit ? all.subList(0, limit) : all, p.total() > limit);
        }
        return new Scan<>(all.subList(0, limit), true);
    }

    private static String safeSort(String s) { return s != null && s.matches("[A-Za-z][A-Za-z0-9.]{0,40}") ? s : "createdAt"; }

    public <T extends CrmBase> T insert(T t, CrmContext.Ctx ctx, CrmObject object) {
        ctx.require(object, CrmAction.CREATE);
        t.setId(null);
        t.setVersion(null);
        t.setOrganizationId(ctx.org());
        if (t.getOwnerEmail() == null || t.getOwnerEmail().isBlank()) t.setOwnerEmail(ctx.email());
        t.setOwnerEmail(t.getOwnerEmail().toLowerCase(Locale.ROOT));
        // a role that only reaches its own records can't create a record for someone else
        if (ctx.scope(object, CrmAction.CREATE) != CrmScope.ALL && !ctx.email().equalsIgnoreCase(t.getOwnerEmail()) && ctx.scope(object, CrmAction.UPDATE) != CrmScope.ALL)
            t.setOwnerEmail(ctx.email());
        Instant now = Instant.now();
        t.setCreatedBy(ctx.email()); t.setUpdatedBy(ctx.email()); t.setCreatedAt(now); t.setUpdatedAt(now); t.setArchived(false);
        return mongo.insert(t);
    }

    /** Saves a change to a loaded record. {@code clientVersion}, when given, must match what was loaded; Spring's @Version guards the race after that. */
    public <T extends CrmBase> T save(T t, CrmContext.Ctx ctx, Long clientVersion) {
        if (clientVersion != null && !clientVersion.equals(t.getVersion()))
            throw CrmException.conflict("STALE_VERSION", "Someone else changed this record while you were editing. Reload it and try again.");
        t.setUpdatedAt(Instant.now());
        t.setUpdatedBy(ctx.email());
        try { return mongo.save(t); }
        catch (org.springframework.dao.OptimisticLockingFailureException e) { throw CrmException.conflict("STALE_VERSION", "Someone else changed this record while you were editing. Reload it and try again."); }
    }

    /**
     * Applies a request body to a record, but only the whitelisted fields (never the id, workspace, owner, version or audit fields), and
     * returns what changed as {@code field -> [before, after]} for the audit trail.
     */
    @SuppressWarnings("unchecked")
    public <T extends CrmBase> Map<String, Object> patch(T entity, Map<String, Object> body, Set<String> allowed) {
        Map<String, Object> filtered = new LinkedHashMap<>();
        if (body != null) body.forEach((k, v) -> { if (allowed.contains(k)) filtered.put(k, v); });
        Map<String, Object> before = mapper.convertValue(entity, Map.class);
        try { mapper.readerForUpdating(entity).readValue(mapper.writeValueAsString(filtered)); }
        catch (Exception e) { throw CrmException.invalid("Some of the values weren't understood. Check the field types and try again."); }
        Map<String, Object> after = mapper.convertValue(entity, Map.class);
        Map<String, Object> changes = new LinkedHashMap<>();
        for (String k : filtered.keySet()) if (!Objects.equals(before.get(k), after.get(k))) changes.put(k, Arrays.asList(before.get(k), after.get(k)));
        return changes;
    }

    /** Builds a new record from a request body the same safe way. */
    public <T extends CrmBase> T create(Class<T> type, Map<String, Object> body, Set<String> allowed) {
        try {
            T t = type.getDeclaredConstructor().newInstance();
            patch(t, body, allowed);
            return t;
        } catch (CrmException e) { throw e; }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /** Next number of a per-workspace sequence (quotes, contracts, tickets). Atomic, so two people never get the same number. */
    public long nextNumber(String workspaceId, String key) {
        org.bson.Document d = mongo.findAndModify(Query.query(Criteria.where("_id").is(workspaceId + ":" + key)),
                new org.springframework.data.mongodb.core.query.Update().inc("seq", 1),
                org.springframework.data.mongodb.core.FindAndModifyOptions.options().upsert(true).returnNew(true), org.bson.Document.class, "crm_counters");
        return ((Number) d.get("seq")).longValue();
    }

    public static Criteria and(Criteria... parts) {
        List<Criteria> real = new ArrayList<>();
        for (Criteria c : parts) if (c != null && !c.getCriteriaObject().isEmpty()) real.add(c);
        return real.isEmpty() ? new Criteria() : new Criteria().andOperator(real.toArray(Criteria[]::new));
    }
}
