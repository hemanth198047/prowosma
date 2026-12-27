package com.prowosma.backend.bi;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** A board of metrics in the order chosen. Private to its maker unless shared. Whoever opens it sees only the metrics their own access allows. */
@Data
@Document("bi_dashboards")
public class BiDashboard {
    @Id private String id;
    private String organizationId;
    private String ownerEmail;
    private String name;
    private boolean shared;
    /** Each widget: metric (a metric key), view (CARD, TREND or GAUGE) and an optional title. */
    private List<Map<String, String>> widgets = new ArrayList<>();
    private Instant createdAt;
    private Instant updatedAt;
}
