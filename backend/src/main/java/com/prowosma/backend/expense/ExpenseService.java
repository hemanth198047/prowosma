package com.prowosma.backend.expense;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import com.prowosma.backend.ops.OpsStore;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static com.prowosma.backend.ops.OpsStore.*;

/**
 * Expense claims, advances, travel requests and budgets, card statement lines.
 * Rules that matter: nobody approves their own claim, trip, or advance; claims at or above the second-level amount need two different approvers;
 * a claim is paid once (conditional status change); an advance is settled against a claim only up to what is still outstanding.
 * Rates (mileage, per diem) and limits are typed in by an admin under the policy; nothing is assumed. One currency per workspace, no conversion.
 * Nothing is posted to accounting or payroll here: an approved, unpaid claim list can be exported, and "paid" records the payment reference.
 */
@Service
public class ExpenseService {
    static final String POLICY = "exp_policy", CLAIMS = "exp_claims", ADVANCES = "exp_advances", TRIPS = "exp_trips", BUDGETS = "exp_budgets", CARDS = "exp_card_lines";
    private static final Set<String> KINDS = Set.of("EXPENSE", "MILEAGE", "PERDIEM");
    private final OpsStore store;
    @org.springframework.beans.factory.annotation.Autowired(required = false) private ExpenseReceipts receipts;

    private final com.prowosma.backend.accounting.app.AccContext accCtx;
    private final com.prowosma.backend.accounting.app.AccJournals journals;
    private final com.prowosma.backend.accounting.app.AccPeriods periods;

    public ExpenseService(OpsStore store, com.prowosma.backend.accounting.app.AccContext accCtx, com.prowosma.backend.accounting.app.AccJournals journals, com.prowosma.backend.accounting.app.AccPeriods periods) {
        this.store = store; this.accCtx = accCtx; this.journals = journals; this.periods = periods;
    }

