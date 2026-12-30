import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import UnassignedTime from "../../components/timeplan/UnassignedTime";

const api = vi.hoisted(() => ({ tpUnassigned: vi.fn(), tpUnassignedReport: vi.fn(), tpAttributionHistory: vi.fn(), tpPreviewMapping: vi.fn(), tpApplyMapping: vi.fn(), tpUndoMapping: vi.fn() }));
vi.mock("../../api/ops", () => api);
vi.mock("../../api/team", () => ({ getTeamMembers: vi.fn().mockResolvedValue({ data: [{ email: "a@x.com", name: "Asha" }] }) }));
const fail = vi.fn(), show = vi.fn();

beforeEach(() => {
  vi.clearAllMocks();
  api.tpUnassigned.mockResolvedValue({ count: 2, minutes: 100, billableMinutes: 90, invoicedEntries: 1, truncated: false, entries: [
    { taskId: "t1", logId: "l1", taskTitle: "Spec", loggedAt: "2025-11-12T10:00", minutes: 90, billable: true },
    { taskId: "t1", logId: "l2", taskTitle: "Old invoiced", loggedAt: "2025-11-13T10:00", minutes: 10, billable: false, invoiced: true }] });
  api.tpUnassignedReport.mockResolvedValue({ byProject: [{ projectId: "p1", entries: 2, minutes: 100, billableMinutes: 90 }], note: "Unresolved entries are excluded." });
  api.tpAttributionHistory.mockResolvedValue([{ id: "h1", batch: "b1", at: "2026-12-01", email: "a@x.com", evidence: "Rota", by: "o@x.com", undone: false }]);
});

describe("Unassigned time", () => {
  it("previews first, then maps with a reason, and invoiced entries can't be picked", async () => {
    api.tpPreviewMapping.mockResolvedValue({ okCount: 1, problemCount: 0, minutes: 90, rows: [{ ok: true, logId: "l1" }] });
    api.tpApplyMapping.mockResolvedValue({ applied: 1, skipped: 0, batch: "abcdefgh1234", rows: [] });
    render(<UnassignedTime fail={fail} show={show} />);
    expect(await screen.findByText(/2 entries/)).toBeTruthy();
    expect(screen.getByLabelText(/Pick Old invoiced/).disabled).toBe(true);
    expect(screen.getByText(/Nothing is guessed or deleted/)).toBeTruthy();
    fireEvent.click(screen.getByLabelText(/Pick Spec/));
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "a@x.com" } });
    fireEvent.change(screen.getByLabelText("What shows they did the work"), { target: { value: "Paper sheet week 46" } });
    fireEvent.click(screen.getByRole("button", { name: "Preview" }));
    await waitFor(() => expect(api.tpPreviewMapping).toHaveBeenCalledWith({ mappings: [{ taskId: "t1", logId: "l1", email: "a@x.com", evidenceType: "TIMESHEET_RECORD", evidence: "Paper sheet week 46" }] }));
    expect(await screen.findByText(/1 can be mapped/)).toBeTruthy();
    expect(api.tpApplyMapping).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText("Why are these being mapped"), { target: { value: "Clean-up of 2025 entries" } });
    fireEvent.click(screen.getByRole("button", { name: "Map 1 entries" }));
    await waitFor(() => expect(api.tpApplyMapping).toHaveBeenCalled());
    expect(api.tpApplyMapping.mock.calls[0][0].reason).toBe("Clean-up of 2025 entries");
  });

  it("lists problems from the preview and offers no apply when nothing can be mapped", async () => {
    api.tpPreviewMapping.mockResolvedValue({ okCount: 0, problemCount: 1, minutes: 0, rows: [{ ok: false, logId: "l1", taskTitle: "Spec", message: "That person's timesheet for the week is locked." }] });
    render(<UnassignedTime fail={fail} show={show} />);
    await screen.findByText(/2 entries/);
    fireEvent.click(screen.getByLabelText(/Pick Spec/));
    fireEvent.change(screen.getByLabelText("Person"), { target: { value: "a@x.com" } });
    fireEvent.change(screen.getByLabelText("What shows they did the work"), { target: { value: "Calendar entry" } });
    fireEvent.click(screen.getByRole("button", { name: "Preview" }));
    expect(await screen.findByText(/timesheet for the week is locked/)).toBeTruthy();
    expect(screen.queryByRole("button", { name: /^Map \d/ })).toBeNull();
  });

  it("undoes a batch with a reason", async () => {
    api.tpUndoMapping.mockResolvedValue({ undone: 1 }); vi.spyOn(window, "prompt").mockReturnValue("Wrong person");
    render(<UnassignedTime fail={fail} show={show} />);
    fireEvent.click(await screen.findByRole("button", { name: "Undo batch" }));
    await waitFor(() => expect(api.tpUndoMapping).toHaveBeenCalledWith("b1", { reason: "Wrong person" }));
  });
});
