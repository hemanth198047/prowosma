package com.prowosma.backend.accounting.web;

import com.prowosma.backend.accounting.app.*;
import com.prowosma.backend.accounting.core.*;
import com.prowosma.backend.accounting.model.*;
import com.prowosma.backend.config.WorkspaceContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.*;

/**
 * REST API of native accounting, under /api/accounting. The workspace comes from the session; request bodies never carry it.
 * Errors leave as {code, message, ...detail} with a status a client can act on (400 invalid, 403 not allowed, 404 not found, 409 conflict).
 * There is deliberately no PUT or DELETE for journal entries: posted entries are immutable.
 */
@RestController
@RequestMapping("/api/accounting")
public class AccountingController {
    private final AccContext context;
    private final AccFeature feature;
    private final WorkspaceContext workspace;
    private final AccChart chart;
    private final AccPeriods periods;
    private final AccJournals journals;
    private final AccReports reports;
    private final AccBalances balances;
    private final AccDrafts drafts;
    private final AccReceivables receivables;
    private final AccPayables payables;
    private final AccNotes notes;
    private final AccTax tax;
    private final AccReconciliations recs;
    private final AccStatements statements;
    private final AccScheduledReversals reversals;
    private final AccForeignCurrency fx;
    private final AccExport exporter;

    public AccountingController(AccContext context, AccFeature feature, WorkspaceContext workspace, AccChart chart, AccPeriods periods, AccJournals journals, AccReports reports, AccBalances balances, AccDrafts drafts, AccReceivables receivables, AccPayables payables, AccNotes notes, AccTax tax, AccReconciliations recs, AccScheduledReversals reversals, AccStatements statements, AccForeignCurrency fx, AccExport exporter) { this.balances = balances; this.statements = statements;
        this.fx = fx; this.exporter = exporter;
        this.context = context; this.feature = feature; this.workspace = workspace; this.chart = chart; this.periods = periods; this.journals = journals; this.reports = reports; this.drafts = drafts; this.receivables = receivables; this.payables = payables; this.notes = notes; this.tax = tax; this.recs = recs; this.reversals = reversals;
    }

    private AccContext.Ctx ctx(Authentication auth) {
        if (auth == null) throw new AccException(HttpStatus.UNAUTHORIZED, "SIGN_IN", "Please sign in again.");
        return context.of(auth.getName());
    }

    /** Never 404s, so the app can decide whether to show the Accounting menu item. */
    @GetMapping("/status")
    public Map<String, Object> status(Authentication auth) {
        Map<String, Object> out = new LinkedHashMap<>();
        boolean on = feature.isOn(workspace.getWorkspaceId());
        out.put("enabled", on);
        if (on && auth != null) {
            try { AccContext.Ctx c = context.of(auth.getName()); out.put("role", c.role().name()); out.put("allowed", true); }
            catch (AccException e) { out.put("allowed", false); out.put("reason", e.getMessage()); }
        }
        return out;
    }

    @GetMapping("/me")
    public Map<String, Object> me(Authentication auth) {
        AccContext.Ctx c = ctx(auth);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("email", c.email()); out.put("role", c.role().name());
        out.put("can", c.role().actions().stream().map(Enum::name).sorted().toList());
        return out;
    }

    // ── chart of accounts ──
    @GetMapping("/accounts") public List<AccAccount> accounts(Authentication a, @RequestParam(defaultValue = "false") boolean includeInactive) { return chart.list(ctx(a), includeInactive); }
    @GetMapping("/accounts/{id}") public AccAccount account(Authentication a, @PathVariable String id) { return chart.get(ctx(a), id); }
    @PostMapping("/accounts") public ResponseEntity<AccAccount> createAccount(Authentication a, @RequestBody Map<String, Object> b) { return ResponseEntity.status(HttpStatus.CREATED).body(chart.create(ctx(a), b)); }
    @PutMapping("/accounts/{id}") public AccAccount updateAccount(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return chart.update(ctx(a), id, b); }
    @PostMapping("/accounts/seed-default") public ResponseEntity<List<AccAccount>> seed(Authentication a) { return ResponseEntity.status(HttpStatus.CREATED).body(chart.seedDefault(ctx(a))); }

