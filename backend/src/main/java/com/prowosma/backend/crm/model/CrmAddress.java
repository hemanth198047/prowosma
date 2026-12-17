package com.prowosma.backend.crm.model;

import lombok.Data;

@Data
public class CrmAddress {
    private String label;       // e.g. HEAD_OFFICE, BILLING, SHIPPING
    private String line1;
    private String line2;
    private String city;
    private String state;
    private String postalCode;
    private String country;
}
