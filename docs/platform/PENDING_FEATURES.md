# Pending features: first-pass triage of the 80 partially implemented rows (2026-12-25)

> Update 2026-12-26: this table is the 2026-12-25 snapshot and has not been regenerated. Rows closed to IMPLEMENTED_UNVERIFIED since then (still listed below): HR-008, HR-009, HR-015, HR-016, HR-021, PAY-010, PAY-002, PAY-001, PAY-009, PAY-011, PAY-012. The current status of every row is in MASTER_FEATURE_INVENTORY.json (57 rows PARTIALLY_IMPLEMENTED).
> Update 2026-12-30: PAY-009 (commission), PAY-010 (per-day overtime) and PAY-012 (benefit proration, back-dating, benefit tax rules) are complete in code per the decision workbook but each keeps open limitations (KI-133/134/135): official tax and overtime rules, payroll or accountant sign-off and a real MongoDB run are external. Rows closed: 0.

Heuristic only. Each row's `limitations` text was split into gap items, and an item that mentions credentials, a provider, an official or statutory source, certification, a real device, a load test or native review is counted as EXTERNAL; the rest as BUILDABLE. A person must review it: for example ESI (PAY-021) and gratuity (PAY-024) look buildable here but need an official rule source, so they are really external.

Rows with no external-looking gap are listed first. Only those can reach IMPLEMENTED by building alone, and even then only if the master requirement (not this summary) is fully met.

