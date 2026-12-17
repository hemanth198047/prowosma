# Codebase Index (initial; extend as modules are inspected)

| Area | Path | Notes |
|---|---|---|
| Backend app | backend/src/main/java/com/prowosma/backend | 79 controllers, 90 services, 71 models, 52 repositories |
| Backend config/tenant | .../config, .../config/tenant, .../config/region | tenant + data-region routing |
| Backend tests | backend/src/test | 135 Java test files |
| Backend docs / ADRs | backend/docs, backend/docs/adr | reuse before writing new docs |
| Backend ops | backend/k8s, observability, load-tests, scripts | |
| Frontend app | frontend/src (pages 70+, components 82, api, context, hooks, i18n) | JS/JSX |
| Frontend tests | frontend/src/**/*.test.* (120), frontend/e2e (Playwright) | |
| Mobile | mobile/ (Expo), mobile/CLAUDE.md | |
| STT server | tools/stt-server | speech-to-text for meetings |
| Meeting e2e | tools/meeting-e2e | |
| Ops/deploy | prowosma-ops, start-all.* / stop-all.* | |

## Frontend pages (existing, by theme)
Projects/work: Projects, Tasks, Kanban, Gantt, Sprints, Epics, Portfolio(Plus), Calendar, TimeTracking, RoadmapAndRaid, ChangeRequests, DecisionLog, JiraBoard.
Meetings/AI: Meetings, MeetingAssistant, AiMeetingAssistant, MeetingPlatforms, AIAssistant, AIIntelligence, AISettings, KnowledgeGraph.
Analytics/strategy: Dashboard, ExecutiveDashboard, Analytics, Reports, Insights, KpiTracker, Goals, RoiEngine, ScenarioPlanning.
People/org: Team, OrgChart, Attendance, AccessControl.
Admin/platform: AdminCenter, Licensing, WhiteLabel, Integrations, DeveloperPortal, Automations, BpmStudio, CustomFields, ImportExport/Importer, WorkspaceSettings/Setup.
Docs/knowledge: Docs, Sops, Search, Spotlight, Channels.
CRM (merged from feature/prowosma-crm): backend/src/main/java/com/prowosma/backend/crm, frontend/src/pages/crm (home, lists, deals board, quotes, contracts, tickets, KB, campaigns, success, automations, reports, custom fields, import/export, partners, territories, price books, sign page), frontend/src/test/pages/crm, status docs in backend/docs/crm (CRM_IMPLEMENTATION_STATUS, CRM_FEATURE_COVERAGE, CRM_ARCHITECTURE, CRM_DECISIONS, CRM_TEST_RESULTS).
Not found on first scan (likely Missing): accounting/finance, HRMS/payroll, recruitment, inventory, procurement, support desk, marketing, e-sign, LMS, POS.

## Known navigation notes
Run `grep` on specific packages before editing; this index is deliberately shallow.
