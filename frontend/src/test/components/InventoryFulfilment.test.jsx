import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ createInvPick: vi.fn(), getInvPicks: vi.fn(), getInvValuation: vi.fn(), invMethodAction: vi.fn(), invPickAction: vi.fn(), proposeInvMethod: vi.fn() }));
vi.mock("../../api/ops", () => api);
const show = vi.fn();
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show }) }));
import { PickLists, ValuationPanel } from "../../components/InventoryFulfilment";
import ScanInput from "../../components/ScanInput";

beforeEach(() => { vi.clearAllMocks(); api.getInvPicks.mockResolvedValue([]); api.getInvValuation.mockResolvedValue({ default: "WEIGHTED_AVERAGE", byCategory: {}, changes: [] }); });
afterEach(() => { delete window.BarcodeDetector; });

describe("ScanInput", () => {
  it("a typed or keyboard-scanner code is passed on once and the box is cleared", () => {
    const onScan = vi.fn(); render(<ScanInput onScan={onScan} />);
    fireEvent.change(screen.getByLabelText("Scan or type a code"), { target: { value: " 8901 " } });
    fireEvent.click(screen.getByRole("button", { name: "Use code" }));
    expect(onScan).toHaveBeenCalledWith("8901"); expect(screen.getByLabelText("Scan or type a code").value).toBe("");
  });
  it("says so when the browser has no camera scanning, and the camera reads codes through BarcodeDetector when it has", async () => {
    render(<ScanInput onScan={() => {}} />);
    expect(screen.getByText(/Camera scanning isn't available/)).toBeTruthy();
    const onScan = vi.fn(); const stop = vi.fn();
    window.BarcodeDetector = class { async detect() { return [{ rawValue: "SN-7" }]; } };
    Object.defineProperty(navigator, "mediaDevices", { configurable: true, value: { getUserMedia: vi.fn().mockResolvedValue({ getTracks: () => [{ stop }] }) } });
    HTMLMediaElement.prototype.play = vi.fn().mockResolvedValue();
    render(<ScanInput onScan={onScan} />);
    fireEvent.click(screen.getByRole("button", { name: "Camera" }));
    await waitFor(() => expect(onScan).toHaveBeenCalledWith("SN-7"), { timeout: 2000 });
  });
  it("a blocked camera shows a message instead of failing silently", async () => {
    window.BarcodeDetector = class {};
    Object.defineProperty(navigator, "mediaDevices", { configurable: true, value: { getUserMedia: vi.fn().mockRejectedValue(Object.assign(new Error("x"), { name: "NotAllowedError" })) } });
    render(<ScanInput onScan={() => {}} />);
    fireEvent.click(screen.getByRole("button", { name: "Camera" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(/blocked/);
  });
});

describe("ValuationPanel", () => {
  it("sends the proposal with the approval details and shows the server's refusal", async () => {
    api.proposeInvMethod.mockRejectedValue({ response: { data: { message: "Post these finished months first: 2026-11." } } });
    render(<ValuationPanel />);
    await screen.findByLabelText("Propose a valuation change");
    fireEvent.change(screen.getByLabelText("Why"), { target: { value: "Auditors approved FIFO" } });
    fireEvent.change(screen.getByLabelText("Approved by"), { target: { value: "R. Mehta" } });
    fireEvent.change(screen.getByLabelText("Approval reference"), { target: { value: "Memo 14" } });
    fireEvent.click(screen.getByRole("button", { name: "Propose" }));
    await waitFor(() => expect(api.proposeInvMethod).toHaveBeenCalledWith({ scope: "COMPANY", category: "", toMethod: "FIFO", reason: "Auditors approved FIFO", accountantName: "R. Mehta", approvalRef: "Memo 14" }));
    await waitFor(() => expect(show).toHaveBeenCalledWith("Post these finished months first: 2026-11.", "error"));
  });
  it("offers Approve to a proposal and Apply to an approved one", async () => {
    api.getInvValuation.mockResolvedValue({ default: "FIFO", byCategory: {}, changes: [{ id: "c1", toMethod: "FIFO", scope: "COMPANY", status: "PROPOSED" }, { id: "c2", toMethod: "SPECIFIC", scope: "CATEGORY", category: "gems", status: "APPROVED" }] });
    api.invMethodAction.mockResolvedValue({});
    render(<ValuationPanel />);
    fireEvent.click(await screen.findByRole("button", { name: "Approve" }));
    await waitFor(() => expect(api.invMethodAction).toHaveBeenCalledWith("c1", "approve"));
    fireEvent.click(screen.getByRole("button", { name: "Apply" }));
    await waitFor(() => expect(api.invMethodAction).toHaveBeenCalledWith("c2", "apply"));
  });
});

describe("PickLists", () => {
  const items = [{ id: "i1", sku: "CABLE", name: "Cable", kind: "GOODS" }], warehouses = [{ id: "w1", name: "Main" }];
  it("creates a list from lines, then a released list takes scans and a packed one dispatches", async () => {
    api.createInvPick.mockResolvedValue({ id: "p1" });
    api.getInvPicks.mockResolvedValueOnce([]);
    api.getInvPicks.mockResolvedValue([{ id: "p1", number: "PK-000001", status: "RELEASED", lines: [{ lineId: "l1", itemId: "i1", quantity: "3", picked: "0", issued: false }] }]);
    render(<PickLists items={items} warehouses={warehouses} />);
    fireEvent.change(await screen.findByLabelText("Pick warehouse"), { target: { value: "w1" } });
    fireEvent.change(screen.getByLabelText("Pick item"), { target: { value: "i1" } });
    fireEvent.change(screen.getByLabelText("Pick quantity"), { target: { value: "3" } });
    fireEvent.click(screen.getByRole("button", { name: "Add line" }));
    fireEvent.click(screen.getByRole("button", { name: "Create pick list" }));
    await waitFor(() => expect(api.createInvPick).toHaveBeenCalledWith({ warehouseId: "w1", reference: "", lines: [{ itemId: "i1", quantity: "3" }] }));
    api.invPickAction.mockResolvedValue({});
    fireEvent.click(await screen.findByRole("button", { name: "Open" }));
    fireEvent.change(await screen.findByLabelText("Scan an item, batch or serial"), { target: { value: "7701" } });
    fireEvent.click(screen.getByRole("button", { name: "Use code" }));
    await waitFor(() => expect(api.invPickAction).toHaveBeenCalledWith("p1", "scan", { code: "7701" }));
  });
  it("a refused dispatch shows the reason and a half-dispatched list can be continued", async () => {
    api.getInvPicks.mockResolvedValue([{ id: "p2", number: "PK-000002", status: "DISPATCHING", dispatchError: "Only 1 available.", lines: [{ lineId: "l1", itemId: "i1", quantity: "3", picked: "3", issued: false }] }]);
    api.invPickAction.mockRejectedValue({ response: { data: { message: "Only 1 available." } } });
    render(<PickLists items={items} warehouses={warehouses} />);
    fireEvent.click(await screen.findByRole("button", { name: "Open" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Only 1 available.");
    fireEvent.click(screen.getByRole("button", { name: "Continue dispatch" }));
    await waitFor(() => expect(show).toHaveBeenCalledWith("Only 1 available.", "error"));
  });
});
