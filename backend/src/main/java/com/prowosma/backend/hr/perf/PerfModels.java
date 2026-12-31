package com.prowosma.backend.hr.perf;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.*;

/** Documents for reviews, feedback, one-on-ones, plans, competencies and succession. All carry the workspace id. */
public final class PerfModels {
    private PerfModels() { }

    @Data @Document("hr_review_cycles")
    public static class Cycle {
        @Id private String id; private String organizationId; private String name; private String startDate; private String endDate;
        /** DRAFT | OPEN | CALIBRATION | CLOSED */
        private String status = "DRAFT";
        /** What people are judged on and how much each counts. Weights add to 100. Shown to everyone in the cycle. */
        private List<Criterion> criteria = new ArrayList<>();
        private String createdBy; private Instant createdAt;
    }
    @Data public static class Criterion { private String id; private String name; private String description; private int weight; }

    @Data @Document("hr_reviews")
    public static class Review {
        /** cycleId:employeeId, so a person has at most one review per cycle. */
        @Id private String id; private String organizationId; private String cycleId; private String employeeId; private String managerId;
        /** PENDING | SELF_DONE | MANAGER_DONE | CALIBRATED | SHARED | ACKNOWLEDGED */
        private String status = "PENDING";
        private Appraisal self; private Appraisal manager;
        private List<String> peerIds = new ArrayList<>();
        /** Goals (from the Goals module) the manager or HR linked to this review, at most 10. Linking records evidence; it never changes a rating. */
        private List<String> goalIds = new ArrayList<>();
        /** The rating a person decided on after calibration, 1 to 5. Never set by the system. */
        private Double finalRating; private String calibrationNote; private String calibratedBy; private Instant calibratedAt;
        private String employeeComment; private Instant acknowledgedAt;
        private Instant sharedAt; private Instant updatedAt;
    }
    @Data public static class Appraisal { private Map<String, Integer> ratings = new LinkedHashMap<>(); private Map<String, String> comments = new LinkedHashMap<>(); private String summary; private Double weighted; private Instant submittedAt; private String by; }

    @Data @Document("hr_feedback")
    public static class Feedback {
        @Id private String id; private String organizationId; private String fromId; private String toId;
        /** PRAISE | CONSTRUCTIVE | PEER_360 */
        private String kind; private String text; private String cycleId; private Map<String, Integer> ratings = new LinkedHashMap<>();
        /** Visible to the person it is about. Constructive feedback can be kept between the giver and the manager until the giver shares it. */
        private boolean visibleToRecipient = true; private Instant at;
    }

    @Data @Document("hr_one_on_ones")
    public static class OneOnOne {
        @Id private String id; private String organizationId; private String employeeId; private String managerId; private String scheduledFor;
        /** SCHEDULED | DONE | CANCELLED */
        private String status = "SCHEDULED";
        private List<Item> agenda = new ArrayList<>(); private List<Item> actions = new ArrayList<>();
        private String sharedNotes; private String managerPrivateNotes; private Instant updatedAt;
        /** REGULAR or CAREER (a career conversation, with prompts about direction and growth). */
        private String kind = "REGULAR";
    }
    @Data public static class Item { private String id; private String text; private String byId; private String ownerId; private String due; private boolean done; }

    @Data @Document("hr_dev_plans")
    public static class Plan {
        @Id private String id; private String organizationId; private String employeeId;
        /** DEVELOPMENT | IMPROVEMENT */
        private String kind; private String title; private String reason; private String reviewOn;
        /** Set when the plan was started from a career path: the role level it works towards. Guidance only. */
        private String targetLevelId;
        private List<Step> steps = new ArrayList<>();
        /** ACTIVE | COMPLETED | CANCELLED */
        private String status = "ACTIVE"; private String createdBy; private Instant createdAt; private Instant acknowledgedAt; private String outcomeNote;
    }
    @Data public static class Step { private String id; private String text; private String due; private boolean done; }

    @Data @Document("hr_role_competencies")
    public static class RoleCompetencies {
        /** The designation id. */
        @Id private String id; private String organizationId;
        /** skill id to the level (1 to 5) the role expects. */
        private Map<String, Integer> required = new LinkedHashMap<>(); private String updatedBy; private Instant updatedAt;
    }

    @Data @Document("hr_succession")
    public static class Succession {
        @Id private String id; private String organizationId; private String roleTitle; private String incumbentId;
        private List<Successor> successors = new ArrayList<>(); private String updatedBy; private Instant updatedAt;
    }
    @Data public static class Successor { private String employeeId; /** READY_NOW | ONE_TO_TWO_YEARS | THREE_PLUS */ private String readiness; private String note; }
}
