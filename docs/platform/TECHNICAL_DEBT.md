# Technical Debt (initial)
| ID | Item | Severity |
|---|---|---|
| TD-01 | Backend builds in sandbox only via workaround excluding SAML (see BUILD_IN_SANDBOX.md); one failing test (KI-008); CI status unknown | Medium |
| TD-02 | 9 unhandled 429 rejections in frontend smoke test | Medium |
| TD-03 | 187 TODO/FIXME markers; most in frontend/src/pages (12 files), controller (6), service (5), mobile screens (5) — not yet triaged individually | Medium |
| TD-04 | No transactions in backend; required before accounting | High (blocks Part 9) |
| TD-05 | Audit hash chain has documented race (ADR-0005) | Medium |
| TD-06 | Frontend is JS, not TS; no type safety for new large modules | Low/decision |
| TD-07 | `backend/uploads` and `.idea` directories committed | Low |
| TD-08 | `backend/docs/platform/MASTER_REQUIREMENTS.md` duplicates docs/platform copy | Low |
| TD-09 | CRM verified only with in-memory Mongo and mocked stores | High (verification) |
