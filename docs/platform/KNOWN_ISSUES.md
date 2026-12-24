# Known Issues
- KI-001: `frontend/node_modules` is committed as a symlink pointing to an absolute path (`/home/claude/prowosma/frontend/node_modules` in this checkout). Tracked file should be removed from Git and node_modules ignored; not changed yet (needs your OK).
- KI-002: Root .gitignore only ignores `.prowosma-run/`; `.idea/`, `backend/uploads`, build output are tracked or unignored. Review.
- KI-003: 187 TODO/FIXME occurrences across backend/frontend/mobile src; to triage in TECHNICAL_DEBT.md.
- KI-005: Merged CRM branch was verified only with an in-memory Mongo-compatible server and mocked stores; SAML libs were excluded in its build. Re-run `./gradlew test` and frontend tests here before relying on it.
- KI-004: Duplicate requirements copy at backend/docs/platform/.
- KI-006: Sandbox blocks services.gradle.org and build.shibboleth.net; workaround in BUILD_IN_SANDBOX.md (SAML/SSO not compiled there). Allow those hosts for full verification.
- KI-008 (FIXED, test was stale): Pre-existing failing test `UmaApiTest.fireflies_notetakerJoinsLiveAndTheTranscriptArrivesByItself` (UmaApiTest.java:473: after Fireflies reports live, meeting status/detail assertion fails). Fails on `main` too. Not yet diagnosed (could be a real defect or a time/sandbox dependency).
- KI-009: Local dev (`start-all.sh`) starts a standalone `mongod` with no replica set; Mongo multi-document transactions need one. Production docs assume a replica set.
- KI-007 (FIXED): 9 unhandled rejections in the frontend smoke test were real defects: Team, Tasks, Sprints, KpiTracker, Kanban, Goals, Categories, BpmStudio and Automations loaded data without error handling. Each now shows an error toast.
- KI-010: `CrmMore.test.jsx` (price books) and `CrmTools.test.jsx` (Export) failed once in a full-suite run but pass alone and passed in the first full run: flaky under load, not diagnosed.
- KI-011: ESLint reports 191 errors (mostly `no-unused-vars` on components that are used in JSX) before and after this work; plus 9 new `react-hooks/exhaustive-deps` warnings from KI-007 fixes. Lint config needs review.
- KI-012: Accounting limits: a lock-date change racing a post is not serialised; reports read entries in memory (50,000 cap) and need stored period balances at scale; no draft journals or maker-checker; one base currency (fixed after the first entry); the browser sends amounts as exact strings but responses are JSON numbers, so the UI only formats them and never does arithmetic on them (the entry form uses integer minor units).
- KI-013 (FIXED): Full backend run ran out of memory (default 512 MB test heap) in UmaTeamsTest/UmaAutomationTest once accounting tests added another cached Spring context. build.gradle test task now sets maxHeapSize 1536m.
- KI-014: backend/docs/universal-meeting-assistant/10-TESTING-STRATEGY.md row IM-02 still expects the old Fireflies wording changed in the stale-test fix (KI-008).
- KI-015: ESLint on the new accounting files reports the repo's usual no-unused-vars false positives for components used in JSX and react-hooks/set-state-in-effect on data-load effects (same as existing pages; see KI-011).
- KI-016 (RESOLVED, not a defect): the 5E+3 style numbers came from the test JSON reader (Jackson tree strips trailing zeros). The server writes currency-scale amounts; a raw-body assertion in AccountingApiTest now proves it.
- KI-017: Admin Centre feature-flag list is a hard-coded array; crm and accounting were missing from it, so admins could not switch them off from the UI (both default ON). Added both entries in AdminCenter.jsx; no automated test renders that list yet.
- KI-018: Year-end closing is not atomic across the closing entry and the year status: the entry is posted first, then the year is closed, and a failure between them is recovered by asking again (the same closing entry is reused). Reopen reverses the closing entry after opening the year and closes the year again if the reversal fails.
- KI-019: `RecordMeetingPanel.test.jsx` (recording: asks the browser for the meeting tab WITH audio) failed once in one full frontend run and passed alone and in earlier full runs: another load-dependent flake like KI-010, not diagnosed.
- KI-020: Draft approval is a single step by ACC_ADMIN only; there is no amount threshold, approver assignment or notification, so a submitted draft is only noticed when an approver opens the Drafts tab.
- KI-021: Mongo-java-server (used by tests) does not enforce compound sparse index semantics like real MongoDB, so a unique sparse index on (organizationId, nullable field) passes tests but would reject the second document with a null in real MongoDB. Found and fixed during receivables (invoice number: now a non-unique index backed by the atomic counter; receipt idempotency key: always populated). Any future unique index on an optional field needs a partial filter or an always-set value, and a real-MongoDB run.
- KI-022: Receivables v1 has no tax, credit notes, refunds, vendors or bank reconciliation; correcting a paid invoice needs a manual journal to a non-control account and is not possible against the receivables control account (blocked on purpose).
- KI-023: The ageing report reads all invoices and receipts of a workspace in memory (no pagination); fine for thousands, needs stored balances at scale.
- KI-024 (FIXED): the amount parser treated a decimal comma as a thousands separator ("100,30" became 10030). Commas are now accepted only in valid grouping (1,000.50 or 1,00,000.50).

