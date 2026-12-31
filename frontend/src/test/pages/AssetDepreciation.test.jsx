import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({
  astMe: vi.fn(), astList: vi.fn(), astDepAccounts: vi.fn(), astSaveDepAccounts: vi.fn(), astDepFor: vi.fn(), astDepRun: vi.fn(), astClassAccounts: vi.fn(), astSaveClassAccounts: vi.fn(), astDeleteClassAccounts: vi.fn(), astGet: vi.fn(), astApproveAcquisition: vi.fn(), astPostAcquisition: vi.fn(), astLabel: vi.fn(), astRelations: vi.fn(), astImpact: vi.fn(),
}));
const acc = vi.hoisted(() => ({ getAccounts: vi.fn() }));
vi.mock("../../api/ops", () => new Proxy(api, { has: () => true, get: (t, k) => (k in t ? t[k] : k === "then" ? undefined : (t[k] = vi.fn().mockResolvedValue([]))) }));
vi.mock("../../api/accounting", () => acc);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("../../components/PageHeader", () => ({ default: ({ title }) => <h1>{title}</h1> }));

import AssetsPage from "../../pages/AssetsPage";

beforeEach(() => {
  vi.clearAllMocks();
  api.astMe.mockResolvedValue({ manager: true });
  api.astList.mockResolvedValue([]);
  api.astLabel.mockResolvedValue({ qrSvg: "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 1 1'/>" });
  api.astRelations.mockResolvedValue({ outgoing: [], incoming: [] });
  api.astImpact.mockResolvedValue({ affected: [] });
  api.astClassAccounts.mockResolvedValue([{ category: "Vehicles", costAccountId: "a2" }]);
  api.astDepAccounts.mockResolvedValue({ expenseAccountId: "a1", accumulatedAccountId: null });
  api.astDepFor.mockResolvedValue([{ id: "x", tag: "LAP-1", amount: "100.00", entryLabel: "JV-0001" }]);
  acc.getAccounts.mockResolvedValue([{ id: "a1", code: "5300", name: "Expenses" }, { id: "a2", code: "1500", name: "Accumulated" }, { id: "g", code: "1000", name: "Assets", group: true }]);
});

describe("Asset depreciation", () => {
  it("saves the accounts, posts a month and shows what was posted, or the refusal", async () => {
    api.astSaveDepAccounts.mockResolvedValue({});
    api.astDepRun.mockResolvedValueOnce({ month: "2025-02", posted: 1, alreadyPosted: 0, skipped: 2, total: "100.00" });
    render(<AssetsPage />);
    fireEvent.click(await screen.findByRole("tab", { name: "Depreciation" }));
    const accounts = await screen.findByRole("form", { name: "Depreciation accounts" });
    expect([...accounts.querySelectorAll("option")].some((o) => o.textContent.includes("Assets"))).toBe(false);
    fireEvent.change(accounts.querySelectorAll("select")[1], { target: { value: "a2" } });
    fireEvent.submit(accounts);
    await waitFor(() => expect(api.astSaveDepAccounts).toHaveBeenCalledWith({ expenseAccountId: "a1", accumulatedAccountId: "a2", costAccountId: "", proceedsAccountId: "", gainLossAccountId: "" }));
    const form = screen.getByRole("form", { name: "Post depreciation" });
    fireEvent.change(form.querySelector("input"), { target: { value: "2025-02" } });
    fireEvent.submit(form);
    await waitFor(() => expect(api.astDepRun).toHaveBeenCalledWith("2025-02"));
    expect(await screen.findByText(/1 posted \(100.00\), 0 already posted, 2 not due/)).toBeTruthy();
    expect(screen.getAllByText("LAP-1").length).toBeGreaterThan(0);
    api.astDepRun.mockRejectedValueOnce({ response: { data: { message: "That period is locked." } } });
    fireEvent.submit(form);
    expect(await screen.findByRole("alert")).toBeTruthy();
    expect(screen.getByText("That period is locked.")).toBeTruthy();
  });

  it("saves accounts for an asset class and removes them again, showing the refusal", async () => {
    api.astSaveClassAccounts.mockResolvedValueOnce({}).mockRejectedValueOnce({ response: { data: { message: "One of those accounts isn't in this workspace's chart of accounts." } } });
    api.astDeleteClassAccounts.mockResolvedValue({});
    render(<AssetsPage />);
    fireEvent.click(await screen.findByRole("tab", { name: "Depreciation" }));
    const form = await screen.findByRole("form", { name: "Accounts per asset class" });
    expect(await screen.findByRole("list", { name: "Asset classes with their own accounts" })).toBeTruthy();
    fireEvent.change(form.querySelector("input"), { target: { value: "Vehicles" } });
    fireEvent.change(form.querySelectorAll("select")[2], { target: { value: "a1" } });
    fireEvent.submit(form);
    await waitFor(() => expect(api.astSaveClassAccounts).toHaveBeenCalledWith({ category: "Vehicles", costAccountId: "", accumulatedAccountId: "", expenseAccountId: "a1", gainLossAccountId: "" }));
    expect(await screen.findByText("Accounts saved for Vehicles.")).toBeTruthy();
    fireEvent.change(form.querySelector("input"), { target: { value: "Vehicles" } });
    fireEvent.submit(form);
    expect(await screen.findByText(/isn't in this workspace's chart of accounts/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Remove Vehicles" }));
    await waitFor(() => expect(api.astDeleteClassAccounts).toHaveBeenCalledWith("Vehicles"));
  });

  it("approves an acquisition with the original currency, then posts it to the chosen account", async () => {
    api.astList.mockResolvedValue([{ id: "v1", tag: "VAN-1", name: "Van" }]);
    api.astGet.mockResolvedValueOnce({ id: "v1", tag: "VAN-1", name: "Van", type: "HARDWARE", status: "IN_STOCK", purchaseCost: "1000.00", maintenance: [], history: [], log: [] })
      .mockResolvedValue({ id: "v1", tag: "VAN-1", name: "Van", type: "HARDWARE", status: "IN_STOCK", purchaseCost: "1000.00", acquisition: { approvedBy: "boss@x.test" }, maintenance: [], history: [], log: [] });
    api.astApproveAcquisition.mockResolvedValue({});
    api.astPostAcquisition.mockRejectedValueOnce({ response: { data: { message: "Choose the asset cost account first." } } }).mockResolvedValue({});
    render(<AssetsPage />);
    await screen.findByText("VAN-1"); fireEvent.click(screen.getByRole("button", { name: "Open" }));
    fireEvent.click(await screen.findByRole("button", { name: "Record acquisition in accounting" }));
    const form = await screen.findByRole("form", { name: "Acquisition" });
    const inputs = form.querySelectorAll("input");
    fireEvent.change(inputs[0], { target: { value: "USD" } }); fireEvent.change(inputs[1], { target: { value: "12.50" } }); fireEvent.change(inputs[2], { target: { value: "80" } });
    fireEvent.click(screen.getByRole("button", { name: "Approve acquisition" }));
    await waitFor(() => expect(api.astApproveAcquisition).toHaveBeenCalledWith("v1", { sourceCurrency: "USD", sourceAmount: "12.50", rate: "80" }));
    const post = await screen.findByRole("button", { name: "Post acquisition" });
    expect(post.disabled).toBe(true);
    fireEvent.change(screen.getByLabelText(/Account paid from/), { target: { value: "a2" } });
    fireEvent.click(post);
    await waitFor(() => expect(api.astPostAcquisition).toHaveBeenCalledWith("v1", { creditAccountId: "a2" }));
  });
});
