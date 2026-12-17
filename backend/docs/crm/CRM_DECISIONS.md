# Prowosma CRM: architecture decisions

Each decision records what the repository actually uses. The original brief assumed PostgreSQL, Flyway and TypeScript; Prowosma uses
MongoDB, a small Java migration runner and React JSX, so the CRM follows what is there.

| # | Decision | Why |
|---|---|---|
| D1 | The CRM is a self-contained module in package `com.prowosma.backend.crm` (`core`, `model`, `repo`, `app`, `web`), like the meeting assistant (`uma`). | Keeps it removable and testable on its own; no change to existing modules except small, listed hooks. |
| D2 | Storage is MongoDB collections prefixed `crm_`, one document per record, with compound indexes that start with `organizationId`. | The app is MongoDB. "Foreign keys" become id references validated in services; uniqueness is by unique compound indexes. |
| D3 | Every document carries `organizationId`, taken from the authenticated workspace (`WorkspaceContext`), never from the request body. Every repository method takes the organization id. | Tenant isolation. Cross-tenant tests are part of the suite. |
| D4 | Optimistic locking with `@Version`; updates carry the version they read and get 409 on a stale write. | Concurrent edits. |
| D5 | Permissions are a pure matrix in `CrmRole` (role, permission, record visibility OWN / TEAM / ALL) enforced in services, not controllers or the UI. A workspace owner or admin is CRM admin. Everyone else gets a CRM role from `crm_member_roles`, defaulting from their workspace role. | Server-side enforcement; reuses the existing workspace roles. |
| D6 | `/api/crm` is not added to `AccessGatePolicy`, so department-restricted profiles are denied by default. | Restricted profiles must never get blanket CRM access. |
| D7 | Feature flag `crm` (Admin Centre, Feature flags) and server switch `app.crm.enabled`. ON by default, like the meeting assistant. | Tenant-specific module settings. |
| D8 | Money is `BigDecimal` with an ISO currency code on every amount; rounding is HALF_UP to the currency's minor unit. | No floating-point money, no hard-coded INR. |
| D9 | Audit events are written to the append-only `crm_audit` collection (no update or delete API): actor, org, action, object, record id, changed fields, correlation id. Secrets and tokens are never recorded. | Audit requirements. |
| D10 | The frontend follows the existing React JSX app (not TypeScript), its API client, toast and confirm helpers, and its CSS. | "Follow the existing architecture". |
| D11 | AI, e-mail providers, telephony, e-signature, calendars and external CRMs are optional adapters built behind interfaces in later phases. The native CRM never requires them. | Non-negotiable rule 10 and 11. |
| D12 | Idempotency: timeline entries and conversions carry an idempotency key with a unique index, so retries cannot duplicate. | Requirement for activities, conversion, project creation. |
