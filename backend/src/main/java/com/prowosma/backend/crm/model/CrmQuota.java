package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;

/** A sales target for one person (ownerEmail) or the whole team (ownerEmail "team") in a month or quarter. */
@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_quotas")
public class CrmQuota extends CrmBase {
    /** "2027-03" or "2027-Q1" */
    private String period;
    /** Whose target this is: an email, or "team". */
    private String subject;
    private String currency = "INR";
    private BigDecimal target;
}
