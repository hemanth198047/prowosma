# Prowosma CRM: feature coverage

Status words: **Implemented and verified** · **Implemented, verification pending** · **Requires external credentials** · **Blocked by identified dependency** · **Not implemented**. "Verified" means automated tests passed in the authoring sandbox (no live MongoDB, Spring context, browser or provider). Detail and evidence per row are in `CRM_IMPLEMENTATION_STATUS.md`; test counts are in `CRM_TEST_RESULTS.md`.

| Area | Feature | Status |
|---|---|---|
| Foundation | Workspace isolation, role matrix, owner scope, audit trail, optimistic locking, feature switch | Implemented and verified (store mocked) |
| Foundation | Mongo models and indexes | Implemented, verification pending |
| Sales | Companies, contacts, duplicate warning on create | Implemented, verification pending (UI verified) |
| Sales | Leads: scoring with reasons, assign, status, convert to contact/company/deal | Implemented, verification pending (UI verified) |
| Sales | Deals: pipelines, stage rules, history, board, weighted values, win/lose | Implemented, verification pending (UI verified) |
| Sales | Activities and timeline on any record | Implemented, verification pending (UI verified) |
| Sales | Products, quotes with server-side pricing and discount approval, contracts, renewal deals | Implemented, verification pending (UI verified) |
| Sales | Sales targets and attainment | Implemented, verification pending (UI verified) |
| Sales | Price books, multi-level approvals, e-signature, PDF quotes | Not implemented |
| Marketing | Campaigns with lead attribution and performance | Implemented, verification pending (UI verified) |
| Marketing | Segments, forms, landing pages, journeys, sending e-mail | Not implemented (sending would also require external credentials) |
| Service | Tickets with SLA targets, comments, status flow; knowledge base | Implemented, verification pending (UI verified) |
| Service | Business-hours SLA, escalations, customer portal, e-mail-to-case | Not implemented |
| Success | Account health from tickets, contact and contracts | Implemented, verification pending (UI verified) |
| Success | Success plans, surveys, playbooks | Not implemented |
| Automation | Rules on lead/deal/ticket events: follow-up, tag, assign; run log | Implemented, verification pending (UI verified) |
| Automation | Scheduled triggers, e-mail actions, approval engine | Not implemented |
| Reports | Pipeline, forecast, win/loss, lead sources, tickets, renewals | Implemented, verification pending (UI verified) |
| Reports | Report tables with filters, CSV export, saved reports | Implemented, verification pending (UI verified) |
| Reports | Scheduled delivery, PDF export, dashboard builder | Not implemented |
| Data | Custom fields on companies, contacts, leads, deals | Implemented, verification pending (UI verified) |
| Data | CSV import (check, then confirm) and export | Implemented, verification pending (UI verified) |
| Data | Duplicate finder and merge for companies and contacts | Implemented, verification pending (UI verified) |
| Data | Merge for leads and open deals | Implemented, verification pending (UI verified) |
| AI | Deal brief and lead first-email draft (drafts only) | Implemented, verification pending (provider mocked, UI verified) |
| AI | Any AI action that changes or sends something | Not implemented (by decision D15) |
| Integrations | Signed outbound webhooks with delivery log | Implemented, verification pending (sender mocked, UI verified) |
| Integrations | Sending quotes and ticket replies through the app's e-mail service | Implemented, verification pending (gateway mocked, UI verified); needs mail set up |
| Integrations | Calendar file and accounting CSV (manual import) | Implemented, verification pending (UI verified) |
| Integrations | Quote acceptance link (not a certified e-signature) | Implemented, verification pending (UI verified) |
| Integrations | Add planned follow-ups to Google Calendar (reuses the Meeting Assistant's Google connection) | Implemented, verification pending (Google mocked, UI verified) |
| Integrations | Outlook calendar, accounting systems, telephony, e-signature providers | Requires external credentials; not built |
| Commercial | Price books | Implemented, verification pending (UI verified) |
| Organisation | Territories with round-robin lead assignment, partners with performance | Implemented, verification pending (UI verified) |
