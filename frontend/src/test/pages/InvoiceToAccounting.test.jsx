import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const ops = vi.hoisted(() => ({ sbInvoiceAct: vi.fn() }));
const acc = vi.hoisted(() => ({ getCustomers: vi.fn(), getAccounts: vi.fn() }));
vi.mock("../../api/ops", () => ops);
vi.mock("../../api/accounting", () => acc);
import InvoiceToAccounting from "../../components/InvoiceToAccounting";

beforeEach(() => {
  vi.clearAllMocks();
  acc.getCustomers.mockResolvedValue([{ id: "c1", name: "Acme" }, { id: "c2", name: "Old", active: false }]);
  acc.getAccounts.mockResolvedValue([{ id: "a1", code: "4100", name: "Sales", rootType: "INCOME" }, { id: "e1", code: "6000", name: "Rent", rootType: "EXPENSE" }, { id: "g", code: "4000", name: "Income", group: true }]);
});

describe("Invoice to accounting", () => {
  it("sends the chosen customer and account, and reports the outcome", async () => {
    ops.sbInvoiceAct.mockResolvedValue({ created: true });
    const done = vi.fn();
    render(<InvoiceToAccounting invoice={{ id: "i1", number: "INV-00001" }} onClose={() => {}} onDone={done} />);
    const form = await screen.findByRole("form", { name: "Send INV-00001 to accounting" });
    expect([...form.querySelectorAll("option")].some((o) => o.textContent === "Old" || o.textContent.includes("Income") || o.textContent.includes("Rent"))).toBe(false);
    const [cust, account] = form.querySelectorAll("select");
    fireEvent.change(cust, { target: { value: "c1" } }); fireEvent.change(account, { target: { value: "a1" } });
    fireEvent.submit(form);
    await waitFor(() => expect(ops.sbInvoiceAct).toHaveBeenCalledWith("i1", "draft-sales-invoice", { customerId: "c1", accountId: "a1" }));
    await waitFor(() => expect(done).toHaveBeenCalledWith(expect.stringContaining("Draft invoice made")));
  });
  it("shows the refusal and keeps the form open", async () => {
    ops.sbInvoiceAct.mockRejectedValue({ response: { data: { message: "Books are in INR." } } });
    const done = vi.fn();
    render(<InvoiceToAccounting invoice={{ id: "i1", number: "INV-00001" }} onClose={() => {}} onDone={done} />);
    const form = await screen.findByRole("form");
    const [cust, account] = form.querySelectorAll("select");
    fireEvent.change(cust, { target: { value: "c1" } }); fireEvent.change(account, { target: { value: "a1" } });
    fireEvent.submit(form);
    expect(await screen.findByText("Books are in INR.")).toBeTruthy();
    expect(done).not.toHaveBeenCalled();
  });
  it("says so when accounting can't be reached", async () => {
    acc.getCustomers.mockRejectedValue({ response: { status: 403 } });
    render(<InvoiceToAccounting invoice={{ id: "i1", number: "INV-00001" }} onClose={() => {}} onDone={() => {}} />);
    expect(await screen.findByRole("alert")).toBeTruthy();
  });
});
