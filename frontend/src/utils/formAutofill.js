import { dueFromDay } from "./taskAutofill";

const empty = (v) => v == null || v === "" || (Array.isArray(v) && v.length === 0);
const words = (s) => String(s || "").trim().split(/\s+/).filter(Boolean).length;

export const PROJECT_LABEL = { name: "name", description: "description", categoryId: "category", parentProjectId: "parent project", linkedGoalId: "goal", team: "team", dueDate: "due date", projectType: "type" };
export const PROJECT_TAB = { name: "basics", description: "basics", team: "basics", dueDate: "basics", categoryId: "organise", parentProjectId: "organise", linkedGoalId: "organise", projectType: "advanced" };
export const GOAL_LABEL = { title: "title", description: "description", targetDate: "target date", owner: "owner", level: "level", quarter: "quarter", parentGoalId: "parent goal" };
export const GOAL_TAB = { title: "basics", description: "basics", targetDate: "basics", owner: "basics", level: "alignment", quarter: "alignment", parentGoalId: "alignment" };

/** Which tabs (other than the first) the filled fields are on. */
export const otherTabs = (filled, tabMap, first = "basics") => [...new Set(filled.map((k) => tabMap[k]))].filter((t) => t !== first);

/**
 * Project: fills only what is empty or at its default. A long typed sentence in the name moves to the description and the short name takes its place.
 * Returns the new form, the new team (emails) and the fields filled.
 */
export function applyProject(form, team, fields) {
  const f = fields || {};
  const next = { ...form };
  let nextTeam = team;
  const filled = [];
  const take = (k, v) => { next[k] = v; filled.push(k); };
  if (f.name && words(form.name) > 6 && f.name !== form.name) { if (empty(form.description)) next.description = form.name; take("name", f.name); }
  if (f.description && empty(next.description)) take("description", f.description);
  if (f.categoryId && empty(form.categoryId)) take("categoryId", f.categoryId);
  if (f.parentProjectId && empty(form.parentProjectId)) take("parentProjectId", f.parentProjectId);
  if (f.linkedGoalId && empty(form.linkedGoalId)) take("linkedGoalId", f.linkedGoalId);
  if (f.dueDate && empty(form.dueDate) && !form.noDate) take("dueDate", dueFromDay(f.dueDate));
  if (f.projectType && (form.projectType || "DEFAULT") === "DEFAULT") take("projectType", f.projectType);
  if (f.team?.length && empty(team)) { nextTeam = f.team; filled.push("team"); }
  return { form: next, team: nextTeam, filled };
}

/** Goal: the same rules. */
export function applyGoal(form, fields) {
  const f = fields || {};
  const next = { ...form };
  const filled = [];
  const take = (k, v) => { next[k] = v; filled.push(k); };
  if (f.title && words(form.title) > 10 && f.title !== form.title) { if (empty(form.description)) next.description = form.title; take("title", f.title); }
  if (f.description && empty(next.description)) take("description", f.description);
  if (f.level && (form.level || "COMPANY") === "COMPANY" && f.level !== "COMPANY") take("level", f.level);
  if (f.quarter && empty(form.quarter)) take("quarter", f.quarter);
  if (f.owner && empty(form.owner)) take("owner", f.owner);
  if (f.parentGoalId && empty(form.parentGoalId)) take("parentGoalId", f.parentGoalId);
  if (f.targetDate && empty(form.targetDate)) take("targetDate", dueFromDay(f.targetDate));
  return { form: next, filled };
}
