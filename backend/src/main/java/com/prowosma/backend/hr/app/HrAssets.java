package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrAsset;
import com.prowosma.backend.hr.model.HrEmployee;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Company assets issued to people. HR keeps the register; a person can see what they currently hold. Issuing and returning are conditional updates on the
 * asset's state, so an item can't be handed to two people or returned twice. A leaver can still return items; nothing can be issued to them.
 */
@Service
public class HrAssets {
    static final Set<String> CATEGORIES = Set.of("LAPTOP", "PHONE", "ACCESS", "VEHICLE", "OTHER");
    private final MongoTemplate mongo;

    public HrAssets(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    private HrEmployee employee(HrContext.Ctx c, String id) {
        HrEmployee e = id == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        return e;
    }

    private HrAsset asset(HrContext.Ctx c, String id) {
        HrAsset a = id == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrAsset.class);
        if (a == null) throw HrException.notFound("asset");
        return a;
    }

    private Map<String, Object> view(HrAsset a, Map<String, String> names, boolean withLog) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId()); m.put("tag", a.getTag()); m.put("name", a.getName()); m.put("category", a.getCategory()); m.put("notes", a.getNotes()); m.put("status", a.getStatus());
        m.put("holderEmployeeId", a.getHolderEmployeeId()); m.put("holderName", a.getHolderEmployeeId() == null ? null : names.get(a.getHolderEmployeeId())); m.put("issuedOn", a.getIssuedOn());
        if (withLog) {
            List<Map<String, Object>> log = new ArrayList<>();
            for (HrAsset.Entry e : a.getLog()) { Map<String, Object> x = new LinkedHashMap<>(); x.put("action", e.getAction()); x.put("person", e.getEmployeeId() == null ? null : names.get(e.getEmployeeId())); x.put("on", e.getOn()); x.put("by", e.getBy()); x.put("note", e.getNote()); log.add(x); }
            m.put("history", log);
        }
        return m;
    }

    private Map<String, String> names(String org) {
        Map<String, String> n = new HashMap<>();
        for (HrEmployee e : mongo.find(Query.query(org(org)), HrEmployee.class)) n.put(e.getId(), (e.getFirstName() + " " + e.getLastName()).trim() + ("TERMINATED".equals(e.getStatus()) ? " (left)" : ""));
        return n;
    }

    private static String text(Object v, int max, boolean required, String label) {
        String t = v == null ? "" : String.valueOf(v).trim();
        if (t.isEmpty()) { if (required) throw HrException.invalid("INVALID_TEXT", label + " is required."); return null; }
        if (t.length() > max || t.chars().anyMatch(Character::isISOControl)) throw HrException.invalid("INVALID_TEXT", label + " can be at most " + max + " characters.");
        return t;
    }

    public Map<String, Object> create(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        String tag = text(b.get("tag"), 40, true, "The tag").toUpperCase(Locale.ROOT);
        if (!tag.matches("[A-Z0-9][A-Z0-9._-]*")) throw HrException.invalid("INVALID_TAG", "Use letters, digits, dots, dashes and underscores for the tag.");
        String cat = b.get("category") == null ? "OTHER" : String.valueOf(b.get("category"));
        if (!CATEGORIES.contains(cat)) throw HrException.invalid("INVALID_CATEGORY", "Choose a category: " + new TreeSet<>(CATEGORIES) + ".");
        HrAsset a = new HrAsset();
        a.setId(UUID.randomUUID().toString()); a.setOrganizationId(c.org()); a.setTag(tag); a.setName(text(b.get("name"), 100, true, "The name")); a.setCategory(cat); a.setNotes(text(b.get("notes"), 300, false, "Notes"));
        a.setCreatedBy(c.email()); a.setCreatedAt(Instant.now());
        try { mongo.insert(a); } catch (DuplicateKeyException e) { throw HrException.conflict("TAG_TAKEN", "An asset with that tag already exists."); }
        return view(a, Map.of(), true);
    }

    public List<Map<String, Object>> list(HrContext.Ctx c, String status) {
        c.requireAdmin();
        Criteria cr = org(c.org());
        if (status != null && !status.isBlank()) { if (!Set.of("AVAILABLE", "ISSUED", "RETIRED").contains(status)) throw HrException.invalid("INVALID_STATUS", "Status must be available, issued or retired."); cr = cr.and("status").is(status); }
        Map<String, String> n = names(c.org());
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrAsset a : mongo.find(Query.query(cr).with(Sort.by("tag")).limit(1000), HrAsset.class)) out.add(view(a, n, false));
        return out;
    }

    public Map<String, Object> one(HrContext.Ctx c, String id) { c.requireAdmin(); return view(asset(c, id), names(c.org()), true); }

    public Map<String, Object> issue(HrContext.Ctx c, String id, String employeeId, String note) {
        c.requireAdmin();
        asset(c, id);
        HrEmployee e = employee(c, employeeId);
        if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This person has left; nothing can be issued to them.");
        HrAsset.Entry en = entry("ISSUED", employeeId, c, text(note, 300, false, "Note"));
        HrAsset won = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").is("AVAILABLE")),
                new Update().set("status", "ISSUED").set("holderEmployeeId", employeeId).set("issuedOn", en.getOn()).push("log", en), FindAndModifyOptions.options().returnNew(true), HrAsset.class);
        if (won == null) throw HrException.conflict("NOT_AVAILABLE", "This asset isn't available: it is already issued or retired.");
        return view(won, names(c.org()), true);
    }

    public Map<String, Object> giveBack(HrContext.Ctx c, String id, String note, String expectedHolder) {
        c.requireAdmin();
        HrAsset a = asset(c, id);
        if (expectedHolder != null && !expectedHolder.isBlank() && !expectedHolder.equals(a.getHolderEmployeeId())) throw HrException.conflict("HOLDER_CHANGED", "This item is no longer with that person. Reload and check who has it.");
        HrAsset.Entry en = entry("RETURNED", a.getHolderEmployeeId(), c, text(note, 300, false, "Note"));
        HrAsset won = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").is("ISSUED").and("holderEmployeeId").is(a.getHolderEmployeeId())),
                new Update().set("status", "AVAILABLE").unset("holderEmployeeId").unset("issuedOn").push("log", en), FindAndModifyOptions.options().returnNew(true), HrAsset.class);
        if (won == null) throw HrException.conflict("NOT_ISSUED", "This asset isn't issued to anyone, or it was just handed to someone else.");
        return view(won, names(c.org()), true);
    }

    /**
     * Takes an item out of use (lost, written off, sold). An item that is out with someone can be retired too, so a lost laptop is recorded as lost
     * rather than as returned; that needs a note, and the log keeps who held it.
     */
    public Map<String, Object> retire(HrContext.Ctx c, String id, String note) {
        c.requireAdmin();
        HrAsset a = asset(c, id);
        String why = text(note, 300, "ISSUED".equals(a.getStatus()), "A note saying what happened to it");
        HrAsset.Entry en = entry("RETIRED", a.getHolderEmployeeId(), c, why);
        HrAsset won = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").is(a.getStatus()).and("holderEmployeeId").is(a.getHolderEmployeeId())),
                new Update().set("status", "RETIRED").unset("holderEmployeeId").unset("issuedOn").push("log", en), FindAndModifyOptions.options().returnNew(true), HrAsset.class);
        if (won == null) throw HrException.conflict("CHANGED", "This asset was changed by someone else. Reload and try again.");
        return view(won, names(c.org()), true);
    }

    private static HrAsset.Entry entry(String action, String employeeId, HrContext.Ctx c, String note) {
        HrAsset.Entry e = new HrAsset.Entry(); e.setAction(action); e.setEmployeeId(employeeId); e.setOn(LocalDate.now().toString()); e.setBy(c.email()); e.setNote(note);
        return e;
    }

    /** What a person holds now. HR and the person themselves. */
    public List<Map<String, Object>> heldBy(HrContext.Ctx c, String employeeId) {
        HrEmployee e = employee(c, employeeId);
        if (!c.admin() && !e.getId().equals(c.employeeId())) throw HrException.notFound("employee");
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrAsset a : mongo.find(Query.query(org(c.org()).and("holderEmployeeId").is(employeeId).and("status").is("ISSUED")).with(Sort.by("tag")), HrAsset.class)) out.add(view(a, Map.of(), false));
        return out;
    }

    /** Items still held by people who have left: what offboarding must recover. */
    public List<Map<String, Object>> unreturned(HrContext.Ctx c) {
        c.requireAdmin();
        Map<String, String> n = names(c.org());
        Set<String> left = new HashSet<>();
        for (HrEmployee e : mongo.find(Query.query(org(c.org()).and("status").is("TERMINATED")), HrEmployee.class)) left.add(e.getId());
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrAsset a : mongo.find(Query.query(org(c.org()).and("status").is("ISSUED")).with(Sort.by("tag")).limit(2000), HrAsset.class))
            if (left.contains(a.getHolderEmployeeId())) out.add(view(a, n, false));
        return out;
    }
}
