/** Labels for the fields the AI may fill, in the words the form uses. */
export const FIELD_LABEL = {
  title: "title", description: "description", projectId: "project", assigneeIds: "assignee", priority: "priority",
  dueDate: "due date", tags: "tags", type: "type", severity: "severity",
};
export const FIELD_TAB = { title: "basics", description: "basics", projectId: "basics", assigneeIds: "basics", priority: "basics", dueDate: "basics", tags: "planning", type: "planning", severity: "tracking" };

const empty = (v) => v == null || v === "" || (Array.isArray(v) && v.length === 0);
const words = (s) => String(s || "").trim().split(/\s+/).filter(Boolean).length;

/** "2026-12-04" -> the instant the due-date picker stores: 5 pm that day, local time. */
export const dueFromDay = (day) => {
  const [y, m, d] = String(day).split("-").map(Number);
  return new Date(y, m - 1, d, 17, 0, 0).toISOString();
};

/**
 * Puts the AI's suggestions into the form, but only where the person has not already chosen something: a field they filled in, or moved
 * off its default, is never overwritten. A long typed sentence is replaced by the short title, the person's own words go to the description.
 * Returns the new form and the fields that were filled.
 */
export function applySuggestion(form, fields) {
  const next = { ...form };
  const filled = [];
  const take = (k, v) => { next[k] = v; filled.push(k); };
  const f = fields || {};
  if (f.title && words(form.title) > 8 && f.title !== form.title) {
    if (empty(form.description)) next.description = form.title;
    take("title", f.title);
  }
  if (f.description && empty(next.description)) take("description", f.description);
  if (f.projectId && empty(form.projectId)) take("projectId", f.projectId);
  if (f.assigneeIds?.length && empty(form.assigneeIds)) take("assigneeIds", f.assigneeIds.slice(0, 1));
  if (f.priority && (form.priority || "MEDIUM") === "MEDIUM" && f.priority !== "MEDIUM") take("priority", f.priority);
  if (f.dueDate && empty(form.dueDate)) take("dueDate", dueFromDay(f.dueDate));
  if (f.tags?.length && empty(form.tags)) take("tags", f.tags.join(", "));
  if (f.type && (form.type || "TASK") === "TASK") take("type", f.type);
  if (f.severity && (form.severity || "NONE") === "NONE") take("severity", f.severity);
  return { form: next, filled };
}

/** Which tabs hold something other than the defaults, so the person can tell without opening them. */
export function tabsWithValues(form) {
  const cf = form.customFieldValues && Object.values(form.customFieldValues).some((v) => !empty(v));
  return {
    planning: (form.status && form.status !== "TODO") || (form.recurrence && form.recurrence !== "NONE") || !empty(form.tags) ||
      (form.type && form.type !== "TASK") || !empty(form.watcherIds),
    tracking: (form.severity && form.severity !== "NONE") || !!form.slaHours || !!cf,
  };
}

/** Which tab holds the first field in the list: where to show the person what the AI filled in. */
export const tabsOf = (keys) => [...new Set(keys.map((k) => FIELD_TAB[k]))];
