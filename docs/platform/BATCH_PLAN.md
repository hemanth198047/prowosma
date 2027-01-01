# Batch plan (agreed 2026-12-19)

Way of working: build in batches, code only. Each batch ends with a compile and a frontend build, never new tests. All testing happens in dedicated test batches at the end (T1 to T3), so every feature built in a batch is IMPLEMENTED_UNVERIFIED or PARTIALLY_IMPLEMENTED and marked "CODE ONLY, NOT TESTED" until then. Existing tests are not extended meanwhile and may drift (a changed response shape can break one without anyone noticing until T1).

| Batch | Scope (Part of MASTER_REQUIREMENTS) | Status |
|---|---|---|
| B1 | Payroll rest: calendar PAY-003, overtime PAY-010, tax declarations PAY-017, statutory rules framework PAY-018 | DONE (code only) |
| B2 | Payroll statutory: EPF, ESI, professional tax, gratuity, bonus, TDS, Form 16, statutory reports (PAY-020..027). Built from rules held as data; only figures read from official pages are in the catalogue | DONE (code only; state PT, TDS slabs, gratuity divisor, Form 16 not built for lack of official sources) |
| B3 | HR part 1: shifts and attendance (HR-016), promotions (HR-012), announcements and policy acknowledgment (HR-015) | DONE (code only) |
| B3b | HR part 2: skills HR-014, grievances HR-021, attrition analytics HR-023 | DONE (code only) |
| B3c | HR part 3: teams HR-002, timesheets/remote work HR-018, benefits HR-019, surveys and recognition HR-020, workforce planning HR-022, policies by scope HR-024, contracts HR-009 and self-service HR-013 gaps | NEXT |
| B4 | Recruitment and applicant tracking (Part 11) | |
| B5 | Accounting remainder (ACC-011 multi-currency, ACC-012, ACC-020) and CRM open rows (7) | |
| B6 | Inventory, warehouses (Part 13) | |
| B7 | Procurement and suppliers (Part 14) | |
| B8 | Documents and files (Part 17) plus knowledge and notes (Part 18) | |
| B9 | Team communication (Part 16) and meetings (Part 15) | |
| B10 | Calendar and scheduling (Part 26) and time, productivity, resources (Part 24) | |
| B11 | Automation and workflow builder (Part 20) | |
| B12 | Analytics and BI (Part 21) | |
| B13 | AI platform (Part 19) | DONE, code only, not tested |
| B14 | Customer support and service desk (Part 22) | DONE, code only, not tested |
| B15 | Marketing automation (Part 23) | DONE, code only, not tested |
| B16 | Contracts and e-signatures (Part 25) | DONE, code only, not tested |
| B17 | Goals and performance (Part 30) and learning (Part 31) | DONE, code only, not tested |
| B18 | Expenses and travel (Part 37) and assets and IT service (Part 29) | DONE, code only, not tested |
| B19 | Forms and surveys (Part 27) and whiteboard (Part 28) | DONE, code only, not tested |
| B20 | Website, e-commerce and POS (Part 32) | DONE, code only, not tested |
| B21 | Manufacturing (Part 33) and field service and logistics (Part 34) | DONE, code only, not tested |
| B22 | Business planning (Part 35) and software development and QA (Part 36) | DONE, code only, not tested |
| B23 | Subscriptions and recurring business (Part 38) | DONE, code only, not tested |
| B24 | Low-code app builder (Part 39) | DONE, code only, not tested |
| B25 | Security, identity and governance (Part 40) | DONE, code only, not tested |
| B26 | Setup guide and differentiators (Parts 41-42) | DONE, code only, not tested |
| B27 | Cross-module workflows (Part 43) | DONE, code only, not tested |
| B28 | User interface and common components (Parts 44-45) | DONE, code only, not tested |
| B29 | Mobile, tablet, offline and internationalization (Parts 46-47) | DONE, code only, not tested |
| B30 | External integrations (Part 49) | DONE, code only, not tested |
| B31 | SaaS administration and performance (Parts 50-51) | DONE, code only, not tested |
| T1 | Test batch: backend tests for B1 to B15 modules, fix what breaks | PARTLY DONE 2026-12-23: full backend suite 1,495 tests pass (1 skipped helper). Logic tests now exist for inventory, procurement, expense, assets, access grants, subscription invoices, manufacturing, POS shifts, platform suspension, prefs, the expression language and statutory payroll; many B6-B31 modules still have none (list in TEST_STATUS) |
| T2 | Test batch: backend tests for B16 to B31, fix what breaks | PARTLY DONE 2026-12-23 (same run and the same limits as T1) |
| T3 | Test batch: frontend, end-to-end (needs a browser and real MongoDB, neither available in this sandbox), security and tenant isolation sweep, final gap report (Parts 52, 53, 56) | PARTLY DONE 2026-12-23: frontend suite 138 files / 1,522 tests pass (one earlier unidentified flaky failure); no browser end-to-end, no real MongoDB, security sweep limited to sign-in and cross-workspace checks on 22 module endpoints |

