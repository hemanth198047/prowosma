# Existing Application Audit (Phase 01, 2026-12-17)
Scope: branch `setup/project-memory` = `main` + merged `feature/prowosma-crm`. First-pass audit from file inspection and baseline test runs; not a line-by-line review.

## Verified baseline
| Check | Result |
|---|---|
| Frontend `npm ci` + `vitest run` | 125 files / 1,225 tests passed; **9 unhandled errors** (HTTP 429 rejections surfaced from `src/test/smoke/pagesDontCrash.test.jsx`, Team page) |
| Backend compile + `gradle test` | Compiles (SAML sources excluded via external init script). 1,275 tests: 1 failed (pre-existing on `main`, KI-008), 1 skipped. In-memory Mongo only; SAML/SSO untested; see BUILD_IN_SANDBOX.md |
| Frontend `vite build`, ESLint, Playwright e2e | not run |
| Live MongoDB / browser | not available |

## Stack facts
Java 21, Spring Boot 4.0.6, Gradle; MongoDB (production docs describe a replica set); React 19 + Vite (JS/JSX); Expo mobile; Stripe, Resend, Sentry, OTel. See ARCHITECTURE.md.

## Security and tenancy (existing, unverified depth)
Filters present: JwtFilter, ApiKeyAuthFilter, ScimAuthFilter, WorkspaceFilter, RoleGuardFilter, PlanGuardFilter, IpAllowlistFilter, RateLimitFilter, AccessGateFilter, RequestIdFilter; STOMP access policy; JWT secret guard; SAML config; SCIM; DLP controller; region routing (ADR-0002/0003); audit hash chain (ADR-0005, "known race" documented). Tenant isolation doc: backend/docs/TENANT_ISOLATION.md. **Needs independent verification** against Part 40/52 (multi-tenant isolation tests).

## Accounting-relevant finding
No `@Transactional` usage anywhere in backend Java. Any future ledger posting (Part 9) must add Mongo multi-document transactions (replica set exists in prod docs; local dev/start-all may run standalone mongod — verify) or an equivalent atomic design. See DECISIONS D-002.

## Gaps against master requirements (first scan)
Missing: accounting/finance, HRMS beyond attendance/org chart, recruitment, payroll, inventory/warehouse, procurement, marketing automation (CRM has campaigns only), e-signature (CRM has acceptance link), LMS, forms/surveys, whiteboard, asset/IT management, expense/travel, subscriptions (customer-facing), low-code builder, POS/e-commerce, manufacturing, field service, intelligent org setup (WorkspaceSetup exists; depth unknown), digital twin.
Partially present: projects/tasks/agile, CRM (merged, unverified), meetings + AI meeting assistant (extensive), analytics/reporting, automations/BPM, AI assistant, integrations, SSO/SCIM, branding/licensing, calendar, goals/KPI, time tracking, docs/SOPs, channels (chat), i18n (i18next; languages present unverified).

## Hygiene fixes made on this branch
- Removed committed self-referential symlink `frontend/node_modules` (it broke `npm ci`); added `node_modules/`, `frontend/dist/`, `backend/build/`, `backend/.gradle/` to root `.gitignore`.
- `backend/gradlew` lacks the executable bit in this checkout (`sh ./gradlew` works); not changed.
