import { describe, it, expect } from "vitest";
import { statusSlices, prioritySlices, keyMetrics } from "../../utils/summaryReport";

// The shape GET /api/reports/summary really returns.
const report = {
  totalTasks: 66, overdueCount: 9, completionRate: 78,
  tasksByStatus: { DONE: 51, IN_PROGRESS: 6, TODO: 9 },
  tasksByPriority: { HIGH: 4, MEDIUM: 40, LOW: 22 },
  projectSummaries: [{ status: "ACTIVE" }, { status: "IN PROGRESS" }, { status: "PAUSED" }, { status: "DONE" }, { status: null }],
  goalSummaries: [{ status: "ACTIVE" }, { status: "ACHIEVED" }, { status: "PAUSED" }],
};

describe("Summary report mapping", () => {
  it("draws every status the backend sent, open ones first", () => {
    expect(statusSlices(report).map((s) => [s.name, s.value])).toEqual([["Todo", 9], ["In progress", 6], ["Done", 51]]);
  });

  it("merges spellings of one status and skips empty ones", () => {
    const slices = statusSlices({ tasksByStatus: { TODO: 1, "To do": 2, todo: 3, DONE: 0 } });
    expect(slices.map((s) => [s.key, s.value])).toEqual([["TODO", 4], ["TO_DO", 2]]);
  });

  it("always shows low, medium and high, in that order", () => {
    expect(prioritySlices(report).map((s) => [s.name, s.value])).toEqual([["Low", 22], ["Medium", 40], ["High", 4]]);
    expect(prioritySlices({ tasksByPriority: { HIGH: 1 } }).map((s) => s.value)).toEqual([0, 0, 1]);
    expect(prioritySlices({}).map((s) => s.value)).toEqual([0, 0, 0]);
  });

  it("counts completed tasks, active projects and active goals", () => {
    expect(keyMetrics(report)).toEqual({ totalTasks: 66, completed: 51, overdue: 9, completionRate: 78, activeProjects: 3, activeGoals: 1 });
  });

  it("copes with an empty report", () => {
    expect(keyMetrics({})).toEqual({ totalTasks: 0, completed: 0, overdue: 0, completionRate: 0, activeProjects: 0, activeGoals: 0 });
    expect(statusSlices(null)).toEqual([]);
  });
});
