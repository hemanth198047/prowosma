import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen } from "@testing-library/react";

const api = vi.hoisted(() => ({ getBudgetVsActual: vi.fn() }));
vi.mock("../../../api/accounting", () => api);

import BudgetView from "../../../pages/accounting/BudgetView";

beforeEach(() => vi.clearAllMocks());

describe("budget against actual", () => {
  it("shows each month of the plan year by its real month, with totals to date", async () => {
    api.getBudgetVsActual.mockResolvedValue({ year: 2025, currency: "INR", budgetFrom: "FY25 v1, scenario Base",
      months: [{ month: 1, calendar: "2025-04", budgetRevenue: "1500.00", budgetExpense: "500.00", actualRevenue: "700.00", actualExpense: "100.00", revenueVariance: "-800.00", expenseVariance: "-400.00" }, { month: 2, calendar: "2025-05", budgetRevenue: "1500.00", budgetExpense: "500.00" }],
      toDate: { budgetRevenue: "1500.00", actualRevenue: "700.00", budgetExpense: "500.00", actualExpense: "100.00", revenueVariance: "-800.00", expenseVariance: "-400.00" } });
    render(<BudgetView />);
    expect(await screen.findByText("Apr 2025")).toBeTruthy();
    expect(screen.getByText("May 2025")).toBeTruthy();
    expect(screen.getByText(/FY25 v1, scenario Base/)).toBeTruthy();
    expect(screen.getByText("To date")).toBeTruthy();
  });
  it("says plainly when no budget has been published", async () => {
    api.getBudgetVsActual.mockRejectedValue({ response: { status: 404, data: {} } });
    render(<BudgetView />);
    expect(await screen.findByRole("alert")).toHaveTextContent(/No budget has been published/);
  });
});
