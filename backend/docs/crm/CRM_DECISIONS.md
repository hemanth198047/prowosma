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
| D13 | Merge archives, never deletes: the duplicate stays, archived, with `mergedInto` pointing at the survivor. Marketing consent is never copied from the duplicate. | Old links and the audit trail must keep resolving; consent belongs to the record it was given on. |
| D14 | Webhooks send only ids and a short list of non-personal fields, sign every body (HMAC-SHA256), refuse non-https and private-network addresses, never follow redirects, make one background attempt and switch off after 10 failures in a row. They run after the person's change is saved and can never fail it. | External integrations are optional (D11) and must not leak personal data or reach internal networks. |
| D15 | The AI assistant only drafts text for a person to read, copy or discard. It writes nothing, sends nothing, and says why it can't help instead of falling back to canned text. | AI output is unchecked; a person decides what to use. |
| D16 | Custom fields are checked when a record is written, not retroactively when a definition changes. | Avoids rewriting or blocking existing records; the next edit must satisfy the current definitions. |
| D17 | The acceptance link is a simple in-app acceptance, always labelled as not a certified e-signature. Its token is random, only the hash is stored, it expires, works once, is cancelled by a newer link, and stops working if the quote's content changes (fingerprint check). A failed internal acceptance reopens the link. | A link anyone can hold must be hard to guess, short-lived and unable to approve something the customer never saw. |
| D18 | E-mail never changes state on failure: a quote is marked sent, and a ticket reply logged, only after the mail went out. Unsubscribed contacts are refused. | The record must never claim something was sent that wasn't. |
| D19 | A price book overrides the list price only for products it lists; other products keep their list price; its currency must match the quote and its products. It fills lines that have no price; it never rewrites a price the person typed. | Predictable pricing with no silent changes. |
| D20 | Territory auto-assignment only applies when the creator can manage all leads (or on import) and never blocks lead creation. Owners must be workspace members. | A rep creating a lead keeps it; a territory problem must not lose a lead. |
| D21 | Partner commission is shown as an estimate from won deal amounts and the rate, never as an invoice or payment. | The CRM does not do accounting. |
| D22 | Calendar and accounting are downloadable files, not provider connections. Provider connectors (Google, Outlook, Xero, DocuSign and similar) need credentials and accounts, so they stay "Requires external credentials; not built" rather than being faked. | Honest status; no unverified integrations. |
