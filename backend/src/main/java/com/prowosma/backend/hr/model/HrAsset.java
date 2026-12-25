package com.prowosma.backend.hr.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A company item (laptop, phone, access card) that can be handed to a person and must come back when they leave. */
@Data
@Document("hr_assets")
public class HrAsset {
    @Id private String id;
    private String organizationId;
    /** Unique within the workspace, for example LT-0042. Stored upper case. */
    private String tag;
    private String name;
    /** LAPTOP, PHONE, ACCESS, VEHICLE or OTHER. */
    private String category;
    private String notes;
    /** AVAILABLE, ISSUED or RETIRED. */
    private String status = "AVAILABLE";
    private String holderEmployeeId;
    private String issuedOn;
    private List<Entry> log = new ArrayList<>();
    private String createdBy;
    private Instant createdAt;

    @Data
    public static class Entry {
        private String action;     // ISSUED, RETURNED, RETIRED
        private String employeeId;
        private String on;
        private String by;
        private String note;
    }
}
