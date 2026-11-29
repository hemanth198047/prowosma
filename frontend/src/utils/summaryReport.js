// Turns the /api/reports/summary response into what the Summary tab draws. The backend sends the grouped
// counts (tasksByStatus, tasksByPriority) and the project and goal lists; the page used to look for
// per-status fields (todoCount, doneCount...) that were never sent, so its charts came up empty.
import { statusText } from "./statusText";
import { statusColour } from "./statusReport";

const norm = (s, fallback) => (s == null || String(s).trim() === "" ? fallback : String(s).trim().toUpperCase().replace(/[\s-]+/g, "_"));
const FINISHED = new Set(["DONE", "CANCELLED", "CANCELED", "CLOSED", "COMPLETED", "COMPLETE", "RESOLVED"]);
const ACTIVE_PROJECT = new Set(["ACTIVE", "IN_PROGRESS"]);
const PRIORITY_ORDER = ["LOW", "MEDIUM", "HIGH"];
const PRIORITY_COLOUR = { LOW: "var(--success)", MEDIUM: "var(--warning)", HIGH: "var(--danger)" };
const STATUS_ORDER = ["TODO", "IN_PROGRESS"];

/** Same status spelled differently ("In progress", "IN_PROGRESS") counts as one. */
function merge(obj, fallback) {
  const out = {};
  for (const [k, v] of Object.entries(obj || {})) {
    const key = norm(k, fallback);
    out[key] = (out[key] || 0) + (Number(v) || 0);
  }
  return out;
}

export function statusSlices(report) {
  const counts = merge(report?.tasksByStatus, "TODO");
  const keys = Object.keys(counts).sort((a, b) => {
    const rank = (s) => (FINISHED.has(s) ? 2 : STATUS_ORDER.includes(s) ? 0 : 1);
    return rank(a) - rank(b) || (STATUS_ORDER.indexOf(a) - STATUS_ORDER.indexOf(b)) || a.localeCompare(b);
  });
  return keys.filter((k) => counts[k] > 0).map((k, i) => ({ key: k, name: statusText(k), value: counts[k], color: statusColour(k, i) }));
}

export function prioritySlices(report) {
  const counts = merge(report?.tasksByPriority, "MEDIUM");
  const keys = Object.keys(counts).sort((a, b) => {
    const ia = PRIORITY_ORDER.indexOf(a), ib = PRIORITY_ORDER.indexOf(b);
    return (ia < 0 ? 9 : ia) - (ib < 0 ? 9 : ib) || a.localeCompare(b);
  });
  // The three usual priorities always show, even at zero, so the axis doesn't jump around.
  const all = [...new Set([...PRIORITY_ORDER, ...keys])];
  return all.map((k) => ({ key: k, name: statusText(k), value: counts[k] || 0, color: PRIORITY_COLOUR[k] || "var(--gray-400)" }));
}

export function keyMetrics(report) {
  const byStatus = merge(report?.tasksByStatus, "TODO");
  const completed = Object.entries(byStatus).reduce((n, [k, v]) => n + (FINISHED.has(k) ? v : 0), 0);
  const projects = report?.projectSummaries || [];
  const goals = report?.goalSummaries || [];
  return {
    totalTasks: report?.totalTasks || 0,
    completed,
    overdue: report?.overdueCount || 0,
    completionRate: report?.completionRate || 0,
    activeProjects: projects.filter((p) => ACTIVE_PROJECT.has(norm(p.status, "ACTIVE"))).length,
    activeGoals: goals.filter((g) => norm(g.status, "ACTIVE") === "ACTIVE").length,
  };
}
