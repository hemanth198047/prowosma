# User decisions on the pending features (received Wed 30 Dec 2026 ~11:05 IST)

Source: the user's filled-in Excel ("Prowosma pending features - decisions filled"). Verbatim answers. Where an answer says to obtain official text or accountant approval, the feature stays blocked/disabled until that is supplied; nothing statutory is guessed.

## PAY-001 — Salary structures (Payroll)
- Pending: Eligibility rules for allowances by grade, automatic grade placement, deleting grades or structures
- Input asked: Do you want these rules?
- **Decision:** Yes. Support effective-dated grades, allowance eligibility and automatic placement using configurable job/grade rules. HR approves exceptions. Prevent overlapping assignments and retroactive silent changes. Archive referenced grades/structures; allow deletion only when unused. Preserve payroll history.

## PAY-002 — Pay revisions (Payroll)
- Pending: Nothing missing; concurrent approvals not load-tested
- Input asked: None
- **Decision:** Proceed to testing. Use authorization, version checks and transactional/idempotent approval so the same revision cannot apply twice. Test concurrent reviewers, reject/retry, effective date, rollback and audit trail on real MongoDB.

## PAY-009 — One-off earnings (Payroll)
- Pending: Commission is a label only (not calculated from sales or targets); one admin can void another's approved one-off; tax on a taxable one-off not verified
- Input asked: Commission rules (how it is calculated); the official tax rule
- **Decision:** Build configurable commission plans by role/product/team: eligible net realized sales (after returns/credits), thresholds, tiers, targets, split credit and payout period. Manager approves calculations; segregation of duties for void/reversal. No hard-coded tax treatment; obtain effective-dated official tax rules and payroll review before production.

## PAY-010 — Overtime (Payroll)
- Pending: Statutory overtime rate, breaks, pre-approval, weekly caps, compensatory leave, people with no shift
- Input asked: Whether you want a statutory rate (needs official source); your overtime policy
- **Decision:** Yes. Require shift/attendance-backed overtime requests and supervisor approval; configurable unpaid breaks, daily/weekly caps, rounding, compensatory leave and exception workflow for no-shift workers. Apply verified jurisdiction, worker and date-specific statutory minimums first; obtain official rules before activating rates/caps. No automatic wage deduction for missing approval.

## PAY-011 — Loans and advances (Payroll)
- Pending: Interest on deferred months and part-repayments, tax on cheap loans, reversing a payout, correcting errors
- Input asked: Your accountant's view (KI-116, KI-117); the official rule for the cheap-loan tax
- **Decision:** Proposed policy: agreed loan schedule and documented interest basis; defer instalments via approved reschedule, allocate part payments by configured agreement, and recalculate remaining schedule. Reverse erroneous payouts using linked correcting journals, never delete posted entries. Accountant must approve KI-116/117 and obtain official concessional-loan tax rule before enabling production calculations.

## PAY-012 — Reimbursements and benefits (Payroll)
- Pending: Part-month proration, recovering a backdated enrolment, tax on employer-paid benefits
- Input asked: The official tax rule; your proration policy
- **Decision:** Prorate recurring benefits by eligible calendar days in the coverage/pay period, with explicit plan exceptions. Backdated enrolment requires approval and a visible catch-up/recovery adjustment, not silent retroactive edits. Use verified taxability rules by benefit type and effective date; payroll/CA sign-off before production.

## PAY-013 — Full and final settlement (Payroll)
- Pending: Tax on the settlement, notice period read from the contract, letter wording, e-signature
- Input asked: The official tax rules; your letter wording
- **Decision:** Generate settlement from contract notice period, unpaid wages, approved leave encashment, reimbursements, deductions and applicable benefits; show an itemized preview. Letter: 'This statement records the final settlement components, applicable deductions and net amount payable, subject to verified records and applicable law.' Do not require waiver of employee rights. HR/finance approve; configurable signed PDF/e-sign consent. Obtain verified tax rules and legal review of template.

## PAY-017 — Employee tax declarations (Payroll)
- Pending: Declarations do not change tax calculation
- Input asked: The official section limits and regime rules
- **Decision:** Build effective-dated, jurisdiction/regime-specific declaration rules and limits, proof upload, review and payroll reconciliation. Implement only from official tax authority text verified for the applicable tax year; no guessed deductions or limits. Lock unverified calculations and require payroll/CA acceptance tests.

