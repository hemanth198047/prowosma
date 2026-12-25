package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.LinkedHashMap;
import java.util.Map;

/** How many hours HR has to give a first reply, by ticket category. One document per workspace; a category left out has no target. */
@Data
@Document("hr_helpdesk_sla")
public class HrHelpdeskSla {
    @Id private String id;
    private Map<String, Integer> hoursByCategory = new LinkedHashMap<>();
}
