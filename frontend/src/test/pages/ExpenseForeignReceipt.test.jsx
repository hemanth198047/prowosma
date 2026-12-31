import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({
  expMe: vi.fn(), expPolicy: vi.fn(), expClaims: vi.fn(), expClaim: vi.fn(), expAdvances: vi.fn(), expTrips: vi.fn(), expBudgets: vi.fn(), expAddLine: vi.fn(), expReadReceipt: vi.fn(), expNewTrip: vi.fn(), expTripBooking: vi.fn(), expSavePolicy: vi.fn(),
}));
const acc = vi.hoisted(() => ({ getAccounts: vi.fn() }));
vi.mock("../../api/ops", () => new Proxy(api, { has: () => true, get: (t, k) => (k in t ? t[k] : k === "then" ? undefined : (t[k] = vi.fn().mockResolvedValue([]))) }));
vi.mock("../../api/accounting", () => acc);
vi.mock("../../components/ToastContext", () => ({ useToast: () => ({ show: vi.fn() }) }));
vi.mock("../../components/PageHeader", () => ({ default: ({ title }) => <h1>{title}</h1> }));

import ExpensePage from "../../pages/ExpensePage";

const CLAIM = { id: "c1", number: "EXP-00001", employee: "m@x.com", title: "Visit", total: "8350.00", status: "DRAFT", flags: [{ code: "RATE_UNCHECKED", message: "Typed rate has no Accounting rate to compare with." }],
  lines: [{ id: "l1", date: "2026-12-30", kind: "EXPENSE", merchant: "Hotel", categoryCode: "TRAVEL", amount: "8350.00", originalAmount: "100.00", originalCurrency: "USD", rate: "83.5", rateSource: "RBI reference rate", rateDate: "2026-12-30" }] };

beforeEach(() => {
  vi.clearAllMocks();
  api.expMe.mockResolvedValue({ manager: true });
  api.expPolicy.mockResolvedValue({ currency: "INR", categories: [{ code: "TRAVEL", name: "Travel" }], perDiem: [], accounts: {} });
  api.expClaims.mockResolvedValue([{ id: "c1", number: "EXP-00001", employee: "m@x.com", title: "Visit", total: "8350.00", status: "DRAFT" }]);
  api.expClaim.mockResolvedValue(CLAIM);
  api.expAdvances.mockResolvedValue([]); api.expBudgets.mockResolvedValue([]);
  api.expTrips.mockResolvedValue([{ id: "t1", number: "TRP-1", employee: "m@x.com", destination: "Pune", from: "2026-12-30", to: "2026-12-31", status: "APPROVED", links: [{ label: "Fare", url: "https://airline.test/f" }], bookings: [{ reference: "PNR123" }] }]);
  acc.getAccounts.mockResolvedValue([]);
});

async function openClaim() {
  render(<ExpensePage />);
  fireEvent.click(await screen.findByRole("button", { name: "Open" }));
  await screen.findByText(/Add line/);
}

describe("Expenses: foreign currency, receipt reading and travel links", () => {
  it("shows the original amount, rate, source and date on a foreign line, and the rate flags", async () => {
    await openClaim();
    expect(await screen.findByText(/100\.00 USD at 83\.5 \(RBI reference rate, 2026-12-30\)/)).toBeTruthy();
    expect(screen.getByText("RATE_UNCHECKED")).toBeTruthy();
  });

  it("reads a receipt, shows each suggestion with its confidence, and links the reading to the line without filling anything in", async () => {
    api.expReadReceipt.mockResolvedValue({ readId: "r1", fileId: "f1", needsReview: true, suggestion: { amount: { value: "1234.50", confidence: "LOW", note: "Several different totals were found." }, currency: { value: "INR", confidence: "HIGH" }, date: { value: null, confidence: "LOW" }, merchant: { value: "Cafe", confidence: "MEDIUM" } } });
    api.expAddLine.mockResolvedValue({});
    await openClaim();
    fireEvent.change(screen.getByLabelText("Receipt file id"), { target: { value: " f1 " } });
    fireEvent.click(screen.getByRole("button", { name: "Read receipt" }));
    await waitFor(() => expect(api.expReadReceipt).toHaveBeenCalledWith("f1"));
    expect(await screen.findByText(/Please review/)).toBeTruthy();
    const list = screen.getByLabelText("Receipt suggestions");
    expect(list.textContent).toContain("1234.50");
    expect(list.textContent).toContain("low confidence");
    expect(list.textContent).toContain("not found");
    expect(screen.getByLabelText(/^Amount/).value).toBe("");   // nothing was typed for the person
    fireEvent.change(screen.getByLabelText(/^Date/), { target: { value: "2026-12-30" } });
    fireEvent.change(screen.getByLabelText(/^Merchant/), { target: { value: "Cafe" } });
    fireEvent.change(screen.getByLabelText(/^Amount/), { target: { value: "1200" } });
    fireEvent.change(screen.getByLabelText(/^Category/), { target: { value: "TRAVEL" } });
    fireEvent.change(screen.getByLabelText(/^Receipt \(file id\)/), { target: { value: "f1" } });
    fireEvent.click(screen.getAllByRole("button", { name: "Add line" }).pop());
    await waitFor(() => expect(api.expAddLine).toHaveBeenCalled());
    expect(api.expAddLine.mock.calls[0][1]).toMatchObject({ kind: "EXPENSE", receiptRef: "f1", receiptReadId: "r1", amount: "1200" });
  });

  it("says a receipt could not be read and leaves the person to type it in", async () => {
    api.expReadReceipt.mockRejectedValue({ response: { data: { message: "The text on this receipt could not be read." } } });
    await openClaim();
    fireEvent.change(screen.getByLabelText("Receipt file id"), { target: { value: "f9" } });
    fireEvent.click(screen.getByRole("button", { name: "Read receipt" }));
    expect((await screen.findByRole("alert")).textContent).toContain("could not be read");
  });

  it("sends booking links with a trip request and records a booking reference on an approved trip", async () => {
    api.expNewTrip.mockResolvedValue({}); api.expTripBooking.mockResolvedValue({});
    render(<ExpensePage />);
    fireEvent.click(await screen.findByRole("tab", { name: "Travel" }));
    expect((await screen.findAllByText(/Fare: https:\/\/airline\.test\/f/)).length).toBeGreaterThan(0);
    expect(screen.getByText("PNR123")).toBeTruthy();
    fireEvent.change(screen.getByLabelText(/Destination/), { target: { value: "Pune" } });
    fireEvent.change(screen.getByLabelText(/Purpose/), { target: { value: "Client" } });
    fireEvent.change(screen.getByLabelText(/Leaving/), { target: { value: "2026-12-30" } });
    fireEvent.change(screen.getByLabelText(/Returning/), { target: { value: "2026-12-31" } });
    fireEvent.change(screen.getByLabelText(/Booking links/), { target: { value: "Fare,https://airline.test/f\nhttps://hotel.test/r" } });
    fireEvent.click(screen.getByRole("button", { name: "Request trip" }));
    await waitFor(() => expect(api.expNewTrip).toHaveBeenCalled());
    expect(api.expNewTrip.mock.calls[0][0].links).toEqual([{ label: "Fare", url: "https://airline.test/f" }, { label: "Link", url: "https://hotel.test/r" }]);
    vi.spyOn(window, "prompt").mockReturnValue("PNR777");
    fireEvent.click(screen.getByRole("button", { name: "Record booking" }));
    await waitFor(() => expect(api.expTripBooking).toHaveBeenCalledWith("t1", { reference: "PNR777" }));
  });
});
