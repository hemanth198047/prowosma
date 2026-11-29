// SIMULATED: the API is mocked. These tests check what the tab shows, links to and asks for; the counting rules are covered by the backend tests.
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor, within } from "@testing-library/react";
import { MemoryRouter, useLocation } from "react-router-dom";

const api = vi.hoisted(() => ({ getStatusReport: vi.fn(), fetchTasksByProject: vi.fn() }));
vi.mock("../../api/reports", () => ({ getStatusReport: api.getStatusReport }));
vi.mock("../../api/tasks", () => ({ fetchTasksByProject: api.fetchTasksByProject }));

import StatusOverviewTab from "../../components/reports/StatusOverviewTab";

const report = {
  summary: { totalProjects: 2, totalTasks: 5, inProgressTasks: 1, overdueTasks: 2, blockedTasks: 1, overdueProjects: 1, recentlyDone: 1, completionRate: 20 },
  projectsByStatus: [{ status: "ACTIVE", count: 1 }, { status: "PAUSED", count: 1 }],
  tasksByStatus: [{ status: "TODO", count: 3 }, { status: "IN_PROGRESS", count: 1 }, { status: "DONE", count: 1 }],
  taskStatuses: ["TODO", "IN_PROGRESS", "DONE"],
  rows: [
    { projectId: "p1", name: "Alpha", status: "ACTIVE", overdue: true, archived: false, totalTasks: 4, doneTasks: 1, overdueTasks: 2, blockedTasks: 1, progress: 25, tasksByStatus: { TODO: 2, IN_PROGRESS: 1, DONE: 1 } },
    { projectId: "p2", name: "Beta", status: "PAUSED", overdue: false, archived: false, totalTasks: 1, doneTasks: 0, overdueTasks: 0, blockedTasks: 0, progress: 0, tasksByStatus: { TODO: 1 } },
  ],
};

function Where() { const l = useLocation(); return <div data-testid="where">{l.pathname}{l.search}</div>; }
const show = (url = "/reports") => render(<MemoryRouter initialEntries={[url]}><StatusOverviewTab /><Where /></MemoryRouter>);

describe("Status Overview tab", () => {
  beforeEach(() => {
    api.getStatusReport.mockReset().mockResolvedValue({ data: report });
    api.fetchTasksByProject.mockReset().mockResolvedValue([{ id: "t1", title: "Write brief", status: "TODO", dueDate: "2026-12-02T00:00:00" }]);
  });

  it("shows the totals and one row per project", async () => {
    show();
    expect(await screen.findByText("Alpha")).toBeInTheDocument();
    expect(screen.getByText("Beta")).toBeInTheDocument();
    expect(screen.getByText("Overdue tasks").previousSibling).toHaveTextContent("2");
    expect(api.getStatusReport).toHaveBeenCalledWith({});
  });

  it("links each count to the Tasks page already filtered", async () => {
    show();
    const row = (await screen.findByText("Alpha")).closest("tr");
    expect(within(row).getByRole("link", { name: "2" })).toHaveAttribute("href", "/tasks?projectId=p1&status=TODO");
  });

  it("asks the server for a filter and keeps it in the URL", async () => {
    show();
    await screen.findByText("Alpha");
    fireEvent.click(screen.getByRole("button", { name: "Paused" }));
    await waitFor(() => expect(api.getStatusReport).toHaveBeenLastCalledWith({ projectStatus: "PAUSED" }));
    expect(screen.getByTestId("where")).toHaveTextContent("projectStatus=PAUSED");
  });

  it("starts from the filters in the URL", async () => {
    show("/reports?taskStatus=TODO&includeArchived=true");
    await screen.findByText("Alpha");
    expect(api.getStatusReport).toHaveBeenCalledWith({ taskStatus: "TODO", includeArchived: true });
  });

  it("loads a project's tasks when its row is opened", async () => {
    show();
    fireEvent.click(await screen.findByRole("button", { name: /show tasks of alpha/i }));
    expect(await screen.findByText("Write brief")).toBeInTheDocument();
    expect(api.fetchTasksByProject).toHaveBeenCalledWith("p1", { size: 50 });
  });

  it("says so when nothing matches, and when the report can't load", async () => {
    api.getStatusReport.mockResolvedValue({ data: { ...report, rows: [], summary: {}, projectsByStatus: [], tasksByStatus: [] } });
    show("/reports?priority=HIGH");
    expect(await screen.findByText("No projects match these filters.")).toBeInTheDocument();
  });

  it("offers a retry on error", async () => {
    api.getStatusReport.mockRejectedValueOnce(new Error("boom")).mockResolvedValue({ data: report });
    show();
    fireEvent.click(await screen.findByRole("button", { name: "Try again" }));
    expect(await screen.findByText("Alpha")).toBeInTheDocument();
  });
});
