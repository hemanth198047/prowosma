package com.prowosma.backend.hr.payroll;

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
import java.time.Instant;
import java.util.*;

/**
 * PAY-011: changes to a loan or advance that need a second payroll administrator. The schedule that will result is fixed when the change is requested and shown to the approver;
 * if the loan moves in between, the request goes stale. Posted entries are never edited: a payout is undone with a linked contra entry, and an earlier wrong posting with a correcting entry.
 */
@Service
public class HrLoanChanges implements ApprovalHandler {
    private static final List<String> LIVE = List.of("SUBMITTING", "PENDING_APPROVAL", "APPLYING");
    private final MongoTemplate mongo;
    private final HrPayroll pay;
    private final ApprovalHub hub;

    public HrLoanChanges(MongoTemplate mongo, @Lazy HrPayroll pay, @Lazy ApprovalHub hub) { this.mongo = mongo; this.pay = pay; this.hub = hub; }

    @Override public String module() { return "LOAN_CHANGE"; }
    private static Criteria org(String o) { return Criteria.where("organizationId").is(o); }
    private static String t(Object o) { return o == null ? "" : String.valueOf(o).trim(); }

    private PayLoanChange load(String org, String id) {
        PayLoanChange c = mongo.findOne(Query.query(org(org).and("_id").is(id)), PayLoanChange.class);
        if (c == null) throw HrException.notFound("loan change");
        return c;
    }

