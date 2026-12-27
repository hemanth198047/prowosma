import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";

const api = vi.hoisted(() => ({ plMe: vi.fn(), plPlans: vi.fn(), plPlan: vi.fn(), plLines: vi.fn(), plActualsFromAccounting: vi.fn(), plPublishBudget: vi.fn(), plBudgetVariance: vi.fn(), plResult: vi.fn(), plTeam: vi.fn(), plLineActuals: vi.fn() }));
vi.mock("../../api/ops", () => new Proxy(api, { has: () => true, get: (t, k) => (k in t ? t[k] : k === "then" ? undefined : (t[k] = vi.fn().mockResolvedValue([]))) }));
vi.mock("../../components/PageHeader", () => ({ default: ({ title }) => <h1>{title}</h1> }));

import PlanningPage from "../../pages/PlanningPage";

const plan = (status) => ({ id: "p1", name: "FY25", year: 2025, startMonth: 4, version: 1, status, currency: "INR", openingCash: "0", scenarios: [{ name: "Base", drivers: { price: "50" }, lines: [{ type: "REVENUE", name: "Sales", formula: "price * (1 + month * 0.1)", startMonth: 1 }] }] });

beforeEach(() => {
  vi.clearAllMocks();
  api.plMe.mockResolvedValue({ manager: true });
  api.plPlans.mockResolvedValue([{ id: "p1", name: "FY25", year: 2025, version: 1, status: "DRAFT", currency: "INR", openingCash: "0" }]);
});

async function open() {
  render(<PlanningPage />);
  fireEvent.click(await screen.findByRole("button", { name: "Open" }));
}

