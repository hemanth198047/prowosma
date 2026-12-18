package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Document("hr_checklist_tasks")
public class HrChecklistTask {
    @Id private String id;
    private String organizationId;
    private String checklistId;
    private String employeeId;
    private int position;
    private String title;
    private String assignee;
    private String dueDate;
    private boolean done;
    private String doneBy;
    private String doneAt;
    private String note;
}
