import { describe, it, expect, vi } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";

const h = vi.hoisted(() => ({
  crm: { setQuoteChain: vi.fn(), getQuoteSettings: vi.fn(), setQuoteSettings: vi.fn(), contractRemindEmail: vi.fn(), contractSendProvider: vi.fn(), contractProviderSync: vi.fn(), downloadContractPdf: vi.fn(), quoteProviderRequest: vi.fn(), quoteProviderSync: vi.fn() },
  ops: { shopLogin: vi.fn(), shopRegister: vi.fn(), shopMyOrders: vi.fn(), shopLogout: vi.fn(), shopForgot: vi.fn(), shopReset: vi.fn(), shopPay: vi.fn() },
}));
vi.mock("../api/crm", () => h.crm);
vi.mock("../api/ops", () => h.ops);

import QuoteApprovalSettings from "../pages/crm/QuoteApprovalSettings";
import ContractSigningExtras from "../pages/crm/ContractSigningExtras";
import QuoteProviderSign from "../pages/crm/QuoteProviderSign";
import ShopAccount from "../components/ShopAccount";
import ShopCardPay from "../components/ShopCardPay";

describe("Batch 4/5 screens", () => {
  it("saves named approvers and levels as typed", async () => {
    h.crm.getQuoteSettings.mockResolvedValue({ firstApprovalDiscountPct: 15, secondApprovalDiscountPct: null, firstApprovers: ["a@x.com"], levels: [] });
    h.crm.setQuoteChain.mockResolvedValue({ firstApprovalDiscountPct: 15, firstApprovers: ["a@x.com"], levels: [{ name: "Director", fromDiscountPct: 30, approvers: ["d@x.com"] }] });
    render(<QuoteApprovalSettings canConfigure />);
    await screen.findByLabelText(/First approval/);
    fireEvent.click(screen.getByText("Add level"));
    fireEvent.change(screen.getByLabelText("Level name"), { target: { value: "Director" } });
    fireEvent.change(screen.getByLabelText(/Applies above/), { target: { value: "30" } });
    fireEvent.change(screen.getByLabelText("Approvers"), { target: { value: "d@x.com" } });
    fireEvent.click(screen.getByText("Save approvers"));
    await waitFor(() => expect(h.crm.setQuoteChain).toHaveBeenCalledWith({ firstApprovers: ["a@x.com"], levels: [{ name: "Director", fromDiscountPct: "30", approvers: ["d@x.com"] }] }));
    expect(await screen.findByText(/Quotes already waiting keep/)).toBeTruthy();
  });

  it("shows reminders only while out for signature, and provider sync on the provider path", async () => {
    const act = vi.fn(async (fn) => fn());
    h.crm.contractRemindEmail.mockResolvedValue({ emailed: ["a@x.com"], note: "Reminders sent." });
    const { rerender } = render(<ContractSigningExtras doc={{ id: "d1", status: "OUT_FOR_SIGNATURE", approvals: [] }} act={act} />);
    fireEvent.click(screen.getByText("E-mail reminders now"));
    await waitFor(() => expect(h.crm.contractRemindEmail).toHaveBeenCalledWith("d1"));
    expect(await screen.findByText(/1 e-mailed/)).toBeTruthy();
    rerender(<ContractSigningExtras doc={{ id: "d1", status: "OUT_FOR_SIGNATURE", providerId: "TEST", providerRef: "r1", approvals: [] }} act={act} />);
    expect(screen.queryByText("E-mail reminders now")).toBeNull();
    expect(screen.getByText(/Check with TEST/)).toBeTruthy();
    expect(screen.getByText(/stand-in, not a certified provider/)).toBeTruthy();
  });

  it("renders with no props", () => {
    render(<ContractSigningExtras />); render(<ShopAccount />); render(<ShopCardPay />); render(<QuoteProviderSign />);
  });

  it("requests a quote signature and checks it", async () => {
    h.crm.quoteProviderRequest.mockResolvedValue({ provider: "TEST", reference: "t1", status: "PENDING" });
    h.crm.quoteProviderSync.mockResolvedValue({ provider: "TEST", reference: "t1", status: "COMPLETED" });
    const done = vi.fn();
    render(<QuoteProviderSign quoteId="q1" onDecided={done} />);
    fireEvent.change(screen.getByLabelText("Signer name"), { target: { value: "Priya Rao" } });
    fireEvent.change(screen.getByLabelText("Signer e-mail"), { target: { value: "p@c.test" } });
    fireEvent.click(screen.getByText("Request"));
    fireEvent.click(await screen.findByText("Check the result"));
    await waitFor(() => expect(done).toHaveBeenCalled());
    expect(h.crm.quoteProviderRequest).toHaveBeenCalledWith("q1", { provider: "TEST", name: "Priya Rao", email: "p@c.test" });
  });

  it("signs a shopper in and lists their orders", async () => {
    h.ops.shopLogin.mockResolvedValue({ session: "tok", email: "a@b.c", name: "A" });
    h.ops.shopMyOrders.mockResolvedValue([{ number: "O-1", status: "PLACED", total: "10", currency: "INR" }]);
    const Wrap = () => { const [s, setS] = (require("react")).useState(null); return <ShopAccount slug="s" session={s} setSession={setS} />; };
    render(<Wrap />);
    fireEvent.change(screen.getByLabelText(/^Email/), { target: { value: "a@b.c" } });
    fireEvent.change(screen.getByLabelText(/^Password/), { target: { value: "longenough1" } });
    fireEvent.click(screen.getByRole("button", { name: "Sign in", hidden: false }));
    fireEvent.click(await screen.findByText("My orders"));
    expect(await screen.findByText(/O-1/)).toBeTruthy();
    expect(h.ops.shopLogin).toHaveBeenCalledWith("s", { email: "a@b.c", password: "longenough1" });
  });

  it("pays a card order with a token and shows the server's refusal otherwise", async () => {
    h.ops.shopPay.mockRejectedValueOnce({ response: { data: { message: "That payment was declined." } } }).mockResolvedValueOnce({ ok: true });
    render(<ShopCardPay slug="s" order={{ number: "O-1", trackingCode: "T" }} email="a@b.c" />);
    fireEvent.change(screen.getByLabelText("Payment token"), { target: { value: "test_decline" } });
    fireEvent.click(screen.getByText("Pay now"));
    expect(await screen.findByText(/declined/)).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Payment token"), { target: { value: "test_ok" } });
    fireEvent.click(screen.getByText("Pay now"));
    expect(await screen.findByText(/Payment received/)).toBeTruthy();
  });
});