About 32 build batches plus 3 test batches. This is an estimate: a batch is a module-sized vertical slice (data, API, screens, permissions), and sizes vary. Phase 01 to 05 items (audit, shared foundation, design system, project management completion) are folded into B25, B28 and the first test batch rather than run separately.


## Status update (2026-12-23)
B3c (teams, recognition, headcount plans), B4 (recruitment), B5 (CRM support-hours SLA, bank statement CSV import), B6 (inventory), B7 (procurement) are DONE as code only: backend compiles, frontend builds, no tests written or run.
Still open from these: ACC-011 multi-currency, rest of ACC-012, CRM segments/forms/journeys/surveys/escalations, procurement budgets/invoices/3-way match. B2 (statutory payroll) was built on 2026-12-23 within the limits recorded in KNOWN_ISSUES KI-086 to KI-090. Next: B8 documents and knowledge.

## Status update (2026-12-23, second set)
B8 file library, B9 chat extras (Part 16 only), B10 time and scheduling, B11 automation (task events wired, limits, templates, monitoring), B12 business overview are DONE as code only: backend compiles, frontend builds, no tests.
B9 note: Part 15 (meetings) was NOT audited or extended; the existing meeting assistant stays as is. B13 onward unchanged. Next: B13 AI platform (Part 19).


## Status update (2026-12-23, third set)
B13 AI governance, B14 service desk, B15 marketing tools, B16 contract documents and signing, B17 performance and learning are DONE as code only: backend compiles, frontend builds, nav test passes (14), no new tests.
B18 to B22 are also DONE as code only (same checks). B23 to B27 are also DONE as code only. Next: B28 UI polish (Parts 44-45), B29 mobile and i18n (46-47), B30 integrations (49), B31 SaaS admin and performance (50-51), then test batches T1-T3.


B28 to B31 are DONE as code only. Next: T1-T3 test batches (Part 52). Part 48 (open-source reuse) has no dedicated batch and is not reviewed.

## Batch 2026-12-30 (INV-001, then PRC-001 and MFG-010)
Order built: (1) INV-001 valuation layers, controlled method change, scan/pick/pack/dispatch, per-receipt journal, lots on goods receipts; (2) PRC-001 budgets, then supplier portal; (3) MFG-010 operators, subcontract materials and PO checks, rate snapshots. Each part committed before the next. Rows stay PARTIALLY_IMPLEMENTED; see KI-138, KI-139, KI-140.

2026-12-30: PLN-010 and ACC-012 built within the limits in KNOWN_ISSUES KI-141/KI-142 (both still PARTIALLY_IMPLEMENTED). Next in the owner's order: FRM-010.

2026-12-30: FRM-010 built within limits in KNOWN_ISSUES KI-143 (still PARTIALLY_IMPLEMENTED). Next in the owner's order: TIM-010.

