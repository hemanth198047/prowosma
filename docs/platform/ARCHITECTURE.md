# Prowosma — Architecture (verified from repository, 2026-12-17)

## Actual stack (differs from the master prompt's "expected" stack)
| Layer | Actual | Master prompt expectation |
|---|---|---|
| Backend | Java 21, Spring Boot 4.0.6 (Gradle), Spring Security, SAML2, WebSocket/STOMP, springdoc OpenAPI | same |
| Database | **MongoDB** (spring-boot-starter-data-mongodb); startup data migrations in `backend/.../migration` (M001, M002) | PostgreSQL + JPA/Hibernate |
| Frontend | **React 19 + Vite, JavaScript (.jsx)**, react-router 7, recharts, FullCalendar, dnd-kit, i18next | React + TypeScript |
| Mobile | `mobile/` Expo / React Native (JS) | evaluate |
| Other | Stripe SDK, Resend email, Sentry, OTel/observability, RabbitMQ Dockerfile, k8s manifests, `tools/stt-server` (speech-to-text), `prowosma-ops` (systemd deploy) | |

The database difference is a major architectural fact. See DECISIONS.md D-002: the existing MongoDB stack is respected; accounting-grade requirements (Part 9) need an explicit design decision before implementation.

## Backend package layout (`backend/src/main/java/com/prowosma/backend`)
controller (79) · service (90) · model (71) · repository (52) · config (43, incl. tenant, region) · integration (33) · uma (51, universal meeting assistant) · meetingassistant (27) · attendance (13) · access (7) · suggest (6) · auth (5) · insights (4) · migration (4) · overdue (3) · spotlight (2) · util.

## Cross-cutting capabilities already present (unverified depth)
JWT/auth, SSO/SAML/SCIM, API keys, tenant & region routing (ADR-0002/0003), audit hash chain (ADR-0005), DLP, billing/Stripe, white-label branding, feature flags, webhooks, push (web push, ADR-0006), observability, DR/runbooks.

## Existing documentation to reuse
`backend/docs/` (ARCHITECTURE.md, API.md, TENANT_ISOLATION.md, SECURITY_*.md, adr/0001-0007, TESTING.md …), `frontend/docs/`, `mobile/CLAUDE.md`.
