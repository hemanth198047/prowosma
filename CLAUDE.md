# PROWOSMA — PERMANENT PROJECT INSTRUCTIONS

## Master Requirements

The authoritative product requirements are maintained in:

docs/platform/MASTER_REQUIREMENTS.md

Every development session must respect these requirements.
Section index (line ranges per Part): docs/platform/MASTER_REQUIREMENTS_INDEX.md

Before starting any development task:

1. Read docs/platform/RESUME.md if available.
2. Read docs/platform/CURRENT_PHASE.md if available.
3. Read docs/platform/IMPLEMENTATION_STATUS.md if available.
4. Identify the current development module.
5. Read the relevant sections of MASTER_REQUIREMENTS.md.
6. Read the relevant module-specific feature inventory.
7. Inspect existing implementation before modifying code.
8. Continue from the first unfinished applicable requirement.

## Development Rules

- Preserve existing working functionality.
- Preserve existing user data.
- Never silently reduce the master requirements.
- Never mark incomplete features as completed.
- Never create fake functionality.
- Implement database, backend, frontend, permissions,
  integration and automated tests where applicable.
- Continue implementation automatically within the
  authorized scope.
- Do not repeatedly ask for confirmation.
- Follow existing architecture and coding standards.
- Maintain enterprise-grade security and tenant isolation.
- Maintain premium, professional UI quality.

## Token Optimization

- Do not repeatedly read the entire master requirements file.
- Read only the relevant sections for the current task.
- Do not repeatedly analyze the entire repository.
- Maintain a codebase index.
- Reuse previous implementation decisions.
- Avoid regenerating completed working code.
- Avoid repeating previously completed research.
- Keep progress summaries concise.

## Persistent Project Memory

Maintain the following files:

docs/platform/MASTER_REQUIREMENTS.md
docs/platform/MASTER_FEATURE_INVENTORY.json
docs/platform/MASTER_PLAN.md
docs/platform/CURRENT_PHASE.md
docs/platform/IMPLEMENTATION_STATUS.md
docs/platform/COMPLETED_FEATURES.md
docs/platform/PENDING_FEATURES.md
docs/platform/BLOCKED_FEATURES.md
docs/platform/ARCHITECTURE.md
docs/platform/DECISIONS.md
docs/platform/CODEBASE_INDEX.md
docs/platform/KNOWN_ISSUES.md
docs/platform/TEST_STATUS.md
docs/platform/RESUME.md

## Mandatory Checkpoint

Before ending every substantial development session,
update RESUME.md with:

- Current development phase
- Current module
- Completed features
- Pending features
- Last completed feature ID
- Next feature ID
- Files modified
- Database changes
- Tests executed
- Test results
- Outstanding defects
- Important decisions
- Immediate next development task

When the user says "Continue", resume development using
these files without requiring the original master prompt
to be provided again.