## PAY-020 — EPF (Payroll)
- Pending: Pension / insurance / admin split, EPFO upload file, September 2026 ceiling rule
- Input asked: The official contribution split and file layout (download from the EPFO site or give me the document)
- **Decision:** Build versioned EPF contribution components, employee/employer reconciliation and official-format export. Obtain applicable EPFO notification/circulars and current upload specification from the official portal, including the September 2026 ceiling question. Do not assume the ceiling, split, or activate unverified rules. Validate sample export with payroll/CA.

## PAY-021 — ESI (Payroll)
- Pending: Daily-wage exemption, disability ceiling, contribution-period rule, upload file
- Input asked: The official upload format (the ESIC site could not be read automatically)
- **Decision:** Build effective-dated ESI eligibility, exemptions, disability ceiling, contribution-period handling and export interface. Retrieve official ESIC rules and current upload schema; confirm representative edge cases with payroll/CA. No fabricated thresholds or upload format. Keep production calculation/export blocked until verified.

## PAY-024 — Gratuity (Payroll)
- Pending: Rs 20 lakh cap rests on an FAQ not a notification; dearness allowance not read automatically; taxability is the admin's choice
- Input asked: The official notification and the tax-exemption rule
- **Decision:** Compute gratuity from verified eligible service and qualifying wage components, including DA where confirmed, with effective-date and jurisdiction rules. Replace FAQ-only assumptions with official notification and official tax-exemption provisions. Separate statutory amount from tax treatment; no admin override of the law. Require CA/legal approval.

## PAY-025 — Statutory bonus (Payroll)
- Pending: Allocable surplus is typed in, not worked out from accounts; wage ceiling handling; bonus statement
- Input asked: Official text for ceiling treatment (KI-127); how you want surplus derived
- **Decision:** Derive proposed allocable surplus from mapped, approved accounting-period balances via a transparent adjustment/reconciliation schedule; permit documented, approved adjustments. Configure statutory wage eligibility and ceiling only from verified official text (KI-127). Produce reviewable bonus statement and require finance/CA sign-off.

## PAY-027 — Statutory reporting (Payroll)
- Pending: No returns, challans or payment files are produced
- Input asked: Official return formats; bank's NEFT/ACH/SEPA specification
- **Decision:** Build preview, reconcile, validate and export official returns/challans and bank payment files using versioned jurisdiction/bank adapters. Obtain authoritative formats from relevant authority and bank; validate in sandbox or with approved sample. Do not transmit or pay anything without explicit authorized sign-off; keep audit of the exact approved file.

## KI-126 — One-off lines in the 50% add-back test (Payroll)
- Pending: Whether a one-off earning counts toward the 50% test
- Input asked: Your reading of the wage definition
- **Decision:** Do not assume all one-offs are included or excluded. Classify each earning type by the verified applicable wage-definition treatment with effective dates and evidence; show the add-back calculation and exceptions. Payroll/legal/CA must confirm official interpretation before enabling the statutory calculation. Fail closed for unclassified lines.

## KI-127 — Bonus above-ceiling treatment (Payroll)
- Pending: Which treatment the law requires is not established
- Input asked: The official text
- **Decision:** Do not choose a statutory above-ceiling treatment by intuition. Obtain the applicable official notification/Act/rules and confirm effective date, worker eligibility and calculation base with payroll/CA. Build configurable, tested ceiling scenarios but keep production treatment disabled until confirmed.

## CRM-015 — Success plans, surveys, playbooks (CRM and sales)
- Pending: Two simultaneous poor survey answers could each start a plan; some plan edits cannot clear system fields
- Input asked: None
- **Decision:** Proceed. Use a unique active success-plan constraint and idempotent survey trigger; duplicate/concurrent poor responses update the existing plan. Permit explicitly authorized clearing of editable fields while protecting immutable/system-managed fields. Test races, duplicate events and tenant isolation.

## CRM-017 — Automation and approvals (CRM and sales)
- Pending: An approver whose access profile hides the CRM cannot act; e-mailed links die when someone leaves
- Input asked: Whether approvers outside the CRM should be able to act
- **Decision:** Yes. Build shared My Approvals outside CRM. Assigned active approvers may see only the minimum approval context, not unrestricted CRM records. Authenticate expiring email links; validate assignment, tenant, permissions and record version. Support delegation, alternate routing on deactivation, escalations, audit and no self-approval by default.

