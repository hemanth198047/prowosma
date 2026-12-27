import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({
  astMe: vi.fn(), astList: vi.fn(), astGet: vi.fn(), astLabel: vi.fn(), astRelations: vi.fn(), astImpact: vi.fn(), astAddRelation: vi.fn(), astRemoveRelation: vi.fn(),
  astInbox: vi.fn(), astImportDiscovered: vi.fn(), astRegisterDiscovered: vi.fn(), astDismissDiscovered: vi.fn(), astNotSeen: vi.fn(), astPurchaseOrder: vi.fn(), astRegisterFromPo: vi.fn(), astPostDisposal: vi.fn(),
}));
vi.mock("../../api/ops", () => new Proxy(api, { has: () => true, get: (t, k) => (k in t ? t[k] : k === "then" ? undefined : (t[k] = vi.fn().mockResolvedValue([]))) }));
vi.mock("../../api/accounting", () => ({ getAccounts: vi.fn().mockResolvedValue([]) }));
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("../../components/PageHeader", () => ({ default: ({ title }) => <h1>{title}</h1> }));

import AssetsPage from "../../pages/AssetsPage";
import { parseDevices } from "../../components/AssetLinksPanels";

beforeEach(() => {
  vi.clearAllMocks();
  api.astMe.mockResolvedValue({ manager: true });
  api.astList.mockResolvedValue([{ id: "a1", tag: "DB-1", name: "Database", type: "HARDWARE", status: "IN_STOCK" }]);
  api.astGet.mockResolvedValue({ id: "a1", tag: "DB-1", name: "Database", type: "HARDWARE", status: "DISPOSED", poNumber: "PO-1", maintenance: [], history: [], log: [], disposal: { method: "SOLD", proceeds: "600.00", buyer: "Reseller" } });
  api.astLabel.mockResolvedValue({ qrSvg: "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 1 1'/>" });
  api.astRelations.mockResolvedValue({ outgoing: [{ id: "r1", type: "DEPENDS_ON", tag: "RACK-1", name: "Rack", status: "IN_STOCK" }], incoming: [{ id: "r2", type: "DEPENDS_ON", tag: "APP-9", name: "Other", status: "IN_STOCK" }] });
  api.astImpact.mockResolvedValue({ affected: [{ tag: "APP-1", name: "App", steps: 1 }] });
  api.astInbox.mockResolvedValue([{ id: "f1", name: "Build server", serial: "SN-2", ip: "10.0.0.9", source: "Endpoint tool" }]);
});

