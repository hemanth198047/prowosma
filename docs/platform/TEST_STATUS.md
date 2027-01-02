# Test Status
| Date | Suite | Result |
|---|---|---|
| 2026-12-17 | frontend `vitest run` (merged branch) | 125 files, 1225 tests passed, 9 unhandled errors |
| 2026-12-17 | backend `gradle test` (system Gradle + external init script, in-memory Mongo, SAML files excluded; see BUILD_IN_SANDBOX.md) | 1,275 tests: 1,273 passed, **1 failed** (`UmaApiTest.fireflies_notetakerJoinsLiveAndTheTranscriptArrivesByItself`, line 473), 1 skipped. Same failure reproduced on plain `main` (68 tests in UmaApiTest, 1 failed), so not caused by the CRM merge |
| — | Playwright e2e, vite build, eslint | not run |

| 2026-12-17 | after fixes: backend `UmaApiTest` | 68/68 pass (stale assertion updated to match the deliberate wording change in UmaPipeline) |
| 2026-12-17 | after fixes: frontend full run | 1223/1225 passed; 2 CRM tests flaky (pass alone, KI-010); 0 unhandled errors; `vite build` OK |
| — | full backend suite re-run after the test fix | not repeated |

Commands: `cd backend && sh ./gradlew test`; `cd frontend && npm ci && npx vitest run`.

| 2026-12-17 | accounting backend `AccountingCoreTest` + `AccountingApiTest` (in-memory Mongo) | 42/42 pass |
| 2026-12-17 | FULL backend `gradle test` after accounting + heap fix (in-memory Mongo, SAML excluded) | 1,317 tests, 0 failed, 1 skipped (an earlier run with the default 512 MB heap had 19 out-of-memory context failures, KI-013) |
| 2026-12-17 | FULL frontend `vitest run` after accounting | 126 files, 1,243 tests, all pass; the two KI-010 CRM tests passed (not reproduced) |
| 2026-12-17 | `vite build` with accounting pages | OK |
| — | Real MongoDB, browser/Playwright, SAML/SSO | NOT run (blocked in sandbox, see KI-006) |
| 2026-12-18 | FULL backend after P&L, balance sheet, year closing | 1,320 tests, 0 failed, 1 skipped (in-memory Mongo, SAML excluded) |
| 2026-12-18 | FULL frontend after the same | 1,252 tests: 1,251 passed; 1 flaky failure in RecordMeetingPanel (passes alone, KI-019); accounting 26/26; vite build OK |
| 2026-12-18 | FULL backend after draft journals | 1,325 tests, 0 failed, 1 skipped (in-memory Mongo, SAML excluded) |
| 2026-12-18 | FULL frontend after draft journals | 126 files, 1,257 tests, all pass; vite build OK |
| 2026-12-18 | FULL backend after receivables | 1,335 tests, 0 failed, 1 skipped (in-memory Mongo, SAML excluded) |
| 2026-12-18 | FULL frontend after receivables | 126 files, 1,265 tests, all pass |

## After accounts payable
Backend 1,345 tests (0 failures, 1 skipped); frontend 127 files / 1,273 tests; vite build OK. In-memory Mongo only.

## After credit/debit notes
Backend 1,350 (0 failures, 1 skipped); frontend 127 files / 1,276 tests; vite build OK. In-memory Mongo only.

## After tax
Backend 1,355 (0 failures, 1 skipped); frontend 128 files / 1,282 tests; vite build OK. In-memory Mongo only.

## After bank reconciliation
Backend 1,359 (0 failures, 1 skipped); frontend 129 files / 1,289 tests; vite build OK. In-memory Mongo only.

## After scheduled reversals
Backend 1,364 (0 failures, 1 skipped); frontend 130 files, 1,296 tests, 1 known flaky failure in the full run (KI-019) that passes alone; vite build OK.

## After cash flow and CSV
Backend 1,368 (0 failures, 1 skipped); frontend 131 files / 1,304 tests, 2 known timing flakes in the full run that pass alone; vite build OK.

## After HR core
HrApiTest 14 (roles, field visibility by key absence, tenant isolation, loops incl. concurrent opposite edits, concurrent hires and confirms, lifecycle, flag off). Frontend Hr.test.jsx 18; frontend full 132 files / 1,322 tests, all passed this run; vite build OK. Backend full: 1,382 tests, 0 failures, 1 skipped. In-memory Mongo only; no browser; no real MongoDB.

## After HR leave
Backend full: 1,392 tests, 0 failures, 1 skipped. HrLeaveApiTest 10 (balance race, same-day race, half days, holidays, privacy of reasons, tenant isolation). Frontend 133 files / 1,330 tests (Leave.test.jsx 8); vite build OK. In-memory Mongo only; no browser.

## After HR checklists
Backend full: 1,399 tests, 0 failures, 1 skipped (HrChecklistApiTest 7). Frontend 134 files / 1,338 tests, all passed this run (Checklists.test.jsx 8); vite build OK. In-memory Mongo only; no browser.

## After HR documents
Backend full: 1,404 tests, 0 failures, 1 skipped (HrDocumentApiTest 5, local-disk storage only; the test deletes its files). Frontend 135 files / 1,343 tests; 1 failure in the full run (KI-036, passes alone twice); vite build OK. In-memory Mongo; no browser; S3 never run.

## After leave accrual and carry-over
Backend full: 1,411 tests, 0 failures, 1 skipped (HrLeaveAccrualApiTest 7 incl. concurrent carry-over). Frontend 135 files / 1,344 tests, all passed this run; vite build OK. In-memory Mongo only; no browser. Accrual tests depend on today's date (they compute the expected months from it).

## After payroll slice 1
Backend full: 1,420 tests, 0 failures, 1 skipped (HrPayrollApiTest 9 incl. concurrent calculate and approve). Frontend 136 files / 1,353 tests, all passed; vite build OK. In-memory Mongo only; no browser; amounts hand-worked in the test comments.

## After payroll slice 2
Backend full: 1,427 tests, 0 failures, 1 skipped (HrPayrollPostingApiTest 7 incl. concurrent posting). Frontend 136 files / 1,357 tests passed; vite build OK. In-memory Mongo only.

## After payroll one-offs
Backend full: 1,429 tests, 0 failures, 1 skipped. Frontend 136 files / 1,358 tests passed; vite build OK. In-memory Mongo only.

## After payroll loans
Backend full: 1,433 tests, 0 failures, 1 skipped. Frontend: 1,360 tests; one run had 1 failure (not captured), the rerun passed all; vite build OK. In-memory Mongo only.

