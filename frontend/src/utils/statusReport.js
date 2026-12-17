// Helpers for the Status Overview tab on the Reports page: where a count links to, which filters are active,
// and how the report flattens into a CSV. No React in here so the rules are easy to test.
import { statusText } from "./statusText";

const FILTER_KEYS = ["projectStatus", "taskStatus", "priority"];

const csv = (v) => (v ? String(v).split(",").map((s) => s.trim()).filter(Boolean) : []);

/** Reads the report filters out of the page's query string. */
export function filtersFromSearch(search) {
  return {
    projectStatus: csv(search.get("projectStatus")),
    taskStatus: csv(search.get("taskStatus")),
    priority: csv(search.get("priority")),
    includeArchived: search.get("includeArchived") === "true",
  };
}

/** Writes filters back onto a copy of the query string, leaving other params (like ?tab=) alone. */
export function filtersToSearch(filters, current) {
  const next = new URLSearchParams(current);
  for (const k of FILTER_KEYS) {
    if (filters[k]?.length) next.set(k, filters[k].join(","));
    else next.delete(k);
  }
  if (filters.includeArchived) next.set("includeArchived", "true");
  else next.delete("includeArchived");
  return next;
}

/** Query params for the API: only what is set. */
export function filtersToApiParams(filters) {
  const p = {};
  for (const k of FILTER_KEYS) if (filters[k]?.length) p[k] = filters[k].join(",");
  if (filters.includeArchived) p.includeArchived = true;
  return p;
}

export const hasActiveFilters = (f) => FILTER_KEYS.some((k) => f[k]?.length) || !!f.includeArchived;

/** The Tasks page, already filtered (it reads ?projectId=, ?status= and ?filter=). */
export function tasksLink({ projectId, status, filter } = {}) {
  const q = new URLSearchParams();
  if (projectId) q.set("projectId", projectId);
  if (status) q.set("status", status);
  if (filter) q.set("filter", filter);
  const s = q.toString();
  return s ? `/tasks?${s}` : "/tasks";
}

/** The Projects page, already filtered by status. */
export function projectsLink(status) {
  return status ? `/projects?status=${encodeURIComponent(status)}` : "/projects";
}

const STATUS_COLOURS = {
  TODO: "var(--brand-500)", IN_PROGRESS: "var(--warning)", IN_REVIEW: "var(--info, var(--brand-400))", REVIEW: "var(--info, var(--brand-400))",
  BLOCKED: "var(--danger)", DONE: "var(--success)", COMPLETED: "var(--success)", CLOSED: "var(--success)",
  ACTIVE: "var(--brand-500)", PLANNING: "var(--gray-400)", PAUSED: "var(--warning)", ON_HOLD: "var(--warning)",
};
const FALLBACK = ["var(--gray-400)", "var(--brand-400)", "var(--warning)", "var(--success)"];

export function statusColour(status, i = 0) {
  return STATUS_COLOURS[status] || FALLBACK[i % FALLBACK.length];
}

/** One CSV row per project: counts per task status, overdue, blocked and progress. */
export function reportToCsvRows(report) {
  const statuses = report?.taskStatuses || [];
  return (report?.rows || []).map((r) => {
    const row = {
      project: r.name,
      status: r.status ? statusText(r.status) : "",
      due: r.dueDate ? String(r.dueDate).slice(0, 10) : "",
    };
    for (const s of statuses) row[`tasks ${statusText(s)}`] = r.tasksByStatus?.[s] || 0;
    row["tasks total"] = r.totalTasks || 0;
    row.overdue = r.overdueTasks || 0;
    row.blocked = r.blockedTasks || 0;
    row["progress %"] = r.progress || 0;
    return row;
  });
}