## CRM-026 — AI actions (CRM and sales)
- Pending: Approval design
- Input asked: Your design for who approves AI-proposed actions
- **Decision:** Use shared risk-based governance: read-only/drafts auto within user rights; routine writes require user/owner confirmation; external messages, discounts and bulk changes require designated manager; financial, contractual, deletion, sensitive exports and permissions require specialist/multi-level approval or remain prohibited. Show exact diff/impact; revalidate before execution; AI cannot self-approve or bypass policy. Audit, kill switch, safe rollback.

## INV-001 — Inventory (Operations)
- Pending: FIFO / specific-identification valuation, barcode scanning, picking/packing/dispatch, other modules issuing batch stock
- Input asked: Which valuation method your auditors accept; a real barcode scanner to test with
- **Decision:** Build configurable FIFO and specific identification (traceable serial/batch); retain existing supported valuation. Recommend FIFO for interchangeable stock and specific ID for unique items, subject to auditor/accountant approval by company/item category. Lock method changes to controlled period/migration. Implement scan/pick/pack/dispatch and batch-safe stock journal; test USB/HID and camera scanning plus real device.

## PRC-001 — Procurement (Operations)
- Pending: Budget check by department or item, supplier portal, per-line prices, automatic stock journal on receipt
- Input asked: Whether you want a supplier portal (a public login); your budget structure
- **Decision:** Yes to supplier portal, phased: invitation-only authenticated suppliers, RFQ/quote/PO visibility scoped to their own records, MFA option and audit. Budget by department/cost centre and account/category, with optional item/project dimensions. Reserve on approved PO, release on cancellation and consume at receipt/invoice per policy. Per-line prices and idempotent stock receipt journals; exceptions require finance approval.

## MFG-010 — Manufacturing (Operations)
- Pending: Badge/PIN sign-in, camera scanning, subcontracting that creates purchase orders, rate help from payroll or assets
- Input asked: Whether to build subcontracting; a real scanner to try
- **Decision:** Yes, implement subcontracting with approved work orders, supplier PO, material issue/return, receipt, scrap and cost reconciliation. Support badge/PIN and camera scan with secure individual identity (no shared PIN). Pull authorized rates from payroll/asset master snapshots. Mock scanner tests now; verify real scanner and production safety workflow before rollout.

## AST-010 — Assets (Operations)
- Pending: Network discovery (export only), purchase journal, asset classes with own accounts, other-currency depreciation
- Input asked: Your chart-of-accounts rules for assets
- **Decision:** Proposed: asset-class-specific cost, accumulated depreciation, depreciation expense and disposal gain/loss accounts, mapped per company; purchase journal from approved acquisition, base-currency posting with source currency/rate retained. Obtain accountant approval of mappings, FX/depreciation and correction rules. Network discovery remains opt-in and read-only on authorized networks.

## EXP-010 — Expenses (Operations)
- Pending: Receipt OCR, foreign-currency claims, travel booking
- Input asked: An OCR service choice (a cost); whether you need foreign currency
- **Decision:** Yes to multicurrency expenses with transaction currency, documented dated exchange-rate source and reporting-currency equivalent; finance approves exceptions and accounting. Start OCR with local Tesseract/OpenCV or equivalent open-source tooling, manual correction and confidence review; paid provider only if quality justifies separate approval. Travel booking via request/approval and links first, not auto-purchase.

## PLN-010 — Planning (Operations)
- Pending: Budgets by account or department, separate budget approval, cash-basis actuals (KI-119), several budgets per year, drivers from other modules
- Input asked: Your budget structure and approval rules
- **Decision:** Support annual and rolling budgets by legal entity, account, department/cost centre, project and optional item; multiple named versions/scenarios and one effective approved baseline. Department owner submits, finance validates, authorized approver publishes; changes are versioned. Accrual actuals default; cash-basis via reconciled cash movements pending accountant KI-119 confirmation. Driver links and variance alerts.

## ACC-012 — Reports (Accounting)
- Pending: General ledger and cash flow still capped at 50,000 entries; stored period balances not built
- Input asked: None
- **Decision:** Proceed. Replace fixed 50k truncation with indexed, server-side paginated/streamed reports and reconciled period balances, backfill and controlled rebuild. Verify totals against full ledger, period closure, tenant filters, currency and exports. Run representative scale/load tests on real MongoDB before promising capacity.

