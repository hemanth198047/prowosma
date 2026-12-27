package com.prowosma.backend.hr.payroll;

import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Pay calendars: which people are paid on which cycle, and the pay periods of each cycle. See DECISIONS, section 2026-12-27 pay calendars.
 * The workspace default calendar (calendar null) is the monthly one in PaySettings; its runs, ids and payslips are unchanged.
 * A person moves between calendars only on a day that ends a period of the old calendar and starts a period of the new one, so no day is paid twice or missed.
 */
@Component
public class PayCalendars {
    private final MongoTemplate mongo;
    public PayCalendars(MongoTemplate mongo) { this.mongo = mongo; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }

    /** One pay period. cal is null for the default calendar. month is the month the period ends in. closing: the last period ending in that month, which is where the month's one-offs, loan instalments, benefits and attendance days are taken. */
    public record Period(PayCalendar cal, LocalDate start, LocalDate end, YearMonth month, boolean closing) {
        public int days() { return (int) ChronoUnit.DAYS.between(start, end) + 1; }
        public boolean monthly() { return cal == null || "MONTHLY".equals(cal.getFrequency()); }
        public String calendarId() { return cal == null ? null : cal.getId(); }
        /** What the run endpoints carry: 2027-04 for the default calendar, code~2027-04-06 otherwise. */
        public String key() { return cal == null ? month.toString() : cal.getCode() + "~" + start; }
        public String label() { return cal == null ? month.toString() : (monthly() ? month.toString() : start + " to " + end) + " (" + cal.getName() + ")"; }
    }

    static int length(PayCalendar cal) { return "WEEKLY".equals(cal.getFrequency()) ? 7 : 14; }

    public Period periodContaining(PayCalendar cal, LocalDate d) {
        if (cal == null || "MONTHLY".equals(cal.getFrequency())) {
            YearMonth ym = YearMonth.from(d);
            return new Period(cal, ym.atDay(1), ym.atEndOfMonth(), ym, true);
        }
        int len = length(cal);
        long k = Math.floorDiv(ChronoUnit.DAYS.between(LocalDate.parse(cal.getAnchorDate()), d), len);
        LocalDate start = LocalDate.parse(cal.getAnchorDate()).plusDays(k * len), end = start.plusDays(len - 1);
        return new Period(cal, start, end, YearMonth.from(end), !YearMonth.from(end.plusDays(len)).equals(YearMonth.from(end)));
    }

    /** The period a run key names. Refuses a key that isn't the start of a period of that calendar. */
    public Period periodFor(String org, String key) {
        String k = key == null ? "" : key.trim();
        int t = k.indexOf('~');
        try {
            if (t < 0) { YearMonth ym = YearMonth.parse(k); return periodContaining(null, ym.atDay(1)); }
            PayCalendar cal = byCode(org, k.substring(0, t));
            LocalDate start = LocalDate.parse(k.substring(t + 1));
            Period p = periodContaining(cal, start);
            if (!p.start().equals(start)) throw HrException.invalid("INVALID_PERIOD", start + " is not the first day of a pay period of " + cal.getName() + ". The period containing it starts " + p.start() + ".");
            return p;
        } catch (DateTimeParseException ex) { throw HrException.invalid("INVALID_MONTH", "month must be a month like 2027-04, or a calendar period like abc12345~2027-04-06."); }
    }

    public PayCalendar byCode(String org, String code) {
        PayCalendar c = mongo.findOne(Query.query(Criteria.where("_id").is(org + ":cal:" + code)), PayCalendar.class);
        if (c == null) throw HrException.notFound("pay calendar");
        return c;
    }

    public PayCalendar byId(String org, String id) {
        if (id == null) return null;
        PayCalendar c = mongo.findOne(Query.query(org(org).and("_id").is(id)), PayCalendar.class);
        if (c == null) throw HrException.notFound("pay calendar");
        return c;
    }

