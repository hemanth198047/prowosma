package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** Where an employee's net pay is sent. Held by payroll only (id = org:employeeId); never part of the HR record. */
@Data
@Document("pay_bank_accounts")
public class PayBankAccount {
    @Id private String id;
    private String organizationId;
    private String employeeId;
    private String holderName;
    private String accountNumber;
    private String bankCode;
    private String updatedBy;
    private Instant updatedAt;
}
