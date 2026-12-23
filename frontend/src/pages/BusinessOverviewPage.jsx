import { useCallback, useEffect, useState } from "react";
import { clearThreshold, downloadOverviewCsv, getMetricHistory, getOverview, setThreshold } from "../api/ops";
import PageHeader from "../components/PageHeader";
import { useToast } from "../components/ToastContext";
import { saveBlob } from "./crm/download";
import { apiErrorMessage } from "../utils/apiError";
import "../styles/pages/crm.css";
import "../styles/pages/accounting.css";

const fmt = (m) => {
  const v = Number(m.value);
  if (m.unit === "money") return v.toLocaleString(undefined, { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  if (m.unit === "percent") return `${v}%`;
  if (m.unit === "bytes") return v >= 1048576 ? `${(v / 1048576).toFixed(1)} MB` : `${Math.round(v / 1024)} KB`;
  return v.toLocaleString();
};

/** Headline numbers from the modules you can see, with how each is worked out, alert limits and a history. */
export default function BusinessOverviewPage() {
  const { show } = useToast();
  const [rows, setRows] = useState(null);
  const [off, setOff] = useState(false);
  const [open, setOpen] = useState(null);
  const [history, setHistory] = useState([]);
  const [lim, setLim] = useState({ op: "GT", value: "" });
  const fail = (e) => { if (e?.response?.data?.code === "FEATURE_DISABLED") setOff(true); else show(apiErrorMessage(e, "That didn't work."), "error"); };
  const load = useCallback(() => getOverview().then(setRows).catch(fail), []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [load]);
  async function details(m) {
    setOpen(m); setLim({ op: m.threshold?.op || "GT", value: m.threshold?.value ?? "" });
    try { setHistory(await getMetricHistory(m.key)); } catch (e) { fail(e); }
  }
  if (off) return <div className="crm-page"><div className="empty-state"><h2>The overview isn't turned on</h2><p>An admin can turn it on under Admin Centre → Feature flags (bi).</p></div></div>;
  if (!rows) return <div className="crm-page" role="status">Loading…</div>;
  return (
    <div className="acc-page">
      <PageHeader title="Business overview" description="Numbers from the modules you can see. A module that is off, or not open to you, isn't shown." />
      <button className="btn" type="button" onClick={async () => { try { saveBlob(await downloadOverviewCsv(), "business-overview.csv"); } catch (e) { fail(e); } }}>Download as CSV</button>
      {rows.length === 0 ? <p className="muted">Nothing to show yet.</p> : (
        <div role="list" style={{ display: "grid", gridTemplateColumns: "repeat(auto-fill, minmax(220px, 1fr))", gap: 12, marginTop: 12 }}>
          {rows.map((m) => (
            <button key={m.key} role="listitem" type="button" className="crm-panel" style={{ textAlign: "left", cursor: "pointer", borderColor: m.breached ? "var(--danger, #b42318)" : undefined }} onClick={() => details(m)} aria-label={`${m.label}: ${fmt(m)}${m.breached ? ", over its limit" : ""}`}>
              <div className="muted">{m.module}</div>
              <div style={{ fontSize: "1.6rem", fontWeight: 600 }}>{fmt(m)}</div>
              <div>{m.label}</div>
              {m.breached && <div role="status" style={{ color: "var(--danger, #b42318)" }}>Limit {m.threshold.op === "GT" ? "above" : "below"} {m.threshold.value} passed</div>}
            </button>))}
        </div>)}
      {open && (
        <aside className="crm-panel" aria-label={`About ${open.label}`}>
          <h3>{open.label} <button className="btn" type="button" onClick={() => setOpen(null)}>Close</button></h3>
          <p><strong>How it's worked out:</strong> {open.definition}</p>
          <p><strong>Where it comes from:</strong> {open.source}</p>
          <h4>History</h4>
          {history.length === 0 ? <p className="muted">No history yet.</p> : <><ul>{history.slice(-14).map((h) => <li key={h.day}>{h.day}: {fmt({ ...open, value: h.value })}</li>)}</ul><p className="muted">A value is recorded for each day someone opens this page, so days nobody opened it are missing.</p></>}
          <form aria-label="Alert limit" onSubmit={async (e) => { e.preventDefault(); try { await setThreshold(open.key, lim.op, lim.value); show("Limit saved.", "success"); load(); } catch (x) { fail(x); } }}>
            <h4>Alert limit</h4>
            <select aria-label="Alert when" value={lim.op} onChange={(e) => setLim({ ...lim, op: e.target.value })}><option value="GT">Alert when above</option><option value="LT">Alert when below</option></select>{" "}
            <input aria-label="Limit" required inputMode="decimal" value={lim.value} onChange={(e) => setLim({ ...lim, value: e.target.value })} />{" "}
            <button className="btn" type="submit">Save limit</button>{" "}
            {open.threshold && <button className="btn" type="button" onClick={async () => { try { await clearThreshold(open.key); load(); setOpen({ ...open, threshold: undefined }); } catch (x) { fail(x); } }}>Remove</button>}
            <p className="muted">Only workspace admins can set limits. The number is marked here; nobody is emailed or notified yet.</p>
          </form>
        </aside>)}
    </div>
  );
}