## After payroll arrears
Backend full: 1,434 tests, 0 failures, 1 skipped. Frontend 136 files / 1,361 tests passed; vite build OK. In-memory Mongo only.

## After payroll settlement
Backend full: 1,435 tests, 0 failures, 1 skipped. Frontend 1,363 tests passed on rerun (first run 1 uncaptured failure); vite build OK. In-memory Mongo only.

## After payroll analytics
Backend full: 1,436 tests, 0 failures, 1 skipped. Frontend 1,365 tests, 0 failures (JSON reporter); vite build OK. In-memory Mongo only.

## After payroll reimbursements
Backend full: 1,438 tests, 0 failures, 1 skipped. Frontend 1,367 tests, 0 failures; vite build OK. In-memory Mongo only.

- 2026-12-23 B2: StatutoryCalcTest (10 arithmetic checks) passes; existing HrPayrollApiTest (16) and HrPayrollPostingApiTest (11) still pass. PayStatutory integration with MongoDB, the posting of employer contributions, and the screens are untested.

## T1-T3 run (2026-12-23)
- Backend: 1,464 tests, 0 failures (embedded in-memory database, not real MongoDB; no multi-document transactions).
- Frontend (vitest): 136 files, 1,517 tests, 0 failures. 66 smoke failures were real page crashes (empty object, null or error body where a list was expected) and are fixed; 25 failures were stale test mocks (payroll, CRM tickets, checklists) plus one timing race in the price-book test.
- New tests: OpsModulesApiTest (22 module endpoints: owner 200, no sign-in 401/403, outsider refused; platform console closed when no owners configured; inventory weighted average and no negative stock; per-workspace items), StatutoryPayrollApiTest (5: off by default, refusals at each missing piece, EPF on the statutory wage and ceiling, rules frozen on the payslip, balanced journal with employer share and reconciliation, rule validation), LcExprTest (6), StatutoryCalcTest (10).
- Bug found and fixed by these tests: the global exception handler answered before OpsAdvice, so every refusal in the operations modules (feature off, forbidden, conflict) returned HTTP 500. OpsAdvice is now ordered first.
- NOT done: browser end-to-end tests, real MongoDB, load tests, accessibility audit, mobile app tests, a penetration-style security review, and tests for most B6-B31 module logic beyond the cases above (subscriptions billing, workflows, command centre, hub, prefs, security and governance, planning, procurement, manufacturing, field service, assets, forms, commerce). The app has never been started against a real database.


## T1-T3 final state (2026-12-23)
- Backend full: 1,495 tests, 0 failures, 1 skipped (BrowserE2EServer.serveUntilToldToStop, a helper that serves the app for a browser run and is skipped by design). Frontend full: 138 files, 1,522 tests, 0 failures on the last two runs; one earlier full run had 1 failure that was not identified and did not recur (a flaky test, still unfound). vite build passes.
- Bugs found by these tests and fixed: every refused ops action answered HTTP 500 (OpsAdvice ordering); 66 failing smoke-test cases (pages receiving an empty object, null or an error body) crashed pages, fixed by a central unwrap and page guards; access grants and separation-of-duties rules could never be created (module name case, KI-094); recurring subscription invoices could never be paid or voided (id over 80 characters, KI-095); a workspace default language could never be chosen (KI-097). Another workspace's record gave a wrong-state 409 instead of 404 on procurement submit and grant revoke (fixed).
- API-level tests added: OpsModulesApiTest (22 endpoints), ProcurementAndIsolationApiTest (5), OpsWorkflowApiTest (12: expense, assets, access grants with real effect and separation of duties, language setting, subscription invoices), ManufacturingApiTest (3: order to finished stock at hand-computed cost), PosApiTest (2: sale, part return, drawer count), PlatformSuspensionApiTest (3: only configured owners, suspended workspace answers 423 and reopens), StatutoryPayrollApiTest (11), LcExprTest (6), and a StatutorySection render test (2). Each covers a hand-checked path, a refused repeat or invalid step, an ordinary member refused where relevant, and another workspace unable to reach or change the record where an id endpoint exists.
- Isolation caveat: the older smoke isolation check passed even when OpsAdvice was broken, so it proves less than first stated. By-id checks are real evidence only for procurement, inventory, expense, assets, access grants, subscription invoices, manufacturing and POS shifts.
- NOT covered by logic tests: commerce storefront (public shop, checkout, orders, fulfilment, returns, coupons, gift cards, store credit, loyalty), manufacturing beyond one order (work centres, operations, inspections, serials, MRP, capacity), forms, board, flow, hub, field service, planning, devqa, command centre, BI, AI governance, scheduling, chat, files, low-code beyond the expression language, secgov reviews/policies/privacy/incidents/frameworks/audit seal, platform plans/deletions, subscription plan changes/dunning/usage, expense advances/trips/card lines, asset maintenance/audits. One-off pay not being annualised for TDS is covered only by the unit test.
- T3 is still partial: no browser end-to-end run, no real MongoDB (transactions and indexes untested), no load test, no security review.
- TDS, professional tax and the annual statement are not usable out of the box: no sourced rules are shipped for them, and payroll refuses (RULE_MISSING) until the employer adds checked rules. The annual statement has no test and is not a Form 16.

## Full run 2026-12-23 (after invitation fix, editor timer, ACC-011)
- Backend: 161 classes, 1,509 tests, 0 failures, 0 errors, 1 skipped (BrowserE2EServer.serveUntilToldToStop), in-memory Mongo only.
- Frontend: 139 files. First run 1 failed / 1,525 passed (an intermittent RecordMeetingPanel test, KI-099); an immediate second run showed no failure lines.
- Not run: browser end-to-end, real MongoDB, load, security review.

## Full run after the 5-batch session (2026-12-23)
- Backend: 168 classes, 1,546 tests, 0 failures, 0 errors, 1 skipped (BrowserE2EServer.serveUntilToldToStop).
- Frontend: 144 files, 1,548 tests, all passed (one run; KI-099 flake did not appear but is not fixed).
- Not run: browser end-to-end, real MongoDB, load, security review.

## Full run 2026-12-24 (after configurable settings)
- Backend: 169 classes, 1,554 tests, 0 failures, 0 errors, 1 skipped (BrowserE2EServer.serveUntilToldToStop).
- Frontend: 146 files, 1,557 tests passed.
- Not run: browser end-to-end, real MongoDB, load, security review.

## Full run 2026-12-24 (after CRM-011 and ACC-011)
- Backend: 171 classes, 1,569 tests, 0 failures, 0 errors, 1 skipped (BrowserE2EServer.serveUntilToldToStop), in-memory Mongo only.
- Frontend: 148 files, 1,564 tests passed; vite build clean.
- Not run: browser end-to-end, real MongoDB, load, security.

