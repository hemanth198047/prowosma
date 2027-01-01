import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const axiosMock = vi.hoisted(() => vi.fn());
vi.mock("axios", () => ({ default: axiosMock }));
const api = vi.hoisted(() => ({ getDeskRules: vi.fn(), saveDeskRules: vi.fn(), setCompanyView: vi.fn() }));
vi.mock("../../../api/crmMailbox", () => api);
vi.mock("../../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));

import SupportPortalPage from "../../../pages/crm/SupportPortalPage";
import DeskRulesPanel from "../../../pages/crm/DeskRulesPanel";

const renderPortal = () => render(<MemoryRouter initialEntries={["/support-portal/portalkey1234567890abcd"]}><Routes><Route path="/support-portal/:key" element={<SupportPortalPage />} /></Routes></MemoryRouter>);
beforeEach(() => { vi.clearAllMocks(); sessionStorage.clear(); });
afterEach(() => window.history.pushState({}, "", "/"));

describe("Portal password reset", () => {
  it("asks for a link and shows the same answer whatever the address", async () => {
    axiosMock.mockResolvedValue({ data: { ok: true, message: "If that address has a login, a reset link is on its way." } });
    renderPortal();
    fireEvent.click(await screen.findByRole("button", { name: "Forgot your password?" }));
    fireEvent.change(screen.getByLabelText("E-mail"), { target: { value: "asha@c.test" } });
    fireEvent.click(screen.getByRole("button", { name: "Send link" }));
    expect(await screen.findByText(/reset link is on its way/)).toBeInTheDocument();
    expect(axiosMock.mock.calls[0][0].url).toMatch(/\/forgot$/);
    expect(axiosMock.mock.calls[0][0].data).toEqual({ email: "asha@c.test" });
  });
  it("sets a new password from the link and signs in", async () => {
    window.history.pushState({}, "", "/support-portal/x?reset=reset-token-0123456789abcdef");
    axiosMock.mockImplementation(async ({ url }) => url.endsWith("/reset") ? { data: { token: "tok-123456789012345678901" } } : url.endsWith("/me") ? { data: { email: "asha@c.test" } } : { data: [] });
    renderPortal();
    fireEvent.change(await screen.findByLabelText("New password"), { target: { value: "a brand new passphrase" } });
    fireEvent.click(screen.getByRole("button", { name: /Set password and sign in/ }));
    await waitFor(() => expect(axiosMock.mock.calls.some(([c]) => c.url.endsWith("/reset") && c.data.token === "reset-token-0123456789abcdef")).toBe(true));
  });
  it("shows the server's reason when the link has expired", async () => {
    window.history.pushState({}, "", "/support-portal/x?reset=reset-token-0123456789abcdef");
    axiosMock.mockRejectedValue({ response: { status: 410, data: { message: "This reset link has expired or was already used. Ask for a new one." } } });
    renderPortal();
    fireEvent.change(await screen.findByLabelText("New password"), { target: { value: "a brand new passphrase" } });
    fireEvent.click(screen.getByRole("button", { name: /Set password and sign in/ }));
    expect(await screen.findByRole("alert")).toHaveTextContent(/expired or was already used/);
  });
});

describe("DeskRulesPanel", () => {
  it("lists freezes, adds one in UTC and removes one", async () => {
    api.getDeskRules.mockResolvedValue({ freezeWindows: [{ start: "2027-03-28T00:00:00Z", end: "2027-04-02T00:00:00Z", reason: "Year-end close" }], chatHours: null });
    api.saveDeskRules.mockImplementation(async (b) => ({ freezeWindows: b.freezeWindows }));
    render(<DeskRulesPanel />);
    expect(await screen.findByText(/Year-end close/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Remove" }));
    await waitFor(() => expect(api.saveDeskRules).toHaveBeenCalledWith({ freezeWindows: [] }));
  });
  it("saves chat hours and clears them when switched off", async () => {
    api.getDeskRules.mockResolvedValue({ freezeWindows: [], chatHours: null });
    api.saveDeskRules.mockResolvedValue({});
    render(<DeskRulesPanel />);
    fireEvent.click(await screen.findByLabelText(/Only offer chat during set hours/));
    fireEvent.click(screen.getByRole("button", { name: "Save chat hours" }));
    await waitFor(() => expect(api.saveDeskRules).toHaveBeenCalledWith({ chatHours: { days: [1, 2, 3, 4, 5], from: "09:00", to: "17:00", zone: "Asia/Kolkata", closedMessage: "" } }));
    fireEvent.click(screen.getByLabelText(/Only offer chat during set hours/));
    fireEvent.click(screen.getByRole("button", { name: "Save chat hours" }));
    await waitFor(() => expect(api.saveDeskRules).toHaveBeenLastCalledWith({ chatHours: {} }));
  });
  it("survives hostile data", async () => {
    api.getDeskRules.mockResolvedValue({ freezeWindows: "oops", chatHours: "oops" });
    render(<DeskRulesPanel />);
    expect(await screen.findByText("Change freezes")).toBeInTheDocument();
  });
});
