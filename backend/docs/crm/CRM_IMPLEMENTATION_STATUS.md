# Prowosma CRM: implementation status

Branch: `feature/prowosma-crm` (not merged to `main`).

Status words used everywhere: **Implemented and verified** (code present, automated tests pass here) · **Implemented, verification pending**
(code present, but not run here, usually because it needs the real Spring and Mongo build) · **Requires external credentials** · **Blocked by
identified dependency** · **Not implemented**.

## Current phase
All planned phases are built on this branch: foundation, core CRM, commercial, service, insight, and the data and integration tools. `CRM_FEATURE_COVERAGE.md` lists every feature's status; `CRM_ARCHITECTURE.md` explains how it fits together. Nothing has been run against a live MongoDB, Spring context, browser or external provider, so none of it is production-ready until that is done.

## Verification limits in the authoring environment
- The project's Gradle build runs here with a temporary init script (Maven Central for plugins; SAML libraries excluded because their repository is blocked) and `TEST_MONGO_JAVA=true` for an in-memory MongoDB-compatible server. All CRM unit tests pass under it, and `CrmAcceptanceLinkIT` goes through the real filter chain. No real MongoDB server was used, so queries, indexes and transactions are still **verification pending**.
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
| Sending quotes or ticket replies by e-mail (`CrmMailer`) | Implemented, verification pending (gateway mocked); needs the app's e-mail service to be configured | Uses the existing `EmailService`. A quote is marked sent, and a ticket reply logged, only if the send succeeded; a failure leaves both untouched and says so. Refuses unsubscribed contacts and contacts with no address. Never sent through a real mail provider. `MailGatewayImpl` now compiles in the real Gradle build |
| Marketing segments, forms, landing pages, journeys, campaign e-mail sending, consent-based mailing | Not implemented | Consent fields exist on contacts; nothing sends |
| SLA business-hours calendars and escalations; customer portal; public help centre; ticket e-mail-to-case | Not implemented | SLA runs on the calendar clock |
| Bundles, approval chains with several levels, PDF quote output, certified e-signature | Not implemented | One approval rule (discount above 15%) |
| Account health, rule matching, report maths (`HealthScore`, `RuleEngine`, `ReportMath`) | Implemented and verified | `CrmInsightCoreTest`: 13 passed |
| Customer success: health per customer from tickets, logged contact and contracts; unreadable sources named; winning a deal marks its company a customer | Implemented, verification pending (rules verified with store mocked) | `CrmInsightsTest` |
| Automation: admin-managed rules (lead/deal/ticket events; follow-up, tag, assign actions), run log, hooks in lead/deal/ticket services; failures never block the user's change | Implemented, verification pending (rules verified with store mocked) | `CrmInsightsTest`; hooks never exercised against a live database |
| Reports: pipeline by stage, forecast by month, win/loss, lead sources, tickets, renewals, scoped to what the role can read | Implemented, verification pending (rules verified with store mocked) | Reads at most 2,000 records per source and says so |
| Frontend: Customer success, Reports, Automations | Implemented and verified (UI against mocked API) | `CrmInsights.test.jsx`: 11 passed |
| Generic approval engine (multi-step, any record); only the quote discount approval exists | Not implemented | |
| Automation: scheduled/time-based triggers, e-mail/notification/webhook actions, multi-condition OR, visual builder | Not implemented | Needs a scheduler and delivery channels |
| Reports: PDF export, scheduled delivery, dashboards builder, charts beyond simple bars | Not implemented | CSV export and saved reports are built, see below |
| Customer success: success plans, NPS/CSAT surveys, onboarding playbooks, customer portal | Not implemented | Health is derived, not stored or trended |
| Custom field, CSV, duplicate, target and webhook maths (`CustomFieldRules`, `CsvCodec`, `ImportPlan`, `DuplicateFinder`, `QuotaMath`, `WebhookSigner`) | Implemented and verified | `CrmDataCoreTest`: 12 passed (includes an independent HMAC check and private-address checks) |
| Custom fields: admin-defined text/number/date/yes-no/pick-one fields on companies, contacts, leads, deals; checked on every create and update; shown and editable on the record | Implemented, verification pending (rules verified with store mocked) | `CrmToolsTest`. Values already saved are not re-checked when a definition changes; a removed field's values stay on records |
| CSV import (check first, then confirm; up to 1,000 rows; duplicates skipped; one bad row never stops the rest) and export (role-scoped, up to 5,000 rows, spreadsheet formulas neutralised, audited) | Implemented, verification pending (rules verified with store mocked) | `CrmToolsTest`. Import creates rows one by one, so a very large file is slow. Never run with a real file through a real browser |
| Duplicate finder and merge for companies and contacts (moves deals, quotes, contracts, tickets, activities; archives the duplicate; repeatable; audited) | Implemented, verification pending (rules verified with store mocked) | `CrmToolsTest`. Not a database transaction: a failure part-way leaves some records moved; running the merge again finishes it. Needs full access to that kind of record. Leads and deals cannot be merged |
| Sales targets per person or team for a month or quarter, with attainment from won deals by close date and currency | Implemented, verification pending (rules verified with store mocked) | `CrmToolsTest`. Counts at most 2,000 won deals and says when it did not see all. No territories, no quota roll-up across periods |
| AI assistant: deal brief and first-email draft for a lead; labelled as AI; never applied or sent; says why when AI is off | Implemented, verification pending (provider mocked) | `CrmToolsTest`. Never run against a real AI provider. Names, stage, amounts and activity subjects go to the workspace's AI provider; e-mail addresses and phone numbers do not. Free text typed into activities is included in a deal brief |
| Outbound webhooks: https only, private addresses refused, HMAC-SHA256 signed, secret shown once, one attempt in the background, switched off after 10 failures in a row, delivery log | Implemented, verification pending (sender mocked) | `CrmToolsTest`. Never sent to a real receiver. No retries. The address is checked again at send time, but a name that changes address between that check and the request (DNS rebinding) is not defended against |
| Frontend: Data (import, export, duplicates, custom field setup), Targets, Integrations (webhooks), custom field inputs, AI draft buttons | Implemented and verified (UI against mocked API) | `CrmTools.test.jsx`: 26 passed |
| Merge for leads (not converted) and open deals (same company; moves quotes, contracts, tickets, activity) | Implemented, verification pending (rules verified with store mocked) | `CrmMoreToolsTest`. Same limits as company merge: not a transaction, repeatable |
| Report tables with owner and date filters, CSV download, saved reports (private or shared, 50 per person) | Implemented, verification pending (rules verified with store mocked) | `CrmMoreToolsTest`. Tables read at most 2,000 records and say so. CSV needs the export right on the data, formulas neutralised, audited |
| Price books (named price lists; quote picks one; list price for products not in it; currency must match) | Implemented, verification pending (rules verified with store mocked) | `CrmMoreToolsTest`. Prices already typed on a quote line are never replaced |
| Territories (country and industry rules, priority, round-robin lead owner) and partners (type, tier, commission %, deal link, performance with an estimated commission) | Implemented, verification pending (rules verified with store mocked) | `CrmDataCoreTest`, `CrmMoreToolsTest`. Auto-assignment applies only when the creator can manage all leads or an import creates them. Commission is an estimate, not an invoice or payout |
| Customer acceptance link for a sent quote (no account; 256-bit token, only its hash stored; expires; one use; invalid if the quote changes; records name, time, address, quote fingerprint) | Implemented, verification pending (rules verified with store mocked) | `CrmMoreToolsTest`. **Not a certified or qualified e-signature** and has no identity check beyond holding the link. `CrmAcceptanceLinkIT` runs the whole flow (make link, view, accept, decline, reuse, changed quote, cancelled link) through the real Spring filter chain with an in-memory MongoDB-compatible server; it also checks that `/api/crm/**` stays closed without a sign-in. Never run against a real MongoDB or a browser |
| Calendar file (.ics of your planned follow-ups and contract end dates) and accounting CSV of accepted quotes | Implemented, verification pending (rules verified with store mocked) | `CrmDataCoreTest` for the file format, `CrmMoreToolsTest`. Snapshots to import by hand, not live syncs. Never opened in a real calendar or accounting product |
| Frontend: saved reports, price books, territories, partners, deal merge and partner picker, quote e-mail, acceptance link and customer page, ticket e-mail reply, file downloads | Implemented and verified (UI against mocked API) | `CrmMore.test.jsx`: 25 passed |
| Google Calendar / Outlook sync, accounting systems (for example Xero), e-signature providers (for example DocuSign) | Requires external credentials; not built | Needs provider accounts and keys; nothing here was run against any of them |
