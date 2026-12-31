package com.prowosma.backend.files;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A request for named people to approve a particular version of a file, or to formally accept it. Tied to that version's SHA-256, so a changed file is a new request. */
@Data
@Document("file_approvals")
public class FileApproval {
    @Id private String id;
    private String organizationId;
    private String fileId;
    private String fileName;
    private int versionNumber;
    private String sha256;
    /** APPROVAL or ACCEPTANCE. */
    private String kind;
    private String title;
    private String message;
    private String dueOn;
    private String requestedBy;
    private Instant requestedAt;
    /** OPEN, APPROVED, REJECTED, ACCEPTED, DECLINED, CANCELLED or SUPERSEDED (a newer version of the file was added). */
    private String status = "OPEN";
    private Instant closedAt;
    private List<Resp> responders = new ArrayList<>();

    @Data
    public static class Resp {
        private String email;
        /** PENDING, APPROVED, REJECTED, ACCEPTED or DECLINED. */
        private String decision = "PENDING";
        private Instant at;
        private String comment;
        /** For an acceptance: the name the person typed. */
        private String typedName;
        /** For an acceptance: the exact statement the person agreed to. */
        private String statement;
    }
}
