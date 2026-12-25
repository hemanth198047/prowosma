import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { Capacity, EntriesAndMonth, Focus, RatesAndCosting } from "../../components/timeplan/TimePlanning";

const api = vi.hoisted(() => ({ tpPolicy: vi.fn(), tpSavePolicy: vi.fn(), tpRates: vi.fn(), tpSaveRate: vi.fn(), tpCosting: vi.fn(), tpSaveBudget: vi.fn(), tpOvertime: vi.fn(), tpAllocations: vi.fn(), tpAddAllocation: vi.fn(), tpDeleteAllocation: vi.fn(), tpForecast: vi.fn(), tpBalance: vi.fn(), tpFocus: vi.fn(), tpStartFocus: vi.fn(), tpStopFocus: vi.fn(), tpFocusGoal: vi.fn(), tpDayPlan: vi.fn(), tpTrends: vi.fn(), tpSaveDayPlan: vi.fn(), tpEntries: vi.fn(), tpCorrect: vi.fn(), tpEditAllocation: vi.fn(), tpMonth: vi.fn() }));
vi.mock("../../api/projects", () => ({ getProjects: vi.fn().mockResolvedValue({ data: [{ id: "p1", name: "Alpha" }] }) }));
vi.mock("../../api/tasks", () => ({ getTasks: vi.fn().mockResolvedValue({ data: [{ id: "t1", title: "Spec task" }] }) }));
vi.mock("../../api/team", () => ({ getTeamMembers: vi.fn().mockResolvedValue({ data: [{ email: "a@x.com", name: "Asha" }] }) }));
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
    await screen.findByLabelText("Task (to record the time on it)");
    await screen.findByText("Spec task");
    fireEvent.change(await screen.findByLabelText("What will you focus on?"), { target: { value: "Spec" } });
    fireEvent.change(await screen.findByLabelText("Task (to record the time on it)"), { target: { value: "t1" } });
    await screen.findByText("Spec task");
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

describe("Entries and month", () => {
  it("corrects an entry only with a reason and offers no correction for invoiced time", async () => {
    api.tpMonth.mockResolvedValue({ person: "me", totalMinutes: 90, billableMinutes: 60, billableMinutesAfterRounding: 60, days: [{ date: "2027-01-04", minutes: 90, billableMinutes: 60 }] });
    api.tpEntries.mockResolvedValue([{ taskId: "t1", logId: "l1", taskTitle: "Write", loggedBy: "a@x.com", minutes: 60, billable: true, loggedAt: "2027-01-04T10:00:00", invoiced: false }, { taskId: "t1", logId: "l2", taskTitle: "Billed", loggedBy: "a@x.com", minutes: 30, billable: true, loggedAt: "2027-01-04T12:00:00", invoiced: true }]);
    api.tpCorrect.mockResolvedValue({});
    const prompt = vi.spyOn(window, "prompt").mockReturnValueOnce("45").mockReturnValueOnce("Stopped early");
    render(<EntriesAndMonth me={{ manager: false }} fail={fail} show={show} />);
    expect(await screen.findByText("Billed")).toBeTruthy();
    expect(screen.getAllByText("Correct")).toHaveLength(1);
    fireEvent.click(screen.getByText("Correct"));
    await waitFor(() => expect(api.tpCorrect).toHaveBeenCalledWith("t1", "l1", { minutes: 45, reason: "Stopped early" }));
    prompt.mockRestore();
  });
});

describe("Capacity plan editing", () => {
  it("edits an existing plan through the form instead of only removing it", async () => {
    api.tpAllocations.mockResolvedValue([{ id: "a1", projectId: "p1", email: "a@x.com", hoursPerWeek: 10, fromDate: "2027-01-04", toDate: "2027-01-31" }]);
    api.tpEditAllocation.mockResolvedValue({});
    render(<Capacity me={{ manager: true }} fail={fail} show={show} />);
    fireEvent.click(await screen.findByText("Edit"));
    fireEvent.change(screen.getByLabelText("Hours a week"), { target: { value: "20" } });
    fireEvent.click(screen.getByText("Save changes"));
    await waitFor(() => expect(api.tpEditAllocation).toHaveBeenCalledWith("a1", expect.objectContaining({ hoursPerWeek: "20", projectId: "p1" })));
  });
});
