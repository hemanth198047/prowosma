package com.prowosma.backend.aiaction;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** What a workspace's administrators have decided about AI-proposed actions. One document per workspace. */
@Data
@Document(collection = "ai_action_policy")
public class AiActionPolicy {
    @Id private String id;
    /** Level 1 actions (read-only, analysis, drafts) run at once, inside the person's own rights. Off: they wait for a yes like the rest. */
    private boolean autoExecuteReadOnly = true;
    /** More records than this in one action raises it to level 3 at least. */
    private int bulkLimit = 25;
    /** More than this is never proposed at all. */
    private int bulkHardMax = 200;
    private int expiryHours = 72;
    private int escalateAfterHours = 48;
    private Map<String, Rule> actions = new LinkedHashMap<>();
    private Instant updatedAt;
    private String updatedBy;
    private List<Map<String, String>> history = new ArrayList<>();

    @Data
    public static class Rule {
        /** 1 to 4; null keeps the catalog's level. */
        private Integer level;
        private boolean enabled = true;
        /** People who approve at level 3 and 4 (workspace members). Empty: the requester's manager, then the workspace administrators. */
        private List<String> authorityEmails = new ArrayList<>();
        /** A proposed amount at or above this raises the action to level 3 at least. */
        private BigDecimal monetaryThreshold;
    }
}
