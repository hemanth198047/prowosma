package com.prowosma.backend.hr.app;

import com.prowosma.backend.approvals.ApprovalCase;
import com.prowosma.backend.approvals.ApprovalHandler;
import com.prowosma.backend.approvals.ApprovalHub;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrAttendance;
import com.prowosma.backend.hr.model.HrEmployee;
import com.prowosma.backend.hr.model.HrShift;
import com.prowosma.backend.hr.payroll.HrPayroll;
import com.prowosma.backend.hr.payroll.PayAdjustment;
import com.prowosma.backend.hr.payroll.PayOvertimeRequest;
import com.prowosma.backend.hr.payroll.PayOvertimeRule;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/**
 * PAY-010: overtime asked for one day at a time. Attendance proves the time (or, for someone with no shift, a stated exception does), the person's supervisor approves,
 * and only then is it paid as a one-off or banked as compensatory leave, never both. Statutory minimums come from dated rule data with an official source; with none the
 * request can be recorded and approved but not settled. Nothing here ever deducts pay for overtime that was not approved.
 */
@Service
public class HrOvertimeRequests implements ApprovalHandler {
    private static final String POLICY = "hr_overtime_policy", PROFILES = "hr_overtime_profiles", BANK = "hr_overtime_comp_bank";
    private static final List<String> LIVE = List.of("SUBMITTING", "PENDING_APPROVAL", "APPROVED", "SETTLING", "SETTLED");
    private final MongoTemplate mongo;
    private final org.springframework.beans.factory.ObjectProvider<HrAttendanceService> attProvider;
    private HrAttendanceService att() { return attProvider.getObject(); }     // the real bean: its inner Bulk class needs the unproxied outer instance
    private final HrPayroll pay;
    private final HrLeave leave;
    private final ApprovalHub hub;
    private final HrOvertimeFromAttendance monthly;

    public HrOvertimeRequests(MongoTemplate mongo, org.springframework.beans.factory.ObjectProvider<HrAttendanceService> att, @Lazy HrPayroll pay, @Lazy HrLeave leave, @Lazy ApprovalHub hub, @Lazy HrOvertimeFromAttendance monthly) {
        this.mongo = mongo; this.attProvider = att; this.pay = pay; this.leave = leave; this.hub = hub; this.monthly = monthly;
    }

