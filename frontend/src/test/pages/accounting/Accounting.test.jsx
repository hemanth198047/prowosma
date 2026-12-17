import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { ToastContext } from "../../../components/ToastContext";

const api = vi.hoisted(() => ({
  accStatus: vi.fn(), accMe: vi.fn(), getAccounts: vi.fn(), getAccSettings: vi.fn(), listJournals: vi.fn(), postJournal: vi.fn(), reverseJournal: vi.fn(),
  getTrialBalance: vi.fn(), getProfitAndLoss: vi.fn(), getBalanceSheet: vi.fn(), getLedger: vi.fn(), seedDefaultChart: vi.fn(), createAccount: vi.fn(), updateAccount: vi.fn(),
  getFiscalYears: vi.fn(), listDrafts: vi.fn(), saveDraft: vi.fn(), discardDraft: vi.fn(), submitDraft: vi.fn(), approveDraft: vi.fn(), rejectDraft: vi.fn(), setSelfApproval: vi.fn(), closeFiscalYear: vi.fn(), reopenFiscalYear: vi.fn(), getAccMembers: vi.fn(), createFiscalYear: vi.fn(), setFiscalYearStatus: vi.fn(), setLockDate: vi.fn(), setBaseCurrency: vi.fn(), setAccMember: vi.fn(),
}));
vi.mock("../../../api/accounting", () => api);

import AccountingLayout from "../../../pages/accounting/AccountingLayout";
import JournalsView from "../../../pages/accounting/JournalsView";
import DraftsView from "../../../pages/accounting/DraftsView";
import SetupView from "../../../pages/accounting/SetupView";
import ChartView from "../../../pages/accounting/ChartView";
import { TrialBalanceView, ProfitAndLossView, BalanceSheetView } from "../../../pages/accounting/ReportsView";
import { toMinor, fromMinor, totals, fmt, today } from "../../../pages/accounting/accHelpers";

const ACCOUNTS = [
  { id: "a1", code: "1120", name: "Bank", rootType: "ASSET", group: false, active: true },
  { id: "a2", code: "4100", name: "Sales", rootType: "INCOME", group: false, active: true },
  { id: "g1", code: "1000", name: "Assets", rootType: "ASSET", group: true, active: true },
];
const ALL = ["READ", "MANAGE_ACCOUNTS", "POST_JOURNAL", "MANAGE_PERIODS", "MANAGE_MEMBERS", "APPROVE_JOURNAL"];

function app(path = "/accounting") {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/accounting" element={<AccountingLayout />}>
          <Route index element={<JournalsView />} />
          <Route path="accounts" element={<ChartView />} />
          <Route path="drafts" element={<DraftsView />} />
          <Route path="setup" element={<SetupView />} />
          <Route path="trial-balance" element={<TrialBalanceView />} />
          <Route path="profit-and-loss" element={<ProfitAndLossView />} />
          <Route path="balance-sheet" element={<BalanceSheetView />} />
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
  api.getAccSettings.mockResolvedValue({ baseCurrency: "INR" });
  api.listJournals.mockResolvedValue({ items: [], total: 0, page: 0, size: 25 });
});

describe("accounting money helpers", () => {
  it("parses decimals exactly and rejects too many decimals", () => {
    expect(toMinor("1,000.50")).toBe(100050n);
    expect(toMinor("0.1")).toBe(10n);
    expect(toMinor("")).toBe(0n);
    expect(toMinor("1.234")).toBeNull();
    expect(toMinor("-5")).toBeNull();
    expect(toMinor("12", 0)).toBe(12n);
    expect(fromMinor(100050n)).toBe("1000.50");
    expect(fromMinor(5n)).toBe("0.05");
  });
  it("0.1 + 0.2 style sums stay exact", () => {
    const t = totals([{ debit: "0.1", credit: "" }, { debit: "0.2", credit: "" }, { debit: "", credit: "0.3" }]);
    expect(t.balanced).toBe(true);
  });
  it("flags an unbalanced or invalid entry", () => {
    expect(totals([{ debit: "10", credit: "" }, { debit: "", credit: "9.99" }]).balanced).toBe(false);
    expect(totals([{ debit: "abc", credit: "" }, { debit: "", credit: "1" }]).valid).toBe(false);
  });
  it("today() is the local calendar date, not the UTC date", () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date(2026, 11, 17, 1, 30)); // 01:30 local on 17 Dec
    expect(today()).toBe("2026-12-17");
    vi.useRealTimers();
  });
  it("formats for display", () => expect(fmt("1000.5")).toBe("1,000.50"));
});

