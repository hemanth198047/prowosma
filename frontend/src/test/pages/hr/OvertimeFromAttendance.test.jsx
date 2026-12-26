import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getOvertimeProposals: vi.fn(), approveOvertimeProposal: vi.fn(), getOvertimePolicy: vi.fn(), saveOvertimePolicy: vi.fn() }));
vi.mock("../../../api/hr", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import OvertimeFromAttendanceSection from "../../../pages/hr/OvertimeFromAttendanceSection";

const ROW = { employeeId: "e1", name: "Sam Lee", workdayMinutes: 120, restDayMinutes: 120, workdayHours: "2", restDayHours: "2" };
beforeEach(() => { vi.clearAllMocks(); api.getOvertimePolicy.mockResolvedValue({ workdayMultiplier: "1.5", restDayMultiplier: "2", minDailyMinutes: 30 }); });

describe("Overtime from attendance", () => {
  it("starts from the hours attendance shows and approves what the administrator enters", async () => {
    api.getOvertimeProposals.mockResolvedValue({ month: "2025-03", rows: [ROW] }); api.approveOvertimeProposal.mockResolvedValue({});
    const done = vi.fn();
    render(<OvertimeFromAttendanceSection month="2025-03" onApproved={done} />);
    const hours = await screen.findByLabelText("Working-day hours for Sam Lee");
    expect(hours.value).toBe("2");
    expect(screen.getByLabelText("Holiday and day-off hours for Sam Lee").value).toBe("2");
    fireEvent.change(hours, { target: { value: "1.5" } });
    fireEvent.click(screen.getByText("Approve Sam Lee"));
    await waitFor(() => expect(api.approveOvertimeProposal).toHaveBeenCalledWith({ employeeId: "e1", month: "2025-03", workdayHours: "1.5", restDayHours: "2" }));
    await waitFor(() => expect(done).toHaveBeenCalled());
  });
  it("shows who approved and offers approval again when that one-off was voided", async () => {
    api.getOvertimeProposals.mockResolvedValue({ month: "2025-03", rows: [{ ...ROW, approvedWorkdayHours: "3", approvedRestDayHours: "0", approvedBy: "pay@corp.test", approvalVoided: false }, { ...ROW, employeeId: "e2", name: "Ravi K", approvedWorkdayHours: "2", approvedRestDayHours: "0", approvedBy: "pay@corp.test", approvalVoided: true }] });
    render(<OvertimeFromAttendanceSection month="2025-03" />);
    expect(await screen.findByText("Approved: 3 h and 0 h by pay@corp.test")).toBeTruthy();
    expect(screen.getByText("Approve Ravi K")).toBeTruthy();
    expect(screen.queryByText("Approve Sam Lee")).toBeNull();
  });
  it("hides itself from non-administrators and says when it can't load", async () => {
    api.getOvertimeProposals.mockRejectedValue({ response: { status: 403 } });
    const { container } = render(<OvertimeFromAttendanceSection month="2025-03" />);
    await waitFor(() => expect(api.getOvertimeProposals).toHaveBeenCalled());
    await waitFor(() => expect(container.textContent).toBe(""));
  });
  it("tells the administrator when the month can't be loaded", async () => {
    api.getOvertimeProposals.mockRejectedValue({ response: { status: 500 } });
    render(<OvertimeFromAttendanceSection month="2025-03" />);
    expect(await screen.findByText("Couldn't load this month.")).toBeTruthy();
  });
  it("shows the saved multipliers and saves a change to the policy", async () => {
    api.getOvertimeProposals.mockResolvedValue({ month: "2025-03", rows: [] }); api.saveOvertimePolicy.mockResolvedValue({});
    render(<OvertimeFromAttendanceSection month="2025-03" />);
    const w = await screen.findByLabelText("Working-day multiplier");
    await waitFor(() => expect(w.value).toBe("1.5"));
    fireEvent.change(w, { target: { value: "1.75" } });
    fireEvent.click(screen.getByText("Save policy"));
    await waitFor(() => expect(api.saveOvertimePolicy).toHaveBeenCalledWith({ workdayMultiplier: "1.75", restDayMultiplier: "2", minDailyMinutes: "30" }));
  });
  it("warns about hand-entered overtime and about attendance changing after approval", async () => {
    api.getOvertimeProposals.mockResolvedValue({ month: "2025-03", rows: [{ ...ROW, manualOvertimeEntries: 1 }, { ...ROW, employeeId: "e2", name: "Ravi K", approvedWorkdayHours: "2", approvedRestDayHours: "0", approvedBy: "p", approvalVoided: false, attendanceNowShowsLess: true }] });
    render(<OvertimeFromAttendanceSection month="2025-03" />);
    expect(await screen.findByText(/Overtime was also entered by hand \(1\)\. Void it before approving/)).toBeTruthy();
    expect(screen.getByText(/Attendance now shows less than was approved/)).toBeTruthy();
  });
});
