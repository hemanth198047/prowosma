import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import PlatformPage from "../../pages/PlatformPage";

const api = vi.hoisted(() => ({
  pfMe: vi.fn(), pfTenants: vi.fn(), pfPlans: vi.fn(), pfDeletions: vi.fn(), pfRollouts: vi.fn(), pfSetRollout: vi.fn(),
  pfDeletionPreview: vi.fn(), pfDeletionExecute: vi.fn(), pfDeletionAct: vi.fn(), pfStatus: vi.fn(), pfAssign: vi.fn(), pfDeletionRequest: vi.fn(),
}));
vi.mock("../../api/ops", () => api);

beforeEach(() => {
  vi.clearAllMocks();
  api.pfMe.mockResolvedValue({ owner: true }); api.pfTenants.mockResolvedValue([]); api.pfPlans.mockResolvedValue([]);
  api.pfRollouts.mockResolvedValue([{ module: "forms", percent: 100 }, { module: "board", percent: 20 }]);
  api.pfDeletions.mockResolvedValue([{ id: "d1", workspaceId: "ws1", reason: "closing", requestedBy: "a@x.com", status: "APPROVED_NOT_EXECUTED" }]);
  api.pfSetRollout.mockResolvedValue({}); api.pfDeletionExecute.mockResolvedValue({});
  api.pfDeletionPreview.mockResolvedValue({ records: { forms: 3 }, deletionEnabled: false, graceOver: false, eligibleFrom: "2027-01-01", suspended: false });
});

describe("Platform releases and deletion", () => {
  it("lists modules with their release share and saves a new share", async () => {
    vi.spyOn(window, "prompt").mockReturnValue("50");
    render(<PlatformPage />);
    fireEvent.click(await screen.findByText("Releases"));
    expect(await screen.findByText("board")).toBeTruthy();
    fireEvent.click(screen.getAllByText("Change")[1]);
    await waitFor(() => expect(api.pfSetRollout).toHaveBeenCalledWith("board", "50"));
  });

  it("previews what a deletion would remove without deleting, and only deletes after the id is typed", async () => {
    const alert = vi.spyOn(window, "alert").mockImplementation(() => {});
    const prompt = vi.spyOn(window, "prompt").mockReturnValue(null);
    render(<PlatformPage />);
    fireEvent.click(await screen.findByText("Preview"));
    await waitFor(() => expect(alert).toHaveBeenCalled());
    expect(alert.mock.calls[0][0]).toContain("forms 3");
    expect(api.pfDeletionExecute).not.toHaveBeenCalled();
    fireEvent.click(screen.getByText(/Delete permanently/));
    expect(api.pfDeletionExecute).not.toHaveBeenCalled();       // cancelled prompt: nothing happens
    prompt.mockReturnValue("ws1");
    fireEvent.click(screen.getByText(/Delete permanently/));
    await waitFor(() => expect(api.pfDeletionExecute).toHaveBeenCalledWith("d1", "ws1"));
  });
});