| Row | Name | Buildable gaps | External gaps | First buildable gaps |
|---|---|---|---|---|
| PAY-025 | Statutory bonus | 1 | 0 | Preview only: no allocable-surplus calculation, no payment or posting, no bonus run |
| REC-001 | Requisitions, jobs, candidates, applications, interviews, sc | 1 | 0 | No public career page, resume upload or parsing, candidate email, background checks or cos |
| DOC-010 | File library: folders with sharing, versions, check-out, sha | 1 | 0 | Built 2026-12-31 (KI-147): content search for PDF/Word/Excel/PowerPoint/pictures, indexing queue and re-index of old files, conversion, backup/restore, approvals and e-acceptance. Remaining: confirm OCR and LibreOffice on the server, container isolation, legal review of e-acceptance, browser check. |
| TIM-010 | Working hours, weekly timesheets with approval/locking/reope | 1 | 0 | No emails or reminders, no outside calendar sync or ICS import, no group or recurring appo |
| FRM-010 | Form builder with logic, calculations, quizzes, public forms | 1 | 0 | Built 2026-12-30 (KI-143); remaining: CAPTCHA provider keys, ClamAV daemon, real mail test, task assignment from routing. Old text: no public file upload, no auto-conversion, not drag-and-drop, |
| BRD-010 | Boards with sticky notes, shapes, connectors, freehand, fram | 1 | 0 | Polling not live cursors, image elements are placeholders, no PNG export, no mind-map auto |
| DEV-010 | Projects, epics/stories/tasks/bugs with defect lifecycle, sp | 1 | 0 | No live GitHub/GitLab/Bitbucket/Jenkins connection (links and records are entered by hand) DEV-010 batch 2026-12-31 (KI-157): read-only GitHub Actions sync and Playwright report import built. Still missing: any real GitHub call, other providers, write/deploy access, a browser runner. |
| PAY-010 | Overtime | 2 | 0 | Attendance is not linked to payroll Overtime as a voidable one-off: hours x multiplier x m; No attendance link, no approval step, no per-rule overtime policies. |
| PAY-011 | Salary advances and employee loans | 2 | 0 | Interest-free advances and loans recovered in equal monthly instalments (remainder on the ; No interest, no disbursement posting, no auto-recovery on exit (FnF). |
| PAY-027 | Statutory reporting | 2 | 0 | No returns, challans or payment files; nothing is sent to any authority |
| SUP-010 | Service desk: assignment groups with round-robin, category r | 2 | 0 | No e-mail-to-ticket, customer portal login, live chat, chatbot, incident/problem/change ma; Feedback links are shown to the agent and nothing is e-mailed. | Built 2026-12-31 (KI-148): customer portal login, service catalog, incident/problem/change, e-mailed feedback links, live chat, opt-in chatbot, e-mail intake. Still missing: a real mailbox and the connector that reads it, send-as enforcement, asset links, omnichannel. |
| AST-010 | Asset register | 2 | 0 | Extended (declining balance added). No network scanner/agent (works from an export), no purchase journal for assets bought without stock, no per-class accounts, no non-books-currency depreciation, no relationship diagram drawing |
| PERF-010 | Instance health, request timing from existing metrics, state | 2 | 0 | No load or scale test was run, so no capacity claim is made; caching layer, background job review, streaming exports, search indexing review, partition |
| PAY-001 | Salary structures and compensation components | 3 | 0 | Earning and deduction components: fixed amount, % of basic, % of gross (deductions only); taxable flag recorded but not used yet Components (fixed, % of basic, % of gross deduction |
| PAY-017 | Employee tax declarations | 3 | 0 | Employees submit tax declarations by year and category; another payroll administrator verifies or rejects |
| PAY-021 | ESI | 3 | 0 | Daily-wage exemption, disability ceiling and the contribution-period rule are not modelled; no ESIC return or challan file |
| PAY-024 | Gratuity | 3 | 0 | Preview only: not added to full-and-final settlement; the Rs 20 lakh cap comes from the FAQ, not the notification |
| PRF-010 | Review cycles with transparent weighted criteria, self and m | 3 | 0 | Built 2026-12-31 (KI-146): job families, levels, competency matrix, personal paths, growth plans, internal openings, career conversations. Remaining: HR's real structure and wording sign-off, browser check. |
| PLN-010 | Plans with scenarios, drivers, formulas | 3 | 0 | Extended (per-line ledger accounts). No budgets by account/department, no separate budget approval, cash-basis actuals (KI-119), one budget per year, no cross-module drivers, per-line actuals not fed into the forecast |
| CMD-010 | Rule-based module recommendation reviewed by an admin and un | 3 | 0 | No AI generation: not built: automatic process generation, self-repair assistant (delibera; digital twin only through planning scenarios | Built 2026-12-31 (KI-151): attention feed for older modules, gated read-only questions with citations, follow-ups, diagnostics with proposals. Not built: attention for the remaining older modules, automatic repair (deliberately). Unverified with a real model. |\n| CRM-017 | Scheduled triggers, e-mail actions, approval engine | 4 | 0 | RECONCILED 2026-12-23 (row was stale): event rules with run log exist (CrmAutomation); Scheduled triggers added 2026-12-23 (LEAD_INACTIVE and DEAL_INACTIVE, nightly, once per re |
| CRM-020 | Scheduled delivery, PDF export, dashboard builder | 4 | 0 | Report tables, saved reports and CSV export existed; Scheduled delivery added 2026-12-23: a saved report can be e-mailed daily, weekly or month |
| PAY-002 | Employee pay assignments and revisions | 4 | 0 | Append-only, effective from the first of a month; a raise is a new version |
| PAY-012 | Reimbursements and benefits | 4 | 0 | Expense claims: employee submits, another payroll administrator approves into an open mont; paid in full as a payslip line outside gross for percentage deductions |
| AI-010 | AI governance: usage records per call, monthly token cap, op | 4 | 0 | Covers every call through the central LLM client; No prompt-injection guard, response cache, model routing, per-user quotas, prompt library | Built 2026-12-31 (KI-150): kill switch, money budget, service and attributed quotas, injection guard, per-person cache, free-first routing with approval, prompt library, evaluation sets. Not built: permission-aware masking. Unverified with a real model. |\n| FLW-010 | Nine workflows as ordered step trackers with a one-per-ancho | 4 | 0 | Most steps are ticked by hand; recruitment, payroll, performance, service desk and contract-signing modules exist but no  |
| ACC-012 | Profit & loss, balance sheet, cash flow and CSV export (done | 5 | 0 | Cash flow is the direct method over accounts chosen in Setup, with counterpart classificat; CSV export is client-side from the loaded report (not PDF/XLSX) |
| PAY-013 | Full and final settlement | 5 | 0 | Once per leaver: paid-out leave (days x monthly basic / days of the exit month, paid leave; the leaver is included in that month only for those items |
| PAY-020 | EPF | 5 | 0 | Employer 12% not split into pension/insurance/admin (not sourced); no ECR or EPFO file |
| LCD-010 | Typed objects and fields, safe formula language (no server c | 5 | 0 | No drag-and-drop layout; roles limited to managers and members plus own-records |
| PAY-009 | One-off earnings: incentives, bonuses, commissions | 6 | 0 | One-off earnings and deductions per person and month (voidable, locked after approval, sta; Bulk CSV import added 2026-12-24 (employeeNumber,month,kind,name,amount[,note] |
| CRM-015 | Success plans, surveys, playbooks | 8 | 0 | CSAT/NPS surveys and account health existed; Success plans with three starting playbooks (onboarding, renewal, at-risk) added 2026-12-2 |
| EXP-010 | Expense claims with mileage and per-diem lines, receipt chec | 8 | 0 | Posting to accounting added 2026-12-24: a manager posts a PAID claim (POST /api/expense/cl; idempotent per claim EXP-010 batch 2026-12-31 (KI-156): foreign-currency lines with dated sourced rates, RATE_* flags needing a second approver, local receipt reading with confidence and correction record, trip links and booking records. Still missing: accuracy on real receipts, exchange gain/loss, foreign-currency posting, provider integration. |
| HR-021 | Grievances and disciplinary records | 9 | 0 | Confidential grievance cases visible only to the raiser and HR; append-only notes |
| INV-001 | Items, warehouses, stock ledger, receive/issue/count/transfe | 9 | 0 | no batches, serials, barcodes scanning or valuation methods besides weighted average; Month-end posting to accounting added 2026-12-24 (InvPosting): one balanced INVENTORY jour |
| MFG-010 | Manufacturing | 12 | 0 | Extended (scan-or-type order lookup). No badge/PIN sign-in, no camera scanning, scanner untested with real hardware, subcontracting creates no PO or invoice match, rate help reads no payroll/assets |
| COM-010 | Chat extras: pins, saved messages, unread counts, read recei | 0 | 1 |  |
| BI-010 | Business overview: headline metrics across modules with defi | 0 | 1 |  |
| COM-010 | Multi-store shop with variants, coupons and offers, server-s | 0 | 1 |  |
| FSV-010 | Technicians, territories, availability, skill-checked schedu | 0 | 1 |  |
| PAY-019 | Payroll analytics | 1 | 1 | Cost and headcount by month, by department (current department, not at pay time) and by co |
| PAY-022 | Professional tax | 1 | 1 | no February or gender variants |
| AUT-010 | Task events now fire automation rules; trigger narrowing; ho | 1 | 1 | TASK_OVERDUE, TASK_ASSIGNED, goal, sprint and project triggers still not emitted. | Built 2026-12-31 (KI-149): credential vault, approved HTTPS destinations, HTTP request action. Still missing: real approved hosts and credentials from the admins, a real-server test of the sender, parallel branches, loops, delays, sub-workflows, canvas. |\n| MKT-010 | Marketing lists and segments with consent checks, suppressio | 1 | 1 | Nothing is sent |
| CRM-013 | Business-hours SLA, escalations, customer portal, e-mail-to- | 2 | 1 | RECONCILED 2026-12-23 (row was stale): ticket SLA targets, support hours (SupportHoursView; Not found: customer portal with sign-in |
| CRM-026 | Any AI action that changes or sends something | 2 | 1 | RECONCILED 2026-12-23: AI drafts exist (CrmAssistant, drafts only, nothing applied or sent; AI actions that change data or send are deliberately not built |
| CTR-010 | Contract documents: clause library, templates with variables | 2 | 1 | Signature level is BASIC_ELECTRONIC only (typed name, consent, time, address, fingerprint); Risk flags are fixed word checks, not legal review. |
| PAY-003 | Payroll calendars | 3 | 1 | Closed as IMPLEMENTED_UNVERIFIED (pay calendars with membership windows). Open edges: see inventory limitations (statutory deductions on non-monthly runs refused; weekly unpaid days from attendance refused) |
| PAY-018 | Country-specific payroll rules framework | 3 | 1 | Rules must be data: kind, jurisdiction, effective-from, parameters, source URL, verified-o; ruleFor() refuses with RULE_MISSING |
| UI-010 | Personal density (compact/comfortable), full-screen, favouri | 3 | 1 | Already existed before this batch: dark mode, command palette, breadcrumbs, shortcuts, not; No visual review by browser automation or unslop tooling was run |
| PAY-008 | Arrears and payroll revisions of past months | 4 | 1 | Approved payslips are immutable; corrections need a supplementary run Pay revised back to approved months: per-month net di |
| I18N-010 | Hindi, Telugu, Kannada and Tamil packs (first drafts for com | 4 | 1 | login strings exist in English and Spanish only; most screens are not translated I18N-010 batch 2026-12-31 (KI-159): native-review workflow, glossary and lapsing certification built. Still missing: any native review, most screens untranslated. |
| CRM-011 | Segments, forms, landing pages, journeys, sending e-mail | 8 | 1 | Lists, segments, consent/suppression, public lead-capture forms, UTM links, campaign calen; ADDED 2026-12-24: landing pages (a lead form with plain-text headline, body and button tex |
| SAAS-010 | Platform owner console (owners from server setting only): wo | 8 | 1 | Built 2026-12-25: suspension also closes public forms, booking, shop, CRM links, shared fi; seat, storage and AI-call limits stop NEW additions only |
| SUB-010 | Plans (flat, per user, tiered, volume, metered), add-ons, tr | 14 | 1 | dunning is a list, no e-mails; switching interval or currency refused |
| PAY-016 | Payroll reconciliation | 0 | 2 |  |
| PAY-023 | Salary TDS | 1 | 2 | old regime, declarations, surcharge, previous-employer income not handled |
| LMS-010 | Courses with text and linked-video lessons, server-graded qu | 1 | 2 | Path progress is not shown as a single bar. |
| MOB-010 | Barcode/QR scan (browser BarcodeDetector) and speech input ( | 1 | 2 | Existing PWA, service worker and IndexedDB request queue were not reviewed or extended |
| PAY-015 | Bank payment file generation | 3 | 2 | Planned: a downloadable file marked GENERATED_NOT_RELEASED; nothing transmits it and no code marks salaries paid without a separate human action CSV o |
| SEC-010 | Temporary access grants (counted as manager access while act | 4 | 2 | revocations are recorded, not executed; approvals are not yet checked by other modules |
| PRC-001 | Suppliers, purchase orders with separate approver, goods rec | 5 | 2 | nothing is posted; The match reads the bills' lines by their "SKU - name" description, so a renamed line show |
| ACC-011 | Multi-currency entries with exchange rates and revaluation | 10 | 2 | PARTIAL: open balances per party and currency (own currency and booked base value) under b; dated sourced rates (refused when missing or over 31 days old), also importable from CSV l |
| CRM-009 | Price books, multi-level approvals, e-signature, PDF quotes | 11 | 2 | PDF quote added 2026-12-23 (GET /api/crm/quotes/{id}/pdf, Download PDF button; backend CrmQuotePdfTest 3 passed |
| INT-010 | Catalogue of 25 providers with adapter status, workspace con | 3 | 3 | the rest are NOT_BUILT; Setup URLs are from general knowledge and not verified |


## Closed 2026-12-27 (status IMPLEMENTED_UNVERIFIED; see MASTER_FEATURE_INVENTORY.json for exact limits)
Still partial from the user's list of 29 (reasons in the report): CRM-009, CRM-020, ACC-011, ACC-012, PAY-008, REC-001, INV-001, PRC-001, DOC-010, AUT-010, BI-010, AI-010, PRF-010, LMS-010, EXP-010, FRM-010, BRD-010, LCD-010, CMD-010, FLW-010, UI-010, MOB-010, PERF-010. Closed this session: PAY-003. Extended but not closed (limitations in the inventory): CRM-015, CRM-017, AST-010, MFG-010, PLN-010.

## Still partial after 2026-12-27 final 2
- CRM-020: closed as IMPLEMENTED_UNVERIFIED (not built: drag-and-drop layout, other chart types, attachments, outside recipients).
- BI-010: pivots, other chart types, drill-down, drag-and-drop, sharing with named people, forecasting beyond a straight line.
- FLW-010: only the steps listed in the inventory are proven by modules; resignation, clearance, training, attendance, assets, timesheets and the other six processes are still ticked by hand.
- AUT-010: parallel branches, loops, delays, outbound HTTP, sub-workflows, canvas, more trigger events, failure e-mails to others.
- Next in the agreed order: PRC-001 and INV-001 (accounting-facing).

## 2026-12-27 (PRC-001, INV-001 still PARTIAL)
- PRC-001: requisitions with budgets (Planning), bidding/RFQ and quote comparison, supplier portal, tolerance per supplier/item, stock journal on goods receipt.
- INV-001: batches, serials, expiry, FIFO / specific identification, landed costs, picking/packing/dispatch, per-movement posting, reversal from the Accounting journal list.

## Pending list for the owner — 2026-12-30
Written from MASTER_FEATURE_INVENTORY.json (limitations fields) and KNOWN_ISSUES.md. "Input" = something only the owner can supply or decide. "Build" = work I can do once there is no input pending. Nothing here is complete until tested with the owner (in-memory Mongo only so far).
See the chat reply of 2026-12-30 for the feature-by-feature wording; the inventory rows hold the exact limits.

## 2026-12-30 after INV-001, PRC-001, MFG-010 (all three stay PARTIALLY_IMPLEMENTED; exact limits in KI-138, KI-139, KI-140)
- INV-001 remaining build: pass lots through Manufacturing, shop, POS, field service and assets; route shop/POS through pick lists. Input needed: accountant/auditor written approval of the valuation method per company and category; a real USB/HID and camera scanner test; frontend host headers (camera permission).
- PRC-001 remaining build: portal PO acknowledgement, delivery notices, supplier invoices, e-mail of invites (needs the owner's go-ahead and a mailbox), supplier password reset. Input: portal domain and whether MFA is mandatory.
- MFG-010 remaining build: service purchase orders from Procurement, tie subcontract charges to supplier bills, a separate approval step for work orders if wanted, a tested successful payroll rate release. Input: real scanner test, production safety workflow review.

- 2026-12-30 ACC-012 (PARTIALLY_IMPLEMENTED): real-MongoDB scale/load test, P&L from stored months, automatic rebuild; see KI-141.
- 2026-12-30 PLN-010 (PARTIALLY_IMPLEMENTED): dimension actuals, accountant-confirmed cash basis (KI-119), live module drivers, alert notifications, budget import/export; see KI-142.

| BRD-010 | Live boards | partial | Built 2026-12-31 (KI-152): live switch, cursors, presence, offline queue, auto versions, images via board. Not built: text merge, shared selections, large-scale presence; no real-socket test. |
| LCD-010 | Low-code | partial | Built 2026-12-31 (KI-152): layout designer, cross-object reads and totals, typed results, preview. Not built: richer layout, real-browser test. |

| FLW-010 | Workflows | partial | Built 2026-12-31 (KI-153): many steps proven from real records, 10-minute catch-up. Not built: true event triggers, proofs for resignation, department objective, OCR, policy check, demand, material planning, finished goods, delivery, meeting recording/transcript/decisions/follow-ups, profitability, inventory accounting; no real scheduler test. |

| PERF-010 | Performance | partial | Built 2026-12-31 (KI-154): streaming attendance export, job lock across instances, database timing and slow log. Not built: cache, index review, partitioning, any capacity figure; nothing run on real MongoDB/Redis/collector. |

| AST-010 | Assets | partial | Built 2026-12-31 (KI-155): per-class accounts, acquisition journal with original currency kept. Waiting on accountant approval of mappings/FX/corrections; no real scanner test. |
| PAY-002 | Pay revisions | tests added | 2026-12-31 (KI-155): concurrency/retry/rollback tests passed on in-memory Mongo; real MongoDB run outstanding. |

2027-01-02: still needed from owner for CRM/support rows: postal address for mail footer, Director e-mail for quote approvals, support mailbox, Stripe and WhatsApp accounts (adapters not built), accountant/lawyer (KI-170).