    // ───────────── policy ─────────────
    public Map<String, Object> policy(OpsContext.Ctx c) {
        Document p = store.mongo().findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, POLICY);
        if (p == null) p = defaultPolicy(c.org());
        return OpsStore.view(p);
    }

    private Document defaultPolicy(String org) {
        return new Document("_id", org).append("currency", "INR").append("categories", new ArrayList<>()).append("perDiem", new ArrayList<>())
                .append("receiptRequiredOver", OpsStore.dec(new BigDecimal("500.00"))).append("maxAgeDays", 60).append("level2Threshold", OpsStore.dec(BigDecimal.ZERO)).append("duplicateWindowDays", 30);
    }

    public Map<String, Object> savePolicy(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        Document p = store.mongo().findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, POLICY);
        if (p == null) { p = defaultPolicy(c.org()); p.put("organizationId", c.org()); }
        if (b.containsKey("currency")) { String cur = str(b.get("currency")).toUpperCase(Locale.ROOT); if (!cur.matches("[A-Z]{3}")) throw OpsException.invalid("INVALID_CURRENCY", "Use a three-letter currency code."); p.put("currency", cur); }
        if (b.containsKey("receiptRequiredOver")) p.put("receiptRequiredOver", dec(num(b.get("receiptRequiredOver"), "Receipt limit", 2, true, true)));
        if (b.containsKey("level2Threshold")) p.put("level2Threshold", dec(num(b.get("level2Threshold"), "Second-approval amount", 2, true, true)));
        if (b.containsKey("mileageRate")) { BigDecimal r = num(b.get("mileageRate"), "Mileage rate", 4, true, false); if (r == null) p.remove("mileageRate"); else p.put("mileageRate", dec(r)); }
        if (b.containsKey("fxTolerancePct")) { BigDecimal t = num(b.get("fxTolerancePct"), "Rate tolerance", 2, true, true); if (t.compareTo(new BigDecimal("50")) > 0) throw OpsException.invalid("INVALID_TOLERANCE", "At most 50%."); p.put("fxTolerancePct", dec(t)); }
        if (b.containsKey("maxAgeDays")) { int d = (int) num(b.get("maxAgeDays"), "Maximum age", 0, false, true).longValue(); if (d > 730) throw OpsException.invalid("INVALID_AGE", "At most 730 days."); p.put("maxAgeDays", d); }
        if (b.containsKey("duplicateWindowDays")) p.put("duplicateWindowDays", (int) Math.min(365, num(b.get("duplicateWindowDays"), "Duplicate window", 0, false, true).longValue()));
        if (b.containsKey("accounts")) {
            Map<String, Object> a = b.get("accounts") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
            Document acc = new Document();
            for (String k : List.of("expenseAccountId", "paymentAccountId", "advanceAccountId")) { String v = str(a.get(k)); if (v.length() > 80) throw OpsException.invalid("INVALID_ACCOUNT", "That account isn't valid."); if (!v.isEmpty()) acc.append(k, v); }
            p.put("accounts", acc);
        }
        if (b.containsKey("categories")) {
            List<Document> cats = new ArrayList<>(); Set<String> seen = new HashSet<>();
            for (Map<String, Object> m : maps(b.get("categories"))) {
                String code = text(m, "code", 20, true).toUpperCase(Locale.ROOT);
                if (!seen.add(code)) throw OpsException.invalid("DUPLICATE_CATEGORY", "Category " + code + " is listed twice.");
                Document d = new Document("code", code).append("name", text(m, "name", 80, true));
                BigDecimal lim = num(m.get("limitPerClaimLine"), "Limit", 2, false, false); if (lim != null) d.append("limitPerClaimLine", dec(lim));
                d.append("noteRequired", Boolean.TRUE.equals(m.get("noteRequired")) || "true".equals(str(m.get("noteRequired"))));
                String acct = str(m.get("accountId")); if (acct.length() > 80) throw OpsException.invalid("INVALID_ACCOUNT", "That account isn't valid."); if (!acct.isEmpty()) d.append("accountId", acct);
                cats.add(d);
            }
            if (cats.size() > 100) throw OpsException.invalid("TOO_MANY", "At most 100 categories.");
            p.put("categories", cats);
        }
        if (b.containsKey("perDiem")) {
            List<Document> rates = new ArrayList<>(); Set<String> seen = new HashSet<>();
            for (Map<String, Object> m : maps(b.get("perDiem"))) {
                String code = text(m, "code", 30, true).toUpperCase(Locale.ROOT);
                if (!seen.add(code)) throw OpsException.invalid("DUPLICATE_RATE", "Rate " + code + " is listed twice.");
                rates.add(new Document("code", code).append("label", text(m, "label", 80, false)).append("perDay", dec(num(m.get("perDay"), "Per-day amount", 2, false, true))));
            }
            if (rates.size() > 100) throw OpsException.invalid("TOO_MANY", "At most 100 rates.");
            p.put("perDiem", rates);
        }
        p.put("updatedBy", c.email());
        store.save(POLICY, p);
        store.audit(c, "expense", "policy", c.org(), "SAVED", null);
        return OpsStore.view(p);
    }

    @SuppressWarnings("unchecked") private static List<Document> docs(Object v) { return v == null ? List.of() : (List<Document>) v; }

    // ───────────── claims ─────────────
    private static final Set<String> OPEN = Set.of("DRAFT");

    private Document category(Document policy, String code) {
        for (Document d : docs(policy.get("categories"))) if (d.getString("code").equals(code)) return d;
        return null;
    }

    private Document policyDoc(OpsContext.Ctx c) {
        Document p = store.mongo().findOne(Query.query(Criteria.where("_id").is(c.org())), Document.class, POLICY);
        return p == null ? defaultPolicy(c.org()) : p;
    }

    private static String sha(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private Document buildLine(OpsContext.Ctx c, Document policy, Map<String, Object> b) {
        String kind = oneOf(b, "kind", KINDS, "EXPENSE");
        Document l = new Document("id", UUID.randomUUID().toString()).append("kind", kind);
        LocalDate date = date(b.get("date"), "Date", true);
        if (date.isAfter(LocalDate.now().plusDays(1))) throw OpsException.invalid("FUTURE_DATE", "An expense can't be dated in the future.");
        l.append("date", date.toString());
        BigDecimal amount;
        if (kind.equals("MILEAGE")) {
            Object rate = policy.get("mileageRate");
            if (rate == null) throw OpsException.invalid("RATE_MISSING", "No mileage rate is set. An admin must enter one under Policy first.");
            BigDecimal km = num(b.get("distanceKm"), "Distance", 1, false, true);
            if (km.compareTo(new BigDecimal("5000")) > 0) throw OpsException.invalid("INVALID_DISTANCE", "A single mileage line is at most 5,000 km.");
            amount = km.multiply(bd(rate)).setScale(2, RoundingMode.HALF_UP);
            l.append("distanceKm", dec(km)).append("rate", dec(bd(rate))).append("from", text(b, "from", 100, true)).append("to", text(b, "to", 100, true)).append("categoryCode", "MILEAGE").append("merchant", "Mileage");
        } else if (kind.equals("PERDIEM")) {
            String code = text(b, "rateCode", 30, true).toUpperCase(Locale.ROOT);
            Document rate = null; for (Document r : docs(policy.get("perDiem"))) if (r.getString("code").equals(code)) rate = r;
            if (rate == null) throw OpsException.invalid("RATE_MISSING", "No per-diem rate " + code + " is set under Policy.");
            BigDecimal days = num(b.get("days"), "Days", 1, false, true);
            if (days.compareTo(new BigDecimal("60")) > 0) throw OpsException.invalid("INVALID_DAYS", "A single per-diem line is at most 60 days.");
            amount = days.multiply(bd(rate.get("perDay"))).setScale(2, RoundingMode.HALF_UP);
            l.append("days", dec(days)).append("rateCode", code).append("categoryCode", "PERDIEM").append("merchant", "Per diem " + code);
        } else {
            amount = num(b.get("amount"), "Amount", 2, false, true);
            String foreign = str(b.get("currency")).toUpperCase(Locale.ROOT);
            if (!foreign.isEmpty() && !foreign.equals(policy.getString("currency"))) amount = convert(c, policy, l, foreign, amount, date, b);
            else if (!foreign.isEmpty() && !foreign.matches("[A-Z]{3}")) throw OpsException.invalid("INVALID_CURRENCY", "Use a three-letter currency code such as USD.");
            String cat = text(b, "categoryCode", 20, true).toUpperCase(Locale.ROOT);
            if (category(policy, cat) == null) throw OpsException.invalid("UNKNOWN_CATEGORY", "Category " + cat + " isn't in the policy.");
            l.append("categoryCode", cat).append("merchant", text(b, "merchant", 120, true));
        }
        l.append("amount", dec(amount));
        l.append("note", text(b, "note", 500, false));
        String receipt = text(b, "receiptRef", 80, false);
        if (receipt != null) {
            if (!store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(receipt)), "file_items")) throw OpsException.invalid("RECEIPT_NOT_FOUND", "That receipt isn't in the file library.");
            l.append("receiptRef", receipt);
        }
        String readId = text(b, "receiptReadId", 80, false);
        if (readId != null) {
            if (receipt == null) throw OpsException.invalid("RECEIPT_REQUIRED", "A reading belongs to a receipt. Attach the receipt to the line.");
            BigDecimal typed = l.get("originalAmount") != null ? bd(l.get("originalAmount")) : amount;
            String typedCur = l.get("originalCurrency") != null ? l.getString("originalCurrency") : policy.getString("currency");
            l.append("ocr", receipts.correctionRecord(c, readId, receipt, typed, typedCur, date.toString(), l.getString("merchant")));
        }
        l.append("billable", Boolean.TRUE.equals(b.get("billable")) || "true".equals(str(b.get("billable"))));
        if (l.getBoolean("billable")) l.append("billTo", text(b, "billTo", 120, true));
        l.append("projectId", text(b, "projectId", 80, false)).append("departmentId", text(b, "departmentId", 80, false));
        List<Document> splits = new ArrayList<>(); BigDecimal total = BigDecimal.ZERO;
        for (Map<String, Object> s : maps(b.get("splits"))) {
            BigDecimal a = num(s.get("amount"), "Split amount", 2, false, true);
            splits.add(new Document("kind", oneOf(s, "kind", Set.of("PROJECT", "DEPARTMENT"), null)).append("refId", text(s, "refId", 80, true)).append("amount", dec(a)));
            total = total.add(a);
        }
        if (!splits.isEmpty()) {
            if (splits.size() > 20) throw OpsException.invalid("TOO_MANY_SPLITS", "At most 20 splits per line.");
            if (total.compareTo(amount) != 0) throw OpsException.invalid("SPLIT_MISMATCH", "The splits add up to " + total.toPlainString() + " but the line is " + amount.toPlainString() + ".").with("lineAmount", amount).with("splitTotal", total);
            l.append("splits", splits);
        }
        l.append("dupKey", sha(c.email() + "|" + date + "|" + amount.toPlainString() + "|" + str(l.get("merchant")).toLowerCase(Locale.ROOT)));
        return l;
    }

    static final int RATE_DATE_WINDOW_DAYS = 10, TABLE_RATE_MAX_AGE_DAYS = 31;

    /**
     * A line paid in another currency. The amount typed is in that currency; the line's own amount becomes the equivalent in the policy (reporting) currency, rounded to the cent.
     * The rate is either the Accounting rate table's latest dated rate on or before the expense date (only when the policy currency is the books' currency) or one the employee gives
     * with its date (within {@value #RATE_DATE_WINDOW_DAYS} days of the expense and not in the future) and a documented source. Both the original amount and how it was converted are kept on the line.
     */
    private BigDecimal convert(OpsContext.Ctx c, Document policy, Document line, String cur, BigDecimal original, LocalDate date, Map<String, Object> b) {
        if (!cur.matches("[A-Z]{3}")) throw OpsException.invalid("INVALID_CURRENCY", "Use a three-letter currency code such as USD.");
        String reporting = policy.getString("currency");
        Document set = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org())), Document.class, "acc_settings");
        String books = set == null || set.getString("baseCurrency") == null ? "INR" : set.getString("baseCurrency");
        Document table = null;
        if (books.equals(reporting)) {
            table = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("currency").is(cur).and("date").gte(date.minusDays(TABLE_RATE_MAX_AGE_DAYS).toString()).lte(date.toString())).with(Sort.by(Sort.Direction.DESC, "date")), Document.class, "acc_exchange_rates");
        }
        BigDecimal rate; String rateDate, source, from;
        String given = str(b.get("rate"));
        if (given.isEmpty()) {
            if (table == null) throw OpsException.invalid("RATE_REQUIRED", "There is no exchange rate for " + cur + " on or shortly before " + date + (books.equals(reporting) ? " in Accounting" : " (this workspace reports in " + reporting + ", not the books' " + books + ")") + ". Give the rate, its date and where it comes from.");
            rate = bd(table.get("rate")); rateDate = table.getString("date"); source = table.getString("source"); from = "ACCOUNTING_TABLE";
        } else {
            rate = num(b.get("rate"), "Rate", 8, false, true);
            LocalDate rd = date(b.get("rateDate"), "Rate date", true);
            if (rd.isAfter(LocalDate.now())) throw OpsException.invalid("RATE_DATE_FUTURE", "The rate can't be dated in the future.");
            if (Math.abs(ChronoUnit.DAYS.between(rd, date)) > RATE_DATE_WINDOW_DAYS) throw OpsException.invalid("RATE_DATE_FAR", "The rate must be dated within " + RATE_DATE_WINDOW_DAYS + " days of the expense.");
            source = text(b, "rateSource", 120, true);
            if (source.length() < 3) throw OpsException.invalid("RATE_SOURCE", "Say where the rate comes from (a bank, a central bank publication, a card statement).");
            rateDate = rd.toString(); from = "EMPLOYEE";
        }
        BigDecimal converted = original.multiply(rate).setScale(2, RoundingMode.HALF_UP);
        if (converted.signum() <= 0) throw OpsException.invalid("AMOUNT_TOO_SMALL", "At that rate the amount comes to nothing in " + reporting + ".");
        line.append("originalAmount", dec(original)).append("originalCurrency", cur).append("rate", dec(rate)).append("rateDate", rateDate).append("rateSource", source).append("rateFrom", from);
        if (table != null) line.append("tableRate", dec(bd(table.get("rate")))).append("tableRateDate", table.getString("date"));
        return converted;
    }

    private BigDecimal total(List<Document> lines) { BigDecimal t = BigDecimal.ZERO; for (Document l : lines) t = t.add(bd(l.get("amount"))); return t; }

    private Document myClaim(OpsContext.Ctx c, String id) {
        Document d = store.get(c, CLAIMS, id, "claim");
        if (!c.email().equals(d.getString("employee")) && !c.manager()) throw OpsException.notFound("claim");
        return d;
    }

    private Document ownDraft(OpsContext.Ctx c, String id) {
        Document d = store.get(c, CLAIMS, id, "claim");
        if (!c.email().equals(d.getString("employee"))) throw OpsException.forbidden("Only the person who made the claim can change it.");
        if (!OPEN.contains(d.getString("status"))) throw OpsException.conflict("NOT_EDITABLE", "A claim can only be changed while it's a draft.");
        return d;
    }

    public Map<String, Object> createClaim(OpsContext.Ctx c, Map<String, Object> b) {
        Document policy = policyDoc(c);
        String title = text(b, "title", 150, true);
        Document d = new Document("number", "EXP-" + String.format("%05d", store.next(c, "claim"))).append("employee", c.email()).append("title", title).append("status", "DRAFT")
                .append("currency", policy.getString("currency")).append("lines", new ArrayList<Document>()).append("total", dec(BigDecimal.ZERO)).append("approvals", new ArrayList<Document>());
        String trip = text(b, "tripId", 80, false);
        if (trip != null) { Document t = store.get(c, TRIPS, trip, "trip"); if (!c.email().equals(t.getString("employee"))) throw OpsException.forbidden("That trip isn't yours."); d.append("tripId", trip); }
        store.insert(c, CLAIMS, d);
        store.audit(c, "expense", "claim", d.getString("_id"), "CREATED", null);
        return OpsStore.view(d);
    }

    public Map<String, Object> addLine(OpsContext.Ctx c, String id, Map<String, Object> b) {
        Document d = ownDraft(c, id);
        List<Document> lines = new ArrayList<>(docs(d.get("lines")));
        if (lines.size() >= 100) throw OpsException.invalid("TOO_MANY_LINES", "At most 100 lines in a claim.");
        Document line = buildLine(c, policyDoc(c), b);
        for (Document o : lines) if (o.getString("dupKey").equals(line.getString("dupKey"))) throw OpsException.conflict("DUPLICATE_LINE", "This claim already has the same amount, date and merchant.");
        lines.add(line);
        d.put("lines", lines); d.put("total", dec(total(lines)));
        store.save(CLAIMS, d);
        return OpsStore.view(d);
    }

    public Map<String, Object> removeLine(OpsContext.Ctx c, String id, String lineId) {
        Document d = ownDraft(c, id);
        List<Document> lines = new ArrayList<>(docs(d.get("lines")));
        if (!lines.removeIf(l -> l.getString("id").equals(lineId))) throw OpsException.notFound("line");
        d.put("lines", lines); d.put("total", dec(total(lines)));
        store.save(CLAIMS, d);
        return OpsStore.view(d);
    }

    /** Checks the policy and looks for lines that look like ones already claimed. Flags go to the approver; they don't block submission. */
    private List<Document> checkLines(OpsContext.Ctx c, Document policy, Document claim) {
        List<Document> flags = new ArrayList<>();
        BigDecimal receiptOver = bd(policy.get("receiptRequiredOver"));
        int maxAge = policy.getInteger("maxAgeDays", 60), window = policy.getInteger("duplicateWindowDays", 30);
        for (Document l : docs(claim.get("lines"))) {
            BigDecimal amt = bd(l.get("amount"));
            String lid = l.getString("id");
            Document cat = category(policy, l.getString("categoryCode"));
            if ("EXPENSE".equals(l.getString("kind")) && cat != null) {
                if (cat.get("limitPerClaimLine") != null && amt.compareTo(bd(cat.get("limitPerClaimLine"))) > 0) flags.add(flag(lid, "OVER_LIMIT", "Over the " + cat.getString("name") + " limit of " + bd(cat.get("limitPerClaimLine")).toPlainString() + "."));
                if (Boolean.TRUE.equals(cat.getBoolean("noteRequired")) && str(l.get("note")).isEmpty()) flags.add(flag(lid, "NOTE_MISSING", "This category needs a note."));
            }
            if ("EXPENSE".equals(l.getString("kind")) && l.get("receiptRef") == null && receiptOver.signum() > 0 && amt.compareTo(receiptOver) > 0) flags.add(flag(lid, "RECEIPT_MISSING", "No receipt for an amount over " + receiptOver.toPlainString() + "."));
            if (l.get("originalCurrency") != null && "EMPLOYEE".equals(l.getString("rateFrom"))) {
                if (l.get("tableRate") == null) flags.add(flag(lid, "RATE_UNCHECKED", "The " + l.getString("originalCurrency") + " rate was typed in (" + str(l.get("rateSource")) + ") and Accounting has no rate to compare it with. Finance should check it."));
                else {
                    BigDecimal t = bd(l.get("tableRate")), tol = policy.get("fxTolerancePct") == null ? new BigDecimal("2") : bd(policy.get("fxTolerancePct"));
                    BigDecimal diff = bd(l.get("rate")).subtract(t).abs().multiply(BigDecimal.valueOf(100)).divide(t, 4, RoundingMode.HALF_UP);
                    if (diff.compareTo(tol) > 0) flags.add(flag(lid, "RATE_DIFFERS", "The typed " + l.getString("originalCurrency") + " rate is " + diff.setScale(1, RoundingMode.HALF_UP).toPlainString() + "% away from Accounting's rate of " + t.toPlainString() + " dated " + l.getString("tableRateDate") + ". Finance must approve the difference."));
                }
            }
            if (ChronoUnit.DAYS.between(LocalDate.parse(l.getString("date")), LocalDate.now()) > maxAge) flags.add(flag(lid, "TOO_OLD", "Older than " + maxAge + " days."));
            // same person, same amount, date and merchant on another live claim
            Query q = Query.query(Criteria.where("organizationId").is(c.org()).and("_id").ne(claim.getString("_id")).and("employee").is(claim.getString("employee")).and("status").nin("REJECTED", "CANCELLED", "DRAFT").and("lines.dupKey").is(l.getString("dupKey")));
            Document other = store.mongo().findOne(q, Document.class, CLAIMS);
            if (other != null) flags.add(flag(lid, "DUPLICATE", "Looks the same as a line in " + other.getString("number") + "."));
            if (l.get("receiptRef") != null) {
                Query rq = Query.query(Criteria.where("organizationId").is(c.org()).and("_id").ne(claim.getString("_id")).and("status").nin("REJECTED", "CANCELLED", "DRAFT").and("lines.receiptRef").is(l.getString("receiptRef")));
                Document o2 = store.mongo().findOne(rq, Document.class, CLAIMS);
                if (o2 != null) flags.add(flag(lid, "RECEIPT_REUSED", "The same receipt is on " + o2.getString("number") + "."));
            }
        }
        return flags;
    }

    private static Document flag(String lineId, String code, String msg) { return new Document("lineId", lineId).append("code", code).append("message", msg); }

    public Map<String, Object> submit(OpsContext.Ctx c, String id) {
        Document d = ownDraft(c, id);
        if (docs(d.get("lines")).isEmpty()) throw OpsException.invalid("EMPTY_CLAIM", "Add at least one line first.");
        List<Document> flags = checkLines(c, policyDoc(c), d);
        boolean ok = store.claim(c, CLAIMS, id, List.of("DRAFT"), new Update().set("status", "SUBMITTED").set("flags", flags).set("submittedAt", now()));
        if (!ok) throw OpsException.conflict("ALREADY_CHANGED", "That claim just changed. Reload it.");
        store.audit(c, "expense", "claim", id, "SUBMITTED", flags.isEmpty() ? null : flags.size() + " policy flag(s)");
        return OpsStore.view(store.get(c, CLAIMS, id, "claim"));
    }

    public Map<String, Object> cancel(OpsContext.Ctx c, String id) {
        Document d = store.get(c, CLAIMS, id, "claim");
        if (!c.email().equals(d.getString("employee"))) throw OpsException.forbidden("Only the person who made the claim can cancel it.");
        if (!store.claim(c, CLAIMS, id, List.of("DRAFT", "SUBMITTED"), new Update().set("status", "CANCELLED"))) throw OpsException.conflict("NOT_CANCELLABLE", "Only a draft or a waiting claim can be cancelled.");
        store.audit(c, "expense", "claim", id, "CANCELLED", null);
        return OpsStore.view(store.get(c, CLAIMS, id, "claim"));
    }

    /** decision: APPROVE, REJECT or RETURN. Rejecting or returning needs a reason. */
    public Map<String, Object> decide(OpsContext.Ctx c, String id, String decision, String note) {
        c.requireManager();
        Document d = store.get(c, CLAIMS, id, "claim");
        if (c.email().equals(d.getString("employee"))) throw OpsException.forbidden("You can't decide on your own claim.");
        String status = d.getString("status");
        if (!Set.of("SUBMITTED", "L1_APPROVED").contains(status)) throw OpsException.conflict("NOT_WAITING", "This claim isn't waiting for a decision.");
        if (!decision.equals("APPROVE") && (note == null || note.trim().length() < 5)) throw OpsException.invalid("REASON_REQUIRED", "Give a short reason (at least 5 characters).");
        BigDecimal l2 = bd(policyDoc(c).get("level2Threshold"));
        boolean fxException = false;
        for (Document f : docs(d.get("flags"))) if (Set.of("RATE_DIFFERS", "RATE_UNCHECKED").contains(f.getString("code"))) fxException = true;
        boolean needsTwo = (l2.signum() > 0 && bd(d.get("total")).compareTo(l2) >= 0) || fxException;   // a typed exchange rate Finance has not seen needs a second approver
        Document entry = new Document("by", c.email()).append("decision", decision).append("at", now()).append("level", status.equals("SUBMITTED") ? 1 : 2);
        if (note != null && !note.isBlank()) entry.append("note", note.trim().length() > 500 ? note.trim().substring(0, 500) : note.trim());
        String to;
        if (decision.equals("REJECT")) to = "REJECTED";
        else if (decision.equals("RETURN")) to = "DRAFT";
        else if (status.equals("SUBMITTED") && needsTwo) to = "L1_APPROVED";
        else {
            if (status.equals("L1_APPROVED")) for (Document a : docs(d.get("approvals"))) if (c.email().equals(a.getString("by")) && "APPROVE".equals(a.getString("decision"))) throw OpsException.forbidden("A different person must give the second approval.");
            to = "APPROVED";
        }
        Update u = new Update().set("status", to).push("approvals", entry);
        if (to.equals("APPROVED")) u.set("approvedAt", now());
        if (!store.claim(c, CLAIMS, id, List.of(status), u)) throw OpsException.conflict("ALREADY_CHANGED", "Someone else already decided on this claim.");
        store.audit(c, "expense", "claim", id, decision, note);
        return OpsStore.view(store.get(c, CLAIMS, id, "claim"));
    }

    /** Records that an approved claim was paid. Any advance still outstanding for that person is not netted here; settle it first. */
    public Map<String, Object> markPaid(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = store.get(c, CLAIMS, id, "claim");
        if (c.email().equals(d.getString("employee"))) throw OpsException.forbidden("You can't mark your own claim as paid.");
        String ref = text(b, "paymentRef", 100, true);
        BigDecimal net = bd(d.get("total")).subtract(bd(d.get("advanceApplied")));
        Update u = new Update().set("status", "PAID").set("paidAt", now()).set("paymentRef", ref).set("paidBy", c.email()).set("payable", dec(net));
        if (!store.claim(c, CLAIMS, id, List.of("APPROVED"), u)) throw OpsException.conflict("NOT_PAYABLE", "Only an approved claim that hasn't been paid can be marked paid.");
        store.audit(c, "expense", "claim", id, "PAID", ref);
        return OpsStore.view(store.get(c, CLAIMS, id, "claim"));
    }

    /**
     * Records a paid claim in the books: expense (by category account, else the default one) against the bank or cash account, with any advance already
     * given taken from the employee advances account. One entry per claim (the claim id is the idempotency key); asking again returns the same entry.
     * Needs the accounting role that may post journals. Nothing is posted by paying a claim; this is a separate step so paying never depends on accounting.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> postToAccounting(OpsContext.Ctx c, String id) {
        c.requireManager();
        Document d = store.get(c, CLAIMS, id, "claim");
        if (d.get("entryId") != null) return OpsStore.view(d);
        if (!"PAID".equals(d.getString("status"))) throw OpsException.conflict("NOT_PAID", "Only a claim that has been paid can be posted to accounting (this one is " + d.getString("status") + ").");
        Document policy = policyDoc(c);
        Document acc = policy.get("accounts") instanceof Document x ? x : new Document();
        String defExpense = acc.getString("expenseAccountId"), bank = acc.getString("paymentAccountId"), advance = acc.getString("advanceAccountId");
        BigDecimal applied = d.get("advanceApplied") == null ? BigDecimal.ZERO : bd(d.get("advanceApplied"));
        if (bank == null || (defExpense == null && docs(policy.get("categories")).stream().anyMatch(k -> k.getString("accountId") == null)) )
            throw OpsException.conflict("ACCOUNTS_MISSING", "Choose the expense and payment accounts in the expense policy first.");
        if (applied.signum() > 0 && advance == null) throw OpsException.conflict("ACCOUNTS_MISSING", "This claim used an advance. Choose the employee advances account in the expense policy first.");
        Map<String, BigDecimal> byAccount = new LinkedHashMap<>();
        for (Document l : docs(d.get("lines"))) {
            Document cat = category(policy, str(l.get("categoryCode")));
            String account = cat != null && cat.getString("accountId") != null ? cat.getString("accountId") : defExpense;
            if (account == null) throw OpsException.conflict("ACCOUNTS_MISSING", "Choose the default expense account in the expense policy first (it covers mileage, per diem and categories without their own account).");
            byAccount.merge(account, bd(l.get("amount")), BigDecimal::add);
        }
        BigDecimal total = bd(d.get("total")), net = total.subtract(applied);
        if (total.signum() <= 0) throw OpsException.conflict("EMPTY_CLAIM", "There is nothing to post: the claim has no amount.");
        Document updated;
        try {
            com.prowosma.backend.accounting.app.AccContext.Ctx ac = accCtx.of(c.email());
            String base = periods.settings(ac).getBaseCurrency();
            String cur = d.getString("currency");
            if (!base.equals(cur)) throw OpsException.conflict("CURRENCY_MISMATCH", "This claim is in " + cur + " but the books are kept in " + base + ". Expense claims are not converted.");
            String label = "Expense claim " + d.getString("number");
            List<com.prowosma.backend.accounting.core.JournalRules.LineIn> lines = new ArrayList<>();
            byAccount.forEach((acct, amt) -> lines.add(new com.prowosma.backend.accounting.core.JournalRules.LineIn(acct, amt, BigDecimal.ZERO, label)));
            if (applied.signum() > 0) lines.add(new com.prowosma.backend.accounting.core.JournalRules.LineIn(advance, BigDecimal.ZERO, applied, label + " advance applied"));
            if (net.signum() > 0) lines.add(new com.prowosma.backend.accounting.core.JournalRules.LineIn(bank, BigDecimal.ZERO, net, label + " paid"));
            Date paid = (Date) d.get("paidAt");
            String date = (paid == null ? LocalDate.now() : paid.toInstant().atZone(java.time.ZoneId.of("UTC")).toLocalDate()).toString();
            var e = journals.postSystem(ac, "EXPENSE", date, label + " · " + str(d.get("employee")), d.getString("number"), "expense:" + id + (d.get("postRevision") == null ? "" : ":" + d.get("postRevision")), lines);
            store.claim(c, CLAIMS, id, List.of("PAID"), new Update().set("entryId", e.getId()).set("entryLabel", e.getLabel()).set("postedDate", e.getDate()).set("postedBy", c.email()));
            store.audit(c, "expense", "claim", id, "POSTED_TO_ACCOUNTING", e.getLabel());
            updated = store.get(c, CLAIMS, id, "claim");
        } catch (com.prowosma.backend.accounting.core.AccException ex) {
            throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage());
        }
        return OpsStore.view(updated);
    }


    /**
     * Takes a posted claim back out of the books by a mirror entry (the original stays in the journal), so it can be corrected and posted again as a new entry.
     * Needs the accounting role that may post journals, a reason, and a manager other than the claimant. The claim stays PAID.
     */
    public Map<String, Object> unpostFromAccounting(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document d = store.get(c, CLAIMS, id, "claim");
        if (c.email().equals(d.getString("employee"))) throw OpsException.forbidden("You can't take your own claim out of the books.");
        String why = text(b == null ? new Document() : b, "reason", 200, true);
        if (d.get("entryId") == null) throw OpsException.conflict("NOT_POSTED", "This claim isn't in the books.");
        try {
            com.prowosma.backend.accounting.app.AccContext.Ctx ac = accCtx.of(c.email());
            var rev = journals.reverseSystem(ac, d.getString("entryId"), LocalDate.now().toString(), "Reversal of expense claim " + d.getString("number") + ": " + why);
            int rev2 = d.get("postRevision") == null ? 1 : ((Number) d.get("postRevision")).intValue() + 1;
            Document h = new Document("entryId", d.getString("entryId")).append("reversedBy", rev.getId()).append("reason", why).append("by", c.email()).append("at", now());
            Update u = new Update().unset("entryId").unset("entryLabel").unset("postedDate").unset("postedBy").set("postRevision", rev2).push("postHistory", h);
            if (!store.claim(c, CLAIMS, id, List.of("PAID"), u)) throw OpsException.conflict("NOT_POSTED", "The claim changed meanwhile. Reload and try again.");
            store.audit(c, "expense", "claim", id, "UNPOSTED", why);
        } catch (com.prowosma.backend.accounting.core.AccException ex) {
            throw new OpsException(ex.getStatus(), ex.getCode(), ex.getMessage());
        }
        return OpsStore.view(store.get(c, CLAIMS, id, "claim"));
    }

    /** What the company owes each person on claims that are approved but not yet paid, plus advances given and not yet settled. Worked out on request; nothing is posted at approval. */
    public List<Map<String, Object>> employeePayables(OpsContext.Ctx c) {
        c.requireManager();
        Map<String, Map<String, Object>> by = new TreeMap<>();
        for (Document d : store.list(c, CLAIMS, Criteria.where("status").is("APPROVED"), Sort.by("createdAt"), 5000)) {
            Map<String, Object> m = by.computeIfAbsent(d.getString("employee"), k -> { Map<String, Object> x = new LinkedHashMap<>(); x.put("employee", k); x.put("claims", 0); x.put("payable", BigDecimal.ZERO); x.put("currency", d.getString("currency")); return x; });
            m.put("claims", (Integer) m.get("claims") + 1); m.put("payable", ((BigDecimal) m.get("payable")).add(bd(d.get("total")).subtract(bd(d.get("advanceApplied")))));
        }
        return new ArrayList<>(by.values());
    }

    public Map<String, Object> getClaim(OpsContext.Ctx c, String id) {
        Map<String, Object> v = OpsStore.view(myClaim(c, id));
        v.put("history", store.history(c, "claim", id));
        return v;
    }

    public List<Map<String, Object>> claims(OpsContext.Ctx c, String scope, String status) {
        Criteria cr = new Criteria();
        List<Criteria> all = new ArrayList<>();
        if (!"all".equals(scope) || !c.manager()) all.add(Criteria.where("employee").is(c.email()));
        if (status != null && !status.isBlank()) all.add(Criteria.where("status").is(status.toUpperCase(Locale.ROOT)));
        if (!all.isEmpty()) cr = new Criteria().andOperator(all);
        return OpsStore.views(store.list(c, CLAIMS, cr, Sort.by(Sort.Direction.DESC, "createdAt"), 500));
    }

    /** Approved claims not yet paid, as CSV for the finance team. */
    public String payableCsv(OpsContext.Ctx c) {
        StringBuilder sb = new StringBuilder();
        try { payableCsv(c, sb); } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        return sb.toString();
    }

    /** Every approved, unpaid claim, written as it is read. A payment list must never stop silently part-way. */
    public void payableCsv(OpsContext.Ctx c, Appendable out) throws java.io.IOException {
        c.requireManager();
        out.append("number,employee,title,total,advance_applied,payable,currency\n");
        java.io.IOException[] failed = new java.io.IOException[1];
        store.each(c, CLAIMS, Criteria.where("status").is("APPROVED"), Sort.by("createdAt"), d -> {
            if (failed[0] != null) return;
            BigDecimal adv = bd(d.get("advanceApplied"));
            StringBuilder sb = new StringBuilder();
            sb.append(csv(d.getString("number"))).append(',').append(csv(d.getString("employee"))).append(',').append(csv(d.getString("title"))).append(',').append(bd(d.get("total")).toPlainString()).append(',').append(adv.toPlainString())
              .append(',').append(bd(d.get("total")).subtract(adv).toPlainString()).append(',').append(csv(d.getString("currency"))).append('\n');
            try { out.append(sb); } catch (java.io.IOException ex) { failed[0] = ex; }
        });
        if (failed[0] != null) throw failed[0];
    }

    // ───────────── advances ─────────────
    public Map<String, Object> requestAdvance(OpsContext.Ctx c, Map<String, Object> b) {
        Document d = new Document("number", "ADV-" + String.format("%05d", store.next(c, "advance"))).append("employee", c.email()).append("amount", dec(num(b.get("amount"), "Amount", 2, false, true)))
                .append("purpose", text(b, "purpose", 300, true)).append("status", "REQUESTED").append("settled", dec(BigDecimal.ZERO)).append("settlements", new ArrayList<Document>());
        store.insert(c, ADVANCES, d);
        store.audit(c, "expense", "advance", d.getString("_id"), "REQUESTED", null);
        return OpsStore.view(d);
    }

    public Map<String, Object> advanceStep(OpsContext.Ctx c, String id, String step, Map<String, Object> b) {
        c.requireManager();
        Document d = store.get(c, ADVANCES, id, "advance");
        if (c.email().equals(d.getString("employee"))) throw OpsException.forbidden("You can't process your own advance.");
        Update u; List<String> from;
        switch (step) {
            case "approve" -> { from = List.of("REQUESTED"); u = new Update().set("status", "APPROVED").set("approvedBy", c.email()); }
            case "reject" -> { from = List.of("REQUESTED"); String r = text(b, "note", 300, true); u = new Update().set("status", "REJECTED").set("decisionNote", r); }
            case "issue" -> { from = List.of("APPROVED"); u = new Update().set("status", "ISSUED").set("issuedBy", c.email()).set("paymentRef", text(b, "paymentRef", 100, true)).set("issuedAt", now()); }
            default -> throw OpsException.invalid("UNKNOWN_STEP", "Unknown step.");
        }
        if (step.equals("issue") && c.email().equals(d.getString("approvedBy"))) throw OpsException.forbidden("A different person issues the advance than the one who approved it.");
        if (!store.claim(c, ADVANCES, id, from, u)) throw OpsException.conflict("WRONG_STATE", "That advance can't take this step now.");
        store.audit(c, "expense", "advance", id, step.toUpperCase(Locale.ROOT), null);
        return OpsStore.view(store.get(c, ADVANCES, id, "advance"));
    }

    /** Applies as much of an issued advance as is still outstanding to a submitted-or-later claim of the same person, without exceeding the claim total. */
    public Map<String, Object> settleAdvance(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        Document adv = store.get(c, ADVANCES, id, "advance");
        Document claim = store.get(c, CLAIMS, text(b, "claimId", 80, true), "claim");
        if (!adv.getString("employee").equals(claim.getString("employee"))) throw OpsException.invalid("DIFFERENT_PERSON", "The advance and the claim belong to different people.");
        if (!Set.of("APPROVED", "SUBMITTED", "L1_APPROVED").contains(claim.getString("status")) ) throw OpsException.conflict("CLAIM_STATE", "Settle against a claim that is waiting or approved, not yet paid.");
        BigDecimal out = bd(adv.get("amount")).subtract(bd(adv.get("settled")));
        BigDecimal room = bd(claim.get("total")).subtract(bd(claim.get("advanceApplied")));
        BigDecimal apply = out.min(room);
        if (apply.signum() <= 0) throw OpsException.conflict("NOTHING_TO_SETTLE", "Nothing is outstanding on the advance, or the claim is already fully covered.");
        // advance first (guarded by what we read), then claim
        long n = store.mongo().updateFirst(Query.query(Criteria.where("organizationId").is(c.org()).and("_id").is(id).and("status").is("ISSUED").and("settled").is(adv.get("settled"))),
                new Update().set("settled", dec(bd(adv.get("settled")).add(apply))).push("settlements", new Document("claimId", claim.getString("_id")).append("amount", dec(apply)).append("by", c.email()).append("at", now()))
                        .set("status", out.subtract(apply).signum() == 0 ? "SETTLED" : "ISSUED"), ADVANCES).getModifiedCount();
        if (n != 1) throw OpsException.conflict("ALREADY_CHANGED", "The advance changed while settling. Try again.");
        store.mongo().updateFirst(Query.query(Criteria.where("_id").is(claim.getString("_id")).and("organizationId").is(c.org())), new Update().set("advanceApplied", dec(bd(claim.get("advanceApplied")).add(apply))), CLAIMS);
        store.audit(c, "expense", "advance", id, "SETTLED", apply.toPlainString() + " against " + claim.getString("number"));
        return OpsStore.view(store.get(c, ADVANCES, id, "advance"));
    }

    public List<Map<String, Object>> advances(OpsContext.Ctx c, String scope) {
        Criteria cr = (!"all".equals(scope) || !c.manager()) ? Criteria.where("employee").is(c.email()) : null;
        return OpsStore.views(store.list(c, ADVANCES, cr, Sort.by(Sort.Direction.DESC, "createdAt"), 500));
    }

    // ───────────── travel ─────────────
    public Map<String, Object> saveBudget(OpsContext.Ctx c, Map<String, Object> b) {
        c.requireManager();
        String code = text(b, "code", 30, true).toUpperCase(Locale.ROOT);
        if (store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("code").is(code)), BUDGETS)) throw OpsException.conflict("CODE_EXISTS", "A budget with that code exists.");
        LocalDate from = date(b.get("from"), "Start", true), to = date(b.get("to"), "End", true);
        if (to.isBefore(from)) throw OpsException.invalid("INVALID_RANGE", "The end can't be before the start.");
        Document d = new Document("code", code).append("name", text(b, "name", 100, true)).append("amount", dec(num(b.get("amount"), "Amount", 2, false, true))).append("from", from.toString()).append("to", to.toString());
        store.insert(c, BUDGETS, d);
        return budgetView(c, d);
    }

    private Map<String, Object> budgetView(OpsContext.Ctx c, Document b) {
        BigDecimal committed = BigDecimal.ZERO;
        for (Document t : store.list(c, TRIPS, new Criteria().andOperator(Criteria.where("budgetCode").is(b.getString("code")), Criteria.where("status").in("APPROVED", "COMPLETED")), null, 2000)) committed = committed.add(bd(t.get("estimate")));
        Map<String, Object> v = OpsStore.view(b);
        v.put("committed", committed); v.put("remaining", bd(b.get("amount")).subtract(committed));
        return v;
    }

    public List<Map<String, Object>> budgets(OpsContext.Ctx c) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document b : store.list(c, BUDGETS, null, Sort.by("code"), 500)) out.add(budgetView(c, b));
        return out;
    }

    public Map<String, Object> requestTrip(OpsContext.Ctx c, Map<String, Object> b) {
        LocalDate from = date(b.get("from"), "Departure", true), to = date(b.get("to"), "Return", true);
        if (to.isBefore(from)) throw OpsException.invalid("INVALID_RANGE", "Return can't be before departure.");
        List<Document> est = new ArrayList<>(); BigDecimal total = BigDecimal.ZERO;
        for (Map<String, Object> e : maps(b.get("estimates"))) {
            BigDecimal a = num(e.get("amount"), "Estimate", 2, false, true);
            est.add(new Document("type", oneOf(e, "type", Set.of("TRANSPORT", "LODGING", "MEALS", "OTHER"), null)).append("amount", dec(a)).append("note", text(e, "note", 200, false)));
            total = total.add(a);
        }
        if (est.isEmpty()) throw OpsException.invalid("ESTIMATE_REQUIRED", "Add at least one cost estimate.");
        String budget = text(b, "budgetCode", 30, false);
        if (budget != null) { budget = budget.toUpperCase(Locale.ROOT); if (!store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("code").is(budget)), BUDGETS)) throw OpsException.invalid("UNKNOWN_BUDGET", "No travel budget with that code."); }
        Document d = new Document("number", "TRP-" + String.format("%05d", store.next(c, "trip"))).append("employee", c.email()).append("purpose", text(b, "purpose", 300, true)).append("destination", text(b, "destination", 120, true))
                .append("from", from.toString()).append("to", to.toString()).append("estimates", est).append("estimate", dec(total)).append("status", "SUBMITTED").append("budgetCode", budget);
        List<Document> links = new ArrayList<>();
        for (Map<String, Object> m : maps(b.get("links"))) {
            String url = str(m.get("url"));
            java.net.URI u;
            try { u = java.net.URI.create(url); } catch (RuntimeException e) { throw OpsException.invalid("INVALID_LINK", "That link isn't a web address."); }
            if (url.length() > 300 || !"https".equalsIgnoreCase(u.getScheme()) || u.getHost() == null || u.getUserInfo() != null) throw OpsException.invalid("INVALID_LINK", "Booking links must be https:// addresses without a sign-in in them, up to 300 characters.");
            links.add(new Document("label", text(m, "label", 80, true)).append("url", url));
        }
        if (links.size() > 10) throw OpsException.invalid("TOO_MANY_LINKS", "At most 10 booking links.");
        if (!links.isEmpty()) d.append("links", links);
        store.insert(c, TRIPS, d);
        store.audit(c, "expense", "trip", d.getString("_id"), "REQUESTED", null);
        return OpsStore.view(d);
    }

    public Map<String, Object> decideTrip(OpsContext.Ctx c, String id, String decision, Map<String, Object> b) {
        c.requireManager();
        Document t = store.get(c, TRIPS, id, "trip");
        if (c.email().equals(t.getString("employee"))) throw OpsException.forbidden("You can't decide on your own trip.");
        String note = str(b.get("note"));
        if (decision.equals("APPROVED") && t.getString("budgetCode") != null) {
            Document bud = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("code").is(t.getString("budgetCode"))), Document.class, BUDGETS);
            if (bud != null) {
                BigDecimal remaining = (BigDecimal) budgetView(c, bud).get("remaining");
                if (bd(t.get("estimate")).compareTo(remaining) > 0 && note.length() < 20) throw OpsException.invalid("BUDGET_EXCEEDED", "This trip is over the remaining budget of " + remaining.toPlainString() + ". Approve only with a reason of at least 20 characters.").with("remaining", remaining);
            }
        }
        if (decision.equals("REJECTED") && note.length() < 5) throw OpsException.invalid("REASON_REQUIRED", "Give a short reason.");
        if (!store.claim(c, TRIPS, id, List.of("SUBMITTED"), new Update().set("status", decision).set("decidedBy", c.email()).set("decisionNote", note.isEmpty() ? null : note))) throw OpsException.conflict("ALREADY_CHANGED", "That trip was already decided.");
        store.audit(c, "expense", "trip", id, decision, note);
        return OpsStore.view(store.get(c, TRIPS, id, "trip"));
    }

    /** Nothing is booked or bought by the system. After approval the traveller (or a manager) records what was booked, where, with its confirmation reference. */
    public Map<String, Object> recordBooking(OpsContext.Ctx c, String id, Map<String, Object> b) {
        Document t = store.get(c, TRIPS, id, "trip");
        if (!c.email().equals(t.getString("employee")) && !c.manager()) throw OpsException.notFound("trip");
        Document booking = new Document("reference", text(b, "reference", 80, true)).append("note", text(b, "note", 300, false)).append("by", c.email()).append("at", now());
        if (!store.claim(c, TRIPS, id, List.of("APPROVED"), new Update().push("bookings", booking))) throw OpsException.conflict("WRONG_STATE", "Bookings are recorded only against an approved trip.");
        store.audit(c, "expense", "trip", id, "BOOKING_RECORDED", booking.getString("reference"));
        return OpsStore.view(store.get(c, TRIPS, id, "trip"));
    }

    public Map<String, Object> completeTrip(OpsContext.Ctx c, String id) {
        Document t = store.get(c, TRIPS, id, "trip");
        if (!c.email().equals(t.getString("employee")) && !c.manager()) throw OpsException.notFound("trip");
        if (!store.claim(c, TRIPS, id, List.of("APPROVED"), new Update().set("status", "COMPLETED"))) throw OpsException.conflict("WRONG_STATE", "Only an approved trip can be completed.");
        return OpsStore.view(store.get(c, TRIPS, id, "trip"));
    }

    public List<Map<String, Object>> trips(OpsContext.Ctx c, String scope) {
        Criteria cr = (!"all".equals(scope) || !c.manager()) ? Criteria.where("employee").is(c.email()) : null;
        return OpsStore.views(store.list(c, TRIPS, cr, Sort.by(Sort.Direction.DESC, "createdAt"), 500));
    }

    // ───────────── corporate card statement ─────────────
    /** CSV with a header row: date (yyyy-MM-dd), merchant, amount, card_holder_email. At most 2,000 lines. Lines already imported (same date, merchant, amount, holder) are skipped. */
    public Map<String, Object> importCard(OpsContext.Ctx c, String csv) {
        c.requireManager();
        if (csv == null || csv.isBlank()) throw OpsException.invalid("EMPTY", "Paste the statement as CSV.");
        String[] rows = csv.split("\\r?\\n");
        if (rows.length > 2001) throw OpsException.invalid("TOO_MANY_LINES", "At most 2,000 lines per import.");
        String[] head = rows[0].toLowerCase(Locale.ROOT).replace(" ", "").split(",");
        int di = Arrays.asList(head).indexOf("date"), mi = Arrays.asList(head).indexOf("merchant"), ai = Arrays.asList(head).indexOf("amount"), ei = Arrays.asList(head).indexOf("card_holder_email");
        if (di < 0 || mi < 0 || ai < 0 || ei < 0) throw OpsException.invalid("BAD_HEADER", "The first row must be: date,merchant,amount,card_holder_email");
        int added = 0, skipped = 0; List<String> errors = new ArrayList<>();
        for (int i = 1; i < rows.length; i++) {
            if (rows[i].isBlank()) continue;
            String[] f = rows[i].split(",", -1);
            try {
                if (f.length < head.length) throw OpsException.invalid("SHORT_ROW", "too few columns");
                LocalDate dt = date(f[di], "date", true);
                String merchant = text(Map.of("m", f[mi]), "m", 120, true);
                BigDecimal amt = num(f[ai], "amount", 2, false, true);
                String holder = f[ei].trim().toLowerCase(Locale.ROOT);
                if (!holder.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw OpsException.invalid("BAD_EMAIL", "bad email");
                String key = sha(c.org() + "|" + dt + "|" + merchant.toLowerCase(Locale.ROOT) + "|" + amt.toPlainString() + "|" + holder);
                if (store.mongo().exists(Query.query(Criteria.where("organizationId").is(c.org()).and("_h_key").is(key)), CARDS)) { skipped++; continue; }
                store.insert(c, CARDS, new Document("date", dt.toString()).append("merchant", merchant).append("amount", dec(amt)).append("holder", holder).append("status", "UNMATCHED").append("_h_key", key));
                added++;
            } catch (OpsException e) { errors.add("Line " + (i + 1) + ": " + e.getMessage()); if (errors.size() >= 20) break; }
        }
        return Map.of("added", added, "skipped", skipped, "errors", errors);
    }

    /** Suggests a claim line for each unmatched card line: same person, same amount, date within 3 days. Nothing is matched until a manager confirms. */
    public List<Map<String, Object>> cardLines(OpsContext.Ctx c, String status) {
        c.requireManager();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document l : store.list(c, CARDS, status == null || status.isBlank() ? null : Criteria.where("status").is(status.toUpperCase(Locale.ROOT)), Sort.by(Sort.Direction.DESC, "date"), 1000)) {
            Map<String, Object> v = OpsStore.view(l);
            if ("UNMATCHED".equals(l.getString("status"))) {
                LocalDate dt = LocalDate.parse(l.getString("date"));
                Document hit = store.mongo().findOne(Query.query(Criteria.where("organizationId").is(c.org()).and("employee").is(l.getString("holder")).and("status").nin("REJECTED", "CANCELLED")
                        .and("lines").elemMatch(Criteria.where("amount").is(l.get("amount")).and("date").in(dt.minusDays(3).toString(), dt.minusDays(2).toString(), dt.minusDays(1).toString(), dt.toString(), dt.plusDays(1).toString(), dt.plusDays(2).toString(), dt.plusDays(3).toString()))), Document.class, CLAIMS);
                if (hit != null) v.put("suggestedClaim", Map.of("id", hit.getString("_id"), "number", hit.getString("number")));
            }
            out.add(v);
        }
        return out;
    }

    public Map<String, Object> matchCard(OpsContext.Ctx c, String id, Map<String, Object> b) {
        c.requireManager();
        String action = oneOf(b, "action", Set.of("MATCH", "IGNORE"), null);
        Update u = action.equals("IGNORE") ? new Update().set("status", "IGNORED").set("note", text(b, "note", 200, true)) : new Update().set("status", "MATCHED").set("claimId", store.get(c, CLAIMS, text(b, "claimId", 80, true), "claim").getString("_id"));
        if (!store.claim(c, CARDS, id, List.of("UNMATCHED"), u.set("resolvedBy", c.email()))) throw OpsException.conflict("ALREADY_RESOLVED", "That card line was already handled.");
        return OpsStore.view(store.get(c, CARDS, id, "card line"));
    }

    // ───────────── reports ─────────────
    public Map<String, Object> analytics(OpsContext.Ctx c, String from, String to) {
        c.requireManager();
        Criteria cr = Criteria.where("status").in("APPROVED", "PAID");
        Map<String, BigDecimal> byCat = new TreeMap<>(), byMonth = new TreeMap<>(), byDept = new TreeMap<>(), byEmp = new TreeMap<>(); BigDecimal billable = BigDecimal.ZERO, total = BigDecimal.ZERO; int flagged = 0, n = 0;
        long hoursSum = 0, hoursN = 0;
        for (Document d : store.list(c, CLAIMS, cr, null, 5000)) {
            n++;
            if (!docs(d.get("flags")).isEmpty()) flagged++;
            if (d.get("submittedAt") instanceof Date s && d.get("approvedAt") instanceof Date a) { hoursSum += ChronoUnit.HOURS.between(s.toInstant(), a.toInstant()); hoursN++; }
            for (Document l : docs(d.get("lines"))) {
                String dt = l.getString("date");
                if (!from.isBlank() && dt.compareTo(from) < 0 || !to.isBlank() && dt.compareTo(to) > 0) continue;
                BigDecimal a = bd(l.get("amount")); total = total.add(a);
                byCat.merge(l.getString("categoryCode"), a, BigDecimal::add); byMonth.merge(dt.substring(0, 7), a, BigDecimal::add); byEmp.merge(d.getString("employee"), a, BigDecimal::add);
                if (Boolean.TRUE.equals(l.getBoolean("billable"))) billable = billable.add(a);
                if (!docs(l.get("splits")).isEmpty()) { for (Document s : docs(l.get("splits"))) if ("DEPARTMENT".equals(s.getString("kind"))) byDept.merge(s.getString("refId"), bd(s.get("amount")), BigDecimal::add); }
                else if (l.getString("departmentId") != null) byDept.merge(l.getString("departmentId"), a, BigDecimal::add);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("claimsCounted", n); out.put("total", total); out.put("billable", billable); out.put("claimsWithFlags", flagged); out.put("averageHoursToApprove", hoursN == 0 ? null : hoursSum / hoursN);
        out.put("byCategory", byCat); out.put("byMonth", byMonth); out.put("byDepartment", byDept); out.put("byEmployee", byEmp);
        return out;
    }

    /** Approved or paid billable lines, for invoicing a customer. Nothing is invoiced from here. */
    public List<Map<String, Object>> billable(OpsContext.Ctx c) {
        c.requireManager();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : store.list(c, CLAIMS, Criteria.where("status").in("APPROVED", "PAID"), null, 5000))
            for (Document l : docs(d.get("lines"))) if (Boolean.TRUE.equals(l.getBoolean("billable")))
                out.add(Map.of("claim", d.getString("number"), "employee", d.getString("employee"), "date", l.getString("date"), "merchant", str(l.get("merchant")), "amount", bd(l.get("amount")), "billTo", str(l.get("billTo")), "projectId", str(l.get("projectId"))));
        return out;
    }
}
