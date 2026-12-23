# RESUME (checkpoint 2026-12-23, after B31)
Phase: batch build, code only. B1-B31 written; no tests have been run. Next: test batches T1-T3 (Part 52), then fix what they find.
Last feature IDs: UI-010, MOB-010, I18N-010, INT-010, SAAS-010, PERF-010.
New backend packages: platform/, hub/ (+ resources/hub/providers.txt), prefs/. New collections: platform_tenants/plans/coupons/events/notices/audit/deletions, hub_connections/hub_logs, px_settings/px_translations.
Changed: config/WorkspaceFilter (suspension check), ops/OpsContext (plan entitlements; HUB and PREFS modules), OpsAdvice.
Frontend: DataGrid, NoticeBanner, utils/prefs.js, PreferencesPage (+RouteTracker), IntegrationHubPage, PlatformPage (route only, no nav item), i18n hi/te/kn/ta packs; api wrappers px*, hb*, pf*.
Docs: docs/platform/EXTERNAL_CREDENTIALS_REQUIRED.md (generated from backend/src/main/resources/hub/providers.txt).
Config: set app.platform.owners to the platform owners' sign-in emails; empty means nobody has platform access.
Tests: none run for B1-B31. Backend compileJava, vite build, nav config (14) and i18n tests (3) pass. The app was never started.
Defects: KI-043 to KI-085. No PR to main until all features are done. B2 statutory waits for 'start statutory'.
Immediate task: T1 (unit tests for money and rules code first), once the user wants testing.