describe("AccountingLayout", () => {
  it("says plainly when accounting is switched off", async () => {
    api.accStatus.mockResolvedValue({ enabled: false });
    app();
    expect(await screen.findByText("Accounting isn't turned on")).toBeTruthy();
  });
  it("says why access was refused", async () => {
    api.accStatus.mockResolvedValue({ enabled: true, allowed: false, reason: "You don't have access to accounting yet." });
    app();
    expect(await screen.findByText("You don't have access to accounting yet.")).toBeTruthy();
  });
  it("shows an error state instead of crashing when the status call fails", async () => {
    api.accStatus.mockRejectedValue(new Error("down"));
    app();
    expect(await screen.findByText("Couldn't open accounting")).toBeTruthy();
  });
  it("hides the new-entry button from a viewer", async () => {
    api.accMe.mockResolvedValue({ role: "VIEWER", can: ["READ"] });
    app();
    await screen.findByText("No journal entries yet.");
    expect(screen.queryByText("New journal entry")).toBeNull();
  });
});

describe("JournalsView", () => {
  async function openForm() {
    app();
    fireEvent.click(await screen.findByText("New journal entry"));
    await screen.findByLabelText("Account, line 1");
  }
  const fill = (n, account, side, amount) => {
    fireEvent.change(screen.getByLabelText(`Account, line ${n}`), { target: { value: account } });
    fireEvent.change(screen.getByLabelText(`${side}, line ${n}`), { target: { value: amount } });
  };

  it("only offers ledger accounts, not groups", async () => {
    await openForm();
    const opts = [...screen.getByLabelText("Account, line 1").querySelectorAll("option")].map((o) => o.textContent);
    expect(opts.some((t) => t.includes("Bank"))).toBe(true);
    expect(opts.some((t) => t.includes("Assets"))).toBe(false);
  });

  it("blocks posting until debits equal credits and says by how much", async () => {
    await openForm();
    fill(1, "a1", "Debit", "100.00");
    fill(2, "a2", "Credit", "90.00");
    expect(screen.getByText(/Out of balance by 10.00/)).toBeTruthy();
    expect(screen.getByText("Post entry").disabled).toBe(true);
    expect(api.postJournal).not.toHaveBeenCalled();
  });

  it("posts a balanced entry with exact decimal text and an idempotency key", async () => {
    api.postJournal.mockResolvedValue({ id: "e1", label: "JE-000001" });
    await openForm();
    fill(1, "a1", "Debit", "1000.50");
    fill(2, "a2", "Credit", "1000.50");
    expect(screen.getByText("Balanced")).toBeTruthy();
    fireEvent.click(screen.getByText("Post entry"));
    await waitFor(() => expect(api.postJournal).toHaveBeenCalledTimes(1));
    const [body, key] = api.postJournal.mock.calls[0];
    expect(body.lines[0]).toMatchObject({ accountId: "a1", debit: "1000.50", credit: "0.00" });
    expect(body.lines[1]).toMatchObject({ accountId: "a2", debit: "0.00", credit: "1000.50" });
    expect(typeof key).toBe("string");
    expect(key.length).toBeGreaterThan(8);
  });

  it("sends typed amounts as plain decimals even when typed with commas", async () => {
    api.postJournal.mockResolvedValue({ id: "e1", label: "JE-000001" });
    await openForm();
    fill(1, "a1", "Debit", "1,00,000.5");
    fill(2, "a2", "Credit", "1,00,000.50");
    fireEvent.click(screen.getByText("Post entry"));
    await waitFor(() => expect(api.postJournal).toHaveBeenCalledTimes(1));
    const [body] = api.postJournal.mock.calls[0];
    expect(body.lines[0]).toMatchObject({ debit: "100000.50", credit: "0.00" });
    expect(body.lines[1]).toMatchObject({ debit: "0.00", credit: "100000.50" });
  });

  it("shows the server's reason when posting is refused (e.g. locked period)", async () => {
    api.postJournal.mockRejectedValue({ response: { data: { code: "PERIOD_LOCKED", message: "That date is in a locked period." } } });
    await openForm();
    fill(1, "a1", "Debit", "5");
    fill(2, "a2", "Credit", "5");
    fireEvent.click(screen.getByText("Post entry"));
    expect(await screen.findByText("That date is in a locked period.")).toBeTruthy();
  });

  it("offers Reverse only on manual, not-yet-reversed entries", async () => {
    api.listJournals.mockResolvedValue({ total: 3, page: 0, size: 25, items: [
      { entry: { id: "e1", label: "JE-000001", date: "2026-04-10", total: "10.00", kind: "MANUAL" } },
      { entry: { id: "e2", label: "JE-000002", date: "2026-04-11", total: "5.00", kind: "MANUAL" }, reversedById: "e3", reversedByLabel: "JE-000003" },
      { entry: { id: "e3", label: "JE-000003", date: "2026-04-12", total: "5.00", kind: "REVERSAL" } },
    ] });
    app();
    await screen.findByText("JE-000001");
    expect(screen.getAllByText("Reverse")).toHaveLength(1);
    expect(screen.getByText("Reversed by JE-000003")).toBeTruthy();
  });

  it("shows an error, not a blank page, when the list can't load", async () => {
    api.listJournals.mockRejectedValue(new Error("x"));
    app();
    expect(await screen.findByText("Couldn't load journal entries.")).toBeTruthy();
  });
});

