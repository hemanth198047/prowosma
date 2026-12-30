import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const ax = vi.hoisted(() => vi.fn());
vi.mock("axios", () => ({ default: ax }));
import SupplierPortalPage from "../../pages/SupplierPortalPage";

const rfq = { id: "q1", number: "RFQ-00001", title: "Bolts", status: "OPEN", lines: [{ itemId: "i1", sku: "BOLT", name: "Bolt", quantity: "100" }] };
beforeEach(() => {
  vi.clearAllMocks(); sessionStorage.clear(); window.history.replaceState(null, "", "/supplier-portal?org=o1");
  ax.mockImplementation(({ method, url }) => {
    if (url.endsWith("/login")) return Promise.resolve({ data: { token: "T".repeat(43) } });
    if (url.endsWith("/me")) return Promise.resolve({ data: { email: "a@acme.test", supplier: "Acme", totpEnabled: true, mfaSetupRequired: false } });
    if (url.endsWith("/rfqs")) return Promise.resolve({ data: [rfq] });
    if (url.endsWith("/orders")) return Promise.resolve({ data: [{ id: "p1", number: "PO-00001", status: "APPROVED", total: "50.00", currency: "INR", lines: [{ itemId: "i1", name: "Bolt", quantity: "5", unitPrice: "10", received: "0" }] }] });
    if (url.endsWith("/quote")) return Promise.resolve({ data: {} });
    return Promise.resolve({ data: {} });
  });
});

describe("SupplierPortalPage", () => {
  it("signs in, sends each line's own price and shows the supplier's orders, using only its own token header", async () => {
    render(<SupplierPortalPage />);
    fireEvent.change(screen.getByLabelText("E-mail"), { target: { value: "a@acme.test" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "Correct-horse-2026" } });
    fireEvent.click(screen.getByRole("button", { name: "Sign in" }));
    expect(await screen.findByText("RFQ-00001")).toBeTruthy();
    expect(screen.getByText("PO-00001")).toBeTruthy();
    expect(ax).toHaveBeenCalledWith(expect.objectContaining({ url: expect.stringContaining("/api/public/supplier-portal/login"), data: expect.objectContaining({ org: "o1", email: "a@acme.test" }) }));
    fireEvent.change(screen.getByLabelText("Price for Bolt"), { target: { value: "9.5" } });
    fireEvent.change(screen.getByLabelText("Valid until"), { target: { value: "2099-01-01" } });
    fireEvent.click(screen.getByRole("button", { name: "Send quote" }));
    await waitFor(() => expect(ax).toHaveBeenCalledWith(expect.objectContaining({ url: expect.stringContaining("/rfqs/q1/quote"), headers: { "X-Supplier-Token": "T".repeat(43) }, data: expect.objectContaining({ lines: [{ itemId: "i1", unitPrice: "9.5" }] }) })));
    for (const c of ax.mock.calls) expect(c[0].headers.Authorization).toBeUndefined();
  });
  it("lets an invited person choose a password, and holds everything else back until the authenticator is set up when the buyer requires it", async () => {
    window.history.replaceState(null, "", "/supplier-portal?org=o1&invite=tok");
    const { unmount } = render(<SupplierPortalPage />);
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "Correct-horse-2026" } });
    fireEvent.click(screen.getByRole("button", { name: "Activate" }));
    await waitFor(() => expect(ax).toHaveBeenCalledWith(expect.objectContaining({ url: expect.stringContaining("/accept"), data: { org: "o1", invite: "tok", password: "Correct-horse-2026" } })));
    unmount();
    sessionStorage.setItem("supplierPortalToken", "T".repeat(43)); window.history.replaceState(null, "", "/supplier-portal?org=o1");
    ax.mockImplementation(({ url }) => Promise.resolve({ data: url.endsWith("/me") ? { email: "a@acme.test", supplier: "Acme", totpEnabled: false, mfaSetupRequired: true } : [] }));
    render(<SupplierPortalPage />);
    expect(await screen.findByText(/Set up your authenticator to continue/)).toBeTruthy();
    expect(screen.queryByText("Requests for quotation")).toBeNull();
  });
});
