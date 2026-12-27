import { useCallback, useEffect, useState } from "react";
import { createBiDashboard, deleteBiDashboard, getBiDashboards, runBiDashboard, updateBiDashboard } from "../api/ops";
import { Gauge, LineChart } from "../components/MiniCharts";
import { apiErrorMessage } from "../utils/apiError";

const fmt = (m) => {
  const v = Number(m.value);
  if (m.unit === "money") return v.toLocaleString(undefined, { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  if (m.unit === "percent") return `${v}%`;
  if (m.unit === "bytes") return v >= 1048576 ? `${(v / 1048576).toFixed(1)} MB` : `${Math.round(v / 1024)} KB`;
  return v.toLocaleString();
};

/** Dashboards of the headline numbers: choose metrics, how each is shown (card, trend line or gauge) and the order. A number you can't see shows as unavailable. */
export default function BiDashboards({ metrics }) {
  const [boards, setBoards] = useState([]);
  const [current, setCurrent] = useState(null);
  const [result, setResult] = useState(null);
  const [draft, setDraft] = useState(null);
  const [error, setError] = useState("");
  const guard = async (fn, fallback) => { setError(""); try { await fn(); } catch (e) { setError(apiErrorMessage(e, fallback)); } };
  const load = useCallback(async () => { setBoards(await getBiDashboards().catch(() => [])); }, []);
  useEffect(() => { load(); }, [load]);
  const open = (b) => guard(async () => { setCurrent(b); setResult(await runBiDashboard(b.id)); }, "Couldn't open that dashboard.");
  const save = () => guard(async () => {
    const body = { name: draft.name.trim(), shared: draft.shared, widgets: draft.widgets };
    const b = draft.id ? await updateBiDashboard(draft.id, body) : await createBiDashboard(body);
    setDraft(null); await load(); await open(b);
  }, "Couldn't save the dashboard.");
  const move = (i, d) => { const w = [...draft.widgets]; const j = i + d; if (j < 0 || j >= w.length) return; [w[i], w[j]] = [w[j], w[i]]; setDraft({ ...draft, widgets: w }); };
  const setW = (i, patch) => setDraft({ ...draft, widgets: draft.widgets.map((x, k) => (k === i ? { ...x, ...patch } : x)) });
  return (
    <section className="crm-panel" aria-label="Dashboards" style={{ marginTop: 16 }}>
      <h2>Dashboards</h2>
      <p className="muted">Build a board from the numbers above. Whoever opens it sees only the numbers their own access allows.</p>
      {error && <p role="alert">{error}</p>}
      <div>
        {boards.map((b) => <button key={b.id} type="button" className="btn" onClick={() => open(b)}>{b.name}</button>)}{" "}
        <button type="button" className="btn" onClick={() => setDraft({ name: "", shared: false, widgets: [] })}>New dashboard</button>
      </div>
      {draft && (
        <form aria-label="Dashboard editor" onSubmit={(e) => { e.preventDefault(); save(); }}>
          <label>Dashboard name <input value={draft.name} onChange={(e) => setDraft({ ...draft, name: e.target.value })} required /></label>{" "}
          <label><input type="checkbox" checked={draft.shared} onChange={(e) => setDraft({ ...draft, shared: e.target.checked })} /> Share with the workspace</label>
          <ol>{draft.widgets.map((w, i) => (
            <li key={i}>
              <select aria-label={`Number for widget ${i + 1}`} value={w.metric} onChange={(e) => setW(i, { metric: e.target.value })}>{metrics.map((m) => <option key={m.key} value={m.key}>{m.label}</option>)}</select>{" "}
              <select aria-label={`View for widget ${i + 1}`} value={w.view} onChange={(e) => setW(i, { view: e.target.value })}><option value="CARD">Card</option><option value="TREND">Trend line</option><option value="GAUGE">Gauge (needs a limit)</option></select>{" "}
              <button type="button" className="btn" aria-label={`Move widget ${i + 1} up`} onClick={() => move(i, -1)}>Up</button>{" "}
              <button type="button" className="btn" aria-label={`Move widget ${i + 1} down`} onClick={() => move(i, 1)}>Down</button>{" "}
              <button type="button" className="btn" onClick={() => setDraft({ ...draft, widgets: draft.widgets.filter((_, k) => k !== i) })}>Remove</button>
            </li>))}</ol>
          <button type="button" className="btn" disabled={metrics.length === 0 || draft.widgets.length >= 16} onClick={() => setDraft({ ...draft, widgets: [...draft.widgets, { metric: metrics[0].key, view: "CARD" }] })}>Add a number</button>{" "}
          <button type="submit" className="btn">Save dashboard</button>{" "}
          <button type="button" className="btn" onClick={() => setDraft(null)}>Cancel</button>
        </form>)}
      {result && current && (
        <div aria-label={`Dashboard ${result.name}`}>
          <h3>{result.name}</h3>
          {current.mine && <p>
            <button type="button" className="btn" onClick={() => setDraft({ id: current.id, name: current.name, shared: current.shared, widgets: current.widgets })}>Edit</button>{" "}
            <button type="button" className="btn" onClick={() => guard(async () => { await deleteBiDashboard(current.id); setCurrent(null); setResult(null); await load(); }, "Couldn't remove it.")}>Delete</button></p>}
          {result.widgets.length === 0 && <p className="muted">This dashboard has no widgets yet.</p>}
          <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fill, minmax(240px, 1fr))", gap: 12 }}>
            {result.widgets.map((w, i) => (
              <div key={i} className="crm-panel" aria-label={w.title}>
                <div>{w.title}</div>
                {!w.available ? <p className="muted">{w.reason}</p> : <>
                  <div style={{ fontSize: "1.6rem", fontWeight: 600 }}>{fmt(w)}</div>
                  {w.breached && <div role="status" style={{ color: "var(--danger, #b42318)" }}>Limit {w.threshold.op === "GT" ? "above" : "below"} {w.threshold.value} passed</div>}
                  {w.view === "TREND" && <LineChart label={w.title} points={(w.history || []).map((h) => ({ x: h.day, y: h.value }))} />}
                  {w.view === "GAUGE" && <Gauge text={w.title} value={w.value} limit={w.threshold?.value} op={w.threshold?.op} />}
                </>}
              </div>))}
          </div>
        </div>)}
    </section>
  );
}
