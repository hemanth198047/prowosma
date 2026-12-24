# BLOCKED FEATURES

None recorded yet. Use feature IDs from MASTER_FEATURE_INVENTORY.json and cite evidence (tests run, commit).

## Statutory payroll items still blocked on official sources (2026-12-23)
State professional-tax slabs; income-tax slabs, rebate and cess for tax year 2026-27; Form 16 current format; EPFO treatment of September 2026. See KI-087.

## Batch 1 of the partial-row pass (2026-12-24): rows left PARTIAL and why
- CRM-009: certified e-signature needs a signature provider account; named approver chains are a design decision (who approves in which order) not yet made.
- CRM-011: sending e-mail to the people in a list is real outside communication and needs your explicit go-ahead plus a sending identity and consent rules. Behaviour-triggered journeys, A/B tests, template designer are unbuilt.
- CRM-013: customer portal sign-in and e-mail-to-case need an inbound mailbox with credentials.
- CRM-017: e-mail actions and a multi-step approval engine are unbuilt (e-mail actions to customers need the same go-ahead as CRM-011).
- CRM-020: PDF export of a report and a dashboard builder are unbuilt; sending a report to other people needs a recipient policy.
- CRM-026: AI actions that change data or send need an approval design first (CLAUDE.md Part 42: no unrestricted AI actions).
- ACC-011: per-party foreign statements, spreading one payment over several foreign invoices, voiding a foreign receipt on its own, and foreign-currency bank accounts are large accounting changes not yet built.
- ACC-012: per-account cash-flow classification override, stored period balances (KI-012) and PDF/XLSX export are unbuilt.

## Batch 2 (HR rows)
- HR-012: no approval workflow, future-dated changes or pay revision (pay revision needs payroll design and statutory sign-off). Stays PARTIAL.
- HR-014: competency frameworks and gap analysis not built; expiry list exists, no reminder sending. Stays PARTIAL.
- HR-016: no geo/device capture, rotating rosters, half-day rules or payroll hand-off of absences. Stays PARTIAL.