describe("ChartView and TrialBalanceView", () => {
  it("offers the starter chart on an empty chart", async () => {
    api.getAccounts.mockResolvedValue([]);
    app("/accounting/accounts");
    expect(await screen.findByText("Add a starter chart")).toBeTruthy();
  });
  it("shows the trial balance totals and the balanced notice", async () => {
    api.getTrialBalance.mockResolvedValue({ asOf: "2026-04-30", currency: "INR", balanced: true, totalDebit: "1000.50", totalCredit: "1000.50",
      rows: [{ accountId: "a1", code: "1120", name: "Bank", rootType: "ASSET", debit: "1000.50", credit: "0.00" }] });
    app("/accounting/trial-balance");
    expect(await screen.findByText("Debits equal credits.")).toBeTruthy();
    expect(screen.getAllByText("1,000.50").length).toBeGreaterThan(1);
  });
  it("warns when a trial balance does not balance", async () => {
    api.getTrialBalance.mockResolvedValue({ asOf: "2026-04-30", currency: "INR", balanced: false, totalDebit: "2.00", totalCredit: "1.00", rows: [] });
    app("/accounting/trial-balance");
    expect(await screen.findByText(/Debits and credits differ/)).toBeTruthy();
  });
});

describe("statements", () => {
  const sec = (type, rows) => ({ rootType: type, rows, total: rows.reduce((a, r) => a + Number(r.amount), 0).toFixed(2) });
  it("shows profit and loss with net profit", async () => {
    api.getProfitAndLoss.mockResolvedValue({ from: "2026-01-01", to: "2026-12-31", currency: "INR", income: sec("INCOME", [{ accountId: "a2", code: "4100", name: "Sales", amount: "1200.25" }]), expense: sec("EXPENSE", []), netProfit: "1200.25" });
    app("/accounting/profit-and-loss");
    expect(await screen.findByText("Net profit")).toBeTruthy();
    expect(screen.getAllByText("1,200.25").length).toBeGreaterThan(0);
  });
  it("labels a negative result as a loss", async () => {
    api.getProfitAndLoss.mockResolvedValue({ from: "2026-01-01", to: "2026-12-31", currency: "INR", income: sec("INCOME", []), expense: sec("EXPENSE", []), netProfit: "-50.00" });
    app("/accounting/profit-and-loss");
    expect(await screen.findByText("Net loss")).toBeTruthy();
  });
  it("shows the balance sheet and its balanced notice, or a warning", async () => {
    const base = { asOf: "2026-12-31", currency: "INR", assets: sec("ASSET", [{ accountId: "a1", code: "1120", name: "Bank", amount: "10.00" }]), liabilities: sec("LIABILITY", []), equity: sec("EQUITY", [{ accountId: "q", code: "3100", name: "Capital", amount: "10.00" }]), earnings: "0.00", totalLiabilitiesAndEquity: "10.00" };
    api.getBalanceSheet.mockResolvedValue({ ...base, balanced: true });
    const { unmount } = app("/accounting/balance-sheet");
    expect(await screen.findByText("Assets equal liabilities plus equity.")).toBeTruthy();
    unmount();
    api.getBalanceSheet.mockResolvedValue({ ...base, balanced: false });
    app("/accounting/balance-sheet");
    expect(await screen.findByText(/differ/)).toBeTruthy();
  });
  it("shows the server's reason when a report is refused", async () => {
    api.getProfitAndLoss.mockRejectedValue({ response: { data: { message: "The from date is after the to date." } } });
    app("/accounting/profit-and-loss");
    expect(await screen.findByText("The from date is after the to date.")).toBeTruthy();
  });
});

