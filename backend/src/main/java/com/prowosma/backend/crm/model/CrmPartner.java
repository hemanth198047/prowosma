package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;

/** A reseller, referrer or agency that brings or influences deals. Deals point to a partner with {@code partnerId}. */
@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_partners")
public class CrmPartner extends CrmBase {
    private String name;
    /** RESELLER | REFERRAL | TECHNOLOGY | AGENCY */
    private String type = "REFERRAL";
    /** ACTIVE | PENDING | INACTIVE */
    private String status = "ACTIVE";
    private String tier;
    private String companyId;
    private String contactName;
    private String contactEmail;
    private BigDecimal commissionPct = BigDecimal.ZERO;
    private String notes;
}