    // ───────────── membership ─────────────
    /** Every membership row of the workspace, oldest first per person, for a calculation that asks many times. */
    public Map<String, List<PayCalendarMember>> memberships(String org) {
        Map<String, List<PayCalendarMember>> m = new HashMap<>();
        for (PayCalendarMember x : mongo.find(Query.query(org(org)).with(Sort.by("effectiveFrom")), PayCalendarMember.class)) m.computeIfAbsent(x.getEmployeeId(), k -> new ArrayList<>()).add(x);
        return m;
    }

    /** The calendar id a person is paid on at a date (null = default), from loaded memberships. */
    public static String calendarIdOn(Map<String, List<PayCalendarMember>> ms, String employeeId, LocalDate on) {
        String found = null;
        for (PayCalendarMember x : ms.getOrDefault(employeeId, List.of())) { if (x.getEffectiveFrom().compareTo(on.toString()) <= 0) found = x.getCalendarId(); else break; }
        return found;
    }

    public PayCalendar calendarOf(String org, String employeeId, LocalDate on) {
        PayCalendarMember m = mongo.findOne(Query.query(org(org).and("employeeId").is(employeeId).and("effectiveFrom").lte(on.toString())).with(Sort.by(Sort.Direction.DESC, "effectiveFrom")).limit(1), PayCalendarMember.class);
        return m == null || m.getCalendarId() == null ? null : byId(org, m.getCalendarId());
    }

    /** A stretch of days a person is paid on one calendar (null = default). The last window is open-ended. */
    public record Win(String calendarId, LocalDate from, LocalDate to) {
        boolean covers(LocalDate d) { return !d.isBefore(from) && !d.isAfter(to); }
    }
    static final LocalDate BEGIN = LocalDate.of(1900, 1, 1), FOREVER = LocalDate.of(9999, 12, 31);

    /** Everything a person's calendar history says, as consecutive windows covering all time. */
    public static List<Win> windows(Map<String, List<PayCalendarMember>> ms, String employeeId) {
        List<PayCalendarMember> rows = ms.getOrDefault(employeeId, List.of());
        List<Win> out = new ArrayList<>();
        if (rows.isEmpty()) { out.add(new Win(null, BEGIN, FOREVER)); return out; }
        out.add(new Win(null, BEGIN, LocalDate.parse(rows.get(0).getEffectiveFrom()).minusDays(1)));
        for (int i = 0; i < rows.size(); i++) out.add(new Win(rows.get(i).getCalendarId(), LocalDate.parse(rows.get(i).getEffectiveFrom()), i + 1 < rows.size() ? LocalDate.parse(rows.get(i + 1).getEffectiveFrom()).minusDays(1) : FOREVER));
        return out;
    }

    /** The same windows from the day the person joined: nothing is paid, and no input is taken, before it. Exit is not clipped, because settlement items are paid after it. */
    public static List<Win> windows(Map<String, List<PayCalendarMember>> ms, String employeeId, LocalDate join) {
        List<Win> out = new ArrayList<>();
        for (Win w : windows(ms, employeeId)) {
            if (join != null && w.to().isBefore(join)) continue;
            out.add(join != null && w.from().isBefore(join) ? new Win(w.calendarId(), join, w.to()) : w);
        }
        return out;
    }

    /** Whether any window that touches from..to is on a weekly or fortnightly calendar. */
    public static boolean touchesNonMonthly(List<Win> ws, Map<String, PayCalendar> byId, LocalDate from, LocalDate to) {
        for (Win w : ws) { PayCalendar c = w.calendarId() == null ? null : byId.get(w.calendarId()); if (c != null && !"MONTHLY".equals(c.getFrequency()) && !w.from().isAfter(to) && !w.to().isBefore(from)) return true; }
        return false;
    }

    /** Whether the person is paid on this calendar (null = default) on that day. */
    public static boolean onCalendar(List<Win> ws, String calendarId, LocalDate d) {
        for (Win w : ws) if (w.covers(d) && Objects.equals(w.calendarId(), calendarId)) return true;
        return false;
    }

