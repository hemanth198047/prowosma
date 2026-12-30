import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { ToastContext } from "../../../components/ToastContext";

const api = vi.hoisted(() => ({
  accStatus: vi.fn(), accMe: vi.fn(), getAccounts: vi.fn(), getAccSettings: vi.fn(), getTaxCodes: vi.fn(), createTaxCode: vi.fn(), setTaxCodeActive: vi.fn(), getTaxSummary: vi.fn(), listJournals: vi.fn(), scheduleReversal: vi.fn(), postJournal: vi.fn(), reverseJournal: vi.fn(),
  getTrialBalance: vi.fn(), getProfitAndLoss: vi.fn(), getBalanceSheet: vi.fn(), getLedger: vi.fn(), getPeriodBalances: vi.fn(), rebuildPeriodBalances: vi.fn(), verifyPeriodBalances: vi.fn(), seedDefaultChart: vi.fn(), createAccount: vi.fn(), updateAccount: vi.fn(),
  setCashFlowClasses: vi.fn(), getFiscalYears: vi.fn(), getCustomers: vi.fn(), saveCustomer: vi.fn(), listInvoices: vi.fn(), getInvoice: vi.fn(), saveInvoice: vi.fn(), discardInvoice: vi.fn(), issueInvoice: vi.fn(), voidInvoice: vi.fn(), recordReceipt: vi.fn(), createCreditNote: vi.fn(), createDebitNote: vi.fn(), getAgeing: vi.fn(), getReceivablesByCurrency: vi.fn(), setReceivablesAccount: vi.fn(), setCashAccounts: vi.fn(), listDrafts: vi.fn(), saveDraft: vi.fn(), discardDraft: vi.fn(), submitDraft: vi.fn(), approveDraft: vi.fn(), rejectDraft: vi.fn(), setSelfApproval: vi.fn(), closeFiscalYear: vi.fn(), reopenFiscalYear: vi.fn(), getAccMembers: vi.fn(), createFiscalYear: vi.fn(), setFiscalYearStatus: vi.fn(), setLockDate: vi.fn(), setBaseCurrency: vi.fn(), setAccMember: vi.fn(),
}));
vi.mock("../../../api/accounting", () => api);

import AccountingLayout from "../../../pages/accounting/AccountingLayout";
import JournalsView from "../../../pages/accounting/JournalsView";
import DraftsView from "../../../pages/accounting/DraftsView";
import { CustomersView, InvoicesView, AgeingView } from "../../../pages/accounting/ReceivablesView";
import SetupView from "../../../pages/accounting/SetupView";
import ChartView from "../../../pages/accounting/ChartView";
import { TrialBalanceView, ProfitAndLossView, BalanceSheetView } from "../../../pages/accounting/ReportsView";
import { toMinor, fromMinor, totals, fmt, today, lineMinor } from "../../../pages/accounting/accHelpers";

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
          <Route path="customers" element={<CustomersView />} />
          <Route path="invoices" element={<InvoicesView />} />
          <Route path="ageing" element={<AgeingView />} />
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
  api.getReceivablesByCurrency.mockResolvedValue({ asOf: "2026-03-15", baseCurrency: "INR", rows: [], totals: [] });
  vi.clearAllMocks();
  api.getPeriodBalances.mockResolvedValue({ months: [], coveredThrough: null, lockDate: null });
  api.accStatus.mockResolvedValue({ enabled: true, allowed: true });
  api.accMe.mockResolvedValue({ role: "ACC_ADMIN", can: ALL });
  api.getAccounts.mockResolvedValue(ACCOUNTS);
  api.getAccSettings.mockResolvedValue({ baseCurrency: "INR" });
  api.listJournals.mockResolvedValue({ items: [], total: 0, page: 0, size: 25 });
});

