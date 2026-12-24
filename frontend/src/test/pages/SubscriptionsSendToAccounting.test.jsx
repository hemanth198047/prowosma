import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

const ops = vi.hoisted(() => ({
  sbCoupons: vi.fn(), sbMe: vi.fn(), sbPlans: vi.fn(), sbSubs: vi.fn(), sbInvoices: vi.fn(), sbInvoiceAct: vi.fn(),
}));
const acc = vi.hoisted(() => ({ getCustomers: vi.fn(), getAccounts: vi.fn() }));
vi.mock("../../api/ops", () => ops);
vi.mock("../../api/accounting", () => acc);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
import SubscriptionsPage from "../../pages/SubscriptionsPage";

beforeEach(() => {
  vi.clearAllMocks();
  ops.sbMe.mockResolvedValue({ manager: true });
  ops.sbCoupons.mockResolvedValue([]); ops.sbPlans.mockResolvedValue([]); ops.sbSubs.mockResolvedValue([]);
  ops.sbInvoices.mockResolvedValue([{ id: "i1", number: "INV-00001", status: "OPEN", total: "100.00", paid: "0.00", currency: "INR" }]);
  acc.getCustomers.mockResolvedValue([{ id: "c1", name: "Acme" }]);
  acc.getAccounts.mockResolvedValue([{ id: "a1", code: "4100", name: "Sales", rootType: "INCOME" }]);
});

describe("Subscriptions: send an invoice to accounting", () => {
  it("shows the action on an open invoice and opens the form", async () => {
    render(<MemoryRouter><SubscriptionsPage /></MemoryRouter>);
    fireEvent.click(await screen.findByRole("tab", { name: /invoices/i }));
    fireEvent.click(await screen.findByRole("button", { name: "Send to accounting" }));
    expect(await screen.findByRole("form", { name: "Send INV-00001 to accounting" })).toBeTruthy();
  });
});
