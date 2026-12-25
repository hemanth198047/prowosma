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

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Leave types, holidays, balances and requests.
 * Amounts are whole half-days. A request reserves its days from the balance with one conditional update (available >= days), so two simultaneous
 * requests can't spend the same day twice; reject and cancel give the days back. Weekends (Saturday, Sunday) and the workspace's holidays aren't counted.
 * A request must stay inside one calendar year, so each request touches exactly one balance.
 */
@Service
public class HrLeave {
    private final MongoTemplate mongo;
    private final HrHierarchyLock lock;
    private final HrService hr;

    public HrLeave(MongoTemplate mongo, HrHierarchyLock lock, HrService hr) { this.mongo = mongo; this.lock = lock; this.hr = hr; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    static BigDecimal days(long halves) { return BigDecimal.valueOf(halves).divide(BigDecimal.valueOf(2)).setScale(1); }

    static int toHalves(Object o, String field) {
        BigDecimal d;
        try { d = new BigDecimal(String.valueOf(o).trim()); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DAYS", field + " must be a number of days."); }
        BigDecimal h = d.multiply(BigDecimal.valueOf(2));
        if (h.stripTrailingZeros().scale() > 0 || h.abs().compareTo(BigDecimal.valueOf(2000)) > 0) throw HrException.invalid("INVALID_DAYS", field + " must be in steps of half a day and at most 1000.");
        return h.intValueExact();
    }

    private static LocalDate day(Object o, String field) {
        try { return LocalDate.parse(String.valueOf(o).trim()); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", field + " must be a date like 2026-01-31."); }
    }

    // ───────────────────────── leave types ─────────────────────────
    public List<Map<String, Object>> types(HrContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrLeaveType t : mongo.find(Query.query(org(c.org())).with(Sort.by("name")), HrLeaveType.class)) out.add(typeView(t));
        return out;
    }

    private Map<String, Object> typeView(HrLeaveType t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId()); m.put("name", t.getName()); m.put("code", t.getCode()); m.put("daysPerYear", days(t.getDaysPerYearHalves())); m.put("paid", t.isPaid()); m.put("active", t.isActive()); m.put("accrual", t.getAccrual()); m.put("carryOverMax", days(t.getCarryOverMaxHalves())); m.put("carryExpiryMonth", t.getCarryExpiryMonth()); m.put("encashMax", days(t.getEncashMaxHalves())); m.put("encashKeep", days(t.getEncashKeepHalves()));
        List<Map<String, Object>> ov = new ArrayList<>();
        for (HrLeaveType.Override o : t.getOverrides() == null ? List.<HrLeaveType.Override>of() : t.getOverrides()) {
            Map<String, Object> x = new LinkedHashMap<>(); x.put("scope", o.getScope()); x.put("value", o.getValue());
            x.put("daysPerYear", o.getDaysPerYearHalves() == null ? null : days(o.getDaysPerYearHalves())); x.put("carryOverMax", o.getCarryOverMaxHalves() == null ? null : days(o.getCarryOverMaxHalves()));
            x.put("encashMax", o.getEncashMaxHalves() == null ? null : days(o.getEncashMaxHalves())); x.put("encashKeep", o.getEncashKeepHalves() == null ? null : days(o.getEncashKeepHalves()));
            ov.add(x);
        }
        m.put("overrides", ov);
        return m;
    }

    public Map<String, Object> saveType(HrContext.Ctx c, String id, Map<String, Object> b) {
        c.requireAdmin();
        HrLeaveType t;
        if (id == null) { t = new HrLeaveType(); t.setOrganizationId(c.org()); }
        else { t = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrLeaveType.class); if (t == null) throw HrException.notFound("leave type"); }
        if (id == null || b.containsKey("name")) { String n = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim(); if (n.isEmpty() || n.length() > 80) throw HrException.invalid("INVALID_NAME", "Enter a name of at most 80 characters."); t.setName(n); }
        if (b.containsKey("code")) { String n = b.get("code") == null ? "" : String.valueOf(b.get("code")).trim(); if (n.length() > 10) throw HrException.invalid("INVALID_CODE", "A code is at most 10 characters."); t.setCode(n.isEmpty() ? null : n); }
        if (id == null || b.containsKey("daysPerYear")) { int h = toHalves(b.get("daysPerYear"), "Days per year"); if (h < 0) throw HrException.invalid("INVALID_DAYS", "Days per year can't be negative."); t.setDaysPerYearHalves(h); }
        if (b.containsKey("accrual")) { String a = String.valueOf(b.get("accrual")); if (!a.equals("UPFRONT") && !a.equals("MONTHLY")) throw HrException.invalid("INVALID_ACCRUAL", "Accrual must be UPFRONT or MONTHLY."); t.setAccrual(a); }
        if (b.containsKey("carryOverMax")) { int h = toHalves(b.get("carryOverMax"), "Carry-over limit"); if (h < 0) throw HrException.invalid("INVALID_DAYS", "The carry-over limit can't be negative."); t.setCarryOverMaxHalves(h); }
        if (b.containsKey("carryExpiryMonth")) { int m; try { m = Integer.parseInt(String.valueOf(b.get("carryExpiryMonth")).trim()); } catch (NumberFormatException ex) { m = -1; } if (m < 0 || m > 12) throw HrException.invalid("INVALID_MONTH", "Choose a month from 1 to 12, or 0 if carried days never lapse."); t.setCarryExpiryMonth(m); }
        if (b.containsKey("encashMax")) { int h = toHalves(b.get("encashMax"), "Pay-out limit"); if (h < 0) throw HrException.invalid("INVALID_DAYS", "The pay-out limit can't be negative."); t.setEncashMaxHalves(h); }
        if (b.containsKey("encashKeep")) { int h = toHalves(b.get("encashKeep"), "Days to keep"); if (h < 0) throw HrException.invalid("INVALID_DAYS", "Days to keep can't be negative."); t.setEncashKeepHalves(h); }
        if (b.containsKey("overrides")) t.setOverrides(parseOverrides(c.org(), b.get("overrides")));
        if (b.containsKey("paid")) t.setPaid(Boolean.parseBoolean(String.valueOf(b.get("paid"))));
        if (b.containsKey("active")) t.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
        if (!t.isPaid() && t.getOverrides() != null && t.getOverrides().stream().anyMatch(o -> o.getEncashMaxHalves() != null && o.getEncashMaxHalves() > 0)) throw HrException.invalid("UNPAID_TYPE", "Only paid leave can be paid out.");
        if (!t.isPaid() && t.getEncashMaxHalves() > 0) throw HrException.invalid("UNPAID_TYPE", "Only paid leave can be paid out.");
        try { mongo.save(t); } catch (DuplicateKeyException e) { throw HrException.conflict("NAME_TAKEN", "A leave type with that name already exists."); }
        return typeView(t);
    }

