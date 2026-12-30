package com.prowosma.backend.timeplan;

import com.prowosma.backend.model.Task;
import com.prowosma.backend.model.TimeLog;
import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import com.prowosma.backend.schedule.ScheduleService;
import com.prowosma.backend.schedule.TimesheetGuard;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Time entries logged before 25 Dec 2025 have no person. They are kept as they are, in an "unassigned historical" state:
 * never guessed, never deleted, never counted in anyone's timesheet, pay, cost or invoice. An administrator can map them to a
 * person from stated evidence, after a bulk preview; every mapping is audited and can be undone as a batch. Their totals are reported separately.
 */
@Service
public class TimeAttribution {
    static final Set<String> EVIDENCE = Set.of("TIMESHEET_RECORD", "CALENDAR", "TASK_ASSIGNMENT", "PERSON_CONFIRMED", "MANAGER_RECORD", "OTHER");
    private static final int MAX_ROWS = 200;

    private final MongoTemplate mongo; private final OpsStore store; private final TimesheetGuard guard;
    public TimeAttribution(MongoTemplate mongo, OpsStore store, TimesheetGuard guard) { this.mongo = mongo; this.store = store; this.guard = guard; }

    public static boolean blank(String who) { return who == null || who.isBlank(); }
    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
    private static Criteria org(OpsContext.Ctx c) { return Criteria.where("organizationId").is(c.org()); }
    private static Criteria unassigned() { return new Criteria().orOperator(Criteria.where("loggedBy").is(null), Criteria.where("loggedBy").is("")); }
    private OpsContext.Ctx admin(OpsContext.Ctx c) { c.requireManager(); return c; }

    private List<Object[]> scan(OpsContext.Ctx c, String projectId, int limit) {
        Criteria top = org(c).and("timeLogs").elemMatch(unassigned());
        if (!str(projectId).isEmpty()) top = top.and("projectId").is(str(projectId));
        List<Object[]> out = new ArrayList<>();
        for (Task t : mongo.find(Query.query(top).limit(5000), Task.class)) {
            if (t.getTimeLogs() == null) continue;
            for (int i = 0; i < t.getTimeLogs().size(); i++) { TimeLog l = t.getTimeLogs().get(i); if (blank(l.getLoggedBy())) { out.add(new Object[]{t, l, i}); if (out.size() >= limit) return out; } }
        }
        return out;
    }

    private static Map<String, Object> row(Task t, TimeLog l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("taskId", t.getId()); m.put("taskTitle", t.getTitle()); m.put("projectId", t.getProjectId()); m.put("logId", l.getId());
        m.put("minutes", l.getMinutes()); m.put("billable", l.isBillable()); m.put("description", l.getDescription()); m.put("loggedAt", l.getLoggedAt() == null ? null : l.getLoggedAt().toString());
        m.put("invoiced", l.getInvoiceId() != null); m.put("state", "UNASSIGNED_HISTORICAL");
        return m;
    }

