# Known Issues
- KI-001: `frontend/node_modules` is committed as a symlink pointing to an absolute path (`/home/claude/prowosma/frontend/node_modules` in this checkout). Tracked file should be removed from Git and node_modules ignored; not changed yet (needs your OK).
- KI-002: Root .gitignore only ignores `.prowosma-run/`; `.idea/`, `backend/uploads`, build output are tracked or unignored. Review.
- KI-003: 187 TODO/FIXME occurrences across backend/frontend/mobile src; to triage in TECHNICAL_DEBT.md.
- KI-005: Merged CRM branch was verified only with an in-memory Mongo-compatible server and mocked stores; SAML libs were excluded in its build. Re-run `./gradlew test` and frontend tests here before relying on it.
- KI-004: Duplicate requirements copy at backend/docs/platform/.
- KI-006: Sandbox blocks services.gradle.org and build.shibboleth.net; workaround in BUILD_IN_SANDBOX.md (SAML/SSO not compiled there). Allow those hosts for full verification.
- KI-008: Pre-existing failing test `UmaApiTest.fireflies_notetakerJoinsLiveAndTheTranscriptArrivesByItself` (UmaApiTest.java:473: after Fireflies reports live, meeting status/detail assertion fails). Fails on `main` too. Not yet diagnosed (could be a real defect or a time/sandbox dependency).
- KI-009: Local dev (`start-all.sh`) starts a standalone `mongod` with no replica set; Mongo multi-document transactions need one. Production docs assume a replica set.
- KI-007: Frontend smoke test emits 9 unhandled 429 rejections.
