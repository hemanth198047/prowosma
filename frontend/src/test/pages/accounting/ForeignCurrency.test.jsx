import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  accStatus: vi.fn(), accMe: vi.fn(), getAccounts: vi.fn(), listExchangeRates: vi.fn(), setExchangeRate: vi.fn(), importExchangeRates: vi.fn(), postForeignJournal: vi.fn(), revalueForeign: vi.fn(),
}));
vi.mock("../../../api/accounting", () => api);

import AccountingLayout from "../../../pages/accounting/AccountingLayout";
import ForeignCurrencyView from "../../../pages/accounting/ForeignCurrencyView";

const ALL = ["READ", "MANAGE_ACCOUNTS", "POST_JOURNAL", "MANAGE_PERIODS"];
const ACCOUNTS = [{ id: "a1", code: "1120", name: "Bank", rootType: "ASSET" }, { id: "a2", code: "4200", name: "Service income", rootType: "INCOME" }, { id: "a3", code: "4900", name: "Exchange gain/loss", rootType: "INCOME" }];

function app(can = ALL) {
  api.accMe.mockResolvedValue({ role: "ACC_ADMIN", can });
  return render(
    <MemoryRouter initialEntries={["/accounting/foreign-currency"]}>
      <Routes><Route path="/accounting" element={<AccountingLayout />}><Route path="foreign-currency" element={<ForeignCurrencyView />} /></Route></Routes>
    </MemoryRouter>
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  api.accStatus.mockResolvedValue({ enabled: true, initialised: true });
  api.getAccounts.mockResolvedValue(ACCOUNTS);
  api.listExchangeRates.mockResolvedValue([{ id: "r1", currency: "USD", date: "2026-03-01", rate: 83.1234, source: "RBI reference rate" }]);
});

describe("Foreign currency", () => {
  it("lists rates with their source", async () => {
    app();
    expect(await screen.findByText("RBI reference rate")).toBeTruthy();
  });

  it("saves a rate with its source", async () => {
    api.setExchangeRate.mockResolvedValue({});
    app();
    const form = await screen.findByRole("form", { name: "Add exchange rate" });
    const inputs = form.querySelectorAll("input");
    fireEvent.change(inputs[0], { target: { value: "usd" } });
    fireEvent.change(inputs[2], { target: { value: "83.5" } });
    fireEvent.change(inputs[3], { target: { value: "Bank statement" } });
    fireEvent.submit(form);
    await waitFor(() => expect(api.setExchangeRate).toHaveBeenCalledWith(expect.objectContaining({ currency: "USD", rate: "83.5", source: "Bank statement" })));
  });

  it("imports rates and shows each bad row when the file is refused", async () => {
    api.importExchangeRates.mockResolvedValueOnce({ imported: 0, unchanged: 0, errors: ["row 2: the rate isn't a number"] });
    app();
    const form = await screen.findByRole("form", { name: "Import exchange rates", hidden: true });
    fireEvent.change(form.querySelector("textarea"), { target: { value: "USD,2026-03-01,abc" } });
    fireEvent.change(form.querySelector("input"), { target: { value: "RBI" } });
    fireEvent.submit(form);
    await waitFor(() => expect(api.importExchangeRates).toHaveBeenCalledWith({ csv: "USD,2026-03-01,abc", source: "RBI" }));
    expect(await screen.findByText("row 2: the rate isn't a number")).toBeTruthy();
    api.importExchangeRates.mockResolvedValueOnce({ imported: 1, unchanged: 0, errors: [] });
    fireEvent.change(form.querySelector("textarea"), { target: { value: "USD,2026-03-01,83" } });
    fireEvent.submit(form);
    await waitFor(() => expect(api.importExchangeRates).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(screen.queryByText("row 2: the rate isn't a number")).toBeNull());
  });

  it("only offers income and expense accounts for gains and losses", async () => {
    app();
    const form = await screen.findByRole("form", { name: "Revalue currency" });
    await waitFor(() => expect(form.querySelectorAll("option").length).toBeGreaterThan(1));
    const options = [...form.querySelectorAll("option")].map((o) => o.textContent);
    expect(options.some((t) => t.includes("Bank"))).toBe(false);
    expect(options.some((t) => t.includes("Exchange gain/loss"))).toBe(true);
  });

  it("says when nothing needed adjusting", async () => {
    api.revalueForeign.mockResolvedValue({ rate: "84", rateDate: "2026-03-31", unrealisedPosted: false, realisedPosted: false });
    app();
    const form = await screen.findByRole("form", { name: "Revalue currency" });
    await waitFor(() => expect(form.querySelectorAll("option").length).toBeGreaterThan(1));
    fireEvent.change(form.querySelectorAll("input")[0], { target: { value: "USD" } });
    fireEvent.change(form.querySelector("select"), { target: { value: "a3" } });
    fireEvent.submit(form);
    await waitFor(() => expect(api.revalueForeign).toHaveBeenCalledWith(expect.objectContaining({ currency: "USD", unrealisedAccountId: "a3" })));
    expect(await screen.findByText(/Rate used: 84/)).toBeTruthy();
  });

  it("hides the posting forms from people who can only read", async () => {
    app(["READ"]);
    await screen.findByText("RBI reference rate");
    expect(screen.queryByRole("form", { name: "Revalue currency" })).toBeNull();
    expect(screen.queryByRole("form", { name: "Add exchange rate" })).toBeNull();
  });
});
