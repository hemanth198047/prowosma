package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.ArrayList;
import java.util.List;

/** A reusable onboarding or offboarding task list. Starting one copies its items, so later edits never change checklists already started. */
@Data
@Document("hr_checklist_templates")
public class HrChecklistTemplate {
    @Id private String id;
    private String organizationId;
    private String name;
    /** ONBOARDING or OFFBOARDING. */
    private String kind;
    private boolean active = true;
    private List<Item> items = new ArrayList<>();

    @Data
    public static class Item {
        private String title;
        /** Who does it: HR, MANAGER or EMPLOYEE. */
        private String assignee;
        /** Days after the start date that it is due. */
        private int dueAfterDays;
    }
}
