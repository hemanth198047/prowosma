package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrAcknowledgment;
import com.prowosma.backend.hr.model.HrAnnouncement;
import com.prowosma.backend.hr.model.HrEmployee;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Company announcements and policies. A policy is acknowledged by each person against a version: editing the text starts a new version and everyone acknowledges again,
 * while the earlier acknowledgments stay on record. An acknowledgment can't be given for someone else, or withdrawn.
 */
@Service
public class HrAnnouncements {
    private static final Set<String> SCOPES = Set.of("ALL", "DEPARTMENT", "LOCATION", "COUNTRY", "EMPLOYMENT_TYPE", "DESIGNATION");
    private final MongoTemplate mongo;

    public HrAnnouncements(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private static boolean one(String scope, String value, HrEmployee e) {
        return switch (scope) {
            case "DEPARTMENT" -> value != null && value.equals(e.getDepartmentId());
            case "LOCATION" -> value != null && value.equalsIgnoreCase(e.getLocation() == null ? "" : e.getLocation());
            case "COUNTRY" -> value != null && value.equalsIgnoreCase(e.getCountry() == null ? "" : e.getCountry());
            case "EMPLOYMENT_TYPE" -> value != null && value.equals(e.getEmploymentType());
            case "DESIGNATION" -> value != null && value.equals(e.getDesignationId());
            default -> true;
        };
    }

    private static boolean applies(HrAnnouncement a, HrEmployee e) {
        if (a.getRules() == null || a.getRules().isEmpty()) return one(a.getScope(), a.getScopeValue(), e);
        boolean any = "ANY".equals(a.getMatch());
        for (HrAnnouncement.Rule r : a.getRules()) {
            boolean ok = one(r.getScope(), r.getValue(), e);
            if (any && ok) return true;
            if (!any && !ok) return false;
        }
        return !any;
    }

    private static String ackId(String id, int version, String emp) { return id + ":" + version + ":" + emp; }

    private Map<String, Object> view(HrAnnouncement a, boolean acknowledged) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId()); m.put("kind", a.getKind()); m.put("title", a.getTitle()); m.put("body", a.getBody()); m.put("scope", a.getScope()); m.put("scopeValue", a.getScopeValue()); m.put("version", a.getVersion());
        m.put("category", a.getCategory()); m.put("match", a.getMatch()); m.put("rules", a.getRules() == null ? List.of() : a.getRules().stream().map(r -> Map.of("scope", r.getScope(), "value", r.getValue())).toList());
        m.put("archived", a.isArchived()); m.put("createdAt", a.getCreatedAt() == null ? null : a.getCreatedAt().toString());
        if ("POLICY".equals(a.getKind())) m.put("acknowledged", acknowledged);
        return m;
    }

    public Map<String, Object> save(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        HrAnnouncement a = id == null ? new HrAnnouncement() : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrAnnouncement.class);
        if (a == null) throw HrException.notFound("announcement");
        String title = b.get("title") == null ? "" : String.valueOf(b.get("title")).trim(), body = b.get("body") == null ? "" : String.valueOf(b.get("body")).trim();
        if (title.isEmpty() || title.length() > 120) throw HrException.invalid("INVALID_TITLE", "Give it a title of at most 120 characters.");
        if (body.isEmpty() || body.length() > 20000) throw HrException.invalid("INVALID_BODY", "Write the text, up to 20,000 characters.");
        String scope = b.get("scope") == null ? "ALL" : String.valueOf(b.get("scope")), sv = b.get("scopeValue") == null ? null : String.valueOf(b.get("scopeValue")).trim();
        if (!SCOPES.contains(scope)) throw HrException.invalid("INVALID_SCOPE", "Who sees it is one of " + new TreeSet<>(SCOPES) + ".");
        if (!"ALL".equals(scope) && (sv == null || sv.isEmpty())) throw HrException.invalid("INVALID_SCOPE", "Say which department, location or employment type it is for.");
        if ("ALL".equals(scope)) sv = null;
        String category = b.get("category") == null ? null : String.valueOf(b.get("category")).trim();
        if (category != null && category.length() > 40) throw HrException.invalid("INVALID_CATEGORY", "A category is at most 40 characters.");
        if (category != null && category.isEmpty()) category = null;
        List<HrAnnouncement.Rule> rules = new ArrayList<>();
        String match = b.get("match") == null ? "ALL" : String.valueOf(b.get("match"));
        if (!match.equals("ALL") && !match.equals("ANY")) throw HrException.invalid("INVALID_MATCH", "Match is ALL (every condition) or ANY (one of them).");
        if (b.get("rules") instanceof List<?> raw && !raw.isEmpty()) {
            if (raw.size() > 5) throw HrException.invalid("INVALID_SCOPE", "Use at most 5 conditions.");
            Set<String> seen = new HashSet<>();
            for (Object o : raw) {
                if (!(o instanceof Map<?, ?> m)) throw HrException.invalid("INVALID_SCOPE", "Each condition needs a kind and a value.");
                String rs = String.valueOf(m.get("scope")), rv = m.get("value") == null ? "" : String.valueOf(m.get("value")).trim();
                if (!SCOPES.contains(rs) || "ALL".equals(rs)) throw HrException.invalid("INVALID_SCOPE", "A condition is one of " + new TreeSet<>(SCOPES.stream().filter(x -> !x.equals("ALL")).toList()) + ".");
                if (rv.isEmpty() || rv.length() > 120) throw HrException.invalid("INVALID_SCOPE", "Give each condition a value.");
                if ("DEPARTMENT".equals(rs) && !mongo.exists(Query.query(org(c.org()).and("_id").is(rv)), com.prowosma.backend.hr.model.HrDepartment.class)) throw HrException.invalid("INVALID_SCOPE", "That department doesn't exist.");
                if ("DESIGNATION".equals(rs) && !mongo.exists(Query.query(org(c.org()).and("_id").is(rv)), com.prowosma.backend.hr.model.HrDesignation.class)) throw HrException.invalid("INVALID_SCOPE", "That designation doesn't exist.");
                if (!seen.add(rs + ":" + rv.toLowerCase())) continue;
                HrAnnouncement.Rule r = new HrAnnouncement.Rule(); r.setScope(rs); r.setValue(rv); rules.add(r);
            }
            scope = rules.get(0).getScope(); sv = rules.get(0).getValue();
        }
        if (id == null) {
            String kind = b.get("kind") == null ? "ANNOUNCEMENT" : String.valueOf(b.get("kind"));
            if (!kind.equals("ANNOUNCEMENT") && !kind.equals("POLICY")) throw HrException.invalid("INVALID_KIND", "It is an ANNOUNCEMENT or a POLICY.");
            a.setId(UUID.randomUUID().toString()); a.setOrganizationId(c.org()); a.setKind(kind); a.setCreatedBy(c.email()); a.setCreatedAt(Instant.now());
        } else {
            if (a.isArchived()) throw HrException.conflict("ARCHIVED", "It is archived and can't be edited.");
            if ("POLICY".equals(a.getKind()) && !a.getBody().equals(body)) a.setVersion(a.getVersion() + 1);
        }
        a.setTitle(title); a.setBody(body); a.setScope(scope); a.setScopeValue(sv); a.setCategory(category); a.setRules(rules); a.setMatch(match);
        mongo.save(a);
        return view(a, false);
    }

    public Map<String, Object> archive(HrContext.Ctx c, String id) {
        c.requireAdmin();
        HrAnnouncement a = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id)), new Update().set("archived", true), org.springframework.data.mongodb.core.FindAndModifyOptions.options().returnNew(true), HrAnnouncement.class);
        if (a == null) throw HrException.notFound("announcement");
        return view(a, false);
    }

    /** What I should see, newest first. HR sees everything, archived included when asked. */
    public List<Map<String, Object>> list(HrContext.Ctx c, boolean includeArchived) {
        HrEmployee me = c.employeeId() == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(c.employeeId())), HrEmployee.class);
        Query q = Query.query(org(c.org()));
        if (!(c.admin() && includeArchived)) q.addCriteria(Criteria.where("archived").is(false));
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrAnnouncement a : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(300), HrAnnouncement.class)) {
            if (!c.admin() && (me == null || !applies(a, me))) continue;
            boolean ack = me != null && "POLICY".equals(a.getKind()) && mongo.exists(Query.query(Criteria.where("_id").is(ackId(a.getId(), a.getVersion(), me.getId()))), HrAcknowledgment.class);
            out.add(view(a, ack));
        }
        return out;
    }

    public Map<String, Object> acknowledge(HrContext.Ctx c, String id) {
        if (c.employeeId() == null) throw HrException.forbidden("You don't have an employee record.");
        HrEmployee me = mongo.findOne(Query.query(org(c.org()).and("_id").is(c.employeeId())), HrEmployee.class);
        HrAnnouncement a = mongo.findOne(Query.query(org(c.org()).and("_id").is(id).and("kind").is("POLICY").and("archived").is(false)), HrAnnouncement.class);
        if (a == null || me == null || !applies(a, me)) throw HrException.notFound("policy");
        HrAcknowledgment k = new HrAcknowledgment();
        k.setId(ackId(a.getId(), a.getVersion(), me.getId())); k.setOrganizationId(c.org()); k.setAnnouncementId(a.getId()); k.setVersion(a.getVersion()); k.setEmployeeId(me.getId()); k.setAt(Instant.now());
        try { mongo.insert(k); } catch (DuplicateKeyException dup) { /* already acknowledged this version: same result */ }
        return view(a, true);
    }

    /** Who has and hasn't acknowledged the current version. HR only. */
    public Map<String, Object> status(HrContext.Ctx c, String id) {
        c.requireAdmin();
        HrAnnouncement a = mongo.findOne(Query.query(org(c.org()).and("_id").is(id).and("kind").is("POLICY")), HrAnnouncement.class);
        if (a == null) throw HrException.notFound("policy");
        Set<String> done = new HashSet<>();
        for (HrAcknowledgment k : mongo.find(Query.query(org(c.org()).and("announcementId").is(id).and("version").is(a.getVersion())), HrAcknowledgment.class)) done.add(k.getEmployeeId());
        List<Map<String, Object>> waiting = new ArrayList<>();
        long total = 0;
        for (HrEmployee e : mongo.find(Query.query(org(c.org()).and("status").ne("TERMINATED")).with(Sort.by("lastName")).limit(5000), HrEmployee.class)) {
            if (!applies(a, e)) continue;
            total++;
            if (!done.contains(e.getId())) waiting.add(Map.of("employeeId", e.getId(), "name", (e.getFirstName() + " " + e.getLastName()).trim()));
        }
        return Map.of("id", id, "version", a.getVersion(), "audience", total, "acknowledged", total - waiting.size(), "waiting", waiting);
    }
}