    // ── fiscal years, lock date, currency ──
    @GetMapping("/fiscal-years") public List<AccFiscalYear> years(Authentication a) { return periods.years(ctx(a)); }
    @PostMapping("/fiscal-years")
    public ResponseEntity<AccFiscalYear> createYear(Authentication a, @RequestBody Map<String, Object> b) {
        return ResponseEntity.status(HttpStatus.CREATED).body(periods.createYear(ctx(a), str(b.get("name")), str(b.get("startDate")), str(b.get("endDate"))));
    }
    @PutMapping("/fiscal-years/{id}/status") public AccFiscalYear yearStatus(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return periods.setYearStatus(ctx(a), id, str(b.get("status"))); }
    @PostMapping("/fiscal-years/{id}/close")
    public AccFiscalYear closeYear(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) { return journals.closeYear(ctx(a), id, str(b.get("closingAccountId"))); }
    @PostMapping("/fiscal-years/{id}/reopen")
    public AccFiscalYear reopenYear(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return journals.reopenYear(ctx(a), id, b == null ? null : str(b.get("memo"))); }
    @GetMapping("/settings") public AccSettings settings(Authentication a) { return periods.settings(ctx(a)); }
    @PutMapping("/settings/lock-date") public AccSettings lockDate(Authentication a, @RequestBody Map<String, Object> b) { return periods.setLockDate(ctx(a), str(b.get("lockDate"))); }
    @PutMapping("/settings/currency") public AccSettings currency(Authentication a, @RequestBody Map<String, Object> b) { return periods.setCurrency(ctx(a), str(b.get("currency"))); }

    // ── who may do what ──
    @GetMapping("/members") public List<AccMemberRole> members(Authentication a) { return periods.memberRoles(ctx(a)); }
    @PutMapping("/members") public Map<String, Object> setMember(Authentication a, @RequestBody Map<String, Object> b) { periods.setMemberRole(ctx(a), str(b.get("email")), str(b.get("role"))); return Map.of("ok", true); }

    // ── journal entries (no update, no delete) ──
    public record LineBody(String accountId, BigDecimal debit, BigDecimal credit, String description) {}
    public record PostBody(String date, String memo, String reference, String idempotencyKey, List<LineBody> lines) {}
    public record ReverseBody(String date, String memo) {}

    @GetMapping("/journals")
    public AccJournals.Page list(Authentication a, @RequestParam(required = false) String from, @RequestParam(required = false) String to, @RequestParam(required = false) String accountId,
                                 @RequestParam(required = false) String q, @RequestParam(required = false) String kind, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return journals.list(ctx(a), from, to, accountId, q, kind, page, size);
    }
    @GetMapping("/journals/{id}") public AccJournals.Row journal(Authentication a, @PathVariable String id) { return journals.get(ctx(a), id); }

    @PostMapping("/journals")
    public ResponseEntity<AccJournalEntry> post(Authentication a, @RequestBody PostBody b, @RequestHeader(value = "Idempotency-Key", required = false) String headerKey) {
        List<JournalRules.LineIn> lines = new ArrayList<>();
        if (b.lines() != null) for (LineBody l : b.lines()) lines.add(l == null ? null : new JournalRules.LineIn(l.accountId(), l.debit(), l.credit(), l.description()));
        String key = headerKey != null && !headerKey.isBlank() ? headerKey : b.idempotencyKey();
        return ResponseEntity.status(HttpStatus.CREATED).body(journals.post(ctx(a), b.date(), b.memo(), b.reference(), key, lines));
    }

    // ── foreign currency (ACC-011, journal level) ──
    public record RateBody(String currency, String date, BigDecimal rate, String source) {}
    public record ForeignPostBody(String currency, String date, String memo, String reference, String idempotencyKey, List<LineBody> lines) {}
    public record RevalueBody(String currency, String asOf, String unrealisedAccountId, String realisedAccountId, String reverseOn) {}

