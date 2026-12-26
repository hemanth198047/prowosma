import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent, within } from "@testing-library/react";
import { MemoryRouter, Routes, Route, Outlet } from "react-router-dom";

const api = vi.hoisted(() => ({
  assignShift: vi.fn(), attendanceCheckIn: vi.fn(), attendanceCheckOut: vi.fn(), decideAttendanceFix: vi.fn(), getAttendanceBoard: vi.fn(), getAttendanceFixes: vi.fn(), getAttendanceMonth: vi.fn(),
  getAttendanceToday: vi.fn(), getShifts: vi.fn(), getShiftRotations: vi.fn(), listEmployees: vi.fn(), requestAttendanceFix: vi.fn(), saveShift: vi.fn(),
  saveShiftRotation: vi.fn(), getUnpaidDays: vi.fn(), confirmUnpaidDays: vi.fn(),
  getWorkPlan: vi.fn(), saveWorkPlan: vi.fn(), getWorkPlanReport: vi.fn(),
}));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("../../../pages/hr/WorkPlanSection", () => ({ default: () => null }));
vi.mock("../../../pages/hr/WorkPlanReportSection", () => ({ default: () => null }));
import AttendanceView from "../../../pages/hr/AttendanceView";

const wrap = (ctx) => render(<MemoryRouter initialEntries={["/a"]}><Routes><Route element={<Outlet context={ctx} />}><Route path="/a" element={<AttendanceView />} /></Route></Routes></MemoryRouter>);

beforeEach(() => {
  vi.clearAllMocks();
  api.getAttendanceToday.mockResolvedValue({ hasShift: false }); api.getAttendanceFixes.mockResolvedValue([]);
  api.getAttendanceBoard.mockResolvedValue({ counts: { in: 0, notIn: 0, onLeave: 0 }, rows: [] });
  api.getShifts.mockResolvedValue([{ id: "s1", name: "Office", startTime: "09:00", endTime: "17:00", timezone: "UTC", graceMinutes: 5, active: true, workdays: [1, 2, 3, 4, 5], fullDayMinutes: 480, halfDayMinutes: 240 }]);
  api.getShiftRotations.mockResolvedValue([{ id: "r1", name: "Weekly", steps: ["Office", "Office"], stepDays: 7, anchorDate: "2026-03-02", active: true }]);
  api.listEmployees.mockResolvedValue({ items: [{ id: "e1", firstName: "Sam", lastName: "Lee" }] });
  api.getUnpaidDays.mockResolvedValue({ month: "2026-03", locked: false, rows: [] }); api.getAttendanceMonth.mockResolvedValue(null);
});

describe("Attendance rules", () => {
  it("shows a shift's day-length rule and sends the lengths only when HR enters them", async () => {
    api.saveShift.mockResolvedValue({});
    wrap({ admin: true, myEmployeeId: null });
    expect(await screen.findByText(/full day 480 min, half day from 240/)).toBeTruthy();
    const shiftForm = within(await screen.findByRole("form", { name: "New shift" }));
    fireEvent.change(shiftForm.getByLabelText("Name"), { target: { value: "Night" } });
    fireEvent.click(screen.getByRole("button", { name: "Save shift" }));
    await waitFor(() => expect(api.saveShift).toHaveBeenCalledTimes(1));
    expect(api.saveShift.mock.calls[0][1]).toMatchObject({ name: "Night", fullDayMinutes: "", halfDayMinutes: "" });
    fireEvent.change(shiftForm.getByLabelText("Name"), { target: { value: "Day" } });
    fireEvent.change(screen.getByLabelText("Full day, minutes (optional)"), { target: { value: "480" } });
    fireEvent.change(screen.getByLabelText("Half day from, minutes (optional)"), { target: { value: "240" } });
    fireEvent.click(screen.getByRole("button", { name: "Save shift" }));
    await waitFor(() => expect(api.saveShift).toHaveBeenCalledTimes(2));
    expect(api.saveShift.mock.calls[1][1]).toMatchObject({ fullDayMinutes: "480", halfDayMinutes: "240" });
  });
  it("assigns a rotation by its own id and a plain shift by shift id", async () => {
    api.assignShift.mockResolvedValue({});
    wrap({ admin: true, myEmployeeId: null });
    await screen.findByText(/full day 480/);
    const form = screen.getByRole("form", { name: "Assign a shift" });
    fireEvent.change(form.querySelectorAll("select")[0], { target: { value: "e1" } });
    fireEvent.change(form.querySelectorAll("select")[1], { target: { value: "r:r1" } });
    fireEvent.change(form.querySelector("input[type=date]"), { target: { value: "2026-04-01" } });
    fireEvent.click(screen.getByRole("button", { name: "Assign shift" }));
    await waitFor(() => expect(api.assignShift).toHaveBeenCalledWith("e1", { rotationId: "r1", effectiveFrom: "2026-04-01" }));
    fireEvent.change(form.querySelectorAll("select")[1], { target: { value: "s1" } });
    fireEvent.click(screen.getByRole("button", { name: "Assign shift" }));
    await waitFor(() => expect(api.assignShift).toHaveBeenLastCalledWith("e1", { shiftId: "s1", effectiveFrom: "2026-04-01" }));
  });
  it("edits an existing shift in place, sending its id and the lengths shown", async () => {
    api.saveShift.mockResolvedValue({});
    wrap({ admin: true, myEmployeeId: null });
    await screen.findByText(/full day 480/);
    fireEvent.click(screen.getByRole("button", { name: "Edit Office" }));
    const form = within(screen.getByRole("form", { name: "Edit shift" }));
    expect(form.getByLabelText("Name").value).toBe("Office");
    fireEvent.change(form.getByLabelText("Grace minutes"), { target: { value: "15" } });
    fireEvent.click(screen.getByRole("button", { name: "Update shift" }));
    await waitFor(() => expect(api.saveShift).toHaveBeenCalledWith("s1", expect.objectContaining({ name: "Office", graceMinutes: "15", fullDayMinutes: "480", halfDayMinutes: "240" })));
  });
  it("notes half days, short days and early leaving in a person's month", async () => {
    api.getAttendanceMonth.mockResolvedValue({ summary: { daysPresent: 3, lateDays: 0, absentDays: 0, leaveDays: 0, workedMinutes: 900, halfDays: 1, shortDays: 1, earlyLeaveDays: 2 },
      days: [{ date: "2026-03-09", status: "PRESENT", dayType: "HALF", earlyLeaveMinutes: 240, workedMinutes: 240 }] });
    wrap({ admin: false, myEmployeeId: "e1" });
    expect(await screen.findByText(/1 half day\. 1 short day\. Left early on 2 days\./)).toBeTruthy();
    expect(screen.getByText("PRESENT, half day, left 240 min early")).toBeTruthy();
  });
  it("shows the shift name on each day and keeps upcoming days in the month list", async () => {
    api.getAttendanceMonth.mockResolvedValue({ summary: { daysPresent: 0, lateDays: 0, absentDays: 0, leaveDays: 0, workedMinutes: 0, halfDays: 0, shortDays: 0, earlyLeaveDays: 0 },
      days: [{ date: "2026-03-09", status: "UPCOMING", shift: "Late" }, { date: "2026-03-10", status: "NO_SHIFT" }] });
    wrap({ admin: false, myEmployeeId: "e1" });
    expect(await screen.findByText("2026-03-09 (Late)")).toBeTruthy();
    expect(screen.getByText("UPCOMING")).toBeTruthy();
  });
});
