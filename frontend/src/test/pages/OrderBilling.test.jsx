import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const ops = vi.hoisted(() => ({ getOrderReceipts: vi.fn(), draftBillFromReceipt: vi.fn(), getOrderMatch: vi.fn(), getPrcSettings: vi.fn(), savePrcSettings: vi.fn(), payOrderBill: vi.fn(), getOrderPayments: vi.fn(), attachReceiptInvoice: vi.fn(), downloadReceiptInvoice: vi.fn() }));
vi.mock("../../pages/crm/download", () => ({ saveBlob: vi.fn() }));
const acc = vi.hoisted(() => ({ getVendors: vi.fn(), getAccounts: vi.fn() }));
vi.mock("../../api/ops", () => ops);
vi.mock("../../api/accounting", () => acc);
import OrderBilling from "../../pages/OrderBilling";

beforeEach(() => {
  vi.clearAllMocks();
  ops.getOrderReceipts.mockResolvedValue([{ id: "r1", at: "2026-03-01T10:00:00Z", by: "a@x.com", lines: [{ itemId: "i", quantity: 4 }], billId: null }]);
  ops.getPrcSettings.mockResolvedValue({ priceTolerancePct: "0", quantityTolerancePct: "0" }); ops.getOrderPayments.mockResolvedValue([]);
  acc.getVendors.mockResolvedValue([{ id: "v1", name: "Acme Ltd", active: true }]);
  acc.getAccounts.mockResolvedValue([{ id: "a1", code: "5300", name: "Purchases" }, { id: "g", code: "5000", name: "Costs", group: true }]);
});

describe("Order billing", () => {
  it("needs a vendor and account before making the draft, then shows the match issues", async () => {
    ops.draftBillFromReceipt.mockResolvedValue({ billId: "b1", created: true });
    ops.getOrderMatch.mockResolvedValue({ matched: false, discardedDrafts: 1, bills: [], lines: [{ item: "P-1 - Part", ordered: 10, received: 4, billed: 6, orderedPrice: 12.5, billedPrice: 13, issues: ["BILLED_MORE_THAN_RECEIVED", "PRICE_DIFFERS"] }] });
    render(<OrderBilling order={{ id: "o1", number: "PO-1" }} />);
    fireEvent.click(screen.getByRole("button", { name: "Bills for this order" }));
    const make = await screen.findByRole("button", { name: "Make draft bill" });
    expect(make.disabled).toBe(true);
    const [vendor, account] = screen.getAllByRole("combobox");
    expect([...account.querySelectorAll("option")].some((o) => o.textContent.includes("Costs"))).toBe(false);
    fireEvent.change(vendor, { target: { value: "v1" } }); fireEvent.change(account, { target: { value: "a1" } });
    fireEvent.click(make);
    await waitFor(() => expect(ops.draftBillFromReceipt).toHaveBeenCalledWith("r1", { vendorId: "v1", accountId: "a1" }));
    expect(await screen.findByText(/Draft bill made/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Check match" }));
    expect(await screen.findByText(/billed for more than arrived, price differs from the order/)).toBeTruthy();
    expect(screen.getByText(/1 draft bill\(s\) made from this order were discarded/)).toBeTruthy();
  });
  it("says so when accounting can't be reached", async () => {
    acc.getVendors.mockRejectedValue({ response: { status: 403 } });
    render(<OrderBilling order={{ id: "o1", number: "PO-1" }} />);
    fireEvent.click(screen.getByRole("button", { name: "Bills for this order" }));
    expect(await screen.findByRole("alert")).toBeTruthy();
  });
  it("saves the tolerance, attaches an invoice, and pays a bill with a reason when it is not matched", async () => {
    ops.savePrcSettings.mockResolvedValue({ priceTolerancePct: "2", quantityTolerancePct: "0" });
    ops.attachReceiptInvoice.mockResolvedValue({});
    ops.getOrderMatch.mockResolvedValue({ matched: false, discardedDrafts: 0, bills: [{ billId: "b1", label: "BILL-1", status: "ISSUED" }], lines: [] });
    ops.payOrderBill.mockResolvedValue({ note: "Recorded in the books. No money was sent from here." });
    render(<OrderBilling order={{ id: "o1", number: "PO-1" }} />);
    fireEvent.click(screen.getByRole("button", { name: "Bills for this order" }));
    await screen.findByLabelText("Price tolerance %");
    fireEvent.change(screen.getByLabelText("Price tolerance %"), { target: { value: "2" } });
    fireEvent.click(screen.getByRole("button", { name: "Save tolerance" }));
    await waitFor(() => expect(ops.savePrcSettings).toHaveBeenCalledWith({ priceTolerancePct: "2", quantityTolerancePct: "0" }));
    const file = new File(["x"], "inv.pdf", { type: "application/pdf" });
    fireEvent.change(screen.getByLabelText("Attach supplier invoice"), { target: { files: [file] } });
    await waitFor(() => expect(ops.attachReceiptInvoice).toHaveBeenCalledWith("r1", file));
    fireEvent.click(screen.getByRole("button", { name: "Check match" }));
    await screen.findByRole("form", { name: "Pay a bill" });
    const pf = screen.getByRole("form", { name: "Pay a bill" });
    const [bill, bank] = pf.querySelectorAll("select");
    fireEvent.change(bill, { target: { value: "b1" } }); fireEvent.change(bank, { target: { value: "a1" } });
    fireEvent.change(screen.getByLabelText("Amount"), { target: { value: "125" } });
    fireEvent.change(screen.getByLabelText("Why pay although it isn't matched"), { target: { value: "Price agreed by phone" } });
    fireEvent.click(screen.getByRole("button", { name: "Record payment" }));
    await waitFor(() => expect(ops.payOrderBill).toHaveBeenCalled());
    const [id, body] = ops.payOrderBill.mock.calls[0];
    expect(id).toBe("o1");
    expect(body).toMatchObject({ billId: "b1", bankAccountId: "a1", amount: "125", overrideReason: "Price agreed by phone" });
    expect(body.clientKey.length).toBeGreaterThanOrEqual(8);
    expect(await screen.findByText(/No money was sent from here/)).toBeTruthy();
  });
});