    private static final Set<String> OVERRIDE_SCOPES = Set.of("DEPARTMENT", "LOCATION", "COUNTRY", "EMPLOYMENT_TYPE");
    private static final List<String> PRECEDENCE = List.of("DEPARTMENT", "LOCATION", "COUNTRY", "EMPLOYMENT_TYPE");

    private List<HrLeaveType.Override> parseOverrides(String org, Object raw) {
        if (raw == null) return new ArrayList<>();
        if (!(raw instanceof List<?> l)) throw HrException.invalid("INVALID_OVERRIDES", "Overrides must be a list.");
        if (l.size() > 20) throw HrException.invalid("INVALID_OVERRIDES", "At most 20 overrides per leave type.");
        List<HrLeaveType.Override> out = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (Object item : l) {
            if (!(item instanceof Map<?, ?> m)) throw HrException.invalid("INVALID_OVERRIDES", "Each override must have a scope and a value.");
            HrLeaveType.Override o = new HrLeaveType.Override();
            String scope = m.get("scope") == null ? "" : String.valueOf(m.get("scope")).trim();
            String value = m.get("value") == null ? "" : String.valueOf(m.get("value")).trim();
            if (!OVERRIDE_SCOPES.contains(scope)) throw HrException.invalid("INVALID_SCOPE", "Choose department, location, country or employment type.");
            if (value.isEmpty() || value.length() > 60) throw HrException.invalid("INVALID_VALUE", "Enter who it applies to, at most 60 characters.");
            if ("DEPARTMENT".equals(scope) && !mongo.exists(Query.query(org(org).and("_id").is(value)), com.prowosma.backend.hr.model.HrDepartment.class)) throw HrException.invalid("DEPARTMENT_NOT_FOUND", "Choose a department from the list.");
            if ("EMPLOYMENT_TYPE".equals(scope) && !Set.of("FULL_TIME", "PART_TIME", "CONTRACT", "INTERN").contains(value)) throw HrException.invalid("INVALID_VALUE", "Choose a valid employment type.");
            if (!seen.add(scope + ":" + value.toLowerCase())) throw HrException.invalid("DUPLICATE_OVERRIDE", "There are two overrides for the same " + scope.toLowerCase().replace('_', ' ') + ".");
            o.setScope(scope); o.setValue(value);
            o.setDaysPerYearHalves(optHalves(m.get("daysPerYear"), "Days per year")); o.setCarryOverMaxHalves(optHalves(m.get("carryOverMax"), "Carry-over limit"));
            o.setEncashMaxHalves(optHalves(m.get("encashMax"), "Pay-out limit")); o.setEncashKeepHalves(optHalves(m.get("encashKeep"), "Days to keep"));
            if (o.getDaysPerYearHalves() == null && o.getCarryOverMaxHalves() == null && o.getEncashMaxHalves() == null && o.getEncashKeepHalves() == null) throw HrException.invalid("EMPTY_OVERRIDE", "An override must change at least one amount.");
            out.add(o);
        }
        return out;
    }

    private Integer optHalves(Object v, String label) {
        if (v == null || String.valueOf(v).trim().isEmpty()) return null;
        int h = toHalves(v, label);
        if (h < 0) throw HrException.invalid("INVALID_DAYS", label + " can't be negative.");
        return h;
    }

    private static boolean matches(HrLeaveType.Override o, HrEmployee e) {
        String v = o.getValue();
        return switch (o.getScope()) {
            case "DEPARTMENT" -> v.equals(e.getDepartmentId());
            case "LOCATION" -> e.getLocation() != null && v.equalsIgnoreCase(e.getLocation().trim());
            case "COUNTRY" -> e.getCountry() != null && v.equalsIgnoreCase(e.getCountry().trim());
            case "EMPLOYMENT_TYPE" -> v.equals(e.getEmploymentType());
            default -> false;
        };
    }

