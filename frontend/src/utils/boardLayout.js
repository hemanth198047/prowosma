/**
 * Tidy a mind map: lay out everything reachable from a root through connectors as a left-to-right tree.
 * elements: { id: {id,type,x,y,w,h,from,to} }. Returns [{id,x,y}] for the nodes that need to move; connectors and unreachable items are left alone.
 * A node reached by two routes is placed under the first; loops are cut. The root keeps its own position.
 */
export function treeLayout(elements, rootId, { gapX = 80, gapY = 24 } = {}) {
  const all = Object.values(elements || {});
  const root = elements?.[rootId];
  if (!root || root.type === "CONNECTOR") return [];
  const kids = new Map();
  for (const c of all) if (c.type === "CONNECTOR" && c.from && c.to && elements[c.from] && elements[c.to]) { if (!kids.has(c.from)) kids.set(c.from, []); kids.get(c.from).push(c.to); }
  const seen = new Set([rootId]);
  const children = (id) => (kids.get(id) || []).filter((k) => { if (seen.has(k)) return false; seen.add(k); return true; });
  const tree = (id) => { const n = { id, kids: [] }; for (const k of children(id)) n.kids.push(tree(k)); return n; };
  const t = tree(rootId);
  const hOf = (id) => elements[id].h || 80, wOf = (id) => elements[id].w || 160;
  const span = (n) => { n.span = Math.max(hOf(n.id), n.kids.length ? n.kids.reduce((s, k) => s + span(k), 0) + gapY * (n.kids.length - 1) : 0); return n.span; };
  span(t);
  const out = [];
  const place = (n, x, top) => {
    const y = top + (n.span - hOf(n.id)) / 2;
    if (n.id !== rootId) out.push({ id: n.id, x: Math.round(x), y: Math.round(y) });
    let cy = top; const cx = x + wOf(n.id) + gapX;
    for (const k of n.kids) { place(k, cx, cy); cy += k.span + gapY; }
  };
  place(t, root.x, root.y - (t.span - hOf(rootId)) / 2);
  const rootY = root.y;
  // keep the root where it is: shift everything by the difference between where the root would sit and where it is
  const natural = root.y - (t.span - hOf(rootId)) / 2 + (t.span - hOf(rootId)) / 2;
  const shift = rootY - natural;
  return out.map((p) => ({ ...p, y: p.y + shift })).filter((p) => p.x !== elements[p.id].x || p.y !== elements[p.id].y);
}
