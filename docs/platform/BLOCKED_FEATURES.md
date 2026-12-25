# BLOCKED FEATURES

None recorded yet. Use feature IDs from MASTER_FEATURE_INVENTORY.json and cite evidence (tests run, commit).

## Statutory payroll items still blocked on official sources (2026-12-23)
State professional-tax slabs; income-tax slabs, rebate and cess for tax year 2026-27; Form 16 current format; EPFO treatment of September 2026. See KI-087.

## Batch 1 of the partial-row pass (2026-12-24): rows left PARTIAL and why
- CRM-009: certified e-signature needs a signature provider account; named approver chains are a design decision (who approves in which order) not yet made.
- CRM-011: sending e-mail to the people in a list is real outside communication and needs your explicit go-ahead plus a sending identity and consent rules. Behaviour-triggered journeys, A/B tests, template designer are unbuilt.
- CRM-013: customer portal sign-in and e-mail-to-case need an inbound mailbox with credentials.
- CRM-017: e-mail actions and a multi-step approval engine are unbuilt (e-mail actions to customers need the same go-ahead as CRM-011).
- CRM-020: PDF export of a report and a dashboard builder are unbuilt; sending a report to other people needs a recipient policy.
- CRM-026: AI actions that change data or send need an approval design first (CLAUDE.md Part 42: no unrestricted AI actions).
- ACC-011: per-party foreign statements, spreading one payment over several foreign invoices, voiding a foreign receipt on its own, and foreign-currency bank accounts are large accounting changes not yet built.
- ACC-012: per-account cash-flow classification override, stored period balances (KI-012) and PDF/XLSX export are unbuilt.

## Batch 2 (HR rows)
- HR-012: no approval workflow, future-dated changes or pay revision (pay revision needs payroll design and statutory sign-off). Stays PARTIAL.
- HR-014: competency frameworks and gap analysis not built; expiry list exists, no reminder sending. Stays PARTIAL.
- HR-016: no geo/device capture, rotating rosters, half-day rules or payroll hand-off of absences. Stays PARTIAL.
- HR-017: weekly days off configurable (API only). Still not built: encashment (needs payroll/statutory design), expiry of carried days, per-country policies, team calendar, notifications, scheduled carry-over job. PARTIAL.
- HR-008 (settlement link needs payroll final-settlement rules, official source), HR-009 (contract templates/e-signature need certified provider), HR-010 (reminders need e-mail go-ahead), HR-013 (self-service request/approval flows need product design), HR-015 (SLA/e-mail need e-mail go-ahead), HR-018 (capacity rules need policy input), HR-019 (benefits/insurance need provider and policy data): left PARTIAL, nothing new built in this pass.

## Batch 3 (HR-020..PAY-010)
- Evidence refreshed (tests now exist): HR-021, HR-023, PAY-001, 002, 003, 008, 010. All remain PARTIAL because their stated gaps are unbuilt: salary grades/templates, pay-change approval, weekly/fortnightly calendars and cut-offs, attendance-to-overtime link, cohort/tenure attrition and trend charts, anonymous grievance reporting.
- HR-020 (surveys/rewards: needs product design; rewards need budget/cost decisions), HR-022 (talent pools, notifications), HR-024 (employees have no country field; needs a data-model decision), PAY-009 (tax treatment needs official statutory source): not built this pass.

## Batch 4 (PAY-011..PAY-022)
- PAY-017: now tested; stays PARTIAL (capture only, nothing in calculation reads declarations; income-tax calculation needs an official source; no proof upload).
- PAY-011/012/013/015/016/018/019 evidence refreshed from existing tests. Remaining gaps are unchanged: loan interest, receipts/policy limits, notice-pay in FnF, bank-specific formats (NEFT/ACH/SEPA need bank specs), matching to real bank statements, payroll variance analysis.
- PAY-020/021/022: stay PARTIAL; PAY-022 has no state slab data until an official state source is supplied; EPF/ESI gaps listed in the inventory row.

## Batch 5 (PAY-023..AUT-010)
- Now tested, still PARTIAL: PAY-024/025 (previews only, not in settlement or posting; allocable surplus not modelled), PAY-027 (no returns/challans), REC-001 (no career page, resume parsing, candidate e-mail, background checks), DOC-010 (no content search/OCR, co-editing, watermarks, conversion).
- PAY-023: needs an official slab rule source (RULE_MISSING until supplied). Waiting on user.
- NOT TESTED this batch, no API test exists: COM-010 (chat extras), TIM-010 (schedule/timesheets/booking), AUT-010 (automation). INV-001 evidence unchanged. These need their own test passes.

## Batch 6 (BI-010..BRD-010), in progress
- Tested now, still PARTIAL: AI-010 (no prompt-injection guard, caching, routing), BI-010 (no designer, charts, scheduled reports), FRM-010 (no public upload, e-mail confirmations), BRD-010 (polling, no PNG export).
- Not yet tested: SUP-010, MKT-010 (CrmMarketingTest exists, not mapped), CTR-010, PRF-010, LMS-010. EXP-010 and AST-010 already have tests.

## Partial-row pass, batch 6 (2026-12-24)
Tested this batch: BI-010 (2), AI-010 (4), FRM-010 (3), BRD-010 (5), LMS-010 (4), PRF-010 (3), CTR-010 (3 pass, 1 disabled). SUP-010 and MKT-010 have unit tests only. EXP-010 and AST-010 already had API tests. No row moved to IMPLEMENTED: each still lists missing features in its limitations (SCORM, e-mail delivery, provider-backed signatures, etc.).
- CTR-010 blocker: signing success path is unverified. `CrmContractDocs.sign` does `updateFirst` with `signers.$.status` after an `elemMatch` query. The in-memory test server rejects it ("positional operator did not find the match"). It probably works on real MongoDB but that is not proven; needs a real-MongoDB run. Test `signersSignInOrder...` is @Disabled until then.
- Not tested at API level: SUP-010 service desk, MKT-010 marketing.

## Partial-row pass, batch 5 leftovers and batch 7 (2026-12-24)
Tested now, still PARTIAL (every row's stated gaps remain unbuilt): COM-010 chat extras (5), TIM-010 (6), AUT-010 (3), LCD-010 (4), PLN-010 (4), DEV-010 (5), SEC-010 (5), CMD-010 + FLW-010 (5, shared), FSV-010 (3), UI-010 DataGrid (11, jsdom).
- Not tested at API level: COM-010 shop/POS (`ShopService`); MFG-010 and SUB-010 only have their earlier tests (evidence unchanged).
- UI-010: DataGrid filter and group-by have no test; nothing viewed on a display.
- No row moved to IMPLEMENTED. PARTIAL count remains 80 of 140.

## Unbuilt-pieces pass (2026-12-25), SAAS-010
Built: public-route suspension, plan seat/storage/AI-call limits (new additions only), module rollout percentages, owner data export, guarded deletion, and the screens for them.
Still not built or needing a decision: charging/billing history (payment provider and prices), upgrade/downgrade flows (billing rules), support management, custom domains (DNS/certificates), data-residency routing (infrastructure). Deletion is switched off by default (`app.platform.deletion-enabled`); turning it on in production is the owner's decision.
Not touched: MOB-010 (needs real devices), I18N-010 (needs native review), INT-010 (needs provider credentials and verification), PERF-010 (needs a load environment). Remaining untested pieces: AI-call limit, suspension on shop/CRM/files/inbound paths.
