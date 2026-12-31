package com.prowosma.backend.hr.payroll;

import com.prowosma.backend.accounting.model.AccInvoice;
import com.prowosma.backend.accounting.model.AccNote;
import com.prowosma.backend.accounting.model.AccReceipt;
import com.prowosma.backend.approvals.ApprovalCase;
import com.prowosma.backend.approvals.ApprovalHandler;
import com.prowosma.backend.approvals.ApprovalHub;
import com.prowosma.backend.hr.app.HrContext;
import com.prowosma.backend.hr.core.HrException;
import com.prowosma.backend.hr.model.HrEmployee;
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
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/**
 * PAY-009: commission from sales that were actually collected. A plan says which sales count and how they are rated; sales credits say who earned an issued invoice and in what share;
 * a statement freezes the receipts and credit notes of one period, is worked out by a payroll administrator, approved by the person's manager through the approval hub (never the person
 * or the preparer), and only then creates exactly one commission one-off. Reversing an approved statement needs a second payroll administrator. No tax is worked out here.
 */
@Service
public class HrCommission implements ApprovalHandler {
    private final MongoTemplate mongo;
    private final HrPayroll pay;
    private final ApprovalHub hub;

    public HrCommission(MongoTemplate mongo, @Lazy HrPayroll pay, @Lazy ApprovalHub hub) { this.mongo = mongo; this.pay = pay; this.hub = hub; }

    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    @Override public String module() { return "COMMISSION"; }

