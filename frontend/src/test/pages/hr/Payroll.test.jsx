import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  hrStatus: vi.fn(), getPayRuns: vi.fn(), getPayComponents: vi.fn(), getPaySettings: vi.fn(), getPayAdmins: vi.fn(), listEmployees: vi.fn(), getPayAssignments: vi.fn(),
  calculatePayRun: vi.fn(), approvePayRun: vi.fn(), getRunPayslips: vi.fn(), savePayComponent: vi.fn(), savePaySettings: vi.fn(), setPayAdmin: vi.fn(), addPayAssignment: vi.fn(), getMyPayslips: vi.fn(),
}));
vi.mock("../../../api/hr", () => api);
const show = vi.hoisted(() => vi.fn());
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show }) }));

import HrLayout from "../../../pages/hr/HrLayout";
import PayrollView, { MyPayslipsView } from "../../../pages/hr/PayrollView";

const month = new Date().toISOString().slice(0, 7);
const SLIP = { id: "s1", month, employee: "Asha Rao", currency: "INR", daysInMonth: 31, payableDays: 28, lopDays: 3, gross: "40600.00", totalDeductions: "4266.00", net: "36334.00", lines: [{ name: "Basic", kind: "EARNING", basis: "monthly basic 31000.00, payable 28 of 31 days", amount: "28000.00" }] };
const RUN = { id: "r", month, status: "CALCULATED", currency: "INR", employeeCount: 1, totalGross: "40600.00", totalDeductions: "4266.00", totalNet: "36334.00", calculatedBy: "a@x.test", approvedBy: null, skipped: [{ employeeId: "e9", name: "Ravi Kumar", reason: "NO_PAY_ASSIGNMENT" }] };

function app(path, status) {
  api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: false, employeeId: "e1", payroll: { enabled: true, admin: false, workspaceAdmin: false }, ...status });
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes><Route path="/hr" element={<HrLayout />}><Route path="payroll" element={<PayrollView />} /><Route path="payslips" element={<MyPayslipsView />} /></Route></Routes>
    </MemoryRouter>
  );
}

beforeEach(() => {
  vi.clearAllMocks();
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

  it("saves a new pay version with the chosen components, and grants access only for workspace admins", async () => {
    api.addPayAssignment.mockResolvedValue({}); api.setPayAdmin.mockResolvedValue({});
    app("/hr/payroll", { payroll: { enabled: true, admin: true, workspaceAdmin: true } });
    fireEvent.change(await screen.findByLabelText("Person"), { target: { value: "e1" } });
    fireEvent.change(await screen.findByLabelText(/Monthly basic/), { target: { value: "31000.00" } });
    fireEvent.click(screen.getByRole("checkbox", { name: /HRA/ }));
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
});
