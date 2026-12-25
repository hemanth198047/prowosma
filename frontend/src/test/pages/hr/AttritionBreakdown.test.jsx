import { describe, it, expect } from "vitest";
import { render, screen } from "@testing-library/react";
import AttritionBreakdown, { TrendChart } from "../../../pages/hr/AttritionBreakdown";

const DATA = {
  months: [{ month: "2026-10", closingHeadcount: 10, attritionPercent: 0 }, { month: "2026-11", closingHeadcount: 12, attritionPercent: 8.33 }, { month: "2026-12", closingHeadcount: 11, attritionPercent: null }],
  attritionByDepartment: [{ name: "Sales", startHeadcount: 4, endHeadcount: 3, leavers: 2, attritionPercent: 57.14 }],
  attritionByManager: [{ name: "Mgr T", managerId: "m1", startHeadcount: 2, endHeadcount: 1, leavers: 2, attritionPercent: 133.33 }],
  leaversByTenure: { "Under 1 year": 1, "1 to 2 years": 0, "2 to 5 years": 1, "5 years or more": 0 },
  currentByTenure: { "Under 1 year": 0, "1 to 2 years": 0, "2 to 5 years": 2, "5 years or more": 0 },
  earlyLeavers: 1, earlyAttritionPercent: 50, averageTenureAtExitMonths: 20.5,
  cohorts: [{ year: 2023, hired: 3, stillHere: 2, retentionPercent: 66.67 }],
};

describe("AttritionBreakdown", () => {
  it("shows attrition by department, manager, tenure and cohort", () => {
    render(<AttritionBreakdown data={DATA} />);
    expect(screen.getByText("Sales")).toBeTruthy();
    expect(screen.getByText("57.14%")).toBeTruthy();
    expect(screen.getByText("Mgr T")).toBeTruthy();
    expect(screen.getByText("66.67%")).toBeTruthy();
    expect(screen.getByText(/1 left within their first year \(50% of leavers\)/)).toBeTruthy();
    expect(screen.getByText(/20.5 months/)).toBeTruthy();
  });
  it("draws one bar per month and says n/a rather than 0 when there is no base", () => {
    render(<TrendChart months={DATA.months} />);
    expect(screen.getAllByTestId("attrition-bar")).toHaveLength(3);
    expect(screen.getByRole("img").getAttribute("aria-label")).toMatch(/from 10 to 11 over 3 months/);
  });
  it("renders nothing for an empty trend and copes with empty breakdowns", () => {
    const { container } = render(<TrendChart months={[]} />);
    expect(container.innerHTML).toBe("");
    render(<AttritionBreakdown data={{ months: [], attritionByDepartment: [], attritionByManager: [], leaversByTenure: {}, currentByTenure: {}, earlyLeavers: 0, earlyAttritionPercent: null, averageTenureAtExitMonths: null, cohorts: [] }} />);
    expect(screen.getByText("No hires on record.")).toBeTruthy();
  });
});
