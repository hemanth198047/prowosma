# Decisions
- D-001 (2026-12-17): Project memory lives in docs/platform; CLAUDE.md at repo root references it. Work on branch `setup/project-memory`.
- D-002: Actual database is MongoDB, not PostgreSQL; frontend is JS not TS. Respect existing stack (Part 3/4). Accounting integrity (BigDecimal/Decimal128, atomic posting) requires a design review: MongoDB multi-document transactions need a replica set. To be decided before Phase 07.
- D-004 (2026-12-17): feature/prowosma-crm merged (no-ff, no conflicts) into setup/project-memory at your request. CRM keeps its own docs in backend/docs/crm; platform docs reference them rather than duplicating.
- D-005 (RESOLVED 2026-12-17): Accounting integrity does not depend on multi-document transactions, because local dev runs a standalone mongod. A journal entry is ONE immutable document with embedded lines, so a single insert is atomic. Unique indexes (organizationId, idempotencyKey) and (organizationId, number) stop double posting and duplicate numbers; numbers come from an atomic findAndModify $inc counter. Balances are computed from entries, never stored. A reversal is a new entry (reversesId, key "reverse:"+id); nothing is edited or deleted. Amounts are Decimal128/BigDecimal; dates are ISO strings. Known limits: lock-date race window, reports computed in memory (50,000-entry cap), no drafts, single base currency, no maker-checker. Reversible: if a replica set becomes standard, drafts/approvals and stored period balances can use transactions.
- D-003: A copy of MASTER_REQUIREMENTS.md already existed at backend/docs/platform/ (byte-identical after normalising CRLF to LF). Left untouched; docs/platform/ is authoritative.

## D-008 Payroll basis and rules (2026-12-18)
Payable days = days employed in the month (joiners and leavers prorated by calendar days) minus unpaid-leave working days; salary lines are scaled by payable days / calendar days in the month. Consequence: an unpaid working day costs 1/(days in month) of pay, not 1/(working days). Fixed deductions are not prorated. Each line is rounded HALF_UP to the currency's decimals, individually. Net can't be negative: the whole calculation is refused (NEGATIVE_NET) rather than clamped. A run is one per workspace and month (deterministic id). Statuses DRAFT, CALCULATING, CALCULATED, APPROVED; recalculation only before approval; approver must differ from the calculator unless the workspace setting is turned off; approved payslips are never edited. Pay assignments are append-only and effective from the first of a month. Payroll access is its own role (workspace owner/admin, plus named payroll admins), separate from HR admin: HR admins, managers and colleagues see no salary. Salary values are never written to HR history. No statutory deductions (EPF, ESI, PT, TDS, gratuity, bonus) are calculated: their official rates were not fetched and cited, and a rate typed from memory is not acceptable. Calculation is separate from payment: no code marks anyone paid.

