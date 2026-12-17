# Prowosma CRM: architecture

Branch `feature/prowosma-crm`. The CRM lives inside the existing Prowosma app (Spring Boot + MongoDB backend, React/JSX frontend). It adds no new service and no new database; it reuses the app's sign-in, workspace, AI settings and feature flags. Decisions and the reasons for them are in `CRM_DECISIONS.md`.

## Backend: `com.prowosma.backend.crm`
| Layer | Package | What it holds | Rule |
|---|---|---|---|
| Core | `core` | Permission matrix (`CrmRole`), normalisation, money, stage rules, lead scoring, quote and SLA maths, health score, rule engine, report maths, custom field rules, CSV, import mapping, duplicate finder, target maths, webhook signing | Pure Java, no Spring or Mongo. Unit-tested in isolation |
| Model | `model` | One class per collection, all prefixed `crm_`. Records extend `CrmBase` (workspace id, owner, audit stamps, `@Version`, tags, custom fields, `mergedInto`) | The workspace id is set by the server, never read from a request |
| App | `app` | Services: `CrmStore` (the only way to read or write records), `CrmContext` (who is calling), `CrmAudit`, and one service per area (parties, leads, deals, commercial, marketing, service desk, success, automation, reports, custom fields, import/export, merge, quotas, assistant, webhooks) | Every query starts with the session's workspace id and the caller's scope |
| Web | `web` | `CrmController`, `CrmCommercialController`, `CrmToolsController` under `/api/crm` | Errors leave as `{code, message, ...detail}`; AI problems as `{code: AI_*, message, hint}` |

### Request path
`Authentication` → `CrmContext.of(email)` (feature switch `crm` + `app.crm.enabled`, workspace from `WorkspaceContext`, restricted profiles refused, role resolved: workspace owner/admin = `CRM_ADMIN`, member = `SALES_REP`, viewer = `READ_ONLY`, or an explicit CRM role) → service → `ctx.require(object, action)` → `CrmStore` (adds workspace + owner-scope criteria) → Mongo.

A record that is missing and one the caller may not reach both answer 404, so ids cannot be probed. Updates carry a `version`; a stale one answers 409 `STALE_VERSION`. Patching accepts only whitelisted fields. Every change is written to the append-only `crm_audit` with secret-looking fields dropped.

### Events
Lead, deal and ticket services call `CrmAutomation.fire(event, record)` after the change is saved. It (1) offers the event to webhooks, (2) runs matching automation rules. Both are caught: neither can fail or roll back the person's save. Automation actions touch only tags, owner and follow-ups, none of which raise events, so rules cannot loop.

### Data
Collections: `crm_companies, contacts, leads, deals, activities, pipelines, deal_stage_history, products, quotes, contracts, campaigns, tickets, articles, automation_rules, automation_runs, quotas, webhooks, webhook_deliveries, field_defs, saved_reports, price_books, territories, partners, signature_requests, settings, member_roles, audit, counters`. Indexes are created at startup by `CrmIndexes` (workspace id first). There are no migrations to run: MongoDB collections appear on first write, and new fields default when missing.

## Frontend: `frontend/src/pages/crm`
Nested routes under `/crm` with `CrmLayout`, which checks the feature switch and the person's CRM access once, filters the tabs by what the role can do, and passes `{me, can}` down. Pages: Home, generic list (`CrmList`) and create dialog for every kind, deals board, record page (timeline, history, custom values, AI draft), quotes, contracts, tickets and knowledge base, customer success, reports (with saved reports and CSV), automations, Data (import/export/duplicates/custom fields/calendar and accounting files), Targets, Integrations, Price books, Partners, Territories, and the public customer page. API calls are in `src/api/crm.js`. The CRM is hidden from the restricted and department access profiles in both backend and frontend.

### Public endpoint
`/api/public/crm/sign/{token}` (view, accept, decline) is the only CRM path that needs no sign-in. It is added to `SecurityConfig.PUBLIC_PATHS` and to the skip lists of `WorkspaceFilter`, `RoleGuardFilter` and `PlanGuardFilter`. The token in the path is the credential: 256 random bits, stored only as a SHA-256 hash, expiring, usable once. The customer sees only the quote lines, totals and terms; errors carry a code and message and never an id. The frontend page `/sign/:token` renders outside the app shell.

## External services
None required. AI uses the workspace's own AI settings. Webhooks send to addresses an admin enters. Quote and ticket e-mails go through the app's existing `EmailService` (via the `MailGateway` interface, so tests need no mail library). Calendar and accounting are downloadable files. No calendar, accounting or e-signature provider is connected, and no SMS is sent.
