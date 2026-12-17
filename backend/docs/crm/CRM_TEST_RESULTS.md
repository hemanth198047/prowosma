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
| Frontend `Crm.test.jsx` | 16 passed |
| Frontend `CrmCommercial.test.jsx` | 20 passed |
| Frontend `CrmInsights.test.jsx` | 11 passed |
| `vite build` | succeeds |

Not run: anything against a live MongoDB, Spring context or HTTP stack; any browser session; any external provider. Those items stay "verification pending" in CRM_IMPLEMENTATION_STATUS.md.
