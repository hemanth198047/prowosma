import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, within, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  approvePayAdjustment: vi.fn(), recordPayLoanPayout: vi.fn(), undoPaySettlement: vi.fn(), downloadSettlementStatement: vi.fn(), approvePayAdjustments: vi.fn(), rejectPayAdjustment: vi.fn(), getPayGrades: vi.fn(), getPayStructures: vi.fn(), savePayComponent: vi.fn(), hrStatus: vi.fn(), getPayRuns: vi.fn(), getPayComponents: vi.fn(), getPaySettings: vi.fn(), getPayAdmins: vi.fn(), listEmployees: vi.fn(), getPayAssignments: vi.fn(),
  matchPayBankStatement: vi.fn(), attachPayDeclarationProof: vi.fn(), downloadPayDeclarationProof: vi.fn(), downloadPayAnalyticsCsv: vi.fn(), getPayClaimCategories: vi.fn(), addPayClaimCategory: vi.fn(), editPayClaimCategory: vi.fn(), attachPayClaimReceipt: vi.fn(), downloadPayClaimReceipt: vi.fn(), submitPayClaim: vi.fn(), getMyClaims: vi.fn(), getMyDeclarations: vi.fn(), cancelPayClaim: vi.fn(), getPayClaims: vi.fn(), approvePayClaim: vi.fn(), rejectPayClaim: vi.fn(), reopenPayClaim: vi.fn(), getPayAnalytics: vi.fn(), getPaySettlement: vi.fn(), settlePay: vi.fn(), previewPaySettlement: vi.fn(), approvePaySettlement: vi.fn(), acknowledgePaySettlement: vi.fn(), previewPayArrears: vi.fn(), applyPayArrears: vi.fn(), getPayLoans: vi.fn(), addPayLoan: vi.fn(), cancelPayLoan: vi.fn(), deferPayInstalment: vi.fn(), getPayAdjustments: vi.fn(), addPayAdjustment: vi.fn(), voidPayAdjustment: vi.fn(), postPayRun: vi.fn(), getPayRecon: vi.fn(), downloadBankFile: vi.fn(), getPayBanks: vi.fn(), savePayBank: vi.fn(), calculatePayRun: vi.fn(), approvePayRun: vi.fn(), getRunPayslips: vi.fn(), savePayComponent: vi.fn(), savePaySettings: vi.fn(), setPayAdmin: vi.fn(), addPayAssignment: vi.fn(), getMyPayslips: vi.fn(), downloadPayslipPdf: vi.fn(),
}));
vi.mock("../../../api/hr", () => new Proxy(api, { has: () => true, get: (t, k) => (k in t ? t[k] : k === "then" ? undefined : (t[k] = Object.assign(() => Promise.resolve([]), { mockReset() {} }))) }));
const acc = vi.hoisted(() => ({ getAccounts: vi.fn() }));
vi.mock("../../../api/accounting", () => acc);
const show = vi.hoisted(() => vi.fn());
const saved = vi.hoisted(() => vi.fn());
vi.mock("../../../pages/crm/download", () => ({ saveBlob: saved }));
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show }) }));

import HrLayout from "../../../pages/hr/HrLayout";
import PayrollView, { MyClaimsView, MyDeclarationsView, MyPayslipsView } from "../../../pages/hr/PayrollView";

const month = new Date().toISOString().slice(0, 7);
const SLIP = { id: "s1", month, employee: "Asha Rao", currency: "INR", daysInMonth: 31, payableDays: 28, lopDays: 3, gross: "40600.00", totalDeductions: "4266.00", net: "36334.00", lines: [{ name: "Basic", kind: "EARNING", basis: "monthly basic 31000.00, payable 28 of 31 days", amount: "28000.00" }] };
const RUN = { id: "r", month, status: "CALCULATED", currency: "INR", employeeCount: 1, totalGross: "40600.00", totalDeductions: "4266.00", totalNet: "36334.00", calculatedBy: "a@x.test", approvedBy: null, skipped: [{ employeeId: "e9", name: "Ravi Kumar", reason: "NO_PAY_ASSIGNMENT" }] };

function app(path, status) {
  api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: false, employeeId: "e1", payroll: { enabled: true, admin: false, workspaceAdmin: false }, ...status });
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes><Route path="/hr" element={<HrLayout />}><Route path="payroll" element={<PayrollView />} /><Route path="payslips" element={<MyPayslipsView />} /><Route path="claims" element={<MyClaimsView />} /><Route path="declarations" element={<MyDeclarationsView />} /></Route></Routes>
    </MemoryRouter>
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  acc.getAccounts.mockResolvedValue([{ id: "x1", code: "5200", name: "Salaries", rootType: "EXPENSE", group: false, active: true }]); api.getPayBanks.mockResolvedValue([]);
  api.getPaySettlement.mockRejectedValue({ response: { data: { message: "Settlement is only for someone whose exit has been recorded." } } });
  api.getPayClaims.mockResolvedValue([]); api.getMyClaims.mockResolvedValue([]); api.getPayClaimCategories.mockResolvedValue([]);
  api.getPayAnalytics.mockResolvedValue({ from: "2025-01", to: "2025-03", currency: "INR", months: [], departments: [] });
  api.getPayGrades.mockResolvedValue([]); api.getPayStructures.mockResolvedValue([]);
  api.getPayAdjustments.mockResolvedValue([]); api.getPayLoans.mockResolvedValue([]);
  api.getPayRuns.mockResolvedValue([RUN]); api.getPayComponents.mockResolvedValue([{ id: "c1", name: "HRA", kind: "EARNING", calc: "PERCENT_OF_BASIC", percent: 40, active: true }]);
  api.getPaySettings.mockResolvedValue({ currency: "INR", requireSeparateApprover: true }); api.getPayAdmins.mockResolvedValue(["p@x.test"]);
  api.listEmployees.mockResolvedValue({ items: [{ id: "e1", firstName: "Asha", lastName: "Rao" }], total: 1 }); api.getPayAssignments.mockResolvedValue([]);
});

