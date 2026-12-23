# RESUME (checkpoint 2026-12-23, after B27)
Phase: batch build, code only. Just finished B23-B27: subscriptions, low-code builder, security and governance, setup guide and command centre, cross-module workflows.
Last feature IDs: SUB-010, LCD-010, SEC-010, CMD-010, FLW-010. Next: B28 UI polish (Parts 44-45).
New collections: sb_*, lc_*, sg_*, cm_setup/cm_decisions/cm_feedback, fl_instances/fl_bridges. Indexes in OpsModuleIndexes.
Modules added to OpsContext: subscriptions, lowcode, secgov, command, flows (feature flags in Admin Center). OpsContext.of now treats an active, unexpired sg_grants record as manager access.
OpsStore.insert now keeps a supplied _id (fixed a real bug affecting manufacturing serials and field-service visit idempotency).
Files: backend subs/, lowcode/, secgov/, command/, flow/ packages; frontend SubscriptionsPage, LowCodePage, SecGovPage, CommandCenterPage, WorkflowsPage; api/ops.js wrappers sb*, lc*, sg*, cc*, fl*.
Tests: none run for B1-B27. Backend compileJava, vite build and the nav config test (14) pass. Only LcExpr was smoke-run. The app was never started.
Defects: KI-043 to KI-079. No PR to main until all features are done. B2 statutory waits for 'start statutory'.
Remaining: B28 UI polish (44-45), B29 mobile and i18n (46-47), B30 integrations (49), B31 SaaS admin and performance (50-51), then T1-T3 test batches.
Immediate task: B28.