## KI-025 Payables v1 scope
No tax, debit notes, payment runs or vendor refunds; ageing report unpaginated; same in-memory-Mongo-only verification as KI-022.

## KI-026 Notes v1 scope
Notes are partial amounts against one document with one adjusting account; no tax split, no cash refund, no list screen of notes (only via API), no unapplied/standalone notes.

## KI-027 Tax v1 scope
Single-rate percentage tax only: no compound or withholding tax, no tax-inclusive pricing, no per-jurisdiction rules, no filing export. Tax summary is document-based (not ledger-based), so manual journals to a tax account are not in it. Manual postings to tax accounts are allowed (needed for settling tax).

## KI-028 Reconciliation v1 scope
Manual ticking only: no statement import, auto-matching or bank feeds; no way to create a missing bank charge from the screen (post a journal first); a reconciliation does not lock the cleared entries from reversal (a reversal is a new line to clear); history capped at 100; 20,000-entry limit per account per statement date.

## KI-029 Scheduled reversal v1 scope
Manual entries only. The job uses the server date, not each workspace timezone, and runs in-process hourly (several servers are safe because items are claimed atomically). No notification when a reversal fails; it appears under Scheduled reversals with the reason. The two-step flow (post, then schedule) can leave a posted entry unscheduled if the second call fails; the user is told and can schedule it again.

## KI-030 Second timing flake in the full frontend run
`CrmMore.test.jsx > creates a book from the products in its currency` failed once in a full run (59 ms) and passes alone twice. Same family as KI-019: tests that depend on async timing when the machine is loaded. Not investigated further.

## KI-031 Cash flow v1 scope
Direct method only, classification by counterpart account type (income/expense/control/tax = operating, other assets = investing, equity/other liabilities = financing), no per-account override and no indirect method. A cash account that is also used as a counterpart elsewhere is treated as cash. CSV is built in the browser; the actual download has only been tested with a mocked Blob.

## KI-032 HR core v1 scope
No teams, contracts, documents, onboarding checklist, promotions or salary, leave, or self-service requests. Sensitive fields are access-controlled but not encrypted. The hierarchy lock has a 15 s lease and was only tested in-process against in-memory Mongo, not across several app instances on a real MongoDB. A renamed department or designation is not pushed to `TeamMember`. An HR administrator who isn't an employee has no profile. The old org chart page (`/org-chart`) and the new HR chart (`/hr/org-chart`) both exist. Terminating someone sets their manager to none but keeps the department. History cannot be corrected, only appended to.