    @GetMapping("/exchange-rates") public List<com.prowosma.backend.accounting.model.AccExchangeRate> rates(Authentication a, @RequestParam(required = false) String currency) { return fx.rates(ctx(a), currency); }
    @PostMapping("/exchange-rates") public ResponseEntity<com.prowosma.backend.accounting.model.AccExchangeRate> setRate(Authentication a, @RequestBody RateBody b) {
        return ResponseEntity.status(HttpStatus.CREATED).body(fx.setRate(ctx(a), b.currency(), b.date(), b.rate(), b.source()));
    }
    public record RateImportBody(String csv, String source) {}
    @PostMapping("/exchange-rates/import") public AccForeignCurrency.ImportResult importRates(Authentication a, @RequestBody RateImportBody b) { return fx.importRates(ctx(a), b.csv(), b.source()); }
    @PostMapping("/journals/foreign")
    public ResponseEntity<AccJournalEntry> postForeign(Authentication a, @RequestBody ForeignPostBody b, @RequestHeader(value = "Idempotency-Key", required = false) String headerKey) {
        List<JournalRules.LineIn> lines = new ArrayList<>();
        if (b.lines() != null) for (LineBody l : b.lines()) lines.add(l == null ? null : new JournalRules.LineIn(l.accountId(), l.debit(), l.credit(), l.description()));
        String key = headerKey != null && !headerKey.isBlank() ? headerKey : b.idempotencyKey();
        return ResponseEntity.status(HttpStatus.CREATED).body(fx.post(ctx(a), b.currency(), b.date(), b.memo(), b.reference(), key, lines));
    }
    @PostMapping("/fx/revalue") public AccForeignCurrency.Revaluation revalue(Authentication a, @RequestBody RevalueBody b) {
        return fx.revalue(ctx(a), b.currency(), b.asOf(), b.unrealisedAccountId(), b.realisedAccountId(), b.reverseOn());
    }

    // ── draft journals (maker-checker) ──
    private static List<JournalRules.LineIn> lineIns(List<LineBody> in) {
        List<JournalRules.LineIn> lines = new ArrayList<>();
        if (in != null) for (LineBody l : in) lines.add(l == null ? null : new JournalRules.LineIn(l.accountId(), l.debit(), l.credit(), l.description()));
        return lines;
    }
    public record DraftBody(String date, String memo, String reference, List<LineBody> lines) {}
    public record ReasonBody(String reason) {}
    @GetMapping("/drafts") public List<AccDraft> listDrafts(Authentication a, @RequestParam(required = false) String status) { return drafts.list(ctx(a), status); }
    @GetMapping("/drafts/{id}") public AccDraft draft(Authentication a, @PathVariable String id) { return drafts.get(ctx(a), id); }
    @PostMapping("/drafts") public ResponseEntity<AccDraft> createDraft(Authentication a, @RequestBody DraftBody b) { return ResponseEntity.status(HttpStatus.CREATED).body(drafts.create(ctx(a), b.date(), b.memo(), b.reference(), lineIns(b.lines()))); }
    @PutMapping("/drafts/{id}") public AccDraft updateDraft(Authentication a, @PathVariable String id, @RequestBody DraftBody b) { return drafts.update(ctx(a), id, b.date(), b.memo(), b.reference(), lineIns(b.lines())); }
    @DeleteMapping("/drafts/{id}") public ResponseEntity<Void> discardDraft(Authentication a, @PathVariable String id) { drafts.discard(ctx(a), id); return ResponseEntity.noContent().build(); }
    @PostMapping("/drafts/{id}/submit") public AccDraft submitDraft(Authentication a, @PathVariable String id) { return drafts.submit(ctx(a), id); }
    @PostMapping("/drafts/{id}/approve") public AccDraft approveDraft(Authentication a, @PathVariable String id) { return drafts.approve(ctx(a), id); }
    @PostMapping("/drafts/{id}/reject") public AccDraft rejectDraft(Authentication a, @PathVariable String id, @RequestBody ReasonBody b) { return drafts.reject(ctx(a), id, b.reason()); }
    @PutMapping("/settings/self-approval") public AccSettings selfApproval(Authentication a, @RequestBody Map<String, Object> b) { return periods.setSelfApproval(ctx(a), Boolean.parseBoolean(str(b.get("allowed")))); }