    /** True when the person is paid on this calendar on any day of the period. */
    public static boolean overlaps(List<Win> ws, String calendarId, Period p) {
        for (Win w : ws) if (Objects.equals(w.calendarId(), calendarId) && !w.from().isAfter(p.end()) && !w.to().isBefore(p.start())) return true;
        return false;
    }

    /**
     * The one period that takes this person's month-based inputs (one-offs, overtime, loan instalments, claims, benefits) for a month: of the periods that end in the month and overlap a stretch they are paid
     * on a calendar, the one that ends last. Null when no period ends in the month inside such a stretch (for example someone who joins a weekly calendar in the last days of it).
     */
    public Period inputPeriod(List<Win> ws, Map<String, PayCalendar> byId, YearMonth ym) {
        Period best = null;
        LocalDate first = ym.atDay(1), last = ym.atEndOfMonth();
        for (Win w : ws) {
            if (w.from().isAfter(last) || w.to().isBefore(first)) continue;
            PayCalendar cal = w.calendarId() == null ? null : byId.get(w.calendarId());
            if (w.calendarId() != null && cal == null) continue;
            LocalDate hi = w.to().isBefore(last) ? w.to() : last, lo = w.from().isAfter(first) ? w.from() : first;
            Period p = periodContaining(cal, hi);
            if (!p.month().equals(ym)) p = periodContaining(cal, p.start().minusDays(1));
            if (p.month().equals(ym) && !p.end().isBefore(lo) && (best == null || p.end().isAfter(best.end()))) best = p;
        }
        return best;
    }

    public Map<String, PayCalendar> calendarsById(String org) {
        Map<String, PayCalendar> m = new HashMap<>();
        for (PayCalendar c : mongo.find(Query.query(org(org)), PayCalendar.class)) m.put(c.getId(), c);
        return m;
    }

    private List<Win> windowsOf(String org, String employeeId) {
        Map<String, List<PayCalendarMember>> ms = new HashMap<>();
        ms.put(employeeId, mongo.find(Query.query(org(org).and("employeeId").is(employeeId)).with(Sort.by("effectiveFrom")), PayCalendarMember.class));
        HrEmployee e = mongo.findOne(Query.query(Criteria.where("_id").is(employeeId).and("organizationId").is(org)), HrEmployee.class);
        return windows(ms, employeeId, e == null || e.getJoinDate() == null ? null : LocalDate.parse(e.getJoinDate()));
    }

    public Period inputPeriodOf(String org, String employeeId, YearMonth ym) { return inputPeriod(windowsOf(org, employeeId), calendarsById(org), ym); }

    /** True when the person is paid on a calendar other than the default on any day from..to. */
    public boolean onOtherCalendar(String org, String employeeId, LocalDate from, LocalDate to) {
        for (Win w : windowsOf(org, employeeId)) if (w.calendarId() != null && !w.from().isAfter(to) && !w.to().isBefore(from)) return true;
        return false;
    }

    /** True when the person is paid weekly or fortnightly on any day from..to. */
    public boolean onNonMonthlyCalendar(String org, String employeeId, LocalDate from, LocalDate to) {
        Map<String, PayCalendar> cals = calendarsById(org);
        for (Win w : windowsOf(org, employeeId)) if (w.calendarId() != null && !w.from().isAfter(to) && !w.to().isBefore(from) && cals.get(w.calendarId()) != null && !"MONTHLY".equals(cals.get(w.calendarId()).getFrequency())) return true;
        return false;
    }

    /** Whether a calendar (or the default) already holds an approved or posted run that ends on or after a day: a person's membership can't change under it. */
    private boolean finalRunFrom(String org, String calendarId, LocalDate from) {
        Criteria c = org(org).and("status").in("APPROVED", "POSTED").and("periodEnd").gte(from.toString());
        c = calendarId == null ? c.and("calendarId").is(null) : c.and("calendarId").is(calendarId);
        return mongo.exists(Query.query(c), PayrollRun.class) || (calendarId == null && mongo.exists(Query.query(org(org).and("status").in("APPROVED", "POSTED").and("periodEnd").is(null).and("month").gte(YearMonth.from(from).toString())), PayrollRun.class));
    }

