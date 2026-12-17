# Database Overview
- Engine: MongoDB via Spring Data (no SQL migrations). Schema evolution through startup migrations: `migration/M001BackfillWorkspaceDataRegion`, `M002BackfillOwnerTeamMembers` run by `MigrationRunner`.
- Index management: `config/MongoIndexConfig`, `MeetingAssistantIndexConfig`; CRM models declare their own indexes (never created against a live MongoDB per CRM docs).
- Document classes: 93 `@Document` annotations across `model` and `crm`. Core: User, Workspace, WorkspaceConfig, Project, Task, Sprint, Epic, Goal, Meeting*, Doc, Channel, TimeLog, Automation, Bpm*, Integration, Webhook, ApiKey, Subscription, Invoice (platform billing), ActivityLog.
- Tenancy: workspace-scoped documents; optional per-region routing (backend/docs/DATA_RESIDENCY.md, ADR-0002).
- Transactions: none used (see audit). Money fields in CRM use its own money type (CrmCoreTest); ledger-grade Decimal128 handling not yet designed.
- Backup/DR: backend/DISASTER_RECOVERY.md, docs/RUNBOOKS.md.
