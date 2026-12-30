import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ addOvertimeRule: vi.fn(), createOvertimeRequest: vi.fn(), endOvertimeRule: vi.fn(), getOvertimeRequestPolicy: vi.fn(), getOvertimeRequests: vi.fn(), getOvertimeRules: vi.fn(), getUnapprovedOvertime: vi.fn(), overtimeRequestAction: vi.fn(), previewOvertimeRequest: vi.fn(), saveOvertimeRequestPolicy: vi.fn() }));
vi.mock("../../api/hr", () => api);
import OvertimeRequestsSection from "../../pages/hr/OvertimeRequestsSection";

const row = (o) => ({ id: "r1", date: "2026-09-30", employeeName: "Sam T", requestedMinutes: 120, overCapMinutes: 0, settleAs: "PAY", status: "PENDING_APPROVAL", ...o });
beforeEach(() => {
  vi.clearAllMocks();
  api.getOvertimeRequests.mockResolvedValue([row()]); api.getOvertimeRequestPolicy.mockResolvedValue({ roundingMode: "DOWN", unpaidBreakMinutes: 30 }); api.getOvertimeRules.mockResolvedValue([]);
});

describe("Overtime requests", () => {
  it("employees only see their own requests, with no policy or rule controls", async () => {
    render(<OvertimeRequestsSection />);
    expect(await screen.findByText("Sam T")).toBeTruthy();
    expect(api.getOvertimeRequests).toHaveBeenCalledWith({ mine: true });
    expect(api.getOvertimeRequestPolicy).not.toHaveBeenCalled();
    expect(screen.queryByText("Statutory overtime rules")).toBeNull();
  });
  it("checks a day before asking and shows time over the cap as not part of the request", async () => {
    api.previewOvertimeRequest.mockResolvedValue({ workedMinutes: 660, scheduledMinutes: 480, requestedMinutes: 120, overCapMinutes: 60, kind: "WORKDAY" });
    render(<OvertimeRequestsSection />);
    await screen.findByText("Sam T");
    fireEvent.change(screen.getByLabelText("Overtime day"), { target: { value: "2026-09-30" } });
    fireEvent.click(screen.getByText("Check"));
    expect(await screen.findByText(/60 min are over the cap and are not part of this request/)).toBeTruthy();
  });
  it("sends the request with the reason and shows the server's refusal", async () => {
    api.createOvertimeRequest.mockRejectedValueOnce({ response: { data: { message: "Attendance for that day has no check-out yet." } } }).mockResolvedValueOnce({});
    render(<OvertimeRequestsSection />);
    await screen.findByText("Sam T");
    fireEvent.change(screen.getByLabelText("Overtime day"), { target: { value: "2026-09-30" } });
    fireEvent.change(screen.getByLabelText("Take it as"), { target: { value: "COMP_LEAVE" } });
    fireEvent.click(screen.getByText("Send for approval"));
    expect(await screen.findByText(/no check-out yet/)).toBeTruthy();
    expect(api.createOvertimeRequest).toHaveBeenCalledWith({ date: "2026-09-30", settleAs: "COMP_LEAVE" });
    fireEvent.click(screen.getByText("Send for approval"));
    expect(await screen.findByText("Sent to your supervisor.")).toBeTruthy();
  });
  it("lets an administrator retry a settlement that waits for a statutory rule, and reverse a settled one", async () => {
    api.getOvertimeRequests.mockResolvedValue([row({ status: "APPROVED", settlementError: "RULE_MISSING: no verified statutory overtime rule" }), row({ id: "r2", date: "2026-10-01", status: "SETTLED", payoutMonth: "2026-10" })]);
    api.overtimeRequestAction.mockResolvedValue({});
    render(<OvertimeRequestsSection admin />);
    fireEvent.click(await screen.findByLabelText("Retry overtime 2026-09-30 Sam T"));
    await waitFor(() => expect(api.overtimeRequestAction).toHaveBeenCalledWith("r1", "retry"));
    fireEvent.change(screen.getByLabelText("Reason for reversal"), { target: { value: "Wrong day" } });
    fireEvent.click(screen.getByLabelText("Reverse overtime 2026-10-01 Sam T"));
    await waitFor(() => expect(api.overtimeRequestAction).toHaveBeenCalledWith("r2", "reverse", { reason: "Wrong day" }));
    expect(screen.getByText(/RULE_MISSING/)).toBeTruthy();
  });
  it("adds a statutory rule only with an official source and the date checked", async () => {
    api.addOvertimeRule.mockResolvedValue({});
    render(<OvertimeRequestsSection admin />);
    await screen.findByText("Statutory overtime rules");
    fireEvent.change(screen.getByLabelText("Rule jurisdiction"), { target: { value: "XX" } });
    fireEvent.change(screen.getByLabelText("Rule first day"), { target: { value: "2020-01-01" } });
    fireEvent.change(screen.getByLabelText("Minimum working-day multiplier"), { target: { value: "1.5" } });
    fireEvent.change(screen.getByLabelText("Official source address"), { target: { value: "https://example.test/act" } });
    fireEvent.change(screen.getByLabelText("Date you checked it"), { target: { value: "2026-12-01" } });
    fireEvent.click(screen.getByText("Add rule"));
    await waitFor(() => expect(api.addOvertimeRule).toHaveBeenCalledWith({ jurisdiction: "XX", workerCategory: "ANY", effectiveFrom: "2020-01-01", minWorkdayMultiplier: "1.5", sourceUrl: "https://example.test/act", verifiedOn: "2026-12-01" }));
  });
  it("shows overtime nobody asked for, with the note that nothing is deducted", async () => {
    api.getUnapprovedOvertime.mockResolvedValue({ month: "2026-10", note: "Not approved. Nothing is deducted from anyone's pay for it.", rows: [{ name: "Sam T", date: "2026-10-01", attendanceMinutes: 120, kind: "WORKDAY" }] });
    render(<OvertimeRequestsSection admin />);
    fireEvent.click(await screen.findByText("Show overtime nobody asked for"));
    expect(await screen.findByText(/Nothing is deducted/)).toBeTruthy();
    expect(screen.getByText(/Sam T on 2026-10-01: 120 min/)).toBeTruthy();
  });
});
