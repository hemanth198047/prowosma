# CRM test results

Run in a sandbox with no Gradle, no MongoDB and no browser. Backend tests are compiled with `javac` and run with the JUnit console launcher.

| Suite | Result |
|---|---|
| `CrmCoreTest` (permissions, normalisation, money, stage rules, lead scoring) | 22 passed, 0 failed |
| `CrmStoreTest` (workspace scoping, owner scope, safe patch, version conflict, audit redaction; Mongo mocked) | 14 passed, 0 failed |
| Frontend `src/test/pages/crm/Crm.test.jsx` | 16 passed, 0 failed |
| Frontend sidebar, config and smoke suites after the nav change | 318 passed, 0 failed |
| `vite build` | succeeds |

Not run: anything against a live MongoDB, Spring context or HTTP stack; any browser session; any external provider. Those items stay "verification pending" in CRM_IMPLEMENTATION_STATUS.md.