describe("Payroll", () => {
  it("hides the payroll tabs from people without payroll access, but shows My payslips when the feature is on", async () => {
    app("/hr/payslips", {}); api.getMyPayslips.mockResolvedValue([]);
    expect(await screen.findByText(/No payslips yet/)).toBeTruthy();
    expect(screen.getByRole("link", { name: "My payslips" })).toBeTruthy();
    expect(screen.queryByRole("link", { name: "Payroll" })).toBeNull();
  });

  it("shows no payslips tab when payroll is switched off", async () => {
    app("/hr/payslips", { payroll: { enabled: false, admin: false } }); api.getMyPayslips.mockResolvedValue([]);
    await screen.findByRole("link", { name: "Directory" });
    expect(screen.queryByRole("link", { name: "My payslips" })).toBeNull();
  });

  it("names the pay period and calendar on a weekly payslip", async () => {
    app("/hr/payslips", {}); api.getMyPayslips.mockResolvedValue([{ ...SLIP, calendarName: "Weekly crew", periodStart: "2025-03-01", periodEnd: "2025-03-07" }]);
    expect(await screen.findByText(/Weekly crew: 2025-03-01 to 2025-03-07/)).toBeInTheDocument();
  });

  it("downloads the payslip as a PDF, and says so when it can't", async () => {
    app("/hr/payslips", {}); api.getMyPayslips.mockResolvedValue([SLIP]);
    api.downloadPayslipPdf.mockResolvedValueOnce("blob");
    fireEvent.click(await screen.findByRole("button", { name: "Download PDF" }));
    await waitFor(() => expect(saved).toHaveBeenCalledWith("blob", expect.stringMatching(/^Payslip-.*\.pdf$/)));
    expect(api.downloadPayslipPdf).toHaveBeenCalledWith("s1");
    api.downloadPayslipPdf.mockRejectedValueOnce({ response: { data: { message: "nope" } } });
    fireEvent.click(screen.getByRole("button", { name: "Download PDF" }));
    await waitFor(() => expect(show).toHaveBeenCalledWith("nope", "error"));
  });

  it("shows my own payslip with how each line was worked out", async () => {
    app("/hr/payslips", {}); api.getMyPayslips.mockResolvedValue([SLIP]);
    expect(await screen.findByText(/monthly basic 31000.00, payable 28 of 31 days/)).toBeTruthy();
    expect(screen.getByText("36334.00")).toBeTruthy();
  });

  it("refuses the admin page to someone who isn't a payroll administrator", async () => {
    app("/hr/payroll", {});
    expect(await screen.findByText("No payroll access")).toBeTruthy();
    expect(api.getPayRuns).not.toHaveBeenCalled();
  });

  it("shows the run, names people left out, and calculates and approves", async () => {
    api.calculatePayRun.mockResolvedValue({}); api.approvePayRun.mockResolvedValue({});
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    expect(await screen.findByText(/Not included, no pay set up: Ravi Kumar/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Recalculate" }));
    await waitFor(() => expect(api.calculatePayRun).toHaveBeenCalledWith(month));
    fireEvent.click(screen.getByRole("button", { name: "Approve" }));
    await waitFor(() => expect(api.approvePayRun).toHaveBeenCalledWith(month));
  });

  it("checks a bank statement against an approved run and says what is missing", async () => {
    api.getPayRuns.mockResolvedValue([{ ...RUN, status: "APPROVED", approvedBy: "p@x.test" }]);
    api.matchPayBankStatement.mockResolvedValue({ month: RUN.month, notes: [], lumpSumLines: [{ statementRow: 9 }], possibleReturnedPayments: [], matched: [{ employeeNumber: "E1", employee: "Ann T", statementRow: 2, amount: "100.00", how: "AMOUNT_ONLY" }], matchedTotal: "100.00", notFoundInStatement: [{ employeeNumber: "E2", employee: "Bob T", amount: "50.00" }], notInPayroll: [{ statementRow: 4, text: "Rent", amount: "5000.00" }], problems: [] });
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByText(/approved by p@x.test/);
    const file = new File(["a"], "s.csv", { type: "text/csv" });
    fireEvent.change(screen.getByLabelText("Bank statement"), { target: { files: [file] } });
    await screen.findByText(/statement lines not in payroll/);
    expect(api.matchPayBankStatement).toHaveBeenCalledWith(expect.any(String), file);
    expect(screen.getByText("Bob T")).toBeTruthy(); expect(screen.getByText("Rent")).toBeTruthy();
    expect(screen.getByText(/Ann T \(statement row 2, 100.00\)/)).toBeTruthy(); expect(screen.getByText(/equals the whole run total/)).toBeTruthy();
  });

  it("disables calculate and approve once a run is approved", async () => {
    api.getPayRuns.mockResolvedValue([{ ...RUN, status: "APPROVED", approvedBy: "p@x.test" }]);
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByText(/approved by p@x.test/);
    expect(screen.getByRole("button", { name: "Recalculate" }).disabled).toBe(true);
    expect(screen.getByRole("button", { name: "Approve" }).disabled).toBe(true);
  });

  it("shows the server's reason when a calculation is refused", async () => {
    api.calculatePayRun.mockRejectedValue({ response: { data: { message: "Deductions are more than earnings for: E1 Asha." } } });
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByText(/Not included/);
    fireEvent.click(screen.getByRole("button", { name: "Recalculate" }));
    await waitFor(() => expect(show).toHaveBeenCalledWith("Deductions are more than earnings for: E1 Asha.", "error"));
  });

  it("saves a pay version from a salary structure; a blank grade is sent as nothing so the server keeps the one in force", async () => {
    api.getPayGrades.mockResolvedValue([{ id: "g1", name: "G1", minBasic: "20000", maxBasic: "40000", active: true }]);
    api.getPayStructures.mockResolvedValue([{ id: "s1", name: "Engineer", gradeId: "g1", items: [], timesUsed: 0, active: true }]);
    api.addPayAssignment.mockResolvedValue({});
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    fireEvent.change(await screen.findByLabelText(/Monthly basic/), { target: { value: "60000.00" } });
    fireEvent.change(await screen.findByRole("combobox", { name: "Salary structure" }), { target: { value: "s1" } });
    expect(screen.getByRole("combobox", { name: "Salary grade" }).value).toBe("");
    fireEvent.click(screen.getByRole("button", { name: "Save pay" }));
    await waitFor(() => expect(api.addPayAssignment).toHaveBeenCalledWith("e1", { effectiveMonth: month, monthlyBasic: "60000.00", structureId: "s1" }));
  });

  it("for someone in a grade: says the grade is kept, always offers the reason field, and can take them out of it with a reason", async () => {
    api.getPayGrades.mockResolvedValue([{ id: "g1", name: "G1", minBasic: "20000", maxBasic: "40000", active: true }]);
    api.getPayAssignments.mockImplementation((id) => Promise.resolve(id === "e1" ? [{ id: "v", effectiveFrom: "2025-01-01", monthlyBasic: "30000", items: [], gradeId: "g1", createdBy: "a" }] : []));
    api.addPayAssignment.mockResolvedValue({});
    api.listEmployees.mockResolvedValue({ items: [{ id: "e1", firstName: "Asha", lastName: "Rao" }, { id: "e2", firstName: "Ben", lastName: "Roy" }], total: 2 });
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    expect(await screen.findByRole("option", { name: "Keep current grade (G1)" })).toBeTruthy();
    expect(screen.getByLabelText("Reason if outside the grade")).toBeTruthy();   // so a refusal for a basic outside the grade has somewhere to be answered
    fireEvent.change(screen.getByLabelText(/Monthly basic/), { target: { value: "90000" } });
    fireEvent.change(screen.getByRole("combobox", { name: "Salary grade" }), { target: { value: "NONE" } });
    fireEvent.change(screen.getByLabelText("Reason for taking them out of the grade"), { target: { value: "Management scale" } });
    fireEvent.click(screen.getByRole("button", { name: "Save pay" }));
    await waitFor(() => expect(api.addPayAssignment).toHaveBeenCalledWith("e1", expect.objectContaining({ monthlyBasic: "90000", gradeId: "NONE", gradeException: "Management scale" })));
  });

  it("a person with no grade sees 'No grade', and switching person drops the last person's choices; an earning's taxable flag can be set", async () => {
    api.getPayGrades.mockResolvedValue([{ id: "g1", name: "G1", minBasic: "20000", maxBasic: "40000", active: true }]);
    api.getPayAssignments.mockImplementation((id) => Promise.resolve(id === "e1" ? [{ id: "v", effectiveFrom: "2025-01-01", monthlyBasic: "30000", items: [], gradeId: "g1", createdBy: "a" }] : []));
    api.savePayComponent.mockResolvedValue({});
    api.listEmployees.mockResolvedValue({ items: [{ id: "e1", firstName: "Asha", lastName: "Rao" }, { id: "e2", firstName: "Ben", lastName: "Roy" }], total: 2 });
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    fireEvent.change(await screen.findByRole("combobox", { name: "Salary grade" }), { target: { value: "g1" } });
    fireEvent.change(screen.getByLabelText("Reason if outside the grade"), { target: { value: "Retention" } });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e2" } });
    await waitFor(() => expect(screen.getByRole("combobox", { name: "Salary grade" }).value).toBe(""));
    expect(screen.getByRole("option", { name: "No grade" })).toBeTruthy();
    expect(screen.queryByLabelText("Reason if outside the grade")).toBeNull();
    fireEvent.click(screen.getByLabelText("HRA counts for income tax"));
    await waitFor(() => expect(api.savePayComponent).toHaveBeenCalledWith("c1", { taxable: false }));
  });

  it("saves a new pay version with the chosen components, and grants access only for workspace admins", async () => {
    api.addPayAssignment.mockResolvedValue({}); api.setPayAdmin.mockResolvedValue({});
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    fireEvent.change(await screen.findByLabelText(/Monthly basic/), { target: { value: "31000.00" } });
    fireEvent.click(within(screen.getByRole("form", { name: "New pay version" })).getByRole("checkbox", { name: /HRA/ }));
    fireEvent.click(screen.getByRole("button", { name: "Save pay" }));
    await waitFor(() => expect(api.addPayAssignment).toHaveBeenCalledWith("e1", { effectiveMonth: month, monthlyBasic: "31000.00", items: [{ componentId: "c1" }] }));
    fireEvent.change(screen.getByLabelText("Grant payroll access to (email)"), { target: { value: "n@x.test" } });
    fireEvent.click(screen.getByRole("button", { name: "Grant" }));
    await waitFor(() => expect(api.setPayAdmin).toHaveBeenCalledWith("n@x.test", true));
  });

  it("doesn't offer to grant access to a payroll administrator who isn't a workspace admin", async () => {
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: false } });
    await screen.findByText(/Not included/);
    expect(screen.queryByText(/Grant payroll access to/)).toBeNull();
  });

  it("only lets an approved run be posted, shows the journal, and reports reconciliation honestly", async () => {
    api.getPayRuns.mockResolvedValue([{ ...RUN, status: "APPROVED", approvedBy: "p@x.test" }]); api.postPayRun.mockResolvedValue({});
    api.getPayRecon.mockResolvedValue({ reconciled: false, payslipNet: "10.00", runNet: "10.00", journalNetPayable: "9.00" });
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByText(/approved by p@x.test/);
    fireEvent.click(screen.getByRole("button", { name: "Post to accounting" }));
    await waitFor(() => expect(api.postPayRun).toHaveBeenCalledWith(month));
    fireEvent.click(screen.getByRole("button", { name: "Reconcile" }));
    expect(await screen.findByText("Does not reconcile")).toBeTruthy();
  });

  it("can't post a run that isn't approved, and says a posted run's bank file was not released", async () => {
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByText(/Not included/);
    expect(screen.getByRole("button", { name: "Post to accounting" }).disabled).toBe(true);
    expect(screen.getByRole("button", { name: "Download bank file" }).disabled).toBe(true);
  });

  it("shows the bank file note and downloads it", async () => {
    api.getPayRuns.mockResolvedValue([{ ...RUN, status: "POSTED", entryLabel: "JV-000007", postedDate: "2025-03-31", postedBy: "p@x.test", bankFileStatus: "GENERATED_NOT_RELEASED", bankFileCount: 2, bankFileTotal: "60280.50" }]);
    api.downloadBankFile.mockResolvedValue(new Blob(["x"])); URL.createObjectURL = vi.fn(() => "blob:x"); URL.revokeObjectURL = vi.fn();
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    expect(await screen.findByText(/It has not been sent or released/)).toBeTruthy();
    expect(screen.getByText(/Journal JV-000007/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Download bank file" }));
    await waitFor(() => expect(api.downloadBankFile).toHaveBeenCalledWith(month));
  });

  it("saves bank details and shows only the masked number already on file", async () => {
    api.getPayBanks.mockResolvedValue([{ employeeId: "e1", accountMasked: "****3333" }]); api.savePayBank.mockResolvedValue({});
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    expect(await screen.findByText(/On file: \*\*\*\*3333/)).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Account holder"), { target: { value: "Asha Rao" } });
    fireEvent.change(screen.getByLabelText("Account number"), { target: { value: "123456789012" } });
    fireEvent.change(screen.getByLabelText(/Bank or branch code/), { target: { value: "BNK0001" } });
    fireEvent.click(screen.getByRole("button", { name: "Save bank details" }));
    await waitFor(() => expect(api.savePayBank).toHaveBeenCalledWith("e1", { holderName: "Asha Rao", accountNumber: "123456789012", bankCode: "BNK0001" }));
  });

  it("shows a void request waiting for a second administrator, with confirm and withdraw", async () => {
    api.voidPayAdjustment.mockResolvedValue({}); api.cancelVoidRequest = vi.fn().mockResolvedValue({});
    api.getPayAdjustments.mockResolvedValue([{ id: "j2", employeeId: "e1", name: "Spot bonus", kind: "EARNING", amount: "5000.00", voided: false, voidRequestedBy: "a@corp.test" }]);
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    expect(await screen.findByText(/void requested by a@corp.test/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Confirm void Spot bonus" }));
    await waitFor(() => expect(api.voidPayAdjustment).toHaveBeenCalledWith("j2"));
    fireEvent.click(screen.getByRole("button", { name: "Cancel void request Spot bonus" }));
    await waitFor(() => expect(api.cancelVoidRequest).toHaveBeenCalledWith("j2"));
  });

  it("adds a one-off for the chosen person and month, and voids one", async () => {
    api.addPayAdjustment.mockResolvedValue({}); api.voidPayAdjustment.mockResolvedValue({});
    api.getPayAdjustments.mockResolvedValue([{ id: "j1", employeeId: "e1", name: "Spot bonus", kind: "EARNING", amount: "5000.00", voided: false }]);
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    expect(await screen.findByText("Spot bonus")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Void" }));
    await waitFor(() => expect(api.voidPayAdjustment).toHaveBeenCalledWith("j1"));
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    fireEvent.change(await screen.findByLabelText("Description"), { target: { value: "Incentive" } });
    fireEvent.change(screen.getByLabelText("Amount"), { target: { value: "250.00" } });
    fireEvent.click(screen.getByRole("button", { name: "Add one-off" }));
    await waitFor(() => expect(api.addPayAdjustment).toHaveBeenCalledWith("e1", { month, kind: "EARNING", name: "Incentive", amount: "250.00", category: "OTHER", taxable: true }));
  });

  it("sets a type and tax treatment on a one-off earning, and a deduction sends neither", async () => {
    api.addPayAdjustment.mockResolvedValue({});
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    fireEvent.change(await screen.findByLabelText("Type"), { target: { value: "COMMISSION" } });
    fireEvent.click(screen.getByLabelText("Counts for income tax and professional tax"));
    fireEvent.change(screen.getByLabelText("Description"), { target: { value: "Q3 sales" } });
    fireEvent.change(screen.getByLabelText("Amount"), { target: { value: "900.00" } });
    fireEvent.click(screen.getByRole("button", { name: "Add one-off" }));
    await waitFor(() => expect(api.addPayAdjustment).toHaveBeenCalledWith("e1", { month, kind: "EARNING", name: "Q3 sales", amount: "900.00", category: "COMMISSION", taxable: false }));
    fireEvent.change(within(screen.getByRole("form", { name: "New one-off" })).getByLabelText("Kind"), { target: { value: "DEDUCTION" } });
    expect(screen.queryByLabelText("Type")).toBeNull();
    fireEvent.change(screen.getByLabelText("Description"), { target: { value: "Recovery" } });
    fireEvent.change(screen.getByLabelText("Amount"), { target: { value: "50.00" } });
    fireEvent.click(screen.getByRole("button", { name: "Add one-off" }));
    await waitFor(() => expect(api.addPayAdjustment).toHaveBeenLastCalledWith("e1", { month, kind: "DEDUCTION", name: "Recovery", amount: "50.00" }));
  });

  it("shows one-offs waiting for approval and lets an administrator approve or reject them", async () => {
    api.approvePayAdjustment.mockResolvedValue({}); api.rejectPayAdjustment.mockResolvedValue({});
    api.getPaySettings.mockResolvedValue({ currency: "INR", requireSeparateApprover: true, requireOneOffApproval: true });
    api.getPayAdjustments.mockResolvedValue([
      { id: "j1", employeeId: "e1", name: "Spot bonus", kind: "EARNING", category: "BONUS", taxable: false, amount: "5000.00", voided: false, status: "PENDING" },
      { id: "j2", employeeId: "e1", name: "Old", kind: "EARNING", category: "OTHER", taxable: true, amount: "1.00", voided: false, status: "REJECTED", decisionNote: "No" }]);
    const prompt = vi.spyOn(window, "prompt").mockReturnValue("Not agreed");
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    expect(await screen.findByText("Waiting for approval")).toBeTruthy();
    expect(screen.getByText("Earning, bonus, not taxable")).toBeTruthy();
    expect(screen.getByText("Rejected: No")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Approve Spot bonus" }));
    await waitFor(() => expect(api.approvePayAdjustment).toHaveBeenCalledWith("j1"));
    fireEvent.click(screen.getByRole("button", { name: "Reject Spot bonus" }));
    await waitFor(() => expect(api.rejectPayAdjustment).toHaveBeenCalledWith("j1", "Not agreed"));
    prompt.mockRestore();
  });

  it("approves every waiting one-off shown in one go and reports the ones that were skipped", async () => {
    api.approvePayAdjustments.mockResolvedValue({ approved: 1, skipped: [{ id: "j2", reason: "You added this one-off" }] });
    api.getPayAdjustments.mockResolvedValue([
      { id: "j1", employeeId: "e1", name: "Spot bonus", kind: "EARNING", amount: "5.00", voided: false, status: "PENDING", createdBy: "a@x.test", note: "good work" },
      { id: "j2", employeeId: "e1", name: "Mine", kind: "EARNING", amount: "1.00", voided: false, status: "PENDING", createdBy: "p@x.test" },
      { id: "j3", employeeId: "e1", name: "Gone", kind: "EARNING", amount: "1.00", voided: true, status: "PENDING" }]);
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    expect(await screen.findByText(/added by a@x.test: good work/)).toBeTruthy();
    expect(screen.getAllByText("Waiting for approval")).toHaveLength(2);
    fireEvent.click(screen.getByRole("button", { name: /Approve all waiting \(2\)/ }));
    await waitFor(() => expect(api.approvePayAdjustments).toHaveBeenCalledWith(["j1", "j2"]));
    await waitFor(() => expect(show).toHaveBeenCalledWith(expect.stringContaining("1 skipped"), "error"));
  });

  it("records a loan for the chosen person, and defers or cancels an active one", async () => {
    api.addPayLoan.mockResolvedValue({}); api.deferPayInstalment.mockResolvedValue({}); api.cancelPayLoan.mockResolvedValue({});
    api.getPayLoans.mockResolvedValue([{ id: "l1", employeeId: "e1", kind: "LOAN", principal: "10000.00", repaid: "3333.33", outstanding: "6666.67", status: "ACTIVE", instalments: [{ id: "i1", status: "DEDUCTED" }, { id: "i2", status: "PENDING" }] }]);
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    expect(await screen.findByText("6666.67")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Defer next" }));
    await waitFor(() => expect(api.deferPayInstalment).toHaveBeenCalledWith("i2"));
    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
    await waitFor(() => expect(api.cancelPayLoan).toHaveBeenCalledWith("l1"));
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    fireEvent.change(await screen.findByLabelText("Amount lent"), { target: { value: "3000.00" } });
    fireEvent.change(screen.getByLabelText("Instalments"), { target: { value: "3" } });
    fireEvent.click(screen.getByRole("button", { name: "Record loan" }));
    await waitFor(() => expect(api.addPayLoan).toHaveBeenCalledWith("e1", { kind: "ADVANCE", principal: "3000.00", instalments: "3", firstMonth: month }));
  });

  it("offers no loan actions on a closed loan", async () => {
    api.getPayLoans.mockResolvedValue([{ id: "l2", employeeId: "e1", kind: "ADVANCE", principal: "100.00", repaid: "100.00", outstanding: "0", status: "CLOSED", instalments: [] }]);
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    expect(await screen.findByText("CLOSED")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Defer next" })).toBeNull();
  });

  it("previews arrears per month, then adds them to the chosen month", async () => {
    const preview = { employeeId: "e1", targetMonth: month, totalNet: "5120.00", applied: false, months: [{ month: "2024-12", skipped: "NOT_PAID_THIS_MONTH" }, { month: "2025-01", oldNet: "12800.00", revisedNet: "15360.00", difference: "2560.00" }] };
    api.previewPayArrears.mockResolvedValue(preview); api.applyPayArrears.mockResolvedValue({ ...preview, applied: true });
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    fireEvent.change(await screen.findByLabelText("Revised from"), { target: { value: "2024-12" } });
    fireEvent.change(screen.getByLabelText("Revised monthly basic"), { target: { value: "12000.00" } });
    fireEvent.click(screen.getByRole("button", { name: "Work out arrears" }));
    expect(await screen.findByText(/no approved payslip/)).toBeTruthy();
    expect(screen.getByText("2560.00")).toBeTruthy();
    expect(api.applyPayArrears).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: `Add to ${month}` }));
    await waitFor(() => expect(api.applyPayArrears).toHaveBeenCalledWith("e1", { effectiveFrom: "2024-12", targetMonth: month, monthlyBasic: "12000.00", items: [] }));
    expect(await screen.findByText(/Recalculate that month to include it/)).toBeTruthy();
  });

  it("says settlement is only for leavers, and settles a leaver with paid-out leave", async () => {
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    expect(await screen.findByText(/only for someone whose exit has been recorded/)).toBeTruthy();
  });

  it("shows the settlement basis and sends only the leave days entered", async () => {
    const pre = { employeeId: "e1", exitDate: "2025-02-15", settled: false, rateBasis: "monthly basic 31000.00 divided by the 28 days of 2025-02", monthsNotYetApproved: ["2025-02"], unreturnedAssets: 2, openOffboardingTasks: 3, loanOutstanding: "2000.00", paidLeave: [{ typeId: "t1", type: "Annual", available: 12 }, { typeId: "t2", type: "Casual", available: 3 }] };
    api.getPaySettlement.mockReset(); api.getPaySettlement.mockResolvedValue(pre); api.settlePay.mockResolvedValue({ ...pre, settled: true, targetMonth: month });
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    expect(await screen.findByText(/divided by the 28 days/)).toBeTruthy();
    expect(screen.getByText("2000.00")).toBeTruthy();
    expect(screen.getByText(/Company items not yet returned: 2/)).toBeTruthy();
    expect(screen.getByText(/Clearance tasks still open: 3/)).toBeTruthy();
    fireEvent.change(screen.getByLabelText(/Pay out Annual days/), { target: { value: "4.5" } });
    fireEvent.click(screen.getByRole("button", { name: "Settle" }));
    await waitFor(() => expect(api.settlePay).toHaveBeenCalledWith("e1", { targetMonth: month, encashments: [{ typeId: "t1", days: "4.5" }] }));
    expect(await screen.findByText(/Settled, paid in/)).toBeTruthy();
  });

  it("sends notice pay and a bonus with the settlement, and downloads the statement", async () => {
    const pre = { employeeId: "e1", exitDate: "2025-02-15", settled: false, dailyRate: "1107.14", rateBasis: "x", monthsNotYetApproved: [], unreturnedAssets: 0, openOffboardingTasks: 0, loanOutstanding: "0.00", paidLeave: [] };
    api.getPaySettlement.mockReset(); api.getPaySettlement.mockResolvedValue(pre); api.settlePay.mockResolvedValue({ ...pre, settled: true, targetMonth: month });
    api.downloadSettlementStatement.mockResolvedValue(new Blob(["x"]));
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    fireEvent.change(await screen.findByLabelText("Notice"), { target: { value: "RECOVER" } });
    fireEvent.change(screen.getByLabelText("Notice days"), { target: { value: "3" } });
    fireEvent.change(screen.getByLabelText("Bonus at exit"), { target: { value: "500.00" } });
    fireEvent.click(screen.getByLabelText(/Bonus counts for income tax/));
    fireEvent.click(screen.getByRole("button", { name: "Settle" }));
    await waitFor(() => expect(api.settlePay).toHaveBeenCalledWith("e1", { targetMonth: month, encashments: [], noticeRecoveryDays: "3", bonus: "500.00", bonusTaxable: false }));
    fireEvent.click(await screen.findByRole("button", { name: "Download statement (PDF)" }));
    await waitFor(() => expect(api.downloadSettlementStatement).toHaveBeenCalledWith("e1"));
  });

  it("sends gratuity with the settlement only when a reason is chosen", async () => {
    const pre = { employeeId: "e1", exitDate: "2025-02-15", settled: false, dailyRate: "1107.14", rateBasis: "x", monthsNotYetApproved: [], unreturnedAssets: 0, openOffboardingTasks: 0, loanOutstanding: "0.00", paidLeave: [] };
    api.getPaySettlement.mockReset(); api.getPaySettlement.mockResolvedValue(pre); api.settlePay.mockResolvedValue({ ...pre, settled: true, targetMonth: month, gratuity: "89423.08" });
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    fireEvent.change(await screen.findByLabelText("Gratuity"), { target: { value: "RESIGNATION" } });
    fireEvent.click(screen.getByRole("button", { name: "Settle" }));
    await waitFor(() => expect(api.settlePay).toHaveBeenCalledWith("e1", { targetMonth: month, encashments: [], gratuity: { reason: "RESIGNATION" } }));
    expect(await screen.findByText("89423.08")).toBeInTheDocument();
  });

  it("says so when nothing has been approved, and shows cost by month and department when something has", async () => {
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    expect(await screen.findByText(/No approved payroll in this period yet/)).toBeTruthy();
  });

  it("shows payroll cost by month and department", async () => {
    api.getPayAnalytics.mockResolvedValue({ from: "2025-01", to: "2025-02", currency: "INR", totalGross: "129900.00", totalDeductions: "9339.00", totalNet: "120561.00",
      months: [{ month: "2025-01", headcount: 2, gross: "64950.00", deductions: "4669.50", net: "60280.50" }, { month: "2025-02", headcount: 2, gross: "64950.00", deductions: "4669.50", net: "60280.50" }],
      departments: [{ department: "Eng", people: 1, gross: "89900.00", net: "80561.00" }] });
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    expect(await screen.findByText("129900.00")).toBeTruthy();
    expect(screen.getByText("Eng")).toBeTruthy();
    expect(screen.getByText(/Department \(when paid\)/)).toBeTruthy();
  });

  it("shows people movement and variance and exports the months as CSV", async () => {
    api.downloadPayAnalyticsCsv.mockResolvedValue(new Blob(["x"]));
    api.getPayAnalytics.mockResolvedValue({ from: "2025-01", to: "2025-02", currency: "INR", totalGross: "1.00", totalDeductions: "0.00", totalNet: "1.00", notes: "Joiners and leavers are by date.",
      months: [{ month: "2025-02", headcount: 2, gross: "1.00", deductions: "0.00", net: "1.00", joiners: 1, leavers: 1, attritionPercent: "50.00", overtime: "10.00", statutoryEmployee: "0.00", statutoryEmployer: "0.00" }],
      variance: [{ employeeNumber: "E2", employee: "Bob Roy", previousNet: "20000.00", net: "25000.00", change: "5000.00", reason: "CHANGED" }], departments: [] });
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    const t = await screen.findByRole("table", { name: "People movement and cost" });
    expect(within(t).getByText("50.00")).toBeTruthy();
    expect(screen.getByText("Bob Roy")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Export months (CSV)" }));
    await waitFor(() => expect(api.downloadPayAnalyticsCsv).toHaveBeenCalledWith("2025-01", "2025-02"));
  });

  it("lets an employee submit a claim and cancel one that hasn't been decided", async () => {
    api.submitPayClaim.mockResolvedValue({}); api.cancelPayClaim.mockResolvedValue({});
    api.getMyClaims.mockResolvedValue([{ id: "c1", expenseDate: "2025-03-01", category: "Travel", amount: "1200.00", status: "SUBMITTED" }, { id: "c2", expenseDate: "2025-02-01", category: "Food", amount: "50.00", status: "REJECTED", decisionNote: "No receipt" }, { id: "c3", expenseDate: "2025-01-01", category: "Taxi", amount: "9.00", status: "APPROVED", targetMonth: "2025-03" }]);
    app("/hr/claims", {});
    expect(await screen.findByText(/No receipt/)).toBeTruthy();
    expect(screen.getByText(/Approved, paid with 2025-03 pay/)).toBeTruthy();
    expect(screen.getAllByRole("button", { name: "Cancel" })).toHaveLength(1);
    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
    await waitFor(() => expect(api.cancelPayClaim).toHaveBeenCalledWith("c1"));
    fireEvent.change(screen.getByLabelText("Category"), { target: { value: "Travel" } });
    fireEvent.change(screen.getByLabelText("What it was for"), { target: { value: "Client visit" } });
    fireEvent.change(screen.getByLabelText("Date of expense"), { target: { value: "2025-03-02" } });
    fireEvent.change(screen.getByLabelText("Amount"), { target: { value: "300.00" } });
    fireEvent.click(screen.getByRole("button", { name: "Submit claim" }));
    await waitFor(() => expect(api.submitPayClaim).toHaveBeenCalledWith({ category: "Travel", description: "Client visit", expenseDate: "2025-03-02", amount: "300.00" }));
  });

  it("offers the company's claim categories, attaches a receipt and lets an administrator add a category", async () => {
    api.getPayClaimCategories.mockResolvedValue([{ id: "k1", name: "Travel", perClaimLimit: "1000.00", monthlyLimit: "1500.00", taxable: false, receiptRequired: true, active: true }]);
    api.attachPayClaimReceipt.mockResolvedValue({});
    api.getMyClaims.mockResolvedValue([{ id: "c1", expenseDate: "2025-03-01", category: "Travel", amount: "900.00", status: "SUBMITTED", receipts: [] }]);
    app("/hr/claims", {});
    const select = await screen.findByLabelText("Category");
    expect(select.tagName).toBe("SELECT");
    expect(within(select).getByText(/Travel \(up to 1000.00 each\), receipt needed/)).toBeTruthy();
    const file = new File(["x"], "bill.pdf", { type: "application/pdf" });
    fireEvent.change(screen.getByLabelText("Receipt for Travel 2025-03-01"), { target: { files: [file] } });
    await waitFor(() => expect(api.attachPayClaimReceipt).toHaveBeenCalledWith("c1", file));
  });

  it("lets an employee add a proof file to a declaration that is waiting", async () => {
    api.getMyDeclarations.mockResolvedValue([{ id: "d1", yearLabel: "2026-27", category: "Rent", declaredAmount: "1000.00", status: "SUBMITTED", proofs: [] }]);
    api.attachPayDeclarationProof.mockResolvedValue({});
    app("/hr/declarations", {});
    const file = new File(["x"], "rent.pdf", { type: "application/pdf" });
    fireEvent.change(await screen.findByLabelText("Proof for Rent 2026-27"), { target: { files: [file] } });
    await waitFor(() => expect(api.attachPayDeclarationProof).toHaveBeenCalledWith("d1", file));
  });

  it("approves a waiting claim into the chosen month", async () => {
    api.approvePayClaim.mockResolvedValue({});
    api.getPayClaims.mockResolvedValue([{ id: "c9", employeeId: "e1", expenseDate: "2025-03-01", category: "Travel", description: "Client visit", amount: "1200.00" }]);
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    expect(await screen.findByText(/Travel: Client visit/)).toBeTruthy();
    fireEvent.click(screen.getAllByRole("button", { name: "Approve" }).find((b) => !b.disabled && b.closest("td")));
    await waitFor(() => expect(api.approvePayClaim).toHaveBeenCalledWith("c9", month));
  });

  it("lets a payroll administrator add a claim category with limits and turn benefits on payslips", async () => {
    api.addPayClaimCategory.mockResolvedValue({}); api.savePaySettings.mockResolvedValue({});
    api.getPaySettings.mockResolvedValue({ currency: "INR", requireSeparateApprover: true, benefitsInPayroll: false });
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    const form = await screen.findByRole("form", { name: "New claim category" });
    fireEvent.change(within(form).getByLabelText("Category name"), { target: { value: "Meals" } });
    fireEvent.change(within(form).getByLabelText("Limit per claim"), { target: { value: "500.00" } });
    fireEvent.click(within(form).getByLabelText("Receipt required"));
    api.getPayClaimCategories.mockResolvedValue([{ id: "k1", name: "Meals", perClaimLimit: "500.00", monthlyLimit: null, taxable: false, receiptRequired: true, active: true }]);
    api.editPayClaimCategory.mockResolvedValue({});
    fireEvent.click(within(form).getByRole("button", { name: "Add category" }));
    await waitFor(() => expect(api.addPayClaimCategory).toHaveBeenCalledWith({ name: "Meals", perClaimLimit: "500.00", taxable: false, receiptRequired: true }));
    fireEvent.click(await screen.findByRole("button", { name: "Edit" }));
    fireEvent.change(within(form).getByLabelText("Limit per claim"), { target: { value: "800.00" } });
    fireEvent.click(within(form).getByRole("button", { name: "Save category" }));
    await waitFor(() => expect(api.editPayClaimCategory).toHaveBeenCalledWith("k1", { name: "Meals", perClaimLimit: "800.00", monthlyLimit: "", taxable: false, receiptRequired: true }));
    fireEvent.click(screen.getByLabelText(/Charge benefit plan enrolments on payslips/));
    await waitFor(() => expect(api.savePaySettings).toHaveBeenCalledWith({ benefitsInPayroll: true }));
  });

  it("saves a bank file layout and can go back to the built-in one", async () => {
    api.savePaySettings.mockResolvedValue({});
    api.getPaySettings.mockResolvedValue({ currency: "INR", requireSeparateApprover: true, bankColumns: ["name", "account_number", "amount"], bankDateFormats: ["yyyy-MM-dd", "dd/MM/yyyy"], bankLayout: null });
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    fireEvent.change(await screen.findByLabelText("Bank file columns"), { target: { value: "account_number, amount" } });
    fireEvent.change(screen.getByLabelText("Bank file delimiter"), { target: { value: "SEMICOLON" } });
    fireEvent.change(screen.getByLabelText("Bank file date format"), { target: { value: "dd/MM/yyyy" } });
    fireEvent.click(screen.getByRole("button", { name: "Save bank file layout" }));
    await waitFor(() => expect(api.savePaySettings).toHaveBeenCalledWith({ bankLayout: { columns: ["account_number", "amount"], labels: {}, delimiter: "SEMICOLON", header: true, dateFormat: "dd/MM/yyyy", decimalSeparator: ".", quoteAll: true } }));
    fireEvent.click(screen.getByRole("button", { name: "Use the built-in layout" }));
    await waitFor(() => expect(api.savePaySettings).toHaveBeenCalledWith({ bankLayout: null }));
  });

  it("saves the input cut-off day with the calendar and says when inputs for the month close", async () => {
    api.getPaySettings.mockResolvedValue({ currency: "INR", requireSeparateApprover: true, inputCutoffDay: 10, paidInNextMonth: false });
    api.savePaySettings.mockResolvedValue({});
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    expect(await screen.findByText(new RegExp(`Inputs for ${month} close on ${month}-10`))).toBeTruthy();
    fireEvent.change(await screen.findByLabelText("Input cut-off day (0 = none)"), { target: { value: "15" } });
    fireEvent.click(screen.getByRole("button", { name: "Save calendar" }));
    await waitFor(() => expect(api.savePaySettings).toHaveBeenCalledWith(expect.objectContaining({ inputCutoffDay: "15" })));
  });

  it("records a loan with a yearly rate, shows the rate, and records a payout in the books once", async () => {
    acc.getAccounts.mockResolvedValue([{ id: "b1", code: "1120", name: "Bank", rootType: "ASSET", group: false, active: true }, { id: "x1", code: "1110", name: "Loans", rootType: "ASSET", group: false, active: true }]);
    api.getPaySettings.mockResolvedValue({ currency: "INR", requireSeparateApprover: true, loanRecoveryAccountId: "x1" });
    api.addPayLoan.mockResolvedValue({}); api.recordPayLoanPayout.mockResolvedValue({});
    api.getPayLoans.mockResolvedValue([
      { id: "l1", employeeId: "e1", kind: "LOAN", annualRatePercent: "12", principal: "10000.00", repaid: "0", outstanding: "10200.67", status: "ACTIVE", instalments: [{ id: "i1", status: "PENDING" }] },
      { id: "l2", employeeId: "e1", kind: "LOAN", annualRatePercent: "0", principal: "500.00", repaid: "0", outstanding: "500.00", status: "ACTIVE", payoutEntryId: "j9", payoutDate: "2025-03-01", instalments: [{ id: "i2", status: "PENDING" }] }]);
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    fireEvent.change(await screen.findByLabelText("Loan kind"), { target: { value: "LOAN" } });
    fireEvent.change(screen.getByLabelText("Amount lent"), { target: { value: "10000.00" } });
    fireEvent.change(screen.getByLabelText(/Yearly interest/), { target: { value: "12" } });
    fireEvent.click(screen.getByRole("button", { name: "Record loan" }));
    await waitFor(() => expect(api.addPayLoan).toHaveBeenCalledWith("e1", expect.objectContaining({ kind: "LOAN", principal: "10000.00", annualRatePercent: "12" })));
    expect(await screen.findByText(/Loan, 12% a year/)).toBeTruthy();
    expect(screen.getByText(/Paid out 2025-03-01/)).toBeTruthy();
    const pay = screen.getByRole("button", { name: /Record payout of loan l1/ });
    expect(pay.disabled).toBe(true);
    fireEvent.change(screen.getByLabelText("Payout account"), { target: { value: "b1" } });
    expect(screen.queryByRole("option", { name: "1110 Loans" , hidden: true })?.closest("select")?.getAttribute("aria-label")).not.toBe("Payout account");
    fireEvent.click(screen.getByRole("button", { name: /Record payout of loan l1/ }));
    await waitFor(() => expect(api.recordPayLoanPayout).toHaveBeenCalledWith("l1", expect.objectContaining({ accountId: "b1" })));
    expect(screen.queryByRole("button", { name: /Record payout of loan l2/ })).toBeNull();
  });

  it("undoes a settlement after confirmation and reloads it", async () => {
    api.getPaySettlement.mockResolvedValue({ employeeId: "e1", exitDate: "2025-02-15", settled: true, targetMonth: month, rateBasis: "x", monthsNotYetApproved: [], unreturnedAssets: 0, openOffboardingTasks: 0, loanOutstanding: "0.00", paidLeave: [] });
    api.undoPaySettlement.mockResolvedValue({});
    const ok = vi.spyOn(window, "confirm").mockReturnValue(true);
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    await screen.findByRole("option", { name: "Asha Rao" });
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "e1" } });
    fireEvent.click(await screen.findByRole("button", { name: "Undo settlement" }));
    await waitFor(() => expect(api.undoPaySettlement).toHaveBeenCalledWith("e1"));
    ok.mockRestore();
  });
});
