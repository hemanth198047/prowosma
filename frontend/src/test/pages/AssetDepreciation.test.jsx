import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({
  astMe: vi.fn(), astList: vi.fn(), astDepAccounts: vi.fn(), astSaveDepAccounts: vi.fn(), astDepFor: vi.fn(), astDepRun: vi.fn(),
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
});
