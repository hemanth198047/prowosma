import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getInvItems: vi.fn(), getInvWarehouses: vi.fn(), mfAddOperator: vi.fn(), mfApplyRates: vi.fn(), mfOperatorAct: vi.fn(), mfOperatorSettings: vi.fn(), mfOperators: vi.fn(), mfReconciliation: vi.fn(), mfRateSnapshots: vi.fn(), mfReleaseRates: vi.fn(), mfSaveOperatorSettings: vi.fn(), mfSubMaterial: vi.fn() }));
vi.mock("../../api/ops", () => api);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import { OperatorsPanel, RateSnapshots, SubcontractPanel } from "../../components/MfgFloorExtras";

beforeEach(() => {
  vi.clearAllMocks();
  api.mfOperators.mockResolvedValue([{ id: "p1", name: "Asha Rao", status: "PIN_PENDING" }]); api.mfOperatorSettings.mockResolvedValue({ requireOperator: false });
  api.mfAddOperator.mockResolvedValue({ name: "Ravi", badge: "BQ7XK2" }); api.mfSaveOperatorSettings.mockResolvedValue({}); api.mfOperatorAct.mockResolvedValue({ badge: "BNEW" });
  api.getInvItems.mockResolvedValue([{ id: "i1", sku: "C-1", name: "Cog", kind: "GOODS" }]); api.getInvWarehouses.mockResolvedValue([{ id: "w1", name: "Main", active: true }]);
  api.mfReconciliation.mockResolvedValue({ order: "MO-1", operation: "Plate", vendor: "Plating Co", status: "AT_SUPPLIER", quantitySent: "10", quantityBack: "0", shortBy: "0", charges: "0", poNumber: "PO-7", poTotal: "100", chargedOnAllOrders: "0", poRemaining: "100", materials: [{ itemId: "i1", issued: "10", returned: "4", scrapped: "2", atSupplier: "4" }], materialValueOut: "50", materialValueBack: "20", materialValueScrapped: "10", materialValueAtSupplier: "20", settled: false });
  api.mfSubMaterial.mockResolvedValue({ order: "MO-1", operation: "Plate", vendor: "Plating Co", status: "AT_SUPPLIER", materials: [], quantitySent: "10", quantityBack: "0", shortBy: "0", charges: "0" });
  api.mfRateSnapshots.mockResolvedValue([{ id: "s1", workCenterId: "w1", machineCostPerHour: "10.00", releasedBy: "x@y.z", status: "RELEASED" }]); api.mfReleaseRates.mockResolvedValue({}); api.mfApplyRates.mockResolvedValue({});
});

describe("OperatorsPanel", () => {
  it("shows a new badge once and manages operators", async () => {
    render(<OperatorsPanel />);
    expect(await screen.findByText("Waiting for their PIN")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Operator's name"), { target: { value: "Ravi" } });
    fireEvent.click(screen.getByRole("button", { name: "Add operator" }));
    expect((await screen.findByRole("status")).textContent).toContain("BQ7XK2");
    fireEvent.click(screen.getAllByRole("button", { name: "Switch off" })[0]);
    await waitFor(() => expect(api.mfOperatorAct).toHaveBeenCalledWith("p1", "disable"));
    fireEvent.click(screen.getByLabelText(/must sign in with badge and PIN/));
    await waitFor(() => expect(api.mfSaveOperatorSettings).toHaveBeenCalledWith({ requireOperator: true }));
  });
});
describe("SubcontractPanel", () => {
  it("shows what is at the supplier and records a return", async () => {
    render(<SubcontractPanel orderId="o1" seq={2} />);
    expect(await screen.findByText(/Purchase order PO-7/)).toBeTruthy();
    expect(screen.getByText(/still there 20/)).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Movement"), { target: { value: "return" } });
    fireEvent.change(await screen.findByLabelText("Item"), { target: { value: "i1" } });
    fireEvent.change(screen.getByLabelText("Quantity"), { target: { value: "4" } });
    fireEvent.change(screen.getByLabelText("Back to warehouse"), { target: { value: "w1" } });
    fireEvent.click(screen.getByRole("button", { name: "Record" }));
    await waitFor(() => expect(api.mfSubMaterial).toHaveBeenCalledWith("o1", 2, "return", expect.objectContaining({ itemId: "i1", quantity: "4", toWarehouseId: "w1" })));
  });
});
describe("RateSnapshots", () => {
  it("releases and applies as separate steps", async () => {
    render(<RateSnapshots wcs={[{ id: "w1", code: "PRESS", name: "Press line" }]} />);
    fireEvent.change(await screen.findByLabelText("Work centre"), { target: { value: "w1" } });
    fireEvent.change(screen.getByLabelText(/Asset ids/), { target: { value: "a1, a2" } });
    fireEvent.click(screen.getByRole("button", { name: "Release snapshot" }));
    await waitFor(() => expect(api.mfReleaseRates).toHaveBeenCalledWith({ workCenterId: "w1", hoursPerMonth: "160", onCostPercent: "0", assetIds: ["a1", "a2"] }));
    fireEvent.click(await screen.findByRole("button", { name: "Apply" }));
    await waitFor(() => expect(api.mfApplyRates).toHaveBeenCalledWith("s1"));
  });
});
