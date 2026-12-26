import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ approvePayChangeBatch: vi.fn(), rejectPayChangeBatch: vi.fn(), getPayChanges: vi.fn(), importPayChanges: vi.fn(), approvePayChange: vi.fn(), rejectPayChange: vi.fn(), withdrawPayChange: vi.fn() }));
vi.mock("../../api/hr", () => api);
import PayChangesSection from "../../pages/hr/PayChangesSection";

const row = { id: "c1", employeeName: "Ann T", effectiveMonth: "2025-08", monthlyBasic: "35000", proposedBy: "a@x.test", items: [{ name: "Transport", amount: "90000.00" }], current: { monthlyBasic: "30000", items: [] }, currentChanged: false };
beforeEach(() => { vi.clearAllMocks(); api.getPayChanges.mockResolvedValue({ changes: [row], total: 1, truncated: false }); });

describe("Pay changes", () => {
  it("lists waiting changes and approves one, refreshing", async () => {
    api.approvePayChange.mockResolvedValue({});
    const applied = vi.fn();
    render(<PayChangesSection approvalOn onApplied={applied} />);
    expect(await screen.findByText("Ann T")).toBeTruthy();
    fireEvent.click(screen.getByText("Approve"));
    await waitFor(() => expect(api.approvePayChange).toHaveBeenCalledWith("c1"));
    expect(await screen.findByText(/approved and applied/)).toBeTruthy();
    expect(applied).toHaveBeenCalled();
  });
  it("shows the server's refusal when the proposer tries to approve", async () => {
    api.approvePayChange.mockRejectedValue({ response: { data: { message: "You proposed this change, so another payroll administrator has to approve it." } } });
    render(<PayChangesSection approvalOn />);
    fireEvent.click(await screen.findByText("Approve"));
    expect(await screen.findByText(/another payroll administrator/)).toBeTruthy();
  });
  it("asks for a reason before rejecting and sends it", async () => {
    api.rejectPayChange.mockResolvedValue({});
    vi.spyOn(window, "prompt").mockReturnValue("Too high");
    render(<PayChangesSection approvalOn />);
    fireEvent.click(await screen.findByText("Reject"));
    await waitFor(() => expect(api.rejectPayChange).toHaveBeenCalledWith("c1", "Too high"));
  });
  it("does not reject when the reason prompt is cancelled", async () => {
    vi.spyOn(window, "prompt").mockReturnValue(null);
    render(<PayChangesSection approvalOn />);
    fireEvent.click(await screen.findByText("Reject"));
    expect(api.rejectPayChange).not.toHaveBeenCalled();
  });
  it("imports rows and says whether they were applied or proposed", async () => {
    api.importPayChanges.mockResolvedValue({ proposed: 2 });
    render(<PayChangesSection approvalOn />);
    await screen.findByText("Ann T");
    fireEvent.change(screen.getByLabelText("Pay rows"), { target: { value: "E1,2025-09,1000" } });
    fireEvent.submit(screen.getByRole("form", { hidden: true, name: "Import pay changes" }));
    expect(await screen.findByText(/2 change\(s\) sent for approval/)).toBeTruthy();
    expect(api.importPayChanges).toHaveBeenCalledWith({ csv: "E1,2025-09,1000" });
  });
  it("keeps the rows and shows the row message when the file is refused", async () => {
    api.importPayChanges.mockRejectedValue({ response: { data: { message: "Nothing was saved. row 2: x" } } });
    render(<PayChangesSection approvalOn={false} />);
    await screen.findByText("Ann T");
    fireEvent.change(screen.getByLabelText("Pay rows"), { target: { value: "bad" } });
    fireEvent.submit(screen.getByRole("form", { hidden: true, name: "Import pay changes" }));
    expect(await screen.findByText(/row 2/)).toBeTruthy();
    expect(screen.getByLabelText("Pay rows").value).toBe("bad");
  });
  it("shows the approver the components and the current pay beside the proposal", async () => {
    render(<PayChangesSection approvalOn />);
    expect(await screen.findByText(/35000; Transport 90000.00/)).toBeTruthy();
    expect(screen.getByText(/30000; no components/)).toBeTruthy();
  });
  it("warns when the pay changed since it was proposed", async () => {
    api.getPayChanges.mockResolvedValue({ changes: [{ ...row, currentChanged: true }], total: 1, truncated: false });
    render(<PayChangesSection approvalOn />);
    expect(await screen.findByText(/Pay changed since this was proposed/)).toBeTruthy();
  });
  it("shows the real size of a file, reviews all its rows first, then decides the whole file", async () => {
    api.getPayChanges.mockImplementation((status, batch) => Promise.resolve(batch
      ? { changes: [{ ...row, batchId: "b1" }], total: 305, truncated: false, files: [{ batchId: "b1", count: 305 }] }
      : { changes: [{ ...row, batchId: "b1" }], total: 305, truncated: true, files: [{ batchId: "b1", count: 305 }] }));
    api.approvePayChangeBatch.mockResolvedValue({ applied: 305, failed: 0, messages: [] });
    render(<PayChangesSection approvalOn />);
    expect(await screen.findByText(/A file of 305 change\(s\) is waiting/)).toBeTruthy();
    expect(screen.getByText(/Showing 1 of 305/)).toBeTruthy();
    expect(screen.queryByText("Approve whole file")).toBeNull();
    fireEvent.click(screen.getByText("Review this file"));
    expect(await screen.findByText(/Reviewing one file of 305/)).toBeTruthy();
    expect(api.getPayChanges).toHaveBeenCalledWith("PENDING", "b1");
    fireEvent.click(screen.getByText("Approve whole file"));
    await waitFor(() => expect(api.approvePayChangeBatch).toHaveBeenCalledWith("b1"));
    expect(await screen.findByText(/305 applied, 0 left waiting/)).toBeTruthy();
  });
  it("reloads when told a pay version was just sent for approval", async () => {
    const { rerender } = render(<PayChangesSection approvalOn refreshKey={1} />);
    await screen.findByText("Ann T");
    api.getPayChanges.mockResolvedValue({ changes: [], total: 0, truncated: false });
    rerender(<PayChangesSection approvalOn refreshKey={2} />);
    expect(await screen.findByText("Nothing is waiting.")).toBeTruthy();
  });
});

describe("Pay changes with grades", () => {
  it("shows the approver the grade, its range and the reason for a basic outside it", async () => {
    api.getPayChanges.mockResolvedValue({ changes: [{ ...row, gradeName: "G1", gradeRange: "20000.00 to 40000.00", gradeException: "Market", structureName: "Engineer" }], total: 1, truncated: false });
    render(<PayChangesSection approvalOn />);
    expect(await screen.findByText(/Grade G1 \(20000.00 to 40000.00\)/)).toBeTruthy();
    expect(screen.getByText(/Outside the grade: Market/)).toBeTruthy();
    expect(screen.getByText(/from structure Engineer/)).toBeTruthy();
  });
});

describe("Pay changes, grade removal", () => {
  it("shows the grade in force beside the proposal and a removal with its reason", async () => {
    api.getPayChanges.mockResolvedValue({ changes: [{ ...row, current: { monthlyBasic: "30000", items: [], gradeName: "G1" }, gradeRemoved: true, gradeException: "Management scale" }], total: 1, truncated: false });
    render(<PayChangesSection approvalOn />);
    expect(await screen.findByText(/30000; no components; grade G1/)).toBeTruthy();
    expect(screen.getByText(/Taken out of their grade: Management scale/)).toBeTruthy();
  });
});