## KI-116 / KI-117 — Correcting journals (Accounting)
- Pending: Corrections that need a correcting journal
- Input asked: Your accountant's view
- **Decision:** Proposed policy: posted journals immutable. Correct via approved linked reversal and replacement (or explicit adjusting journal where appropriate), with reason, source reference, period controls and audit. Never overwrite history or backdate into closed periods without authorized reopening. Accountant must confirm posting-date, tax and loan-specific rules before enabling.

## REC-001 — Recruitment (HR and people)
- Pending: Resume upload and parsing, e-mails to candidates, background checks
- Input asked: Should the careers page e-mail applicants a confirmation? Provider choice for resume parsing and background checks (costs)
- **Decision:** Yes: send one transactional application acknowledgement (no marketing consent assumed), with tracking reference and privacy notice. Build upload/parsing first using local open-source document extraction with manual verification; no protected-trait scoring. Background checks only via vetted provider, informed consent and authorized HR review; no paid commitments until separately approved.

## PRF-010 — Performance (HR and people)
- Pending: Career-paths screen
- Input asked: Whether you want it
- **Decision:** Yes. Build career paths with job families, role levels, competencies, growth plans, internal openings and employee/manager conversations. Treat recommendations as guidance, not automatic promotions; HR controls role/skill matrices and permission-scoped data.

## TIM-010 — Timesheets (HR and people)
- Pending: Time entries before 25 Dec 2025 have no person; invoice access for restricted finance profiles untested
- Input asked: A decision on how to attribute or discard old entries
- **Decision:** Preserve old entries in a quarantined 'unassigned historical' state; do not guess identities or delete records. Offer audited HR/admin mapping from reliable evidence, bulk preview and exception report; exclude unresolved entries from person-based pay/billing calculations while retaining historical totals separately. Test restricted finance access to invoices before release.

## I18N-010 — Languages (HR and people)
- Pending: Native-language review of translations
- Input asked: Native speakers to review
- **Decision:** Proceed with a review workflow: use language-tagged glossary and machine draft; prioritize English and high-use locales such as Hindi, Kannada and Telugu. Recruit native reviewers for accuracy, terminology and UI truncation; track reviewed version and fall back to English for missing strings. Do not mark languages certified until actual native review.

## DOC-010 — Files (Documents, forms, collaboration)
- Pending: Search inside PDF, Word and images; conversion; backup/restore; approvals and e-acceptance; older files have no searchable text
- Input asked: A text-extraction or OCR service choice
- **Decision:** Use local text extraction (e.g., PDFBox/Apache Tika for supported files) and Tesseract for scanned images/PDFs; queue indexing and reindex old files with ACL-aware search. Preserve original files, sandbox conversion, backup/restore and versioned approvals/e-acceptance. Start no-cost; paid OCR/conversion only on measured need and explicit spend approval.

## FRM-010 — Forms (Documents, forms, collaboration)
- Pending: Auto-convert submissions into leads/tickets/tasks, public file upload, e-mailed confirmations, drag-and-drop builder
- Input asked: Should a public submission automatically create leads, tickets or tasks? (deliberately not built)
- **Decision:** Yes, configurable per published form. Map validated submission fields into lead/ticket/task with deduplication, routing and assignment; external/public submissions enter triage by default rather than triggering sensitive workflows. Add consent, CAPTCHA/rate limits, malware-scanned uploads, receipt email, drag/drop builder and audit. Tenant admin explicitly enables rules.

## BRD-010 — Boards (Documents, forms, collaboration)
- Pending: Live cursors, real images
- Input asked: Whether you want real-time editing (needs a socket service and testing)
- **Decision:** Yes, phased. Build permission-aware live collaboration with WebSockets, presence/cursors and conflict-safe updates using existing stack; start with basic concurrent edits and images, then richer board collaboration. Reconnect/resync and persisted snapshots; test multi-user races and offline recovery before enabling. No paid socket provider initially.

## DEV-010 — Dev / QA (Documents, forms, collaboration)
- Pending: Connections to a Git host, CI and a browser test runner
- Input asked: Which Git host and CI you use, and access I may use (credentials are never put in chat)
- **Decision:** Use GitHub as default Git host and GitHub Actions as initial CI adapter; support other providers via interfaces later. Use Playwright for browser automation. Prefer existing repos/workflows; read-only least-privilege access by default, write/deployment permission separate. Configure repo/org, scoped credentials and runner in secure settings; actual access must be supplied/authorized, never pasted in chat.

