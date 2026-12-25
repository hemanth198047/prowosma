package com.prowosma.backend.hr.app;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.*;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Employee and manager self-service (HR-013).
 * <ul>
 *   <li>{@link #home}: one page for the signed-in person: their own balances, requests, tasks, policies waiting, helpdesk, documents that expire.</li>
 *   <li>{@link #team}: for a manager, the people below them: who is away, what waits for their decision, probation ending, work anniversaries, overdue tasks.
 *       It shows only what a manager may already see of their reports (names, dates of joining and probation); no pay, no date of birth, no national id, no leave reasons.</li>
 *   <li>change requests: a person asks for a change to a protected detail of their own record (name, date of birth, national id); HR decides. Nothing changes until approved,
 *       and HR cannot decide its own request.</li>
 * </ul>
 */
@Service
public class HrSelfService {
    /** Protected fields an employee may ask HR to change. Everything else is either self-editable already or HR-only. */
    static final Set<String> REQUESTABLE = Set.of("firstName", "lastName", "dateOfBirth", "nationalId");
    private final MongoTemplate mongo;
    private final HrService hr;
    private final HrLeave leave;
    private final HrAnnouncements announcements;
    private final HrChecklists checklists;

    public HrSelfService(MongoTemplate mongo, HrService hr, HrLeave leave, HrAnnouncements announcements, HrChecklists checklists) {
        this.mongo = mongo; this.hr = hr; this.leave = leave; this.announcements = announcements; this.checklists = checklists;
    }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String name(HrEmployee e) { return (e.getFirstName() + " " + e.getLastName()).trim(); }

    private HrEmployee mine(HrContext.Ctx c) {
        if (c.employeeId() == null) throw HrException.notFound("employee record");
        HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(c.employeeId())), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee record");
        return e;
    }

    // ---------------------------------------------------------------- my home

    public Map<String, Object> home(HrContext.Ctx c) {
        HrEmployee e = mine(c);
        String today = LocalDate.now().toString();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("employeeId", e.getId()); m.put("name", name(e)); m.put("employeeNumber", e.getEmployeeNumber()); m.put("status", e.getStatus()); m.put("joinDate", e.getJoinDate());
        m.put("probationEndDate", "PROBATION".equals(e.getStatus()) ? e.getProbationEndDate() : null);
        if (e.getManagerId() != null) {
            HrEmployee boss = mongo.findOne(Query.query(org(c.org()).and("_id").is(e.getManagerId())), HrEmployee.class);
            m.put("manager", boss == null ? null : name(boss));
        } else m.put("manager", null);

        m.put("leaveBalances", leave.balances(c, null, LocalDate.now().getYear()));
        List<Map<String, Object>> myLeave = leave.list(c, "mine", null);
        m.put("pendingLeave", myLeave.stream().filter(r -> "PENDING".equals(r.get("status"))).count());
        m.put("upcomingLeave", myLeave.stream().filter(r -> "APPROVED".equals(r.get("status")) && String.valueOf(r.get("toDate")).compareTo(today) >= 0).sorted(Comparator.comparing(r -> String.valueOf(r.get("fromDate")))).limit(5).toList());

        m.put("openTasks", checklists.myTasks(c).size());   // the same list the My tasks page shows
        m.put("policiesToAcknowledge", announcements.list(c, false).stream().filter(a -> "POLICY".equals(a.get("kind")) && Boolean.FALSE.equals(a.get("acknowledged"))).count());
        m.put("openHelpdesk", mongo.count(Query.query(org(c.org()).and("raisedById").is(e.getId()).and("status").ne("CLOSED")), HrHelpdeskTicket.class));
        m.put("pendingAttendanceFixes", mongo.count(Query.query(org(c.org()).and("employeeId").is(e.getId()).and("status").is("PENDING")), HrAttendanceFix.class));
        m.put("pendingChangeRequests", mongo.count(Query.query(org(c.org()).and("employeeId").is(e.getId()).and("status").is("PENDING")), HrChangeRequest.class));

        String soon = LocalDate.now().plusDays(30).toString();
        List<Map<String, Object>> docs = new ArrayList<>();
        for (HrDocument d : mongo.find(Query.query(org(c.org()).and("employeeId").is(e.getId()).and("expiresOn").ne(null).lte(soon)).with(Sort.by("expiresOn")).limit(10), HrDocument.class))
            docs.add(Map.of("id", d.getId(), "title", d.getTitle() == null ? "" : d.getTitle(), "expiresOn", d.getExpiresOn(), "expired", d.getExpiresOn().compareTo(today) < 0));
        m.put("expiringDocuments", docs);
        m.put("isManager", mongo.exists(Query.query(org(c.org()).and("managerId").is(e.getId()).and("status").ne("TERMINATED")), HrEmployee.class));
        return m;
    }

    // ---------------------------------------------------------------- manager dashboard

    /** People the caller manages, directly or lower down the line; HR administrators see everyone. Bounded so bad data cannot run away. */
    private List<HrEmployee> scope(HrContext.Ctx c, boolean directOnly) {
        List<HrEmployee> all = mongo.find(Query.query(org(c.org()).and("status").ne("TERMINATED")).limit(10000), HrEmployee.class);
        if (c.admin() && !directOnly) { all.removeIf(x -> x.getId().equals(c.employeeId())); return all; }
        if (c.employeeId() == null) return List.of();
        Map<String, List<HrEmployee>> byBoss = new HashMap<>();
        for (HrEmployee x : all) if (x.getManagerId() != null) byBoss.computeIfAbsent(x.getManagerId(), k -> new ArrayList<>()).add(x);
        List<HrEmployee> out = new ArrayList<>();
        Set<String> seen = new HashSet<>(); seen.add(c.employeeId());
        Deque<String> queue = new ArrayDeque<>(); queue.add(c.employeeId());
        while (!queue.isEmpty() && out.size() < 5000) {
            String boss = queue.poll();
            for (HrEmployee x : byBoss.getOrDefault(boss, List.of())) {
                if (!seen.add(x.getId())) continue;
                out.add(x);
                if (!directOnly) queue.add(x.getId());
            }
        }
        return out;
    }

    public Map<String, Object> team(HrContext.Ctx c, String view) {
        boolean directOnly = "direct".equals(view);
        List<HrEmployee> people = scope(c, directOnly);
        if (people.isEmpty() && !c.admin()) {
            Map<String, Object> none = new LinkedHashMap<>(); none.put("people", 0); none.put("manages", false);
            return none;
        }
        Set<String> ids = new HashSet<>(); Map<String, HrEmployee> byId = new HashMap<>();
        for (HrEmployee p : people) { ids.add(p.getId()); byId.put(p.getId(), p); }
        LocalDate today = LocalDate.now();
        String t = today.toString();

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("manages", true); m.put("people", people.size()); m.put("scope", directOnly ? "direct" : "all");

        // who is away today or in the next 14 days (approved leave only; the reason is never shown)
        List<Map<String, Object>> away = new ArrayList<>();
        int awayToday = 0;
        for (HrLeaveRequest r : mongo.find(Query.query(org(c.org()).and("employeeId").in(ids).and("status").is("APPROVED").and("toDate").gte(t).and("fromDate").lte(today.plusDays(14).toString())).with(Sort.by("fromDate")).limit(1000), HrLeaveRequest.class)) {
            HrEmployee e = byId.get(r.getEmployeeId());
            if (e == null) continue;
            if ("PENDING".equals(r.getStatus())) continue;
            boolean now = r.getFromDate().compareTo(t) <= 0;
            if (now) awayToday++;
            away.add(Map.of("employeeId", e.getId(), "employee", name(e), "fromDate", r.getFromDate(), "toDate", r.getToDate(), "halfDay", r.isHalfDay(), "awayToday", now));
        }
        m.put("awayToday", awayToday); m.put("away", away);
        // everything waiting for a decision, whenever it starts (not only the next two weeks)
        m.put("pendingLeave", mongo.count(Query.query(org(c.org()).and("employeeId").in(ids).and("status").is("PENDING")), HrLeaveRequest.class));
        m.put("pendingAttendanceFixes", mongo.count(Query.query(org(c.org()).and("employeeId").in(ids).and("status").is("PENDING")), HrAttendanceFix.class));

        List<Map<String, Object>> probation = new ArrayList<>(), anniversaries = new ArrayList<>(), newJoiners = new ArrayList<>();
        for (HrEmployee e : people) {
            if ("PROBATION".equals(e.getStatus()) && e.getProbationEndDate() != null && e.getProbationEndDate().compareTo(today.plusDays(30).toString()) <= 0)
                probation.add(Map.of("employeeId", e.getId(), "employee", name(e), "probationEndDate", e.getProbationEndDate(), "overdue", e.getProbationEndDate().compareTo(t) < 0));
            try {
                LocalDate j = LocalDate.parse(e.getJoinDate());
                if (j.isAfter(today.minusDays(31)) && !j.isAfter(today)) newJoiners.add(Map.of("employeeId", e.getId(), "employee", name(e), "joinDate", e.getJoinDate()));
                LocalDate next = j.withYear(today.getYear());
                if (next.isBefore(today)) next = next.plusYears(1);
                int years = next.getYear() - j.getYear();   // counted from the next anniversary date, so one that falls after New Year is still found
                if (years >= 1 && !next.isAfter(today.plusDays(30))) anniversaries.add(Map.of("employeeId", e.getId(), "employee", name(e), "date", next.toString(), "years", years));
            } catch (RuntimeException ignored) { /* a bad join date just leaves the person off this list */ }
        }
        probation.sort(Comparator.comparing(x -> String.valueOf(x.get("probationEndDate"))));
        anniversaries.sort(Comparator.comparing(x -> String.valueOf(x.get("date"))));
        m.put("probationEnding", probation); m.put("anniversaries", anniversaries); m.put("newJoiners", newJoiners);

        // onboarding/offboarding steps for people on this team that are overdue (steps assigned to managers are listed first)
        List<Map<String, Object>> overdue = new ArrayList<>();
        Set<String> cancelled = new HashSet<>();
        for (HrChecklist cl : mongo.find(Query.query(org(c.org()).and("cancelled").is(true)), HrChecklist.class)) cancelled.add(cl.getId());
        for (HrChecklistTask k : mongo.find(Query.query(org(c.org()).and("employeeId").in(ids).and("done").is(false).and("dueDate").lt(t)).with(Sort.by("dueDate")).limit(200), HrChecklistTask.class)) {
            HrEmployee e = byId.get(k.getEmployeeId());
            if (e != null && !cancelled.contains(k.getChecklistId())) overdue.add(Map.of("employeeId", e.getId(), "employee", name(e), "title", k.getTitle() == null ? "" : k.getTitle(), "dueDate", k.getDueDate(), "assignee", k.getAssignee() == null ? "" : k.getAssignee()));
        }
        m.put("overdueTasks", overdue.stream().limit(25).toList());

        Map<String, Long> byType = new TreeMap<>();
        for (HrEmployee e : people) byType.merge(e.getEmploymentType() == null ? "UNKNOWN" : e.getEmploymentType(), 1L, Long::sum);
        m.put("byEmploymentType", byType);
        return m;
    }

    // ---------------------------------------------------------------- change requests

    private static String clean(String field, Object v) {
        String s = v == null ? "" : String.valueOf(v).trim();
        int max = switch (field) { case "nationalId" -> 40; default -> 80; };
        if (s.length() > max) throw HrException.invalid("INVALID_" + field.toUpperCase(Locale.ROOT), field + " is too long.");
        return s;
    }

    private static String currentValue(HrEmployee e, String f) {
        return switch (f) { case "firstName" -> e.getFirstName(); case "lastName" -> e.getLastName(); case "dateOfBirth" -> e.getDateOfBirth(); default -> e.getNationalId(); };
    }

    public Map<String, Object> submit(HrContext.Ctx c, Map<String, Object> b) {
        HrEmployee e = mine(c);
        if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This person has left; their record can no longer be changed.");
        Object raw = b.get("changes");
        if (!(raw instanceof Map<?, ?> ch) || ch.isEmpty()) throw HrException.invalid("NOTHING_REQUESTED", "Say what you want changed.");
        Map<String, String> requested = new LinkedHashMap<>(), current = new LinkedHashMap<>();
        for (Map.Entry<?, ?> en : ch.entrySet()) {
            String f = String.valueOf(en.getKey());
            if (!REQUESTABLE.contains(f)) throw HrException.invalid("FIELD_NOT_REQUESTABLE", "\"" + f + "\" can't be requested here. You can ask for: " + new TreeSet<>(REQUESTABLE) + ".");
            String v = clean(f, en.getValue());
            if (("firstName".equals(f) || "lastName".equals(f)) && v.isEmpty()) throw HrException.invalid("INVALID_" + f.toUpperCase(Locale.ROOT), "Name can't be empty.");
            if ("dateOfBirth".equals(f) && !v.isEmpty()) {
                try { if (!LocalDate.parse(v).isBefore(LocalDate.now())) throw new IllegalArgumentException(); }
                catch (RuntimeException x) { throw HrException.invalid("INVALID_DATEOFBIRTH", "Date of birth must be a past date as YYYY-MM-DD."); }
            }
            if (Objects.equals(v, currentValue(e, f) == null ? "" : currentValue(e, f))) continue;
            requested.put(f, v); current.put(f, currentValue(e, f));
        }
        if (requested.isEmpty()) throw HrException.invalid("NO_CHANGE", "That is already what is on record.");
        String reason = b.get("reason") == null ? "" : String.valueOf(b.get("reason")).trim();
        if (reason.isEmpty() || reason.length() > 500) throw HrException.invalid("REASON_REQUIRED", "Give a short reason (up to 500 characters) so HR can check it.");
        if (mongo.exists(Query.query(org(c.org()).and("employeeId").is(e.getId()).and("status").is("PENDING")), HrChangeRequest.class))
            throw HrException.conflict("REQUEST_PENDING", "You already have a change request waiting. Cancel it or wait for HR's decision.");
        HrChangeRequest r = new HrChangeRequest();
        r.setOrganizationId(c.org()); r.setEmployeeId(e.getId()); r.setRequested(requested); r.setCurrent(current); r.setReason(reason); r.setCreatedAt(Instant.now());
        mongo.save(r);
        return view(c, r, e);
    }

    private Map<String, Object> view(HrContext.Ctx c, HrChangeRequest r, HrEmployee e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId()); m.put("employeeId", r.getEmployeeId()); m.put("employee", name(e)); m.put("status", r.getStatus());
        m.put("requested", r.getRequested()); m.put("current", r.getCurrent()); m.put("reason", r.getReason());
        m.put("decisionNote", r.getDecisionNote()); m.put("decidedBy", r.getDecidedBy());
        m.put("createdAt", r.getCreatedAt() == null ? null : r.getCreatedAt().toString()); m.put("decidedAt", r.getDecidedAt() == null ? null : r.getDecidedAt().toString());
        m.put("mine", r.getEmployeeId().equals(c.employeeId()));
        return m;
    }

    /** scope "mine": the caller's own; "all": HR administrators see everyone else's (never their own, which another administrator must decide). */
    public List<Map<String, Object>> list(HrContext.Ctx c, String scope, String status) {
        Criteria cr = org(c.org());
        if ("all".equals(scope)) {
            c.requireAdmin();
            if (c.employeeId() != null) cr = cr.and("employeeId").ne(c.employeeId());
        } else {
            if (c.employeeId() == null) return List.of();
            cr = cr.and("employeeId").is(c.employeeId());
        }
        if (status != null && !status.isBlank()) cr = cr.and("status").is(status);
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, HrEmployee> cache = new HashMap<>();
        for (HrChangeRequest r : mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(300), HrChangeRequest.class)) {
            HrEmployee e = cache.computeIfAbsent(r.getEmployeeId(), k -> mongo.findOne(Query.query(org(c.org()).and("_id").is(k)), HrEmployee.class));
            if (e != null) out.add(view(c, r, e));
        }
        return out;
    }

    private HrChangeRequest load(HrContext.Ctx c, String id) {
        HrChangeRequest r = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrChangeRequest.class);
        if (r == null) throw HrException.notFound("change request");
        return r;
    }

    public Map<String, Object> cancel(HrContext.Ctx c, String id) {
        HrChangeRequest r = load(c, id);
        if (!r.getEmployeeId().equals(c.employeeId())) throw HrException.notFound("change request");
        if (!claim(r, "CANCELLED", c.email(), null)) throw HrException.conflict("ALREADY_DECIDED", "That request has already been decided.");
        maskIdentifiers(r);
        return view(c, load(c, id), mine(c));
    }

    /** Moves PENDING to the new status in one conditional write, so two people deciding at once cannot both win. */
    /** A decided request no longer needs the identifier itself; keep only the last four characters so the history doesn't hold a second copy. */
    private void maskIdentifiers(HrChangeRequest r) {
        if (r.getRequested() == null || !r.getRequested().containsKey("nationalId")) return;
        org.springframework.data.mongodb.core.query.Update u = new org.springframework.data.mongodb.core.query.Update();
        u.set("requested.nationalId", mask(r.getRequested().get("nationalId")));
        if (r.getCurrent() != null && r.getCurrent().get("nationalId") != null) u.set("current.nationalId", mask(r.getCurrent().get("nationalId")));
        mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("organizationId").is(r.getOrganizationId())), u, HrChangeRequest.class);
    }
    private static String mask(String v) { return v == null || v.isEmpty() ? "" : (v.length() <= 4 ? "****" : "****" + v.substring(v.length() - 4)); }

    private boolean claim(HrChangeRequest r, String status, String by, String note) {
        org.springframework.data.mongodb.core.query.Update u = new org.springframework.data.mongodb.core.query.Update().set("status", status).set("decidedBy", by).set("decidedAt", Instant.now());
        if (note != null) u.set("decisionNote", note);
        return mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("organizationId").is(r.getOrganizationId()).and("status").is("PENDING")), u, HrChangeRequest.class).getModifiedCount() == 1;
    }

    public Map<String, Object> decide(HrContext.Ctx c, String id, boolean approve, String note) {
        c.requireAdmin();
        HrChangeRequest r = load(c, id);
        if (r.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't decide your own request. Another HR administrator must.");
        HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(r.getEmployeeId())), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        String n = note == null ? "" : note.trim();
        if (n.length() > 500) throw HrException.invalid("NOTE_TOO_LONG", "Keep the note under 500 characters.");
        if (!approve && n.isEmpty()) throw HrException.invalid("NOTE_REQUIRED", "Say why it is being rejected.");
        if (!"PENDING".equals(r.getStatus())) throw HrException.conflict("ALREADY_DECIDED", "That request has already been decided.");
        if (approve) {
            if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This person has left; their record can no longer be changed.");
            for (Map.Entry<String, String> en : r.getRequested().entrySet()) {
                String now = currentValue(e, en.getKey());
                if (!Objects.equals(now == null ? "" : now, r.getCurrent().get(en.getKey()) == null ? "" : r.getCurrent().get(en.getKey())))
                    throw HrException.conflict("RECORD_CHANGED", "The record changed after this request was made. Ask the employee to submit it again.");
            }
        }
        if (!claim(r, approve ? "APPROVED" : "REJECTED", c.email(), n.isEmpty() ? null : n)) throw HrException.conflict("ALREADY_DECIDED", "That request has already been decided.");
        if (approve) {
            Map<String, Object> change = new LinkedHashMap<>();
            for (Map.Entry<String, String> en : r.getRequested().entrySet()) change.put(en.getKey(), en.getValue().isEmpty() ? null : en.getValue());
            try { hr.update(c, e.getId(), change); }
            catch (RuntimeException ex) {
                // the record could not take the change: put the request back so HR can see it and try again
                mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("organizationId").is(c.org())), new org.springframework.data.mongodb.core.query.Update().set("status", "PENDING").unset("decidedBy").unset("decidedAt").unset("decisionNote"), HrChangeRequest.class);
                throw ex;
            }
        }
        maskIdentifiers(r);
        return view(c, load(c, id), e);
    }
}
