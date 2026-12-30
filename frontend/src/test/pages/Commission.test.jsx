import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getCommissionPlans: vi.fn(), saveCommissionPlan: vi.fn(), searchCommissionInvoices: vi.fn(), getSalesCredits: vi.fn(), addSalesCredit: vi.fn(), voidSalesCredit: vi.fn(), getCommissionStatements: vi.fn(), calculateCommission: vi.fn(), commissionAction: vi.fn(), listEmployees: vi.fn(), getCommissionStatement: vi.fn(), getHrDepartments: vi.fn(), getHrDesignations: vi.fn() }));
vi.mock("../../api/hr", () => api);
import CommissionSection from "../../pages/hr/CommissionSection";

const stmt = (o) => ({ id: "s1", employeeName: "Sam T", planName: "Sales", period: "2026-11", netSales: "50000", commission: "1000", status: "DRAFT", ...o });
beforeEach(() => {
  vi.clearAllMocks();
  api.getCommissionPlans.mockResolvedValue([{ id: "p1", name: "Sales", tierMode: "MARGINAL", tiers: [{ from: "0", ratePercent: "2" }], payoutPeriod: "MONTHLY", taxable: true, effectiveFrom: "2026-01", active: true }]);
  api.getSalesCredits.mockResolvedValue([]); api.searchCommissionInvoices.mockResolvedValue([{ id: "i1", label: "INV-1", partyName: "Acme" }]);
  api.listEmployees.mockResolvedValue([{ id: "e1", firstName: "Sam", lastName: "T" }]);
  api.getCommissionStatements.mockResolvedValue([stmt()]);
  api.getHrDepartments.mockResolvedValue([{ id: "dp1", name: "Sales" }]); api.getHrDesignations.mockResolvedValue([{ id: "d1", title: "Rep" }]);
});

describe("Commission section", () => {
  it("lists plans and statements and sends a draft for approval", async () => {
    api.commissionAction.mockResolvedValue({});
    render(<CommissionSection />);
    expect(await screen.findByText(/MARGINAL 0\+ 2%/)).toBeTruthy();
    fireEvent.click(await screen.findByLabelText("Send for approval Sam T 2026-11"));
    await waitFor(() => expect(api.commissionAction).toHaveBeenCalledWith("s1", "submit"));
    expect(await screen.findByText("Sent to the manager.")).toBeTruthy();
  });
  it("makes the company choose whether commission is taxable and shows the server's refusal", async () => {
    api.saveCommissionPlan.mockRejectedValue({ response: { data: { message: "Say whether this commission is taxable." } } });
    render(<CommissionSection />);
    await screen.findByText(/MARGINAL/);
    expect(screen.getByLabelText("Is commission taxable").value).toBe("");
    fireEvent.change(screen.getByLabelText("Plan name"), { target: { value: "Q" } });
    fireEvent.change(screen.getByLabelText("Is commission taxable"), { target: { value: "false" } });
    fireEvent.change(screen.getByLabelText("First month"), { target: { value: "2026-12" } });
    fireEvent.change(screen.getByLabelText("Tier 1 rate percent"), { target: { value: "3" } });
    fireEvent.click(screen.getByText("Add plan"));
    await waitFor(() => expect(api.saveCommissionPlan).toHaveBeenCalled());
    expect(api.saveCommissionPlan.mock.calls[0][1]).toMatchObject({ name: "Q", taxable: "false", effectiveFrom: "2026-12", tiers: [{ from: "0", ratePercent: "3" }] });
    expect(await screen.findByText(/Say whether/)).toBeTruthy();
  });
  it("credits a sale to a person with a split", async () => {
    api.addSalesCredit.mockResolvedValue({});
    render(<CommissionSection />);
    await screen.findByText(/MARGINAL/);
    fireEvent.change(screen.getByLabelText("Invoice"), { target: { value: "i1" } });
    fireEvent.change(screen.getByLabelText("Credited person"), { target: { value: "e1" } });
    fireEvent.change(screen.getByLabelText("Split percent"), { target: { value: "60" } });
    fireEvent.click(screen.getByText("Credit sale"));
    await waitFor(() => expect(api.addSalesCredit).toHaveBeenCalledWith({ invoiceId: "i1", employeeId: "e1", splitPercent: "60" }));
  });
  it("offers reversal confirmation only for a requested reversal", async () => {
    api.getCommissionStatements.mockResolvedValue([stmt({ status: "REVERSAL_REQUESTED" })]);
    api.commissionAction.mockResolvedValue({});
    render(<CommissionSection />);
    fireEvent.click(await screen.findByLabelText("Confirm reversal Sam T 2026-11"));
    await waitFor(() => expect(api.commissionAction).toHaveBeenCalledWith("s1", "reverse/confirm"));
    expect(screen.queryByLabelText("Send for approval Sam T 2026-11")).toBeNull();
  });
  it("sends the line the way people count it (line 1 is index 0) and the plan's role, team and product scope", async () => {
    api.addSalesCredit.mockResolvedValue({}); api.saveCommissionPlan.mockResolvedValue({});
    render(<CommissionSection />);
    await screen.findByText(/MARGINAL/);
    fireEvent.change(screen.getByLabelText("Invoice"), { target: { value: "i1" } });
    fireEvent.change(screen.getByLabelText("Credited person"), { target: { value: "e1" } });
    fireEvent.change(screen.getByLabelText("Invoice line number (blank for whole invoice)"), { target: { value: "1" } });
    fireEvent.click(screen.getByText("Credit sale"));
    await waitFor(() => expect(api.addSalesCredit).toHaveBeenCalledWith({ invoiceId: "i1", employeeId: "e1", splitPercent: "100", lineIndex: 0 }));
    fireEvent.change(screen.getByLabelText("Plan name"), { target: { value: "Team plan" } });
    fireEvent.change(screen.getByLabelText("Is commission taxable"), { target: { value: "true" } });
    fireEvent.change(screen.getByLabelText("First month"), { target: { value: "2026-12" } });
    fireEvent.change(screen.getByLabelText("Tier 1 rate percent"), { target: { value: "3" } });
    fireEvent.change(screen.getByLabelText("Product tags (comma separated, blank = all)"), { target: { value: "widgets, gadgets" } });
    const teams = screen.getByLabelText("Teams this plan covers"); teams.options[0].selected = true; fireEvent.change(teams);
    fireEvent.click(screen.getByText("Add plan"));
    await waitFor(() => expect(api.saveCommissionPlan).toHaveBeenCalled());
    expect(api.saveCommissionPlan.mock.calls[0][1]).toMatchObject({ productTags: ["widgets", "gadgets"], departmentIds: ["dp1"] });
  });
  it("defaults the statement period to the month before, even at a year end", async () => {
    vi.useFakeTimers({ toFake: ["Date"] }); vi.setSystemTime(new Date(2027, 0, 31, 10));
    render(<CommissionSection />);
    expect((await screen.findByLabelText("Period")).value).toBe("2026-12");
    vi.setSystemTime(new Date(2026, 11, 31, 10)); vi.useRealTimers();
  });
  it("shows the workings and counted lines of a statement", async () => {
    api.getCommissionStatement.mockResolvedValue(stmt({ workings: ["50000 at 2% = 1000"], lines: [{ date: "2026-11-10", type: "RECEIPT", document: "INV-1", amount: "50000" }] }));
    render(<CommissionSection />);
    fireEvent.click(await screen.findByLabelText("Show workings Sam T 2026-11"));
    expect(await screen.findByText(/50000 at 2% = 1000/)).toBeTruthy();
    expect(screen.getByText("RECEIPT")).toBeTruthy();
  });
});