    // ── receivables ──
    public record PartyBody(String name, String email, String taxId, Integer termsDays, Boolean active) {}
    public record InvLine(String description, BigDecimal quantity, BigDecimal unitPrice, String accountId, String taxCodeId) {}
    public record InvoiceBody(String partyId, String issueDate, String dueDate, String memo, List<InvLine> lines, String currency) {}
    public record ReceiptBody(String date, BigDecimal amount, String bankAccountId, String reference, BigDecimal baseAmount, String gainLossAccountId) {}
    private static List<AccReceivables.LineIn> invLines(List<InvLine> in) {
        List<AccReceivables.LineIn> out = new ArrayList<>();
        if (in != null) for (InvLine l : in) out.add(l == null ? null : new AccReceivables.LineIn(l.description(), l.quantity(), l.unitPrice(), l.accountId(), l.taxCodeId()));
        return out;
    }
    @GetMapping("/customers") public List<AccParty> customers(Authentication a, @RequestParam(defaultValue = "false") boolean includeInactive) { return receivables.parties(ctx(a), includeInactive); }
    @PostMapping("/customers") public ResponseEntity<AccParty> createCustomer(Authentication a, @RequestBody PartyBody b) { return ResponseEntity.status(HttpStatus.CREATED).body(receivables.createParty(ctx(a), b.name(), b.email(), b.taxId(), b.termsDays())); }
    @PutMapping("/customers/{id}") public AccParty updateCustomer(Authentication a, @PathVariable String id, @RequestBody PartyBody b) { return receivables.updateParty(ctx(a), id, b.name(), b.email(), b.taxId(), b.termsDays(), b.active()); }
    @GetMapping("/invoices") public List<AccReceivables.InvoiceView> invoices(Authentication a, @RequestParam(required = false) String status, @RequestParam(required = false) String partyId) { return receivables.invoices(ctx(a), status, partyId); }
    @GetMapping("/invoices/{id}") public AccReceivables.InvoiceView invoice(Authentication a, @PathVariable String id) { return receivables.invoiceView(ctx(a), id); }
    @PostMapping("/invoices") public ResponseEntity<AccInvoice> createInvoice(Authentication a, @RequestBody InvoiceBody b) { return ResponseEntity.status(HttpStatus.CREATED).body(receivables.createDraft(ctx(a), b.partyId(), b.issueDate(), b.dueDate(), b.memo(), invLines(b.lines()), b.currency())); }
    @PutMapping("/invoices/{id}") public AccInvoice updateInvoice(Authentication a, @PathVariable String id, @RequestBody InvoiceBody b) { return receivables.updateDraft(ctx(a), id, b.partyId(), b.issueDate(), b.dueDate(), b.memo(), invLines(b.lines()), b.currency()); }
    @DeleteMapping("/invoices/{id}") public ResponseEntity<Void> discardInvoice(Authentication a, @PathVariable String id) { receivables.discardDraft(ctx(a), id); return ResponseEntity.noContent().build(); }
    @PostMapping("/invoices/{id}/issue") public AccReceivables.InvoiceView issueInvoice(Authentication a, @PathVariable String id) { return receivables.issue(ctx(a), id); }
    @PostMapping("/invoices/{id}/void") public AccReceivables.InvoiceView voidInvoice(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return receivables.voidInvoice(ctx(a), id, b == null ? null : str(b.get("date"))); }
    @PostMapping("/invoices/{id}/receipts") public ResponseEntity<AccReceivables.InvoiceView> receipt(Authentication a, @PathVariable String id, @RequestBody ReceiptBody b, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ResponseEntity.status(HttpStatus.CREATED).body(receivables.receive(ctx(a), id, b.date(), b.amount(), b.bankAccountId(), b.reference(), key, b.baseAmount(), b.gainLossAccountId())); }
    @GetMapping("/reports/receivables-ageing") public AccReceivables.Ageing ageing(Authentication a, @RequestParam(required = false) String asOf) { return receivables.ageing(ctx(a), asOf); }
    @PutMapping("/settings/receivables-account") public AccSettings receivablesAccount(Authentication a, @RequestBody Map<String, Object> b) { return periods.setReceivablesAccount(ctx(a), str(b.get("accountId"))); }

    // ── scheduled reversals ──
    @GetMapping("/scheduled-reversals") public List<AccScheduledReversal> scheduledReversals(Authentication a, @RequestParam(required = false) String status) { return reversals.list(ctx(a), status); }
    @PostMapping("/journals/{id}/schedule-reversal") public ResponseEntity<AccScheduledReversal> scheduleReversal(Authentication a, @PathVariable String id, @RequestBody Map<String, Object> b) {
        return ResponseEntity.status(HttpStatus.CREATED).body(reversals.schedule(ctx(a), id, str(b.get("date")))); }
    @DeleteMapping("/scheduled-reversals/{id}") public AccScheduledReversal cancelScheduledReversal(Authentication a, @PathVariable String id) { return reversals.cancel(ctx(a), id); }
    @PostMapping("/scheduled-reversals/run") public AccScheduledReversals.RunResult runScheduledReversals(Authentication a) { return reversals.runDue(ctx(a), java.time.LocalDate.now()); }