## LCD-010 — Low-code (Documents, forms, collaboration)
- Pending: Drag-and-drop layout; formulas that read other objects
- Input asked: Whether you want the cross-object lookup (large)
- **Decision:** Yes. Phase 1: drag/drop layout and permission-aware single-hop cross-object lookups, typed formulas and validation. Phase 2: bounded multi-hop relationships and aggregates, cycle detection, dependency invalidation, query limits and preview. No arbitrary code execution or cross-tenant access. Reuse existing form and workflow components.

## SUP-010 — Service desk (Documents, forms, collaboration)
- Pending: E-mail-to-ticket, customer portal login, live chat, chatbot, incident/problem/change management, service catalog, e-mailing feedback links
- Input asked: A mailbox for e-mail-to-ticket; whether a portal login is wanted
- **Decision:** Yes to authenticated customer portal, service catalog, incident/problem/change workflows, feedback links and live chat; make chatbot opt-in and hand off to agents. Email-to-ticket: use configurable dedicated support mailbox via approved connector/OAuth, dedupe threads, scan attachments and restrict send-as. Create/authorize actual mailbox separately; no guessed address or credentials.

## AI-010 — AI governance (Platform and AI)
- Pending: Prompt-injection guard, response cache, model routing, prompt library, evaluation sets; per-person limits do not count background jobs
- Input asked: Which of these you actually want
- **Decision:** Build all listed safeguards and controls: prompt-injection defense, tenant/permission-aware redaction and cache (no sensitive cross-user reuse), configurable local/free-first model routing with approved paid fallback, versioned prompt library and regression evaluation sets. Count background jobs against tenant and attributable user/service quotas; enforce budget caps, audit, human approval and kill switch.

## AUT-010 — Automation (Platform and AI)
- Pending: HTTP allowlist and credential vault
- Input asked: Your allowlist of hosts; a decision on a credential vault
- **Decision:** Yes to credential vault. Use encrypted secret storage or existing vault with scoped references, rotation, masking and audit; never store secrets in workflow payloads/logs. Outbound HTTP deny by default; tenant admins explicitly register verified HTTPS destinations (only exact needed hosts, e.g. approved integration endpoints). Block private/metadata IPs, redirects outside allowlist and DNS rebinding; actual allowlist confirmed during connector setup.

## FLW-010 — Workflows (Platform and AI)
- Pending: Still ticked by hand: resignation, clearance, training, attendance, asset assignment, timesheets, profitability, reconciliation, budget verification, supplier quotation, OCR, policy check, sales demand, material planning, procurement, finished goods, delivery, recording, transcript, decisions, follow-ups, department objective, project, tasks, stock/picking/packing/invoice/inventory accounting
- Input asked: Nothing blocks most of them
- **Decision:** Proceed incrementally. Convert manual checklists into reusable event-driven workflows, prioritizing stock-to-invoice/procurement and time/budget/reconciliation, then HR, project and meeting workflows. Define prerequisites, owners, idempotent transitions, manual override, error recovery, audit and actual integration proofs. Leave dependent steps manual/disabled until upstream capabilities are ready.

## CMD-010 — Command centre (Platform and AI)
- Pending: Attention feed does not cover every older module; no natural-language questions or smart follow-up engine; self-repair assistant deliberately not built
- Input asked: Whether you want natural-language questions (a cost)
- **Decision:** Yes, gated and cost-controlled. Extend attention feed to all modules; add permission-aware natural-language read-only queries and suggested follow-ups via local/free-first model routing, with citations to internal records. Self-repair assistant starts as diagnostics and proposed remediation only; never auto-modify production without human approval, tests and rollback. Paid AI only after separate budget approval.

## PERF-010 — Performance (Platform and AI)
- Pending: Attendance and marketing-list exports hold the whole list in memory; caching, search indexing review, partitioning, tracing, any load or capacity figure
- Input asked: A decision on a cache service, a tracing collector, and a real database to test on (all cost)
- **Decision:** Use streaming/paginated exports, query/index review and measured profiling first. Choose local/self-hosted Redis-compatible cache (reuse existing Redis where available), OpenTelemetry instrumentation with local collector, and real MongoDB staging on representative data. No new paid service by default. Test invalidation, tenant separation, job locking, saturation and recovery; publish capacity only from measured results.

