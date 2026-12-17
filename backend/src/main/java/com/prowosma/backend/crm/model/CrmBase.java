package com.prowosma.backend.crm.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What every CRM record has. {@code organizationId} is set by the server from the signed-in workspace and is never read from a request.
 * {@code version} is the optimistic-lock counter: an update that carries an old version is refused instead of overwriting someone else's change.
 */
@Data
public abstract class CrmBase {
    @Id private String id;
    private String organizationId;
    /** Lower-case email of the person who owns the record. */
    private String ownerEmail;
    private String createdBy;
    private String updatedBy;
    private Instant createdAt;
    private Instant updatedAt;
    private boolean archived;
    private Instant archivedAt;
    /** Set when this record was merged into another; the record stays (archived) so old links and the audit trail still make sense. */
    private String mergedInto;
    @Version private Long version;
    private List<String> tags = new ArrayList<>();
    private Map<String, Object> customFields = new LinkedHashMap<>();
}
