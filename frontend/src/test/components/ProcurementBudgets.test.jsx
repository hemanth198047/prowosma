import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ addPrcBudget: vi.fn(), disablePortalUser: vi.fn(), getPortalSettings: vi.fn(), getPortalUsers: vi.fn(), getPrcBudgets: vi.fn(), getPrcBudgetSettings: vi.fn(), invitePortalUser: vi.fn(), savePortalSettings: vi.fn(), savePrcBudgetSettings: vi.fn(), voidPrcBudget: vi.fn() }));
vi.mock("../../api/ops", () => api);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import { BudgetPanel, PortalPanel } from "../../components/ProcurementBudgets";

beforeEach(() => {
  vi.clearAllMocks();
  api.getPrcBudgets.mockResolvedValue([{ id: "b1", name: "Ops tools", department: "ops", fromMonth: "2026-01", toMonth: "2026-12", currency: "INR", amount: "1000.00", reserved: "300.00", consumed: "100.00", remaining: "600.00", status: "ACTIVE" }]);
  api.getPrcBudgetSettings.mockResolvedValue({ consumeOn: "RECEIPT" });
  api.addPrcBudget.mockResolvedValue({}); api.voidPrcBudget.mockResolvedValue({}); api.savePrcBudgetSettings.mockResolvedValue({});
  api.getPortalSettings.mockResolvedValue({ requireMfa: false }); api.getPortalUsers.mockResolvedValue([{ id: "u1", email: "a@acme.test", status: "ACTIVE", totpEnabled: false }]);
  api.invitePortalUser.mockResolvedValue({ invite: { path: "/supplier-portal?org=o1&invite=tok123" } }); api.disablePortalUser.mockResolvedValue({}); api.savePortalSettings.mockResolvedValue({});
});

describe("BudgetPanel", () => {
  it("shows what is reserved, used and left, and adds and removes lines", async () => {
    render(<BudgetPanel />);
    expect(await screen.findByText("Ops tools")).toBeTruthy();
    expect(screen.getByText("600.00")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Q1" } });
    fireEvent.change(screen.getByLabelText("From month"), { target: { value: "2026-01" } });
    fireEvent.change(screen.getByLabelText("To month"), { target: { value: "2026-03" } });
    fireEvent.change(screen.getByLabelText("Amount"), { target: { value: "500" } });
    fireEvent.click(screen.getByRole("button", { name: "Add budget line" }));
    await waitFor(() => expect(api.addPrcBudget).toHaveBeenCalledWith(expect.objectContaining({ name: "Q1", amount: "500", currency: "INR" })));
    fireEvent.click(screen.getByRole("button", { name: "Remove" }));
    await waitFor(() => expect(api.voidPrcBudget).toHaveBeenCalledWith("b1"));
    fireEvent.change(screen.getByLabelText("Budget is used up when"), { target: { value: "INVOICE" } });
    await waitFor(() => expect(api.savePrcBudgetSettings).toHaveBeenCalledWith({ consumeOn: "INVOICE" }));
  });
});

describe("PortalPanel", () => {
  it("creates an invitation link, lists users and removes access", async () => {
    render(<PortalPanel suppliers={[{ id: "s1", name: "Acme", status: "APPROVED" }, { id: "s2", name: "Draft", status: "ONBOARDING" }]} />);
    fireEvent.change(await screen.findByLabelText("Supplier"), { target: { value: "s1" } });
    fireEvent.change(screen.getByLabelText("Person's e-mail"), { target: { value: "a@acme.test" } });
    fireEvent.click(screen.getByRole("button", { name: "Create invitation link" }));
    await waitFor(() => expect(api.invitePortalUser).toHaveBeenCalledWith("s1", "a@acme.test"));
    expect((await screen.findByRole("status")).textContent).toContain("/supplier-portal?org=o1&invite=tok123");
    fireEvent.click(await screen.findByRole("button", { name: "Remove access" }));
    await waitFor(() => expect(api.disablePortalUser).toHaveBeenCalledWith("s1", "u1"));
    fireEvent.click(screen.getByLabelText(/Require an authenticator code/));
    await waitFor(() => expect(api.savePortalSettings).toHaveBeenCalledWith({ requireMfa: true }));
  });
});
