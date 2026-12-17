# Prowosma CRM: implementation status

Branch: `feature/prowosma-crm` (not merged to `main`).

Status words used everywhere: **Implemented and verified** (code present, automated tests pass here) · **Implemented, verification pending**
(code present, but not run here, usually because it needs the real Spring and Mongo build) · **Requires external credentials** · **Blocked by
identified dependency** · **Not implemented**.

## Current phase
Phase 1 (foundation) and Phase 2 (core CRM). See `CRM_FEATURE_COVERAGE.md` for every feature's status.

## Verification limits in the authoring environment
- No Gradle run is possible; backend classes that touch Spring or Mongo are compiled in isolation and are therefore **verification pending**
  until the project's own build runs them. Pure logic (`crm.core`) is unit-tested here.
- No browser is available; frontend behaviour is covered by component tests, not by looking at it.
- No live external provider was available at any point.

## Log
(Updated at the end of each stage.)

## Log

| Area | Status | Evidence / what is missing |
|---|---|---|
| Permission matrix, normalisation, money, stage rules, lead scoring (pure core) | Implemented and verified | `CrmCoreTest`: 22 passed (standalone JUnit run) |
| Tenant scoping, owner scope, safe patching, version conflicts, audit redaction (`CrmStore`, `CrmAudit`) | Implemented and verified | `CrmStoreTest`: 14 passed with Mongo mocked; checks the queries sent, not a live database |
| Mongo models, indexes | Implemented, verification pending | Compile only; indexes never created against a live MongoDB |
| Pipelines, companies, contacts (with duplicate detection), leads (scoring, assign, status, convert), deals (stage rules, history, board), activities/timeline, member roles, summary | Implemented, verification pending | Compile only; service-level tests against a real MongoDB still to run |
| `/api/crm` controller | Implemented, verification pending | Compile only; no HTTP-level test run (no Gradle/Spring in this environment) |
| Frontend CRM: nav item, Home, lists (companies, contacts, leads, deals table), deals board, record page (timeline, history, lead convert, disqualify, log activity, archive), create dialogs with duplicate warning | Implemented and verified (UI against mocked API) | `Crm.test.jsx`: 16 passed; `vite build` passes; sidebar/smoke suites pass. Not seen in a browser; never run against the real backend |
| Quote/SLA/contract-date maths (`QuoteMath`, `SlaPolicy`, `ContractDates`) | Implemented and verified | `CrmCommercialCoreTest`: 10 passed |
| Products; quotes (server-side pricing, approval above 15% discount, no self-approval, send/accept/decline, expiry); contracts from accepted quotes (renewal date, renewal deal, terminate) | Implemented, verification pending (rules verified with store mocked) | `CrmCommercialTest` covers the rules; no live MongoDB/HTTP run |
| Campaigns with attribution (leads carry a campaign id; leads, conversions, won value, cost per lead) | Implemented, verification pending (rules verified with store mocked) | `CrmMarketingTest`: 5 passed |
| Tickets (SLA targets, pause while waiting on customer, public reply = first response, resolve/close/reopen), knowledge base (draft/publish, readers see only published) | Implemented, verification pending (rules verified with store mocked) | `CrmCommercialTest` |
| Frontend: products, quotes (builder, approval, contract), contracts, campaigns, tickets, knowledge base | Implemented and verified (UI against mocked API) | `CrmCommercial.test.jsx`: 20 passed; `vite build` passes |
| Sending quotes or ticket replies by e-mail | Requires external credentials | No mail provider is connected. "Mark as sent" and ticket replies only record what the person did; the UI says so |
| Marketing segments, forms, landing pages, journeys, campaign e-mail sending, consent-based mailing | Not implemented | Consent fields exist on contacts; nothing sends |
| SLA business-hours calendars and escalations; customer portal; public help centre; ticket e-mail-to-case | Not implemented | SLA runs on the calendar clock |
| Price books, bundles, approvals chains with several levels, e-signature, PDF quote output | Not implemented | One approval rule (discount above 15%) |
| Customer success, workflow engine, approvals engine, reports/dashboards, AI assistant, partners, integrations | Not implemented | Later phases |
