import client from "./client";
export const getSummaryReport = (from, to) =>
  client.get("/reports/summary", { params: { from, to } });

/** Consolidated projects + tasks status report. `params` = { projectStatus, taskStatus, priority, categoryId, assignee, includeArchived } (statuses comma-separated). */
export const getStatusReport = (params) =>
  client.get("/reports/status", { params });
