import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ invMe: vi.fn(), getInvItems: vi.fn(), getInvWarehouses: vi.fn(), getInvStock: vi.fn(), getInvOverview: vi.fn(), getInvMovements: vi.fn(), getInvLots: vi.fn(), invAction: vi.fn(), saveInvItem: vi.fn(), saveInvWarehouse: vi.fn() }));
vi.mock("../../api/ops", () => new Proxy(api, { has: () => true, get: (t, k) => (k in t ? t[k] : k === "then" ? undefined : (t[k] = vi.fn().mockResolvedValue([]))) }));
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("../../components/PageHeader", () => ({ default: ({ title }) => <h1>{title}</h1> }));
vi.mock("../../components/StockPosting", () => ({ default: () => null }));
import InventoryPage from "../../pages/InventoryPage";

beforeEach(() => {
  vi.clearAllMocks();
  api.invMe.mockResolvedValue({ manager: true });
  api.getInvItems.mockResolvedValue([{ id: "i1", sku: "MILK", name: "Milk", kind: "GOODS", tracking: "BATCH", expiryRequired: true }]);
  api.getInvWarehouses.mockResolvedValue([{ id: "w1", code: "M", name: "Main", active: true }]);
  api.getInvStock.mockResolvedValue([]); api.getInvMovements.mockResolvedValue([]);
  api.getInvOverview.mockResolvedValue({ stockValue: "0.00", lowStock: [], noRecentIssues: [] });
  api.getInvLots.mockResolvedValue([{ itemId: "i1", warehouseId: "w1", lotNo: "A", expiryDate: "2020-01-01", onHand: "2", expired: true }]);
  api.invAction.mockResolvedValue({});
});

describe("Inventory batches", () => {
  it("lists batches with expired ones marked and sends batch number, expiry and landed cost on a receipt", async () => {
    render(<InventoryPage />);
    expect(await screen.findByText(/2020-01-01 \(expired\)/)).toBeTruthy();
    const form = screen.getByRole("form", { name: "Move stock" });
    const [, item, wh] = form.querySelectorAll("select");
    fireEvent.change(item, { target: { value: "i1" } }); fireEvent.change(wh, { target: { value: "w1" } });
    fireEvent.change(await screen.findByLabelText(/Batch number/), { target: { value: "B1" } });
    fireEvent.change(screen.getByLabelText(/Expiry date/), { target: { value: "2030-01-01" } });
    fireEvent.change(screen.getByLabelText("Quantity"), { target: { value: "5" } });
    fireEvent.change(screen.getByLabelText(/Landed cost/), { target: { value: "20" } });
    fireEvent.change(screen.getByLabelText("Unit cost"), { target: { value: "10" } });
    fireEvent.submit(form);
    await waitFor(() => expect(api.invAction).toHaveBeenCalledWith("receive", { itemId: "i1", warehouseId: "w1", quantity: "5", lotNo: "B1", expiryDate: "2030-01-01", unitCost: "10", landedCost: "20" }));
  });
});