    public Map<String, Object> assign(String org, String email, HrEmployee e, String calendarId, String effectiveFromText) {
        LocalDate from;
        try { from = LocalDate.parse(effectiveFromText == null ? "" : effectiveFromText.trim()); } catch (DateTimeParseException ex) { throw HrException.invalid("INVALID_DATE", "Give the first day on the new calendar as a date like 2027-04-01."); }
        PayCalendar to = calendarId == null || calendarId.isBlank() ? null : byId(org, calendarId.trim());
        if (to != null && !to.isActive()) throw HrException.conflict("CALENDAR_INACTIVE", "That calendar is switched off.");
        if (mongo.exists(Query.query(org(org).and("employeeId").is(e.getId()).and("effectiveFrom").gte(from.toString())), PayCalendarMember.class))
            throw HrException.conflict("LATER_ASSIGNMENT", "This person already has a calendar from that date or later. Calendar history is never edited: choose a later date.");
        PayCalendar old = calendarOf(org, e.getId(), from.minusDays(1));
        String oldId = old == null ? null : old.getId();
        if (Objects.equals(oldId, to == null ? null : to.getId())) throw HrException.conflict("NO_CHANGE", "This person is already paid on that calendar.");
        boolean oldMonthly = old == null || "MONTHLY".equals(old.getFrequency()), newMonthly = to == null || "MONTHLY".equals(to.getFrequency());
        if (oldMonthly && newMonthly && from.getDayOfMonth() != 1 && from.isAfter(LocalDate.parse(e.getJoinDate())))
            throw HrException.conflict("MONTHLY_MOVE_FIRST", "Between two monthly calendars a person moves on the 1st of a month: a month split between two monthly slips would charge provident fund, ESI, professional tax and income tax on each part.");
        // from this day the old calendar stops paying them and the new one starts: the days before are paid by the old calendar's runs (cut short on this day), the days from it by the new one's
        if (finalRunFrom(org, oldId, from) || finalRunFrom(org, to == null ? null : to.getId(), from))
            throw HrException.conflict("PAYROLL_LOCKED", "A payroll run that covers " + from + " or later is already approved on one of the two calendars. Choose a later date.");
        {   // the month's inputs must stay in a run that is still open: if the move changes which period takes them, neither the old nor the new one may be approved already
            Map<String, List<PayCalendarMember>> before = new HashMap<>(), after = new HashMap<>();
            List<PayCalendarMember> rows = mongo.find(Query.query(org(org).and("employeeId").is(e.getId())).with(Sort.by("effectiveFrom")), PayCalendarMember.class);
            before.put(e.getId(), rows);
            PayCalendarMember nm = new PayCalendarMember(); nm.setCalendarId(to == null ? null : to.getId()); nm.setEffectiveFrom(from.toString());
            List<PayCalendarMember> plus = new ArrayList<>(rows); plus.add(nm); after.put(e.getId(), plus);
            LocalDate join = LocalDate.parse(e.getJoinDate());
            List<Win> wb = windows(before, e.getId(), join), wa = windows(after, e.getId(), join);
            Map<String, PayCalendar> cals = calendarsById(org);
            for (YearMonth ym = YearMonth.from(from); !ym.isAfter(YearMonth.from(from).plusMonths(2)); ym = ym.plusMonths(1)) {
                Period ob = inputPeriod(wb, cals, ym), oa = inputPeriod(wa, cals, ym);
                boolean same = ob == null ? oa == null : oa != null && runIdOf(org, ob).equals(runIdOf(org, oa));
                if (same) continue;
                for (Period q : new Period[]{ob, oa}) if (q != null && mongo.exists(Query.query(org(org).and("_id").is(runIdOf(org, q)).and("status").in("APPROVED", "POSTED")), PayrollRun.class))
                    throw HrException.conflict("PAYROLL_LOCKED", "Moving this person on " + from + " would change which run pays their " + ym + " one-offs, loan instalments and benefits, and that run is already approved. Choose a later date.");
            }
        }
        PayCalendarMember m = new PayCalendarMember(); m.setId(org + ":" + e.getId() + ":" + from); m.setOrganizationId(org); m.setEmployeeId(e.getId()); m.setCalendarId(to == null ? null : to.getId()); m.setEffectiveFrom(from.toString()); m.setCreatedBy(email); m.setCreatedAt(Instant.now());
        try { mongo.insert(m); } catch (DuplicateKeyException dup) { throw HrException.conflict("LATER_ASSIGNMENT", "This person already has a calendar from that date."); }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("employeeId", e.getId()); out.put("calendarId", m.getCalendarId()); out.put("calendarName", to == null ? "Default (monthly)" : to.getName()); out.put("effectiveFrom", m.getEffectiveFrom());
        return out;
    }