## Full run 2026-12-24 (after the HR batch: HR-008, HR-010, HR-015, HR-021)
- Backend: 175 classes, 1,586 tests, 0 failures, 0 errors, 1 skipped (in-memory Mongo only).
- Frontend: 152 files; 1,573 of 1,574 passed. CrmTools "merges the others into the record the person chooses to keep" failed once while the backend suite ran in parallel and passed alone (26/26). Cause suspected to be load-related timing (error text not captured); KI-107, not proven fixed.
- Not run: browser end-to-end, real MongoDB, load, security.

## 2026-12-24 full runs (after rate import, open balances by currency, payslip PDF, exit summary, grievance test)
- Backend: 176 classes, 1,597 tests, 0 failures, 0 errors, 1 skipped (BrowserE2EServer.serveUntilToldToStop). In-memory Mongo only.
- Frontend: 153 files, 1,584 tests, all passed (run after the backend run finished, not alongside it). The CrmTools flake (KI-107) did not recur.
- Not run: browser end-to-end, real MongoDB, load, security review. None of the new panels or the editor timer were viewed on screen.

## 2026-12-24 second full runs (after review fixes and EXP-010)
- Backend: 177 classes, 1,602 tests, 0 failures, 0 errors, 1 skipped. Frontend: 154 files, 1,586 tests. One full frontend run had 1 failure (RecordMeetingPanel, KI-099/KI-108, intermittent); the next full run passed.
- Not run: browser end-to-end, real MongoDB, load, security review.

## Full runs 2026-12-24 (after SUB-010)
- Backend: 180 classes, 1,609 tests, 0 failures, 0 errors, 1 skipped (BrowserE2EServer). In-memory Mongo only.
- Frontend: 157 files, 1,597 tests, all passed (first run caught a smoke-test crash in the new component, fixed by moving it to components/).
- NOT run: browser end-to-end, real MongoDB, load, security.

## Full runs 2026-12-24 (after MFG-010)
- Backend: 182 classes, 1,615 tests, 0 failures, 0 errors, 1 skipped (BrowserE2EServer). In-memory Mongo only.
- Frontend: 161 files, 1,605 tests, all passed.
- NOT run: browser end-to-end, real MongoDB, load, security.

## Full runs 2026-12-24 (after partial-row batches 1-7)
- Backend: 206 classes, 1,710 tests, 0 failures, 2 skipped (in-memory MongoDB; includes the disabled contract-signing test KI-109).
- Frontend: 165 files, 1,623 tests, 0 failures (jsdom; includes the new DataGrid tests).
- Not run: browser end-to-end, real MongoDB, load, security.

## Full runs 2026-12-25 (after SAAS-010 pieces)
- Backend: 212 classes, 1,720 tests, 0 failures, 2 skipped (in-memory MongoDB).
- Frontend: 166 files, 1,625 tests, 0 failures (jsdom).
- Not run: browser end-to-end, real MongoDB, load, security.

## Full runs 2026-12-25 (after support, domains, deletion fixes)
- Backend: 213 classes, 1,726 tests, 0 failures, 2 skipped (in-memory MongoDB).
- Frontend: 167 files, 1,627 tests, 0 failures (jsdom).
- Not run: browser end-to-end, real MongoDB, live Stripe, load, security.

2026-12-25: frontend full run after review fixes: 171 files, 1,650 tests, 0 failures; vite build ok. offlineSync (7), regional (8), roadmap (3), boardTools (6) new. Tax.test.jsx failed once earlier under load, passed alone and in the later full run.

2026-12-25 (TIM-010): backend full run 214 classes, 1,742 tests, 0 failures, 2 skipped; frontend full run 172 files, 1,655 tests, 0 failures; vite build ok. New: TimePlanApiTest (16), TimePlanning.test.jsx (5). In-memory Mongo/jsdom only; no browser, real MongoDB, load or security run.

2026-12-25 (TIM-010 review pass): backend full run 214 classes, 1,749 tests, 0 failures, 2 skipped; frontend full run 172 files, 1,657 tests, 0 failures; vite build ok. TimePlanApiTest 23, TimePlanning.test.jsx 7. In-memory Mongo/jsdom only.

2026-12-25 (TIM-010 second review pass): backend full run 214 classes, 1,752 tests, 0 failures, 2 skipped; frontend full run 173 files, 1,660 tests, 0 failures; vite build ok. TimePlanApiTest 26, TimeTrackingInvoices.test.jsx 3. In-memory Mongo/jsdom only.

## 2026-12-25 HR-013 run (in-memory Mongo and jsdom only)
Backend full: 215 classes, 1,764 tests, 0 failures, 2 skipped (pre-existing). Frontend full: 174 files, 1,672 tests, 0 failures; vite build OK. New: HrSelfServiceApiTest 12, SelfService.test.jsx 12. No browser, real MongoDB, or display run.

## 2026-12-25 seven-row run (HR-023, HR-019, HR-020, HR-014, HR-017, HR-012, HR-018; HR-024 re-opened; in-memory Mongo and jsdom only)
Backend full (re-run after review fixes): 222 classes, 1,836 tests, 0 failures, 2 skipped (pre-existing). Frontend full: 182 files, 1,732 tests, 0 failures; vite build OK. New backend classes: HrWorkforceAnalyticsApiTest 3, HrBenefitsApiTest 10, HrSurveyRewardsApiTest 14, HrCompetencyApiTest 7, HrLeaveEncashmentApiTest 11, HrPolicyAudienceApiTest 8, HrPromotionProposalApiTest 11, HrWorkPlanLimitsApiTest 7. No browser, real MongoDB, concurrency test of the office-capacity lock, load or security run.

## 2026-12-25 evening (HR-024 leave rules by group)
Backend full: 223 classes, 1,842 tests, 0 failures, 2 skipped (pre-existing). Frontend full: 183 files, 1,737 tests, 0 failures; vite build OK. New: HrLeavePolicyScopeApiTest 6, LeaveOverrides.test.jsx 5. In-memory Mongo and jsdom only.

## 2026-12-25 night (HR-022, HR-010, review fixes)
Backend full: 225 classes, 1,855 tests, 0 failures, 2 skipped (pre-existing). Frontend full: 184 files, 1,749 tests, 0 failures; vite build OK. Mail mocked in HrDocumentVersionsApiTest (nothing sent). In-memory Mongo and jsdom only.