describe("year-end closing", () => {
  const YEAR = { id: "y1", name: "FY 2026", startDate: "2026-01-01", endDate: "2026-12-31", status: "OPEN" };
  beforeEach(() => {
    api.getFiscalYears.mockResolvedValue([YEAR]);
    api.getAccounts.mockResolvedValue([...ACCOUNTS, { id: "q1", code: "3100", name: "Retained earnings", rootType: "EQUITY", group: false, active: true }]);
    api.getAccMembers.mockResolvedValue([]);
  });
  it("closes a year with the chosen equity account", async () => {
    api.closeFiscalYear.mockResolvedValue({ ...YEAR, status: "CLOSED", closingEntryId: "e9" });
    app("/accounting/setup");
    fireEvent.click(await screen.findByText("Close with closing entry…"));
    fireEvent.change(await screen.findByLabelText(/Equity account/), { target: { value: "q1" } });
    fireEvent.click(screen.getByText("Post closing entry and close year"));
    await waitFor(() => expect(api.closeFiscalYear).toHaveBeenCalledWith("y1", "q1"));
  });
  it("offers Reopen year, not the plain reopen, for a year closed with an entry", async () => {
    api.getFiscalYears.mockResolvedValue([{ ...YEAR, status: "CLOSED", closingEntryId: "e9" }]);
    api.reopenFiscalYear.mockResolvedValue({ ...YEAR });
    app("/accounting/setup");
    fireEvent.click(await screen.findByText("Reopen year"));
    await waitFor(() => expect(api.reopenFiscalYear).toHaveBeenCalledWith("y1"));
    expect(screen.queryByText("Reopen")).toBeNull();
  });
  it("shows the server's reason when closing is refused", async () => {
    api.closeFiscalYear.mockRejectedValue({ response: { data: { message: "There are no income or expense postings in this year." } } });
    const show = vi.fn();
    render(
      <ToastContext.Provider value={{ show }}>
        <MemoryRouter initialEntries={["/accounting/setup"]}>
          <Routes><Route path="/accounting" element={<AccountingLayout />}><Route path="setup" element={<SetupView />} /></Route></Routes>
        </MemoryRouter>
      </ToastContext.Provider>
    );
    fireEvent.click(await screen.findByText("Close with closing entry…"));
    fireEvent.change(await screen.findByLabelText(/Equity account/), { target: { value: "q1" } });
    fireEvent.click(screen.getByText("Post closing entry and close year"));
    await waitFor(() => expect(show).toHaveBeenCalledWith("There are no income or expense postings in this year.", "error"));
  });
});

