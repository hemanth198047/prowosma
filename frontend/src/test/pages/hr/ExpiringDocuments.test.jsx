import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getExpiringDocuments: vi.fn(), remindExpiringDocuments: vi.fn() }));
vi.mock("../../../api/hr", () => api);
const toast = vi.hoisted(() => ({ show: vi.fn() }));
vi.mock("../../../components/ToastContext", () => ({ useToast: () => toast }));
import ExpiringDocumentsSection from "../../../pages/hr/ExpiringDocumentsSection";

describe("ExpiringDocumentsSection", () => {
  beforeEach(() => { vi.clearAllMocks(); });
  it("lists expired and soon-to-expire documents with plain wording and reloads for another window", async () => {
    api.getExpiringDocuments.mockResolvedValue([
      { id: "d1", employeeName: "Asha Rao", title: "Passport", expiresOn: "2026-12-01", daysLeft: -3 },
      { id: "d2", employeeName: "Ben Lee", title: "Work permit", expiresOn: "2027-01-10", daysLeft: 17 }]);
    render(<ExpiringDocumentsSection />);
    expect(await screen.findByText("Expired 3 days ago")).toBeTruthy();
    expect(screen.getByText("17 days left")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Expiry window"), { target: { value: "180" } });
    await waitFor(() => expect(api.getExpiringDocuments).toHaveBeenLastCalledWith(180));
  });
  it("shows nothing to people who are not HR administrators", async () => {
    api.getExpiringDocuments.mockRejectedValue({ response: { status: 403 } });
    const { container } = render(<ExpiringDocumentsSection />);
    await waitFor(() => expect(api.getExpiringDocuments).toHaveBeenCalled());
    expect(container.textContent).toBe("");
  });

  it("asks before emailing reminders and reports what happened", async () => {
    api.getExpiringDocuments.mockResolvedValue([{ id: "d1", employeeName: "Asha Rao", title: "Passport", expiresOn: "2026-12-01", daysLeft: -3 }]);
    api.remindExpiringDocuments.mockResolvedValue({ sent: 1, failed: 0, skippedRecentlyReminded: 2, skippedNoEmail: 0 });
    const confirm = vi.spyOn(window, "confirm").mockReturnValueOnce(false).mockReturnValueOnce(true);
    render(<ExpiringDocumentsSection />);
    fireEvent.click(await screen.findByRole("button", { name: "Email reminders" }));
    expect(api.remindExpiringDocuments).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Email reminders" }));
    await waitFor(() => expect(api.remindExpiringDocuments).toHaveBeenCalledWith(60));
    await waitFor(() => expect(toast.show).toHaveBeenCalledWith(expect.stringContaining("Sent 1; 2 reminded recently"), "success"));
    confirm.mockRestore();
  });
});
