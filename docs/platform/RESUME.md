# RESUME (checkpoint 2026-12-23, after B2)
Phase: test batches T1-T3 run on 2026-12-23 (partly: no browser end-to-end, no real MongoDB). No PR to main until all features are done.
Last feature IDs: PAY-020..027 (statutory payroll).
B2 backend (hr/payroll): StatutoryCalc (pure arithmetic), PayStatutory (applies rules to a payslip), PayStatCatalogue (sourced figures, read 2026-12-23), PayStatProfile (collection pay_stat_profiles); PayStatutoryRule gained effectiveTo and origin; PayComponent.wageClass; PaySettings epfOn/esiOn/ptOn/tdsOn and employerContribExpenseAccountId; Payslip employerLines, employerTotal, statutoryWage, taxableGross, tdsAmount, rulesUsed; PayrollRun.totalEmployerContrib. Journal: employer contributions debited to expense and credited to deductions payable; reconciliation updated.
Endpoints under /api/hr/payroll/statutory: catalogue, catalogue/{key}/adopt, profiles, bonus-preview, gratuity-preview, report/{month}, annual-statement/{employeeId}/{year}.
Frontend: pages/hr/StatutorySection.jsx (mounted in PayrollView), api/hr.js wrappers.
Also fixed: FlowService.limits() and FLW-010 no longer claim recruitment, payroll, performance, desk and contract modules don't exist.
Tests: backend 1,464 pass, frontend 1,517 pass (see TEST_STATUS). Not run: browser end-to-end, real MongoDB, load, security review. The app has never been started against a real database.
Defects: KI-043 to KI-093. Not sourced (refuse with RULE_MISSING): state professional tax, TDS slabs/rebate/cess for tax year 2026-27, Form 16 format, EPFO September 2026 treatment.
Still open: ACC-011 multi-currency, CRM remainders, Part 15 meetings audit (KI-054), Part 48 review; set app.platform.owners.
Immediate task: add tests for the thin B6-B31 module logic (KI-093), then run the app against real MongoDB and a browser; set app.platform.owners; the remaining open feature work is ACC-011, CRM remainders, Part 15 meetings audit, Part 48 review.

## Checkpoint 2026-12-23 (end of T1-T3 pass)
Backend full 1,495 tests, 0 failures, 1 skipped (BrowserE2EServer helper). Frontend 138 files / 1,522 tests; one earlier run had 1 unidentified flaky failure. T1/T2/T3 PARTLY DONE; see TEST_STATUS "T1-T3 final state" for the exact list of modules with no logic tests. Next: logic tests for commerce storefront and the other listed modules, browser end-to-end and real MongoDB runs, then remaining features. No PR to main until all features are done.


## Checkpoint 2026-12-23 (evening)
- Done and pushed to setup/project-memory: meeting invitation fix (12bd8d8a, own commit for cherry-pick; KI-098), large editor work timer (75713ca2; server endpoint GET /api/work-sessions/editor-timer, role from app.timer.roles default EDITOR, widget EditorWorkTimer.jsx), ACC-011 journal-level multi-currency (bb4ac700; PARTIAL, invoices/bills/payments still base-currency only).
- Tests run this session: MeetingInviteDeliveryTest 4, MeetingNotifierTest 15, MeetingLifecycleApiTest 34, UmaApiTest 68, EditorTimerApiTest 3, AccountingForeignCurrencyApiTest 7, AccountingApiTest 32, AccountingScheduledReversalApiTest 5, EditorWorkTimer.test.jsx 4. Full backend and frontend suites NOT rerun since these changes.
- Pending: see PENDING_FEATURES.md (rebuilt). Next: CRM-009/011/013/015/017/020/026, HR-002/018-020/022/024, Part 15 audit, Part 48 review, then full test run.
- Open: KI-099 flaky RecordMeetingPanel test; no PR to main until all features are done (user decision); invitation fix not yet approved for main.

## Checkpoint 2026-12-23 (late)
- Added: editor timer fixes (roles endpoint, breaks freeze the clock, moved to top-right), FX revaluation re-runnable and guarded, 13 stale inventory rows reconciled against code, CRM PDF quotes (CRM-009 part). Tests run: EditorTimerApiTest 5, AccessScopeTest 37, AccountingForeignCurrencyApiTest 9, CrmQuotePdfTest 3, EditorWorkTimer.test 6, CRM frontend 101. Last full suites (before these fixes): backend 1,509 tests 0 failures; frontend 1 intermittent failure then clean.
- Cherry-pick of 12bd8d8a onto origin/main verified in a throwaway worktree (not pushed).
- Next: ACC-011 UI; CRM gaps (scheduled triggers/e-mail actions, success plans/playbooks, dashboard builder/scheduled delivery, landing pages/journeys); HR-024 scoped policies; Part 15 audit; Part 48 review; full test run.

## Checkpoint 2026-12-23 (batch 2)
- Done and pushed: ACC-011 foreign currency screen; CRM-017 nightly scheduled rules (LEAD_INACTIVE, DEAL_INACTIVE); HR-024 designation-scoped policies; CRM-015 success plans and playbooks; CRM-020 scheduled report e-mail to owner.
- Tests run: CrmScheduledRulesTest 3, HrApiTest 15, CrmSuccessPlansTest 4, CrmScheduledReportsTest 4, ForeignCurrency.test 5, SuccessPlans.test 4, CRM frontend 105. Full suites not rerun since the previous full run.
- Next: CRM-011 landing pages/journeys, CRM-009 multi-level approval, CRM-017 e-mail actions, Part 15 audit, Part 48 review, then the full test run.


## Checkpoint 2026-12-23 (batch 2 of 5)
- Part 15 audit: docs/platform/PART15_MEETINGS_AUDIT.md. Added UmaStats + GET .../meetings/{id}/stats + MeetingStatsPanel.
- Tests run: UmaStatsTest 4, MeetingStatsPanel.test 3, AiMeetingAssistant.test (46 total with the panel test). Vite build clean. Full suites not rerun.
- Next: batch 3 (CRM-009 multi-level quote approval).

## Checkpoint (batch 3 of 5)
- CRM-009: two-level quote approval (QuoteMath.approvalsRequired, CrmQuote.approvals). Tests: CrmCommercialTest 30, CrmCommercialCoreTest 10, CrmCommercial.test.jsx. Thresholds 15%/30% are constants.
- Next: batch 4 (HR-018 timesheet approval / HR gaps).

