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
        /** Times when no change may be planned (year-end close, a launch week). Emergency changes may override, with a reason and the high-risk number of approvals. */
        private List<Freeze> freezeWindows = new ArrayList<>();
        /** Live chat opening hours; empty means always open. */
        private ChatHours chatHours;
        private String updatedBy;
    }

    @Data public static class Freeze { private String start; private String end; private String reason; }
    /** days 1 (Monday) to 7 (Sunday); from/to as HH:mm in the given time zone. */
    @Data public static class ChatHours { private List<Integer> days = new ArrayList<>(); private String from; private String to; private String zone; private String closedMessage; }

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
        @JsonIgnore private String resetHash;
        private Instant resetExpiresAt, resetSentAt;
        /** When on, this person also sees and answers the requests of colleagues at the same company. Off by default. */
        private boolean seeCompany;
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
        /** Free-text names or asset numbers of what the change touches (servers, systems, assets). Used for clash checks. */
        private List<String> affectedAssets = new ArrayList<>();
        /** An emergency change may be planned inside a freeze window, needs a reason, and always needs the high-risk number of approvals. */
        private boolean emergency;
        private String emergencyReason;
        /** Clashes found when it was submitted or scheduled (other changes on the same assets at overlapping times). */
        private List<String> conflicts = new ArrayList<>();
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
