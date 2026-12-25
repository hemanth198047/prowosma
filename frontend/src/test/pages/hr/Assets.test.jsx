import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ getAssets: vi.fn(), createAsset: vi.fn(), issueAsset: vi.fn(), returnAsset: vi.fn(), retireAsset: vi.fn(), getAssetsHeld: vi.fn(), getAssetsUnreturned: vi.fn() }));
vi.mock("../../../api/hr", () => api);
import EmployeeAssetsSection from "../../../pages/hr/EmployeeAssetsSection";
import AssetRegisterSection from "../../../pages/hr/AssetRegisterSection";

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
    await waitFor(() => expect(api.returnAsset).toHaveBeenCalledWith("a1"));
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
    await waitFor(() => expect(api.returnAsset).toHaveBeenCalledWith("a1"));
    fireEvent.click(screen.getByRole("button", { name: "Retire PH-2" }));
    await waitFor(() => expect(api.retireAsset).toHaveBeenCalledWith("a2"));
  });
});