    // ── bank reconciliation ──
    public record ReconcileBody(String statementDate, BigDecimal statementBalance, List<AccReconciliations.LineRef> lines) {}
    @GetMapping("/reconciliation/{accountId}/candidates") public AccReconciliations.Candidates reconCandidates(Authentication a, @PathVariable String accountId, @RequestParam String statementDate) { return recs.candidates(ctx(a), accountId, statementDate); }
    @GetMapping("/reconciliation/{accountId}") public List<AccReconciliation> reconHistory(Authentication a, @PathVariable String accountId) { return recs.history(ctx(a), accountId); }
    @PostMapping("/reconciliation/{accountId}") public ResponseEntity<AccReconciliation> reconcile(Authentication a, @PathVariable String accountId, @RequestBody ReconcileBody b) {
        return ResponseEntity.status(HttpStatus.CREATED).body(recs.complete(ctx(a), accountId, b.statementDate(), b.statementBalance(), b.lines())); }
    public record StatementBody(String csv) {}
    @PostMapping("/statements/{accountId}") public AccStatements.ImportResult importStatement(Authentication a, @PathVariable String accountId, @RequestBody StatementBody b) { return statements.importCsv(ctx(a), accountId, b.csv()); }
    @GetMapping("/statements/{accountId}") public List<AccStatements.Row> statementLines(Authentication a, @PathVariable String accountId, @RequestParam String upTo) { return statements.lines(ctx(a), accountId, upTo); }
    @DeleteMapping("/statements/line/{id}") public Map<String, Object> removeStatementLine(Authentication a, @PathVariable String id) { statements.remove(ctx(a), id); return Map.of("ok", true); }
    @PostMapping("/reconciliation/undo/{id}") public AccReconciliation undoReconciliation(Authentication a, @PathVariable String id) { return recs.undo(ctx(a), id); }

    // ── tax ──
    public record TaxBody(String name, String kind, BigDecimal rate, String accountId, Boolean active) {}
    @GetMapping("/tax-codes") public List<AccTaxCode> taxCodes(Authentication a, @RequestParam(defaultValue = "false") boolean includeInactive) { return tax.list(ctx(a), includeInactive); }
    @PostMapping("/tax-codes") public ResponseEntity<AccTaxCode> createTaxCode(Authentication a, @RequestBody TaxBody b) { return ResponseEntity.status(HttpStatus.CREATED).body(tax.create(ctx(a), b.name(), b.kind(), b.rate(), b.accountId())); }
    @PutMapping("/tax-codes/{id}") public AccTaxCode updateTaxCode(Authentication a, @PathVariable String id, @RequestBody TaxBody b) { return tax.setActive(ctx(a), id, b.active() == null || b.active()); }
    @GetMapping("/reports/cash-flow") public AccReports.CashFlow cashFlow(Authentication a, @RequestParam(required = false) String from, @RequestParam(required = false) String to) { return reports.cashFlow(ctx(a), from, to); }
    @PutMapping("/settings/cash-accounts") public AccSettings cashAccounts(Authentication a, @RequestBody Map<String, Object> b) {
        List<String> ids = new ArrayList<>();
        if (b.get("accountIds") instanceof List<?> l) for (Object o : l) ids.add(o == null ? null : o.toString());
        return periods.setCashAccounts(ctx(a), ids); }
    @PutMapping("/settings/cash-flow-classes") public AccSettings cashFlowClasses(Authentication a, @RequestBody Map<String, Object> b) {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        if (b.get("classes") instanceof Map<?, ?> mm) for (Map.Entry<?, ?> e : mm.entrySet()) m.put(e.getKey() == null ? null : e.getKey().toString(), e.getValue() == null ? null : e.getValue().toString());
        return periods.setCashFlowClasses(ctx(a), m); }
    @GetMapping("/reports/tax-summary") public AccTax.Summary taxSummary(Authentication a, @RequestParam String from, @RequestParam String to) { return tax.summary(ctx(a), from, to); }

