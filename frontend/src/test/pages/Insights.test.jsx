// SIMULATED: the API is mocked. These tests check what the page asks for, shows and links to; the maths and the access rules are covered by the backend tests.
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor, within } from "@testing-library/react";
import { MemoryRouter, Routes, Route, useLocation } from "react-router-dom";

const api = vi.hoisted(() => ({ getInsights: vi.fn(), getInsightRecords: vi.fn(), getUserGroups: vi.fn(), getProjects: vi.fn(), role: { isAdmin: false } }));
vi.mock("../../api/insights", () => ({ getInsights: api.getInsights, getInsightRecords: api.getInsightRecords, getUserGroups: api.getUserGroups }));
vi.mock("../../api/projects", () => ({ getProjects: api.getProjects }));
vi.mock("../../hooks/useRole", () => ({ useRole: () => api.role }));

import Insights from "../../pages/Insights";

const quality = { tasksConsidered: 10, partial: false, completedTasks: 4, completedWithoutLoggedDate: 1, notes: ["1 completed task has no logged completion date, so it is left out of completion figures."] };
const base = (section) => ({ section, asOf: "2026-11-29T10:00:00", window: { from: "2026-10-31", to: "2026-11-29", bucket: "week" }, dataQuality: quality, definitions: { health: "h", completed: "c", risks: "r", aging: "a", flow: "f", hours: "hh", workload: "w", unassigned: "u", goals: "g" } });
const cmp = (c, p) => ({ current: c, previous: p, changePct: p ? 0 : null });
const overview = {
  ...base("overview"),
  kpis: { openTasks: 7, overdueTasks: 2, completed: cmp(4, 0), created: cmp(6, 3), onTime: { rate: 75, onTime: 3, late: 1, completedWithDueDate: 4 } },
  projectHealth: { counts: [{ health: "DELAYED", count: 1 }], projects: [{ id: "p1", name: "Alpha", health: "DELAYED", reason: "Due 3 day(s) ago, 2 task(s) still open", progress: 40, openTasks: 2, overdueTasks: 2, blockedTasks: 0 }] },
  throughput: [{ bucket: "2026-11-09", created: 2, completed: 1 }],
  upcoming: [], risks: { open: 0, top: [], bySeverity: [] }, openByProject: [], openByTeam: [], goals: { total: 0, byStatus: [], activeAverageProgress: null, lowConfidence: 0 },
};
const records = { metric: "overdue", total: 1, page: 0, size: 25, asOf: "2026-11-29T10:00:00", rows: [{ id: "t9", title: "Ship it", project: "Alpha", status: "TODO", priority: "HIGH", dueDate: "2026-11-20T00:00:00", assignees: [] }] };

function Where() { const l = useLocation(); return <div data-testid="where">{l.pathname}{l.search}</div>; }
const show = (url = "/insights") => render(
  <MemoryRouter initialEntries={[url]}><Routes><Route path="/insights/:section?" element={<><Insights /><Where /></>} /><Route path="/tasks" element={<Where />} /></Routes></MemoryRouter>);