    /** The quarantined entries (up to 500 newest), with totals kept apart from every person-based figure. */
    public Map<String, Object> list(OpsContext.Ctx c, String projectId) {
        admin(c);
        List<Object[]> all = scan(c, projectId, 20000);
        long minutes = 0, billable = 0, invoiced = 0; Map<String, long[]> byMonth = new TreeMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object[] o : all) {
            Task t = (Task) o[0]; TimeLog l = (TimeLog) o[1];
            minutes += l.getMinutes(); if (l.isBillable()) billable += l.getMinutes(); if (l.getInvoiceId() != null) invoiced++;
            String mo = l.getLoggedAt() == null ? "unknown" : l.getLoggedAt().toLocalDate().withDayOfMonth(1).toString().substring(0, 7);
            long[] r = byMonth.computeIfAbsent(mo, k -> new long[2]); r[0]++; r[1] += l.getMinutes();
            rows.add(row(t, l));
        }
        rows.sort(Comparator.comparing((Map<String, Object> m) -> String.valueOf(m.get("loggedAt"))).reversed());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", all.size()); out.put("minutes", minutes); out.put("billableMinutes", billable); out.put("invoicedEntries", invoiced);
        out.put("excludedFrom", List.of("timesheets", "utilization", "overtime", "invoices", "person cost and billing"));
        List<Map<String, Object>> months = new ArrayList<>(); byMonth.forEach((k, v) -> months.add(Map.of("month", k, "entries", v[0], "minutes", v[1])));
        out.put("byMonth", months); out.put("entries", rows.size() > 500 ? rows.subList(0, 500) : rows); out.put("truncated", rows.size() > 500);
        out.put("mappedBefore", mongo.count(Query.query(org(c)), "time_attributions"));
        return out;
    }

    /** Exception report: what is still unresolved, by project and month, and why it can't simply be mapped. */
    public Map<String, Object> report(OpsContext.Ctx c) {
        admin(c);
        Map<String, long[]> byProject = new TreeMap<>(); long noProject = 0; List<Map<String, Object>> invoiced = new ArrayList<>();
        for (Object[] o : scan(c, null, 20000)) {
            Task t = (Task) o[0]; TimeLog l = (TimeLog) o[1];
            String p = t.getProjectId() == null ? "(no project)" : t.getProjectId();
            long[] r = byProject.computeIfAbsent(p, k -> new long[3]); r[0]++; r[1] += l.getMinutes(); if (l.isBillable()) r[2] += l.getMinutes();
            if (t.getProjectId() == null) noProject++;
            if (l.getInvoiceId() != null && invoiced.size() < 100) invoiced.add(row(t, l));
        }
        List<Map<String, Object>> projects = new ArrayList<>();
        byProject.forEach((k, v) -> projects.add(Map.of("projectId", k, "entries", v[0], "minutes", v[1], "billableMinutes", v[2])));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("byProject", projects); out.put("withoutProject", noProject); out.put("alreadyInvoicedCannotBeMapped", invoiced);
        out.put("note", "Unresolved entries are excluded from every person-based figure. Invoiced entries cannot be mapped.");
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> maps(Map<String, Object> b) {
        Object o = b == null ? null : b.get("mappings");
        if (!(o instanceof List<?> l) || l.isEmpty()) throw OpsException.invalid("NO_MAPPINGS", "Add at least one entry to map.");
        if (l.size() > MAX_ROWS) throw OpsException.invalid("TOO_MANY", "Map at most " + MAX_ROWS + " entries at a time.");
        List<Map<String, Object>> out = new ArrayList<>(); for (Object x : l) { if (!(x instanceof Map<?, ?> m)) throw OpsException.invalid("INVALID_MAPPING", "Each mapping needs a task, an entry and a person."); out.add((Map<String, Object>) m); }
        return out;
    }

    private boolean member(OpsContext.Ctx c, String e) {
        String q = "^" + java.util.regex.Pattern.quote(e) + "$";
        return mongo.exists(Query.query(Criteria.where("organizationId").is(c.org()).and("email").regex(q, "i")), "team_members")
                || mongo.exists(Query.query(Criteria.where("_id").is(c.org()).and("ownerEmail").regex(q, "i")), "workspaces");
    }

    private Map<String, Object> check(OpsContext.Ctx c, Map<String, Object> m, Set<String> seen) {
        Map<String, Object> r = new LinkedHashMap<>();
        String taskId = str(m.get("taskId")), logId = str(m.get("logId")), email = str(m.get("email")).toLowerCase(Locale.ROOT), type = str(m.get("evidenceType")).toUpperCase(Locale.ROOT), ev = str(m.get("evidence"));
        r.put("taskId", taskId); r.put("logId", logId); r.put("email", email);
        String code = null, msg = null;
        Task t = taskId.isEmpty() ? null : mongo.findOne(Query.query(Criteria.where("_id").is(taskId).and("organizationId").is(c.org())), Task.class);
        TimeLog l = t == null || t.getTimeLogs() == null ? null : t.getTimeLogs().stream().filter(x -> x.getId().equals(logId)).findFirst().orElse(null);
        if (l == null) { code = "NOT_FOUND"; msg = "That entry doesn't exist in this workspace."; }
        else if (seen.contains(logId)) { code = "DUPLICATE_ROW"; msg = "The same entry is listed twice."; }
        else if (!blank(l.getLoggedBy())) { code = "ALREADY_ASSIGNED"; msg = "That entry already has a person."; }
        else if (l.getInvoiceId() != null) { code = "INVOICED"; msg = "That time is on an invoice and can't be changed."; }
        else if (!email.matches("^[^@\\s]+@[^@\\s]+$") || !member(c, email)) { code = "NOT_A_MEMBER"; msg = "That person isn't a member of this workspace."; }
        else if (email.equalsIgnoreCase(c.email())) { code = "SELF_MAPPING"; msg = "Another administrator must map entries to you."; }
        else if (!EVIDENCE.contains(type)) { code = "EVIDENCE_TYPE"; msg = "Pick what the evidence is: " + String.join(", ", new TreeSet<>(EVIDENCE)) + "."; }
        else if (ev.length() < 5 || ev.length() > 300) { code = "EVIDENCE_REQUIRED"; msg = "Say what shows this person did the work (5 to 300 characters)."; }
        else {
            try { guard.requireOpen(c.org(), email, l.getLoggedAt()); }
            catch (RuntimeException e) { code = "WEEK_LOCKED"; msg = "That person's timesheet for the week is submitted, approved or locked. Reopen it first."; }
        }
        if (code == null) seen.add(logId);
        if (l != null) { r.put("minutes", l.getMinutes()); r.put("loggedAt", l.getLoggedAt() == null ? null : l.getLoggedAt().toString()); r.put("taskTitle", t.getTitle()); }
        r.put("ok", code == null); if (code != null) { r.put("code", code); r.put("message", msg); }
        return r;
    }

    /** Checks every row and changes nothing. */
    public Map<String, Object> preview(OpsContext.Ctx c, Map<String, Object> b) {
        admin(c); Set<String> seen = new HashSet<>(); List<Map<String, Object>> rows = new ArrayList<>(); long ok = 0, minutes = 0;
        for (Map<String, Object> m : maps(b)) { Map<String, Object> r = check(c, m, seen); rows.add(r); if (Boolean.TRUE.equals(r.get("ok"))) { ok++; minutes += ((Number) r.get("minutes")).longValue(); } }
        return Map.of("rows", rows, "okCount", ok, "problemCount", rows.size() - ok, "minutes", minutes);
    }

    /** Maps the rows that pass. Rows that fail are reported and left unassigned. Each change only applies to an entry that still has no person. */
    public Map<String, Object> apply(OpsContext.Ctx c, Map<String, Object> b) {
        admin(c); String reason = str(b.get("reason"));
        if (reason.length() < 5 || reason.length() > 300) throw OpsException.invalid("REASON_REQUIRED", "Say why these entries are being mapped (5 to 300 characters).");
        String batch = UUID.randomUUID().toString(); Set<String> seen = new HashSet<>(); List<Map<String, Object>> rows = new ArrayList<>(); long applied = 0;
        for (Map<String, Object> m : maps(b)) {
            Map<String, Object> r = check(c, m, seen);
            if (Boolean.TRUE.equals(r.get("ok"))) {
                Task t = mongo.findOne(Query.query(Criteria.where("_id").is(r.get("taskId")).and("organizationId").is(c.org())), Task.class);
                int idx = -1; for (int i = 0; i < t.getTimeLogs().size(); i++) if (t.getTimeLogs().get(i).getId().equals(r.get("logId"))) idx = i;
                Date now = new Date();
                var u = mongo.updateFirst(Query.query(Criteria.where("_id").is(t.getId()).and("organizationId").is(c.org()).and("timeLogs." + idx + "._id").is(r.get("logId"))
                                .and("timeLogs." + idx + ".loggedBy").in(Arrays.asList(null, "")).and("timeLogs." + idx + ".invoiceId").is(null)),
                        new Update().set("timeLogs." + idx + ".loggedBy", r.get("email")).set("timeLogs." + idx + ".attributedBy", c.email()).set("timeLogs." + idx + ".attributedAt", LocalDateTime.now()).set("timeLogs." + idx + ".attributionBatch", batch), Task.class);
                if (u.getModifiedCount() == 0) { r.put("ok", false); r.put("code", "CHANGED"); r.put("message", "The entry changed while mapping. Nothing was done for it."); }
                else {
                    applied++;
                    mongo.insert(new Document("_id", UUID.randomUUID().toString()).append("organizationId", c.org()).append("batch", batch).append("taskId", t.getId()).append("logId", r.get("logId"))
                            .append("email", r.get("email")).append("evidenceType", str(m.get("evidenceType")).toUpperCase(Locale.ROOT)).append("evidence", str(m.get("evidence"))).append("reason", reason)
                            .append("minutes", r.get("minutes")).append("by", c.email()).append("at", now).append("undone", false), "time_attributions");
                }
            }
            rows.add(r);
        }
        store.audit(c, ScheduleService.MODULE, "TIME_ATTRIBUTION", batch, "ENTRIES_MAPPED", applied + " of " + rows.size() + " entries mapped. " + reason);
        return Map.of("batch", batch, "applied", applied, "rows", rows, "skipped", rows.size() - applied);
    }

    /** Puts a whole batch back to unassigned, unless a mapped entry has since been invoiced or its week locked. Nothing is partly undone. */
    public Map<String, Object> undo(OpsContext.Ctx c, String batch, String reason) {
        admin(c);
        if (str(reason).length() < 5) throw OpsException.invalid("REASON_REQUIRED", "Say why the mapping is being undone.");
        List<Document> recs = mongo.find(Query.query(org(c).and("batch").is(batch).and("undone").is(false)), Document.class, "time_attributions");
        if (recs.isEmpty()) throw OpsException.notFound("mapping batch");
        List<Object[]> todo = new ArrayList<>();
        for (Document d : recs) {
            Task t = mongo.findOne(Query.query(Criteria.where("_id").is(d.getString("taskId")).and("organizationId").is(c.org())), Task.class);
            int idx = -1; if (t != null && t.getTimeLogs() != null) for (int i = 0; i < t.getTimeLogs().size(); i++) if (t.getTimeLogs().get(i).getId().equals(d.getString("logId"))) idx = i;
            if (idx < 0) continue;
            TimeLog l = t.getTimeLogs().get(idx);
            if (l.getInvoiceId() != null) throw OpsException.conflict("INVOICED", "An entry in this batch has been invoiced since. Nothing was undone.");
            try { guard.requireOpen(c.org(), l.getLoggedBy(), l.getLoggedAt()); } catch (RuntimeException e) { throw OpsException.conflict("WEEK_LOCKED", "A timesheet for an entry in this batch is now locked. Nothing was undone."); }
            todo.add(new Object[]{t, idx, d});
        }
        for (Object[] o : todo) {
            Task t = (Task) o[0]; int idx = (int) o[1]; Document d = (Document) o[2];
            mongo.updateFirst(Query.query(Criteria.where("_id").is(t.getId()).and("timeLogs." + idx + "._id").is(d.getString("logId")).and("timeLogs." + idx + ".attributionBatch").is(batch)),
                    new Update().set("timeLogs." + idx + ".loggedBy", null).set("timeLogs." + idx + ".attributedBy", null).set("timeLogs." + idx + ".attributedAt", null).set("timeLogs." + idx + ".attributionBatch", null), Task.class);
            mongo.updateFirst(Query.query(Criteria.where("_id").is(d.get("_id"))), new Update().set("undone", true).set("undoneBy", c.email()).set("undoneAt", new Date()).set("undoReason", str(reason)), "time_attributions");
        }
        store.audit(c, ScheduleService.MODULE, "TIME_ATTRIBUTION", batch, "MAPPING_UNDONE", todo.size() + " entries returned to unassigned. " + str(reason));
        return Map.of("batch", batch, "undone", todo.size());
    }

    /** The mapping history, newest first. */
    public List<Map<String, Object>> history(OpsContext.Ctx c) {
        admin(c); List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : mongo.find(Query.query(org(c)).with(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "at")).limit(300), Document.class, "time_attributions")) out.add(OpsStore.view(d));
        return out;
    }
}
