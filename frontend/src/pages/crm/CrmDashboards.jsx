import { useCallback, useEffect, useState } from "react";
import { createCrmDashboard, deleteCrmDashboard, getCrmDashboards, getSavedReports, runCrmDashboard, updateCrmDashboard } from "../../api/crm";
import { BarChart } from "../../components/MiniCharts";
import { apiErrorMessage } from "../../utils/apiError";

/** The label column and the first column that is all numbers, for a bar view. Nothing is drawn when no column is numeric. */
const MAX_BARS = 12;
function barData(columns, rows) {
  const cur = columns.findIndex((c) => /^currency$/i.test(c));
  if (cur >= 0 && new Set(rows.map((r) => r[cur])).size > 1) return { mixed: true };
  if (rows.length > MAX_BARS) return { tooMany: true, shown: Math.min(rows.length, MAX_BARS), ...barData(columns, rows.slice(0, MAX_BARS)) };
  const numeric = columns.findIndex((_, j) => j > 0 && rows.length > 0 && rows.every((r) => r[j] !== "" && Number.isFinite(Number(String(r[j]).replace(/,/g, "")))));
  if (numeric < 0) return null;
  return { labels: rows.map((r) => r[0]), values: rows.map((r) => Number(String(r[numeric]).replace(/,/g, ""))), name: columns[numeric] };
}

