package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A journal entry being prepared. It changes nothing in the books until someone else approves it and it is posted as a normal entry. */
@Data
@Document("acc_drafts")
public class AccDraft {
    @Id private String id;
    private String organizationId;
    private String date;
    private String memo;
    private String reference;
    private List<Line> lines = new ArrayList<>();
    /** DRAFT, SUBMITTED, REJECTED or POSTED. */
    private String status = "DRAFT";
    private String createdBy;
    private String submittedBy;
    private Instant submittedAt;
    private String reviewedBy;
    private Instant reviewedAt;
    private String rejectReason;
    private String postedEntryId;
    private String postedLabel;
    private Instant createdAt;
    private Instant updatedAt;
    @Version private Long version;

    @Data
    public static class Line {
        private String accountId;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal debit = BigDecimal.ZERO;
        @Field(targetType = FieldType.DECIMAL128) private BigDecimal credit = BigDecimal.ZERO;
        private String description;
    }
}