# Deployment, client and testing decisions

## Deployment — Invoice hotfix to main
- Situation: Auto-deploys to the client; not pushed
- **Decision:** Conditional yes: release the invoice hotfix only after review of diff, automated invoice/regression/security checks, staging smoke test, backup and rollback plan. Since main auto-deploys to the client, obtain separate explicit deployment approval for the tested commit and maintenance timing before pushing.

## Deployment — Cloudflare setup
- Situation: Not done
- **Decision:** Yes, prepare Cloudflare configuration in staging: verify DNS/SSL, origin security, caching exclusions and login/API behavior; back up DNS and document rollback. No live DNS/proxy changes until the client/domain owner approves the change window and exact plan.

## Client — Client office blocked by Hostinger
- Situation: IP 103.163.65.41 is blocked until about 10:03 IST on 31 Dec
- **Decision:** Ask Hostinger support to confirm the block reason and request safe unblock/allowlisting for the verified client office IP; otherwise wait until their stated expiry and retest. Do not disable WAF globally or bypass protections. Share support reference and confirmed outcome.

## Client — Backend [client-error] log lines
- Situation: Needed from about 10:05 IST on 28 Dec, with the 'Technical details' text
- **Decision:** Retrieve the requested backend client-error lines around the stated incident time plus Technical details from authorized Hostinger/server logs. Redact tokens, credentials and personal data; retain request IDs/timestamps. Actual log access or exported excerpt is still needed; do not fabricate logs.

## Client — Server reboot
- Situation: Pending; I will not restart without your go-ahead
- **Decision:** Conditional yes to a controlled reboot only if diagnostics indicate it is necessary: confirm client maintenance window, backup, health and active job checks, graceful stop/restart, rollback/recovery and post-reboot smoke test. Obtain explicit go-ahead immediately before reboot; do not restart based solely on this recommendation.

## Platform — Running more than one server instance
- Situation: Background jobs have no lock (KI-128)
- **Decision:** Yes, design for multiple instances, but run one instance until KI-128 is resolved. Implement distributed job locks/leases, idempotency, leader-safe scheduling, shared sessions where needed and failure recovery; validate concurrency on staging before scaling.

## Deployment — Recurring meetings release
- Situation: Auto-deployed on your approval; release not watched or confirmed
- **Decision:** Verify the deployed recurring-meetings commit/version, deployment logs and health checks; test creation, recurring schedule, update/cancel, timezone, notifications and duplicate handling. Record evidence and rollback if regression is found. Do not claim release verified without server access.

## Testing — Real MongoDB run
- Situation: Never done; all tests so far used in-memory Mongo
- **Decision:** Mandatory. Set up isolated real MongoDB staging with sanitized representative fixtures and production-like indexes/transactions (replica set if required). Exercise migration, backups/restore, concurrency, tenant isolation, integrations and reconciliation. No production data or credentials in tests without authorization.

## Testing — Browser run of every screen
- Situation: Never done
- **Decision:** Mandatory. Execute role-based end-to-end Playwright journeys for every screen/module plus manual usability checks: CRUD, permissions, workflows, navigation, errors, responsive views and accessibility. Capture evidence, defects, screenshots and retest; no claim of complete coverage without a coverage matrix.

## Testing — Load test
- Situation: Never done; no capacity claim is made
- **Decision:** Mandatory. Use k6/JMeter or equivalent against authorized isolated staging with real MongoDB; define representative user mixes and incremental loads, track p95 latency/error rate/throughput/resources, and test peak/concurrency/recovery. Set release thresholds from baseline and business needs; no invented capacity figures.

## Testing — Security test
- Situation: Never done
- **Decision:** Mandatory before external rollout. Test authentication, RBAC/tenant isolation, injection, CSRF/XSS, IDOR, uploads, SSRF, secrets, audit, AI and API rate limits; run dependency/secret scans and authorized staging security tests. Fix critical/high issues and retest before release; test only authorized systems.

## Testing — Real hardware checks
- Situation: Scanners and PDFs not tried on real devices
- **Decision:** Mandatory. Test real USB/HID barcode scanner and camera/mobile scanning, label/PDF printing and display on representative devices. Use simulated inputs first; record actual device model, scenarios and outcomes. Hardware access and a tester are still required; do not mark pass until exercised.