describe("Reports & Analytics page", () => {
  beforeEach(() => {
    api.role.isAdmin = false;
    api.getInsights.mockReset().mockResolvedValue({ data: overview });
    api.getInsightRecords.mockReset().mockResolvedValue({ data: records });
    api.getUserGroups.mockReset().mockResolvedValue({ data: [{ id: "g1", name: "Design" }] });
    api.getProjects.mockReset().mockResolvedValue({ data: [{ id: "p1", name: "Alpha" }] });
  });

  it("loads the overview for the last 30 days and says when the data is as of", async () => {
    show();
    expect(await screen.findByText("Open tasks")).toBeInTheDocument();
    const args = api.getInsights.mock.calls[0];
    expect(args[0]).toBe("overview");
    expect(args[1]).toEqual(expect.objectContaining({ from: expect.stringMatching(/^\d{4}-\d\d-\d\d$/), to: expect.stringMatching(/^\d{4}-\d\d-\d\d$/) }));
    expect(screen.getByText(/As of/)).toBeInTheDocument();
  });

  it("shows data-quality notes and the project's health with a word, not just a colour", async () => {
    show();
    expect(await screen.findByText(/no logged completion date/)).toBeInTheDocument();
    expect(screen.getAllByText("Delayed").length).toBeGreaterThan(0);
  });

  it("offers every chart as a table", async () => {
    show();
    await screen.findByText("Tasks created and completed");
    const card = screen.getByRole("region", { name: "Tasks created and completed" }) ;
    fireEvent.click(within(card).getByRole("button", { name: "Show as table" }));
    expect(within(card).getByRole("table")).toBeInTheDocument();
    expect(within(card).getByText("9 Nov")).toBeInTheDocument();
  });

  it("puts the filters in the URL and asks again with them", async () => {
    show();
    await screen.findByText("Open tasks");
    fireEvent.click(screen.getByRole("button", { name: "Last 7 days" }));
    fireEvent.click(screen.getByRole("button", { name: "High" }));
    await waitFor(() => expect(api.getInsights.mock.calls.at(-1)[1].priority).toBe("HIGH"));
    expect(screen.getByTestId("where").textContent).toContain("range=7d");
    expect(screen.getByTestId("where").textContent).toContain("priority=HIGH");
  });

  it("opens the tasks behind a number with the same filters, and closes on Escape", async () => {
    show("/insights?priority=HIGH");
    fireEvent.click(await screen.findByRole("button", { name: /Overdue tasks: 2/ }));
    const dlg = await screen.findByRole("dialog");
    expect(await within(dlg).findByText("Ship it")).toBeInTheDocument();
    expect(api.getInsightRecords).toHaveBeenCalledWith(expect.objectContaining({ metric: "overdue", priority: "HIGH", page: 0 }));
    expect(within(dlg).getByRole("link", { name: "Ship it" })).toHaveAttribute("href", "/tasks?highlight=t9");
    fireEvent.keyDown(window, { key: "Escape" });
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  });

  it("shows an error with a retry, and the empty state for no work", async () => {
    api.getInsights.mockRejectedValueOnce({ response: { status: 500 } });
    show();
    fireEvent.click(await screen.findByRole("button", { name: "Try again" }));
    expect(await screen.findByText("Open tasks")).toBeInTheDocument();
    expect(screen.getByText("Nothing due in the next 30 days.")).toBeInTheDocument();
  });

  it("hides the People tab from non-admins and shows it to admins", async () => {
    show();
    await screen.findByText("Open tasks");
    expect(screen.queryByRole("tab", { name: "People" })).toBeNull();
    expect(screen.getAllByRole("tab").map((t) => t.textContent)).toEqual(["Overview", "Delivery", "Workload", "Sprints", "Goals"]);
  });

  it("shows People to admins and explains a 403 instead of an empty page", async () => {
    api.role.isAdmin = true;
    api.getInsights.mockImplementation((s) => (s === "people" ? Promise.reject({ response: { status: 403 } }) : Promise.resolve({ data: overview })));
    show("/insights/people");
    expect(await screen.findByText(/limited to workspace admins and HR/)).toBeInTheDocument();
    expect(screen.getByRole("tab", { name: "People" })).toHaveAttribute("aria-selected", "true");
  });

  it("lists what can't be reported rather than faking it", async () => {
    api.getInsights.mockResolvedValue({ data: { ...base("delivery"), onTime: { rate: null, onTime: 0, late: 0, completedWithDueDate: 0 }, onTimePrevious: { rate: null }, throughput: [], overdueAging: [], cycleTime: { cycle: { n: 0 }, lead: { n: 0 } }, flow: [], reopened: { count: 0, previous: 0 }, blocked: { count: 0 }, priorityOverTime: [], loggedHours: [] } });
    show("/insights/delivery");
    expect(await screen.findByText("Cumulative flow diagram")).toBeInTheDocument();
    expect(screen.getAllByText("No data").length).toBeGreaterThan(0);
  });

  it("renders People for an admin from the real response shape (which has no dataQuality block)", async () => {
    api.role.isAdmin = true;
    const people = { section: "people", asOf: "2026-11-29T10:00:00", window: { from: "2026-10-31", to: "2026-11-29", bucket: "week" }, definitions: { members: "m", leave: "l", privacy: "p" }, minGroupSize: 5,
      members: { total: 12, added: [{ bucket: "2026-11-09", count: 2 }] },
      leave: { available: true, byPeriod: [{ bucket: "2026-11-09", people: 6, days: 9 }, { bucket: "2026-11-16", people: null, days: null, suppressed: true }], byType: [], suppressedGroups: 1, requests: 7 },
      unavailable: [{ report: "Hiring funnel and time to hire", needs: "A recruiting module" }] };
    api.getInsights.mockImplementation((s) => Promise.resolve({ data: s === "people" ? people : overview }));
    show("/insights/people");
    expect(await screen.findByText("Team size")).toBeInTheDocument();
    expect(screen.queryByText(/Couldn't load/)).toBeNull();
    expect(screen.getByText(/1 group hidden/)).toBeInTheDocument();
    expect(screen.getByText("Hiring funnel and time to hire")).toBeInTheDocument();
  });

  it("shows burndown and velocity for a sprint, switches sprint, and keeps units honest", async () => {
    const days = [0, 1, 2].map((i) => ({ date: `2026-11-0${2 + i}`, remaining: i < 2 ? 10 - i * 4 : null, ideal: 10 - i * 5, scope: 10, completed: i < 2 ? i * 4 : null }));
    const sprints = { section: "sprints", asOf: "2026-11-04T10:00:00", definitions: { burndown: "b", velocity: "v" }, dataQuality: { notes: [], partial: false },
      sprints: [{ id: "s2", name: "Sprint 2", status: "ACTIVE", startDate: "2026-11-02", endDate: "2026-11-04" }, { id: "s1", name: "Sprint 1", status: "COMPLETED", startDate: "2026-10-19", endDate: "2026-10-30" }],
      selected: "s2",
      burndown: { sprint: { id: "s2", name: "Sprint 2" }, unit: "points", days, startScope: 10, addedScope: 2, remaining: 6, pace: "BEHIND", unestimatedTasks: 1, daysCapped: false },
      velocity: { unit: "points", average: 8, averagedOver: 1, sprints: [{ id: "s1", name: "Sprint 1", status: "COMPLETED", estimated: true, committed: 10, added: 0, completed: 8, completionRate: 80 }] } };
    api.getInsights.mockResolvedValue({ data: sprints });
    show("/insights/sprints");
    expect(await screen.findByText("Burndown: Sprint 2")).toBeInTheDocument();
    expect(screen.getByText("▲ Behind the ideal line")).toBeInTheDocument();
    expect(screen.getByText(/1 task has no story points/)).toBeInTheDocument();
    expect(screen.getByText("Remaining (points)").nextSibling).toHaveTextContent("6");
    fireEvent.click(within(screen.getByRole("region", { name: "Velocity" })).getByRole("button", { name: "Show as table" }));
    expect(screen.getByText("80")).toBeInTheDocument();
    // sprints ignore the date and priority filters: only project + sprint are sent
    expect(api.getInsights.mock.calls[0][1]).toEqual({});
    fireEvent.change(screen.getByRole("combobox", { name: "Sprint" }), { target: { value: "s1" } });
    await waitFor(() => expect(api.getInsights.mock.calls.at(-1)[1]).toEqual({ sprintId: "s1" }));
  });

  it("explains an empty sprint list", async () => {
    api.getInsights.mockResolvedValue({ data: { section: "sprints", asOf: "2026-11-04T10:00:00", definitions: {}, dataQuality: { notes: [] }, sprints: [], selected: null, burndown: null, velocity: { unit: "tasks", sprints: [], average: null, averagedOver: 0 } } });
    show("/insights/sprints");
    expect(await screen.findByText(/No sprints with a start and end date/)).toBeInTheDocument();
  });
});
