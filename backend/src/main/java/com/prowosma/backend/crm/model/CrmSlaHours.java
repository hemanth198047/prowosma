package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.ArrayList;
import java.util.List;

/** The workspace's support hours. When enabled, ticket response and resolution targets only count time inside these hours. The id is the workspace id. */
@Data
@Document("crm_sla_hours")
public class CrmSlaHours {
    @Id private String id;
    private boolean enabled;
    /** HH:mm in the time zone below. */
    private String startTime = "09:00";
    private String endTime = "17:00";
    /** ISO day numbers, 1 = Monday to 7 = Sunday. */
    private List<Integer> workdays = new ArrayList<>(List.of(1, 2, 3, 4, 5));
    private String timezone = "UTC";
    private String updatedBy;
}
