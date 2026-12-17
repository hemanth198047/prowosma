# Decisions
- D-001 (2026-12-17): Project memory lives in docs/platform; CLAUDE.md at repo root references it. Work on branch `setup/project-memory`.
- D-002: Actual database is MongoDB, not PostgreSQL; frontend is JS not TS. Respect existing stack (Part 3/4). Accounting integrity (BigDecimal/Decimal128, atomic posting) requires a design review: MongoDB multi-document transactions need a replica set. To be decided before Phase 07.
- D-003: A copy of MASTER_REQUIREMENTS.md already existed at backend/docs/platform/ (byte-identical after normalising CRLF to LF). Left untouched; docs/platform/ is authoritative.
