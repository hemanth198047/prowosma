import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  accStatus: vi.fn(), accMe: vi.fn(), getAccounts: vi.fn(), getAccSettings: vi.fn(),
  getVendors: vi.fn(), saveVendor: vi.fn(), listBills: vi.fn(), getBill: vi.fn(), saveBill: vi.fn(), discardBill: vi.fn(), postBill: vi.fn(), voidBill: vi.fn(),
  recordPayment: vi.fn(), getPayablesAgeing: vi.fn(), getPayablesByCurrency: vi.fn(), createDebitNote: vi.fn(), createCreditNote: vi.fn(), getTaxCodes: vi.fn(), createTaxCode: vi.fn(), setTaxCodeActive: vi.fn(), getTaxSummary: vi.fn(),
}));
vi.mock("../../../api/accounting", () => api);

import AccountingLayout from "../../../pages/accounting/AccountingLayout";
import { VendorsView, BillsView, PayablesAgeingView } from "../../../pages/accounting/PayablesView";

const ACCOUNTS = [
  { id: "a1", code: "1120", name: "Bank", rootType: "ASSET", group: false, active: true },
  { id: "e1", code: "5300", name: "Rent", rootType: "EXPENSE", group: false, active: true },
  { id: "i1", code: "4100", name: "Sales", rootType: "INCOME", group: false, active: true },
  { id: "ap", code: "2100", name: "Payables", rootType: "LIABILITY", group: false, active: true },
];
const ALL = ["READ", "MANAGE_ACCOUNTS", "POST_JOURNAL", "MANAGE_PERIODS", "MANAGE_MEMBERS", "APPROVE_JOURNAL"];

function app(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/accounting" element={<AccountingLayout />}>
          <Route path="vendors" element={<VendorsView />} />
          <Route path="bills" element={<BillsView />} />
          <Route path="payables-ageing" element={<PayablesAgeingView />} />
        </Route>
      </Routes>
    </MemoryRouter>
  );
}

beforeEach(() => {
  api.getPayablesByCurrency.mockResolvedValue({ asOf: "2026-03-15", baseCurrency: "INR", rows: [], totals: [] });
  vi.clearAllMocks();
  api.accStatus.mockResolvedValue({ enabled: true, allowed: true });
  api.accMe.mockResolvedValue({ role: "ACC_ADMIN", can: ALL });
  api.getAccounts.mockResolvedValue(ACCOUNTS);
  api.getAccSettings.mockResolvedValue({ baseCurrency: "INR", payablesAccountId: "ap" });
  api.getVendors.mockResolvedValue([{ id: "v1", name: "Landlord Ltd", active: true, termsDays: 30 }]);
  api.listBills.mockResolvedValue([]);
  api.getTaxCodes.mockResolvedValue([]);
});

const BILL = (over = {}) => ({ outstandingMinor: 40030, outstanding: "400.30", paid: false, ...over, bill: { id: "b1", label: "BILL-000001", supplierRef: "S-77", partyId: "v1", partyName: "Landlord Ltd", issueDate: "2026-01-10", dueDate: "2026-02-09", total: "400.30", status: "ISSUED", paidMinor: 0, totalMinor: 40030, currency: "INR", lines: [], ...over.bill } });