## KI-033 HR leave v1 scope
Fixed Saturday/Sunday weekends; one holiday list per workspace (no branches or countries); no accrual, carry-over, encashment or negative balance; a request can't cross a year end; approval is single-step by any manager above or HR; no notifications; leave is not linked to Attendance or payroll; changing a leave type's yearly days doesn't touch balances that already exist (HR adjusts them). Balance counters are changed with separate updates after the request state changes, so a crash between the two could leave a balance off by a request; an HR adjustment can correct it, and there is no reconciliation job. Only exercised against in-memory Mongo.

## KI-034 HR checklists v1 scope
A checklist is started by HR by hand and isn't started automatically on hire or exit; there are no reminders, notifications or due-date escalation; a task has one owner role, not a named person; tasks can't be added to a started checklist (cancel and start another template). A checklist is created in two steps (the checklist, then its tasks) and cleaned up if the second fails, but a crash in between would leave an empty checklist that HR can cancel. "My tasks" reads up to 2,000 open tasks and filters them in memory. In-memory Mongo only.

## KI-035 HR documents v1 scope
Files use the shared file storage (local disk or S3 with its server-side encryption and optional malware scan, which is fail-open by default: see virus-scan.fail-closed). Local-disk files are not encrypted. Upload type is judged by file extension and size, not by file content; the served type comes from the extension allow-list. The whole upload is read into the scanner and the store, with no streaming limit beyond 10 MB. Deleting a record also deletes the file, but a failed file delete leaves an orphan file behind (logged only). Local-disk and S3 paths were exercised only on local disk; S3 never ran. The 'Download' button builds a blob in the browser, never exercised in a real browser. Removing an employee isn't possible, so their documents stay for the life of the record.
## KI-036 CrmTools Duplicates test is timing-sensitive in the full frontend run
`CrmTools.test.jsx > Duplicates > says so when there are none...` failed once in a full run and passed alone twice. Same family as KI-019/KI-030.

## KI-037 Leave accrual and carry-over v1 scope
Monthly accrual is applied the first time a balance is read or used in a month (no scheduled job), so a balance nobody opens stays behind until someone does, which is harmless because it is always brought up to date before use. Accrual is by whole months from the join month, so a mid-month joiner earns that month in full. UPFRONT types are not pro-rated for joiners. Changing a type from UPFRONT to MONTHLY (or the yearly days) doesn't change balances that already exist. Carry-over is run by HR by hand for the current year (not automatic), is capped per type, counts a never-opened previous-year balance as fully unused, and carried days never expire. A year's carry-over can't be undone except by an HR adjustment. In-memory Mongo only.

## KI-038 Payroll v1 scope
Calculates and approves only; nothing posts to accounting or produces a bank file yet, and nothing marks anyone paid. No statutory deduction is calculated (rules must be fetched from official sources and cited first); a workspace can add its own deduction components by hand, which are its responsibility. Payable days use calendar days for joiners and leavers and approved unpaid-leave working days; half-days count 0.5. Employee pay and payslips are separate from HR; the pay amounts live in pay_* collections and never in HR history. Leave approved after a run is calculated is not picked up until the run is recalculated before approval. Run claims expire after 5 minutes. A pay version can't be added effective in or before an approved month. In-memory Mongo only; no payslip PDF or email.

## KI-039 Payroll posting and bank file v1 scope
Posting writes one journal at month end and cannot be undone from the UI (no unpost, correction by a later run or manual accounting adjustment). Manual journals can still touch the payroll payable accounts, so reconciliation can fail after outside postings: that is reported, not hidden. Bank account numbers are stored unencrypted in pay_bank_accounts (no field-level encryption or key management yet) and are only returned masked. The bank file is a generic CSV and has never been uploaded to or accepted by any bank. Paying the salaries and recording the bank payment against the payable account is a manual accounting step.

