# Test Status
| Date | Suite | Result |
|---|---|---|
| 2026-12-17 | frontend `vitest run` (merged branch) | 125 files, 1225 tests passed, 9 unhandled errors |
| 2026-12-17 | backend `gradle test` (system Gradle + external init script, in-memory Mongo, SAML files excluded; see BUILD_IN_SANDBOX.md) | 1,275 tests: 1,274 passed/skipped-excluded, **1 failed** (`UmaApiTest.fireflies_notetakerJoinsLiveAndTheTranscriptArrivesByItself`, line 473), 1 skipped. Same failure reproduced on plain `main` (68 tests in UmaApiTest, 1 failed), so not caused by the CRM merge |
| — | Playwright e2e, vite build, eslint | not run |

Commands: `cd backend && sh ./gradlew test`; `cd frontend && npm ci && npx vitest run`.
