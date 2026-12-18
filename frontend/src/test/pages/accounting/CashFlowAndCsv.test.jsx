import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const api = vi.hoisted(() => ({
  accStatus: vi.fn(), accMe: vi.fn(), getCashFlow: vi.fn(), getTrialBalance: vi.fn(),
}));
vi.mock("../../../api/accounting", () => api);

import AccountingLayout from "../../../pages/accounting/AccountingLayout";
import CashFlowView from "../../../pages/accounting/CashFlowView";
import { TrialBalanceView } from "../../../pages/accounting/ReportsView";
import { csvCell, toCsv, N } from "../../../pages/accounting/csv";

const ALL = ["READ", "MANAGE_ACCOUNTS", "POST_JOURNAL", "MANAGE_PERIODS", "MANAGE_MEMBERS", "APPROVE_JOURNAL"];
const FLOW = {
  from: "2026-01-01", to: "2026-01-31", currency: "INR", opening: "5000.00", netChange: "299.50", closing: "5299.50", reconciled: true,
  sections: [
    { key: "OPERATING", title: "Operating activities", total: "799.50", rows: [{ accountId: "i", code: "4100", name: "Sales", amount: "1000.00" }, { accountId: "e", code: "5300", name: "Rent", amount: "-200.50" }] },
    { key: "INVESTING", title: "Investing activities", total: "-800.00", rows: [{ accountId: "f", code: "1500", name: "Fixed assets", amount: "-800.00" }] },
    { key: "FINANCING", title: "Financing activities", total: "300.00", rows: [] },
  ],
};

function app(path, view, route) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes><Route path="/accounting" element={<AccountingLayout />}><Route path={route} element={view} /></Route></Routes>
    </MemoryRouter>
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  api.accStatus.mockResolvedValue({ enabled: true, allowed: true });
  api.accMe.mockResolvedValue({ role: "ACC_ADMIN", can: ALL });
});

describe("csv", () => {
  it("quotes commas, quotes and newlines", () => {
    expect(csvCell("a,b")).toBe('"a,b"');
    expect(csvCell('say "hi"')).toBe('"say ""hi"""');
    expect(csvCell("line\nbreak")).toBe('"line\nbreak"');
    expect(csvCell(null)).toBe("");
  });
  it("defuses text a spreadsheet could run as a formula, but leaves numbers alone", () => {
    expect(csvCell("=HYPERLINK(\"http://x\")")).toBe('"\'=HYPERLINK(""http://x"")"');
    expect(csvCell("+1")).toBe("'+1");
    expect(csvCell("-cmd")).toBe("'-cmd");
    expect(csvCell("@SUM(A1)")).toBe("'@SUM(A1)");
    expect(csvCell(N("-200.50"))).toBe("-200.50");
    expect(csvCell(N("1000"))).toBe("1000");
    expect(csvCell(N("=1+1"))).toBe("'=1+1");   // a "number" that isn't one is treated as text
  });
  it("builds rows with CRLF line ends", () => {
    expect(toCsv([["a", N("1.50")], ["b,c", ""]])).toBe('a,1.50\r\n"b,c",\r\n');
  });
});

describe("cash flow", () => {
  it("shows opening, each section, net change and closing, and says it reconciles", async () => {
    api.getCashFlow.mockResolvedValue(FLOW);
    app("/accounting/cash-flow", <CashFlowView />, "cash-flow");
    expect(await screen.findByText("Operating activities")).toBeTruthy();
    expect(screen.getByText("Net cash from investing activities")).toBeTruthy();
    expect(screen.getByText("5,299.50")).toBeTruthy();
    expect(screen.getByText("Opening cash plus the net change equals closing cash.")).toBeTruthy();
  });
  it("warns when the statement doesn't reconcile", async () => {
    api.getCashFlow.mockResolvedValue({ ...FLOW, reconciled: false });
    app("/accounting/cash-flow", <CashFlowView />, "cash-flow");
    expect(await screen.findByText(/doesn't equal closing cash/)).toBeTruthy();
  });
  it("shows the server's instruction when cash accounts aren't chosen", async () => {
    api.getCashFlow.mockRejectedValue({ response: { data: { message: "Choose the bank and cash accounts in Setup before running the cash flow statement." } } });
    app("/accounting/cash-flow", <CashFlowView />, "cash-flow");
    expect(await screen.findByText(/in Setup before running/)).toBeTruthy();
  });
});

describe("report download", () => {
  let created;
  beforeEach(() => {
    created = [];
    globalThis.URL.createObjectURL = vi.fn((b) => { created.push(b); return "blob:x"; });
    globalThis.URL.revokeObjectURL = vi.fn();
  });
  afterEach(() => { vi.restoreAllMocks(); });

  it("downloads the trial balance as CSV with exact amounts", async () => {
    api.getTrialBalance.mockResolvedValue({ asOf: "2026-01-31", currency: "INR", balanced: true, totalDebit: "1000.50", totalCredit: "1000.50", rows: [{ accountId: "a", code: "1120", name: "=Bank", rootType: "ASSET", debit: "1000.50", credit: "0.00" }] });
    app("/accounting", <TrialBalanceView />, "");
    fireEvent.click(await screen.findByRole("button", { name: "Download CSV" }));
    expect(created).toHaveLength(1);
    const text = await new Promise((res) => { const r = new FileReader(); r.onload = () => res(r.result); r.readAsText(created[0]); });
    expect(text).toContain("1120,'=Bank,Asset,1000.50,0.00");
    expect(text).toContain(",Total,,1000.50,1000.50");
  });
});