## 2026-12-26 (HR-009, HR-008, HR-015)
Backend full: 228 classes, 1,876 tests, 0 failures, 2 skipped (pre-existing), run on the final code. Frontend full: 186 files, 1,778 tests, 0 failures; vite build run. TimePlanApiTest made clock-independent (KI-112). Mail is mocked in the helpdesk tests (HrHelpdeskApiTest, HrHelpdeskAssignmentApiTest); in other tests the test profile has SMTP at localhost:3025 and no Resend key, so no mail could leave the machine. In-memory Mongo and jsdom only.

## 2026-12-26 later (HR-016)
Backend full: 229 classes, 1,880 tests, 0 failures, 2 skipped (pre-existing). Frontend full: 188 files, 1,787 tests, 0 failures; vite build run. Run on the final code. In-memory Mongo and jsdom only.

## 2026-12-26 (HR-016 re-closed)
Full backend 229 classes / 1,885 tests / 0 failures / 2 skipped (pre-existing); full frontend 188 files / 1,790 tests / 0 failures; vite build OK. New: HrAttendanceRosterApiTest 7 (holiday, half-day leave, check-in on half leave, stale flag and kept zero, rotation lock and shift edit), HrPayrollApiTest stale-approval test, AttendanceRules +2, Roster +1. In-memory Mongo and jsdom only.

## 2026-12-26 (HR-016 round 2, HR-021)
Full backend 231 classes / 1,894 tests / 0 failures / 2 skipped (pre-existing); full frontend 189 files / 1,800 tests / 0 failures; vite build OK. In-memory Mongo and jsdom only; mail mocked.

## 2026-12-26 (PAY-010)
Full backend 231 classes / 1,895 tests / 0 failures / 2 skipped (pre-existing); full frontend 190 files / 1,805 tests / 0 failures; vite build OK.

## 2026-12-26 (PAY-002, PAY-001, final code)
- Full backend (in-memory Mongo, mocked mail): 231 classes, 1,912 tests, 0 failures, 2 pre-existing skips. Full frontend: 192 files, 1,828 tests, 0 failures. vite build OK. First backend run found one failure (a new joining-date check rejected pay set before joining); fixed and the whole suite re-run.
- New: HrPayrollApiTest 37 (pay changes, grades, structures, imports), HrPromotionProposalApiTest 16, StatutoryPayrollApiTest 13 (taxable flag), PayChanges.test.jsx 12, PayGrades.test.jsx 6, Payroll.test.jsx 26.
- Not run: browser, real MongoDB, live Stripe, load, security.
- Third review round (grade keep/none on the pay form, carried switched-off grade, interrupted approvals) re-ran the whole of both suites on the final code: backend 231/1,912/0 failures, frontend 192/1,828/0 failures, vite build OK.

## 2026-12-26 (PAY-009)
Full backend: 231 classes, 1,921 tests, 0 failures, 2 skipped (pre-existing). Full frontend: 192 files, 1,832 tests, 0 failures. vite build OK. In-memory Mongo and jsdom only.

## 2026-12-26 (PAY-003 cut-off)
Backend 1,923 tests, 0 failures, 2 skipped. Frontend 1,833 tests, 0 failures. vite build OK.

## 2026-12-26 (PAY-011, PAY-012, PAY-013, PAY-015, PAY-008)
Full backend on final code: 231 classes, 1,950 tests, 0 failures, 2 skipped (pre-existing). Full frontend: 192 files, 1,839 tests, 0 failures. vite build OK. In-memory Mongo and jsdom only; no browser, real MongoDB, live Stripe, load or security run.

## 2026-12-26 (PAY-016, PAY-017, PAY-019, ACC-012)
Full backend on final code: 232 classes, 1,960 tests, 0 failures, 2 skipped (pre-existing). Full frontend: 192 files, 1,843 tests, 0 failures. vite build OK. New: PayBankMatchTest 6, bank statement test and journal-tie assertions in HrPayrollPostingApiTest, cash flow override test, Payroll.test.jsx and Accounting.test.jsx additions. In-memory Mongo and jsdom only; no browser, real MongoDB, live Stripe, load or security run; no screen viewed on a display.

## 2026-12-26 late (AUT-010 triggers)
Full backend on final code: 233 classes, 1,962 tests, 0 failures, 2 skipped (pre-existing). Frontend unchanged since the previous run (192 files, 1,843 tests, 0 failures). In-memory Mongo only.

## 2026-12-27 (CRM-015, CRM-017, AST-010, MFG-010, PLN-010)
Full backend on final code: 238 classes, 2,010 tests, 0 failures, 2 skipped (pre-existing). Full frontend (re-run after the last file move): 196 files, 1,865 tests, 0 failures. vite build OK. In-memory Mongo and jsdom only; no browser, real MongoDB, live Stripe, load or security run; no new screen viewed on a display.
- The first full frontend run caught 5 failures in the page smoke test: a helper file in pages/ had no default export. Moved to components/ and the whole suite re-run.
- New or extended tests: CrmSuccessPlansTest 14, CrmApprovalsTest 6, MfgFloorApiTest 4, AssetLinksApiTest 16, PlanFormulaTest 5, PlanningLedgerApiTest 10; frontend AssetLinks 5, MfgFloor 4, PlanningLedger 6, BudgetView 2, CrmInsights 13.
- Intermittent RecordMeetingPanel test (KI-108) did not fail in these runs.

## 2026-12-27 (PAY-003 pay calendars)
New: HrPayCalendarApiTest 21 after the rework (adds move-after-calculate STALE_RUN, mid-month move paying each day once, month-crossing joiner, weekly unpaid days refused, calendar lock, loans/unpaid days after week one); earlier 15 (weekly period pay, closing-run inputs once, five-week month, loan and one-off not leaking to monthly people, two monthly groups, weekly posting dated by period end, fortnightly proration, statutory refusal, boundary and lock rules, other-workspace calendar refused, arrears refusal, per-calendar cut-off, payroll-admin only, weekly payslip PDF names its period); PayCalendars.test.jsx 6; Payroll.test.jsx +1. Existing HrPayrollApiTest 55, HrPayrollPostingApiTest 30, StatutoryPayrollApiTest 17, HrLeaveEncashmentApiTest 13, HrPromotionProposalApiTest 16 passed unmodified. In-memory Mongo and jsdom only.
Full suites on the reworked PAY-003 code: backend 240 classes / 2,035 tests / 0 failures / 2 skipped (pre-existing); frontend 198 files / 1,874 tests / 0 failures; vite build OK. No browser, real MongoDB or live run.
Final PAY-003 code (after the second advisor review): HrPayCalendarApiTest 27; full backend 240 classes / 2,041 tests / 0 failures / 2 skipped (pre-existing); frontend 198 files / 1,874 tests / 0 failures; vite build OK. No browser, real MongoDB or live run.