## Checkpoint (batch 4 of 5)
- HR-018: hybrid-day planning (HrWorkPlans, /api/hr/work-plan/*, WorkPlanSection in Attendance). Timesheet approval was already in schedule module; inventory corrected. Tests: HrWorkPlanApiTest 4, WorkPlan.test 3, hr frontend 66, vite build clean.
- Known: UI picks days using browser UTC date; server uses its own local date (edge near midnight).
- Next: batch 5 (HR-019 benefits or HR-022 succession).

## Checkpoint (batch 5 of 5)
- HR-022: succession planning (HrSuccession, /api/hr/succession, SuccessionSection in Workforce tab). Tests: HrSuccessionApiTest 5, Succession.test 4, hr frontend 70, vite build clean.
- All 5 requested batches coded. Next: fix KI-099 flake, run both full suites, advisor, final report.

## FINAL CHECKPOINT 2026-12-23 (after 5 batches and advisor fixes)
- Phase: remaining-features pass. Branch setup/project-memory. Batches done: 1 CRM-017 e-mail action; 2 Part 15 stats + audit; 3 CRM-009 second approver (optional threshold); 4 HR-018 hybrid plans; 5 HR-022 succession.
- All four are still PARTIALLY_IMPLEMENTED (see inventory limitations). Last completed feature ID: HR-022 (succession). Next feature ID: CRM-011 (landing pages/journeys) or ACC-011 (foreign-currency invoices/bills), whichever the user picks.
- Files modified this pass: uma/app/UmaStats, UmaService, UmaController; crm/core/QuoteMath, crm/app/CrmCommercial, crm/model/CrmQuote; hr/app/HrWorkPlans, HrSuccession, HrIndexes; hr/model/HrWorkPlan, HrSuccessor; HrController; frontend MeetingStatsPanel, WorkPlanSection, SuccessionSection, QuoteViews, AttendanceView, WorkforceView, AiMeetingAssistant, api files.
- Database changes: new collections hr_work_plans (id org:employee:date), hr_successors; new indexes in HrIndexes; crm_quotes gains approvalsRequired and approvals[] (older quotes default to 0 and []).
- New setting: app.crm.quote.second-approval-discount-pct (unset = one approval). USER DECISION NEEDED on threshold.
- Tests: full backend 168 classes / 1,546 tests / 0 failures and full frontend 1,548 passed, both run BEFORE the advisor fixes. After the fixes only the affected backend classes (HrSuccession 6, HrWorkPlan 5, UmaStats 5, CrmCommercial 30+10) and frontend files were rerun. See TEST_STATUS.md.
- Outstanding: KI-099 flake not fixed; KI-100; KI-101; KI-102; no browser/real MongoDB/load/security run; timer and new panels never viewed on screen; app.platform.owners email needed.
- Immediate next task: CRM-011 or ACC-011 after the user chooses; fix KI-099.

## Checkpoint 2026-12-24
- User asked: make the two open settings user-configurable and push only the editor timer to main. Done: editor timer on main (2ed4904a, after invitation fix 4815d3ae).
- Second quote approver: CrmSettings.secondApprovalDiscountPct, GET/PUT /api/crm/quote-settings (CRM_ADMIN), QuoteApprovalSettings on the Price books page.
- Platform owners: collection platform_owners; GET/POST/DELETE /api/platform/owners; Platform owners tab. First owner still must come from app.platform.owners (bootstrap).
- Tests: CrmCommercialTest 31, PlatformOwnersApiTest 4, QuoteApprovalSettings.test 4, PlatformOwners.test 3, crm frontend 110.

## Checkpoint 2026-12-24 (CRM-011)
- Landing pages: CrmLeadForm gains pageHeadline/pageBody/buttonText/views; public view counts views; LeadFormPage renders them as plain text.
- Journeys: CrmJourney, CrmJourneyEnrolment (collections crm_journeys, crm_journey_enrolments), CrmJourneys service, routes /api/crm/mkt/journeys/*, nightly job 03:50, JourneysTab. Reuses CrmAutomation.perform for the actions.
- Tests: CrmJourneysTest 8, JourneysTab.test 4, LeadFormPage.test 2. Full suites not yet rerun for this item.
- Next: ACC-011.

## Checkpoint 2026-12-24 (CRM-011 and ACC-011)
- Done and pushed to setup/project-memory: CRM-011 landing-page content and timed journeys (490106eb); ACC-011 foreign-currency invoices, bills, receipts and payments (this checkpoint). Both remain PARTIALLY_IMPLEMENTED, see inventory limitations.
- ACC-011 files: AccForeignCurrency (convert, carriedMinor, gainLossAccount, revaluation helpers), AccReceivables, AccPayables, AccNotes (foreign guard), AccInvoice/AccBill/AccReceipt/AccPayment models, AccountingController bodies, ReceivablesView.jsx, PayablesView.jsx. No schema migration: new fields are optional and null for base-currency documents.
- Tests run (after review fixes): AccountingForeignInvoiceApiTest 12, AccountingForeignCurrencyApiTest 9, accounting package 113 passed, frontend accounting 85 passed. Full suites last run before the review fixes: backend 1,569 and frontend 1,564 passed.
- Not done: browser/real MongoDB/load/security run; nothing viewed on screen.
- Last completed feature ID: ACC-011 (partial). Next: full suite run, advisor review, final report.

## Checkpoint 2026-12-24 (HR batch after ACC-011)
- Added: HR-010 document expiry and expiring list; HR-021 disciplinary records; HR-015 HR helpdesk; HR-008 exit interviews. ACC-020 row reconciled (bank reconciliation already existed).
- New tests: HrDocumentExpiryApiTest 3, HrDisciplinaryApiTest 4, HrHelpdeskApiTest 3, HrExitInterviewApiTest 3; frontend HR suite 79 passed; vite build clean. Full suites to be rerun at the end of this batch.
- Files: hr/app (HrDocuments, HrDisciplinaryRecords, HrHelpdesk, HrExitInterviews, HrIndexes), hr/model (HrDisciplinary, HrHelpdeskTicket, HrExitInterview, HrDocument), HrController; frontend pages/hr (DocumentsSection, ExpiringDocumentsSection, DisciplinarySection, HelpdeskSection, ExitInterviewSection, CasesView, EmployeeView, WorkforceView), api/hr.js.
- Next: full suites, advisor, then remaining PARTIAL rows (see PENDING_FEATURES.md).


## Checkpoint 2026-12-24 (rate import)
- ACC-011: CSV exchange-rate import (AccForeignCurrency.importRates, POST /api/accounting/exchange-rates/import, form on the foreign currency page). All-or-nothing; rows reported; a used rate cannot be changed; duplicates in a file refused.
- Tests run: AccountingForeignInvoiceApiTest 16/16 (I had accidentally deleted 5 tests in an edit and restored them from 26a00483 before this run), ForeignCurrency.test.jsx 6/6, vite build clean. Full suites not rerun.
- Next: per-party open balances by currency; exit-interview summary panel; HrGrievances API test; other no-input PARTIAL rows; then one full backend and one full frontend run.

## Checkpoint 2026-12-24 (exit summary, grievance test)
- HR-008: exit-interview summary panel (ExitSummarySection in WorkforceView; counts only, hidden below 5). HrGrievances now has HrGrievanceApiTest (3).
- Tests run: HrGrievanceApiTest 3/3, HR frontend folder 86/86, vite build clean. Full suites not rerun.

## Checkpoint 2026-12-24 (open balances by currency)
- ACC-011: GET /api/accounting/reports/receivables-by-currency and payables-by-currency (openByCurrency), panel OpenByCurrency under both ageing reports (only shown when a foreign document is open).
- Tests run: AccountingForeignInvoiceApiTest 17/17, accounting frontend folder 87/87, vite build clean. Full suites not rerun.
- Next: other PARTIAL rows needing no outside input; then the full backend and frontend runs; advisor; honest final report.

## Checkpoint 2026-12-24 (payslip PDF)
- PAY-006: payslip PDF (PayslipPdf; route /api/hr/payroll/payslips/{id}/pdf; Download PDF button on every payslip). Tests: HrPayrollApiTest 17/17, Payroll.test.jsx 24/24, vite build clean.
- Still waiting on the user (not built, need outside input): CRM-032 provider credentials; HR-025 encryption key source; PAY-022/023/026 and EPF/ESI details need official sources; PAY-015 bank transmission is deliberately not built.
- Next: full backend run, then full frontend run, advisor, honest final report.

## Checkpoint 2026-12-24 (full runs)
- Full backend 1,597 tests 0 failures; full frontend 1,584 passed. See TEST_STATUS.md. No PR to main; main untouched.

## Checkpoint 2026-12-24 (review fixes)
- Payslip PDF now prints DRAFT - NOT APPROVED for an unapproved run (admins can fetch drafts) and prints stored amounts as stored. Reimbursement lines are inside gross (HrPayroll line 437), so they sit correctly under Earnings.
- Grievance tests now insert a real case for a report and prove the manager (not HR), another workspace, and an HR admin on their own case are all refused. Lost-test check against 451d417e: one rename only (UmaApiTest scheduling test).
- Rate-import label renamed (it is a paste box). Stale claims removed from PENDING_FEATURES, KNOWN_ISSUES and inventory.
- Tests: HrGrievanceApiTest 4/4, HrPayrollApiTest 17/17 after these fixes. Full suites were green before them (backend 1,597, frontend 1,584).
- Next batch (checkpoint, not done): modules that post nothing to accounting: PRC-001 goods receipt to draft supplier bill with 3-way match, EXP-010 claim to journal, AST-010 depreciation journals, SUB-010 charge to draft invoice.

## Checkpoint 2026-12-24 (EXP-010 posting)
- EXP-010: ExpenseService.postToAccounting, route POST /api/expense/claims/{id}/post, policy "accounts" (+ optional category accountId), AccJournals refuses reversing EXPENSE entries, ExpensePage: Accounting accounts form and Post to accounting button.
- Tests: ExpensePostingApiTest 4/4, ExpensePosting.test.jsx 2/2, vite build clean. Other expense tests not rerun yet. Full suites not rerun since the review fixes.
- Next: PRC-001 (goods receipt to draft supplier bill), AST-010 (depreciation journals), SUB-010 (charge to draft invoice); then full backend then frontend run.

## Checkpoint 2026-12-24 (end of this batch)
- Full backend 1,602 tests 0 failures; full frontend 1,586 (one intermittent RecordMeetingPanel failure in one run, KI-108). main untouched at 2ed4904a. Branch pushed.
- Still open: 82 PARTIAL rows (see PENDING_FEATURES). Next batch: PRC-001 goods receipt to draft supplier bill with 3-way match, AST-010 depreciation journals, SUB-010 charge to draft invoice.

## Checkpoint 2026-12-24 (AST-010 depreciation posting)
- AssetService.postDepreciation + routes /api/assets/depreciation/*, collection ast_depreciation (idempotency record), ast_settings (accounts); AccJournals refuses reversing DEPRECIATION entries; Depreciation tab on AssetsPage.
- Tests: AssetDepreciationApiTest 2/2, AssetDepreciation.test.jsx 1/1, vite build clean. Full suites not rerun since the previous full run.
- Next: PRC-001 (goods receipt to draft supplier bill + 3-way match), SUB-010.

## Checkpoint 2026-12-24 (PRC-001 bills from receipts)
- PrcBilling + routes GET /orders/{id}/receipts, POST /receipts/{id}/draft-bill, GET /orders/{id}/match; PrcReceipt.billId; OrderBilling.jsx on ProcurementPage.
- Tests: PrcBillingApiTest 2/2, OrderBilling.test.jsx 2/2, vite build clean.
- Next: SUB-010 (subscription charge to a draft sales invoice), then full backend + frontend runs.

## Checkpoint 2026-12-24 (SUB-010 invoices to accounting)
- SubsBilling + POST /api/subscriptions/invoices/{id}/draft-sales-invoice; sb_invoices.accountingInvoiceId; InvoiceToAccounting.jsx on SubscriptionsPage.
- Tests: SubsBillingApiTest 3/3, InvoiceToAccounting.test.jsx 3/3, vite build clean. Full backend (1,609) and frontend (1,597) runs passed after this.

## Checkpoint 2026-12-24 (SUB-010 hardening after review)
- Voiding a subscription invoice is refused (SENT_TO_ACCOUNTING) while its accounting draft exists; a discarded draft's dead link is cleared so it can be re-sent. Income-account list filtered to active INCOME accounts. Page-level test added.
- Tests since the last full runs (backend 1,609 / frontend 1,597): SubsBillingApiTest 4, OpsModulesApiTest 4, OpsWorkflowApiTest 12, two frontend files (4 tests), vite build clean. No new full run.

## Checkpoint 2026-12-24 (PAY-009 bulk import)
- POST /api/hr/payroll/adjustments/import (CSV, all-or-nothing, 500 rows); OneOffImport.jsx in PayrollView. HrPayrollApiTest 18/18, 14 hr frontend files 91/91, vite build clean. No full run since.

## Checkpoint 2026-12-24 (INV-001 accounting posting)
- inventory/InvPosting.java; /api/inventory/posting/{accounts,run} and GET /posting; kind INVENTORY (not reversible); StockPosting.jsx on InventoryPage (managers). InvPostingApiTest 2/2, StockPosting.test 3/3, smoke 450/450, vite build clean. No full run since.

## Checkpoint 2026-12-24 (MFG-010 accounting)
- mfg/MfgPosting.java, POST /api/manufacturing/orders/{id}/post, kind MANUFACTURING (not reversible); InvPosting routes production movements via WIP (accounts wipAccountId, conversionAccountId added to inv_settings). MfgPostingApiTest 2/2, InvPostingApiTest 2/2, ManufacturingApiTest 3/3; MfgPostCost + StockPosting frontend 5/5; smoke 450/450; vite build clean. Next: full backend + frontend runs.

## Checkpoint 2026-12-24 (partial-row pass, batch 1 of 8)
- Closed (IMPLEMENTED): HR-002 (HrTeamsApiTest 2, Teams.test 2), ACC-020 (AccountingStatementImportApiTest 3). Advanced, still PARTIAL: CRM-015 (custom playbooks + plan report API; CrmSuccessPlansTest 7, SuccessPlans.test), ACC-012 (CSV buttons on ageing and tax summary; AgeingCsv.test). Left PARTIAL with blockers in BLOCKED_FEATURES.md: CRM-009/011/013/017/020/026, ACC-011.
- Next: batch 2 = HR-008 .. HR-018 (11 rows).

## Checkpoint: partial-row pass, batch 2 (in progress)
Tested this batch: HR-012 (HrPromotionsApiTest 2), HR-014 (HrSkillsApiTest 3, new expiring-certifications route and section), HR-016 (HrAttendanceApiTest 4). All stay PARTIAL with remaining gaps in BLOCKED_FEATURES.md. Remaining rows: HR-008, 009, 010, 013, 015, 017, 018, 019. No full suite run since batch 1.
Batch 2 closed: HR-017 weekly days off configurable (HrLeaveApiTest 11 pass). Remaining batch-2 rows left PARTIAL with blockers recorded. PARTIAL count still 80. Next: batch 3 (HR-020.. onward). No full suite since batch 1.
Batch 3 closed: tests added for HR-023 (2), PAY-010 overtime and PAY-003 pay date (HrPayrollApiTest now 20). Evidence refreshed for HR-021, PAY-001/002/008. No rows moved to IMPLEMENTED; PARTIAL still 80. Next: batch 4 (rows after PAY-010). No full suite since batch 1.
Batch 4 closed: PAY-017 declarations test added (HrPayrollApiTest 21 pass); evidence refreshed PAY-011..019. No rows moved to IMPLEMENTED; PARTIAL still 80. Next: batch 5 (PAY-023 onward). No full suite since batch 1.
Batch 5 closed (partly): tests added for PAY-024/025/027 (StatutoryPayrollApiTest 12), REC-001 (HrRecruitmentApiTest 2), DOC-010 (FilesApiTest 4). COM-010, TIM-010, AUT-010 still have no API tests. No rows moved to IMPLEMENTED; PARTIAL still 80. Next: write tests for COM-010/TIM-010/AUT-010, then batch 6. No full suite since batch 1.
Batch 6 partial: tests for AI-010 (4), BI-010 (2), FRM-010 (3), BRD-010 (5), all pass. Still to test: SUP-010, MKT-010, CTR-010, PRF-010, LMS-010. PARTIAL still 80. No full suite since batch 1.

## Checkpoint: partial-row pass batch 6 (2026-12-24)
Added HrLearnApiTest (4), HrPerformanceApiTest (3), CrmContractSigningIT (3 + 1 disabled, KI-109). Earlier in batch 6: AiGovernanceApiTest, BusinessOverviewApiTest, FormsApiTest, BoardApiTest. PARTIAL rows still 80 of 140. No full suite run since batch 1. Next: batch-5 leftovers (COM-010, TIM-010, AUT-010 API tests), then batch 7.

## Checkpoint 2026-12-24 (batch 5 leftovers + batch 7)
Added tests: AutomationHubApiTest, SchedulePlanApiTest, ChatExtrasApiTest, LowCodeApiTest, PlanningApiTest, DevQaApiTest, SecGovApiTest, FlowsCommandApiTest, FieldServiceApiTest (all pass in targeted runs, in-memory Mongo), DataGrid.test.jsx (11 pass). Fixes: PlanService, SecGovService. PARTIAL still 80/140. No full backend/frontend suite run since batch 1. Next: full suites (backend first), then remaining rows MOB-010, I18N-010, INT-010, SAAS-010, PERF-010; shop COM-010 untested.

## Checkpoint 2026-12-24 (full suites)
Full backend 1,710/0 failures/2 skipped; full frontend 1,623/0 failures. Remaining partial rows not yet reviewed: MOB-010, I18N-010, INT-010, SAAS-010, PERF-010 (all stated gaps are unbuilt features or need real devices/providers/load tests; SAAS has PlatformOwnersApiTest and PlatformSuspensionApiTest). PARTIAL still 80/140.

## Checkpoint 2026-12-25 (SAAS-010 pieces)
New: config/TenantGate (suspension, quotas, rollouts), platform/TenantData + TenantDataController, rollout and deletion endpoints, PlatformPage Releases tab, Admin Centre export card. Tests: SuspensionPublicRoutesApiTest, PlanQuotasApiTest, RolloutApiTest, TenantDataApiTest, TenantDeletion*ApiTest, PlatformReleases.test.jsx. Full suites run after this checkpoint: see TEST_STATUS.md. PARTIAL stays 80/140 (SAAS-010 still has unbuilt gaps).

## Checkpoint 2026-12-25 (SAAS-010 second pass)
Fixed after review: deletion keeps people who belong to other workspaces, matches records keyed by workspace id, can be retried, refuses legal hold and active Stripe subscription; export filter widened; public suspension returns 423 everywhere (ResponseStatusException) and unsubscribe still works. Removed the fake data-residency cards in Admin Centre. Built: owner billing/support access while suspended, Stripe webhook de-duplication, plan-change preview (API), support tickets (tenant and platform sides), custom domains (DNS TXT ownership; not live), screens. Decision recorded in DECISIONS.md. Full suites: backend 1,726 / frontend 1,627, 0 failures. SAAS-010 stays PARTIAL. Next: MOB-010 (offline queue safety, conflict UI), I18N-010 (address/phone formats, RTL), PERF-010 (streaming exports), then review PENDING_FEATURES.md triage. PARTIAL still 80/140.

## Checkpoint 2026-12-25 (rows with no external gaps)
- Added: board PNG export + tree layout (BRD-010), DevQA roadmap tab (DEV-010), offline edit queue rewritten safely and cleared on sign-out (MOB-010), per-country phone/postal checks and address order (I18N-010; phone hint on people card only).
- No row moved to IMPLEMENTED; PARTIAL remains 80 of 140. Backend unchanged since last full run (213 classes, 1,726 tests, 0 failures).
- Frontend full run: 1,650 tests, 1 real failure (lint rule on the new queue, fixed) and 1 flaky (Tax.test passes alone). After the fix `src/test/utils` passes (240). Not re-run in full after the fix.
- Not built: screens that call the offline queue, a conflicts view, screens that use address formatting, RTL review, TIM-010/BRD-010 remaining items, plan-change preview screen.
- Nothing on a display, no browser/real MongoDB/live Stripe/load/security run.

## Checkpoint 2026-12-25 (TIM-010 closed)
- TIM-010 -> IMPLEMENTED after a review pass (0ab1b7c1 marked it closed too early; reverted, then the review items were built and tested). PARTIAL should now be 79 of 140.
- Backend: `timeplan/` (TimePlanService, controller, InvoiceFromTime, models), recurring bookings in ScheduleService, TimeLog.invoiceId. Frontend: `components/timeplan/TimePlanning.jsx` (Rates and costing, Capacity, Focus, My plan and trends tabs on the schedule page), booking page repeat option.
- Tests: TimePlanApiTest 16, TimePlanning.test.jsx 5.
- Defects fixed on the way: invoice generation (doubles, double billing, cross-workspace read/modify/delete), `loggedBy` spoofing.
- Next candidates: rows whose limitations are all buildable; read the requirement line by line before claiming.

## Checkpoint 2026-12-25 (HR-013 closed)
- Rows closed since batch 1: 2 (TIM-010, HR-013). PARTIALLY_IMPLEMENTED now 78 (both rows are IMPLEMENTED_UNVERIFIED, the vocabulary's term for built but tested only in memory).
- HR-013: `HrSelfService` + `HrChangeRequest` (hr_change_requests, indexed), endpoints `/api/hr/self/{home,team,change-requests...}`; screens `pages/hr/MyHrView.jsx` (/hr/me) and `MyTeamView.jsx` (/hr/my-team), tabs in HrLayout.
- Tests: HrSelfServiceApiTest 12, SelfService.test.jsx 12 (after advisor review fixes). Full: backend 215 classes / 1,764 tests / 0 failures / 2 skipped; frontend 174 files / 1,672 tests / 0 failures; vite build OK. No browser, real MongoDB or display run.
- Open: hotfix to main for invoice workspace checks awaits user approval; no PR to main until all features done.
- Next: pick one more row (one at a time, line by line).

## Checkpoint 2026-12-25 (7 rows closed: HR-023, HR-019, HR-020, HR-014, HR-017, HR-012, HR-018; HR-024 re-opened)
- Rows closed this round: 7. PARTIALLY_IMPLEMENTED 78 -> 71; IMPLEMENTED_UNVERIFIED 57 -> 64 (built and tested in memory only; none is browser-, real-MongoDB- or live-verified).
- HR-023 attrition by department/manager/tenure band/cohort (HrWorkforce.breakdowns, AttritionBreakdown.jsx). HR-019 benefits and insurance (HrBenefits, BenefitsView). HR-020 surveys and reward points (HrSurveys, HrRewards, EngagementView). HR-014 role requirements and gap analysis (HrCompetency, CompetencySection, gaps in SkillsSection).
- HR-017 in-service leave pay-out (HrPayroll.*Encashment, pay_leave_encashments, LeaveEncashmentSection), carried-day lapse (HrLeave.expireCarried), team leave calendar (HrLeave.calendar, LeaveCalendarSection), weekly days-off screen in LeaveSetupView.
- HR-024 stays PARTIAL: announcement/policy-document audiences by country/branch/department/designation/type (ALL/ANY) and a category label were built (HrAnnouncements rules; HrEmployee.country; NewsView), but the requirement is configurable HR RULES by country/branch/department/category, which is not built.
- HR-012 promotion proposals (HrPromotionProposal; manager or HR proposes, HR approves, applied on date by the 'apply due' run; optional new basic from a month attached by a payroll administrator via HrPayroll.checkRevision/reviseBasic; PromotionProposalsSection in People).
- HR-018 office capacity (whole office and per department, enforced under a per-day lock), required office days, plan-against-actual report (HrWorkPlans.settings/report, WorkPlanReportSection in Attendance).
- New tests: HrCompetencyApiTest 7, HrLeaveEncashmentApiTest 11, HrPolicyAudienceApiTest 8, HrPromotionProposalApiTest 11, HrWorkPlanLimitsApiTest 7 (plus earlier HrWorkforceAnalyticsApiTest 3, HrBenefitsApiTest 10, HrSurveyRewardsApiTest 14); frontend Competency 7, LeaveEncashment 9, NewsAudience 5, PromotionProposals 8, WorkPlanReport 5 (plus AttritionBreakdown 3, Benefits 8, Engagement 11).
- Full runs after all eight: backend 222 classes, 1,833 tests, 0 failures, 2 skipped (pre-existing); frontend 182 files, 1,732 tests, 0 failures; vite build OK. In-memory Mongo and jsdom only. NOT run: browser, real MongoDB, live Stripe, load, security; no new screen was viewed on a display.
- Defect found by testing and fixed: rolling back a failed leave pay-out approval crashed on unsetting a Decimal128 field through the entity type (KI-110).
- Not built (named in each row's limitations): competency notifications; country/department leave policies, year-end-spanning leave requests, scheduled leave jobs; no notifications on proposals; a concurrency test of the office-capacity lock; attendance has no place of work so office vs remote can't be checked against actuals; timesheets still live in Schedule.
- Open: invoice-workspace hotfix to main awaits user approval; no PR to main until all features are done. Intermittent RecordMeetingPanel test (KI-108); contract signing success path unverified (KI-109).
- Next: remaining PARTIALLY_IMPLEMENTED rows (70); many wait on official sources or credentials (PAY-0xx statutory, INT-010, SAAS-010 charging); HR-008/009/010/015/016/021/022 remain with listed limitations.
- Review fixes after advisor: pay-out refused (and reverse refused) once the next year's carry-over is applied; rollback voids the earning; limit rechecked at approval; pay earning can't be voided alone; screen uses the payroll-admin role; apply-due skips pay-bearing proposals for non-payroll HR admins; lapse test no longer date-dependent; local dates in calendar/month pickers; 'For:' line shows names. New tests: encashment class 13, proposals class 12.

## Checkpoint 2026-12-25 evening (HR-024 closed properly)
- Rows closed: 1 (HR-024, IMPLEMENTED_UNVERIFIED). PARTIAL now 70 of 140; IMPLEMENTED_UNVERIFIED 65.
- Built: HrLeaveType.overrides (department, location, country, employee category; days per year, carry-over limit, pay-out limit, days to keep; most specific wins; empty follows the type) via HrLeave.effective(), used in balance creation/monthly accrual, carry-over, pay-out request and approval. Screen LeaveOverridesSection in Leave setup.
- Tests: HrLeavePolicyScopeApiTest 6, LeaveOverrides.test.jsx 5. Full backend 223 classes / 1,842 tests / 0 failures / 2 skipped (pre-existing); frontend 183 files / 1,737 tests / 0 failures; vite build OK. In-memory Mongo and jsdom only; no browser/real Mongo/Stripe/load/security run.
- Not overridable: lapse month, accrual method, paid flag; attendance/work-plan/pay rules still one set per workspace; existing balances keep their entitlement.
- Next: remaining PARTIAL rows; invoice hotfix to main still awaits approval.

## Checkpoint 2026-12-25 night (HR-022 and HR-010 closed; review fixes)
- Rows closed this stretch: 2 (HR-022, HR-010), both IMPLEMENTED_UNVERIFIED. PARTIAL now 68 of 140; IMPLEMENTED_UNVERIFIED 67.
- HR-022: successor suggestions from skills (HrSuccession.suggest), talent pools (HrTalentPool, up to 20 x 100, leavers pruned on add), headcount budgets (annualBudget + currency on HrHeadcountPlan; payroll admins also see the 12 x basic run rate via HrPayroll.annualBasic, null when no pay currency). Not built: 9-box (no potential rating exists in performance), notifications, positions, hiring-forecast scenarios. A second API-only succession record exists in the performance module (/api/hr/perf/succession).
- HR-010: document versions with history and per-version download, employee uploads (unverified until HR verifies), HR-triggered expiry reminder emails (14-day gap per document). Contracts (HR-009) share the versions but stay PARTIAL.
- Review fixes: headcount plans crashed when payroll currency was unset (fixed, tested); the pay-out screen only offered types payable at type level (new GET /payroll/leave-encashments/options returns the person's effective types); suggestion 'Choose' for people outside the first 100; budget save no longer wipes the plan note; HR-017 payroll-admin screen test added. The rollback that voids a pay-out earning has NO automated test.
- Recorded gap: holidays and weekly days off are one calendar per workspace (HR-024 limitation).
- Tests: HrSuccessionPlanningApiTest 7, HrDocumentVersionsApiTest 5, HrLeavePolicyScopeApiTest 7; frontend SuccessionPlanning 3+, LeaveOverrides 5, Documents 7, ExpiringDocuments 3, Leave +2. Full backend 225 classes / 1,855 tests / 0 failures / 2 skipped (pre-existing); frontend 184 files / 1,749 tests / 0 failures; vite build OK. In-memory Mongo, jsdom, mocked mail only. No browser/real Mongo/Stripe/load/security run; no screen viewed on a display.
- Open: invoice hotfix to main awaits approval; KI-108, KI-109; KI-111 (office-capacity lock concurrency untested).
- Next: remaining PARTIAL rows (68); HR-009, HR-008, HR-015, HR-016, HR-021 next in HR.

## Checkpoint 2026-12-26 (HR-009, HR-008, HR-015 closed)
- Rows closed this stretch: 3 (HR-009, HR-008, HR-015), all IMPLEMENTED_UNVERIFIED. PARTIAL now 65 of 140; IMPLEMENTED_UNVERIFIED 70 (HR-015 was reopened after review and closed again).
- HR-009: contract terms with history (HrContract, HrContracts; one ACTIVE per person, replacing needs a reason and a later start, per-person lock), contracts-ending panel. No templates, e-signature, amendment approval or automatic emails.
- HR-008: asset register (HrAsset, HrAssets: issue/return/retire with history, atomic claims, lost items retired with a note, stale returns refused), items held by leavers listed, settlement preview shows unreturned items and open clearance tasks, a leaver's page shows settled or not (payroll admins), optional OFFBOARDING checklist started with the exit (exit stands if it fails). No resignation step exists in HR. Settlement does not block on open items.
- HR-015: tickets can be assigned to a named HR person, first-reply targets per category with overdue flag (HR only), up to 5 attachments per ticket, email notices without ticket text (new ticket, asker reply or asker file tell the assignee or, if unassigned, the HR administrators or owner; HR replies tell the asker). An asker's file reopens an answered ticket; overdue clears after the first HR reply (repliedLate noted). Assignee must be a current member and not the asker. No reminders.
- Advisor review caught that the first HR-008 closure had dropped the settlement-link gap from the text instead of building it; fixed and re-closed.
- New: hr/model/HrAsset, HrHelpdeskSla; hr/app/HrAssets; HrContext.isAdminEmail; EmployeeAssetsSection, AssetRegisterSection, SettlementStatusSection; HelpdeskSection (assign, targets, files).
- Tests: HrAssetsApiTest 7, HrHelpdeskAssignmentApiTest 5, HrContractsApiTest 5, HrChecklistApiTest +1; frontend Assets 14, Helpdesk 8, Contracts 7. Full backend 228 classes / 1,876 tests / 0 failures / 2 skipped (pre-existing). Full frontend 186 files / 1,778 tests / 0 failures. vite build run. Mail is mocked in the helpdesk tests; elsewhere the test profile points SMTP at localhost:3025 with no Resend key, so nothing could leave the machine.
- KI-113 (open): files behind HR documents and helpdesk attachments are neither exported nor deleted with a workspace.
- KI-112: the two TimePlanApiTest failures were tests that assumed the hour of day (until 01:00), not a time-zone bug; the tests are now clock-independent but have not been re-run inside the 00:00 to 00:30 window. Earlier note to the user that it was a time-zone issue was wrong.
- Open: invoice hotfix to main awaits approval; KI-108, KI-109, KI-111.
- Next: HR-016 (shifts/attendance), HR-021, then the other PARTIAL rows.

## Checkpoint 2026-12-26 later (HR-016 closed)
- rows closed this stretch: 1 (HR-016), IMPLEMENTED_UNVERIFIED. PARTIAL now 64 of 140; IMPLEMENTED_UNVERIFIED 71.
- HR-016: rotating rosters (HrShiftRotation; shiftOn resolves a rotation by date), full/half-day lengths on shifts with day type and early-leave minutes on attendance, HrAttendanceLopService: HR reviews a month's absences and confirms unpaid days (half-day steps, reason, never for self, frozen once payroll for that month or later is approved); HrPayroll adds confirmed days to unpaid leave. Screens: RotationsSection, UnpaidDaysSection, shift form lengths, rotation option in assign form, month notes.
- Not built: geo/device capture (privacy decision needed), automatic deduction, netting of half-day leave against attendance, overtime from attendance, the old standalone Attendance page is separate.
- Tests: HrAttendanceRosterApiTest 3, HrPayrollApiTest +1, Roster.test.jsx 6, AttendanceRules.test.jsx 3. Full backend 229 classes / 1,880 tests / 0 failures / 2 skipped (pre-existing). Full frontend 188 files / 1,787 tests / 0 failures. vite build run. In-memory Mongo and jsdom only; no browser run.
- Open: invoice hotfix to main awaits approval; KI-108, KI-109, KI-111, KI-113.
- Next: HR-021, then the other PARTIAL rows.

## Checkpoint 2026-12-26 (HR-016 reopened by review, fixed, closed again)
- Rows closed since the previous report: HR-016 only (closed earlier the same day, reopened on review, now re-closed as IMPLEMENTED_UNVERIFIED). Counts: IMPLEMENTED_UNVERIFIED 71, PARTIAL 64.
- Fixes: holidays and days off excluded from day-type counts; approved half-day leave covers half a day in the suggestion and check-in is allowed on half-day leave (full-day leave still refuses); confirmations store what attendance suggested and are flagged when it changes; a zero confirmation is kept (not deleted) so payroll approval refuses a run calculated before it (STALE_RUN); month data loaded once (Bulk) so the review list no longer queries per day; truncation reported above 1,000 people; assigned rotations can only be renamed or deactivated (ROTATION_IN_USE); shift edit in the screen, and edits that omit day lengths keep them; My month shows shift names and upcoming days.
- Tests (in-memory Mongo, jsdom, mocked mail only): full backend 229 classes / 1,885 tests / 0 failures / 2 pre-existing skips; full frontend 188 files / 1,790 tests / 0 failures; vite build OK. Caught on the way: my month rewrite dropped lateMinutes; HrAttendanceApiTest failed in the first full run, fixed and re-run.
- Not done: geo/device capture, overtime from attendance, old standalone Attendance page unlinked, no browser/real MongoDB/Stripe/load/security run, no screen viewed. Known flaky: RecordMeetingPanel (KI-108).
- Invoice hotfix to main is NOT pushed; needs the user's yes.
- Next: HR-021 (grievances and disciplinary: anonymous reports with no reporter identity stored, single-approver separation like payroll's setting).

## Checkpoint 2026-12-26 (HR-016 re-closed after second review, HR-021 closed)
- Rows closed since the previous report: 2 (HR-016 re-closed after a second advisor round; HR-021). IMPLEMENTED_UNVERIFIED 72, PARTIAL 63 (of 140).
- HR-016 round 2: leave approved after a short or half day covers that day; assigned shifts can't change days worked (SHIFT_IN_USE); payroll approval refuses (UNPAID_DAYS_CHANGED) when a confirmation no longer matches attendance or leave; truncation shown on screen. Known gap: someone on half-day leave can still be marked late or leaving early.
- HR-021: anonymous reports (HrAnonymousReport, HrAnonymousReports; endpoints /anonymous-reports...), disciplinary drafter/issuer separation (setting `hr_disciplinary_settings`, SAME_ISSUER), `disciplinaryId` on terminate (checkCitable/citeInExit, field exitDisciplinaryId), suspensions shown in the unpaid-days proposal (no automatic deduction). The anonymity test found the platform's generic `rate_limit_windows` counter keeps an account-per-minute row for every API call; it carries no path or content and is stated on the screen. Not changed.
- Tests (in-memory Mongo, jsdom, mocked mail only): full backend 230 classes / 1,891 tests / 0 failures / 2 pre-existing skips; full frontend 189 files / 1,799 tests / 0 failures; vite build OK. New: HrCasesLinksApiTest 5, AnonymousReports.test.jsx 5, plus additions in Hr, Disciplinary, Roster, AttendanceRules, HrPayrollApiTest, HrAttendanceRosterApiTest.
- Not done: no browser, real MongoDB, live Stripe, load or security run; no new screen viewed on a display; KI-108/109/111/113 open. The invoice hotfix to main is NOT pushed and needs the user's yes.
- Next: remaining PARTIAL rows (63), one at a time.

## Checkpoint 2026-12-26 (HR-021 re-closed after review)
- Review found: suspension dates were taken from the record's validity (now explicit suspendedFrom/suspendedTo); notice understated what logs show (now says server, proxy and access logs may show the account used the page and when); instant email to HR gave away the filing minute (removed; Cases page shows an open count); HR actor not recorded (now recorded, HR-only); no-shift people's confirmed days could double with later unpaid leave (payroll now compares leave days at confirmation); exit response now returns the link.
- Rows closed since the last report: 2 (HR-016, HR-021) after two review rounds each. IMPLEMENTED_UNVERIFIED 72, PARTIAL 63.
- Tests (in-memory Mongo, jsdom, mail mocked except one scan class with the real mail service): full backend 231 classes / 1,894 tests / 0 failures / 2 pre-existing skips; full frontend 189 files / 1,800 tests / 0 failures; vite build OK.
- Not done: no browser, real MongoDB, live Stripe, load or security run; no screen viewed; KI-108/109/111/113 open. Invoice hotfix to main NOT pushed, needs the user's yes.
- Next: the next PARTIAL HR row, one at a time.

## Checkpoint 2026-12-26 (PAY-010)
- Rows closed this stretch: 1 (PAY-010 overtime from attendance, IMPLEMENTED_UNVERIFIED). IMPLEMENTED_UNVERIFIED 73, PARTIAL 62. No HR-module PARTIAL rows remain; the rest are other modules (Payroll 20, CRM 7, etc.).
- Built: HrOvertimeFromAttendance (proposals from attendance, approval at workspace multipliers with daily minimum, never above attendance hours, never for self, once per person and month unless voided), `hr_overtime_policy`, `hr_overtime_approvals`; screen OvertimeFromAttendanceSection in Payroll. Overtime multipliers are the workspace's own policy, not statutory rates.
- Tests: full backend 231 classes / 1,895 tests / 0 failures / 2 pre-existing skips; full frontend 190 files / 1,805 tests / 0 failures; vite build OK. In-memory Mongo and jsdom only.
- Not done: breaks not deducted; no pre-approval or manager layer; no browser/real MongoDB/Stripe/load/security run; no screen viewed. Invoice hotfix to main NOT pushed, needs the user's yes.
- Next: next buildable PARTIAL row; statutory rows (PAY-020 to 027) need official sources.

## Checkpoint 2026-12-26 (PAY-010, PAY-002, PAY-001)
- Rows closed since the last report: 3 (PAY-010 overtime from attendance, PAY-002 pay changes, PAY-001 grades and structures; all IMPLEMENTED_UNVERIFIED, each after one or two advisor rounds). With HR-009, HR-008, HR-015, HR-016, HR-021 earlier in this request that is 8 rows. Counts: see inventory (IMPLEMENTED_UNVERIFIED 75, PARTIAL 60).
- PAY-002: HrPayChanges is the only route to a pay version (pay screen, CSV file, promotion). Approval is a workspace setting (off by default, workspace admin only): proposer never approves (promotion proposer = whoever decided it), base-version check, resumable APPLYING, batch review/approve/reject, component/grade/structure columns in files, STALE_RUN after a late pay change.
- PAY-001: grades (bands; kept when none named; reason needed outside; NONE needs reason), structures (copied, never linked), on-screen edit, taxable flag control; taxable flag is used for statutory earnings (KI-114 open statutory question).
- Files: hr/payroll/HrPayChanges, PayChange, HrPayStructures, PayGrade, PayStructure; HrPayroll (prepareVersion/insertVersion), HrPromotions (grade fields), HrController endpoints /payroll/pay-changes, /grades, /structures; frontend PayChangesSection, PayGradesSection, PayrollView, PromotionProposalsSection.
- Database: new collections pay_changes, pay_grades, pay_structures (unique name indexes on the last two); new fields on pay_assignments (proposedBy, changeId, gradeId, structureId, gradeException, gradeRemoved) and hr_promotion_proposals (payGradeId, payGradeException).
- Tests (in-memory Mongo, jsdom, mail mocked): full backend 231 classes / 1,912 tests / 0 failures / 2 pre-existing skips; full frontend 192 files / 1,828 tests / 0 failures; vite build OK.
- Not done: no browser, real MongoDB, live Stripe, load or security run; no screen viewed on a display; KI-108/109/111/113/114/115 open. Statutory rows PAY-018/020-027 need official sources. Invoice hotfix to main NOT pushed, needs the user's yes.
- Next: remaining PARTIAL rows without external input (Payroll PAY-003/008/009/011-013/015-017/019, CRM 7, Accounting 2, singles in other modules).


## Checkpoint 2026-12-26 (PAY-009)
- Phase: Payroll PARTIAL rows. Module: Payroll. Last completed: PAY-009 (IMPLEMENTED_UNVERIFIED). Next buildable: PAY-003 input cut-off dates (calendars weekly/fortnightly are a larger redesign), PAY-008, PAY-011, PAY-012, PAY-013, PAY-015, PAY-016, PAY-017, PAY-019.
- Files: PayAdjustment, PaySettings, Payslip, PayStatutory, HrPayroll, HrOvertimeFromAttendance, HrController, PayrollView.jsx, OneOffImport.jsx, api/hr.js and tests. No new collections.
- Tests: backend 231 classes / 1,921 tests / 0 failures / 2 skipped (pre-existing); frontend 192 files / 1,832 tests / 0 failures; vite build OK. No browser, real MongoDB, Stripe, load or security run.
- Decision: one administrator may void another person's approved one-off (see DECISIONS.md). Main untouched (2ed4904a); invoice hotfix to main still needs the user's yes.

## Checkpoint 2026-12-26 (PAY-003 partial)
- PAY-003 stays PARTIALLY_IMPLEMENTED: input cut-off day built (setting, workspace-admin override, covers one-offs, overtime, approvals); weekly/fortnightly/per-group calendars NOT built.
- Tests: backend 231 classes / 1,923 / 0 failures / 2 skipped (pre-existing); frontend 192 files / 1,833 / 0 failures; vite build OK. In-memory only.

## Checkpoint 2026-12-26 (PAY-011, PAY-012 closed; PAY-008, PAY-013, PAY-015 partial)
- Rows closed this round: 2. PAY-011 (loans/advances with interest, payout record, settlement recovery through the loan account, undo settlement) and PAY-012 (claim categories with limits, taxable flag, receipts; benefit enrolments charged on payslips) are IMPLEMENTED_UNVERIFIED after advisor review. PAY-013 (notice pay/recovery, exit bonus, settlement statement PDF), PAY-015 (configurable generic bank file layout) and PAY-008 (arrears split, already-paid baseline, recoveries to salary expense) stay PARTIALLY_IMPLEMENTED.
- Files: hr/payroll HrPayroll, PayStatutory, PayAdjustment, PaySettings (benefitsInPayroll, BankLayout), PayClaim, PayClaimCategory (new, collection pay_claim_categories), PayrollRun.benefitsStamp, PayLoan/PayLoanInstalment/PaySettlement fields, PayslipPdf.renderSettlement; HrController endpoints (claim-categories, claims/{id}/receipts, loans payout, settlement undo/statement); frontend PayrollView.jsx (BankLayoutEditor, claim categories, receipts, settlement/loan screens), api/hr.js.
- Database: new collection pay_claim_categories (unique organizationId+nameKey); new fields on pay_claims (categoryId, receipts), pay_adjustments (arrears, arrearsMonth, arrearsPart, salaryRecovery, deductionRefund, reimbursementTaxable), pay_loans, pay_settlements, pay_runs (benefitsStamp), pay_settings (benefitsInPayroll, bankLayout). Payslip line sources RECOVERY and DEDREFUND, BENEFIT.
- Tests (in-memory Mongo, jsdom, mail mocked), FULL suites on final code: backend 231 classes / 1,950 tests / 0 failures / 2 skipped (pre-existing); frontend 192 files / 1,839 tests / 0 failures; vite build OK. Not run: browser, real MongoDB, live Stripe, load, security; no new screen viewed on a display.
- Defects open: KI-108 (intermittent RecordMeetingPanel test), KI-109, KI-111, KI-113 (now also payroll claim receipts), KI-114 (professional tax base question), KI-115, KI-116 (earlier settlement loan recoveries credited deductions payable; needs the user/an accountant), KI-117 (earlier notice and arrears recoveries credited deductions payable; needs the user/an accountant).
- Decisions: see DECISIONS.md (PAY-011/012/008/015 entries).
- Waiting on the user: bank-specific formats (NEFT/ACH/SEPA) need the user's bank and its official spec; statutory effects of arrears, tax on settlement and gratuity need official rules; invoice workspace-check hotfix to main still needs the user's yes (main untouched at 2ed4904a).
- Immediate next task: remaining PARTIAL rows without external input (PAY-016, PAY-017, PAY-019, CRM/Accounting singles); leave/attendance corrections for arrears (PAY-008) and per-group pay calendars (PAY-003) are the stated gaps.

## Checkpoint 2026-12-26 (evening)
Phase: finishing remaining inventory rows that need no decision from the user. Branch setup/project-memory; main untouched at 2ed4904a.
Rows closed this round: 2 (PAY-016 bank statement check, PAY-019 payroll analytics; both IMPLEMENTED_UNVERIFIED after advisor review). Built but row stays PARTIAL: PAY-017 (proof files on tax declarations; calculation still ignores declarations), ACC-012 (per-account cash flow section; PDF/XLSX export and stored balances not built).
Files: payroll/PayBankMatch.java (new), HrPayroll.java, Payslip.java (line overtime flag), PayrollRun.java (bank match summary), HrController, AccSettings/AccPeriods/AccReports/AccountingController, PayrollView.jsx, SetupView.jsx, api/hr.js, api/accounting.js and tests.
Database changes: PayrollRun bankMatch* fields; Payslip.Line.overtime; PayDeclaration.proofs; AccSettings.cashFlowClasses (all optional, no migration).
Tests: full backend 232/1,960/0 failures/2 skipped; full frontend 192/1,843/0; vite build OK.
Remaining PARTIAL rows (55): almost all need either the user's input, an official source or credentials (statutory PAY-018..027, INT-010, SUB-010 gateway, CTR-010 provider signing, I18N-010 native review), or are large new features (PAY-003 other calendars, CRM-009/011/013, COM-010, DOC-010, LMS-010, etc.). Not faked.
Reserved for the user: invoice workspace-check hotfix to main (not approved), KI-116/KI-117 correcting journals, bank's official file spec (NEFT/ACH/SEPA), official rules (gratuity, settlement tax, arrears statutory treatment).
Outstanding defects: KI-108 (intermittent RecordMeetingPanel test), KI-109, KI-111, KI-113 (now includes tax declaration proofs), KI-114..KI-117.
Immediate next task: user decisions above, then real MongoDB/browser run.

## Checkpoint 2026-12-26 (late)
AUT-010 (stays PARTIAL): TASK_ASSIGNED and TASK_OVERDUE automation triggers now fire (TaskService, new service/TaskOverdueJob, Task.overdueFiredFor). Test TaskAssignedAutomationTest 2 pass. Full backend re-run: 233/1,962/0 failures. Frontend untouched.

## Checkpoint 2026-12-27 (user's list of 29 rows)
- Phase: closing partial rows one at a time with advisor review. Module: cross-module. Last completed: PLN-010. Next: pick the next row from /tmp/docs/rem.json (smallest gap that needs no outside input); candidates reviewed and judged unbuildable here: UI-010, BRD-010, MOB-010, PERF-010 (need a display or load test), PAY-003, INV-001, AI-010, BI-010, LCD-010, CMD-010, PRF-010, LMS-010, FRM-010, EXP-010, REC-001, DOC-010, PRC-001, ACC-011 (each has a named external or design input); FLW-010, CRM-020, ACC-012 large.
- Closed (IMPLEMENTED_UNVERIFIED): CRM-015 (automatic steps, survey trigger; e-mail result honoured), CRM-017 (approval engine; approver view, record name), AST-010 (QR, relationships, discovery inbox, disposal journal, PO registration with stock posting), MFG-010 (shop-floor terminal, subcontracting flow, rate help), PLN-010 (formulas, ledger actuals, budget publishing and Accounting Budget report, April-March years, departments, people plan). Earlier: PAY-016, PAY-019.
- Files modified: backend assets/AssetLinks, AssetService, accounting AccJournals, AccReports, AccountingController, inventory/InvPosting, planning/PlanService, PlanFormula, PlanController, mfg/MfgService, crm CrmSuccessPlans, CrmApprovals, CrmApprovalRequest; frontend components/AssetLinksPanels, pages AssetsPage, PlanningPage, ManufacturingPage, crm AutomationView, CrmLayout, accounting BudgetView, App.jsx, api ops/accounting.
- Database changes: new collections ast_relations, ast_discovered, crm_approval_requests, crm_success_settings, acc_budgets; new fields on assets (openingAccumulated, openingThrough, disposal.*), plans (startMonth, scenario team), plan actuals (source).
- Tests: full backend 238 classes / 2,010 tests / 0 failures / 2 skipped; full frontend 196 files / 1,865 tests / 0 failures; vite build OK (see TEST_STATUS). Not run: browser, real MongoDB, live Stripe, load, security.
- Outstanding defects: KI-108, KI-109, KI-111, KI-113 to KI-119 (new: KI-118 Procurement foreign-currency stock, KI-119 ledger expense includes non-cash).
- Decisions waiting for the user: (a) hotfix of the invoice workspace-check bug to main yes/no; (b) accountant's view/correcting journals for KI-116 and KI-117; (c) bank's official file spec for NEFT/ACH/SEPA; (d) official rules for gratuity, settlement tax, statutory arrears; AI-actions approval design (CRM-026); native-language review (I18N-010). No PR to main until all features are done (user decision); main is untouched at 2ed4904a.
- Immediate next task: choose the next row from the list above after reading its requirement section.

## Checkpoint 2026-12-27 (ACC-012 exports)
- Added AccExport (xlsx via POI, pdf via PDFBox), GET /api/accounting/reports/export, FileButtons on the four statements. Tests: AccountingExportApiTest 4, FileButtons.test 2, AccountingApiTest and AccountingCashFlowApiTest pass. Full suites not re-run after this change (last full: backend 2,010 / frontend 1,865).
- ACC-012 stays partial: stored period balances not built (needs an invalidation design for back-dated postings in open periods; KI-012).

## Checkpoint 2026-12-27 (PAY-003 pay calendars)
- Phase: closing partial rows one at a time. Module: Payroll. Last completed: PAY-003 (IMPLEMENTED_UNVERIFIED after two advisor reviews; a pushed leaver bug was then fixed). Next: CRM-015, CRM-017, AST-010, MFG-010, PLN-010 (read each row's full limitations against its requirement and build what is buildable).
- Files: hr/payroll PayCalendar, PayCalendarMember, PayCalendars, HrPayroll, PayrollRun, Payslip, PayStatutory, HrIndexes, PayslipPdf; hr/app HrAttendanceLopService; HrController; frontend PayCalendarsSection, PayrollView, api/hr.js. No new collections beyond pay_calendars and pay_calendar_members.
- Tests: HrPayCalendarApiTest 27 pass; HrPayrollApiTest 55, Posting 30, Statutory 17, Encashment 13, Promotion 16, attendance 11 pass unmodified; frontend PayCalendars 6, Payroll pass. Full suites: see TEST_STATUS. No browser, real MongoDB or live run.
- Decisions: any-date calendar moves with membership windows, one input period per month, weekly unpaid days from attendance refused. Defects: KI-120. No PR to main; invoice-workspace hotfix to main NOT approved.

## Checkpoint 2026-12-27 (PAY-003 closed; CRM-015, CRM-017, AST-010, MFG-010, PLN-010 extended)
- Phase: closing partial rows one at a time with advisor review. Module: cross-module. Last completed feature ID: PAY-003 (the only newly closed row; IMPLEMENTED_UNVERIFIED). Next feature ID: next row from the user's list of 29 that needs no outside input (see PENDING_FEATURES.md).
- Extended, not closed: CRM-015 (automatic steps, event-waiting steps), CRM-017 (deadlines, reminders, cover, e-mailed link; link dies if the approver left), AST-010 (declining balance, method locked after posting), MFG-010 (scan-or-type order lookup, printable order barcode), PLN-010 (per-line ledger accounts and "Lines against the ledger" report; type and group checks).
- The pushed PAY-003 (7ddd78b3) had a leaver bug (KI-121); fixed in 05f84a60, goes out with this push.
- Files modified: hr/payroll PayCalendars, HrPayroll; crm CrmSuccessPlans, CrmDeskPlus, CrmApprovals, CrmAutomation, CrmApprovalRequest, RuleEngine, CrmApprovalLinkController (new), CrmCommercialController, SecurityConfig; assets AssetService; planning PlanService, PlanController; frontend PayCalendarsSection, PlaybookEditor, SuccessPlans, ApprovalLinkPage (new), ApprovalCover (new), AutomationView, App.jsx, AssetsPage, ManufacturingPage, PlanningPage, api/crm.js, api/ops.js.
- Database changes: crm_approval_cover (new); approval steps gain askedAt/remindedAt/decidedBy/decidedVia/tokenHash/tokenExpiresAt; plan steps gain auto/autoArg/waitFor/eventAt; assets gain depreciationMethod/decliningRatePct; plan lines gain accounts.
- Tests: full backend 241 classes / 2,060 tests / 0 failures / 2 skipped; full frontend 199 files / 1,880 tests / 0 failures; vite build OK (commit 06a80ceb). Not run: browser, real MongoDB, live Stripe, load, security.
- Outstanding defects: KI-108 (intermittent RecordMeetingPanel test), KI-109, KI-111, KI-113 to KI-121.
- Decisions waiting for the user: (a) invoice workspace-check hotfix to main yes/no (NOT on main; main stays 2ed4904a); (b) accountant's view for KI-116/KI-117; (c) bank's official file spec for NEFT/ACH/SEPA; (d) official rules for gratuity, settlement tax, statutory arrears; also CRM-026 approval design and I18N-010 native review.
- Immediate next task: pick the next row from the user's list that needs no outside input, read its requirement section first.

## Checkpoint 2026-12-27 (BI-010, CRM-020, FLW-010, AUT-010)
- Phase: extensions in the agreed order. Last feature IDs: BI-010, CRM-020 (closed IMPLEMENTED_UNVERIFIED), FLW-010, AUT-010 (both still PARTIAL). Next: PRC-001, then INV-001.
- Files: util/TablePdf, crm/app/CrmDashboards + CrmSavedReports + CrmContext.isMember, bi/BiJobs + BiDashboards + BusinessOverview, flow/FlowLinks + FlowService, service/AutomationService + AutomationRetryJob + AutomationEvents, Goal/Sprint/ProjectService (events); frontend BiDashboards, CrmDashboards, MiniCharts, WorkflowsPage, Automations.
- Database: new collection automation_retries; new fields on automations (retryMax, retryDelayMinutes, lastFailureMailAt); workflow instances gain refs and per-stage evidence; crm saved reports gain recipients; bi dashboards/subscriptions.
- Tests: see TEST_STATUS 'final 2'. Backend 2,099 pass, frontend 1,897 pass.
- Defects: KI-122, KI-123 fixed; earlier open list unchanged (KI-108, KI-109, KI-111, KI-113 to KI-121).
- Decisions waiting on the user: invoice hotfix to main; accountant view of KI-116/KI-117; bank file specs; statutory rules for gratuity/settlement/arrears; AI-actions approval design; native-language review. No PR to main until all features are done.

## Checkpoint 2026-12-27 (PRC-001, INV-001)
- Phase: extensions in the agreed order. Last feature IDs: PRC-001, INV-001 (both still PARTIAL; rows closed in this stretch: none). Next: pick the next row that needs no outside input.
- Files: procurement/PrcBilling, PrcReceipt, ProcurementController; inventory/InvPosting, InventoryController; frontend OrderBilling, StockPosting, ProcurementPage, api/ops.
- Database: new prc_settings, prc_payments; prc receipts gain invoiceFile; inv_settings gains byCategory/byWarehouse; inv_postings gain reversed/reversalEntryId/reversalReason (reversed months archived under a new _id).
- Tests: PrcPaymentsAndToleranceApiTest 4, InvStockAccountsAndReversalApiTest 3, OrderBilling.test 3, StockPosting.test 4; full suites see TEST_STATUS 'final 3'.
- Decisions waiting on the user: invoice hotfix to main (NOT approved, main stays 2ed4904a); accountant view of KI-116/KI-117; bank file specs; statutory rules; AI-actions approval design; native-language review.
- Immediate next task: next row from the user's list.

## Checkpoint 2026-12-28 (client resilience)
Phase: client bug fix, outside the feature rows. Module: frontend shell, Meetings, service worker. Rows closed: none. Last feature ID: CRM-020 (unchanged). Next: PRC-001/INV-001 gaps or the group-1 batches.
Files: App.jsx, main.jsx, index.html, public/sw.js, vercel.json, api/client.js, utils/{safeStorage,compat,lazyWithRetry,cleanResponse,staleApp}.js, components/{PageErrorBoundary,ui/SafeSection}.jsx, pages/{AiMeetingAssistant,Dashboard,Docs,FilesPage,ProcurementPage,WorkflowsPage,ShopPage,ChatToolsPage}.jsx, plus tests. Database changes: none.
Tests: 207 files / 2,187 passed; build OK. Defects open: KI-125; cause on the client's machine unconfirmed until the `[client-error]` log line is seen.
Decisions: nothing pushed to main; user to answer yes/no. Immediate next task: await the log lines and the main yes/no, then continue the partial rows.

## Checkpoint 2026-12-29 (35-row coding request, batch 1: payroll)
User asked to code the 35 listed rows. 12 (PAY-001, 002, 009, 010, 011, 012, CRM-015, 017, MFG-010, AST-010, PLN-010, TIM-010) were already IMPLEMENTED_UNVERIFIED; 23 are PARTIAL. Batches: 1 payroll (PAY-013, 017, 020, 021, 024, 025, 027), 2 finance/ops (ACC-012, EXP-010, INV-001, PRC-001), 3 people/service (REC-001, PRF-010, SUP-010, DOC-010), 4 builders (FRM-010, BRD-010, DEV-010, LCD-010), 5 platform (AI-010, FLW-010, CMD-010, PERF-010).
Batch 1 so far: PAY-025 bonus run (PayBonusRun, HrPayroll.bonusRun*, HrController /payroll/bonus-runs, StatutorySection screen); PAY-024/013 gratuity inside the settlement (PaySettlement.gratuityAmount, PayrollView gratuity select). Rows closed: none (all still PARTIAL; reasons in inventory limitations). Not started: PAY-017 (year-end lock, proof-required option), PAY-020/021/027 (official ECR, ESIC, challan formats and the EPS split are not on file).
Database: new collection pay_bonus_runs (unique sparse index activeKey); pay_settlements gains gratuityAmount, gratuityTaxable.
Tests: backend hr.* package 387 tests 0 failed (in-memory Mongo); frontend 207 files / 2,192 passed; vite build OK.
Next: finish PAY-017, then decide PAY-020/021/027 with the user (sources), then batch 2.

## 2026-12-29 (35-row coding request, batch 1 close-out: payroll)
- Phase: coding-complete pass over 35 rows; Module: payroll. Commits on setup/project-memory: 0729d7b6, 7f2ef117, and the batch-1 close-out commit after it. Nothing pushed to main.
- Built: bonus run (overlap claims, full-rate ceiling, leavers, aboveCeiling option); settlement gratuity; PAY-017 year lock, proof-required setting, reminders; PAY-027 filing register (PayFiling, /payroll/filings); FilingRegister.jsx.
- PAY-020/021: official sources attempted (EPFO home had no spec text; ESIC unreachable). Nothing written from memory.
- Tests (in-memory Mongo only): backend hr.* passed before the PAY-017/027 additions; HrPayrollApiTest 58/58 and StatutoryPayrollApiTest 20/20 after; frontend 208 files / 2,194 tests passed, vite build OK. Two unhandled errors in the vitest run come from OverdueImpactCard/canvas teardown, not from changed files.
- Open: KI-126 (one-offs count in 50% test), KI-127 (above-ceiling reading), settlement PDF gratuity line unverified by test.
- Next: Batch 2 (ACC-012, EXP-010, INV-001, PRC-001), then batches 3-5.

## Checkpoint 2026-12-29 (Batch 2: finance and operations)
- Batch 2 rows (coding done): ACC-012 (aggregated reports), EXP-010 (unpost, per-category accounts, employee payables), INV-001 (batch/serial/expiry, FEFO, landed cost), PRC-001 (requisitions with budget check, RFQ comparison and award). Batch 1 (payroll) pushed earlier.
- Files: AccReports, ExpenseService/Controller, inventory/* (InvLot new), procurement/PrcSourcing (new), ProcurementController; frontend ExpensePage, InventoryPage, SourcingPanel (new), ProcurementPage, api/ops.js.
- DB: new collections inv_lots, prc_requisitions, prc_rfqs; InvItem tracking fields; Expense postRevision/postHistory.
- Tests (in-memory Mongo only): ExpensePostingApiTest 6, InvLotsApiTest 3, PrcSourcingApiTest 3, AccountingScaleApiTest 1, accounting.* and ops.* suites BUILD SUCCESSFUL; frontend full run 210 files / 2,206 tests passed, vite build OK (pre-existing unhandled canvas errors).
- Also shipped to main separately (branch feature/calendar-recurring-meetings, 40f2aaa5, user approved): Calendar recurring meetings.
- Awaiting user: invoice workspace-check hotfix yes/no; KI-126/KI-127; accountant view KI-116/117; Cloudflare yes/no; client-error log lines.
- Next: Batch 3 (REC-001, PRF-010, SUP-010, DOC-010).

## Checkpoint 2026-12-29 (Batch 3: people and service)
- Coded: REC-001 (public careers page + apply form, hiring costs, cost per hire: RecCareers, RecCareerSite, RecCost, CareersPublicController, SecurityConfig permit /api/public/careers/**, CareersAndCosts.jsx, CareersPage.jsx, route /careers/:key); PRF-010 (goal links on reviews: PerfService.linkGoals, PUT /api/hr/perf/reviews/{id}/goals, ReviewGoalLinks.jsx); SUP-010 (support tiers: CrmSlaTiers, CrmServiceDesk.tiers/saveTiers/targetsFor, GET/PUT /api/crm/sla-tiers, SlaTiersPanel.jsx); DOC-010 (search inside plain-text files: FileItem.Ver.text, FilesService.searchableText).
- DB: new collections rec_costs, rec_career_sites, crm_sla_tiers; hr_reviews.goalIds; versions[].text on files.
- Tests (in-memory Mongo): RecCareersApiTest 3, HrPerformanceApiTest 4, CrmSlaTiersTest 3, FilesApiTest 5; hr.* + crm.* + files.* BUILD SUCCESSFUL; frontend full run 212 files passed (after fixing one lint-style test), vite build OK.
- Next: Batch 4 (FRM-010, BRD-010, DEV-010, LCD-010).

## Checkpoint 2026-12-29 (Batch 4: builders)
- Coded: FRM-010 custom pattern validation (FormLogic.customPattern/fullMatch, FormService, FormsPage.jsx fields). Not built: BRD-010, DEV-010, LCD-010 (large or external; see inventory notes). Auto-conversion of public form submissions deliberately not built: needs a decision.
- Tests: FormsApiTest 5, forms.* + LowCodeApiTest pass; frontend 2,220/2,221 in the full run, the one failure (RecordMeetingPanel, KI-099 flaky) passes alone; vite build OK.
- Next: Batch 5 (AI-010, FLW-010, CMD-010, PERF-010).

## Checkpoint — Batch 5 (partial), 2026-12-29
- Phase: coding batches. Module: AI governance, command centre.
- AI-010: per-person monthly token limit (AiLimits.perUserMonthlyTokenCap, AiUsage.userEmail, refusal when one person is over, 30 s cache); settings field in AiGovernancePage. Limitation: calls from background jobs with no signed-in user are not counted per person.
- CMD-010: attention list now also counts purchase orders awaiting approval, pending leave requests, pending HR detail changes (managers only, tenant-scoped).
- FLW-010 and PERF-010: nothing new built; still open.
- Files: aigov/*, aigov/AiGovernanceApiTest, command/CommandService, ops/FlowsCommandApiTest, pages/AiGovernancePage.jsx.
- Database changes: none (new optional fields only).
- Tests (in-memory Mongo): AiGovernanceApiTest 5/5, FlowsCommandApiTest 6/6; frontend full 213 files / 2,221 tests passed; vite build OK.
- Next: FLW-010 / PERF-010 pieces, then testing phase.

## Checkpoint — Batch 5 close-out, 2026-12-29
- PERF-010: audit-log CSV export streams in pages (ActivityLogController, ActivityLogRepository paged query). Un-dated export still capped at newest 10,000. Other CSV exports still in-memory (KI note: candidates payroll, attendance, BI, forms).
- FLW-010: nothing new built this batch (remaining: further cross-module proofs).
- Tests: AuditCoverageTest 7/7, AuditChainIntegrityTest 5/5, AccessScopeTest 37/37 (in-memory Mongo).
- Next: FLW-010 further proofs, other streaming exports, then testing phase.

## Checkpoint — Batch 6 (FLW-010 / PERF-010 follow-up), 2026-12-29
- PERF-010: project-time CSV (WorkSessionService.exportEach, no more silent 20,000 cut) and form-response CSV (FormService.exportCsv(Appendable), no more silent 5,000 cut) stream 1,000 rows per page.
- FLW-010: FlowLinks.Kind PURCHASE_ORDER and EXPENSE_CLAIM (needs manager of procurement / expense module via OpsContext); steps proven: PROCURE_TO_PAY Approval/Purchase order/Goods receipt; EXPENSE_TO_REIMBURSEMENT Receipt/Expense claim/Approval/Reimbursement/Accounting. WorkflowsPage pickers added.
- Tests (in-memory Mongo): backend ops.* + forms.* + project.* + audit.* 220 passed, 0 failed; frontend 213 files / 2,222 tests passed; vite build OK.
- Still open: streaming for payroll/attendance/BI/assets/expense/marketing-list CSVs; other cross-module proofs; caching, job review, indexing, partitioning, tracing.

## Checkpoint — Batch 7, 2026-12-29
- PERF-010: OpsStore.each (paged read), AssetService.registerCsv and ExpenseService.payableCsv stream every row (were cut at 5,000). ExportStreamingApiTest 2/2.
- FLW-010: PROCURE_TO_PAY Supplier bill (prc_receipts.billId) and Payment authorization (prc_payments for the order) proven from the linked purchase order. FlowLinksApiTest 9/9.
- Tests (in-memory Mongo): backend ops.* + assets.* + expense.* 190 passed, 0 failed. No frontend change.
- Still open: attendance and marketing-list exports (in-memory), other cross-module proofs (order-to-delivery, manufacturing, goal-to-result, meeting-to-execution), caching/job review/indexing/partitioning/tracing.

## Checkpoint — Batch 8, 2026-12-29
- PERF-010: marketing-list export no longer silently cut at 5,000 (limit 100,000, then EXPORT_TOO_LARGE refusal, CrmMarketingPlus.EXPORT_LIMIT). CrmMarketingExportTest 1/1. Attendance export unchanged (no cut-off; still in memory).
- FLW-010: ORDER_TO_DELIVERY proofs from a linked shop order (Customer order, Shipment, Delivery confirmation, Payment); Kind SALES_ORDER; picker on Workflows page. FlowLinksApiTest 10/10.
- Tests (in-memory Mongo): crm.* + attendance.* BUILD SUCCESSFUL; frontend 213 files / 2,222 tests; vite build OK.
- Still open: attendance in-memory build, further proofs (manufacturing, goal-to-result, meeting-to-execution, remaining hand steps), caching/job review/indexing/partitioning/tracing.

## Checkpoint — Batch 9, 2026-12-29
- FLW-010: MANUFACTURING (production order), MEETING_TO_EXECUTION (meeting), GOAL_TO_RESULT (goal) proofs in FlowLinks; pickers on WorkflowsPage; meetings use workspaceId (FlowLinks.orgField). FlowLinksApiTest 13/13.
- PERF-010: background-job review by reading (KI-128) and infrastructure-dependent items recorded (KI-129). No code change for them.
- Tests (in-memory Mongo): FlowLinksApiTest 13/13; frontend 213 files / 2,222 tests; vite build OK.
- Still open: remaining hand-ticked steps; PERF-010 caching/indexing/partitioning/tracing/load test (need infrastructure or real data); attendance export in memory.

## Checkpoint — CRM-015 / CRM-017 / CRM-026, 2026-12-30
- Current phase: coding batches (decisions workbook received 2026-12-30; verbatim in USER_DECISIONS_2026-12-30.md).
- Built: central approval engine (approvals package, /api/approvals, pages /approvals and /approval/:token), CRM bridge (CrmApprovalBridge + guard in CrmApprovals), departure/role-change reroute hooks (TeamMemberService, ScimController, HrService.terminate), AI Action Policy + proposal/approval/execution/rollback (aiaction package, /api/crm/ai-actions, page /ai-actions), CRM-015 claim + step identity fix.
- Files: backend approvals/*, aiaction/*, crm/app/CrmApprovalBridge, CrmApprovals, CrmAutomation, CrmContext.forSubject, CrmSuccessPlans, AccessGatePolicy, RoleGuardFilter, SecurityConfig, TeamMemberService, ScimController, HrService; frontend api/approvals.js, pages MyApprovalsPage / ApprovalHubLinkPage / AiActionsPage, App.jsx, navConfig.js.
- DB changes: new collections ap_cases, ap_delegations, ap_alternates, ai_actions, ai_action_policy, crm_survey_plan_claims; new fields on crm_approval_requests (requestedBy, expiresAt, recordVersion, step.escalatedTo/addedBecause). No migration needed (all optional).
- Tests: see TEST_STATUS (in-memory Mongo only).
- Outstanding: KI-130/131/132; rows closed: 0 (all still carry limitations).
- Next task: work through the rest of the decisions workbook in batches (order: PAY-001, PRC-001/INV-001/MFG-010, PLN-010/ACC-012, FRM-010, TIM-010, REC-001, PRF-010, DOC-010, SUP-010, AUT-010, AI-010, CMD-010, BRD-010/LCD-010, FLW-010, PERF-010); statutory rows stay blocked on official documents.
- Waiting on user (unchanged): official statutory documents/formats, accountant answers (KI-116/117, KI-119), hardware for scanner tests, mailbox for e-mail-to-ticket, Git/CI access, Hostinger/client logs, deployment approvals (invoice hotfix, Cloudflare window, reboot).

## Checkpoint — PAY-001, 2026-12-30
- Current module: Payroll (HR). Last completed feature ID: PAY-001 (still with limitations; rows closed 0). Next: PAY-009 commission plans, PAY-010 overtime, PAY-012 benefit proration, then INV-001, PRC-001, MFG-010 …
- Built: PayGrade.bands (dated, never past), PayComponent.eligibleGradeIds + eligibilityException, PayPlacementRule (+PayPlacement matcher, auto-grade when none chosen, placementException), delete-or-archive for grades/structures/rules, endpoints under /api/hr/payroll (grades/structures DELETE, placement-rules CRUD, placement-suggestion). Frontend: PayGradesSection (band start date, delete, rules).
- DB changes: pay_placement_rules (new); new fields on pay_grades, pay_components, pay_assignments.
- Tests: HrPayrollApiTest 62/62, HrPromotionProposalApiTest 16/16, PayGrades.test.jsx 8/8, vite build OK (in-memory Mongo/jsdom only).
- Outstanding: placement-rule picker for ids; no separate HR queue for exceptions (uses pay-change approval).

## Checkpoint — PAY-001 completion, 2026-12-30
- Closed the PAY-001 gaps: HR-style approval of exceptions (reuses pay-change approval, setting requireExceptionApproval), back-dated pay with reason + approval, bulk import with exceptions goes to approval, rule overlap refusal and rule immutability, structure/component grade eligibility check, designation/department pickers, exception reasons on pay form and approver list.
- Tests: backend hr.* run showed 401 tests with 1 failure; that class was fixed and rerun alone (the full hr.* suite is rerun at the end of the PAY-009/010/012 batch); HrPayrollApiTest 64/64 incl. 6 new PAY-001 tests; frontend Payroll/PayGrades/PromotionProposals pass. Existing hr test fixtures now set requireExceptionApproval=false (their data is dated 2025).
- Next: PAY-009, PAY-010, PAY-012, then INV-001, PRC-001, MFG-010.

## Checkpoint — PAY-009, PAY-010, PAY-012, 2026-12-30
- Current phase: coding batches (decisions workbook). Current module: Payroll (HR). Last completed feature ID: PAY-012 (all three are complete in code; rows closed: 0, each still carries limitations; see KI-133/134/135). Next feature ID: INV-001 (then PRC-001, MFG-010).
- Completed: PAY-009 commission plans, credits, statements, approval, two-person void; PAY-010 per-day overtime requests with attendance evidence, approval, caps, rounding, pay or comp leave, dated statutory rule data; PAY-012 day-based benefit charging with plan exceptions, back-dated changes with second approval and catch-up/refund lines, dated benefit tax rules.
- Commits (local branch setup/project-memory): 03ad7f77, 67b8b581, 5a96f701 (PAY-009); eb58c518, ce8cff6d (PAY-010); 7dba11d7, 4cd9b57c (PAY-012); plus a PAY-010 test commit and this docs commit.
- Files: backend hr/payroll (HrCommission, HrPayroll, PayStatutory, Payslip, PayBenefitChange, PayBenefitTaxRule, PayOvertimeRule/Request, PayCommission*), hr/app (HrOvertimeRequests, HrBenefitChanges, HrBenefits, HrIndexes), hr/web controllers; frontend CommissionSection, OvertimeRequestsSection, BenefitChangesSection, BenefitsView, PayrollView, AttendanceView, api/hr.js.
- DB changes: new collections pay_commission_plans, pay_sales_credits, pay_commission_statements, pay_overtime_rules, pay_overtime_requests, hr_overtime_profiles, hr_overtime_comp_bank, pay_benefit_changes, pay_benefit_tax_rules; new fields on hr_benefit_plans (prorationMode, prorationReason) and payslips (taxableBenefit, taxableBenefitRecurring); unique sparse index on pay_overtime_requests.slotKey and pay_benefit_changes.slotKey (created at startup by HrIndexes). No migration: plans without a mode are charged by days, which changes what existing benefit plans charge for a part month.
- Tests: see TEST_STATUS (backend 605, frontend 232 files, 2,353 tests pass; vite build OK, 0 failures; in-memory Mongo/jsdom only).
- Outstanding defects: KI-133, KI-134, KI-135 (listed there); none of the three has had official tax or overtime rules, payroll or accountant sign-off, or a real MongoDB run.
- Decisions: see DECISIONS "PAY-009 / PAY-010 / PAY-012".
- Immediate next task: INV-001, then PRC-001, MFG-010, PLN-010/ACC-012, FRM-010, TIM-010, REC-001, PRF-010, DOC-010, SUP-010, AUT-010, AI-010, CMD-010, BRD-010/LCD-010, FLW-010, PERF-010. Statutory rows stay BLOCKED.
- Waiting on user (unchanged): invoice hotfix go-ahead for main (NOT pushed); official statutory documents and formats; accountant answers (KI-116/117/119); bank NEFT/ACH/SEPA spec; native-language review (I18N-010); HTTP allowlist and credential vault (AUT-010); Cloudflare window; careers confirmation e-mail; form auto-convert; LCD-010 lookup; client [client-error] logs; server reboot pending; client IP 103.163.65.41 blocked by Hostinger until about 10:03 IST 31 Dec; PERF-010 infra (KI-129); multi-instance job lock (KI-128); scanner hardware; mailbox for e-mail-to-ticket; Git/CI access.

## Checkpoint — PAY-011/013/017/020/021/024/025/027 + KI-126/127, 2026-12-30
- Phase: coding batches. Module: Payroll (HR). Last feature ID: PAY-027; rows closed: 0 (PAY-011 set back to PARTIAL; others PARTIAL with limitations). PAY-001 was already complete in code.
- Built: loan changes + contra corrections; settlement preview/approval/receipt; declaration rules + reconciliation; file-layout engine, exports linked to filings; ESI exemption/disability/period; gratuity/leave exemption rules; bonus surplus schedules; old-regime age-band slabs; screens PayrollCompliance.jsx and settlement UI.
- Files: backend hr/payroll (HrBonusSurplus, HrDeclRules, HrStatExports, HrPayroll, PayStatutory, PayStatCatalogue and entities), hr/web controllers, StatutoryPayrollApiTest; frontend api/hr.js, pages/hr/PayrollCompliance.jsx, PayrollView.jsx, StatutorySection.jsx, tests.
- DB: new collections pay_bonus_surplus, pay_decl_rules, pay_formats, pay_exports, pay_filings, pay_loan_changes, pay_settlements, pay_declarations, pay_bonus_runs; new fields on pay_stat_profiles, payslips, pay_filings.
- Tests: backend 631/0 failures; see TEST_STATUS. In-memory Mongo/jsdom only.
- Defects: KI-137 (code gaps), KI-136 flaky test, KI-126/127 sign-off.
- Behaviour changes for existing workspaces: typed gratuity taxable/lastMonthlyWage refused; gratuity/leave-encashment tax needs exemption rules when TDS on; exports/payments refuse without signed-off layout; interest loan changes need accountant sign-off; run approval blocked while settlement approval pending; ESI_PERIOD_RULE_MISSING; old regime needs DOB + age-band rule; ESI exemption needs evidence; surplus schedule needs closed fiscal year.
- Next: INV-001, PRC-001, MFG-010, PLN-010/ACC-012, FRM-010, TIM-010, REC-001, PRF-010, DOC-010, SUP-010, AUT-010, AI-010, CMD-010, BRD-010/LCD-010, FLW-010, PERF-010.
- Waiting on user: invoice hotfix go-ahead (NOT pushed); official documents and formats listed in KI-137; accountant answers KI-116/117/119; legal review of settlement template.

## Checkpoint 2026-12-30 (INV-001, PRC-001, MFG-010)
- Phase: owner's 35-row implementation batches. Module: Inventory, Procurement, Manufacturing. Last completed feature IDs: INV-001, PRC-001, MFG-010 (all PARTIALLY_IMPLEMENTED; rows closed: 0). Next: PLN-010/ACC-012, then FRM-010, TIM-010, REC-001, PRF-010, DOC-010, SUP-010, AUT-010, AI-010, CMD-010, BRD-010/LCD-010, FLW-010, PERF-010, PAY-002 (testing only), AST-010, EXP-010, DEV-010, I18N-010, KI-116/117.
- Files modified: inventory/{InvStock,InventoryService,InvValuation,InvFulfilment,InvMovement,InvPosting,InventoryController}; procurement/{ProcurementService,ProcurementController,PrcBilling,PrcBudgets,PrcPortal,SupplierPortalController,PrcOrder}; mfg/{MfgService,MfgController,MfgOperators,MfgSubcontract,MfgRates}; config/SecurityConfig (one public path); frontend api/ops.js, components/{ScanInput,InventoryFulfilment,ProcurementBudgets,MfgFloorExtras}, pages/{InventoryPage,ProcurementPage,SourcingPanel,ManufacturingPage,SupplierPortalPage}, App.jsx.
- Database changes (all additive; no migration of existing documents): inv_stock gains method and layers; inv_method_changes, inv_picks, inv_receipt_journals, prc_budget_lines, prc_budget_ledger, prc_budget_settings, prc_portal_users, prc_portal_sessions, prc_portal_settings, mfg_operators, mfg_operator_sessions, mfg_settings, mfg_sub_materials, mfg_rate_snapshots; prc_orders gains dimensions and budgetOverrideReason. No indexes were added (none tested on real MongoDB).
- Tests: see TEST_STATUS 2026-12-30. In-memory Mongo and jsdom only.
- Behaviour changes for existing workspaces: PO approval can be refused with OVER_BUDGET only where a budget line matches; send-out with a PO number now refuses PO_NOT_APPROVED / PO_SUPPLIER_MISMATCH and receive-back refuses OVER_PO and MATERIAL_AT_SUPPLIER; valuation changes refuse MONTHS_UNPOSTED / SPECIFIC_NEEDS_TRACKING; the per-receipt journal is off by default; saving stock accounts no longer wipes other inventory settings.
- Defects open: KI-138, KI-139, KI-140. Invoice workspace-check hotfix to main still awaits the owner's go-ahead (not pushed).
- Immediate next task: report to the owner; then PLN-010/ACC-012.

## Checkpoint 2026-12-30 (PLN-010, ACC-012)
- Phase: owner's 35-row implementation batches. Module: Accounting reports, Planning. Last completed feature IDs: ACC-012, PLN-010 (both PARTIALLY_IMPLEMENTED; rows closed: 0). Next: FRM-010, then TIM-010, REC-001, PRF-010, DOC-010, SUP-010, AUT-010, AI-010, CMD-010, BRD-010/LCD-010, FLW-010, PERF-010, PAY-002 (testing only), AST-010, EXP-010, DEV-010, I18N-010, KI-116/117.
- Files modified: accounting/app/{AccBalances (new),AccReports,AccJournals,AccIndexes}, accounting/web/AccountingController, planning/{PlnBudgets (new),PlanController}; frontend api/{accounting,ops}.js, pages/PlanningPage, pages/accounting/{ReportsView,SetupView,PeriodBalances (new)}, components/PlanningBudgets (new); tests AccountingScaleApiTest (4), PlanningBudgetsApiTest (8, new), PlanningBudgets.test.jsx (3, new), Accounting.test.jsx (+2).
- Database changes (additive): acc_period_balances (unique organizationId+month index), pl_budgets, pl_budget_versions; acc_budgets can now be written by an approved annual budget.
- Tests: see TEST_STATUS 2026-12-30 PLN-010 / ACC-012. In-memory Mongo and jsdom only; no real-MongoDB scale or load test.
- Behaviour changes for existing workspaces: general ledger and cash flow no longer refuse above 50,000 entries (TOO_LARGE is gone); the general-ledger response has new fields totalRows, page and size and returns at most 1,000 rows per page by default (up to 5,000), so API users who read all rows must page; the Ledger screen pages at 500 and its CSV fetches every page; trial balance and balance sheet use stored months when they exist; inserting an entry into a stored month marks it stale; approving an annual budget overwrites that year's budget in accounting.
- Defects open: KI-141, KI-142. Invoice workspace-check hotfix to main still awaits the owner's go-ahead (not pushed).
- Immediate next task: report to the owner; then FRM-010.

## Checkpoint 2026-12-30 (FRM-010)
- Phase/module: Forms. Last completed feature ID: FRM-010 (PARTIALLY_IMPLEMENTED, rows closed 0). Next: TIM-010, then REC-001, PRF-010, DOC-010, SUP-010, AUT-010, AI-010, CMD-010, BRD-010/LCD-010, FLW-010, PERF-010, PAY-002, AST-010, EXP-010, DEV-010, I18N-010, KI-116/117.
- Completed: consent, rate limit/challenge, scanned public uploads, receipt e-mail, auto-conversion rules with triage/dedup/routing, drag-and-drop builder.
- Files: backend forms/{FormScanner,ClamAvScanner,FormGuard,FormUploads,FormService,FormController}, ops/OpsModuleIndexes; frontend api/ops.js, FormRunner, FormFillPage, FormsPage; tests FormsAutomationApiTest, ClamAvScannerTest, FormsApiTest, FormsBuilder.test.jsx.
- Database: new collections frm_uploads, frm_rate, frm_challenges, frm_receipts; TTL indexes; index frm_responses(formId,dedupKey,createdAt).
- Tests: backend 2,328 pass/0 fail; frontend 2,313 pass; vite build OK (in-memory Mongo, jsdom only).
- Outstanding: KI-143 items; KI-141 flaky payroll settlement test did not recur.
- Immediate next: TIM-010.

## Checkpoint 2026-12-30 (TIM-010)
- Module: Time and scheduling. Last completed: TIM-010 (stays IMPLEMENTED_UNVERIFIED, rows closed 0). Next: REC-001, then PRF-010, DOC-010, SUP-010, AUT-010, AI-010, CMD-010, BRD-010/LCD-010, FLW-010, PERF-010, PAY-002, AST-010, EXP-010, DEV-010, I18N-010, KI-116/117.
- Files: backend timeplan/{TimeAttribution (new),TimePlanController,TimePlanService,InvoiceFromTime}, model/TimeLog, service/TaskService, controller/TimeTrackingController; frontend api/ops.js, components/timeplan/UnassignedTime.jsx, pages/SchedulePage.jsx; tests TimeAttributionApiTest, UnassignedTime.test.jsx.
- Database: new collection time_attributions; TimeLog fields attributedBy/At/Batch.
- Tests: backend 2,336 pass/0 fail; frontend 2,316 pass; vite build OK.
- Outstanding: KI-144 (access gate vs restricted finance profiles needs a decision).
- Immediate next: REC-001.

## Checkpoint 2026-12-31 (REC-001)
- Module: Recruitment. Last completed: REC-001 (PARTIALLY_IMPLEMENTED, rows closed 0). Next: PRF-010, then DOC-010, SUP-010, AUT-010, AI-010, CMD-010, BRD-010/LCD-010, FLW-010, PERF-010, PAY-002, AST-010, EXP-010, DEV-010, I18N-010, KI-116/117.
- Files: backend hr/recruit/{RecResumes,RecChecks (new),RecCareers,RecruitController,CareersPublicController,HrRecruitment,RecApplication,RecCareerSite}, hr/app/HrIndexes, hr/payroll/HrCommission, assets/{AssetLinks,AssetService}; frontend api/recruiting.js, pages/hr/{HiringRecords (new),CareersPage,CareersAndCosts,RecruitingView}; tests RecHiringApiTest, HiringRecords.test.jsx.
- Database: new collections rec_resumes (TTL on unclaimed), rec_emails, rec_checks, rec_check_consents, rec_check_providers, rec_audit; application trackingRef; career site acknowledge/privacyNotice.
- Tests: backend 2,346 (2 date-edge failures fixed and re-run); frontend 2,319 pass; vite build OK.
- Outstanding: KI-145.
- Immediate next: PRF-010.

## Checkpoint 2026-12-31 (PRF-010)
- Module: Performance / career paths. Last completed: PRF-010 (now IMPLEMENTED_UNVERIFIED: every code item in the decision exists; HR's real structure and wording sign-off missing; rows closed 0). Next: DOC-010, then SUP-010, AUT-010, AI-010, CMD-010, BRD-010/LCD-010, FLW-010, PERF-010, PAY-002, AST-010, EXP-010, DEV-010, I18N-010, KI-116/117.
- Completed: job families, role levels (IC/manager tracks), HR-owned competency matrix, personal paths and gaps, level from designation or HR-set with reason, growth plans from gaps, internal-only openings with employee apply/withdraw, career conversations, aspiration sharing controls.
- Files: backend hr/perf/{PerfCareers (new),PerfController,PerfModels,PerfService}, hr/recruit/{RecJob,HrRecruitment,RecCareers}, hr/app/HrIndexes; frontend api/hr.js, pages/hr/{CareerPaths (new),PerformanceView}; tests HrCareerPathsApiTest (7), CareerPaths.test.jsx (5).
- Database: new collections hr_job_families, hr_role_levels, hr_career_profiles; RecJob.internal; Plan.targetLevelId; OneOnOne.kind; events type CAREER_LEVEL_SET.
- Tests: backend 2,353 pass/0 fail; frontend 2,324 pass (1 pre-existing unhandled error from the error-boundary test); vite build OK.
- Outstanding: KI-146; invoice hotfix to main still awaits the owner's go-ahead; KI-144 decision.
- Immediate next: DOC-010.

## Checkpoint 2026-12-31 (DOC-010)
- Module: Files. Last completed: DOC-010 (now IMPLEMENTED_UNVERIFIED: every code item in the decision exists; production OCR/LibreOffice confirmation, container isolation, legal review of e-acceptance and browser check missing; rows closed 0). Next: SUP-010, then AUT-010, AI-010, CMD-010, BRD-010/LCD-010, FLW-010, PERF-010, PAY-002, AST-010, EXP-010, DEV-010, I18N-010, KI-116/117.
- Completed: local text extraction (PDF, docx, xlsx, pptx, text; OCR for pictures/scans where Tesseract exists), indexing queue + re-index of old files + background job, permission-aware content search, conversion (picture/text to PDF, picture formats, to text, Office to PDF via LibreOffice if present), backup/restore ZIP with checksum verification, approvals and e-acceptance tied to a version checksum, file audit trail, Files screens (searchable status, convert, approvals, Waiting for me, Index and backup).
- Files: backend files/{FileText,FileIndexing,FileConvert,FileBackup,FileApprovals,FileApproval,FileAudit,MemoryFile,FilesAdvancedController (new),FileItem,FilesService,FilesJobs,FilesIndexes,FilesController}, src/test/resources/application-test.properties (indexing auto off in tests); frontend api/ops.js, components/files/FilesExtras.jsx (new), pages/FilesPage.jsx; tests FilesContentApiTest (11), components/FilesExtras.test.jsx (4).
- Database: new collections file_approvals, file_audit, file_backups; FileItem.Ver textStatus/textMethod/textAt; FileItem.convertedFrom; indexes on versions.textStatus and the new collections.
- Tests: backend 2,364 pass/0 fail; frontend 2,328 pass (1 pre-existing unhandled error); vite build OK.
- Outstanding: KI-147; invoice hotfix to main still awaits the owner's go-ahead; KI-144 decision.
- Immediate next: SUP-010.

## Checkpoint 2026-12-31 (SUP-010)
- Module: Customer support. Last completed: SUP-010 (stays PARTIALLY_IMPLEMENTED, rows closed 0: no mailbox/connector, send-as not enforced on outgoing mail). Next: AUT-010, then AI-010, CMD-010, BRD-010/LCD-010, FLW-010, PERF-010, PAY-002 (testing only), AST-010, EXP-010, DEV-010, I18N-010, KI-116/117.
- Completed: customer portal login (invite, activate, login with lockout, sessions, disable), portal tickets/replies/catalog/help articles, service catalog (admin), incident/problem/change records with workflows and change approvals, e-mailed feedback links, live chat with opt-in article-based bot and agent handoff/claim/ticket, e-mail-to-ticket intake (secret, dedupe, threading, sender check, loop protection, attachment scan/quarantine), settings screen, portal page.
- Files: backend crm/support/{SupportModels,SupportAdmin,SupportPortal,SupportItsm,SupportChat,SupportInbound (new)}, crm/web/{CrmSupportHubController,CrmSupportPublicController (new)}, crm/app/{CrmServiceDesk (article visibility, public PRIORITIES),CrmIndexes}, crm/model/CrmArticle (comment), config/SecurityConfig (/api/public/crm/portal/**, /api/public/crm/inbound/**); frontend api/crm.js, pages/crm/{SupportHubView,SupportPortalPage (new),ServiceViews,CrmLayout}, App.jsx (route /crm/support, public /support-portal/:key); tests SupportHubApiTest (10), SupportHub.test.jsx (8).
- Database: new collections crm_support_config, crm_portal_users, crm_portal_sessions (TTL), crm_catalog_items, crm_itsm, crm_chats, crm_inbound_msgs (unique org+message id), crm_ticket_files; CrmArticle.visibility now INTERNAL|PORTAL (existing articles stay INTERNAL); new ticket channels PORTAL, EMAIL, CHAT.
- Tests: backend 2,374 pass/0 fail; frontend 229 files, 2,336 pass (2 unhandled errors, not in SUP-010 code, see TEST_STATUS); vite build OK.
- Outstanding: KI-148 (mailbox + connector, send-as, asset links, omnichannel, owner's confirmation of change-approval rules); invoice hotfix to main still awaits the owner's go-ahead; KI-144 decision.
- Immediate next: AUT-010.

## Checkpoint 2026-12-31 (AUT-010)
- Module: Automation. Last completed: AUT-010 vault, destinations and HTTP action (stays PARTIALLY_IMPLEMENTED, rows closed 0). Next: AI-010, then CMD-010, BRD-010/LCD-010, FLW-010, PERF-010, PAY-002 (testing only), AST-010, EXP-010, DEV-010, I18N-010, KI-116/117.
- Completed: encrypted credential vault (mask, scope, rotate, reminder, audit), approved HTTPS destinations (public-address check at registration and on every call, pinned connection, no redirects, rate limit), HTTP_REQUEST rule action (validated on save, JSON-escaped body), admin-only routes, Connections tab and HTTP action editor.
- Files: backend automationx/vault/{VaultModels,AutomationVault,OutboundHttp,SocketTransport,DnsConfig,AutomationVaultController (new)}, service/AutomationService (HTTP_REQUEST action and save check), config/RoleGuardFilter (admin-only path); frontend api/automationVault.js, components/automation/{AutomationConnections,HttpActionFields} (new), pages/Automations.jsx; tests AutomationVaultApiTest (6), AutomationVaultNoKeyTest (1), AutomationConnections.test.jsx (6).
- Database: new collections automation_secrets, automation_destinations; activity_logs entries AUTOMATION_SECRET / AUTOMATION_DESTINATION; new rule action type HTTP_REQUEST.
- Tests: backend 2,381 pass/0 fail; frontend full run 230 files, 2,342 tests pass; vite build OK.
- Outstanding: KI-149 (real hosts and credentials, ENCRYPTION_KEY on the server, real-server test); invoice hotfix to main still awaits the owner's go-ahead; KI-144 decision.
- Immediate next: AI-010.

## Checkpoint 2026-12-31 (AI-010)
- Module: AI platform. Last completed: AI-010 governance controls (stays PARTIALLY_IMPLEMENTED, rows closed 0). Next: CMD-010, then BRD-010/LCD-010, FLW-010, PERF-010, PAY-002 (testing only), AST-010, EXP-010, DEV-010, I18N-010, KI-116/117.
- Completed: kill switch; money budget; per-service and attributed quotas; injection guard (FLAG default); answer cache (opt-in, per person, encrypted); free-first routing with human-approved paid fallback; prompt library (versioned, approved); evaluation sets (draft testing, regressions, history); older assistant path under the same checks; admin screens.
- Files: backend aigov/{AiGovernance, AiGovController, AiGovAdminController, PromptGuard, AiLimits, AiUsage, AiCacheEntry, AiPrompt, AiEval, AiEvalRun}, service/{ConfiguredLlmClient, AIService, ExtractActionsHandler, GenerateOutputsHandler}, build.gradle (test heap 2 GB); frontend api/ops.js, components/aigov/{AiSafetyControls, AiPromptsAndEvals}, pages/AiGovernancePage.jsx; tests AiGovernanceControlsTest (19), AiGovernanceControls.test.jsx (7).
- Database: new collections ai_cache, ai_prompts, ai_eval_sets, ai_eval_runs; ai_limits and ai_usage gained fields (existing rows read with defaults).
- Tests: backend 2,400 pass/0 fail; frontend 231 files, 2,349 tests pass; vite build OK.
- Outstanding: KI-150 (permission-aware masking not built; nothing tried with a real model); invoice hotfix to main still awaits the owner's go-ahead; KI-144 decision.
- Immediate next: CMD-010.

## Checkpoint 2026-12-31 (CMD-010 and KI-144)
- Module: Command centre. Last completed: CMD-010 (stays PARTIALLY_IMPLEMENTED, rows closed 0) and KI-144 (resolved: restricted profiles with VIEW_FINANCIALS reach invoices). Next: BRD-010/LCD-010, then FLW-010, PERF-010, PAY-002 (testing only), AST-010, EXP-010, DEV-010, I18N-010, KI-116/117.
- Completed: attention feed extended (tasks, approvals, change requests, risks, invoices, support tickets, quotes); gated read-only natural-language questions with citations; weekly per-person follow-ups; diagnostics with written proposals (nothing applied); Ask, Follow-ups and Diagnostics tabs.
- Files: backend command/{CommandService, CommandAssist, CommandController}, access/AccessGatePolicy; frontend api/ops.js, components/command/CommandAssistPanels.jsx, pages/CommandCenterPage.jsx; tests CommandAssistApiTest (6), CommandAssistPanels.test.jsx (4), TimeAttributionApiTest and AccessScopeTest updated.
- Database: new collections cm_ask_settings, cm_ask_log, cm_followups, cm_remediations.
- Tests: backend 2,406 pass/0 fail; frontend 232 files, 2,353 tests pass; vite build OK.
- Outstanding: KI-151; invoice workspace-check hotfix to main still awaits go-ahead.
- Immediate next: BRD-010/LCD-010.

## Checkpoint 2026-12-31 (BRD-010/LCD-010)
- Phase: owner's 35-row batch. Module: Whiteboards (BRD-010) and Low-code (LCD-010). Both stay PARTIALLY_IMPLEMENTED; rows closed: 0. Last completed feature: BRD-010/LCD-010 phase 1. Next feature ID: FLW-010, then PERF-010, PAY-002 (testing), AST-010, EXP-010, DEV-010, I18N-010, KI-116/117.
- Completed: board live switch/nudges/cursors/presence, offline queue with id/revision remapping, resync, auto versions, pictures via board; low-code layout designer, cross-object reads and totals, typed results, restricted-value protection, formula preview.
- Files: board/BoardLive*, BoardService, BoardController, StompAccessPolicy, FilesService; lowcode/LcRelations, LowCodeService; frontend BoardPage, boardOffline, useBoardLive, LowCodePage, FormLayoutDesigner, lcLayout; matching tests and docs.
- Database: new collection brd_settings; brd_elements gain picOk, opId-based ids; brd_snapshots gain auto.
- Tests: backend 2,429/0 fail/2 skipped; frontend 237 files, 2,384 pass; vite build OK (in-memory and jsdom only).
- Outstanding: KI-152. Invoice hotfix to main still NOT approved.
- Decision: BRD-010 was first reported built, then five defects found in review and fixed.
- Immediate next: FLW-010.

## Checkpoint 2026-12-31 (FLW-010)
- Phase/module: Workflows, platform and AI; FLW-010 (stays PARTIALLY_IMPLEMENTED, rows closed: 0).
- Completed: steps proven from real records and ticked automatically by a 10-minute catch-up (FlowSweeper) for hire to retire, procure to pay, order to delivery, lead to cash, goal to result; Project and Invoice link kinds; frontend shows "(automatic)" and catch-up errors.
- Files: flow/FlowLinks, FlowService, FlowSweeper, ops/OpsContext, OpsModuleIndexes, application-test.properties, WorkflowsPage.jsx, tests FlowAutoApiTest, FlowRealApiTest, FlowLinksApiTest, Workflows.test.jsx; docs.
- Database: fl_instances fields autoSyncAt, autoSyncError, stages.i.auto; index (status, autoSyncAt).
- Tests: backend 2,439/0 fail/2 skipped; frontend 2,384 pass, 1 flaky unrelated failure (CrmTools Duplicates, passes alone); vite build OK. In-memory and jsdom only.
- Outstanding: KI-153. Invoice hotfix to main still NOT approved.
- Decision: first FLW-010 commit was reviewed, defects fixed before this checkpoint.
- Immediate next: PERF-010.

## Checkpoint 2026-12-31 (PERF-010)
- Phase/module: Performance, platform and AI; PERF-010 (stays PARTIALLY_IMPLEMENTED, rows closed: 0).
- Completed: streaming attendance export (7-day windows, CSV and bounded-memory xlsx); Mongo job lock (`job_locks`) for all @Scheduled jobs via LockingScheduler; database command timer and slow log.
- Files: attendance AttendanceExport/AttendanceReports/AttendanceController; config JobLock, SchedulerConfig, MongoTimingListener, region/RegionRoutingConfig; tests JobLockApiTest, AttendanceReportFiltersTest; docs.
- Database: new collection job_locks.
- Tests: backend 2,444/0 fail/2 skipped. Frontend not changed or re-run.
- Outstanding: KI-154 (no cache, index review, partitioning, capacity figure; nothing on real infrastructure). Invoice hotfix to main still NOT approved.
- Immediate next: PAY-002 (testing only), then AST-010.

## Checkpoint 2026-12-31 (PAY-002, AST-010)
- Module: Payroll (PAY-002 testing only) and Assets (AST-010). Rows closed: 0.
- Completed: PAY-002 concurrency/retry/rollback/audit-field tests; AST-010 accounts per asset class (depreciation and disposal), approved acquisition journal with original currency/amount/rate kept, screens.
- Files: assets/AssetService, AssetLinks, AssetController; frontend AssetsPage, api/ops.js; tests HrPayrollApiTest, AssetLinksApiTest, AssetDepreciation.test.jsx; docs.
- Database: new collection ast_class_accounts; assets gain acquisition.*.
- Tests: backend 2,451/0 fail/2 skipped; frontend 237 files, 2,387 pass; vite build OK. In-memory and jsdom only.
- Outstanding: KI-155 (accountant approval of class accounts/FX/corrections; real MongoDB concurrency run; real scanner). Invoice hotfix to main still NOT approved.
- Immediate next: EXP-010.

## Checkpoint 2026-12-31 (EXP-010)
Phase: owner's batch of 35 decision rows. Module: Expenses and travel. Last completed feature ID: EXP-010 (still PARTIALLY_IMPLEMENTED, KI-156). Next feature ID: DEV-010, then I18N-010, KI-116/117.
Completed: foreign-currency lines (Accounting table or typed dated sourced rate, original kept, RATE_UNCHECKED/RATE_DIFFERS, second approver, fxTolerancePct); receipt reading (ReceiptParser, ExpenseReceipts, exp_receipt_reads, receiptReadId correction record); trip links and booking records; Expenses page changes.
Pending: real-receipt accuracy, Tesseract on production, exchange gain/loss, foreign-currency posting, dedicated finance role, travel integrations.
Files modified: backend expense/ExpenseService, ExpenseController, ExpenseReceipts (new), ReceiptParser (new); test ExpenseForeignReceiptApiTest (new); frontend api/ops.js, pages/ExpensePage.jsx, test/pages/ExpenseForeignReceipt.test.jsx (new); docs.
Database changes: new collection exp_receipt_reads; new fields on exp_claims lines, exp_trips, exp_policy (no migration needed).
Tests: backend full 2,458 pass/0 fail/2 skipped; frontend 238 files 2,391 pass; vite build OK (in-memory/jsdom only).
Outstanding defects: none known beyond KI-156. Decision: see DECISIONS.md. Invoice workspace-check hotfix to main still NOT approved or pushed.
Immediate next task: DEV-010.

## Checkpoint 2026-12-31 (DEV-010, KI-116/117, I18N-010)
Phase: owner's batch of 35 decision rows: all rows now worked through (rows closed: 0). Modules: Software development and QA; Payroll corrections; Internationalization. Last completed feature IDs: DEV-010 (PARTIALLY_IMPLEMENTED, KI-157), KI-116/117 (open, KI-158), I18N-010 (PARTIALLY_IMPLEMENTED, KI-159). Next feature ID: none from the owner's order; waiting on the inputs listed in KNOWN_ISSUES.
Completed: DEV-010 read-only GitHub Actions sync (DevQaIntegrations, OutboundHttp.fetch, SocketTransport.get) and Playwright report import; KI-116/117 correction sign-off, posting date, correctsId link; I18N-010 PrefsReview workflow and TranslationReview screen.
Files modified: backend devqa/DevQaIntegrations (new), DevQaController, automationx/vault/OutboundHttp and SocketTransport, hr/payroll/HrPayroll, HrLoanChanges, PaySettings, hr/web/HrLoanChangeController, accounting/model/AccJournalEntry, prefs/PrefsReview (new), PrefsController; tests DevQaIntegrationsApiTest, SocketTransportParseTest, PrefsReviewApiTest (new), HrPayrollPostingApiTest; frontend api/ops.js, api/hr.js, pages/DevQaPage, pages/PreferencesPage, pages/TranslationReview (new), pages/hr/PayrollCompliance, tests; docs.
Database changes: new collections dq_ci_links, px_i18n_items, px_i18n_reviewers, px_i18n_glossary, px_i18n_certs; new fields dq_builds.externalId/syncedAt, pay_settings correctionSignedOff*, acc_journal_entries.correctsId.
Tests: backend full 2,471 pass/0 fail/2 skipped; frontend 240 files, 2,408 tests pass; vite build OK (in-memory/jsdom only).
Outstanding defects: KI-157, KI-158, KI-159 (and earlier open items). Invoice workspace-check hotfix to main still NOT approved or pushed.
Immediate next task: none until the owner supplies inputs (GitHub destination and token, accountant confirmation, native reviewers, official statutory documents, staging services).

## Checkpoint 2026-12-31 (Batch 1 of nine-row request: mailbox connector)
Phase: owner asked for CRM-009, CRM-011, CRM-013, CRM-026, SUP-010, MKT-010, CTR-010, SUB-010, COM-010 (shop) in batches, with a configurable free mailbox. Module: CRM support. Completed: configurable mailbox connector (SupportMailbox, MailboxProvider, ImapMailboxProvider, settings panel). Pending: Batch 2 portal/chat/ITSM gaps; Batch 3 CRM-011/MKT-010; Batch 4 CRM-009/CTR-010/CRM-026; Batch 5 SUB-010/COM-010. Last completed: KI-160. Next: Batch 2.
Files: crm/support/SupportMailbox, MailboxProvider, ImapMailboxProvider (new), SupportInbound (intake split out), SupportAdmin (status), crm/web/CrmSupportHubController; frontend api/crmMailbox.js, pages/crm/MailboxPanel.jsx, SupportHubView.jsx. DB: new collection crm_mailbox_conn.
Tests: backend 2,478 tests, 0 failures, 0 errors, 2 skipped; frontend 241 files / 2,412 tests passed; vite build OK (in-memory/jsdom only). Defects: KI-160 open. Invoice workspace-check hotfix to main still NOT approved or pushed.

## Checkpoint 2027-01-01 (Batch 2 of nine-row request: support desk gaps)
Completed: portal reset, company view, chat hours, freeze windows, asset links, clash checks (KI-161). Pending: Batch 3 CRM-011/MKT-010; Batch 4 CRM-009/CTR-010/CRM-026; Batch 5 SUB-010/COM-010. Next: Batch 3.
Files: crm/support/SupportPortal, SupportAdmin, SupportItsm, SupportChat, SupportModels; crm/web controllers; frontend pages/crm/DeskRulesPanel.jsx, SupportPortalPage.jsx, SupportHubView.jsx, api/crmMailbox.js. DB: new fields only (portal user reset/seeCompany, config freezeWindows/chatHours, itsm affectedAssets/emergency/conflicts).
Tests: backend 2,482 tests in the full run: 2,475 passed, 2 skipped, 7 failed in 4 older classes because the calendar rolled into 2027 (tests fixed: a missing FY 2027 in test set-up, a date that was 'today' on 1 January, a year-boundary balance check); those 4 classes plus the new one were re-run green, but the full suite was NOT re-run after the fix; frontend 242 files / 2,418 tests passed (1 known unhandled error from the deliberate-crash resilience test); vite build OK (in-memory/jsdom only). Invoice workspace-check hotfix to main still NOT approved or pushed.

## Checkpoint 2027-01-01 (Batch 3 of nine-row request: e-mailing)
Completed: CRM-011/MKT-010 e-mailing engine, designer, sends, A/B, tracking, bounces, journey e-mail step (KI-163). Pending: Batch 4 CRM-009/CTR-010/CRM-026; Batch 5 SUB-010/COM-010. Next: Batch 4.
Files: crm/app CrmEmailing, EmailRender, MessageChannel(+Email/RecordOnly/RecordOnlyWhatsApp), CrmMarketingPlus, CrmJourneys; crm/model CrmEmailTemplate/Send/Recipient; crm/support SupportInbound; crm/web CrmEmailingController; config/SecurityConfig; frontend api/crmEmailing.js, pages/crm/EmailingTab.jsx, JourneysTab.jsx, MarketingToolsView.jsx. DB: new collections crm_email_templates/sends/recipients/settings/soft.
Tests: backend 2,491 tests, 2 skipped; 1 failure in the full run (LowCodeRelationsApiTest, unrelated to this batch, 12/12 when re-run alone - see KI-164); not re-run as a whole afterwards; frontend 243 files, 2,426 tests passed (1 known harmless unhandled error from the deliberate-crash resilience test); vite build OK (in-memory/jsdom only). Invoice workspace-check hotfix to main still NOT approved or pushed.

## Checkpoint 2027-01-01 (Batches 4 and 5 of nine-row request)
Completed in code: CRM-009, CTR-010, CRM-026, SUB-010, COM-010 (shop) per KI-165/KI-166. All remain PARTIAL: no real provider/gateway/terminal/printer. Pending: owner inputs listed in KI-165/166; end-of-project testing.
Files: crm/app CrmSigningExtras, CrmContractPdf, SignatureProvider, TestSignatureProvider, CrmCommercial (chain); crm/model CrmSettings/CrmQuote/CrmContractDoc; subs PaymentGateway, TestPaymentGateway, SubsPayments, SubsService, SubsController; commerce ShopAccounts, ShopCardPayments, ShopPosting, CardTerminal, TestCardTerminal, EscPos, PosService, ShopService, CommerceController; aiaction AiActionCatalog/AiActionService; frontend ShopAccount, ShopCardPay, SubsPayments, ContractSigningExtras, QuoteProviderSign, QuoteApprovalSettings, pages Shop/Commerce/Pos/Subscriptions.
Database changes: new collections sb_charges, sb_dunning_mail, cm_customers, cm_customer_sessions, cm_charges; new optional fields on crm_settings, crm_quotes, crm_contract_docs, orders.
Tests: backend 2,519 tests, 2 skipped, 2 failed in the full run; both passed when re-run alone (HrDocumentVersionsApiTest 5/5, LowCodeRelationsApiTest 12/12); frontend 243 files passed + 1 failed of 244; 2,431 of 2,432 tests passed (RecordMeetingPanel warn-on-close failed once in the full run, passed alone 21/21); vite build OK (in-memory/jsdom only). Invoice workspace-check hotfix to main still NOT approved or pushed.

## Checkpoint 2027-01-01 (CRM follow-ups, KI-169)
Done: journey entry conditions + step report; AI money threshold by change size. Remaining CRM: items in KI-169 (mostly need your decisions or provider accounts). Invoice workspace-check hotfix to main still NOT approved or pushed.

## Checkpoint 2027-01-02 (company starter settings, KI-170)
Done: CompanyDefaults service/endpoints (/api/crm/company-defaults, /apply), Company settings panel in CRM price-books settings, daily limit default 200, reminder gap per workspace (72 h). Waiting on owner: real postal address, Director e-mail, mailbox (IMAP), Stripe/WhatsApp accounts, accountant and lawyer. Invoice workspace-check hotfix to main still NOT approved or pushed.

## Checkpoint 2027-01-02 (Stripe test adapter, KI-171)
Done: StripeTestGateway + OutboundHttp.postForm + SocketTransport.post + Company settings picker. Next (owner): Stripe account, sk_test_ key in vault, approve api.stripe.com destination. Invoice workspace-check hotfix to main still NOT approved or pushed.

## Checkpoint 2027-01-02 (WhatsApp Cloud channel, KI-172)
Done: WhatsAppCloudChannel, per-workspace settings in Company settings, OutboundHttp.postBody. Owner: Meta account, template, token in vault, approve graph.facebook.com. Invoice workspace-check hotfix to main still NOT approved or pushed.
