import { useCallback, useEffect, useRef, useState } from "react";
import { Link } from "react-router-dom";
import { useToast } from "../ToastContext";
import { apiErrorMessage } from "../../utils/apiError";
import * as api from "../../api/ops";

/** Read-only questions answered from records you may see, with citations. Off until a manager switches it on. */
export function AskPanel({ manager }) {
  const { show: showToast } = useToast();
  const toastRef = useRef(showToast); toastRef.current = showToast;
  const show = useCallback((...a) => toastRef.current(...a), []);   // a stable function, so the loaders below run once
  const [settings, setSettings] = useState(null);
  const [q, setQ] = useState("");
  const [r, setR] = useState(null);
  const [busy, setBusy] = useState(false);
  const load = useCallback(async () => { try { setSettings(await api.ccAskSettings()); } catch (e) { show(apiErrorMessage(e), "error"); } }, [show]);
  useEffect(() => { load(); }, [load]);
  const ask = async (e) => {
    e.preventDefault(); setBusy(true); setR(null);
    try { setR(await api.ccAsk(q)); } catch (err) { show(apiErrorMessage(err), "error"); } finally { setBusy(false); }
  };
  if (!settings) return <p>Loading…</p>;
  return (
    <div>
      <p>Ask about what is waiting in your workspace. Answers use only records you can already see, always show where they came from, and can't change anything.</p>
      {manager && (
        <label><input type="checkbox" checked={settings.enabled} onChange={async (e) => { try { setSettings(await api.ccSaveAskSettings({ enabled: e.target.checked })); } catch (err) { show(apiErrorMessage(err), "error"); } }} /> Let people in this workspace ask questions (uses the AI, within your AI governance limits)</label>
      )}
      {!settings.enabled ? <p role="status">Questions are switched off for this workspace.</p> : (
        <form onSubmit={ask} style={{ display: "flex", gap: 8, margin: "12px 0" }}>
          <input aria-label="Your question" style={{ flex: 1 }} maxLength={500} value={q} onChange={(e) => setQ(e.target.value)} placeholder="Which invoices are overdue?" />
          <button className="btn btn-primary" disabled={busy || q.trim().length < 3}>Ask</button>
        </form>
      )}
      {r && (
        <div className="crm-panel" role="region" aria-label="Answer">
          <p style={{ whiteSpace: "pre-wrap" }}>{r.answer}</p>
          <p><small>{r.mode === "AI" ? "Written by the AI from the records below." : "Listed from your records without the AI."}{r.note ? ` ${r.note}` : ""}</small></p>
          {r.citations?.length > 0 && <ul aria-label="Sources">{r.citations.map((c) => <li key={c.id}>[{c.id}] {c.text} — <Link to={c.link}>Open</Link></li>)}</ul>}
        </div>
      )}
    </div>
  );
}

/** Suggested follow-ups from what is still waiting. Nothing is sent to anyone. */
export function FollowupsPanel() {
  const { show: showToast } = useToast();
  const toastRef = useRef(showToast); toastRef.current = showToast;
  const show = useCallback((...a) => toastRef.current(...a), []);   // a stable function, so the loaders below run once
  const [rows, setRows] = useState(null);
  const [busy, setBusy] = useState(false);
  const refresh = useCallback(async () => { setBusy(true); try { setRows(await api.ccRefreshFollowups()); } catch (e) { show(apiErrorMessage(e), "error"); } finally { setBusy(false); } }, [show]);
  useEffect(() => { refresh(); }, [refresh]);
  const act = async (id, action, days) => { try { await api.ccFollowupAction(id, action, days); setRows(await api.ccFollowups()); } catch (e) { show(apiErrorMessage(e), "error"); } };
  return (
    <div>
      <p>Suggestions drawn from what is still waiting, once a week for each line. They are only for you; nothing is e-mailed or sent.</p>
      <button className="btn" disabled={busy} onClick={refresh}>Check again</button>
      {rows && rows.length === 0 && <p>No follow-ups right now.</p>}
      <ul>
        {(rows || []).map((f) => (
          <li key={f.id}>
            <strong>{f.priority}</strong> — {f.text} <Link to={f.link}>Open</Link>{" "}
            <button className="btn" onClick={() => act(f.id, "done")}>Done</button>{" "}
            <button className="btn" onClick={() => act(f.id, "snooze", 3)}>Snooze 3 days</button>{" "}
            <button className="btn" onClick={() => act(f.id, "dismiss")}>Dismiss</button>
          </li>
        ))}
      </ul>
    </div>
  );
}

/** Read-only checks with written proposals. The product applies nothing; a person carries the steps out. */
export function DiagnosticsPanel() {
  const { show: showToast } = useToast();
  const toastRef = useRef(showToast); toastRef.current = showToast;
  const show = useCallback((...a) => toastRef.current(...a), []);   // a stable function, so the loaders below run once
  const [d, setD] = useState(null);
  const load = useCallback(async () => { try { setD(await api.ccDiagnostics()); } catch (e) { show(apiErrorMessage(e), "error"); } }, [show]);
  useEffect(() => { load(); }, [load]);
  const mark = async (code, status) => {
    let note = "";
    if (status === "DISMISSED") { note = window.prompt("Why is this being dismissed?") || ""; if (!note) return; }
    try { await api.ccRemediate(code, status, note); await load(); } catch (e) { show(apiErrorMessage(e), "error"); }
  };
  if (!d) return <p>Loading…</p>;
  return (
    <div>
      <p>{d.rule}</p>
      {d.findings.length === 0 && <p>Nothing found by the checks ({d.checked.join(", ")}).</p>}
      {d.findings.map((f) => (
        <div key={f.code} className="crm-panel" style={{ marginBottom: 12 }}>
          <h3>{f.title} <small>({f.severity}, {f.status.toLowerCase()})</small></h3>
          <p>{f.whatWeSee}</p>
          <p><strong>Proposal:</strong> {f.proposal}</p>
          <p><strong>Steps:</strong> {f.steps}</p>
          <p><strong>Test:</strong> {f.test}</p>
          <p><strong>Undo:</strong> {f.rollback}</p>
          <Link to={f.link}>Open the place to fix it</Link>{" "}
          <button className="btn" onClick={() => mark(f.code, "ACKNOWLEDGED")}>I'm taking this on</button>{" "}
          <button className="btn" onClick={() => mark(f.code, "DISMISSED")}>Dismiss</button>
        </div>
      ))}
    </div>
  );
}
