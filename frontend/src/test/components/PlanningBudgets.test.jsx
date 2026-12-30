import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent, within } from "@testing-library/react";

const api = vi.hoisted(() => ({ bdList: vi.fn(), bdCreate: vi.fn(), bdGet: vi.fn(), bdSettings: vi.fn(), bdNewVersion: vi.fn(), bdVersion: vi.fn(), bdLines: vi.fn(), bdStep: vi.fn(), bdVariance: vi.fn() }));
const acc = vi.hoisted(() => ({ getAccounts: vi.fn() }));
vi.mock("../../api/ops", () => api);
vi.mock("../../api/accounting", () => acc);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import PlanningBudgets from "../../components/PlanningBudgets";

const BUDGET = { id: "b1", name: "FY2026", type: "ANNUAL", startMonth: "2026-01", legalEntity: "ACME", basis: "CASH", currency: "INR", effectiveVersion: 1, owners: { Sales: "a@x.test" }, basisNote: "pending an accountant's confirmation (KI-119)",
  versions: [{ id: "v1", version: 1, scenario: "Base", status: "SUBMITTED", totalIncome: "1000.00", totalExpense: "400.00" }, { id: "v2", version: 2, scenario: "Base", status: "DRAFT", totalIncome: "0.00", totalExpense: "0.00" }] };

beforeEach(() => {
  vi.clearAllMocks();
  api.bdList.mockResolvedValue([{ id: "b1", name: "FY2026", type: "ANNUAL", startMonth: "2026-01", legalEntity: "ACME", basis: "CASH", effectiveVersion: 1, versionCount: 2 }]);
  api.bdGet.mockResolvedValue(BUDGET); api.bdStep.mockResolvedValue({}); api.bdCreate.mockResolvedValue({});
  acc.getAccounts.mockResolvedValue([{ id: "a1", code: "4100", name: "Sales", rootType: "INCOME", group: false }, { id: "g", code: "4000", name: "Income", rootType: "INCOME", group: true }]);
  api.bdVersion.mockResolvedValue({ id: "v2", version: 2, scenario: "Base", status: "DRAFT", monthsCount: 12, lines: [] });
  api.bdLines.mockResolvedValue({});
});

describe("PlanningBudgets", () => {
  it("lists budgets and creates one", async () => {
    render(<PlanningBudgets manager />);
    expect(await screen.findByText("FY2026")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "FY2027" } });
    fireEvent.click(screen.getByRole("button", { name: "Create budget" }));
    await waitFor(() => expect(api.bdCreate).toHaveBeenCalledWith(expect.objectContaining({ name: "FY2027" })));
  });

  it("offers the workflow step that fits each status, warns about the cash basis, and sends lines", async () => {
    render(<PlanningBudgets manager />);
    fireEvent.click(await screen.findByRole("button", { name: "Open" }));
    expect(await screen.findByText(/KI-119/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Validate (finance)" }));
    await waitFor(() => expect(api.bdStep).toHaveBeenCalledWith("b1", "v1", "validate"));
    expect(screen.getByRole("button", { name: "Submit" })).toBeTruthy();
    fireEvent.click(screen.getAllByRole("button", { name: "Lines" })[1]);
    const sec = within(await screen.findByLabelText("Version lines"));
    fireEvent.change(await sec.findByLabelText(/Department/), { target: { value: "Sales" } });
    fireEvent.change(sec.getByLabelText(/Account/), { target: { value: "a1" } });
    fireEvent.change(sec.getByLabelText("Same amount every month"), { target: { value: "100" } });
    fireEvent.click(sec.getByRole("button", { name: "Replace this department's lines" }));
    await waitFor(() => expect(api.bdLines).toHaveBeenCalledWith("b1", "v2", expect.objectContaining({ department: "Sales", lines: [expect.objectContaining({ accountId: "a1", amounts: Array(12).fill("100") })] })));
  });

  it("shows the variance with alerts and says actuals are by account only", async () => {
    api.bdVariance.mockResolvedValue({ version: 1, monthsCompared: 12, alertPercent: 10, basisNote: null, dimensions: "Actuals are compared by account.", rows: [{ accountId: "a1", accountCode: "4100", accountName: "Sales", budget: "12000.00", actual: "1000.00", variance: "-11000.00", variancePercent: "-91.7", alert: true, unfavourable: true }] });
    render(<PlanningBudgets manager />);
    fireEvent.click(await screen.findByRole("button", { name: "Open" }));
    fireEvent.click(await screen.findByRole("button", { name: "Show variance against actuals" }));
    expect(await screen.findByText("Unfavourable")).toBeTruthy();
    expect(screen.getByText(/compared by account/)).toBeTruthy();
  });
});
