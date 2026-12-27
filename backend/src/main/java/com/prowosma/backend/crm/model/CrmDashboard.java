package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** A board of saved reports, in the order chosen. Private to its creator unless shared. Each viewer sees every widget run with their own access. */
@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_dashboards")
public class CrmDashboard extends CrmBase {
    private String name;
    private boolean shared;
    /** Each widget: reportId (a saved report the person can open), view (TABLE or BAR) and an optional title. */
    private List<Map<String, String>> widgets = new ArrayList<>();
}
