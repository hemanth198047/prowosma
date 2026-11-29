import { describe, it, expect } from "vitest";
import {
  filtersFromSearch, filtersToSearch, filtersToApiParams, hasActiveFilters,
  tasksLink, projectsLink, statusColour, reportToCsvRows,
} from "../../utils/statusReport";

describe("status report filters", () => {
  it("round-trips through the query string without touching other params", () => {
    const filters = { projectStatus: ["PAUSED"], taskStatus: ["TODO", "IN_PROGRESS"], priority: ["HIGH"], includeArchived: true };
    const search = filtersToSearch(filters, new URLSearchParams("tab=status&highlight=x"));
    expect(search.get("highlight")).toBe("x");
    expect(filtersFromSearch(search)).toEqual(filters);
  });

  it("removes a filter from the URL when it is cleared", () => {
    const search = filtersToSearch({ projectStatus: [], taskStatus: [], priority: [], includeArchived: false }, new URLSearchParams("taskStatus=TODO&includeArchived=true"));
    expect(search.toString()).toBe("");
  });

  it("sends only what is set to the API", () => {
    expect(filtersToApiParams({ projectStatus: [], taskStatus: ["TODO", "DONE"], priority: [], includeArchived: false })).toEqual({ taskStatus: "TODO,DONE" });
    expect(hasActiveFilters({ projectStatus: [], taskStatus: [], priority: [], includeArchived: false })).toBe(false);
    expect(hasActiveFilters({ projectStatus: [], taskStatus: [], priority: [], includeArchived: true })).toBe(true);
  });
});

describe("drill-down links", () => {
  it("points counts at the already-filtered Tasks and Projects pages", () => {
    expect(tasksLink({ projectId: "p1", status: "IN_PROGRESS" })).toBe("/tasks?projectId=p1&status=IN_PROGRESS");
    expect(tasksLink({ filter: "overdue" })).toBe("/tasks?filter=overdue");
    expect(tasksLink()).toBe("/tasks");
    expect(projectsLink("ON_HOLD")).toBe("/projects?status=ON_HOLD");
  });

  it("gives every status a colour, known or not", () => {
    expect(statusColour("DONE")).toBe("var(--success)");
    expect(statusColour("SOMETHING_NEW", 1)).toMatch(/^var\(/);
  });
});

describe("CSV rows", () => {
  it("has one row per project with a column per task status", () => {
    const rows = reportToCsvRows({
      taskStatuses: ["TODO", "DONE"],
      rows: [{ name: "Alpha", status: "ACTIVE", dueDate: "2026-12-01T00:00:00", tasksByStatus: { TODO: 2 }, totalTasks: 2, overdueTasks: 1, blockedTasks: 0, progress: 0 }],
    });
    expect(rows).toEqual([{ project: "Alpha", status: "Active", due: "2026-12-01", "tasks Todo": 2, "tasks Done": 0, "tasks total": 2, overdue: 1, blocked: 0, "progress %": 0 }]);
  });
});