## D-007 HR records and the existing people directory (2026-12-18)
The workspace already has `TeamMember` (login members, with title, department and `managerId` shown on the old org chart page). HR employee records are a separate collection (`hr_employees`) because an employee may not have a login and HR data has stricter visibility. To avoid two answers to "who reports to whom", HR is the source of truth for anyone who has an HR record: when an HR record is saved, the `TeamMember` with the same work email gets its manager (mapped through that manager's own work email), title (designation) and department (name) updated, one way. People without an HR record keep using the old fields unchanged. Not yet synced: a department or designation rename, and deleting a link. Reversible: remove `linkMember`.
Other HR decisions: visibility tiers (directory, personal, full) are built per response in `HrViews`, never by returning the entity; lists and the org chart are always directory tier; history stores names of changed personal fields, never values; reporting-line writes run under a per-workspace lock document (`hr_locks`, insert-or-take-over-expired-lease) because there are no transactions; unique indexes use only always-present fields (work email, employee number, names) to avoid the null-index trap of KI-021; no encryption at rest, because no key source exists (inventory HR-025 BLOCKED).

## D-006 Tax model (2026-12-18)
Tax codes are a single percentage (0-100, at most 4 decimals) with a SALES or PURCHASE kind and one tax account. Prices are tax-exclusive: tax = net x rate / 100 rounded half up per line, in the currency's minor unit. A code's rate is immutable (change the rate = new code); each document line snapshots the rate and tax amount, so posted documents never change. Notes carry an optional code and treat their amount as gross (tax = gross - gross/(1+rate)). The tax summary is computed from posted, non-voided documents and notes by date, not from the ledger. Reversible: compound and inclusive tax can be added as new fields without changing stored amounts.

## D-009 Statutory payroll (2026-12-23)
Rates and ceilings stay data, never code. Rules gained an end month so a superseded figure can't apply to later months. Sourced figures ship as a catalogue that an administrator checks and adopts (the rule is then in their name); nothing is active until adopted. Statutory deductions are off by default so existing payroll is unchanged. Statutory wage uses the Code on Wages add-back test; every earning needs a wage class. Employer contributions are shown apart from deductions and credited to the deductions payable account on posting. Where an official source was not read (state PT, TDS slabs for 2026-27, gratuity divisor, Form 16 format) the calculation refuses with RULE_MISSING instead of using a remembered number.

## 2026-12-25: which plan system is the source of truth (SAAS-010)
- **Customer billing** (what a workspace pays and its self-serve seat limit): `Subscription` + `PlanCatalog` + Stripe (checkout, portal, signed webhooks). It is the source of truth for the customer's plan and invoices.
- **Platform records** (`platform_plans`, `platform_tenants`): the operator's own entitlements and overrides: module list, extra quotas (seats, storage MB, AI calls per month), coupons, trial dates, suspension. They never charge anyone.
- Where both speak, the stricter limit applies (seats: the lower of the two). No third plan system is to be added.
- Suspension is checked in one place (`TenantGate`); public routes call `TenantGate.require` right after they find their workspace.
- Deletion is off unless `app.platform.deletion-enabled=true`; a person who belongs to another workspace is moved there, never deleted.
- Custom domains identify only a public page (a public form or booking page); a domain never selects the workspace for a signed-in request.

## 2026-12-25 TIM-010 (Part 24)
- New package `timeplan` under the Schedule module's feature switch and managers. Rates, costing, budgets, policy changes, allocations and balancing are manager-only; focus sessions and day plans are private to the person (managers included).
- Rounding is applied when time is invoiced or counted as billable; logged minutes are never rewritten. Overtime = larger of daily and weekly overtime, never the sum.
- A budget's amount is compared with billable time valued at billing rates.
- Invoices from time: each billable entry is stamped with the invoice id and billed once; time with no rate stops the invoice (no silent zero billing); only DRAFT invoices can be deleted (frees the time). Invoice money fields are still `double` on the stored model (calculation is BigDecimal) — a later migration if exact storage matters.
- Time entries are always recorded for the signed-in person (the body's `loggedBy` is ignored).
- Weekly repeating bookings are all-or-nothing and share one cancel link.

## 2026-12-25 HR-013 self-service decisions
- Self-service lives in `HrSelfService` (`/api/hr/self/*`). The "My team" dashboard is built only from data a manager can already open (only what a manager may already see of reports: names and join/probation dates; no pay, date of birth, national id or leave reasons); HR administrators see everyone.
- An employee changes protected details (first and last name, date of birth, national id) only through a change request that another HR administrator approves (HR administrators can still edit them directly on the record); HR cannot decide its own request. The decision is one conditional write (PENDING to APPROVED/REJECTED), and approval is refused if the record moved on since the request was made. If applying the change fails, the request goes back to PENDING.
- One pending request per person at a time; a reason is required; rejection needs a reason.
- After a request is decided or cancelled, the national id in it is cut to the last four characters so the history holds no second copy. Status for HR-013 and TIM-010 is IMPLEMENTED_UNVERIFIED (the vocabulary's own term for built and tested only in memory), not IMPLEMENTED.

## 2026-12-25 seven-row decisions
- Leave pay-out while employed: request by the person, decision by a payroll administrator who is not that person; the pay month is chosen by the approver and must be unlocked; amount = monthly basic in force that month / days in that month x days, as a one-off earning (the same basis as exit settlement). Days leave the balance in one conditional update; any later failure puts the request and the balance back. Statutory treatment of leave pay-out is not applied.
- Carried days lapse only when HR runs the lapse after the type's expiry month; carried days are used first.
- Promotion proposals: the person concerned does not see a proposal until applied; the proposer and the subject can't decide; pay is attached only by a payroll administrator and the proposer never sees the amount. Future-dated changes apply when HR runs 'apply due' (no scheduler).
- Policy audience conditions are stored as rules with ALL/ANY; the first rule is mirrored in the old scope fields so older readers still work. Country is free text matched ignoring case.
- Office capacity is checked and saved under one per-day lock; leavers' plans don't count. Required office days are capped by working days left after weekends, holidays and approved leave. Check-ins can't show where a person worked.
- Status for these rows is IMPLEMENTED_UNVERIFIED, not IMPLEMENTED.
- HR-024 re-opened: the requirement is configurable policies (rules) per country/branch/department/category; only the audience of announcements was built.
- Pay-out is tied to its year: once the next year's carry-over is applied it can't be approved or reversed (it would count twice or lose days).
- Leave rules by group (HR-024): overrides live on the leave type; precedence department > location > country > employment type, applied per amount; effective type is computed on read, the stored type is unchanged; existing balances are not recalculated.
- Talent pools and suggestions (HR-022): HR-only, never shown to the people; suggestions rank by number of skill requirements met and are a starting point, not a decision. Headcount budget amounts are visible to HR administrators; pay run rates only to payroll administrators.
- Documents (HR-010): employee uploads are limited to ID proof, certificate and other, and stay 'not verified' until HR verifies; reminder emails are sent only when HR presses the button, once per 14 days per document, with the claim taken before sending and undone on failure.

## 2026-12-26 HR-009 and HR-008
- Contracts: exactly one ACTIVE contract per person, enforced by a conditional update under a per-person lock; replacing needs a reason and a later start date; history is never edited.
- Assets: an item is issued to one person at a time by a conditional update on its state; a leaver cannot be issued items but can still return them; unreturned items are shown, not enforced, at settlement.
- Exit checklist: chosen on the exit form; a checklist that can't start never undoes the recorded exit, the reason is returned instead.
- Lost assets: an issued item can be retired with a required note, and the log keeps the holder; nothing needs a false "returned" entry.
- Helpdesk: assignee must be a workspace owner, admin or HR administrator; reply targets measure the first HR reply only; emails never contain ticket text; a failed email never fails a reply.

## 2026-12-26 HR-016
- Attendance reaches payroll only through unpaid days HR confirms per person and month (with a reason, never for themselves); the suggestion counts absent and short days as 1 and half days as 0.5. Payroll adds confirmed days to unpaid leave; changes are refused once payroll for that month or a later one is approved.
- A rotation is a cycle of shifts counted from an anchor date, also backwards before it; assignments stay effective-dated.
- Geo and device capture was left out on purpose: it needs a privacy and consent decision from the user.

## 2026-12-26 HR-016 review fixes
- Attendance only suggests unpaid days; HR confirms. A holiday or day off never counts. Approved half-day leave covers one half of that day; a full-day leave suggests nothing.
- A confirmation records what attendance suggested at the time and is flagged when it later differs. Zero confirmations are stored, so payroll can refuse approval of a run calculated before any later confirmation (same STALE_RUN pattern as adjustments).
- An assigned rotation's pattern is frozen (rename and deactivate only), because the pattern is resolved by date and an edit would rewrite past days.
- Advisor review round 2: leave approved after a short or half day covers the whole day; assigned shifts keep their days worked (SHIFT_IN_USE); payroll approval also refuses when a confirmation no longer matches attendance (UNPAID_DAYS_CHANGED) so confirmed days cannot double up with unpaid leave; the unpaid-days screen says when the list was cut at 1,000 people.

## 2026-12-26 HR-021
- Anonymous reports store only the date and a hashed one-time code; the application never writes the reporter's account, employee id or time of day. The platform's generic per-account request counter (rate_limit_windows) records only an account and a minute; server, proxy and access logs may show that an account used the anonymous reporting page and when, and the notice says so. HR is not emailed on filing or replying, because an email gives the minute; the Cases page shows an open count.
- Drafter and issuer must differ by default (HrDisciplinarySettings keyed by workspace id, `requireSeparateIssuer`), changeable only by a workspace owner or admin so a one-person HR team isn't locked out.
- Disciplinary records never create deductions. A suspension is shown beside the HR-confirmed unpaid-days step; HR decides the days.
- Suspensions carry their own suspended-from/to dates; `validUntil` only says how long the record counts. For people with no shift, payroll approval also compares unpaid leave days at confirmation with now (UNPAID_DAYS_CHANGED).

## 2026-12-26 PAY-002 / PAY-001
- Every way of adding a pay version (pay screen, bulk file, promotion) goes through HrPayChanges; HrPayroll.insertVersion is package-private so approval cannot be bypassed. Approval is a workspace setting (`requirePayChangeApproval`, off by default; only a workspace administrator can change it). The proposer never approves: for a promotion the proposer is whoever decided it, not whoever applied it. Approval refuses when the pay version in force changed since proposing.
- Applying is resumable: APPLYING is claimed with a 60-second lease, the pay version carries the change id, a retry is a no-op. An interrupted apply still shows as waiting.
- Bulk files are all-or-nothing, up to 500 rows, with optional component, grade, structure and gradeException columns; with approval on, one change per person per file and a file can be reviewed in full then approved or rejected as a whole (applied row by row).
- Salary grades are bands for the basic. A version with no grade named keeps the grade in force, so a graded person can't be paid outside the band by leaving the field blank; outside the band needs a recorded reason, leaving a grade needs the word NONE and a reason. Structures are copied into each version (provenance only), never linked, so editing one never rewrites pay.
- A pay version applied after a run is calculated makes approving that run STALE_RUN.

## PAY-009 one-off earnings (2026-12-26)
- Each one-off earning stores a category (INCENTIVE, BONUS, COMMISSION, OTHER) and a taxable flag; `PayStatutory` leaves non-taxable one-offs out of the professional-tax and income-tax base. Commission is a label only.
- Optional approval (`requireOneOffApproval`, only a workspace admin can change it) applies to manual one-offs, hand-typed overtime and CSV rows. Overtime approved from attendance, arrears, leave pay-outs, claims and settlement lines keep their own flows.
- Nobody can add, approve, reject or void a one-off on their own pay while approval is on. DECISION: one payroll administrator can still void another person's approved one-off (recorded as voidedBy; the run must be recalculated and approved by a separate approver if that setting is on).
- CSV header is validated strictly when it names category/taxable/note; a misspelt header rejects the file.

## PAY-011 to PAY-015 and PAY-008 (2026-12-26)
- Loan interest is reducing-balance, typed by the administrator (0-60%); the interest goes to a loan interest income account, principal back to the loan account. A loan payout is recorded (debit loan account, credit bank) once, never sent to a bank.
- A final settlement recovers outstanding loan principal through the loan account; undo restores loans, leave and lines and is retry-safe. Notice pay, notice recovery and exit bonus are settlement lines at the day rate and wait for approval when one-off approval is on.
- Claims: with any active category a claim must use one; limits are checked at submission and again at approval. A reimbursement is taxable only when its category is marked taxable by the company (no assumption of law). Receipts use HR file storage; only the claimant and payroll administrators open them.
- Benefits are charged on payslips only when the new workspace setting is on (off by default so nothing changes for existing workspaces): whole month for any month the enrolment covers, once per plan, never for months after a leaver's exit; employee share is a deduction, employer share an employer cost; a change after calculation makes the run stale.
- Bank file: configurable layout of one generic CSV; no bank format without the bank's official spec.
- Arrears: separate taxable, non-taxable and deduction lines; what earlier arrears already paid is taken off; arrears earnings stay out of percentage-of-gross deductions; a recovery of overpaid pay or notice credits salary expense (RECOVERY lines), deductions given back are cleared against deductions payable (DEDREFUND lines).

## 2026-12-26 payroll reconciliation, analytics, cash flow
- Bank statement check (PAY-016) only reports. It never marks anyone paid or posts; the statement is not stored. Amounts are read strictly and never guessed (decimal comma only in semicolon files). A match by amount alone needs a line that names nobody in the run and is flagged.
- Payroll analytics (PAY-019) shows payroll expense as booked (gross - deductions given back + employer contributions - recoveries), tied to the journal in tests; overtime is flagged on the slip line instead of found by name for new slips.
- Cash flow (ACC-012): per-account section override is stored in settings, cash accounts and groups refused, audited.

## 2026-12-27 asset registration, approvals, planning and the ledger
- Goods registered as assets from a purchase order leave stock at the stock cost; the monthly stock posting debits the asset cost account for them (not cost of goods). Foreign-currency orders are refused (KI-118).
- Depreciation never exceeds cost less salvage (opening figure and posted months count); a disposal of a used-up asset does not wait for months that cannot be posted; disposal journals cannot be reversed.
- Approvers see the Automations tab; the approval list carries a server-computed record name and never the stored record values.
- Plan formulas are read by a hand-written parser (PlanFormula), never a script engine. Plans stay simulations; an approved plan is published to a budget store (acc_budgets, one per year) that the Accounting Budget report reads. Posting actuals to the ledger from a plan is not done.
- A plan year has a first month (April to March supported); a new version keeps it and carries actuals only for the same year and first month.

## 2026-12-27 pay calendars (PAY-003)
- The default calendar stays the PaySettings monthly one; run ids, slip ids and every existing record are unchanged. Other calendars are separate documents (pay_calendars) and a person's calendar is effective-dated history (pay_calendar_members), never edited.
- A run is keyed by calendar and period start (code~YYYY-MM-DD in the URL). A run keeps `month` as a real YYYY-MM, the month the period ends in, so month queries still work. Month-based inputs are taken per person, in the one period that ends in the month, overlaps their time on a calendar (from their join date) and ends last (inputPeriod); `closing` on a run is a display hint for the default view only.
- Weekly pay is monthly x 12 / 52 (fortnightly 12 / 26) prorated by days. Fixed deductions are scaled the same way. A pay revision applies from the first period that starts on or after the 1st of its month.
- Statutory deductions are monthly rules: a weekly or fortnightly run is refused while any is on, rather than applying monthly ceilings and slabs to part of a month.
- A person can move to another calendar on any date after the last approved run, except between two monthly calendars where it must be the 1st of a month (statutory deductions would otherwise be charged on each part of the month). Each slip is clipped to the days the person is on that calendar (membership windows), so each day is paid once. The month's inputs are taken in one period only: the last period ending in the month that overlaps the person's windows (inputPeriod); a month no period qualifies for refuses inputs (NO_PAY_PERIOD). Calculating, then moving someone, then approving gives STALE_RUN.
- Unpaid days confirmed from attendance are a month-wide count and are refused for weekly/fortnightly people (UNPAID_DAYS_PERIOD); unpaid leave by date works. A calendar's frequency and first day are fixed once anyone has been placed on it; a calendar with people cannot be switched off.
- Locks ("is this month closed", "is this month or later closed") look only at runs of the calendars the person is paid on. Approving a run checks and settles only its own calendar's people.
- Arrears are refused for people on another calendar rather than comparing against the wrong slip.

## 2026-12-27 success plan automation (CRM-015)
- Actions on a step: FOLLOW_UP, EMAIL_OWNER, ADD_TAG (tag), SET_LIFECYCLE_STAGE (stage, upper-cased with underscores), CREATE_TICKET (priority). The argument is checked when the playbook or plan is saved.
- A step with `waitFor` (TICKET_RESOLVED, DEAL_WON, SURVEY_ANSWERED) is never run on its due date; the nightly job ticks it when the event has happened for the company since the plan was created (ticket resolvedAt, deal WON and updated, ticket csatAt), then runs its action once. The claim is one conditional write, so it can't run twice.
- A survey answer is tied to ticket.companyId, else the deal's company, else the contact's primary company (or only company); otherwise nothing starts.

## 2026-12-27 approvals: deadlines, cover, e-mail link (CRM-017)
- Deadline is a rule parameter (deadlineHours 1-720). Each step records when it began waiting (askedAt). One reminder per step (conditional write on remindedAt); a failed e-mail is not retried hourly.
- Cover is self-service and per approver (crm_approval_cover, one row per person): the cover decides as themselves; decidedBy/decidedVia (SCREEN, COVER, LINK) and an audit `onBehalfOf` say what happened. Cover must be a workspace member; up to 90 days.
- The e-mailed link carries a random 32-byte token; only its SHA-256 is stored on the step. It decides as the step's approver. GET shows, POST decides (so a mail scanner can't approve). The cover gets the notification without the link.
- Link base is app.frontend.url (FRONTEND_URL).

## 2026-12-27 (AST-010, MFG-010, PLN-010 extensions)
- Declining balance: each month takes yearly rate/12 of what is still on the books, but never less than straight line over the months left, so the asset ends exactly at cost less salvage with no lump. Months are rounded to 2 decimals as charged; register and posting use the same running figure (AssetService.cumulativeFor).
- Terminal order lookup is a text box (a keyboard-style scanner types into it); no camera scanning and no scanner hardware was tried.
- Plan lines name ledger account codes (revenue lines read income accounts, expense and hiring lines read expense accounts, capex refused, an account on one line only). Per-line actuals are a comparison report (POST /plans/{id}/scenarios/{name}/line-actuals); they are not written into the rolling forecast.

## 2026-12-27 (BI-010, CRM-020, FLW-010, AUT-010)
- Workspace membership is the owner (Workspace.ownerEmail) or a team-member row; CrmContext.isMember is the one check, used by approvals, report recipients, automation rules, quotas and territories. Earlier code that only looked for a row rejected the owner.
- Scheduled jobs cannot judge access profiles in a request, so people under a restricting profile are skipped (report recipients, overview subscribers, limit alerts).
- Workflow step proofs are read-only reads of other modules, shown only to people who may read that module; a linked step is refused without its record unless a manager overrides with a reason. A process with nothing linked ticks by hand as before. Contract signing is not checked (the result says so).
- Automation retries resume at the failed action, never repeat earlier ones, and drop if the rule is switched off. Failure e-mail goes to the rule's creator only, at most once an hour per rule.

## 2026-12-27 (PRC-001, INV-001)
- PRC-001: payment from the order records the payment in the books through Accounting only (no money sent, no bank file). Needs a matched order or a kept override reason; idempotent by client key. Matching tolerance is one workspace setting (0-20%), not per supplier.
- INV-001: stock account per category / per warehouse (warehouse wins). Transfers between warehouses with different accounts post value between them; refused if the two legs were costed differently. A posted month is reversed from Inventory (not from the Accounting journal list), kept as REVERSED, and may be posted again as a new entry.
- Not built (PRC-001): requisitions with budget check, bidding/RFQ, supplier portal, stock journal on goods receipt. Not built (INV-001): batches, serials, expiry, FIFO, landed costs, picking/packing/dispatch, per-movement posting.
## 2026-12-28 Client resilience
Fix kept on branch `fix/client-resilience` and merged into setup/project-memory. NOT pushed to `main` (auto-deploys to the client within 2 minutes) until the user says yes. Invoice workspace-check hotfix to main still awaits the user's yes.

## 2026-12-30 CRM-015 / CRM-017 / CRM-026 and the full decisions workbook
- The user's decisions for every pending row are saved verbatim in docs/platform/USER_DECISIONS_2026-12-30.md. Where an answer says "obtain official text / accountant approval / real hardware / separate approval", the feature stays blocked or disabled until supplied; nothing statutory is guessed.
- CRM-017: one central approval engine (approvals package) for every module; approvers need no module access; self-approval blocked by default; any role change reroutes pending approvals (literal reading of the decision).
- CRM-026: AI actions use that same engine (module AI_ACTION). Levels 1–4 as decided; prohibited and unknown types blocked; approvals bound to exact action + record versions; AI never decides or edits policy. Level 2 (confirm your own request, or the record owner) is the only level where the requester may approve.
- CRM-015: success plan from a poor survey answer is started under an atomic claim; later answers are noted on the existing plan.

## 2026-12-30 PAY-001 completion
- Exceptions (outside grade band, placed against placement rule, component outside its grades, pay dated before the current month) are never applied directly: they become a pay-change proposal that another payroll administrator approves. Workspace setting requireExceptionApproval (default ON, including for existing workspaces whose settings document lacks the field; only a workspace administrator can change it). Back-dated pay needs retroReason.
- Placement rules: most specific then priority; same match+priority with different grades refused at save; a rule that placed someone is immutable (switch off and add new from later month).
- Grade band changes are dated and never start in the past; pay judged by the band in force for its month.

## PAY-009 / PAY-010 / PAY-012 (2026-12-30)
- Commission: plans by role, product and team; eligible sales are net realised (after returns and credits); tiers, threshold, target, split credit and payout period are configurable; manager approves; void or reversal needs a second person when `requireExceptionApproval` is on. Tax treatment is a required per-plan company choice, not a built-in rule.
- Overtime: a per-day request needs attendance (or a stated no-shift exception) and supervisor approval; it settles as pay or compensatory leave, never both. Settlement requires a verified statutory rule; without one it stays APPROVED with `RULE_MISSING`. The older monthly flow is unchanged (a deliberate choice, to keep working behaviour). Missing approval never deducts pay.
- Benefits: charged by calendar days that are both covered and employed (days counted once across enrolments in one plan); FULL_PERIOD and FIRST_DAY_ONLY are explicit plan exceptions that need a stated reason. Enrolling or ending cover inside a month payroll has not approved is applied directly; one that reaches an approved month becomes a request approved by a second administrator, and approved months are never rewritten: a visible catch-up (deduction) or refund line per closed month goes to the first open month, with the company share carried as an employer amount. A negative company total is allowed; the payroll journal debits what is owed to the provider for it, and reconciliation accepts that.
- Benefit tax: dated, append-only rules per benefit type (TAXABLE, NON_TAXABLE, PARTLY_EXEMPT with a monthly exempt amount), each with an https official source, date checked and a payroll or chartered-accountant sign-off. A rule change makes a calculated run stale.

## 2026-12-30 PAY-012 review fixes
With exception approval on, any back-dated enrol/end needs an approved request even when no approved month is reached (empty catch-up allowed). Catch-ups are priced from what payslips actually charged; tax on them uses the item month's own rule. Added CANCEL kind. Existing workspaces: part months now charge by days; company-paid benefits with income tax on need a tax rule before payroll calculates.

## 2026-12-30 PAY-011/013/017/020/021/024/025/027, KI-126/127
Statutory and tax content stays rule data with an https source and verified-on date; absent data gives RULE_MISSING or FORMAT_MISSING, nothing is guessed. File layouts, declaration rules, surplus schedules and loan interest changes each need a second person with the named role. Exports are prepared, hashed and approved but never transmitted. Posted entries are corrected by linked contra journals only. Old regime uses age-band slab rules (age on 31 March of tax-year end, pending CA acceptance). ESI exemption needs reason and document reference plus scope; ESI contribution period continues only on approved/posted history. A pending settlement approval holds back the month's run approval and the receipt. Typed gratuity taxable/lastMonthlyWage are refused; tax comes from exemption rules.

## 2026-12-30 INV-001, PRC-001, MFG-010
Inventory valuation is per item row: the method is stamped on the row when it is created, so a later policy change never switches existing stock; changing the policy converts stock only through a proposal, a different manager's approval and a resumable apply, and keeps the value unchanged. Procurement budgets are separate collections (lines, ledger with unique keys, settings) and a guarded atomic update stops two approvals taking the same budget. The supplier portal is not a staff login: it has its own opaque session token read only by portal endpoints, so each side is useless on the other's endpoints. Operators sign in with badge and a PIN they choose; PINs and badges are hashes. Rates from payroll/assets are snapshots released by the data owner and applied separately.

## 2026-12-30 PLN-010, ACC-012
ACC-012: reports no longer refuse above 50,000 entries. The general ledger returns one page (size up to 5,000) while totals and the closing balance cover the whole range; opening balance and the trial balance come from database aggregation; the ledger and cash flow are streamed one entry at a time. Stored balances: one document per organisation and month in acc_period_balances with per-account debit and credit, entry count and totals; only months that end on or before the period lock date are stored or used, and only as a contiguous run from the first month; inserting an entry into a stored month marks it STALE; Verify recomputes from the ledger and marks any month that differs. Rebuild is a controlled action for accounting admins and is audited.
PLN-010: budgets are a new workflow beside plans (collections pl_budgets, pl_budget_versions). Lines are by account (income or expense) with department or cost centre, optional project and item, and one amount per month. Roles: manager or the department's named owner edits and submits; an accountant or admin validates; only an accounting admin approves; by default the three must be different people (a manager can switch this off, audited). One effective version per budget; approving supersedes the earlier one. A change is a new version with a note. Accrual actuals are the default; the cash basis counts only entries whose cash lines are all reconciled and carries a KI-119 warning. Annual budgets publish to acc_budgets on approval.

## 2026-12-30 FRM-010
Auto-conversion is per published form and enabled only by a manager (audited). Public submissions enter TRIAGE and run rules only after a manager approves, under that manager's rights; private-form submissions run at once. Duplicates (same mapped e-mail within 7 days) link to the existing record. Uploads are held in a separate store, scanned, and openable only when CLEAN; infected files are refused. Challenge tokens are consumed only after answers validate.

## 2026-12-30 TIM-010
Old time entries without a person are an unassigned historical state: kept, uneditable, undeletable, excluded from person-based pay, billing, cost and utilization, and reported with their own totals. Mapping needs an evidence type and text, a reason, a workspace member, an open timesheet week and an uninvoiced entry; a preview changes nothing; a batch can be undone unless something was invoiced or locked since. Restricted access profiles stay out of invoices (KI-144 item 3) until decided.

## 2026-12-31 REC-001
One transactional acknowledgement per application, on by default, with a tracking reference and a privacy notice; no marketing assumed. Resumes are scanned, read locally for contact suggestions only, and applied only after an HR administrator checks them; no scoring or protected-trait data. Background checks are a record: approved provider, a second administrator approves spending, written consent first (90 days), result summary typed in, a different administrator reviews, and an unfinished or uncleared check blocks conversion to employee. No provider is called and nothing is bought.

## 2026-12-31 PRF-010
Career paths are guidance only: job families and levels (IC and manager tracks) with a competency matrix owned by HR administrators; a level may be linked to one designation, and then people on that designation sit at that level; otherwise HR sets it with a reason, recorded in history. A person sees their own current level, the next step, moves across tracks and levels they chose, with gaps from recorded skills; a manager sees a report's paths and gaps but aspirations only if the person shared them (separately for manager and HR). Growth plans reuse development plans with a step per gap and a note that it is not a promotion decision. Internal openings are recruitment jobs flagged internal: never on the public careers page; employees apply, HR sees it in recruiting, the manager is not told. Career conversations are one-on-ones with kind CAREER and starter prompts. Nothing here ranks, scores, recommends pay or promotion, or changes a designation or salary.

## 2026-12-31 DOC-010
Search inside files uses free local tools only: PDFBox and POI for text and Office files, Tesseract for pictures and scans where installed; nothing is sent to an outside service and no paid OCR or conversion is used. Indexing is a queue (upload, restore of a version, manager requeue, background job); only the current version is searched and the words never leave the server. Search stays permission-aware because results are filtered to files the person can open. Conversions make a new file and never change the original, with a size/time limit and a throw-away folder. Backup is a checksum-verified ZIP; restore verifies everything first and never overwrites. Approvals and acceptances are recorded against one version's checksum and are superseded by a new version; they are internal records, not legal signatures.

## 2026-12-31 SUP-010
Customers sign in to the portal as CRM contacts with their own login (invitation link, password of 10+ characters, locked for 15 minutes after 5 wrong tries, session token kept only as a hash, 12 hours); they are never workspace members and see only tickets raised for their own contact and only public replies. The chatbot is opt-in twice (workspace setting off by default, and the customer ticks it) and answers only from published PORTAL articles, then hands over to an agent. E-mail-to-ticket takes messages posted to a secret intake address by a connector or relay and holds no mailbox credentials; no mailbox or address was created. It ignores automatic mail and our own addresses, drops duplicates by message id, threads by In-Reply-To/References or the ticket number in the subject, accepts a reply on a ticket only from the person it belongs to (anyone else gets a new ticket), and scans every attachment. Change records need a rollback plan and dates before submission, are locked while waiting for approval, and can only become approved through the approvers' decisions (never by moving them by hand). Feedback links are e-mailed through the existing mail gateway only when the ticket is resolved and the contact has not unsubscribed, and nothing is noted unless the mail was sent.

## 2026-12-31 AUT-010
Outbound HTTP from automations is deny by default. A workspace admin registers each exact HTTPS host (and optional path prefix); registration is refused unless the host resolves only to public addresses, and the check is repeated on every call, with the connection made to the address that was checked (against DNS rebinding). Private, loopback, link-local, metadata and mapped addresses are blocked; IP-literal and internal names are never accepted; redirects are never followed. Credentials live in a vault encrypted with the platform field key (refused if the key is missing), are masked everywhere, are scoped to named destinations, carry a version and optional rotation reminder, and every create, rotate, delete and destination change is written to the activity log without the value. A rule cannot carry headers or credentials: the only secret is the one bound to the destination, added at the last step. The vault routes are admin-only for reads too.

## 2026-12-31 AI-010
AI governance now has: an emergency kill switch (reason required, logged); a money budget worked out from admin-entered prices; monthly caps per workspace, per person and per background service, with background jobs counted against the service and, where a person started them, that person; prompt-injection protection (OFF, FLAG default, BLOCK) made of a standing instruction, counted detection, a hidden marker whose repetition withholds an answer, and removal of remote images from answers; an opt-in answer cache (per person, encrypted, never for background work, never for text that was masked or flagged); free-first routing with a human approval for paid fallback that needs a budget above zero and lapses when the budget is removed; a versioned prompt library where only an approved active version is used; and evaluation sets that can test a draft version and name regressions. The older assistant path was brought under the same checks. Permission-aware masking was NOT built (KI-150).

## 2026-12-31 KI-144
Decided by the owner: restricted access profiles that include VIEW_FINANCIALS reach /api/time/invoices (reads and writes); the controller's own money check still applies on every call. Profiles without the capability stay refused. Tested in TimeAttributionApiTest and AccessScopeTest (in-memory only; the rest of the backend suite is re-run with the CMD-010 batch).

## 2026-12-31 CMD-010
Natural-language questions are gated (off by default, manager switch, per-person and per-workspace daily limits) and read-only: the context is only what the asking person may already see (attention lines, a few example records each, active decisions), each item gets an id, the model is told to answer only from those and cite them, invented citations are removed, an answer with no valid citation is discarded, and when the AI is unavailable a plain list of the matching records is given. Questions go through the AI governance layer (kill switch, budgets, free-first routing, paid fallback only after approval). Follow-ups are deterministic, weekly, per person, and send nothing. The self-repair assistant is diagnostics plus proposals with steps, test and rollback; the product has no operation that applies a change.

## 2026-12-31 BRD-010 and LCD-010
Owner decisions are in USER_DECISIONS_2026-12-30.md. Built phase 1 of both. Board: per-workspace live switch (default off), content-free nudges only over STOMP, cursors and presence throttled and identity taken from the connection, replay-safe offline queue (operation ids, ordered, id and revision remapping), resync, automatic versions, pictures served via the board. Low-code: layout sections with drag-and-drop designer, cross-object reads and totals through prepared variables (the expression language itself stays closed), values computed on read, `resultType`, restricted-value protection. Rows stay PARTIALLY_IMPLEMENTED (richer board collaboration, real-socket/browser verification). Tests: in-memory Mongo and jsdom only.

## 2026-12-31 FLW-010
Owner decision: proceed incrementally, event-driven where capabilities exist, dependent steps stay manual. Built a 10-minute background catch-up (not true events) that ticks steps proven by other modules, using the process owner's access, marked automatic, failing closed; more proofs for HR, procurement, order-to-delivery and lead-to-cash. Steps without a real record stay manual (KI-153). Row stays PARTIALLY_IMPLEMENTED.

## 2026-12-31 PERF-010
Owner decision: streaming exports, query/index review, measured profiling first; self-hosted Redis-compatible cache; OpenTelemetry with local collector; real MongoDB staging. Built the streaming attendance export, a Mongo job lock for all scheduled jobs, and database command timing with slow log. Cache deliberately not built until timing shows what to cache. Row stays PARTIALLY_IMPLEMENTED.

## 2026-12-31 PAY-002 and AST-010
PAY-002: decision was to proceed to testing; added concurrency, retry, rollback, effective-date and audit-field tests (in-memory Mongo only; real MongoDB run still outstanding). Row unchanged. AST-010: built accounts per asset class and an approved acquisition journal with original currency, amount and rate kept and base-currency posting; accountant approval of mappings and FX/correction rules is still needed (KI-155). Row stays as before (no status change claimed).

## 2026-12-31 EXP-010
Foreign-currency expense lines convert to the reporting currency with a dated, sourced rate (Accounting table preferred; typed rates need date and source and are flagged); flagged claims need a second, different approver. Receipt reading is local-only (Tesseract) and suggestion-only with confidence and a correction trail; no paid provider without separate approval. Travel booking is request, approval, links and a recorded reference; no purchasing.

## 2026-12-31 DEV-010 / KI-116-117 / I18N-010
DEV-010: GitHub is the first Git host and Actions the first CI adapter, read-only, through the existing approved-destination vault; Playwright results come in as an imported report (no runner in Prowosma); write/deploy access is separate and not built. KI-116/117: posted journals stay immutable; corrections are linked adjusting entries needing an accountant sign-off, a reason, a second administrator and an open period. I18N-010: a language is never marked certified without a listed native reviewer's recorded review of every string at its current wording; missing strings fall back to English.

## 2026-12-31 Mailbox connector
Provider choice is a workspace setting behind a MailboxProvider interface (IMAP now; web hook kept; Gmail API / Graph can be added as one class). The mailbox is created and authorised by the owner; the password is typed only on the settings screen and stored encrypted. Mail handled by the existing intake rules so every route behaves the same.

## 2027-01-01 Support desk gaps
Reset links are single-use, one hour, uniform answer, and end all sessions. Company view is opt-in per portal user. Freeze windows block planning unless emergency (with reason and extra approvals); clashes are flagged at submit and refused at scheduling. Asset links are free text until an asset register link is approved.

## 2027-01-01 E-mailing
Real mail only through the existing mail gateway, only to consenting unsuppressed people, only after the exact count is typed. Postal address mandatory. SMS/WhatsApp are record-only until a provider is chosen; social not connected. Tracking off unless a public address is configured. Bounces come from mailbox-read notices or manual reports; no provider webhook.

## 2027-01-01 Batches 4 and 5
Gateways, card terminals and e-signature providers sit behind interfaces with TEST stand-ins only; "live" is refused until a provider is chosen, configured by the owner and signed off. Card numbers are never accepted (tokens only). Reminders, dunning and unpaid-order expiry are manual actions, no timers. AI "send e-mail" proposals need level 4 (two humans), are irreversible and pin the template version. Quote chains are stored per quote at submit time.

## 2027-01-01 Menu follows module switches
The sidebar hides a module (and a group left empty) when an admin has switched it off under Admin Centre -> Feature flags. Members read the switches from GET /api/features/switches (on/off only). Nothing is hidden while the answer is loading or if it fails; a module page still says plainly when it is off. Hiding is cosmetic: the server checks every module's own switch regardless.

## 2027-01-01 Module presets
Admin Centre has "Project management only" (business modules off) and "All modules" (on), POST /api/admin/features/preset (admin only). New workspaces start with everything on unless the server setting app.workspace.default-preset=PROJECTS. Data is never deleted by a preset.

2027-01-02 Owner answers applied as configurable defaults (KI-170): 200 marketing e-mails/day, reminders every 3 days, chat Mon-Fri 9-18 IST, tracking host app.wilmarcs.services, company view off, provider choices recorded (Stripe, WhatsApp, default e-signature and card machine) with no live connection; accountant/lawyer: none yet, defaults used.

2027-01-02 Stripe is built as TEST MODE ONLY: never live, refuses non-sk_test_ keys before sending, goes through the approved-destination vault (KI-171).

2027-01-02 WhatsApp goes through Meta Cloud API via the approved-destination vault, template messages only, off by default per workspace, admin opt-in confirmation required to switch on (KI-172).
