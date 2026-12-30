import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const ops = vi.hoisted(() => ({ mfTerminalQueue: vi.fn(), mfTerminalOp: vi.fn(), mfAtSuppliers: vi.fn(), mfRateHelp: vi.fn(), mfSaveWc: vi.fn() }));
vi.mock("../../api/ops", () => ops);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import { ShopFloor, AtSuppliers, RateHelp } from "../../pages/ManufacturingPage";

beforeEach(() => { vi.clearAllMocks(); ops.mfTerminalOp.mockResolvedValue({}); });

describe("Shop floor", () => {
  it("lists what is waiting at a work centre and starts and finishes it", async () => {
    ops.mfTerminalQueue.mockResolvedValueOnce([{ orderId: "o1", seq: 1, number: "MO-1", operation: "Press", quantity: "10", standardMinutes: "20", status: "PENDING" }])
      .mockResolvedValue([{ orderId: "o1", seq: 1, number: "MO-1", operation: "Press", quantity: "10", standardMinutes: "20", status: "RUNNING", operator: "a@b.com" }]);
    render(<ShopFloor wcs={[{ id: "w1", code: "PRESS", name: "Press line" }]} />);
    expect(screen.getByText("Choose where you are working.")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Work centre"), { target: { value: "w1" } });
    fireEvent.click(await screen.findByRole("button", { name: "Start" }));
    await waitFor(() => expect(ops.mfTerminalOp).toHaveBeenCalledWith("o1", 1, "start"));
    fireEvent.click(await screen.findByRole("button", { name: "Finish" }));
    await waitFor(() => expect(ops.mfTerminalOp).toHaveBeenCalledWith("o1", 1, "finish", {}));
  });
  it("narrows the list to a scanned order number, prefers an exact match and clears for the next scan", async () => {
    ops.mfTerminalQueue.mockResolvedValue([{ orderId: "o1", seq: 1, number: "MO-1", operation: "Press", quantity: "10", standardMinutes: "20", status: "PENDING" }, { orderId: "o2", seq: 1, number: "MO-22", operation: "Cut", quantity: "5", standardMinutes: "10", status: "PENDING" }, { orderId: "o3", seq: 1, number: "MO-10", operation: "Drill", quantity: "5", standardMinutes: "10", status: "PENDING" }]);
    render(<ShopFloor wcs={[{ id: "w1", code: "PRESS", name: "Press line" }]} />);
    fireEvent.change(screen.getByLabelText("Work centre"), { target: { value: "w1" } });
    expect(await screen.findByText("MO-22: Cut")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Scan or type an order number"), { target: { value: "mo-22" } });
    expect(screen.queryByText("MO-1: Press")).toBeNull();
    expect(screen.getByText("MO-22: Cut")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Scan or type an order number"), { target: { value: "MO-1" } });
    expect(screen.getByText("MO-1: Press")).toBeTruthy();
    expect(screen.queryByText("MO-10: Drill")).toBeNull();    // an exact number wins over a longer one that starts the same
    fireEvent.change(screen.getByLabelText("Scan or type an order number"), { target: { value: "MO-99" } });
    expect(screen.getByText(/No job for order "MO-99" is waiting/)).toBeTruthy();
  });
  it("shows what is with suppliers and flags late work", async () => {
    ops.mfAtSuppliers.mockResolvedValue([{ orderId: "o1", seq: 2, number: "MO-1", operation: "Plate", vendor: "Plating Co", poNumber: "PO-7", sentQty: "10", expectedBack: "2020-01-01", late: true }]);
    render(<AtSuppliers />);
    expect(await screen.findByText("Plating Co")).toBeTruthy();
    expect(screen.getByText("Late")).toBeTruthy();
  });
  it("shows suggested rates with the working, or the refusal", async () => {
    ops.mfRateHelp.mockResolvedValueOnce({ laborCostPerHour: "50.00", machineCostPerHour: "8.00", overheadPercent: "6.43", steps: ["a", "b", "c", "d"], note: "Copy these." }).mockRejectedValueOnce({ response: { data: { message: "Utilisation can't be above 100%." } } });
    render(<RateHelp />);
    const form = screen.getByRole("form", { name: "Rate help", hidden: true });
    fireEvent.submit(form);
    expect(await screen.findByText(/Labour 50.00 per hour, machine 8.00 per hour, overhead 6.43%/)).toBeTruthy();
    fireEvent.submit(form);
    expect(await screen.findByText("Utilisation can't be above 100%.")).toBeTruthy();
  });
  it("copies the suggested rates into a work centre without losing its other settings", async () => {
    ops.mfRateHelp.mockResolvedValue({ laborCostPerHour: "50.00", machineCostPerHour: "4.00", overheadPercent: "6.43", steps: [], note: "" });
    ops.mfSaveWc.mockResolvedValue({});
    render(<RateHelp wcs={[{ id: "w1", code: "PRESS", name: "Press line", machines: 2, hoursPerDay: "16", pmEveryDays: 90 }]} />);
    fireEvent.submit(screen.getByRole("form", { name: "Rate help", hidden: true }));
    await screen.findByText(/Labour 50.00/);
    fireEvent.change(screen.getByLabelText("Copy these into work centre"), { target: { value: "w1" } });
    fireEvent.click(screen.getByRole("button", { name: "Apply the rates" }));
    await waitFor(() => expect(ops.mfSaveWc).toHaveBeenCalledWith("w1", { code: "PRESS", name: "Press line", machines: 2, hoursPerDay: "16", pmEveryDays: 90, laborCostPerHour: "50.00", machineCostPerHour: "4.00", overheadPercent: "6.43" }));
  });
});

describe("Shop floor operator sign-in", () => {
  it("signs in with badge and PIN and sends the session with start", async () => {
    ops.mfOperatorSignIn = vi.fn().mockResolvedValue({ session: "S".repeat(43), operator: "Asha Rao" });
    ops.mfTerminalQueue.mockResolvedValue([{ orderId: "o1", seq: 1, number: "MO-1", operation: "Press", quantity: "10", standardMinutes: "20", status: "PENDING" }]);
    render(<ShopFloor wcs={[{ id: "w1", code: "PRESS", name: "Press line" }]} />);
    fireEvent.change(screen.getByLabelText("Work centre"), { target: { value: "w1" } });
    fireEvent.change(screen.getByLabelText("Badge"), { target: { value: "BABC123" } });
    fireEvent.change(screen.getByLabelText("PIN"), { target: { value: "482915" } });
    fireEvent.click(screen.getByRole("button", { name: "Sign in" }));
    await screen.findByText("Asha Rao");
    expect(ops.mfOperatorSignIn).toHaveBeenCalledWith({ badge: "BABC123", pin: "482915" });
    fireEvent.click(await screen.findByRole("button", { name: "Start" }));
    await waitFor(() => expect(ops.mfTerminalOp).toHaveBeenCalledWith("o1", 1, "start", undefined, "S".repeat(43)));
  });
  it("shows the server's refusal and clears the PIN", async () => {
    ops.mfOperatorSignIn = vi.fn().mockRejectedValue({ response: { data: { message: "The badge or PIN isn't right, or this operator is locked or switched off." } } });
    ops.mfTerminalQueue.mockResolvedValue([]);
    render(<ShopFloor wcs={[]} />);
    fireEvent.change(screen.getByLabelText("Badge"), { target: { value: "BX" } });
    fireEvent.change(screen.getByLabelText("PIN"), { target: { value: "000019" } });
    fireEvent.click(screen.getByRole("button", { name: "Sign in" }));
    expect((await screen.findByRole("alert")).textContent).toContain("badge or PIN");
    expect(screen.getByLabelText("PIN").value).toBe("");
  });
});
