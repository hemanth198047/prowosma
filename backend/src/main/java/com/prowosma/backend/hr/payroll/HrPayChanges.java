package com.prowosma.backend.hr.payroll;

import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.*;

/**
 * PAY-002: every way of adding a pay version goes through here, and nothing else can write one. With "pay changes need a second administrator" on, a version is only
 * proposed and a different payroll administrator applies it; the proposer can withdraw it, the approver can reject it with a reason, and nobody approves a change to their own pay.
 * A change records the pay version in force when it was proposed and is refused if that has changed. Applying is resumable (APPLYING) and idempotent (the pay version carries the change id).
 * A bulk file adds or revises many people at once, all or nothing, and can carry component columns; each file is a batch that can be approved or rejected as a whole.
 */
@Service
public class HrPayChanges {
    static final long CLAIM_MS = 60_000L;
    private final MongoTemplate mongo;
    private final HrPayroll pay;

    public HrPayChanges(MongoTemplate mongo, HrPayroll pay) { this.mongo = mongo; this.pay = pay; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    // ───────────────────────── views ─────────────────────────
    private List<Map<String, Object>> itemsView(String org, Map<String, PayComponent> cache, List<PayAssignment.Item> items) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayAssignment.Item i : items) {
            PayComponent p = cache.computeIfAbsent(i.getComponentId(), id -> mongo.findOne(Query.query(org(org).and("_id").is(id)), PayComponent.class));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("componentId", i.getComponentId()); m.put("name", p == null ? "(removed component)" : p.getName()); m.put("kind", p == null ? null : p.getKind());
            m.put("calc", p == null ? null : p.getCalc()); m.put("percent", p == null ? null : p.getPercent());
            m.put("amount", i.getAmount() == null ? null : i.getAmount().toPlainString());
            out.add(m);
        }
        return out;
    }

    private Map<String, Object> view(PayChange p, Map<String, PayComponent> cache) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId()); m.put("employeeId", p.getEmployeeId()); m.put("effectiveMonth", p.getEffectiveMonth());
        m.put("monthlyBasic", p.getMonthlyBasic() == null ? null : p.getMonthlyBasic().toPlainString()); m.put("items", itemsView(p.getOrganizationId(), cache, p.getItems())); m.put("note", p.getNote());
        m.put("gradeId", p.getGradeId()); m.put("gradeException", p.getGradeException()); m.put("placementException", p.getPlacementException()); m.put("eligibilityException", p.getEligibilityException()); m.put("retroReason", p.getRetroReason()); m.put("gradeRemoved", p.isGradeRemoved());
        PayGrade g = p.getGradeId() == null ? null : mongo.findOne(Query.query(org(p.getOrganizationId()).and("_id").is(p.getGradeId())), PayGrade.class);
        m.put("gradeName", g == null ? null : g.getName()); m.put("gradeRange", g == null ? null : g.bandOn(p.getEffectiveMonth() + "-01").getMin().toPlainString() + " to " + g.bandOn(p.getEffectiveMonth() + "-01").getMax().toPlainString());
        m.put("structureName", p.getStructureId() == null ? null : Optional.ofNullable(mongo.findOne(Query.query(org(p.getOrganizationId()).and("_id").is(p.getStructureId())), PayStructure.class)).map(PayStructure::getName).orElse(null));
        m.put("status", p.getStatus()); m.put("source", p.getSource()); m.put("batchId", p.getBatchId());
        m.put("proposedBy", p.getProposedBy()); m.put("decidedBy", p.getDecidedBy()); m.put("decisionNote", p.getDecisionNote());
        HrEmployee e = mongo.findOne(Query.query(org(p.getOrganizationId()).and("_id").is(p.getEmployeeId())), HrEmployee.class);
        m.put("employeeName", e == null ? null : (e.getFirstName() + " " + e.getLastName()).trim());
        PayAssignment cur = ("PENDING".equals(p.getStatus()) || "APPLYING".equals(p.getStatus())) ? pay.versionInForce(p.getOrganizationId(), p.getEmployeeId(), YearMonth.parse(p.getEffectiveMonth())) : null;
        if (cur != null) { Map<String, Object> c = new LinkedHashMap<>(); c.put("effectiveFrom", cur.getEffectiveFrom()); c.put("monthlyBasic", cur.getMonthlyBasic() == null ? null : cur.getMonthlyBasic().toPlainString()); c.put("items", itemsView(p.getOrganizationId(), cache, cur.getItems())); PayGrade cg = cur.getGradeId() == null ? null : mongo.findOne(Query.query(org(p.getOrganizationId()).and("_id").is(cur.getGradeId())), PayGrade.class); c.put("gradeName", cg == null ? null : cg.getName()); m.put("current", c); }
        else m.put("current", null);
        m.put("currentChanged", ("PENDING".equals(p.getStatus()) || "APPLYING".equals(p.getStatus())) && !(cur != null && p.getId().equals(cur.getChangeId())) && !Objects.equals(cur == null ? null : cur.getId(), p.getBaseId()));
        return m;
    }

    // ───────────────────────── proposing ─────────────────────────
    private PayChange toChange(HrContext.Ctx c, String employeeId, PayAssignment a, String source, String batchId, String proposer) {
        String month = a.getEffectiveFrom().substring(0, 7);
        PayAssignment base = pay.versionInForce(c.org(), employeeId, YearMonth.parse(month));
        PayChange p = new PayChange();
        p.setId(UUID.randomUUID().toString()); p.setOrganizationId(c.org()); p.setEmployeeId(employeeId); p.setEffectiveMonth(month);
        p.setMonthlyBasic(a.getMonthlyBasic()); p.setItems(a.getItems()); p.setNote(a.getNote()); p.setGradeId(a.getGradeId()); p.setStructureId(a.getStructureId()); p.setGradeException(a.getGradeException()); p.setPlacementException(a.getPlacementException()); p.setEligibilityException(a.getEligibilityException()); p.setRetroReason(a.getRetroReason()); p.setGradeRemoved(a.isGradeRemoved()); p.setBaseId(base == null ? null : base.getId());
        p.setSource(source); p.setBatchId(batchId); p.setProposedBy(proposer); p.setProposedAt(Instant.now());
        return p;
    }

    private void refuseIfPending(String org, String employeeId, String month) {
        if (mongo.exists(Query.query(org(org).and("employeeId").is(employeeId).and("effectiveMonth").is(month).and("status").in("PENDING", "APPLYING")), PayChange.class))
            throw HrException.conflict("CHANGE_PENDING", "A pay change for this person from " + month + " is already waiting for approval.");
    }

    private static Map<String, Object> withExceptions(Map<String, Object> b, PayChange p) {
        b.put("placementException", p.getPlacementException()); b.put("eligibilityException", p.getEligibilityException()); b.put("retroReason", p.getRetroReason()); b.put("approvedChange", true);
        return b;
    }

    private static Map<String, Object> bodyOf(Object month, Object basic, List<Map<String, Object>> items, Object note, String gradeId, String gradeException, String structureRef) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("effectiveMonth", String.valueOf(month).trim()); b.put("monthlyBasic", basic == null ? null : String.valueOf(basic)); b.put("items", items); b.put("note", note);
        b.put("gradeId", gradeId); b.put("gradeException", gradeException); b.put("structureRef", structureRef);
        return b;
    }

    /** A pay version from the pay screen: applied straight away when approval is off, otherwise proposed. */
    public Map<String, Object> submit(HrContext.Ctx c, String employeeId, Map<String, Object> body) {
        Map<String, Object> clean = new LinkedHashMap<>(body); clean.remove("structureRef");   // provenance is set by the server, never by the caller
        return submit(c, employeeId, clean, "SINGLE", c.email());
    }

    private Map<String, Object> submit(HrContext.Ctx c, String employeeId, Map<String, Object> body, String source, String proposer) {
        pay.requireAdminAccess(c);
        PayAssignment a = pay.prepareVersion(c, employeeId, body);
        boolean review = pay.exceptionApprovalRequired(c.org()) && HrPayroll.needsReview(a);
        if (!pay.payChangeApprovalRequired(c.org()) && !review) return pay.versionView(pay.insertVersion(c, employeeId, body, null, null));
        if (employeeId.equals(c.employeeId()) && !"PROMOTION".equals(source)) throw HrException.forbidden("You can't propose a change to your own pay.");   // a promotion's decision already barred the person concerned
        refuseIfPending(c.org(), employeeId, a.getEffectiveFrom().substring(0, 7));
        PayChange p = toChange(c, employeeId, a, source, null, proposer);
        mongo.insert(p);
        return view(p, new HashMap<>());
    }

    /** Everything a promotion's pay revision needs, without writing: payroll administrator, valid month and basic, month not locked, grade range (or a recorded reason). */
    public void checkRevision(HrContext.Ctx c, String employeeId, Object effectiveMonth, Object newBasic, String gradeId, String gradeException) {
        PayAssignment a = pay.prepareVersion(c, employeeId, pay.revisionBody(c, employeeId, effectiveMonth, newBasic, null, gradeId, gradeException));
        if (pay.payChangeApprovalRequired(c.org())) refuseIfPending(c.org(), employeeId, a.getEffectiveFrom().substring(0, 7));
    }

    /** A new basic with the components in force, for a promotion. The proposer is whoever decided the promotion, not whoever happened to apply it, so the decider can't then approve their own amount. Returns the pay version, or the pending change when approval is on (key "pending"). */
    public Map<String, Object> reviseBasic(HrContext.Ctx c, String employeeId, Object effectiveMonth, Object newBasic, String note, String gradeId, String gradeException, String proposer) {
        Map<String, Object> body = pay.revisionBody(c, employeeId, effectiveMonth, newBasic, note, gradeId, gradeException);
        Map<String, Object> out = new LinkedHashMap<>(submit(c, employeeId, body, "PROMOTION", proposer == null ? c.email() : proposer));
        out.put("pending", "PENDING".equals(out.get("status")));
        return out;
    }

    // ───────────────────────── deciding ─────────────────────────
    private static Criteria waiting() { return Criteria.where("status").in("PENDING", "APPLYING"); }

    public Map<String, Object> list(HrContext.Ctx c, String status, String batchId) {
        pay.requireAdminAccess(c);
        Query q = Query.query(org(c.org()));
        if (status != null && !status.isBlank()) q.addCriteria("PENDING".equals(status) ? waiting() : Criteria.where("status").is(status));   // an interrupted apply is still waiting
        boolean oneFile = batchId != null && !batchId.isBlank();
        if (oneFile) q.addCriteria(Criteria.where("batchId").is(batchId));
        long total = mongo.count(q, PayChange.class);
        int cap = oneFile ? 500 : 300;
        Map<String, PayComponent> cache = new HashMap<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayChange p : mongo.find(q.with(Sort.by(Sort.Direction.DESC, "proposedAt")).limit(cap), PayChange.class)) out.add(view(p, cache));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("changes", out); m.put("total", total); m.put("truncated", total > out.size());
        List<Map<String, Object>> files = new ArrayList<>();
        for (String b : mongo.findDistinct(Query.query(org(c.org()).andOperator(waiting(), Criteria.where("batchId").ne(null))), "batchId", PayChange.class, String.class)) {
            Map<String, Object> f = new LinkedHashMap<>(); f.put("batchId", b); f.put("count", mongo.count(Query.query(org(c.org()).and("batchId").is(b).andOperator(waiting())), PayChange.class)); files.add(f);
        }
        m.put("files", files);
        return m;
    }

    private PayChange load(HrContext.Ctx c, String id) {
        pay.requireAdminAccess(c);
        PayChange p = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayChange.class);
        if (p == null) throw HrException.notFound("pay change");
        return p;
    }

    private static Criteria claimable() { return new Criteria().orOperator(Criteria.where("status").is("PENDING"), Criteria.where("status").is("APPLYING").and("decidedAt").lt(Instant.now().minusMillis(CLAIM_MS))); }

    /** If an interrupted apply had in fact written the pay version, the change is marked APPLIED and nothing else can be done to it. */
    private void settleIfApplied(String org, PayChange p) {
        if (!"APPLYING".equals(p.getStatus())) return;
        PayAssignment v = pay.findVersion(org + ":" + p.getEmployeeId() + ":" + p.getEffectiveMonth());
        if (v != null && p.getId().equals(v.getChangeId())) {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(p.getId()).and("status").is("APPLYING")), new Update().set("status", "APPLIED").set("decidedAt", Instant.now()), PayChange.class);
            throw HrException.conflict("ALREADY_APPLIED", "That change had in fact been applied. Reload it.");
        }
    }

    private PayChange decide(HrContext.Ctx c, String id, String to, String note) {
        PayChange p = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayChange.class);
        if (p != null) settleIfApplied(c.org(), p);
        PayChange done = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).andOperator(claimable())),
                new Update().set("status", to).set("decidedBy", c.email()).set("decidedAt", Instant.now()).set("decisionNote", note), FindAndModifyOptions.options().returnNew(true), PayChange.class);
        if (done == null) throw HrException.conflict("WRONG_STATE", "That change has already been decided or is being applied. Reload it.");
        return done;
    }

    public Map<String, Object> approve(HrContext.Ctx c, String id) { return view(approveOne(c, id), new HashMap<>()); }

    private PayChange approveOne(HrContext.Ctx c, String id) {
        PayChange p = load(c, id);
        if (p.getProposedBy().equalsIgnoreCase(c.email())) throw HrException.conflict("SAME_APPROVER", "You proposed this change, so another payroll administrator has to approve it.");
        if (p.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't approve a change to your own pay.");
        if (!"PENDING".equals(p.getStatus()) && !"APPLYING".equals(p.getStatus())) throw HrException.conflict("WRONG_STATE", "That change has already been decided. Reload it.");
        YearMonth ym = YearMonth.parse(p.getEffectiveMonth());
        PayAssignment already = pay.findVersion(c.org() + ":" + p.getEmployeeId() + ":" + ym);
        boolean applied = already != null && p.getId().equals(already.getChangeId());
        if (!applied) {
            PayAssignment cur = pay.versionInForce(c.org(), p.getEmployeeId(), ym);
            if (!Objects.equals(cur == null ? null : cur.getId(), p.getBaseId()))
                throw HrException.conflict("PAY_CHANGED", "This person's pay changed after the change was proposed, so approving it could undo that. Reject it and propose it again.");
        }
        PayChange claimed = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).andOperator(claimable())),
                new Update().set("status", "APPLYING").set("decidedBy", c.email()).set("decidedAt", Instant.now()), FindAndModifyOptions.options().returnNew(true), PayChange.class);
        if (claimed == null) throw HrException.conflict("WRONG_STATE", "That change is being applied or has been decided. Reload it.");
        if (!applied) {
            try { pay.insertVersion(c, claimed.getEmployeeId(), withExceptions(bodyOf(claimed.getEffectiveMonth(), claimed.getMonthlyBasic() == null ? null : claimed.getMonthlyBasic().toPlainString(), itemMaps(claimed.getItems()), claimed.getNote(), claimed.isGradeRemoved() ? "NONE" : claimed.getGradeId(), claimed.getGradeException(), claimed.getStructureId()), claimed), claimed.getId(), claimed.getProposedBy()); }
            catch (RuntimeException ex) {
                PayAssignment now = pay.findVersion(c.org() + ":" + claimed.getEmployeeId() + ":" + ym);
                if (now == null || !claimed.getId().equals(now.getChangeId())) {   // not applied by an earlier attempt: put it back so nothing is lost
                    mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is("APPLYING")), new Update().set("status", "PENDING").unset("decidedBy").unset("decidedAt"), PayChange.class);
                    throw ex;
                }
            }
        }
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "APPLIED").set("decidedAt", Instant.now()), PayChange.class);
        claimed.setStatus("APPLIED");
        return claimed;
    }

    private static List<Map<String, Object>> itemMaps(List<PayAssignment.Item> items) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayAssignment.Item i : items) { Map<String, Object> m = new LinkedHashMap<>(); m.put("componentId", i.getComponentId()); if (i.getAmount() != null) m.put("amount", i.getAmount().toPlainString()); out.add(m); }
        return out;
    }

    private static String reasonOf(String reason) {
        String r = reason == null ? "" : reason.trim();
        if (r.isEmpty() || r.length() > 500) throw HrException.invalid("REASON_REQUIRED", "Give the reason, in up to 500 characters.");
        return r;
    }

    public Map<String, Object> reject(HrContext.Ctx c, String id, String reason) {
        load(c, id);
        return view(decide(c, id, "REJECTED", reasonOf(reason)), new HashMap<>());
    }

    public Map<String, Object> withdraw(HrContext.Ctx c, String id) {
        PayChange p = load(c, id);
        if (!p.getProposedBy().equalsIgnoreCase(c.email())) throw HrException.forbidden("Only the person who proposed a change can withdraw it. Reject it instead.");
        return view(decide(c, id, "WITHDRAWN", null), new HashMap<>());
    }

    /** Approves every waiting change in an import file, one by one; the ones that can't be applied stay waiting and are listed. */
    public Map<String, Object> approveBatch(HrContext.Ctx c, String batchId) {
        pay.requireAdminAccess(c);
        List<PayChange> rows = mongo.find(Query.query(org(c.org()).and("batchId").is(batchId).andOperator(claimable())), PayChange.class);
        if (rows.isEmpty()) throw HrException.notFound("pay change batch");
        int applied = 0; List<String> failed = new ArrayList<>();
        for (PayChange p : rows) {
            try { approveOne(c, p.getId()); applied++; }
            catch (HrException ex) { HrEmployee who = mongo.findOne(Query.query(org(c.org()).and("_id").is(p.getEmployeeId())), HrEmployee.class); failed.add((who == null ? "someone" : (who.getFirstName() + " " + who.getLastName()).trim()) + ": " + ex.getMessage()); }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("applied", applied); m.put("failed", failed.size()); m.put("messages", failed.subList(0, Math.min(failed.size(), 10)));
        return m;
    }

    public Map<String, Object> rejectBatch(HrContext.Ctx c, String batchId, String reason) {
        pay.requireAdminAccess(c);
        String r = reasonOf(reason);
        List<PayChange> rows = mongo.find(Query.query(org(c.org()).and("batchId").is(batchId).andOperator(claimable())), PayChange.class);
        if (rows.isEmpty()) throw HrException.notFound("pay change batch");
        int n = 0;
        for (PayChange p : rows) { try { decide(c, p.getId(), "REJECTED", r); n++; } catch (HrException ignored) { /* already applied or taken by someone else */ } }
        return Map.of("rejected", n);
    }

    // ───────────────────────── bulk file ─────────────────────────
    /** Splits one line on commas, honouring double quotes. */
    static List<String> csvSplit(String line) {
        List<String> out = new ArrayList<>(); StringBuilder cur = new StringBuilder(); boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (q) { if (ch == '"') { if (i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; } else q = false; } else cur.append(ch); }
            else if (ch == '"') q = true;
            else if (ch == ',') { out.add(cur.toString().trim()); cur.setLength(0); }
            else cur.append(ch);
        }
        out.add(cur.toString().trim());
        return out;
    }

    /**
     * employeeNumber,effectiveMonth,monthlyBasic[,note][,component columns...]. Without a header, or without component columns, a person's components are carried over from
     * the pay in force (none for a first-time person). With component columns each row states the components: a fixed component's cell is its monthly amount, any other
     * component's cell is yes to include it; blank leaves it out. All or nothing, up to 500 rows.
     */
    public Map<String, Object> importCsv(HrContext.Ctx c, String csv) {
        pay.requireAdminAccess(c);
        if (csv == null || csv.isBlank()) throw HrException.invalid("EMPTY_FILE", "Paste at least one row.");
        boolean approval = pay.payChangeApprovalRequired(c.org());
        String batch = UUID.randomUUID().toString();
        List<String> errors = new ArrayList<>(); Set<String> seen = new HashSet<>();
        List<Object[]> ready = new ArrayList<>();   // employeeId, PayAssignment
        int headerSize = 0, noteCol = -1, gradeCol = -1, structCol = -1, exCol = -1, retroCol = -1, placeCol = -1, eligCol = -1; Set<String> seenPerson = new HashSet<>(); List<PayComponent> cols = new ArrayList<>(); boolean explicit = false;
        int rowNo = 0, data = 0; boolean headerSeen = false;
        for (String raw : csv.split("\\r?\\n")) {
            rowNo++;
            if (raw.isBlank()) continue;
            List<String> f = csvSplit(raw);
            if (!headerSeen && data == 0 && f.get(0).equalsIgnoreCase("employeeNumber")) {
                headerSeen = true; headerSize = f.size();
                for (int i = 3; i < f.size(); i++) {
                    String h = f.get(i);
                    if (h.equalsIgnoreCase("note")) { noteCol = i; continue; }
                    if (h.equalsIgnoreCase("grade")) { gradeCol = i; continue; }
                    if (h.equalsIgnoreCase("structure")) { structCol = i; continue; }
                    if (h.equalsIgnoreCase("gradeException")) { exCol = i; continue; }
                    if (h.equalsIgnoreCase("retroReason")) { retroCol = i; continue; }
                    if (h.equalsIgnoreCase("placementException")) { placeCol = i; continue; }
                    if (h.equalsIgnoreCase("eligibilityException")) { eligCol = i; continue; }
                    PayComponent pc = mongo.find(Query.query(org(c.org())), PayComponent.class).stream().filter(x -> x.getName().equalsIgnoreCase(h)).findFirst().orElse(null);
                    if (pc == null) throw HrException.invalid("IMPORT_REJECTED", "Nothing was saved. Column '" + h + "' is not a payroll component or 'note'.");
                    if (cols.stream().anyMatch(x -> x != null && x.getId().equals(pc.getId()))) throw HrException.invalid("IMPORT_REJECTED", "Nothing was saved. Column '" + h + "' appears twice.");
                    while (cols.size() < i - 3) cols.add(null);
                    cols.add(pc);
                }
                explicit = cols.stream().anyMatch(Objects::nonNull);
                continue;
            }
            if (++data > 500) throw HrException.invalid("TOO_MANY_ROWS", "Import at most 500 rows at a time.");
            try {
                if (f.size() < 3) throw HrException.invalid("INVALID_ROW", "Expected employeeNumber,effectiveMonth,monthlyBasic[,note][,components].");
                if (headerSeen && f.size() > headerSize) throw HrException.invalid("INVALID_ROW", "This row has more cells than the header. Put quotes around a note that contains a comma.");
                if (!headerSeen && f.size() > 4) throw HrException.invalid("INVALID_ROW", "Add a header row to use component columns.");
                if (!headerSeen && f.size() == 4) noteCol = 3;
                HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("employeeNumber").is(f.get(0))), HrEmployee.class);
                if (e == null) throw HrException.invalid("UNKNOWN_EMPLOYEE", "No employee has the number '" + f.get(0) + "'.");
                if (!seen.add(e.getId() + "|" + f.get(1))) throw HrException.invalid("DUPLICATE_ROW", "The same person and month appear twice in this file.");
                if (approval && !seenPerson.add(e.getId())) throw HrException.invalid("DUPLICATE_PERSON", "With approval on, a file can have one change per person. Send the later month in a second file.");
                if (e.getId().equals(c.employeeId()) && approval) throw HrException.forbidden("You can't propose a change to your own pay.");
                List<Map<String, Object>> items = new ArrayList<>(); String carryRef = null;
                if (explicit) {
                    for (int i = 3; i < f.size(); i++) {
                        PayComponent pc = i - 3 < cols.size() ? cols.get(i - 3) : null;
                        if (pc == null) continue;
                        String cell = f.get(i);
                        if (cell.isEmpty() || cell.equalsIgnoreCase("no") || cell.equalsIgnoreCase("n")) continue;
                        Map<String, Object> it = new LinkedHashMap<>(); it.put("componentId", pc.getId());
                        if ("FIXED".equals(pc.getCalc())) it.put("amount", cell);
                        else if (!(cell.equalsIgnoreCase("yes") || cell.equalsIgnoreCase("y") || cell.equals("1") || cell.equalsIgnoreCase("true"))) throw HrException.invalid("INVALID_ROW", "'" + pc.getName() + "' takes yes or blank.");
                        items.add(it);
                    }
                } else {
                    PayAssignment base = pay.versionInForce(c.org(), e.getId(), YearMonthParse.of(f.get(1)));
                    if (base != null) { items = itemMaps(base.getItems()); carryRef = base.getStructureId(); }
                }
                String note = cell(f, noteCol);
                String gradeName = cell(f, gradeCol), structName = cell(f, structCol);
                String gradeId = gradeName == null ? null : gradeName.equalsIgnoreCase("NONE") ? "NONE" : byName(c.org(), PayGrade.class, gradeName, "grade");
                String structId = structName == null ? null : byName(c.org(), PayStructure.class, structName, "structure");
                if (structId != null && !items.isEmpty() && explicit) throw HrException.invalid("INVALID_ROW", "Use either a structure or component cells in a row, not both.");
                Map<String, Object> body = bodyOf(f.get(1), f.get(2), structId != null ? new ArrayList<>() : items, note, gradeId, cell(f, exCol), structId != null ? null : carryRef);
                if (structId != null) body.put("structureId", structId);
                body.put("retroReason", cell(f, retroCol)); body.put("placementException", cell(f, placeCol)); body.put("eligibilityException", cell(f, eligCol));
                PayAssignment a = pay.prepareVersion(c, e.getId(), body);
                if (approval) refuseIfPending(c.org(), e.getId(), a.getEffectiveFrom().substring(0, 7));
                ready.add(new Object[]{e.getId(), a});
            } catch (HrException ex) { errors.add("row " + rowNo + ": " + ex.getMessage()); }
        }
        if (data == 0) throw HrException.invalid("EMPTY_FILE", "Paste at least one row.");
        if (!errors.isEmpty()) throw HrException.invalid("IMPORT_REJECTED", "Nothing was saved. " + String.join(" | ", errors.subList(0, Math.min(errors.size(), 10))) + (errors.size() > 10 ? " | and " + (errors.size() - 10) + " more" : ""));
        boolean viaApproval = approval || (pay.exceptionApprovalRequired(c.org()) && ready.stream().anyMatch(r -> HrPayroll.needsReview((PayAssignment) r[1])));
        if (viaApproval && !approval) for (Object[] r : ready) { if (r[0].equals(c.employeeId())) throw HrException.forbidden("You can't propose a change to your own pay."); }
        if (viaApproval && !approval) for (Object[] r : ready) refuseIfPending(c.org(), (String) r[0], ((PayAssignment) r[1]).getEffectiveFrom().substring(0, 7));
        try {
            if (viaApproval) {
                List<PayChange> out = new ArrayList<>();
                for (Object[] r : ready) out.add(toChange(c, (String) r[0], (PayAssignment) r[1], "IMPORT", batch, c.email()));
                mongo.insertAll(out);
            } else {
                List<PayAssignment> out = new ArrayList<>();
                for (Object[] r : ready) { PayAssignment a = (PayAssignment) r[1]; a.setCreatedBy(c.email()); a.setCreatedAt(Instant.now()); a.setChangeId(batch); a.setProposedBy(c.email()); out.add(a); }
                mongo.insertAll(out);
            }
        } catch (RuntimeException ex) {
            mongo.remove(Query.query(org(c.org()).and(viaApproval ? "batchId" : "changeId").is(batch)), viaApproval ? PayChange.class : PayAssignment.class);
            throw HrException.conflict("IMPORT_FAILED", "Nothing was saved: something changed while saving, so the file was rolled back. Try again.");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(viaApproval ? "proposed" : "imported", ready.size()); m.put("batchId", batch);
        return m;
    }

    private static String cell(List<String> f, int col) { return col >= 0 && col < f.size() && !f.get(col).isEmpty() ? f.get(col) : null; }

    private String byName(String org, Class<?> type, String name, String what) {
        for (Object o : mongo.find(Query.query(org(org)), type)) {
            String n = o instanceof PayGrade g ? g.getName() : ((PayStructure) o).getName(), id = o instanceof PayGrade g ? g.getId() : ((PayStructure) o).getId();
            if (n.equalsIgnoreCase(name)) return id;
        }
        throw HrException.invalid("UNKNOWN_" + what.toUpperCase(), "No " + what + " is named '" + name + "'.");
    }

    private static final class YearMonthParse {
        static YearMonth of(String s) { try { return YearMonth.parse(s.trim()); } catch (RuntimeException e) { throw HrException.invalid("INVALID_MONTH", "The pay month must be a month like 2027-04."); } }
    }
}