    private static int scale(String cur) { try { return Currency.getInstance(cur).getDefaultFractionDigits(); } catch (RuntimeException e) { return 2; } }
    private static BigDecimal round(BigDecimal v, String cur) { return v.setScale(Math.max(0, scale(cur)), RoundingMode.HALF_UP); }
    private static BigDecimal dec(Object o, String what, boolean allowZero) {
        try { BigDecimal v = new BigDecimal(String.valueOf(o).trim()); if (v.signum() < 0 || (!allowZero && v.signum() == 0)) throw new NumberFormatException(); return v.stripTrailingZeros().scale() < 0 ? v.setScale(0) : v.stripTrailingZeros(); }
        catch (RuntimeException e) { throw HrException.invalid("INVALID_NUMBER", what + " must be a number" + (allowZero ? ", zero or more." : " above zero.")); }
    }
    private static String clean(Object o) { return o == null ? null : String.valueOf(o).trim().isEmpty() ? null : String.valueOf(o).trim(); }
    private static List<String> list(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> l) for (Object x : l) { String t = clean(x); if (t != null && !out.contains(t)) out.add(t); }
        return out;
    }

    // ───────────────────────── plans ─────────────────────────
    private Map<String, Object> planView(PayCommissionPlan p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId()); m.put("name", p.getName()); m.put("designationIds", p.getDesignationIds()); m.put("departmentIds", p.getDepartmentIds()); m.put("productTags", p.getProductTags());
        m.put("tierMode", p.getTierMode()); List<Map<String, Object>> t = new ArrayList<>();
        for (PayCommissionPlan.Tier x : p.getTiers()) t.add(Map.of("from", x.getFrom().toPlainString(), "ratePercent", x.getRatePercent().toPlainString()));
        m.put("tiers", t); m.put("threshold", p.getThreshold().toPlainString()); m.put("target", p.getTarget() == null ? null : p.getTarget().toPlainString());
        m.put("acceleratorPercent", p.getAcceleratorPercent() == null ? null : p.getAcceleratorPercent().toPlainString()); m.put("payoutPeriod", p.getPayoutPeriod());
        m.put("taxable", p.getTaxable()); m.put("effectiveFrom", p.getEffectiveFrom()); m.put("effectiveTo", p.getEffectiveTo()); m.put("active", p.isActive());
        m.put("used", mongo.exists(Query.query(org(p.getOrganizationId()).and("planId").is(p.getId())), PayCommissionStatement.class));
        return m;
    }

    public List<Map<String, Object>> plans(HrContext.Ctx c) {
        pay.requireAdminAccess(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayCommissionPlan p : mongo.find(Query.query(org(c.org())).with(Sort.by("name")), PayCommissionPlan.class)) out.add(planView(p));
        return out;
    }

    public Map<String, Object> savePlan(HrContext.Ctx c, String id, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        PayCommissionPlan p;
        if (id == null) { p = new PayCommissionPlan(); p.setId(UUID.randomUUID().toString()); p.setOrganizationId(c.org()); p.setCreatedBy(c.email()); p.setCreatedAt(Instant.now()); }
        else {
            p = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayCommissionPlan.class);
            if (p == null) throw HrException.notFound("commission plan");
            boolean used = mongo.exists(Query.query(org(c.org()).and("planId").is(id)), PayCommissionStatement.class);
            for (String k : b.keySet()) if (used && !Set.of("active", "effectiveTo", "name").contains(k)) throw HrException.conflict("PLAN_IN_USE", "A statement already uses this plan, so its rates and scope can't change. Close it with an end month and add a new plan.");
        }
        if (id == null || b.containsKey("name")) { String n = clean(b.get("name")); if (n == null || n.length() > 80) throw HrException.invalid("INVALID_NAME", "Enter a name of at most 80 characters."); p.setName(n); }
        if (id == null || b.containsKey("designationIds")) p.setDesignationIds(list(b.get("designationIds")));
        if (id == null || b.containsKey("departmentIds")) p.setDepartmentIds(list(b.get("departmentIds")));
        if (id == null || b.containsKey("productTags")) p.setProductTags(list(b.get("productTags")));
        if (id == null || b.containsKey("tierMode")) { String m = b.get("tierMode") == null ? "MARGINAL" : String.valueOf(b.get("tierMode")); if (!m.equals("MARGINAL") && !m.equals("WHOLE")) throw HrException.invalid("INVALID_TIER_MODE", "The tier mode is MARGINAL or WHOLE."); p.setTierMode(m); }
        if (id == null || b.containsKey("tiers")) {
            List<PayCommissionPlan.Tier> tiers = new ArrayList<>();
            if (b.get("tiers") instanceof List<?> l) for (Object o : l) {
                if (!(o instanceof Map<?, ?> m)) throw HrException.invalid("INVALID_TIERS", "Each tier needs a start and a rate.");
                PayCommissionPlan.Tier t = new PayCommissionPlan.Tier(); t.setFrom(dec(m.get("from"), "A tier start", true)); t.setRatePercent(dec(m.get("ratePercent"), "A tier rate", true));
                if (t.getRatePercent().compareTo(HUNDRED) > 0 || t.getRatePercent().scale() > 4) throw HrException.invalid("INVALID_RATE", "A rate is at most 100%, with at most 4 decimals.");
                tiers.add(t);
            }
            if (tiers.isEmpty() || tiers.size() > 10) throw HrException.invalid("INVALID_TIERS", "A plan needs 1 to 10 tiers.");
            if (tiers.get(0).getFrom().signum() != 0) throw HrException.invalid("INVALID_TIERS", "The first tier starts at 0.");
            for (int i = 1; i < tiers.size(); i++) if (tiers.get(i).getFrom().compareTo(tiers.get(i - 1).getFrom()) <= 0) throw HrException.invalid("INVALID_TIERS", "Tier starts must go up.");
            p.setTiers(tiers);
        }
        if (id == null || b.containsKey("threshold")) p.setThreshold(b.get("threshold") == null || clean(b.get("threshold")) == null ? BigDecimal.ZERO : dec(b.get("threshold"), "The threshold", true));
        if (id == null || b.containsKey("target")) p.setTarget(clean(b.get("target")) == null ? null : dec(b.get("target"), "The target", false));
        if (id == null || b.containsKey("acceleratorPercent")) {
            BigDecimal a = clean(b.get("acceleratorPercent")) == null ? null : dec(b.get("acceleratorPercent"), "The accelerator", true);
            if (a != null && (a.compareTo(HUNDRED) > 0 || p.getTarget() == null)) throw HrException.invalid("INVALID_ACCELERATOR", "An accelerator needs a target and is at most 100%.");
            p.setAcceleratorPercent(a);
        }
        if (id == null || b.containsKey("payoutPeriod")) { String m = b.get("payoutPeriod") == null ? "MONTHLY" : String.valueOf(b.get("payoutPeriod")); if (!m.equals("MONTHLY") && !m.equals("QUARTERLY")) throw HrException.invalid("INVALID_PERIOD", "The payout period is MONTHLY or QUARTERLY."); p.setPayoutPeriod(m); }
        if (id == null || b.containsKey("taxable")) {
            String t = clean(b.get("taxable"));
            if (t == null || !(t.equalsIgnoreCase("true") || t.equalsIgnoreCase("false"))) throw HrException.invalid("TAXABLE_REQUIRED", "Say whether this commission is taxable. It is a company decision and nothing is assumed.");
            p.setTaxable(Boolean.parseBoolean(t));
        }
        if (id == null || b.containsKey("effectiveFrom")) {
            try { YearMonth.parse(String.valueOf(b.get("effectiveFrom"))); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", "Give the first month as yyyy-mm."); }
            p.setEffectiveFrom(String.valueOf(b.get("effectiveFrom")));
        }
        if (b.containsKey("effectiveTo")) {
            String t = clean(b.get("effectiveTo"));
            if (t != null) { try { if (YearMonth.parse(t).isBefore(YearMonth.parse(p.getEffectiveFrom()))) throw new RuntimeException(); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", "The last month is yyyy-mm and not before the first."); } }
            p.setEffectiveTo(t);
        }
        if (b.containsKey("active")) p.setActive(Boolean.parseBoolean(String.valueOf(b.get("active"))));
        mongo.save(p);
        return planView(p);
    }

    // ───────────────────────── sales credits ─────────────────────────
    private Map<String, Object> creditView(PaySalesCredit x) {
        Map<String, Object> m = new LinkedHashMap<>();
        HrEmployee e = mongo.findOne(Query.query(org(x.getOrganizationId()).and("_id").is(x.getEmployeeId())), HrEmployee.class);
        m.put("id", x.getId()); m.put("invoiceId", x.getInvoiceId()); m.put("invoiceLabel", x.getInvoiceLabel()); m.put("lineIndex", x.getLineIndex()); m.put("employeeId", x.getEmployeeId());
        m.put("employeeName", e == null ? null : (e.getFirstName() + " " + e.getLastName()).trim()); m.put("splitPercent", x.getSplitPercent().toPlainString()); m.put("productTag", x.getProductTag()); m.put("note", x.getNote()); m.put("voided", x.isVoided());
        return m;
    }

    public List<Map<String, Object>> credits(HrContext.Ctx c, String invoiceId, String employeeId) {
        pay.requireAdminAccess(c);
        Query q = Query.query(org(c.org()).and("voided").is(false));
        if (clean(invoiceId) != null) q.addCriteria(Criteria.where("invoiceId").is(invoiceId));
        if (clean(employeeId) != null) q.addCriteria(Criteria.where("employeeId").is(employeeId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (PaySalesCredit x : mongo.find(q.with(Sort.by("createdAt")).limit(500), PaySalesCredit.class)) out.add(creditView(x));
        return out;
    }

    /** Issued invoices to pick from when giving credit. */
    public List<Map<String, Object>> invoices(HrContext.Ctx c, String text) {
        pay.requireAdminAccess(c);
        Query q = Query.query(org(c.org()).and("status").is("ISSUED")).with(Sort.by(Sort.Direction.DESC, "issueDate")).limit(50);
        String t = clean(text);
        if (t != null) q.addCriteria(new Criteria().orOperator(Criteria.where("label").regex(java.util.regex.Pattern.quote(t), "i"), Criteria.where("partyName").regex(java.util.regex.Pattern.quote(t), "i")));
        List<Map<String, Object>> out = new ArrayList<>();
        for (AccInvoice i : mongo.find(q, AccInvoice.class)) {
            Map<String, Object> m = new LinkedHashMap<>(); m.put("id", i.getId()); m.put("label", i.getLabel()); m.put("party", i.getPartyName()); m.put("issueDate", i.getIssueDate()); m.put("currency", i.getCurrency());
            m.put("subtotal", i.getSubtotal() == null ? null : i.getSubtotal().toPlainString()); m.put("lines", i.getLines().size());
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> addCredit(HrContext.Ctx c, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        String invId = clean(b.get("invoiceId"));
        AccInvoice inv = invId == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(invId)), AccInvoice.class);
        if (inv == null) throw HrException.invalid("INVOICE_NOT_FOUND", "That invoice doesn't exist.");
        if (!"ISSUED".equals(inv.getStatus())) throw HrException.conflict("INVOICE_NOT_ISSUED", "Only an issued invoice can carry sales credit.");
        String empId = clean(b.get("employeeId"));
        if (empId == null || !mongo.exists(Query.query(org(c.org()).and("_id").is(empId)), HrEmployee.class)) throw HrException.invalid("EMPLOYEE_NOT_FOUND", "Choose the person who earned the sale.");
        BigDecimal split = dec(b.get("splitPercent"), "The share", false);
        if (split.compareTo(HUNDRED) > 0 || split.scale() > 2) throw HrException.invalid("INVALID_SPLIT", "A share is above 0 and at most 100, with at most 2 decimals.");
        Integer line = null;
        if (clean(b.get("lineIndex")) != null) {
            try { line = Integer.parseInt(String.valueOf(b.get("lineIndex")).trim()); } catch (NumberFormatException e) { line = -1; }
            if (line < 0 || line >= inv.getLines().size()) throw HrException.invalid("INVALID_LINE", "That invoice has no such line.");
        }
        List<PaySalesCredit> existing = mongo.find(Query.query(org(c.org()).and("invoiceId").is(invId).and("voided").is(false)), PaySalesCredit.class);
        for (PaySalesCredit x : existing) if (x.getEmployeeId().equals(empId) && Objects.equals(x.getLineIndex(), line)) throw HrException.conflict("CREDIT_EXISTS", "This person already has credit for that part of the invoice. Void it and add it again to change the share.");
        // no line may be credited above 100% in total
        int n = Math.max(1, inv.getLines().size());
        for (int i = 0; i < n; i++) {
            BigDecimal sum = BigDecimal.ZERO;
            for (PaySalesCredit x : existing) if (x.getLineIndex() == null || x.getLineIndex() == i) sum = sum.add(x.getSplitPercent());
            if (line == null || line == i) sum = sum.add(split);
            if (sum.compareTo(HUNDRED) > 0) throw HrException.conflict("OVER_100", "Credit for " + (inv.getLines().size() > 1 ? "line " + (i + 1) + " of " : "") + "this invoice would be above 100% (" + sum.toPlainString() + "%).");
        }
        PaySalesCredit x = new PaySalesCredit(); x.setId(UUID.randomUUID().toString()); x.setOrganizationId(c.org()); x.setInvoiceId(invId); x.setInvoiceLabel(inv.getLabel()); x.setLineIndex(line); x.setEmployeeId(empId);
        x.setSplitPercent(split); x.setProductTag(clean(b.get("productTag"))); x.setNote(clean(b.get("note"))); x.setCreatedBy(c.email()); x.setCreatedAt(Instant.now());
        if (x.getProductTag() != null && x.getProductTag().length() > 60) throw HrException.invalid("INVALID_TAG", "A product tag is at most 60 characters.");
        mongo.insert(x);
        return creditView(x);
    }

    public Map<String, Object> voidCredit(HrContext.Ctx c, String id) {
        pay.requireAdminAccess(c);
        PaySalesCredit x = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PaySalesCredit.class);
        if (x == null) throw HrException.notFound("sales credit");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("voided", true).set("voidedBy", c.email()), PaySalesCredit.class);
        x.setVoided(true);   // an open statement that used it goes stale at approval, a paid one keeps its frozen lines
        return creditView(x);
    }

    // ───────────────────────── working a statement out ─────────────────────────
    private record Calc(List<PayCommissionStatement.Line> lines, BigDecimal net) {}

    private boolean inScope(PayCommissionPlan plan, HrEmployee e, PaySalesCredit credit) {
        if (!plan.getDesignationIds().isEmpty() && !plan.getDesignationIds().contains(e.getDesignationId())) return false;
        if (!plan.getDepartmentIds().isEmpty() && !plan.getDepartmentIds().contains(e.getDepartmentId())) return false;
        return plan.getProductTags().isEmpty() || (credit.getProductTag() != null && plan.getProductTags().contains(credit.getProductTag()));
    }

    /** Net-of-tax collections minus net-of-tax credit notes in the period, for the invoices this person has credit on, in payroll currency. */
    private Calc sources(String org, PayCommissionPlan plan, HrEmployee e, String start, String end, String cur) {
        List<PayCommissionStatement.Line> lines = new ArrayList<>(); BigDecimal net = BigDecimal.ZERO;
        List<PaySalesCredit> credits = mongo.find(Query.query(org(org).and("employeeId").is(e.getId()).and("voided").is(false)).with(Sort.by("createdAt")), PaySalesCredit.class);
        for (PaySalesCredit cr : credits) {
            if (!inScope(plan, e, cr)) continue;
            AccInvoice inv = mongo.findOne(Query.query(org(org).and("_id").is(cr.getInvoiceId())), AccInvoice.class);
            if (inv == null || !"ISSUED".equals(inv.getStatus())) continue;
            String base = inv.getBaseCurrency() != null ? inv.getBaseCurrency() : inv.getCurrency();
            if (base != null && !base.equals(cur)) throw HrException.conflict("CURRENCY_MISMATCH", "Invoice " + inv.getLabel() + " is kept in " + base + " but payroll is in " + cur + ". Commission isn't converted.");
            if (inv.getTotal() == null || inv.getTotal().signum() <= 0 || inv.getSubtotal() == null) continue;
            BigDecimal ratio = inv.getSubtotal().divide(inv.getTotal(), 12, RoundingMode.HALF_UP);
            BigDecimal lineShare = BigDecimal.ONE;
            if (cr.getLineIndex() != null) {
                if (inv.getSubtotal().signum() == 0 || cr.getLineIndex() >= inv.getLines().size()) continue;
                lineShare = inv.getLines().get(cr.getLineIndex()).getAmount().divide(inv.getSubtotal(), 12, RoundingMode.HALF_UP);
            }
            BigDecimal factor = ratio.multiply(lineShare).multiply(cr.getSplitPercent()).divide(HUNDRED, 12, RoundingMode.HALF_UP);
            for (AccReceipt r : mongo.find(Query.query(org(org).and("invoiceId").is(inv.getId()).and("date").gte(start).lte(end)).with(Sort.by("date")), AccReceipt.class)) {
                BigDecimal cash = r.getBaseAmount() != null ? r.getBaseAmount() : r.getAmount();
                BigDecimal amt = cash.multiply(factor).setScale(4, RoundingMode.HALF_UP);
                PayCommissionStatement.Line l = new PayCommissionStatement.Line(); l.setType("RECEIPT"); l.setDocumentId(r.getId()); l.setDocumentLabel(r.getReference()); l.setInvoiceId(inv.getId()); l.setInvoiceLabel(inv.getLabel()); l.setCreditId(cr.getId()); l.setDate(r.getDate()); l.setSplitPercent(cr.getSplitPercent()); l.setAmount(amt);
                lines.add(l); net = net.add(amt);
            }
            for (AccNote n : mongo.find(Query.query(org(org).and("side").is("SALES").and("documentId").is(inv.getId()).and("date").gte(start).lte(end)).with(Sort.by("date")), AccNote.class)) {
                BigDecimal gross = n.getAmount(), tax = n.getTaxAmount() == null ? BigDecimal.ZERO : n.getTaxAmount();
                BigDecimal netNote = gross.subtract(tax);
                if (n.getBaseCarried() != null && gross.signum() > 0 && n.getBaseCarried().compareTo(gross) != 0) netNote = netNote.multiply(n.getBaseCarried()).divide(gross, 12, RoundingMode.HALF_UP);
                BigDecimal amt = netNote.multiply(ratio.signum() == 0 ? BigDecimal.ZERO : lineShare).multiply(cr.getSplitPercent()).divide(HUNDRED, 4, RoundingMode.HALF_UP).negate();
                PayCommissionStatement.Line l = new PayCommissionStatement.Line(); l.setType("CREDIT_NOTE"); l.setDocumentId(n.getId()); l.setDocumentLabel(n.getLabel()); l.setInvoiceId(inv.getId()); l.setInvoiceLabel(inv.getLabel()); l.setCreditId(cr.getId()); l.setDate(n.getDate()); l.setSplitPercent(cr.getSplitPercent()); l.setAmount(amt);
                lines.add(l); net = net.add(amt);
            }
        }
        return new Calc(lines, net);
    }

    private static String hash(PayCommissionStatement s) {
        StringBuilder sb = new StringBuilder(s.getPlanId()).append('|').append(s.getEmployeeId()).append('|').append(s.getPeriod()).append('|').append(s.getCarryIn().toPlainString());
        for (PayCommissionStatement.Line l : s.getLines()) sb.append(';').append(l.getType()).append(',').append(l.getDocumentId()).append(',').append(l.getCreditId()).append(',').append(l.getAmount().toPlainString());
        sb.append('|').append(String.valueOf(s.getPlanSnapshot()));
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    private static String[] bounds(String period, String payout) {
        try {
            if ("QUARTERLY".equals(payout)) {
                if (!period.matches("\\d{4}-Q[1-4]")) throw new RuntimeException();
                int y = Integer.parseInt(period.substring(0, 4)), q = Integer.parseInt(period.substring(6));
                LocalDate a = LocalDate.of(y, (q - 1) * 3 + 1, 1);
                return new String[]{a.toString(), a.plusMonths(3).minusDays(1).toString()};
            }
            YearMonth ym = YearMonth.parse(period);
            return new String[]{ym.atDay(1).toString(), ym.atEndOfMonth().toString()};
        } catch (RuntimeException e) { throw HrException.invalid("INVALID_PERIOD", "Give the period as yyyy-mm for a monthly plan or yyyy-Qn for a quarterly one."); }
    }

    private static String previous(String period, String payout) {
        if ("QUARTERLY".equals(payout)) { int y = Integer.parseInt(period.substring(0, 4)), q = Integer.parseInt(period.substring(6)); return q == 1 ? (y - 1) + "-Q4" : y + "-Q" + (q - 1); }
        return YearMonth.parse(period).minusMonths(1).toString();
    }

    /** The commission for the eligible sales, step by step. */
    static BigDecimal rate(PayCommissionPlan plan, BigDecimal eligible, String cur, List<String> workings) {
        if (eligible.signum() <= 0 || eligible.compareTo(plan.getThreshold()) < 0) { workings.add(eligible.signum() <= 0 ? "No eligible net sales, so nothing is paid." : "Eligible net sales " + eligible.toPlainString() + " are below the threshold " + plan.getThreshold().toPlainString() + ", so nothing is paid."); return BigDecimal.ZERO; }
        BigDecimal total = BigDecimal.ZERO;
        List<PayCommissionPlan.Tier> t = plan.getTiers();
        if ("WHOLE".equals(plan.getTierMode())) {
            PayCommissionPlan.Tier hit = t.get(0); for (PayCommissionPlan.Tier x : t) if (x.getFrom().compareTo(eligible) <= 0) hit = x;
            total = eligible.multiply(hit.getRatePercent()).divide(HUNDRED, 12, RoundingMode.HALF_UP);
            workings.add("Whole amount " + eligible.toPlainString() + " at " + hit.getRatePercent().toPlainString() + "% (the band from " + hit.getFrom().toPlainString() + ") = " + round(total, cur).toPlainString());
        } else {
            for (int i = 0; i < t.size(); i++) {
                BigDecimal lo = t.get(i).getFrom(), hi = i + 1 < t.size() ? t.get(i + 1).getFrom() : null;
                BigDecimal inBand = (hi == null || eligible.compareTo(hi) < 0 ? eligible : hi).subtract(lo);
                if (inBand.signum() <= 0) continue;
                BigDecimal part = inBand.multiply(t.get(i).getRatePercent()).divide(HUNDRED, 12, RoundingMode.HALF_UP);
                total = total.add(part);
                workings.add(inBand.toPlainString() + " in the band from " + lo.toPlainString() + " at " + t.get(i).getRatePercent().toPlainString() + "% = " + round(part, cur).toPlainString());
            }
        }
        if (plan.getTarget() != null && plan.getAcceleratorPercent() != null && eligible.compareTo(plan.getTarget()) > 0) {
            BigDecimal extra = eligible.subtract(plan.getTarget()).multiply(plan.getAcceleratorPercent()).divide(HUNDRED, 12, RoundingMode.HALF_UP);
            total = total.add(extra);
            workings.add("Target " + plan.getTarget().toPlainString() + " reached: accelerator " + plan.getAcceleratorPercent().toPlainString() + "% on " + eligible.subtract(plan.getTarget()).toPlainString() + " = " + round(extra, cur).toPlainString());
        }
        return round(total, cur);
    }

    private Map<String, Object> snapshot(PayCommissionPlan p) { return planView(p); }

    /** Works out (or re-works out) a draft statement. A statement already awaiting approval or paid is never recalculated. */
    public Map<String, Object> calculate(HrContext.Ctx c, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        PayCommissionPlan plan = mongo.findOne(Query.query(org(c.org()).and("_id").is(String.valueOf(b.get("planId")))), PayCommissionPlan.class);
        if (plan == null) throw HrException.invalid("PLAN_NOT_FOUND", "Choose a commission plan.");
        if (!plan.isActive()) throw HrException.conflict("PLAN_OFF", "That plan is switched off.");
        String empId = clean(b.get("employeeId"));
        HrEmployee e = empId == null ? null : mongo.findOne(Query.query(org(c.org()).and("_id").is(empId)), HrEmployee.class);
        if (e == null) throw HrException.invalid("EMPLOYEE_NOT_FOUND", "Choose the person.");
        String period = clean(b.get("period"));
        String[] bd = bounds(period == null ? "" : period, plan.getPayoutPeriod());
        if (plan.getEffectiveFrom().compareTo(bd[0].substring(0, 7)) > 0 || (plan.getEffectiveTo() != null && plan.getEffectiveTo().compareTo(bd[0].substring(0, 7)) < 0)) throw HrException.conflict("PLAN_NOT_IN_FORCE", "That plan doesn't apply to that period.");
        if (!LocalDate.parse(bd[1]).isBefore(LocalDate.now())) throw HrException.conflict("PERIOD_NOT_OVER", "That period hasn't ended, so sales can still change.");
        if (!plan.getDesignationIds().isEmpty() && !plan.getDesignationIds().contains(e.getDesignationId()) || !plan.getDepartmentIds().isEmpty() && !plan.getDepartmentIds().contains(e.getDepartmentId())) throw HrException.conflict("NOT_IN_SCOPE", "This person isn't in the plan's role or team.");
        if (e.getId().equals(c.employeeId())) throw HrException.forbidden("You can't prepare your own commission. Ask another payroll administrator.");
        String id = c.org() + ":" + plan.getId() + ":" + e.getId() + ":" + period;
        PayCommissionStatement old = mongo.findOne(Query.query(Criteria.where("_id").is(id)), PayCommissionStatement.class);
        if (old != null && !Set.of("DRAFT", "STALE", "REJECTED", "CANCELLED").contains(old.getStatus())) throw HrException.conflict("STATEMENT_EXISTS", "This plan, person and period already has a statement (" + old.getStatus() + ").");
        String cur = pay.currencyFor(c.org());
        Calc calc = sources(c.org(), plan, e, bd[0], bd[1], cur);
        PayCommissionStatement s = new PayCommissionStatement();
        s.setId(id); s.setOrganizationId(c.org()); s.setPlanId(plan.getId()); s.setPlanName(plan.getName()); s.setEmployeeId(e.getId()); s.setPeriod(period); s.setPeriodStart(bd[0]); s.setPeriodEnd(bd[1]);
        s.setLines(calc.lines()); s.setNetSales(round(calc.net(), cur));
        PayCommissionStatement prev = mongo.findOne(Query.query(Criteria.where("_id").is(c.org() + ":" + plan.getId() + ":" + e.getId() + ":" + previous(period, plan.getPayoutPeriod())).and("status").in("APPROVED", "PENDING_APPROVAL", "REVERSAL_REQUESTED")), PayCommissionStatement.class);
        s.setCarryIn(prev == null || prev.getCarryOut() == null ? BigDecimal.ZERO : prev.getCarryOut());
        s.setEligible(s.getNetSales().add(s.getCarryIn()));
        if (s.getCarryIn().signum() < 0) s.getWorkings().add("Credit notes in earlier periods left " + s.getCarryIn().toPlainString() + " to make up first.");
        s.setCarryOut(s.getEligible().signum() < 0 ? s.getEligible() : BigDecimal.ZERO);
        s.setCommission(rate(plan, s.getEligible(), cur, s.getWorkings()));
        s.setPlanSnapshot(snapshot(plan)); s.setSourceHash(hash(s)); s.setPreparedBy(c.email()); s.setPreparedAt(Instant.now());
        mongo.save(s);
        return view(s);
    }

    private Map<String, Object> view(PayCommissionStatement s) {
        Map<String, Object> m = new LinkedHashMap<>();
        HrEmployee e = mongo.findOne(Query.query(org(s.getOrganizationId()).and("_id").is(s.getEmployeeId())), HrEmployee.class);
        m.put("id", s.getId()); m.put("planId", s.getPlanId()); m.put("planName", s.getPlanName()); m.put("employeeId", s.getEmployeeId()); m.put("employeeName", e == null ? null : (e.getFirstName() + " " + e.getLastName()).trim());
        m.put("period", s.getPeriod()); m.put("periodStart", s.getPeriodStart()); m.put("periodEnd", s.getPeriodEnd()); m.put("status", s.getStatus());
        m.put("netSales", s.getNetSales().toPlainString()); m.put("carryIn", s.getCarryIn().toPlainString()); m.put("eligible", s.getEligible().toPlainString()); m.put("commission", s.getCommission().toPlainString()); m.put("workings", s.getWorkings());
        List<Map<String, Object>> ls = new ArrayList<>();
        for (PayCommissionStatement.Line l : s.getLines()) { Map<String, Object> x = new LinkedHashMap<>(); x.put("type", l.getType()); x.put("document", l.getDocumentLabel()); x.put("invoice", l.getInvoiceLabel()); x.put("date", l.getDate()); x.put("splitPercent", l.getSplitPercent().toPlainString()); x.put("amount", l.getAmount().setScale(2, RoundingMode.HALF_UP).toPlainString()); ls.add(x); }
        m.put("lines", ls); m.put("preparedBy", s.getPreparedBy()); m.put("approvalId", s.getApprovalId()); m.put("payoutMonth", s.getPayoutMonth()); m.put("payoutError", s.getPayoutError());
        m.put("reversalRequestedBy", s.getReversalRequestedBy()); m.put("reversalReason", s.getReversalReason()); m.put("reversedBy", s.getReversedBy()); m.put("reversalMonth", s.getReversalMonth()); m.put("decidedNote", s.getDecidedNote());
        return m;
    }

    public List<Map<String, Object>> statements(HrContext.Ctx c, String status) {
        pay.requireAdminAccess(c);
        Query q = Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "preparedAt")).limit(300);
        if (clean(status) != null) q.addCriteria(Criteria.where("status").is(status));
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayCommissionStatement s : mongo.find(q, PayCommissionStatement.class)) out.add(view(s));
        return out;
    }

    private PayCommissionStatement load(HrContext.Ctx c, String id) {
        pay.requireAdminAccess(c);
        PayCommissionStatement s = mongo.findOne(Query.query(org(c.org()).and("_id").is(id)), PayCommissionStatement.class);
        if (s == null) throw HrException.notFound("commission statement");
        return s;
    }

    public Map<String, Object> statement(HrContext.Ctx c, String id) { return view(load(c, id)); }

    /** The sources as they are now, to see whether the frozen statement still matches. */
    private String liveHash(PayCommissionStatement s) {
        PayCommissionPlan plan = mongo.findOne(Query.query(org(s.getOrganizationId()).and("_id").is(s.getPlanId())), PayCommissionPlan.class);
        HrEmployee e = mongo.findOne(Query.query(org(s.getOrganizationId()).and("_id").is(s.getEmployeeId())), HrEmployee.class);
        if (plan == null || e == null) return "gone";
        PayCommissionStatement t = new PayCommissionStatement(); t.setPlanId(s.getPlanId()); t.setEmployeeId(s.getEmployeeId()); t.setPeriod(s.getPeriod()); t.setCarryIn(s.getCarryIn()); t.setPlanSnapshot(s.getPlanSnapshot());
        t.setLines(sources(s.getOrganizationId(), plan, e, s.getPeriodStart(), s.getPeriodEnd(), pay.currencyFor(s.getOrganizationId())).lines());
        return hash(t);
    }

    @Override public String currentVersion(ApprovalCase c) {
        PayCommissionStatement s = mongo.findOne(Query.query(Criteria.where("_id").is(c.getSourceId())), PayCommissionStatement.class);
        return s == null || !"PENDING_APPROVAL".equals(s.getStatus()) ? "closed" : liveHash(s);
    }

    /** Sends a drafted statement to the person's manager. The preparer and the person themselves can never decide it. */
    public Map<String, Object> submit(HrContext.Ctx c, String id) {
        PayCommissionStatement s = load(c, id);
        if (!"DRAFT".equals(s.getStatus())) throw HrException.conflict("WRONG_STATE", "Only a draft statement can be sent for approval (this one is " + s.getStatus() + ").");
        if (s.getCommission().signum() <= 0 && (s.getCarryOut() == null || s.getCarryOut().signum() >= 0)) throw HrException.conflict("NOTHING_TO_PAY", "This statement pays nothing and carries no shortfall forward, so there is nothing to approve. Nothing is created.");
        if (!liveHash(s).equals(s.getSourceHash())) { mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "STALE"), PayCommissionStatement.class); throw HrException.conflict("STALE", "Sales, credit or the plan changed since this was worked out. Work it out again."); }
        HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(s.getEmployeeId())), HrEmployee.class);
        String me = c.email().toLowerCase(Locale.ROOT), self = e.getWorkEmail() == null ? "" : e.getWorkEmail().toLowerCase(Locale.ROOT);
        List<String> approvers = new ArrayList<>();
        String manager = null;
        if (e.getManagerId() != null) { HrEmployee mg = mongo.findOne(Query.query(org(c.org()).and("_id").is(e.getManagerId())), HrEmployee.class); if (mg != null && mg.getWorkEmail() != null) manager = mg.getWorkEmail().toLowerCase(Locale.ROOT); }
        if (manager == null && !self.isEmpty()) manager = hub.managerOf(c.org(), self);
        String stageName = "Manager";
        if (manager != null && !manager.equals(me) && !manager.equals(self) && hub.isMember(c.org(), manager)) approvers.add(manager);
        else { stageName = "Workspace administrator (no manager can approve)"; for (String a : hub.admins(c.org())) if (!a.equals(me) && !a.equals(self)) approvers.add(a); }
        if (approvers.isEmpty()) throw HrException.conflict("NO_APPROVER", "Nobody other than you and the person can approve this. Set the person's manager or add another administrator.");
        ApprovalHub.Spec spec = new ApprovalHub.Spec();
        spec.org = c.org(); spec.module = "COMMISSION"; spec.type = "COMMISSION_STATEMENT"; spec.sourceId = s.getId(); spec.version = s.getSourceHash(); spec.requestedBy = c.email();
        spec.title = "Commission " + s.getPlanName() + " " + s.getPeriod() + " for " + (e.getFirstName() + " " + e.getLastName()).trim();
        spec.summary.add(Map.of("label", "Period", "value", s.getPeriodStart() + " to " + s.getPeriodEnd())); spec.summary.add(Map.of("label", "Eligible net sales", "value", s.getEligible().toPlainString()));
        spec.summary.add(Map.of("label", "Commission", "value", s.getCommission().toPlainString())); spec.summary.add(Map.of("label", "Prepared by", "value", s.getPreparedBy()));
        spec.stages.add(new ApprovalHub.StageSpec(stageName, "ANY", approvers));
        ApprovalCase made = hub.create(spec);
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is("DRAFT")), new Update().set("status", "PENDING_APPROVAL").set("approvalId", made.getId()), PayCommissionStatement.class);
        return view(load(c, id));
    }

    public Map<String, Object> cancel(HrContext.Ctx c, String id) {
        PayCommissionStatement s = load(c, id);
        if (!Set.of("DRAFT", "PENDING_APPROVAL", "STALE").contains(s.getStatus())) throw HrException.conflict("WRONG_STATE", "A statement that was approved can only be reversed.");
        if ("PENDING_APPROVAL".equals(s.getStatus()) && s.getApprovalId() != null) { try { hub.cancelBySystem(c.org(), s.getApprovalId(), "Statement cancelled by " + c.email()); } catch (RuntimeException ignored) { } }
        // conditional on the status just read: a manager approving at the same moment wins and nothing is cancelled
        if (mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is(s.getStatus())), new Update().set("status", "CANCELLED"), PayCommissionStatement.class).getModifiedCount() == 0)
            throw HrException.conflict("WRONG_STATE", "This statement changed while you were cancelling it (it may have just been approved). Reload.");
        return view(load(c, id));
    }

    // ───────────────────────── the hub's decision ─────────────────────────
    private HrContext.Ctx system(String org, String by) { return new HrContext.Ctx(org, by == null ? "system" : by, true, null, true); }

    private YearMonth payoutMonth(String org, String empId, String periodEnd) {
        YearMonth start = YearMonth.parse(periodEnd.substring(0, 7)); if (start.isBefore(YearMonth.now())) start = YearMonth.now();
        for (int i = 0; i < 4; i++) { YearMonth m = start.plusMonths(i); if (!m.isAfter(YearMonth.now()) && pay.inputMonthOpen(org, empId, m)) return m; }
        return null;
    }

    @Override public void onApproved(ApprovalCase c) {
        PayCommissionStatement s = mongo.findAndModify(Query.query(Criteria.where("_id").is(c.getSourceId()).and("status").is("PENDING_APPROVAL")), new Update().set("status", "APPROVED").set("decidedNote", "Approved"), FindAndModifyOptions.options().returnNew(true), PayCommissionStatement.class);
        if (s == null) return;                              // already handled: one statement creates one one-off
        pay(s, c.getOrganizationId());
    }

    private void pay(PayCommissionStatement s, String org) {
        if (s.getCommission().signum() <= 0) return;   // an approved shortfall month: it only carries the negative forward, nothing is paid
        YearMonth m = payoutMonth(org, s.getEmployeeId(), s.getPeriodEnd());
        if (m == null) { mongo.updateFirst(Query.query(Criteria.where("_id").is(s.getId())), new Update().set("payoutError", "No open pay month could take this commission. Retry once a month is open, or pay it through the final settlement."), PayCommissionStatement.class); return; }
        try {
            PayAdjustment a = pay.insertGenerated(system(org, s.getPreparedBy()), s.getEmployeeId(), m, "EARNING", "Commission " + s.getPlanName() + " " + s.getPeriod(), s.getCommission(), "commission:" + s.getId(), "COMMISSION",
                    Boolean.TRUE.equals(((Map<?, ?>) s.getPlanSnapshot()).get("taxable")), "approved commission statement " + s.getId(), null);
            mongo.updateFirst(Query.query(Criteria.where("_id").is(s.getId())), new Update().set("payoutMonth", a.getMonth()).set("payoutKey", "commission:" + s.getId()).unset("payoutError"), PayCommissionStatement.class);
        } catch (HrException ex) {
            String why = "AFTER_EXIT".equals(ex.getCode()) ? "This person has left, so the commission can't go on a normal payslip. Pay it through their final settlement." : ex.getMessage();
            mongo.updateFirst(Query.query(Criteria.where("_id").is(s.getId())), new Update().set("payoutError", why), PayCommissionStatement.class);
        }
    }

    /** Pays an approved statement whose payout failed (no open month at the time). */
    public Map<String, Object> retryPayout(HrContext.Ctx c, String id) {
        PayCommissionStatement s = load(c, id);
        if (!"APPROVED".equals(s.getStatus()) || s.getPayoutKey() != null) throw HrException.conflict("WRONG_STATE", "Nothing is waiting to be paid on that statement.");
        pay(s, c.org());
        return view(load(c, id));
    }

    @Override public void onRejected(ApprovalCase c) { mongo.updateFirst(Query.query(Criteria.where("_id").is(c.getSourceId()).and("status").is("PENDING_APPROVAL")), new Update().set("status", "REJECTED"), PayCommissionStatement.class); }

    @Override public void onClosedWithoutDecision(ApprovalCase c, String why) {
        mongo.updateFirst(Query.query(Criteria.where("_id").is(c.getSourceId()).and("status").is("PENDING_APPROVAL")), new Update().set("status", "STALE").set("decidedNote", why), PayCommissionStatement.class);
    }

    // ───────────────────────── reversal ─────────────────────────
    public Map<String, Object> requestReversal(HrContext.Ctx c, String id, String reason) {
        PayCommissionStatement s = load(c, id);
        if (!"APPROVED".equals(s.getStatus())) throw HrException.conflict("WRONG_STATE", "Only an approved statement can be reversed.");
        if (s.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't reverse commission on your own pay.");
        String r = clean(reason);
        if (r == null || r.length() < 3 || r.length() > 300) throw HrException.invalid("REASON_REQUIRED", "Give the reason, 3 to 300 characters.");
        PayCommissionStatement done = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("APPROVED")), new Update().set("status", "REVERSAL_REQUESTED").set("reversalRequestedBy", c.email()).set("reversalReason", r), FindAndModifyOptions.options().returnNew(true), PayCommissionStatement.class);
        if (done == null) throw HrException.conflict("WRONG_STATE", "That statement changed. Reload it.");
        return view(done);
    }

    public Map<String, Object> declineReversal(HrContext.Ctx c, String id) {
        PayCommissionStatement s = load(c, id);
        if (!"REVERSAL_REQUESTED".equals(s.getStatus())) throw HrException.conflict("WRONG_STATE", "Nobody has asked to reverse that statement.");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is("REVERSAL_REQUESTED")), new Update().set("status", "APPROVED").unset("reversalRequestedBy").unset("reversalReason"), PayCommissionStatement.class);
        return view(load(c, id));
    }

    /** A second payroll administrator (never the one who asked, never the person) confirms. The one-off is voided when its month is still open; otherwise a recovery deduction is added in the next open month. */
    public Map<String, Object> confirmReversal(HrContext.Ctx c, String id) {
        PayCommissionStatement s = load(c, id);
        if (!"REVERSAL_REQUESTED".equals(s.getStatus())) throw HrException.conflict("WRONG_STATE", "Nobody has asked to reverse that statement.");
        if (c.email().equalsIgnoreCase(s.getReversalRequestedBy())) throw HrException.conflict("SAME_APPROVER", "You asked for this reversal, so another payroll administrator has to confirm it.");
        if (s.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't reverse commission on your own pay.");
        PayCommissionStatement claimed = mongo.findAndModify(Query.query(Criteria.where("_id").is(id).and("status").is("REVERSAL_REQUESTED")), new Update().set("status", "REVERSING").set("reversedBy", c.email()), FindAndModifyOptions.options().returnNew(true), PayCommissionStatement.class);
        if (claimed == null) throw HrException.conflict("WRONG_STATE", "That statement changed. Reload it.");
        try {
            String month = null;
            PayAdjustment orig = claimed.getPayoutKey() == null ? null : mongo.findOne(Query.query(org(c.org()).and("arrearsKey").is(claimed.getPayoutKey()).and("voided").is(false)), PayAdjustment.class);
            if (orig != null) {
                if (pay.inputMonthOpen(c.org(), claimed.getEmployeeId(), YearMonth.parse(orig.getMonth()))) { pay.voidGenerated(c, claimed.getPayoutKey()); month = orig.getMonth(); }
                else {
                    YearMonth m = payoutMonth(c.org(), claimed.getEmployeeId(), YearMonth.now().toString() + "-01");
                    if (m == null) throw HrException.conflict("NO_OPEN_MONTH", "The commission was already paid in an approved month and no open month can take the recovery yet. Try again when one is open.");
                    pay.insertGenerated(c, claimed.getEmployeeId(), m, "DEDUCTION", "Commission reversal " + claimed.getPlanName() + " " + claimed.getPeriod(), orig.getAmount(), "commissionrev:" + claimed.getId(), "OTHER", false, "reversal confirmed by " + c.email() + ": " + claimed.getReversalReason(), null);
                    month = m.toString();
                }
            }
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), new Update().set("status", "REVERSED").set("reversedAt", Instant.now()).set("reversalMonth", month), PayCommissionStatement.class);
        } catch (RuntimeException ex) {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is("REVERSING")), new Update().set("status", "REVERSAL_REQUESTED").unset("reversedBy"), PayCommissionStatement.class);
            throw ex;
        }
        return view(load(c, id));
    }
}
