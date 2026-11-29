// Filters, date ranges and formatting for Reports & Analytics. No React in here so the rules are easy to test.
// Dates are whole days in the user's local calendar, sent as yyyy-mm-dd, both ends included (the server uses the same rule).

export const SECTIONS = [
  { id: "overview", label: "Overview" },
  { id: "delivery", label: "Delivery" },
  { id: "workload", label: "Workload" },
  { id: "sprints", label: "Sprints" },
  { id: "goals", label: "Goals" },
  { id: "people", label: "People", adminOnly: true },
];

export const PRESETS = [
  { id: "7d", label: "Last 7 days" },
  { id: "30d", label: "Last 30 days" },
  { id: "90d", label: "Last 90 days" },
  { id: "quarter", label: "This quarter" },
  { id: "year", label: "This year" },
  { id: "custom", label: "Custom" },
];

export const PRIORITIES = ["HIGH", "MEDIUM", "LOW"];
export const DEFAULT_PRESET = "30d";

const pad = (n) => String(n).padStart(2, "0");
export const isoDate = (d) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
const addDays = (d, n) => { const x = new Date(d.getFullYear(), d.getMonth(), d.getDate()); x.setDate(x.getDate() + n); return x; };

/** The from/to of a preset, ending today. "This quarter" and "This year" run from their first day to today. */
export function rangeForPreset(id, today = new Date()) {
  const t = new Date(today.getFullYear(), today.getMonth(), today.getDate());
  switch (id) {
    case "7d": return { from: isoDate(addDays(t, -6)), to: isoDate(t) };
    case "90d": return { from: isoDate(addDays(t, -89)), to: isoDate(t) };
    case "quarter": return { from: isoDate(new Date(t.getFullYear(), Math.floor(t.getMonth() / 3) * 3, 1)), to: isoDate(t) };
    case "year": return { from: isoDate(new Date(t.getFullYear(), 0, 1)), to: isoDate(t) };
    case "30d":
    default: return { from: isoDate(addDays(t, -29)), to: isoDate(t) };
  }
}

const list = (v) => (v ? String(v).split(",").map((s) => s.trim().toUpperCase()).filter(Boolean) : []);
const validDate = (s) => /^\d{4}-\d{2}-\d{2}$/.test(s || "") && !Number.isNaN(new Date(`${s}T00:00:00`).getTime());

/** Filters from the page's query string. Without any, the last 30 days. A custom range needs both dates. */
export function filtersFromSearch(search, today = new Date()) {
  let preset = search.get("range") || DEFAULT_PRESET;
  let from, to;
  if (preset === "custom" && validDate(search.get("from")) && validDate(search.get("to"))) {
    from = search.get("from"); to = search.get("to");
    if (from > to) [from, to] = [to, from];
  } else {
    if (!PRESETS.some((p) => p.id === preset) || preset === "custom") preset = DEFAULT_PRESET;
    ({ from, to } = rangeForPreset(preset, today));
  }
  return {
    preset, from, to,
    projectId: search.get("projectId") || "",
    teamId: search.get("teamId") || "",
    priority: list(search.get("priority")),
    status: list(search.get("status")),
  };
}

/** Writes filters onto a copy of the query string, leaving other params alone. Defaults are left out to keep links short. */
export function filtersToSearch(f, current = new URLSearchParams()) {
  const next = new URLSearchParams(current);
  for (const k of ["range", "from", "to", "projectId", "teamId", "priority", "status"]) next.delete(k);
  if (f.preset !== DEFAULT_PRESET) next.set("range", f.preset);
  if (f.preset === "custom") { next.set("from", f.from); next.set("to", f.to); }
  if (f.projectId) next.set("projectId", f.projectId);
  if (f.teamId) next.set("teamId", f.teamId);
  if (f.priority.length) next.set("priority", f.priority.join(","));
  if (f.status.length) next.set("status", f.status.join(","));
  return next;
}

/** What the API takes. */
export function toApiParams(f) {
  const p = { from: f.from, to: f.to };
  if (f.projectId) p.projectId = f.projectId;
  if (f.teamId) p.teamId = f.teamId;
  if (f.priority.length) p.priority = f.priority.join(",");
  if (f.status.length) p.status = f.status.join(",");
  return p;
}

export const hasNarrowing = (f) => !!(f.projectId || f.teamId || f.priority.length || f.status.length);

// ── formatting ────────────────────────────────────────────────────────────────

const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
const parts = (iso) => String(iso).slice(0, 10).split("-").map(Number);

/** "9 Nov" for a week starting that day, "Nov 2026" for a month. */
export function bucketLabel(iso, kind) {
  if (!iso) return "";
  const [y, m, d] = parts(iso);
  return kind === "month" ? `${MONTHS[m - 1]} ${y}` : `${d} ${MONTHS[m - 1]}`;
}

export function formatDate(iso) {
  if (!iso) return "No date";
  const [y, m, d] = parts(iso);
  return `${d} ${MONTHS[m - 1]} ${y}`;
}

export const formatRange = (from, to) => `${formatDate(from)} – ${formatDate(to)}`;

export function formatAsOf(iso) {
  if (!iso) return "";
  const dt = new Date(iso);
  if (Number.isNaN(dt.getTime())) return "";
  return dt.toLocaleString(undefined, { day: "numeric", month: "short", year: "numeric", hour: "2-digit", minute: "2-digit" });
}

/** A rate or null from the API: "67%" or "No data". */
export const pctOrNone = (v) => (v == null ? "No data" : `${v}%`);
export const daysOrNone = (v) => (v == null ? "No data" : `${v} days`);

/** "+25% vs previous 30 days", "Down 10%", "No change", or a plain note when there is nothing to compare to. */
export function changeText(cmp, days) {
  if (!cmp) return "";
  const basis = `previous ${days} day${days === 1 ? "" : "s"}`;
  if (cmp.changePct == null) return cmp.previous === 0 && cmp.current === 0 ? `None in the ${basis} either` : `Nothing to compare to in the ${basis}`;
  if (cmp.changePct === 0) return `Same as the ${basis}`;
  return `${cmp.changePct > 0 ? "Up" : "Down"} ${Math.abs(cmp.changePct)}% on the ${basis} (${cmp.previous})`;
}

/** Health values carry a symbol and a word, so colour is never the only signal. */
export const HEALTH = {
  DELAYED: { label: "Delayed", symbol: "▲", tone: "bad" },
  BLOCKED: { label: "Blocked", symbol: "■", tone: "bad" },
  AT_RISK: { label: "At risk", symbol: "◆", tone: "warn" },
  PAUSED: { label: "Paused", symbol: "‖", tone: "muted" },
  ON_TRACK: { label: "On track", symbol: "●", tone: "good" },
  COMPLETE: { label: "Complete", symbol: "✓", tone: "good" },
};
export const SEVERITY = { HIGH: { label: "High", symbol: "▲" }, MEDIUM: { label: "Medium", symbol: "◆" }, LOW: { label: "Low", symbol: "●" } };

/** Colour-blind-safe series colours (same hue family in light and dark themes). */
export const SERIES = { blue: "#2563eb", orange: "#d97706", green: "#059669", red: "#dc2626", purple: "#7c3aed", grey: "#6b7280" };
export const PRIORITY_COLOUR = { HIGH: SERIES.red, MEDIUM: SERIES.orange, LOW: SERIES.blue };

/** Days the selected range covers, inclusive. */
export function rangeDays(from, to) {
  const a = new Date(`${from}T00:00:00`), b = new Date(`${to}T00:00:00`);
  return Math.round((b - a) / 86400000) + 1;
}