    @Override public String module() { return "OVERTIME"; }
    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String clean(Object o) { return o == null ? null : String.valueOf(o).trim().isEmpty() ? null : String.valueOf(o).trim(); }
    private static LocalDate date(Object raw, String what) {
        try { return LocalDate.parse(String.valueOf(raw).trim()); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", "Give " + what + " as yyyy-mm-dd."); }
    }
    private HrContext.Ctx system(String org, String by) { return new HrContext.Ctx(org, by == null ? "system" : by, true, null, true); }

    // ───────────────────────── policy extras ─────────────────────────
    public record Policy(String workdayMultiplier, String restDayMultiplier, int minDailyMinutes, int breakMinutes, int roundingUnit, String roundingMode, Integer dailyCap, Integer weeklyCap, int weekStart,
                         String compTypeId, Integer compPerHalfDay, Integer noShiftStandard, String jurisdiction, String category) {}

    private static Integer intOf(org.bson.Document d, String k) { Object v = d == null ? null : d.get(k); return v instanceof Number n ? n.intValue() : null; }

    public Policy load(String org) {
        org.bson.Document d = mongo.findOne(Query.query(Criteria.where("_id").is(org)), org.bson.Document.class, POLICY);
        return new Policy(d == null ? null : d.getString("workdayMultiplier"), d == null ? null : d.getString("restDayMultiplier"), d == null || intOf(d, "minDailyMinutes") == null ? 0 : intOf(d, "minDailyMinutes"),
                intOf(d, "unpaidBreakMinutes") == null ? 0 : intOf(d, "unpaidBreakMinutes"), intOf(d, "roundingUnit") == null ? 0 : intOf(d, "roundingUnit"), d == null || d.getString("roundingMode") == null ? "DOWN" : d.getString("roundingMode"),
                intOf(d, "dailyCapMinutes"), intOf(d, "weeklyCapMinutes"), intOf(d, "weekStartDay") == null ? 1 : intOf(d, "weekStartDay"), d == null ? null : d.getString("compLeaveTypeId"), intOf(d, "compMinutesPerHalfDay"),
                intOf(d, "noShiftStandardDailyMinutes"), d == null ? null : d.getString("jurisdiction"), d == null ? null : d.getString("workerCategory"));
    }

    public Map<String, Object> policyView(HrContext.Ctx c) {
        pay.requireAdminAccess(c);
        Policy p = load(c.org());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("workdayMultiplier", p.workdayMultiplier()); m.put("restDayMultiplier", p.restDayMultiplier()); m.put("minDailyMinutes", p.minDailyMinutes());
        m.put("unpaidBreakMinutes", p.breakMinutes()); m.put("roundingUnit", p.roundingUnit()); m.put("roundingMode", p.roundingMode()); m.put("dailyCapMinutes", p.dailyCap()); m.put("weeklyCapMinutes", p.weeklyCap());
        m.put("weekStartDay", p.weekStart()); m.put("compLeaveTypeId", p.compTypeId()); m.put("compMinutesPerHalfDay", p.compPerHalfDay()); m.put("noShiftStandardDailyMinutes", p.noShiftStandard());
        m.put("jurisdiction", p.jurisdiction()); m.put("workerCategory", p.category());
        return m;
    }

    private static Integer bounded(Map<String, Object> b, String k, int min, int max, String what) {
        if (clean(b.get(k)) == null) return null;
        try { int v = Integer.parseInt(clean(b.get(k))); if (v < min || v > max) throw new NumberFormatException(); return v; }
        catch (NumberFormatException e) { throw HrException.invalid("INVALID_" + k.toUpperCase(Locale.ROOT), what + " is a whole number from " + min + " to " + max + "."); }
    }

    /** Sets the overtime rules around breaks, rounding, caps, weeks and compensatory leave, and the default jurisdiction. The pay multipliers keep their own screen. */
    public Map<String, Object> savePolicy(HrContext.Ctx c, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        Update u = new Update().set("organizationId", c.org());
        Integer brk = bounded(b, "unpaidBreakMinutes", 0, 240, "The unpaid break"); u.set("unpaidBreakMinutes", brk == null ? 0 : brk);
        Integer unit = bounded(b, "roundingUnit", 0, 60, "The rounding step"); u.set("roundingUnit", unit == null ? 0 : unit);
        String mode = clean(b.get("roundingMode")) == null ? "DOWN" : clean(b.get("roundingMode")).toUpperCase(Locale.ROOT);
        if (!Set.of("DOWN", "UP", "NEAREST").contains(mode)) throw HrException.invalid("INVALID_ROUNDINGMODE", "Rounding is DOWN, UP or NEAREST.");
        u.set("roundingMode", mode);
        Integer daily = bounded(b, "dailyCapMinutes", 1, 1440, "The daily cap"), weekly = bounded(b, "weeklyCapMinutes", 1, 10080, "The weekly cap");
        if (daily != null && weekly != null && daily > weekly) throw HrException.invalid("INVALID_CAPS", "The daily cap can't be above the weekly cap.");
        if (daily == null) u.unset("dailyCapMinutes"); else u.set("dailyCapMinutes", daily);
        if (weekly == null) u.unset("weeklyCapMinutes"); else u.set("weeklyCapMinutes", weekly);
        Integer ws = bounded(b, "weekStartDay", 1, 7, "The first day of the week (1 = Monday)"); u.set("weekStartDay", ws == null ? 1 : ws);
        Integer per = bounded(b, "compMinutesPerHalfDay", 30, 720, "Minutes that earn half a day of leave");
        String type = clean(b.get("compLeaveTypeId"));
        if ((type == null) != (per == null)) throw HrException.invalid("INVALID_COMP", "Choose the leave type and the minutes that earn half a day together, or neither.");
        if (type != null && !mongo.exists(Query.query(org(c.org()).and("_id").is(type)), com.prowosma.backend.hr.model.HrLeaveType.class)) throw HrException.notFound("leave type");
        if (type == null) u.unset("compLeaveTypeId").unset("compMinutesPerHalfDay"); else u.set("compLeaveTypeId", type).set("compMinutesPerHalfDay", per);
        Integer std = bounded(b, "noShiftStandardDailyMinutes", 1, 1440, "The ordinary daily minutes for people with no shift");
        if (std == null) u.unset("noShiftStandardDailyMinutes"); else u.set("noShiftStandardDailyMinutes", std);
        String jur = clean(b.get("jurisdiction")); if (jur != null && jur.length() > 40) throw HrException.invalid("INVALID_JURISDICTION", "At most 40 characters.");
        String cat = clean(b.get("workerCategory")); if (cat != null && cat.length() > 40) throw HrException.invalid("INVALID_CATEGORY", "At most 40 characters.");
        if (jur == null) u.unset("jurisdiction"); else u.set("jurisdiction", jur.toUpperCase(Locale.ROOT));
        if (cat == null) u.unset("workerCategory"); else u.set("workerCategory", cat.toUpperCase(Locale.ROOT));
        mongo.upsert(Query.query(Criteria.where("_id").is(c.org())), u, POLICY);
        return policyView(c);
    }

    public Map<String, Object> profile(HrContext.Ctx c, String employeeId) {
        pay.requireAdminAccess(c);
        org.bson.Document d = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + employeeId)), org.bson.Document.class, PROFILES);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("employeeId", employeeId); m.put("jurisdiction", d == null ? null : d.getString("jurisdiction")); m.put("workerCategory", d == null ? null : d.getString("workerCategory"));
        return m;
    }

    /** The jurisdiction and worker category that decide which statutory rule applies to this person. Stated by HR; never guessed from their location. */
    public Map<String, Object> saveProfile(HrContext.Ctx c, String employeeId, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        if (!mongo.exists(Query.query(org(c.org()).and("_id").is(employeeId)), HrEmployee.class)) throw HrException.notFound("employee");
        String jur = clean(b.get("jurisdiction")), cat = clean(b.get("workerCategory"));
        if ((jur != null && jur.length() > 40) || (cat != null && cat.length() > 40)) throw HrException.invalid("INVALID_TEXT", "At most 40 characters each.");
        Update u = new Update().set("organizationId", c.org()).set("employeeId", employeeId);
        if (jur == null) u.unset("jurisdiction"); else u.set("jurisdiction", jur.toUpperCase(Locale.ROOT));
        if (cat == null) u.unset("workerCategory"); else u.set("workerCategory", cat.toUpperCase(Locale.ROOT));
        mongo.upsert(Query.query(Criteria.where("_id").is(c.org() + ":" + employeeId)), u, PROFILES);
        return profile(c, employeeId);
    }

    private String[] jurisdictionOf(String org, String employeeId, Policy p) {
        org.bson.Document d = mongo.findOne(Query.query(Criteria.where("_id").is(org + ":" + employeeId)), org.bson.Document.class, PROFILES);
        String jur = d != null && d.getString("jurisdiction") != null ? d.getString("jurisdiction") : p.jurisdiction();
        String cat = d != null && d.getString("workerCategory") != null ? d.getString("workerCategory") : p.category();
        return new String[]{jur, cat == null ? "STANDARD" : cat};
    }

    // ───────────────────────── statutory rules ─────────────────────────
    private Map<String, Object> ruleView(PayOvertimeRule r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId()); m.put("jurisdiction", r.getJurisdiction()); m.put("workerCategory", r.getWorkerCategory()); m.put("effectiveFrom", r.getEffectiveFrom()); m.put("effectiveTo", r.getEffectiveTo());
        m.put("minWorkdayMultiplier", r.getMinWorkdayMultiplier() == null ? null : r.getMinWorkdayMultiplier().toPlainString()); m.put("minRestDayMultiplier", r.getMinRestDayMultiplier() == null ? null : r.getMinRestDayMultiplier().toPlainString());
        m.put("dailyCapMinutes", r.getDailyCapMinutes()); m.put("weeklyCapMinutes", r.getWeeklyCapMinutes()); m.put("sourceUrl", r.getSourceUrl()); m.put("verifiedOn", r.getVerifiedOn()); m.put("verifiedBy", r.getVerifiedBy()); m.put("note", r.getNote());
        return m;
    }

    public List<Map<String, Object>> rules(HrContext.Ctx c) {
        pay.requireAdminAccess(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayOvertimeRule r : mongo.find(Query.query(org(c.org())).with(Sort.by("jurisdiction", "workerCategory").and(Sort.by(Sort.Direction.DESC, "effectiveFrom"))).limit(500), PayOvertimeRule.class)) out.add(ruleView(r));
        return out;
    }

    private static BigDecimal mult(Object raw, String what) {
        if (clean(raw) == null) return null;
        try { BigDecimal v = new BigDecimal(clean(raw)); if (v.compareTo(BigDecimal.ONE) < 0 || v.compareTo(BigDecimal.valueOf(5)) > 0 || v.stripTrailingZeros().scale() > 2) throw new NumberFormatException(); return v.stripTrailingZeros(); }
        catch (NumberFormatException e) { throw HrException.invalid("INVALID_MULTIPLIER", what + " is between 1 and 5 with at most 2 decimals."); }
    }

    public Map<String, Object> addRule(HrContext.Ctx c, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        PayOvertimeRule r = new PayOvertimeRule(); r.setId(UUID.randomUUID().toString()); r.setOrganizationId(c.org());
        String jur = clean(b.get("jurisdiction")); if (jur == null || jur.length() > 40) throw HrException.invalid("INVALID_JURISDICTION", "Name the jurisdiction (at most 40 characters).");
        String cat = clean(b.get("workerCategory")) == null ? "ANY" : clean(b.get("workerCategory")).toUpperCase(Locale.ROOT); if (cat.length() > 40) throw HrException.invalid("INVALID_CATEGORY", "At most 40 characters.");
        r.setJurisdiction(jur.toUpperCase(Locale.ROOT)); r.setWorkerCategory(cat);
        LocalDate from = date(b.get("effectiveFrom"), "the first day"); r.setEffectiveFrom(from.toString());
        if (clean(b.get("effectiveTo")) != null) { LocalDate to = date(b.get("effectiveTo"), "the last day"); if (to.isBefore(from)) throw HrException.invalid("INVALID_DATE", "The last day can't be before the first."); r.setEffectiveTo(to.toString()); }
        r.setMinWorkdayMultiplier(mult(b.get("minWorkdayMultiplier"), "The working-day multiplier")); r.setMinRestDayMultiplier(mult(b.get("minRestDayMultiplier"), "The rest-day multiplier"));
        r.setDailyCapMinutes(bounded(b, "dailyCapMinutes", 1, 1440, "The daily cap")); r.setWeeklyCapMinutes(bounded(b, "weeklyCapMinutes", 1, 10080, "The weekly cap"));
        if (r.getMinWorkdayMultiplier() == null && r.getMinRestDayMultiplier() == null && r.getDailyCapMinutes() == null && r.getWeeklyCapMinutes() == null) throw HrException.invalid("EMPTY_RULE", "A rule needs at least one multiplier or cap.");
        String url = clean(b.get("sourceUrl")); if (url == null || !url.startsWith("https://") || url.length() > 300) throw HrException.invalid("SOURCE_REQUIRED", "Give the official source as an https address.");
        r.setSourceUrl(url);
        LocalDate ver = date(b.get("verifiedOn"), "the date you checked it"); if (ver.isAfter(LocalDate.now(ZoneOffset.UTC))) throw HrException.invalid("INVALID_DATE", "The date checked can't be in the future.");
        r.setVerifiedOn(ver.toString()); r.setVerifiedBy(c.email()); r.setNote(clean(b.get("note"))); r.setCreatedBy(c.email()); r.setCreatedAt(Instant.now());
        for (PayOvertimeRule o : mongo.find(Query.query(org(c.org()).and("jurisdiction").is(r.getJurisdiction()).and("workerCategory").is(cat)), PayOvertimeRule.class)) {
            boolean overlaps = (o.getEffectiveTo() == null || o.getEffectiveTo().compareTo(r.getEffectiveFrom()) >= 0) && (r.getEffectiveTo() == null || o.getEffectiveFrom().compareTo(r.getEffectiveTo()) <= 0);
            if (overlaps) throw HrException.conflict("RULE_OVERLAP", "Another rule for this jurisdiction and category already covers some of those dates. End it first, then add the new one.");
        }
        mongo.insert(r);
        return ruleView(r);
    }

    public Map<String, Object> endRule(HrContext.Ctx c, String id, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        PayOvertimeRule r = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayOvertimeRule.class);
        if (r == null) throw HrException.notFound("rule");
        LocalDate to = date(b.get("effectiveTo"), "the last day");
        if (to.toString().compareTo(r.getEffectiveFrom()) < 0) throw HrException.invalid("INVALID_DATE", "The last day can't be before the first.");
        if (r.getEffectiveTo() != null && to.toString().compareTo(r.getEffectiveTo()) > 0) throw HrException.invalid("INVALID_DATE", "A rule can only be ended earlier, not extended. Add a new rule instead.");
        if (mongo.exists(Query.query(org(c.org()).and("ruleId").is(id).and("date").gt(to.toString()).and("status").in("SETTLED", "SETTLING")), PayOvertimeRequest.class)) throw HrException.conflict("RULE_IN_USE", "Overtime was already settled under this rule after that day.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("effectiveTo", to.toString()), PayOvertimeRule.class);
        return ruleView(mongo.findOne(Query.query(Criteria.where("_id").is(id)), PayOvertimeRule.class));
    }

    PayOvertimeRule ruleFor(String org, String[] jc, LocalDate on) {
        if (jc[0] == null) return null;
        List<PayOvertimeRule> hits = mongo.find(Query.query(org(org).and("jurisdiction").is(jc[0].toUpperCase(Locale.ROOT)).and("workerCategory").in(jc[1].toUpperCase(Locale.ROOT), "ANY").and("effectiveFrom").lte(on.toString())
                .orOperator(Criteria.where("effectiveTo").is(null), Criteria.where("effectiveTo").gte(on.toString()))).with(Sort.by(Sort.Direction.DESC, "effectiveFrom")), PayOvertimeRule.class);
        PayOvertimeRule any = null;
        for (PayOvertimeRule r : hits) { if (!"ANY".equals(r.getWorkerCategory())) return r; if (any == null) any = r; }
        return any;
    }

    // ───────────────────────── working a day out ─────────────────────────
    /** What attendance (and the policy) shows for one person-day, before any caps. */
    private record Evidence(HrEmployee e, LocalDate date, String kind, String basis, String shiftName, long worked, long scheduled, long breakMin, long eligible, String hash, boolean noShift) {}

    private static String sha(String s) {
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    private Evidence evidence(String org, HrEmployee e, LocalDate d, Policy p) {
        if (d.isAfter(LocalDate.now(ZoneOffset.UTC))) throw HrException.invalid("FUTURE_DATE", "That day hasn't happened yet.");
        if (d.toString().compareTo(e.getJoinDate()) < 0 || (e.getExitDate() != null && d.toString().compareTo(e.getExitDate()) > 0)) throw HrException.invalid("NOT_EMPLOYED", "That person wasn't employed on that day.");
        YearMonth ym = YearMonth.from(d);
        HrAttendanceService.Bulk bulk = att().new Bulk(org, ym, List.of(e.getId()));
        HrAttendance rec = bulk.recs.getOrDefault(e.getId(), Map.of()).get(d.toString());
        if (rec == null || rec.getCheckIn() == null) throw HrException.conflict("NO_ATTENDANCE", "Attendance has no record for that person on that day. Overtime has to be backed by attendance.");
        if (rec.getCheckOut() == null) throw HrException.conflict("NO_CHECKOUT", "Attendance for that day has no check-out yet. Fix the attendance first, then ask for the overtime.");
        HrShift shift = bulk.shiftOn(e.getId(), d);
        boolean holiday = bulk.holidays.contains(d.toString());
        boolean working = shift != null && shift.getWorkdays().contains(d.getDayOfWeek().getValue()) && !holiday;
        long worked = rec.getWorkedMinutes(), scheduled = shift == null ? 0 : HrAttendanceService.scheduledMinutes(shift), brk = p.breakMinutes();
        String kind, basis; long eligible;
        if (shift == null) {
            basis = "NO_SHIFT_EXCEPTION";
            if (p.noShiftStandard() == null && !holiday) throw HrException.conflict("NO_SHIFT_STANDARD_MISSING", "This person has no shift, so there is no scheduled time to measure overtime against. Set the ordinary daily minutes for people with no shift in the overtime policy first.");
            kind = holiday ? "REST_DAY" : "WORKDAY";
            eligible = Math.max(0, worked - brk - (holiday ? 0 : p.noShiftStandard()));
        } else if (working) { basis = "SHIFT"; kind = "WORKDAY"; eligible = Math.max(0, worked - scheduled); }    // the break comes off both the time worked and the shift's length, so it cancels out
        else { basis = "SHIFT"; kind = "REST_DAY"; eligible = Math.max(0, worked - brk); }
        if ("WORKDAY".equals(kind) && eligible < Math.max(1, p.minDailyMinutes())) eligible = 0;
        String hash = sha(String.join("|", e.getId(), d.toString(), String.valueOf(rec.getCheckIn()), String.valueOf(rec.getCheckOut()), String.valueOf(worked), shift == null ? "-" : shift.getId() + ":" + scheduled, String.valueOf(holiday), kind, basis,
                String.valueOf(brk), String.valueOf(p.roundingUnit()), p.roundingMode(), String.valueOf(p.minDailyMinutes()), String.valueOf(p.noShiftStandard())));
        return new Evidence(e, d, kind, basis, shift == null ? null : shift.getName(), worked, scheduled, brk, eligible, hash, shift == null);
    }

    private static long round(long minutes, Policy p) {
        int u = p.roundingUnit(); if (u <= 1 || minutes <= 0) return minutes;
        return switch (p.roundingMode()) { case "UP" -> (minutes + u - 1) / u * u; case "NEAREST" -> (minutes + u / 2) / u * u; default -> minutes / u * u; };
    }

    private long liveMinutesInWeek(String org, String emp, LocalDate from, LocalDate to, String exceptId) {
        long sum = 0;
        Criteria cr = org(org).and("employeeId").is(emp).and("date").gte(from.toString()).lte(to.toString()).and("status").in(LIVE);
        if (exceptId != null) cr = cr.and("_id").ne(exceptId);
        for (PayOvertimeRequest r : mongo.find(Query.query(cr), PayOvertimeRequest.class)) sum += r.getRequestedMinutes();
        return sum;
    }

    private record Capped(long requested, long over, Integer dailyCap, Integer weeklyCap, boolean exceedsCompany) {}

    private Capped caps(String org, HrEmployee e, LocalDate d, long rounded, Policy p, PayOvertimeRule rule, boolean exceedCompany, String exceptId) {
        Integer daily = null, weekly = null;
        if (!exceedCompany) { daily = p.dailyCap(); weekly = p.weeklyCap(); }
        if (rule != null) { if (rule.getDailyCapMinutes() != null) daily = daily == null ? rule.getDailyCapMinutes() : Math.min(daily, rule.getDailyCapMinutes()); if (rule.getWeeklyCapMinutes() != null) weekly = weekly == null ? rule.getWeeklyCapMinutes() : Math.min(weekly, rule.getWeeklyCapMinutes()); }
        long allowed = daily == null ? rounded : Math.min(rounded, daily);
        if (weekly != null) {
            LocalDate ws = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.of(p.weekStart())));
            allowed = Math.min(allowed, Math.max(0, weekly - liveMinutesInWeek(org, e.getId(), ws, ws.plusDays(6), exceptId)));
        }
        return new Capped(allowed, rounded - allowed, daily, weekly, exceedCompany);
    }

    private PayOvertimeRequest draft(HrContext.Ctx c, HrEmployee e, LocalDate d, Map<String, Object> b, String exceptId) {
        Policy p = load(c.org());
        Evidence ev = evidence(c.org(), e, d, p);
        String settleAs = clean(b.get("settleAs")) == null ? "PAY" : clean(b.get("settleAs")).toUpperCase(Locale.ROOT);
        if (!settleAs.equals("PAY") && !settleAs.equals("COMP_LEAVE")) throw HrException.invalid("INVALID_SETTLE", "Choose PAY or COMP_LEAVE.");
        if (settleAs.equals("COMP_LEAVE") && (p.compTypeId() == null || p.compPerHalfDay() == null)) throw HrException.conflict("COMP_NOT_SET_UP", "Compensatory leave isn't set up. Choose the leave type and the minutes that earn half a day in the overtime policy.");
        String exceptionReason = clean(b.get("exceptionReason"));
        if (ev.noShift() && (exceptionReason == null || exceptionReason.length() < 4 || exceptionReason.length() > 300)) throw HrException.invalid("EXCEPTION_REASON", "This person has no shift, so say why this overtime is justified (4 to 300 characters). A payroll administrator will review it.");
        if (ev.eligible() == 0) throw HrException.conflict("NO_OVERTIME", "Attendance shows no overtime that day after the unpaid break and the daily minimum (worked " + ev.worked() + " min" + (ev.scheduled() > 0 ? ", shift " + ev.scheduled() + " min" : "") + ").");
        long rounded = round(ev.eligible(), p);
        boolean exceed = Boolean.parseBoolean(String.valueOf(b.get("exceedCompanyCap")));
        String capReason = clean(b.get("capExceptionReason"));
        if (exceed && (capReason == null || capReason.length() < 4 || capReason.length() > 300)) throw HrException.invalid("CAP_REASON", "Say why the company's own cap should be exceeded (4 to 300 characters).");
        PayOvertimeRule rule = ruleFor(c.org(), jurisdictionOf(c.org(), e.getId(), p), d);
        Capped cp = caps(c.org(), e, d, rounded, p, rule, exceed, exceptId);
        long requested = cp.requested();
        if (clean(b.get("requestedMinutes")) != null) {
            long asked; try { asked = Long.parseLong(clean(b.get("requestedMinutes"))); } catch (NumberFormatException ex) { asked = -1; }
            if (asked < 1) throw HrException.invalid("INVALID_MINUTES", "Minutes must be a whole number above 0.");
            requested = Math.min(requested, asked);
        }
        if (requested <= 0) throw HrException.conflict("CAP_REACHED", "All " + rounded + " minutes are over the cap" + (cp.weeklyCap() != null ? " for this week" : "") + ", so nothing can be requested. " + (exceed ? "" : "If the company's own cap may be exceeded, ask again with the cap exception and a reason."));
        PayOvertimeRequest r = new PayOvertimeRequest();
        r.setId(UUID.randomUUID().toString()); r.setOrganizationId(c.org()); r.setEmployeeId(e.getId()); r.setDate(d.toString()); r.setKind(ev.kind()); r.setBasis(ev.basis()); r.setShiftName(ev.shiftName());
        r.setWorkedMinutes(ev.worked()); r.setScheduledMinutes(ev.scheduled()); r.setBreakMinutes(ev.breakMin()); r.setEligibleMinutes(ev.eligible()); r.setRequestedMinutes(requested); r.setOverCapMinutes(Math.max(0, rounded - requested));
        r.setExceedsCompanyCap(exceed); r.setCapExceptionReason(exceed ? capReason : null); r.setExceptionReason(ev.noShift() ? exceptionReason : null); r.setNote(clean(b.get("note")));
        r.setSettleAs(settleAs); r.setEvidenceHash(ev.hash()); r.setRequestedBy(c.email()); r.setCreatedAt(Instant.now());
        return r;
    }

    private HrEmployee employee(String org, String id) {
        HrEmployee e = id == null ? null : mongo.findOne(Query.query(org(org).and("_id").is(id)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        return e;
    }

    private HrEmployee requestTarget(HrContext.Ctx c, Map<String, Object> b) {
        String id = clean(b.get("employeeId")) == null ? c.employeeId() : clean(b.get("employeeId"));
        if (id == null) throw HrException.invalid("NO_EMPLOYEE", "You don't have an employee record, so name the person.");
        if (!id.equals(c.employeeId())) pay.requireAdminAccess(c);      // anyone can ask for their own; asking for someone else is for payroll administrators
        return employee(c.org(), id);
    }

    /** What a request would look like, without saving it. */
    public Map<String, Object> preview(HrContext.Ctx c, Map<String, Object> b) {
        HrEmployee e = requestTarget(c, b);
        LocalDate d = date(b.get("date"), "the day");
        return view(draft(c, e, d, b, null), e);
    }

    private void noDoublePay(String org, String emp, LocalDate d) {
        YearMonth ym = YearMonth.from(d);
        if (monthly.hasLiveMonthlyApproval(org, emp, ym)) throw HrException.conflict("MONTH_APPROVED_FROM_ATTENDANCE", "Overtime for this person and month was already approved from attendance for the whole month, so a per-day request would pay it twice. Void that approval first.");
        if (monthly.manualEntries(org, emp, ym) > 0) throw HrException.conflict("MANUAL_OVERTIME_EXISTS", "Overtime was already entered by hand for this person and month. Void it first, or the hours would be paid twice.");
    }

    public Map<String, Object> create(HrContext.Ctx c, Map<String, Object> b) {
        HrEmployee e = requestTarget(c, b);
        LocalDate d = date(b.get("date"), "the day");
        noDoublePay(c.org(), e.getId(), d);
        PayOvertimeRequest r = draft(c, e, d, b, null);
        r.setStatus("SUBMITTING"); r.setSlotKey(c.org() + ":" + e.getId() + ":" + d);
        try { mongo.insert(r); } catch (DuplicateKeyException ex) { throw HrException.conflict("ALREADY_REQUESTED", "There is already a live overtime request for that person and day. Cancel it first."); }
        try {
            ApprovalCase made = hub.create(spec(c, r, e));
            mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("status").is("SUBMITTING")), new Update().set("status", "PENDING_APPROVAL").set("approvalId", made.getId()), PayOvertimeRequest.class);
        } catch (RuntimeException ex) {
            mongo.remove(Query.query(Criteria.where("_id").is(r.getId()).and("status").is("SUBMITTING")), PayOvertimeRequest.class);
            throw ex;
        }
        return view(load(c.org(), r.getId()), e);
    }

    private ApprovalHub.Spec spec(HrContext.Ctx c, PayOvertimeRequest r, HrEmployee e) {
        String me = c.email().toLowerCase(Locale.ROOT), self = e.getWorkEmail() == null ? "" : e.getWorkEmail().toLowerCase(Locale.ROOT);
        String manager = null;
        if (e.getManagerId() != null) { HrEmployee mg = mongo.findOne(Query.query(org(c.org()).and("_id").is(e.getManagerId())), HrEmployee.class); if (mg != null && mg.getWorkEmail() != null) manager = mg.getWorkEmail().toLowerCase(Locale.ROOT); }
        if (manager == null && !self.isEmpty()) manager = hub.managerOf(c.org(), self);
        List<String> first = new ArrayList<>(); String stageName = "Supervisor";
        if (manager != null && !manager.equals(me) && !manager.equals(self) && hub.isMember(c.org(), manager)) first.add(manager);
        else { stageName = "Workspace administrator (no supervisor can approve)"; for (String a : hub.admins(c.org())) if (!a.equals(me) && !a.equals(self)) first.add(a); }
        if (first.isEmpty()) throw HrException.conflict("NO_APPROVER", "Nobody other than you and the person can approve this. Set the person's manager or add another administrator.");
        ApprovalHub.Spec s = new ApprovalHub.Spec();
        s.org = c.org(); s.module = "OVERTIME"; s.type = "OVERTIME_REQUEST"; s.sourceId = r.getId(); s.version = r.getEvidenceHash(); s.requestedBy = c.email();
        s.title = "Overtime " + r.getDate() + " for " + (e.getFirstName() + " " + e.getLastName()).trim();
        s.summary.add(Map.of("label", "Day", "value", r.getDate() + " (" + r.getKind().toLowerCase(Locale.ROOT).replace('_', ' ') + ")")); s.summary.add(Map.of("label", "Worked", "value", r.getWorkedMinutes() + " min" + (r.getScheduledMinutes() > 0 ? " of a " + r.getScheduledMinutes() + " min shift" : " with no shift")));
        s.summary.add(Map.of("label", "Overtime asked", "value", r.getRequestedMinutes() + " min, to be " + ("PAY".equals(r.getSettleAs()) ? "paid" : "taken as compensatory leave")));
        if (r.getOverCapMinutes() > 0) s.summary.add(Map.of("label", "Over the cap (not asked for)", "value", r.getOverCapMinutes() + " min"));
        if (r.getExceptionReason() != null) s.summary.add(Map.of("label", "No-shift exception", "value", r.getExceptionReason()));
        if (r.isExceedsCompanyCap()) s.summary.add(Map.of("label", "Exceeds the company cap", "value", r.getCapExceptionReason()));
        s.stages.add(new ApprovalHub.StageSpec(stageName, "ANY", first));
        if (r.getExceptionReason() != null || r.isExceedsCompanyCap()) {
            List<String> admins = new ArrayList<>(), others = new ArrayList<>();
            for (String a : hub.admins(c.org())) { if (a.equals(me) || a.equals(self)) continue; admins.add(a); if (!first.contains(a)) others.add(a); }
            if (!others.isEmpty()) admins = others;      // a different person from the supervisor when there is one
            if (admins.isEmpty()) throw HrException.conflict("NO_APPROVER", "An exception needs a payroll administrator other than you and the person. Add another administrator.");
            s.stages.add(new ApprovalHub.StageSpec("Payroll administrator (exception)", "ANY", admins));
        }
        return s;
    }

    // ───────────────────────── views ─────────────────────────
    private PayOvertimeRequest load(String org, String id) {
        PayOvertimeRequest r = mongo.findOne(Query.query(org(org).and("_id").is(id)), PayOvertimeRequest.class);
        if (r == null) throw HrException.notFound("overtime request");
        return r;
    }

    Map<String, Object> view(PayOvertimeRequest r, HrEmployee e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId()); m.put("employeeId", r.getEmployeeId()); m.put("employeeName", e == null ? null : (e.getFirstName() + " " + e.getLastName()).trim()); m.put("date", r.getDate()); m.put("kind", r.getKind()); m.put("basis", r.getBasis()); m.put("shiftName", r.getShiftName());
        m.put("workedMinutes", r.getWorkedMinutes()); m.put("scheduledMinutes", r.getScheduledMinutes()); m.put("breakMinutes", r.getBreakMinutes()); m.put("eligibleMinutes", r.getEligibleMinutes()); m.put("requestedMinutes", r.getRequestedMinutes());
        m.put("overCapMinutes", r.getOverCapMinutes()); m.put("overCapNote", r.getOverCapMinutes() > 0 ? "Time over the cap is not part of this request and is not paid unless an exception is approved." : null);
        m.put("exceedsCompanyCap", r.isExceedsCompanyCap()); m.put("capExceptionReason", r.getCapExceptionReason()); m.put("exceptionReason", r.getExceptionReason()); m.put("note", r.getNote());
        m.put("settleAs", r.getSettleAs()); m.put("multiplier", r.getMultiplier() == null ? null : r.getMultiplier().toPlainString()); m.put("ruleId", r.getRuleId()); m.put("status", r.getStatus()); m.put("approvalId", r.getApprovalId()); m.put("decidedNote", r.getDecidedNote());
        m.put("requestedBy", r.getRequestedBy()); m.put("adjustmentId", r.getAdjustmentId()); m.put("payoutMonth", r.getPayoutMonth()); m.put("compHalves", r.getCompHalves()); m.put("settlementError", r.getSettlementError());
        m.put("reversalReason", r.getReversalReason()); m.put("reversedBy", r.getReversedBy()); m.put("reversalMonth", r.getReversalMonth());
        return m;
    }

    public Map<String, Object> get(HrContext.Ctx c, String id) {
        PayOvertimeRequest r = load(c.org(), id);
        if (!r.getEmployeeId().equals(c.employeeId()) && !r.getRequestedBy().equalsIgnoreCase(c.email())) pay.requireAdminAccess(c);
        return view(r, mongo.findOne(Query.query(org(c.org()).and("_id").is(r.getEmployeeId())), HrEmployee.class));
    }

    public List<Map<String, Object>> list(HrContext.Ctx c, boolean mineOnly, String status, String month) {
        Criteria cr = org(c.org());
        boolean admin;
        try { pay.requireAdminAccess(c); admin = true; } catch (HrException ex) { admin = false; }
        if (!admin || mineOnly) { if (c.employeeId() == null) return List.of(); cr = cr.and("employeeId").is(c.employeeId()); }
        if (clean(status) != null) cr = cr.and("status").is(status);
        if (clean(month) != null) { YearMonth ym; try { ym = YearMonth.parse(month); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_MONTH", "Enter a month such as 2026-03."); } cr = cr.and("date").gte(ym.atDay(1).toString()).lte(ym.atEndOfMonth().toString()); }
        List<Map<String, Object>> out = new ArrayList<>(); Map<String, HrEmployee> cache = new HashMap<>();
        for (PayOvertimeRequest r : mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "date")).limit(500), PayOvertimeRequest.class))
            out.add(view(r, cache.computeIfAbsent(r.getEmployeeId(), k -> mongo.findOne(Query.query(org(c.org()).and("_id").is(k)), HrEmployee.class))));
        return out;
    }

    /** Overtime attendance shows that nobody has asked for yet. Shown so it can be asked for or ignored; it never reduces anyone's pay. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> unapproved(HrContext.Ctx c, String monthText) {
        pay.requireAdminAccess(c);
        YearMonth ym; try { ym = YearMonth.parse(monthText); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_MONTH", "Enter a month such as 2026-03."); }
        Set<String> withShift = new HashSet<>();
        for (com.prowosma.backend.hr.model.HrShiftAssignment a : mongo.find(Query.query(org(c.org()).and("effectiveFrom").lte(ym.atEndOfMonth().toString())), com.prowosma.backend.hr.model.HrShiftAssignment.class)) withShift.add(a.getEmployeeId());
        List<HrEmployee> people = mongo.find(Query.query(org(c.org()).and("joinDate").lte(ym.atEndOfMonth().toString()).and("_id").in(withShift)).with(Sort.by("lastName")).limit(1000), HrEmployee.class);
        List<String> ids = new ArrayList<>(); for (HrEmployee e : people) ids.add(e.getId());
        HrAttendanceService.Bulk bulk = att().new Bulk(c.org(), ym, ids);
        Set<String> asked = new HashSet<>();
        for (PayOvertimeRequest r : mongo.find(Query.query(org(c.org()).and("date").gte(ym.atDay(1).toString()).lte(ym.atEndOfMonth().toString()).and("status").in(LIVE)), PayOvertimeRequest.class)) asked.add(r.getEmployeeId() + ":" + r.getDate());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (HrEmployee e : people) {
            if (monthly.hasLiveMonthlyApproval(c.org(), e.getId(), ym)) continue;
            for (Map<String, Object> day : (List<Map<String, Object>>) att().computeMonth(e, ym, bulk).get("days")) {
                long over = day.get("overtimeMinutes") == null ? 0 : ((Number) day.get("overtimeMinutes")).longValue(), rest = day.get("restDayMinutes") == null ? 0 : ((Number) day.get("restDayMinutes")).longValue();
                if (over + rest == 0 || asked.contains(e.getId() + ":" + day.get("date"))) continue;
                Map<String, Object> r = new LinkedHashMap<>(); r.put("employeeId", e.getId()); r.put("name", (e.getFirstName() + " " + e.getLastName()).trim()); r.put("date", day.get("date")); r.put("kind", over > 0 ? "WORKDAY" : "REST_DAY"); r.put("attendanceMinutes", over + rest);
                rows.add(r);
            }
        }
        return Map.of("month", ym.toString(), "rows", rows, "note", "Not approved. Nothing is deducted from anyone's pay for it.");
    }

    // ───────────────────────── approval hub ─────────────────────────
    @Override public String currentVersion(ApprovalCase c) {
        PayOvertimeRequest r = mongo.findOne(Query.query(Criteria.where("_id").is(c.getSourceId())), PayOvertimeRequest.class);
        if (r == null) return "GONE";
        HrEmployee e = mongo.findOne(Query.query(org(r.getOrganizationId()).and("_id").is(r.getEmployeeId())), HrEmployee.class);
        if (e == null) return "GONE";
        try { return evidence(r.getOrganizationId(), e, LocalDate.parse(r.getDate()), load(r.getOrganizationId())).hash(); } catch (HrException ex) { return "GONE"; }
    }

    @Override public void onApproved(ApprovalCase c) {
        PayOvertimeRequest r = mongo.findAndModify(Query.query(Criteria.where("_id").is(c.getSourceId()).and("status").is("PENDING_APPROVAL")), new Update().set("status", "APPROVED").set("decidedNote", "Approved"), FindAndModifyOptions.options().returnNew(true), PayOvertimeRequest.class);
        if (r == null) return;
        settle(r);
    }

    @Override public void onRejected(ApprovalCase c) { close(c.getSourceId(), "REJECTED", "Rejected"); }
    @Override public void onClosedWithoutDecision(ApprovalCase c, String why) { close(c.getSourceId(), "STALE", why); }

    private void close(String id, String status, String note) {
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is("PENDING_APPROVAL")), new Update().set("status", status).set("decidedNote", note).unset("slotKey"), PayOvertimeRequest.class);
    }

    private void fail(PayOvertimeRequest r, String why) { mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("settlementError", why), PayOvertimeRequest.class); }

    /** Pays or banks an approved request. Safe to run again: the pay one-off is keyed on the request and the leave credit is claimed once. */
    private void settle(PayOvertimeRequest r) {
        String org = r.getOrganizationId();
        HrEmployee e = employee(org, r.getEmployeeId());
        Policy p = load(org);
        LocalDate d = LocalDate.parse(r.getDate());
        try {
            YearMonth ym = YearMonth.from(d);
            if (monthly.hasLiveMonthlyApproval(org, e.getId(), ym) || monthly.manualEntries(org, e.getId(), ym) > 0) { fail(r, "Overtime for this person and month was entered another way since this was approved, so paying it would be a double payment. Cancel this request or void the other entry."); return; }
            Evidence ev = evidence(org, e, d, p);
            if (!ev.hash().equals(r.getEvidenceHash())) { fail(r, "Attendance or the overtime policy changed after approval. Cancel this request and ask again."); return; }
            PayOvertimeRule rule = ruleFor(org, jurisdictionOf(org, e.getId(), p), d);
            if (rule == null) { fail(r, "RULE_MISSING: no verified statutory overtime rule covers this person's jurisdiction and worker category on " + d + ". Add the rule from the official source, then retry."); return; }
            Capped cp = caps(org, e, d, r.getRequestedMinutes() + r.getOverCapMinutes(), p, rule, r.isExceedsCompanyCap(), r.getId());
            if (r.getRequestedMinutes() > cp.requested()) { fail(r, "CAP_CHANGED: the caps now allow only " + cp.requested() + " minutes for this day or week. Cancel and ask again."); return; }
            if ("PAY".equals(r.getSettleAs())) settlePay(r, e, p, rule, d); else settleComp(r, e, p, rule);
        } catch (HrException ex) { fail(r, ex.getMessage()); }
    }

    private YearMonth firstOpenMonth(String org, String emp, YearMonth from) {
        for (YearMonth m = from; !m.isAfter(YearMonth.now()); m = m.plusMonths(1)) if (pay.inputMonthOpen(org, emp, m)) return m;
        return null;
    }

    private void settlePay(PayOvertimeRequest r, HrEmployee e, Policy p, PayOvertimeRule rule, LocalDate d) {
        String base = "WORKDAY".equals(r.getKind()) ? p.workdayMultiplier() : p.restDayMultiplier();
        if (base == null) { fail(r, "POLICY_MISSING: set the overtime pay multipliers first."); return; }
        BigDecimal m = new BigDecimal(base), floor = "WORKDAY".equals(r.getKind()) ? rule.getMinWorkdayMultiplier() : rule.getMinRestDayMultiplier();
        if (floor != null && floor.compareTo(m) > 0) m = floor;       // the law's minimum wins over the company's lower rate
        YearMonth month = firstOpenMonth(r.getOrganizationId(), e.getId(), YearMonth.from(d));
        if (month == null) { fail(r, "NO_OPEN_MONTH: no pay month can take this yet. Retry once one is open."); return; }
        BigDecimal amount = pay.overtimeAmount(r.getOrganizationId(), e.getId(), d, r.getRequestedMinutes(), m);
        PayAdjustment a = pay.insertGenerated(system(r.getOrganizationId(), r.getRequestedBy()), e.getId(), month, "EARNING", "Overtime " + r.getDate() + " " + r.getRequestedMinutes() + " min x " + m.stripTrailingZeros().toPlainString(), amount, "otreq:" + r.getId(), "OVERTIME", true,
                "approved overtime request " + r.getId() + (floor != null && floor.compareTo(new BigDecimal(base)) > 0 ? " (statutory minimum multiplier applied)" : ""), null);
        mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("status", "SETTLED").set("adjustmentId", a.getId()).set("payoutMonth", a.getMonth()).set("multiplier", m).set("ruleId", rule.getId()).unset("settlementError"), PayOvertimeRequest.class);
    }

    private void settleComp(PayOvertimeRequest r, HrEmployee e, Policy p, PayOvertimeRule rule) {
        PayOvertimeRequest claimed = mongo.findAndModify(Query.query(Criteria.where("_id").is(r.getId()).and("status").is("APPROVED")), new Update().set("status", "SETTLING").unset("settlementError"), FindAndModifyOptions.options().returnNew(true), PayOvertimeRequest.class);
        if (claimed == null) return;
        String org = r.getOrganizationId(), key = org + ":" + e.getId();
        try {
            org.bson.Document bank = mongo.findAndModify(Query.query(Criteria.where("_id").is(key).and("credited").ne(r.getId())), new Update().inc("minutes", r.getRequestedMinutes()).addToSet("credited", r.getId()).set("organizationId", org).set("employeeId", e.getId()), FindAndModifyOptions.options().upsert(true).returnNew(true), org.bson.Document.class, BANK);
            long minutes = bank.get("minutes") instanceof Number n ? n.longValue() : 0;
            long halves = minutes / p.compPerHalfDay();
            if (halves > 0) {
                mongo.updateFirst(Query.query(Criteria.where("_id").is(key)), new Update().inc("minutes", -halves * p.compPerHalfDay()), BANK);
                try { leave.adjust(system(org, r.getRequestedBy()), Map.of("employeeId", e.getId(), "typeId", p.compTypeId(), "year", LocalDate.parse(r.getDate()).getYear(), "days", new BigDecimal(halves).divide(BigDecimal.valueOf(2)).toPlainString(), "note", "Compensatory leave for overtime " + r.getDate() + " (request " + r.getId() + ")")); }
                catch (RuntimeException ex) { mongo.updateFirst(Query.query(Criteria.where("_id").is(key)), new Update().inc("minutes", halves * p.compPerHalfDay()), BANK); throw ex; }
            }
            mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId())), new Update().set("status", "SETTLED").set("compHalves", halves).set("ruleId", rule.getId()), PayOvertimeRequest.class);
        } catch (RuntimeException ex) {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(key)), new Update().inc("minutes", -r.getRequestedMinutes()).pull("credited", r.getId()), BANK);
            mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("status").is("SETTLING")), new Update().set("status", "APPROVED").set("settlementError", ex.getMessage()), PayOvertimeRequest.class);
        }
    }

    public Map<String, Object> bank(HrContext.Ctx c, String employeeId) {
        if (!employeeId.equals(c.employeeId())) pay.requireAdminAccess(c);
        return Map.of("employeeId", employeeId, "minutes", bankMinutes(c.org(), employeeId));
    }

    /** Minutes earned toward the next half day of compensatory leave (not yet enough to credit). */
    public long bankMinutes(String org, String emp) {
        org.bson.Document d = mongo.findOne(Query.query(Criteria.where("_id").is(org + ":" + emp)), org.bson.Document.class, BANK);
        return d != null && d.get("minutes") instanceof Number n ? n.longValue() : 0;
    }

    // ───────────────────────── after the request ─────────────────────────
    public Map<String, Object> cancel(HrContext.Ctx c, String id) {
        PayOvertimeRequest r = load(c.org(), id);
        boolean mine = r.getRequestedBy().equalsIgnoreCase(c.email()) || r.getEmployeeId().equals(c.employeeId());
        if (!mine) pay.requireAdminAccess(c);
        boolean failedSettlement = "APPROVED".equals(r.getStatus()) && r.getSettlementError() != null;
        if (!"PENDING_APPROVAL".equals(r.getStatus()) && !failedSettlement) throw HrException.conflict("WRONG_STATE", "Only a request still waiting, or one approved but not yet settled, can be cancelled. A settled one is reversed instead (" + r.getStatus() + ").");
        if (mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is(r.getStatus())), new Update().set("status", "CANCELLED").unset("slotKey"), PayOvertimeRequest.class).getModifiedCount() == 0)
            throw HrException.conflict("WRONG_STATE", "This request changed while you were cancelling it (it may have just been approved). Reload.");
        if (r.getApprovalId() != null && "PENDING_APPROVAL".equals(r.getStatus())) { try { hub.cancelBySystem(c.org(), r.getApprovalId(), "Overtime request cancelled by " + c.email()); } catch (RuntimeException ignored) { } }
        return view(load(c.org(), id), mongo.findOne(Query.query(org(c.org()).and("_id").is(r.getEmployeeId())), HrEmployee.class));
    }

    public Map<String, Object> retry(HrContext.Ctx c, String id) {
        pay.requireAdminAccess(c);
        PayOvertimeRequest r = load(c.org(), id);
        if (!"APPROVED".equals(r.getStatus())) throw HrException.conflict("WRONG_STATE", "Only an approved request that hasn't settled can be retried (this one is " + r.getStatus() + ").");
        settle(r);
        return view(load(c.org(), id), mongo.findOne(Query.query(org(c.org()).and("_id").is(r.getEmployeeId())), HrEmployee.class));
    }

    /** Takes back a settled request: voids the pay while its month is open, otherwise recovers it as a deduction; takes back the leave only if it is still unused. */
    public Map<String, Object> reverse(HrContext.Ctx c, String id, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        String reason = clean(b.get("reason")); if (reason == null || reason.length() < 4 || reason.length() > 300) throw HrException.invalid("INVALID_REASON", "Say why, in 4 to 300 characters.");
        PayOvertimeRequest r = load(c.org(), id);
        if (!"SETTLED".equals(r.getStatus())) throw HrException.conflict("WRONG_STATE", "Only a settled request can be reversed (this one is " + r.getStatus() + ").");
        if (r.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't reverse overtime on your own pay.");
        PayOvertimeRequest claimed = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("SETTLED")), new Update().set("status", "REVERSING"), FindAndModifyOptions.options().returnNew(true), PayOvertimeRequest.class);
        if (claimed == null) throw HrException.conflict("WRONG_STATE", "That request changed. Reload.");
        try {
            String month = null;
            if ("PAY".equals(r.getSettleAs())) {
                PayAdjustment orig = r.getAdjustmentId() == null ? null : mongo.findOne(Query.query(Criteria.where("_id").is(r.getAdjustmentId())), PayAdjustment.class);
                if (orig != null && !orig.isVoided()) {
                    if (pay.inputMonthOpen(c.org(), r.getEmployeeId(), YearMonth.parse(orig.getMonth()))) { pay.voidInternal(c, orig.getId()); month = orig.getMonth(); }
                    else {
                        YearMonth m = firstOpenMonth(c.org(), r.getEmployeeId(), YearMonth.now());
                        if (m == null) throw HrException.conflict("NO_OPEN_MONTH", "The overtime was paid in a closed month and no open month can take the recovery yet.");
                        pay.insertGenerated(c, r.getEmployeeId(), m, "DEDUCTION", "Overtime reversal " + r.getDate(), orig.getAmount(), "otreqrev:" + r.getId(), "OTHER", false, "reversal by " + c.email() + ": " + reason, null);
                        month = m.toString();
                    }
                }
            } else {
                Policy p = load(c.org());
                if (r.getCompHalves() > 0) {
                    try { leave.adjust(c, Map.of("employeeId", r.getEmployeeId(), "typeId", p.compTypeId(), "year", LocalDate.parse(r.getDate()).getYear(), "days", "-" + new BigDecimal(r.getCompHalves()).divide(BigDecimal.valueOf(2)).toPlainString(), "note", "Overtime reversed: " + reason)); }
                    catch (HrException ex) { throw HrException.conflict("REVERSAL_BLOCKED", "The leave this overtime earned has been used or is waiting for approval, so it can't be taken back. " + ex.getMessage()); }
                }
                long leftover = r.getRequestedMinutes() - r.getCompHalves() * (p.compPerHalfDay() == null ? 0 : p.compPerHalfDay());
                if (leftover > 0 && mongo.findAndModify(Query.query(Criteria.where("_id").is(c.org() + ":" + r.getEmployeeId()).and("minutes").gte(leftover)), new Update().inc("minutes", -leftover), org.bson.Document.class, BANK) == null)
                    throw HrException.conflict("REVERSAL_BLOCKED", "Part of this overtime is already part of a later leave credit, so it can't be taken back on its own.");
            }
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "REVERSED").set("reversalReason", reason).set("reversedBy", c.email()).set("reversalMonth", month).unset("slotKey"), PayOvertimeRequest.class);
        } catch (RuntimeException ex) {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is("REVERSING")), new Update().set("status", "SETTLED"), PayOvertimeRequest.class);
            throw ex;
        }
        return view(load(c.org(), id), mongo.findOne(Query.query(org(c.org()).and("_id").is(r.getEmployeeId())), HrEmployee.class));
    }

    /** People whose settled or approved requests rest on attendance that has since changed. Payroll won't approve the month while any exist. */
    public List<String> staleRequests(String org, YearMonth ym) {
        List<String> out = new ArrayList<>(); Policy p = load(org);
        for (PayOvertimeRequest r : mongo.find(Query.query(org(org).and("date").gte(ym.atDay(1).toString()).lte(ym.atEndOfMonth().toString()).and("status").in("APPROVED", "SETTLED")), PayOvertimeRequest.class)) {
            HrEmployee e = mongo.findOne(Query.query(org(org).and("_id").is(r.getEmployeeId())), HrEmployee.class);
            if (e == null) continue;
            String now; try { now = evidence(org, e, LocalDate.parse(r.getDate()), p).hash(); } catch (HrException ex) { now = "GONE"; }
            if (!now.equals(r.getEvidenceHash())) out.add(r.getEmployeeId());
        }
        return out;
    }
}
