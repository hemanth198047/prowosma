import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getExpiringDocuments: vi.fn() }));
vi.mock("../../../api/hr", () => api);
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
});
