package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_articles")
public class CrmArticle extends CrmBase {
    private String title;
    private String body;
    private String category;
    /** DRAFT | PUBLISHED */
    private String status = "DRAFT";
    /** INTERNAL (agents only) or PORTAL (also shown to signed-in portal customers once published). */
    private String visibility = "INTERNAL";
    private Instant publishedAt;
}
