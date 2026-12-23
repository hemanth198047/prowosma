import { useEffect, useMemo, useRef, useState } from "react";

const ROW_H = 36;
const csvCell = (v) => { const s = v == null ? "" : String(v); return /^[=+\-@\t\r]/.test(s) ? `"'${s.replace(/"/g, '""')}"` : /[",\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s; };

/**
 * Reusable data grid. cols: [{ key, label, numeric?, render?(row), total? ("sum"), width? }]. rows need a unique `id`.
 * Does: sorting on several columns (Shift-click adds a column), a text filter per column, show/hide and reorder columns, grouping by a column,
 * row selection with bulk actions, totals for numeric columns, paging (or windowed rendering for long lists), CSV export of what is shown, saved views in this browser,
 * and keyboard use (arrow keys move, Space selects). Not built: column resizing, frozen columns, inline editing, paste, nested filters.
 */
export default function DataGrid({ id, rows, cols, bulk = [], rowActions, pageSize = 25, empty = "Nothing yet.", virtualAbove = 200 }) {
  const storeKey = `prowosma_grid_${id}`;
  const [order, setOrder] = useState(() => cols.map((c) => c.key));
  const [hidden, setHidden] = useState([]);
  const [sort, setSort] = useState([]);
  const [filters, setFilters] = useState({});
  const [group, setGroup] = useState("");
  const [sel, setSel] = useState(new Set());
  const [page, setPage] = useState(0);
  const [focus, setFocus] = useState(0);
  const [views, setViews] = useState(() => { try { return JSON.parse(localStorage.getItem(storeKey) || "{}"); } catch { return {}; } });
  const [scroll, setScroll] = useState(0);
  const box = useRef(null);
  useEffect(() => { setPage(0); setFocus(0); }, [filters, sort, group]);

  const byKey = useMemo(() => Object.fromEntries(cols.map((c) => [c.key, c])), [cols]);
  const shown = order.filter((k) => byKey[k] && !hidden.includes(k)).map((k) => byKey[k]);
  const value = (r, c) => (c.value ? c.value(r) : r[c.key]);

  const data = useMemo(() => {
    let r = rows.filter((row) => Object.entries(filters).every(([k, f]) => !f || String(value(row, byKey[k]) ?? "").toLowerCase().includes(f.toLowerCase())));
    if (sort.length) r = [...r].sort((a, b) => { for (const { key, dir } of sort) { const x = value(a, byKey[key]), y = value(b, byKey[key]); const cmp = typeof x === "number" && typeof y === "number" ? x - y : String(x ?? "").localeCompare(String(y ?? ""), undefined, { numeric: true }); if (cmp) return dir === "asc" ? cmp : -cmp; } return 0; });
    if (group) { const g = byKey[group]; r = [...r].sort((a, b) => String(value(a, g) ?? "").localeCompare(String(value(b, g) ?? ""))); }
    return r;
  }, [rows, filters, sort, group, byKey]);

  const long = data.length > virtualAbove;
  const pages = Math.max(1, Math.ceil(data.length / pageSize));
  const slice = long ? data.slice(Math.max(0, Math.floor(scroll / ROW_H) - 5), Math.floor(scroll / ROW_H) + 40) : data.slice(page * pageSize, page * pageSize + pageSize);
  const offset = long ? Math.max(0, Math.floor(scroll / ROW_H) - 5) * ROW_H : 0;

  const clickSort = (key, shift) => setSort((s) => { const cur = s.find((x) => x.key === key); const next = cur ? (cur.dir === "asc" ? { key, dir: "desc" } : null) : { key, dir: "asc" }; const rest = shift ? s.filter((x) => x.key !== key) : []; return next ? (shift ? [...rest, next] : [next]) : rest; });
  const move = (k, d) => setOrder((o) => { const i = o.indexOf(k), j = i + d; if (j < 0 || j >= o.length) return o; const n = [...o]; [n[i], n[j]] = [n[j], n[i]]; return n; });
  const toggle = (rid) => setSel((s) => { const n = new Set(s); n.has(rid) ? n.delete(rid) : n.add(rid); return n; });
  const exportCsv = () => { const text = [shown.map((c) => csvCell(c.label)).join(","), ...data.map((r) => shown.map((c) => csvCell(value(r, c))).join(","))].join("\n"); const a = document.createElement("a"); a.href = URL.createObjectURL(new Blob([text], { type: "text/csv" })); a.download = `${id}.csv`; a.click(); URL.revokeObjectURL(a.href); };
  const saveView = () => { const name = window.prompt("Name this view"); if (!name) return; const v = { ...views, [name]: { order, hidden, sort, filters, group } }; setViews(v); try { localStorage.setItem(storeKey, JSON.stringify(v)); } catch { /* storage unavailable */ } };
  const loadView = (name) => { const v = views[name]; if (!v) return; setOrder(v.order.filter((k) => byKey[k])); setHidden(v.hidden); setSort(v.sort); setFilters(v.filters); setGroup(v.group); };
  const onKey = (e) => { if (e.key === "ArrowDown") { e.preventDefault(); setFocus((f) => Math.min(slice.length - 1, f + 1)); } else if (e.key === "ArrowUp") { e.preventDefault(); setFocus((f) => Math.max(0, f - 1)); } else if (e.key === " " && slice[focus]) { e.preventDefault(); toggle(slice[focus].id); } };
  const selectedRows = data.filter((r) => sel.has(r.id));
  const totals = shown.filter((c) => c.total === "sum");

  let lastGroup;
  return (
    <div className="dg">
      <div className="dg-bar" style={{ display: "flex", gap: 8, flexWrap: "wrap", alignItems: "center", margin: "8px 0" }}>
        <details><summary>Columns</summary><div>{order.filter((k) => byKey[k]).map((k) => <div key={k}><label><input type="checkbox" checked={!hidden.includes(k)} onChange={() => setHidden((h) => (h.includes(k) ? h.filter((x) => x !== k) : [...h, k]))} /> {byKey[k].label}</label> <button type="button" className="btn btn-secondary" aria-label={`Move ${byKey[k].label} left`} onClick={() => move(k, -1)}>←</button><button type="button" className="btn btn-secondary" aria-label={`Move ${byKey[k].label} right`} onClick={() => move(k, 1)}>→</button></div>)}</div></details>
        <label>Group by <select value={group} onChange={(e) => setGroup(e.target.value)}><option value="">None</option>{cols.map((c) => <option key={c.key} value={c.key}>{c.label}</option>)}</select></label>
        <button type="button" className="btn btn-secondary" onClick={exportCsv}>Export CSV</button>
        <button type="button" className="btn btn-secondary" onClick={saveView}>Save view</button>
        {Object.keys(views).length > 0 && <label>View <select value="" onChange={(e) => loadView(e.target.value)}><option value="">Choose…</option>{Object.keys(views).map((n) => <option key={n}>{n}</option>)}</select></label>}
        {bulk.length > 0 && sel.size > 0 && <span>{sel.size} selected {bulk.map((b) => <button key={b.label} type="button" className="btn btn-secondary" onClick={() => b.run(selectedRows)}>{b.label}</button>)}</span>}
        <span style={{ marginInlineStart: "auto" }}>{data.length} of {rows.length}</span>
      </div>
      <div ref={box} tabIndex={0} onKeyDown={onKey} onScroll={long ? (e) => setScroll(e.currentTarget.scrollTop) : undefined} style={{ overflow: "auto", maxHeight: long ? 440 : undefined }} aria-label="Data table. Use the arrow keys to move and the space bar to select a row.">
        <table className="table" style={{ width: "100%" }}>
          <thead><tr>{bulk.length > 0 && <th><input type="checkbox" aria-label="Select all shown" checked={slice.length > 0 && slice.every((r) => sel.has(r.id))} onChange={(e) => setSel((s) => { const n = new Set(s); slice.forEach((r) => (e.target.checked ? n.add(r.id) : n.delete(r.id))); return n; })} /></th>}
            {shown.map((c) => { const s = sort.find((x) => x.key === c.key); return <th key={c.key} style={{ textAlign: c.numeric ? "end" : "start", minWidth: c.width }} aria-sort={s ? (s.dir === "asc" ? "ascending" : "descending") : "none"}><button type="button" className="btn btn-secondary" style={{ border: 0, background: "none", fontWeight: 600 }} onClick={(e) => clickSort(c.key, e.shiftKey)}>{c.label}{s ? (s.dir === "asc" ? " ▲" : " ▼") + (sort.length > 1 ? sort.indexOf(s) + 1 : "") : ""}</button><br /><input aria-label={`Filter ${c.label}`} value={filters[c.key] || ""} onChange={(e) => setFilters({ ...filters, [c.key]: e.target.value })} style={{ width: "100%" }} /></th>; })}
            {rowActions && <th />}</tr></thead>
          <tbody>
            {long && offset > 0 && <tr style={{ height: offset }}><td colSpan={99} /></tr>}
            {slice.map((r, i) => { const g = group ? String(value(r, byKey[group]) ?? "") : null; const head = group && g !== lastGroup ? (lastGroup = g, <tr key={`g${r.id}`}><td colSpan={99}><strong>{byKey[group].label}: {g || "(blank)"}</strong></td></tr>) : null;
              return [head, <tr key={r.id} aria-selected={sel.has(r.id)} style={{ height: long ? ROW_H : undefined, outline: i === focus ? "2px solid var(--primary, #2f6fed)" : undefined }} onClick={() => setFocus(i)}>
                {bulk.length > 0 && <td><input type="checkbox" aria-label="Select row" checked={sel.has(r.id)} onChange={() => toggle(r.id)} /></td>}
                {shown.map((c) => <td key={c.key} style={{ textAlign: c.numeric ? "end" : "start" }}>{c.render ? c.render(r) : String(value(r, c) ?? "")}</td>)}
                {rowActions && <td>{rowActions(r)}</td>}</tr>]; })}
            {long && <tr style={{ height: Math.max(0, (data.length - Math.floor(scroll / ROW_H) - 40) * ROW_H) }}><td colSpan={99} /></tr>}
            {data.length === 0 && <tr><td colSpan={99}>{empty}</td></tr>}
          </tbody>
          {totals.length > 0 && data.length > 0 && <tfoot><tr>{bulk.length > 0 && <td />}{shown.map((c) => <td key={c.key} style={{ textAlign: "end", fontWeight: 600 }}>{c.total === "sum" ? data.reduce((a, r) => a + (Number(value(r, c)) || 0), 0).toLocaleString(undefined, { maximumFractionDigits: 2 }) : ""}</td>)}{rowActions && <td />}</tr></tfoot>}
        </table>
      </div>
      {!long && pages > 1 && <p><button type="button" className="btn btn-secondary" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</button> Page {page + 1} of {pages} <button type="button" className="btn btn-secondary" disabled={page >= pages - 1} onClick={() => setPage(page + 1)}>Next</button></p>}
    </div>
  );
}