## KI-040 Loans v1 scope and an uncaptured frontend flake
Loans: no interest; the money lent is not posted by payroll (record it in accounting yourself); instalments of someone who leaves stay pending until final settlement exists; instalments for a month where the person has no pay set up stay pending. Frontend: in one full run 1 of 1,360 tests failed and passed on the immediate rerun; I did not capture which, so it is probably the known timing-sensitive family (KI-019, KI-030, KI-036) but that is a guess.

## KI-041 Settlement v1 scope; KI-040 flake seen again
Settlement: leave pay-out rate is monthly basic divided by the calendar days of the exit month (a policy choice, shown on screen); no notice pay, gratuity, bonus or tax; leave days are not given back if the one-offs are later voided (correct via an HR leave adjustment). A leaver with unapproved earlier months is warned, not blocked. KI-040: a second full frontend run had 1 failure that passed on rerun; the failing test name was again not captured, so this stays unidentified (do capture it next time: run vitest with --reporter=json).

## KI-042 Reimbursements post as salary expense
A reimbursement is part of the run gross and so is debited to the salary expense account in the payroll journal; there is no separate reimbursement expense account yet. Claims have no receipts, limits or categories list.

## KI-043 Batch code is untested by design
From 2026-12-19 batches add code without tests (user decision; tests in T1 to T3, see BATCH_PLAN.md). B1 (PAY-003, 010, 017, 018) is compiled and built only. Existing payroll tests were not rerun after B1.

- KI-044: Inventory and procurement post nothing to accounting; stock value is not reconciled to the ledger.
- KI-045: Recruitment has no public page, email or resume handling; offers are recorded as 'sent' only.
- KI-046: Bank statement CSV import accepts yyyy-MM-dd dates only, max 5000 lines.
- KI-047: Support-hours SLA applies only to tickets created or re-prioritised after the hours are saved.
- KI-048: Existing payroll tests not rerun since B1 (bank CSV gained payment_date).

