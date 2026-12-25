package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.Map;

/** One person's answers. In an anonymous survey employeeId is null and only the date is kept, so an answer can't be matched to a person by time. */
@Data
@Document("hr_survey_responses")
public class HrSurveyResponse {
    @Id private String id;
    private String organizationId;
    private String surveyId;
    private String employeeId;
    private String submittedOn;
    private Map<String, Object> answers;
}
