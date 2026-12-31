package com.prowosma.backend.hr.payroll;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Payroll settings, one per workspace (id = workspace id). */
@Data
@Document("pay_settings")
public class PaySettings {
    @Id private String id;
    private String organizationId;
    private String currency;
    private boolean requireSeparateApprover = true;
    /** When on, a pay version is proposed by one payroll administrator and applied only when another approves it. */
    private boolean requirePayChangeApproval = false;
    /** When on (the default), a pay version that carries an exception (outside its grade band, placed against the placement rule, given a component its grade isn't eligible for) or that is dated before the current month is proposed and applied only when another payroll administrator approves it. */
    private boolean requireExceptionApproval = true;
    /** When on, a manual one-off earning or deduction waits until another payroll administrator approves it. */
    private boolean requireOneOffApproval = false;
    /** When on, every line of a final settlement (leave pay-out, notice, bonus, gratuity, loan recovery) waits for a second payroll administrator who approves or rejects the whole settlement. */
    private boolean requireSettlementApproval = false;
    /** When on, the leaver (or HR for them) records in the system that they have received the statement. This is a record of receipt, not a qualified electronic signature. */
    private boolean settlementAcknowledgement = false;
    /** An accountant has confirmed the loan interest basis (reducing balance, part-payment and deferral treatment). Interest-affecting loan changes are refused until this is recorded. */
    private String correctionSignedOffBy;
    private String correctionSignedOffName;
    private String correctionSignedOffRole;
    private java.time.Instant correctionSignedOffAt;
    private String loanInterestSignedOffBy;
    private String loanInterestSignedOffName;
    private String loanInterestSignedOffRole;
    private java.time.Instant loanInterestSignedOffAt;
    /** When on, active benefit enrolments are charged on the payslip: the employee share as a deduction and the employer share as an employer cost. Off by default so existing workspaces are not changed. */
    private boolean benefitsInPayroll = false;
    /** Accounts the payroll journal posts to. All three must be set before a run can be posted. */
    private String expenseAccountId;
    private String netPayableAccountId;
    private String deductionsPayableAccountId;
    /** Asset account where loans and advances to staff sit; instalments recovered through payroll are credited here. */
    private String loanRecoveryAccountId;
    /** Income account that loan interest is credited to. */
    private String loanInterestAccountId;
    /** Payment calendar: day of the month salary is paid (0 = last day), and whether it is paid in the month after the pay month. */
    /** Statutory deductions switched on for the workspace. All default off, so payroll stays as it was until someone turns them on. */
    /** When on, a declaration can't be verified until at least one proof is attached. */
    private boolean declarationProofRequired = false;
    /** Declaration years (such as 2026-27) that are closed: nothing can be submitted, changed, cancelled or decided for them. */
    private java.util.List<String> declarationLockedYears = new java.util.ArrayList<>();
    private boolean epfOn;
    private boolean esiOn;
    private boolean ptOn;
    private boolean tdsOn;
    /** Where the employer share of statutory contributions is expensed and owed. Null expense account means the salary expense account. */
    private String employerContribExpenseAccountId;
    private int payDay;
    private boolean paidInNextMonth;
    /** Day of the month (1-28) after which one-offs, overtime and their approvals for a month are closed to everyone but a workspace administrator. 0 = no cut-off. The day falls in the pay month, or in the month after it when pay is in the next month. */
    private int inputCutoffDay;
    /** Standard working hours in a month, the divisor for the overtime hourly rate. Zero means overtime is not set up. */
    private java.math.BigDecimal standardMonthlyHours;
    /** Column order, delimiter, header and date format of the bank payment file. Null means the built-in layout. Only the layout of a generic CSV: it is not any bank's own format. */
    private BankLayout bankLayout;

    @lombok.Data
    public static class BankLayout {
        private java.util.List<String> columns = new java.util.ArrayList<>();
        /** Optional header text per column id. */
        private java.util.Map<String, String> labels = new java.util.LinkedHashMap<>();
        /** COMMA, SEMICOLON, TAB or PIPE. */
        private String delimiter = "COMMA";
        private boolean header = true;
        private String dateFormat = "yyyy-MM-dd";
        /** "." or ",". */
        private String decimalSeparator = ".";
        /** True quotes every text value; false quotes only values that need it. */
        private boolean quoteAll = true;
    }
}