describe("payables", () => {
  it("shows the payables tabs in the accounting layout", async () => {
    app("/accounting/vendors");
    expect(await screen.findByText("Bills")).toBeTruthy();
    expect(screen.getByText("Payables ageing")).toBeTruthy();
  });

  it("adds a vendor and shows the server's reason for a duplicate", async () => {
    api.getVendors.mockResolvedValue([]);
    api.saveVendor.mockRejectedValue({ response: { data: { message: "A vendor called \"Landlord\" already exists." } } });
    app("/accounting/vendors");
    fireEvent.change(await screen.findByLabelText("Name"), { target: { value: "Landlord" } });
    fireEvent.click(screen.getByText("Add vendor"));
    expect(await screen.findByText(/already exists/)).toBeTruthy();
  });

  it("saves a bill draft with the supplier's number, exact prices and a computed total", async () => {
    api.saveBill.mockResolvedValue({ id: "b1" });
    app("/accounting/bills");
    fireEvent.click(await screen.findByText("New bill"));
    fireEvent.change(await screen.findByLabelText("Vendor"), { target: { value: "v1" } });
    fireEvent.change(screen.getByLabelText("Supplier's invoice no."), { target: { value: "S-77" } });
    fireEvent.change(screen.getByLabelText("Expense account, line 1"), { target: { value: "e1" } });
    fireEvent.change(screen.getByLabelText("Quantity, line 1"), { target: { value: "3" } });
    fireEvent.change(screen.getByLabelText("Unit price, line 1"), { target: { value: "100.10" } });
    expect(screen.getAllByText("300.30").length).toBeGreaterThan(1);
    expect(screen.queryByText("Sales", { exact: false })).toBeNull();   // income accounts are not offered as expenses
    fireEvent.click(screen.getByText("Save draft"));
    await waitFor(() => expect(api.saveBill).toHaveBeenCalledTimes(1));
    const [id, body] = api.saveBill.mock.calls[0];
    expect(id).toBeUndefined();
    expect(body).toMatchObject({ partyId: "v1", supplierRef: "S-77", dueDate: null });
    expect(body.lines[0]).toMatchObject({ accountId: "e1", quantity: "3", unitPrice: "100.10" });
  });

  it("tells the user to choose the payables account when none is set", async () => {
    api.getAccSettings.mockResolvedValue({ baseCurrency: "INR" });
    app("/accounting/bills");
    expect(await screen.findByText(/Choose the payables account in Setup/)).toBeTruthy();
  });

  it("offers the right actions for each bill state", async () => {
    api.listBills.mockResolvedValue([
      BILL({ bill: { id: "d", label: null, status: "DRAFT" } }),
      BILL(),
      BILL({ bill: { id: "p", label: "BILL-000002", paidMinor: 100 } }),
      BILL({ bill: { id: "v", label: "BILL-000003", status: "VOID" } }),
    ]);
    app("/accounting/bills");
    await screen.findByText("BILL-000001");
    expect(screen.getAllByRole("button", { name: "Post" })).toHaveLength(1);
    expect(screen.getAllByRole("button", { name: "Record payment" })).toHaveLength(2);
    expect(screen.getAllByRole("button", { name: "Void" })).toHaveLength(1);
  });

  it("records a payment from a bank account with an idempotency key, refusing a decimal comma", async () => {
    api.listBills.mockResolvedValue([BILL()]);
    api.recordPayment.mockResolvedValue(BILL());
    app("/accounting/bills");
    fireEvent.click(await screen.findByText("Record payment"));
    fireEvent.change(await screen.findByLabelText("Paid from"), { target: { value: "a1" } });
    expect(screen.getByLabelText("Amount paid").value).toBe("400.30");
    fireEvent.change(screen.getByLabelText("Amount paid"), { target: { value: "100,30" } });
    fireEvent.click(screen.getByText("Record payment", { selector: "button[type=submit]" }));
    expect(await screen.findByText("Enter an amount above zero.")).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Amount paid"), { target: { value: "100.30" } });
    fireEvent.click(screen.getByText("Record payment", { selector: "button[type=submit]" }));
    await waitFor(() => expect(api.recordPayment).toHaveBeenCalledTimes(1));
    const [id, body, key] = api.recordPayment.mock.calls[0];
    expect(id).toBe("b1");
    expect(body).toMatchObject({ amount: "100.30", bankAccountId: "a1" });
    expect(typeof key).toBe("string");
  });

  it("shows the payables ageing and the ledger reconciliation, or the warning", async () => {
    const row = { partyId: "v1", partyName: "Landlord Ltd", current: "0.00", d1to30: "100.00", d31to60: "200.00", d61to90: "0.00", over90: "0.00", total: "300.00" };
    api.getPayablesAgeing.mockResolvedValue({ asOf: "2026-03-15", currency: "INR", rows: [row], totals: { ...row, partyName: "Total" }, ledgerBalance: "300.00", reconciled: true, note: null });
    const { unmount } = app("/accounting/payables-ageing");
    expect(await screen.findByText(/match the payables account/)).toBeTruthy();
    unmount();
    api.getPayablesAgeing.mockResolvedValue({ asOf: "2026-03-15", currency: "INR", rows: [], totals: { ...row, total: "0.00" }, ledgerBalance: "5.00", reconciled: false, note: "Vendor balances don't match the payables account in the ledger." });
    app("/accounting/payables-ageing");
    expect(await screen.findByText(/don't match the payables account/)).toBeTruthy();
  });

  it("shows an error when bills can't load", async () => {
    api.listBills.mockRejectedValue(new Error("x"));
    app("/accounting/bills");
    expect(await screen.findByText("Couldn't load bills.")).toBeTruthy();
  });

  it("raises a debit note against a posted bill with an expense account, a reason and an idempotency key", async () => {
    api.listBills.mockResolvedValue([BILL()]);
    api.createDebitNote.mockResolvedValue({ id: "n1" });
    app("/accounting/bills");
    fireEvent.click(await screen.findByRole("button", { name: "Debit note" }));
    expect(screen.getByLabelText("Note amount").value).toBe("400.30");
    fireEvent.change(screen.getByLabelText("Expense account to adjust"), { target: { value: "e1" } });
    fireEvent.change(screen.getByLabelText("Note amount"), { target: { value: "50.25" } });
    fireEvent.change(screen.getByLabelText("Reason"), { target: { value: "   " } });   // blank text passes the browser's required check
    fireEvent.click(screen.getByRole("button", { name: "Record debit note" }));
    expect(await screen.findByText("Give a reason for the note.")).toBeTruthy();
    expect(api.createDebitNote).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText("Reason"), { target: { value: "Short delivery" } });
    fireEvent.click(screen.getByRole("button", { name: "Record debit note" }));
    await waitFor(() => expect(api.createDebitNote).toHaveBeenCalledTimes(1));
    const [id, body, key] = api.createDebitNote.mock.calls[0];
    expect(id).toBe("b1");
    expect(body).toMatchObject({ amount: "50.25", accountId: "e1", reason: "Short delivery" });
    expect(typeof key).toBe("string");
  });

  it("shows the server's reason when a debit note is refused", async () => {
    api.listBills.mockResolvedValue([BILL()]);
    api.createDebitNote.mockRejectedValue({ response: { data: { message: "That is more than is still owed on BILL-000001." } } });
    app("/accounting/bills");
    fireEvent.click(await screen.findByRole("button", { name: "Debit note" }));
    fireEvent.change(screen.getByLabelText("Expense account to adjust"), { target: { value: "e1" } });
    fireEvent.change(screen.getByLabelText("Reason"), { target: { value: "x" } });
    fireEvent.click(screen.getByRole("button", { name: "Record debit note" }));
    expect(await screen.findByText(/more than is still owed/)).toBeTruthy();
  });
});
