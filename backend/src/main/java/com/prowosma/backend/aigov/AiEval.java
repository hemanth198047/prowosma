package com.prowosma.backend.aigov;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A set of test questions with simple pass rules, run to catch an AI change that makes answers worse. */
@Data
@Document("ai_eval_sets")
public class AiEval {
    @Id private String id;
    private String organizationId;
    private String name;
    /** Optional: the prompt-library entry whose instructions are added when the set runs. */
    private String promptId;
    private List<Case> cases = new ArrayList<>();
    private String createdBy;
    private Instant createdAt;

    @Data public static class Case {
        private String id;
        private String name;
        private String system;
        private String input;
        private List<String> mustContain = new ArrayList<>();
        private List<String> mustNotContain = new ArrayList<>();
        private int maxChars = 0;
        /** The case checks the injection guard instead of the model: it passes when the input is recognised as an attempt to give orders. */
        private boolean expectInjectionFlag = false;
    }
}
