package com.prowosma.backend.accounting.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;

/** One dated exchange rate: how many units of the workspace's base currency one unit of {@code currency} is worth on {@code date}. */
@Data
@Document("acc_exchange_rates")
public class AccExchangeRate {
    @Id private String id;
    private String organizationId;
    private String currency;
    /** yyyy-MM-dd. */
    private String date;
    @Field(targetType = FieldType.DECIMAL128) private BigDecimal rate;
    /** Where the rate came from (a bank, a central bank publication, the customer's contract). Required: a rate with no source is refused. */
    private String source;
    private String enteredBy;
    private Instant createdAt;
}