2026-12-30: TIM-010 built within limits in KNOWN_ISSUES KI-144 (stays IMPLEMENTED_UNVERIFIED). Next in the owner's order: REC-001.

2026-12-31: REC-001 built within limits in KNOWN_ISSUES KI-145 (still PARTIALLY_IMPLEMENTED). Next in the owner's order: PRF-010.

2026-12-31: PRF-010 built within limits in KNOWN_ISSUES KI-146 (IMPLEMENTED_UNVERIFIED: every code item exists; HR's real structure and sign-off missing). Next in the owner's order: DOC-010.

2026-12-31: DOC-010 built within limits in KNOWN_ISSUES KI-147 (IMPLEMENTED_UNVERIFIED: every code item exists; production OCR/LibreOffice availability, container isolation, legal review of e-acceptance and a real-browser check are missing). Next in the owner's order: SUP-010.
2026-12-31: SUP-010 built within limits in KNOWN_ISSUES KI-148 (stays PARTIALLY_IMPLEMENTED: no mailbox exists and no mailbox connector is built, send-as is not enforced on outgoing mail, asset links and omnichannel missing). Next in the owner's order: AUT-010.
2026-12-31: AUT-010 vault, approved destinations and HTTP action built within limits in KNOWN_ISSUES KI-149 (stays PARTIALLY_IMPLEMENTED: parallel branches, loops, delays, sub-workflows and canvas are still not built; real hosts, credentials and a real-server test are missing). Next in the owner's order: AI-010.
2026-12-31: AI-010 governance controls built (KI-150); stays PARTIALLY_IMPLEMENTED because permission-aware masking is not built and nothing was tried with a real model. Next in the owner's order: CMD-010.
2026-12-31: CMD-010 built (KI-151); stays PARTIALLY_IMPLEMENTED (more older modules still outside the feed; nothing tried with a real model). KI-144 resolved. Next in the owner's order: BRD-010/LCD-010.
2026-12-31: BRD-010 and LCD-010 phase 1 built (KI-152); both stay PARTIALLY_IMPLEMENTED. Next in the owner's order: FLW-010.
2026-12-31: FLW-010 more proofs and 10-minute catch-up built (KI-153); stays PARTIALLY_IMPLEMENTED. Next in the owner's order: PERF-010.
2026-12-31: PERF-010 phase 1 built (KI-154); stays PARTIALLY_IMPLEMENTED. Next in the owner's order: PAY-002 (testing only), AST-010.
2026-12-31: PAY-002 tests added and AST-010 per-class accounts and acquisition journal built (KI-155). Next in the owner's order: EXP-010.
2026-12-31: EXP-010 foreign-currency lines, receipt reading and travel links/booking records built (KI-156); stays PARTIALLY_IMPLEMENTED. Next in the owner's order: DEV-010.
2026-12-31: DEV-010 (read-only GitHub Actions sync, Playwright import; KI-157), KI-116/117 (accountant sign-off, posting date, entry link; KI-158) and I18N-010 (native review workflow; KI-159) built. DEV-010 and I18N-010 stay PARTIALLY_IMPLEMENTED; KI-116/117 stay open. The owner's list of 35 rows is now fully worked through (rows closed: 0).
2026-12-31: Batch 1 of the nine-row request: configurable mailbox connector (IMAP / web hook / off) feeding e-mail-to-ticket and e-mail-to-case (KI-160).
2027-01-01: Batch 2 of the nine-row request: portal password reset, company-wide request view, chat hours, change freeze windows, asset links and clash checks (KI-161).
2027-01-01: Batch 3 of the nine-row request: e-mail designer, consent-checked sends with confirmed count, A/B, tracking, bounces, journey e-mail step, SMS/WhatsApp record-only (KI-163).
2027-01-01: Batches 4 and 5 of the nine-row request: CRM-009 approver chains + signature provider stand-in, CTR-010 PDF/reminders/provider, CRM-026 AI send action (KI-165); SUB-010 gateway/dunning/switch, COM-010 shop accounts/card/accounting/POS terminal (KI-166).