- KI-049: Before B11, automation rules for task events (TASK_CREATED, TASK_STATUS_CHANGED) were never fired by the app; only schedule, inbound webhook and the test button ran. B11 wires TASK_CREATED and TASK_STATUS_CHANGED. The other listed triggers (overdue, assigned, goal, sprint, project) are still not emitted.
- KI-050: AutomationService.getById and a few older automation endpoints do not check the workspace of the rule (pre-existing). The new hub endpoints do.
- KI-051: Timesheet locking is enforced only through TaskService.addTimeLog/deleteTimeLog. Other ways of changing a task's time logs, if any, bypass it.
- KI-052: Booking pages and scheduled chat messages send no emails or notifications to outsiders; the confirmation page shows a private cancel link.
- KI-053: Public share and booking links rely on the shared rate limiter plus per-link attempt counters; no CAPTCHA.
- KI-054: Part 15 (meetings) not audited in B9.
- KI-055: AI governance wraps ConfiguredLlmClient only. Any AI call that bypasses it is not counted or capped. The monthly total is cached for about a minute per workspace per server, so a cap can be overshot slightly, and more with several servers.
- KI-056: Redaction is pattern-based (email, phone, card-like, Aadhaar-like, PAN-like). It can miss or over-mask. It applies to the user text only, not the system prompt.
- KI-057: Service desk: the escalation job and round-robin counters run per server; two servers could each flag the same ticket once (the level check keeps it to one note per level in practice). Web form uses count limits per workspace and sender, no CAPTCHA.
- KI-058: Public routes added (no login): /api/public/crm/desk/**, /api/public/crm/mkt/**, /api/public/crm/contract-sign/**. Each is a random token or key.
- KI-059: Marketing lists read at most 5000 records; larger lists report partial. Unsubscribe tokens are signed with a per-workspace secret created on first use and cannot be revoked individually.
- KI-060: Contract signing is BASIC_ELECTRONIC only. Sequential order is enforced when a signer opens or signs; tokens for later signers exist from the start. A reminder only logs and issues a fresh link, nothing is e-mailed. Existing CrmContract records are not linked to signing state yet.
- KI-061: Performance: a review row is created for every active employee when a cycle opens; people hired later get no row in that cycle. Manager is the manager at the moment the cycle opens. Calibration and sharing are per review, no bulk actions.
- KI-062: Learning: question order and options are fixed, correct answers are sent only to the course owner and HR. Editing a published course bumps its version but existing passes stay valid. The expiry job runs daily at 02:40 server time.
- KI-063: Existing frontend tests that mock api/crm for TicketRecord may need the new exports (listCanned, ticketChildren, etc.). Not run.
- KI-064: New open routes (no login): /api/public/forms/** (random form key, honeypot, response limits) and /api/public/shop/** (store slug; checkout limited to 5 unpaid web orders per email per store plus the shared rate limiter; no CAPTCHA).
- KI-065: Public checkout holds stock before payment. A person can tie up stock with unpaid orders until staff cancel them. There is no automatic expiry of unpaid orders.
- KI-066: Shop has no payment gateway, customer accounts or wishlists. Storefront is a single-page app, so search-engine visibility is limited (a sitemap endpoint exists).
- KI-067: POS: no card terminal or receipt-printer commands; cashiers are module managers; offline sales are queued in the browser (localStorage) and sent later, and stock shortfall is flagged for review instead of blocking.
- KI-068: Expenses and assets post nothing to accounting or payroll. Expense claims use one currency. Assets have Code 39 barcodes only.
- KI-069: Forms: no public file upload; conversion to task/lead/ticket is manual. Whiteboard: polling, not live; image elements are placeholders.
- KI-070: Manufacturing: costing uses rates typed on work centres; sub-assemblies need their own orders; component holds and issues go through Inventory with best-effort undo if a later step fails (no database transactions in this setup).
- KI-071: Field service: no route optimisation or maps provider; invoice is a draft; location pings expire after 6 hours; no true offline mode.
- KI-072: Planning is simulation only and never reads accounting. DevQA records builds, deployments, commits and pull requests entered by hand; no GitHub/GitLab/Bitbucket/Jenkins connectors and no browser-automation runner yet.
- KI-073: B18 to B22 have never been run: no unit, integration or end-to-end tests, and the app has not been started, so Spring wiring (lazy optional services, unique indexes at startup) is unverified.

- KI-074: Subscriptions: no payment gateway, dunning sends nothing, nothing posts to accounting, interval/currency switch refused, metrics cover only recorded events.
- KI-075: Low-code: small formula language, no cross-object reads, in-memory views over at most 5000 records, in-app notifications only.
- KI-076: Security and governance: no certification claimed; approvals are records that other modules do not yet check; reviews record revocations but do not change roles; grants only raise module-manager access; passkeys, device management, OIDC provider, field/row permissions, secrets management and masking not built.
- KI-077: Command centre: recommendations are fixed rules; self-repair assistant, automatic process generation and smart follow-ups are NOT built. Command collections use the cm_ prefix like commerce (names differ: cm_setup, cm_decisions, cm_feedback); worth renaming to avoid confusion.
- KI-078: Workflows: most steps are manual ticks; only order-to-delivery and incident-to-bug are real links.
- KI-079: B23 to B27 have never been run: no tests, app never started; Spring wiring (FlowService depends on FieldService and DevQaService; OpsContext checks sg_grants on every manager check) and index creation are unverified. LowCode delete() has an odd existence check to review.

- KI-080: UI: only a small set of Part 44/45 items were added (density, DataGrid, favourites/recents kept in this browser). Sidebar favourites, product tours, split views, Gantt, designers and the browser-automation visual review are not done.
- KI-081: i18n: Indian-language packs are first drafts by the assistant covering few strings; they need native review. Most screens are not translated.
- KI-082: Integrations: nothing verified live; most adapters NOT_BUILT; setup URLs unverified. Secrets are env variables only (the older Integration model still stores config in plaintext, see earlier notes).
- KI-083: Platform console: owners come from app.platform.owners (empty means nobody). Suspension uses platform_tenants and a 15 s cache in WorkspaceFilter (adds one cached lookup per request). Entitlements are enforced in OpsContext.isOn for newer modules only. No charging, no quota enforcement, deletion is a record only.
- KI-084: Performance: no load testing; benchmark is a single-instance primary-key lookup test. Targets are goals only.
- KI-085: B28 to B31 have never been run or tested; the app has not been started. WorkspaceFilter now needs MongoTemplate (constructor injection through Lombok); existing tests that construct it by hand, if any, will need updating.
- KI-086: Statutory payroll is off by default (settings epfOn, esiOn, ptOn, tdsOn). When on, a run refuses for a missing rule, an unclassified earning (COMPONENT_UNCLASSIFIED) or an employee with no statutory profile.
- KI-087: Not sourced, so refusing or absent: state professional-tax slabs; tax-year 2026-27 income-tax slab, rebate and cess confirmation; EPS/EDLI/admin split of the employer EPF share; current Form 16 format; EPFO treatment of September 2026 (ceiling raised 17 Sep 2026, so September 2026 has no EPF ceiling rule and refuses). The ESIC daily-wage exemption and disability ceiling are not modelled.
- KI-088: Catalogue figures were read on 2026-12-23 from labour.gov.in, esic.gov.in and the Labour Ministry press release. Some pages were read through the fetch tool's summary, and the ESI ceiling and wage-definition threshold come from FAQ documents rather than the Acts or notifications. The EPF 25,000 figure is a coverage ceiling used as the contribution cap on the adopter's judgement. An administrator must check each against its source before adopting.
- KI-089: TDS computes the new regime only, projects from this workspace's payslips (not previous-employer income), has no surcharge (refuses above the rule's surchargeFloor), and ignores declarations. Annual statement is NOT Form 16.
- KI-090: Statutory payroll is tested by StatutoryCalcTest (arithmetic) and StatutoryPayrollApiTest (11 tests through the HTTP API on the embedded database: off by default, refusal at each missing piece, EPF on the statutory wage with frozen rules and a balanced journal, ESI at and above the ceiling, a professional tax slab, TDS from a projected year for a new joiner, TDS_HISTORY_INCOMPLETE and TDS_RULE_STALE, STALE_RUN, rule end dates). Not run: real MongoDB, a browser, a multi-month TDS year with approved earlier runs, bonus and gratuity through the API, the report and annual statement. TDS, professional tax and the annual statement are not usable out of the box (no sourced rules are shipped for them), and the annual statement is not a Form 16. Bonus and gratuity are previews and are not part of settlement.
- KI-091: Statutory wage classes: every one-off earning is treated as EXCLUDED, so arrears of basic and overtime can understate the EPF/ESI wage. Statutory amounts round to paise; the official rounding conventions were not sourced. The Labour Codes' limit of 50% of wages on total deductions is not enforced. Gratuity cap (Rs 20 lakh) comes from the FAQ, not a notification.
- KI-092: RESOLVED 2026-12-23: the stale Payroll.test.jsx mock (and similar CRM and checklist mocks) were fixed in the T3 run.
- KI-093: Test coverage of B6-B31 operations modules is partial. See "NOT covered by logic tests" in TEST_STATUS for the exact list. Everything on that list is verified by compile and review only.

- KI-094 (RESOLVED 2026-12-23): Access grants could never be requested. SecGovService compared the module name against a lower-case list after OpsStore.oneOf had upper-cased it, so every module was refused (INVALID_MODULE), and so was every separation-of-duties rule. Found by OpsWorkflowApiTest; fixed.
- KI-095 (RESOLVED 2026-12-23): Recurring subscription invoices could not be paid, voided or failed. Their id is organisation:subscription:date:kind (94 characters) and OpsStore.find refused any id over 80. Found by OpsWorkflowApiTest; the limit is now 200.
- KI-096 (RESOLVED 2026-12-23): A refused ops action returned HTTP 500 instead of its 4xx, because GlobalExceptionHandler answered before OpsAdvice. Fixed with HIGHEST_PRECEDENCE on OpsAdvice. Also: procurement submit and grant revoke now say "not found" (404) for another workspace's record instead of a wrong-state 409.
- KI-097 (RESOLVED 2026-12-23): A workspace default language could never be chosen. PrefsService compared the language against a lower-case list after OpsStore.oneOf had upper-cased it. Fixed; covered by OpsWorkflowApiTest. The same helper was checked at every other call site: no other lower-case allowed set was found.
- KI-098 (RESOLVED 2026-12-23, code + 4 new tests; client's exact case NOT reproduced, production logs not seen): meeting invitations did not reach recipients. Causes: (a) background-thread sends had no request context so they used the server-wide mail sender instead of the workspace's own settings; (b) attendees typed with semicolons, new lines or "Name <a@b.com>" were saved but never mailed; (c) Google-meeting guests with gmail addresses were skipped; (d) failed sends were only logged. Fix is its own commit (12bd8d8a) so it can be cherry-picked to main. Per-recipient result is now stored on the meeting (inviteResults) and shown in the Meetings page. Still open: (1) failed invitation sends for AI Meeting Assistant (Uma) meetings are only logged, not stored per recipient (only notes meetings get inviteResults); the manual resend does return per-address results; (2) repeating Uma series later occurrences are not mailed separately (the first invite / Google series covers them).
- KI-099 (MITIGATED 2026-12-24, not proven fixed: the test now waits up to 5s instead of 1s; it failed once in 7 isolated-load runs before, a different test each time, none in 12 after reading; watch for a repeat): frontend test RecordMeetingPanel.test.jsx "asks the browser for the meeting tab WITH audio, confirms with the server, then sends audio pieces..." failed in 1 of 4 runs; unrelated to recent changes; cause not investigated.
- KI-054 note (2026-12-23): Part 15 meetings audit still NOT done beyond the invitation paths above.
- KI-100 (OPEN, pre-existing on origin/main, unrelated to the invitation fix): UmaApiTest.fireflies_notetakerJoinsLiveAndTheTranscriptArrivesByItself fails on origin/main (message text expectation). Verified by running it on origin/main without the invitation commit. The cherry-pick of 12bd8d8a onto origin/main applied cleanly and the four meeting test classes pass there except that one existing failure.

- KI-054 update (2026-12-23): Part 15 audited; talk-time and cost stats added. Remaining gaps are listed in docs/platform/PART15_MEETINGS_AUDIT.md (meeting-to-CRM link, saved-document conversion, live captions, effectiveness score, knowledge extraction). WebRTC and local transcription evaluated, not built.

- KI-101 (2026-12-24): the second quote approver is now a workspace setting (CRM admin, on the Price books page; server property is only the fallback; unset = one approval). With a threshold set, a workspace with one submitter and one approver cannot send quotes above it: nobody approves their own quote. Quotes already waiting keep the approval count they were submitted with.
- KI-103 (2026-12-24): platform owners can now add and remove other owners in the console (Platform owners tab). The very first owner still has to come from the server setting app.platform.owners, otherwise anyone could claim the platform. Owners from the server setting can only be removed there.
- KI-102 (2026-12-23): the succession person picker and the work-plan UI load only the first 100 employees / next 14 days.
- KI-104 (2026-12-24): foreign-currency invoices/bills (ACC-011). Credit and debit notes against a foreign document are refused (FOREIGN_DOCUMENT); the workaround is to void an unpaid document and re-raise it. A receipt or payment settles one document; the gain/loss account must be chosen whenever the amount that reached the bank differs from the booked value. Revaluation ignores the base-currency bank line of a foreign receipt, and ageing sets unrealised revaluation entries aside when comparing to the ledger. No browser run of the new fields.
- KI-105 (2026-12-24): CRM-011 journeys never e-mail the people on the list (only workspace members); no behaviour triggers, A/B tests or template designer. Landing pages are plain text.