## 2026-12-27 (CRM-015 plan automation)
CrmSuccessPlansTest 17 (3 new: tag/stage/ticket actions and validation, event-waiting steps, company found through a contact or deal); SuccessPlans.test.jsx 10 (1 new). Full suites to be re-run on final code.

## 2026-12-27 (CRM-017 approvals)
CrmApprovalsTest 11 (5 new: deadline reminder once and overdue flag, cover rules and decision record, cover cleared or past, e-mailed link once and per step, expired or replaced link); ApprovalLink.test.jsx 3; CrmInsights.test.jsx mock extended. Full suites to be re-run on final code. E-mail is mocked.

## 2026-12-27 (AST-010, MFG-010, PLN-010 extensions)
AssetDecliningBalanceTest 3 (new), AssetDepreciationApiTest 3 (1 new), PlanningLedgerApiTest 12 (2 new), MfgFloor.test.jsx 5 (1 new), PlanningLedger.test.jsx 7 (1 new). Full suites on final code: see the entry below (2026-12-27 final).

## 2026-12-27 final (commit 06a80ceb: PAY-003 fix, CRM-015, CRM-017, AST-010, MFG-010, PLN-010)
Full backend: 241 classes / 2,060 tests / 0 failures / 2 skipped (pre-existing). Full frontend: 199 files / 1,880 tests / 0 failures. vite build OK. This is the first full run that includes CRM-017. Not run: browser, real MongoDB, live Stripe, load, security; no new screen viewed on a display.

## 2026-12-27 final 2 (BI-010, CRM-020, FLW-010, AUT-010 extensions)
Full backend on the final code: 246 classes / 2,099 tests / 0 failures / 2 skipped (pre-existing). Full frontend: 202 files / 1,897 tests / 0 failures. vite build OK.
New tests: TablePdfTest 4, BusinessOverviewPlusApiTest 10, CrmReportsPlusTest 10, CrmApprovalsTest +1, FlowLinksApiTest 8 (records saved through the real HR/CRM entities), AutomationFailureAndTriggersTest 6; frontend Workflows.test 4, AutomationRetrySettings 1, CrmMore +1, BusinessOverviewPlus 4.
Not run: browser, real MongoDB, live Stripe, load or security test. E-mail is mocked in every test. No new screen was viewed on a display.

## 2026-12-27 final 3 (PRC-001, INV-001 extensions)
Full backend on the final code: 248 classes / 2,106 tests / 0 failures / 2 skipped (pre-existing). Full frontend: 202 files / 1,899 tests / 0 failures. vite build OK.
New tests: PrcPaymentsAndToleranceApiTest 4, InvStockAccountsAndReversalApiTest 3, OrderBilling.test +1, StockPosting.test +2 (frontend count 1,897 to 1,899).
Not run: browser, real MongoDB, live Stripe, load or security test. E-mail is mocked in every test. No new screen was viewed on a display.
## 2026-12-28 client resilience
Frontend: 207 files / 2,187 tests passed; `vite build` OK. Real Chrome 158 checks with a stubbed API: Meetings loads; page file failing twice then working loads; always failing shows the update screen without a reload loop; blocked storage still renders /login. Not run: real MongoDB, live Stripe, load, security scan, the client's own machine.
## 2026-12-29 batch 1 (bonus run, gratuity in settlement)
Backend: all com.prowosma.backend.hr.* tests, 43 classes, 387 tests, 0 failures (in-memory Mongo). Frontend: 207 files / 2,192 tests passed; vite build OK. Not run: real MongoDB, browser display, load.

## 2026-12-29 batch 1 close-out
Backend: StatutoryPayrollApiTest 20/20, HrPayrollApiTest 58/58 (new tests for declaration lock/proof/reminders and the filing register); full hr.* last run before those two additions. Frontend: 2,194 tests passed; FilingRegister.test.jsx added. In-memory Mongo only; no real MongoDB, load or security run.

## 2026-12-29 Batch 2
ExpensePostingApiTest 6, InvLotsApiTest 3, PrcSourcingApiTest 3, AccountingScaleApiTest 1 pass; accounting.* + ops.* BUILD SUCCESSFUL; frontend 210 files / 2,206 tests pass; vite build OK. In-memory Mongo only: no real MongoDB, load, browser or security run.

## 2026-12-29 Batch 3
RecCareersApiTest 3, HrPerformanceApiTest 4, CrmSlaTiersTest 3, FilesApiTest 5 pass; backend hr.* + crm.* + files.* BUILD SUCCESSFUL; frontend suite passes, vite build OK. In-memory Mongo only: no real MongoDB, load, browser or security run. The public careers page and the apply form have not been opened in a browser.

## Batch 5 (partial) — 2026-12-29
AiGovernanceApiTest 5/5, FlowsCommandApiTest 6/6, frontend 213 files / 2,221 tests passed, vite build OK. All against in-memory Mongo only.

## Batch 6 — 2026-12-29
Backend ops.*, forms.*, project.*, audit.* 220 passed / 0 failed; frontend 213 files, 2,222 tests passed; vite build OK. In-memory Mongo only.

## Batch 7 — 2026-12-29
Backend ops.*, assets.*, expense.* 190 passed / 0 failed (in-memory Mongo only). Frontend unchanged since Batch 6 (213 files / 2,222 tests).

## Batch 8 — 2026-12-29
FlowLinksApiTest 10/10, CrmMarketingExportTest 1/1, backend crm.* and attendance.* BUILD SUCCESSFUL, frontend 213 files / 2,222 tests, vite build OK. In-memory Mongo only.

## Batch 9 — 2026-12-29
FlowLinksApiTest 13/13; frontend 213 files / 2,222 tests; vite build OK. In-memory Mongo only. KI-128 is a reading of the code, not a test.

## 2026-12-30 CRM-015/017/026 (in-memory Mongo only; no real MongoDB, browser or load run)
Backend: ApprovalHubTest 25/25, CrmApprovalBridgeTest 6/6, AiActionServiceTest 23/23, CrmSuccessPlansTest 22/22; all crm.* + approvals.* + aiaction.* 329 tests, 0 failed. Frontend: MyApprovals.test.jsx (7) + smoke 748 passed; full run and vite build see RESUME.
Frontend full run 2026-12-30: 214 files, 2,253 tests; 2 failed first time (RecordMeetingPanel = known flaky KI-099, passes alone; navConfig test needed the two new routes, fixed) both pass on re-run; `vite build` OK. In-memory Mongo only; no browser.

