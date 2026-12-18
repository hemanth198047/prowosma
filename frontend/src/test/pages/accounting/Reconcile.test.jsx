import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  accStatus: vi.fn(), accMe: vi.fn(), getAccounts: vi.fn(), getAccSettings: vi.fn(),
  getReconCandidates: vi.fn(), getReconHistory: vi.fn(), completeReconciliation: vi.fn(), undoReconciliation: vi.fn(),
}));
vi.mock("../../../api/accounting", () => api);

import AccountingLayout from "../../../pages/accounting/AccountingLayout";
import ReconcileView from "../../../pages/accounting/ReconcileView";
import { signedMinor } from "../../../pages/accounting/accHelpers";

const ALL = ["READ", "MANAGE_ACCOUNTS", "POST_JOURNAL", "MANAGE_PERIODS", "MANAGE_MEMBERS", "APPROVE_JOURNAL"];
const LINES = [
  { entryId: "e1", lineIndex: 0, entryLabel: "JE-000001", date: "2026-01-05", memo: "Deposit", description: "", amount: 1000 },
  { entryId: "e2", lineIndex: 1, entryLabel: "JE-000002", date: "2026-01-20", memo: "Rent", description: "", amount: -200.25 },
];

function app(role = ALL) {
  api.accMe.mockResolvedValue({ role: "ACC_ADMIN", can: role });
  return render(
    <MemoryRouter initialEntries={["/accounting/reconcile"]}>
      <Routes><Route path="/accounting" element={<AccountingLayout />}><Route path="reconcile" element={<ReconcileView />} /></Route></Routes>
    </MemoryRouter>
  );
}

async function load() {
  await screen.findByText("1120 · Bank", { selector: "option" });   // the accounts have loaded
  fireEvent.change(screen.getByLabelText("Bank or cash account"), { target: { value: "a1" } });
  fireEvent.click(screen.getByText("Load lines"));
  await screen.findByRole("button", { name: "Finish reconciliation" });
}

beforeEach(() => {
  vi.clearAllMocks();
  api.accStatus.mockResolvedValue({ enabled: true, allowed: true });
  api.getAccounts.mockResolvedValue([{ id: "a1", code: "1120", name: "Bank", rootType: "ASSET", group: false, active: true }, { id: "i1", code: "4100", name: "Sales", rootType: "INCOME", group: false, active: true }]);
  api.getAccSettings.mockResolvedValue({ baseCurrency: "INR" });
  api.getReconCandidates.mockResolvedValue({ statementDate: "2026-01-31", reconciledBalance: 0, lines: LINES });
  api.getReconHistory.mockResolvedValue([]);
});

describe("signedMinor", () => {
  it("reads negative amounts and rejects junk", () => {
    expect(signedMinor("-200.25")).toBe(-20025n);
    expect(signedMinor("1000")).toBe(100000n);
    expect(signedMinor("- 5.5")).toBe(-550n);
    expect(signedMinor("abc")).toBeNull();
    expect(signedMinor("-")).toBe(0n);
  });
});

describe("bank reconciliation", () => {
  it("offers only bank-type accounts and loads the unreconciled lines", async () => {
    app();
    await load();
    expect(screen.queryByText("4100 · Sales", { selector: "option" })).toBeNull();
    expect(api.getReconCandidates).toHaveBeenCalledWith("a1", expect.any(String));
  });

  it("keeps Finish disabled until the difference is exactly zero, then sends the ticked lines", async () => {
    api.completeReconciliation.mockResolvedValue({ id: "r1" });
    app();
    await load();
    fireEvent.change(screen.getByLabelText("Statement closing balance"), { target: { value: "799.75" } });
    const finish = screen.getByRole("button", { name: "Finish reconciliation" });
    expect(finish.disabled).toBe(true);                                   // nothing ticked
    fireEvent.click(screen.getByLabelText(/Tick JE-000001/));
    expect(screen.getByTestId("difference").textContent).toBe("-200.25"); // 799.75 - 1000
    expect(finish.disabled).toBe(true);
    fireEvent.click(screen.getByLabelText(/Tick JE-000002/));
    expect(screen.getByTestId("difference").textContent).toBe("0.00");
    expect(finish.disabled).toBe(false);
    fireEvent.click(finish);
    await waitFor(() => expect(api.completeReconciliation).toHaveBeenCalledTimes(1));
    const [id, body] = api.completeReconciliation.mock.calls[0];
    expect(id).toBe("a1");
    expect(body.statementBalance).toBe("799.75");
    expect(body.lines).toEqual([{ entryId: "e1", lineIndex: 0 }, { entryId: "e2", lineIndex: 1 }]);
  });

  it("shows the server's message when the statement can't be reconciled", async () => {
    api.completeReconciliation.mockRejectedValue({ response: { data: { message: "One of those lines was reconciled by someone else a moment ago." } } });
    app();
    await load();
    fireEvent.change(screen.getByLabelText("Statement closing balance"), { target: { value: "1000" } });
    fireEvent.click(screen.getByLabelText(/Tick JE-000001/));
    fireEvent.click(screen.getByRole("button", { name: "Finish reconciliation" }));
    expect(await screen.findByText(/reconciled by someone else/)).toBeTruthy();
  });

  it("accounts for what was reconciled before, and allows an overdrawn statement", async () => {
    api.getReconCandidates.mockResolvedValue({ statementDate: "2026-02-28", reconciledBalance: 100, lines: [{ ...LINES[1], amount: -150 }] });
    app();
    await load();
    fireEvent.change(screen.getByLabelText("Statement closing balance"), { target: { value: "-50" } });
    fireEvent.click(screen.getByLabelText(/Tick JE-000002/));
    expect(screen.getByTestId("difference").textContent).toBe("0.00");   // -50 - (100 - 150)
    expect(screen.getByRole("button", { name: "Finish reconciliation" }).disabled).toBe(false);
  });

  it("offers Undo only on the latest completed reconciliation, and only with permission", async () => {
    api.getReconHistory.mockResolvedValue([
      { id: "r2", statementDate: "2026-02-28", statementBalance: 850, items: [{}], status: "COMPLETED" },
      { id: "r1", statementDate: "2026-01-31", statementBalance: 800, items: [{}, {}], status: "COMPLETED" },
    ]);
    api.undoReconciliation.mockResolvedValue({});
    const { unmount } = app();
    await load();
    expect(screen.getAllByRole("button", { name: "Undo" })).toHaveLength(1);
    fireEvent.click(screen.getByRole("button", { name: "Undo" }));
    await waitFor(() => expect(api.undoReconciliation).toHaveBeenCalledWith("r2"));
    unmount();
    app(["READ", "POST_JOURNAL"]);
    await load();
    expect(screen.queryByRole("button", { name: "Undo" })).toBeNull();
  });

  it("tells a read-only user they can't finish", async () => {
    app(["READ"]);
    await load();
    expect(screen.getByText(/can view reconciliations but not complete/)).toBeTruthy();
    expect(screen.getByRole("button", { name: "Finish reconciliation" }).disabled).toBe(true);
  });
});
