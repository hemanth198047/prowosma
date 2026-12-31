package com.prowosma.backend.crm.support;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.prowosma.backend.crm.model.CrmBase;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.*;

/** SUP-010 records: portal people and sessions, service catalog, incident / problem / change records, live chats, inbound mail bookkeeping. */
public final class SupportModels {
    private SupportModels() {}

    /** One per workspace (id = workspace id). Nothing here is a credential: the mailbox is only an address, and the connector that would read it is separate. */
    @Data @Document(collection = "crm_support_config")
    public static class Config {
        @Id private String id;
        private boolean portalEnabled;
        private String portalKey;
        private boolean chatEnabled;
        /** The bot is off unless the workspace turns it on, and each visitor must also choose it. */
        private boolean chatbotEnabled;
        private String mailboxAddress;
        private String mailboxProvider;
        private boolean inboundEnabled;
        private String inboundKey;
        @JsonIgnore private String inboundSecretHash;
        private List<String> allowedSendAs = new ArrayList<>();
        private List<String> changeApprovers = new ArrayList<>();
        private int highRiskApprovalsRequired = 2;
        private String updatedBy;
    }

    @Data @Document(collection = "crm_portal_users")
    public static class PortalUser {
        @Id private String id;
        private String organizationId;
        private String contactId;
        private String email;
        @JsonIgnore private String passwordHash;
        /** INVITED | ACTIVE | DISABLED */
        private String status = "INVITED";
        @JsonIgnore private String inviteHash;
        private Instant inviteExpiresAt;
        private int failedLogins;
        private Instant lockedUntil;
        private Instant lastLoginAt;
        private Instant createdAt;
    }

    /** The id is the SHA-256 of the session token; the token itself is never stored. */
    @Data @Document(collection = "crm_portal_sessions")
    public static class Session {
        @Id private String id;
        private String organizationId;
        private String portalUserId;
        private Instant expiresAt;
    }

    @Data @EqualsAndHashCode(callSuper = true) @Document(collection = "crm_catalog_items")
    public static class CatalogItem extends CrmBase {
        private String name;
        private String description;
        private String category;
        private String defaultPriority = "MEDIUM";
        /** ACTIVE | RETIRED */
        private String status = "ACTIVE";
        private List<Field> fields = new ArrayList<>();
    }

    @Data
    public static class Field {
        private String key;
        private String label;
        /** TEXT | NUMBER | CHOICE */
        private String type = "TEXT";
        private boolean required;
        private List<String> options = new ArrayList<>();
    }

    /** An incident, problem or change. */
    @Data @EqualsAndHashCode(callSuper = true) @Document(collection = "crm_itsm")
    public static class Itsm extends CrmBase {
        /** INCIDENT | PROBLEM | CHANGE */
        private String type;
        private String number;
        private String title;
        private String description;
        private String priority = "MEDIUM";
        private String status;
        private List<String> linkedTicketIds = new ArrayList<>();
        /** For an incident: the problem it belongs to. */
        private String problemId;
        private String resolution;
        private String rootCause;
        private String workaround;
        /** Change only. */
        private String risk = "LOW";
        private String plannedStart;
        private String plannedEnd;
        private String rollbackPlan;
        private String testPlan;
        private List<Approval> approvals = new ArrayList<>();
        private List<Step> history = new ArrayList<>();
    }

    @Data public static class Approval { private String email; private String decision; private String note; private Instant at; }
    @Data public static class Step { private String from; private String to; private String by; private Instant at; }

    @Data @Document(collection = "crm_chats")
    public static class Chat {
        @Id private String id;
        private String organizationId;
        private String portalUserId;
        private String contactId;
        private String name;
        private String email;
        /** BOT | WAITING | ACTIVE | CLOSED */
        private String status;
        private boolean botOptIn;
        private String agentEmail;
        private String ticketId;
        private List<Msg> messages = new ArrayList<>();
        private Instant createdAt;
        private Instant updatedAt;
    }

    @Data public static class Msg { private int n; private String from; private String author; private String body; private Instant at; }

    @Data @Document(collection = "crm_inbound_msgs")
    public static class Inbound {
        @Id private String id;
        private String organizationId;
        private String messageId;
        private String ticketId;
        private String result;
        private Instant at;
    }

    @Data @Document(collection = "crm_ticket_files")
    public static class TicketFile {
        @Id private String id;
        private String organizationId;
        private String ticketId;
        private String name;
        private String contentType;
        private long size;
        private String sha256;
        /** CLEAN | QUARANTINED (no scanner answered) */
        private String state;
        @JsonIgnore private byte[] data;
        private Instant at;
    }
}
