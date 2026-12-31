package com.prowosma.backend.automationx.vault;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** AUT-010: the credential vault and the list of outbound HTTP destinations an automation may call. */
public final class VaultModels {
    private VaultModels() {}

    /** A stored credential. The value is encrypted at rest, never returned by any endpoint, and never copied into rules, run logs or error messages. */
    @Data @Document(collection = "automation_secrets")
    public static class Secret {
        @Id private String id;
        private String organizationId;
        private String name;
        @JsonIgnore private String encryptedValue;
        /** Only these destinations may use the secret (a scoped reference). */
        private List<String> allowedDestinationIds = new ArrayList<>();
        private int version = 1;
        private Integer rotateEveryDays;
        private Instant rotatedAt;
        private Instant lastUsedAt;
        private String createdBy;
        private Instant createdAt;
    }

    /** An exact HTTPS host (and optional path prefix) the workspace's administrators have approved. Nothing else can be called. */
    @Data @Document(collection = "automation_destinations")
    public static class Destination {
        @Id private String id;
        private String organizationId;
        private String name;
        private String host;
        private int port = 443;
        private String pathPrefix = "/";
        private List<String> methods = new ArrayList<>(List.of("POST"));
        /** The stored secret sent with each call, if any, and how: BEARER (Authorization header) or HEADER (a named header). */
        private String secretId;
        private String authType;
        private String headerName;
        private boolean enabled = true;
        /** Set when the host was checked to resolve only to public addresses. Calls are refused until it is set. */
        private Instant verifiedAt;
        private long callsThisHour;
        private Instant windowStart;
        private String createdBy;
        private Instant createdAt;
    }
}