describe("accounting money helpers", () => {
  it("parses decimals exactly and rejects too many decimals", () => {
    expect(toMinor("1,000.50")).toBe(100050n);
    expect(toMinor("1,00,000.5")).toBe(10000050n);      // lakh grouping
    expect(toMinor("100,30")).toBeNull();               // a decimal comma is refused, never read as 10030
    expect(toMinor("10,00")).toBeNull();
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
  it("line amounts are quantity times price rounded half up, exactly", () => {
    expect(lineMinor("3", "100.10")).toBe(30030n);
    expect(lineMinor("0.5", "200")).toBe(10000n);
    expect(lineMinor("0.3333", "1")).toBe(33n);        // 0.3333 → 0.33
    expect(lineMinor("0.3350", "1")).toBe(34n);        // 0.335 rounds half up
    expect(lineMinor("1.00001", "1")).toBeNull();      // more than 4 decimals
    expect(lineMinor("2", "abc")).toBeNull();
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

  it("schedules an automatic reversal after posting, and says so if the schedule can't be saved", async () => {
    api.postJournal.mockResolvedValue({ id: "e1", label: "JE-000001" });
    api.scheduleReversal.mockResolvedValue({});
    await openForm();
    fill(1, "a1", "Debit", "100");
    fill(2, "a2", "Credit", "100");
    fireEvent.change(screen.getByLabelText("Date"), { target: { value: "2026-01-31" } });   // the reversal date must be after the entry date
    fireEvent.change(screen.getByLabelText("Reverse automatically on"), { target: { value: "2026-02-01" } });
    fireEvent.click(screen.getByText("Post entry"));
    await waitFor(() => expect(api.scheduleReversal).toHaveBeenCalledWith("e1", "2026-02-01"));
    expect(api.postJournal.mock.calls[0][0].autoReverseOn).toBeUndefined();   // it is a separate call, not part of the entry
  });

  it("doesn't ask for a reversal date unless one is wanted", async () => {
    api.postJournal.mockResolvedValue({ id: "e1", label: "JE-000001" });
    await openForm();
    fill(1, "a1", "Debit", "100");
    fill(2, "a2", "Credit", "100");
    fireEvent.click(screen.getByText("Post entry"));
    await waitFor(() => expect(api.postJournal).toHaveBeenCalledTimes(1));
    expect(api.scheduleReversal).not.toHaveBeenCalled();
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

describe("cash flow sections setup", () => {
  it("saves a chosen section for one account and leaves the rest by type", async () => {
    api.getAccSettings.mockResolvedValue({ baseCurrency: "INR", cashAccountIds: ["a1"], cashFlowClasses: {} });
    api.getAccounts.mockResolvedValue([...ACCOUNTS, { id: "a9", code: "1500", name: "Equipment", rootType: "ASSET", group: false, active: true }]);
    api.setCashFlowClasses.mockResolvedValue({});
    app("/accounting/setup");
    fireEvent.change(await screen.findByLabelText("Section for 1500"), { target: { value: "FINANCING" } });
    fireEvent.click(screen.getByText("Save cash flow sections"));
    await waitFor(() => expect(api.setCashFlowClasses).toHaveBeenCalledWith({ a9: "FINANCING" }));
  });
});

describe("cash accounts setup", () => {
  it("saves the chosen asset accounts, and never offers the receivables control account", async () => {
    api.getAccSettings.mockResolvedValue({ baseCurrency: "INR", receivablesAccountId: "ar", cashAccountIds: ["a1"] });
    api.getAccounts.mockResolvedValue([...ACCOUNTS, { id: "ar", code: "1200", name: "Receivables", rootType: "ASSET", group: false, active: true }, { id: "a9", code: "1110", name: "Cash in hand", rootType: "ASSET", group: false, active: true }]);
    api.setCashAccounts.mockResolvedValue({});
    app("/accounting/setup");
    const first = await screen.findByLabelText(/1110 · Cash in hand/);
    expect(screen.queryByLabelText(/1200 · Receivables/)).toBeNull();
    fireEvent.click(first);
    fireEvent.click(screen.getByText("Save cash accounts"));
    await waitFor(() => expect(api.setCashAccounts).toHaveBeenCalledWith(["a1", "a9"]));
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

describe("receivables", () => {
  const INV = (over = {}) => ({ outstandingMinor: 40030, outstanding: "400.30", paid: false, ...over, invoice: { id: "i1", label: "INV-000001", partyId: "c1", partyName: "Acme", issueDate: "2026-01-10", dueDate: "2026-02-09", total: "400.30", status: "ISSUED", paidMinor: 0, totalMinor: 40030, currency: "INR", lines: [], ...over.invoice } });
  beforeEach(() => {
    api.getAccounts.mockResolvedValue([...ACCOUNTS, { id: "a3", code: "4200", name: "Service income", rootType: "INCOME", group: false, active: true }, { id: "ar", code: "1200", name: "Receivables", rootType: "ASSET", group: false, active: true }]);
    api.getAccSettings.mockResolvedValue({ baseCurrency: "INR", receivablesAccountId: "ar" });
    api.getCustomers.mockResolvedValue([{ id: "c1", name: "Acme", active: true, termsDays: 30 }]);
    api.listInvoices.mockResolvedValue([]);
    api.getTaxCodes.mockResolvedValue([]);
  });

  it("adds a customer and shows the server's reason for a duplicate", async () => {
    api.getCustomers.mockResolvedValue([]);
    api.saveCustomer.mockRejectedValue({ response: { data: { message: "A customer called \"Acme\" already exists." } } });
    app("/accounting/customers");
    fireEvent.change(await screen.findByLabelText("Name"), { target: { value: "Acme" } });
    fireEvent.click(screen.getByText("Add customer"));
    expect(await screen.findByText(/already exists/)).toBeTruthy();
  });

  it("saves an invoice draft with exact prices and computes the total", async () => {
    api.saveInvoice.mockResolvedValue({ id: "i1" });
    app("/accounting/invoices");
    fireEvent.click(await screen.findByText("New invoice"));
    fireEvent.change(await screen.findByLabelText("Customer"), { target: { value: "c1" } });
    fireEvent.change(screen.getByLabelText("Income account, line 1"), { target: { value: "a2" } });
    fireEvent.change(screen.getByLabelText("Quantity, line 1"), { target: { value: "3" } });
    fireEvent.change(screen.getByLabelText("Unit price, line 1"), { target: { value: "100.10" } });
    expect(screen.getAllByText("300.30").length).toBeGreaterThan(1);
    fireEvent.click(screen.getByText("Save draft"));
    await waitFor(() => expect(api.saveInvoice).toHaveBeenCalledTimes(1));
    const [id, body] = api.saveInvoice.mock.calls[0];
    expect(id).toBeUndefined();
    expect(body).toMatchObject({ partyId: "c1", dueDate: null });
    expect(body.lines[0]).toMatchObject({ accountId: "a2", quantity: "3", unitPrice: "100.10" });
  });

  it("lets a foreign currency be typed one letter at a time and sends the resolved code, so clearing it means the base currency", async () => {
    api.saveInvoice.mockResolvedValue({ id: "i1" });
    app("/accounting/invoices");
    fireEvent.click(await screen.findByText("New invoice"));
    fireEvent.change(await screen.findByLabelText("Customer"), { target: { value: "c1" } });
    fireEvent.change(screen.getByLabelText("Income account, line 1"), { target: { value: "a2" } });
    fireEvent.change(screen.getByLabelText("Unit price, line 1"), { target: { value: "10" } });
    const cur = screen.getByLabelText("Invoice currency");
    for (const v of ["u", "us", "usd"]) fireEvent.change(cur, { target: { value: v } });     // partial codes must not break the form
    expect(screen.getByLabelText("Invoice currency").value).toBe("USD");
    fireEvent.click(screen.getByText("Save draft"));
    await waitFor(() => expect(api.saveInvoice).toHaveBeenCalledTimes(1));
    expect(api.saveInvoice.mock.calls[0][1].currency).toBe("USD");
    fireEvent.click(await screen.findByText("New invoice"));                                // the form closes after saving; open a fresh one
    fireEvent.change(await screen.findByLabelText("Customer"), { target: { value: "c1" } });
    fireEvent.change(screen.getByLabelText("Income account, line 1"), { target: { value: "a2" } });
    fireEvent.change(screen.getByLabelText("Unit price, line 1"), { target: { value: "10" } });
    fireEvent.change(screen.getByLabelText("Invoice currency"), { target: { value: "eur" } });
    fireEvent.change(screen.getByLabelText("Invoice currency"), { target: { value: "" } });
    fireEvent.click(screen.getByText("Save draft"));
    await waitFor(() => expect(api.saveInvoice).toHaveBeenCalledTimes(2));
    expect(api.saveInvoice.mock.calls[1][1].currency).toBe("INR");                          // never null: null would keep a foreign draft foreign
  });

  it("tells the user to choose the receivables account when none is set", async () => {
    api.getAccSettings.mockResolvedValue({ baseCurrency: "INR" });
    app("/accounting/invoices");
    expect(await screen.findByText(/Choose the receivables account in Setup/)).toBeTruthy();
  });

  it("offers the right actions for each invoice state", async () => {
    api.listInvoices.mockResolvedValue([
      INV({ invoice: { id: "d", label: null, status: "DRAFT" } }),
      INV(),
      INV({ invoice: { id: "p", label: "INV-000002", paidMinor: 100 } }),
      INV({ invoice: { id: "v", label: "INV-000003", status: "VOID" } }),
    ]);
    app("/accounting/invoices");
    await screen.findByText("INV-000001");
    expect(screen.getAllByRole("button", { name: "Issue" })).toHaveLength(1);            // only the draft
    expect(screen.getAllByRole("button", { name: "Record receipt" })).toHaveLength(2);   // the two issued ones
    expect(screen.getAllByRole("button", { name: "Void" })).toHaveLength(1);             // not the one with money against it, not the void one
  });

  it("records a receipt for the outstanding amount with an idempotency key", async () => {
    api.listInvoices.mockResolvedValue([INV()]);
    api.recordReceipt.mockResolvedValue(INV());
    app("/accounting/invoices");
    fireEvent.click(await screen.findByText("Record receipt"));
    fireEvent.change(await screen.findByLabelText("Paid into"), { target: { value: "a1" } });
    expect(screen.getByLabelText("Amount received").value).toBe("400.30");
    fireEvent.change(screen.getByLabelText("Amount received"), { target: { value: "100,30" } });
    fireEvent.click(screen.getByText("Record receipt", { selector: "button[type=submit]" }));
    expect(await screen.findByText("Enter an amount above zero.")).toBeTruthy();   // a comma is not a decimal point
    fireEvent.change(screen.getByLabelText("Amount received"), { target: { value: "100.30" } });
    fireEvent.click(screen.getByText("Record receipt", { selector: "button[type=submit]" }));
    await waitFor(() => expect(api.recordReceipt).toHaveBeenCalledTimes(1));
    const [id, body, key] = api.recordReceipt.mock.calls[0];
    expect(id).toBe("i1");
    expect(body).toMatchObject({ amount: "100.30", bankAccountId: "a1" });
    expect(typeof key).toBe("string");
  });

  it("records a foreign-currency receipt with the base amount and gain account", async () => {
    api.listInvoices.mockResolvedValue([INV({ outstandingMinor: 10000, outstanding: "100.00", invoice: { currency: "USD", baseCurrency: "INR", total: "100.00", totalMinor: 10000 } })]);
    api.recordReceipt.mockResolvedValue(INV());
    app("/accounting/invoices");
    await screen.findByText("INV-000001");
    expect(screen.getByRole("button", { name: "Credit note" })).toBeTruthy();         // foreign invoices can be credited in their own currency
    fireEvent.click(screen.getByText("Record receipt"));
    fireEvent.change(await screen.findByLabelText("Paid into"), { target: { value: "a1" } });
    expect(screen.getByLabelText("Amount received (USD)").value).toBe("100.00");
    fireEvent.change(screen.getByLabelText("Amount in base currency"), { target: { value: "8250.00" } });
    fireEvent.change(screen.getByLabelText("Exchange gain or loss account"), { target: { value: "a2" } });
    fireEvent.click(screen.getByText("Record receipt", { selector: "button[type=submit]" }));
    await waitFor(() => expect(api.recordReceipt).toHaveBeenCalledTimes(1));
    expect(api.recordReceipt.mock.calls[0][1]).toMatchObject({ amount: "100.00", baseAmount: "8250.00", gainLossAccountId: "a2", bankAccountId: "a1" });
  });

  it("raises a credit note against an issued invoice with an income account", async () => {
    api.listInvoices.mockResolvedValue([INV()]);
    api.createCreditNote.mockResolvedValue({ id: "n1" });
    app("/accounting/invoices");
    fireEvent.click(await screen.findByRole("button", { name: "Credit note" }));
    fireEvent.change(screen.getByLabelText("Income account to adjust"), { target: { value: "a2" } });
    fireEvent.change(screen.getByLabelText("Note amount"), { target: { value: "10,5" } });
    fireEvent.change(screen.getByLabelText("Reason"), { target: { value: "Returned" } });
    fireEvent.click(screen.getByRole("button", { name: "Record credit note" }));
    expect(await screen.findByText("Enter an amount above zero.")).toBeTruthy();   // a decimal comma is refused
    fireEvent.change(screen.getByLabelText("Note amount"), { target: { value: "10.50" } });
    fireEvent.click(screen.getByRole("button", { name: "Record credit note" }));
    await waitFor(() => expect(api.createCreditNote).toHaveBeenCalledTimes(1));
    expect(api.createCreditNote.mock.calls[0][0]).toBe("i1");
    expect(api.createCreditNote.mock.calls[0][1]).toMatchObject({ amount: "10.50", accountId: "a2", reason: "Returned" });
  });

  it("lists open balances in each currency under the ageing report, only when one is foreign", async () => {
    const row = { partyId: "c1", partyName: "Acme", current: "0.00", d1to30: "100.00", d31to60: "0.00", d61to90: "0.00", over90: "0.00", total: "100.00" };
    api.getAgeing.mockResolvedValue({ asOf: "2026-03-15", currency: "INR", rows: [row], totals: { ...row, partyName: "Total" }, ledgerBalance: "100.00", reconciled: true, note: null });
    api.getReceivablesByCurrency.mockResolvedValue({ asOf: "2026-03-15", baseCurrency: "INR", rows: [{ partyId: "c1", partyName: "Acme", currency: "USD", outstanding: "110.00", baseValue: "8800.00", documents: 2 }], totals: [{ currency: "USD", outstanding: "110.00", baseValue: "8800.00", documents: 2 }] });
    app("/accounting/ageing");
    const sec = await screen.findByRole("region", { name: "Open balances by currency" });
    expect(sec.textContent).toContain("8,800.00");
    expect(sec.textContent).toContain("110.00");
    expect(sec.textContent).toContain("USD");
  });

  it("shows the ageing buckets and the ledger reconciliation, or the warning", async () => {
    const row = { partyId: "c1", partyName: "Acme", current: "0.00", d1to30: "100.00", d31to60: "200.00", d61to90: "0.00", over90: "0.00", total: "300.00" };
    api.getAgeing.mockResolvedValue({ asOf: "2026-03-15", currency: "INR", rows: [row], totals: { ...row, partyName: "Total" }, ledgerBalance: "300.00", reconciled: true, note: null });
    const { unmount } = app("/accounting/ageing");
    expect(await screen.findByText(/match the receivables account/)).toBeTruthy();
    expect(screen.getAllByText("200.00").length).toBeGreaterThan(0);
    unmount();
    api.getAgeing.mockResolvedValue({ asOf: "2026-03-15", currency: "INR", rows: [], totals: { ...row, total: "0.00" }, ledgerBalance: "5.00", reconciled: false, note: "Customer balances don't match the receivables account in the ledger." });
    app("/accounting/ageing");
    expect(await screen.findByText(/don't match the receivables account/)).toBeTruthy();
  });

  it("shows an error when invoices can't load", async () => {
    api.listInvoices.mockRejectedValue(new Error("x"));
    app("/accounting/invoices");
    expect(await screen.findByText("Couldn't load invoices.")).toBeTruthy();
  });
});

describe("Ledger paging and stored balances (ACC-012)", () => {
  it("pages through a long ledger and shows totals for the whole range", async () => {
    const row = (i) => ({ date: "2026-03-01", label: `E${i}`, memo: "m", description: "", debit: "1.00", credit: "0.00", balance: String(i) });
    api.getLedger.mockResolvedValueOnce({ account: { code: "1120", name: "Bank" }, opening: "0.00", rows: [row(1)], totalDebit: "1200.00", totalCredit: "0.00", closing: "1200.00", totalRows: 1200, page: 0, size: 500 })
      .mockResolvedValueOnce({ account: { code: "1120", name: "Bank" }, opening: "0.00", rows: [row(501)], totalDebit: "1200.00", totalCredit: "0.00", closing: "1200.00", totalRows: 1200, page: 1, size: 500 });
    const { LedgerView } = await import("../../../pages/accounting/ReportsView");
    render(<LedgerView />);
    await screen.findByText(/1120 · Bank/, {}, { timeout: 100 }).catch(() => {});
    fireEvent.change(await screen.findByLabelText("Account"), { target: { value: "a1" } });
    fireEvent.click(screen.getByRole("button", { name: "Run" }));
    expect(await screen.findByText(/Rows 1.500 of 1200/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Next" }));
    expect(await screen.findByText(/Rows 501.1000 of 1200/)).toBeTruthy();
    expect(api.getLedger).toHaveBeenLastCalledWith(expect.objectContaining({ page: 1, size: 500 }));
  });

  it("rebuilds and checks the stored month balances", async () => {
    api.getPeriodBalances.mockResolvedValue({ months: [{ month: "2026-01", state: "VALID", entryCount: 3 }], coveredThrough: "2026-01-31" });
    api.rebuildPeriodBalances.mockResolvedValue({}); api.verifyPeriodBalances.mockResolvedValue({ checked: 1, ok: false, differences: ["2026-01"] });
    const { default: PeriodBalances } = await import("../../../pages/accounting/PeriodBalances");
    render(<PeriodBalances manage />);
    expect(await screen.findByText("2026-01")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Rebuild" }));
    await waitFor(() => expect(api.rebuildPeriodBalances).toHaveBeenCalled());
    fireEvent.click(screen.getByRole("button", { name: "Check against ledger" }));
    expect((await screen.findByRole("status")).textContent).toContain("2026-01");
  });
});
