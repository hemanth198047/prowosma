package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.ArrayList;
import java.util.List;

@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_pipelines")
public class CrmPipeline extends CrmBase {
    private String name;
    private boolean defaultPipeline;
    private String currency = "INR";
    private List<Stage> stages = new ArrayList<>();

    @Data
    public static class Stage {
        private String id;
        private String name;
        private int order;
        private int probability;
        /** OPEN | WON | LOST */
        private String type = "OPEN";
        private List<String> requiredFields = new ArrayList<>();
        private List<String> allowedNext = new ArrayList<>();
    }
}
