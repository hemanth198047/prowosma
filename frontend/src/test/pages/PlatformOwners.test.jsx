import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ pfMe: vi.fn(), pfOwners: vi.fn(), pfAddOwner: vi.fn(), pfRemoveOwner: vi.fn(), pfTenants: vi.fn(), pfPlans: vi.fn(), pfDeletions: vi.fn() }));
vi.mock("../../api/ops", () => api);
import PlatformPage from "../../pages/PlatformPage";

beforeEach(() => {
  Object.values(api).forEach((f) => f.mockReset());
  api.pfMe.mockResolvedValue({ owner: true, configured: true });
  api.pfTenants.mockResolvedValue([]); api.pfPlans.mockResolvedValue([]); api.pfDeletions.mockResolvedValue([]);
  api.pfOwners.mockResolvedValue([{ email: "boss@corp.com", source: "SERVER_SETTING", removable: false }, { email: "second@corp.com", source: "ADDED", addedBy: "boss@corp.com", removable: true }]);
  api.pfAddOwner.mockResolvedValue({}); api.pfRemoveOwner.mockResolvedValue({});
});

const open = async () => { render(<PlatformPage />); fireEvent.click(await screen.findByRole("tab", { name: "Platform owners" })); };

describe("platform owners tab", () => {
  it("lists owners, and only added ones can be removed", async () => {
    await open();
    expect(await screen.findByText("second@corp.com")).toBeInTheDocument();
    expect(screen.getAllByRole("button", { name: "Remove" })).toHaveLength(1);
  });
  it("adds an owner by email", async () => {
    await open();
    fireEvent.change(await screen.findByLabelText(/Sign-in email/), { target: { value: "new@corp.com" } });
    fireEvent.click(screen.getByRole("button", { name: "Add owner" }));
    await waitFor(() => expect(api.pfAddOwner).toHaveBeenCalledWith("new@corp.com"));
  });
  it("removes an added owner", async () => {
    await open();
    fireEvent.click(await screen.findByRole("button", { name: "Remove" }));
    await waitFor(() => expect(api.pfRemoveOwner).toHaveBeenCalledWith("second@corp.com"));
  });
});