    // ───────────── locks ─────────────
    /** True when the run that takes this person's month-based inputs for the month is approved or posted. */
    public boolean monthClosed(String org, String employeeId, YearMonth ym) {
        Period p = inputPeriodOf(org, employeeId, ym);
        return p != null && mongo.exists(Query.query(org(org).and("_id").is(runIdOf(org, p)).and("status").in("APPROVED", "POSTED")), PayrollRun.class);
    }

    /** The person is paid in that month, but no period ends in it inside the time they are on a calendar, so nothing would ever pay an input for it. */
    public boolean noInputPeriod(String org, String employeeId, YearMonth ym) {
        List<Win> ws = windowsOf(org, employeeId);
        boolean paidSomewhere = false;
        for (Win w : ws) if (!w.from().isAfter(ym.atEndOfMonth()) && !w.to().isBefore(ym.atDay(1))) paidSomewhere = true;
        return paidSomewhere && inputPeriod(ws, calendarsById(org), ym) == null;
    }

    public static String runIdOf(String org, Period p) { return p.cal() == null ? org + ":payroll:" + p.month() : org + ":payroll:" + p.cal().getCode() + ":" + p.start(); }

    /**
     * True when an approved or posted run exists that a change effective from the month would reach, on a calendar this person is paid on from the month on.
     * inputsOnly: only the month-closing runs count (for things taken once a month: unpaid days from attendance, loan instalments). Otherwise a run counts if it starts on or after the first of the month,
     * which is what a pay revision effective then would rewrite.
     */
    public boolean monthOrLaterClosed(String org, String employeeId, YearMonth ym, boolean inputsOnly) {
        Set<String> ids = new HashSet<>();
        for (Win w : windowsOf(org, employeeId)) if (!w.to().isBefore(ym.atDay(1))) ids.add(w.calendarId());
        for (String id : ids) {
            Criteria cr = org(org).and("status").in("APPROVED", "POSTED");
            if (inputsOnly) cr = cr.and("month").gte(ym.toString()).and("closing").ne(false);
            else cr = cr.orOperator(Criteria.where("periodStart").gte(ym.atDay(1).toString()), Criteria.where("periodStart").is(null).and("month").gte(ym.toString()));
            if (mongo.exists(Query.query(id == null ? cr.and("calendarId").is(null) : cr.and("calendarId").is(id)), PayrollRun.class)) return true;
        }
        return false;
    }

    // ───────────── pay dates and cut-off ─────────────
    public static String monthlyPayDate(int payDay, boolean nextMonth, YearMonth m) {
        YearMonth pm = nextMonth ? m.plusMonths(1) : m;
        int day = payDay == 0 ? pm.lengthOfMonth() : Math.min(payDay, pm.lengthOfMonth());
        return pm.atDay(day).toString();
    }

    public static String payDate(PaySettings s, Period p) {
        if (p.cal() == null) return monthlyPayDate(s.getPayDay(), s.isPaidInNextMonth(), p.month());
        if (p.monthly()) return monthlyPayDate(p.cal().getPayDay(), p.cal().isPaidInNextMonth(), p.month());
        return p.end().plusDays(p.cal().getPayDay()).toString();
    }

