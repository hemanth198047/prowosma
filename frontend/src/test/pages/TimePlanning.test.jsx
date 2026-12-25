import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { Capacity, Focus, RatesAndCosting } from "../../components/timeplan/TimePlanning";

const api = vi.hoisted(() => ({ tpPolicy: vi.fn(), tpSavePolicy: vi.fn(), tpRates: vi.fn(), tpSaveRate: vi.fn(), tpCosting: vi.fn(), tpSaveBudget: vi.fn(), tpOvertime: vi.fn(), tpAllocations: vi.fn(), tpAddAllocation: vi.fn(), tpDeleteAllocation: vi.fn(), tpForecast: vi.fn(), tpBalance: vi.fn(), tpFocus: vi.fn(), tpStartFocus: vi.fn(), tpStopFocus: vi.fn(), tpFocusGoal: vi.fn(), tpDayPlan: vi.fn(), tpTrends: vi.fn(), tpSaveDayPlan: vi.fn() }));
vi.mock("../../api/ops", () => api);
const fail = vi.fn(), show = vi.fn();

beforeEach(() => {
  vi.clearAllMocks();
  api.tpPolicy.mockResolvedValue({ roundingMode: "NONE", incrementMin: 1, minimumMin: 0, dailyOvertimeMin: 0, weeklyOvertimeMin: 0 });
  api.tpRates.mockResolvedValue([{ email: "a@x.com", billingRate: 100, costRate: 40 }]);
  api.tpCosting.mockResolvedValue([{ projectId: "p1", projectName: "Alpha", minutes: 60, billableMinutes: 45, billableValue: 75, cost: 40, margin: 35, unratedBillableMinutes: 0, budgetStatus: "WARNING", percentOfHours: 83.3, percentOfAmount: 15 }]);
  api.tpOvertime.mockResolvedValue({ configured: false, people: [] });
  api.tpForecast.mockResolvedValue({ people: [{ email: "a@x.com", hasWorkingHours: true, weeks: [{ weekStart: "2027-01-04", capacityHours: 28, leaveHours: 12, plannedHours: 36, freeHours: -8, status: "OVER" }] }], demand: [] });
  api.tpAllocations.mockResolvedValue([]);
});

describe("Rates and costing", () => {
  it("shows costing against the budget and saves the rounding rule as typed", async () => {
    api.tpSavePolicy.mockResolvedValue({ roundingMode: "UP", incrementMin: 15, minimumMin: 0, dailyOvertimeMin: 0, weeklyOvertimeMin: 0 });
    render(<RatesAndCosting fail={fail} show={show} />);
    expect(await screen.findByText("Alpha")).toBeTruthy();
    expect(screen.getByText(/Nearly used: 83.3% of hours/)).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Rounding"), { target: { value: "UP" } });
    fireEvent.change(screen.getByLabelText("Step (minutes)"), { target: { value: "15" } });
    fireEvent.click(screen.getByText("Save rules"));
    await waitFor(() => expect(api.tpSavePolicy).toHaveBeenCalledWith({ roundingMode: "UP", incrementMin: 15, minimumMin: 0, dailyOvertimeMin: 0, weeklyOvertimeMin: 0 }));
  });
});

describe("Capacity", () => {
  it("marks an over-booked week and lists balancing suggestions as suggestions only", async () => {
    api.tpBalance.mockResolvedValue([{ type: "MOVE", weekStart: "2027-01-04", projectId: "p1", from: "a@x.com", to: "b@x.com", hours: 8 }]);
    render(<Capacity me={{ manager: true }} fail={fail} show={show} />);
    expect(await screen.findByText("-8h over")).toBeTruthy();
    fireEvent.click(screen.getByText("Suggest how to balance the load"));
    expect(await screen.findByText(/move 8h of project p1 from a@x.com to b@x.com/)).toBeTruthy();
    expect(screen.getByText(/suggestions only/)).toBeTruthy();
  });
  it("gives people who aren't managers no planning or balancing controls", async () => {
    render(<Capacity me={{ manager: false }} fail={fail} show={show} />);
    await screen.findByText("-8h over");
    expect(screen.queryByText("Add plan")).toBeNull();
    expect(screen.queryByText("Suggest how to balance the load")).toBeNull();
  });
});

describe("Focus", () => {
  it("starts a session, then offers to record it as time on the task", async () => {
    api.tpFocus.mockResolvedValueOnce({ active: null, todayMinutes: 0, dailyGoalMin: 0, sessions: [] })
      .mockResolvedValue({ active: { id: "f1", goal: "Spec", plannedMin: 25, taskId: "t1", startedAt: new Date().toISOString() }, todayMinutes: 0, dailyGoalMin: 0, sessions: [] });
    api.tpStartFocus.mockResolvedValue({ id: "f1" }); api.tpStopFocus.mockResolvedValue({});
    render(<Focus fail={fail} show={show} />);
    fireEvent.change(await screen.findByLabelText("What will you focus on?"), { target: { value: "Spec" } });
    fireEvent.change(screen.getByLabelText("Task id (to record the time on it)"), { target: { value: "t1" } });
    fireEvent.click(screen.getByText("Start focus"));
    await waitFor(() => expect(api.tpStartFocus).toHaveBeenCalledWith({ goal: "Spec", plannedMin: 25, taskId: "t1" }));
    fireEvent.click(await screen.findByText("Stop and record as time on the task"));
    await waitFor(() => expect(api.tpStopFocus).toHaveBeenCalledWith("f1", { logTime: true }));
  });
});

describe("My plan and trends", () => {
  it("saves an edited day plan and shows the weeks", async () => {
    const { MyPlanAndTrends } = await import("../../components/timeplan/TimePlanning");
    api.tpDayPlan = api.tpDayPlan || vi.fn();
    api.tpDayPlan.mockResolvedValue({ items: [{ text: "Write the spec", plannedMin: 90, done: false }], loggedMinutes: 30 });
    api.tpTrends.mockResolvedValue({ weeks: [{ weekStart: "2027-01-04", loggedMinutes: 120, billablePercent: 50, daysWorked: 2, focusMinutes: 25, changeFromPreviousWeek: null }] });
    api.tpSaveDayPlan.mockImplementation(async (d, items) => ({ items, loggedMinutes: 30 }));
    render(<MyPlanAndTrends fail={fail} show={show} />);
    fireEvent.click(await screen.findByLabelText("Done: Write the spec"));
    fireEvent.click(screen.getByText("Save plan"));
    await waitFor(() => expect(api.tpSaveDayPlan).toHaveBeenCalledWith(expect.any(String), [{ text: "Write the spec", plannedMin: 90, done: true }]));
    expect(screen.getByText("50%")).toBeTruthy();
  });
});
