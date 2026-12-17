# Existing Feature Inventory (module level, first pass)
Classes per Part 4. "Unverified" = code exists, not exercised by this process. Granular IDs follow in MASTER_FEATURE_INVENTORY.json.

| Master Part | Existing evidence | Class |
|---|---|---|
| 7 Projects/tasks | Projects, Tasks, Kanban, Gantt, Sprints, Epics, Portfolio(Plus), Calendar, RoadmapAndRaid, ChangeRequests, DecisionLog, ProgrammeController, Release, Initiative; time logs | Existing but unverified / incomplete (no resource leveling, EVM, RACI found) |
| 8 CRM | `crm` package (app/core/model/web) + `frontend/src/pages/crm/*`; own docs backend/docs/crm | Existing but unverified (authors' own coverage table lists gaps) |
| 9 Accounting | Only `Invoice`/`Subscription`/Stripe billing for Prowosma's own plans | Missing (ledger); billing = external dependency |
| 10 HRMS | Attendance package, Team, OrgChart, TeamMember | Existing but incomplete |
| 11 Recruitment, 12 Payroll, 13 Inventory, 14 Procurement | none found | Missing |
| 15 Meetings | meetingassistant (27) + uma (51), STT server, Google Meet/Teams/Fireflies docs | Existing but unverified (largest existing module) |
| 16 Communication | Channels, ChannelMessage, STOMP | Existing but incomplete |
| 17/18 Docs, knowledge | Doc, DocVersion, collab/publishing controllers, Sops, KnowledgeGraph | Existing but unverified |
| 19 AI | AIAssistant, AIIntelligence, AISettings | Existing but unverified |
| 20 Automation | Automation model, Automations page, BpmStudio, Bpm* | Existing but unverified |
| 21 Analytics | Analytics, Reports, Insights, ExecutiveDashboard, KpiTracker | Existing but unverified |
| 22 Support | CRM tickets/KB only | Partial inside CRM |
| 23 Marketing | CRM campaigns only | Partial |
| 24 Time/resources | TimeTracking, TimeLog, WorkSession | Existing but incomplete |
| 25 Contracts/e-sign | CRM contracts + acceptance link | Partial |
| 26 Calendar | Calendar page, UmaCalendar, Google Calendar | Existing but unverified |
| 27-29, 31-39 | none found (forms, whiteboard, assets, LMS, POS, mfg, field service, planning partly via ScenarioPlanning/RoiEngine, low-code partly via CustomFields) | Missing / partial |
| 30 Goals | Goals, KpiTracker, SubGoal | Existing but unverified |
| 40 Security | see audit | Existing but unverified |
| 41 Smart setup | WorkspaceSetup | Existing, depth unknown |
| 46/47 Mobile/i18n | mobile/ Expo app, MOBILE_OFFLINE.md, i18next | Existing but unverified |
| 49 Integrations | integration package (33 classes), Integrations page | Existing but unverified |
| 50 SaaS admin | AdminCenter, Licensing, WhiteLabel, feature flags, status page docs | Existing but unverified |