describe("draft journals", () => {
  const D = (over) => ({ id: "d1", date: "2026-04-10", memo: "Rent", createdBy: "me@x.com", status: "DRAFT", lines: [{ accountId: "a1", debit: "100.00", credit: "0.00" }, { accountId: "a2", debit: "0.00", credit: "100.00" }], ...over });
  beforeEach(() => api.accMe.mockResolvedValue({ email: "me@x.com", role: "ACC_ADMIN", can: ALL }));

  it("saves a work-in-progress draft without needing it to balance", async () => {
    api.listDrafts.mockResolvedValue([]);
    api.saveDraft.mockResolvedValue(D());
    app("/accounting/drafts");
    fireEvent.click(await screen.findByText("New draft"));
    fireEvent.change(await screen.findByLabelText("Account, line 1"), { target: { value: "a1" } });
    fireEvent.change(screen.getByLabelText("Debit, line 1"), { target: { value: "50" } });
    fireEvent.click(screen.getByText("Save as draft"));
    await waitFor(() => expect(api.saveDraft).toHaveBeenCalledTimes(1));
    const [id, body] = api.saveDraft.mock.calls[0];
    expect(id).toBeUndefined();
    expect(body.lines[0]).toMatchObject({ accountId: "a1", debit: "50.00", credit: "0.00" });
  });

  it("lets the preparer submit, and the submitter see why they can't approve their own draft", async () => {
    api.listDrafts.mockResolvedValue([D({ status: "SUBMITTED", submittedBy: "me@x.com" })]);
    app("/accounting/drafts");
    const approve = await screen.findByText("Approve and post");
    expect(approve.disabled).toBe(true);
  });

  it("lets another approver approve or send back with a reason", async () => {
    api.listDrafts.mockResolvedValue([D({ status: "SUBMITTED", submittedBy: "maker@x.com", createdBy: "maker@x.com" })]);
    api.approveDraft.mockResolvedValue(D({ status: "POSTED" }));
    api.rejectDraft.mockResolvedValue(D({ status: "REJECTED" }));
    app("/accounting/drafts");
    fireEvent.click(await screen.findByText("Approve and post"));
    await waitFor(() => expect(api.approveDraft).toHaveBeenCalledWith("d1"));
    vi.spyOn(window, "prompt").mockReturnValue("Wrong account");
    fireEvent.click(screen.getByText("Send back"));
    await waitFor(() => expect(api.rejectDraft).toHaveBeenCalledWith("d1", "Wrong account"));
  });

  it("an accountant sees no approve buttons and a sent-back draft shows its reason", async () => {
    api.accMe.mockResolvedValue({ email: "me@x.com", role: "ACCOUNTANT", can: ["READ", "MANAGE_ACCOUNTS", "POST_JOURNAL"] });
    api.listDrafts.mockResolvedValue([D({ status: "REJECTED", rejectReason: "Wrong income account" }), D({ id: "d2", status: "SUBMITTED", submittedBy: "other@x.com", createdBy: "other@x.com" })]);
    app("/accounting/drafts");
    expect(await screen.findByText(/Wrong income account/)).toBeTruthy();
    expect(screen.queryByText("Approve and post")).toBeNull();
    expect(screen.getAllByText("Submit")).toHaveLength(1);   // only their own draft
  });

  it("shows an error, not a blank page, when drafts can't load", async () => {
    api.listDrafts.mockRejectedValue(new Error("x"));
    app("/accounting/drafts");
    expect(await screen.findByText("Couldn't load drafts.")).toBeTruthy();
  });
});