- 2026-12-30 PAY-001: HrPayrollApiTest 62/62 (4 new), HrPromotionProposalApiTest 16/16, PayGrades.test.jsx 8/8 — in-memory Mongo only; full suites not rerun for this batch.
- 2026-12-30 PAY-001 completion: backend hr.* 402/0 failed; frontend full 214 files / 2,255 tests passed; in-memory Mongo and jsdom only.

## 2026-12-30 PAY-009, PAY-010, PAY-012 (in-memory Mongo and jsdom only; no real MongoDB, browser, load or security run)
Backend, final code (after the PAY-012 review fixes): `hr.*` + `accounting.*` + `approvals.*` = 61 classes, 605 tests, 0 failures, one full run (HrBenefitProrationApiTest 20, HrBenefitsApiTest 10). New tests cover actual-charged refunds on priced-changed and old planId-less payslips, cancel, re-enrol, approval for any past date, current-month dead end, leaver refusal, retry adoption, weekly closing run, separate employer account refund journal, taxable delta with partly exempt rule.
Frontend, final code: 217 files, 2,275 tests; one full run had 1 failure (RecordMeetingPanel "startMs" timing assertion, an unrelated file) which passed 2 of 2 times when rerun alone, so it looks flaky under load but the full run was not repeated; the other 2,274 passed; `vite build` OK. BenefitChanges 6 tests. In-memory Mongo and jsdom only; no real MongoDB or browser run.
Not run: real MongoDB (transactions, index builds, concurrency), a browser, load, security testing.

## 2026-12-30 PAY-011/013/017/020/021/024/025/027, KI-126/127 (in-memory Mongo and jsdom only; no real MongoDB, browser, load or security run)
Backend `hr.*` + `accounting.*` + `approvals.*`: 61 classes, 631 tests, 0 failures, one full run on the final code (StatutoryPayrollApiTest 40, HrPayrollPostingApiTest 36, HrPayrollApiTest 65). Frontend: Payroll.test.jsx 43/43, PayrollCompliance.test.jsx 3/3, `vite build` OK; Frontend full run: 218 files, 2,278 tests; the single failure (StatutorySection profile-save expectation, caused by the new ESI fields) was fixed and the file reran 5/5; `vite build` OK. The rest of the full run was not repeated after that fix. Not run: real MongoDB, browser, load, security. No statutory figure or official file format was verified against an authority.

## 2026-12-30 INV-001 / PRC-001 / MFG-010 (in-memory Mongo and jsdom only; no real MongoDB, browser, load or security run)
Backend full run (all packages, before the last small fix): 2,308 tests, 2 skipped, 2 failed (InvValuationApiTest, order of cost slices with equal timestamps); fixed (strictly increasing movement timestamps) and the four inventory classes re-run: InvValuationApiTest 7, InvPostingApiTest 2, InvLotsApiTest 3, InvStockAccountsAndReversalApiTest 3, all pass. The full suite was NOT repeated after that fix. New classes: InvValuationApiTest 7, PrcBudgetsApiTest 5 (includes two approvals at once), PrcPortalApiTest 5, MfgSubcontractApiTest 4; existing Procurement and Manufacturing classes still pass. Frontend new/changed: InventoryFulfilment 8 (with InventoryLots), ProcurementBudgets 2, SupplierPortalPage 2, SourcingPanel 2, MfgFloor 6, MfgFloorExtras 3. Frontend full run on the final code: 222 files, 2,303 tests, all pass; `vite build` result in the report. Not run: real MongoDB, a browser, load, security testing.

## 2026-12-30 PLN-010 / ACC-012 (in-memory Mongo and jsdom only; no real MongoDB, browser, load or security run)
Backend full run: 2,319 tests, 2 skipped, 1 failed (HrPayrollApiTest fullAndFinalSettlement..., line 511, passed 65/65 alone; see KI-141). After the last code change (an index line) AccountingScaleApiTest 4, AccountingApiTest 32, PlanningBudgetsApiTest 8 and PlanningLedgerApiTest 12 were re-run and pass; the full suite was not repeated after that one-line index change. Frontend full run: 223 files, 2,308 tests, all pass; vite build OK. Not run: real MongoDB scale or load test (ACC-012 asks for one), index builds, concurrency, browser.

## 2026-12-30 FRM-010 (in-memory Mongo and jsdom only; no real MongoDB, browser, load or security run)
Backend full run on final code: 2,328 tests, 0 failures. New: FormsAutomationApiTest 7, ClamAvScannerTest 2 (fake clamd); FormsApiTest 6. Frontend full run: 224 files, 2,313 tests pass; new FormsBuilder.test.jsx 5; vite build OK. Not run: real ClamAV, CAPTCHA, mail delivery, real MongoDB, browser.

## 2026-12-30 TIM-010 (in-memory Mongo and jsdom only; no real MongoDB, browser, load or security run)
Backend full run on final code: 2,336 tests, 0 failures (new TimeAttributionApiTest 8). Frontend full run: 225 files, 2,316 tests pass (new UnassignedTime.test.jsx 3); vite build OK. Not run: real MongoDB, browser.

## 2026-12-31 REC-001 (in-memory Mongo and jsdom only; no real MongoDB, browser, load or security run)
Backend full run: 2,346 tests; 2 failures (AssetLinksApiTest, HrCommissionApiTest) caused by the last-day-of-period rule, fixed, and those classes plus Asset* re-run: 48 pass. New RecHiringApiTest 10. Frontend full run: 226 files, 2,319 tests pass (new HiringRecords.test.jsx 3); vite build OK. Not run: real ClamAV, mail delivery, real MongoDB, browser.

## 2026-12-31 PRF-010 (in-memory Mongo and jsdom only; no real MongoDB, browser, load or security run)
Backend full run on the final code: 2,353 tests, 0 failures (new HrCareerPathsApiTest 7; HrPerformanceApiTest 4 and HrCompetencyApiTest unchanged and passing). Frontend full run: 227 files, 2,324 tests passed; vitest reports 1 unhandled error from the existing PageErrorBoundary test (a deliberate thrown "boom"; not from this change). New CareerPaths.test.jsx 5. vite build OK.

## 2026-12-31 DOC-010 (in-memory Mongo and jsdom only; no real MongoDB, browser, load or security run)
Backend full run on the final code: 2,364 tests, 0 failures (new FilesContentApiTest 11; FilesApiTest 5 unchanged). The OCR and LibreOffice tests ran (not skipped) because Tesseract and LibreOffice are installed in this build environment; on a machine without them those two tests skip. Frontend full run: 228 files, 2,328 tests passed; 1 unhandled error from the existing error-boundary test (deliberate throw, not from this change). A first frontend run had 8 smoke-test failures because the new component sat in the pages folder without a default export; it was moved to components/files and the full suite re-run clean. New FilesExtras.test.jsx 4. vite build OK.

