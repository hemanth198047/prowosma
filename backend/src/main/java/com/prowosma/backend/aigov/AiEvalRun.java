package com.prowosma.backend.aigov;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** The result of running a set once. No answer text is kept, only what passed and why something failed. */
@Data
@Document("ai_eval_runs")
public class AiEvalRun {
    @Id private String id;
    private String organizationId;
    private String setId;
    private String promptId;
    private int promptVersion;
    private Instant at;
    private String by;
    private int passed;
    private int failed;
    private List<String> regressions = new ArrayList<>();
    private List<CaseResult> results = new ArrayList<>();

    @Data public static class CaseResult {
        private String caseId;
        private String name;
        private boolean pass;
        private String reason;
        private int answerChars;
    }
}
