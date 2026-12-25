import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getAssets: vi.fn(), createAsset: vi.fn(), issueAsset: vi.fn(), returnAsset: vi.fn(), retireAsset: vi.fn(), getAssetsHeld: vi.fn(), getAssetsUnreturned: vi.fn(), getPaySettlement: vi.fn() }));
vi.mock("../../../api/hr", () => api);
import EmployeeAssetsSection from "../../../pages/hr/EmployeeAssetsSection";
import AssetRegisterSection from "../../../pages/hr/AssetRegisterSection";
import SettlementStatusSection from "../../../pages/hr/SettlementStatusSection";

beforeEach(() => { vi.clearAllMocks(); api.getAssets.mockResolvedValue([]); api.getAssetsUnreturned.mockResolvedValue([]); });

describe("Employee assets", () => {
  it("shows nothing to a person who holds nothing", async () => {
    api.getAssetsHeld.mockResolvedValue([]);
    const { container } = render(<EmployeeAssetsSection employeeId="e1" admin={false} />);
    await waitFor(() => expect(api.getAssetsHeld).toHaveBeenCalled());
    expect(container).toBeEmptyDOMElement();
  });
  it("lets the person see held items but not hand them back", async () => {
    api.getAssetsHeld.mockResolvedValue([{ id: "a1", tag: "LT-1", name: "Laptop", issuedOn: "2026-02-01" }]);
    render(<EmployeeAssetsSection employeeId="e1" admin={false} />);
    expect(await screen.findByText(/LT-1 · Laptop/)).toBeTruthy();
    expect(screen.queryByRole("button", { name: /Mark returned/ })).toBeNull();
  });
  it("issues an item in stock and takes one back", async () => {
    api.getAssetsHeld.mockResolvedValue([{ id: "a1", tag: "LT-1", name: "Laptop", issuedOn: "2026-02-01" }]);
    api.getAssets.mockResolvedValue([{ id: "a2", tag: "PH-2", name: "Phone" }]);
    api.issueAsset.mockResolvedValue({}); api.returnAsset.mockResolvedValue({});
    render(<EmployeeAssetsSection employeeId="e1" admin />);
    await screen.findByText(/LT-1 · Laptop/);
    fireEvent.change(screen.getByLabelText("Asset to issue"), { target: { value: "a2" } });
    fireEvent.click(screen.getByRole("button", { name: "Issue" }));
    await waitFor(() => expect(api.issueAsset).toHaveBeenCalledWith("a2", "e1"));
    fireEvent.click(screen.getByRole("button", { name: "Mark returned LT-1" }));
    await waitFor(() => expect(api.returnAsset).toHaveBeenCalledWith("a1", undefined, "e1"));
  });
  it("warns that a leaver still holds items and offers no new issue", async () => {
    api.getAssetsHeld.mockResolvedValue([{ id: "a1", tag: "LT-1", name: "Laptop", issuedOn: "2026-02-01" }]);
    render(<EmployeeAssetsSection employeeId="e1" admin left />);
    expect(await screen.findByText(/has left and still holds 1 item/)).toBeTruthy();
    expect(screen.queryByLabelText("Asset to issue")).toBeNull();
  });
  it("shows the server's reason when an item can't be issued", async () => {
    api.getAssetsHeld.mockResolvedValue([]); api.getAssets.mockResolvedValue([{ id: "a2", tag: "PH-2", name: "Phone" }]);
    api.issueAsset.mockRejectedValue({ response: { data: { message: "This asset isn't available" } } });
    render(<EmployeeAssetsSection employeeId="e1" admin />);
    await screen.findByLabelText("Asset to issue");
    fireEvent.change(screen.getByLabelText("Asset to issue"), { target: { value: "a2" } });
    fireEvent.click(screen.getByRole("button", { name: "Issue" }));
    expect(await screen.findByText("This asset isn't available")).toBeTruthy();
  });
});

describe("Lost items and load failures", () => {
  it("records a held item as lost only with a note", async () => {
    api.getAssetsHeld.mockResolvedValue([{ id: "a1", tag: "LT-1", name: "Laptop", issuedOn: "2026-02-01" }]); api.retireAsset.mockResolvedValue({});
    render(<EmployeeAssetsSection employeeId="e1" admin left />);
    const btn = await screen.findByRole("button", { name: "Mark lost LT-1" });
    expect(btn.disabled).toBe(true);
    fireEvent.change(screen.getByLabelText("Lost item note"), { target: { value: "Lost on a trip" } });
    fireEvent.click(screen.getByRole("button", { name: "Mark lost LT-1" }));
    await waitFor(() => expect(api.retireAsset).toHaveBeenCalledWith("a1", "Lost on a trip"));
  });
  it("says it couldn't load instead of claiming nothing is issued", async () => {
    api.getAssetsHeld.mockRejectedValue({ response: { status: 500 } });
    render(<EmployeeAssetsSection employeeId="e1" admin />);
    expect(await screen.findByText(/Couldn't load this person's company assets/)).toBeTruthy();
    expect(screen.queryByText(/Nothing is issued/)).toBeNull();
  });
  it("hides the section when the server refuses", async () => {
    api.getAssetsHeld.mockRejectedValue({ response: { status: 404 } });
    const { container } = render(<EmployeeAssetsSection employeeId="e1" admin />);
    await waitFor(() => expect(api.getAssetsHeld).toHaveBeenCalled());
    expect(container).toBeEmptyDOMElement();
  });
});

