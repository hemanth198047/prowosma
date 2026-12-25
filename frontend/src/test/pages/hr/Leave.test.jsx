import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  hrStatus: vi.fn(), getLeaveTypes: vi.fn(), saveLeaveType: vi.fn(), getHolidays: vi.fn(), addHoliday: vi.fn(), removeHoliday: vi.fn(),
  getLeaveBalances: vi.fn(), getLeaveRequests: vi.fn(), carryOverLeave: vi.fn(), requestLeave: vi.fn(), decideLeave: vi.fn(), cancelLeave: vi.fn(),
  getLeaveCalendar: vi.fn(), getEncashOptions: vi.fn(), getEncashments: vi.fn(), submitEncashment: vi.fn(), cancelEncashment: vi.fn(), approveEncashment: vi.fn(), rejectEncashment: vi.fn(), reverseEncashment: vi.fn(), getLeaveSettings: vi.fn(), saveLeaveSettings: vi.fn(), expireCarriedLeave: vi.fn(),
}));
vi.mock("../../../api/hr", () => api);

import HrLayout from "../../../pages/hr/HrLayout";
import LeaveView from "../../../pages/hr/LeaveView";
import LeaveSetupView from "../../../pages/hr/LeaveSetupView";

const REQ = { id: "r1", employee: "Asha", type: "Annual", fromDate: "2027-03-01", toDate: "2027-03-03", halfDay: false, days: 3, status: "PENDING", reason: "Trip" };

function app(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes><Route path="/hr" element={<HrLayout />}>
        <Route path="leave" element={<LeaveView />} /><Route path="leave-setup" element={<LeaveSetupView />} />
      </Route></Routes>
    </MemoryRouter>
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  api.getLeaveCalendar.mockResolvedValue({ away: [], holidays: [], weekendDays: [6, 7] }); api.getEncashments.mockResolvedValue([]); api.getEncashOptions.mockResolvedValue([]); api.getLeaveSettings.mockResolvedValue({ weekendDays: [6, 7] });
  api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: false, employeeId: "e1" });
  api.getLeaveTypes.mockResolvedValue([{ id: "t1", name: "Annual", daysPerYear: 10, active: true }]);
  api.getLeaveBalances.mockResolvedValue([{ typeId: "t1", type: "Annual", available: 7, pending: 3, used: 0, entitled: 10 }]);
  api.getLeaveRequests.mockImplementation(async ({ scope }) => (scope === "team" ? [] : [{ ...REQ, employee: "Me" }]));
  api.getHolidays.mockResolvedValue([{ id: "h1", date: "2027-01-26", name: "Republic Day" }]);
});

describe("Leave", () => {
  it("shows balances and my requests, and cancels a waiting request", async () => {
    api.cancelLeave.mockResolvedValue({});
    app("/hr/leave");
    expect(await screen.findByText("My balances for " + new Date().getFullYear())).toBeTruthy();
    expect(await screen.findAllByText("Waiting")).toHaveLength(2);   // the column and this request
    fireEvent.click(screen.getByText("Cancel"));
    await waitFor(() => expect(api.cancelLeave).toHaveBeenCalledWith("r1"));
  });
  it("requests leave, and a half day is sent as one day", async () => {
    api.requestLeave.mockResolvedValue({});
    app("/hr/leave");
    await screen.findByText("Annual", { selector: "option" });
    fireEvent.change(screen.getByLabelText("Type"), { target: { value: "t1" } });
    fireEvent.change(screen.getByLabelText("From"), { target: { value: "2027-03-01" } });
    fireEvent.click(screen.getByLabelText("Half day"));
    expect(screen.queryByLabelText("To")).toBeNull();
    fireEvent.click(screen.getByText("Request leave", { selector: "button" }));
    await waitFor(() => expect(api.requestLeave).toHaveBeenCalledWith({ typeId: "t1", fromDate: "2027-03-01", toDate: "2027-03-01", halfDay: true, reason: undefined }));
  });
  it("shows why a request was refused", async () => {
    api.requestLeave.mockRejectedValue({ response: { data: { message: "You have 1.0 day(s) of Annual left, and this needs 3.0." } } });
    app("/hr/leave");
    await screen.findByText("Annual", { selector: "option" });
    fireEvent.change(screen.getByLabelText("Type"), { target: { value: "t1" } });
    fireEvent.change(screen.getByLabelText("From"), { target: { value: "2027-03-01" } });
    fireEvent.click(screen.getByText("Request leave", { selector: "button" }));
    expect(await screen.findByText(/You have 1.0 day/)).toBeTruthy();
  });
  it("lets a manager approve or decline what is waiting for them", async () => {
    api.getLeaveRequests.mockImplementation(async ({ scope }) => (scope === "team" ? [REQ] : []));
    api.decideLeave.mockResolvedValue({});
    app("/hr/leave");
    fireEvent.click(await screen.findByText("Approve"));
    await waitFor(() => expect(api.decideLeave).toHaveBeenCalledWith("r1", true));
    fireEvent.click(screen.getByText("Decline"));
    await waitFor(() => expect(api.decideLeave).toHaveBeenCalledWith("r1", false));
  });
  it("tells someone without an employee record why they can't request", async () => {
    api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: false, employeeId: null });
    app("/hr/leave");
    expect(await screen.findByText(/don't have an employee record yet/)).toBeTruthy();
    expect(screen.queryByLabelText("Request leave")).toBeNull();
  });
  it("offers a retry when leave can't load", async () => {
    api.getLeaveTypes.mockRejectedValue(new Error("down"));
    app("/hr/leave"); expect(await screen.findByText("Couldn't load leave.")).toBeTruthy();
    api.getLeaveTypes.mockResolvedValue([{ id: "t1", name: "Annual", daysPerYear: 10, active: true }]);
    fireEvent.click(screen.getByText("Retry")); expect(await screen.findByText("Annual", { selector: "option" })).toBeTruthy();
  });
});