    /** The last day inputs for a month are open to ordinary payroll administrators on a calendar (null = default settings), or null when there is no cut-off. */
    public static LocalDate cutoff(PaySettings s, PayCalendar cal, YearMonth ym) {
        int day = cal == null ? s.getInputCutoffDay() : cal.getInputCutoffDay();
        boolean next = cal == null ? s.isPaidInNextMonth() : ("MONTHLY".equals(cal.getFrequency()) && cal.isPaidInNextMonth());
        if (day <= 0) return null;
        YearMonth base = next ? ym.plusMonths(1) : ym;
        return base.atDay(Math.min(day, base.lengthOfMonth()));
    }

    // ───────────── calendars ─────────────
    public List<Map<String, Object>> list(String org) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayCalendar c : mongo.find(Query.query(org(org)).with(Sort.by("name")), PayCalendar.class)) out.add(view(org, c));
        return out;
    }

    public Map<String, Object> view(String org, PayCalendar c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId()); m.put("code", c.getCode()); m.put("name", c.getName()); m.put("frequency", c.getFrequency()); m.put("anchorDate", c.getAnchorDate()); m.put("payDay", c.getPayDay());
        m.put("paidInNextMonth", c.isPaidInNextMonth()); m.put("inputCutoffDay", c.getInputCutoffDay()); m.put("active", c.isActive());
        m.put("hasRuns", hasRuns(org, c.getId()) || mongo.exists(Query.query(org(org).and("calendarId").is(c.getId())), PayCalendarMember.class));
        return m;
    }

    /** People who have not left whose calendar from the latest change is this one. */
    private long peopleOn(String org, String calendarId) {
        long n = 0;
        Map<String, List<PayCalendarMember>> ms = memberships(org);
        for (HrEmployee e : mongo.find(Query.query(org(org).and("status").ne("TERMINATED")).limit(20000), HrEmployee.class)) {
            List<PayCalendarMember> rows = ms.getOrDefault(e.getId(), List.of());
            if (!rows.isEmpty() && Objects.equals(rows.get(rows.size() - 1).getCalendarId(), calendarId)) n++;
        }
        return n;
    }

    private boolean hasRuns(String org, String id) { return mongo.exists(Query.query(org(org).and("calendarId").is(id)), PayrollRun.class); }

    private static int intIn(Map<String, Object> b, String key, int min, int max, int dflt, String code, String msg) {
        if (b.get(key) == null || String.valueOf(b.get(key)).isBlank()) return dflt;
        try { int v = Integer.parseInt(String.valueOf(b.get(key)).trim()); if (v < min || v > max) throw new NumberFormatException(); return v; } catch (NumberFormatException e) { throw HrException.invalid(code, msg); }
    }

    public Map<String, Object> create(String org, String email, Map<String, Object> b) {
        PayCalendar c = new PayCalendar(); c.setOrganizationId(org); c.setCreatedBy(email); c.setCreatedAt(Instant.now());
        c.setCode(UUID.randomUUID().toString().replace("-", "").substring(0, 8)); c.setId(org + ":cal:" + c.getCode());
        apply(org, c, b, true);
        mongo.insert(c);
        return view(org, c);
    }

    public Map<String, Object> save(String org, String id, Map<String, Object> b) {
        PayCalendar c = byId(org, id);
        boolean locked = hasRuns(org, c.getId()) || mongo.exists(Query.query(org(org).and("calendarId").is(c.getId())), PayCalendarMember.class);
        if (b.containsKey("active") && !Boolean.parseBoolean(String.valueOf(b.get("active"))) && c.isActive() && peopleOn(org, c.getId()) > 0)
            throw HrException.conflict("CALENDAR_HAS_PEOPLE", "People are still paid on this calendar and no run would pay them once it is switched off. Move them to another calendar first.");
        if (locked && (b.containsKey("frequency") && !Objects.equals(b.get("frequency"), c.getFrequency()) || b.containsKey("anchorDate") && !Objects.equals(b.get("anchorDate"), c.getAnchorDate())))
            throw HrException.conflict("CALENDAR_IN_USE", "Frequency and the first day can't change once anyone has been placed on this calendar or a payroll run exists on it.");
        apply(org, c, b, false);
        mongo.save(c);
        return view(org, c);
    }

    private void apply(String org, PayCalendar c, Map<String, Object> b, boolean isNew) {
        if (b.containsKey("name") || isNew) {
            String n = b.get("name") == null ? "" : String.valueOf(b.get("name")).trim();
            if (n.isEmpty() || n.length() > 60) throw HrException.invalid("INVALID_NAME", "Give the calendar a name of up to 60 characters.");
            for (PayCalendar o : mongo.find(Query.query(org(org)), PayCalendar.class)) if (!o.getId().equals(c.getId()) && o.getName().equalsIgnoreCase(n)) throw HrException.conflict("NAME_EXISTS", "A calendar called " + n + " already exists.");
            c.setName(n);
        }
        if (isNew || b.containsKey("frequency")) {
            String f = b.get("frequency") == null ? "" : String.valueOf(b.get("frequency")).trim().toUpperCase(Locale.ROOT);
            if (!List.of("MONTHLY", "WEEKLY", "FORTNIGHTLY").contains(f)) throw HrException.invalid("INVALID_FREQUENCY", "Frequency must be MONTHLY, WEEKLY or FORTNIGHTLY.");
            c.setFrequency(f);
        }
        boolean monthly = "MONTHLY".equals(c.getFrequency());
        if (monthly) c.setAnchorDate(null);
        else if (isNew || b.containsKey("anchorDate")) {
            try { c.setAnchorDate(LocalDate.parse(String.valueOf(b.get("anchorDate")).trim()).toString()); } catch (RuntimeException ex) { throw HrException.invalid("INVALID_ANCHOR", "Give the first day of any one pay period, like 2027-01-04 (a Monday for weeks starting Monday)."); }
        }
        if (isNew || b.containsKey("payDay")) c.setPayDay(monthly ? intIn(b, "payDay", 0, 28, 0, "INVALID_PAY_DAY", "The pay day must be 1 to 28, or 0 for the last day of the month.") : intIn(b, "payDay", 0, 14, 0, "INVALID_PAY_DAY", "Pay is paid 0 to 14 days after the period ends."));
        if (isNew || b.containsKey("paidInNextMonth")) c.setPaidInNextMonth(monthly && Boolean.parseBoolean(String.valueOf(b.getOrDefault("paidInNextMonth", false))));
        if (!monthly) c.setPaidInNextMonth(false);
        if (isNew || b.containsKey("inputCutoffDay")) c.setInputCutoffDay(intIn(b, "inputCutoffDay", 0, 28, 0, "INVALID_CUTOFF", "The cut-off day must be 1 to 28, or 0 for none."));
        if (b.containsKey("active")) c.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
    }

    /** Employees paid on the period's calendar (null = default) on any day of the period, among everyone who has joined by its end. */
    public List<HrEmployee> membersOf(String org, Period p, Map<String, List<PayCalendarMember>> ms) {
        List<HrEmployee> out = new ArrayList<>();
        for (HrEmployee e : mongo.find(Query.query(org(org).and("joinDate").lte(p.end().toString())).with(Sort.by("employeeNumber")).limit(20000), HrEmployee.class))
            if (overlaps(windows(ms, e.getId(), LocalDate.parse(e.getJoinDate())), p.calendarId(), p)) out.add(e);
        return out;
    }

    /** The people of a period whose month-based inputs this period takes. */
    public Set<String> inputMembersOf(String org, Period p, Map<String, List<PayCalendarMember>> ms) {
        Map<String, PayCalendar> byId = calendarsById(org);
        Set<String> out = new HashSet<>();
        for (HrEmployee e : membersOf(org, p, ms)) { Period ip = inputPeriod(windows(ms, e.getId(), LocalDate.parse(e.getJoinDate())), byId, p.month()); if (ip != null && Objects.equals(ip.calendarId(), p.calendarId()) && ip.start().equals(p.start())) out.add(e.getId()); }
        return out;
    }
}
