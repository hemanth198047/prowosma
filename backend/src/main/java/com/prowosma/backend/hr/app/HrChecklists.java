package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.*;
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

/** Onboarding and offboarding checklists: templates, starting one for an employee, and completing tasks by the right person. */
@Service
public class HrChecklists {
    static final Set<String> KINDS = Set.of("ONBOARDING", "OFFBOARDING"), ASSIGNEES = Set.of("HR", "MANAGER", "EMPLOYEE");
    private final MongoTemplate mongo;
    private final HrService hr;

    public HrChecklists(MongoTemplate mongo, HrService hr) { this.mongo = mongo; this.hr = hr; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    // ───────────── templates ─────────────
    public List<Map<String, Object>> templates(HrContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrChecklistTemplate t : mongo.find(Query.query(org(c.org())).with(Sort.by("kind", "name")), HrChecklistTemplate.class)) out.add(tview(t));
        return out;
    }

    private Map<String, Object> tview(HrChecklistTemplate t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId()); m.put("name", t.getName()); m.put("kind", t.getKind()); m.put("active", t.isActive());
        List<Map<String, Object>> items = new ArrayList<>();
        for (HrChecklistTemplate.Item i : t.getItems()) items.add(Map.of("title", i.getTitle(), "assignee", i.getAssignee(), "dueAfterDays", i.getDueAfterDays()));
        m.put("items", items);
        return m;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> saveTemplate(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        HrChecklistTemplate t;
        if (id == null) { t = new HrChecklistTemplate(); t.setOrganizationId(c.org()); }
        else { t = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrChecklistTemplate.class); if (t == null) throw HrException.notFound("checklist template"); }
        if (id == null || b.containsKey("name")) { String n = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim(); if (n.isEmpty() || n.length() > 100) throw HrException.invalid("INVALID_NAME", "Enter a name of at most 100 characters."); t.setName(n); }
        if (id == null || b.containsKey("kind")) { String k = String.valueOf(b.get("kind")); if (!KINDS.contains(k)) throw HrException.invalid("INVALID_KIND", "The kind must be ONBOARDING or OFFBOARDING."); if (id != null && !k.equals(t.getKind())) throw HrException.invalid("KIND_FIXED", "A template's kind can't be changed."); t.setKind(k); }
        if (b.containsKey("active")) t.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
        if (id == null || b.containsKey("items")) {
            if (!(b.get("items") instanceof List<?> raw) || raw.isEmpty() || raw.size() > 50) throw HrException.invalid("INVALID_ITEMS", "Add between 1 and 50 tasks.");
            List<HrChecklistTemplate.Item> items = new ArrayList<>();
            for (Object o : raw) {
                if (!(o instanceof Map<?, ?> m)) throw HrException.invalid("INVALID_ITEMS", "Each task needs a title and an owner.");
                String title = m.get("title") == null ? "" : String.valueOf(m.get("title")).trim();
                String who = String.valueOf(m.get("assignee"));
                if (title.isEmpty() || title.length() > 200) throw HrException.invalid("INVALID_ITEMS", "Each task needs a title of at most 200 characters.");
                if (!ASSIGNEES.contains(who)) throw HrException.invalid("INVALID_ITEMS", "A task's owner must be HR, MANAGER or EMPLOYEE.");
                int due;
                try { due = m.get("dueAfterDays") == null ? 0 : Integer.parseInt(String.valueOf(m.get("dueAfterDays")).trim()); } catch (NumberFormatException e) { due = -1; }
                if (due < 0 || due > 365) throw HrException.invalid("INVALID_ITEMS", "Days until due must be between 0 and 365.");
                HrChecklistTemplate.Item i = new HrChecklistTemplate.Item(); i.setTitle(title); i.setAssignee(who); i.setDueAfterDays(due); items.add(i);
            }
            t.setItems(items);
        }
        mongo.save(t);
        return tview(t);
    }

    // ───────────── instances ─────────────
    private HrEmployee employee(HrContext.Ctx c, String id) {
        HrEmployee e = id == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        return e;
    }

    private boolean sees(HrContext.Ctx c, HrEmployee e) { return e.getId().equals(c.employeeId()) || hr.canManage(c, e); }

    public Map<String, Object> start(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        c.requireAdmin();
        HrEmployee e = employee(c, employeeId);
        HrChecklistTemplate t = mongo.findOne(Query.query(org(c.org()).and("_id").is(String.valueOf(b.get("templateId")))), HrChecklistTemplate.class);
        if (t == null) throw HrException.invalid("TEMPLATE_NOT_FOUND", "That checklist template doesn't exist.");
        if (!t.isActive()) throw HrException.invalid("TEMPLATE_INACTIVE", "That checklist template is switched off.");
        if ("TERMINATED".equals(e.getStatus()) && "ONBOARDING".equals(t.getKind())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This person has left, so there is nobody to onboard.");
        LocalDate start;
        try { start = b.get("startDate") == null || String.valueOf(b.get("startDate")).isBlank() ? LocalDate.now() : LocalDate.parse(String.valueOf(b.get("startDate")).trim()); }
        catch (RuntimeException ex) { throw HrException.invalid("INVALID_DATE", "The start date must be a date like 2026-01-31."); }
        HrChecklist cl = new HrChecklist();
        cl.setId(c.org() + ":" + e.getId() + ":" + t.getId()); cl.setOrganizationId(c.org()); cl.setEmployeeId(e.getId()); cl.setTemplateId(t.getId());
        cl.setName(t.getName()); cl.setKind(t.getKind()); cl.setStartDate(start.toString()); cl.setCreatedBy(c.email()); cl.setCreatedAt(Instant.now());
        try { mongo.insert(cl); } catch (DuplicateKeyException d) { throw HrException.conflict("ALREADY_STARTED", "This checklist was already started for this person."); }
        try {
            int pos = 0;
            for (HrChecklistTemplate.Item i : t.getItems()) {
                HrChecklistTask k = new HrChecklistTask();
                k.setOrganizationId(c.org()); k.setChecklistId(cl.getId()); k.setEmployeeId(e.getId()); k.setPosition(pos++); k.setTitle(i.getTitle()); k.setAssignee(i.getAssignee());
                k.setDueDate(start.plusDays(i.getDueAfterDays()).toString());
                mongo.insert(k);
            }
        } catch (RuntimeException ex) {
            mongo.remove(Query.query(Criteria.where("checklistId").is(cl.getId())), HrChecklistTask.class); mongo.remove(Query.query(Criteria.where("_id").is(cl.getId())), HrChecklist.class);
            throw ex;
        }
        HrEvent v = new HrEvent(); v.setOrganizationId(c.org()); v.setEmployeeId(e.getId()); v.setType(t.getKind() + "_STARTED"); v.setEffectiveDate(start.toString()); v.setToValue(t.getName()); v.setBy(c.email()); v.setAt(Instant.now());
        mongo.insert(v);
        return view(c, cl, e);
    }

    public List<Map<String, Object>> forEmployee(HrContext.Ctx c, String employeeId) {
        HrEmployee e = employee(c, employeeId);
        if (!sees(c, e)) throw HrException.notFound("employee");
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrChecklist cl : mongo.find(Query.query(org(c.org()).and("employeeId").is(employeeId)).with(Sort.by("createdAt")), HrChecklist.class)) out.add(view(c, cl, e));
        return out;
    }

    private Map<String, Object> view(HrContext.Ctx c, HrChecklist cl, HrEmployee e) {
        List<Map<String, Object>> tasks = new ArrayList<>();
        int done = 0;
        for (HrChecklistTask k : mongo.find(Query.query(org(c.org()).and("checklistId").is(cl.getId())).with(Sort.by("position")), HrChecklistTask.class)) {
            tasks.add(taskView(c, k, e)); if (k.isDone()) done++;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", cl.getId()); m.put("name", cl.getName()); m.put("kind", cl.getKind()); m.put("startDate", cl.getStartDate()); m.put("employeeId", e.getId());
        m.put("status", cl.isCancelled() ? "CANCELLED" : (done == tasks.size() && !tasks.isEmpty() ? "COMPLETE" : "OPEN"));
        m.put("done", done); m.put("total", tasks.size()); m.put("tasks", tasks);
        return m;
    }

    private boolean mayDo(HrContext.Ctx c, HrChecklistTask k, HrEmployee e) {
        if (c.admin()) return true;
        return switch (k.getAssignee()) {
            case "EMPLOYEE" -> e.getId().equals(c.employeeId());
            case "MANAGER" -> !e.getId().equals(c.employeeId()) && hr.canManage(c, e);
            default -> false;
        };
    }

    private Map<String, Object> taskView(HrContext.Ctx c, HrChecklistTask k, HrEmployee e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", k.getId()); m.put("title", k.getTitle()); m.put("assignee", k.getAssignee()); m.put("dueDate", k.getDueDate()); m.put("done", k.isDone());
        m.put("doneBy", k.getDoneBy()); m.put("doneAt", k.getDoneAt()); m.put("note", k.getNote()); m.put("canComplete", !k.isDone() && mayDo(c, k, e));
        return m;
    }

    private HrChecklistTask task(HrContext.Ctx c, String id) {
        HrChecklistTask k = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrChecklistTask.class);
        if (k == null) throw HrException.notFound("task");
        return k;
    }

    public Map<String, Object> complete(HrContext.Ctx c, String id, String note) {
        HrChecklistTask k = task(c, id);
        HrEmployee e = employee(c, k.getEmployeeId());
        if (!sees(c, e)) throw HrException.notFound("task");
        if (!mayDo(c, k, e)) throw HrException.forbidden("This task is for " + ("HR".equals(k.getAssignee()) ? "HR" : "MANAGER".equals(k.getAssignee()) ? "the person's manager" : "the employee") + ".");
        if (note != null && note.length() > 300) throw HrException.invalid("INVALID_NOTE", "The note can be at most 300 characters.");
        HrChecklist cl = mongo.findOne(Query.query(Criteria.where("_id").is(k.getChecklistId())), HrChecklist.class);
        if (cl == null || cl.isCancelled()) throw HrException.conflict("CANCELLED", "This checklist was cancelled.");
        HrChecklistTask won = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("done").is(false)),
                new Update().set("done", true).set("doneBy", c.email()).set("doneAt", Instant.now().toString()).set("note", note == null || note.isBlank() ? null : note.trim()),
                FindAndModifyOptions.options().returnNew(true), HrChecklistTask.class);
        if (won == null) throw HrException.conflict("ALREADY_DONE", "This task was already completed.");
        return taskView(c, won, e);
    }

    public Map<String, Object> reopen(HrContext.Ctx c, String id) {
        c.requireAdmin();
        HrChecklistTask k = task(c, id);
        HrChecklistTask got = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("done").is(true)), new Update().set("done", false).unset("doneBy").unset("doneAt").unset("note"),
                FindAndModifyOptions.options().returnNew(true), HrChecklistTask.class);
        if (got == null) throw HrException.conflict("NOT_DONE", "This task isn't completed.");
        return taskView(c, got, employee(c, k.getEmployeeId()));
    }

    public Map<String, Object> cancel(HrContext.Ctx c, String id) {
        c.requireAdmin();
        HrChecklist cl = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("cancelled").is(false)), new Update().set("cancelled", true), FindAndModifyOptions.options().returnNew(true), HrChecklist.class);
        if (cl == null) throw HrException.conflict("NOT_CANCELLABLE", "That checklist doesn't exist or is already cancelled.");
        return view(c, cl, employee(c, cl.getEmployeeId()));
    }

    /** Open tasks the caller can do, soonest due first. */
    public List<Map<String, Object>> myTasks(HrContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> cancelled = new HashSet<>();
        for (HrChecklist cl : mongo.find(Query.query(org(c.org()).and("cancelled").is(true)), HrChecklist.class)) cancelled.add(cl.getId());
        Map<String, HrEmployee> cache = new HashMap<>();
        for (HrChecklistTask k : mongo.find(Query.query(org(c.org()).and("done").is(false)).with(Sort.by("dueDate")).limit(2000), HrChecklistTask.class)) {
            if (cancelled.contains(k.getChecklistId())) continue;
            HrEmployee e = cache.computeIfAbsent(k.getEmployeeId(), x -> mongo.findOne(Query.query(org(c.org()).and("_id").is(x)), HrEmployee.class));
            if (e == null || !mayDo(c, k, e)) continue;
            Map<String, Object> m = taskView(c, k, e);
            m.put("employeeId", e.getId()); m.put("employee", (e.getFirstName() + " " + e.getLastName()).trim()); m.put("checklist", k.getChecklistId());
            out.add(m);
            if (out.size() >= 500) break;
        }
        return out;
    }
}
