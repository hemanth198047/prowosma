package com.prowosma.backend.crm.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Data
@EqualsAndHashCode(callSuper = true)
@Document(collection = "crm_companies")
public class CrmCompany extends CrmBase {
    private String name;
    /** Lower-case name without legal suffixes: what duplicate checks compare. Set by the server. */
    private String nameKey;
    /** PROSPECT | CUSTOMER | PARTNER | SUPPLIER | OTHER */
    private String type = "PROSPECT";
    /** ACTIVE | INACTIVE */
    private String status = "ACTIVE";
    private String lifecycleStage = "PROSPECT";
    private String industry;
    private String size;
    private Integer employeeCount;
    private BigDecimal annualRevenue;
    private String currency;
    private String website;
    /** Normalised domains (acme.com), set by the server from the website, e-mail and this list. */
    private List<String> domains = new ArrayList<>();
    private String phone;
    private List<CrmAddress> addresses = new ArrayList<>();
    private String parentCompanyId;
    private String taxId;
    private String registrationId;
    private String territory;
    private String description;
    private String linkedinUrl;
}
