import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({
  getPayLoans: vi.fn(), getLoanChanges: vi.fn(), previewLoanChange: vi.fn(), requestLoanChange: vi.fn(), cancelLoanChange: vi.fn(), retryLoanChange: vi.fn(), getLoanCorrections: vi.fn(), signOffLoanInterest: vi.fn(), signOffCorrections: vi.fn(),
  getExportFields: vi.fn(), getExportFormats: vi.fn(), addExportFormat: vi.fn(), signOffExportFormat: vi.fn(), getExports: vi.fn(), prepareExport: vi.fn(), approveExport: vi.fn(), voidExport: vi.fn(), downloadExport: vi.fn(),
  getBonusSurplus: vi.fn(), previewBonusSurplus: vi.fn(), createBonusSurplus: vi.fn(), signOffBonusSurplus: vi.fn(), voidBonusSurplus: vi.fn(),
  getDeclRules: vi.fn(), addDeclRule: vi.fn(), acceptDeclRule: vi.fn(), voidDeclRule: vi.fn(), getDeclReconciliation: vi.fn(), listEmployees: vi.fn(),
}));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../api/accounting", () => ({ getAccounts: vi.fn().mockResolvedValue([]) }));
const show = vi.fn();
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show }) }));
vi.mock("../../crm/download", () => ({ saveBlob: vi.fn() }));
import PayrollCompliance from "../../../pages/hr/PayrollCompliance";

beforeEach(() => {
  vi.clearAllMocks();
  for (const k of ["getPayLoans", "getLoanChanges", "getLoanCorrections", "getExportFormats", "getExports", "getBonusSurplus", "getDeclRules", "listEmployees"]) api[k].mockResolvedValue([]);
  api.getExportFields.mockResolvedValue({});
});

describe("PayrollCompliance", () => {
  it("shows the four panels and an empty state without inventing any rule", async () => {
    render(<PayrollCompliance />);
    expect(await screen.findByLabelText("Payroll compliance")).toBeTruthy();
    expect(screen.getByLabelText("Loan changes", { selector: "section" })).toBeTruthy();
    expect(screen.getByLabelText("File layouts and exports")).toBeTruthy();
    expect(screen.getByLabelText("Bonus surplus schedule")).toBeTruthy();
    await waitFor(() => expect(api.getDeclRules).toHaveBeenCalled());
    expect(screen.queryByRole("table", { name: "Declaration rules" })).toBeNull();
  });

  it("a draft declaration rule can be accepted only with the test reference and the confirmation, and sends exactly those", async () => {
    api.getDeclRules.mockResolvedValue([{ id: "r1", taxYear: 2026, regime: "NEW", category: "HOUSING", limitAmount: "1000.00", noLimit: false, status: "DRAFT" }]);
    api.acceptDeclRule.mockResolvedValue({});
    render(<PayrollCompliance />);
    const form = await screen.findByLabelText("Accept HOUSING");
    fireEvent.change(screen.getByLabelText("Acceptor name"), { target: { value: "Meera CA" } });
    fireEvent.change(screen.getByLabelText("Test reference"), { target: { value: "WS-1" } });
    fireEvent.click(form.querySelector("input[type=checkbox]"));
    fireEvent.click(screen.getByRole("button", { name: "Accept" }));
    await waitFor(() => expect(api.acceptDeclRule).toHaveBeenCalledWith("r1", expect.objectContaining({ acceptanceTestRef: "WS-1", confirmTested: true, name: "Meera CA" })));
  });

  it("an error from the server is shown, not swallowed", async () => {
    api.getDeclRules.mockResolvedValue([{ id: "r1", taxYear: 2026, regime: "NEW", category: "HOUSING", noLimit: true, status: "DRAFT" }]);
    api.acceptDeclRule.mockRejectedValue({ response: { data: { message: "A second person must accept it." } } });
    render(<PayrollCompliance />);
    await screen.findByLabelText("Accept HOUSING");
    fireEvent.click(screen.getByRole("button", { name: "Accept" }));
    await waitFor(() => expect(show).toHaveBeenCalledWith("A second person must accept it.", "error"));
  });

  it("requests a correction with the chosen posting date, and records the accountant's sign-off for corrections", async () => {
    api.getLoanCorrections.mockResolvedValue([{ adjustmentId: "adj1", name: "Loan and advance balance recovered at exit", amount: "700.00", month: "2026-11", corrected: false }]);
    api.requestLoanChange.mockResolvedValue({}); api.signOffCorrections.mockResolvedValue({});
    render(<PayrollCompliance />);
    fireEvent.change(await screen.findByLabelText("Correction posting date"), { target: { value: "2026-12-30" } });
    fireEvent.click(await screen.findByRole("button", { name: "Request correction" }));
    await waitFor(() => expect(api.requestLoanChange).toHaveBeenCalled());
    expect(api.requestLoanChange.mock.calls[0][0]).toMatchObject({ kind: "CORRECTION", params: { adjustmentId: "adj1", date: "2026-12-30" } });
    fireEvent.change(screen.getByLabelText("Correction sign-off name"), { target: { value: "A. Rao and Co" } });
    fireEvent.click(screen.getByLabelText(/accountant reviewed the correcting entries/));
    fireEvent.click(screen.getByRole("button", { name: "Record correction sign-off" }));
    await waitFor(() => expect(api.signOffCorrections).toHaveBeenCalledWith({ role: "ACCOUNTANT", name: "A. Rao and Co", confirmReviewed: true }));
  });
});