describe("Leave setup", () => {
  it("sets monthly accrual and a carry-over limit, and runs the year-end carry-over", async () => {
    api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: true, employeeId: null });
    api.saveLeaveType.mockResolvedValue({}); api.carryOverLeave.mockResolvedValue({ daysCarried: 7.5, people: 3 });
    app("/hr/leave-setup");
    fireEvent.change(await screen.findByLabelText("Name", { selector: "form[aria-label='New leave type'] input" }), { target: { value: "Casual" } });
    fireEvent.change(screen.getByLabelText("Days per year"), { target: { value: "12" } });
    fireEvent.change(screen.getByLabelText("Earned"), { target: { value: "MONTHLY" } });
    fireEvent.change(screen.getByLabelText("Most days carried over"), { target: { value: "5" } });
    fireEvent.click(screen.getByText("Add leave type"));
    await waitFor(() => expect(api.saveLeaveType).toHaveBeenCalledWith(null, { name: "Casual", daysPerYear: "12", accrual: "MONTHLY", carryOverMax: "5", carryExpiryMonth: "0", encashMax: "0", encashKeep: "0" }));
    fireEvent.click(screen.getByText(/^Carry over into/));
    await waitFor(() => expect(api.carryOverLeave).toHaveBeenCalledWith(new Date().getFullYear()));
  });
  it("is for administrators only", async () => {
    app("/hr/leave-setup"); expect(await screen.findByText("Only HR administrators can change this.")).toBeTruthy();
    expect(screen.queryByText("Leave setup", { selector: "a" })).toBeNull();
  });
  it("adds a leave type and a holiday, and removes a holiday", async () => {
    api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: true, employeeId: null });
    api.saveLeaveType.mockResolvedValue({}); api.addHoliday.mockResolvedValue({}); api.removeHoliday.mockResolvedValue({});
    app("/hr/leave-setup");
    fireEvent.change(await screen.findByLabelText("Name", { selector: "form[aria-label='New leave type'] input" }), { target: { value: "Sick" } });
    fireEvent.change(screen.getByLabelText("Days per year"), { target: { value: "6" } });
    fireEvent.click(screen.getByText("Add leave type"));
    await waitFor(() => expect(api.saveLeaveType).toHaveBeenCalledWith(null, { name: "Sick", daysPerYear: "6", accrual: "UPFRONT", carryOverMax: "0", carryExpiryMonth: "0", encashMax: "0", encashKeep: "0" }));
    fireEvent.change(screen.getByLabelText("Date"), { target: { value: "2027-08-15" } });
    fireEvent.change(screen.getByLabelText("Name", { selector: "form[aria-label='New holiday'] input" }), { target: { value: "Independence Day" } });
    fireEvent.click(screen.getByText("Add holiday"));
    await waitFor(() => expect(api.addHoliday).toHaveBeenCalledWith({ date: "2027-08-15", name: "Independence Day" }));
    fireEvent.click(screen.getByText("Remove"));
    await waitFor(() => expect(api.removeHoliday).toHaveBeenCalledWith("h1"));
  });
});

describe("Leave setup: weekly days off and lapse", () => {
  it("saves the weekly days off the person ticked", async () => {
    api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: true, employeeId: "e1" });
    api.getLeaveSettings.mockResolvedValue({ weekendDays: [6, 7] });
    api.saveLeaveSettings.mockResolvedValue({});
    app("/hr/leave-setup");
    fireEvent.click(await screen.findByLabelText("Friday"));
    fireEvent.click(screen.getByLabelText("Sunday"));
    fireEvent.click(screen.getByText("Save days off"));
    await waitFor(() => expect(api.saveLeaveSettings).toHaveBeenCalledWith({ weekendDays: [5, 6] }));
  });
  it("runs the lapse of carried days for this year", async () => {
    api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: true, employeeId: "e1" });
    api.expireCarriedLeave.mockResolvedValue({ daysLapsed: 4, people: 1 });
    app("/hr/leave-setup");
    fireEvent.click(await screen.findByText("Lapse carried days"));
    await waitFor(() => expect(api.expireCarriedLeave).toHaveBeenCalledWith(new Date().getFullYear()));
  });

  it("gives a payroll administrator who is not an HR administrator the pay-out queue", async () => {
    api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: false, employeeId: "e1", payroll: { enabled: true, admin: true } });
    api.getEncashments.mockImplementation((scope) => Promise.resolve(scope === "all" ? [{ id: "x1", employee: "Asha", employeeId: "e9", type: "Annual", days: "3", status: "SUBMITTED", year: 2027 }] : []));
    app("/hr/leave");
    expect(await screen.findByRole("button", { name: "Approve" })).toBeInTheDocument();
    expect(api.getEncashments).toHaveBeenCalledWith("all");
  });
  it("does not load the pay-out queue for an HR administrator who is not a payroll administrator", async () => {
    api.hrStatus.mockResolvedValue({ enabled: true, allowed: true, admin: true, employeeId: "e1", payroll: { enabled: true, admin: false } });
    app("/hr/leave");
    await waitFor(() => expect(api.getEncashOptions).toHaveBeenCalled());
    expect(api.getEncashments).not.toHaveBeenCalledWith("all");
  });
});
