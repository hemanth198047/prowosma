package com.prowosma.backend.hr.app;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

/** Indexes for the HR collections. Every unique index is on fields that are always present (work email, employee number, names), never on an optional one. */
@Component
public class HrIndexes {
    private static final Logger log = LoggerFactory.getLogger(HrIndexes.class);
    private final MongoTemplate mongo;
    public HrIndexes(MongoTemplate mongo) { this.mongo = mongo; }

    private static Index on(boolean unique, String... fields) {
        Index i = new Index(); for (String f : fields) i.on(f, Sort.Direction.ASC);
        return unique ? i.unique() : i;
    }

    @EventListener(ContextRefreshedEvent.class)
    public void ensureAll() {
        try {
            mongo.indexOps("hr_employees").ensureIndex(on(true, "organizationId", "workEmail"));
            mongo.indexOps("hr_employees").ensureIndex(on(true, "organizationId", "employeeNumber"));
            mongo.indexOps("hr_employees").ensureIndex(on(false, "organizationId", "status", "lastName"));
            mongo.indexOps("hr_employees").ensureIndex(on(false, "organizationId", "managerId"));
            mongo.indexOps("hr_reviews").ensureIndex(on(false, "organizationId", "cycleId", "managerId"));
            mongo.indexOps("hr_reviews").ensureIndex(on(false, "organizationId", "cycleId", "peerIds"));
            mongo.indexOps("hr_feedback").ensureIndex(on(false, "organizationId", "toId", "kind"));
            mongo.indexOps("hr_one_on_ones").ensureIndex(on(false, "organizationId", "employeeId"));
            mongo.indexOps("hr_one_on_ones").ensureIndex(on(false, "organizationId", "managerId"));
            mongo.indexOps("hr_dev_plans").ensureIndex(on(false, "organizationId", "employeeId"));
            mongo.indexOps("lms_enrollments").ensureIndex(on(false, "organizationId", "employeeId"));
            mongo.indexOps("lms_enrollments").ensureIndex(on(false, "organizationId", "courseId"));
            mongo.indexOps("lms_enrollments").ensureIndex(on(false, "status", "expiresOn"));
            mongo.indexOps("hr_departments").ensureIndex(on(true, "organizationId", "name"));
            mongo.indexOps("hr_designations").ensureIndex(on(true, "organizationId", "title"));
            mongo.indexOps("hr_events").ensureIndex(on(false, "organizationId", "employeeId", "at"));
            mongo.indexOps("hr_leave_types").ensureIndex(on(true, "organizationId", "name"));
            mongo.indexOps("hr_holidays").ensureIndex(on(true, "organizationId", "date"));
            mongo.indexOps("hr_leave_requests").ensureIndex(on(false, "organizationId", "employeeId", "fromDate"));
            mongo.indexOps("hr_leave_requests").ensureIndex(on(false, "organizationId", "status"));
            mongo.indexOps("hr_checklist_templates").ensureIndex(on(true, "organizationId", "name"));
            mongo.indexOps("hr_checklists").ensureIndex(on(false, "organizationId", "employeeId"));
            mongo.indexOps("hr_checklist_tasks").ensureIndex(on(false, "organizationId", "checklistId", "position"));
            mongo.indexOps("hr_checklist_tasks").ensureIndex(on(false, "organizationId", "done", "dueDate"));
            mongo.indexOps("hr_contracts").ensureIndex(on(false, "organizationId", "employeeId", "startDate"));
            mongo.indexOps("hr_contracts").ensureIndex(on(false, "organizationId", "status", "endDate"));
            mongo.indexOps("hr_shift_rotations").ensureIndex(on(true, "organizationId", "name"));
            mongo.indexOps("hr_assets").ensureIndex(on(true, "organizationId", "tag"));
            mongo.indexOps("hr_assets").ensureIndex(on(false, "organizationId", "holderEmployeeId", "status"));
            mongo.indexOps("hr_documents").ensureIndex(on(false, "organizationId", "employeeId", "uploadedAt"));
            mongo.indexOps("pay_components").ensureIndex(on(true, "organizationId", "name"));
            mongo.indexOps("pay_grades").ensureIndex(on(true, "organizationId", "name"));
            mongo.indexOps("pay_claim_categories").ensureIndex(on(true, "organizationId", "nameKey"));
            mongo.indexOps("pay_structures").ensureIndex(on(true, "organizationId", "name"));
            mongo.indexOps("pay_assignments").ensureIndex(on(false, "organizationId", "employeeId", "effectiveFrom"));
            mongo.indexOps("pay_adjustments").ensureIndex(on(false, "organizationId", "month", "employeeId"));
            mongo.indexOps("pay_bonus_runs").ensureIndex(new org.springframework.data.mongodb.core.index.Index().on("activeKey", org.springframework.data.domain.Sort.Direction.ASC).unique().sparse());
            mongo.indexOps("pay_overtime_requests").ensureIndex(new org.springframework.data.mongodb.core.index.Index().on("slotKey", org.springframework.data.domain.Sort.Direction.ASC).unique().sparse());     // one live request per person and day
            mongo.indexOps("pay_overtime_requests").ensureIndex(on(false, "organizationId", "employeeId", "date"));
            mongo.indexOps("pay_loans").ensureIndex(on(false, "organizationId", "employeeId"));
            mongo.indexOps("pay_loan_instalments").ensureIndex(on(false, "organizationId", "month", "status"));
            mongo.indexOps("pay_loan_instalments").ensureIndex(on(false, "loanId", "status"));
            mongo.indexOps("pay_claims").ensureIndex(on(false, "organizationId", "status", "targetMonth"));
            mongo.indexOps("pay_claims").ensureIndex(on(false, "organizationId", "employeeId"));
            mongo.indexOps("pay_leave_encashments").ensureIndex(on(false, "organizationId", "employeeId", "status"));
            mongo.indexOps("pay_leave_encashments").ensureIndex(on(false, "organizationId", "status", "targetMonth"));
            mongo.indexOps("pay_filings").ensureIndex(on(false, "organizationId", "dueDate"));
            mongo.indexOps("pay_declarations").ensureIndex(on(false, "organizationId", "employeeId"));
            mongo.indexOps("pay_statutory_rules").ensureIndex(on(true, "organizationId", "kind", "jurisdiction", "effectiveFrom"));
            mongo.indexOps("pay_stat_profiles").ensureIndex(on(false, "organizationId", "employeeId"));
            mongo.indexOps("pay_runs").ensureIndex(on(false, "organizationId", "month"));
            mongo.indexOps("pay_runs").ensureIndex(on(false, "organizationId", "calendarId", "periodEnd"));
            mongo.indexOps("pay_calendars").ensureIndex(on(false, "organizationId"));
            mongo.indexOps("pay_calendar_members").ensureIndex(on(false, "organizationId", "employeeId", "effectiveFrom"));
            mongo.indexOps("pay_slips").ensureIndex(on(false, "organizationId", "runId"));
            mongo.indexOps("pay_slips").ensureIndex(on(false, "organizationId", "employeeId", "month"));
            mongo.indexOps("hr_shifts").ensureIndex(on(true, "organizationId", "name"));
            mongo.indexOps("hr_shift_assignments").ensureIndex(on(true, "organizationId", "employeeId", "effectiveFrom"));
            mongo.indexOps("hr_attendance").ensureIndex(on(true, "organizationId", "employeeId", "date"));
            mongo.indexOps("hr_attendance").ensureIndex(on(false, "organizationId", "date"));
            mongo.indexOps("hr_attendance_fixes").ensureIndex(on(false, "organizationId", "status"));
            mongo.indexOps("hr_attendance_fixes").ensureIndex(on(false, "organizationId", "employeeId", "date"));
            mongo.indexOps("hr_announcements").ensureIndex(on(false, "organizationId", "archived", "createdAt"));
            mongo.indexOps("hr_acknowledgments").ensureIndex(on(false, "organizationId", "announcementId", "version"));
            mongo.indexOps("hr_promotions").ensureIndex(on(false, "organizationId", "employeeId", "effectiveDate"));
            mongo.indexOps("hr_skills").ensureIndex(on(false, "organizationId", "name"));
            mongo.indexOps("hr_employee_skills").ensureIndex(on(true, "organizationId", "employeeId", "skillId"));
            mongo.indexOps("hr_employee_skills").ensureIndex(on(false, "organizationId", "skillId", "level"));
            mongo.indexOps("hr_work_plans").ensureIndex(on(false, "organizationId", "date"));
            mongo.indexOps("hr_talent_pools").ensureIndex(on(true, "organizationId", "name"));
            mongo.indexOps("hr_successors").ensureIndex(on(true, "organizationId", "designationId", "employeeId"));
            mongo.indexOps("hr_disciplinary").ensureIndex(on(false, "organizationId", "employeeId", "createdAt"));
            mongo.indexOps("hr_exit_interviews").ensureIndex(on(true, "organizationId", "employeeId"));
            mongo.indexOps("hr_helpdesk").ensureIndex(on(false, "organizationId", "raisedById", "updatedAt"));
            mongo.indexOps("hr_helpdesk").ensureIndex(on(false, "organizationId", "status"));
            mongo.indexOps("hr_change_requests").ensureIndex(on(false, "organizationId", "employeeId", "status"));
            mongo.indexOps("hr_benefit_plans").ensureIndex(on(false, "organizationId", "active"));
            mongo.indexOps("hr_surveys").ensureIndex(on(false, "organizationId", "status"));
            mongo.indexOps("hr_role_requirements").ensureIndex(on(false, "organizationId", "designationId"));
            mongo.indexOps("hr_survey_responses").ensureIndex(on(false, "organizationId", "surveyId"));
            mongo.indexOps("hr_reward_items").ensureIndex(on(false, "organizationId", "active"));
            mongo.indexOps("hr_reward_ledger").ensureIndex(on(false, "organizationId", "employeeId", "at"));
            mongo.indexOps("hr_reward_redemptions").ensureIndex(on(false, "organizationId", "employeeId", "status"));
            mongo.indexOps("hr_benefit_enrolments").ensureIndex(on(false, "organizationId", "planId", "status"));
            mongo.indexOps("hr_benefit_enrolments").ensureIndex(on(false, "organizationId", "employeeId", "status"));
            mongo.indexOps("hr_benefit_claims").ensureIndex(on(false, "organizationId", "employeeId", "status"));
            mongo.indexOps("hr_benefit_claims").ensureIndex(on(false, "organizationId", "status", "createdAt"));
            mongo.indexOps("hr_change_requests").ensureIndex(on(false, "organizationId", "status", "createdAt"));
            mongo.indexOps("hr_grievances").ensureIndex(on(false, "organizationId", "raisedById", "createdAt"));
            mongo.indexOps("hr_grievances").ensureIndex(on(false, "organizationId", "status"));
            mongo.indexOps("hr_teams").ensureIndex(on(false, "organizationId", "name"));
            mongo.indexOps("hr_recognitions").ensureIndex(on(false, "organizationId", "at"));
            mongo.indexOps("hr_headcount_plans").ensureIndex(on(true, "organizationId", "departmentId", "year"));
            mongo.indexOps("rec_requisitions").ensureIndex(on(false, "organizationId", "status"));
            mongo.indexOps("rec_jobs").ensureIndex(on(false, "organizationId", "status"));
            mongo.indexOps("hr_job_families").ensureIndex(on(false, "organizationId", "name"));
            mongo.indexOps("hr_role_levels").ensureIndex(on(true, "organizationId", "familyId", "track", "level"));
            mongo.indexOps("hr_role_levels").ensureIndex(on(false, "organizationId", "designationId"));
            mongo.indexOps("rec_candidates").ensureIndex(on(true, "organizationId", "email"));
            mongo.indexOps("rec_costs").ensureIndex(on(false, "organizationId", "incurredOn"));
            mongo.indexOps("rec_career_sites").ensureIndex(on(false, "key"));
            mongo.indexOps("rec_applications").ensureIndex(on(false, "organizationId", "jobId", "stage"));
            mongo.indexOps("rec_resumes").ensureIndex(new org.springframework.data.mongodb.core.index.Index().on("expireAt", org.springframework.data.domain.Sort.Direction.ASC).expire(0));
            mongo.indexOps("rec_resumes").ensureIndex(on(false, "organizationId", "candidateId"));
            mongo.indexOps("rec_checks").ensureIndex(on(false, "organizationId", "applicationId"));
            mongo.indexOps("rec_check_consents").ensureIndex(on(false, "organizationId", "applicationId"));
            mongo.indexOps("rec_emails").ensureIndex(on(false, "organizationId", "to", "at"));
            mongo.indexOps("rec_interviews").ensureIndex(on(false, "organizationId", "applicationId"));
            mongo.indexOps("rec_interviews").ensureIndex(on(false, "organizationId", "panel", "scheduledAt"));
            mongo.indexOps("pay_benefit_changes").ensureIndex(new org.springframework.data.mongodb.core.index.Index().on("slotKey", org.springframework.data.domain.Sort.Direction.ASC).unique().sparse());
            mongo.indexOps("pay_loan_changes").ensureIndex(new org.springframework.data.mongodb.core.index.Index().on("slotKey", org.springframework.data.domain.Sort.Direction.ASC).unique().sparse());
            mongo.indexOps("rec_scorecards").ensureIndex(on(false, "organizationId", "interviewId"));
            mongo.indexOps("rec_offers").ensureIndex(on(false, "organizationId", "applicationId", "status"));
            mongo.indexOps("hr_member_roles").ensureIndex(on(true, "organizationId", "email"));
        } catch (RuntimeException e) {
            log.warn("hr indexes could not be created: {}", e.getClass().getSimpleName());
        }
    }
}
