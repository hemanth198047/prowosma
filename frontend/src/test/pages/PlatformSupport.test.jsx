import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import PlatformPage from "../../pages/PlatformPage";

const api = vi.hoisted(() => ({ pfMe: vi.fn(), pfTenants: vi.fn(), pfPlans: vi.fn(), pfDeletions: vi.fn() }));
const saas = vi.hoisted(() => ({ pfSupportList: vi.fn(), pfSupportGet: vi.fn(), pfSupportReply: vi.fn(), pfSupportAssign: vi.fn(), pfSupportPriority: vi.fn(), pfSupportStatus: vi.fn() }));
vi.mock("../../api/ops", () => api);
vi.mock("../../api/saas", () => saas);

beforeEach(() => {
  vi.clearAllMocks();
  api.pfMe.mockResolvedValue({ owner: true }); api.pfTenants.mockResolvedValue([]); api.pfPlans.mockResolvedValue([]); api.pfDeletions.mockResolvedValue([]);
  saas.pfSupportList.mockResolvedValue([{ id: "t1", number: "SUP-00001", workspaceName: "Acme", subject: "Cannot export", priority: "NORMAL", status: "OPEN", assignee: null }]);
  saas.pfSupportGet.mockResolvedValue({ id: "t1", number: "SUP-00001", subject: "Cannot export", workspaceName: "Acme", messages: [{ by: "a@acme.com", role: "CUSTOMER", text: "Button does nothing" }, { by: "owner@x.com", role: "STAFF", internal: true, text: "Check logs" }] });
  saas.pfSupportReply.mockResolvedValue({ id: "t1", number: "SUP-00001", subject: "Cannot export", workspaceName: "Acme", messages: [] });
  saas.pfSupportPriority.mockResolvedValue({});
});

describe("Platform support desk", () => {
  it("lists tickets, shows internal notes marked as such, and changes priority", async () => {
    vi.spyOn(window, "prompt").mockReturnValue("URGENT");
    render(<PlatformPage />);
    fireEvent.click(await screen.findByText("Support"));
    expect(await screen.findByText("Cannot export")).toBeTruthy();
    fireEvent.click(screen.getByText("Open"));
    expect(await screen.findByText(/\[internal note\]/)).toBeTruthy();
    fireEvent.click(screen.getAllByText("Priority").find((e) => e.tagName === "BUTTON"));
    await waitFor(() => expect(saas.pfSupportPriority).toHaveBeenCalledWith("t1", "URGENT"));
  });

  it("sends an internal note flagged as internal and a customer reply flagged as not", async () => {
    const prompt = vi.spyOn(window, "prompt");
    render(<PlatformPage />);
    fireEvent.click(await screen.findByText("Support"));
    fireEvent.click(await screen.findByText("Open"));
    await screen.findByText(/\[internal note\]/);
    prompt.mockReturnValue("Looking now");
    fireEvent.click(screen.getByText("Reply to customer"));
    await waitFor(() => expect(saas.pfSupportReply).toHaveBeenCalledWith("t1", "Looking now", false));
    fireEvent.click(screen.getByText("Add internal note"));
    await waitFor(() => expect(saas.pfSupportReply).toHaveBeenCalledWith("t1", "Looking now", true));
  });
});