## 2026-12-31 SUP-010 (in-memory Mongo and jsdom only; no real MongoDB, browser, load or security run)
Backend full run on the final code: 2,374 tests, 0 failures (new SupportHubApiTest 10: portal invite/activate/login lockout/disable, tenant and customer isolation, internal notes hidden, catalog questions, incident/problem/change workflows and approvals, e-mailed feedback link (mail is a fake), chat and opt-in bot with handoff and claim race, e-mail intake with dedupe, threading, sender check, automatic-mail and own-address ignoring, attachment scanning and quarantine). No real mail was sent and no mailbox was contacted. Frontend full run: 229 files, 2,336 tests passed (new SupportHub.test.jsx 8); vite build OK. Vitest reported 2 unhandled errors: the existing error-boundary deliberate throw, and a late state update after teardown from the unrelated AiMeetingAssistant test (OverdueImpactCard); neither is in SUP-010 code, and no test failed.

## 2026-12-31 AUT-010 (in-memory Mongo and jsdom only; no real MongoDB, browser, load, security or real-network run)
Backend full run on the final code: 2,381 tests, 0 failures (new AutomationVaultApiTest 6 and AutomationVaultNoKeyTest 1: masking and at-rest encryption, rotation and reminder, admin-only access, destination refusals (http, IP, localhost, internal names, credentials in URL, odd ports, hosts that resolve inward, to metadata, or partly inward, unresolvable), rule-save refusals (unregistered, own headers, query strings, path outside prefix, method not allowed), the call itself (checked address, host, port, path, escaped JSON body, Bearer and custom header, no secret in rule or logs), blocked runs (DNS rebinding, redirect, 500, connect failure without the address in the message, secret out of scope, destination off, hourly limit, not verified), in-use deletions, and the vault refusing to store without an encryption key). DNS and the network are fakes; the real socket sender was not run.
Frontend full run on the final code: 230 files, 2,342 tests pass (AutomationConnections.test.jsx 6 new); vite build OK. jsdom only, no browser.

## 2026-12-31 AI-010 (in-memory Mongo and jsdom only; no real model, MongoDB, browser, load or security run)
Backend full run on the final code: 2,400 tests, 0 failures (new AiGovernanceControlsTest 19: kill switch, money budget, service quotas and attribution, guard patterns on ordinary and hostile text, flag/block/off, withheld leaks and removed images, per-person cache and its exclusions, free-first routing and paid-fallback approval, pinned providers, prompt library versions and approval, evaluation sets with regressions and draft testing, older assistant path stopped by the kill switch). The model provider is a fake in all of them. Test heap raised to 2 GB after a first full run ran out of memory while loading contexts (no assertion failed in that run; it was repeated in full).
Frontend full run on the final code: 231 files, 2,349 tests pass (AiGovernanceControls.test.jsx 7 new); vite build OK. One earlier full run had a single failure in the unrelated RecordMeetingPanel test, which passed alone three times and in the repeat full run (timing under load). jsdom only, no browser.

## 2026-12-31 CMD-010 (in-memory Mongo and jsdom only; no real model, MongoDB or browser)
Backend full run on the final code: 2,406 tests, 0 failures (new CommandAssistApiTest 6: attention across older modules and manager-only/tenant gating, questions off by default, citations, a member sent nothing, invented and missing citations rejected, instruction-like questions refused, kill switch fallback, daily limit, follow-ups weekly/snooze/dismiss/resolve, diagnostics propose only and nothing changed). KI-144 change tested in TimeAttributionApiTest and AccessScopeTest within the same full run. The AI provider is a fake.
Frontend full run on the final code: 232 files, 2,353 tests pass (CommandAssistPanels.test.jsx 4 new); vite build OK. jsdom only, no browser.

## 2026-12-31 BRD-010 / LCD-010 (in-memory Mongo and jsdom only; no real socket, browser, MongoDB, load or security run)
Full backend suite: 2,429 tests, 0 failures, 0 errors, 2 skipped (BUILD SUCCESSFUL). Full frontend suite: 237 files, 2,384 tests passed; `vite build` OK. New/extended: BoardLiveApiTest (9), BoardApiTest (5), StompBoardAccessTest (2), LowCodeRelationsApiTest (12), LowCodeApiTest (4); frontend boardOffline (9), useBoardLive (6), BoardOffline page (7), lcLayout (6), LowCodeLayoutAndLinks (3).

## 2026-12-31 FLW-010 (in-memory Mongo and jsdom only; no real scheduler, socket, browser, MongoDB, load or security run)
Full backend suite: 2,439 tests, 0 failures, 0 errors, 2 skipped (BUILD SUCCESSFUL). Full frontend suite: 237 files; 2,384 passed, 1 failed (CrmTools.test.jsx "Duplicates", a timing failure under full-suite load, unrelated to flows); that file passed 26/26 on 3 separate re-runs, so it is a flaky test, not fixed. `vite build` OK. New/extended: FlowAutoApiTest (7), FlowRealApiTest (3, through the real inventory, procurement and accounting endpoints), FlowLinksApiTest (13), FlowsCommandApiTest (6), Workflows.test.jsx (6).

## 2026-12-31 PERF-010 (in-memory Mongo only; no real MongoDB, Redis, second instance, collector, load or security run)
Full backend suite: 2,444 tests, 0 failures, 0 errors, 2 skipped (BUILD SUCCESSFUL). New: JobLockApiTest (4), AttendanceReportFiltersTest streamed export (1). Frontend untouched in this batch, so its suite was not re-run (last full run: 2,384 pass, 1 flaky unrelated CrmTools test, see FLW-010 entry).

## 2026-12-31 PAY-002 and AST-010 (in-memory Mongo and jsdom only; no real MongoDB, browser, load or security run)
Full backend suite: 2,451 tests, 0 failures, 0 errors, 2 skipped (BUILD SUCCESSFUL). Full frontend suite: 237 files, 2,387 tests passed (the CrmTools flake from the FLW-010 run did not recur); `vite build` OK. New: HrPayrollApiTest +5 (parallel approvers, approve/reject race, failed apply then retry, rejected record kept, effective month and audit fields), AssetLinksApiTest +2 (class accounts; acquisition journal), AssetDepreciation.test.jsx +2.

