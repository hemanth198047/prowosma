# RESUME (checkpoint 2026-12-23, after B12)
Phase: batch build, code only. Just finished B8-B12 (files, chat extras, time and scheduling, automation, business overview). Next: B13 AI platform (Part 19).
New collections: file_folders, file_items, file_shares, chat_pins/saved/reads/scheduled/polls/votes/status, sch_hours/sheets/types/bookings/locks/resources, bi_thresholds, bi_snapshots, plus new fields on automations and channel_messages.
Open routes added (no login): /api/public/files/**, /api/public/booking/**.
Existing code changed: TaskService (time-log guard, automation events), AutomationService (trigger narrowing, hourly limit, CREATE_TASK), ChannelController (canSeeChannel), Channels.jsx (pin/save/make-task, polls), Automations.jsx (create-task action).
Tests: none run for B1-B12. Compile and vite build pass; nav config test passes.
Defects: KI-043 to KI-054. No PR to main until all features are done. B2 statutory waits for 'start statutory'.

# RESUME (checkpoint 2026-12-23)
Phase: batch build, code only. Module: just finished B7 procurement. Next batch: B8 (documents and knowledge).
Completed this stretch: B3c teams/recognition/headcount; B4 recruitment; B5 CRM support hours + bank statement CSV import; B6 inventory; B7 procurement. Clock-out bug fixed on main (auto clock-out off by default, JWT 30 days).
Pending: B2 statutory payroll (waits for user's 'start statutory'), ACC-011, B8-B31, then T1-T3 tests.
Last feature IDs: B7 / PRC-001. Next: B8.
Files: hr/model+app (teams, recognition, headcount), hr/recruit/*, crm SlaHours, accounting AccStatements, ops/*, inventory/*, procurement/*, frontend api/ops.js, pages/InventoryPage.jsx, ProcurementPage.jsx, hr/PeopleView, hr/RecruitingView, nav, AdminCenter flags.
DB changes: new collections hr_teams, hr_recognitions, hr_headcount_plans, rec_*, crm sla hours, acc statement lines, ops_roles, inv_*, prc_* (+indexes).
Tests: none run for B1-B7. Compile and vite build pass. Earlier attendance tests 32 passed, frontend 22 passed (bug-fix branch).
Defects: see KI-043 to KI-048. No PR to main until all features are done.
Immediate task: B8.

# RESUME
## NEW WAY OF WORKING (user, 2026-12-19): batches, code only, tests at the very end. See BATCH_PLAN.md.
- B1 DONE (code only, NOT TESTED): payroll calendar (pay day, paid-next-month; payment date on run, payslip, bank file), overtime (one-off), tax declarations (capture and verification), statutory rules framework (append-only data with official source and verified date; ruleFor refuses with RULE_MISSING; nothing seeded). Backend compiles; frontend `vite build` OK. No tests run or written for B1. The existing payroll tests were not rerun after B1; the bank file CSV gained a payment_date column and settings gained three fields.
- B3 DONE (code only, NOT TESTED): shifts and attendance (HrAttendanceService, models HrShift/HrShiftAssignment/HrAttendance/HrAttendanceFix), announcements and policies with per-version acknowledgment (HrAnnouncements), promotions and transfers (HrPromotions, uses HrService.update). Endpoints under /api/hr (shifts, employees/{id}/shift, attendance/*, announcements/*, employees/{id}/promotions). Frontend: AttendanceView, NewsView, PromotionsSection; tabs "Attendance" and "News and policies". New collections: hr_shifts, hr_shift_assignments, hr_attendance, hr_attendance_fixes, hr_announcements, hr_acknowledgments, hr_promotions (indexes in HrIndexes). Backend compiles, vite build OK, no tests run or written.
- Known B3 limits: HR-wide listings cap at 100 people in the shift picker; attendance does not feed payroll LOP yet; a policy scoped by department needs the department id typed in.
- 2026-12-23 BUG FIX on main (3348e5da, 78e8026a), merged here: people were clocked out automatically (attendance autoClockOutHours, default 16, settable 4 to 24) and signed out after 24 h (JWT_EXPIRATION_MS default). Now: limit 0 = never and is the default, a one-time startup reset sets every existing workspace to never (marker autoClockOutNever; an admin who sets a limit again keeps it), the sweep skips workspaces with 0, sign-in lasts 30 days by default. Attendance backend tests 32 passed (one existing test updated, one added), frontend attendance and clock widget tests 22 passed. NOT changed: project "Start working" timer still closes at 12 h (WorkSessionService.MAX_SESSION); a deployment that sets JWT_EXPIRATION_MS explicitly keeps its own value; admin Session timeout (idle minutes) setting is still honoured. A tracked symlink frontend/node_modules (points at a sandbox path) exists on main and was left alone.
- B3b DONE (code only, NOT TESTED): skills and certifications (HrSkills), confidential grievances (HrGrievances), workforce and attrition analytics (HrWorkforce); tabs "Concerns" and "Workforce"; SkillsSection on profiles. Collections hr_skills, hr_employee_skills, hr_grievances. Backend compiles, vite build OK.
- NEXT: B3c HR part 3 (then B2 only if the user says start statutory) (B2 statutory waits for the user's go-ahead to fetch official sources).

## PAYROLL: PAY-012 expense reimbursements done (2026-12-19)
- `PayClaim` (pay_claims); employee endpoints claims, my-claims, cancel; admin claims list/approve/reject/reopen; approval creates a reimbursement `PayAdjustment` (flag `reimbursement`), added to the payslip after deductions so percentage-of-gross deductions ignore it; claim becomes PAID when its month's run is approved (settleClaims, also re-run on post). Self-approval refused. UI: My claims tab (employees) and Expense claims waiting section (payroll admins).
- Tests: HrPayrollApiTest 16 (hand-worked: salary 10,000 + 1,200 claim -> gross 11,200, welfare 1% of 10,000 = 100.00, net 11,100.00), Payroll.test.jsx 23. Backend full 1,438 pass / 0 fail / 1 skipped; frontend 1,367 pass / 0 fail; build OK.
- Journal note (KI-042): reimbursements post to the salary expense account with gross; split them out in accounting if needed.
- Remaining PAY: PAY-003 calendars, PAY-010 overtime, PAY-017/018 declarations and rules framework, statutory PAY-020..027 (blocked until official sources are fetched and cited). Waiting on the user's yes to start the statutory fetch.

## PAYROLL: PAY-019 analytics done (2026-12-19)
- `HrPayroll.analytics` + GET /payroll/analytics?from&to; cost panel at the top of the Payroll tab. Tests: HrPayrollApiTest 14 (hand-worked two-month totals 129,900.00 gross / 9,339.00 deductions / 120,561.00 net, department split, unapproved month excluded), Payroll.test.jsx 21. Backend full 1,436 pass / 0 fail / 1 skipped; frontend 1,365 pass (JSON reporter, 0 failed); build OK.
- Remaining PAY: PAY-003 calendars, PAY-010 overtime, PAY-012 reimbursements, PAY-017/018 tax declarations and statutory-rules framework, PAY-020..027 statutory (BLOCKED until official sources are fetched and cited here this session).
- Tip: capture frontend failures with `npx vitest run --reporter=json --outputFile=/tmp/fe.json`.

## PAYROLL: PAY-013 full and final settlement done (2026-12-19)
- `PaySettlement` (pay_settlements, id org:employee = once only), HrPayroll.settlementPreview/settle, HrLeave.encash/unEncash/paidBalances; calculation includes a leaver after exit only when they have non-voided one-offs that month (basic 0). Failure part-way rolls back one-offs, leave days and the record. UI Final settlement section.
- Tests: HrPayrollApiTest 13 (hand-worked: 31,000/28 = 1,107.142857 a day, 4.5 days = 4,982.14, loan balance 2,000.00, March net 2,982.14, leave 12 -> 7.5), Payroll.test.jsx 19. Backend full 1,435 pass / 0 fail / 1 skipped; frontend 1,363 pass on the rerun (one run had 1 failure, name not captured again, KI-040); build OK.
- Next: PAY-010 overtime, PAY-012 reimbursements, PAY-019 analytics, PAY-003 payroll calendars; statutory rules/TDS stay blocked until official sources are fetched.

## PAYROLL: PAY-008 arrears done (2026-12-19)
- `HrPayroll.arrears` (preview + apply), calculation refactored into `buildSlip` (extras on/off) and `buildAssignment`; PayAdjustment.arrearsKey blocks duplicates; endpoints employees/{id}/arrears[/preview]; UI Arrears section.
- Tests: HrPayrollApiTest 12 (hand-worked: basic 10,000 -> 12,000 gives net 12,800 -> 15,360, +2,560 per month; downward revision gives deductions), Payroll.test.jsx 17. Backend full 1,434 pass / 0 fail / 1 skipped; frontend 1,361 pass; build OK.
- Next: PAY-013 full and final settlement (settle outstanding loans, unpaid salary to exit date), then PAY-010 overtime, PAY-012 reimbursements, PAY-019 analytics; statutory rules/TDS stay blocked until official sources are fetched.

## PAYROLL: PAY-011 loans and advances done (2026-12-18, late night)
- `PayLoan`, `PayLoanInstalment` (pay_loans, pay_loan_instalments); instalments are PENDING until the month's run is approved, then DEDUCTED (also re-settled on post for crash recovery); defer appends an instalment; cancel drops pending ones; loan closes when none pending. Payslip line source=LOAN; run.totalLoanRecovery; journal credits a separate `loanRecoveryAccountId` (asset) so the deductions-payable account is not polluted; reconciliation accounts for it. STALE_RUN guard also covers instalments.
- Tests: HrPayrollPostingApiTest now 11 (loan 10000.00/3 = 3333.33, 3333.33, 3333.34; journal split), Payroll.test.jsx 16. Backend full 1,433 pass / 0 fail / 1 skipped. Frontend: one test failed in one full run (name not captured), the rerun passed 1,360/1,360: logged KI-040. Build OK.
- Next: PAY-008 arrears, PAY-013 FnF (should settle outstanding loans), then statutory rules and TDS.

## PAYROLL: PAY-009 one-off earnings and deductions done (2026-12-18, night)
- `PayAdjustment` (pay_adjustments), endpoints /payroll/adjustments and employees/{id}/adjustments, void; calculation adds them (earnings raise gross and therefore percent-of-gross deductions; not prorated); approval refuses with STALE_RUN if any was added or voided after calculation; locked once the month is approved/posted. UI section on the Payroll tab.
- Tests: HrPayrollApiTest now 11 (hand-worked bonus case: gross 49,950.00, deductions 5,719.50, net 44,230.50); Payroll.test.jsx 14. Backend full 1,429 pass / 0 fail / 1 skipped; frontend 1,358 pass; build OK. In-memory Mongo only.
- Next: PAY-008 arrears (revised pay for a past month paid in a later run), PAY-011 loans/advances (instalment deductions), PAY-013 FnF, then statutory rules (fetch official sources) and TDS.

## PAYROLL slice 2 done (2026-12-18, later): PAY-014 journal on posting (PARTIAL/UNVERIFIED), PAY-015 bank file (GENERATED_NOT_RELEASED), PAY-016 reconciliation.
- New: run status POSTED; `HrPayroll.post/bankFile/reconciliation/saveBank`; model PayBankAccount (pay_bank_accounts); PaySettings gained 3 account ids; journal kind PAYROLL (reverse guard added in AccJournals); endpoints post, reconciliation, bank-file, bank-accounts, employees/{id}/bank; UI buttons and bank form in PayrollView.
- Tests: HrPayrollPostingApiTest 7 (balanced journal, idempotent, 4 concurrent posts = 1 journal, refusals, currency mismatch, bank file, tamper detection, access); Payroll.test.jsx 13. Backend full 1,427 pass / 0 fail / 1 skipped; frontend 1,357 pass; vite build OK. In-memory Mongo only; no browser.
- Honest limits: posting needs the poster to hold an accounting role; the journal date is fixed at month end; the payroll journal is not reversible by hand (no unpost flow yet); manual journals can still post to the payable accounts you chose (only AR/AP control accounts are guarded); account numbers stored in plain text in Mongo (no field encryption yet); the CSV is generic, not a bank format.
- Next: PAY-009 one-off earnings, PAY-008 arrears, PAY-011 loans/advances, PAY-013 FnF, then statutory rules (fetch official sources first) and TDS.

## CURRENT MODULE: PAYROLL (Phase 10, Part 12) slice 1 done. HR (Phase 09) is complete for its v1 scope.
- Branch: setup/project-memory. No PR to main until the user says all features are done.
- Done 2026-12-18: payroll slice 1 (PAY-001/002 partial, PAY-004..007 IMPLEMENTED_UNVERIFIED): `hr/payroll/HrPayroll` + models (pay_components, pay_assignments, pay_settings, pay_admins, pay_runs, pay_slips), endpoints `/api/hr/payroll/*`, separate `payroll` flag and separate payroll-admin access (HR admins get no salary), UI tabs Payroll and My payslips, Admin Centre flag. Rules in DECISIONS D-008.
- Files modified: backend hr/payroll/*, HrContext (Ctx gained workspaceAdmin), HrFeature.payrollOn, HrLeave.unpaidLeaveDays, HrIndexes, HrController; frontend api/hr.js, pages/hr/PayrollView.jsx, HrLayout, App.jsx, AdminCenter flag; docs.
- Database changes: new collections pay_* (indexes created at startup by HrIndexes; unique only on pay_components organizationId+name). No existing data touched.
- Tests: HrPayrollApiTest 9 (hand-worked amounts, LOP, joiner/leaver, rounding, negative net, maker-checker, immutability, concurrency, privacy, isolation, flag), Payroll.test.jsx 9. Backend full 1,420 tests, 0 failures, 1 skipped. Frontend 136 files / 1,353 pass; vite build OK. In-memory Mongo only; no real Mongo, browser, SAML.
- NOT built (honest): no statutory deductions (EPF, ESI, PT, TDS, gratuity, bonus stay BLOCKED/NOT_STARTED until official rules are fetched and cited), no accounting journal, no bank file, no POSTED status, no payslip PDF/email, no arrears, one-offs, loans, FnF.
- Last feature ID: PAY-007. Next: payroll slice 2 = PAY-014 journal on posting (key `payroll:<runId>`, new journal kind PAYROLL, guards), PAY-015 bank file as GENERATED_NOT_RELEASED, PAY-016 reconciliation. Then PAY-009 one-offs, PAY-008 arrears, TDS from fetched rules.
- Known issues: KI-038 added (payroll v1 scope).
- Earlier HR checkpoint below still applies.

## CURRENT MODULE: HR (Phase 09, Part 10). Accounting is in maintenance (see the older checkpoints below).
- Branch: setup/project-memory. No PR to main until the user says all features are done.
- Done: HR core slice, HR-001..HR-008 plus partial self-service (IMPLEMENTED_UNVERIFIED): departments, designations, employees, lifecycle history, org chart, three visibility tiers, hierarchy lock, one-way sync to TeamMember (D-007). Backend `hr/**`, frontend `pages/hr/**`, `api/hr.js`, route /hr, nav item, Admin Centre flag `hr`.
- Tests: HrApiTest 14, Hr.test.jsx 18, frontend full 1,322 pass. Never run: real MongoDB, browser, multi-instance lock, SAML.
- Also done 2026-12-18: HR leave slice (HR-017, PARTIALLY_IMPLEMENTED): `hr/app/HrLeave`, `/hr/leave*`, `/hr/holidays`, `/hr/leave-types`; collections hr_leave_types, hr_holidays, hr_leave_balances (deterministic id, half-day integers, atomic conditional reserve), hr_leave_requests; UI /hr/leave and /hr/leave-setup. Tests: HrLeaveApiTest 10, Leave.test.jsx 8; backend full 1,392 pass, frontend 1,330 total.
- Also done 2026-12-18: onboarding/offboarding checklists (templates, start per employee, per-task owners, My tasks, cancel/reopen): `hr/app/HrChecklists`, collections hr_checklist_templates/hr_checklists/hr_checklist_tasks, UI /hr/tasks, /hr/checklist-setup and a section on the profile. Tests: HrChecklistApiTest 7, Checklists.test.jsx 8; backend full 1,399 pass, frontend 1,338 pass.
- Also done 2026-12-18: employee documents (HR-009 contracts and HR-010 documents, partial): `hr/app/HrDocuments`, collection hr_documents, reuses FileStorageService; UI section on the profile. Tests: HrDocumentApiTest 5, Documents.test.jsx 5; backend full 1,404 pass; frontend 1,343 total with 1 known flake in the full run (CrmTools Duplicates, passes alone).
- Also done 2026-12-18: leave accrual (UPFRONT or MONTHLY, credited on read as floor(yearly*months/12) half-days from the join month) and capped year-end carry-over (admin-run, idempotent via carryDone). Tests: HrLeaveAccrualApiTest 7; backend full 1,411 pass; frontend 1,344 pass.
- Last feature ID: HR-017 (leave, still partial). Next: leave accrual and carry-over, or promotions and salary revisions (design with payroll), or Phase 10 payroll, or skills/certifications. Also:  and carry-over, or link leave to Attendance, or Phase 10 payroll.
- Also still open: ACC-011 multi-currency, ACC-012 remainder, ACC-020 statement import, KI-017 flag-list test, stale CRM-009 row.
- Known issues: KI-032 added (HR scope).

- Phase: 01 complete (audit docs); first vertical slice in progress: Accounting foundation (Part 9)
- Module: Accounting
- Branch: setup/project-memory (pushed)
- Completed: accounting backend (chart, fiscal years, lock date, immutable balanced journals, idempotent posting, reversal, ledger, trial balance, roles, audit) and UI (/accounting: journal, chart, ledger, trial balance, setup). Memory docs updated; inventory 46 rows.
- Pending: ACC-008..012; verification against real MongoDB and a browser; CRM verification; every other module
- Last completed feature ID: ACC-009 (IMPLEMENTED_UNVERIFIED) and ACC-012 partly (P&L, balance sheet); not VERIFIED_COMPLETE
- Next feature ID: ACC-017 (accounts payable, mirror of receivables), ACC-019 credit notes, ACC-018 tax, ACC-020 bank reconciliation; leftovers ACC-010, ACC-011, ACC-012 remainder; alternatively split stale CRM-009 after grepping code
- Files modified: backend/.../accounting/** (new), AccountingCoreTest, AccountingApiTest, backend/build.gradle (test heap 1536m), frontend api/accounting.js, pages/accounting/**, App.jsx, navConfig.js, navConfig.test.js, Accounting.test.jsx, styles/pages/accounting.css, docs/platform/*, UMA testing-strategy doc line IM-02
- Database changes: new Mongo collections acc_accounts, acc_fiscal_years, acc_settings, acc_journal_entries (unique indexes on organizationId+idempotencyKey and organizationId+number), acc_counters, acc_audit, acc_member_roles; created by AccIndexes at startup; no existing data touched
- Tests executed: full backend (in-memory Mongo, SAML excluded), full frontend vitest, vite build
- Test results: backend 1,317 tests 0 failed 1 skipped; frontend 1,243 pass; build OK. Playwright, real MongoDB, SAML/SSO not run
- Outstanding defects: KI-005, KI-006 (blocked hosts), KI-009, KI-010 (not reproduced), KI-011, KI-012..KI-015
- Important decisions: D-005 resolved (no transactions; single-document atomic posting + unique indexes)
- Immediate next task: ACC-017 accounts payable (reuse AccReceivables patterns) or ACC-019 credit notes. The user said NO PR to main until all features are done: keep working on setup/project-memory.

- Added 2026-12-18: P&L and balance sheet reports + UI; year-end closing entry and reopen (CLOSING journal kind, fiscal year closingEntryId); KI-016 resolved; backend accounting tests 45, frontend accounting tests 26.
- Added 2026-12-18: draft journals with submit/approve/send-back (maker-checker, self-approval setting, new APPROVE_JOURNAL action, acc_drafts collection); shared EntryForm component; Drafts tab.
- Added 2026-12-18: receivables (customers, invoices, receipts, ageing reconciled to ledger; ACC-013..016), AR control account guarded from manual postings; fixed a null sparse-index bug and a decimal-comma parsing bug (KI-021, KI-024).

## Checkpoint: accounts payable (ACC-017)
- Phase: Accounting. Last completed: ACC-017 (IMPLEMENTED_UNVERIFIED). Next: ACC-019 credit/debit notes, then ACC-018 tax, ACC-020 bank reconciliation.
- Files: backend accounting/{model/AccVendor,AccBill,AccPayment; app/AccPayables; AccSettings.payablesAccountId; AccPeriods.setPayablesAccount; AccJournals control guard + BILL/PAYMENT reverse guard; AccIndexes; web/AccountingController}; frontend PayablesView.jsx, Setup payables account, tabs, routes, api wrappers.
- DB: collections acc_vendors (unique org+name), acc_bills, acc_payments (unique org+idempotencyKey); settings.payablesAccountId.
- Tests: backend full 1,345 run, 0 failures, 1 skipped (in-memory Mongo, SAML excluded); AccountingPayablesApiTest 10. Frontend full 1,273 pass; Payables.test.jsx 8; vite build OK.
- Not verified: real MongoDB, browser/Playwright, SAML.
- Open: no tax, debit notes, payment runs, vendor refunds (KI-025).

## Checkpoint: credit and debit notes (ACC-019)
- Last completed: ACC-019 (IMPLEMENTED_UNVERIFIED). Next: ACC-018 tax (needs a design decision on tax codes/rates per jurisdiction), then ACC-020 bank reconciliation.
- Files: backend accounting/{model/AccNote; app/AccNotes; AccReceivables/AccPayables ageing include notes; AccJournals reverse guard CREDIT_NOTE/DEBIT_NOTE; AccIndexes; web/AccountingController}; frontend NoteForm.jsx, buttons in Invoices/Bills views, api wrappers.
- DB: collection acc_notes (non-unique org+side+documentId, unique org+idempotencyKey); counters ":creditnote" and ":debitnote".
- Tests: backend full 1,350 run, 0 failures, 1 skipped (in-memory Mongo, SAML excluded); AccountingNotesApiTest 5. Frontend full 1,276 pass; build OK.
- Not verified: real MongoDB, browser/Playwright, SAML.
- Behaviour: a note reduces outstanding; a document with any note/payment can't be voided.

## Checkpoint: tax (ACC-018)
- Last completed: ACC-018 (IMPLEMENTED_UNVERIFIED). Next: ACC-020 bank reconciliation, then ACC-010 scheduled reversal, ACC-011 multi-currency, ACC-012 remainder.
- Files: backend accounting/{model/AccTaxCode; app/AccTax; AccReceivables/AccPayables line tax + posting; AccNotes tax; AccIndexes; web/AccountingController}; frontend TaxView.jsx, tax column in invoice/bill forms, NoteForm tax, accHelpers taxMinor/taxInsideMinor, tabs/routes/api.
- DB: acc_tax_codes (unique org+name); line fields taxCodeId/taxRate/taxAmount; documents subtotal/taxTotal; notes taxCodeId/taxAmount. Existing documents have no tax fields and read as zero tax.
- Tests: backend full 1,355 run, 0 failures, 1 skipped (in-memory Mongo, SAML excluded); AccountingTaxApiTest 5. Frontend full 1,282 pass (128 files); build OK.
- Not verified: real MongoDB, browser/Playwright, SAML.

## Checkpoint: bank reconciliation (ACC-020, partial)
- Last completed: ACC-020 manual reconciliation (PARTIALLY_IMPLEMENTED: no statement import/auto-match). Next: ACC-010 scheduled reversal, ACC-011 multi-currency, ACC-012 remainder (stored period balances, cash flow, exports); optionally ACC-020 statement import.
- Files: backend accounting/{model/AccReconciliation,AccClearedLine; app/AccReconciliations; AccIndexes; web/AccountingController}; frontend ReconcileView.jsx, accHelpers.signedMinor, api wrappers, tab/route.
- DB: acc_reconciliations, acc_cleared_lines (unique org+entryId+lineIndex).
- Tests: backend full 1,359 run, 0 failures, 1 skipped (in-memory Mongo, SAML excluded); AccountingReconciliationApiTest 4. Frontend full 1,289 pass (129 files); build OK.
- Not verified: real MongoDB (notably the unique clearing index under real concurrency), browser/Playwright, SAML.

## Checkpoint: scheduled/automatic reversal (ACC-010)
- Last completed: ACC-010 (IMPLEMENTED_UNVERIFIED). Next: ACC-012 remainder (stored period balances, cash flow statement, exports) or ACC-011 multi-currency (needs a deliberate design: base currency is fixed once entries exist), then the next master-requirement module per MASTER_PLAN.md.
- Files: backend accounting/{model/AccScheduledReversal; app/AccScheduledReversals, AccReversalJobs; AccIndexes; web/AccountingController}; frontend ScheduledReversalsView.jsx, EntryForm/JournalsView "Reverse automatically on", api, tab/route.
- DB: acc_scheduled_reversals (unique org+entryId; index status+reverseOn).
- Behaviour: hourly job (app.accounting.reversal-sweep-ms, app.accounting.jobs-enabled) plus "Run due reversals now"; claims items atomically; reversal idempotent; failures kept as FAILED with reason.
- Tests: backend full 1,364 run, 0 failures, 1 skipped (in-memory Mongo, SAML excluded); AccountingScheduledReversalApiTest 5. Frontend: accounting 70 pass; full run 1,295/1,296 with the known flaky RecordMeetingPanel test failing once (KI-019; passes alone, twice); build OK.
- Not verified: real MongoDB, browser/Playwright, SAML, the hourly job running unattended in a real deployment.

## Checkpoint: cash flow and CSV export (ACC-012, partial)
- Last completed: cash flow statement (direct method, cash accounts chosen in Setup) and CSV download on ledger, trial balance, P&L, balance sheet, cash flow. ACC-012 remains PARTIALLY_IMPLEMENTED (stored period balances / scalable aggregation not built; PDF/XLSX export not built; ageing and tax summary lack CSV).
- Next: ACC-011 multi-currency (needs a deliberate design first), or ACC-012 stored period balances; then the next module in MASTER_PLAN.md (accounting is otherwise broad: ledger, periods, drafts, close, AR, AP, notes, tax, reconciliation, scheduled reversal).
- Files: backend AccReports.cashFlow, AccSettings.cashAccountIds, AccPeriods.setCashAccounts, controller; frontend CashFlowView.jsx, csv.js, CsvButton.jsx, ReportsView buttons, Setup cash accounts section, api, tab/route.
- Tests: backend full 1,368 run, 0 failures, 1 skipped (in-memory Mongo, SAML excluded); AccountingCashFlowApiTest 4. Frontend full 1,302/1,304 with two timing flakes under full-suite load (RecordMeetingPanel KI-019, CrmMore "creates a book" KI-030), both pass alone twice; accounting subset 78 pass; build OK.
- Not verified: real MongoDB, browser/Playwright (including the actual file download in a browser), SAML.
