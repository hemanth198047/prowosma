package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One generated file for one month, kept byte for byte with its hash. Nothing is ever sent anywhere by this system: a person downloads the approved file and gives it to the authority or bank. */
@Data
@Document("pay_exports")
public class PayExport {
    @Id private String id;
    private String organizationId;
    private String formatId;
    private String formatKey;
    /** PAY-027: the filing-register entry this file is for. Linking records the approved file against it; nothing is filed or paid. */
    private String filingId;
    private int formatVersion;
    private String month;
    /** DRAFT, APPROVED or VOID. */
    private String status;
    private int rows;
    private List<String> errors = new ArrayList<>();
    private List<String> warnings = new ArrayList<>();
    /** Exported figure against payslip figure, per numeric field. */
    private List<Map<String, String>> reconciliation = new ArrayList<>();
    private byte[] content;
    private String sha256;
    private String fileName;
    private String preparedBy;
    private Instant preparedAt;
    private String approvedBy;
    private Instant approvedAt;
    private String voidedBy;
    private String voidReason;
    private int downloads;
    private Map<String, String> inputs = new LinkedHashMap<>();
}