    /** The type as it applies to this person: each amount comes from the most specific matching override, or from the type itself. The stored type is not changed. */
    public HrLeaveType effective(HrEmployee e, HrLeaveType t) {
        if (t.getOverrides() == null || t.getOverrides().isEmpty()) return t;
        HrLeaveType r = new HrLeaveType();
        org.springframework.beans.BeanUtils.copyProperties(t, r);
        boolean d = false, c = false, em = false, ek = false;
        for (String scope : PRECEDENCE) for (HrLeaveType.Override o : t.getOverrides()) {
            if (!scope.equals(o.getScope()) || !matches(o, e)) continue;
            if (!d && o.getDaysPerYearHalves() != null) { r.setDaysPerYearHalves(o.getDaysPerYearHalves()); d = true; }
            if (!c && o.getCarryOverMaxHalves() != null) { r.setCarryOverMaxHalves(o.getCarryOverMaxHalves()); c = true; }
            if (!em && o.getEncashMaxHalves() != null) { r.setEncashMaxHalves(o.getEncashMaxHalves()); em = true; }
            if (!ek && o.getEncashKeepHalves() != null) { r.setEncashKeepHalves(o.getEncashKeepHalves()); ek = true; }
        }
        return r;
    }

    // ───────────────────────── holidays ─────────────────────────
    public List<Map<String, Object>> holidays(HrContext.Ctx c, int year) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrHoliday h : mongo.find(Query.query(org(c.org()).and("date").gte(year + "-01-01").lte(year + "-12-31")).with(Sort.by("date")), HrHoliday.class)) out.add(Map.of("id", h.getId(), "date", h.getDate(), "name", h.getName()));
        return out;
    }

    public Map<String, Object> addHoliday(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        HrHoliday h = new HrHoliday(); h.setOrganizationId(c.org());
        h.setDate(day(b.get("date"), "Date").toString());
        String n = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim();
        if (n.isEmpty() || n.length() > 120) throw HrException.invalid("INVALID_NAME", "Enter a name of at most 120 characters.");
        h.setName(n);
        try { mongo.insert(h); } catch (DuplicateKeyException e) { throw HrException.conflict("DATE_TAKEN", "There is already a holiday on that date."); }
        return Map.of("id", h.getId(), "date", h.getDate(), "name", h.getName());
    }

    public void removeHoliday(HrContext.Ctx c, String id) {
        c.requireAdmin();
        if (mongo.remove(Query.query(org(c.org()).and("_id").is(id)), HrHoliday.class).getDeletedCount() == 0) throw HrException.notFound("holiday");
    }

    // ───────────────────────── balances ─────────────────────────
    private HrEmployee employee(HrContext.Ctx c, String id) {
        HrEmployee e = id == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrEmployee.class);
        if (e == null) throw HrException.notFound("employee");
        return e;
    }

    private HrLeaveType type(HrContext.Ctx c, String id) {
        HrLeaveType t = id == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrLeaveType.class);
        if (t == null) throw HrException.invalid("TYPE_NOT_FOUND", "That leave type doesn't exist.");
        return t;
    }

    /** Months of {@code year} that count towards a MONTHLY type for this person: from the join month (or January) to now (or December for a past year, none for a future one). */
    static int effectiveMonths(HrEmployee e, int year, LocalDate today) {
        LocalDate join = LocalDate.parse(e.getJoinDate());
        int start = join.getYear() > year ? 13 : join.getYear() == year ? join.getMonthValue() : 1;
        int end = year < today.getYear() ? 12 : year > today.getYear() ? 0 : today.getMonthValue();
        return Math.max(0, end - start + 1);
    }

    /**
     * The balance for one person, type and year; created on first use. An UPFRONT type starts with the whole year. A MONTHLY type starts at zero and is brought up to date
     * every time it is read: months are credited as floor(yearly * months / 12) half-days, so the total is exact at 12 months and a crediting step can be applied only once
     * (it is a conditional update on the number of months already credited). The id is deterministic, so a double create is harmless.
     */
    private HrLeaveBalance balance(String org, HrEmployee e, HrLeaveType base, int year) {
        HrLeaveType t = effective(e, base);
        String id = org + ":" + e.getId() + ":" + t.getId() + ":" + year;
        HrLeaveBalance b = mongo.findOne(Query.query(Criteria.where("_id").is(id)), HrLeaveBalance.class);
        if (b == null) {
            boolean monthly = "MONTHLY".equals(t.getAccrual());
            b = new HrLeaveBalance(); b.setId(id); b.setOrganizationId(org); b.setEmployeeId(e.getId()); b.setTypeId(t.getId()); b.setYear(year);
            b.setEntitledHalves(monthly ? 0 : t.getDaysPerYearHalves()); b.setAvailableHalves(b.getEntitledHalves());
            try { mongo.insert(b); } catch (DuplicateKeyException already) { b = mongo.findOne(Query.query(Criteria.where("_id").is(id)), HrLeaveBalance.class); }
        }
        if (!"MONTHLY".equals(t.getAccrual())) return b;
        for (int attempt = 0; attempt < 3; attempt++) {
            int target = effectiveMonths(e, year, LocalDate.now());
            if (b.getAccruedMonths() >= target) return b;
            long delta = (long) t.getDaysPerYearHalves() * target / 12 - (long) t.getDaysPerYearHalves() * b.getAccruedMonths() / 12;
            HrLeaveBalance got = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("accruedMonths").is(b.getAccruedMonths())),
                    new Update().set("accruedMonths", target).inc("entitledHalves", delta).inc("availableHalves", delta), FindAndModifyOptions.options().returnNew(true), HrLeaveBalance.class);
            b = got != null ? got : mongo.findOne(Query.query(Criteria.where("_id").is(id)), HrLeaveBalance.class);
            if (got != null) return got;
        }
        return b;
    }

    public List<Map<String, Object>> balances(HrContext.Ctx c, String employeeId, int year) {
        HrEmployee e = employee(c, employeeId == null ? c.employeeId() : employeeId);
        if (!e.getId().equals(c.employeeId()) && !hr.canManage(c, e)) throw HrException.notFound("employee");
        List<Map<String, Object>> out = new ArrayList<>();
        for (HrLeaveType t : mongo.find(Query.query(org(c.org()).and("active").is(true)).with(Sort.by("name")), HrLeaveType.class)) {
            HrLeaveBalance b = balance(c.org(), e, t, year);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("typeId", t.getId()); m.put("type", t.getName()); m.put("year", year); m.put("entitled", days(b.getEntitledHalves())); m.put("available", days(b.getAvailableHalves()));
            m.put("pending", days(b.getPendingHalves())); m.put("used", days(b.getUsedHalves())); m.put("carriedOver", days(b.getCarriedHalves())); m.put("accrual", t.getAccrual());
            out.add(m);
        }
        return out;
    }

    /** HR gives or takes back days (carry-over, a grant, a correction). It can't take away days that are already used or pending. */
    public Map<String, Object> adjust(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        HrEmployee e = employee(c, b.get("employeeId") == null ? null : String.valueOf(b.get("employeeId")));
        HrLeaveType t = type(c, b.get("typeId") == null ? null : String.valueOf(b.get("typeId")));
        int year;
        try { year = Integer.parseInt(String.valueOf(b.get("year")).trim()); } catch (RuntimeException ex) { year = 0; }
        if (year < 2000 || year > 2100) throw HrException.invalid("INVALID_YEAR", "Enter a year.");
        int delta = toHalves(b.get("days"), "Days");
        String note = b.get("note") == null ? "" : String.valueOf(b.get("note")).trim();
        if (delta == 0) throw HrException.invalid("INVALID_DAYS", "Enter the number of days to add or remove.");
        if (note.isEmpty() || note.length() > 300) throw HrException.invalid("INVALID_NOTE", "Say why, in at most 300 characters.");
        HrLeaveBalance cur = balance(c.org(), e, t, year);
        Query q = Query.query(Criteria.where("_id").is(cur.getId()));
        if (delta < 0) q.addCriteria(Criteria.where("availableHalves").gte(-delta));
        HrLeaveBalance got = mongo.findAndModify(q, new Update().inc("availableHalves", delta).inc("entitledHalves", delta), FindAndModifyOptions.options().returnNew(true), HrLeaveBalance.class);
        if (got == null) throw HrException.conflict("NOT_ENOUGH_BALANCE", "That would take away days that are already used or waiting for approval.");
        HrEvent v = new HrEvent(); v.setOrganizationId(c.org()); v.setEmployeeId(e.getId()); v.setType("LEAVE_ADJUSTED"); v.setEffectiveDate(LocalDate.now().toString());
        v.setFromValue(t.getName() + " " + year); v.setToValue((delta > 0 ? "+" : "") + days(delta)); v.setNote(note); v.setBy(c.email()); v.setAt(Instant.now());
        mongo.insert(v);
        return Map.of("typeId", t.getId(), "year", year, "available", days(got.getAvailableHalves()), "entitled", days(got.getEntitledHalves()));
    }

    /**
     * Moves unused leave from {@code year - 1} into {@code year}, up to each type's carry-over limit, for everyone who was employed in the earlier year and hasn't left.
     * Safe to run again: a balance that has had its carry-over applied is skipped, and the application is one conditional update.
     */
    public Map<String, Object> carryOver(HrContext.Ctx c, int year) {
        c.requireAdmin();
        if (year < 2001 || year > LocalDate.now().getYear()) throw HrException.invalid("INVALID_YEAR", "Carry-over goes into this year or an earlier one, once the year before it has ended.");
        long people = 0, halvesMoved = 0, skipped = 0;
        Set<String> touched = new HashSet<>();
        List<HrLeaveType> types = mongo.find(Query.query(org(c.org()).and("active").is(true).orOperator(Criteria.where("carryOverMaxHalves").gt(0), Criteria.where("overrides.0").exists(true))), HrLeaveType.class);
        for (HrEmployee e : mongo.find(Query.query(org(c.org()).and("status").ne("TERMINATED")), HrEmployee.class)) {
            if (LocalDate.parse(e.getJoinDate()).getYear() > year - 1) continue;
            for (HrLeaveType t : types) {
                HrLeaveBalance prev = balance(c.org(), e, t, year - 1);
                HrLeaveBalance cur = balance(c.org(), e, t, year);
                if (cur.isCarryDone()) { skipped++; continue; }
                long amount = Math.max(0, Math.min(prev.getAvailableHalves(), effective(e, t).getCarryOverMaxHalves()));
                HrLeaveBalance won = mongo.findAndModify(Query.query(Criteria.where("_id").is(cur.getId()).and("carryDone").is(false)),
                        new Update().set("carryDone", true).set("carriedHalves", amount).inc("entitledHalves", amount).inc("availableHalves", amount), FindAndModifyOptions.options().returnNew(true), HrLeaveBalance.class);
                if (won == null) { skipped++; continue; }
                halvesMoved += amount; if (amount > 0 && touched.add(e.getId())) people++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("year", year); out.put("people", people); out.put("daysCarried", days(halvesMoved)); out.put("alreadyDone", skipped);
        return out;
    }

    /**
     * Takes off days carried in from the year before that were not used by the end of each type's expiry month. Carried days are used first, so what lapses is
     * whatever is left of the carried amount after this year's use, and never more than is available. HR runs it once the month has ended; running it again changes nothing.
     */
    public Map<String, Object> expireCarried(HrContext.Ctx c, int year) {
        c.requireAdmin();
        if (year < 2001 || year > LocalDate.now().getYear()) throw HrException.invalid("INVALID_YEAR", "Enter this year or an earlier one.");
        long people = 0, halvesLapsed = 0, skipped = 0, notDue = 0;
        Set<String> touched = new HashSet<>();
        for (HrLeaveType t : mongo.find(Query.query(org(c.org()).and("carryExpiryMonth").gt(0)), HrLeaveType.class)) {
            LocalDate due = java.time.YearMonth.of(year, t.getCarryExpiryMonth()).atEndOfMonth();
            if (!LocalDate.now().isAfter(due)) { notDue++; continue; }
            for (HrLeaveBalance b : mongo.find(Query.query(org(c.org()).and("typeId").is(t.getId()).and("year").is(year).and("carriedHalves").gt(0).and("carryExpired").is(false)), HrLeaveBalance.class)) {
                long lapse = Math.max(0, Math.min(b.getAvailableHalves(), b.getCarriedHalves() - b.getUsedHalves() - b.getPendingHalves()));
                HrLeaveBalance won = mongo.findAndModify(Query.query(Criteria.where("_id").is(b.getId()).and("carryExpired").is(false).and("availableHalves").gte(lapse).and("usedHalves").is(b.getUsedHalves()).and("pendingHalves").is(b.getPendingHalves())),
                        new Update().set("carryExpired", true).set("expiredHalves", lapse).inc("availableHalves", -lapse).inc("entitledHalves", -lapse), FindAndModifyOptions.options().returnNew(true), HrLeaveBalance.class);
                if (won == null) { skipped++; continue; }
                halvesLapsed += lapse;
                if (lapse > 0) {
                    if (touched.add(b.getEmployeeId())) people++;
                    HrEvent v = new HrEvent(); v.setOrganizationId(c.org()); v.setEmployeeId(b.getEmployeeId()); v.setType("LEAVE_LAPSED"); v.setEffectiveDate(LocalDate.now().toString());
                    v.setFromValue(t.getName() + " " + year); v.setToValue(days(lapse) + " carried days lapsed"); v.setBy(c.email()); v.setAt(Instant.now());
                    mongo.insert(v);
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("year", year); out.put("people", people); out.put("daysLapsed", days(halvesLapsed)); out.put("changedMeanwhile", skipped); out.put("typesNotYetDue", notDue);
        return out;
    }

    /** Who is away between two dates: HR sees everyone, a manager their reports and themselves, anyone else only themselves. Holidays are included for everyone. */
    public Map<String, Object> calendar(HrContext.Ctx c, String fromText, String toText) {
        LocalDate from = day(fromText, "From date"), to = day(toText, "To date");
        if (to.isBefore(from) || to.toEpochDay() - from.toEpochDay() > 93) throw HrException.invalid("INVALID_RANGE", "Choose a range of up to about three months.");
        Map<String, HrEmployee> people = new HashMap<>(); Map<String, String> types = new HashMap<>();
        List<Map<String, Object>> away = new ArrayList<>();
        for (HrLeaveRequest r : mongo.find(Query.query(org(c.org()).and("status").in("APPROVED", "PENDING").and("fromDate").lte(to.toString()).and("toDate").gte(from.toString())).with(Sort.by("fromDate")).limit(2000), HrLeaveRequest.class)) {
            HrEmployee e = people.computeIfAbsent(r.getEmployeeId(), k -> mongo.findOne(Query.query(org(c.org()).and("_id").is(k)), HrEmployee.class));
            if (e == null || "TERMINATED".equals(e.getStatus())) continue;
            boolean mine = e.getId().equals(c.employeeId());
            if (!mine && !hr.canManage(c, e)) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("employeeId", e.getId()); m.put("employee", (e.getFirstName() + " " + e.getLastName()).trim()); m.put("fromDate", r.getFromDate()); m.put("toDate", r.getToDate()); m.put("halfDay", r.isHalfDay()); m.put("status", r.getStatus());
            m.put("type", types.computeIfAbsent(r.getTypeId(), k -> { HrLeaveType t = mongo.findOne(Query.query(Criteria.where("_id").is(k)), HrLeaveType.class); return t == null ? "Leave" : t.getName(); }));
            away.add(m);
        }
        List<Map<String, Object>> hol = new ArrayList<>();
        for (HrHoliday h : mongo.find(Query.query(org(c.org()).and("date").gte(from.toString()).lte(to.toString())).with(Sort.by("date")), HrHoliday.class)) hol.add(Map.of("date", h.getDate(), "name", h.getName()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", from.toString()); out.put("to", to.toString()); out.put("away", away); out.put("holidays", hol); out.put("weekendDays", weekend(c.org()));
        return out;
    }

    // ───────────────────────── requests ─────────────────────────
    /** Weekly days off for the workspace (ISO 1=Monday..7=Sunday); Saturday and Sunday unless HR changed it. */
    public Set<Integer> weekend(String org) {
        org.bson.Document d = mongo.findOne(Query.query(Criteria.where("organizationId").is(org)), org.bson.Document.class, "hr_leave_settings");
        Set<Integer> out = new TreeSet<>();
        if (d == null || !(d.get("weekendDays") instanceof List<?> l)) { out.add(6); out.add(7); return out; }
        for (Object o : l) out.add(((Number) o).intValue());
        return out;
    }

    public Map<String, Object> settings(HrContext.Ctx c) { return Map.of("weekendDays", weekend(c.org())); }

    public Map<String, Object> saveSettings(HrContext.Ctx c, Map<String, Object> b) {
        c.requireAdmin();
        if (!(b.get("weekendDays") instanceof List<?> l) || l.size() > 6) throw HrException.invalid("INVALID_WEEKEND", "Choose between none and six weekly days off.");
        Set<Integer> days = new TreeSet<>();
        for (Object o : l) {
            int v;
            try { v = Integer.parseInt(String.valueOf(o)); } catch (NumberFormatException e) { throw HrException.invalid("INVALID_WEEKEND", "Days are numbered 1 (Monday) to 7 (Sunday)."); }
            if (v < 1 || v > 7) throw HrException.invalid("INVALID_WEEKEND", "Days are numbered 1 (Monday) to 7 (Sunday).");
            days.add(v);
        }
        mongo.upsert(Query.query(Criteria.where("organizationId").is(c.org())), new Update().set("weekendDays", new ArrayList<>(days)).set("updatedAt", Instant.now()), "hr_leave_settings");
        return Map.of("weekendDays", days);
    }

    private long countDays(String org, LocalDate from, LocalDate to) {
        Set<Integer> weekend = weekend(org);
        Set<String> off = new HashSet<>();
        for (HrHoliday h : mongo.find(Query.query(org(org).and("date").gte(from.toString()).lte(to.toString())), HrHoliday.class)) off.add(h.getDate());
        long n = 0;
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (weekend.contains(d.getDayOfWeek().getValue()) || off.contains(d.toString())) continue;
            n++;
        }
        return n;
    }

    public Map<String, Object> request(HrContext.Ctx c, Map<String, Object> b) {
        if (c.employeeId() == null) throw HrException.forbidden("You don't have an employee record yet. Ask HR to add you.");
        HrEmployee e = employee(c, c.employeeId());
        if ("TERMINATED".equals(e.getStatus())) throw HrException.conflict("EMPLOYEE_TERMINATED", "This person has left.");
        HrLeaveType t = type(c, b.get("typeId") == null ? null : String.valueOf(b.get("typeId")));
        if (!t.isActive()) throw HrException.invalid("TYPE_INACTIVE", "That leave type isn't available.");
        LocalDate from = day(b.get("fromDate"), "From date"), to = b.get("toDate") == null || String.valueOf(b.get("toDate")).isBlank() ? from : day(b.get("toDate"), "To date");
        boolean half = Boolean.parseBoolean(String.valueOf(b.get("halfDay")));
        if (to.isBefore(from)) throw HrException.invalid("INVALID_RANGE", "The last day can't be before the first day.");
        if (from.getYear() != to.getYear()) throw HrException.invalid("SPANS_YEARS", "Split leave that crosses a year end into two requests.");
        if (from.isBefore(LocalDate.now().minusDays(31))) throw HrException.invalid("TOO_OLD", "Leave can't be requested for dates more than 31 days ago. Ask HR.");
        if (from.isBefore(LocalDate.parse(e.getJoinDate()))) throw HrException.invalid("BEFORE_JOINING", "Leave can't start before the join date.");
        if (to.toEpochDay() - from.toEpochDay() > 365) throw HrException.invalid("INVALID_RANGE", "That range is too long.");
        if (half && !from.equals(to)) throw HrException.invalid("INVALID_HALF_DAY", "A half day must be a single day.");
        long working = countDays(c.org(), from, to);
        if (working == 0) throw HrException.invalid("NO_WORKING_DAYS", "Those dates are all weekends or holidays, so no leave is needed.");
        long halves = half ? 1 : working * 2;
        String reason = b.get("reason") == null ? null : String.valueOf(b.get("reason")).trim();
        if (reason != null && reason.length() > 500) throw HrException.invalid("INVALID_REASON", "The reason can be at most 500 characters.");
        if (reason != null && reason.isEmpty()) reason = null;
        String lockKey = c.org() + ":leave:" + e.getId();
        String reasonFinal = reason;
        return lock.run(lockKey, () -> {
            for (HrLeaveRequest r : mongo.find(Query.query(org(c.org()).and("employeeId").is(e.getId()).and("status").in("PENDING", "APPROVED").and("fromDate").lte(to.toString()).and("toDate").gte(from.toString())), HrLeaveRequest.class)) {
                throw HrException.conflict("OVERLAP", "You already have leave requested for " + r.getFromDate() + (r.getToDate().equals(r.getFromDate()) ? "" : " to " + r.getToDate()) + ".");
            }
            HrLeaveBalance bal = balance(c.org(), e, t, from.getYear());
            HrLeaveBalance got = mongo.findAndModify(Query.query(Criteria.where("_id").is(bal.getId()).and("availableHalves").gte(halves)),
                    new Update().inc("availableHalves", -halves).inc("pendingHalves", halves), FindAndModifyOptions.options().returnNew(true), HrLeaveBalance.class);
            if (got == null) throw HrException.conflict("NOT_ENOUGH_BALANCE", "You have " + days(bal.getAvailableHalves()) + " day(s) of " + t.getName() + " left, and this needs " + days(halves) + ".");
            HrLeaveRequest r = new HrLeaveRequest();
            r.setOrganizationId(c.org()); r.setEmployeeId(e.getId()); r.setTypeId(t.getId()); r.setFromDate(from.toString()); r.setToDate(to.toString()); r.setHalfDay(half);
            r.setHalves(halves); r.setReason(reasonFinal); r.setCreatedAt(Instant.now());
            try { mongo.insert(r); }
            catch (RuntimeException ex) { mongo.updateFirst(Query.query(Criteria.where("_id").is(bal.getId())), new Update().inc("availableHalves", halves).inc("pendingHalves", -halves), HrLeaveBalance.class); throw ex; }
            return view(c, r, e);
        });
    }

    /** Working days of approved UNPAID leave that fall between the two dates (inclusive). A half day counts as 0.5. Used by payroll for loss of pay. */
    /** Paid-out leave: takes days off a balance (counted as used) if enough are available. Only the day count is recorded in HR history, never an amount. */
    public int encash(String org, String employeeId, String typeId, int year, long halves, String by) {
        HrEmployee e = mongo.findOne(Query.query(org(org).and("_id").is(employeeId)), HrEmployee.class);
        HrLeaveType t = mongo.findOne(Query.query(org(org).and("_id").is(typeId)), HrLeaveType.class);
        if (e == null || t == null || !t.isPaid() || !t.isActive()) throw HrException.invalid("TYPE_NOT_ENCASHABLE", "Only an active paid leave type can be paid out.");
        HrLeaveBalance cur = balance(org, e, t, year);
        HrLeaveBalance got = mongo.findAndModify(Query.query(Criteria.where("_id").is(cur.getId()).and("availableHalves").gte(halves)), new Update().inc("availableHalves", -halves).inc("usedHalves", halves), FindAndModifyOptions.options().returnNew(true), HrLeaveBalance.class);
        if (got == null) throw HrException.conflict("NOT_ENOUGH_BALANCE", "Not enough " + t.getName() + " leave is available to pay out.");
        HrEvent v = new HrEvent(); v.setOrganizationId(org); v.setEmployeeId(employeeId); v.setType("LEAVE_ENCASHED"); v.setEffectiveDate(LocalDate.now().toString());
        v.setFromValue(t.getName() + " " + year); v.setToValue(days(halves) + " days paid out"); v.setBy(by); v.setAt(Instant.now());
        mongo.insert(v);
        return (int) got.getAvailableHalves();
    }

    /** True once the following year's carry-over has been applied, after which days of {@code year} can no longer be paid out or put back without counting twice. */
    public boolean carriedForward(String org, String employeeId, String typeId, int year) {
        HrLeaveBalance next = mongo.findOne(Query.query(Criteria.where("_id").is(org + ":" + employeeId + ":" + typeId + ":" + (year + 1))), HrLeaveBalance.class);
        return next != null && next.isCarryDone();
    }

    /** Undo of {@link #encash} when a settlement fails part-way. */
    public void unEncash(String org, String employeeId, String typeId, int year, long halves) {
        mongo.updateFirst(Query.query(Criteria.where("_id").is(org + ":" + employeeId + ":" + typeId + ":" + year)), new Update().inc("availableHalves", halves).inc("usedHalves", -halves), HrLeaveBalance.class);
    }

    /** Days (half-days allowed) available now in an active paid type for the year, for settlement preview. */
    public List<Map<String, Object>> paidBalances(String org, String employeeId, int year) {
        HrEmployee e = mongo.findOne(Query.query(org(org).and("_id").is(employeeId)), HrEmployee.class);
        List<Map<String, Object>> out = new ArrayList<>();
        if (e == null) return out;
        for (HrLeaveType t : mongo.find(Query.query(org(org).and("active").is(true).and("paid").is(true)).with(Sort.by("name")), HrLeaveType.class)) {
            HrLeaveBalance b = balance(org, e, t, year);
            Map<String, Object> m = new LinkedHashMap<>(); m.put("typeId", t.getId()); m.put("type", t.getName()); m.put("year", year); m.put("availableHalves", b.getAvailableHalves()); m.put("available", days(b.getAvailableHalves()));
            out.add(m);
        }
        return out;
    }

    public BigDecimal unpaidLeaveDays(String org, String employeeId, LocalDate from, LocalDate to) {
        Map<String, Boolean> paid = new HashMap<>();
        long halves = 0;
        for (HrLeaveRequest r : mongo.find(Query.query(org(org).and("employeeId").is(employeeId).and("status").is("APPROVED").and("fromDate").lte(to.toString()).and("toDate").gte(from.toString())), HrLeaveRequest.class)) {
            boolean isPaid = paid.computeIfAbsent(r.getTypeId(), k -> { HrLeaveType t = mongo.findOne(Query.query(Criteria.where("_id").is(k)), HrLeaveType.class); return t == null || t.isPaid(); });
            if (isPaid) continue;
            if (r.isHalfDay()) { halves += 1; continue; }
            LocalDate a = LocalDate.parse(r.getFromDate()).isBefore(from) ? from : LocalDate.parse(r.getFromDate());
            LocalDate z = LocalDate.parse(r.getToDate()).isAfter(to) ? to : LocalDate.parse(r.getToDate());
            halves += 2 * countDays(org, a, z);
        }
        return days(halves);
    }

    private Map<String, Object> view(HrContext.Ctx c, HrLeaveRequest r, HrEmployee e) {
        boolean sees = e.getId().equals(c.employeeId()) || hr.canManage(c, e);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId()); m.put("employeeId", r.getEmployeeId()); m.put("employee", (e.getFirstName() + " " + e.getLastName()).trim());
        m.put("typeId", r.getTypeId()); HrLeaveType t = mongo.findOne(Query.query(Criteria.where("_id").is(r.getTypeId())), HrLeaveType.class); m.put("type", t == null ? "" : t.getName());
        m.put("fromDate", r.getFromDate()); m.put("toDate", r.getToDate()); m.put("halfDay", r.isHalfDay()); m.put("days", days(r.getHalves())); m.put("status", r.getStatus());
        if (sees) { m.put("reason", r.getReason()); m.put("decisionNote", r.getDecisionNote()); m.put("decidedBy", r.getDecidedBy()); }
        return m;
    }

    /** scope "mine": my own; "team": people below me waiting for a decision (everyone, for HR); other filters apply on top. */
    public List<Map<String, Object>> list(HrContext.Ctx c, String scope, String status) {
        List<Map<String, Object>> out = new ArrayList<>();
        Criteria cr = org(c.org());
        if (status != null && !status.isBlank()) cr = cr.and("status").is(status);
        if ("team".equals(scope)) {
            if (!c.admin() && c.employeeId() == null) return out;
        } else {
            if (c.employeeId() == null) return out;
            cr = cr.and("employeeId").is(c.employeeId());
        }
        Map<String, HrEmployee> cache = new HashMap<>();
        for (HrLeaveRequest r : mongo.find(Query.query(cr).with(Sort.by(Sort.Direction.DESC, "fromDate")).limit(500), HrLeaveRequest.class)) {
            HrEmployee e = cache.computeIfAbsent(r.getEmployeeId(), k -> mongo.findOne(Query.query(org(c.org()).and("_id").is(k)), HrEmployee.class));
            if (e == null) continue;
            if ("team".equals(scope) && (e.getId().equals(c.employeeId()) || !hr.canManage(c, e))) continue;
            out.add(view(c, r, e));
        }
        return out;
    }

    private HrLeaveRequest req(HrContext.Ctx c, String id) {
        HrLeaveRequest r = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), HrLeaveRequest.class);
        if (r == null) throw HrException.notFound("leave request");
        return r;
    }

    private String balanceId(HrLeaveRequest r) { return r.getOrganizationId() + ":" + r.getEmployeeId() + ":" + r.getTypeId() + ":" + LocalDate.parse(r.getFromDate()).getYear(); }

    public Map<String, Object> decide(HrContext.Ctx c, String id, boolean approve, String note) {
        HrLeaveRequest r = req(c, id);
        HrEmployee e = employee(c, r.getEmployeeId());
        if (e.getId().equals(c.employeeId())) throw HrException.forbidden("You can't decide your own leave.");
        if (!hr.canManage(c, e)) throw HrException.notFound("leave request");
        if (note != null && note.length() > 300) throw HrException.invalid("INVALID_NOTE", "The note can be at most 300 characters.");
        HrLeaveRequest won = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").is("PENDING")),
                new Update().set("status", approve ? "APPROVED" : "REJECTED").set("decidedBy", c.email()).set("decisionNote", note == null || note.isBlank() ? null : note.trim()).set("decidedAt", Instant.now().toString()),
                FindAndModifyOptions.options().returnNew(true), HrLeaveRequest.class);
        if (won == null) throw HrException.conflict("NOT_PENDING", "This request has already been decided or withdrawn.");
        Update u = approve ? new Update().inc("pendingHalves", -r.getHalves()).inc("usedHalves", r.getHalves())
                : new Update().inc("pendingHalves", -r.getHalves()).inc("availableHalves", r.getHalves());
        mongo.updateFirst(Query.query(Criteria.where("_id").is(balanceId(r))), u, HrLeaveBalance.class);
        return view(c, won, e);
    }

    /** The person withdraws a pending request, or cancels approved leave that hasn't started; HR can cancel any that hasn't ended. */
    public Map<String, Object> cancel(HrContext.Ctx c, String id) {
        HrLeaveRequest r = req(c, id);
        HrEmployee e = employee(c, r.getEmployeeId());
        boolean mine = e.getId().equals(c.employeeId());
        if (!mine && !c.admin()) throw HrException.notFound("leave request");
        String today = LocalDate.now().toString();
        if ("APPROVED".equals(r.getStatus()) && (mine ? r.getFromDate().compareTo(today) <= 0 : r.getToDate().compareTo(today) < 0))
            throw HrException.conflict("ALREADY_STARTED", mine ? "This leave has already started. Ask HR to change it." : "This leave has already ended.");
        String was = r.getStatus();
        if (!"PENDING".equals(was) && !"APPROVED".equals(was)) throw HrException.conflict("NOT_CANCELLABLE", "This request can no longer be cancelled.");
        HrLeaveRequest won = mongo.findAndModify(Query.query(org(c.org()).and("_id").is(id).and("status").is(was)),
                new Update().set("status", "CANCELLED").set("decidedBy", c.email()), FindAndModifyOptions.options().returnNew(true), HrLeaveRequest.class);
        if (won == null) throw HrException.conflict("NOT_CANCELLABLE", "This request can no longer be cancelled.");
        Update u = "PENDING".equals(was) ? new Update().inc("pendingHalves", -r.getHalves()).inc("availableHalves", r.getHalves())
                : new Update().inc("usedHalves", -r.getHalves()).inc("availableHalves", r.getHalves());
        mongo.updateFirst(Query.query(Criteria.where("_id").is(balanceId(r))), u, HrLeaveBalance.class);
        return view(c, won, e);
    }
}
