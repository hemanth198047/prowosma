import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  accStatus: vi.fn(), accMe: vi.fn(), getAccounts: vi.fn(), getAccSettings: vi.fn(), getTaxCodes: vi.fn(), createTaxCode: vi.fn(), setTaxCodeActive: vi.fn(), getTaxSummary: vi.fn(),
  getCustomers: vi.fn(), listInvoices: vi.fn(), saveInvoice: vi.fn(), getInvoice: vi.fn(), createCreditNote: vi.fn(),
}));
vi.mock("../../../api/accounting", () => api);

import AccountingLayout from "../../../pages/accounting/AccountingLayout";
import { TaxCodesView, TaxSummaryView } from "../../../pages/accounting/TaxView";
import { InvoicesView } from "../../../pages/accounting/ReceivablesView";
import { taxMinor, taxInsideMinor, rateScaled } from "../../../pages/accounting/accHelpers";

const ACCOUNTS = [
  { id: "a1", code: "1120", name: "Bank", rootType: "ASSET", group: false, active: true },
  { id: "inc", code: "4100", name: "Sales", rootType: "INCOME", group: false, active: true },
  { id: "tx", code: "2200", name: "Taxes payable", rootType: "LIABILITY", group: false, active: true },
  { id: "inp", code: "1300", name: "Inventory", rootType: "ASSET", group: false, active: true },
];
const ALL = ["READ", "MANAGE_ACCOUNTS", "POST_JOURNAL", "MANAGE_PERIODS", "MANAGE_MEMBERS", "APPROVE_JOURNAL"];
const GST = { id: "t1", name: "GST 18", kind: "SALES", rate: 18, accountId: "tx", active: true };

function app(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/accounting" element={<AccountingLayout />}>
          <Route path="tax-codes" element={<TaxCodesView />} />
          <Route path="tax-summary" element={<TaxSummaryView />} />
          <Route path="invoices" element={<InvoicesView />} />
        </Route>
      </Routes>
    </MemoryRouter>
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  api.accStatus.mockResolvedValue({ enabled: true, allowed: true });
  api.accMe.mockResolvedValue({ role: "ACC_ADMIN", can: ALL });
  api.getAccounts.mockResolvedValue(ACCOUNTS);
  api.getAccSettings.mockResolvedValue({ baseCurrency: "INR", receivablesAccountId: "ar" });
  api.getTaxCodes.mockResolvedValue([GST, { ...GST, id: "t2", name: "Input", kind: "PURCHASE" }]);
  api.getCustomers.mockResolvedValue([{ id: "c1", name: "Acme", active: true, termsDays: 30 }]);
  api.listInvoices.mockResolvedValue([]);
});

describe("tax helpers match the server's rounding", () => {
  it("rounds half up in minor units", () => {
    expect(taxMinor(100050n, "18")).toBe(18009n);        // 1000.50 at 18% = 180.09
    expect(taxMinor(33333n, "5")).toBe(1667n);           // 16.6665 rounds up to 16.67
    expect(taxMinor(20000n, "12.5")).toBe(2500n);
    expect(taxMinor(1n, "50")).toBe(1n);                 // 0.005 rounds up to 0.01
    expect(taxMinor(100n, "abc")).toBe(0n);
    expect(rateScaled("1.00001")).toBeNull();
    expect(rateScaled("12.5")).toBe(125000n);
  });
  it("finds the tax inside a gross amount", () => {
    expect(taxInsideMinor(11800n, "18")).toBe(1800n);
    expect(taxInsideMinor(10000n, "0")).toBe(0n);
  });
});

describe("tax codes", () => {
  it("lists codes and offers only liability accounts for sales tax", async () => {
    app("/accounting/tax-codes");
    expect(await screen.findByText("GST 18")).toBeTruthy();
    expect(screen.getByText("2200 · Taxes payable", { selector: "option" })).toBeTruthy();
    expect(screen.queryByText("1300 · Inventory", { selector: "option" })).toBeNull();
    fireEvent.change(screen.getByLabelText("Applies to"), { target: { value: "PURCHASE" } });
    expect(screen.getByText("1300 · Inventory", { selector: "option" })).toBeTruthy();   // purchase tax may sit in an asset
  });

  it("refuses a bad rate before calling the server, then adds a valid code", async () => {
    api.createTaxCode.mockResolvedValue({});
    app("/accounting/tax-codes");
    fireEvent.change(await screen.findByLabelText("Name"), { target: { value: "VAT" } });
    fireEvent.change(screen.getByLabelText("Tax account"), { target: { value: "tx" } });
    fireEvent.change(screen.getByLabelText("Rate (%)"), { target: { value: "101" } });
    fireEvent.click(screen.getByText("Add tax code"));
    expect(await screen.findByText(/between 0 and 100/)).toBeTruthy();
    expect(api.createTaxCode).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText("Rate (%)"), { target: { value: "7.5" } });
    fireEvent.click(screen.getByText("Add tax code"));
    await waitFor(() => expect(api.createTaxCode).toHaveBeenCalledWith({ name: "VAT", kind: "SALES", rate: "7.5", accountId: "tx" }));
  });
});

describe("tax summary", () => {
  it("shows collected, paid and net payable", async () => {
    api.getTaxSummary.mockResolvedValue({ from: "2026-01-01", to: "2026-01-31", currency: "INR", rows: [{ taxCodeId: "t1", name: "GST 18", kind: "SALES", rate: 18, base: "900.00", tax: "162.00" }], collected: "162.00", paid: "72.00", payable: "90.00" });
    app("/accounting/tax-summary");
    expect(await screen.findByText("GST 18")).toBeTruthy();
    expect(screen.getByText("Net tax payable")).toBeTruthy();
    expect(screen.getByText("90.00")).toBeTruthy();
  });
});

describe("invoice form with tax", () => {
  it("shows subtotal, tax and total, offers only sales tax codes, and sends the tax code", async () => {
    api.saveInvoice.mockResolvedValue({ id: "i1" });
    api.getAccounts.mockResolvedValue(ACCOUNTS);
    app("/accounting/invoices");
    fireEvent.click(await screen.findByText("New invoice"));
    fireEvent.change(await screen.findByLabelText("Customer"), { target: { value: "c1" } });
    fireEvent.change(screen.getByLabelText("Income account, line 1"), { target: { value: "inc" } });
    fireEvent.change(screen.getByLabelText("Unit price, line 1"), { target: { value: "1000.50" } });
    expect(screen.queryByText("Input (18%)", { selector: "option" })).toBeNull();   // a purchase code isn't offered on an invoice
    fireEvent.change(screen.getByLabelText("Tax, line 1"), { target: { value: "t1" } });
    expect(screen.getByText("180.09")).toBeTruthy();    // the tax row
    expect(screen.getByText("1180.59")).toBeTruthy();   // the total
    fireEvent.click(screen.getByText("Save draft"));
    await waitFor(() => expect(api.saveInvoice).toHaveBeenCalledTimes(1));
    expect(api.saveInvoice.mock.calls[0][1].lines[0]).toMatchObject({ accountId: "inc", unitPrice: "1000.50", taxCodeId: "t1" });
  });
});