describe("Asset links", () => {
  it("parses a CSV or JSON export", () => {
    expect(parseDevices("serial, hostname\nSN-1, lap1\nSN-2, lap2")).toEqual([{ serial: "SN-1", hostname: "lap1" }, { serial: "SN-2", hostname: "lap2" }]);
    expect(parseDevices('{"devices":[{"serial":"X"}]}')).toEqual([{ serial: "X" }]);
    expect(parseDevices("  ")).toEqual([]);
    expect(parseDevices('"Serial Number","Computer Name","IP Address",Manufacturer\n"SN-1","lap1","10.0.0.1","Dell, Inc."')).toEqual([{ serial: "SN-1", hostname: "lap1", ip: "10.0.0.1", vendor: "Dell, Inc." }]);
  });

  it("shows the QR code, relationships and impact on an asset, and offers to post an approved disposal", async () => {
    api.astAddRelation.mockResolvedValue({});
    render(<AssetsPage />);
    await screen.findByText("DB-1"); fireEvent.click(screen.getByRole("button", { name: "Open" }));
    expect(await screen.findByAltText("QR code with the asset tag")).toBeTruthy();
    expect(await screen.findByText("APP-1")).toBeTruthy();
    expect(screen.getByText("Post disposal to accounting")).toBeTruthy();
    expect(screen.getByText(/Bought on purchase order PO-1/)).toBeTruthy();
    const form = screen.getByRole("form", { name: "Add relationship" });
    fireEvent.change(form.querySelector("input"), { target: { value: "app-1" } });
    api.astList.mockResolvedValue([{ id: "a2", tag: "APP-1", name: "App" }]);
    fireEvent.submit(form);
    await waitFor(() => expect(api.astAddRelation).toHaveBeenCalledWith("a1", { to: "a2", type: "DEPENDS_ON" }));
    expect(screen.getByText("is needed by")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Remove link to RACK-1" }));
    await waitFor(() => expect(api.astRemoveRelation).toHaveBeenCalledWith("r1"));
    fireEvent.click(screen.getByText("Post disposal to accounting"));
    await waitFor(() => expect(api.astPostDisposal).toHaveBeenCalledWith("a1"));
  });

  it("imports a pasted export and registers or dismisses what is waiting", async () => {
    api.astImportDiscovered.mockResolvedValue({ received: 2, matchedRegister: 1, newInInbox: 1, refreshedInInbox: 0, rejected: 0, problems: [] });
    render(<AssetsPage />);
    fireEvent.click(await screen.findByRole("tab", { name: "Discovery" }));
    const form = await screen.findByRole("form", { name: "Import discovered devices" });
    fireEvent.change(form.querySelector("textarea"), { target: { value: "serial,name\nSN-1,Laptop\nSN-2,Server" } });
    fireEvent.submit(form);
    await waitFor(() => expect(api.astImportDiscovered).toHaveBeenCalledWith({ source: undefined, devices: [{ serial: "SN-1", name: "Laptop" }, { serial: "SN-2", name: "Server" }] }));
    expect(await screen.findByText(/2 received: 1 matched the register, 1 new/)).toBeTruthy();
    fireEvent.click(await screen.findByRole("button", { name: "Register" }));
    await waitFor(() => expect(api.astRegisterDiscovered).toHaveBeenCalledWith("f1"));
    fireEvent.click(screen.getByRole("button", { name: "Dismiss" }));
    await waitFor(() => expect(api.astDismissDiscovered).toHaveBeenCalledWith("f1"));
  });

  it("asks for a converted cost only when the order is in another currency and the units are not stock", async () => {
    api.astPurchaseOrder.mockResolvedValue({ number: "PO-2", status: "RECEIVED", supplier: "Dell", currency: "USD", baseCurrency: "INR", total: "10.00", lines: [{ line: 0, fromStock: true, item: "A", quantity: 1, received: 1, registered: 0, unitPrice: "10" }, { line: 1, fromStock: false, item: "B", quantity: 1, received: 1, registered: 0, unitPrice: "10" }], assets: [] });
    render(<AssetsPage />);
    fireEvent.click(await screen.findByRole("tab", { name: "Purchase orders" }));
    const form = await screen.findByRole("form", { name: "Find purchase order" });
    fireEvent.change(form.querySelector("input"), { target: { value: "PO-2" } });
    fireEvent.submit(form);
    await screen.findByText(/from Dell/);
    expect(screen.queryByLabelText("Cost per unit in INR for line 0")).toBeNull();
    expect(screen.getByLabelText("Cost per unit in INR for line 1")).toBeTruthy();
  });

  it("looks up a purchase order and registers received goods, or shows the refusal", async () => {
    api.astPurchaseOrder.mockResolvedValue({ number: "PO-1", status: "PARTIALLY_RECEIVED", supplier: "Dell", currency: "USD", baseCurrency: "INR", total: "3000.00", lines: [{ line: 0, fromStock: false, item: "Laptop", quantity: 3, received: 2, registered: 0, unitPrice: "1000.00" }], assets: [] });
    api.astRegisterFromPo.mockResolvedValueOnce({ created: 2, tags: ["AST-1", "AST-2"] }).mockRejectedValueOnce({ response: { data: { message: "Only 0 more can be registered from this line." } } });
    render(<AssetsPage />);
    fireEvent.click(await screen.findByRole("tab", { name: "Purchase orders" }));
    const form = await screen.findByRole("form", { name: "Find purchase order" });
    fireEvent.change(form.querySelector("input"), { target: { value: "PO-1" } });
    fireEvent.submit(form);
    expect(await screen.findByText(/from Dell/)).toBeTruthy();
    fireEvent.change(screen.getByLabelText("How many from line 0"), { target: { value: "2" } });
    fireEvent.change(screen.getByLabelText("Useful life in months for line 0"), { target: { value: "36" } });
    fireEvent.change(screen.getByLabelText("Cost per unit in INR for line 0"), { target: { value: "83000" } });
    fireEvent.click(screen.getByRole("button", { name: "Register as assets" }));
    await waitFor(() => expect(api.astRegisterFromPo).toHaveBeenCalledWith({ number: "PO-1", line: 0, count: 2, usefulLifeMonths: 36, costPerUnit: "83000" }));
    expect(await screen.findByText(/2 asset\(s\) registered: AST-1, AST-2/)).toBeTruthy();
    expect(screen.getByLabelText("Cost per unit in INR for line 0").value).toBe("");   // cleared when the order is looked up again
    fireEvent.click(screen.getByRole("button", { name: "Register as assets" }));
    expect(await screen.findByText("Only 0 more can be registered from this line.")).toBeTruthy();
  });
});
