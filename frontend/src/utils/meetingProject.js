/** Helpers for linking a meeting to a project. */

const norm = (s) => String(s || "").toLowerCase().replace(/[^a-z0-9]+/g, " ").trim();

/**
 * A project the meeting's title names, if exactly one does ("Sales and Marketing - Team Meeting" names the project "Sales and Marketing").
 * Offered as a one-click suggestion, never applied by itself. More than one match, or a very short name, gives nothing.
 */
export function suggestProject(title, projects) {
  const t = ` ${norm(title)} `;
  if (!t.trim()) return null;
  const hits = (projects || []).filter((p) => {
    const n = norm(p.name);
    return n.length >= 4 && t.includes(` ${n} `);
  });
  return hits.length === 1 ? hits[0] : null;
}
