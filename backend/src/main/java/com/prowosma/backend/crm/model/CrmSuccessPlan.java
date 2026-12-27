package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** A customer success plan for one company: a goal, a target date and the steps to get there. */
@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_success_plans")
public class CrmSuccessPlan extends CrmBase {
    private String companyId;
    private String title;
    private String goal;
    private LocalDate targetDate;
    /** ACTIVE | DONE | CANCELLED */
    private String status = "ACTIVE";
    /** The playbook this plan was started from, if any. */
    private String playbook;
    private List<Step> steps = new ArrayList<>();

    @Data
    public static class Step {
        private String id;
        private String text;
        private LocalDate dueDate;
        private boolean done;
        private String doneBy;
        /** Optional action the system takes by itself when the step comes due: FOLLOW_UP (a planned task for the company owner) or EMAIL_OWNER. */
        private String auto;
        /** When that action ran; it runs once. */
        private java.time.Instant autoRanAt;
        /** What came of it: DONE, or SKIPPED/FAILED with the reason. */
        private String autoResult;
    }
}
