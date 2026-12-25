const day = (s) => { const t = Date.parse(`${s}T00:00:00Z`); return Number.isNaN(t) ? null : t; };

/**
 * Turns sprints (startsOn/endsOn), releases (targetOn) and epics into rows on one shared time line.
 * Each row: {kind, label, status, start, end, left, width} where left/width are percentages of the whole span.
 * Items without usable dates are returned in `undated`, never drawn at a guessed position.
 */
export function roadmapRows({ sprints = [], releases = [], epics = [] }) {
  const rows = [], undated = [];
  for (const s of sprints) { const a = day(s.startsOn), b = day(s.endsOn); if (a == null || b == null || b < a) undated.push({ kind: "Sprint", label: s.name }); else rows.push({ kind: "Sprint", label: s.name, status: s.status, a, b: b + 86_400_000, start: s.startsOn, end: s.endsOn }); }
  for (const r of releases) { const t = day(r.targetOn); if (t == null) undated.push({ kind: "Release", label: r.version }); else rows.push({ kind: "Release", label: r.version, status: r.status, a: t, b: t + 86_400_000, start: r.targetOn, end: r.targetOn }); }
  for (const e of epics) { const a = day(e.startsOn || e.createdOn), b = day(e.dueOn || e.endsOn); if (a == null || b == null || b < a) undated.push({ kind: "Epic", label: e.title || e.key }); else rows.push({ kind: "Epic", label: e.title || e.key, status: e.status, a, b: b + 86_400_000, start: e.startsOn || e.createdOn, end: e.dueOn || e.endsOn }); }
  if (!rows.length) return { rows: [], undated, from: null, to: null };
  const lo = Math.min(...rows.map((r) => r.a)), hi = Math.max(...rows.map((r) => r.b)), span = Math.max(1, hi - lo);
  rows.sort((x, y) => x.a - y.a || x.b - y.b);
  return { rows: rows.map(({ a, b, ...r }) => ({ ...r, left: ((a - lo) / span) * 100, width: Math.max(1.5, ((b - a) / span) * 100) })), undated, from: new Date(lo).toISOString().slice(0, 10), to: new Date(hi - 86_400_000).toISOString().slice(0, 10) };
}
