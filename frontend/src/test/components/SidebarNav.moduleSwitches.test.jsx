import { describe, it, expect, vi } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

const get = vi.fn();
vi.mock("../../api/client", () => ({ default: { get: (...a) => get(...a) } }));
vi.mock("../../api/attendance", () => ({ getAttendanceStatus: () => Promise.resolve({ data: { enabled: false } }) }));
vi.mock("../../api/aiMeetingAssistant", () => ({ getUmaStatus: () => Promise.resolve({ data: { enabled: false } }) }));
vi.mock("../../components/WorkspaceSwitcher", () => ({ default: () => null }));
vi.mock("../../components/SidebarBadge", () => ({ default: () => null }));
import SidebarNav from "../../components/shell/SidebarNav";

describe("sidebar hides modules an admin switched off", () => {
  it("drops the switched-off links and a group left empty, and keeps the rest", async () => {
    get.mockResolvedValue({ data: { flags: { manufacturing: false, fieldservice: false, inventory: false, crm: false, subscriptions: false, commerce: false, forms: false } } });
    render(<MemoryRouter><SidebarNav /></MemoryRouter>);
    await waitFor(() => expect(screen.queryByRole("button", { name: "Operations" })).not.toBeInTheDocument());
    expect(screen.queryByRole("button", { name: "Sales and customers" })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Finance" }));
    expect(await screen.findByText("Accounting")).toBeInTheDocument();
  });

  it("hides nothing while the answer is unknown or can't be fetched", async () => {
    get.mockRejectedValue(new Error("offline"));
    render(<MemoryRouter><SidebarNav /></MemoryRouter>);
    fireEvent.click(await screen.findByRole("button", { name: "Operations" }));
    expect(await screen.findByText("Manufacturing")).toBeInTheDocument();
  });
});