    private Map<String, Object> view(PayLoanChange c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId()); m.put("kind", c.getKind()); m.put("loanId", c.getLoanId()); m.put("employeeId", c.getEmployeeId()); m.put("params", c.getParams()); m.put("reason", c.getReason()); m.put("plan", c.getPlan()); m.put("status", c.getStatus());
        m.put("requestedBy", c.getRequestedBy()); m.put("requestedAt", c.getRequestedAt()); m.put("approvalId", c.getApprovalId()); m.put("applyError", c.getApplyError()); m.put("decidedNote", c.getDecidedNote());
        return m;
    }

    private List<PayLoanChange.Plan> toPlan(List<HrPayroll.Planned> l) {
        List<PayLoanChange.Plan> out = new ArrayList<>();
        for (HrPayroll.Planned p : l) { PayLoanChange.Plan x = new PayLoanChange.Plan(); x.setMonth(p.month()); x.setAmount(p.amount().toPlainString()); x.setPrincipal(p.principal().toPlainString()); x.setInterest(p.interest().toPlainString()); out.add(x); }
        return out;
    }
    private List<HrPayroll.Planned> fromPlan(List<PayLoanChange.Plan> l) {
        List<HrPayroll.Planned> out = new ArrayList<>();
        for (PayLoanChange.Plan x : l) out.add(new HrPayroll.Planned(x.getMonth(), new BigDecimal(x.getAmount()), new BigDecimal(x.getPrincipal()), new BigDecimal(x.getInterest())));
        return out;
    }

    private PayLoanChange draft(HrContext.Ctx c, Map<String, Object> b) {
        pay.requireAdminAccess(c);
        String kind = t(b.get("kind")).toUpperCase(Locale.ROOT);
        if (!Set.of("RESCHEDULE", "PART_PAYMENT", "REVERSE_PAYOUT", "CORRECTION").contains(kind)) throw HrException.invalid("INVALID_KIND", "kind is RESCHEDULE, PART_PAYMENT, REVERSE_PAYOUT or CORRECTION.");
        String reason = t(b.get("reason"));
        if (reason.length() < 3 || reason.length() > 500) throw HrException.invalid("REASON_REQUIRED", "Say why, in 3 to 500 characters.");
        PayLoanChange ch = new PayLoanChange(); ch.setId(UUID.randomUUID().toString()); ch.setOrganizationId(c.org()); ch.setKind(kind); ch.setReason(reason); ch.setRequestedBy(c.email()); ch.setRequestedAt(Instant.now());
        Map<String, String> p = new LinkedHashMap<>();
        if (b.get("params") instanceof Map<?, ?> raw) for (Map.Entry<?, ?> en : raw.entrySet()) p.put(String.valueOf(en.getKey()), t(en.getValue()));
        ch.setParams(p);
        if ("CORRECTION".equals(kind)) {
            if (!pay.correctionsSignedOff(c.org())) throw HrException.conflict("ACCOUNTANT_SIGNOFF_MISSING", "An accountant has to confirm the correcting entries (posting date, accounts, tax and loan effect) before a correction can be requested. Record the sign-off first.");
            String d = p.getOrDefault("date", "");
            if (!d.isEmpty()) { try { if (java.time.LocalDate.parse(d).isAfter(java.time.LocalDate.now())) throw new RuntimeException(); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", "Give the posting date as yyyy-mm-dd, not in the future. Leave it empty to post today."); } }
            else p.put("date", java.time.LocalDate.now().toString());
            String adj = p.get("adjustmentId");
            Map<String, Object> cand = pay.correctionCandidates(c).stream().filter(m -> String.valueOf(m.get("adjustmentId")).equals(adj)).findFirst().orElseThrow(() -> HrException.conflict("NOT_A_CANDIDATE", "That settlement line isn't one posted before the fix, or it was already corrected."));
            if (Boolean.TRUE.equals(cand.get("corrected"))) throw HrException.conflict("ALREADY_CORRECTED", "That line was already corrected.");
            ch.setEmployeeId(String.valueOf(cand.get("employeeId"))); ch.setSlotKey(c.org() + ":correction:" + adj);
            return ch;
        }
        PayLoan l = pay.loanOf(c.org(), t(b.get("loanId"))); ch.setLoanId(l.getId()); ch.setEmployeeId(l.getEmployeeId());
        if (pay.ownPayRuleOn(c.org()) && l.getEmployeeId().equals(c.employeeId())) throw HrException.forbidden("You can't request a change to your own loan while approval is on.");
        ch.setSlotKey(c.org() + ":loan:" + l.getId());
        if ("REVERSE_PAYOUT".equals(kind)) {
            if (l.getPayoutEntryId() == null) throw HrException.conflict("NO_PAYOUT", "No payout is recorded for this loan.");
            p.put("date", java.time.LocalDate.now().toString());
            return ch;
        }
        boolean interest = l.getAnnualRatePercent() != null && l.getAnnualRatePercent().signum() > 0;
        if ("PART_PAYMENT".equals(kind)) {
            if (interest && !pay.loanInterestSignedOff(c.org())) throw HrException.conflict("ACCOUNTANT_SIGNOFF_MISSING", "An accountant has to confirm the loan interest basis (payroll settings, loan interest sign-off) before a part-repayment changes a loan that carries interest.");
            String d = p.getOrDefault("date", ""); try { if (java.time.LocalDate.parse(d).isAfter(java.time.LocalDate.now())) throw new RuntimeException(); } catch (RuntimeException e) { throw HrException.invalid("INVALID_DATE", "Give the date the money came in (yyyy-mm-dd, not in the future)."); }
            if (p.get("accountId") == null || p.get("accountId").isEmpty()) throw HrException.invalid("ACCOUNT_UNKNOWN", "Choose the bank or cash account the money came into.");
            if (!p.getOrDefault("allocation", "PRINCIPAL").equals("PRINCIPAL")) throw HrException.invalid("ALLOCATION_UNSUPPORTED", "Part-payments are applied to principal. Applying them to interest first needs a day-count convention in the loan agreement that this system doesn't assume.");
        }
        if ("RESCHEDULE".equals(kind) && Boolean.parseBoolean(p.getOrDefault("accrueInterest", "false")) && interest && !pay.loanInterestSignedOff(c.org()))
            throw HrException.conflict("ACCOUNTANT_SIGNOFF_MISSING", "An accountant has to confirm the loan interest basis before interest is charged on a deferred month.");
        ch.setPlan(toPlan(pay.planLoanChange(c.org(), l, kind, p)));
        return ch;
    }

    public Map<String, Object> preview(HrContext.Ctx c, Map<String, Object> b) { return view(draft(c, b)); }

    private String versionOf(PayLoanChange ch) {
        List<String> parts = new ArrayList<>(List.of(ch.getKind(), String.valueOf(ch.getParams())));
        if (ch.getLoanId() != null) {
            PayLoan l = mongo.findOne(Query.query(Criteria.where("_id").is(ch.getLoanId())), PayLoan.class);
            if (l != null) parts.add(l.getStatus() + "|" + l.getPayoutEntryId() + "|" + l.getPayoutVersion());
            for (PayLoanInstalment i : mongo.find(Query.query(Criteria.where("loanId").is(ch.getLoanId())).with(Sort.by("month")), PayLoanInstalment.class)) parts.add(i.getMonth() + "|" + i.getStatus() + "|" + i.getAmount() + "|" + i.getPrincipalPart() + "|" + i.getInterestPart());
        } else parts.add(String.valueOf(mongo.exists(Query.query(org(ch.getOrganizationId()).and("kind").is("CORRECTION").and("status").is("APPLIED").and("params.adjustmentId").is(ch.getParams().get("adjustmentId"))), PayLoanChange.class)));
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(String.join(";", parts).getBytes(java.nio.charset.StandardCharsets.UTF_8))); } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public Map<String, Object> request(HrContext.Ctx c, Map<String, Object> b) {
        PayLoanChange ch = draft(c, b);
        HrEmployee e = mongo.findOne(Query.query(org(c.org()).and("_id").is(ch.getEmployeeId())), HrEmployee.class);
        String me = c.email().toLowerCase(Locale.ROOT), self = e == null || e.getWorkEmail() == null ? "" : e.getWorkEmail().toLowerCase(Locale.ROOT);
        List<String> admins = new ArrayList<>(); for (String a : hub.admins(c.org())) if (!a.equals(me) && !a.equals(self)) admins.add(a);
        if (admins.isEmpty()) throw HrException.conflict("NO_APPROVER", "A loan change needs a second payroll administrator, other than you and the borrower.");
        ch.setStatus("SUBMITTING"); ch.setVersion(versionOf(ch));
        try { mongo.insert(ch); } catch (DuplicateKeyException ex) { throw HrException.conflict("ALREADY_REQUESTED", "There is already a change waiting for this loan. Cancel it first."); }
        try {
            ApprovalHub.Spec s = new ApprovalHub.Spec();
            s.org = c.org(); s.module = "LOAN_CHANGE"; s.type = "LOAN_" + ch.getKind(); s.sourceId = ch.getId(); s.version = ch.getVersion(); s.requestedBy = c.email();
            s.title = switch (ch.getKind()) { case "RESCHEDULE" -> "Move a repayment"; case "PART_PAYMENT" -> "Part-repayment"; case "REVERSE_PAYOUT" -> "Reverse the recorded payout"; default -> "Correct an earlier settlement posting"; } + (e == null ? "" : " for " + (e.getFirstName() + " " + e.getLastName()).trim());
            s.summary.add(Map.of("label", "Reason", "value", ch.getReason()));
            for (Map.Entry<String, String> en : ch.getParams().entrySet()) s.summary.add(Map.of("label", en.getKey(), "value", en.getValue()));
            for (PayLoanChange.Plan p : ch.getPlan()) s.summary.add(Map.of("label", "Repayment " + p.getMonth(), "value", p.getAmount() + " (principal " + p.getPrincipal() + ", interest " + p.getInterest() + ")"));
            if ("REVERSE_PAYOUT".equals(ch.getKind())) s.summary.add(Map.of("label", "Effect", "value", "A linked contra entry is posted today; the original entry stays as it is."));
            if ("CORRECTION".equals(ch.getKind())) s.summary.add(Map.of("label", "Effect", "value", "A correcting entry moves the amount out of deductions payable. Nothing posted earlier is edited."));
            s.stages.add(new ApprovalHub.StageSpec("Second payroll administrator", "ANY", admins));
            ApprovalCase made = hub.create(s);
            mongo.updateFirst(Query.query(Criteria.where("_id").is(ch.getId()).and("status").is("SUBMITTING")), new Update().set("status", "PENDING_APPROVAL").set("approvalId", made.getId()), PayLoanChange.class);
        } catch (RuntimeException ex) { mongo.remove(Query.query(Criteria.where("_id").is(ch.getId()).and("status").is("SUBMITTING")), PayLoanChange.class); throw ex; }
        return view(load(c.org(), ch.getId()));
    }

    public List<Map<String, Object>> list(HrContext.Ctx c) {
        pay.requireAdminAccess(c);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PayLoanChange x : mongo.find(Query.query(org(c.org())).with(Sort.by(Sort.Direction.DESC, "requestedAt")).limit(200), PayLoanChange.class)) out.add(view(x));
        return out;
    }

    public Map<String, Object> cancel(HrContext.Ctx c, String id) {
        pay.requireAdminAccess(c);
        PayLoanChange ch = load(c.org(), id);
        if (!ch.getRequestedBy().equalsIgnoreCase(c.email()) && !c.workspaceAdmin()) throw HrException.forbidden("Only the person who asked can cancel it.");
        if (!"PENDING_APPROVAL".equals(ch.getStatus())) throw HrException.conflict("NOT_PENDING", "Only a waiting change can be cancelled.");
        if (ch.getApprovalId() != null) hub.cancel(c.org(), c.email(), ch.getApprovalId(), "Cancelled by the requester");
        mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is("PENDING_APPROVAL")), new Update().set("status", "CANCELLED").unset("slotKey"), PayLoanChange.class);
        return view(load(c.org(), id));
    }

    public Map<String, Object> retry(HrContext.Ctx c, String id) {
        pay.requireAdminAccess(c);
        PayLoanChange ch = load(c.org(), id);
        if (!"APPLYING".equals(ch.getStatus())) throw HrException.conflict("NOT_APPLYING", "Only an approved change that didn't finish can be retried.");
        apply(ch);
        return view(load(c.org(), id));
    }

    @Override public String currentVersion(ApprovalCase c) {
        PayLoanChange ch = mongo.findOne(Query.query(Criteria.where("_id").is(c.getSourceId())), PayLoanChange.class);
        if (ch == null) return "GONE";
        return "PENDING_APPROVAL".equals(ch.getStatus()) || "SUBMITTING".equals(ch.getStatus()) ? versionOf(ch) : ch.getVersion();
    }

    @Override public void onApproved(ApprovalCase c) {
        PayLoanChange ch = mongo.findAndModify(Query.query(Criteria.where("_id").is(c.getSourceId()).and("status").is("PENDING_APPROVAL")), new Update().set("status", "APPLYING").set("decidedNote", "Approved"), FindAndModifyOptions.options().returnNew(true), PayLoanChange.class);
        if (ch != null) apply(ch);
    }
    @Override public void onRejected(ApprovalCase c) { close(c.getSourceId(), "REJECTED", "Rejected"); }
    @Override public void onClosedWithoutDecision(ApprovalCase c, String why) { close(c.getSourceId(), "STALE", why); }
    private void close(String id, String status, String note) { mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("status").is("PENDING_APPROVAL")), new Update().set("status", status).set("decidedNote", note).unset("slotKey"), PayLoanChange.class); }

    private void apply(PayLoanChange ch) {
        try {
            if ("CORRECTION".equals(ch.getKind())) pay.postCorrection(ch.getOrganizationId(), ch.getId(), ch.getRequestedBy(), ch.getParams().get("adjustmentId"), ch.getParams().get("date"));
            else if ("REVERSE_PAYOUT".equals(ch.getKind())) pay.reverseLoanPayout(ch.getOrganizationId(), ch.getId(), ch.getRequestedBy(), ch.getLoanId(), ch.getParams().get("date"));
            else pay.applyLoanChange(ch.getOrganizationId(), ch.getId(), ch.getRequestedBy(), pay.loanOf(ch.getOrganizationId(), ch.getLoanId()), ch.getKind(), ch.getParams(), fromPlan(ch.getPlan()));
            mongo.updateFirst(Query.query(Criteria.where("_id").is(ch.getId())), new Update().set("status", "APPLIED").unset("applyError").unset("slotKey"), PayLoanChange.class);
        } catch (RuntimeException ex) {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(ch.getId())), new Update().set("applyError", ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage()), PayLoanChange.class);
        }
    }

    public List<Map<String, Object>> corrections(HrContext.Ctx c) { return pay.correctionCandidates(c); }
    public Map<String, Object> signOff(HrContext.Ctx c, Map<String, Object> b) { return pay.signOffLoanInterest(c, b); }
    public Map<String, Object> signOffCorrections(HrContext.Ctx c, Map<String, Object> b) { return pay.signOffCorrections(c, b); }
}
