import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getPayChanges: vi.fn(), importPayChanges: vi.fn(), approvePayChange: vi.fn(), rejectPayChange: vi.fn(), withdrawPayChange: vi.fn() }));
vi.mock("../../api/hr", () => api);
import PayChangesSection from "../../pages/hr/PayChangesSection";

const row = { id: "c1", employeeName: "Ann T", effectiveMonth: "2025-08", monthlyBasic: "35000", proposedBy: "a@x.test" };
beforeEach(() => { vi.clearAllMocks(); api.getPayChanges.mockResolvedValue([row]); });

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
});