## 2026-12-31 EXP-010 (in-memory Mongo and jsdom only; no real MongoDB, browser, load or security run; real local Tesseract was used for one generated image only)
Full backend suite: 2,458 tests, 0 failures, 0 errors, 2 skipped (BUILD SUCCESSFUL). Full frontend suite: 238 files, 2,391 tests passed; `vite build` OK. New: ExpenseForeignReceiptApiTest (7: table rate and kept original, typed-rate validation and flags with second approver, posting in reporting currency, receipt reading with confidence and correction record, review/unreadable cases, local Tesseract image read, trip links and booking record) and ExpenseForeignReceipt.test.jsx (4).

## 2026-12-31 DEV-010, KI-116/117, I18N-010 (in-memory Mongo and jsdom only; no real GitHub call, MongoDB, browser, load or security run)
Full backend suite: 2,471 tests, 0 failures, 0 errors, 2 skipped. Full frontend suite: 240 files, 2,408 tests passed; `vite build` OK. New: DevQaIntegrationsApiTest (6), SocketTransportParseTest (2), PrefsReviewApiTest (5), HrPayrollPostingApiTest correction test extended (sign-off gate, date, entry link), DevQaIntegrations.test.jsx (3), TranslationReview.test.jsx (5), PayrollCompliance.test.jsx +1.

## 2026-12-31 Batch 1 mailbox connector (in-memory Mongo, fake IMAP provider and jsdom only; no real mailbox, network, browser, load or security run)
Full backend suite: 2,478 tests, 0 failures, 0 errors, 2 skipped. Full frontend suite: 241 files / 2,412 tests passed; `vite build` OK. New: SupportMailboxApiTest (7), MailboxPanel.test.jsx (4).

## 2027-01-01 Batch 2 desk gaps (in-memory Mongo, fake mail gateway and jsdom only; no real e-mail, browser, load or security run)
Full backend suite: 2,482 tests in the full run: 2,475 passed, 2 skipped, 7 failed in 4 older classes because the calendar rolled into 2027 (tests fixed: a missing FY 2027 in test set-up, a date that was 'today' on 1 January, a year-boundary balance check); those 4 classes plus the new one were re-run green, but the full suite was NOT re-run after the fix. Full frontend suite: 242 files / 2,418 tests passed (1 known unhandled error from the deliberate-crash resilience test); `vite build` OK. New: SupportDeskGapsApiTest (4), SupportDeskGaps.test.jsx (6).

## 2027-01-01 Batch 3 e-mailing (in-memory Mongo, fake mail gateway and jsdom only; no real e-mail, browser, load, deliverability or security run)
Full backend suite: 2,491 tests, 2 skipped; 1 failure in the full run (LowCodeRelationsApiTest, unrelated to this batch, 12/12 when re-run alone - see KI-164); not re-run as a whole afterwards. Full frontend suite: 243 files, 2,426 tests passed (1 known harmless unhandled error from the deliberate-crash resilience test); `vite build` OK. New: CrmEmailingTest (9), EmailingTab.test.jsx (7), JourneysTab.test.jsx (+1).

## 2027-01-01 Batches 4 and 5 (in-memory Mongo, mocked mailbox and jsdom only; no real e-mail, gateway, terminal, printer, browser, load, provider or security run)
Full backend suite: 2,519 tests, 2 skipped, 2 failed in the full run; both passed when re-run alone (HrDocumentVersionsApiTest 5/5, LowCodeRelationsApiTest 12/12). Full frontend suite: 243 files passed + 1 failed of 244; 2,431 of 2,432 tests passed (RecordMeetingPanel warn-on-close failed once in the full run, passed alone 21/21); `vite build` OK. Open: KI-164 flaky LowCodeRelationsApiTest; KI-167 HrDocumentVersionsApiTest failed once in the full run on a stray mocked-mail interaction, passes alone, cause not found.
New backend: SubsPaymentsApiTest 8, ShopPlusApiTest 7, AiActionSendTest 5, CrmSigningExtrasIT 6, CrmCommercialTest +2 (33 total). New frontend: batch45.test.jsx 6.

## 2027-01-01 Menu grouping and module switches (jsdom and in-memory Mongo only)
Full frontend suite: 245 files, 2,434 tests all passed; vite build OK. Backend: FeatureSwitchApiTest 2/2 run alone (full backend suite not re-run for this small new endpoint). New: SidebarNav.moduleSwitches.test.jsx (2).

Module presets (2027-01-01): FeatureSwitchApiTest 3/3 (in-memory Mongo; every integration test creates a workspace through the changed service). The full backend run for this change was started and stopped before it finished, so it is NOT verified by a full suite. Frontend: vite build OK, smoke and sidebar tests pass (10); full frontend suite last run before the preset buttons (2,434 passed).

2027-01-01 CRM follow-ups (KI-169), in-memory only: CrmJourneysTest 10/10 (+2), AiActionServiceTest 24/24 (+1), AiActionSendTest 5/5; frontend JourneysTab 4 tests + page smoke pass, vite build OK. Full backend and full frontend suites NOT re-run for this change.

2027-01-02 Company starter settings (KI-170), in-memory/jsdom only: CompanyDefaultsTest 5/5, CrmEmailingTest 9/9, CrmSigningExtrasIT 6/6; frontend crm folder 15 files 160 tests, vite build OK. Full backend and full frontend suites NOT re-run for this change.

2027-01-02 Stripe test adapter (KI-171), in-memory/faked network only: StripeTestGatewayTest 7/7, CompanyDefaultsTest 5/5, SubsPaymentsApiTest 8/8, ShopPlusApiTest 7/7, DevQaIntegrationsApiTest 6/6, AutomationVaultApiTest 6/6, SocketTransportParseTest 2/2; frontend companyDefaults 3 + CrmMore + page smoke pass, vite build OK. Full suites NOT re-run.

2027-01-02 WhatsApp Cloud channel (KI-172), in-memory/faked network only: WhatsAppCloudChannelTest 5/5; StripeTestGatewayTest 7/7, CompanyDefaultsTest 5/5, CrmEmailingTest 9/9, DevQaIntegrationsApiTest 6/6, AutomationVaultApiTest 6/6 re-run green; frontend crm folder 15 files 161 tests + page smoke, vite build OK. Full suites NOT re-run.

2027-01-02 FULL SUITES on commit b026042e (in-memory Mongo and jsdom only; no real MongoDB, browser, network, Stripe, Meta or model call): backend 2,542 tests, 2 skipped, 0 failures, 0 errors; frontend 246 files, 2,439 tests, all passed; vite build OK earlier. The earlier intermittent failures (KI-164, KI-167, KI-168) did not occur this run; they are not fixed, only not seen.
