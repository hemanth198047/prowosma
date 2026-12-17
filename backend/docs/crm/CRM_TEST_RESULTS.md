# CRM test results

Run in a sandbox with no Gradle, no MongoDB and no browser. Backend tests are compiled with `javac` and run with the JUnit console launcher (Mongo mocked where a store is needed).

| Suite | Result |
|---|---|
| `CrmCoreTest` (permissions, normalisation, money, stage rules, lead scoring) | 22 passed |
| `CrmCommercialCoreTest` (quote maths, SLA, contract dates) | 10 passed |
| `CrmStoreTest` (workspace scoping, owner scope, safe patch, version conflict, audit redaction) | 14 passed |
| `CrmCommercialTest` (quote approval, contracts, tickets, knowledge base rules) | 27 passed |
| `CrmMarketingTest` | 5 passed |
| `CrmInsightCoreTest` (health, rules, report maths) | 13 passed |
| `CrmInsightsTest` (customer success, automation, reports) | 14 passed |
| `CrmDataCoreTest` (custom fields, CSV, import mapping, duplicates, targets, webhook signing and address checks) | 12 passed |
| `CrmToolsTest` (custom field wiring, import/export, merge, targets, AI assistant, webhooks) | 28 passed |
| All backend CRM tests in one run | 147 passed, 0 failed |
| Frontend `Crm.test.jsx` | 16 passed |
| Frontend `CrmCommercial.test.jsx` | 20 passed |
| Frontend `CrmInsights.test.jsx` | 11 passed |
| Frontend `CrmTools.test.jsx` | 26 passed |
| Whole frontend suite | 1197 passed (124 files), 0 failed |
| `vite build` | succeeds |

Not run: anything against a live MongoDB, Spring context or HTTP stack; any browser session; any external provider. Those items stay "verification pending" in CRM_IMPLEMENTATION_STATUS.md.