describe("planning and the ledger", () => {
  it("shows a formula line as typed and sends a formula line back as a formula", async () => {
    api.plPlan.mockResolvedValue(plan("DRAFT")); api.plLines.mockResolvedValue({});
    await open();
    const box = await screen.findByDisplayValue(/= price \* \(1 \+ month \* 0\.1\)/);
    fireEvent.change(box, { target: { value: "REVENUE | Sales | | = min(price, 40) * month | | 2" } });
    fireEvent.click(screen.getByRole("button", { name: "Save lines" }));
    await waitFor(() => expect(api.plLines).toHaveBeenCalledWith("p1", "Base", { lines: [{ type: "REVENUE", name: "Sales", department: "", formula: "min(price, 40) * month", startMonth: "2", headcount: undefined }] }));
  });

  it("saves the lines it shows without changing them (headcount, start month, growth and formulas all survive)", async () => {
    const twelve = Array(12).fill("1000");
    const p = plan("DRAFT");
    p.scenarios[0].lines = [
      { type: "HIRING", name: "Two engineers", monthly: twelve, headcount: 2, startMonth: 7 },
      { type: "REVENUE", name: "Subs", driverA: "price", driverB: "units", growthPercent: "3.0000", startMonth: 2 },
      { type: "REVENUE", name: "Sales", formula: "price * month", startMonth: 1 },
    ];
    api.plPlan.mockResolvedValue(p); api.plLines.mockResolvedValue({});
    await open();
    await screen.findByDisplayValue(/Two engineers/);
    fireEvent.click(screen.getByRole("button", { name: "Save lines" }));
    await waitFor(() => expect(api.plLines).toHaveBeenCalledWith("p1", "Base", { lines: [
      { type: "HIRING", name: "Two engineers", department: "", monthly: twelve, headcount: "2", startMonth: "7" },
      { type: "REVENUE", name: "Subs", department: "", driverA: "price", driverB: "units", growthPercent: "3.0000", startMonth: "2", headcount: "" },
      { type: "REVENUE", name: "Sales", department: "", formula: "price * month", startMonth: "1", headcount: "" },
    ] }));
  });

  it("reads actuals from accounting and says which months were read, kept or empty", async () => {
    api.plPlan.mockResolvedValue(plan("DRAFT"));
    api.plActualsFromAccounting.mockResolvedValue({ filled: [1, 2], keptTyped: [4], noActivity: [3], notOver: [] });
    await open();
    fireEvent.click(await screen.findByRole("button", { name: "Read actuals from accounting" }));
    expect(await screen.findByText(/months 1, 2/)).toBeTruthy();
    expect(screen.getByText(/Kept what was typed for 4/)).toBeTruthy();
    expect(screen.getByText(/Nothing posted in 3/)).toBeTruthy();
  });

  it("publishes an approved plan as the budget and shows it against the ledger", async () => {
    api.plPlan.mockResolvedValue(plan("APPROVED")); api.plPublishBudget.mockResolvedValue({});
    api.plBudgetVariance.mockResolvedValue({ year: 2025, fromThisPlan: true, budgetFrom: "FY25 v1, scenario Base", months: [{ month: 1, budgetRevenue: "1500", budgetExpense: "500", actualRevenue: "1000", actualExpense: "400", revenueVariance: "-500", expenseVariance: "-100" }, { month: 12, budgetRevenue: "1500", budgetExpense: "500" }] });
    await open();
    fireEvent.click(await screen.findByRole("button", { name: /Publish this scenario as the 2025 budget/ }));
    await waitFor(() => expect(api.plPublishBudget).toHaveBeenCalledWith("p1", "Base"));
    fireEvent.click(screen.getByRole("button", { name: "Budget against the ledger" }));
    expect(await screen.findByText("Budget against the ledger")).toBeTruthy();
    expect(screen.getByText(/FY25 v1, scenario Base/)).toBeTruthy();
    expect(screen.getByText("-500")).toBeTruthy();
  });

  it("shows department totals and the people plan, and saves the team", async () => {
    api.plPlan.mockResolvedValue({ ...plan("DRAFT"), scenarios: [{ ...plan("DRAFT").scenarios[0], team: { Sales: 4 } }] });
    api.plResult.mockResolvedValue({ months: [], revenue: "0", expense: "0", net: "0", endingCash: "0", departments: [{ department: "Sales", revenue: "1200.00", expense: "180.00", capex: "0.00", net: "1020.00" }], headcount: [{ department: "Sales", months: [4, 4, 4, 4, 4, 4, 7, 7, 7, 7, 7, 7], atYearEnd: 7 }] });
    api.plTeam.mockResolvedValue({});
    await open();
    fireEvent.click(await screen.findByRole("button", { name: "Show the plan result" }));
    expect(await screen.findByText("By department")).toBeTruthy();
    expect(screen.getByText("People by department (resource plan)")).toBeTruthy();
    expect(screen.getByText("1,200")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Save team" }));
    await waitFor(() => expect(api.plTeam).toHaveBeenCalledWith("p1", "Base", { Sales: "4" }));
  });

  it("offers no ledger buttons to someone who is not a manager", async () => {
    api.plMe.mockResolvedValue({ manager: false }); api.plPlan.mockResolvedValue(plan("APPROVED"));
    await open();
    await screen.findByText(/FY25 v1/);
    expect(screen.queryByRole("button", { name: "Read actuals from accounting" })).toBeNull();
    expect(screen.queryByRole("button", { name: /Publish this scenario/ })).toBeNull();
  });

  it("saves the accounts of a line, keeps them when lines are saved again, and shows lines against the ledger", async () => {
    const p = plan("DRAFT"); p.scenarios[0].lines = [{ type: "REVENUE", name: "Sales", formula: "price * month", startMonth: 1, accounts: ["4100"] }, { type: "EXPENSE", name: "Rent", monthly: Array(12).fill("5") }];
    api.plPlan.mockResolvedValue(p); api.plLines.mockResolvedValue({});
    api.plLineActuals.mockResolvedValue({ lines: [{ name: "Sales", accounts: ["4100"], planTotal: "18000.00", actualTotal: "3000.00", variance: "-15000.00", months: [{ month: 1, calendar: "2025-04", plan: "1500.00", actual: "1000.00", variance: "-500.00" }] }], notOnAnyLine: { revenue: "0.00", expense: "400.00" } });
    await open();
    const box = await screen.findByDisplayValue("Sales = 4100");
    fireEvent.change(box, { target: { value: "Sales = 4100, 4110\nRent = 5300" } });
    fireEvent.click(screen.getByRole("button", { name: "Save accounts" }));
    await waitFor(() => expect(api.plLines).toHaveBeenCalled());
    const sent = api.plLines.mock.calls[0][2].lines;
    expect(sent.find((l) => l.name === "Sales").accounts).toEqual(["4100", "4110"]);
    expect(sent.find((l) => l.name === "Rent").accounts).toEqual(["5300"]);
    api.plLines.mockClear();
    fireEvent.click(screen.getByRole("button", { name: "Save lines" }));
    await waitFor(() => expect(api.plLines).toHaveBeenCalled());
    expect(api.plLines.mock.calls[0][2].lines.find((l) => l.name === "Sales").accounts).toEqual(["4100"]);
    fireEvent.click(screen.getByRole("button", { name: "Lines against the ledger" }));
    expect(await screen.findByText(/In the ledger but on no line/)).toBeTruthy();
    expect(screen.getByText(/Sales \(accounts 4100\)/)).toBeTruthy();
  });
});