/** Dashboards made of saved reports: pick the reports, the view of each and the order. Each viewer sees every widget with their own access. */
export default function CrmDashboards({ email }) {
  const [boards, setBoards] = useState([]);
  const [reports, setReports] = useState([]);
  const [current, setCurrent] = useState(null);
  const [result, setResult] = useState(null);
  const [draft, setDraft] = useState(null);
  const [error, setError] = useState("");
  const guard = async (fn, fallback) => { setError(""); try { await fn(); } catch (e) { setError(apiErrorMessage(e, fallback)); } };
  const load = useCallback(async () => { setBoards(await getCrmDashboards().catch(() => [])); setReports(await getSavedReports().catch(() => [])); }, []);
  useEffect(() => { load(); }, [load]);
  const open = (b) => guard(async () => { setCurrent(b); setResult(await runCrmDashboard(b.id)); }, "Couldn't open that dashboard.");
  const save = () => guard(async () => {
    const body = { name: draft.name.trim(), shared: draft.shared, widgets: draft.widgets };
    const b = draft.id ? await updateCrmDashboard(draft.id, body) : await createCrmDashboard(body);
    setDraft(null); await load(); await open(b);
  }, "Couldn't save the dashboard.");
  const move = (i, d) => { const w = [...draft.widgets]; const j = i + d; if (j < 0 || j >= w.length) return; [w[i], w[j]] = [w[j], w[i]]; setDraft({ ...draft, widgets: w }); };
  return (
    <section className="crm-panel" aria-label="Dashboards">
      <h2>Dashboards</h2>
      <p className="crm-muted">A dashboard is a set of your saved reports shown together. Whoever opens it sees each one built with their own access.</p>
      {error && <p role="alert" className="crm-error">{error}</p>}
      <div className="crm-actions">
        {boards.map((b) => <button key={b.id} type="button" className="btn-secondary" onClick={() => open(b)}>{b.name}</button>)}
        <button type="button" className="btn-primary" onClick={() => setDraft({ name: "", shared: false, widgets: [] })}>New dashboard</button>
      </div>
      {draft && (
        <form aria-label="Dashboard editor" onSubmit={(e) => { e.preventDefault(); save(); }}>
          <label className="crm-field"><span>Dashboard name</span><input value={draft.name} onChange={(e) => setDraft({ ...draft, name: e.target.value })} required /></label>
          <label><input type="checkbox" checked={draft.shared} onChange={(e) => setDraft({ ...draft, shared: e.target.checked })} /> Share with the workspace</label>
          <ol>{draft.widgets.map((w, i) => (
            <li key={i}>
              <select aria-label={`Report for widget ${i + 1}`} value={w.reportId} onChange={(e) => setDraft({ ...draft, widgets: draft.widgets.map((x, k) => (k === i ? { ...x, reportId: e.target.value } : x)) })}>{reports.map((r) => <option key={r.id} value={r.id}>{r.name}</option>)}</select>{" "}
              <select aria-label={`View for widget ${i + 1}`} value={w.view} onChange={(e) => setDraft({ ...draft, widgets: draft.widgets.map((x, k) => (k === i ? { ...x, view: e.target.value } : x)) })}><option value="TABLE">Table</option><option value="BAR">Bar chart</option></select>{" "}
              <button type="button" className="btn-secondary" onClick={() => move(i, -1)} aria-label={`Move widget ${i + 1} up`}>Up</button>{" "}
              <button type="button" className="btn-secondary" onClick={() => move(i, 1)} aria-label={`Move widget ${i + 1} down`}>Down</button>{" "}
              <button type="button" className="btn-secondary" onClick={() => setDraft({ ...draft, widgets: draft.widgets.filter((_, k) => k !== i) })}>Remove</button>
            </li>))}</ol>
          <button type="button" className="btn-secondary" disabled={reports.length === 0 || draft.widgets.length >= 12} onClick={() => setDraft({ ...draft, widgets: [...draft.widgets, { reportId: reports[0].id, view: "TABLE" }] })}>Add a report</button>{" "}
          {reports.length === 0 && <span className="crm-muted">Save a report first; dashboards are made of saved reports.</span>}
          <div className="crm-actions"><button type="submit" className="btn-primary">Save dashboard</button><button type="button" className="btn-secondary" onClick={() => setDraft(null)}>Cancel</button></div>
        </form>)}
      {result && current && (
        <div aria-label={`Dashboard ${result.name}`}>
          <h3>{result.name}</h3>
          {current.ownerEmail?.toLowerCase() === email?.toLowerCase() && <div className="crm-actions">
            <button type="button" className="btn-secondary" onClick={() => setDraft({ id: current.id, name: current.name, shared: current.shared, widgets: current.widgets.map((w) => ({ reportId: w.reportId, view: w.view, title: w.title })) })}>Edit</button>
            <button type="button" className="btn-secondary" onClick={() => guard(async () => { await deleteCrmDashboard(current.id); setCurrent(null); setResult(null); await load(); }, "Couldn't remove it.")}>Delete</button></div>}
          {result.widgets.length === 0 && <p className="crm-muted">This dashboard has no widgets yet.</p>}
          {result.widgets.map((w, i) => {
            const bar = w.available && w.view === "BAR" ? barData(w.columns, w.rows) : null;
            return (
              <section key={i} aria-label={w.title}>
                <h4>{w.title}</h4>
                {!w.available ? <p className="crm-muted">{w.reason}</p> : w.rows.length === 0 ? <p className="crm-muted">Nothing matches.</p> : w.view === "BAR" ? (bar && bar.mixed ? <p className="crm-muted">These rows are in more than one currency, so they aren't charted. The table is shown instead.</p> : bar && bar.labels ? <><BarChart labels={bar.labels} values={bar.values} label={bar.name} />{bar.tooMany && <p className="crm-muted">Only the first {bar.shown} of {w.rows.length} rows are drawn. The table below has the rest.</p>}</> : <p className="crm-muted">No numeric column to chart; showing the table instead.</p>) : null}
                {w.available && w.rows.length > 0 && (w.view === "TABLE" || !bar || bar.mixed || !bar.labels || bar.tooMany) && (
                  <table className="crm-table"><thead><tr>{w.columns.map((c) => <th key={c} scope="col">{c}</th>)}</tr></thead><tbody>{w.rows.slice(0, 50).map((r, k) => <tr key={k}>{r.map((v, j) => <td key={j}>{v}</td>)}</tr>)}</tbody></table>)}
                {w.available && w.partial && <p className="crm-muted" role="note">This report couldn't read every record, so the figures may be incomplete.</p>}
                {w.available && w.rowCount > Math.min(w.rows.length, 50) && <p className="crm-muted">Showing the first {Math.min(w.rows.length, 50)} of {w.rowCount} rows.</p>}
              </section>);
          })}
        </div>)}
    </section>
  );
}
