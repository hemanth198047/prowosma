/**
 * Form layout for low-code objects: titled sections with 1 to 3 columns, each holding field keys in order.
 * Fields that no section names are shown after the sections, so adding a field to an object never hides it.
 */
export const MAX_SECTIONS = 12;

export function effectiveSections(obj) {
  const keys = (obj?.fields || []).map((f) => f.key);
  const known = new Set(keys);
  const placed = new Set();
  const sections = [];
  for (const s of obj?.layout?.sections || []) {
    const fields = [];
    for (const k of s.fields || []) if (known.has(k) && !placed.has(k)) { placed.add(k); fields.push(k); }
    sections.push({ title: s.title || "", columns: [1, 2, 3].includes(s.columns) ? s.columns : 1, fields });
  }
  const rest = keys.filter((k) => !placed.has(k));
  if (rest.length || !sections.length) sections.push({ title: sections.length ? "Other fields" : "", columns: 1, fields: rest, implicit: true });
  return sections;
}

/** What to store: explicit sections only (the implicit "other fields" bucket is not stored, so new fields keep appearing). */
export function layoutToSave(sections) {
  const explicit = sections.filter((s) => !s.implicit).slice(0, MAX_SECTIONS);
  return { sections: explicit.map((s) => ({ title: s.title, columns: s.columns, fields: [...s.fields] })) };
}

/** Moves a field to a section (and a position inside it). Returns new sections; the input is not changed. */
export function moveField(sections, key, toSection, toIndex) {
  const next = sections.map((s) => ({ ...s, fields: s.fields.filter((k) => k !== key) }));
  const target = next[toSection];
  if (!target) return sections;
  const at = Math.max(0, Math.min(toIndex ?? target.fields.length, target.fields.length));
  target.fields.splice(at, 0, key);
  if (target.implicit && target.fields.length) target.implicit = false; // a field dropped into "other fields" makes it a real section
  return next;
}

export function addSection(sections, title = "New section") {
  if (sections.filter((s) => !s.implicit).length >= MAX_SECTIONS) return sections;
  const implicitAt = sections.findIndex((s) => s.implicit);
  const fresh = { title, columns: 1, fields: [] };
  if (implicitAt < 0) return [...sections, fresh];
  return [...sections.slice(0, implicitAt), fresh, ...sections.slice(implicitAt)];
}

export function removeSection(sections, index) {
  const gone = sections[index]; if (!gone) return sections;
  const next = sections.filter((_, i) => i !== index);
  if (gone.fields.length) { // its fields are not lost: they go to the bucket of leftover fields
    const bucket = next.find((s) => s.implicit);
    if (bucket) bucket.fields = [...bucket.fields, ...gone.fields];
    else next.push({ title: "Other fields", columns: 1, fields: [...gone.fields], implicit: true });
  }
  return next;
}