describe("Settlement status", () => {
  it("shows when the settlement is paid", async () => {
    api.getPaySettlement.mockResolvedValue({ settled: true, targetMonth: "2027-03", openOffboardingTasks: 0, unreturnedAssets: 0 });
    render(<SettlementStatusSection employeeId="e1" />);
    expect(await screen.findByText("Settled, paid in 2027-03.")).toBeTruthy();
  });
  it("lists what is still open when it isn't settled", async () => {
    api.getPaySettlement.mockResolvedValue({ settled: false, openOffboardingTasks: 2, unreturnedAssets: 1 });
    render(<SettlementStatusSection employeeId="e1" />);
    expect(await screen.findByText("Not settled yet.")).toBeTruthy();
    expect(screen.getByText("Still open: 2 clearance tasks and 1 item not returned.")).toBeTruthy();
  });
  it("says no pay is on record rather than waiting for a settlement that can't happen", async () => {
    api.getPaySettlement.mockResolvedValue({ settled: false, hasPay: false, openOffboardingTasks: 0, unreturnedAssets: 0 });
    render(<SettlementStatusSection employeeId="e1" />);
    expect(await screen.findByText(/No pay is on record for this person/)).toBeTruthy();
  });
  it("explains a missing payroll currency instead of calling it a load failure", async () => {
    api.getPaySettlement.mockRejectedValue({ response: { status: 409, data: { code: "CURRENCY_MISSING" } } });
    render(<SettlementStatusSection employeeId="e1" />);
    expect(await screen.findByText(/payroll currency isn't set yet/)).toBeTruthy();
    expect(screen.queryByText(/Couldn't load/)).toBeNull();
  });
  it("hides for people who aren't payroll administrators", async () => {
    api.getPaySettlement.mockRejectedValue({ response: { status: 403 } });
    const { container } = render(<SettlementStatusSection employeeId="e1" />);
    await waitFor(() => expect(api.getPaySettlement).toHaveBeenCalled());
    expect(container).toBeEmptyDOMElement();
  });
});

describe("Asset register", () => {
  it("hides for people who aren't HR administrators", async () => {
    api.getAssets.mockRejectedValue({ response: { status: 403 } });
    const { container } = render(<AssetRegisterSection />);
    await waitFor(() => expect(api.getAssets).toHaveBeenCalled());
    expect(container).toBeEmptyDOMElement();
  });
  it("adds an asset, flags items held by leavers, and takes back or retires", async () => {
    api.getAssets.mockResolvedValue([
      { id: "a1", tag: "LT-1", name: "Laptop", status: "ISSUED", holderName: "Sam (left)" },
      { id: "a2", tag: "PH-2", name: "Phone", status: "AVAILABLE" }]);
    api.getAssetsUnreturned.mockResolvedValue([{ id: "a1", tag: "LT-1", holderName: "Sam (left)" }]);
    api.createAsset.mockResolvedValue({}); api.returnAsset.mockResolvedValue({}); api.retireAsset.mockResolvedValue({});
    render(<AssetRegisterSection />);
    expect(await screen.findByText(/still with people who have left: LT-1 \(Sam \(left\)\)/)).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Asset tag"), { target: { value: "AC-3" } });
    fireEvent.change(screen.getByLabelText("Asset name"), { target: { value: "Door card" } });
    fireEvent.change(screen.getByLabelText("Asset category"), { target: { value: "ACCESS" } });
    fireEvent.click(screen.getByRole("button", { name: "Add asset" }));
    await waitFor(() => expect(api.createAsset).toHaveBeenCalledWith({ tag: "AC-3", name: "Door card", category: "ACCESS" }));
    fireEvent.click(screen.getByRole("button", { name: "Take back LT-1" }));
    await waitFor(() => expect(api.returnAsset).toHaveBeenCalledWith("a1", undefined, undefined));
    fireEvent.click(screen.getByRole("button", { name: "Retire PH-2" }));
    await waitFor(() => expect(api.retireAsset).toHaveBeenCalledWith("a2"));
  });
});