    // ── credit and debit notes ──
    public record NoteBody(String date, BigDecimal amount, String accountId, String taxCodeId, String reason) {}
    @GetMapping("/invoices/{id}/credit-notes") public List<AccNote> creditNotes(Authentication a, @PathVariable String id) { return notes.list(ctx(a), "SALES", id); }
    @PostMapping("/invoices/{id}/credit-notes") public ResponseEntity<AccNote> creditNote(Authentication a, @PathVariable String id, @RequestBody NoteBody b, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ResponseEntity.status(HttpStatus.CREATED).body(notes.create(ctx(a), "SALES", id, b.date(), b.amount(), b.accountId(), b.taxCodeId(), b.reason(), key)); }
    @GetMapping("/bills/{id}/debit-notes") public List<AccNote> debitNotes(Authentication a, @PathVariable String id) { return notes.list(ctx(a), "PURCHASE", id); }
    @PostMapping("/bills/{id}/debit-notes") public ResponseEntity<AccNote> debitNote(Authentication a, @PathVariable String id, @RequestBody NoteBody b, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ResponseEntity.status(HttpStatus.CREATED).body(notes.create(ctx(a), "PURCHASE", id, b.date(), b.amount(), b.accountId(), b.taxCodeId(), b.reason(), key)); }

    // ── payables ──
    public record BillBody(String partyId, String supplierRef, String issueDate, String dueDate, String memo, List<InvLine> lines, String currency) {}
    public record PaymentBody(String date, BigDecimal amount, String bankAccountId, String reference, BigDecimal baseAmount, String gainLossAccountId) {}
    private static List<AccPayables.LineIn> billLines(List<InvLine> in) {
        List<AccPayables.LineIn> out = new ArrayList<>();
        if (in != null) for (InvLine l : in) out.add(l == null ? null : new AccPayables.LineIn(l.description(), l.quantity(), l.unitPrice(), l.accountId(), l.taxCodeId()));
        return out;
    }
    @GetMapping("/vendors") public List<AccVendor> vendors(Authentication a, @RequestParam(defaultValue = "false") boolean includeInactive) { return payables.vendors(ctx(a), includeInactive); }
    @PostMapping("/vendors") public ResponseEntity<AccVendor> createVendor(Authentication a, @RequestBody PartyBody b) { return ResponseEntity.status(HttpStatus.CREATED).body(payables.createVendor(ctx(a), b.name(), b.email(), b.taxId(), b.termsDays())); }
    @PutMapping("/vendors/{id}") public AccVendor updateVendor(Authentication a, @PathVariable String id, @RequestBody PartyBody b) { return payables.updateVendor(ctx(a), id, b.name(), b.email(), b.taxId(), b.termsDays(), b.active()); }
    @GetMapping("/bills") public List<AccPayables.BillView> bills(Authentication a, @RequestParam(required = false) String status, @RequestParam(required = false) String partyId) { return payables.bills(ctx(a), status, partyId); }
    @GetMapping("/bills/{id}") public AccPayables.BillView bill(Authentication a, @PathVariable String id) { return payables.billView(ctx(a), id); }
    @PostMapping("/bills") public ResponseEntity<AccBill> createBill(Authentication a, @RequestBody BillBody b) { return ResponseEntity.status(HttpStatus.CREATED).body(payables.createDraft(ctx(a), b.partyId(), b.supplierRef(), b.issueDate(), b.dueDate(), b.memo(), billLines(b.lines()), b.currency())); }
    @PutMapping("/bills/{id}") public AccBill updateBill(Authentication a, @PathVariable String id, @RequestBody BillBody b) { return payables.updateDraft(ctx(a), id, b.partyId(), b.supplierRef(), b.issueDate(), b.dueDate(), b.memo(), billLines(b.lines()), b.currency()); }
    @DeleteMapping("/bills/{id}") public ResponseEntity<Void> discardBill(Authentication a, @PathVariable String id) { payables.discardDraft(ctx(a), id); return ResponseEntity.noContent().build(); }
    @PostMapping("/bills/{id}/post") public AccPayables.BillView postBill(Authentication a, @PathVariable String id) { return payables.issue(ctx(a), id); }
    @PostMapping("/bills/{id}/void") public AccPayables.BillView voidBill(Authentication a, @PathVariable String id, @RequestBody(required = false) Map<String, Object> b) { return payables.voidBill(ctx(a), id, b == null ? null : str(b.get("date"))); }
    @PostMapping("/bills/{id}/payments") public ResponseEntity<AccPayables.BillView> payBill(Authentication a, @PathVariable String id, @RequestBody PaymentBody b, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ResponseEntity.status(HttpStatus.CREATED).body(payables.pay(ctx(a), id, b.date(), b.amount(), b.bankAccountId(), b.reference(), key, b.baseAmount(), b.gainLossAccountId())); }
    @GetMapping("/reports/receivables-by-currency") public AccReceivables.OpenByCurrency receivablesByCurrency(Authentication a, @RequestParam(required = false) String asOf) { return receivables.openByCurrency(ctx(a), asOf); }
    @GetMapping("/reports/payables-by-currency") public AccPayables.OpenByCurrency payablesByCurrency(Authentication a, @RequestParam(required = false) String asOf) { return payables.openByCurrency(ctx(a), asOf); }
    @GetMapping("/reports/payables-ageing") public AccPayables.Ageing payablesAgeing(Authentication a, @RequestParam(required = false) String asOf) { return payables.ageing(ctx(a), asOf); }
    @PutMapping("/settings/payables-account") public AccSettings payablesAccount(Authentication a, @RequestBody Map<String, Object> b) { return periods.setPayablesAccount(ctx(a), str(b.get("accountId"))); }

