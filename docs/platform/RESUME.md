# RESUME (checkpoint 2026-12-23, after B17)
Phase: batch build, code only. Just finished B13-B17: AI governance (aigov), service desk extras, marketing tools, contract documents and signing, performance (hr/perf) and learning (hr/learn). Next: B18 expenses and travel (Part 37), assets and IT service (Part 29).
Last feature IDs: AI-010, SUP-010, MKT-010, CTR-010, PRF-010, LMS-010. Next: B18.
New collections: ai_limits, ai_usage, ai_feedback, crm_canned, crm_desk_config, crm_suppressions, crm_mkt_lists, crm_lead_forms, crm_mkt_secret, crm_clauses, crm_contract_templates, crm_contract_docs, hr_review_cycles, hr_reviews, hr_feedback, hr_one_on_ones, hr_dev_plans, hr_role_competencies, hr_succession, lms_courses, lms_paths, lms_enrollments. New fields on crm_tickets (parent, group, escalation, csat) and crm_leads (consent).
New open routes (no login): /api/public/crm/desk/**, /api/public/crm/mkt/**, /api/public/crm/contract-sign/**.
Existing code changed: ConfiguredLlmClient (optional governance hook), CrmServiceDesk (routing and child-ticket guard), CrmLeads (consent copied to the contact on convert), CrmIndexes, HrIndexes, OpsAdvice, App.jsx, CrmLayout, HrLayout, AIAssistant.jsx (thumbs), AdminCenter (flag aigov), navConfig.
Tests: none run for B1-B17. Compile, vite build and the nav config test (14) pass. The app was never started, so Spring wiring (for example the lazy CrmDeskPlus and the optional AiGovernance field) is unverified at runtime.
Defects: KI-043 to KI-063. No PR to main until all features are done. B2 statutory waits for 'start statutory'.
Immediate task: B18.
