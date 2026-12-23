import { useCallback, useEffect, useState } from "react";
import { useToast } from "./ToastContext";
import { apiErrorMessage } from "../utils/apiError";
import "../styles/pages/crm.css";
import "../styles/pages/accounting.css";

/** Small building blocks shared by the operations screens (expenses, assets, forms, shop, manufacturing and so on). */

export function usePage(loader, deps = []) {
  const [state, setState] = useState({ loading: true });
  // eslint-disable-next-line react-hooks/exhaustive-deps
  const load = useCallback(async () => {
    try { setState({ data: await loader() }); }
    catch (e) { setState({ error: e?.response?.status === 404 && e?.response?.data?.code === "FEATURE_DISABLED" ? "off" : e?.response?.status === 403 ? "denied" : "failed", message: apiErrorMessage(e) }); }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, deps);
  useEffect(() => { load(); }, [load]);
  return [state, load];
}

export function useRun(reload) {
  const { show } = useToast();
  const [busy, setBusy] = useState(false);
  const run = useCallback(async (fn, ok) => {
    setBusy(true);
    try { const r = await fn(); if (ok) show(ok, "success"); if (reload) await reload(); return r === undefined ? true : r; }
    catch (e) { show(apiErrorMessage(e), "error"); return false; }
    finally { setBusy(false); }
  }, [reload, show]);
  return [run, busy];
}

export function Gate({ state, name, flag, onRetry, children }) {
  if (state.loading) return <div className="crm-page" role="status">Loading…</div>;
  if (state.error === "off") return <div className="crm-page"><div className="empty-state"><h2>{name} isn't turned on</h2><p>An admin can turn it on under Admin Centre → Feature flags ({flag}).</p></div></div>;
  if (state.error === "denied") return <div className="crm-page"><div className="empty-state"><h2>No access</h2><p>{state.message}</p></div></div>;
  if (state.error) return <div className="crm-page"><div role="alert" className="empty-state"><p>Couldn't load {name.toLowerCase()}. {state.message}</p><button className="btn" type="button" onClick={onRetry}>Retry</button></div></div>;
  return children(state.data);
}

export function Tabs({ tabs, value, onChange }) {
  return (
    <div role="tablist" style={{ display: "flex", gap: 6, flexWrap: "wrap", margin: "12px 0" }}>
      {tabs.map(([k, label]) => <button key={k} role="tab" type="button" aria-selected={value === k} className={value === k ? "btn" : "btn btn-secondary"} onClick={() => onChange(k)}>{label}</button>)}
    </div>
  );
}

const blank = (fields, initial) => Object.fromEntries(fields.map((f) => [f.k, initial?.[f.k] ?? (f.type === "checkbox" ? false : f.dflt ?? "")]));

/** fields: [{k,label,type:text|number|date|select|textarea|checkbox|email,options:[[value,label]],req,ph,max}] */
export function Form({ title, fields, onSubmit, submit = "Save", initial, resetOnOk = true, busy }) {
  const [v, setV] = useState(() => blank(fields, initial));
  const set = (k, val) => setV((o) => ({ ...o, [k]: val }));
  return (
    <form className="crm-panel acc-form-grid" aria-label={title || submit} onSubmit={async (e) => {
      e.preventDefault();
      const body = {}; fields.forEach((f) => { if (v[f.k] !== "" && v[f.k] !== undefined) body[f.k] = v[f.k]; });
      const ok = await onSubmit(body);
      if (ok && resetOnOk) setV(blank(fields, initial));
    }}>
      {fields.map((f) => (
        <label key={f.k} style={f.type === "textarea" ? { gridColumn: "1 / -1" } : undefined}>
          {f.label}
          {f.type === "select" ? <select required={f.req} value={v[f.k]} onChange={(e) => set(f.k, e.target.value)}><option value="">{f.req ? "Choose…" : "—"}</option>{(f.options || []).map(([o, l]) => <option key={o} value={o}>{l}</option>)}</select>
            : f.type === "textarea" ? <textarea required={f.req} rows={3} maxLength={f.max} placeholder={f.ph} value={v[f.k]} onChange={(e) => set(f.k, e.target.value)} />
            : f.type === "checkbox" ? <input type="checkbox" checked={!!v[f.k]} onChange={(e) => set(f.k, e.target.checked)} />
            : <input type={f.type || "text"} step={f.type === "number" ? "any" : undefined} required={f.req} maxLength={f.max} placeholder={f.ph} value={v[f.k]} onChange={(e) => set(f.k, e.target.value)} />}
        </label>
      ))}
      <button className="btn" type="submit" disabled={busy}>{submit}</button>
    </form>
  );
}

const fmt = (x) => (x === null || x === undefined || x === "" ? "—" : typeof x === "number" ? x.toLocaleString(undefined, { maximumFractionDigits: 2 }) : typeof x === "boolean" ? (x ? "Yes" : "No") : Array.isArray(x) ? x.length : typeof x === "object" ? JSON.stringify(x) : String(x));

/** cols: [key,label,(row)=>node?]. actions: (row)=>node. */
export function Table({ title, rows, cols, actions, empty = "Nothing yet." }) {
  return (
    <div style={{ marginTop: 16 }}>
      {title && <h3>{title}</h3>}
      {!rows || rows.length === 0 ? <p>{empty}</p> : (
        <div style={{ overflowX: "auto" }}>
          <table className="acc-table" style={{ width: "100%" }}>
            <thead><tr>{cols.map((c) => <th key={c[0]} style={{ textAlign: "left" }}>{c[1]}</th>)}{actions && <th />}</tr></thead>
            <tbody>{rows.map((r, i) => <tr key={r.id || i}>{cols.map((c) => <td key={c[0]}>{c[2] ? c[2](r) : fmt(r[c[0]])}</td>)}{actions && <td style={{ whiteSpace: "nowrap" }}>{actions(r)}</td>}</tr>)}</tbody>
          </table>
        </div>
      )}
    </div>
  );
}

export function Kv({ data, labels }) {
  const keys = Object.keys(labels);
  return <dl style={{ display: "grid", gridTemplateColumns: "max-content 1fr", gap: "4px 14px" }}>{keys.map((k) => <><dt key={k + "t"}>{labels[k]}</dt><dd key={k + "d"} style={{ margin: 0 }}>{fmt(data[k])}</dd></>)}</dl>;
}

export function Bars({ title, data }) {
  const entries = Object.entries(data || {});
  const max = Math.max(1, ...entries.map(([, v]) => Number(v)));
  return (
    <div style={{ marginTop: 16 }}>
      <h3>{title}</h3>
      {entries.length === 0 ? <p>Nothing yet.</p> : entries.map(([k, v]) => (
        <div key={k} style={{ display: "grid", gridTemplateColumns: "140px 1fr 90px", gap: 8, alignItems: "center", margin: "3px 0" }}>
          <span>{k}</span><span style={{ background: "var(--accent, #4f46e5)", height: 10, width: `${(Number(v) / max) * 100}%`, borderRadius: 4 }} aria-hidden="true" /><span style={{ textAlign: "right" }}>{fmt(Number(v))}</span>
        </div>
      ))}
    </div>
  );
}

export const asCsvDownload = (name, text) => {
  const a = document.createElement("a");
  a.href = URL.createObjectURL(new Blob([text], { type: "text/csv" })); a.download = name; a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
};

/** Code 39 barcode drawn as SVG from the standard pattern table (n = narrow, w = wide; bar, space, bar...). Not checked with a real scanner yet. */
const C39 = { 0: "nnnwwnwnn", 1: "wnnwnnnnw", 2: "nnwwnnnnw", 3: "wnwwnnnnn", 4: "nnnwwnnnw", 5: "wnnwwnnnn", 6: "nnwwwnnnn", 7: "nnnwnnwnw", 8: "wnnwnnwnn", 9: "nnwwnnwnn",
  A: "wnnnnwnnw", B: "nnwnnwnnw", C: "wnwnnwnnn", D: "nnnnwwnnw", E: "wnnnwwnnn", F: "nnwnwwnnn", G: "nnnnnwwnw", H: "wnnnnwwnn", I: "nnwnnwwnn", J: "nnnnwwwnn",
  K: "wnnnnnnww", L: "nnwnnnnww", M: "wnwnnnnwn", N: "nnnnwnnww", O: "wnnnwnnwn", P: "nnwnwnnwn", Q: "nnnnnnwww", R: "wnnnnnwwn", S: "nnwnnnwwn", T: "nnnnwnwwn",
  U: "wwnnnnnnw", V: "nwwnnnnnw", W: "wwwnnnnnn", X: "nwnnwnnnw", Y: "wwnnwnnnn", Z: "nwwnwnnnn", "-": "nwnnnnwnw", "*": "nwnnwnwnn" };

export function Code39({ value }) {
  const text = `*${String(value).toUpperCase()}*`;
  let x = 0; const bars = [];
  for (const ch of text) {
    const pat = C39[ch]; if (!pat) continue;
    for (let i = 0; i < 9; i++) { const w = pat[i] === "w" ? 3 : 1; if (i % 2 === 0) bars.push(<rect key={`${x}-${i}`} x={x} y={0} width={w} height={40} fill="#000" />); x += w; }
    x += 1;
  }
  return <svg role="img" aria-label={`Barcode ${value}`} viewBox={`0 0 ${x} 40`} width={Math.min(300, x * 1.8)} height={50} style={{ background: "#fff" }}>{bars}</svg>;
}
