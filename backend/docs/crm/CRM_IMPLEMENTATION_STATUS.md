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
