# Decisions
- D-001 (2026-12-17): Project memory lives in docs/platform; CLAUDE.md at repo root references it. Work on branch `setup/project-memory`.
- D-002: Actual database is MongoDB, not PostgreSQL; frontend is JS not TS. Respect existing stack (Part 3/4). Accounting integrity (BigDecimal/Decimal128, atomic posting) requires a design review: MongoDB multi-document transactions need a replica set. To be decided before Phase 07.
- D-004 (2026-12-17): feature/prowosma-crm merged (no-ff, no conflicts) into setup/project-memory at your request. CRM keeps its own docs in backend/docs/crm; platform docs reference them rather than duplicating.
- D-005: Local dev runs standalone mongod (start-all.sh), no replica set. Ledger design for Part 9 must either require a single-node replica set in dev (reversible config change to start-all) or avoid multi-document transactions. Decide before Phase 07.
- D-003: A copy of MASTER_REQUIREMENTS.md already existed at backend/docs/platform/ (byte-identical after normalising CRLF to LF). Left untouched; docs/platform/ is authoritative.