    @PostMapping("/journals/{id}/reverse")
    public ResponseEntity<AccJournalEntry> reverse(Authentication a, @PathVariable String id, @RequestBody ReverseBody b) { return ResponseEntity.status(HttpStatus.CREATED).body(journals.reverse(ctx(a), id, b.date(), b.memo())); }

    // ── reports ──
    @GetMapping("/reports/general-ledger")
    public AccReports.Ledger ledger(Authentication a, @RequestParam String accountId, @RequestParam(required = false) String from, @RequestParam(required = false) String to, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "1000") int size) { return reports.generalLedger(ctx(a), accountId, from, to, page, size); }
    @GetMapping("/reports/period-balances") public Map<String, Object> periodBalances(Authentication a) { return balances.status(ctx(a)); }
    @PostMapping("/reports/period-balances/rebuild") public Map<String, Object> rebuildBalances(Authentication a) { return balances.rebuild(ctx(a)); }
    @PostMapping("/reports/period-balances/verify") public Map<String, Object> verifyBalances(Authentication a) { return balances.verify(ctx(a)); }
    @GetMapping("/reports/trial-balance")
    public AccReports.TrialBalance trial(Authentication a, @RequestParam(required = false) String asOf, @RequestParam(defaultValue = "false") boolean includeZero) { return reports.trialBalance(ctx(a), asOf, includeZero); }

    @GetMapping("/reports/profit-and-loss")
    public AccReports.ProfitAndLoss pnl(Authentication a, @RequestParam(required = false) String from, @RequestParam(required = false) String to) { return reports.profitAndLoss(ctx(a), from, to); }
    @GetMapping("/reports/export")
    public ResponseEntity<byte[]> export(Authentication a, @RequestParam String report, @RequestParam String format, @RequestParam(required = false) String from, @RequestParam(required = false) String to, @RequestParam(required = false) String asOf) {
        AccExport.File f = exporter.export(ctx(a), report, format, from, to, asOf);
        return ResponseEntity.ok().header("Content-Type", f.contentType()).header("Content-Disposition", "attachment; filename=\"" + f.filename() + "\"").header("X-Content-Type-Options", "nosniff").header("Cache-Control", "private, no-store").body(f.bytes());
    }
    @GetMapping("/reports/budget-vs-actual")
    public Map<String, Object> budgetVsActual(Authentication a, @RequestParam int year) { return reports.budgetVsActual(ctx(a), year); }
    @GetMapping("/reports/balance-sheet")
    public AccReports.BalanceSheet balanceSheet(Authentication a, @RequestParam(required = false) String asOf) { return reports.balanceSheet(ctx(a), asOf); }

    @ExceptionHandler(AccException.class)
    public ResponseEntity<Map<String, Object>> handle(AccException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode()); body.put("message", e.getMessage()); body.putAll(e.getDetail());
        return ResponseEntity.status(e.getStatus()).body(body);
    }

    private static String str(Object o) { return o == null ? null : String.valueOf(o); }
}
