package com.prowosma.backend.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.ArrayList;
import java.util.List;

/** One per workspace: is Spotlight on, and who has opted out of being picked as Star of the month. */
@Data
@Document(collection = "spotlight_prefs")
public class SpotlightPrefs {
    @Id
    private String id;
    @Indexed(unique = true)
    private String organizationId;
    private boolean enabled = true;
    private List<String> optOutEmails = new ArrayList<>();
}
