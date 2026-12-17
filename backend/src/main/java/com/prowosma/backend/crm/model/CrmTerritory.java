package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.util.ArrayList;
import java.util.List;

/** Who gets new leads from which countries and industries. Managed by CRM admins. */
@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_territories")
public class CrmTerritory extends CrmBase {
    private String name;
    private int priority = 100;
    private boolean active = true;
    private List<String> countries = new ArrayList<>();
    private List<String> industries = new ArrayList<>();
    /** Emails of the people who share this territory's new leads in turn. */
    private List<String> owners = new ArrayList<>();
    private int cursor;
}
