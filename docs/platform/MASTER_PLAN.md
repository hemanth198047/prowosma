# Master Plan
Authoritative scope: MASTER_REQUIREMENTS.md (58 parts; index in MASTER_REQUIREMENTS_INDEX.md).
Phase sequence: MASTER_REQUIREMENTS.md PART 54 (Phase 01–40). Phases order work; they do not reduce scope.

| Phase | Focus | Status |
|---|---|---|
| 01 | Repository audit, feature research, gap analysis | IN_PROGRESS (setup done; audit docs pending) |
| 02 | Shared architecture / data model foundation | NOT_STARTED |
| 03 | Auth, permissions, tenant isolation, security | NOT_STARTED (existing assets to verify) |
| 04 | Design system, navigation, components | NOT_STARTED |
| 05 | Project/task management completion | NOT_STARTED (substantial existing code) |
| 06 | CRM completion | CRM code merged into this branch; audit/verify against Part 8 pending |
| 07–08 | Accounting (Part 9): ledger, journals, periods, receivables, payables, notes, tax, reconciliation, scheduled reversals, reports | IMPLEMENTED_UNVERIFIED for ACC-001..010, 013..019; ACC-011 multi-currency PARTIALLY_IMPLEMENTED (journals, invoices, bills, receipts, payments); ACC-012, ACC-020 partial |
| 09 | HR (Part 10) | IN_PROGRESS: core slice (HR-001..008) IMPLEMENTED_UNVERIFIED; leave, onboarding, self-service requests and the rest NOT_STARTED |
| 10–40 | Per PART 54 | NOT_STARTED |

Rule: build complete vertical slices (DB → API → UI → permissions → tests), not frontend skeletons.
